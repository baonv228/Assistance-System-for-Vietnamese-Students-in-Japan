package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.sep490.vsa.feature.work.income.IncomeFixtures.CHECKED;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.MHLW_URL;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.d;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.minWage;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.replacing;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.tokyo;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.version;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.wage;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;

/** Wage notices (BR-W12): below the prefecture's minimum wage, a night premium under the law, the estimate hints. */
class IncomeNoticesTest {

    private static List<IncomeNotice> tokyoNotices(List<WageVersion> wages, String from, String to) {
        return IncomeNotices.minimumWage(7, "Lawson Ueno", "13", "Tokyo", wages, tokyo(), d(from), d(to));
    }

    @Test
    void aWageBelowTheMinimumGivesOneWarningWithTheRowsSource() {
        // 1,250 is above the FY2025 minimum (1,226) and below the FY2026 one (1,280)
        List<IncomeNotice> notices = tokyoNotices(List.of(wage(1, 7, null, 1250, 25, 0)), "2026-01-01",
                "2026-12-31");
        assertThat(notices).singleElement().satisfies(n -> {
            assertThat(n.code()).isEqualTo(IncomeNotices.MIN_WAGE_BELOW);
            assertThat(n.severity()).isEqualTo(Severity.WARNING);
            assertThat(n.placeId()).isEqualTo(7L);
            assertThat(n.from()).isEqualTo(d("2026-10-01"));
            assertThat(n.to()).isEqualTo(d("2026-12-31"));
            assertThat(n.amountYen()).isEqualTo(1250L);
            assertThat(n.referenceYen()).isEqualTo(1280L);
            assertThat(n.minutes()).isNull();
            assertThat(n.sourceUrl()).isEqualTo(MHLW_URL);
            assertThat(n.verification()).isEqualTo("VERIFIED");
            assertThat(n.verifiedOn()).isEqualTo(CHECKED);
            assertThat(n.message()).isEqualTo("Lương giờ 1.250 yên ở “Lawson Ueno” từ 01/10/2026 đến 31/12/2026 thấp"
                    + " hơn lương tối thiểu của Tokyo (1.280 yên/giờ từ 01/10/2026). Hãy xem lại hợp đồng hoặc hỏi"
                    + " nơi làm.");
        });
    }

    @Test
    void stretchesAreCutWhereEitherSideChanges() {
        // 1,150 from the start, 1,250 from 15/11/2025, 1,300 from 01/12/2026; range 2024-01-01 … 2026-12-31
        List<WageVersion> wages = List.of(wage(1, 7, null, 1150, 25, 0), wage(2, 7, "2025-11-15", 1250, 25, 0),
                wage(3, 7, "2026-12-01", 1300, 25, 0));
        List<IncomeNotice> notices = tokyoNotices(wages, "2024-01-01", "2026-12-31");
        // 1,150 < 1,163 from 01/10/2024; 1,150 < 1,226 from 03/10/2025 until 14/11/2025; 1,250 < 1,280 from
        // 01/10/2026 until 30/11/2026
        assertThat(notices).extracting(IncomeNotice::from, IncomeNotice::to, IncomeNotice::amountYen,
                IncomeNotice::referenceYen).containsExactly(
                org.assertj.core.groups.Tuple.tuple(d("2024-10-01"), d("2025-10-02"), 1150L, 1163L),
                org.assertj.core.groups.Tuple.tuple(d("2025-10-03"), d("2025-11-14"), 1150L, 1226L),
                org.assertj.core.groups.Tuple.tuple(d("2026-10-01"), d("2026-11-30"), 1250L, 1280L));
        assertThat(notices.get(1).message()).contains("(1.226 yên/giờ từ 03/10/2025)");
    }

    @Test
    void touchingStretchesWithTheSameFiguresAreMerged() {
        // a new version with the same hourly wage does not split the warning
        List<WageVersion> wages = List.of(wage(1, 7, null, 1000, 25, 0), wage(2, 7, "2026-11-01", 1000, 30, 200));
        List<IncomeNotice> notices = tokyoNotices(wages, "2026-10-01", "2026-12-31");
        assertThat(notices).singleElement().satisfies(n -> {
            assertThat(n.from()).isEqualTo(d("2026-10-01"));
            assertThat(n.to()).isEqualTo(d("2026-12-31"));
        });
        // a wage at or above the minimum in between: two warnings
        List<WageVersion> gap = List.of(wage(1, 7, null, 1000, 25, 0), wage(2, 7, "2026-11-01", 1280, 25, 0),
                wage(3, 7, "2026-12-01", 1000, 25, 0));
        assertThat(tokyoNotices(gap, "2026-10-01", "2026-12-31")).extracting(IncomeNotice::from)
                .containsExactly(d("2026-10-01"), d("2026-12-01"));
    }

