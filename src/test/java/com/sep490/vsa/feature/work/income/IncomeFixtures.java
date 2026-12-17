package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Builders shared by the income tests: shifts, wage versions, minimum wages and rule books. */
final class IncomeFixtures {

    static final LocalDate CHECKED = LocalDate.of(2026, 12, 15);
    static final String MHLW_URL = "https://www.mhlw.go.jp/content/11200000/001756130.xlsx";

    private IncomeFixtures() {
    }

    static LocalDate d(String value) {
        return LocalDate.parse(value);
    }

    static LocalDateTime t(String value) {
        return LocalDateTime.parse(value);
    }

    /** A shift; {@code night} = declared night break or null. */
    static IncomeShift shift(long id, long place, String start, String end, int breakMinutes, Integer night,
                             Kind kind) {
        return new IncomeShift(id, place, t(start), t(end), breakMinutes, night, kind);
    }

    /** A planned shift without a break or night break. */
    static IncomeShift shift(long id, long place, String start, String end) {
        return shift(id, place, start, end, 0, null, Kind.PLANNED);
    }

    /** One shift of {@code minutes} (no break) from 09:00 on the date. */
    static IncomeShift on(long id, long place, LocalDate day, int minutes, Kind kind) {
        LocalDateTime start = day.atTime(9, 0);
        return new IncomeShift(id, place, start, start.plusMinutes(minutes), 0, null, kind);
    }

    static WageVersion wage(long id, long place, String from, int hourly, int nightPct, int transport) {
        return new WageVersion(id, place, from == null ? WageVersion.FROM_START : d(from), hourly, nightPct,
                transport);
    }

    static MinWage minWage(long id, String prefecture, String from, int hourly, String verification) {
        return new MinWage(id, prefecture, d(from), hourly, Integer.parseInt(from.substring(0, 4)), MHLW_URL,
                CHECKED, verification, "test");
    }

    /** The seeded Tokyo rows of V34 (FY2023–FY2026). */
    static MinWageTable tokyo() {
        return new MinWageTable(List.of(
                minWage(1, "13", "2023-10-01", 1113, "VERIFIED"),
                minWage(2, "13", "2024-10-01", 1163, "VERIFIED"),
                minWage(3, "13", "2025-10-03", 1226, "VERIFIED"),
                minWage(4, "13", "2026-10-01", 1280, "VERIFIED")));
    }

    /** The default rule book without the rows of the given rules. */
    static RuleBook without(String... ruleCodes) {
        List<String> codes = List.of(ruleCodes);
        return new RuleBook(RuleBook.defaults().versions().stream().filter(v -> !codes.contains(v.ruleCode()))
                .toList());
    }

    /** The default rule book with the rows of {@code ruleCode} replaced by {@code versions}. */
    static RuleBook replacing(String ruleCode, RuleVersion... versions) {
        List<RuleVersion> all = new ArrayList<>(without(ruleCode).versions());
        all.addAll(List.of(versions));
        return new RuleBook(all);
    }

    /** A test version of a rule: limit minutes, rate % and amount yen as given (null = none). */
    static RuleVersion version(String ruleCode, String from, String to, Integer limit, Integer rate, Integer amount) {
        return new RuleVersion(ruleCode, d(from), to == null ? null : d(to), limit,
                "https://example.test/" + ruleCode, CHECKED, "VERIFIED", "test", rate, amount);
    }

    /** The weekdays (Monday–Friday) of a month, in order. */
    static List<LocalDate> weekdays(int year, int month) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate day = LocalDate.of(year, month, 1); day.getMonthValue() == month; day = day.plusDays(1)) {
            if (day.getDayOfWeek().getValue() <= 5) {
                out.add(day);
            }
        }
        return out;
    }
}
