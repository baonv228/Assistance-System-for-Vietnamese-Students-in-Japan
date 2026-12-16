package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Random;

import static com.sep490.vsa.feature.work.income.IncomeFixtures.shift;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.t;
import static org.assertj.core.api.Assertions.assertThat;

/** Night minutes 22:00–5:00 (BR-W10, D-18): the window, the declared or assumed night break, the estimate flag. */
class NightMinutesTest {

    private static int span(String start, String end) {
        return NightMinutes.span(t(start), t(end));
    }

    @Test
    void spanExamplesOfTheContract() {
        assertThat(span("2026-12-15T18:00", "2026-12-16T02:00")).isEqualTo(240);
        assertThat(span("2026-12-15T21:00", "2026-12-15T23:00")).isEqualTo(60);
        assertThat(span("2026-12-15T04:00", "2026-12-15T06:00")).isEqualTo(60);
        assertThat(span("2026-12-15T22:00", "2026-12-16T05:00")).isEqualTo(420);
        assertThat(span("2026-12-15T05:00", "2026-12-15T22:00")).isZero();
        assertThat(span("2026-12-15T23:00", "2026-12-16T23:00")).as("24 hours from 23:00").isEqualTo(420);
    }

    @Test
    void spanEdges() {
        assertThat(span("2026-12-15T00:00", "2026-12-16T00:00")).as("a whole date: 0–5 + 22–24").isEqualTo(420);
        assertThat(span("2026-12-15T22:00", "2026-12-16T22:00")).isEqualTo(420);
        assertThat(span("2026-12-15T05:00", "2026-12-16T05:00")).isEqualTo(420);
        assertThat(span("2026-12-15T03:00", "2026-12-15T04:00")).isEqualTo(60);
        assertThat(span("2026-12-15T21:59", "2026-12-15T22:01")).isEqualTo(1);
        assertThat(span("2026-12-15T04:59", "2026-12-15T05:01")).isEqualTo(1);
        assertThat(span("2026-12-15T22:00", "2026-12-15T22:00")).as("empty").isZero();
        assertThat(span("2026-12-15T23:00", "2026-12-15T22:00")).as("end before start").isZero();
        assertThat(span("2026-12-31T20:00", "2027-01-01T06:00")).as("across the year").isEqualTo(420);
        assertThat(span("2026-02-28T23:30", "2026-03-01T00:30")).as("across the month").isEqualTo(60);
        assertThat(span("2028-02-28T23:00", "2028-02-29T01:00")).as("leap day").isEqualTo(120);
    }

    /** Requirement §7.2: 18:00–02:00 with a 60-minute break. */
    @Test
    void theRequirementExample() {
        IncomeShift before = shift(1, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, 0, Kind.PLANNED);
        assertThat(NightMinutes.assumedNightBreak(before)).isZero();
        assertThat(NightMinutes.worked(before)).as("break before 22:00").isEqualTo(240);
        assertThat(NightMinutes.estimated(before)).isFalse();

        IncomeShift after = shift(2, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, 60, Kind.PLANNED);
        assertThat(NightMinutes.assumedNightBreak(after)).isEqualTo(60);
        assertThat(NightMinutes.worked(after)).as("break after 22:00").isEqualTo(180);
        assertThat(NightMinutes.estimated(after)).isFalse();

        IncomeShift unknown = shift(3, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, null, Kind.PLANNED);
        assertThat(NightMinutes.assumedNightBreak(unknown)).as("put outside the window").isZero();
        assertThat(NightMinutes.worked(unknown)).isEqualTo(240);
        assertThat(NightMinutes.estimated(unknown)).isTrue();
    }

    @Test
    void anUndeclaredBreakGoesOutsideTheWindowAsFarAsItFits() {
        // 20:00–04:00 (480): 120 outside the window, 360 inside; a 150-minute break cannot all lie outside
        IncomeShift shift = shift(1, 1, "2026-12-15T20:00", "2026-12-16T04:00", 150, null, Kind.PLANNED);
        assertThat(NightMinutes.span(shift)).isEqualTo(360);
        assertThat(NightMinutes.forcedNightBreak(shift)).isEqualTo(30);
        assertThat(NightMinutes.assumedNightBreak(shift)).isEqualTo(30);
        assertThat(NightMinutes.worked(shift)).isEqualTo(330).isEqualTo(shift.minutes());
        assertThat(NightMinutes.estimated(shift)).isTrue();

        IncomeShift declared = shift(2, 1, "2026-12-15T20:00", "2026-12-16T04:00", 150, 100, Kind.PLANNED);
        assertThat(NightMinutes.worked(declared)).isEqualTo(260);
        assertThat(NightMinutes.estimated(declared)).isFalse();
    }

