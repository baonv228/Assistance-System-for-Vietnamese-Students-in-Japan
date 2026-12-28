package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.blog.CommentPublishService;
import com.sep490.vsa.feature.event.EventReviewPublishService;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.review.ReviewPublishService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Much content waiting for a Moderator, more than one page of any job: it keeps nothing else from being scanned or read
 * by the AI, costs no lock while nothing changed, and all of it follows a change of the keywords in the next run.
 */
class HeldCrowdFlowTest extends HeldMarkerSupport {

    private static final int CROWD = 60;
    /** Of one member at most (HoldGate.MAX_OPEN). */
    private static final int EACH = 10;

    private enum Kind {
        POST("blogs", "BLOG"), COMMENT("comments", "COMMENT"), REVIEW("reviews", "REVIEW"), EVENT_REVIEW("reviews", "REVIEW");

        private final String table;
        private final String type;

        Kind(String table, String type) {
            this.table = table;
            this.type = type;
        }
    }

    @Autowired
    private BlogPublishService posts;
    @Autowired
    private CommentPublishService comments;
    @Autowired
    private ReviewPublishService reviews;
    @Autowired
    private EventReviewPublishService eventReviews;
    @Autowired
    private PlatformTransactionManager transactions;

    /** Where the n-th content of each member goes: a member reviews a place or an event once. */
    private final List<Long> targets = new ArrayList<>();
    private final List<Long> writers = new ArrayList<>();

    @BeforeEach
    void nobodyWroteYet() {
        targets.clear();
        writers.clear();
    }

    private void job(Kind of) {
        switch (of) {
            case POST -> posts.retryPending();
            case COMMENT -> comments.retryPending();
            case REVIEW -> reviews.retryPending();
            case EVENT_REVIEW -> eventReviews.retryPending();
        }
    }

    private long target(Kind of) {
        return switch (of) {
            case POST -> 0;
            case COMMENT -> publishedBlog(moderator, "POST");
            case REVIEW -> place();
            case EVENT_REVIEW -> event();
        };
    }

    private long send(Kind of, long by, long target, String text, MockMultipartFile... photos) {
        Map<String, Object> review = new LinkedHashMap<>();
        review.put("rating", 5);
        review.put("content", text);
        review.put("keepMediaIds", List.of());
        return switch (of) {
            case POST -> {
                writtenLongAgo(by);
                yield upload(HttpMethod.POST, "/api/blogs", by, "post", blogBody("Bài " + token, text), photos).id();
            }
            case COMMENT -> {
                sendComment(by, target, null, text).ok();
                yield lastCommentOf(by);
            }
            case REVIEW -> {
                review.put("placeId", target);
                yield upload(HttpMethod.POST, "/api/reviews", by, "review", review, photos).id();
            }
            case EVENT_REVIEW -> upload(HttpMethod.POST, "/api/events/" + target + "/reviews", by, "review", review,
                    photos).id();
        };
    }

