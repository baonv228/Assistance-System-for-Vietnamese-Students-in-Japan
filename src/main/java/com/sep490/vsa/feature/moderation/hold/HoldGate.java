package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ContentFilter.Finding;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.KeywordHits;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import com.sep490.vsa.feature.moderation.hold.Hold.Ai;
import com.sep490.vsa.feature.moderation.hold.HoldRepository.Suspect;
import com.sep490.vsa.feature.moderation.judge.TextJudge;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Whether a post, question, comment, answer or review may be shown, given the suspicious words (level REVIEW) in it
 * (design: docs/moderation/thiet-ke-tu-nghi-ngo.md, section 4). Content holding one is saved as PROCESSING, so only its
 * author sees it, together with an open {@link Hold}, until one of three things happens: the AI lets it through
 * ({@link HoldAiStep}), a Moderator approves it ({@link HeldDecisionService}), or the word leaves the list or stops
 * matching (the background job, {@link #rule}). A hold is about one version of the content: an edit closes it and is
 * judged from the start; a version approved once is not held again.
 * <p>
 * Callers hold the lock of the content's own row (a comment: its post, then the comment) before they come here, and
 * reach users rows after it. READ COMMITTED: what is read after waiting for a lock is what the others saved.
 * <p>
 * On a database without V46 ({@link ModerationSchema}) every keyword refuses the text at once, so nothing is held and
 * no query names the new columns.
 */
@Component
public class HoldGate {

    public static final String BLOG = "BLOG";
    public static final String COMMENT = "COMMENT";
    public static final String REVIEW = "REVIEW";

    /** "cần chốt": content of one member waiting for approval at the same time. */
    static final int MAX_OPEN = 10;
    static final String TOO_MANY = "Bạn đang có " + MAX_OPEN
            + " nội dung chờ duyệt. Hãy đợi kết quả rồi gửi tiếp.";
    /**
     * "cần chốt": after the AI has read this many versions of one content, a Moderator decides the next ones, so
     * nobody rewords a text until the AI lets it through.
     */
    static final int AI_VERSIONS = 3;
    /** A text of the member refused this recently is a Moderator's when it is sent again: the AI may answer otherwise. */
    static final Duration REFUSED_LATELY = Duration.ofDays(30);
    /** The author's words when a word was read in a photo or video. */
    static final String KEYWORD_IN_MEDIA = "ảnh hoặc video có từ khóa không được phép “%s”";
    static final String KEYWORD_IN_TEXT = "có từ khóa không được phép “%s”";
    static final String REFUSED_BEFORE = "đã bị từ chối khi duyệt";
    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    /**
     * Why this version of the content must wait.
     *
     * @param why   WORD, ACROSS_SENTENCES or MEDIA
     * @param files the photos or videos the word was read in (MEDIA), else empty
     */
    public record Suspicion(long authorId, long keywordId, String keyword, String why, String version,
                            List<Long> files) {
    }

    /** What the background job does with waiting content: publish it, ask the AI, or leave it to a Moderator. */
    public enum Verdict { PUBLISH, ASK_AI, WAIT }

    /** @param hold the open hold; on PUBLISH the one just closed, null when the content was never held */
    public record Ruling(Verdict verdict, Hold hold) {
    }

    /**
     * What removed content becomes when the removal is taken back.
     *
     * @param status  PUBLISHED, PROCESSING or REJECTED
     * @param held    it waits for a Moderator now ("Chờ duyệt"); PROCESSING without it = its files are scanned first
     * @param because why it is refused (after "vì"); null unless REJECTED
     */
    public record Comeback(String status, boolean held, String because) {

        public static final Comeback PUBLISHED = new Comeback("PUBLISHED", false, null);
        static final Comeback SCANNING = new Comeback("PROCESSING", false, null);
        static final Comeback HELD = new Comeback("PROCESSING", true, null);

        static Comeback refused(String because) {
            return new Comeback("REJECTED", false, because);
        }

        public boolean published() {
            return "PUBLISHED".equals(status);
        }
    }

    private final ContentFilter filter;
    private final ModerationSchema schema;
    private final HoldRepository holds;
    private final KeywordHits hits;
    private final TextJudge judge;
    private final Clock clock;

    public HoldGate(ContentFilter filter, ModerationSchema schema, HoldRepository holds, KeywordHits hits,
                    TextJudge judge, Clock clock) {
        this.filter = filter;
        this.schema = schema;
        this.holds = holds;
        this.hits = hits;
        this.judge = judge;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- saving content

    /**
     * Banned keywords (MSG36) in what a member sends or edits. A BLOCK word throws 400 as {@link
     * ContentFilter#checkKeywords}. A suspicious word is returned: the caller saves the content as PROCESSING and calls
     * {@link #hold} in the same transaction; empty when there is none or this version was approved before. Throws 429
     * when the member has {@value #MAX_OPEN} other contents waiting (counted under their lock of the day).
     *
     * @param id    the content being edited; null for a new one
     * @param files the attached files that stay on an edit (a word may have been read in one of them)
     * @param texts the title (posts and questions) and the text, as they will be saved
     */
    public Optional<Suspicion> screen(String type, Long id, long authorId, Collection<Long> files, String... texts) {
        Optional<Suspicion> suspicion = suspicion(filter.screen(texts), authorId, files, texts)
                .filter(s -> id == null || !holds.approved(type, id, s.version()));
        if (suspicion.isPresent()) {
            holds.lockDay(authorId, LocalDate.ofInstant(clock.instant(), JAPAN));
            if (holds.openOf(authorId, type, id) >= MAX_OPEN) {
                throw ApiException.tooManyRequests(TOO_MANY);
            }
        }
        return suspicion;
    }

    /**
     * Opens the hold of the version just saved (closing the one of an earlier version).
     *
     * @param announced the content was published before, so the notices of its first publication are not sent again
     */
    public void hold(String type, long id, Suspicion suspicion, boolean announced) {
        open(type, id, suspicion, announced, true);
    }

    /** True when the notices of this content's first publication went out already (its last hold remembers it). */
    public boolean announced(String type, long id) {
        return schema.ready() && holds.last(type, id).map(Hold::announced).orElse(false);
    }

    /** The content is published, refused, removed or deleted, or its place or event is gone: nothing waits. */
    public void close(String type, Collection<Long> ids) {
        if (schema.ready()) {
            holds.close(type, ids);
        }
    }

    public void close(String type, long id) {
        close(type, List.of(id));
    }

    /**
     * {@link #close} of content a Moderator is deleting (the review of a rejected pin, of a merged place): another
     * Moderator who has it open is told that it was handled, not that it never was there.
     */
    public void drop(String type, long id) {
        if (schema.ready()) {
            holds.drop(type, id);
        }
    }

    // ---------------------------------------------------------------- showing it to its author

    /** The keyword this content waits for approval because of; empty when it is not held. */
    public Optional<String> keyword(String type, long id) {
        return Optional.ofNullable(keywords(type, List.of(id)).get(id));
    }

    /** {@link #keyword} for several contents: id → keyword, only the held ones. */
    public Map<Long, String> keywords(String type, Collection<Long> ids) {
        return ids.isEmpty() || !schema.ready() ? Map.of() : holds.keywords(type, ids);
    }

    /** "Bài có từ “nhà cái” nên cần được duyệt trước khi mọi người thấy." */
    public static String waits(String what, String keyword) {
        return what + " có từ “" + keyword + "” nên cần được duyệt trước khi mọi người thấy.";
    }

    // ---------------------------------------------------------------- the background job

    /** False on a database without V46: nothing is held there and no query may name a hold column. */
    public boolean ready() {
        return schema.ready();
    }

    /**
     * Whether {@link #refusal} or {@link #rule} would now do something about content that waits for a Moderator: a word
     * left the list, became a BLOCK word or was added. Only reads, without a lock, so the answer is a hint: the caller
     * decides again under the locks. False for content settled meanwhile or whose files are still scanned.
     */
    boolean outdated(HeldItem item) {
        if (!item.waiting() || !item.filesPassed()) {
            return false;
        }
        List<Long> files = item.fileIds();
        String[] texts = item.texts();
        Optional<Finding> finding = filter.inspect(texts);
        if (finding.isPresent() && finding.get().level() == Level.BLOCK || refusal(files).isPresent()) {
            return true;
        }
        Suspicion s = suspicion(finding, item.authorId(), files, texts).orElse(null);
        Hold open = holds.open(item.type(), item.id()).orElse(null);
        return s == null || open == null || !s.version().equals(open.version()) || open.keywordId() != s.keywordId()
                || holds.approved(item.type(), item.id(), s.version());
    }

    /**
     * Why waiting content is refused now (after "vì" in the notification): a BLOCK word in its text, or read in one of
     * its files, as the list is at this moment. Empty when nothing in it is refused outright.
     */
    public Optional<String> refusal(Collection<Long> files, String... texts) {
        Optional<String> inText = filter.inspect(texts).filter(f -> f.level() == Level.BLOCK)
                .map(f -> KEYWORD_IN_TEXT.formatted(f.keyword()));
        if (inText.isPresent() || files.isEmpty() || !schema.ready()) {
            return inText;
        }
        return holds.suspects(files).stream().filter(s -> Level.BLOCK.name().equals(s.level())).findFirst()
                .map(s -> KEYWORD_IN_MEDIA.formatted(s.keyword()));
    }

    /**
     * What to do with waiting content whose files all passed their scan and which {@link #refusal} lets through; its
     * row is locked. Content without a suspicious word (any more), or whose version was approved, is published and its
     * hold closed. Otherwise its hold says who decides; a word found only now (in a photo, or added to the list since)
     * opens one.
     */
    public Ruling rule(String type, long id, long authorId, Collection<Long> files, String... texts) {
        Optional<Suspicion> suspicion = suspicion(filter.inspect(texts), authorId, files, texts);
        if (!schema.ready()) {
            return new Ruling(Verdict.PUBLISH, null);
        }
        if (suspicion.isEmpty() || holds.approved(type, id, suspicion.get().version())) {
            Hold open = holds.lockOpen(type, id).orElse(null);
            if (open != null) {
                holds.close(type, List.of(id));
            }
            return new Ruling(Verdict.PUBLISH, open);
        }
        Suspicion s = suspicion.get();
        // A word in the text was counted when it was sent; one in a photo or video is only known now
        Hold hold = open(type, id, s, announced(type, id), Hold.MEDIA.equals(s.why()));
        return new Ruling(hold.waitsForAi() ? Verdict.ASK_AI : Verdict.WAIT, hold);
    }

    // ---------------------------------------------------------------- a removal taken back

    /**
     * "Khôi phục" of content a Moderator removed (its rows are locked, its hold was closed when it was removed): what
     * it says may have been waiting for approval or refused by then, so it is not simply published again. The last
     * decision about this version stands. Without one, a BLOCK word refuses it and a suspicious one opens a hold for
     * a Moderator (the AI is not asked). Files that are not scanned yet are scanned first. The caller writes the
     * status.
     */
    public Comeback comeback(HeldItem item) {
        if (!schema.ready()) {
            return Comeback.PUBLISHED;
        }
        List<Long> files = item.fileIds();
        String[] texts = item.texts();
        Suspicion s = suspicion(filter.inspect(texts), item.authorId(), files, texts).orElse(null);
        Hold decided = holds.decisions(item.type(), item.id()).stream()
                .filter(h -> s != null ? s.version().equals(h.version())
                        : unchanged(h, texts) && files.containsAll(h.files())).findFirst().orElse(null);
        if (decided != null && Hold.REFUSED.equals(decided.state())) {
            return Comeback.refused(REFUSED_BEFORE);
        }
        if (decided == null) {
            Optional<String> refusal = refusal(files, texts);
            if (refusal.isPresent()) {
                return Comeback.refused(refusal.get());
            }
            if (s != null) {
                // It was published once (only then can it be reported), so nobody but its author hears of it again
                Hold hold = open(item.type(), item.id(), s, true, false);
                if (hold.waitsForAi()) {
                    holds.toModerator(hold, hold.ai());
                }
                return Comeback.HELD;
            }
        }
        return item.filesPassed() ? Comeback.PUBLISHED : Comeback.SCANNING;
    }

    private Hold open(String type, long id, Suspicion s, boolean announced, boolean count) {
        Hold open = holds.lockOpen(type, id).orElse(null);
        if (open != null && open.version().equals(s.version())) {
            if (open.keywordId() != s.keywordId()) {
                holds.rename(open, s);
            }
            return open;
        }
        if (open != null) {
            holds.close(type, List.of(id));
        }
        Ai ai = holds.opinionOn(type, id, s.version()).orElse(null);
        // The AI reads text only, and each version once
        boolean person = Hold.MEDIA.equals(s.why()) || ai != null || !judge.available()
                || holds.versionsJudged(type, id) >= AI_VERSIONS
                || holds.refusedText(type, s.authorId(), s.version(), clock.instant().minus(REFUSED_LATELY));
        long holdId = holds.insert(type, id, person ? Hold.WAIT_MOD : Hold.WAIT_AI, s, announced, ai, clock.instant());
        if (count) {
            afterCommit(() -> hits.held(s.keywordId()));
        }
        return holds.find(holdId).orElseThrow();
    }

    /** A word read in a photo or video comes first: only a Moderator can look at it. */
    private Optional<Suspicion> suspicion(Optional<Finding> finding, long authorId, Collection<Long> files,
                                          String... texts) {
        List<Suspect> suspects = files.isEmpty() || !schema.ready() ? List.of() : holds.suspects(files);
        if (!suspects.isEmpty()) {
            List<Long> ids = suspects.stream().map(Suspect::fileId).distinct().sorted().toList();
            Suspect first = suspects.get(0);
            return Optional.of(new Suspicion(authorId, first.keywordId(), first.keyword(), Hold.MEDIA,
                    version(ids, texts), ids));
        }
        return finding.map(f -> new Suspicion(authorId, f.keywordId(), f.keyword(), f.why().name(),
                version(List.of(), texts), List.of()));
    }

    /** True while the content still reads as it did when it was held: the version a decision may be made about. */
    static boolean unchanged(Hold hold, String... texts) {
        return hold.version() != null && hold.version().equals(version(hold.files(), texts));
    }

    /** SHA-256 of the texts and of the ids of the files a suspicious word was read in. */
    static String version(List<Long> files, String... texts) {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // every Java has it
        }
        for (String text : texts) {
            // The length first, so ("ab", "c") and ("a", "bc") differ
            byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
            sha.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
            sha.update(bytes);
        }
        sha.update(("files:" + files.stream().sorted().toList()).getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().formatHex(sha.digest());
    }

    /** After the commit; at once when no transaction is open. */
    public static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
