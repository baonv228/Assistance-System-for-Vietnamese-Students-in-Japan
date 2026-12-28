package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.payroll.WithholdingResult.Outcome;
import org.junit.jupiter.api.Test;

import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.T2026;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.T2027;
import static com.sep490.vsa.feature.work.payroll.WithholdingColumn.KOU;
import static com.sep490.vsa.feature.work.payroll.WithholdingColumn.OTSU;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The monthly table lookup (contract §2.4, Phase 1 §11 TC-02 … TC-10, TC-19, TC-22). Every expected value is an
 * official cell of 令和8年分 ("2026") or 令和9年分 ("2027") 月額表 (contract §9, Phase 1 §4.1/§4.2), with its source row
 * in a comment; below the first row 乙 = floor(base × 3.063 %) (contract §2.4, Q-13, V-01).
 */
class WithholdingTaxCalculatorTest {

    private static long tax(WithholdingTable table, WithholdingColumn column, int count, long base) {
        WithholdingResult result = WithholdingTaxCalculator.compute(table, column, count, base);
        assertThat(result.taxYen()).as("tax of %d", base).isNotNull();
        return result.taxYen();
    }

    private static void assertRow(WithholdingResult result, long tax, long lower, long upper) {
        assertThat(result.outcome()).isEqualTo(Outcome.ROW);
        assertThat(result.taxYen()).isEqualTo(tax);
        assertThat(result.rowLower()).isEqualTo(lower);
        assertThat(result.rowUpper()).isEqualTo(upper);
    }

    private static void assertBelow(WithholdingResult result, long tax) {
        assertThat(result.outcome()).isEqualTo(Outcome.BELOW_FIRST_ROW);
        assertThat(result.taxYen()).isEqualTo(tax);
        assertThat(result.rowLower()).isNull();
        assertThat(result.rowUpper()).isNull();
    }

