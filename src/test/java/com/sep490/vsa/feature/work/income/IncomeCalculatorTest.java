package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import com.sep490.vsa.feature.work.rules.RuleBook;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.sep490.vsa.feature.work.income.IncomeFixtures.d;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.on;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.replacing;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.shift;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.version;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.wage;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.weekdays;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Estimated income (requirement §7, BR-W19, D-17…D-21): the wage in force on the start date, exact numerators rounded
 * once per (month, place, component), night and overtime premiums on top of each other, transport once per date and
 * place, and the income compared with the reference thresholds.
 */
class IncomeCalculatorTest {

    private static final RuleBook RULES = RuleBook.defaults();
    private static final YearMonth OCT = YearMonth.of(2026, 10);
    private static final YearMonth NOV = YearMonth.of(2026, 11);

    private static IncomeLine line(IncomeReport report, YearMonth month, long place) {
        return report.lines().stream().filter(l -> l.month().equals(month) && l.placeId() == place).findFirst()
                .orElseThrow(() -> new AssertionError("no line " + month + ":" + place + " in " + report.lines()));
    }

    /** 20 shifts of 4 hours (80 h) on the first 20 weekdays of the month at place 1, ids from {@code firstId}. */
    private static List<IncomeShift> eightyHours(int year, int month, long firstId) {
        List<IncomeShift> out = new ArrayList<>();
        List<LocalDate> days = weekdays(year, month);
        for (int k = 0; k < 20; k++) {
            out.add(on(firstId + k, 1, days.get(k), 240, Kind.ACTUAL));
        }
        return out;
    }

    // ------------------------------------------------------------ requirement examples

