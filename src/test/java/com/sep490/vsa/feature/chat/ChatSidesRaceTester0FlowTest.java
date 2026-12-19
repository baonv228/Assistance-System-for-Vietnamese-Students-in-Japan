package com.sep490.vsa.feature.chat;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.chat.ChatDtos.ReadRequest;
import com.sep490.vsa.feature.chat.ChatDtos.SendRequest;
import com.sep490.vsa.feature.chat.notify.NotifyRepository;
import com.sep490.vsa.feature.moderation.ImageModerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tester 0 of block K10 (V44). Before K10 each member's side of a conversation was a row of its own; now both sides
 * live in one {@code chat_conversations} row ({@code low_*} / {@code high_*}), so the two members' writes meet there:
 * sending (day row, then conversation row), "đã đọc", "Xóa cuộc trò chuyện", the push turn ({@code claimPush}, after
 * commit, no transaction) and the e-mail mark ({@code markEmailed}). These tests run them at the same moment, for a
 * low member and a high member, and check that nothing waits into a deadlock and no side loses a write.
 * Same Spring properties and mocks as {@link ChatFlowTest}, so the context is shared.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"              // ASVSJ places only: no calls to OpenStreetMap from the tests
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ChatSidesRaceTester0FlowTest extends ChatTestBase {

    @MockBean
    private ImageModerator moderator;
    @Autowired
    private ChatService chats;
    @Autowired
    private NotifyRepository notify;

    @Test
    void bothMembersWritingTheirSidesAtOnceLoseNothing() throws Exception {
        for (int round = 0; round < 4; round++) {
            // rounds 0 and 2: the writer a is the low member; rounds 1 and 3: the high one
            long first = user("Người A" + round);
            long second = user("Người B" + round);
            boolean aIsLow = round % 2 == 0;
            long a = aIsLow ? first : second;
            long b = aIsLow ? second : first;
            long conversation = accepted(a, b);
            // b writes first, then a three times: b has read only up to its own message so far
            long fromB = sendNow(b, conversation, "B trước");
            List<Long> fromA = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                fromA.add(sendNow(a, conversation, "A trước " + i));
            }
            Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            List<Long> sentA = new ArrayList<>();

            // a sends (day row, then the conversation row; a's side moves to each message) while b reads up to
            // a's third message and both members' e-mail marks and push turns are written: two sides, one row
            List<Callable<Object>> calls = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                String n = String.valueOf(i);
                calls.add(() -> addSent(sentA, sendNow(a, conversation, "A cùng lúc " + n)));
            }
            calls.add(() -> chats.markRead(principal(b), conversation, new ReadRequest(fromA.get(2))));
            calls.add(() -> chats.markRead(principal(b), conversation, new ReadRequest(fromA.get(0))));  // never back
            calls.add(() -> notify.claimPush(conversation, a, now, now.minusSeconds(30)));
            calls.add(() -> notify.claimPush(conversation, b, now, now.minusSeconds(30)));
            calls.add(() -> {
                notify.markEmailed(conversation, b, fromA.get(1), now);
                return "emailed b";
            });
            calls.add(() -> {
                notify.markEmailed(conversation, a, fromB, now);
                return "emailed a";
            });

            List<Object> results = together(calls);

            assertThat(results).as("round " + round).noneMatch(r -> r instanceof Throwable);
            assertThat(results).filteredOn(r -> r instanceof Boolean).containsOnly(true).hasSize(2);
            assertThat(sentA).hasSize(3);
            Map<String, Object> row = jdbc.queryForMap("SELECT * FROM chat_conversations WHERE id = ?", conversation);
            String sideA = aIsLow ? "low" : "high";
            String sideB = aIsLow ? "high" : "low";
            assertThat(row.get(sideA + "_last_read_id")).as("round " + round)
                    .isEqualTo(sentA.stream().mapToLong(Long::longValue).max().orElseThrow());
            assertThat(row.get(sideB + "_last_read_id")).as("round " + round).isEqualTo(fromA.get(2));
            assertThat(row.get(sideA + "_notified_up_to_id")).isEqualTo(fromB);
            assertThat(row.get(sideB + "_notified_up_to_id")).isEqualTo(fromA.get(1));
            for (String side : List.of(sideA, sideB)) {
                assertThat(row.get(side + "_state")).isEqualTo("ACCEPTED");
                assertThat(row.get(side + "_cleared_id")).isEqualTo(0L);
                // DATETIME values come back as LocalDateTime in UTC (connectionTimeZone=UTC)
                assertThat(row.get(side + "_emailed_at")).isEqualTo(LocalDateTime.ofInstant(now, ZoneOffset.UTC));
                assertThat(row.get(side + "_pushed_at")).isEqualTo(LocalDateTime.ofInstant(now, ZoneOffset.UTC));
            }
            assertThat(count("SELECT COUNT(*) FROM chat_messages WHERE conversation_id = ?", conversation))
                    .isEqualTo(1 + 1 + 3 + 3);
            // what each member is told: b has a's three new messages unread, a has nothing unread
            assertThat(chats.counts(principal(b)).unread()).isEqualTo(1);
            assertThat(chats.counts(principal(a)).unread()).isZero();
        }
    }

    @Test
    void eachMembersPushTurnIsTakenOnceWhenManyAskAtOnce() throws Exception {
        for (int round = 0; round < 3; round++) {
            long a = user("Đẩy A" + round);
            long b = user("Đẩy B" + round);
            long conversation = accepted(a, b);
            Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            List<Callable<Object>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                calls.add(() -> "A " + notify.claimPush(conversation, a, now, now.minusSeconds(30)));
                calls.add(() -> "B " + notify.claimPush(conversation, b, now, now.minusSeconds(30)));
            }

            List<Object> results = together(calls);

            assertThat(results).noneMatch(r -> r instanceof Throwable);
            assertThat(results).filteredOn("A true"::equals).hasSize(1);
            assertThat(results).filteredOn("B true"::equals).hasSize(1);
            assertThat(results).filteredOn(r -> r.toString().endsWith("false")).hasSize(10);
        }
    }

    @Test
    void clearingWhileTheOtherSendsHidesExactlyWhatCameBefore() throws Exception {
        for (int round = 0; round < 4; round++) {
            long first = user("Xóa A" + round);
            long second = user("Xóa B" + round);
            boolean clearerIsLow = round % 2 == 0;
            long clearer = clearerIsLow ? first : second;
            long sender = clearerIsLow ? second : first;
            long conversation = accepted(sender, clearer);
            long before = sendNow(sender, conversation, "Trước khi xóa");
            List<Long> sent = new ArrayList<>();

            List<Object> results = together(List.of(
                    () -> chats.clear(principal(clearer), conversation),
                    () -> addSent(sent, sendNow(sender, conversation, "Cùng lúc xóa")),
                    () -> chats.markRead(principal(sender), conversation, new ReadRequest(null))));

            assertThat(results).noneMatch(r -> r instanceof Throwable);
            Map<String, Object> row = jdbc.queryForMap("SELECT * FROM chat_conversations WHERE id = ?", conversation);
            String mine = clearerIsLow ? "low" : "high";
            String theirs = clearerIsLow ? "high" : "low";
            long cleared = (Long) row.get(mine + "_cleared_id");
            assertThat(cleared).isIn(before, sent.get(0));
            assertThat((Long) row.get(mine + "_last_read_id")).isGreaterThanOrEqualTo(cleared);
            assertThat(row.get(mine + "_state")).isEqualTo("ACCEPTED");
            // the sender's side is only the sender's: never cleared by the other member
            assertThat(row.get(theirs + "_cleared_id")).isEqualTo(0L);
            assertThat(row.get(theirs + "_last_read_id")).isEqualTo(sent.get(0));
            // what the clearer still sees: nothing, or only the message sent after the clear
            List<Long> shown = jdbc.queryForList("SELECT id FROM chat_messages WHERE conversation_id = ? AND id > ?",
                    Long.class, conversation, cleared);
            assertThat(shown).isSubsetOf(sent);
        }
    }

    // ---------------------------------------------------------------- helpers

    private long sendNow(long from, long conversation, String text) {
        return chats.send(principal(from), conversation, new SendRequest(text, null, null, null)).message().id();
    }

    private static Object addSent(List<Long> sent, long id) {
        synchronized (sent) {
            sent.add(id);
        }
        return id;
    }

    private static AppUserPrincipal principal(long userId) {
        return new AppUserPrincipal(userId, "u" + userId + "@test.local", "Chat Test", "USER", "/");
    }

    /** Runs the calls at the same moment; each result is the call's value or the exception it threw. */
    private static List<Object> together(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
