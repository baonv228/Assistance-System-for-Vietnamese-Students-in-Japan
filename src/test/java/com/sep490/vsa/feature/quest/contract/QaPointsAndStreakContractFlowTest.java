package com.sep490.vsa.feature.quest.contract;

import com.fasterxml.jackson.databind.JsonNode;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDate;
import java.util.List;

/**
 * 3.4 the rank points of the quests and their monthly cap (block K2: +1 a quest, +1 the day, +3 every 7th day in a
 * row, at most 10 a Japan month with the points bought with xu that month), 3.6 streak and its milestones, 5.8 the
 * milestone notification. The xu keys of the contract stay and are 0.
 */
@TestPropertySource(properties = QaContractSupport.QA_DB)
class QaPointsAndStreakContractFlowTest extends QaContractSupport {

    @Test
    void theMonthlyCapLimitsQuestAndBonusPointsButQuestsStillComplete() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        seedQuestPointsThisMonth(m, 8);

        JsonNode t0 = today(m);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(t0.path("questPoints").path("thisMonth").asInt()).as("quest points received this month")
                .isEqualTo(8);
        s.assertThat(t0.path("questPoints").path("monthLeft").asInt()).isEqualTo(2);
        s.assertThat(t0.path("coinsToday").asInt()).as("xu keys stay 0").isZero();

        List<JsonNode> changes = finishPayDay(m, lib);
        JsonNode listen = changes.get(0);
        s.assertThat(codes(listen.path("justCompleted"))).containsExactly("PHRASE_OF_DAY");
        s.assertThat(listen.path("justCompleted").path(0).path("points").asInt()).isEqualTo(1);
        s.assertThat(listen.path("pointsAwarded").asInt()).isEqualTo(1);
        s.assertThat(listen.path("questPoints").path("monthLeft").asInt()).isEqualTo(1);
        s.assertThat(listen.path("wallet").path("points").asInt()).isEqualTo(9);

        JsonNode last = changes.get(changes.size() - 1);
        s.assertThat(codes(last.path("justCompleted"))).containsExactlyInAnyOrder("FLASH_REVIEW", "TOPIC");
        int paidLast = 0;
        for (JsonNode j : last.path("justCompleted")) {
            paidLast += j.path("points").asInt();
        }
        s.assertThat(paidLast).as("only 1 left under the cap for the two quests").isEqualTo(1);
        s.assertThat(last.path("bonusJustCompleted").asBoolean()).isTrue();
        s.assertThat(last.path("bonusPoints").asInt()).as("bonus over the cap").isZero();
        s.assertThat(last.path("pointsAwarded").asInt()).isEqualTo(1);
        s.assertThat(last.path("questPoints").path("thisMonth").asInt()).isEqualTo(10);
        s.assertThat(last.path("questPoints").path("monthLeft").asInt()).isZero();
        s.assertThat(last.path("wallet").path("points").asInt()).isEqualTo(10);
        s.assertThat(last.path("streak").path("todayDone").asBoolean()).isTrue();

