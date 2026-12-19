package com.sep490.vsa.feature.quest.contract;

import com.fasterxml.jackson.databind.JsonNode;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 5.9 test API, switched on (app.quests.dev-api.enabled=true) on this machine's database (3.9): what the mobile team's
 * end-to-end tests rely on to run again and again.
 */
@TestPropertySource(properties = {QaContractSupport.QA_DB, "app.quests.dev-api.enabled=true"})
class QaDevApiContractFlowTest extends QaContractSupport {

    @Test
    void deleteTodayTakesTodaysPointsBackKeepsOtherLinesAndMarksAndMakesANewSet() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        seedExchangedPoints(m, 1);
        long phraseOfDay = homePhraseId();
        JsonNode before = today(m);
        finishPayDay(m, lib);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(pointsOf(m)).as("1 bought before + 3 quests + 1 day").isEqualTo(5);

        ResultActions del = deleteAs(m, "/api/dev/quests/today");
        s.assertThat(del.andReturn().getResponse().getStatus()).as("DELETE today; body " + body(del)).isEqualTo(200);
        JsonNode wallet = json(del).path("data");
        s.assertThat(wallet.path("coins").asInt()).as("the old wallet shape, xu 0").isZero();
        s.assertThat(wallet.path("points").asInt()).isEqualTo(1);
        s.assertThat(pointsOf(m)).as("today's 4 points taken back").isEqualTo(1);
        s.assertThat(count("SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?", m))
                .as("users.points = lines").isEqualTo(pointsOf(m));
        s.assertThat(questPoints(m)).as("today's quest lines deleted").isZero();
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'COIN_EXCHANGE'", m))
                .as("points bought with xu kept").isEqualTo(1);
        s.assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'CARD' AND value = 1", m))
                .as("marks kept").isEqualTo(5);
        s.assertThat(count("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ? AND quest_date = ?", m,
                day.toString())).isZero();
        s.assertThat(homePhraseId()).as("phrase of the day unchanged").isEqualTo(phraseOfDay);

        JsonNode fresh = today(m);
        for (JsonNode q : fresh.path("quests")) {
            s.assertThat(q.path("progress").asInt()).isZero();
            s.assertThat(q.path("id").asLong()).as("a new set").isNotIn(ids(before));
        }
        s.assertThat(fresh.path("questPoints").path("thisMonth").asInt()).as("only the point bought with xu").isEqualTo(1);
        s.assertThat(fresh.path("streak").path("todayDone").asBoolean()).isFalse();
        s.assertThat(fresh.path("bonus").path("completed").asBoolean()).isFalse();

