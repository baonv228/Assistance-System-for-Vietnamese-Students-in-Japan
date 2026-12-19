package com.sep490.vsa.feature.user;

import com.sep490.vsa.common.security.AppUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Lịch sử điểm" (UC-U10) against MySQL ({@code asvsj_test}). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PointHistoryFlowTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PointService points;
    @Autowired
    private TransactionTemplate tx;

    private long userId;

    @BeforeEach
    void setUp() {
        String email = "points-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Points Test', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    @Test
    void theHistoryListsEveryChangeNewestFirstWithItsContent() throws Exception {
        mvc.perform(get("/api/me/points").session(session())).andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES ('Quán Điểm', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', ?)""", userId);
        long place = jdbc.queryForObject("SELECT MAX(id) FROM places WHERE created_by = ?", Long.class, userId);
        jdbc.update("""
                INSERT INTO reviews (author_id, place_id, rating, content, status) VALUES (?, ?, 5, 'Ngon và rẻ lắm.', 'PUBLISHED')""",
                userId, place);
        long review = jdbc.queryForObject("SELECT id FROM reviews WHERE author_id = ?", Long.class, userId);
        tx.executeWithoutResult(s -> {
            points.add(userId, PointService.REVIEW, "REVIEW_CREATED", "REVIEW", review);
            points.add(userId, PointService.PIN_APPROVED, "PIN_APPROVED", "PLACE", place);
        });
        mvc.perform(get("/api/me/points").session(session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.points").value(25))
                .andExpect(jsonPath("$.data.items[0].reasonLabel").value("Ghim được duyệt"))
                .andExpect(jsonPath("$.data.items[0].link").value("/map?place=" + place))
                .andExpect(jsonPath("$.data.items[1].delta").value(10))
                .andExpect(jsonPath("$.data.items[1].title").value("Quán Điểm"));

        // Deleted content: the line stays, without a link
        jdbc.update("DELETE FROM reviews WHERE id = ?", review);
        mvc.perform(get("/api/me/points").session(session()))
                .andExpect(jsonPath("$.data.items[1].title").doesNotExist())
                .andExpect(jsonPath("$.data.items[1].link").doesNotExist());
    }

    @Test
    void questLinesNameTheQuestOrTheDayAndOldXuExchangesKeepOnlyTheirLabel() throws Exception {
        // Block K2: the quests pay rank points (QUEST_DONE ref the quest, QUEST_DAY_DONE / QUEST_STREAK ref the done
        // day); a line of points bought with xu before K2 (COIN_EXCHANGE, ref COIN) has nothing left to name or open
        jdbc.update("""
                INSERT INTO user_daily_quests (user_id, quest_date, code, sort_order, title, target, progress, points,
                                               completed_at)
                VALUES (?, '2026-12-10', 'FLASH_REVIEW', 1, 'Ôn 10 thẻ ghi nhớ', 10, 10, 1, NOW())""", userId);
        long quest = jdbc.queryForObject("SELECT id FROM user_daily_quests WHERE user_id = ?", Long.class, userId);
        jdbc.update("INSERT INTO user_quest_days (user_id, quest_date, all_done_at, streak) VALUES (?, '2026-12-10', NOW(), 7)",
                userId);
        long day = jdbc.queryForObject("SELECT id FROM user_quest_days WHERE user_id = ?", Long.class, userId);
        Instant at = Instant.now().minus(Duration.ofHours(1));
        String line = "INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id, created_at) VALUES (?, ?, ?, ?, ?, ?)";
        jdbc.update(line, userId, 2, "COIN_EXCHANGE", "COIN", 987_654_321L, Timestamp.from(at));
        jdbc.update(line, userId, 1, "QUEST_DONE", "QUEST", quest, Timestamp.from(at.plusSeconds(1)));
        jdbc.update(line, userId, 1, "QUEST_DAY_DONE", "QUEST_DAY", day, Timestamp.from(at.plusSeconds(2)));
        jdbc.update(line, userId, 3, "QUEST_STREAK", "QUEST_DAY", day, Timestamp.from(at.plusSeconds(3)));

        mvc.perform(get("/api/me/points").session(session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.items[0].reason").value("QUEST_STREAK"))
                .andExpect(jsonPath("$.data.items[0].reasonLabel").value("Chuỗi ngày học"))
                .andExpect(jsonPath("$.data.items[0].title").value("Học 7 ngày liên tiếp"))
                .andExpect(jsonPath("$.data.items[0].link").value("/quests"))
                .andExpect(jsonPath("$.data.items[1].reasonLabel").value("Xong mọi nhiệm vụ trong ngày"))
                .andExpect(jsonPath("$.data.items[1].title").value("Nhiệm vụ ngày 10/12"))
                .andExpect(jsonPath("$.data.items[1].link").value("/quests"))
                .andExpect(jsonPath("$.data.items[2].reasonLabel").value("Nhiệm vụ hằng ngày"))
                .andExpect(jsonPath("$.data.items[2].title").value("Ôn 10 thẻ ghi nhớ"))
                .andExpect(jsonPath("$.data.items[2].link").value("/quests"))
                .andExpect(jsonPath("$.data.items[3].reason").value("COIN_EXCHANGE"))
                .andExpect(jsonPath("$.data.items[3].reasonLabel").value("Đổi xu nhiệm vụ"))
                .andExpect(jsonPath("$.data.items[3].delta").value(2))
                .andExpect(jsonPath("$.data.items[3].title").doesNotExist())
                .andExpect(jsonPath("$.data.items[3].link").doesNotExist());
    }

    @Test
    void theTotalNeverGoesBelowZeroButTheHistoryKeepsEveryPoint() {
        tx.executeWithoutResult(s -> {
            points.add(userId, 5, "BEST_ANSWER", "COMMENT", 1L);
            points.add(userId, -20, "CONTENT_REMOVED", "BLOG", 1L);
        });
        assertThat(jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("SELECT SUM(delta) FROM point_transactions WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(-15);
    }

    private MockHttpSession session() {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u@test.local", "Points Test", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return session;
    }
}
