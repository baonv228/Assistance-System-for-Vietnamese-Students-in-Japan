package com.sep490.vsa.feature.work.calc;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Random;
import java.util.SortedMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

/**
 * Minutes of one shift (BR-W02, BR-W03): duration, break, the SPLIT allocation at 00:00 with the break shared by
 * largest remainder (ties to the earlier date), START_DAY, month/year ends and the leap day.
 */
class ShiftMinutesTest {

    private static LocalDateTime t(String value) {
        return LocalDateTime.parse(value);
    }

    private static SortedMap<LocalDate, Integer> split(String start, String end, int breakMinutes) {
        return ShiftMinutes.perDay(t(start), t(end), breakMinutes, Allocation.SPLIT);
    }

    private static SortedMap<LocalDate, Integer> startDay(String start, String end, int breakMinutes) {
        return ShiftMinutes.perDay(t(start), t(end), breakMinutes, Allocation.START_DAY);
    }

    private static LocalDate d(String value) {
        return LocalDate.parse(value);
    }

    @Test
    void aPlainShiftIsItsLengthOnItsDate() {
        assertThat(ShiftMinutes.duration(t("2026-12-15T09:00"), t("2026-12-15T13:30"))).isEqualTo(270);
        assertThat(ShiftMinutes.worked(t("2026-12-15T09:00"), t("2026-12-15T13:30"), 0)).isEqualTo(270);
        assertThat(split("2026-12-15T09:00", "2026-12-15T13:30", 0)).containsExactly(entry(d("2026-12-15"), 270));
        assertThat(ShiftMinutes.crossesMidnight(t("2026-12-15T09:00"), t("2026-12-15T13:30"))).isFalse();
    }

    @Test
    void theBreakIsNotWorked() {
        assertThat(ShiftMinutes.worked(t("2026-12-15T09:00"), t("2026-12-15T17:00"), 60)).isEqualTo(420);
        assertThat(split("2026-12-15T09:00", "2026-12-15T17:00", 60)).containsExactly(entry(d("2026-12-15"), 420));
        assertThat(startDay("2026-12-15T09:00", "2026-12-15T17:00", 60)).containsExactly(entry(d("2026-12-15"), 420));
    }

    @Test
    void aShiftOfExactly24HoursFromMidnightStaysOnOneDate() {
        assertThat(ShiftMinutes.duration(t("2026-12-15T00:00"), t("2026-12-16T00:00")))
                .isEqualTo(ShiftMinutes.MAX_SHIFT_MINUTES);
        assertThat(split("2026-12-15T00:00", "2026-12-16T00:00", 0)).containsExactly(entry(d("2026-12-15"), 1440));
        assertThat(ShiftMinutes.crossesMidnight(t("2026-12-15T00:00"), t("2026-12-16T00:00"))).isFalse();
    }

    @Test
    void aShiftOf24HoursFromTheMorningIsCutAtMidnight() {
        // 08:00–08:00: parts 960 / 480, break 60 shared 40 / 20 exactly
        assertThat(split("2026-12-15T08:00", "2026-12-16T08:00", 60))
                .containsExactly(entry(d("2026-12-15"), 920), entry(d("2026-12-16"), 460));
        assertThat(startDay("2026-12-15T08:00", "2026-12-16T08:00", 60)).containsExactly(entry(d("2026-12-15"), 1380));
    }

    @Test
    void aShiftEndingAt2359StaysOnItsDate() {
        assertThat(split("2026-12-15T00:00", "2026-12-15T23:59", 0)).containsExactly(entry(d("2026-12-15"), 1439));
        // 23:59–00:01 touches two dates with one minute each
        assertThat(split("2026-12-15T23:59", "2026-12-16T00:01", 0))
                .containsExactly(entry(d("2026-12-15"), 1), entry(d("2026-12-16"), 1));
        assertThat(ShiftMinutes.crossesMidnight(t("2026-12-15T23:59"), t("2026-12-16T00:01"))).isTrue();
    }

    @Test
    void theContractExampleOfANightShift() {
        // 22:00–06:00, break 60: parts 120 / 360, break 15 / 45 → 105 / 315
        assertThat(split("2026-12-15T22:00", "2026-12-16T06:00", 60))
                .containsExactly(entry(d("2026-12-15"), 105), entry(d("2026-12-16"), 315));
        assertThat(startDay("2026-12-15T22:00", "2026-12-16T06:00", 60)).containsExactly(entry(d("2026-12-15"), 420));
        assertThat(ShiftMinutes.crossesMidnight(t("2026-12-15T22:00"), t("2026-12-16T06:00"))).isTrue();
    }

    @Test
    void anEqualRemainderGoesToTheEarlierDate() {
        // parts 60 / 60, break 1: 0.5 / 0.5 → the earlier date takes the minute
        assertThat(split("2026-12-15T23:00", "2026-12-16T01:00", 1))
                .containsExactly(entry(d("2026-12-15"), 59), entry(d("2026-12-16"), 60));
        // break 3: 1.5 / 1.5 → 2 / 1
        assertThat(split("2026-12-15T23:00", "2026-12-16T01:00", 3))
                .containsExactly(entry(d("2026-12-15"), 58), entry(d("2026-12-16"), 59));
    }

