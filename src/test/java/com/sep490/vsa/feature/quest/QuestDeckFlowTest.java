package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The two quests of a day made since 30/11/2026 (QUEST_DAILY_DECK.md): "Ôn 10 thẻ ghi nhớ" with a deck of 10 cards
 * and "Nghe 3 câu tiếng Nhật" with 3 phrases, both chosen by the server when the day is made and kept in the rows'
 * {@code params.phraseIds}; what counts for them; {@code quests[].phrases} and the old {@code phrase}; a FLASH_REVIEW
 * row made before decks. The choice by interests is in {@link QuestInterestFlowTest}, the order of the steps in
 * {@link QuestDeckUnitTest}.
 */
class QuestDeckFlowTest extends QuestFlowSupport {

    /** {@code params.phraseIds} of a quest row, in order. */
    private List<Long> phraseIds(long questId) throws Exception {
        JsonNode params = json.readTree(jdbc.queryForObject("SELECT params FROM user_daily_quests WHERE id = ?",
                String.class, questId));
        List<Long> ids = new ArrayList<>();
        params.path("phraseIds").forEach(id -> ids.add(id.asLong()));
        assertThat(params.path("phraseIds").isArray()).as("params of quest %d: %s", questId, params).isTrue();
        return ids;
    }

    private List<Long> phraseIds(JsonNode today, String code) throws Exception {
        return phraseIds(quest(today, code).path("id").asLong());
    }

    /** The ids of {@code quests[].phrases}, in order. */
    private static List<Long> shown(JsonNode quest) {
        List<Long> ids = new ArrayList<>();
        quest.path("phrases").forEach(p -> ids.add(p.path("id").asLong()));
        return ids;
    }

    /** The ids of {@code quests[].phrases} marked done. */
    private static List<Long> done(JsonNode quest) {
        List<Long> ids = new ArrayList<>();
        quest.path("phrases").forEach(p -> {
            if (p.path("done").asBoolean()) {
                ids.add(p.path("id").asLong());
            }
        });
        return ids;
    }

    // ---------------------------------------------------------------- the day

    @Test
    void aNewDayIsFlashReviewAndListenPhrasesOnly() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long user = member();
        List<Long> sentences = phrases(8, topic("Chủ đề thử"));
        for (int i = 0; i < 8; i++) {
            phrase("station", "VOCAB");
        }
        for (int i = 0; i < 5; i++) {
            mark(user, sentences.get(i), false);    // LEARN_NEW, REVIEW_LEARNING and PHRASE_OF_DAY were all possible
        }

        JsonNode home = data(getAs(user, "/api/me/home").andExpect(status().isOk())).path("quests");
        assertThat(home.path("generated").asBoolean()).isFalse();
        assertThat(home.path("total").asInt()).as("GET /api/me/home before the day is made").isEqualTo(2);

