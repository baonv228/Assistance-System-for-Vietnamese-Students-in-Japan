package com.sep490.vsa.feature.phrase;

import com.sep490.vsa.feature.quest.QuestTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K1 tester: the exact edges of the 00:00 set of "Câu tiếng Nhật hôm nay" ({@link PhraseOfDayService}: PHRASE entries
 * with {@code created_at < 00:00} and {@code deleted_at} null or {@code >= 00:00} of the Japan day). Each case uses two
 * entries on a day with an odd day number, so the second entry (higher id) is chosen exactly when both are in the set
 * and the first one when only it is: the outcome tells which side of 00:00 the edge entry fell on.
 */
class PhraseOfDayBoundaryFlowTest extends QuestTestSupport {

    @Autowired
    private PhraseOfDayService phraseOfDay;

    @Test
    void anEntryCreatedExactlyAt0000CountsOnlyFromTheNextDayButOneCreatedASecondBeforeCountsThatDay() {
        LocalDate day = oddDay();
        isolateLibrary();
        List<Long> ids = phrases(2);                                  // both made with the real time: before 00:00
        long older = ids.get(0);
        long edge = ids.get(1);
        Instant start = day.atStartOfDay(JAPAN).toInstant();

        jdbc.update("UPDATE phrases SET created_at = ? WHERE id = ?", Timestamp.from(start), edge);
        assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).as("created at 00:00: not in that day's set")
                .isEqualTo(older);
        assertThat(phraseOfDay.phraseOfToday().orElseThrow().id()).isEqualTo(older);
        LocalDate next = day.plusDays(1);                              // even day number: index 0 of two
        LocalDate afterNext = day.plusDays(2);                         // odd again: index 1 of two
        assertThat(phraseOfDay.phraseOf(next).orElseThrow().id()).isEqualTo(older);
        assertThat(phraseOfDay.phraseOf(afterNext).orElseThrow().id()).as("in the set from the next day on")
                .isEqualTo(edge);

        jdbc.update("UPDATE phrases SET created_at = ? WHERE id = ?", Timestamp.from(start.minusSeconds(1)), edge);
        assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).as("created at 23:59:59 the day before")
                .isEqualTo(edge);
    }

    @Test
    void anEntryDeletedExactlyAt0000StaysThatDayButOneDeletedASecondBeforeDoesNot() {
        LocalDate day = oddDay();
        isolateLibrary();
        List<Long> ids = phrases(2);
        long kept = ids.get(0);
        long edge = ids.get(1);
        Instant start = day.atStartOfDay(JAPAN).toInstant();

        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?", Timestamp.from(start), edge);
        assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).as("deleted at 00:00: still that day's")
                .isEqualTo(edge);
        assertThat(phraseOfDay.phraseOf(day.plusDays(2)).orElseThrow().id()).as("gone from the next day on")
                .isEqualTo(kept);

        jdbc.update("UPDATE phrases SET deleted_at = ? WHERE id = ?", Timestamp.from(start.minusSeconds(1)), edge);
        assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).as("deleted at 23:59:59 the day before")
                .isEqualTo(kept);
    }

    /** A fresh far-future Japan day (noon) with an odd day number. */
    private LocalDate oddDay() {
        LocalDate day = freshDay();
        if (Math.floorMod(day.toEpochDay(), 2) == 0) {
            day = day.plusDays(1);
        }
        setJapanTime(day, LocalTime.NOON);
        assertThat(Math.floorMod(day.toEpochDay(), 2)).isEqualTo(1);
        return day;
    }
}
