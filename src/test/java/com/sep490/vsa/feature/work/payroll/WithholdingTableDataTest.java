package com.sep490.vsa.feature.work.payroll;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real withholding tables of {@code src/main/resources/work/tax/} (contract §5, §9 tax-data row), built by
 * {@code tools/tax/build.mjs} from the official 国税庁 月額表 (2026: 令和8年分, 2027: 令和9年分).
 * <p>
 * Two groups:
 * <ul>
 *   <li>{@code json…}: the files read with Jackson only, so they run without the loader;</li>
 *   <li>{@code loader…}: the same files through {@link WithholdingTables#fromClasspath()} (contract §5.3 checks).</li>
 * </ul>
 * The hand-checked rows below were read by a person on the official PDF pages (sourceUrl of each file), page and row
 * named in a comment; never copied from the generated JSON or from the code under test (contract §0.6). Each row is
 * {lower, upper, 甲0 … 甲7, 乙} as printed; "740,000円" is {740000, 740001}.
 */
class WithholdingTableDataTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 令和8年分 月額表, https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf */
    private static final long[][] HAND_2026 = {
            {105000, 107000, 170, 0, 0, 0, 0, 0, 0, 0, 3800},                          // p.1, 105,000–107,000 (first row)
            {149000, 151000, 2420, 810, 0, 0, 0, 0, 0, 0, 8300},                       // p.1, 149,000–151,000 (§9: 150,000)
            {151000, 153000, 2520, 910, 0, 0, 0, 0, 0, 0, 8600},                       // p.1, 151,000–153,000
            {173000, 175000, 3410, 1800, 170, 0, 0, 0, 0, 0, 11800},                   // p.1, 173,000–175,000
            {193000, 195000, 4120, 2510, 890, 0, 0, 0, 0, 0, 17600},                   // p.1, 193,000–195,000 (last row of p.1)
            {199000, 201000, 4340, 2730, 1100, 0, 0, 0, 0, 0, 19700},                  // p.2, 199,000–201,000 (§9: 200,000)
            {263000, 266000, 6650, 5020, 3410, 1800, 170, 0, 0, 0, 40600},             // p.2, 263,000–266,000 (first 甲4 > 0)
            {299000, 302000, 7930, 6320, 4700, 3080, 1470, 0, 0, 0, 53600},            // p.2, 299,000–302,000 (§9: 300,000)
            {329000, 332000, 10020, 7550, 5920, 4310, 2700, 1070, 0, 0, 62600},        // p.2, 329,000–332,000 (last row of p.2)
            {341000, 344000, 11000, 8040, 6410, 4800, 3190, 1560, 0, 0, 66800},        // p.3, 341,000–344,000
            {347000, 350000, 11490, 8280, 6660, 5040, 3430, 1810, 190, 0, 68800},      // p.3, 347,000–350,000 (first 甲6 > 0)
            {368000, 371000, 13200, 9980, 7510, 5900, 4290, 2660, 1050, 0, 76000},     // p.3, 368,000–371,000 (-layout 乙 74,900)
            {383000, 386000, 14430, 11200, 8130, 6510, 4900, 3280, 1660, 0, 80600},    // p.3, 383,000–386,000 (-layout 乙 83,600)
            {386000, 389000, 14670, 11450, 8250, 6640, 5020, 3400, 1790, 170, 82000},  // p.3, 386,000–389,000 (first 甲7 > 0)
            {398000, 401000, 15650, 12430, 9190, 7130, 5510, 3890, 2280, 660, 88700},  // p.3, 398,000–401,000 (-layout 乙 92,200)
            {407000, 410000, 16390, 13160, 9920, 7490, 5880, 4260, 2640, 1030, 93800}, // p.3, 407,000–410,000
            {482000, 485000, 25250, 19290, 16050, 12810, 9590, 7320, 5710, 4090, 136100},   // p.4, 482,000–485,000
            {629000, 632000, 50910, 44440, 37980, 31510, 25050, 19180, 15950, 12710, 210100}, // p.4, 629,000–632,000
            {632000, 635000, 51460, 45000, 38530, 32060, 25600, 19460, 16220, 12990, 211700}, // p.5, 632,000–635,000
            {737000, 740000, 71380, 64900, 58440, 51980, 45510, 39040, 32580, 26110, 257700}, // p.5, 737,000–740,000
            {740000, 740001, 71680, 65210, 58750, 52290, 45810, 39350, 32890, 26410, 259200}, // p.5, 740,000円 (§9)
    };

    /** 令和9年分 月額表, https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.pdf */
    private static final long[][] HAND_2027 = {
            {111000, 113000, 140, 0, 0, 0, 0, 0, 0, 0, 4000},                          // p.1, 111,000–113,000 (first row)
            {149000, 151000, 2080, 470, 0, 0, 0, 0, 0, 0, 8100},                       // p.1, 149,000–151,000 (§9: 150,000)
            {177000, 179000, 3380, 1770, 150, 0, 0, 0, 0, 0, 12400},                   // p.1, 177,000–179,000 (first 甲2 > 0)
            {199000, 201000, 4170, 2550, 940, 0, 0, 0, 0, 0, 19200},                   // p.1, 199,000–201,000 (§9: 200,000)
            {221000, 224000, 4970, 3360, 1740, 120, 0, 0, 0, 0, 26100},                // p.2, 221,000–224,000 (first 甲3 > 0)
            {266000, 269000, 6590, 4960, 3350, 1740, 110, 0, 0, 0, 41200},             // p.2, 266,000–269,000 (first 甲4 > 0)
            {299000, 302000, 7760, 6150, 4530, 2910, 1300, 0, 0, 0, 53200},            // p.2, 299,000–302,000 (§9: 300,000)
            {338000, 341000, 10410, 7740, 6130, 4500, 2890, 1280, 0, 0, 65700},        // p.2, 338,000–341,000 (last row of p.2)
            {341000, 344000, 10660, 7860, 6250, 4630, 3010, 1400, 0, 0, 66700},        // p.3, 341,000–344,000
            {347000, 350000, 11150, 8110, 6490, 4870, 3260, 1640, 0, 0, 68700},        // p.3, 347,000–350,000 (-layout: 344k values)
            {350000, 353000, 11390, 8230, 6620, 4990, 3380, 1770, 140, 0, 69700},      // p.3, 350,000–353,000 (first 甲6 > 0)
            {353000, 356000, 11640, 8400, 6740, 5120, 3500, 1890, 270, 0, 70800},      // p.3, 353,000–356,000 (-layout: 347k values)
            {377000, 380000, 13600, 10360, 7720, 6100, 4480, 2870, 1250, 0, 78600},    // p.3, 377,000–380,000 (-layout 乙 77,700)
            {389000, 392000, 14580, 11340, 8210, 6590, 4970, 3360, 1740, 120, 83200},  // p.3, 389,000–392,000 (first 甲7 > 0)
            {392000, 395000, 14820, 11590, 8360, 6710, 5090, 3480, 1860, 250, 84900},  // p.3, 392,000–395,000 (-layout 乙 88,300)
            {407000, 410000, 16050, 12810, 9590, 7320, 5710, 4090, 2470, 860, 93400},  // p.3, 407,000–410,000
            {491000, 494000, 26050, 19670, 16450, 13210, 9980, 7520, 5900, 4290, 140500},   // p.4, 491,000–494,000 (first row of p.4)
            {638000, 641000, 51890, 45410, 38950, 32490, 26020, 19660, 16440, 13200, 214200}, // p.4, 638,000–641,000 (last row of p.4)
            {641000, 644000, 52440, 45970, 39500, 33040, 26570, 20100, 16710, 13480, 215700}, // p.5, 641,000–644,000
            {737000, 740000, 70690, 64230, 57760, 51300, 44830, 38360, 31900, 25430, 257500}, // p.5, 737,000–740,000
            {740000, 740001, 71000, 64540, 58060, 51600, 45140, 38670, 32200, 25740, 259000}, // p.5, 740,000円 (§9)
    };

    private static JsonNode read(String name) throws IOException {
        try (InputStream in = WithholdingTableDataTest.class.getClassLoader().getResourceAsStream("work/tax/" + name)) {
            assertThat(in).as(name + " on the classpath").isNotNull();
            return JSON.readTree(in);
        }
    }

    private static List<long[]> rows(JsonNode table) {
        List<long[]> out = new ArrayList<>();
        for (JsonNode r : table.get("rows")) {
            long[] row = new long[r.size()];
            for (int i = 0; i < r.size(); i++) {
                assertThat(r.get(i).isIntegralNumber()).as("whole number in row " + r).isTrue();
                row[i] = r.get(i).asLong();
            }
            out.add(row);
        }
        return out;
    }

    /** The row holding {@code base} (lower ≤ base < upper). */
    private static long[] rowOf(List<long[]> rows, long base) {
        List<long[]> hit = rows.stream().filter(r -> r[0] <= base && base < r[1]).toList();
        assertThat(hit).as("rows holding " + base).hasSize(1);
        return hit.get(0);
    }

    // ------------------------------------------------------------------ (a) Jackson only

    @Test
    void jsonIndexListsBothYearsOnce() throws IOException {
        JsonNode index = read("index.json");
        List<String> files = new ArrayList<>();
        index.get("files").forEach(f -> files.add(f.asText()));
        assertThat(files).containsExactly("withholding-2026.json", "withholding-2027.json");
        Set<Integer> years = new HashSet<>();
        for (String f : files) {
            assertThat(years.add(read(f).get("taxYear").asInt())).as("tax year of " + f + " only once").isTrue();
        }
    }

    @Test
    void jsonHeader2026() throws IOException {
        JsonNode t = read("withholding-2026.json");
        assertThat(t.get("format").asInt()).isEqualTo(1);
        assertThat(t.get("taxYear").asInt()).isEqualTo(2026);
        assertThat(t.get("version").asText()).isEqualTo("2026.1").doesNotContain("provisional");
        assertThat(t.get("titleJa").asText()).isEqualTo("令和8年分 源泉徴収税額表 月額表");
        assertThat(t.get("labelVi").asText()).isEqualTo("Thuế thu nhập và thuế phục hưng");
        assertThat(t.get("surtax").toString()).isEqualTo("[\"RECONSTRUCTION\"]");
        assertThat(t.get("paymentsFrom").asText()).isEqualTo("2026-01-01");
        assertThat(t.get("paymentsTo").asText()).isEqualTo("2026-12-31");
        assertThat(t.get("sourceUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf");
        assertThat(t.get("sheetUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.xls");
        // Printed on p.1 of the PDF and in the spreadsheet (contract §11.17).
        assertThat(t.get("legalBasis").asText())
                .isEqualTo("平成24年3月31日財務省告示第115号別表第一（令和7年4月30日財務省告示第122号改正）");
        assertThat(LocalDate.parse(t.get("verifiedOn").asText())).isEqualTo(LocalDate.of(2026, 12, 22));
        assertBelowFirstRow(t);
    }

    @Test
    void jsonHeader2027() throws IOException {
        JsonNode t = read("withholding-2027.json");
        assertThat(t.get("format").asInt()).isEqualTo(1);
        assertThat(t.get("taxYear").asInt()).isEqualTo(2027);
        assertThat(t.get("version").asText()).isEqualTo("2027.1").doesNotContain("provisional");
        assertThat(t.get("titleJa").asText()).isEqualTo("令和9年分 源泉徴収税額表 月額表");
        assertThat(t.get("labelVi").asText()).isEqualTo("Thuế thu nhập, thuế phục hưng và thuế quốc phòng");
        assertThat(t.get("surtax").toString()).isEqualTo("[\"RECONSTRUCTION\",\"DEFENSE\"]");
        assertThat(t.get("paymentsFrom").asText()).isEqualTo("2027-01-01");
        assertThat(t.get("paymentsTo").asText()).isEqualTo("2027-12-31");
        assertThat(t.get("sourceUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.pdf");
        assertThat(t.get("sheetUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.xlsx");
        // Printed on p.1 of the PDF and in the spreadsheet (contract §11.17).
        assertThat(t.get("legalBasis").asText()).isEqualTo("令和8年4月30日財務省告示第127号別表第一");
        assertThat(LocalDate.parse(t.get("verifiedOn").asText())).isEqualTo(LocalDate.of(2026, 12, 22));
        assertBelowFirstRow(t);
    }

    /** p.1 of both PDFs: "円未満" row, 甲 0 for every count, 乙 "…の3.063％に相当する金額" (floored: contract V-01). */
    private static void assertBelowFirstRow(JsonNode t) {
        JsonNode below = t.get("belowFirstRow");
        assertThat(below.get("kou").toString()).isEqualTo("[0,0,0,0,0,0,0,0]");
        assertThat(below.get("otsuPer100000").asLong()).isEqualTo(3063);
        assertThat(below.get("otsuRounding").asText()).isEqualTo("FLOOR");
    }

    @Test
    void jsonRowShape2026() throws IOException {
        // 105,000–221,000 by 2,000 (58 rows) + 221,000–740,000 by 3,000 (173 rows) + "740,000円".
        assertRowShape(rows(read("withholding-2026.json")), 232, 105000);
    }

    @Test
    void jsonRowShape2027() throws IOException {
        // 111,000–221,000 by 2,000 (55 rows) + 221,000–740,000 by 3,000 (173 rows) + "740,000円".
        assertRowShape(rows(read("withholding-2027.json")), 229, 111000);
    }

    /** Contract §5.3 on the rows: 11 values, contiguous, steps of the official table, columns never going down. */
    private static void assertRowShape(List<long[]> rows, int count, long firstLower) {
        assertThat(rows).hasSize(count);
        assertThat(rows.get(0)[0]).isEqualTo(firstLower);
        assertThat(rows.get(rows.size() - 1)[0]).isEqualTo(740000);
        assertThat(rows.get(rows.size() - 1)[1]).isEqualTo(740001);
        for (int i = 0; i < rows.size(); i++) {
            long[] r = rows.get(i);
            assertThat(r).as("row %d", i).hasSize(11);
            assertThat(Arrays.stream(r).min().orElseThrow()).as("smallest value of row %d", i).isGreaterThanOrEqualTo(0);
            if (i < rows.size() - 1) {
                assertThat(r[1] - r[0]).as("step of row %d", r[0]).isEqualTo(r[0] < 221000 ? 2000 : 3000);
            }
            for (int k = 3; k <= 9; k++) {
                assertThat(r[k]).as("甲%d ≤ 甲%d in row %d", k - 2, k - 3, r[0]).isLessThanOrEqualTo(r[k - 1]);
            }
            if (i > 0) {
                long[] p = rows.get(i - 1);
                assertThat(r[0]).as("row %d follows row %d", r[0], p[0]).isEqualTo(p[1]);
                for (int k = 2; k <= 10; k++) {
                    assertThat(r[k]).as("column %d of row %d", k, r[0]).isGreaterThanOrEqualTo(p[k]);
                }
            }
        }
    }

    @Test
    void jsonHandCheckedCells2026() throws IOException {
        assertHandRows(rows(read("withholding-2026.json")), HAND_2026);
    }

    @Test
    void jsonHandCheckedCells2027() throws IOException {
        assertHandRows(rows(read("withholding-2027.json")), HAND_2027);
    }

    /** Every hand-checked row is in the table as printed, found by its bounds and by a base inside it. */
    private static void assertHandRows(List<long[]> rows, long[][] hand) {
        assertThat(hand.length * 9).as("hand-checked cells").isGreaterThanOrEqualTo(25);
        for (long[] expected : hand) {
            assertThat(rowOf(rows, expected[0])).as("row %d", expected[0]).containsExactly(expected);
            assertThat(rowOf(rows, expected[1] - 1)).as("row holding %d", expected[1] - 1).containsExactly(expected);
        }
        // Every 甲 column and 乙 is checked somewhere above zero.
        for (int k = 2; k <= 10; k++) {
            int column = k;
            assertThat(Arrays.stream(hand).anyMatch(r -> r[column] > 0))
                    .as("a hand-checked value above 0 in column %d", k).isTrue();
        }
    }

    // ------------------------------------------------------------------ (b) through the loader

    @Test
    void loaderReadsBothTables() {
        WithholdingTables tables = WithholdingTables.fromClasspath();
        assertThat(tables.all()).extracting(WithholdingTable::taxYear).containsExactly(2026, 2027);
        assertThat(tables.forYear(2025)).isEmpty();
        assertThat(tables.forYear(2028)).isEmpty();

        WithholdingTable t26 = tables.forYear(2026).orElseThrow();
        assertThat(t26.version()).isEqualTo("2026.1");
        assertThat(t26.rows()).hasSize(232);
        assertThat(t26.firstLower()).isEqualTo(105000);
        assertThat(t26.supportedBelow()).isEqualTo(740001);
        assertThat(t26.otsuPer100000()).isEqualTo(3063);
        assertThat(t26.surtax()).containsExactly("RECONSTRUCTION");
        assertThat(t26.paymentsFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(t26.paymentsTo()).isEqualTo(LocalDate.of(2026, 12, 31));

        WithholdingTable t27 = tables.forYear(2027).orElseThrow();
        assertThat(t27.version()).isEqualTo("2027.1");
        assertThat(t27.rows()).hasSize(229);
        assertThat(t27.firstLower()).isEqualTo(111000);
        assertThat(t27.supportedBelow()).isEqualTo(740001);
        assertThat(t27.otsuPer100000()).isEqualTo(3063);
        assertThat(t27.surtax()).containsExactly("RECONSTRUCTION", "DEFENSE");
    }

    @Test
    void loaderHandCheckedCells() {
        WithholdingTables tables = WithholdingTables.fromClasspath();
        assertLoadedRows(tables.forYear(2026).orElseThrow(), HAND_2026);
        assertLoadedRows(tables.forYear(2027).orElseThrow(), HAND_2027);
    }

    private static void assertLoadedRows(WithholdingTable table, long[][] hand) {
        for (long[] expected : hand) {
            List<WithholdingTable.Row> hit = table.rows().stream()
                    .filter(r -> r.lower() <= expected[0] && expected[0] < r.upper()).toList();
            assertThat(hit).as("%d: rows holding %d", table.taxYear(), expected[0]).hasSize(1);
            WithholdingTable.Row row = hit.get(0);
            List<Long> actual = new ArrayList<>(List.of(row.lower(), row.upper()));
            actual.addAll(row.kou());
            actual.add(row.otsu());
            assertThat(actual).as("%d row %d", table.taxYear(), expected[0])
                    .containsExactly(Arrays.stream(expected).boxed().toArray(Long[]::new));
        }
    }
}