    private List<Long> crowd(Kind of, int size, String keyword) {
        for (int i = 0; i < EACH; i++) {
            targets.add(target(of));
        }
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            if (i % EACH == 0) {
                writers.add(member());
            }
            ids.add(send(of, writers.get(writers.size() - 1), targets.get(i % EACH), "Lần " + i + " thấy " + keyword + " "
                    + token));
        }
        assertThat(states(of, ids)).containsOnly(Map.entry("PROCESSING WAIT_MOD", (long) size));
        return ids;
    }

    /** "status hold state" → how many. */
    private Map<String, Long> states(Kind of, List<Long> ids) {
        return ids.stream().collect(Collectors.groupingBy(id -> status(of.table, id) + " " + holdState(of.type, id),
                Collectors.counting()));
    }

    private void awaitAll(Kind of, List<Long> ids, String state) {
        await(ids.size() + " " + of + " " + state, () -> states(of, ids).equals(Map.of(state, (long) ids.size())));
    }

    /** Everything stored about this content but its files. */
    private List<Map<String, Object>> rows(Kind of, List<Long> ids) {
        String in = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        List<Map<String, Object>> rows = new ArrayList<>(jdbc.queryForList(
                "SELECT * FROM " + of.table + " WHERE id IN (" + in + ") ORDER BY id"));
        rows.addAll(jdbc.queryForList("SELECT * FROM moderation_scans WHERE target_type = ? AND target_id IN (" + in
                + ") ORDER BY id", of.type));
        return rows;
    }

    /** Runs the work while another transaction holds these contents and their holds: whoever locks or writes one waits. */
    private void whileLocked(Kind of, List<Long> ids, Runnable work) {
        String in = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);   // the rows only, no gaps
        tx.executeWithoutResult(s -> {
            assertThat(jdbc.queryForList("SELECT id FROM " + of.table + " WHERE id IN (" + in + ") FOR UPDATE"))
                    .hasSameSizeAs(ids);
            assertThat(jdbc.queryForList("SELECT id FROM moderation_scans WHERE id IN (" + ids.stream()
                    .map(id -> String.valueOf(holdId(of.type, id))).collect(Collectors.joining(",")) + ") FOR UPDATE"))
                    .hasSameSizeAs(ids);
            try {
                CompletableFuture.runAsync(work).get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new AssertionError("the job waited for content nothing changed about", e);
            }
        });
    }

    /** Content behind the crowd that the job has work with: a photo to scan, for a comment the AI to ask. */
    private long unfinished(Kind of) {
        long target = target(of);
        if (of == Kind.COMMENT) {
            long id = send(of, author, target, "Còn chờ AI đọc " + word + " " + token);
            awaitHold(of.type, id, "WAIT_MOD");
            jdbc.update("UPDATE moderation_scans SET hold_state = 'WAIT_AI' WHERE id = ?", holdId(of.type, id));
            aiSays(Decision.PUBLISH, "Lời cảnh báo.");
            return id;
        }
        return withPhotoNotScanned(of, target, "Mọi người xem ảnh nhé " + token);
    }

    private long withPhotoNotScanned(Kind of, long target, String text) {
        when(images.check(any(byte[].class))).thenReturn(new ImageModerator.Verdict("ERROR", "{}"));
        long id = send(of, author, target, text, photo());
        await("a first try", () -> jdbc.queryForObject("""
                SELECT COUNT(*) FROM moderation_scans s JOIN media m ON s.target_type = 'MEDIA' AND s.target_id = m.id
                WHERE COALESCE(m.blog_id, m.review_id) = ? AND s.result = 'ERROR'""", Integer.class, id) > 0);
        when(images.check(any(byte[].class))).thenReturn(new ImageModerator.Verdict("PASS", "{}"));
        jdbc.update("UPDATE moderation_scans SET created_at = created_at - INTERVAL 2 HOUR WHERE target_type = 'MEDIA'");
        return id;
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aCrowdTakesNoPlaceOfTheRestAndIsReleasedInOneRun(Kind of) {
        List<Long> crowd = crowd(of, CROWD, word);
        long last = unfinished(of);
        assertThat(last).isGreaterThan(crowd.get(CROWD - 1));
        later(5);

        List<Map<String, Object>> before = rows(of, crowd);
        whileLocked(of, crowd, () -> job(of));
        awaitStatus(of.table, last, "PUBLISHED");
        assertThat(rows(of, crowd)).as("nothing written").isEqualTo(before);
        verify(judge, of == Kind.COMMENT ? times(1) : never()).judge(any());
        writers.forEach(w -> assertThat(notifications(w)).isEmpty());

        removeWord(word);
        job(of);
        awaitAll(of, crowd, "PUBLISHED CLOSED");
        writers.forEach(w -> assertThat(notifications(w)).hasSize(EACH));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aWordRaisedToBlockRefusesItsWholeCrowdInOneRunAndNoOther(Kind of) {
        String raised = addWord(Level.REVIEW);
        List<Long> others = crowd(of, EACH, word);
        List<Long> crowd = crowd(of, CROWD, raised);
        later(5);
        List<Map<String, Object>> before = rows(of, others);
        changeLevel(raised, Level.BLOCK);
        whileLocked(of, others, () -> job(of));
        awaitAll(of, crowd, "REJECTED CLOSED");
        assertThat(rows(of, others)).isEqualTo(before);
        assertThat(notifications(writers.get(writers.size() - 1))).hasSize(EACH)
                .allMatch(text -> text.contains("có từ khóa không được phép “" + raised + "”"));
    }

    /** It waits for a Moderator because of its text, but its photo is still the job's work. */
    @ParameterizedTest
    @EnumSource(value = Kind.class, names = "COMMENT", mode = EnumSource.Mode.EXCLUDE)
    void heldContentWithAPhotoNotScannedYetIsStillScanned(Kind of) {
        long id = withPhotoNotScanned(of, target(of), "Xem ảnh " + word + " " + token);
        assertThat(holdState(of.type, id)).isEqualTo("WAIT_MOD");
        later(5);
        job(of);
        await("its photo is scanned", () -> "PASSED".equals(jdbc.queryForObject(
                "SELECT scan_status FROM media WHERE COALESCE(blog_id, review_id) = ? ORDER BY id DESC LIMIT 1",
                String.class, id)));
        assertThat(status(of.table, id)).isEqualTo("PROCESSING");
        assertThat(holdState(of.type, id)).isEqualTo("WAIT_MOD");
    }

    /** The word it was held for left the list, another one on it is in the text: it goes on waiting, under that name. */
    @Test
    void contentThatHoldsAnotherWordIsRenamedOnce() {
        String other = addWord(Level.REVIEW);
        long id = send(Kind.POST, author, 0, "Có " + word + " và " + other + " " + token);
        awaitHold("BLOG", id, "WAIT_MOD");
        String first = heldDetail("BLOG", id).path("keyword").asText();
        removeWord(first);
        later(5);
        posts.retryPending();
        String second = first.equals(word) ? other : word;
        await("the other word", () -> second.equals(heldDetail("BLOG", id).path("keyword").asText()));
        whileLocked(Kind.POST, List.of(id), posts::retryPending);
        assertThat(holds("BLOG", id)).isEqualTo(1);
        assertThat(notifications(author)).isEmpty();
    }
}
