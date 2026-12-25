package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.work.payroll.WithholdingColumn;
import com.sep490.vsa.feature.work.payroll.WithholdingResult;
import com.sep490.vsa.feature.work.payroll.WithholdingResult.Outcome;
import com.sep490.vsa.feature.work.payroll.WithholdingTable;
import com.sep490.vsa.feature.work.payroll.WithholdingTables;
import com.sep490.vsa.feature.work.payroll.WithholdingTaxCalculator;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

import static com.sep490.vsa.feature.work.payroll.WithholdingColumn.KOU;
import static com.sep490.vsa.feature.work.payroll.WithholdingColumn.OTSU;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Independent QA (contract §3.3, §5, §9, §11.13, §11.17): the withholding tables the application ships, read through
 * {@link WithholdingTables#fromClasspath()}, and {@link WithholdingTaxCalculator#compute} on them. Spring-free.
 * <p>
 * Every expected tax is an official cell of the 国税庁 源泉徴収税額表 月額表 cited by the contract (§9 table, the
 * analysis §4.1 / §4.2, the §5.1 example rows); the row is written next to each value. Nothing is taken from the
 * provisional files of the baseline or from running the code. Rows are [以上, 未満).
 */
class Qa3WithholdingOfficialTest {

    private static final String NTA_2026 = "https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf";
    private static final String NTA_2027 = "https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.pdf";

    private static WithholdingTable table(int year) {
        return WithholdingTables.fromClasspath().forYear(year)
                .orElseThrow(() -> new AssertionError("no withholding table for " + year));
    }

    /** One official cell: the expected result of compute(table, column, count, base). */
    private record Cell(int year, WithholdingColumn column, int count, long base, Outcome outcome, Long tax,
                        Long lower, Long upper, String source) {
    }

    private static Cell row(int year, WithholdingColumn column, int count, long base, long tax, long lower,
                            long upper, String source) {
        return new Cell(year, column, count, base, Outcome.ROW, tax, lower, upper, source);
    }

    private static Cell below(int year, WithholdingColumn column, int count, long base, long tax, String source) {
        return new Cell(year, column, count, base, Outcome.BELOW_FIRST_ROW, tax, null, null, source);
    }

    private static void check(List<Cell> cells) {
        WithholdingTable t2026 = table(2026);
        WithholdingTable t2027 = table(2027);
        for (Cell c : cells) {
            WithholdingTable table = c.year() == 2026 ? t2026 : t2027;
            WithholdingResult result = WithholdingTaxCalculator.compute(table, c.column(), c.count(), c.base());
            String what = c.year() + " " + c.column() + c.count() + " base " + c.base() + " (" + c.source() + ")";
            assertThat(result.outcome()).as(what).isEqualTo(c.outcome());
            assertThat(result.taxYen()).as(what).isEqualTo(c.tax());
            assertThat(result.rowLower()).as(what + " rowLower").isEqualTo(c.lower());
            assertThat(result.rowUpper()).as(what + " rowUpper").isEqualTo(c.upper());
        }
    }

    // ---------------------------------------------------------------- the datasets

    @Test
    void theApplicationKnowsTheTablesOf2026And2027Only() {
        WithholdingTables tables = WithholdingTables.fromClasspath();
        assertThat(tables.all()).extracting(WithholdingTable::taxYear).containsExactly(2026, 2027); // Q-07, oldest first
        for (int year : new int[]{2000, 2024, 2025, 2028, 2030}) {
            assertThat(tables.forYear(year)).as("forYear(" + year + "), BR-TAX-14").isEmpty();
        }
    }

    @Test
    void the2026TableIsTheVerifiedOfficialOne() {
        WithholdingTable t = table(2026);
        SoftAssertions soft = new SoftAssertions();                                      // every mismatch at once
        soft.assertThat(t.taxYear()).isEqualTo(2026);
        soft.assertThat(t.version()).as("§5.1: the tax-data agent replaces the provisional file").isNotBlank()
                .doesNotContainIgnoringCase("provisional");
        soft.assertThat(t.titleJa()).isEqualTo("令和8年分 源泉徴収税額表 月額表");                  // §5.1
        soft.assertThat(t.labelVi()).isEqualTo(Qa3Texts.LABEL_2026);                            // Q-03
        soft.assertThat(t.surtax()).containsExactly("RECONSTRUCTION");                           // §5.1
        soft.assertThat(t.paymentsFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        soft.assertThat(t.paymentsTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        soft.assertThat(t.sourceUrl()).isEqualTo(NTA_2026);
        soft.assertThat(t.sheetUrl()).isNotBlank();
        // §11.17 (the contract wraps its line after 第115号, so white space is ignored)
        soft.assertThat(t.legalBasis() == null ? null : t.legalBasis().replaceAll("\\s", "")).as("legalBasis")
                .isEqualTo("平成24年3月31日財務省告示第115号別表第一（令和7年4月30日財務省告示第122号改正）");
        soft.assertThatCode(() -> LocalDate.parse(t.verifiedOn())).as("verifiedOn").doesNotThrowAnyException();
        soft.assertThat(t.otsuPer100000()).isEqualTo(3063);                                    // 3.063 %
        soft.assertThat(t.firstLower()).isEqualTo(105_000);                                      // first row 105,000
        soft.assertThat(t.supportedBelow()).isEqualTo(740_001);                                  // Q-12
        soft.assertAll();
        assertShape(t);
    }

    @Test
    void the2027TableIsTheVerifiedOfficialOne() {
        WithholdingTable t = table(2027);
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(t.taxYear()).isEqualTo(2027);
        soft.assertThat(t.version()).as("§5.1: the tax-data agent replaces the provisional file").isNotBlank()
                .doesNotContainIgnoringCase("provisional");
        soft.assertThat(t.titleJa()).contains("令和9年分").contains("月額表");
        soft.assertThat(t.labelVi()).isEqualTo(Qa3Texts.LABEL_2027);                            // Q-03
        soft.assertThat(t.surtax()).containsExactly("RECONSTRUCTION", "DEFENSE");                // §5.1
        soft.assertThat(t.paymentsFrom()).isEqualTo(LocalDate.of(2027, 1, 1));
        soft.assertThat(t.paymentsTo()).isEqualTo(LocalDate.of(2027, 12, 31));
        soft.assertThat(t.sourceUrl()).isEqualTo(NTA_2027);                                      // analysis §4.2
        soft.assertThat(t.sheetUrl()).isNotBlank();
        soft.assertThat(t.legalBasis()).isEqualTo("令和8年4月30日財務省告示第127号別表第一");       // §11.17
        soft.assertThatCode(() -> LocalDate.parse(t.verifiedOn())).as("verifiedOn").doesNotThrowAnyException();
        soft.assertThat(t.otsuPer100000()).isEqualTo(3063);                                    // analysis §4.2 "3,063%"
        soft.assertThat(t.firstLower()).isEqualTo(111_000);                                      // §5.1: first row 111,000
        soft.assertThat(t.supportedBelow()).isEqualTo(740_001);
        soft.assertAll();
        assertShape(t);
    }

    private static void assertShape(WithholdingTable t) {
        List<WithholdingTable.Row> rows = t.rows();
        assertThat(rows.size()).isGreaterThanOrEqualTo(2);
        WithholdingTable.Row last = rows.get(rows.size() - 1);
        assertThat(last.lower()).isEqualTo(740_000);
        assertThat(last.upper()).isEqualTo(740_001);
        for (int i = 0; i < rows.size(); i++) {
            WithholdingTable.Row r = rows.get(i);
            assertThat(r.kou()).as("row " + r.lower()).hasSize(8);
            if (i > 0) {
                assertThat(r.lower()).as("contiguous at " + r.lower()).isEqualTo(rows.get(i - 1).upper());
            }
        }
    }

    // ---------------------------------------------------------------- official cells (§9)

    @Test
    void officialCellsOf2026() {
        check(List.of(
                // 令和8年分 月額表, row 105,000 以上 107,000 未満: 甲0 170, 甲1 0, 甲2 0, 乙 3,800
                row(2026, KOU, 0, 105_000, 170, 105_000, 107_000, "2026 105,000–107,000"),
                row(2026, KOU, 1, 105_000, 0, 105_000, 107_000, "2026 105,000–107,000"),
                row(2026, KOU, 2, 105_000, 0, 105_000, 107_000, "2026 105,000–107,000"),
                row(2026, OTSU, 0, 105_000, 3_800, 105_000, 107_000, "2026 105,000–107,000"),
                // row 107,000 以上 109,000 未満: 甲0 280, 乙 3,800 (analysis §4.1)
                row(2026, KOU, 0, 107_000, 280, 107_000, 109_000, "2026 107,000–109,000"),
                row(2026, OTSU, 0, 108_000, 3_800, 107_000, 109_000, "2026 107,000–109,000"),
                // row 149,000 以上 151,000 未満: 甲0 2,420, 甲1 810, 甲2 0, 乙 8,300 (TC-04)
                row(2026, KOU, 0, 150_000, 2_420, 149_000, 151_000, "2026 149,000–151,000"),
                row(2026, KOU, 1, 150_000, 810, 149_000, 151_000, "2026 149,000–151,000"),
                row(2026, KOU, 2, 150_000, 0, 149_000, 151_000, "2026 149,000–151,000"),
                row(2026, OTSU, 0, 150_000, 8_300, 149_000, 151_000, "2026 149,000–151,000"),
                // row 151,000 以上 153,000 未満: 甲0 2,520, 甲1 910, 甲2 0, 乙 8,600
                row(2026, KOU, 0, 152_000, 2_520, 151_000, 153_000, "2026 151,000–153,000"),
                row(2026, KOU, 1, 152_000, 910, 151_000, 153_000, "2026 151,000–153,000"),
                row(2026, KOU, 2, 152_000, 0, 151_000, 153_000, "2026 151,000–153,000"),
                row(2026, OTSU, 0, 152_000, 8_600, 151_000, 153_000, "2026 151,000–153,000"),
                // row 199,000 以上 201,000 未満: 甲0 4,340, 甲1 2,730, 甲2 1,100, 乙 19,700 (TC-05, TC-06)
                row(2026, KOU, 0, 200_000, 4_340, 199_000, 201_000, "2026 199,000–201,000"),
                row(2026, KOU, 1, 200_000, 2_730, 199_000, 201_000, "2026 199,000–201,000"),
                row(2026, KOU, 2, 200_000, 1_100, 199_000, 201_000, "2026 199,000–201,000"),
                row(2026, OTSU, 0, 200_000, 19_700, 199_000, 201_000, "2026 199,000–201,000"),
                // row 201,000 以上 203,000 未満: 甲0 4,410, 甲1 2,800, 甲2 1,170, 乙 20,400 (analysis §4.1)
                row(2026, KOU, 0, 202_000, 4_410, 201_000, 203_000, "2026 201,000–203,000"),
                row(2026, KOU, 1, 202_000, 2_800, 201_000, 203_000, "2026 201,000–203,000"),
                row(2026, KOU, 2, 202_000, 1_170, 201_000, 203_000, "2026 201,000–203,000"),
                row(2026, OTSU, 0, 202_000, 20_400, 201_000, 203_000, "2026 201,000–203,000"),
                // row 299,000 以上 302,000 未満: 甲0 7,930, 甲1 6,320, 甲2 4,700, 乙 53,600 (TC-07)
                row(2026, KOU, 0, 300_000, 7_930, 299_000, 302_000, "2026 299,000–302,000"),
                row(2026, KOU, 1, 300_000, 6_320, 299_000, 302_000, "2026 299,000–302,000"),
                row(2026, KOU, 2, 300_000, 4_700, 299_000, 302_000, "2026 299,000–302,000"),
                row(2026, OTSU, 0, 300_000, 53_600, 299_000, 302_000, "2026 299,000–302,000"),
                // row 737,000 以上 740,000 未満: 甲0 71,380, 甲1 64,900, 甲2 58,440, 乙 257,700 (analysis §4.1)
                row(2026, KOU, 0, 739_999, 71_380, 737_000, 740_000, "2026 737,000–740,000"),
                row(2026, KOU, 1, 738_000, 64_900, 737_000, 740_000, "2026 737,000–740,000"),
                row(2026, KOU, 2, 737_000, 58_440, 737_000, 740_000, "2026 737,000–740,000"),
                row(2026, OTSU, 0, 739_999, 257_700, 737_000, 740_000, "2026 737,000–740,000"),
                // row "740,000 円" = [740,000, 740,001): [740000,740001,71680,65210,58750,52290,45810,39350,32890,
                // 26410,259200] (§5.1 example row, §9 "exactly 740,000")
                row(2026, KOU, 0, 740_000, 71_680, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 1, 740_000, 65_210, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 2, 740_000, 58_750, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 3, 740_000, 52_290, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 4, 740_000, 45_810, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 5, 740_000, 39_350, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 6, 740_000, 32_890, 740_000, 740_001, "2026 740,000"),
                row(2026, KOU, 7, 740_000, 26_410, 740_000, 740_001, "2026 740,000"),
                row(2026, OTSU, 0, 740_000, 259_200, 740_000, 740_001, "2026 740,000")));
    }

    @Test
    void officialCellsOf2027() {
        check(List.of(
                // 令和9年分 月額表, row 111,000 以上 113,000 未満: 甲0 140, 甲1 0, 乙 4,000 (§9, analysis §4.2)
                row(2027, KOU, 0, 111_000, 140, 111_000, 113_000, "2027 111,000–113,000"),
                row(2027, KOU, 1, 112_000, 0, 111_000, 113_000, "2027 111,000–113,000"),
                row(2027, OTSU, 0, 112_999, 4_000, 111_000, 113_000, "2027 111,000–113,000"),
                // row 149,000 以上 151,000 未満: 甲0 2,080, 甲1 470, 乙 8,100 (TC-22)
                row(2027, KOU, 0, 150_000, 2_080, 149_000, 151_000, "2027 149,000–151,000"),
                row(2027, KOU, 1, 150_999, 470, 149_000, 151_000, "2027 149,000–151,000"),
                row(2027, OTSU, 0, 149_000, 8_100, 149_000, 151_000, "2027 149,000–151,000"),
                // row 199,000 以上 201,000 未満: 甲0 4,170, 甲1 2,550, 乙 19,200
                row(2027, KOU, 0, 200_000, 4_170, 199_000, 201_000, "2027 199,000–201,000"),
                row(2027, KOU, 1, 200_000, 2_550, 199_000, 201_000, "2027 199,000–201,000"),
                row(2027, OTSU, 0, 200_000, 19_200, 199_000, 201_000, "2027 199,000–201,000"),
                // row 299,000 以上 302,000 未満: 甲0 7,760, 甲1 6,150, 乙 53,200
                row(2027, KOU, 0, 300_000, 7_760, 299_000, 302_000, "2027 299,000–302,000"),
                row(2027, KOU, 1, 301_999, 6_150, 299_000, 302_000, "2027 299,000–302,000"),
                row(2027, OTSU, 0, 299_000, 53_200, 299_000, 302_000, "2027 299,000–302,000"),
                // row "740,000 円": 甲0 71,000, 甲1 64,540, 乙 259,000
                row(2027, KOU, 0, 740_000, 71_000, 740_000, 740_001, "2027 740,000"),
                row(2027, KOU, 1, 740_000, 64_540, 740_000, 740_001, "2027 740,000"),
                row(2027, OTSU, 0, 740_000, 259_000, 740_000, 740_001, "2027 740,000")));
    }

    @Test
    void rowBoundsAreLowerInclusiveUpperExclusive() {
        check(List.of(
                // TC-08 / TC-09 / TC-10 around 151,000 (2026 甲0: 149,000–151,000 → 2,420; 151,000–153,000 → 2,520)
                row(2026, KOU, 0, 149_000, 2_420, 149_000, 151_000, "2026 149,000–151,000, 以上"),
                row(2026, KOU, 0, 150_999, 2_420, 149_000, 151_000, "2026 149,000–151,000, 未満"),
                row(2026, KOU, 0, 151_000, 2_520, 151_000, 153_000, "2026 151,000–153,000, 以上"),
                row(2026, KOU, 0, 151_001, 2_520, 151_000, 153_000, "2026 151,000–153,000"),
                row(2026, OTSU, 0, 150_999, 8_300, 149_000, 151_000, "2026 149,000–151,000 乙"),
                row(2026, OTSU, 0, 151_000, 8_600, 151_000, 153_000, "2026 151,000–153,000 乙"),
                // around the first row: 104,999 below it, 105,000 and 105,001 in 105,000–107,000
                below(2026, KOU, 0, 104_999, 0, "2026 below 105,000: 甲 0"),
                row(2026, KOU, 0, 105_000, 170, 105_000, 107_000, "2026 105,000–107,000"),
                row(2026, KOU, 0, 105_001, 170, 105_000, 107_000, "2026 105,000–107,000"),
                row(2026, KOU, 0, 106_999, 170, 105_000, 107_000, "2026 105,000–107,000, 未満"),
                row(2026, KOU, 0, 107_000, 280, 107_000, 109_000, "2026 107,000–109,000, 以上"),
                // the last row is exactly 740,000; 739,999 is still in 737,000–740,000
                row(2026, KOU, 0, 739_999, 71_380, 737_000, 740_000, "2026 737,000–740,000"),
                row(2026, KOU, 0, 740_000, 71_680, 740_000, 740_001, "2026 740,000"),
                // 2027 first row is 111,000: 110,999 is below it
                below(2027, KOU, 0, 110_999, 0, "2027 below 111,000: 甲 0"),
                row(2027, KOU, 0, 111_000, 140, 111_000, 113_000, "2027 111,000–113,000")));
    }

    @Test
    void belowTheFirstRowKouIsZeroAndOtsuIsFlooredPercent() {
        for (int count = 0; count <= 7; count++) {
            // 2026 / 2027 "105,000 / 111,000 円未満": 甲 0 for every count (§5.1 belowFirstRow.kou)
            check(List.of(below(2026, KOU, count, 0, 0, "2026 below first row"),
                    below(2026, KOU, count, 100_000, 0, "2026 below first row, TC-02/TC-03"),
                    below(2027, KOU, count, 105_000, 0, "2027 below 111,000"),
                    below(2027, KOU, count, 100_000, 0, "2027 below 111,000, TC-03")));
        }
        check(List.of(
                // 乙 below the first row = floor(base × 3.063 %) (Q-13, pending V-01)
                below(2026, OTSU, 0, 0, 0, "0 × 3.063 %"),
                below(2026, OTSU, 0, 32, 0, "32 × 3.063 % = 0.98 → 0"),
                below(2026, OTSU, 0, 33, 1, "33 × 3.063 % = 1.01 → 1"),
                below(2026, OTSU, 0, 50_000, 1_531, "50,000 × 3.063 % = 1,531.5 → 1,531 (§9, TC-11, V-01)"),
                below(2026, OTSU, 0, 100_000, 3_063, "100,000 × 3.063 % (§9, TC-02)"),
                below(2026, OTSU, 0, 104_999, 3_216, "104,999 × 3.063 % = 3,216.11 → 3,216 (§9)"),
                below(2027, OTSU, 0, 50_000, 1_531, "2027: 50,000 × 3.063 % → 1,531 (§9)"),
                below(2027, OTSU, 0, 100_000, 3_063, "2027: 100,000 × 3.063 % (§9)"),
                below(2027, OTSU, 0, 110_999, 3_399, "2027: 110,999 × 3.063 % = 3,399.90 → 3,399")));
    }

    @Test
    void theTablesAlreadyHoldTheSurtax() {
        // TC-19 / BR-TAX-04: the table value as it is, never × 1.021 (2,470.82), never gross × 5.105 % (7,657)
        WithholdingResult kou = WithholdingTaxCalculator.compute(table(2026), KOU, 0, 150_000);
        assertThat(kou.taxYen()).isEqualTo(2_420L).isNotIn(2_470L, 2_471L, 7_657L);
        WithholdingResult otsu = WithholdingTaxCalculator.compute(table(2026), OTSU, 0, 200_000);
        assertThat(otsu.taxYen()).isEqualTo(19_700L).isNotIn(20_113L, 20_114L);
    }

    @Test
    void aboveTheTableAndTooManyPeopleAreNotComputed() {
        WithholdingTable t = table(2026);
        for (long base : new long[]{740_001, 740_002, 790_000, 1_000_000, 5_000_000}) {
            for (WithholdingColumn column : WithholdingColumn.values()) {
                WithholdingResult r = WithholdingTaxCalculator.compute(t, column, 0, base);
                assertThat(r.outcome()).as(column + " " + base).isEqualTo(Outcome.ABOVE_TABLE);
                assertThat(r.taxYen()).isNull();
                assertThat(r.rowLower()).isNull();
                assertThat(r.rowUpper()).isNull();
            }
        }
        // 甲 with more than 7 people: TOO_MANY_DEPENDENTS, checked before the base (§2.4)
        for (long base : new long[]{0, 50_000, 150_000, 740_000, 800_000}) {
            WithholdingResult r = WithholdingTaxCalculator.compute(t, KOU, 8, base);
            assertThat(r.outcome()).as("甲8 " + base).isEqualTo(Outcome.TOO_MANY_DEPENDENTS);
            assertThat(r.taxYen()).isNull();
        }
        // 乙 ignores the count (§3.3 javadoc): row 149,000–151,000 乙 8,300
        WithholdingResult otsu = WithholdingTaxCalculator.compute(t, OTSU, 99, 150_000);
        assertThat(otsu.outcome()).isEqualTo(Outcome.ROW);
        assertThat(otsu.taxYen()).isEqualTo(8_300L);
        // count 7 is still in the table: [740000, 740001] 甲7 26,410 (§5.1 row)
        assertThat(WithholdingTaxCalculator.compute(t, KOU, 7, 740_000).taxYen()).isEqualTo(26_410L);
    }

    @Test
    void wrongArgumentsAreRefused() {
        WithholdingTable t = table(2026);
        // §11.13
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(null, KOU, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(t, null, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(t, KOU, -1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(t, KOU, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WithholdingTaxCalculator.compute(t, OTSU, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- WithholdingTables.of / parse (§3.3, §5.3)

    @Test
    void ofKeepsOneTablePerYearOldestFirst() {
        WithholdingTable t2026 = table(2026);
        WithholdingTable t2027 = table(2027);
        WithholdingTables both = WithholdingTables.of(List.of(t2027, t2026));
        assertThat(both.all()).extracting(WithholdingTable::taxYear).containsExactly(2026, 2027);
        assertThat(both.forYear(2027)).contains(t2027);
        assertThat(WithholdingTables.of(List.of(t2026)).forYear(2027)).isEmpty();
        assertThatThrownBy(() -> WithholdingTables.of(List.of(t2026, t2026)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String resource(String name) throws IOException {
        try (InputStream in = Qa3WithholdingOfficialTest.class.getClassLoader().getResourceAsStream("work/tax/" + name)) {
            assertThat(in).as("classpath work/tax/" + name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String mutate(String json, Consumer<ObjectNode> change) throws IOException {
        ObjectNode root = (ObjectNode) JSON.readTree(json);
        change.accept(root);
        return JSON.writeValueAsString(root);
    }

    @Test
    void theShippedFileParsesToTheSameTable() throws IOException {
        String text = resource("withholding-2026.json");
        WithholdingTable parsed = WithholdingTables.parse("withholding-2026.json", text);
        WithholdingTable loaded = table(2026);
        assertThat(parsed.rows()).isEqualTo(loaded.rows());
        assertThat(parsed.labelVi()).isEqualTo(loaded.labelVi());
        // §5.3 "Any other key is ignored"
        WithholdingTable extra = WithholdingTables.parse("qa3-extra.json",
                mutate(text, root -> root.put("qa3Comment", "ignored")));
        assertThat(extra.rows()).isEqualTo(loaded.rows());
    }

    @Test
    void aBrokenFileIsRefusedNamingIt() throws IOException {
        String text = resource("withholding-2026.json");
        List<Consumer<ObjectNode>> breaks = List.of(
                root -> root.put("format", 2),
                root -> root.put("taxYear", 2025),
                root -> root.put("paymentsTo", "2026-12-30"),
                root -> root.put("paymentsFrom", "2026-01-02"),
                root -> root.put("version", " "),
                root -> root.put("labelVi", ""),
                root -> root.put("sourceUrl", ""),
                root -> root.put("verifiedOn", "22/12/2026"),
                root -> root.putArray("surtax"),
                root -> root.putArray("surtax").add("VAT"),
                root -> ((ObjectNode) root.get("belowFirstRow")).put("otsuRounding", "HALF_UP"),
                root -> ((ObjectNode) root.get("belowFirstRow")).put("otsuPer100000", 0),
                root -> ((ArrayNode) root.get("belowFirstRow").get("kou")).set(0, JSON.getNodeFactory().numberNode(1)),
                root -> ((ArrayNode) root.get("rows")).remove(root.get("rows").size() - 1),
                root -> ((ArrayNode) root.get("rows").get(0)).remove(10),
                root -> {
                    ArrayNode rows = (ArrayNode) root.get("rows");
                    var first = rows.get(0);
                    rows.set(0, rows.get(1));
                    rows.set(1, first);
                },
                root -> ((ArrayNode) root.get("rows").get(1)).set(0, JSON.getNodeFactory().numberNode(
                        root.get("rows").get(1).get(0).asLong() + 1)),
                root -> ((ArrayNode) root.get("rows").get(0)).set(3, JSON.getNodeFactory().numberNode(
                        root.get("rows").get(0).get(2).asLong() + 1000)),
                root -> {
                    ArrayNode rows = (ArrayNode) root.get("rows");
                    ((ArrayNode) rows.get(rows.size() - 1)).set(10, JSON.getNodeFactory().numberNode(0));
                });
        for (int i = 0; i < breaks.size(); i++) {
            String broken = mutate(text, breaks.get(i));
            int index = i;
            assertThatThrownBy(() -> WithholdingTables.parse("qa3-broken-" + index + ".json", broken))
                    .as("broken variant #" + i)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("qa3-broken-" + index + ".json");
        }
    }
}
