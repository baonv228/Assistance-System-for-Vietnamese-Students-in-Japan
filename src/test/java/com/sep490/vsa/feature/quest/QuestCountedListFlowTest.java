package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The entries a quest counted, kept since block K2 (V36) as the JSON list {@code user_daily_quests.counted_phrase_ids}
 * instead of rows of {@code user_quest_items}: an entry counts once per quest, LEARN_NEW's "never counted before" reads
 * the lists of every day, a quest's {@code phrases[].done} follows its list, and a quest whose list V36 copied keeps
 * its marks.
 */
class QuestCountedListFlowTest extends QuestFlowSupport {

    @Test
    void anEntryCountsOncePerQuestAndTheListKeepsTheOrderOfCounting() throws Exception {
        freshDay();
        isolateLibrary();
        List<Long> lib = phrases(3);
        long user = member();
        JsonNode made = quest(force(user, "FLASH_REVIEW"), "FLASH_REVIEW");
        long flash = made.path("id").asLong();
        // Its deck when it has one (an answer outside it does not count), else any entry
        List<Long> deck = new ArrayList<>();
        made.path("phrases").forEach(p -> deck.add(p.path("id").asLong()));
        List<Long> use = deck.isEmpty() ? lib : deck;
        assertThat(use).doesNotHaveDuplicates().hasSizeGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT counted_phrase_ids IS NULL FROM user_daily_quests WHERE id = ?",
                Boolean.class, flash)).as("nothing counted yet").isTrue();

        assertThat(changedCodes(answer(user, use.get(1), true).path("quests"))).containsExactly("FLASH_REVIEW");
        next();
        // The same entry again: nothing changes, the list keeps it once
        JsonNode again = answer(user, use.get(1), false).path("quests");
        assertThat(changedCodes(again)).isEmpty();
        assertThat(counted(flash)).containsExactly(use.get(1));
        next();
        answer(user, use.get(0), true);

        assertThat(counted(flash)).containsExactly(use.get(1), use.get(0));
        assertThat(quest(today(user), "FLASH_REVIEW").path("progress").asInt()).isEqualTo(2);
        // Phrase ids stored as JSON numbers (the CHECK of V36 refuses anything else)
        assertThat(jdbc.queryForObject("SELECT JSON_TYPE(JSON_EXTRACT(counted_phrase_ids, '$[0]')) FROM user_daily_quests"
                + " WHERE id = ?", String.class, flash)).isEqualTo("INTEGER");
    }

    @Test
    void learnNewNeverCountsAnEntryCountedForItOnAnEarlierDay() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> lib = phrases(3);
        long user = member();

        // Day 1: "Đã thuộc" on A counts for LEARN_NEW
        force(user, "LEARN_NEW");
        assertThat(changedCodes(answer(user, lib.get(0), true).path("quests"))).containsExactly("LEARN_NEW");
        long first = quest(today(user), "LEARN_NEW").path("id").asLong();
        assertThat(counted(first)).containsExactly(lib.get(0));

        // Day 2: A back to "Chưa thuộc" and "Đã thuộc" again does not count, B does
        setJapanTime(day.plusDays(1), LocalTime.NOON);
        force(user, "LEARN_NEW");
        long second = quest(today(user), "LEARN_NEW").path("id").asLong();
        answer(user, lib.get(0), false);
        next();
        assertThat(changedCodes(answer(user, lib.get(0), true).path("quests"))).isEmpty();
        next();
        assertThat(changedCodes(answer(user, lib.get(1), true).path("quests"))).containsExactly("LEARN_NEW");

        assertThat(counted(second)).containsExactly(lib.get(1));
        assertThat(counted(first)).containsExactly(lib.get(0));
        assertThat(countedEntries(user)).isEqualTo(2);
    }

    @Test
    void aQuestsPhrasesAreDoneExactlyWhenTheirIdIsInTheList() throws Exception {
        freshDay();
        isolateLibrary();
        phrases(4);
        long user = member();
        JsonNode listen = quest(today(user), "LISTEN_PHRASES");
        assertThat(listen).as("the day of 30/11/2026: FLASH_REVIEW + LISTEN_PHRASES").isNotNull();
        long questId = listen.path("id").asLong();
        assertThat(listen.path("phrases")).hasSize(3);
        listen.path("phrases").forEach(p -> assertThat(p.path("done").asBoolean()).isFalse());
        long second = listen.path("phrases").path(1).path("id").asLong();

        listen(user, second).andExpect(status().isOk());

        JsonNode after = quest(today(user), "LISTEN_PHRASES");
        Map<Long, Boolean> done = new LinkedHashMap<>();
        after.path("phrases").forEach(p -> done.put(p.path("id").asLong(), p.path("done").asBoolean()));
        assertThat(done).containsEntry(second, true).hasSize(3);
        assertThat(done.values()).containsOnlyOnce(true);
        assertThat(counted(questId)).containsExactly(second);
        assertThat(after.path("progress").asInt()).isEqualTo(1);
    }

    @Test
    void aQuestWhoseListV36CopiedKeepsItsMarks() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> lib = phrases(3);
        long user = member();
        // Today's two quests as V36 leaves a day made before it: the counted entries copied into the lists (in the
        // order JSON_ARRAYAGG gave), points 0
        String ids = "[" + lib.get(0) + ", " + lib.get(1) + ", " + lib.get(2) + "]";
        long flash = madeBefore(user, day, "FLASH_REVIEW", 1, "Ôn 3 thẻ ghi nhớ", ids, "[" + lib.get(1) + "]");
        long listen = madeBefore(user, day, "LISTEN_PHRASES", 2, "Nghe 3 câu tiếng Nhật", ids, "[" + lib.get(2) + "]");

        JsonNode t = today(user);
        assertThat(ids(t)).containsExactly(flash, listen);
        Map<Long, Boolean> done = new LinkedHashMap<>();
        quest(t, "LISTEN_PHRASES").path("phrases").forEach(p -> done.put(p.path("id").asLong(), p.path("done").asBoolean()));
        assertThat(done).containsExactly(Map.entry(lib.get(0), false), Map.entry(lib.get(1), false),
                Map.entry(lib.get(2), true));
        assertThat(quest(t, "LISTEN_PHRASES").path("phrase").path("id").asLong()).as("the first not counted")
                .isEqualTo(lib.get(0));

        // The copied entry does not count twice; a new one is appended
        assertThat(changedCodes(answer(user, lib.get(1), true).path("quests"))).isEmpty();
        next();
        assertThat(changedCodes(answer(user, lib.get(0), true).path("quests"))).containsExactly("FLASH_REVIEW");
        assertThat(counted(flash)).containsExactly(lib.get(1), lib.get(0));
        listen(user, lib.get(2)).andExpect(status().isOk());
        assertThat(counted(listen)).containsExactly(lib.get(2));
        assertThat(quest(today(user), "LISTEN_PHRASES").path("progress").asInt()).isEqualTo(1);
    }

    /** A quest row of today written as a day made before V36 and copied by it, progress = the entries counted. */
    private long madeBefore(long user, LocalDate day, String code, int sortOrder, String title, String phraseIds,
                            String counted) {
        jdbc.update("""
                INSERT INTO user_daily_quests (user_id, quest_date, code, sort_order, params, title, target, progress,
                                               counted_phrase_ids)
                VALUES (?, ?, ?, ?, JSON_OBJECT('phraseIds', CAST(? AS JSON)), ?, 3, JSON_LENGTH(CAST(? AS JSON)),
                        CAST(? AS JSON))""",
                user, Date.valueOf(day), code, sortOrder, phraseIds, title, counted, counted);
        return jdbc.queryForObject("SELECT id FROM user_daily_quests WHERE user_id = ? AND quest_date = ? AND code = ?",
                Long.class, user, Date.valueOf(day), code);
    }
}