    /** Requirement: 1,100 yen × 80 h in October = 88,000 yen. */
    @Test
    void octoberEightyHoursAt1100() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1100, 25, 0)));
        IncomeReport report = IncomeCalculator.compute(eightyHours(2026, 10, 1), wages, RULES, d("2026-10-01"),
                d("2026-10-31"));
        assertThat(report.lines()).hasSize(1);
        IncomeLine october = line(report, OCT, 1);
        assertThat(october.minutes()).isEqualTo(4800);
        assertThat(october.shifts()).isEqualTo(20);
        assertThat(october.baseYen()).isEqualTo(88_000);
        assertThat(october.nightYen()).isZero();
        assertThat(october.overtimeYen()).isZero();
        assertThat(october.transportYen()).isZero();
        assertThat(october.grossYen()).isEqualTo(88_000);
        assertThat(october.workDays()).isEqualTo(20);
        assertThat(october.minutesWithoutWage()).isZero();
        assertThat(october.nightEstimated()).isFalse();
        assertThat(Yen.format(october.grossYen())).isEqualTo("88.000 yên");
    }

    /** Requirement (BR-W19): a raise to 1,200 from 1 November gives 96,000 for November and October stays 88,000. */
    @Test
    void aNovemberRaiseLeavesOctoberAsItWas() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1100, 25, 0), wage(2, 1, "2026-11-01", 1200, 25, 0)));
        List<IncomeShift> shifts = new ArrayList<>(eightyHours(2026, 10, 1));
        shifts.addAll(eightyHours(2026, 11, 101));
        IncomeReport report = IncomeCalculator.compute(shifts, wages, RULES, d("2026-10-01"), d("2026-11-30"));
        assertThat(report.lines()).extracting(IncomeLine::month).containsExactly(OCT, NOV);
        assertThat(line(report, OCT, 1).grossYen()).isEqualTo(88_000);
        assertThat(line(report, NOV, 1).grossYen()).isEqualTo(96_000);
        // the same October with only the old version: nothing moved
        IncomeReport before = IncomeCalculator.compute(eightyHours(2026, 10, 1),
                new WageTable(List.of(wage(1, 1, null, 1100, 25, 0))), RULES, d("2026-10-01"), d("2026-10-31"));
        assertThat(before.lines()).containsExactly(line(report, OCT, 1));
    }

    /** Requirement §7.2: 18:00–02:00, 60 minutes' break after 22:00, 1,200 yen, 25 %: base 8,400, night 900. */
    @Test
    void theNightExample() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1200, 25, 0)));
        IncomeLine declared60 = line(IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, 60, Kind.ACTUAL)), wages, RULES,
                d("2026-12-01"), d("2026-12-31")), YearMonth.of(2026, 12), 1);
        assertThat(declared60.minutes()).isEqualTo(420);
        assertThat(declared60.baseYen()).isEqualTo(8_400);
        assertThat(declared60.nightMinutes()).isEqualTo(180);
        assertThat(declared60.nightYen()).isEqualTo(900);
        assertThat(declared60.overtimeYen()).isZero();
        assertThat(declared60.grossYen()).isEqualTo(9_300);
        assertThat(declared60.nightEstimated()).isFalse();

        IncomeLine declared0 = line(IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, 0, Kind.ACTUAL)), wages, RULES,
                d("2026-12-01"), d("2026-12-31")), YearMonth.of(2026, 12), 1);
        assertThat(declared0.nightMinutes()).isEqualTo(240);
        assertThat(declared0.nightYen()).isEqualTo(1_200);
        assertThat(declared0.nightEstimated()).isFalse();

        IncomeLine undeclared = line(IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-15T18:00", "2026-12-16T02:00", 60, null, Kind.ACTUAL)), wages, RULES,
                d("2026-12-01"), d("2026-12-31")), YearMonth.of(2026, 12), 1);
        assertThat(undeclared.nightMinutes()).isEqualTo(240);
        assertThat(undeclared.nightYen()).isEqualTo(1_200);
        assertThat(undeclared.nightEstimated()).isTrue();
    }

    // ------------------------------------------------------------ wages

    @Test
    void aRaiseOnThe15thSplitsTheMonth() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 300),
                wage(2, 1, "2026-11-15", 1100, 25, 500)));
        IncomeReport report = IncomeCalculator.compute(List.of(
                on(1, 1, d("2026-11-10"), 240, Kind.ACTUAL),
                on(2, 1, d("2026-11-14"), 240, Kind.ACTUAL),
                on(3, 1, d("2026-11-15"), 240, Kind.PLANNED),
                on(4, 1, d("2026-11-20"), 240, Kind.PLANNED)), wages, RULES, d("2026-11-01"), d("2026-11-30"));
        IncomeLine november = line(report, NOV, 1);
        assertThat(november.baseYen()).as("2 × 4,000 + 2 × 4,400").isEqualTo(16_800);
        assertThat(november.transportYen()).as("2 × 300 + 2 × 500").isEqualTo(1_600);
        assertThat(november.workDays()).isEqualTo(4);
        assertThat(november.grossYen()).isEqualTo(18_400);
    }

    @Test
    void shiftsWithoutAWageCountOnlyTheirMinutes() {
        // the wage starts on 15/11: the shift of 10/11 has none; place 2 has no wage at all
        WageTable wages = new WageTable(List.of(wage(1, 1, "2026-11-15", 1000, 25, 300)));
        IncomeReport report = IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-11-10T20:00", "2026-11-11T02:00", 30, null, Kind.ACTUAL),
                on(2, 1, d("2026-11-20"), 240, Kind.ACTUAL),
                on(3, 2, d("2026-11-21"), 300, Kind.ACTUAL)), wages, RULES, d("2026-11-01"), d("2026-11-30"));
        IncomeLine place1 = line(report, NOV, 1);
        assertThat(place1.shifts()).isEqualTo(2);
        assertThat(place1.minutes()).isEqualTo(330 + 240);
        assertThat(place1.minutesWithoutWage()).isEqualTo(330);
        assertThat(place1.baseYen()).isEqualTo(4_000);
        assertThat(place1.nightMinutes()).as("only shifts with a wage").isZero();
        assertThat(place1.nightEstimated()).as("only shifts with a wage").isFalse();
        assertThat(place1.workDays()).isEqualTo(1);
        assertThat(place1.transportYen()).isEqualTo(300);
        // a line also when every shift is without a wage
        IncomeLine place2 = line(report, NOV, 2);
        assertThat(place2.shifts()).isEqualTo(1);
        assertThat(place2.minutes()).isEqualTo(300);
        assertThat(place2.minutesWithoutWage()).isEqualTo(300);
        assertThat(place2.grossYen()).isZero();
        assertThat(place2.workDays()).isZero();
        assertThat(IncomeReport.sum(report.month(NOV)).minutesWithoutWage()).isEqualTo(630);
    }

    @Test
    void theVersionsOwnNightPremiumCountsNotTheLaw() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1200, 30, 0)));
        IncomeLine line = line(IncomeCalculator.compute(List.of(shift(1, 1, "2026-12-15T22:00",
                "2026-12-15T23:00")), wages, RULES, d("2026-12-15"), d("2026-12-15")), YearMonth.of(2026, 12), 1);
        assertThat(line.nightYen()).as("1,200 × 60 × 30 % / 60").isEqualTo(360);
        // 0 % paid: no night money, the minutes still show
        IncomeLine none = line(IncomeCalculator.compute(List.of(shift(1, 1, "2026-12-15T22:00",
                "2026-12-15T23:00")), new WageTable(List.of(wage(1, 1, null, 1200, 0, 0))), RULES, d("2026-12-15"),
                d("2026-12-15")), YearMonth.of(2026, 12), 1);
        assertThat(none.nightMinutes()).isEqualTo(60);
        assertThat(none.nightYen()).isZero();
    }

    // ------------------------------------------------------------ transport

    @Test
    void transportOncePerDateAndPlaceAndOvertimeOnTheLaterShift() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 200), wage(2, 2, null, 1200, 25, 300)));
        IncomeReport report = IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-08T09:00", "2026-12-08T12:00"),     // place 1, 180
                shift(2, 1, "2026-12-08T13:00", "2026-12-08T14:00"),     // place 1, 60
                shift(3, 2, "2026-12-08T15:00", "2026-12-08T20:00")),    // place 2, 300 → 540 on the date
                wages, RULES, d("2026-12-01"), d("2026-12-31"));
        YearMonth dec = YearMonth.of(2026, 12);
        IncomeLine place1 = line(report, dec, 1);
        assertThat(place1.shifts()).isEqualTo(2);
        assertThat(place1.workDays()).isEqualTo(1);
        assertThat(place1.transportYen()).isEqualTo(200);
        assertThat(place1.baseYen()).isEqualTo(4_000);
        assertThat(place1.overtimeMinutes()).isZero();
        IncomeLine place2 = line(report, dec, 2);
        assertThat(place2.workDays()).isEqualTo(1);
        assertThat(place2.transportYen()).isEqualTo(300);
        assertThat(place2.baseYen()).isEqualTo(6_000);
        assertThat(place2.overtimeMinutes()).as("the date's 60 minutes past 8 h").isEqualTo(60);
        assertThat(place2.overtimeYen()).as("1,200 × 60 × 25 % / 60").isEqualTo(300);
    }

    // ------------------------------------------------------------ overtime and night together

    @Test
    void nightAndOvertimePremiumsAddUp() {
        // 16:00–02:00, 60 minutes' break before 22:00: 540 worked, 240 at night, 60 past 8 h (01:00–02:00, at night)
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 0)));
        IncomeLine line = line(IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-15T16:00", "2026-12-16T02:00", 60, 0, Kind.ACTUAL)), wages, RULES,
                d("2026-12-01"), d("2026-12-31")), YearMonth.of(2026, 12), 1);
        assertThat(line.baseYen()).isEqualTo(9_000);
        assertThat(line.nightYen()).isEqualTo(1_000);
        assertThat(line.overtimeYen()).isEqualTo(250);
        assertThat(line.grossYen()).isEqualTo(10_250);
        assertThat(line.nightMinutes()).isEqualTo(240);
        assertThat(line.overtimeMinutes()).isEqualTo(60);
    }

    @Test
    void overtimeUsesTheRateOnTheStartDate() {
        RuleBook rates = replacing(RuleBook.OVERTIME_PREMIUM,
                version(RuleBook.OVERTIME_PREMIUM, "2000-01-01", "2026-12-16", null, 25, null),
                version(RuleBook.OVERTIME_PREMIUM, "2026-12-16", null, null, 50, null));
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1200, 25, 0)));
        IncomeReport report = IncomeCalculator.compute(List.of(
                on(1, 1, d("2026-12-15"), 540, Kind.ACTUAL),
                on(2, 1, d("2026-12-16"), 540, Kind.ACTUAL)), wages, rates, d("2026-12-01"), d("2026-12-31"));
        // 60 at 25 % (300) + 60 at 50 % (600)
        assertThat(line(report, YearMonth.of(2026, 12), 1).overtimeYen()).isEqualTo(900);
        // no version: the minutes still show, no money
        IncomeLine none = line(IncomeCalculator.compute(List.of(on(1, 1, d("2026-12-15"), 540, Kind.ACTUAL)), wages,
                without(RuleBook.OVERTIME_PREMIUM), d("2026-12-01"), d("2026-12-31")), YearMonth.of(2026, 12), 1);
        assertThat(none.overtimeMinutes()).isEqualTo(60);
        assertThat(none.overtimeYen()).isZero();
    }

    @Test
    void aWeekAcrossTwoMonthsNeedsItsWholeWeek() {
        // Mon 28/09 – Fri 02/10: 8 h a day, Sat 03/10: 4 h → the Saturday is 240 weekly overtime
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 100)));
        List<IncomeShift> week = new ArrayList<>();
        for (int k = 0; k < 5; k++) {
            week.add(on(k + 1, 1, d("2026-09-28").plusDays(k), 480, Kind.ACTUAL));
        }
        week.add(on(6, 1, d("2026-10-03"), 240, Kind.ACTUAL));
        IncomeReport report = IncomeCalculator.compute(week, wages, RULES, d("2026-10-01"), d("2026-10-31"));
        assertThat(report.lines()).as("September shifts count for the week but are not reported").hasSize(1);
        IncomeLine october = line(report, OCT, 1);
        assertThat(october.shifts()).isEqualTo(3);
        assertThat(october.overtimeMinutes()).isEqualTo(240);
        assertThat(october.overtimeYen()).isEqualTo(1_000);
        assertThat(october.transportYen()).isEqualTo(300);
        // without the September dates the week looks shorter
        IncomeReport cut = IncomeCalculator.compute(week.subList(3, 6), wages, RULES, d("2026-10-01"),
                d("2026-10-31"));
        assertThat(line(cut, OCT, 1).overtimeMinutes()).isZero();
    }

    // ------------------------------------------------------------ dates

    @Test
    void aShiftBelongsToTheMonthAndYearItStarts() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 100)));
        IncomeShift halloween = shift(1, 1, "2026-10-31T22:00", "2026-11-01T06:00");
        IncomeReport report = IncomeCalculator.compute(List.of(halloween), wages, RULES, d("2026-10-01"),
                d("2026-11-30"));
        assertThat(report.lines()).extracting(IncomeLine::month).containsExactly(OCT);
        assertThat(line(report, OCT, 1).nightMinutes()).isEqualTo(420);
        assertThat(IncomeCalculator.compute(List.of(halloween), wages, RULES, d("2026-11-01"), d("2026-11-30"))
                .lines()).isEmpty();

        IncomeShift newYear = shift(2, 1, "2026-12-31T20:00", "2027-01-01T04:00");
        assertThat(IncomeCalculator.compute(List.of(newYear), wages, RULES, d("2027-01-01"), d("2027-12-31"))
                .lines()).isEmpty();
        IncomeReport december = IncomeCalculator.compute(List.of(newYear), wages, RULES, d("2026-01-01"),
                d("2026-12-31"));
        assertThat(december.lines()).singleElement().satisfies(l -> {
            assertThat(l.month()).isEqualTo(YearMonth.of(2026, 12));
            assertThat(l.minutes()).isEqualTo(480);
            assertThat(l.workDays()).isEqualTo(1);
        });
    }

    @Test
    void aTwentyFourHourShift() {
        // Saturday 10/10 09:00 – Sunday 11/10 09:00, 120 minutes' break not placed: 1,320 worked, 420 at night
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 0)));
        IncomeLine line = line(IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-10-10T09:00", "2026-10-11T09:00", 120, null, Kind.ACTUAL)), wages, RULES,
                d("2026-10-01"), d("2026-10-31")), OCT, 1);
        assertThat(line.minutes()).isEqualTo(1_320);
        assertThat(line.baseYen()).isEqualTo(22_000);
        assertThat(line.nightMinutes()).isEqualTo(420);
        assertThat(line.nightYen()).isEqualTo(1_750);
        assertThat(line.overtimeMinutes()).isEqualTo(840);
        assertThat(line.overtimeYen()).isEqualTo(3_500);
        assertThat(line.nightEstimated()).isTrue();
        assertThat(line.workDays()).isEqualTo(1);
    }

    // ------------------------------------------------------------ rounding (D-19)

    @Test
    void eachComponentIsRoundedOnceHalfUp() {
        WageTable odd = new WageTable(List.of(wage(1, 1, null, 1001, 25, 0)));
        // three shifts of 7 minutes: 1,001 × 21 / 60 = 350.35 → 350 (shift by shift it would be 3 × 117 = 351)
        IncomeReport report = IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-14T09:00", "2026-12-14T09:07"),
                shift(2, 1, "2026-12-15T09:00", "2026-12-15T09:07"),
                shift(3, 1, "2026-12-16T09:00", "2026-12-16T09:07")), odd, RULES, d("2026-12-01"), d("2026-12-31"));
        assertThat(line(report, YearMonth.of(2026, 12), 1).baseYen()).isEqualTo(350);
        // 1,010 × 3 / 60 = 50.5 → 51
        assertThat(line(IncomeCalculator.compute(List.of(shift(1, 1, "2026-12-14T09:00", "2026-12-14T09:03")),
                new WageTable(List.of(wage(1, 1, null, 1010, 25, 0))), RULES, d("2026-12-01"), d("2026-12-31")),
                YearMonth.of(2026, 12), 1).baseYen()).isEqualTo(51);
        // night: two shifts with 2 night minutes each, 1,001 × 4 × 25 / 6,000 = 16.68 → 17 (one by one: 8 + 8)
        IncomeReport night = IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-14T21:59", "2026-12-14T22:02"),
                shift(2, 1, "2026-12-15T21:59", "2026-12-15T22:02")), odd, RULES, d("2026-12-01"), d("2026-12-31"));
        assertThat(line(night, YearMonth.of(2026, 12), 1).nightYen()).isEqualTo(17);
        // places and months are rounded apart and then added up
        IncomeReport twoPlaces = IncomeCalculator.compute(List.of(
                shift(1, 1, "2026-12-14T09:00", "2026-12-14T09:03"),
                shift(2, 2, "2026-12-14T10:00", "2026-12-14T10:03")),
                new WageTable(List.of(wage(1, 1, null, 1010, 25, 0), wage(2, 2, null, 1010, 25, 0))), RULES,
                d("2026-12-01"), d("2026-12-31"));
        assertThat(IncomeReport.sum(twoPlaces.lines()).baseYen()).as("51 + 51, not round(101)").isEqualTo(102);
    }

    // ------------------------------------------------------------ shape

    @Test
    void linesAreSortedByMonthThenPlaceAndEmptyInputGivesNone() {
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1000, 25, 0), wage(2, 2, null, 1000, 25, 0),
                wage(3, 3, null, 1000, 25, 0)));
        IncomeReport report = IncomeCalculator.compute(List.of(
                on(1, 2, d("2026-11-03"), 60, Kind.PLANNED),
                on(2, 3, d("2026-10-05"), 60, Kind.ACTUAL),
                on(3, 1, d("2026-10-06"), 60, Kind.PENDING)), wages, RULES, d("2026-10-01"), d("2026-11-30"));
        assertThat(report.lines()).extracting(l -> l.month() + ":" + l.placeId())
                .containsExactly("2026-10:1", "2026-10:3", "2026-11:2");
        assertThat(report.month(OCT)).hasSize(2);
        assertThat(report.place(2)).hasSize(1);
        IncomeLine total = IncomeReport.sum(report.lines());
        assertThat(total.shifts()).isEqualTo(3);
        assertThat(total.baseYen()).isEqualTo(3_000);

        assertThat(IncomeCalculator.compute(List.of(), wages, RULES, d("2026-10-01"), d("2026-10-31")).lines())
                .isEmpty();
        assertThat(IncomeCalculator.compute(List.of(on(1, 1, d("2026-10-06"), 60, Kind.PLANNED)), wages, RULES,
                d("2026-10-31"), d("2026-10-01")).lines()).as("from after to").isEmpty();
        assertThat(IncomeCalculator.compute(List.of(on(1, 1, d("2026-10-06"), 60, Kind.PLANNED)),
                WageTable.empty(), RULES, d("2026-10-01"), d("2026-10-31")).lines()).singleElement()
                .satisfies(l -> assertThat(l.minutesWithoutWage()).isEqualTo(60));
        assertThat(IncomeReport.sum(List.of()).month()).isNull();
        assertThatThrownBy(() -> IncomeCalculator.compute(null, wages, RULES, d("2026-10-01"), d("2026-10-31")))
                .isInstanceOf(NullPointerException.class);
    }

    // ------------------------------------------------------------ comparable (D-26, D-27)

    private static IncomeLine estimate(YearMonth month, long place, long base, long transport) {
        return new IncomeLine(month, place, 1, 60, 0, 0, 1, 0, false, base, 0, 0, transport);
    }

    @Test
    void comparableTakesTheRecordedPayInsteadOfTheEstimate() {
        List<IncomeLine> lines = List.of(estimate(OCT, 1, 90_000, 10_000), estimate(OCT, 2, 50_000, 0));
        Map<String, Long> gross = Map.of(IncomeCalculator.key(OCT, 1), 120_000L);
        Map<String, Long> transport = Map.of(IncomeCalculator.key(OCT, 1), 5_000L);
        // October: (120,000 + 50,000) − (5,000 + 0)
        assertThat(IncomeCalculator.comparable(lines, gross, transport, RuleBook.defaults())).isEqualTo(165_000);
        // a recorded month without its transport counts 0 transport
        assertThat(IncomeCalculator.comparable(lines, gross, Map.of(), RuleBook.defaults())).isEqualTo(170_000);
        // only estimates: (100,000 + 50,000) − 10,000
        assertThat(IncomeCalculator.comparable(lines, Map.of(), Map.of(), RuleBook.defaults())).isEqualTo(140_000);
        assertThat(IncomeCalculator.key(OCT, 12)).isEqualTo("2026-10:12");
    }

    @Test
    void comparableCapsTransportAt150000AMonth() {
        // two places in October: transport 100,000 + 80,000 = 180,000 → only 150,000 is taken off
        List<IncomeLine> lines = List.of(estimate(OCT, 1, 300_000, 100_000), estimate(OCT, 2, 220_000, 80_000));
        assertThat(IncomeCalculator.comparable(lines, Map.of(), Map.of(), RULES)).isEqualTo(700_000 - 150_000);
        // the cap is per month: 100,000 in October and 80,000 in November are both taken off whole
        List<IncomeLine> twoMonths = List.of(estimate(OCT, 1, 300_000, 100_000), estimate(NOV, 1, 220_000, 80_000));
        assertThat(IncomeCalculator.comparable(twoMonths, Map.of(), Map.of(), RULES)).isEqualTo(520_000);
        // a recorded transport above the cap
        assertThat(IncomeCalculator.comparable(List.of(), Map.of("2026-10:1", 400_000L), Map.of("2026-10:1",
                200_000L), RULES)).isEqualTo(250_000);
        // no COMMUTE_NONTAX version: nothing is taken off
        assertThat(IncomeCalculator.comparable(lines, Map.of(), Map.of(), without(RuleBook.COMMUTE_NONTAX)))
                .isEqualTo(700_000);
        // the version on the month's first date
        RuleBook changed = replacing(RuleBook.COMMUTE_NONTAX,
                version(RuleBook.COMMUTE_NONTAX, "2000-01-01", "2026-11-02", null, null, 150_000),
                version(RuleBook.COMMUTE_NONTAX, "2026-11-02", null, null, null, 50_000));
        assertThat(IncomeCalculator.comparable(List.of(estimate(NOV, 1, 300_000, 100_000)), Map.of(), Map.of(),
                changed)).as("1 November still has 150,000").isEqualTo(300_000);
        assertThat(IncomeCalculator.comparable(List.of(estimate(YearMonth.of(2026, 12), 1, 300_000, 100_000)),
                Map.of(), Map.of(), changed)).isEqualTo(350_000);
    }

    @Test
    void comparableMonthsOnlyRecordedOrOnlyEstimated() {
        List<IncomeLine> lines = List.of(estimate(OCT, 1, 80_000, 0));
        Map<String, Long> gross = new HashMap<>();
        gross.put("2026-11:1", 50_000L);
        assertThat(IncomeCalculator.comparable(lines, gross, Map.of(), RULES)).as("October estimated, November recorded")
                .isEqualTo(130_000);
        // a key with a null gross is not a recorded one
        gross.put("2026-10:1", null);
        assertThat(IncomeCalculator.comparable(lines, gross, Map.of(), RULES)).isEqualTo(130_000);
        assertThat(IncomeCalculator.comparable(List.of(), Map.of(), Map.of(), RULES)).isZero();
        assertThat(IncomeCalculator.comparable(null, null, null, RULES)).isZero();
        assertThatThrownBy(() -> IncomeCalculator.comparable(List.of(), Map.of("october", 1L), Map.of(), RULES))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparableIsNeverNegative() {
        // a recorded month whose transport is above its gross (not allowed by the page, but the rule holds)
        assertThat(IncomeCalculator.comparable(List.of(), Map.of("2026-10:1", 0L), Map.of("2026-10:1", 1_000L),
                RULES)).isZero();
    }

    @Test
    void comparableOfARealYear() {
        // the forecast of a computed report feeds it directly
        WageTable wages = new WageTable(List.of(wage(1, 1, null, 1100, 25, 500), wage(2, 1, "2026-11-01", 1200, 25,
                500)));
        List<IncomeShift> shifts = new ArrayList<>(eightyHours(2026, 10, 1));
        shifts.addAll(eightyHours(2026, 11, 101));
        IncomeReport report = IncomeCalculator.compute(shifts, wages, RULES, d("2026-01-01"), d("2026-12-31"));
        // 88,000 + 10,000 transport, 96,000 + 10,000 transport; the transport is taken off again
        assertThat(IncomeReport.sum(report.lines()).grossYen()).isEqualTo(204_000);
        assertThat(IncomeCalculator.comparable(report.lines(), Map.of(), Map.of(), RULES)).isEqualTo(184_000);
        // November recorded at 100,000 with 10,000 transport
        assertThat(IncomeCalculator.comparable(report.lines(), Map.of("2026-11:1", 100_000L),
                Map.of("2026-11:1", 10_000L), RULES)).isEqualTo(88_000 + 90_000);
    }
}
