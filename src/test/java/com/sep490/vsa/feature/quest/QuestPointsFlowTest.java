package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The rank points of the quests (block K2, V36): +1 per completed quest, +1 when the day is done, +3 every 7th day in
 * a row, paid in the same transaction as {@code point_transactions} lines (QUEST_DONE ref QUEST = the quest,
 * QUEST_DAY_DONE / QUEST_STREAK ref QUEST_DAY = the done day), at most 10 a Japan month together with the points
 * bought with xu that month (COIN_EXCHANGE). What passes the cap is not paid and writes no line; the quest still
 * completes. The xu keys of the JSON stay at 0.
 */
class QuestPointsFlowTest extends QuestFlowSupport {

    /** One entry: FLASH_REVIEW and LEARN_NEW with target 1 and PHRASE_OF_DAY on that entry. */
    private long tinyDay(long user) {
        long only = phrases(1).get(0);
        force(user, "FLASH_REVIEW", "LEARN_NEW", "PHRASE_OF_DAY");
        return only;
    }

    /** A reference id no real quest or day has, for lines written by hand. */
    private static long foreignRef() {
        return 8_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);
    }

    @Test
    void completedQuestsAndTheDayPayRankPointsAndTheXuKeysStayZero() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long user = member();
        long only = tinyDay(user);
        long listened = quest(today(user), "PHRASE_OF_DAY").path("phrase").path("id").asLong();

        JsonNode flash = whole(flash(user, only, true).andExpect(status().isOk()));
        assertThat(flash.path("message").asText()).isEqualTo("Đã lưu: Đã thuộc."
                + " Xong nhiệm vụ “Ôn 1 thẻ ghi nhớ” · +1 điểm. Xong nhiệm vụ “Thuộc 1 mục mới” · +1 điểm.");
        JsonNode change = flash.path("data").path("quests");
        assertThat(change.path("justCompleted")).hasSize(2);
        change.path("justCompleted").forEach(q -> {
            assertThat(q.path("points").asInt()).isEqualTo(1);
            assertThat(q.path("coins").asInt()).isZero();
        });
        assertThat(change.path("bonusJustCompleted").asBoolean()).isFalse();
        assertThat(change.path("pointsAwarded").asInt()).isEqualTo(2);
        assertThat(change.path("bonusPoints").asInt()).isZero();
        assertThat(change.path("coinsAwarded").asInt()).isZero();
        assertThat(change.path("coinsToday").asInt()).isZero();
        assertThat(change.path("dailyCap").asInt()).isZero();
        assertThat(change.path("wallet").path("coins").asInt()).isZero();
        assertThat(change.path("wallet").path("points").asInt()).isEqualTo(2);
        assertThat(change.path("questPoints").path("thisMonth").asInt()).isEqualTo(2);
        assertThat(change.path("questPoints").path("monthCap").asInt()).isEqualTo(10);
        assertThat(change.path("questPoints").path("monthLeft").asInt()).isEqualTo(8);

        next();
        JsonNode listen = whole(listen(user, listened).andExpect(status().isOk()));
        assertThat(listen.path("message").asText())
                .isEqualTo("Đã ghi nhận. Xong nhiệm vụ “Nghe câu tiếng Nhật hôm nay” · +1 điểm.");
        JsonNode last = listen.path("data");
        assertThat(last.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(last.path("bonusPoints").asInt()).isEqualTo(1);
        assertThat(last.path("bonusCoins").asInt()).isZero();
        assertThat(last.path("pointsAwarded").asInt()).isEqualTo(2);
        assertThat(last.path("wallet").path("points").asInt()).isEqualTo(4);
        assertThat(last.path("streak").path("current").asInt()).isEqualTo(1);
        assertThat(last.path("streak").path("todayDone").asBoolean()).isTrue();
        assertThat(last.path("streakMilestone").isNull()).isTrue();

        JsonNode today = today(user);
        today.path("quests").forEach(q -> {
            assertThat(q.path("completed").asBoolean()).isTrue();
            assertThat(q.path("points").asInt()).isEqualTo(1);
            assertThat(q.path("coins").asInt()).isZero();
            assertThat(q.path("progress").asInt()).isEqualTo(q.path("target").asInt());
        });
        assertThat(today.path("bonus").path("points").asInt()).isEqualTo(1);
        assertThat(today.path("bonus").path("coins").asInt()).isZero();
        assertThat(today.path("bonus").path("completed").asBoolean()).isTrue();
        assertThat(today.path("streak").path("milestonePoints").asInt()).isEqualTo(3);
        assertThat(today.path("streak").path("milestoneCoins").asInt()).isZero();
        assertThat(today.path("coinsToday").asInt()).isZero();
        assertThat(today.path("dailyCap").asInt()).isZero();
        assertThat(today.path("questPoints").path("thisMonth").asInt()).isEqualTo(4);
        assertThat(today.path("questPoints").path("monthLeft").asInt()).isEqualTo(6);
        assertThat(today.path("questPoints").path("monthResetAt").asText())
                .isEqualTo(day.withDayOfMonth(1).plusMonths(1).atStartOfDay(JAPAN).toInstant().toString());

        // The lines: one QUEST_DONE per quest (ref = the quest), one QUEST_DAY_DONE for the day (ref = the done day)
        Map<String, Long> questIds = new HashMap<>();
        today.path("quests").forEach(q -> questIds.put(q.path("code").asText(), q.path("id").asLong()));
        List<Map<String, Object>> lines = jdbc.queryForList("""
                SELECT delta, reason, ref_type, ref_id, quest_reward_ref FROM point_transactions
                WHERE user_id = ? ORDER BY id""", user);
        assertThat(lines).hasSize(4);
        for (Map<String, Object> line : lines.subList(0, 3)) {
            assertThat(line.get("reason")).isEqualTo(QuestPoints.QUEST_DONE);
            assertThat(line.get("delta")).isEqualTo(1);
            assertThat(line.get("ref_type")).isEqualTo("QUEST");
            assertThat(line.get("quest_reward_ref")).isEqualTo(line.get("ref_id"));
        }
        assertThat(lines.subList(0, 3).stream().map(l -> ((Number) l.get("ref_id")).longValue()).toList())
                .containsExactlyInAnyOrderElementsOf(questIds.values());
        long dayId = jdbc.queryForObject("SELECT id FROM user_quest_days WHERE user_id = ? AND quest_date = ?",
                Long.class, user, Date.valueOf(day));
        assertThat(lines.get(3).get("reason")).isEqualTo(QuestPoints.QUEST_DAY_DONE);
        assertThat(lines.get(3).get("delta")).isEqualTo(1);
        assertThat(lines.get(3).get("ref_type")).isEqualTo("QUEST_DAY");
        assertThat(((Number) lines.get(3).get("ref_id")).longValue()).isEqualTo(dayId);
        assertThat(pointsOf(user)).isEqualTo(4);
        assertThat(questPointsOf(user)).isEqualTo(4);
        // The quest rows keep what they paid
        assertThat(rows("SELECT COALESCE(SUM(points), 0) FROM user_daily_quests WHERE user_id = ?", user)).isEqualTo(3);

        // "Lịch sử điểm": the quest's title, "Nhiệm vụ ngày dd/MM", each leading to /quests
        JsonNode history = data(getAs(user, "/api/me/points").andExpect(status().isOk()));
        assertThat(history.path("total").asInt()).isEqualTo(4);
        assertThat(history.path("points").asInt()).isEqualTo(4);
        List<String> titles = new ArrayList<>();
        history.path("items").forEach(item -> {
            titles.add(item.path("title").asText());
            assertThat(item.path("link").asText()).isEqualTo("/quests");
        });
        assertThat(titles).containsExactlyInAnyOrder("Ôn 1 thẻ ghi nhớ", "Thuộc 1 mục mới",
                "Nghe câu tiếng Nhật hôm nay", "Nhiệm vụ ngày " + day.format(DateTimeFormatter.ofPattern("dd/MM")));
        assertThat(history.path("items").get(0).path("reason").asText()).isEqualTo("QUEST_DAY_DONE");
        assertThat(history.path("items").get(0).path("reasonLabel").asText()).isEqualTo("Xong mọi nhiệm vụ trong ngày");
        assertThat(history.path("items").get(1).path("reasonLabel").asText()).isEqualTo("Nhiệm vụ hằng ngày");
    }

    @Test
    void theMonthlyCapLimitsQuestPointsAndTheBonusButQuestsStillComplete() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        // 9 quest points received earlier this Japan month
        seedPointLine(user, 9, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, foreignRef());
        long only = tinyDay(user);
        long listened = quest(today(user), "PHRASE_OF_DAY").path("phrase").path("id").asLong();

        JsonNode flash = whole(flash(user, only, true).andExpect(status().isOk()));
        // The second quest got nothing: its note names no points ("+0" is never said)
        assertThat(flash.path("message").asText()).isEqualTo("Đã lưu: Đã thuộc."
                + " Xong nhiệm vụ “Ôn 1 thẻ ghi nhớ” · +1 điểm. Xong nhiệm vụ “Thuộc 1 mục mới”.");
        JsonNode change = flash.path("data").path("quests");
        List<Integer> paid = new ArrayList<>();
        change.path("justCompleted").forEach(q -> paid.add(q.path("points").asInt()));
        assertThat(paid).containsExactly(1, 0);
        assertThat(change.path("pointsAwarded").asInt()).isEqualTo(1);
        assertThat(change.path("questPoints").path("monthLeft").asInt()).isZero();

        next();
        JsonNode last = data(listen(user, listened).andExpect(status().isOk()));
        assertThat(last.path("justCompleted").get(0).path("points").asInt()).isZero();
        assertThat(last.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(last.path("bonusPoints").asInt()).isZero();
        assertThat(last.path("pointsAwarded").asInt()).isZero();

        JsonNode today = today(user);
        List<Integer> points = new ArrayList<>();
        today.path("quests").forEach(q -> {
            assertThat(q.path("completed").asBoolean()).isTrue();
            points.add(q.path("points").asInt());
        });
        assertThat(points).containsExactlyInAnyOrder(1, 0, 0);
        assertThat(today.path("bonus").path("points").asInt()).isZero();
        assertThat(today.path("bonus").path("completed").asBoolean()).isTrue();
        assertThat(today.path("questPoints").path("thisMonth").asInt()).isEqualTo(10);
        assertThat(today.path("questPoints").path("monthLeft").asInt()).isZero();
        // Nothing paid is not written: the earlier 9 and the 1
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id = ?", user)).isEqualTo(2);
        assertThat(pointsOf(user)).isEqualTo(10);
        assertThat(rows("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ? AND all_done_at IS NOT NULL", user))
                .isEqualTo(1);
    }

    @Test
    void pointsBoughtWithXuThisMonthCountTowardTheCap() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        // The month of the deploy: 10 points received from "Đổi" before K2 (COIN_EXCHANGE, ref COIN)
        seedPointLine(user, 10, "COIN_EXCHANGE", "COIN", foreignRef());
        long only = phrases(1).get(0);
        force(user, "FLASH_REVIEW");

        JsonNode change = answer(user, only, true).path("quests");

        assertThat(change.path("justCompleted").get(0).path("points").asInt()).isZero();
        assertThat(change.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(change.path("bonusPoints").asInt()).isZero();
        assertThat(change.path("pointsAwarded").asInt()).isZero();
        assertThat(change.path("questPoints").path("thisMonth").asInt()).isEqualTo(10);
        assertThat(pointsOf(user)).isEqualTo(10);
        assertThat(questPointsOf(user)).isZero();
    }

    @Test
    void pointsOfAnotherMonthDoNotCountTowardThisMonthsCap() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long user = member();
        // 10 quest points on the last day of the month before (23:59:59 Japan time)
        jdbc.update("""
                INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id, created_at)
                VALUES (?, 10, 'QUEST_DONE', 'QUEST', ?, ?)""", user, foreignRef(),
                Timestamp.from(day.withDayOfMonth(1).minusDays(1).atTime(LocalTime.of(23, 59, 59))
                        .atZone(JAPAN).toInstant()));
        long only = phrases(1).get(0);
        force(user, "FLASH_REVIEW");

        JsonNode change = answer(user, only, true).path("quests");

        assertThat(change.path("justCompleted").get(0).path("points").asInt()).isEqualTo(1);
        assertThat(change.path("bonusPoints").asInt()).isEqualTo(1);
        assertThat(change.path("questPoints").path("thisMonth").asInt()).isEqualTo(2);
        assertThat(change.path("questPoints").path("monthLeft").asInt()).isEqualTo(8);
    }

    @Test
    void theSeventhDayPaysItsMilestoneInsideTheCapAndTellsTheMemberWithoutPointsWhenNoneAreLeft() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long user = member();
        for (int streak = 1; streak <= 6; streak++) {
            doneDay(user, day.minusDays(7 - streak), streak);
        }
        // 8 quest points this month already: the quest and the bonus take the last 2, the milestone gets nothing
        seedPointLine(user, 8, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, foreignRef());
        long only = phrases(1).get(0);
        force(user, "FLASH_REVIEW");

        JsonNode change = answer(user, only, true).path("quests");

        assertThat(change.path("justCompleted").get(0).path("points").asInt()).isEqualTo(1);
        assertThat(change.path("bonusPoints").asInt()).isEqualTo(1);
        assertThat(change.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        assertThat(change.path("streakMilestone").path("points").asInt()).isZero();
        assertThat(change.path("streakMilestone").path("coins").asInt()).isZero();
        assertThat(change.path("pointsAwarded").asInt()).isEqualTo(2);
        assertThat(pointLines(user, QuestPoints.QUEST_STREAK)).isZero();
        List<String> notes = jdbc.queryForList(
                "SELECT content FROM notifications WHERE user_id = ? AND type = 'QUEST_STREAK'", String.class, user);
        assertThat(notes).containsExactly("Bạn đã học 7 ngày liên tiếp.");
        assertThat(pointsOf(user)).isEqualTo(10);
    }

    @Test
    void eachRewardPaysOnceAndTheUniqueKeyRefusesASecondLine() {
        freshDay();
        long user = member();
        long other = member();
        long ref = foreignRef();

        int first = inTransaction(() -> questPoints.pay(user, 1, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, ref, 10));
        int again = inTransaction(() -> questPoints.pay(user, 1, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, ref, 10));
        // The same id under another reason or for another Member is another reward
        int bonus = inTransaction(() -> questPoints.pay(user, 1, QuestPoints.QUEST_DAY_DONE,
                QuestPoints.REF_QUEST_DAY, ref, 10));
        int otherMember = inTransaction(() -> questPoints.pay(other, 1, QuestPoints.QUEST_DONE,
                QuestPoints.REF_QUEST, ref, 10));
        // No room: nothing paid, nothing written
        int none = inTransaction(() -> questPoints.pay(user, 3, QuestPoints.QUEST_STREAK, QuestPoints.REF_QUEST_DAY,
                ref, 0));
        // Room 2 for a reward of 3: 2 paid
        int part = inTransaction(() -> questPoints.pay(other, 3, QuestPoints.QUEST_STREAK, QuestPoints.REF_QUEST_DAY,
                ref, 2));

        assertThat(first).isEqualTo(1);
        assertThat(again).isZero();
        assertThat(bonus).isEqualTo(1);
        assertThat(otherMember).isEqualTo(1);
        assertThat(none).isZero();
        assertThat(part).isEqualTo(2);
        assertThat(pointLines(user, QuestPoints.QUEST_DONE)).isEqualTo(1);
        assertThat(pointLines(user, QuestPoints.QUEST_STREAK)).isZero();
        assertThat(pointsOf(user)).isEqualTo(2);
        assertThat(pointsOf(other)).isEqualTo(3);
        // A second line of the same reward written past the check (a race) is refused by uq_points_quest_reward
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id) VALUES (?, 1, 'QUEST_DONE', 'QUEST', ?)""",
                user, ref)).isInstanceOf(DuplicateKeyException.class);
        // Other reasons may repeat a ref (e.g. two removals of one post)
        jdbc.update("INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id) VALUES (?, -1, 'CONTENT_REMOVED', 'BLOG', ?)",
                user, ref);
        jdbc.update("INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id) VALUES (?, -1, 'CONTENT_REMOVED', 'BLOG', ?)",
                user, ref);
        assertThat(pointLines(user, "CONTENT_REMOVED")).isEqualTo(2);
    }
}
