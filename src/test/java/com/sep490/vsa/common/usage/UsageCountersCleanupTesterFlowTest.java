package com.sep490.vsa.common.usage;

import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.sep490.vsa.common.usage.UsageCounters.ASSISTANT_DOCUMENTS;
import static com.sep490.vsa.common.usage.UsageCounters.ASSISTANT_QUESTIONS;
import static com.sep490.vsa.common.usage.UsageCounters.PINS;
import static com.sep490.vsa.common.usage.UsageCounters.POSTS;
import static com.sep490.vsa.common.usage.UsageCounters.VIDEOS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Block K6, independent test round "test-1" (tests only), on the database of {@link UsageCountersFlowTest} with the
 * same context. What the K6 tests did not pin down yet:
 * <ul>
 *   <li>the assistant's daily clean-up ({@code AssistantCleanup} → {@link UsageCounters#deleteBefore}, READ COMMITTED)
 *   shares the table with the members' day-limited flows now: it never waits for a member who holds today's DAY row
 *   and counters (a post being written) nor for the assistant holding today's own counters, as long as some row lies
 *   on the cut-off date or later but before today (every day of a live site has rows);</li>
 *   <li>{@code ck_ucnt_member_counter} compares with the column's collation (utf8mb4_0900_ai_ci): a server row named like
 *   a member counter in another width, with accents or with an ignorable character is refused by MySQL, also where
 *   the Java guard of {@link UsageCounters#countServer} (case only) lets the name through.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_k6_test_20261217?createDatabaseIfNotExist=true"
                + "&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=8",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class UsageCountersCleanupTesterFlowTest {

    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    /** AssistantCleanup.USAGE_KEEP_DAYS (package-private there). */
    private static final int USAGE_KEEP_DAYS = 60;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;
    /** The assistant's search and model, as in {@link UsageCountersFlowTest} (same context, no Gemini). */
    @MockBean
    private HybridRetriever retriever;
    @MockBean
    private AssistantLlm llm;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private String tag;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(RetrievalResult.empty());
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        jdbc.update("DELETE FROM usage_counters WHERE owner_key = 0 AND counter LIKE 'K6T1\\_%'");
    }

    @Test
    void theAssistantCleanUpNeverWaitsForTodaysLockedRows() throws Exception {
        LocalDate day = today();
        LocalDate cutoff = day.minusDays(USAGE_KEEP_DAYS);
        long writer = member(1);
        long asker = member(30);
        long old = member(30);
        // a DAY row on the cut-off date, assistant rows 61 days ago (deleted) and 60 (kept), an old POSTS row (kept)
        UsageCounters.lockDay(jdbc, old, cutoff);
        UsageCounters.add(jdbc, old, cutoff, ASSISTANT_QUESTIONS, 2);
        UsageCounters.add(jdbc, old, cutoff.minusDays(1), ASSISTANT_QUESTIONS, 3);
        UsageCounters.add(jdbc, old, cutoff.minusDays(1), ASSISTANT_DOCUMENTS, 1);
        UsageCounters.add(jdbc, old, cutoff.minusDays(1), POSTS, 1);

        // a post of a new account (DAY + its counters, REPEATABLE READ) and a question to the assistant (its own
        // counters, READ COMMITTED), both holding their rows of today
        CountDownLatch locked = new CountDownLatch(2);
        Future<?> post = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
            UsageCounters.lockDayAndCounters(jdbc, writer, day, PINS, POSTS, VIDEOS);
            UsageCounters.add(jdbc, writer, day, POSTS, 1);
            locked.countDown();
            sleep(3000);
        }));
        Future<?> question = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_READ_COMMITTED, () -> {
            UsageCounters.lockOwnCounters(jdbc, asker, day, ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS);
            UsageCounters.adjust(jdbc, asker, day, ASSISTANT_QUESTIONS, 1);
            locked.countDown();
            sleep(3000);
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        // the clean-up's statement in its own READ COMMITTED transaction, as AssistantCleanup runs it
        long start = System.nanoTime();
        int[] deleted = new int[1];
        inTransaction(TransactionDefinition.ISOLATION_READ_COMMITTED, () -> withLockWaitTimeout(2, () ->
                deleted[0] = UsageCounters.deleteBefore(jdbc, cutoff, ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS)));
        assertThat(millisSince(start)).isLessThan(1000);
        assertThat(deleted[0]).isGreaterThanOrEqualTo(2);
        post.get(10, TimeUnit.SECONDS);
        question.get(10, TimeUnit.SECONDS);

        assertThat(rowsOf(old, day)).containsExactly("61 POSTS=1", "60 ASSISTANT_QUESTIONS=2", "60 DAY=0");
        assertThat(rowsOf(writer, day)).containsExactly("0 DAY=0", "0 PINS=0", "0 POSTS=1", "0 VIDEOS=0");
        assertThat(rowsOf(asker, day)).containsExactly("0 ASSISTANT_DOCUMENTS=0", "0 ASSISTANT_QUESTIONS=1");
    }

    @Test
    void aServerRowNamedLikeAMemberCounterIsRefusedWhateverItsWidthOrAccents() {
        LocalDate day = today();
        // fullwidth, accented, with a zero-width space, mixed case and accents: equal to a member counter under
        // utf8mb4_0900_ai_ci, so ck_ucnt_member_counter wants a member; the Java guard compares the case only
        for (String name : List.of("ＰＯＳＴＳ", "Vídeos", "D​AY", "Assistant_Questións", "ｐｉｎｓ")) {
            assertThatThrownBy(() -> UsageCounters.countServer(jdbc, day, name)).as(name)
                    .isInstanceOf(DataAccessException.class).isNotInstanceOf(DuplicateKeyException.class)
                    .hasMessageContaining("ck_ucnt_member_counter");
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM usage_counters WHERE owner_key = 0 AND usage_date = ?
                AND counter IN ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')""",
                Integer.class, Date.valueOf(day))).isZero();
        // a real server name next to them is counted as usual
        String server = "K6T1_" + tag;
        UsageCounters.countServer(jdbc, day, server);
        assertThat(UsageCounters.serverAmount(jdbc, day, server)).isEqualTo(1.0);
    }

    // ================================================================ helpers

    private static LocalDate today() {
        return LocalDate.now(JAPAN);
    }

    private long member(int ageDays) {
        String email = "k6t1-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K6 Tester 1', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    /** The member's rows as "days-before-today COUNTER=amount", oldest first, then by counter. */
    private List<String> rowsOf(long userId, LocalDate day) {
        return jdbc.queryForList("""
                SELECT CONCAT(DATEDIFF(?, usage_date), ' ', counter, '=', amount) FROM usage_counters
                WHERE owner_key = ? ORDER BY usage_date, counter""", String.class, Date.valueOf(day), userId);
    }

    private void inTransaction(int isolation, Runnable body) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(isolation);
        tx.executeWithoutResult(status -> body.run());
    }

    /** Inside a transaction: this session waits at most {@code seconds} for a row lock, then back to the default. */
    private void withLockWaitTimeout(int seconds, Runnable body) {
        jdbc.execute("SET SESSION innodb_lock_wait_timeout = " + seconds);
        try {
            body.run();
        } finally {
            jdbc.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
        }
    }

    private static long millisSince(long nanoStart) {
        return (System.nanoTime() - nanoStart) / 1_000_000;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
