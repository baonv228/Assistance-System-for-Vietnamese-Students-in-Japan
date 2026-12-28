package com.sep490.vsa.common.usage;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static com.sep490.vsa.common.usage.UsageCounters.ASSISTANT_DOCUMENTS;
import static com.sep490.vsa.common.usage.UsageCounters.ASSISTANT_QUESTIONS;
import static com.sep490.vsa.common.usage.UsageCounters.DAY;
import static com.sep490.vsa.common.usage.UsageCounters.PINS;
import static com.sep490.vsa.common.usage.UsageCounters.POSTS;
import static com.sep490.vsa.common.usage.UsageCounters.VIDEOS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Block K6 of the database refactor: the keys, CHECKs and foreign key of {@code usage_counters} (V40), what
 * {@link UsageCounters} does with them, and its lock rules, on the project's own database
 * {@code asvsj_k6_test_20261217} (Flyway builds it on the first run). Rows are scoped by the members each test makes
 * and by server counter names starting with "K6T_" (deleted after each test).
 * <p>
 * Spring maps MySQL 1062 to {@link DuplicateKeyException} and 1452 to {@link DataIntegrityViolationException}; a CHECK
 * (3819) comes as some other {@link DataAccessException}, so those tests assert the constraint's name.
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
class UsageCountersFlowTest {

    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    private static final String CSRF = "test-csrf-token";
    private static final String INSERT = """
            INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES (?, ?, ?, ?, ?)""";
    /** MySQL "Lock wait timeout exceeded". */
    private static final int LOCK_WAIT_TIMEOUT = 1205;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;
    /** The assistant's search and model: no index is built and no test reaches Gemini. */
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
        jdbc.update("DELETE FROM usage_counters WHERE owner_key = 0 AND counter LIKE 'K6T\\_%'");
    }

    // ================================================================ keys, CHECKs, foreign key

    @Test
    void thePrimaryKeyHoldsOneRowPerDayOwnerAndCounterCaseIgnored() {
        long u = member(30);
        Date day = Date.valueOf(today());
        jdbc.update(INSERT, day, u, u, DAY, 0);
        assertThatThrownBy(() -> jdbc.update(INSERT, day, u, u, DAY, 0)).isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("PRIMARY");
        // utf8mb4_0900_ai_ci: 'day' is the same counter
        assertThatThrownBy(() -> jdbc.update(INSERT, day, u, u, "day", 0)).isInstanceOf(DuplicateKeyException.class);
        String server = server("A");
        jdbc.update(INSERT, day, 0, null, server, 1);
        assertThatThrownBy(() -> jdbc.update(INSERT, day, 0, null, server, 1))
                .isInstanceOf(DuplicateKeyException.class);
        // another day, another member, another counter: new rows
        jdbc.update(INSERT, Date.valueOf(today().minusDays(1)), u, u, DAY, 0);
        long v = member(30);
        jdbc.update(INSERT, day, v, v, DAY, 0);
        jdbc.update(INSERT, day, u, u, POSTS, 1);
        assertThat(rows(u)).isEqualTo(3);
    }

    @Test
    void ownerKeyIsTheMemberOrZeroForTheServer() {
        long u = member(30);
        Date day = Date.valueOf(today());
        assertCheck("ck_ucnt_owner", day, 0, u, POSTS, 1);          // a member row with the server's key
        assertCheck("ck_ucnt_owner", day, u + 1, u, POSTS, 1);      // with another member's key
        assertCheck("ck_ucnt_owner", day, 5, null, server("B"), 1);  // a server row with a member's key
        jdbc.update(INSERT, day, u, u, POSTS, 1);
        jdbc.update(INSERT, day, 0, null, server("B"), 1);
    }

    @Test
    void amountsAreNeverNegative() {
        long u = member(30);
        Date day = Date.valueOf(today());
        assertCheck("ck_ucnt_amount", day, u, u, POSTS, -1);
        jdbc.update(INSERT, day, u, u, POSTS, 0);
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE usage_counters SET amount = amount - 1 WHERE usage_date = ? AND owner_key = ? AND counter = ?""",
                day, u, POSTS)).isInstanceOf(DataAccessException.class).hasMessageContaining("ck_ucnt_amount");
        assertThat(amount(u, today(), POSTS)).isZero();
    }

    @Test
    void memberCountersNeedAMemberAndServerCountersMustNotHaveOne() {
        long u = member(30);
        Date day = Date.valueOf(today());
        assertCheck("ck_ucnt_member_counter", day, 0, null, POSTS, 3);
        assertCheck("ck_ucnt_member_counter", day, 0, null, "posts", 3);
        assertCheck("ck_ucnt_member_counter", day, 0, null, DAY, 0);
        assertCheck("ck_ucnt_member_counter", day, u, u, "GEMINI_GENERATE", 1);
        assertCheck("ck_ucnt_member_counter", day, u, u, server("C"), 1);
        for (String counter : List.of(DAY, POSTS, PINS, VIDEOS, ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS)) {
            jdbc.update(INSERT, day, u, u, counter, 0);
        }
        assertThat(rows(u)).isEqualTo(6);
    }

    @Test
    void theForeignKeyRefusesAnUnknownMemberAndDeletingTheMemberDeletesItsRows() {
        long unknown = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1000 FROM users", Long.class);
        Date day = Date.valueOf(today());
        assertThatThrownBy(() -> jdbc.update(INSERT, day, unknown, unknown, POSTS, 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_ucnt_user");

        long u = member(30);
        UsageCounters.lockDayAndCounters(jdbc, u, today(), PINS, POSTS, VIDEOS);
        UsageCounters.add(jdbc, u, today(), ASSISTANT_QUESTIONS, 2);
        UsageCounters.countServer(jdbc, today(), server("D"));
        assertThat(rows(u)).isEqualTo(5);
        jdbc.update("DELETE FROM users WHERE id = ?", u);           // ON DELETE CASCADE (the app never does this)
        assertThat(rows(u)).isZero();
        assertThat(UsageCounters.serverAmount(jdbc, today(), server("D"))).isEqualTo(1.0);
    }

    // ================================================================ the helper

    @Test
    void lockDayMakesOneDayRowAndLockDayAndCountersMakesTheCountersAtZero() {
        long u = member(1);
        LocalDate day = today();
        UsageCounters.lockDay(jdbc, u, day);
        UsageCounters.lockDay(jdbc, u, day);
        assertThat(jdbc.queryForList("SELECT CONCAT(counter, '=', amount) FROM usage_counters WHERE owner_key = ?",
                String.class, u)).containsExactly("DAY=0");

        Map<String, Integer> counters = UsageCounters.lockDayAndCounters(jdbc, u, day, VIDEOS, POSTS, PINS);
        assertThat(counters).containsExactly(Map.entry(PINS, 0), Map.entry(POSTS, 0), Map.entry(VIDEOS, 0));
        assertThat(rows(u)).isEqualTo(4);

        UsageCounters.add(jdbc, u, day, POSTS, 1);
        UsageCounters.add(jdbc, u, day, VIDEOS, 1);
        UsageCounters.add(jdbc, u, day, VIDEOS, 1);
        assertThat(UsageCounters.read(jdbc, u, day, POSTS, VIDEOS, PINS))
                .containsExactly(Map.entry(PINS, 0), Map.entry(POSTS, 1), Map.entry(VIDEOS, 2));
        // a counter of another day reads 0 and makes nothing
        assertThat(UsageCounters.read(jdbc, u, day.minusDays(1), POSTS)).containsExactly(Map.entry(POSTS, 0));
        assertThat(rows(u)).isEqualTo(4);
    }

    @Test
    void addNeverGoesBelowZeroAndAddingZeroMakesNoRow() {
        long u = member(1);
        LocalDate day = today();
        UsageCounters.add(jdbc, u, day, PINS, 0);
        assertThat(rows(u)).isZero();
        UsageCounters.add(jdbc, u, day, PINS, -5);              // a new row starts at 0
        assertThat(amount(u, day, PINS)).isZero();
        UsageCounters.add(jdbc, u, day, PINS, 2);
        UsageCounters.add(jdbc, u, day, PINS, -5);
        assertThat(amount(u, day, PINS)).isZero();
    }

    @Test
    void adjustChangesOnlyARowThatExists() {
        long u = member(1);
        LocalDate day = today();
        UsageCounters.adjust(jdbc, u, day, ASSISTANT_QUESTIONS, 1);
        assertThat(rows(u)).isZero();
        UsageCounters.lockOwnCounters(jdbc, u, day, ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS);
        assertThat(jdbc.queryForList("SELECT counter FROM usage_counters WHERE owner_key = ? ORDER BY counter",
                String.class, u)).containsExactly(ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS);   // no DAY row
        UsageCounters.adjust(jdbc, u, day, ASSISTANT_QUESTIONS, 1);
        UsageCounters.adjust(jdbc, u, day, ASSISTANT_QUESTIONS, -1);
        UsageCounters.adjust(jdbc, u, day, ASSISTANT_QUESTIONS, -1);
        assertThat(amount(u, day, ASSISTANT_QUESTIONS)).isZero();
        UsageCounters.adjust(jdbc, u, day, ASSISTANT_DOCUMENTS, 1);
        assertThat(UsageCounters.read(jdbc, u, day, ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS))
                .containsExactly(Map.entry(ASSISTANT_DOCUMENTS, 1), Map.entry(ASSISTANT_QUESTIONS, 0));
    }

    @Test
    void serverCountersCountRequestsPerDay() {
        LocalDate day = today();
        String name = server("E");
        assertThat(UsageCounters.serverAmount(jdbc, day, name)).isZero();
        UsageCounters.countServer(jdbc, day, name);
        UsageCounters.countServer(jdbc, day, name);
        UsageCounters.countServer(jdbc, day.minusDays(1), name);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(owner_key, '/', IFNULL(user_id, 'null'), '/', amount) FROM usage_counters
                WHERE usage_date = ? AND counter = ?""", String.class, Date.valueOf(day), name)).isEqualTo("0/null/2");
        assertThat(UsageCounters.serverAmount(jdbc, day, name)).isEqualTo(2.0);
        assertThat(UsageCounters.serverTotals(jdbc)).containsEntry(name, 3L);
        assertThat(UsageCounters.serverTotals(jdbc).keySet()).doesNotContain(DAY, POSTS);
    }

    @Test
    void theHelperRefusesCountersOfTheOtherKind() {
        LocalDate day = today();
        assertThatThrownBy(() -> UsageCounters.countServer(jdbc, day, "posts"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UsageCounters.add(jdbc, 1, day, "GEMINI_GENERATE", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UsageCounters.read(jdbc, 1, day, POSTS, POSTS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UsageCounters.lockOwnCounters(jdbc, 1, day))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteMemberAndDeleteBeforeTakeOnlyTheNamedCounters() {
        long u = member(30);
        long other = member(30);
        LocalDate day = today();
        for (long member : new long[] {u, other}) {
            UsageCounters.lockDayAndCounters(jdbc, member, day, POSTS);
            UsageCounters.add(jdbc, member, day, POSTS, 1);
            UsageCounters.add(jdbc, member, day, ASSISTANT_QUESTIONS, 3);
            UsageCounters.add(jdbc, member, day.minusDays(1), ASSISTANT_DOCUMENTS, 1);
        }
        assertThat(UsageCounters.deleteMember(jdbc, u, ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT counter FROM usage_counters WHERE owner_key = ? ORDER BY counter",
                String.class, u)).containsExactly(DAY, POSTS);
        assertThat(rows(other)).isEqualTo(4);

        // 61 and 59 days ago: the clean-up of the assistant's counters keeps the member's DAY / POSTS rows
        LocalDate old = day.minusDays(61);
        UsageCounters.lockDayAndCounters(jdbc, other, old, POSTS);
        UsageCounters.add(jdbc, other, old, POSTS, 2);
        UsageCounters.add(jdbc, other, old, ASSISTANT_QUESTIONS, 4);
        UsageCounters.add(jdbc, other, day.minusDays(59), ASSISTANT_QUESTIONS, 5);
        UsageCounters.deleteBefore(jdbc, day.minusDays(60), ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS);
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(DATEDIFF(?, usage_date), ' ', counter) FROM usage_counters WHERE owner_key = ?
                ORDER BY usage_date, counter""", String.class, Date.valueOf(day), other))
                .containsExactly("61 DAY", "61 POSTS", "59 ASSISTANT_QUESTIONS", "1 ASSISTANT_DOCUMENTS",
                        "0 ASSISTANT_QUESTIONS", "0 DAY", "0 POSTS");
    }

    // ================================================================ locks

    @Test
    void anotherMemberNeverWaitsAndTheSameMemberWaitsForTheDayRow() throws Exception {
        long a = member(1);
        long b = member(1);                                   // its keys sit right after a's
        LocalDate day = today();
        CountDownLatch locked = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
            UsageCounters.lockDayAndCounters(jdbc, a, day, PINS, POSTS, VIDEOS);
            locked.countDown();
            sleep(3000);
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> withLockWaitTimeout(2, () -> {
            UsageCounters.lockDayAndCounters(jdbc, b, day, PINS, POSTS, VIDEOS);
            UsageCounters.add(jdbc, b, day, POSTS, 1);
        }));
        assertThat(millisSince(start)).isLessThan(1000);

        start = System.nanoTime();
        Throwable waited = catchThrowable(() -> inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ,
                () -> withLockWaitTimeout(2, () -> UsageCounters.lockDay(jdbc, a, day))));
        assertThat(millisSince(start)).isGreaterThanOrEqualTo(1500);
        if (waited != null) {
            assertThat(errorCode(waited)).isEqualTo(LOCK_WAIT_TIMEOUT);
        }
        holder.get(10, TimeUnit.SECONDS);
        assertThat(amount(b, day, POSTS)).isEqualTo(1);
    }

    /** Exam 5a: "Xóa tài khoản" deletes the assistant's counters without waiting for a post that holds DAY. */
    @Test
    void deletingTheAssistantCountersNeverWaitsForTheDayRow() throws Exception {
        LocalDate day = today();
        for (boolean withAssistantRows : new boolean[] {false, true}) {
            long u = member(1);
            if (withAssistantRows) {
                UsageCounters.add(jdbc, u, day, ASSISTANT_QUESTIONS, 2);
                UsageCounters.add(jdbc, u, day.minusDays(1), ASSISTANT_DOCUMENTS, 1);
            }
            CountDownLatch locked = new CountDownLatch(1);
            Future<?> holder = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
                UsageCounters.lockDayAndCounters(jdbc, u, day, PINS, POSTS, VIDEOS);
                locked.countDown();
                sleep(3000);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            int[] deleted = new int[1];
            inTransaction(TransactionDefinition.ISOLATION_READ_COMMITTED, () -> withLockWaitTimeout(2,
                    () -> deleted[0] = UsageCounters.deleteMember(jdbc, u, ASSISTANT_DOCUMENTS, ASSISTANT_QUESTIONS)));
            assertThat(millisSince(start)).as("with assistant rows: %s", withAssistantRows).isLessThan(1000);
            assertThat(deleted[0]).isEqualTo(withAssistantRows ? 2 : 0);
            holder.get(10, TimeUnit.SECONDS);
            assertThat(jdbc.queryForList("SELECT counter FROM usage_counters WHERE owner_key = ? ORDER BY counter",
                    String.class, u)).containsExactly(DAY, PINS, POSTS, VIDEOS);
        }
    }

    /** Exam 5b: a post and a review of a new account share POSTS; with one left, exactly one goes through. */
    @Test
    void aPostAndAReviewSentTogetherShareTheLastPostOfTheDay() throws Exception {
        long u = member(1);
        int limit = setting("posts_per_day", 3);
        jdbc.update(INSERT, Date.valueOf(today()), u, u, POSTS, limit - 1);
        long topic = jdbc.queryForObject(
                "SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE", Long.class);
        long place = place(member(30));
        List<Integer> statuses = together(
                () -> send(post("/api/blogs"), u, "{\"title\":\"Bài thử K6 " + tag + "\",\"content\":\"Mình ghi lại "
                        + "kinh nghiệm làm thẻ cư trú ở phường.\",\"topicIds\":[" + topic + "],\"placeIds\":[]}"),
                () -> send(post("/api/reviews"), u, "{\"placeId\":" + place + ",\"rating\":5,"
                        + "\"content\":\"Quán sạch sẽ, nhân viên dễ thương.\"}"));
        assertThat(statuses).containsExactlyInAnyOrder(200, 429);
        assertThat(amount(u, today(), POSTS)).isEqualTo(limit);
    }

    /** Exam 5c: with one pin left today, two pins sent together: one goes through. */
    @Test
    void twoPinsSentTogetherShareTheLastPinOfTheDay() throws Exception {
        long u = member(1);
        int limit = setting("pins_per_day", 2);
        jdbc.update(INSERT, Date.valueOf(today()), u, u, PINS, limit - 1);
        double lat = 33 + ThreadLocalRandom.current().nextDouble(3);
        double lng = 131 + ThreadLocalRandom.current().nextDouble(5);
        List<Integer> statuses = together(
                () -> send(post("/api/map/pins"), u, pin("Hana " + tag, lat, lng)),
                () -> send(post("/api/map/pins"), u, pin("Mori " + tag, lat + 0.05, lng + 0.05)));
        assertThat(statuses).containsExactlyInAnyOrder(200, 429);
        assertThat(amount(u, today(), PINS)).isEqualTo(limit);
    }

    /**
     * The assistant (users row, then its own counters) and a post (DAY, then the users row for points) of one member at
     * the same moment, 20 times: both always finish, no deadlock.
     */
    @Test
    void anAssistantQuestionAndAPostOfOneMemberNeverDeadlock() throws Exception {
        long u = member(30);
        long topic = jdbc.queryForObject(
                "SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE", Long.class);
        for (int i = 0; i < 20; i++) {
            int round = i;
            // The posts before count as written a day earlier: a member writes 5 a day at most
            jdbc.update("UPDATE blogs SET created_at = created_at - INTERVAL 1 DAY WHERE author_id = ?", u);
            List<Integer> statuses = together(
                    () -> send(post("/api/me/assistant/ask"), u,
                            "{\"conversationId\":null,\"question\":\"Thủ tục gia hạn visa du học cần giấy tờ gì?\"}"),
                    () -> send(post("/api/blogs"), u, "{\"title\":\"Bài thử K6 " + tag + " " + round + "\","
                            + "\"content\":\"Mình ghi lại kinh nghiệm đi làm thêm.\",\"topicIds\":[" + topic + "],"
                            + "\"placeIds\":[]}"));
            assertThat(statuses).as("round %s", round).containsExactly(200, 200);
        }
        assertThat(amount(u, today(), ASSISTANT_QUESTIONS)).isEqualTo(20);
        assertThat(amount(u, today(), POSTS)).isEqualTo(20);
    }

    // ================================================================ helpers

    private static LocalDate today() {
        return LocalDate.now(JAPAN);
    }

    /** A server counter name of this test ("K6T_…", deleted after the test). */
    private String server(String suffix) {
        return "K6T_" + tag + "_" + suffix;
    }

    private long member(int ageDays) {
        String email = "k6-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K6 Test', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long place(long createdBy) {
        double lat = 33 + ThreadLocalRandom.current().nextDouble(3);
        double lng = 131 + ThreadLocalRandom.current().nextDouble(5);
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", "Quán K6 " + tag, lat, lng, createdBy);
        return jdbc.queryForObject("SELECT id FROM places WHERE name_vi = ?", Long.class, "Quán K6 " + tag);
    }

    private static String pin(String nameEn, double lat, double lng) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + ",\"nameEn\":\"" + nameEn + "\",\"categoryId\":\"food\","
                + "\"rating\":5,\"content\":\"Cơm nhà làm, chủ quán dễ thương.\",\"confirmDuplicate\":true}";
    }

    private int setting(String key, int fallback) {
        List<String> values = jdbc.queryForList("SELECT setting_value FROM system_settings WHERE setting_key = ?",
                String.class, key);
        return values.isEmpty() ? fallback : Integer.parseInt(values.get(0).trim());
    }

    private int send(MockHttpServletRequestBuilder request, long userId, String json) throws Exception {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K6 Test", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return mvc.perform(request.session(session).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn().getResponse().getStatus();
    }

    /** Runs the requests released together on their own threads; their HTTP statuses in the order given. */
    @SafeVarargs
    private List<Integer> together(Callable<Integer>... requests) throws Exception {
        CyclicBarrier start = new CyclicBarrier(requests.length);
        List<Future<Integer>> running = new ArrayList<>();
        for (Callable<Integer> request : requests) {
            running.add(pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : running) {
            statuses.add(f.get(60, TimeUnit.SECONDS));
        }
        return statuses;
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

    private void assertCheck(String check, Object... args) {
        assertThatThrownBy(() -> jdbc.update(INSERT, args)).as(check).isInstanceOf(DataAccessException.class)
                .isNotInstanceOf(DuplicateKeyException.class).hasMessageContaining(check);
    }

    private int rows(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM usage_counters WHERE user_id = ?", Integer.class, userId);
    }

    private int amount(long userId, LocalDate day, String counter) {
        List<Integer> amounts = jdbc.queryForList("""
                SELECT amount FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter = ?""",
                Integer.class, Date.valueOf(day), userId, counter);
        return amounts.isEmpty() ? 0 : amounts.get(0);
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

    private static int errorCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e.getErrorCode();
            }
        }
        return -1;
    }
}
