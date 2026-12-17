package com.sep490.vsa.feature.work.income;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Comparison with the reference thresholds (BR-W13, D-26): BELOW under 90 %, NEAR up to the amount, OVER above. */
class ThresholdCheckTest {

    private static IncomeThreshold threshold(long amount, String label, String verification) {
        return new IncomeThreshold(1, "NO_TAX_SALARY", 2026, amount, "ALL", label,
                "https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1800.htm", LocalDate.of(2026, 12, 16),
                verification, null);
    }

    private static final IncomeThreshold MOC = threshold(1_780_000, "Mốc lương năm", "VERIFIED");

    private static ThresholdStatus one(long income, IncomeThreshold t) {
        return ThresholdCheck.compare(income, List.of(t)).get(0);
    }

    @Test
    void below() {
        ThresholdStatus s = one(1_000_000, MOC);
        assertThat(s.level()).isEqualTo(ThresholdCheck.BELOW);
        assertThat(s.remainingYen()).isEqualTo(780_000);
        assertThat(s.incomeYen()).isEqualTo(1_000_000);
        assertThat(s.threshold()).isSameAs(MOC);
        assertThat(s.message()).isEqualTo("Thu nhập ước tính để so mốc là 1.000.000 yên, thấp hơn mốc tham khảo “Mốc"
                + " lương năm” (1.780.000 yên) 780.000 yên.");
    }

    @Test
    void near() {
        ThresholdStatus s = one(1_700_000, MOC);
        assertThat(s.level()).isEqualTo(ThresholdCheck.NEAR);
        assertThat(s.remainingYen()).isEqualTo(80_000);
        assertThat(s.message()).isEqualTo("Thu nhập ước tính để so mốc là 1.700.000 yên, sắp đạt mốc tham khảo “Mốc"
                + " lương năm” (1.780.000 yên), còn 80.000 yên.");
        ThresholdStatus equal = one(1_780_000, MOC);
        assertThat(equal.level()).as("equal to the amount").isEqualTo(ThresholdCheck.NEAR);
        assertThat(equal.remainingYen()).isZero();
        assertThat(equal.message()).endsWith("còn 0 yên.");
    }

    @Test
    void over() {
        ThresholdStatus s = one(1_800_000, MOC);
        assertThat(s.level()).isEqualTo(ThresholdCheck.OVER);
        assertThat(s.remainingYen()).isEqualTo(-20_000);
        assertThat(s.message()).isEqualTo("Thu nhập ước tính để so mốc là 1.800.000 yên, cao hơn mốc tham khảo “Mốc"
                + " lương năm” (1.780.000 yên) 20.000 yên. Hãy hỏi nơi làm hoặc cơ quan thuế về nghĩa vụ thuế của"
                + " bạn.");
    }

    @Test
    void theNinetyPercentEdgeInWholeNumbers() {
        IncomeThreshold thousand = threshold(1_000, "M", "VERIFIED");
        assertThat(one(899, thousand).level()).isEqualTo(ThresholdCheck.BELOW);
        assertThat(one(900, thousand).level()).isEqualTo(ThresholdCheck.NEAR);
        assertThat(one(1_000, thousand).level()).isEqualTo(ThresholdCheck.NEAR);
        assertThat(one(1_001, thousand).level()).isEqualTo(ThresholdCheck.OVER);
        // 90 % of 1,030,001 is 927,000.9: 927,000 is still below
        IncomeThreshold odd = threshold(1_030_001, "M", "VERIFIED");
        assertThat(one(927_000, odd).level()).isEqualTo(ThresholdCheck.BELOW);
        assertThat(one(927_001, odd).level()).isEqualTo(ThresholdCheck.NEAR);
        // an amount of 0
        IncomeThreshold zero = threshold(0, "M", "VERIFIED");
        assertThat(one(0, zero).level()).isEqualTo(ThresholdCheck.NEAR);
        assertThat(one(1, zero).level()).isEqualTo(ThresholdCheck.OVER);
        assertThat(one(0, MOC).level()).isEqualTo(ThresholdCheck.BELOW);
    }

    @Test
    void anUnverifiedRowSaysSo() {
        IncomeThreshold unverified = threshold(1_030_000, "Mốc cũ", "UNVERIFIED");
        assertThat(one(500_000, unverified).message()).isEqualTo("Thu nhập ước tính để so mốc là 500.000 yên, thấp hơn"
                + " mốc tham khảo “Mốc cũ” (số liệu chưa xác minh) (1.030.000 yên) 530.000 yên.");
        assertThat(one(500_000, MOC).message()).doesNotContain("chưa xác minh");
    }

    @Test
    void oneStatusPerThresholdInTheGivenOrder() {
        IncomeThreshold a = threshold(1_030_000, "A", "VERIFIED");
        IncomeThreshold b = threshold(1_300_000, "B", "VERIFIED");
        IncomeThreshold c = threshold(1_780_000, "C", "VERIFIED");
        List<ThresholdStatus> statuses = ThresholdCheck.compare(1_200_000, List.of(c, a, b));
        assertThat(statuses).extracting(ThresholdStatus::threshold).containsExactly(c, a, b);
        assertThat(statuses).extracting(ThresholdStatus::level)
                .containsExactly(ThresholdCheck.BELOW, ThresholdCheck.OVER, ThresholdCheck.NEAR);
        assertThat(ThresholdCheck.compare(1, List.of())).isEmpty();
        assertThatThrownBy(() -> ThresholdCheck.compare(1, null)).isInstanceOf(NullPointerException.class);
    }
}