        for (int d = 0; d < 6; d++) {
            setJapanTime(day.plusDays(d), LocalTime.NOON);
            JsonNode today = today(user);
            assertThat(codes(today)).as("day %d", d).containsExactly("FLASH_REVIEW", "LISTEN_PHRASES");
            JsonNode flash = quest(today, "FLASH_REVIEW");
            assertThat(flash.path("title").asText()).isEqualTo("Ôn 10 thẻ ghi nhớ");
            assertThat(flash.path("description").asText())
                    .isEqualTo("Trả lời 10 thẻ chọn cho bạn hôm nay, Chưa thuộc hay Đã thuộc đều được.");
            assertThat(flash.path("target").asInt()).isEqualTo(10);
            assertThat(flash.path("coins").asInt()).isEqualTo(10);
            assertThat(flash.path("action").path("type").asText()).isEqualTo("PRACTICE");
            for (String field : List.of("by", "group", "groupName", "kind", "status")) {
                assertThat(flash.path("action").path(field).asText()).as("FLASH_REVIEW action." + field).isEmpty();
            }
            assertThat(flash.get("phrase").isNull()).isTrue();
            assertThat(flash.get("reason").isNull()).as("no interest: no reason").isTrue();
            assertThat(shown(flash)).hasSize(10);
            JsonNode listen = quest(today, "LISTEN_PHRASES");
            assertThat(listen.path("title").asText()).isEqualTo("Nghe 3 câu tiếng Nhật");
            assertThat(listen.path("description").asText()).isEqualTo("Bấm Nghe ở từng câu, mỗi câu một lần.");
            assertThat(listen.path("target").asInt()).isEqualTo(3);
            assertThat(listen.path("action").path("type").asText()).isEqualTo("LISTEN");
            for (String field : List.of("by", "group", "groupName", "kind", "status")) {
                assertThat(listen.path("action").path(field).asText()).as("LISTEN_PHRASES action." + field).isEmpty();
            }
            assertThat(listen.get("reason").isNull()).isTrue();
            assertThat(shown(listen)).hasSize(3).as("sentences first").isSubsetOf(sentences);
            assertThat(listen.path("phrase").path("id").asLong()).isEqualTo(shown(listen).get(0));
        }
        assertThat(questRows(user)).isEqualTo(12);
        assertThat(rows("""
                SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ?
                  AND code IN ('LEARN_NEW', 'REVIEW_LEARNING', 'PHRASE_OF_DAY', 'TOPIC')""", user)).isZero();
        JsonNode made = data(getAs(user, "/api/me/home").andExpect(status().isOk())).path("quests");
        assertThat(made.path("generated").asBoolean()).isTrue();
        assertThat(made.path("total").asInt()).isEqualTo(2);
    }

    @Test
    void theEntriesAreKeptWithTheRowsApartAndTheSameWhenTheDayIsMadeAgain() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> library = new ArrayList<>(phrases(20));
        for (int i = 0; i < 10; i++) {
            library.add(phrase("bank", "VOCAB"));
        }
        long user = member();

        JsonNode today = today(user);
        List<Long> deck = phraseIds(today, "FLASH_REVIEW");
        List<Long> listen = phraseIds(today, "LISTEN_PHRASES");
        assertThat(deck).hasSize(10).doesNotHaveDuplicates().isSubsetOf(library);
        assertThat(listen).hasSize(3).doesNotHaveDuplicates().isSubsetOf(library);
        assertThat(deck).as("a library big enough: no entry in both").doesNotContainAnyElementsOf(listen);
        assertThat(shown(quest(today, "FLASH_REVIEW"))).as("phrases in the order kept").isEqualTo(deck);
        assertThat(shown(quest(today, "LISTEN_PHRASES"))).isEqualTo(listen);
        assertThat(done(quest(today, "FLASH_REVIEW"))).isEmpty();
        JsonNode first = quest(today, "LISTEN_PHRASES").path("phrases").get(0);
        Long id = listen.get(0);
        assertThat(first.path("id").asLong()).isEqualTo(id);
        assertThat(first.path("japanese").asText()).isEqualTo(jdbc.queryForObject(
                "SELECT japanese FROM phrases WHERE id = ?", String.class, id));
        assertThat(first.path("romaji").asText()).isEqualTo("tesuto");
        assertThat(first.path("meaningVi").asText()).isEqualTo("Câu thử");
        assertThat(first.path("done").asBoolean()).isFalse();

        // Made again from scratch: the same entries in the same order
        jdbc.update("DELETE FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", user, Date.valueOf(day));
        JsonNode again = today(user);
        assertThat(phraseIds(again, "FLASH_REVIEW")).isEqualTo(deck);
        assertThat(phraseIds(again, "LISTEN_PHRASES")).isEqualTo(listen);

        // Other Members and other days get other entries
        Set<List<Long>> decks = new HashSet<>(List.of(deck));
        Set<List<Long>> listens = new HashSet<>(List.of(listen));
        for (int n = 0; n < 3; n++) {
            JsonNode other = today(member());
            decks.add(phraseIds(other, "FLASH_REVIEW"));
            listens.add(phraseIds(other, "LISTEN_PHRASES"));
        }
        for (int d = 1; d <= 3; d++) {
            setJapanTime(day.plusDays(d), LocalTime.NOON);
            JsonNode next = today(user);
            decks.add(phraseIds(next, "FLASH_REVIEW"));
            listens.add(phraseIds(next, "LISTEN_PHRASES"));
        }
        assertThat(decks).as("7 (member, day) pairs").hasSize(7);
        assertThat(listens).hasSizeGreaterThanOrEqualTo(6);
    }

    @Test
    void withoutInterestsTheDeckTakesChuaThuocThenNewThenLearnedFromTheWholeLibrary() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        List<Long> sentences = phrases(3);
        Set<Long> learning = new HashSet<>();
        Set<Long> fresh = new HashSet<>();
        Set<Long> learned = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            long id = phrase("bank", "VOCAB");
            mark(user, id, false);
            learning.add(id);
        }
        for (int i = 0; i < 3; i++) {
            fresh.add(phrase("station", "VOCAB"));
        }
        for (int i = 0; i < 10; i++) {
            long id = phrase("konbini", "VOCAB");
            mark(user, id, true);
            learned.add(id);
        }

        JsonNode today = today(user);

        assertThat(phraseIds(today, "LISTEN_PHRASES")).as("the sentences to listen to")
                .containsExactlyInAnyOrderElementsOf(sentences);
        List<Long> deck = phraseIds(today, "FLASH_REVIEW");
        assertThat(deck.subList(0, 4)).containsExactlyInAnyOrderElementsOf(learning);
        assertThat(deck.subList(4, 7)).containsExactlyInAnyOrderElementsOf(fresh);
        assertThat(deck.subList(7, 10)).isSubsetOf(learned);
        assertThat(quest(today, "FLASH_REVIEW").get("reason").isNull()).isTrue();
        assertThat(quest(today, "LISTEN_PHRASES").get("reason").isNull()).isTrue();
        JsonNode params = json.readTree(jdbc.queryForObject("SELECT params FROM user_daily_quests WHERE id = ?",
                String.class, quest(today, "FLASH_REVIEW").path("id").asLong()));
        assertThat(params.has("reason")).as("params of a deck without interests: %s", params).isFalse();
    }

    @Test
    void aTinyLibraryLowersTheTargetsAndSharesEntriesOnlyWhenItMust() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> two = phrases(2);
        long user = member();

        JsonNode today = today(user);
        assertThat(codes(today)).containsExactly("FLASH_REVIEW", "LISTEN_PHRASES");
        JsonNode flash = quest(today, "FLASH_REVIEW");
        assertThat(flash.path("target").asInt()).isEqualTo(2);
        assertThat(flash.path("title").asText()).isEqualTo("Ôn 2 thẻ ghi nhớ");
        assertThat(flash.path("description").asText())
                .isEqualTo("Trả lời 2 thẻ chọn cho bạn hôm nay, Chưa thuộc hay Đã thuộc đều được.");
        JsonNode listen = quest(today, "LISTEN_PHRASES");
        assertThat(listen.path("target").asInt()).isEqualTo(2);
        assertThat(listen.path("title").asText()).isEqualTo("Nghe 2 câu tiếng Nhật");
        assertThat(phraseIds(today, "FLASH_REVIEW")).containsExactlyInAnyOrderElementsOf(two);
        assertThat(phraseIds(today, "LISTEN_PHRASES")).containsExactlyInAnyOrderElementsOf(two);

        // 11 entries: 3 to listen to, the deck takes the 8 others and 2 of them
        phrases(9);
        setJapanTime(day.plusDays(1), LocalTime.NOON);
        JsonNode eleven = today(user);
        List<Long> deck = phraseIds(eleven, "FLASH_REVIEW");
        List<Long> toListen = phraseIds(eleven, "LISTEN_PHRASES");
        assertThat(deck).hasSize(10).doesNotHaveDuplicates();
        assertThat(toListen).hasSize(3);
        assertThat(deck.stream().filter(toListen::contains).count()).isEqualTo(2);
        assertThat(deck.subList(0, 8)).as("the phrases to listen to only come last").doesNotContainAnyElementsOf(toListen);
    }

    @Test
    void anEmptyLibraryGivesNoQuest() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();

        JsonNode today = today(user);

        assertThat(codes(today)).isEmpty();
        assertThat(questRows(user)).isZero();
    }

    // ---------------------------------------------------------------- counting

    @Test
    void onlyAnswersOfTheDeckCountForFlashReviewEachCardOnce() throws Exception {
        freshDay();
        isolateLibrary();
        List<Long> library = phrases(16);
        long user = member();
        JsonNode today = today(user);
        List<Long> deck = phraseIds(today, "FLASH_REVIEW");
        long outside = library.stream().filter(id -> !deck.contains(id)).findFirst().orElseThrow();

        JsonNode notCounted = answer(user, outside, true).path("quests");
        assertThat(changedCodes(notCounted)).as("a card not in the deck").isEmpty();
        next();
        JsonNode counted = answer(user, deck.get(3), false).path("quests");
        assertThat(changedCodes(counted)).containsExactly("FLASH_REVIEW");
        assertThat(counted.path("changed").get(0).path("progress").asInt()).isEqualTo(1);
        next();
        assertThat(changedCodes(answer(user, deck.get(3), true).path("quests"))).as("the same card again").isEmpty();

        JsonNode flash = quest(today(user), "FLASH_REVIEW");
        assertThat(flash.path("progress").asInt()).isEqualTo(1);
        assertThat(done(flash)).containsExactly(deck.get(3));
        assertThat(shown(flash)).isEqualTo(deck);
        assertThat(rows("SELECT COUNT(*) FROM user_quest_items WHERE user_daily_quest_id = ?",
                flash.path("id").asLong())).isEqualTo(1);
    }

    @Test
    void aFlashReviewMadeBeforeDecksStillCountsAnyAnswer() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> library = phrases(4);
        long user = member();
        // A day made by the build of before 30/11/2026: FLASH_REVIEW without phraseIds
        jdbc.update("""
                INSERT INTO user_daily_quests (user_id, quest_date, code, sort_order, params, title, target, created_at)
                VALUES (?, ?, 'FLASH_REVIEW', 0, '{}', 'Ôn 2 thẻ ghi nhớ', 2, ?)""",
                user, Date.valueOf(day), Timestamp.from(Instant.now()));

        JsonNode before = quest(today(user), "FLASH_REVIEW");
        assertThat(before.path("description").asText())
                .isEqualTo("Trả lời 2 thẻ khác nhau, Chưa thuộc hay Đã thuộc đều được.");
        assertThat(before.path("phrases").isArray()).isTrue();
        assertThat(before.path("phrases")).isEmpty();
        assertThat(changedCodes(answer(user, library.get(2), true).path("quests"))).containsExactly("FLASH_REVIEW");
        next();
        JsonNode change = answer(user, library.get(0), false).path("quests");
        assertThat(change.path("justCompleted").get(0).path("code").asText()).isEqualTo("FLASH_REVIEW");
        assertThat(change.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(coinsOf(user)).isEqualTo(30);
    }

    @Test
    void listeningCountsEachOfTheThreePhrasesOnceAndTheOldPhraseFieldMovesOn() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        clearPhraseOfDay(day);
        List<Long> library = phrases(8);
        long user = member();
        JsonNode today = today(user);
        List<Long> listen = phraseIds(today, "LISTEN_PHRASES");
        long other = library.stream().filter(id -> !listen.contains(id)).findFirst().orElseThrow();
        // The phrase of the day (Home) is not one of the 3: listening to it changes nothing
        jdbc.update("DELETE FROM daily_phrases WHERE phrase_date = ?", Date.valueOf(day));
        jdbc.update("INSERT INTO daily_phrases (phrase_date, phrase_id) VALUES (?, ?)", Date.valueOf(day), other);
        assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).isEqualTo(other);

        assertThat(changedCodes(data(listen(user, other).andExpect(status().isOk())))).isEmpty();
        JsonNode one = data(listen(user, listen.get(0)).andExpect(status().isOk()));
        assertThat(changedCodes(one)).containsExactly("LISTEN_PHRASES");
        assertThat(one.path("changed").get(0).path("progress").asInt()).isEqualTo(1);
        assertThat(changedCodes(data(listen(user, listen.get(0)).andExpect(status().isOk()))))
                .as("the same phrase again").isEmpty();
        JsonNode quest = quest(today(user), "LISTEN_PHRASES");
        assertThat(done(quest)).containsExactly(listen.get(0));
        assertThat(quest.path("phrase").path("id").asLong()).as("the first not counted").isEqualTo(listen.get(1));
        assertThat(changedCodes(answer(user, listen.get(1), true).path("quests"))).as("a flash card answer")
                .doesNotContain("LISTEN_PHRASES");

        listen(user, listen.get(2)).andExpect(status().isOk());
        quest = quest(today(user), "LISTEN_PHRASES");
        assertThat(quest.path("progress").asInt()).isEqualTo(2);
        assertThat(quest.path("phrase").path("id").asLong()).isEqualTo(listen.get(1));
        JsonNode last = data(listen(user, listen.get(1)).andExpect(status().isOk()));
        assertThat(last.path("justCompleted").get(0).path("code").asText()).isEqualTo("LISTEN_PHRASES");
        assertThat(last.path("justCompleted").get(0).path("title").asText()).isEqualTo("Nghe 3 câu tiếng Nhật");
        assertThat(last.path("justCompleted").get(0).path("coins").asInt()).isEqualTo(10);
        quest = quest(today(user), "LISTEN_PHRASES");
        assertThat(quest.path("completed").asBoolean()).isTrue();
        assertThat(done(quest)).isEqualTo(listen);
        assertThat(quest.path("phrase").path("id").asLong()).as("all counted: the first").isEqualTo(listen.get(0));
        assertThat(quest.path("action").path("type").asText()).isEqualTo("LISTEN");
    }

    @Test
    void finishingBothQuestsPaysTheBonusAndKeepsTheStreak() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> library = phrases(5);
        long user = member();
        doneDay(user, day.minusDays(1), 6);
        JsonNode today = today(user);
        List<Long> deck = phraseIds(today, "FLASH_REVIEW");
        List<Long> listen = phraseIds(today, "LISTEN_PHRASES");
        assertThat(deck).containsExactlyInAnyOrderElementsOf(library);

        JsonNode change = null;
        for (long id : listen) {
            change = data(listen(user, id).andExpect(status().isOk()));
        }
        assertThat(change.path("justCompleted").get(0).path("code").asText()).isEqualTo("LISTEN_PHRASES");
        assertThat(change.path("bonusJustCompleted").asBoolean()).isFalse();
        for (long id : deck) {
            next();
            change = answer(user, id, true).path("quests");
        }
        assertThat(change.path("justCompleted").get(0).path("code").asText()).isEqualTo("FLASH_REVIEW");
        assertThat(change.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(change.path("bonusCoins").asInt()).isEqualTo(20);
        assertThat(change.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        assertThat(change.path("coinsToday").asInt()).isEqualTo(40);
        assertThat(coinsOf(user)).isEqualTo(10 + 10 + 20 + 50);
        JsonNode end = today(user);
        assertThat(end.path("bonus").path("completed").asBoolean()).isTrue();
        assertThat(end.path("streak").path("current").asInt()).isEqualTo(7);
        assertThat(end.path("streak").path("todayDone").asBoolean()).isTrue();
        assertThat(done(quest(end, "FLASH_REVIEW"))).isEqualTo(deck);
    }

    @Test
    void anEntryDeletedDuringTheDayLeavesTheListAndNoLongerCounts() throws Exception {
        freshDay();
        isolateLibrary();
        phrases(15);
        long user = member();
        JsonNode today = today(user);
        List<Long> deck = phraseIds(today, "FLASH_REVIEW");
        List<Long> listen = phraseIds(today, "LISTEN_PHRASES");

        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id IN (?, ?)", Timestamp.from(Instant.now()),
                listen.get(0), deck.get(0));

        JsonNode after = today(user);
        JsonNode listenQuest = quest(after, "LISTEN_PHRASES");
        assertThat(shown(listenQuest)).containsExactly(listen.get(1), listen.get(2));
        assertThat(listenQuest.path("target").asInt()).as("the target stays").isEqualTo(3);
        assertThat(listenQuest.path("phrase").path("id").asLong()).isEqualTo(listen.get(1));
        assertThat(shown(quest(after, "FLASH_REVIEW"))).isEqualTo(deck.subList(1, 10));
        assertThat(changedCodes(data(listen(user, listen.get(0)).andExpect(status().isOk())))).isEmpty();
        flash(user, deck.get(0), true).andExpect(status().isNotFound());
        assertThat(quest(today(user), "FLASH_REVIEW").path("progress").asInt()).isZero();
        assertThat(quest(today(user), "LISTEN_PHRASES").path("progress").asInt()).isZero();
    }

    /**
     * A forced set holding codes no longer offered is a day as made before 30/11/2026: FLASH_REVIEW without a deck
     * (any answer counts), LISTEN_PHRASES still with its phrases; {@code phrases} is an array on every quest.
     */
    @Test
    void aForcedDayWithCodesNoLongerOfferedIsMadeAsBefore() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        clearPhraseOfDay(day);
        List<Long> library = phrases(12, topic("Chủ đề ép"));
        long user = member();
        mark(user, library.get(0), false);

        JsonNode today = force(user, "FLASH_REVIEW", "LISTEN_PHRASES", "TOPIC", "LEARN_NEW", "REVIEW_LEARNING",
                "PHRASE_OF_DAY");

        for (JsonNode q : today.path("quests")) {
            String code = q.path("code").asText();
            assertThat(q.path("phrases").isArray()).as(code).isTrue();
            if (code.equals("LISTEN_PHRASES")) {
                assertThat(q.path("phrases")).as(code).hasSize(3);
            } else {
                assertThat(q.path("phrases")).as(code).isEmpty();
            }
        }
        JsonNode flash = quest(today, "FLASH_REVIEW");
        assertThat(flash.path("target").asInt()).isEqualTo(10);
        assertThat(flash.path("description").asText())
                .isEqualTo("Trả lời 10 thẻ khác nhau, Chưa thuộc hay Đã thuộc đều được.");
        assertThat(json.readTree(jdbc.queryForObject("SELECT params FROM user_daily_quests WHERE id = ?", String.class,
                flash.path("id").asLong())).has("phraseIds")).isFalse();
        assertThat(quest(today, "PHRASE_OF_DAY").path("phrase").path("id").asLong())
                .isEqualTo(phraseOfDay.phraseOf(day).orElseThrow().id());
        for (long id : library.subList(0, 10)) {
            answer(user, id, true);
            next();
        }
        assertThat(quest(today(user), "FLASH_REVIEW").path("completed").asBoolean()).as("any 10 entries").isTrue();

        // Codes offered now only: a day of now, with the deck
        JsonNode now = json.valueToTree(quests.forceToday(principal(member()), List.of("FLASH_REVIEW")));
        assertThat(quest(now, "FLASH_REVIEW").path("phrases")).hasSize(10);
    }
}