    @Test
    void theLargestRemainderWinsWhereverItIs() {
        // parts 120 / 60, break 10: 6.67 / 3.33 → 7 / 3
        assertThat(split("2026-12-15T22:00", "2026-12-16T01:00", 10))
                .containsExactly(entry(d("2026-12-15"), 113), entry(d("2026-12-16"), 57));
        // parts 60 / 120, break 10: 3.33 / 6.67 → 3 / 7 (the later date has the larger remainder)
        assertThat(split("2026-12-15T23:00", "2026-12-16T02:00", 10))
                .containsExactly(entry(d("2026-12-15"), 57), entry(d("2026-12-16"), 113));
    }

    @Test
    void aShiftEndingAtMidnightHasOnePart() {
        assertThat(split("2026-12-15T08:00", "2026-12-16T00:00", 60)).containsExactly(entry(d("2026-12-15"), 900));
        assertThat(split("2026-12-15T16:00", "2026-12-16T00:00", 0)).containsExactly(entry(d("2026-12-15"), 480));
        assertThat(ShiftMinutes.crossesMidnight(t("2026-12-15T16:00"), t("2026-12-16T00:00"))).isFalse();
    }

    @Test
    void startDayPutsEveryMinuteOnTheStartDate() {
        assertThat(startDay("2026-12-15T20:00", "2026-12-16T04:00", 30)).containsExactly(entry(d("2026-12-15"), 450));
    }

    @Test
    void theYearChangesAtTheEndOfDecember() {
        // 31/12 20:00 – 01/01 04:00, break 30: 240 / 240 → 15 / 15
        assertThat(split("2026-12-31T20:00", "2027-01-01T04:00", 30))
                .containsExactly(entry(d("2026-12-31"), 225), entry(d("2027-01-01"), 225));
        assertThat(split("2026-11-30T23:00", "2026-12-01T01:00", 0))
                .containsExactly(entry(d("2026-11-30"), 60), entry(d("2026-12-01"), 60));
    }

    @Test
    void theLeapDayIsADateOfItsOwn() {
        assertThat(split("2028-02-28T22:00", "2028-02-29T02:00", 0))
                .containsExactly(entry(d("2028-02-28"), 120), entry(d("2028-02-29"), 120));
        assertThat(split("2028-02-29T21:00", "2028-03-01T01:00", 20))
                .containsExactly(entry(d("2028-02-29"), 165), entry(d("2028-03-01"), 55));
        // 2027 has no 29/02
        assertThat(split("2027-02-28T22:00", "2027-03-01T02:00", 0))
                .containsExactly(entry(d("2027-02-28"), 120), entry(d("2027-03-01"), 120));
    }

    @Test
    void thePartsAlwaysAddUpToTheWorkedMinutes() {
        Random random = new Random(20261215L);
        LocalDateTime base = t("2026-01-01T00:00");
        for (int i = 0; i < 5_000; i++) {
            LocalDateTime start = base.plusMinutes(random.nextInt(400 * 1440));
            int duration = 1 + random.nextInt(ShiftMinutes.MAX_SHIFT_MINUTES);
            int breakMinutes = random.nextInt(duration);
            LocalDateTime end = start.plusMinutes(duration);
            int worked = ShiftMinutes.worked(start, end, breakMinutes);
            SortedMap<LocalDate, Integer> parts = ShiftMinutes.perDay(start, end, breakMinutes, Allocation.SPLIT);
            assertThat(parts.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(worked);
            assertThat(parts.values()).allMatch(v -> v >= 0);
            assertThat(parts.size()).isBetween(1, 2);
            assertThat(parts.firstKey()).isEqualTo(start.toLocalDate());
            assertThat(parts.size() == 2).isEqualTo(ShiftMinutes.crossesMidnight(start, end));
            Map<LocalDate, Integer> whole = ShiftMinutes.perDay(start, end, breakMinutes, Allocation.START_DAY);
            assertThat(whole).containsExactly(entry(start.toLocalDate(), worked));
        }
    }

    @Test
    void splitRefusesAShiftThatIsNotOne() {
        assertThatThrownBy(() -> split("2026-12-15T10:00", "2026-12-15T10:00", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> split("2026-12-15T10:00", "2026-12-15T09:00", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> split("2026-12-15T10:00", "2026-12-15T11:00", -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> split("2026-12-15T10:00", "2026-12-15T11:00", 61))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aShiftSpanChecksItsOwnValues() {
        assertThatThrownBy(() -> new ShiftSpan(1, 1, t("2026-12-15T10:00"), t("2026-12-16T10:01"), 0,
                ShiftSpan.Kind.PLANNED)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftSpan(1, 1, t("2026-12-15T10:00"), t("2026-12-15T11:00"), 60,
                ShiftSpan.Kind.PLANNED)).isInstanceOf(IllegalArgumentException.class);
        ShiftSpan ok = new ShiftSpan(1, 1, t("2026-12-15T10:00"), t("2026-12-15T11:00"), 59, ShiftSpan.Kind.PENDING);
        assertThat(ok.minutes()).isEqualTo(1);
        assertThat(ok.planned()).isTrue();
    }
}