        finishPayDay(m, lib);
        s.assertThat(pointsOf(m)).as("the day can be played and paid again").isEqualTo(5);
        s.assertAll();
    }

    @Test
    void deleteTodayWithClearMonthFreesTheMonthlyCap() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        seedQuestPointsThisMonth(m, 6);
        seedExchangedPoints(m, 2);
        finishPayDay(m, lib);                         // 2 left under the cap: 2 paid
        SoftAssertions s = new SoftAssertions();
        s.assertThat(pointsOf(m)).isEqualTo(10);
        s.assertThat(today(m).path("questPoints").path("monthLeft").asInt()).isZero();

        ResultActions plain = deleteAs(m, "/api/dev/quests/today");
        s.assertThat(plain.andReturn().getResponse().getStatus()).as("DELETE today; body " + body(plain)).isEqualTo(200);
        s.assertThat(pointsOf(m)).as("only today's 2 taken back").isEqualTo(8);

        ResultActions clear = deleteAs(m, "/api/dev/quests/today?clearMonth=true");
        s.assertThat(clear.andReturn().getResponse().getStatus()).as("DELETE today clearMonth; body " + body(clear))
                .isEqualTo(200);
        s.assertThat(questPoints(m)).as("this month's quest lines deleted").isZero();
        s.assertThat(pointsOf(m)).as("the 2 bought with xu stay").isEqualTo(2);
        JsonNode t = today(m);
        s.assertThat(t.path("questPoints").path("thisMonth").asInt()).isEqualTo(2);
        s.assertThat(t.path("questPoints").path("monthLeft").asInt()).isEqualTo(8);
        finishPayDay(m, lib);
        s.assertThat(pointsOf(m)).as("a whole day paid again").isEqualTo(6);
        s.assertAll();
    }

    @Test
    void deleteTodayAfterThePointsWereTakenAwayNeverBreaks() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        finishPayDay(m, lib);
        // A Moderator removed a post meanwhile: users.points went down to 0 (PointService keeps it ≥ 0)
        jdbc.update("UPDATE users SET points = 0 WHERE id = ?", m);

        ResultActions del = deleteAs(m, "/api/dev/quests/today");
        int status = del.andReturn().getResponse().getStatus();
        SoftAssertions s = new SoftAssertions();
        s.assertThat(status).as("DELETE today when the points were already gone; body " + body(del)).isLessThan(500);
        s.assertThat(pointsOf(m)).as("never below 0").isZero();
        s.assertAll();
    }

    @Test
    void historyMakesDoneDaysForTheSeventhDayMilestone() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);

        ResultActions post = postAs(m, "/api/dev/quests/history", "{\"doneDays\":6}");
        SoftAssertions s = new SoftAssertions();
        s.assertThat(post.andReturn().getResponse().getStatus()).as("POST history; body " + body(post)).isEqualTo(200);
        s.assertThat(pointsOf(m)).as("no points for made days").isZero();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT DATE_FORMAT(quest_date, '%Y-%m-%d') AS d, streak, all_done_at FROM user_quest_days
                WHERE user_id = ? ORDER BY quest_date""", m);
        s.assertThat(rows).hasSize(6);
        for (int i = 0; i < rows.size(); i++) {
            s.assertThat(rows.get(i).get("d")).isEqualTo(day.minusDays(6 - i).toString());
            s.assertThat(((Number) rows.get(i).get("streak")).intValue()).isEqualTo(i + 1);
            s.assertThat(rows.get(i).get("all_done_at")).isNotNull();
        }
        ResultActions again = postAs(m, "/api/dev/quests/history", "{\"doneDays\":6}");
        s.assertThat(again.andReturn().getResponse().getStatus()).as("same call again (tests run again); body "
                + body(again)).isEqualTo(200);
        s.assertThat(count("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", m)).isEqualTo(6);

        JsonNode t = today(m);
        s.assertThat(t.path("streak").path("current").asInt()).isEqualTo(6);
        List<JsonNode> changes = finishPayDay(m, lib);
        JsonNode last = changes.get(changes.size() - 1);
        s.assertThat(last.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        s.assertThat(pointsOf(m)).as("3 quests + 1 day + 3 milestone").isEqualTo(7);

        ResultActions clear = postAs(m, "/api/dev/quests/history", "{\"doneDays\":0}");
        s.assertThat(clear.andReturn().getResponse().getStatus()).as("doneDays 0; body " + body(clear)).isEqualTo(200);
        s.assertThat(count("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ? AND quest_date < ?", m,
                day.toString())).as("earlier days cleared").isZero();
        JsonNode after = today(m);
        for (int i = 0; i < 6; i++) {
            s.assertThat(after.path("recentDays").path(i).path("done").asBoolean()).isFalse();
        }
        s.assertAll();
    }

    @Test
    void putTodayForcesTheSetAndRefusesWhatCannotBeDone() throws Exception {
        freshDay();
        long m = member();
        payLibrary(5, m);
        SoftAssertions s = new SoftAssertions();
        JsonNode first = today(m);
        listen(m, requireQuest(first, "PHRASE_OF_DAY").path("phrase").path("id").asLong());
        s.assertThat(pointsOf(m)).isEqualTo(1);

        ResultActions put = putAs(m, "/api/dev/quests/today", "{\"codes\":[\"FLASH_REVIEW\",\"TOPIC\",\"PHRASE_OF_DAY\"]}");
        s.assertThat(put.andReturn().getResponse().getStatus()).as("PUT today; body " + body(put)).isEqualTo(200);
        JsonNode forced = today(m);
        s.assertThat(codes(forced.path("quests"))).containsExactlyInAnyOrder("FLASH_REVIEW", "TOPIC", "PHRASE_OF_DAY");
        for (JsonNode q : forced.path("quests")) {
            s.assertThat(q.path("id").asLong()).as("old set removed like DELETE").isNotIn(ids(first));
            s.assertThat(q.path("progress").asInt()).isZero();
        }
        s.assertThat(pointsOf(m)).as("points of the old set taken back").isZero();

        for (String code : new String[]{"REVIEW_LEARNING", "LEARN_NEW", "QUIZ"}) {
            ResultActions bad = putAs(m, "/api/dev/quests/today",
                    "{\"codes\":[\"FLASH_REVIEW\",\"" + code + "\",\"TOPIC\"]}");
            JsonNode body = json(bad);
            s.assertThat(bad.andReturn().getResponse().getStatus()).as(code + " cannot be done; body " + body)
                    .isEqualTo(400);
            s.assertThat(body.toString()).as("the 400 names " + code).contains(code);
        }
        s.assertThat(ids(today(m))).as("a refused PUT leaves today's set").isEqualTo(ids(forced));
        s.assertAll();
    }

    @Test
    void putCoinsIsGone() throws Exception {
        freshDay();
        long m = member();
        ResultActions put = putAs(m, "/api/dev/coins", "{\"coins\":250}");
        SoftAssertions s = new SoftAssertions();
        s.assertThat(put.andReturn().getResponse().getStatus()).as("PUT coins (removed in K2); body " + body(put))
                .isEqualTo(404);
        s.assertThat(pointsOf(m)).isZero();
        s.assertAll();
    }

    /** "đủ cả ba trạng thái … để mọi loại nhiệm vụ đều khả thi" for user@gmail.com. */
    @Test
    void theSampleMemberCanBeGivenEveryKindOfQuest() throws Exception {
        LocalDate day = freshDay();
        Long sample = jdbc.query("SELECT id FROM users WHERE email = 'user@gmail.com'",
                rs -> rs.next() ? rs.getLong(1) : null);
        assertThat(sample).as("DevDataSeeder's user@gmail.com").isNotNull();
        try {
            SoftAssertions s = new SoftAssertions();
            int learning = count("""
                    SELECT COUNT(*) FROM interactions k JOIN phrases p ON p.id = k.phrase_id
                    WHERE k.user_id = ? AND k.kind = 'CARD' AND k.value = 0 AND p.deleted_at IS NULL""", sample);
            int learned = count("""
                    SELECT COUNT(*) FROM interactions k JOIN phrases p ON p.id = k.phrase_id
                    WHERE k.user_id = ? AND k.kind = 'CARD' AND k.value = 1 AND p.deleted_at IS NULL""", sample);
            int none = count("""
                    SELECT COUNT(*) FROM phrases p WHERE p.deleted_at IS NULL AND NOT EXISTS
                    (SELECT 1 FROM interactions k WHERE k.user_id = ? AND k.phrase_id = p.id AND k.kind = 'CARD')""",
                    sample);
            s.assertThat(learning).as("Chưa thuộc marks (REVIEW_LEARNING needs 5)").isGreaterThanOrEqualTo(5);
            s.assertThat(learned).as("Đã thuộc marks").isGreaterThanOrEqualTo(1);
            s.assertThat(none).as("entries never practised (LEARN_NEW 'new' needs 3)").isGreaterThanOrEqualTo(3);
            // The 2 quests of a day made since 30/11/2026, then the codes no longer offered (days made before)
            for (String[] codes : new String[][]{{"LISTEN_PHRASES"}, {"LEARN_NEW", "REVIEW_LEARNING"},
                    {"TOPIC", "PHRASE_OF_DAY"}}) {
                String list = java.util.Arrays.stream(codes).map(c -> ",\"" + c + "\"")
                        .collect(java.util.stream.Collectors.joining());
                ResultActions put = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/dev/quests/today").session(session(sample, "USER"))
                        .cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[\"FLASH_REVIEW\"" + list + "]}"));
                s.assertThat(put.andReturn().getResponse().getStatus()).as("PUT " + String.join("+", codes) + "; body "
                        + body(put)).isEqualTo(200);
            }
            s.assertAll();
        } finally {
            jdbc.update("""
                    DELETE t FROM point_transactions t JOIN user_daily_quests q ON q.id = t.quest_reward_ref
                    WHERE t.user_id = ? AND t.reason = 'QUEST_DONE' AND q.user_id = ? AND q.quest_date = ?""",
                    sample, sample, day.toString());
            jdbc.update("DELETE FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", sample, day.toString());
        }
    }

    private static List<Long> ids(JsonNode today) {
        List<Long> ids = new java.util.ArrayList<>();
        today.path("quests").forEach(q -> ids.add(q.path("id").asLong()));
        return ids;
    }
}
