package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;
import com.sep490.vsa.feature.work.rules.Severity;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Notices about wages (BR-W12 and the hints of the income page). Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests; signatures fixed; messages exactly as below, numbers through
 * {@link Yen#format}, dates "dd/MM/yyyy"):
 * <ul>
 *   <li>{@link #minimumWage}: for every stretch of dates in [from, to] where a wage version of the place and a
 *       VERIFIED minimum-wage row of its prefecture both apply and wage &lt; minimum: one MIN_WAGE_BELOW (WARNING),
 *       from/to = the stretch, amountYen = wage, referenceYen = minimum, source/verification/verifiedOn of the
 *       minimum-wage row. Stretches are cut where either side changes; consecutive stretches with the same wage and
 *       the same minimum are merged. Message: "Lương giờ {wage} ở “{place}” từ {from} đến {to} thấp hơn lương tối thiểu
 *       của {prefectureName} ({minimum}/giờ từ {row effectiveFrom}). Hãy xem lại hợp đồng hoặc hỏi nơi làm." Without a
 *       prefecture: one NO_PREFECTURE (INFO) "Chọn tỉnh của “{place}” để sổ so lương giờ với lương tối thiểu." when the
 *       place has at least one wage version. UNVERIFIED rows never warn. Sorted by from.</li>
 *   <li>{@link #nightPremium}: one NIGHT_PREMIUM_LOW (INFO) per wage version of the place whose nightPremiumPct is
 *       lower than NIGHT_PREMIUM ratePct on its effectiveFrom (or on {@code today} for a "từ đầu" version): "Phụ cấp làm
 *       đêm bạn nhập cho “{place}” ({p}%) thấp hơn mức tối thiểu {r}% của Luật Lao động cho giờ làm từ 22:00 đến 5:00."
 *       with the rule's source.</li>
 *   <li>{@link #noWage}: NO_WAGE (INFO) when minutes &gt; 0: "Có {x} làm việc chưa có mức lương nên chưa được tính
 *       vào thu nhập. Hãy thêm lương theo giờ cho nơi làm." ({x} = {@code WorkFormat.minutes}).</li>
 *   <li>{@link #nightEstimated}: NIGHT_ESTIMATED (INFO): "Có ca làm qua 22:00 chưa ghi phút nghỉ trong khung đêm; sổ coi
 *       giờ nghỉ nằm ngoài khung đêm nên phụ cấp đêm chỉ là ước tính."</li>
 *   <li>{@link #overtimeEstimated}: OVERTIME_ESTIMATED (INFO) when minutes &gt; 0: "Có {x} làm việc có thể được tính là
 *       làm thêm giờ (quá 8 giờ/ngày hoặc 40 giờ/tuần, cộng mọi nơi làm). Nơi nào trả phần phụ cấp này còn tùy hợp đồng."</li>
 * </ul>
 * Implementation notes (core agent): {x} of {@link #overtimeEstimated} is {@code WorkFormat.minutes} too (durations
 * are never fractional hours). A NIGHT_PREMIUM_LOW notice carries from = the version's effectiveFrom (null for "từ
 * đầu") and to = its last date (null while it still applies); its yen fields are null (the figures are percentages).
 * A MIN_WAGE_BELOW stretch is merged with the next one only when they touch (no date between them).
 */
public final class IncomeNotices {

    public static final String MIN_WAGE_BELOW = "MIN_WAGE_BELOW";
    public static final String NIGHT_PREMIUM_LOW = "NIGHT_PREMIUM_LOW";
    public static final String NO_WAGE = "NO_WAGE";
    public static final String NIGHT_ESTIMATED = "NIGHT_ESTIMATED";
    public static final String OVERTIME_ESTIMATED = "OVERTIME_ESTIMATED";
    public static final String NO_PREFECTURE = "NO_PREFECTURE";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private IncomeNotices() {
    }

    /** MIN_WAGE_BELOW stretches of [from, to], or one NO_PREFECTURE without a prefecture (see the class comment). */
    public static List<IncomeNotice> minimumWage(long placeId, String placeName, String prefectureCode,
                                                 String prefectureName, List<WageVersion> placeWages,
                                                 MinWageTable minWages, LocalDate from, LocalDate to) {
        List<WageVersion> versions = sorted(placeWages);
        if (prefectureCode == null) {
            if (versions.isEmpty()) {
                return List.of();
            }
            return List.of(new IncomeNotice(NO_PREFECTURE, Severity.INFO, "Chọn tỉnh của “" + placeName
                    + "” để sổ so lương giờ với lương tối thiểu.", placeId, null, null, null, null, null, null, null,
                    null));
        }
        Objects.requireNonNull(minWages, "minWages");
        if (versions.isEmpty() || from == null || to == null || from.isAfter(to)) {
            return List.of();
        }
        // Dates where either side may change: the start of the range, each version's and each row's first date.
        TreeSet<LocalDate> cuts = new TreeSet<>();
        cuts.add(from);
        for (WageVersion v : versions) {
            if (v.effectiveFrom().isAfter(from) && !v.effectiveFrom().isAfter(to)) {
                cuts.add(v.effectiveFrom());
            }
        }
        for (MinWage row : minWages.of(prefectureCode)) {
            if (row.effectiveFrom().isAfter(from) && !row.effectiveFrom().isAfter(to)) {
                cuts.add(row.effectiveFrom());
            }
        }
        List<Stretch> below = new ArrayList<>();
        List<LocalDate> starts = new ArrayList<>(cuts);
        for (int i = 0; i < starts.size(); i++) {
            LocalDate start = starts.get(i);
            LocalDate end = i + 1 < starts.size() ? starts.get(i + 1).minusDays(1) : to;
            Optional<WageVersion> wage = versionOn(versions, start);
            Optional<MinWage> row = minWages.on(prefectureCode, start);
            if (wage.isEmpty() || row.isEmpty() || !row.get().verified()
                    || wage.get().hourlyWageYen() >= row.get().hourlyYen()) {
                continue;
            }
            Stretch last = below.isEmpty() ? null : below.get(below.size() - 1);
            if (last != null && last.to.plusDays(1).equals(start) && last.wage == wage.get().hourlyWageYen()
                    && last.minimum == row.get().hourlyYen()) {
                last.to = end;
            } else {
                below.add(new Stretch(start, end, wage.get().hourlyWageYen(), row.get()));
            }
        }
        List<IncomeNotice> out = new ArrayList<>();
        for (Stretch s : below) {
            String message = "Lương giờ " + Yen.format(s.wage) + " ở “" + placeName + "” từ " + date(s.from) + " đến "
                    + date(s.to) + " thấp hơn lương tối thiểu của " + prefectureName + " (" + Yen.format(s.minimum)
                    + "/giờ từ " + date(s.row.effectiveFrom()) + "). Hãy xem lại hợp đồng hoặc hỏi nơi làm.";
            out.add(new IncomeNotice(MIN_WAGE_BELOW, Severity.WARNING, message, placeId, s.from, s.to, (long) s.wage,
                    (long) s.minimum, null, s.row.sourceUrl(), s.row.verification(), s.row.verifiedOn()));
        }
        return out;
    }

    /** One NIGHT_PREMIUM_LOW per version paying less than the law's night premium (see the class comment). */
    public static List<IncomeNotice> nightPremium(long placeId, String placeName, List<WageVersion> placeWages,
                                                  RuleBook rules, LocalDate today) {
        Objects.requireNonNull(rules, "rules");
        List<WageVersion> versions = sorted(placeWages);
        List<IncomeNotice> out = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            WageVersion v = versions.get(i);
            LocalDate on = v.fromStart() && today != null ? today : v.effectiveFrom();
            Optional<RuleVersion> rule = rules.at(RuleBook.NIGHT_PREMIUM, on);
            if (rule.isEmpty() || rule.get().ratePct() == null || v.nightPremiumPct() >= rule.get().ratePct()) {
                continue;
            }
            LocalDate last = i + 1 < versions.size() ? versions.get(i + 1).effectiveFrom().minusDays(1) : null;
            String message = "Phụ cấp làm đêm bạn nhập cho “" + placeName + "” (" + v.nightPremiumPct()
                    + "%) thấp hơn mức tối thiểu " + rule.get().ratePct() + "% của Luật Lao động cho giờ làm từ 22:00"
                    + " đến 5:00.";
            out.add(new IncomeNotice(NIGHT_PREMIUM_LOW, Severity.INFO, message, placeId,
                    v.fromStart() ? null : v.effectiveFrom(), last, null, null, null, rule.get().sourceUrl(),
                    rule.get().verification(), rule.get().verifiedOn()));
        }
        return out;
    }

    /** NO_WAGE about {@code minutes} worked without a wage; null when minutes ≤ 0. */
    public static IncomeNotice noWage(int minutes) {
        if (minutes <= 0) {
            return null;
        }
        return new IncomeNotice(NO_WAGE, Severity.INFO, "Có " + WorkFormat.minutes(minutes) + " làm việc chưa có mức"
                + " lương nên chưa được tính vào thu nhập. Hãy thêm lương theo giờ cho nơi làm.", null, null, null, null,
                null, minutes, null, null, null);
    }

    /** NIGHT_ESTIMATED: some night minutes rest on an assumed break. */
    public static IncomeNotice nightEstimated() {
        return new IncomeNotice(NIGHT_ESTIMATED, Severity.INFO, "Có ca làm qua 22:00 chưa ghi phút nghỉ trong khung"
                + " đêm; sổ coi giờ nghỉ nằm ngoài khung đêm nên phụ cấp đêm chỉ là ước tính.", null, null, null, null,
                null, null, null, null, null);
    }

    /** OVERTIME_ESTIMATED about {@code minutes} of possible overtime; null when minutes ≤ 0. */
    public static IncomeNotice overtimeEstimated(int minutes) {
        if (minutes <= 0) {
            return null;
        }
        return new IncomeNotice(OVERTIME_ESTIMATED, Severity.INFO, "Có " + WorkFormat.minutes(minutes) + " làm việc có"
                + " thể được tính là làm thêm giờ (quá 8 giờ/ngày hoặc 40 giờ/tuần, cộng mọi nơi làm). Nơi nào trả phần phụ cấp này"
                + " còn tùy hợp đồng.", null, null, null, null, null, minutes, null, null, null);
    }

    private static List<WageVersion> sorted(List<WageVersion> versions) {
        if (versions == null) {
            return List.of();
        }
        List<WageVersion> out = new ArrayList<>(versions);
        out.sort(Comparator.comparing(WageVersion::effectiveFrom));
        return out;
    }

    /** The version in force on the date in a list sorted by effectiveFrom (latest effectiveFrom ≤ day). */
    private static Optional<WageVersion> versionOn(List<WageVersion> sorted, LocalDate day) {
        WageVersion found = null;
        for (WageVersion v : sorted) {
            if (v.effectiveFrom().isAfter(day)) {
                break;
            }
            found = v;
        }
        return Optional.ofNullable(found);
    }

    private static String date(LocalDate day) {
        return day.format(DATE);
    }

    /** A stretch of dates where the wage is below the minimum. */
    private static final class Stretch {
        final LocalDate from;
        LocalDate to;
        final int wage;
        final int minimum;
        final MinWage row;

        Stretch(LocalDate from, LocalDate to, int wage, MinWage row) {
            this.from = from;
            this.to = to;
            this.wage = wage;
            this.minimum = row.hourlyYen();
            this.row = row;
        }
    }
}
