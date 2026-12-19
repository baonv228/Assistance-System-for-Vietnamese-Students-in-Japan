package com.sep490.vsa.feature.quest;

import com.sep490.vsa.common.security.AppUserPrincipal;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;

import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Base of the "Nhiệm vụ hằng ngày" flow tests (quest points since block K2): MySQL ({@code asvsj_quest_test}, made by Flyway on the first run),
 * MockMvc with sessions and the CSRF header, and an application clock the test sets and moves by hand
 * ({@link MovableClock}, shared by every thread).
 * <p>
 * Isolation: every test starts on a fresh, random Japan day far in the future ({@link #freshDay}), so rows left by
 * earlier runs (quests of a day) never meet it. Users, phrases and topics made through the helpers are deleted
 * afterwards (their quests, marks and point lines go with them). {@link #isolateLibrary} hides every other
 * phrase for the test (soft delete, put back afterwards), so the library is exactly what the test made.
 * <p>
 * "Câu tiếng Nhật hôm nay" (PhraseOfDayService) is computed from the PHRASE entries that existed at 00:00 Japan time
 * of the day: rows inserted or soft-deleted with the real clock ({@code DEFAULT CURRENT_TIMESTAMP}, {@code NOW()},
 * {@code Instant.now()}) count as "before 00:00" of every test day. A test that means "the editor adds or deletes an
 * entry during the day" stamps the test clock with {@link #addedNow} / {@link #deletedNow}.
 * A subclass may point at its own database with {@code @TestPropertySource(properties = "spring.datasource.url=…")}.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_quest_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(QuestTestSupport.ClockConfig.class)
public abstract class QuestTestSupport {

    public static final String CSRF = "test-csrf-token";
    public static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @TestConfiguration
    public static class ClockConfig {
        @Bean
        @Primary
        public MovableClock movableClock() {
            return new MovableClock();
        }
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected MovableClock clock;
    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    private QuestSettings questSettings;

    /**
     * The rotating quests offered from 23/11 to 30/11/2026: 2 a day of these, next to FLASH_REVIEW. Since 30/11/2026 a
     * new day is FLASH_REVIEW + LISTEN_PHRASES ({@code app.quests.rotating=LISTEN_PHRASES}, one a day).
     */
    protected static final List<String> OLD_ROTATING = List.of("LEARN_NEW", "REVIEW_LEARNING", "PHRASE_OF_DAY");

    private final List<Long> users = new ArrayList<>();
    private final List<Long> phrases = new ArrayList<>();
    private final List<String> topics = new ArrayList<>();
    /** Phrases hidden by {@link #isolateLibrary}, with the deleted_at they had (null or a time), put back afterwards. */
    private final Map<Long, Timestamp> hidden = new LinkedHashMap<>();
    private Long writer;
    private List<String> keptRotating;
    private int keptRotatingPerDay;

    @BeforeEach
    void keepRotation() {
        keptRotating = new ArrayList<>(questSettings.getRotating());
        keptRotatingPerDay = questSettings.getRotatingPerDay();
    }

    /**
     * Offers the rotation of before 30/11/2026 for this test only (put back afterwards): 2 rotating quests a day out of
     * {@code rotating}. The tests of that rotation (LEARN_NEW, REVIEW_LEARNING, PHRASE_OF_DAY, TOPIC and the interests
     * they follow) keep checking it: its code still runs on whatever the settings list, and the days it made still
     * count. FLASH_REVIEW still gets its deck, as on every day made now.
     */
    protected void offerRotation(List<String> rotating) {
        questSettings.setRotating(new ArrayList<>(rotating));
        questSettings.setRotatingPerDay(2);
    }

    /** {@link #offerRotation} of LEARN_NEW, REVIEW_LEARNING and PHRASE_OF_DAY (23/11 to 30/11/2026). */
    protected void offerOldRotation() {
        offerRotation(OLD_ROTATING);
    }

    @AfterEach
    void cleanUpQuestFixtures() {
        questSettings.setRotating(keptRotating);
        questSettings.setRotatingPerDay(keptRotatingPerDay);
        if (!hidden.isEmpty()) {
            for (Map.Entry<Long, Timestamp> e : hidden.entrySet()) {
                jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?", e.getValue(), e.getKey());
            }
            hidden.clear();
        }
        for (long id : phrases) {
            jdbc.update("DELETE FROM phrases WHERE id = ?", id);
        }
        phrases.clear();
        for (String id : topics) {
            deleteLearningTopic(id);
        }
        topics.clear();
        for (long id : users) {
            jdbc.update("DELETE FROM point_transactions WHERE user_id = ?", id);
            jdbc.update("DELETE FROM notifications WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
        writer = null;
    }

    // ---------------------------------------------------------------- time

    /** Sets the clock to noon (Japan time) of a random day between 2100 and 2400 and returns that Japan date. */
    protected LocalDate freshDay() {
        LocalDate day = LocalDate.of(2100, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 300 * 365));
        setJapanTime(day, LocalTime.NOON);
        return day;
    }

    /** Sets the clock to this Japan date and time. */
    protected void setJapanTime(LocalDate day, LocalTime time) {
        clock.set(day.atTime(time).atZone(JAPAN).toInstant());
    }

    /** The Japan date of the clock. */
    protected LocalDate japanToday() {
        return LocalDate.now(clock.withZone(JAPAN));
    }

    // ---------------------------------------------------------------- people

    /** A Member (role USER, ACTIVE) made for this test. */
    protected long member() {
        return user("USER", "ACTIVE");
    }

    protected long user(String role, String status) {
        String email = "quest-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Quest Test', ?, ?, TRUE, ?)""",
                email, role, status, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    protected void setStage(long userId, String stage) {
        jdbc.update("UPDATE users SET stage = ? WHERE id = ?", stage, userId);
    }

    /** Rank points the Member received from the daily quests (QUEST_DONE, QUEST_DAY_DONE, QUEST_STREAK lines). */
    protected int questPointsOf(long userId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(delta), 0) FROM point_transactions
                WHERE user_id = ? AND reason IN ('QUEST_DONE', 'QUEST_DAY_DONE', 'QUEST_STREAK')""", Integer.class, userId);
    }

    /** Number of the Member's point lines of one reason. */
    protected int pointLines(long userId, String reason) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = ?",
                Integer.class, userId, reason);
    }

    protected int pointsOf(long userId) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
    }

    public static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Quest Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    // ---------------------------------------------------------------- library

    /** A learning topic made for this test (code "qt" + random, a LEARNING_TOPIC row of catalog_items). */
    protected String topic(String name) {
        String id = "qt" + Long.toString(ThreadLocalRandom.current().nextLong(1L << 40), 36);
        jdbc.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', ?, ?, 'label')",
                id, name);
        topics.add(id);
        return id;
    }

    /** Links a phrase to the learning topic of this code. */
    protected void linkTopic(long phraseId, String topicCode) {
        jdbc.update("""
                INSERT INTO content_links (phrase_id, topic_id)
                SELECT ?, id FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?""", phraseId, topicCode);
    }

    /** The learning topic of this code goes, with its links (the phrases stay). */
    protected void deleteLearningTopic(String topicCode) {
        jdbc.update("""
                DELETE l FROM content_links l JOIN catalog_items t ON t.id = l.topic_id
                WHERE t.scope = 'LEARNING_TOPIC' AND t.code = ?""", topicCode);
        jdbc.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?", topicCode);
    }

    /** A phrase or word (kind PHRASE / VOCAB) of a place category (e.g. "konbini"), linked to these topics. */
    protected long phrase(String categoryId, String kind, String... topicIds) {
        String japanese = "テスト" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO phrases (category_id, kind, japanese, romaji, meaning_vi, created_by)
                VALUES (?, ?, ?, 'tesuto', 'Câu thử', ?)""", categoryId, kind, japanese, writer());
        long id = jdbc.queryForObject("SELECT id FROM phrases WHERE japanese = ?", Long.class, japanese);
        for (String topicId : topicIds) {
            linkTopic(id, topicId);
        }
        phrases.add(id);
        return id;
    }

    /** {@code count} phrases of kind PHRASE in "konbini" linked to these topics. */
    protected List<Long> phrases(int count, String... topicIds) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(phrase("konbini", "PHRASE", topicIds));
        }
        return ids;
    }

    /**
     * Hides every phrase not made by this test that could count on a test day (not deleted, or deleted after now, e.g.
     * by a killed run that soft-deleted with a far-future test clock) until the test ends, so the library, and the
     * 00:00 set of the phrase of the day, are exactly the test's own. The real time it stamps is before every test day;
     * the deleted_at each row had (null or a time) is put back afterwards. Call it before making the day's quests.
     */
    protected void isolateLibrary() {
        Timestamp now = Timestamp.from(Instant.now());
        Map<Long, Timestamp> countable = new LinkedHashMap<>();
        jdbc.query("SELECT id, deleted_at FROM phrases WHERE deleted_at IS NULL OR deleted_at > ?",
                rs -> {
                    countable.put(rs.getLong(1), rs.getTimestamp(2));
                }, now);
        for (Map.Entry<Long, Timestamp> e : countable.entrySet()) {
            if (!phrases.contains(e.getKey()) && !hidden.containsKey(e.getKey())) {
                hidden.put(e.getKey(), e.getValue());
                jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?", now, e.getKey());
            }
        }
    }

    /**
     * Stamps these phrases as added now by the test clock ("the editor adds them during the day"): they count for the
     * phrase of the day from the next day on. Returns the ids.
     */
    protected <C extends Collection<Long>> C addedNow(C ids) {
        for (long id : ids) {
            jdbc.update("UPDATE phrases SET created_at = ? WHERE id = ?", Timestamp.from(clock.instant()), id);
        }
        return ids;
    }

    /** Soft-deletes a phrase now by the test clock ("during the day"): it stays the day's phrase until the day ends. */
    protected void deletedNow(long id) {
        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?", Timestamp.from(clock.instant()), id);
    }

    /** Sets a flash card mark directly: true = "Đã thuộc", false = "Chưa thuộc", null = none (no row). */
    protected void mark(long userId, long phraseId, Boolean learned) {
        // the card's row of interactions (V42) also holds its last answer (answered_at), which stays, as the
        // answer log did when the old marks row was deleted
        if (learned == null) {
            jdbc.update("DELETE FROM interactions WHERE user_id = ? AND phrase_id = ? AND kind = 'CARD'"
                    + " AND answered_at IS NULL", userId, phraseId);
            jdbc.update("UPDATE interactions SET value = NULL WHERE user_id = ? AND phrase_id = ? AND kind = 'CARD'",
                    userId, phraseId);
        } else {
            int value = learned ? 1 : 0;
            jdbc.update("""
                    INSERT INTO interactions (user_id, phrase_id, kind, value, updated_at)
                    VALUES (?, ?, 'CARD', ?, CURRENT_TIMESTAMP)
                    ON DUPLICATE KEY UPDATE value = ?, updated_at = CURRENT_TIMESTAMP""",
                    userId, phraseId, value, value);
        }
    }

    private long writer() {
        if (writer == null) {
            writer = user("ACADEMIC_MANAGER", "ACTIVE");
        }
        return writer;
    }

    // ---------------------------------------------------------------- requests

    protected ResultActions getAs(long userId, String url) throws Exception {
        return getAs(userId, "USER", url);
    }

    protected ResultActions getAs(long userId, String role, String url) throws Exception {
        return mvc.perform(get(url).session(session(userId, role)));
    }

    protected ResultActions guestGet(String url) throws Exception {
        return mvc.perform(get(url));
    }

    protected ResultActions postAs(long userId, String url, String json) throws Exception {
        return postAs(userId, "USER", url, json);
    }

    protected ResultActions postAs(long userId, String role, String url, String json) throws Exception {
        return mvc.perform(post(url).session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(json == null ? "{}" : json));
    }

    protected ResultActions guestPost(String url, String json) throws Exception {
        return mvc.perform(post(url).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(json == null ? "{}" : json));
    }

    protected ResultActions putAs(long userId, String url, String json) throws Exception {
        return mvc.perform(put(url).session(session(userId, "USER"))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(json == null ? "{}" : json));
    }

    protected ResultActions deleteAs(long userId, String url) throws Exception {
        return mvc.perform(delete(url).session(session(userId, "USER"))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF));
    }

    /** A flash card answer through the API ({@code learned} true = "Đã thuộc"). */
    protected ResultActions flash(long userId, long phraseId, boolean learned) throws Exception {
        return postAs(userId, "/api/phrases/" + phraseId + "/flash", "{\"learned\":" + learned + "}");
    }

    protected static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Runs code in a read-write transaction (services with Propagation.MANDATORY, e.g. QuestPoints.pay). */
    protected <T> T inTransaction(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    // ---------------------------------------------------------------- clock

    /** The application clock in these tests: set and moved by hand, shared by every thread. */
    public static final class MovableClock extends Clock {

        private final AtomicReference<Instant> now;
        private final ZoneId zone;

        public MovableClock() {
            this(new AtomicReference<>(Instant.now()), ZoneOffset.UTC);
        }

        private MovableClock(AtomicReference<Instant> now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        public void set(Instant instant) {
            now.set(instant);
        }

        public void advance(Duration duration) {
            now.updateAndGet(i -> i.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MovableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
