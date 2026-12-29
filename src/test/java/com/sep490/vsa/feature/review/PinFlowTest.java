package com.sep490.vsa.feature.review;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.place.ExternalPlaces;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Cắm ghim" (UC-U19) and "Báo đã đóng cửa" (UC-U20) against MySQL ({@code asvsj_test}). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PinFlowTest {

    private static final String CSRF = "test-csrf-token";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private ExternalPlaces map;
    @MockBean
    private ImageModerator moderator;

    private String word;
    private long author;
    private double lat;
    private double lng;

    @BeforeEach
    void setUp() {
        word = "pn" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        author = user(30);
        lat = 33 + ThreadLocalRandom.current().nextDouble(3);
        lng = 131 + ThreadLocalRandom.current().nextDouble(8);
        when(map.engine()).thenReturn("OSM");
        when(map.enabled()).thenReturn(true);
    }

    @Test
    void aPinIsAPendingPlaceWithItsFirstReview() throws Exception {
        int before = points(author);
        String body = send(author, pin("Hana " + word, false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã gửi ghim kèm review. Chờ Moderator duyệt."))
                .andReturn().getResponse().getContentAsString();
        long placeId = Long.parseLong(body.replaceAll(".*\"placeId\":(\\d+).*", "$1"));
        assertThat(jdbc.queryForObject("SELECT CONCAT(source, '/', status, '/', name_vi) FROM places WHERE id = ?",
                String.class, placeId)).isEqualTo("USER/PENDING/Hana " + word);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE place_id = ? AND status = 'PUBLISHED'",
                Integer.class, placeId)).isEqualTo(1);
        // The pin's first history line: a PIN_CREATED row of the member in activity_logs (block K5)
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs WHERE target_type = 'PLACE' AND target_id = ? AND action = 'PIN_CREATED'
                  AND history_detail IS NOT NULL AND actor_id = ? AND actor_role = 'USER'""",
                Integer.class, placeId, author)).isEqualTo(1);
        assertThat(points(author)).isEqualTo(before + 10);

        // Only its author sees it; its first review cannot be deleted on its own
        mvc.perform(get("/api/map/places/" + placeId).session(session(author))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        mvc.perform(get("/api/map/places/" + placeId).session(session(user(30)))).andExpect(status().isNotFound());
        long reviewId = jdbc.queryForObject("SELECT id FROM reviews WHERE place_id = ?", Long.class, placeId);
        mvc.perform(withCsrf(delete("/api/reviews/" + reviewId)).session(session(author)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void checksNamesCategoryAndFirstReview() throws Exception {
        send(author, "{\"lat\":" + lat + ",\"lng\":" + lng + ",\"content\":\"ngắn\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.names").exists())
                .andExpect(jsonPath("$.data.categoryId").value("Hãy chọn danh mục."))
                .andExpect(jsonPath("$.data.rating").value("Hãy chấm sao cho review đầu tiên."))
                .andExpect(jsonPath("$.data.content").value("Review đầu tiên cần ít nhất 10 ký tự."));
        send(author, "{\"nameEn\":\"No position\",\"categoryId\":\"food\",\"rating\":4,"
                + "\"content\":\"Quán nhỏ nhưng ngon.\"}")
                .andExpect(jsonPath("$.data.position").value("Hãy bấm lên bản đồ để đặt vị trí."));
    }

    @Test
    void aSimilarNameCloseByNeedsConfirmation() throws Exception {
        jdbc.update("""
                INSERT INTO places (name_vi, name_en, category_id, lat, lng, source, status, created_by)
                VALUES (?, ?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""",
                "Quán Mori " + word, "Mori " + word, lat + 0.0005, lng, author);
        mvc.perform(get("/api/map/pins/duplicates").param("lat", String.valueOf(lat)).param("lng", String.valueOf(lng))
                        .param("names", "mori " + word.toUpperCase(Locale.ROOT)))
                .andExpect(jsonPath("$.data[*].name", hasItem("Quán Mori " + word)))
                .andExpect(jsonPath("$.data[0].distance").value(56));
        send(author, pin("Mori " + word, false)).andExpect(status().isConflict());
        send(author, pin("Mori " + word, true)).andExpect(status().isOk());
    }

    @Test
    void newAccountsPinTwiceADay() throws Exception {
        long fresh = user(1);
        jdbc.update("INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) "
                + "VALUES (?, ?, ?, 'PINS', 2) ON DUPLICATE KEY UPDATE amount = 2",
                java.sql.Date.valueOf(LocalDate.now(ZoneId.of("Asia/Tokyo"))), fresh, fresh);
        send(fresh, pin("Third " + word, false)).andExpect(status().isTooManyRequests());
    }

    @Test
    void closedReportsCountOncePerUserUntilTheModerator() throws Exception {
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'konbini', ?, ?, 'OSM', 'ACTIVE', ?)""", "Konbini " + word, lat, lng, author);
        long place = jdbc.queryForObject("SELECT id FROM places WHERE name_vi = ?", Long.class, "Konbini " + word);
        String closed = "{\"kind\":\"CLOSED\",\"note\":\"Tiệm đã dọn đi.\"}";
        for (int i = 1; i <= 4; i++) {
            report(place, user(30), closed)
                    .andExpect(jsonPath("$.data.count").value(i)).andExpect(jsonPath("$.data.queued").value(false));
        }
        long fifth = user(30);
        report(place, fifth, "{\"kind\":\"CLOSED\",\"note\":\"  \"}").andExpect(status().isBadRequest());   // a reason
        report(place, fifth, closed)
                .andExpect(jsonPath("$.data.count").value(5)).andExpect(jsonPath("$.data.queued").value(true));
        report(place, fifth, closed).andExpect(status().isConflict());
        // "Sai thông tin" is a second kind: one more report of the same member, queued from the first one
        report(place, fifth, "{\"kind\":\"WRONG_INFO\",\"note\":\"Ghim nằm sai bên kia đường.\"}")
                .andExpect(jsonPath("$.data.count").value(1)).andExpect(jsonPath("$.data.queued").value(true));
        mvc.perform(get("/api/map/places/" + place).session(session(fifth)))
                .andExpect(jsonPath("$.data.reportedClosed").value(true))
                .andExpect(jsonPath("$.data.reportedWrong").value(true))
                .andExpect(jsonPath("$.data.closed").value(false));      // only a Moderator sets the label
    }

    private ResultActions report(long place, long userId, String json) throws Exception {
        return mvc.perform(withCsrf(post("/api/map/places/" + place + "/report")).session(session(userId))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** The Moderators' "Duyệt ghim tự động" back to the V23 values, so no other test sees what one test set. */
    @AfterEach
    void resetAutoApproval() {
        setting("pin_auto_approve", "1");
        setting("pin_auto_min_points", "100");
        setting("pin_auto_per_day", "3");
    }

    private void setting(String key, String value) {
        jdbc.update("""
                INSERT INTO system_settings (setting_key, setting_value) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)""", key, value);
    }

    @Test
    void theModeratorsRuleDecidesWhichPinsGoOnTheMapAtOnce() throws Exception {
        setting("pin_auto_min_points", "300");
        jdbc.update("UPDATE users SET points = 299 WHERE id = ?", author);
        mvc.perform(get("/api/map/pins/compose").session(session(author)))
                .andExpect(jsonPath("$.data.noApprovalNeeded").value(false));
        jdbc.update("UPDATE users SET points = 300 WHERE id = ?", author);
        mvc.perform(get("/api/map/pins/compose").session(session(author)))
                .andExpect(jsonPath("$.data.noApprovalNeeded").value(true));
        setting("pin_auto_approve", "0");                       // switched off: everyone waits
        mvc.perform(get("/api/map/pins/compose").session(session(author)))
                .andExpect(jsonPath("$.data.noApprovalNeeded").value(false));
        setting("pin_auto_approve", "1");

        String body = send(author, pin("Tin cậy " + word, false)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Ghim đã lên bản đồ. +15 điểm."))
                .andExpect(jsonPath("$.data.approved").value(true))
                .andReturn().getResponse().getContentAsString();
        long placeId = Long.parseLong(body.replaceAll(".*\"placeId\":(\\d+).*", "$1"));
        assertThat(jdbc.queryForObject("SELECT status FROM places WHERE id = ?", String.class, placeId)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT reviewed_by FROM places WHERE id = ?", Long.class, placeId)).isNull();
        assertThat(points(author)).isEqualTo(300 + 10 + 15);      // the first review and the approved pin
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs WHERE target_type = 'PLACE' AND target_id = ? AND action = 'PIN_APPROVED'
                  AND JSON_UNQUOTE(JSON_EXTRACT(history_detail, '$.via')) = 'AUTO'""",
                Integer.class, placeId)).isEqualTo(1);
        // Everyone sees it; not in the Moderator's queue
        mvc.perform(get("/api/map/places/" + placeId).session(session(user(30)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // Past the "Có thể trùng" warning a Moderator still looks, even for the top rank
        String second = send(author, pin("Tin cậy " + word, true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approved").value(false))
                .andExpect(jsonPath("$.message").value("Đã gửi ghim kèm review. Chờ Moderator duyệt."))
                .andReturn().getResponse().getContentAsString();
        long waiting = Long.parseLong(second.replaceAll(".*\"placeId\":(\\d+).*", "$1"));
        assertThat(jdbc.queryForObject("SELECT status FROM places WHERE id = ?", String.class, waiting)).isEqualTo("PENDING");
    }

    @Test
    void onlyThatManyPinsOfOneMemberADayGoOnTheMapAtOnce() throws Exception {
        setting("pin_auto_per_day", "1");
        jdbc.update("UPDATE users SET points = 100 WHERE id = ?", author);
        send(author, pin("Một " + word, false)).andExpect(jsonPath("$.data.approved").value(true));
        lat += 0.01;                                              // far from the first one: no "Có thể trùng"
        send(author, pin("Hai " + word, false)).andExpect(jsonPath("$.data.approved").value(false));
        mvc.perform(get("/api/map/pins/compose").session(session(author)))
                .andExpect(jsonPath("$.data.noApprovalNeeded").value(false));
    }

    @Test
    void theModeratorSetsTheRuleAndEveryChangeIsLogged() throws Exception {
        long moderator = moderator();
        MockHttpSession mod = staffSession(moderator, "MODERATOR");
        mvc.perform(get("/api/moderator/pin-settings").session(mod)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoApprove").value(true))
                .andExpect(jsonPath("$.data.minPoints").value(100))
                .andExpect(jsonPath("$.data.perDay").value(3))
                .andExpect(jsonPath("$.data.ranks").isNotEmpty());
        mvc.perform(withCsrf(put("/api/moderator/pin-settings")).session(mod).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoApprove\":true,\"minPoints\":-1,\"perDay\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.minPoints").exists())
                .andExpect(jsonPath("$.data.perDay").exists());
        long logsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = 'SETTING_UPDATE'",
                Long.class, moderator);
        mvc.perform(withCsrf(put("/api/moderator/pin-settings")).session(mod).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoApprove\":false,\"minPoints\":50,\"perDay\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoApprove").value(false))
                .andExpect(jsonPath("$.data.minPoints").value(50));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = 'SETTING_UPDATE'",
                Long.class, moderator)).isEqualTo(logsBefore + 2);       // perDay was unchanged: not logged
        // the Admin reads the settings by the names of the settings page, not by their keys
        assertThat(jdbc.queryForList("SELECT description FROM activity_logs WHERE actor_id = ? AND action = 'SETTING_UPDATE' "
                + "ORDER BY id DESC LIMIT 2", String.class, moderator))
                .allSatisfy(text -> assertThat(text).startsWith("Đổi cài đặt “").doesNotContain("pin_auto"))
                .anySatisfy(text -> assertThat(text).endsWith("”: 100 → 50"));
        mvc.perform(get("/api/moderator/pin-settings").session(session(author))).andExpect(status().isForbidden());
    }

    @Test
    void aPinOutsideJapanIsRefused() throws Exception {
        lat = 21.0278;
        lng = 105.8342;
        send(author, pin("Hanoi " + UUID.randomUUID(), false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(com.sep490.vsa.feature.area.AreaService.NOT_IN_JAPAN));
    }

    // ---------------------------------------------------------------- helpers

    private String pin(String nameEn, boolean confirm) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + ",\"nameEn\":\"" + nameEn + "\",\"categoryId\":\"food\","
                + "\"rating\":5,\"content\":\"Cơm nhà làm, chủ quán dễ thương.\",\"confirmDuplicate\":" + confirm + "}";
    }

    private ResultActions send(long userId, String json) throws Exception {
        return mvc.perform(withCsrf(post("/api/map/pins")).session(session(userId))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int points(long userId) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
    }

    private long user(int ageDays) {
        String email = "pin-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Pin Test', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        return request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }

    private static MockHttpSession session(long userId) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Pin Test", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return session;
    }

    private static MockHttpSession staffSession(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "s" + userId + "@test.local", "Staff Test", role, "/moderator");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    private long moderator() {
        String email = "pin-mod-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed)
                VALUES (?, 'Pin Mod', 'MODERATOR', 'ACTIVE', TRUE)""", email);
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }
}