    @Test
    void aDeclarationTheShiftCannotHoldCountsAsTheForcedPart() {
        // 22:00–05:00 lies wholly in the window: its 60-minute break is a night break whatever is declared
        IncomeShift allNight = shift(1, 1, "2026-12-15T22:00", "2026-12-16T05:00", 60, 0, Kind.ACTUAL);
        assertThat(NightMinutes.forcedNightBreak(allNight)).isEqualTo(60);
        assertThat(NightMinutes.assumedNightBreak(allNight)).isEqualTo(60);
        assertThat(NightMinutes.worked(allNight)).as("never more than the worked minutes").isEqualTo(360)
                .isEqualTo(allNight.minutes());
        IncomeShift undeclared = shift(2, 1, "2026-12-15T22:00", "2026-12-16T05:00", 60, null, Kind.ACTUAL);
        assertThat(NightMinutes.worked(undeclared)).isEqualTo(360);
        assertThat(NightMinutes.estimated(undeclared)).as("the contract's rule: not declared, break, night")
                .isTrue();
        // 20:00–04:00 with 150 minutes' break: at least 30 of them are at night; 10 declared counts 30
        IncomeShift tooFew = shift(3, 1, "2026-12-15T20:00", "2026-12-16T04:00", 150, 10, Kind.PLANNED);
        assertThat(NightMinutes.assumedNightBreak(tooFew)).isEqualTo(30);
        assertThat(NightMinutes.worked(tooFew)).isEqualTo(330);
    }

    @Test
    void notAnEstimateWithoutABreakOrWithoutNightMinutes() {
        IncomeShift noBreak = shift(1, 1, "2026-12-15T18:00", "2026-12-16T02:00", 0, null, Kind.PLANNED);
        assertThat(NightMinutes.estimated(noBreak)).isFalse();
        assertThat(NightMinutes.worked(noBreak)).isEqualTo(240);
        IncomeShift day = shift(2, 1, "2026-12-15T09:00", "2026-12-15T18:00", 60, null, Kind.PLANNED);
        assertThat(NightMinutes.estimated(day)).isFalse();
        assertThat(NightMinutes.worked(day)).isZero();
        assertThat(NightMinutes.assumedNightBreak(day)).isZero();
    }

    @Test
    void aWholeDayShift() {
        // 24 hours from 09:00 with 120 minutes' break: 1,020 minutes outside the window hold the whole break
        IncomeShift shift = shift(1, 1, "2026-10-10T09:00", "2026-10-11T09:00", 120, null, Kind.PLANNED);
        assertThat(NightMinutes.span(shift)).isEqualTo(420);
        assertThat(NightMinutes.worked(shift)).isEqualTo(420);
        assertThat(NightMinutes.estimated(shift)).isTrue();
        IncomeShift declared = shift(2, 1, "2026-10-10T09:00", "2026-10-11T09:00", 120, 120, Kind.PLANNED);
        assertThat(NightMinutes.worked(declared)).isEqualTo(300);
    }

    /** Naive count: every minute of [start, end) whose time of day is 22:00 or later, or before 05:00. */
    private static int naiveSpan(LocalDateTime start, LocalDateTime end) {
        int count = 0;
        for (LocalDateTime m = start; m.isBefore(end); m = m.plusMinutes(1)) {
            int minuteOfDay = m.getHour() * 60 + m.getMinute();
            if (minuteOfDay >= 22 * 60 || minuteOfDay < 5 * 60) {
                count++;
            }
        }
        return count;
    }

    @Test
    void propertyNightMinutesStayWithinTheShift() {
        Random random = new Random(20261216L);
        LocalDate base = LocalDate.of(2026, 1, 1);
        int nightShifts = 0;
        for (int i = 0; i < 3_000; i++) {
            LocalDateTime start = base.atStartOfDay().plusMinutes(random.nextInt(400 * 1440));
            int duration = 1 + random.nextInt(ShiftMinutes.MAX_SHIFT_MINUTES);
            LocalDateTime end = start.plusMinutes(duration);
            int breakMinutes = random.nextInt(3) == 0 ? 0 : random.nextInt(duration);
            int span = NightMinutes.span(start, end);
            // any 24 hours hold exactly 7 hours of the window
            assertThat(span).isEqualTo(naiveSpan(start, end)).isBetween(0, Math.min(duration, 420));
            Integer declared = random.nextBoolean() ? null : random.nextInt(Math.min(breakMinutes, span) + 1);
            IncomeShift shift = new IncomeShift(i, 1, start, end, breakMinutes, declared, Kind.PLANNED);
            int worked = NightMinutes.worked(shift);
            int assumed = NightMinutes.assumedNightBreak(shift);
            String about = start + " +" + duration + " break " + breakMinutes + " night " + declared;
            assertThat(worked).as(about).isBetween(0, Math.min(span, shift.minutes()));
            assertThat(assumed).as(about).isBetween(0, breakMinutes);
            if (declared != null) {
                assertThat(assumed).as(about).isGreaterThanOrEqualTo(declared);
            }
            assertThat(NightMinutes.estimated(shift)).as(about)
                    .isEqualTo(declared == null && breakMinutes > 0 && span > 0);
            if (span > 0) {
                nightShifts++;
            }
        }
        assertThat(nightShifts).as("the generator must reach the night window").isGreaterThan(1_000);
    }
}