    @Test
    void nothingWithoutAWageOrAboveTheMinimumOrBeforeAnyRow() {
        assertThat(tokyoNotices(List.of(), "2026-01-01", "2026-12-31")).isEmpty();
        assertThat(tokyoNotices(List.of(wage(1, 7, null, 1280, 25, 0)), "2026-01-01", "2026-12-31")).isEmpty();
        // a wage starting on 15/12/2026 below the minimum: from its first date
        assertThat(tokyoNotices(List.of(wage(1, 7, "2026-12-15", 1100, 25, 0)), "2026-01-01", "2026-12-31"))
                .singleElement().satisfies(n -> assertThat(n.from()).isEqualTo(d("2026-12-15")));
        // dates before the first row of the prefecture
        assertThat(tokyoNotices(List.of(wage(1, 7, null, 500, 25, 0)), "2020-01-01", "2023-09-30")).isEmpty();
        // a prefecture without rows
        assertThat(IncomeNotices.minimumWage(7, "X", "47", "Okinawa", List.of(wage(1, 7, null, 500, 25, 0)), tokyo(),
                d("2026-01-01"), d("2026-12-31"))).isEmpty();
        assertThat(tokyoNotices(List.of(wage(1, 7, null, 500, 25, 0)), "2026-12-31", "2026-01-01")).isEmpty();
    }

    @Test
    void unverifiedRowsNeverWarn() {
        MinWageTable table = new MinWageTable(List.of(minWage(1, "13", "2025-10-03", 1226, "VERIFIED"),
                minWage(2, "13", "2026-10-01", 1280, "UNVERIFIED")));
        List<IncomeNotice> notices = IncomeNotices.minimumWage(7, "A", "13", "Tokyo",
                List.of(wage(1, 7, null, 1250, 25, 0)), table, d("2026-01-01"), d("2026-12-31"));
        assertThat(notices).as("1,250 ≥ 1,226 before; the 1,280 row is not checked yet").isEmpty();
        List<IncomeNotice> lower = IncomeNotices.minimumWage(7, "A", "13", "Tokyo",
                List.of(wage(1, 7, null, 1200, 25, 0)), table, d("2026-01-01"), d("2026-12-31"));
        assertThat(lower).singleElement().satisfies(n -> {
            assertThat(n.from()).isEqualTo(d("2026-01-01"));
            assertThat(n.to()).isEqualTo(d("2026-09-30"));
            assertThat(n.referenceYen()).isEqualTo(1226L);
        });
    }

    @Test
    void withoutAPrefectureOneHint() {
        List<IncomeNotice> notices = IncomeNotices.minimumWage(7, "Quán phở", null, null,
                List.of(wage(1, 7, null, 900, 25, 0)), tokyo(), d("2026-01-01"), d("2026-12-31"));
        assertThat(notices).singleElement().satisfies(n -> {
            assertThat(n.code()).isEqualTo(IncomeNotices.NO_PREFECTURE);
            assertThat(n.severity()).isEqualTo(Severity.INFO);
            assertThat(n.placeId()).isEqualTo(7L);
            assertThat(n.message()).isEqualTo("Chọn tỉnh của “Quán phở” để sổ so lương giờ với lương tối thiểu.");
            assertThat(n.sourceUrl()).isNull();
        });
        assertThat(IncomeNotices.minimumWage(7, "Quán phở", null, null, List.of(), tokyo(), d("2026-01-01"),
                d("2026-12-31"))).isEmpty();
    }

