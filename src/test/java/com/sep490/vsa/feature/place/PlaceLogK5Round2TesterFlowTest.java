package com.sep490.vsa.feature.place;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ImageModerator;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Block K5, independent tester (round 2), against MySQL ({@code asvsj_test}):
 * <ul>
 *   <li>the daily cap of "Duyệt ghim tự động" now counts PIN_APPROVED rows of {@code activity_logs}; two pins of one
 *       member sent at the same moment never put more than {@code pin_auto_per_day} pins on the map, and every pin
 *       that was saved has exactly one PIN_CREATED line (a request that failed leaves none);</li>
 *   <li>{@code ck_log_history} refuses a JSON null and JSON scalars as history_detail (only objects are history).</li>
 * </ul>
 * Two pins of one member at the same moment often end in a MySQL deadlock for one of them (code of before K5, see the
 * K5-test-1 report): the test accepts that outcome and checks what was written.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PlaceLogK5Round2TesterFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final int ROUNDS = 6;
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ContentFilter contentFilter;
    @MockBean
    private ImageModerator moderator;

    private String word;

    @BeforeEach
    void setUp() {
        word = "k5r2" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    /** Back to the V23 values, as PinFlowTest does, so no other test sees the cap of 1. */
    @AfterEach
    void resetAutoApproval() {
        setting("pin_auto_approve", "1");
        setting("pin_auto_min_points", "100");
        setting("pin_auto_per_day", "3");
        jdbc.update("DELETE FROM activity_logs WHERE action = 'K5R2_CHECK' AND description = ?", word);
    }

    @Test
    void twoPinsOfOneMemberSentTogetherNeverPassTheDailyCapAndEachSavedPinHasOneCreatedLine() throws Exception {
        setting("pin_auto_approve", "1");
        setting("pin_auto_min_points", "100");
        setting("pin_auto_per_day", "1");
        int failed = 0;
        for (int round = 0; round < ROUNDS; round++) {
            long member = member();
            // the keyword list is read from the database again inside each pin's transaction, before the member's row is
            // locked: with one snapshot for the whole transaction both pins then passed the cap (fixed in PinService)
            contentFilter.keywordsChanged();
            List<String> answers = together(member, round);
            List<String> saved = answers.stream().filter(a -> a.contains("\"placeId\"")).toList();
            failed += answers.size() - saved.size();
            int r = round;
            answers.stream().filter(a -> a.startsWith("failed: ")).forEach(a ->
                    System.out.println("K5R2 round " + r + " " + a.substring(0, Math.min(a.length(), 300))));

            assertThat(saved).as("round %d: %s", round, answers).isNotEmpty();
            long approved = saved.stream().filter(a -> a.contains("\"approved\":true")).count();
            assertThat(approved).as("round %d: pins on the map at once (%s)", round, answers).isEqualTo(1);
            assertThat(count("""
                    SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = 'PIN_APPROVED'
                      AND target_type = 'PLACE' AND history_detail->>'$.via' = 'AUTO'""", member))
                    .as("round %d: PIN_APPROVED rows", round).isEqualTo(1);
            assertThat(count("""
                    SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = 'PIN_CREATED' AND actor_role = 'USER'
                      AND target_type = 'PLACE' AND history_detail = JSON_OBJECT('source', 'USER', 'via', 'PIN')""", member))
                    .as("round %d: PIN_CREATED rows", round).isEqualTo(saved.size());
            assertThat(count("SELECT COUNT(*) FROM places WHERE created_by = ?", member))
                    .as("round %d: pins stored", round).isEqualTo(saved.size());
            assertThat(count("SELECT COUNT(*) FROM places WHERE created_by = ? AND status = 'ACTIVE'", member))
                    .as("round %d: pins on the map", round).isEqualTo(1);
            // every log row of the member's pins points at one of them
            assertThat(count("""
                    SELECT COUNT(*) FROM activity_logs l WHERE l.actor_id = ? AND l.target_type = 'PLACE'
                      AND NOT EXISTS (SELECT 1 FROM places p WHERE p.id = l.target_id AND p.created_by = l.actor_id)""",
                    member)).as("round %d: rows of no stored pin", round).isZero();
        }
        System.out.println("K5R2 pins sent together: " + failed + " of " + (2 * ROUNDS) + " requests failed");
    }

    @Test
    void theHistoryCheckRefusesJsonNullAndScalars() {
        String log = "INSERT INTO activity_logs (action, target_type, target_id, history_detail, description) "
                + "VALUES ('K5R2_CHECK', 'PLACE', 1, ?, ?)";
        for (String value : List.of("null", "\"x\"", "3", "true")) {
            Throwable failure = catchThrowable(() -> jdbc.update(log, value, word));
            assertThat(sqlCode(failure)).as(value).isEqualTo(CHECK_VIOLATED);
            assertThat(failure).as(value).hasMessageContaining("ck_log_history");
        }
        jdbc.update(log, "{}", word);
        assertThat(count("SELECT COUNT(*) FROM activity_logs WHERE action = 'K5R2_CHECK' AND description = ?", word))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    /** Two pins of one member, far apart (no "Có thể trùng"), sent at the same moment; a failed one answers its error. */
    private List<String> together(long member, int round) throws Exception {
        double lat = 33 + ThreadLocalRandom.current().nextDouble(2);
        double lng = 131 + ThreadLocalRandom.current().nextDouble(6);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> sent = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String json = "{\"lat\":" + (lat + i * 0.05) + ",\"lng\":" + (lng + i * 0.05) + ",\"nameEn\":\""
                        + word + " r" + round + " p" + i + "\",\"categoryId\":\"food\",\"rating\":5,"
                        + "\"content\":\"Cơm nhà làm, chủ quán dễ thương.\",\"confirmDuplicate\":false}";
                sent.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/api/map/pins").cookie(new Cookie("XSRF-TOKEN", CSRF))
                                    .header("X-XSRF-TOKEN", CSRF).session(session(member))
                                    .contentType(MediaType.APPLICATION_JSON).content(json))
                            .andReturn().getResponse().getContentAsString();
                }));
            }
            start.countDown();
            List<String> answers = new ArrayList<>();
            for (Future<String> f : sent) {
                try {
                    answers.add(f.get(60, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    answers.add("failed: " + e.getCause());
                }
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }

    private static int sqlCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e.getErrorCode();
            }
        }
        return -1;
    }

    private void setting(String key, String value) {
        jdbc.update("""
                INSERT INTO system_settings (setting_key, setting_value) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)""", key, value);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** An account of 30 days (no new-account limit) with the points the rule asks for. */
    private long member() {
        String email = "k5r2-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, points, created_at)
                VALUES (?, 'K5 Round 2 Tester', 'USER', 'ACTIVE', TRUE, 100, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpSession session(long userId) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K5 Round 2 Tester", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return session;
    }
}
