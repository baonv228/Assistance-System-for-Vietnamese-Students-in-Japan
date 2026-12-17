package com.sep490.vsa.feature.work.calc;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Per-date totals (BR-W20): actual / planned / pending, range clipping, several places, vacation flags. */
class DayTotalsTest {

    private static final LocalDate D14 = LocalDate.of(2026, 12, 14);
    private static final LocalDate D15 = LocalDate.of(2026, 12, 15);
    private static final LocalDate D16 = LocalDate.of(2026, 12, 16);
    private static final LocalDate D17 = LocalDate.of(2026, 12, 17);

    private static ShiftSpan shift(long id, long place, String start, String end, int breakMinutes, Kind kind) {
        return new ShiftSpan(id, place, LocalDateTime.parse(start), LocalDateTime.parse(end), breakMinutes, kind);
    }

    @Test
    void actualPlannedAndPendingAreKeptApart() {
        List<ShiftSpan> shifts = List.of(
                shift(1, 1, "2026-12-15T08:00", "2026-12-15T12:00", 0, Kind.ACTUAL),
                shift(2, 2, "2026-12-15T13:00", "2026-12-15T15:00", 0, Kind.PLANNED),
                shift(3, 3, "2026-12-15T18:00", "2026-12-15T19:00", 0, Kind.PENDING));
        DayTotals totals = DayTotals.of(D14, D16, shifts, Allocation.SPLIT, VacationCalendar.none());
        assertThat(totals.days()).isEqualTo(3);
        assertThat(totals.actual(D15)).isEqualTo(240);
        assertThat(totals.planned(D15)).isEqualTo(180);
        assertThat(totals.pending(D15)).isEqualTo(60);
        assertThat(totals.forecast(D15)).isEqualTo(420);
        assertThat(totals.forecast(D14)).isZero();
        assertThat(totals.actualArray()).containsExactly(0, 240, 0);
        assertThat(totals.plannedArray()).containsExactly(0, 180, 0);
        assertThat(totals.pendingArray()).containsExactly(0, 60, 0);
        assertThat(totals.forecastArray()).containsExactly(0, 420, 0);
    }

    @Test
    void placesOfOneDateAreAddedUp() {
        List<ShiftSpan> shifts = List.of(
                shift(1, 10, "2026-12-15T06:00", "2026-12-15T10:00", 0, Kind.PLANNED),
                shift(2, 20, "2026-12-15T11:00", "2026-12-15T15:00", 30, Kind.PLANNED),
                shift(3, 30, "2026-12-15T18:00", "2026-12-15T22:00", 0, Kind.ACTUAL));
        DayTotals totals = DayTotals.of(D15, D15, shifts, Allocation.START_DAY, VacationCalendar.none());
        assertThat(totals.forecast(D15)).isEqualTo(240 + 210 + 240);
        assertThat(totals.actual(D15)).isEqualTo(240);
    }

    @Test
    void minutesOutsideTheRangeAreIgnored() {
        List<ShiftSpan> shifts = List.of(
                shift(1, 1, "2026-12-14T22:00", "2026-12-15T02:00", 0, Kind.PLANNED),
                shift(2, 1, "2026-12-16T22:00", "2026-12-17T02:00", 0, Kind.PLANNED),
                shift(3, 1, "2026-12-10T08:00", "2026-12-10T12:00", 0, Kind.PLANNED),
                shift(4, 1, "2026-12-20T08:00", "2026-12-20T12:00", 0, Kind.PLANNED));
        DayTotals split = DayTotals.of(D15, D16, shifts, Allocation.SPLIT, VacationCalendar.none());
        assertThat(split.forecastArray()).containsExactly(120, 120);
        DayTotals startDay = DayTotals.of(D15, D16, shifts, Allocation.START_DAY, VacationCalendar.none());
        assertThat(startDay.forecastArray()).containsExactly(0, 240);
    }

    @Test
    void vacationDatesAreFlaggedInclusiveAndClipped() {
        VacationCalendar vacations = new VacationCalendar(List.of(
                new VacationCalendar.Period(1, "Nghỉ đông", D15, D16),
                new VacationCalendar.Period(2, "Trước", LocalDate.of(2026, 12, 1), D14),
                new VacationCalendar.Period(3, "Sau", LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 5))));
        DayTotals totals = DayTotals.of(D14, D17, List.of(), Allocation.SPLIT, vacations);
        assertThat(totals.vacationArray()).containsExactly(true, true, true, false);
        assertThat(totals.vacation(D17)).isFalse();
        DayTotals none = DayTotals.of(D14, D17, List.of(), Allocation.SPLIT, VacationCalendar.none());
        assertThat(none.vacationArray()).containsExactly(false, false, false, false);
    }

    @Test
    void indexesAndCopies() {
        DayTotals totals = DayTotals.of(D14, D16, List.of(
                shift(1, 1, "2026-12-14T08:00", "2026-12-14T09:00", 0, Kind.ACTUAL)), Allocation.SPLIT,
                VacationCalendar.none());
        assertThat(totals.from()).isEqualTo(D14);
        assertThat(totals.to()).isEqualTo(D16);
        assertThat(totals.index(D16)).isEqualTo(2);
        assertThat(totals.contains(D17)).isFalse();
        assertThatThrownBy(() -> totals.index(D17)).isInstanceOf(IllegalArgumentException.class);
        int[] copy = totals.actualArray();
        copy[0] = 999;
        assertThat(totals.actual(D14)).isEqualTo(60);
    }

    @Test
    void anEmptyOrReversedRange() {
        assertThat(DayTotals.of(D15, D15, List.of(), Allocation.SPLIT, VacationCalendar.none()).days()).isEqualTo(1);
        assertThatThrownBy(() -> DayTotals.of(D16, D15, List.of(), Allocation.SPLIT, VacationCalendar.none()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