    /** TC-02: below 105,000 甲 is 0 and 乙 is 3.063 %. */
    @Test
    void tc02BelowTheFirstRow2026() {
        assertBelow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 100_000), 0);   // 2026 "dưới 105.000" 甲0
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 100_000), 3_063); // 100,000 × 3.063 %
    }

    /** TC-03: 100,000 甲 is 0 in both years (2027: below 111,000). */
    @Test
    void tc03HundredThousandKouBothYears() {
        for (int count = 0; count <= 7; count++) {
            assertBelow(WithholdingTaxCalculator.compute(T2026, KOU, count, 100_000), 0);
            assertBelow(WithholdingTaxCalculator.compute(T2027, KOU, count, 100_000), 0);
        }
        assertBelow(WithholdingTaxCalculator.compute(T2027, OTSU, 0, 100_000), 3_063); // 2027 乙 below 111,000
    }

    /** TC-04: 150,000 甲 — 2026 row 149,000–151,000: 甲0 2,420, 甲1 810, 甲2 0. */
    @Test
    void tc04HundredFiftyThousandKou() {
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 150_000), 2_420, 149_000, 151_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 1, 150_000), 810, 149_000, 151_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 2, 150_000), 0, 149_000, 151_000);
    }

    /** TC-05 / TC-06: 200,000 — 2026 row 199,000–201,000: 甲0 4,340, 甲1 2,730, 甲2 1,100, 乙 19,700. */
    @Test
    void tc05Tc06TwoHundredThousand() {
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 200_000), 4_340, 199_000, 201_000);
        assertThat(tax(T2026, KOU, 1, 200_000)).isEqualTo(2_730);
        assertThat(tax(T2026, KOU, 2, 200_000)).isEqualTo(1_100);
        assertRow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 200_000), 19_700, 199_000, 201_000);
    }

    /** TC-07: 300,000 — 2026 row 299,000–302,000: 甲0 7,930, 甲1 6,320, 甲2 4,700, 乙 53,600. */
    @Test
    void tc07ThreeHundredThousand() {
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 300_000), 7_930, 299_000, 302_000);
        assertThat(tax(T2026, KOU, 1, 300_000)).isEqualTo(6_320);
        assertThat(tax(T2026, KOU, 2, 300_000)).isEqualTo(4_700);
        assertThat(tax(T2026, OTSU, 0, 300_000)).isEqualTo(53_600);
    }

    /** TC-08: just below a boundary. */
    @Test
    void tc08JustBelowABoundary() {
        assertBelow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 104_999), 0);       // below 105,000
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 104_999), 3_216);  // floor(3,216.11…)
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 150_999), 2_420, 149_000, 151_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 106_999), 170, 105_000, 107_000);
    }

    /** TC-09: the lower bound belongs to its row (以上). */
    @Test
    void tc09ExactlyOnABoundary() {
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 105_000), 170, 105_000, 107_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 105_000), 3_800, 105_000, 107_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 1, 105_000), 0, 105_000, 107_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 151_000), 2_520, 151_000, 153_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 151_000), 8_600, 151_000, 153_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 107_000), 280, 107_000, 109_000);
    }

    /** TC-10: just above a boundary. */
    @Test
    void tc10JustAboveABoundary() {
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 105_001), 170, 105_000, 107_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 151_001), 2_520, 151_000, 153_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 1, 151_001), 910, 151_000, 153_000);
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 2, 151_001), 0, 151_000, 153_000);
    }

    /** TC-19: the rows already hold the reconstruction surtax: 2,420, never 2,420 × 1.021 = 2,470. */
    @Test
    void tc19TheSurtaxIsNotAddedTwice() {
        long tax = tax(T2026, KOU, 0, 150_000); // 2026 row 149,000–151,000 甲0
        assertThat(tax).isEqualTo(2_420).isNotEqualTo(2_470);
    }

    /** TC-22: the same amount in the 2026 and the 2027 table. */
    @Test
    void tc22TheYearChangesTheTable() {
        assertThat(tax(T2026, KOU, 0, 150_000)).isEqualTo(2_420); // 2026 149,000–151,000
        assertThat(tax(T2027, KOU, 0, 150_000)).isEqualTo(2_080); // 2027 149,000–151,000
        assertThat(tax(T2027, KOU, 1, 150_000)).isEqualTo(470);
        assertThat(tax(T2026, OTSU, 0, 150_000)).isEqualTo(8_300);
        assertThat(tax(T2027, OTSU, 0, 150_000)).isEqualTo(8_100);
        assertThat(tax(T2027, KOU, 0, 150_999)).isEqualTo(2_080);
        // 2027 row 199,000–201,000
        assertThat(tax(T2027, KOU, 0, 200_000)).isEqualTo(4_170);
        assertThat(tax(T2027, KOU, 1, 200_000)).isEqualTo(2_550);
        assertThat(tax(T2027, OTSU, 0, 200_000)).isEqualTo(19_200);
        // 2027 row 299,000–302,000
        assertThat(tax(T2027, KOU, 0, 300_000)).isEqualTo(7_760);
        assertThat(tax(T2027, KOU, 1, 300_000)).isEqualTo(6_150);
        assertThat(tax(T2027, OTSU, 0, 300_000)).isEqualTo(53_200);
    }

    /** 2027's first row is 111,000: 105,000 is below it there. */
    @Test
    void the2027FirstRow() {
        assertBelow(WithholdingTaxCalculator.compute(T2027, KOU, 0, 105_000), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2027, KOU, 0, 105_001), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2027, KOU, 0, 110_999), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2027, OTSU, 0, 110_999), 3_399); // floor(3,399.89…)
        // 2027 row 111,000–113,000: 甲0 140, 甲1 0, 乙 4,000
        assertRow(WithholdingTaxCalculator.compute(T2027, KOU, 0, 111_000), 140, 111_000, 113_000);
        assertRow(WithholdingTaxCalculator.compute(T2027, KOU, 1, 111_000), 0, 111_000, 113_000);
        assertRow(WithholdingTaxCalculator.compute(T2027, OTSU, 0, 111_000), 4_000, 111_000, 113_000);
    }

    /** 乙 below the first row is rounded down (V-01): 50,000 × 3.063 % = 1,531.5 → 1,531 (TC-11). */
    @Test
    void otsuBelowTheFirstRowIsRoundedDown() {
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 50_000), 1_531);
        assertBelow(WithholdingTaxCalculator.compute(T2027, OTSU, 0, 50_000), 1_531);
        assertBelow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 50_000), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2027, KOU, 1, 50_000), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 0), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 0), 0);
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 1), 0);  // 0.03063 → 0
        assertBelow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, 33), 1); // 1.01079 → 1
    }

    /** Q-12 B: exactly 740,000 is the last row; 740,001 and more are ABOVE_TABLE. */
    @Test
    void theLastRowAndAboveIt() {
        // 2026 row "exactly 740,000" (contract §5.1 / §9)
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 740_000), 71_680, 740_000, 740_001);
        assertThat(tax(T2026, KOU, 1, 740_000)).isEqualTo(65_210);
        assertThat(tax(T2026, KOU, 2, 740_000)).isEqualTo(58_750);
        assertThat(tax(T2026, KOU, 7, 740_000)).isEqualTo(26_410);
        assertThat(tax(T2026, OTSU, 0, 740_000)).isEqualTo(259_200);
        // 2026 row 737,000–740,000 (Phase 1 §4.1)
        assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, 739_999), 71_380, 737_000, 740_000);
        assertThat(tax(T2026, KOU, 1, 737_000)).isEqualTo(64_900);
        assertThat(tax(T2026, KOU, 2, 737_000)).isEqualTo(58_440);
        assertThat(tax(T2026, OTSU, 0, 737_000)).isEqualTo(257_700);
        // 2027 row "exactly 740,000"
        assertRow(WithholdingTaxCalculator.compute(T2027, KOU, 0, 740_000), 71_000, 740_000, 740_001);
        assertThat(tax(T2027, KOU, 1, 740_000)).isEqualTo(64_540);
        assertThat(tax(T2027, OTSU, 0, 740_000)).isEqualTo(259_000);
        for (WithholdingTable table : new WithholdingTable[]{T2026, T2027}) {
            for (long base : new long[]{740_001, 740_002, 1_000_000, Long.MAX_VALUE}) {
                for (WithholdingColumn column : WithholdingColumn.values()) {
                    WithholdingResult above = WithholdingTaxCalculator.compute(table, column, 0, base);
                    assertThat(above.outcome()).isEqualTo(Outcome.ABOVE_TABLE);
                    assertThat(above.taxYen()).isNull();
                    assertThat(above.rowLower()).isNull();
                    assertThat(above.rowUpper()).isNull();
                }
            }
        }
    }

    /** 甲 with more than 7 persons is checked first (whatever the base); 乙 ignores the count. */
    @Test
    void tooManyDependents() {
        for (long base : new long[]{0, 50_000, 150_000, 740_000, 740_001}) {
            WithholdingResult result = WithholdingTaxCalculator.compute(T2026, KOU, 8, base);
            assertThat(result.outcome()).isEqualTo(Outcome.TOO_MANY_DEPENDENTS);
            assertThat(result.taxYen()).isNull();
            assertThat(result.rowLower()).isNull();
        }
        assertThat(WithholdingTaxCalculator.compute(T2027, KOU, 99, 150_000).outcome())
                .isEqualTo(Outcome.TOO_MANY_DEPENDENTS);
        // 乙: count ignored (2026 row 149,000–151,000 乙 8,300)
        assertThat(tax(T2026, OTSU, 8, 150_000)).isEqualTo(8_300);
        assertThat(tax(T2026, OTSU, 1, 150_000)).isEqualTo(8_300);
        // 7 is the last column
        assertThat(tax(T2026, KOU, 7, 740_000)).isEqualTo(26_410);
    }

    @Test
    void invalidArgumentsAreRefused() {
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(null, KOU, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(T2026, null, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(T2026, KOU, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(T2026, OTSU, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(T2026, KOU, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(T2026, OTSU, 0, Long.MIN_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Every amount of a row's span gives that row (the binary search never picks a neighbour). */
    @Test
    void everyOfficialRowIsFoundAcrossItsSpan() {
        long[][] rows2026 = { // lower, upper, 甲0, 乙 (official rows of the fixture)
                {105_000, 107_000, 170, 3_800}, {107_000, 109_000, 280, 3_800}, {149_000, 151_000, 2_420, 8_300},
                {151_000, 153_000, 2_520, 8_600}, {199_000, 201_000, 4_340, 19_700},
                {201_000, 203_000, 4_410, 20_400}, {299_000, 302_000, 7_930, 53_600},
                {737_000, 740_000, 71_380, 257_700}, {740_000, 740_001, 71_680, 259_200}};
        for (long[] row : rows2026) {
            // every amount stays inside [lower, upper): the last row holds only 740,000
            for (long base : new long[]{row[0], Math.min(row[0] + 1, row[1] - 1), (row[0] + row[1]) / 2, row[1] - 1}) {
                assertRow(WithholdingTaxCalculator.compute(T2026, KOU, 0, base), row[2], row[0], row[1]);
                assertRow(WithholdingTaxCalculator.compute(T2026, OTSU, 0, base), row[3], row[0], row[1]);
            }
        }
    }
}
