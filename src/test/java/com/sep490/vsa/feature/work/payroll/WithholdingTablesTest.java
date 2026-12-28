package com.sep490.vsa.feature.work.payroll;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.DIR;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.T2026;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.T2027;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.resource;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.table;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loading and checking the withholding tables (contract §5.1, §5.3): every rule is refused with its own fixture
 * ({@code tax-fixtures/refused/*.json} = {@code minimal-valid.json} with one rule broken), the message naming the file
 * and the rule.
 */
class WithholdingTablesTest {

    @Test
    void theFixtureTablesLoadWithEveryField() {
        assertThat(T2026.taxYear()).isEqualTo(2026);
        assertThat(T2026.version()).isEqualTo("fixture-2026");
        assertThat(T2026.titleJa()).isEqualTo("令和8年分 源泉徴収税額表 月額表");
        assertThat(T2026.labelVi()).isEqualTo(PayrollFixtures.LABEL_2026);
        assertThat(T2026.surtax()).containsExactly("RECONSTRUCTION");
        assertThat(T2026.paymentsFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(T2026.paymentsTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(T2026.sourceUrl()).endsWith("zeigakuhyo2026/data/01-07.pdf");
        assertThat(T2026.sheetUrl()).endsWith("zeigakuhyo2026/data/01-07.xls");
        assertThat(T2026.legalBasis()).isEqualTo("fixture legal basis 2026");
        assertThat(T2026.verifiedOn()).isEqualTo("2026-12-22");
        assertThat(T2026.otsuPer100000()).isEqualTo(3063);
        assertThat(T2026.rows()).hasSize(13);
        assertThat(T2026.firstLower()).isEqualTo(105_000);
        assertThat(T2026.supportedBelow()).isEqualTo(740_001);
        // contract §5.1: the last row, exactly 740,000
        assertThat(T2026.rows().get(12)).isEqualTo(new WithholdingTable.Row(740_000, 740_001,
                List.of(71_680L, 65_210L, 58_750L, 52_290L, 45_810L, 39_350L, 32_890L, 26_410L), 259_200));

        assertThat(T2027.taxYear()).isEqualTo(2027);
        assertThat(T2027.labelVi()).isEqualTo(PayrollFixtures.LABEL_2027);
        assertThat(T2027.surtax()).containsExactly("RECONSTRUCTION", "DEFENSE");
        assertThat(T2027.firstLower()).isEqualTo(111_000);
        assertThat(T2027.supportedBelow()).isEqualTo(740_001);
    }

    @Test
    void rowsAndListsCannotBeChangedAfterLoading() {
        assertThatThrownBy(() -> T2026.rows().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> T2026.rows().get(0).kou().set(0, 1L))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> T2026.surtax().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void keysTheFormatDoesNotKnowAreIgnored() {
        // every fixture carries "_note"; add two more unknown keys
        String json = resource(DIR + "/minimal-valid.json")
                .replace("\"format\": 1,", "\"format\": 1, \"comment\": {\"x\": [1, 2]}, \"extra\": null,");
        WithholdingTable table = WithholdingTables.parse("extra-keys.json", json);
        assertThat(table.taxYear()).isEqualTo(2026);
        assertThat(table.rows()).hasSize(3);
    }

    /** fixture of refused/ → the rule its message must name. */
    static Stream<Arguments> refused() {
        return Stream.of(
                Arguments.of("format-2", "format must be 1"),
                Arguments.of("format-text", "format must be 1"),
                Arguments.of("tax-year-missing", "taxYear must be a whole number from 1 to 9999"),
                Arguments.of("payments-from-not-date", "paymentsFrom must be an ISO date (yyyy-MM-dd)"),
                Arguments.of("payments-from-other-year", "the year of paymentsFrom must be taxYear"),
                Arguments.of("payments-from-not-january-1", "paymentsFrom must be taxYear-01-01"),
                Arguments.of("payments-to-not-date", "paymentsTo must be an ISO date (yyyy-MM-dd)"),
                Arguments.of("payments-to-other-year", "the year of paymentsTo must be taxYear"),
                Arguments.of("payments-to-not-december-31", "paymentsTo must be taxYear-12-31"),
                Arguments.of("version-blank", "version must be a non-blank text"),
                Arguments.of("title-ja-missing", "titleJa must be a non-blank text"),
                Arguments.of("label-vi-spaces", "labelVi must be a non-blank text"),
                Arguments.of("source-url-number", "sourceUrl must be a non-blank text"),
                Arguments.of("sheet-url-blank", "sheetUrl must be a non-blank text"),
                Arguments.of("legal-basis-missing", "legalBasis must be a non-blank text"),
                Arguments.of("verified-on-not-date", "verifiedOn must be an ISO date (yyyy-MM-dd)"),
                Arguments.of("verified-on-impossible-date", "verifiedOn must be an ISO date (yyyy-MM-dd)"),
                Arguments.of("surtax-empty", "surtax must be a non-empty list"),
                Arguments.of("surtax-unknown", "surtax values must be RECONSTRUCTION or DEFENSE"),
                Arguments.of("below-first-row-missing", "belowFirstRow must be an object"),
                Arguments.of("below-kou-not-zero", "belowFirstRow.kou must be 8 zeros"),
                Arguments.of("below-kou-seven-values", "belowFirstRow.kou must be 8 zeros"),
                Arguments.of("otsu-per-zero", "belowFirstRow.otsuPer100000 must be a whole number from 1 to 100000"),
                Arguments.of("otsu-per-too-big", "belowFirstRow.otsuPer100000 must be a whole number from 1 to 100000"),
                Arguments.of("otsu-per-fraction", "belowFirstRow.otsuPer100000 must be a whole number from 1 to 100000"),
                Arguments.of("otsu-rounding-half-up", "belowFirstRow.otsuRounding must be FLOOR"),
                Arguments.of("rows-missing", "rows must be a list of at least 2 rows"),
                Arguments.of("rows-one", "rows must be a list of at least 2 rows"),
                Arguments.of("row-ten-values", "row 1 must hold exactly 11 numbers"),
                Arguments.of("row-twelve-values", "row 1 must hold exactly 11 numbers"),
                Arguments.of("row-negative", "row 1 must hold non-negative whole numbers only"),
                Arguments.of("row-fraction", "row 1 must hold non-negative whole numbers only"),
                Arguments.of("row-float-zero", "row 1 must hold non-negative whole numbers only"),
                Arguments.of("row-text", "row 1 must hold non-negative whole numbers only"),
                Arguments.of("row-lower-not-below-upper", "row 1: lower must be below upper"),
                Arguments.of("rows-gap", "row 2: lower must equal the upper of the row before"),
                Arguments.of("rows-overlap", "row 2: lower must equal the upper of the row before"),
                Arguments.of("last-row-other", "the last row must be [740000, 740001]"),
                Arguments.of("last-row-missing", "the last row must be [740000, 740001]"),
                Arguments.of("column-otsu-decreasing", "row 2: column 乙 must not be below the row before"),
                Arguments.of("column-kou0-decreasing", "row 2: column 甲0 must not be below the row before"),
                Arguments.of("kou-growing-in-row", "row 1: 甲 values must not grow from 甲0 to 甲7"),
                Arguments.of("not-json", "not valid JSON"),
                Arguments.of("duplicate-key", "not valid JSON"),
                Arguments.of("not-an-object", "the file must hold one JSON object"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refused")
    void eachRuleIsRefusedNamingTheFileAndTheRule(String fixture, String rule) {
        String name = "refused/" + fixture + ".json";
        String json = resource(DIR + "/" + name);
        assertThatThrownBy(() -> WithholdingTables.parse(name, json))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Withholding table " + name + ": ")
                .hasMessageContaining(rule);
    }

    /** Every file of refused/ is one of the cases above, so none sits there untested. */
    @Test
    void everyRefusedFixtureIsListed() throws IOException, URISyntaxException {
        URL folder = getClass().getClassLoader().getResource(DIR + "/refused");
        assertThat(folder).isNotNull();
        Set<String> files;
        try (Stream<Path> list = Files.list(Path.of(folder.toURI()))) {
            files = list.map(p -> p.getFileName().toString().replace(".json", "")).collect(Collectors.toSet());
        }
        Set<String> listed = refused().map(a -> (String) a.get()[0]).collect(Collectors.toSet());
        assertThat(files).isEqualTo(listed);
    }

    @Test
    void theMinimalFixtureItselfIsValid() {
        WithholdingTable minimal = table("minimal-valid.json");
        assertThat(minimal.rows()).hasSize(3);
        assertThat(minimal.firstLower()).isEqualTo(105_000);
    }

    @Test
    void nullOrEmptyTextIsRefused() {
        assertThatThrownBy(() -> WithholdingTables.parse("x.json", null)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table x.json: the file must hold one JSON object");
        assertThatThrownBy(() -> WithholdingTables.parse("x.json", "")).isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table x.json: the file must hold one JSON object");
    }

    // ------------------------------------------------------------------ index (fromClasspath)

    @Test
    void anIndexLoadsItsFilesOldestYearFirst() {
        // the fixture index lists 2027 before 2026
        WithholdingTables tables = WithholdingTables.fromClasspath(DIR);
        assertThat(tables.all()).extracting(WithholdingTable::taxYear).containsExactly(2026, 2027);
        assertThat(tables.forYear(2026)).get().extracting(WithholdingTable::version).isEqualTo("fixture-2026");
        assertThat(tables.forYear(2027)).get().extracting(WithholdingTable::version).isEqualTo("fixture-2027");
        // never another year's table for a year without one (BR-TAX-14)
        assertThat(tables.forYear(2025)).isEmpty();
        assertThat(tables.forYear(2028)).isEmpty();
    }

    @Test
    void anIndexMustListAtLeastOneFileName() {
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-empty"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table " + DIR + "/index-empty/index.json: files must list at least 1 file"
                        + " name");
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-not-names"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index-not-names/index.json: files must list at least 1 file name");
    }

    @Test
    void twoFilesOfOneTaxYearAreRefusedNamingBoth() {
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-same-year"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index-same-year/index.json: two files hold the same taxYear")
                .hasMessageContaining("2026: first.json, second.json");
    }

    @Test
    void aListedFileThatIsMissingOrBrokenStopsTheLoad() {
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-missing-file"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table " + DIR + "/index-missing-file/absent.json: not found on the"
                        + " classpath");
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-bad-file"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table bad.json: format must be 1");
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/index-not-json"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index-not-json/index.json: not valid JSON");
        assertThatThrownBy(() -> WithholdingTables.fromClasspath(DIR + "/no-such-folder"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Withholding table " + DIR + "/no-such-folder/index.json: not found on the classpath");
    }

    // ------------------------------------------------------------------ of()

    @Test
    void ofSortsByYearAndRefusesTwoTablesOfOneYear() {
        WithholdingTables tables = WithholdingTables.of(List.of(T2027, T2026));
        assertThat(tables.all()).extracting(WithholdingTable::taxYear).containsExactly(2026, 2027);
        assertThatThrownBy(() -> tables.all().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> WithholdingTables.of(List.of(T2026, table("minimal-valid.json"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2026");
        assertThatThrownBy(() -> WithholdingTables.of(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(WithholdingTables.of(List.of()).forYear(2026)).isEmpty();
        assertThat(WithholdingTables.of(List.of()).all()).isEmpty();
    }
}
