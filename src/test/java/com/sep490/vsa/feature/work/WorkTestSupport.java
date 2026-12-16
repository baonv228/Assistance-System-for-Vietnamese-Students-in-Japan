package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Base of the "Sổ làm thêm" flow tests: their own database {@code asvsj_work_test_20261215} (Flyway creates it on the
 * first run; {@code -Dwork.test.db=<name>} picks another, {@code -Dwork.test.pool=<n>} the connection pool size), a clock set by hand (Japan Wednesday 2026-12-16 12:00 by default), members with random emails whose
 * rows are deleted after each test. Never truncates anything.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/${work.test.db:asvsj_work_test_20261215}?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=${work.test.pool:10}",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(WorkTestSupport.ClockConfig.class)
public abstract class WorkTestSupport {

    public static final String CSRF = "test-csrf-token";
    public static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    /** Wednesday; its week runs Mon 2026-12-14 – Sun 2026-12-20. */
    public static final LocalDate TODAY = LocalDate.of(2026, 12, 16);
    public static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);

    @TestConfiguration
    public static class ClockConfig {
        @Bean
        @Primary
        public MovableClock workMovableClock() {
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
    protected ObjectMapper json;

    private final List<Long> users = new ArrayList<>();

    @BeforeEach
    void setTheClock() {
        setJapanTime(TODAY, LocalTime.NOON);
    }

    @AfterEach
    void deleteWorkFixtures() {
        for (long id : users) {
            jdbc.update("DELETE FROM work_shifts WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_vacations WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_places WHERE user_id = ?", id);
            jdbc.update("DELETE FROM point_transactions WHERE user_id = ?", id);
            jdbc.update("DELETE FROM notifications WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
    }

    // ---------------------------------------------------------------- time

    protected void setJapanTime(LocalDate day, LocalTime time) {
        clock.set(day.atTime(time).atZone(JAPAN).toInstant());
    }

    protected void setJapanTime(LocalDateTime time) {
        clock.set(time.atZone(JAPAN).toInstant());
    }

    // ---------------------------------------------------------------- people

    protected long member() {
        return user("USER", "ACTIVE");
    }

    protected long user(String role, String status) {
        String email = "work-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Work Test', ?, ?, TRUE, ?)""",
                email, role, status, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    protected static MockHttpSession session(long userId, String role) {
        String home = switch (role) {
            case "ADMIN" -> "/admin";
            case "MODERATOR" -> "/moderator";
            case "ACADEMIC_MANAGER" -> "/academic";
            default -> "/";
        };
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Work Test", role, home);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    // ---------------------------------------------------------------- requests

    protected ResultActions getAs(long userId, String url) throws Exception {
        return getAs(userId, "USER", url);
    }

    protected ResultActions getAs(long userId, String role, String url) throws Exception {
        return mvc.perform(get(url).session(session(userId, role)));
    }

    protected ResultActions postAs(long userId, String url, String body) throws Exception {
        return postAs(userId, "USER", url, body);
    }

    protected ResultActions postAs(long userId, String role, String url, String body) throws Exception {
        return mvc.perform(post(url).session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body));
    }

    protected ResultActions putAs(long userId, String url, String body) throws Exception {
        return putAs(userId, "USER", url, body);
    }

    protected ResultActions putAs(long userId, String role, String url, String body) throws Exception {
        return mvc.perform(put(url).session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body));
    }

    protected ResultActions deleteAs(long userId, String url) throws Exception {
        return deleteAs(userId, "USER", url);
    }

    protected ResultActions deleteAs(long userId, String role, String url) throws Exception {
        return mvc.perform(delete(url).session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF));
    }

    protected static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    protected JsonNode tree(ResultActions result) throws Exception {
        return json.readTree(body(result));
    }

    protected static int status(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    // ---------------------------------------------------------------- fixtures through the API

    /** A place of the member (KONBINI, colour 0) through the API; its id. */
    protected long place(long userId, String name) throws Exception {
        return place(userId, name, "KONBINI");
    }

    protected long place(long userId, String name, String category) throws Exception {
        ResultActions result = postAs(userId, "/api/me/work/places",
                "{\"name\":\"" + name + "\",\"category\":\"" + category + "\",\"colorIndex\":1}");
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return tree(result).at("/data/place/id").asLong();
    }

    /** A PLANNED shift through the API; its id. Times "yyyy-MM-ddTHH:mm" Japan. */
    protected long shift(long userId, long placeId, String start, String end) throws Exception {
        return shift(userId, placeId, start, end, 0, false);
    }

    protected long shift(long userId, long placeId, String start, String end, int breakMinutes, boolean completed)
            throws Exception {
        ResultActions result = postAs(userId, "/api/me/work/shifts", shiftJson(placeId, start, end, breakMinutes,
                completed, null));
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return tree(result).at("/data/shift/id").asLong();
    }

    protected static String shiftJson(long placeId, String start, String end, int breakMinutes, boolean completed,
                                      String confirmToken) {
        return "{\"workPlaceId\":" + placeId + ",\"start\":\"" + start + "\",\"end\":\"" + end
                + "\",\"breakMinutes\":" + breakMinutes + ",\"completed\":" + completed
                + (confirmToken == null ? "" : ",\"confirmToken\":\"" + confirmToken + "\"") + "}";
    }

    /** A shift written straight into the table (no rule, no check), PLANNED or COMPLETED, Japan local times. */
    protected long insertShift(long userId, long placeId, LocalDateTime start, LocalDateTime end, String status) {
        Timestamp s = Timestamp.from(start.atZone(JAPAN).toInstant());
        Timestamp e = Timestamp.from(end.atZone(JAPAN).toInstant());
        boolean done = "COMPLETED".equals(status);
        jdbc.update("""
                INSERT INTO work_shifts (user_id, work_place_id, status, planned_start_at, planned_end_at,
                                         planned_break_minutes, actual_start_at, actual_end_at, actual_break_minutes,
                                         created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, NOW(), NOW())""",
                userId, placeId, status, s, e, done ? s : null, done ? e : null, done ? 0 : null);
        return jdbc.queryForObject("SELECT MAX(id) FROM work_shifts WHERE user_id = ?", Long.class, userId);
    }

    protected int count(String table, long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId);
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