        JsonNode t = today(m);
        s.assertThat(requireQuest(t, "PHRASE_OF_DAY").path("points").asInt()).isEqualTo(1);
        s.assertThat(requireQuest(t, "FLASH_REVIEW").path("points").asInt()
                + requireQuest(t, "TOPIC").path("points").asInt()).isEqualTo(1);
        for (JsonNode q : t.path("quests")) {
            s.assertThat(q.path("completed").asBoolean()).as(q.path("code") + " completed").isTrue();
            s.assertThat(q.path("coins").asInt()).as(q.path("code") + " coins").isZero();
        }
        s.assertThat(t.path("bonus").path("completed").asBoolean()).isTrue();
        s.assertThat(t.path("bonus").path("points").asInt()).isZero();
        s.assertThat(t.path("streak").path("todayDone").asBoolean()).isTrue();
        s.assertThat(pointsOf(m)).isEqualTo(10);
        s.assertThat(count("SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?", m))
                .as("users.points follows the lines").isEqualTo(pointsOf(m));
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_DAY_DONE'", m))
                .as("a bonus of 0 writes no line").isZero();
        s.assertAll();
    }

    @Test
    void pointsBoughtWithXuThisMonthFillTheCap() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        seedExchangedPoints(m, 10);

        List<JsonNode> changes = finishPayDay(m, lib);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(changes.stream().mapToInt(c -> c.path("pointsAwarded").asInt()).sum()).isZero();
        JsonNode t = today(m);
        for (JsonNode q : t.path("quests")) {
            s.assertThat(q.path("completed").asBoolean()).as(q.path("code") + " completed").isTrue();
            s.assertThat(q.path("points").asInt()).isZero();
        }
        s.assertThat(t.path("bonus").path("completed").asBoolean()).isTrue();
        s.assertThat(t.path("questPoints").path("thisMonth").asInt()).isEqualTo(10);
        s.assertThat(questPoints(m)).isZero();
        s.assertThat(pointsOf(m)).isEqualTo(10);
        s.assertAll();
    }

    @Test
    void theSeventhDayPaysTheMilestoneOnceInsideTheCapAndNotifies() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        for (int k = 1; k <= 6; k++) {
            seedDoneDay(m, day.minusDays(7 - k), k);
        }

        JsonNode t0 = today(m);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(t0.path("streak").path("current").asInt()).as("today not done yet: run up to yesterday")
                .isEqualTo(6);
        s.assertThat(t0.path("streak").path("best").asInt()).isEqualTo(6);
        s.assertThat(t0.path("streak").path("todayDone").asBoolean()).isFalse();
        s.assertThat(t0.path("streak").path("milestonePoints").asInt()).isEqualTo(3);
        s.assertThat(t0.path("streak").path("milestoneCoins").asInt()).isZero();
        for (int i = 0; i < 6; i++) {
            s.assertThat(t0.path("recentDays").path(i).path("done").asBoolean()).as("recentDays[" + i + "]").isTrue();
        }
        s.assertThat(t0.path("recentDays").path(6).path("done").asBoolean()).isFalse();

        List<JsonNode> changes = finishPayDay(m, lib);
        JsonNode last = changes.get(changes.size() - 1);
        s.assertThat(last.path("bonusJustCompleted").asBoolean()).isTrue();
        s.assertThat(last.path("streak").path("current").asInt()).isEqualTo(7);
        s.assertThat(last.path("streak").path("todayDone").asBoolean()).isTrue();
        s.assertThat(last.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        s.assertThat(last.path("streakMilestone").path("points").asInt()).isEqualTo(3);
        s.assertThat(last.path("streakMilestone").path("coins").asInt()).isZero();
        s.assertThat(last.path("pointsAwarded").asInt()).as("1 + 1 + bonus 1 + milestone 3").isEqualTo(6);
        s.assertThat(last.path("questPoints").path("thisMonth").asInt()).as("the milestone counts toward the cap")
                .isEqualTo(7);
        s.assertThat(last.path("wallet").path("points").asInt()).isEqualTo(7);
        s.assertThat(changes.stream().mapToInt(c -> c.path("pointsAwarded").asInt()).sum()).isEqualTo(7);
        s.assertThat(changes.stream().filter(c -> !c.path("streakMilestone").isNull()).count())
                .as("milestone reached once").isEqualTo(1);

        JsonNode t = today(m);
        s.assertThat(t.path("streak").path("current").asInt()).isEqualTo(7);
        s.assertThat(t.path("streak").path("best").asInt()).isEqualTo(7);
        s.assertThat(t.path("streak").path("todayDone").asBoolean()).isTrue();
        s.assertThat(t.path("questPoints").path("thisMonth").asInt()).isEqualTo(7);
        for (int i = 0; i < 7; i++) {
            s.assertThat(t.path("recentDays").path(i).path("done").asBoolean()).as("recentDays[" + i + "]").isTrue();
        }
        s.assertThat(jdbc.queryForObject("SELECT streak FROM user_quest_days WHERE user_id = ? AND quest_date = ?",
                Integer.class, m, day.toString())).isEqualTo(7);

        JsonNode streakLine = null;
        for (JsonNode line : ok(getAs(m, "/api/me/points")).path("items")) {
            if ("QUEST_STREAK".equals(line.path("reason").asText())) {
                s.assertThat(streakLine).as("one QUEST_STREAK line").isNull();
                streakLine = line;
            }
        }
        s.assertThat(streakLine).as("QUEST_STREAK line in /api/me/points").isNotNull();
        if (streakLine != null) {
            s.assertThat(streakLine.path("delta").asInt()).isEqualTo(3);
            s.assertThat(streakLine.path("reasonLabel").asText()).isEqualTo("Chuỗi ngày học");
            s.assertThat(streakLine.path("title").asText()).isEqualTo("Học 7 ngày liên tiếp");
            s.assertThat(streakLine.path("link").asText()).isEqualTo("/quests");
        }

        List<JsonNode> notes = notifications(m, "QUEST_STREAK");
        s.assertThat(notes).as("exactly one QUEST_STREAK notification").hasSize(1);
        if (!notes.isEmpty()) {
            s.assertThat(notes.get(0).path("content").asText()).isEqualTo("Bạn đã học 7 ngày liên tiếp. +3 điểm.");
            s.assertThat(notes.get(0).path("link").asText()).isEqualTo("/quests");
        }

        // Nothing more that day.
        JsonNode again = answer(m, lib.get(0), false).path("quests");
        s.assertThat(again.path("pointsAwarded").asInt()).isZero();
        s.assertThat(again.path("streakMilestone").isNull()).isTrue();
        clock.advance(GAP);
        JsonNode relisten = listen(m, requireQuest(t, "PHRASE_OF_DAY").path("phrase").path("id").asLong());
        s.assertThat(relisten.path("pointsAwarded").asInt()).isZero();
        s.assertThat(relisten.path("streakMilestone").isNull()).isTrue();
        today(m);
        s.assertThat(pointsOf(m)).isEqualTo(7);
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_STREAK'", m))
                .isEqualTo(1);
        s.assertThat(notifications(m, "QUEST_STREAK")).hasSize(1);
        s.assertAll();
    }

    @Test
    void theFourteenthDayIsAMilestoneToo() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        for (int k = 1; k <= 13; k++) {
            seedDoneDay(m, day.minusDays(14 - k), k);
        }

        List<JsonNode> changes = finishPayDay(m, lib);
        JsonNode last = changes.get(changes.size() - 1);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(last.path("streak").path("current").asInt()).isEqualTo(14);
        s.assertThat(last.path("streakMilestone").path("days").asInt()).isEqualTo(14);
        s.assertThat(last.path("streakMilestone").path("points").asInt()).isEqualTo(3);
        List<String> titles = new java.util.ArrayList<>();
        for (JsonNode line : ok(getAs(m, "/api/me/points")).path("items")) {
            if ("QUEST_STREAK".equals(line.path("reason").asText())) {
                titles.add(line.path("title").asText());
            }
        }
        s.assertThat(titles).containsExactly("Học 14 ngày liên tiếp");
        List<JsonNode> notes = notifications(m, "QUEST_STREAK");
        s.assertThat(notes).hasSize(1);
        if (!notes.isEmpty()) {
            s.assertThat(notes.get(0).path("content").asText()).isEqualTo("Bạn đã học 14 ngày liên tiếp. +3 điểm.");
        }
        s.assertAll();
    }

    @Test
    void aMilestoneOverTheCapIsStillNotifiedWithoutPoints() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        for (int k = 1; k <= 6; k++) {
            seedDoneDay(m, day.minusDays(7 - k), k);
        }
        seedQuestPointsThisMonth(m, 10);

        List<JsonNode> changes = finishPayDay(m, lib);
        JsonNode last = changes.get(changes.size() - 1);
        SoftAssertions s = new SoftAssertions();
        s.assertThat(last.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        s.assertThat(last.path("streakMilestone").path("points").asInt()).isZero();
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_STREAK'", m))
                .isZero();
        List<JsonNode> notes = notifications(m, "QUEST_STREAK");
        s.assertThat(notes).hasSize(1);
        if (!notes.isEmpty()) {
            s.assertThat(notes.get(0).path("content").asText()).isEqualTo("Bạn đã học 7 ngày liên tiếp.");
        }
        s.assertAll();
    }

    @Test
    void streakInItsThreeCases() throws Exception {
        LocalDate day = freshDay();
        long kept = member();      // done yesterday and the day before, best run 12 long ago
        long missed = member();    // last done the day before yesterday, after a run of 6
        seedDoneDay(kept, day.minusDays(30), 12);
        seedDoneDay(kept, day.minusDays(2), 1);
        seedDoneDay(kept, day.minusDays(1), 2);
        seedDoneDay(missed, day.minusDays(3), 5);
        seedDoneDay(missed, day.minusDays(2), 6);
        List<Long> lib = payLibrary(5, kept, missed);

        SoftAssertions s = new SoftAssertions();
        JsonNode homeKept = ok(getAs(kept, "/api/me/home")).path("quests");
        s.assertThat(homeKept.path("generated").asBoolean()).isFalse();
        s.assertThat(homeKept.path("streak").asInt()).as("Home streak before the quests are made").isEqualTo(2);
        s.assertThat(homeKept.path("todayDone").asBoolean()).isFalse();
        s.assertThat(ok(getAs(missed, "/api/me/home")).path("quests").path("streak").asInt()).isZero();

        JsonNode tk = today(kept);
        s.assertThat(tk.path("streak").path("current").asInt()).as("today not done, yesterday done").isEqualTo(2);
        s.assertThat(tk.path("streak").path("best").asInt()).isEqualTo(12);
        s.assertThat(tk.path("streak").path("todayDone").asBoolean()).isFalse();
        boolean[] expected = {false, false, false, false, true, true, false};
        for (int i = 0; i < 7; i++) {
            s.assertThat(tk.path("recentDays").path(i).path("done").asBoolean())
                    .as("recentDays[" + i + "] " + tk.path("recentDays").path(i).path("date")).isEqualTo(expected[i]);
        }
        JsonNode tm = today(missed);
        s.assertThat(tm.path("streak").path("current").asInt()).as("yesterday and today not done").isZero();
        s.assertThat(tm.path("streak").path("best").asInt()).isEqualTo(6);

        List<JsonNode> keptChanges = finishPayDay(kept, lib);
        JsonNode lastKept = keptChanges.get(keptChanges.size() - 1);
        s.assertThat(lastKept.path("streak").path("current").asInt()).isEqualTo(3);
        s.assertThat(lastKept.path("streakMilestone").isNull()).isTrue();
        tk = today(kept);
        s.assertThat(tk.path("streak").path("current").asInt()).as("today done").isEqualTo(3);
        s.assertThat(tk.path("streak").path("best").asInt()).isEqualTo(12);
        s.assertThat(tk.path("streak").path("todayDone").asBoolean()).isTrue();
        s.assertThat(jdbc.queryForObject("SELECT streak FROM user_quest_days WHERE user_id = ? AND quest_date = ?",
                Integer.class, kept, day.toString())).isEqualTo(3);
        s.assertThat(ok(getAs(kept, "/api/me/home")).path("quests").path("streak").asInt()).isEqualTo(3);

        List<JsonNode> missedChanges = finishPayDay(missed, lib);
        JsonNode lastMissed = missedChanges.get(missedChanges.size() - 1);
        s.assertThat(lastMissed.path("streak").path("current").asInt()).as("a new run after a missed day")
                .isEqualTo(1);
        s.assertThat(lastMissed.path("streakMilestone").isNull()).isTrue();
        tm = today(missed);
        s.assertThat(tm.path("streak").path("current").asInt()).isEqualTo(1);
        s.assertThat(tm.path("streak").path("best").asInt()).isEqualTo(6);
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id IN (?, ?) AND reason = 'QUEST_STREAK'",
                kept, missed)).isZero();
        s.assertAll();
    }
}