    @Test
    void nightPremiumBelowTheLaw() {
        List<WageVersion> wages = List.of(wage(1, 7, null, 1200, 20, 0), wage(2, 7, "2026-11-01", 1250, 25, 0),
                wage(3, 7, "2026-12-01", 1300, 0, 0));
        List<IncomeNotice> notices = IncomeNotices.nightPremium(7, "Izakaya", wages, RuleBook.defaults(),
                d("2026-12-16"));
        assertThat(notices).hasSize(2);
        IncomeNotice first = notices.get(0);
        assertThat(first.code()).isEqualTo(IncomeNotices.NIGHT_PREMIUM_LOW);
        assertThat(first.severity()).isEqualTo(Severity.INFO);
        assertThat(first.message()).isEqualTo("Phụ cấp làm đêm bạn nhập cho “Izakaya” (20%) thấp hơn mức tối thiểu"
                + " 25% của Luật Lao động cho giờ làm từ 22:00 đến 5:00.");
        assertThat(first.from()).as("từ đầu").isNull();
        assertThat(first.to()).isEqualTo(d("2026-10-31"));
        assertThat(first.amountYen()).isNull();
        assertThat(first.sourceUrl()).isEqualTo(RuleBook.defaults().at(RuleBook.NIGHT_PREMIUM, d("2026-12-16"))
                .orElseThrow().sourceUrl());
        IncomeNotice last = notices.get(1);
        assertThat(last.message()).contains("(0%)");
        assertThat(last.from()).isEqualTo(d("2026-12-01"));
        assertThat(last.to()).isNull();
    }

    @Test
    void nightPremiumUsesTheRuleOnTheVersionsDate() {
        RuleBook book = replacing(RuleBook.NIGHT_PREMIUM,
                version(RuleBook.NIGHT_PREMIUM, "2000-01-01", "2026-06-01", null, 20, null),
                version(RuleBook.NIGHT_PREMIUM, "2026-06-01", null, null, 25, null));
        List<WageVersion> before = List.of(wage(1, 7, "2026-01-01", 1200, 20, 0));
        assertThat(IncomeNotices.nightPremium(7, "A", before, book, d("2026-12-16"))).isEmpty();
        List<WageVersion> after = List.of(wage(1, 7, "2026-07-01", 1200, 20, 0));
        assertThat(IncomeNotices.nightPremium(7, "A", after, book, d("2026-12-16"))).hasSize(1);
        // a "từ đầu" version is compared with today's rule
        List<WageVersion> fromStart = List.of(wage(1, 7, null, 1200, 20, 0));
        assertThat(IncomeNotices.nightPremium(7, "A", fromStart, book, d("2026-12-16"))).hasSize(1);
        assertThat(IncomeNotices.nightPremium(7, "A", fromStart, book, d("2026-05-31"))).isEmpty();
        // no NIGHT_PREMIUM version: nothing to compare with
        assertThat(IncomeNotices.nightPremium(7, "A", fromStart, without(RuleBook.NIGHT_PREMIUM), d("2026-12-16")))
                .isEmpty();
        assertThat(IncomeNotices.nightPremium(7, "A", List.of(), RuleBook.defaults(), d("2026-12-16"))).isEmpty();
    }

    @Test
    void theEstimateHints() {
        assertThat(IncomeNotices.noWage(0)).isNull();
        assertThat(IncomeNotices.noWage(-5)).isNull();
        IncomeNotice noWage = IncomeNotices.noWage(300);
        assertThat(noWage.code()).isEqualTo(IncomeNotices.NO_WAGE);
        assertThat(noWage.severity()).isEqualTo(Severity.INFO);
        assertThat(noWage.minutes()).isEqualTo(300);
        assertThat(noWage.message()).isEqualTo("Có 5 giờ làm việc chưa có mức lương nên chưa được tính vào thu nhập. Hãy"
                + " thêm lương theo giờ cho nơi làm.");

        IncomeNotice night = IncomeNotices.nightEstimated();
        assertThat(night.code()).isEqualTo(IncomeNotices.NIGHT_ESTIMATED);
        assertThat(night.severity()).isEqualTo(Severity.INFO);
        assertThat(night.message()).isEqualTo("Có ca làm qua 22:00 chưa ghi phút nghỉ trong khung đêm; sổ coi giờ nghỉ"
                + " nằm ngoài khung đêm nên phụ cấp đêm chỉ là ước tính.");

        assertThat(IncomeNotices.overtimeEstimated(0)).isNull();
        IncomeNotice overtime = IncomeNotices.overtimeEstimated(90);
        assertThat(overtime.code()).isEqualTo(IncomeNotices.OVERTIME_ESTIMATED);
        assertThat(overtime.minutes()).isEqualTo(90);
        assertThat(overtime.message()).isEqualTo("Có 1 giờ 30 phút làm việc có thể được tính là làm thêm giờ (quá 8 giờ/ngày hoặc 40"
                + " giờ/tuần, cộng mọi nơi làm). Nơi nào trả phần phụ cấp này còn tùy hợp đồng.");
    }
}
