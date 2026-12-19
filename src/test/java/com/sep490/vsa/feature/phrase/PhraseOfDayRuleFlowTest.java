package com.sep490.vsa.feature.phrase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.phrase.PhraseOfDayService.PhraseOfDay;
import com.sep490.vsa.feature.quest.QuestTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The rule of "Câu tiếng Nhật hôm nay" ({@link PhraseOfDayService}, computed when read, nothing stored): among the PHRASE
 * entries that existed at 00:00 of the Japan day, in id order, the one at the day number modulo their count; when none
 * existed at 00:00, the PHRASE entries not deleted now. Every test hides the rest of the library
 * ({@link #isolateLibrary}) and works on a far-future Japan day; entries made by the helpers carry the real time as
 * {@code created_at}, i.e. "before 00:00" of the test day, and {@link #addedNow} / {@link #deletedNow} stamp the test
 * clock ("during the day").
 */
class PhraseOfDayRuleFlowTest extends QuestTestSupport {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private PhraseOfDayService phraseOfDay;

    @Test
    void thePhraseIsTheEntryAtTheDayNumberModuloTheCountOfThe0000Set() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> ids = phrases(5);

        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(at(ids, day));
        for (int d = 0; d < 6; d++) {
            assertThat(idOf(phraseOfDay.phraseOf(day.plusDays(d)))).as("day +" + d).isEqualTo(at(ids, day.plusDays(d)));
        }
        // What the Home shows comes with it
        PhraseOfDay today = phraseOfDay.phraseOf(day).orElseThrow();
        assertThat(today.japanese()).startsWith("テスト");
        assertThat(today.romaji()).isEqualTo("tesuto");
        assertThat(today.meaningVi()).isEqualTo("Câu thử");
        assertThat(today.categoryId()).isEqualTo("konbini");
        assertThat(today.categoryName()).isNotBlank();
    }

    @Test
    void wordsAreNeverChosen() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> sentences = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            phrase("konbini", "VOCAB");
            sentences.add(phrase("konbini", "PHRASE"));
        }
        phrase("konbini", "VOCAB");

        for (int d = 0; d < 6; d++) {
            assertThat(idOf(phraseOfDay.phraseOf(day.plusDays(d)))).as("day +" + d)
                    .isEqualTo(at(sentences, day.plusDays(d)));
        }
    }

    @Test
    void anEntryAddedDuringTheDayCountsFromTheNextDay() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> before = phrases(3);
        long today = idOf(phraseOfDay.phraseOf(day));
        assertThat(today).isEqualTo(at(before, day));

        List<Long> added = addedNow(phrases(2));
        clock.advance(Duration.ofHours(11));                         // 23:00, same day
        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(today);
        assertThat(idOf(phraseOfDay.phraseOf(day))).isEqualTo(today);

        LocalDate next = day.plusDays(1);
        setJapanTime(next, LocalTime.MIDNIGHT);
        List<Long> all = new ArrayList<>(before);
        all.addAll(added);
        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(at(all, next));
    }

    @Test
    void anEntryDeletedDuringTheDayStaysThatDayAndIsGoneTheNext() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> ids = phrases(4);
        long chosen = idOf(phraseOfDay.phraseOf(day));

        deletedNow(chosen);
        setJapanTime(day, LocalTime.of(23, 59, 59));
        PhraseOfDay stillToday = phraseOfDay.phraseOfToday().orElseThrow();
        assertThat(stillToday.id()).isEqualTo(chosen);
        assertThat(stillToday.japanese()).as("a deleted entry is still answered in full").startsWith("テスト");

        LocalDate next = day.plusDays(1);
        setJapanTime(next, LocalTime.MIDNIGHT);
        List<Long> left = new ArrayList<>(ids);
        left.remove(Long.valueOf(chosen));
        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(at(left, next)).isNotEqualTo(chosen);
    }

    @Test
    void anEntryDeletedBefore0000IsNeverChosen() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> ids = phrases(3);
        long wouldBe = at(ids, day);
        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?",
                Timestamp.from(day.atStartOfDay(JAPAN).toInstant().minusSeconds(3600)), wouldBe);

        List<Long> left = new ArrayList<>(ids);
        left.remove(Long.valueOf(wouldBe));
        assertThat(idOf(phraseOfDay.phraseOf(day))).isEqualTo(at(left, day)).isNotEqualTo(wouldBe);
        for (int d = 1; d < 4; d++) {
            assertThat(idOf(phraseOfDay.phraseOf(day.plusDays(d)))).isNotEqualTo(wouldBe);
        }
    }

    @Test
    void aLibraryFirstFilledDuringTheDayUsesTheEntriesNotDeletedNow() {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> added = addedNow(phrases(3));                     // none existed at 00:00

        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(at(added, day));
        // That fallback may change during the day: one more entry, the count changes
        added.addAll(addedNow(phrases(1)));
        assertThat(idOf(phraseOfDay.phraseOfToday())).isEqualTo(at(added, day));
        // From the next day the ordinary rule: all four existed at its 00:00
        assertThat(idOf(phraseOfDay.phraseOf(day.plusDays(1)))).isEqualTo(at(added, day.plusDays(1)));
    }

    @Test
    void anEmptyLibraryHasNoPhraseOfTheDay() {
        LocalDate day = freshDay();
        isolateLibrary();

        assertThat(phraseOfDay.phraseOfToday()).isEmpty();
        assertThat(phraseOfDay.phraseOf(day)).isEmpty();
        phrase("konbini", "VOCAB");                                  // words only
        assertThat(phraseOfDay.phraseOf(day)).isEmpty();
        long gone = phrase("konbini", "PHRASE");
        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?",
                Timestamp.from(day.atStartOfDay(JAPAN).toInstant().minusSeconds(60)), gone);
        assertThat(phraseOfDay.phraseOf(day)).as("deleted before 00:00 and not now either").isEmpty();
    }

    @Test
    void readingThePhraseOfTheDayWritesNothing() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        phrases(3);
        Integer before = oldTableRows();
        long phrasesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM phrases", Long.class);

        long id = idOf(phraseOfDay.phraseOfToday());
        assertThat(idOf(phraseOfDay.phraseOf(day))).isEqualTo(id);
        JsonNode home = JSON.readTree(body(guestGet("/api/home").andExpect(status().isOk())));
        assertThat(home.path("data").path("phrase").path("id").asLong()).isEqualTo(id);

        // The kept-day table of before (dropped by the contract step) gets no row
        assertThat(oldTableRows()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM phrases", Long.class)).isEqualTo(phrasesBefore);
    }

    @Test
    void aKindChangeDuringTheDayCanMoveThePhraseOfTheDay() {
        // The accepted deviation: the 00:00 set is read with today's kind
        LocalDate day = dayWithEpochModSix(2);                       // epochDay % 3 == 2 and epochDay % 2 == 0
        isolateLibrary();
        List<Long> ids = phrases(3);
        assertThat(idOf(phraseOfDay.phraseOf(day))).as("the third entry").isEqualTo(ids.get(2));

        // Another entry (the first, not the chosen one) becomes a word: the set is {2nd, 3rd}, index 0 → the second
        jdbc.update("UPDATE phrases SET kind = 'VOCAB' WHERE id = ?", ids.get(0));
        assertThat(idOf(phraseOfDay.phraseOf(day))).as("the second entry").isEqualTo(ids.get(1));

        // The chosen entry itself becomes a word: the day's phrase moves too
        jdbc.update("UPDATE phrases SET kind = 'PHRASE' WHERE id = ?", ids.get(0));
        assertThat(idOf(phraseOfDay.phraseOf(day))).isEqualTo(ids.get(2));
        jdbc.update("UPDATE phrases SET kind = 'VOCAB' WHERE id = ?", ids.get(2));
        List<Long> left = List.of(ids.get(0), ids.get(1));
        assertThat(idOf(phraseOfDay.phraseOf(day))).isEqualTo(at(left, day)).isNotEqualTo(ids.get(2));
    }

    // ---------------------------------------------------------------- helpers

    /** The entry of the rule: index (day number modulo the count) of these ids in id order. */
    private static long at(List<Long> ids, LocalDate day) {
        List<Long> sorted = ids.stream().sorted().toList();
        return sorted.get(Math.floorMod(day.toEpochDay(), sorted.size()));
    }

    private static long idOf(Optional<PhraseOfDay> phrase) {
        return phrase.orElseThrow().id();
    }

    /** A fresh far-future Japan day (noon) whose day number modulo 6 is {@code rest}. */
    private LocalDate dayWithEpochModSix(int rest) {
        LocalDate day = freshDay();
        day = day.plusDays(Math.floorMod(rest - day.toEpochDay(), 6));
        setJapanTime(day, LocalTime.NOON);
        assertThat(Math.floorMod(day.toEpochDay(), 6)).isEqualTo(rest);
        return day;
    }

    /** Rows of the old daily_phrases table while it still exists (before the contract step), else null. */
    private Integer oldTableRows() {
        Integer exists = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'daily_phrases'""", Integer.class);
        return exists == null || exists == 0 ? null
                : jdbc.queryForObject("SELECT COUNT(*) FROM daily_phrases", Integer.class);
    }
}
