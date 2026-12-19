package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Xóa tài khoản" (DELETE /api/me) and the daily quests (contract 4, block K2): the points go to 0, the quests with
 * their counted lists, the done days and the log of answers are deleted, the quest point lines stay (like every point
 * line of a deleted account); another Member keeps everything.
 */
class QuestAccountDeletionFlowTest extends QuestFlowSupport {

    @Test
    void deletingTheAccountEmptiesThePointsAndTheQuestsButKeepsThePointLines() throws Exception {
        freshDay();
        isolateLibrary();
        long only = phrases(1).get(0);
        long leaving = member();
        long staying = member();
        studyWholeDay(leaving, only);
        studyWholeDay(staying, only);
        int stayingEntries = countedEntries(staying);
        assertThat(pointsOf(leaving)).isEqualTo(4);
        assertThat(countedEntries(leaving)).isPositive().isEqualTo(stayingEntries);

        deleteAs(leaving, "/api/me")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã xóa tài khoản."));

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, leaving))
                .isEqualTo("DELETED");
        assertThat(pointsOf(leaving)).isZero();
        assertThat(questRows(leaving)).isZero();
        assertThat(countedEntries(leaving)).isZero();
        assertThat(rows("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", leaving)).isZero();
        assertThat(rows("SELECT COUNT(answered_at) FROM interactions WHERE user_id = ? AND kind = 'CARD'", leaving)).isZero();
        // The point lines stay, like the point history of any deleted account
        assertThat(pointLines(leaving, "QUEST_DONE")).isEqualTo(3);
        assertThat(pointLines(leaving, "QUEST_DAY_DONE")).isEqualTo(1);
        assertThat(questPointsOf(leaving)).isEqualTo(4);

        // The other Member keeps everything
        assertThat(pointsOf(staying)).isEqualTo(4);
        assertThat(questRows(staying)).isEqualTo(3);
        assertThat(countedEntries(staying)).isEqualTo(stayingEntries);
        assertThat(rows("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", staying)).isEqualTo(1);
        assertThat(rows("SELECT COUNT(answered_at) FROM interactions WHERE user_id = ? AND kind = 'CARD'", staying)).isEqualTo(1);
        assertThat(questPointsOf(staying)).isEqualTo(4);
        JsonNode history = data(getAs(staying, "/api/me/points").andExpect(status().isOk()));
        assertThat(history.path("total").asInt()).isEqualTo(4);
        assertThat(history.path("points").asInt()).isEqualTo(4);
        assertThat(today(staying).path("streak").path("todayDone").asBoolean()).isTrue();
    }

    /** Three quests on one entry, all done: 3 × QUEST_DONE + QUEST_DAY_DONE = 4 points. */
    private void studyWholeDay(long user, long only) throws Exception {
        force(user, "FLASH_REVIEW", "LEARN_NEW", "PHRASE_OF_DAY");
        long listened = quest(today(user), "PHRASE_OF_DAY").path("phrase").path("id").asLong();
        answer(user, only, true);
        next();
        listen(user, listened).andExpect(status().isOk());
        assertThat(today(user).path("streak").path("todayDone").asBoolean()).isTrue();
    }
}
