package com.sep490.vsa.feature.place;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.place.PlaceModerationDtos.DismissRequest;
import com.sep490.vsa.feature.place.PlaceModerationDtos.MergeDecision;
import com.sep490.vsa.feature.review.ReviewRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K5, added by the independent tester: paths the implementer's tests do not reach. A "Không trùng" mark and a
 * merge of the same pair at once (both take the pair's rows lower id first, no deadlock); the Japan day of an automatic
 * pin approval written in the last second of a day (instants cut to the second, never rounded into the next day); a
 * history line whose actor's users row is gone ({@code fk_log_actor} SET NULL, where the old place history table used
 * to block the delete). Same database and context as {@link PlaceEventLogFlowTest}.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PlaceLogK5TesterFlowTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlaceMergeService merges;
    @Autowired
    private ActivityLogService logs;
    @Autowired
    private ReviewRepository reviews;
    @MockBean
    private ImageModerator moderator;

    private String word;
    private long mod;
    private double lat;
    private double lng;

    @BeforeEach
    void setUp() {
        word = "k5t" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        mod = user("MODERATOR");
        lat = 33 + ThreadLocalRandom.current().nextDouble(3);
        lng = 131 + ThreadLocalRandom.current().nextDouble(8);
    }

    @AfterEach
    void forgetOwnRows() {
        jdbc.update("DELETE FROM activity_logs WHERE description LIKE ?", "k5 tester " + word + "%");
    }

    @Test
    void aNotTheSameMarkAndAMergeOfOnePairAtOnceBothFinishWithoutDeadlock() throws Exception {
        long mod2 = user("MODERATOR");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 6; round++) {
                long a = place("Seven " + word + " " + round);
                long b = place("7-Eleven " + word + " " + round);
                // even rounds: the lower id is kept; odd rounds: the higher one (the merge's own order is reversed)
                long kept = round % 2 == 0 ? Math.min(a, b) : Math.max(a, b);
                long gone = kept == a ? b : a;
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Object>> results = new ArrayList<>();
                results.add(pool.submit((Callable<Object>) () -> {
                    start.await();
                    return merges.merge(mod, new MergeDecision(kept, gone, Map.of(), true));
                }));
                results.add(pool.submit((Callable<Object>) () -> {
                    start.await();
                    return merges.dismiss(mod2, new DismissRequest(gone, kept));
                }));
                start.countDown();
                for (Future<Object> result : results) {
                    // an exception here (deadlock 1213, lock wait timeout) fails the round
                    assertThat(result.get(60, TimeUnit.SECONDS)).as("round %d", round).isNotNull();
                }
                assertThat(jdbc.queryForObject("SELECT CONCAT(status, '>', merged_into_id) FROM places WHERE id = ?",
                        String.class, gone)).as("round %d", round).isEqualTo("MERGED>" + kept);
                assertThat(jdbc.queryForList("""
                        SELECT CONCAT(action, ':', target_id) FROM activity_logs
                        WHERE target_type = 'PLACE' AND target_id IN (?, ?) AND history_detail IS NOT NULL
                          AND action IN ('PLACE_MERGED', 'PLACE_DUPLICATE_DISMISSED')
                        ORDER BY action, target_id""", String.class, a, b))
                        .as("round %d", round)
                        .containsExactly("PLACE_DUPLICATE_DISMISSED:" + Math.min(a, b),
                                "PLACE_DUPLICATE_DISMISSED:" + Math.max(a, b),
                                "PLACE_MERGED:" + Math.min(a, b), "PLACE_MERGED:" + Math.max(a, b));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anAutomaticApprovalInTheLastSecondOfAJapanDayCountsForThatDay() {
        long member = user("USER");
        long placeId = place("Ghim " + word);
        // 2098-06-30 in Japan = [2098-06-29T15:00Z, 2098-06-30T15:00Z)
        Instant dayStart = Instant.parse("2098-06-29T15:00:00Z");
        Instant dayEnd = Instant.parse("2098-06-30T15:00:00Z");
        approve(member, placeId, "AUTO", dayStart);                                    // first second of the day
        approve(member, placeId, "AUTO", Instant.parse("2098-06-30T14:59:59.500Z"));   // MySQL would round up
        approve(member, placeId, "TOP_RANK", Instant.parse("2098-06-30T14:59:59.999Z"));
        approve(member, placeId, "AUTO", dayEnd);                                      // the next day
        // a Moderator's approval logged under the same actor id does not count (no via)
        logs.recordPlaceEvent(member, "PIN_APPROVED", placeId, Map.of("status", "PENDING"), Map.of("status", "ACTIVE"),
                Map.of("changes", List.of()), "k5 tester " + word + " moderator", Instant.parse("2098-06-30T03:00:00Z"));

        assertThat(reviews.autoApprovedBetween(member, dayStart, dayEnd)).isEqualTo(3);
        assertThat(reviews.autoApprovedBetween(member, dayEnd, dayEnd.plus(Duration.ofDays(1)))).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') FROM activity_logs
                WHERE description LIKE ? AND history_detail->>'$.via' IS NOT NULL ORDER BY id""", String.class,
                "k5 tester " + word + "%"))
                .containsExactly("2098-06-29 15:00:00", "2098-06-30 14:59:59", "2098-06-30 14:59:59",
                        "2098-06-30 15:00:00");
    }

    @Test
    void aHistoryLineWhoseActorRowIsGoneShowsTheSystem() throws Exception {
        long gone = user("MODERATOR");
        long placeId = place("Quán " + word);
        logs.recordPlaceEvent(gone, "PLACE_UPDATED", placeId, null, Map.of("changes", List.of()),
                Map.of("changes", List.of()), "k5 tester " + word + " edit", Instant.parse("2098-01-01T00:00:00Z"));
        // the old place history table's actor (NOT NULL, no cascade) blocked this delete before K5; fk_log_actor
        // sets NULL
        assertThat(jdbc.update("DELETE FROM users WHERE id = ?", gone)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT actor_id IS NULL FROM activity_logs WHERE description = ?""", Boolean.class,
                "k5 tester " + word + " edit")).isTrue();

        mvc.perform(get("/api/moderator/places/" + placeId).session(session(mod, "MODERATOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.history[0].action").value("EDITED"))
                .andExpect(jsonPath("$.data.history[0].actorName").value("Hệ thống"));
    }

    // ---------------------------------------------------------------- helpers

    private void approve(long member, long placeId, String via, Instant at) {
        logs.recordPlaceEvent(member, "PIN_APPROVED", placeId, Map.of("status", "PENDING"), Map.of("status", "ACTIVE"),
                Map.of("via", via), "k5 tester " + word + " " + via + " " + at, at);
    }

    private long place(String nameVi) {
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'konbini', ?, ?, 'TEAM', 'ACTIVE', ?)""", nameVi, lat, lng, mod);
        return jdbc.queryForObject("SELECT MAX(id) FROM places WHERE name_vi = ?", Long.class, nameVi);
    }

    private long user(String role) {
        String email = "k5tester-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K5 Tester', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K5 Tester", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
