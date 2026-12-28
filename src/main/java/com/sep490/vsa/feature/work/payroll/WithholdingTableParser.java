package com.sep490.vsa.feature.work.payroll;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads and checks the withholding table files (contract §5.1, §5.3) for {@link WithholdingTables}. Every refusal is
 * an IllegalStateException "Withholding table &lt;file&gt;: &lt;rule&gt;", the rule being one of the {@code RULE_*}
 * texts below (row rules start with "row N" or "row N:", rows counted from 1). Keys the format does not know are
 * ignored; a key written twice refuses the file (not valid JSON).
 */
final class WithholdingTableParser {

    /** The classpath folder of the real tables (its {@code index.json} lists the files). */
    static final String CLASSPATH_DIR = "work/tax";
    static final String INDEX = "index.json";

    static final long LAST_LOWER = 740_000L;
    static final long LAST_UPPER = 740_001L;
    static final int ROW_SIZE = 11;

    static final String RULE_NOT_JSON = "not valid JSON";
    static final String RULE_OBJECT = "the file must hold one JSON object";
    static final String RULE_FORMAT = "format must be 1";
    static final String RULE_TAX_YEAR = "taxYear must be a whole number from 1 to 9999";
    static final String RULE_FROM_DATE = "paymentsFrom must be an ISO date (yyyy-MM-dd)";
    static final String RULE_FROM_YEAR = "the year of paymentsFrom must be taxYear";
    static final String RULE_FROM_DAY = "paymentsFrom must be taxYear-01-01";
    static final String RULE_TO_DATE = "paymentsTo must be an ISO date (yyyy-MM-dd)";
    static final String RULE_TO_YEAR = "the year of paymentsTo must be taxYear";
    static final String RULE_TO_DAY = "paymentsTo must be taxYear-12-31";
    /** Prefixed by the key: "version must be a non-blank text". */
    static final String RULE_TEXT = " must be a non-blank text";
    static final String RULE_VERIFIED_ON = "verifiedOn must be an ISO date (yyyy-MM-dd)";
    static final String RULE_SURTAX_EMPTY = "surtax must be a non-empty list";
    static final String RULE_SURTAX_VALUE = "surtax values must be RECONSTRUCTION or DEFENSE";
    static final String RULE_BELOW = "belowFirstRow must be an object";
    static final String RULE_BELOW_KOU = "belowFirstRow.kou must be 8 zeros";
    static final String RULE_OTSU_PER = "belowFirstRow.otsuPer100000 must be a whole number from 1 to 100000";
    static final String RULE_OTSU_ROUNDING = "belowFirstRow.otsuRounding must be FLOOR";
    static final String RULE_ROWS_COUNT = "rows must be a list of at least 2 rows";
    static final String RULE_ROW_SIZE = "must hold exactly 11 numbers";
    static final String RULE_ROW_NUMBERS = "must hold non-negative whole numbers only";
    static final String RULE_ROW_BOUNDS = "lower must be below upper";
    static final String RULE_CONTIGUOUS = "lower must equal the upper of the row before";
    static final String RULE_LAST_ROW = "the last row must be [740000, 740001]";
    static final String RULE_COLUMN = "must not be below the row before";
    static final String RULE_KOU_ORDER = "甲 values must not grow from 甲0 to 甲7";
    static final String RULE_INDEX_FILES = "files must list at least 1 file name";
    static final String RULE_MISSING = "not found on the classpath";
    static final String RULE_SAME_YEAR = "two files hold the same taxYear";

    private static final List<String> TEXT_KEYS =
            List.of("version", "titleJa", "labelVi", "sourceUrl", "sheetUrl", "legalBasis");
    private static final Set<String> SURTAX = Set.of("RECONSTRUCTION", "DEFENSE");
    /** Names of the 11 row columns, for messages. */
    private static final List<String> COLUMNS = List.of("lower", "upper", "甲0", "甲1", "甲2", "甲3", "甲4", "甲5",
            "甲6", "甲7", "乙");

    private static final ObjectMapper JSON =
            JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private WithholdingTableParser() {
    }

    /** The tables listed by {@code <directory>/index.json} on the classpath, each checked; two of one year refused. */
    static List<WithholdingTable> readIndex(String directory) {
        String indexName = directory + "/" + INDEX;
        JsonNode index = readJson(indexName, read(indexName));
        JsonNode files = index.get("files");
        if (files == null || !files.isArray() || files.isEmpty()) {
            throw fail(indexName, RULE_INDEX_FILES);
        }
        List<WithholdingTable> tables = new ArrayList<>();
        Map<Integer, String> fileOfYear = new HashMap<>();
        for (JsonNode file : files) {
            if (!file.isTextual() || file.asText().isBlank()) {
                throw fail(indexName, RULE_INDEX_FILES);
            }
            String name = file.asText();
            WithholdingTable table = parse(name, read(directory + "/" + name));
            String before = fileOfYear.putIfAbsent(table.taxYear(), name);
            if (before != null) {
                throw fail(indexName, RULE_SAME_YEAR + " (" + table.taxYear() + ": " + before + ", " + name + ")");
            }
            tables.add(table);
        }
        return tables;
    }

    /** One table parsed and checked against every rule of contract §5.3. */
    static WithholdingTable parse(String name, String json) {
        JsonNode root = readJson(name, json);
        Long format = whole(root.get("format"));
        if (format == null || format != 1) {
            throw fail(name, RULE_FORMAT);
        }
        Long taxYearValue = whole(root.get("taxYear"));
        if (taxYearValue == null || taxYearValue < 1 || taxYearValue > 9999) {
            throw fail(name, RULE_TAX_YEAR);
        }
        int taxYear = taxYearValue.intValue();
        LocalDate from = date(name, root.get("paymentsFrom"), RULE_FROM_DATE);
        if (from.getYear() != taxYear) {
            throw fail(name, RULE_FROM_YEAR);
        }
        if (!from.equals(LocalDate.of(taxYear, 1, 1))) {
            throw fail(name, RULE_FROM_DAY);
        }
        LocalDate to = date(name, root.get("paymentsTo"), RULE_TO_DATE);
        if (to.getYear() != taxYear) {
            throw fail(name, RULE_TO_YEAR);
        }
        if (!to.equals(LocalDate.of(taxYear, 12, 31))) {
            throw fail(name, RULE_TO_DAY);
        }
        Map<String, String> texts = new HashMap<>();
        for (String key : TEXT_KEYS) {
            JsonNode value = root.get(key);
            if (value == null || !value.isTextual() || value.asText().isBlank()) {
                throw fail(name, key + RULE_TEXT);
            }
            texts.put(key, value.asText());
        }
        JsonNode verifiedOn = root.get("verifiedOn");
        date(name, verifiedOn, RULE_VERIFIED_ON);
        List<String> surtax = surtax(name, root.get("surtax"));
        long otsuPer100000 = belowFirstRow(name, root.get("belowFirstRow"));
        List<WithholdingTable.Row> rows = rows(name, root.get("rows"));
        return new WithholdingTable(taxYear, texts.get("version"), texts.get("titleJa"), texts.get("labelVi"),
                surtax, from, to, texts.get("sourceUrl"), texts.get("sheetUrl"), texts.get("legalBasis"),
                verifiedOn.asText(), otsuPer100000, rows);
    }

    /** The tables sorted by year; null or two tables of one year → IllegalArgumentException. */
    static List<WithholdingTable> distinctYears(List<WithholdingTable> tables) {
        if (tables == null) {
            throw new IllegalArgumentException("tables");
        }
        List<WithholdingTable> sorted = new ArrayList<>(tables.size());
        for (WithholdingTable table : tables) {
            if (table == null) {
                throw new IllegalArgumentException("A table is null");
            }
            sorted.add(table);
        }
        sorted.sort(Comparator.comparingInt(WithholdingTable::taxYear));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).taxYear() == sorted.get(i - 1).taxYear()) {
                throw new IllegalArgumentException("Two withholding tables for " + sorted.get(i).taxYear());
            }
        }
        return sorted;
    }

    // ------------------------------------------------------------------ parts of a file

    private static List<String> surtax(String name, JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            throw fail(name, RULE_SURTAX_EMPTY);
        }
        List<String> values = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isTextual() || !SURTAX.contains(value.asText())) {
                throw fail(name, RULE_SURTAX_VALUE);
            }
            values.add(value.asText());
        }
        return List.copyOf(values);
    }

    /** Checks belowFirstRow and answers its otsuPer100000. */
    private static long belowFirstRow(String name, JsonNode node) {
        if (node == null || !node.isObject()) {
            throw fail(name, RULE_BELOW);
        }
        JsonNode kou = node.get("kou");
        if (kou == null || !kou.isArray() || kou.size() != WithholdingTable.MAX_COUNT + 1) {
            throw fail(name, RULE_BELOW_KOU);
        }
        for (JsonNode value : kou) {
            Long zero = whole(value);
            if (zero == null || zero != 0) {
                throw fail(name, RULE_BELOW_KOU);
            }
        }
        Long per = whole(node.get("otsuPer100000"));
        if (per == null || per < 1 || per > 100_000) {
            throw fail(name, RULE_OTSU_PER);
        }
        JsonNode rounding = node.get("otsuRounding");
        if (rounding == null || !rounding.isTextual() || !"FLOOR".equals(rounding.asText())) {
            throw fail(name, RULE_OTSU_ROUNDING);
        }
        return per;
    }

    private static List<WithholdingTable.Row> rows(String name, JsonNode node) {
        if (node == null || !node.isArray() || node.size() < 2) {
            throw fail(name, RULE_ROWS_COUNT);
        }
        List<WithholdingTable.Row> rows = new ArrayList<>(node.size());
        long[] before = null;
        for (int r = 0; r < node.size(); r++) {
            String row = "row " + (r + 1);
            JsonNode cells = node.get(r);
            if (!cells.isArray() || cells.size() != ROW_SIZE) {
                throw fail(name, row + " " + RULE_ROW_SIZE);
            }
            long[] v = new long[ROW_SIZE];
            for (int c = 0; c < ROW_SIZE; c++) {
                Long cell = whole(cells.get(c));
                if (cell == null || cell < 0) {
                    throw fail(name, row + " " + RULE_ROW_NUMBERS);
                }
                v[c] = cell;
            }
            if (v[0] >= v[1]) {
                throw fail(name, row + ": " + RULE_ROW_BOUNDS);
            }
            if (before != null && v[0] != before[1]) {
                throw fail(name, row + ": " + RULE_CONTIGUOUS);
            }
            for (int c = 2; c < ROW_SIZE && before != null; c++) {
                if (v[c] < before[c]) {
                    throw fail(name, row + ": column " + COLUMNS.get(c) + " " + RULE_COLUMN);
                }
            }
            for (int c = 3; c <= 9; c++) {
                if (v[c] > v[c - 1]) {
                    throw fail(name, row + ": " + RULE_KOU_ORDER);
                }
            }
            List<Long> kou = new ArrayList<>(WithholdingTable.MAX_COUNT + 1);
            for (int c = 2; c <= 9; c++) {
                kou.add(v[c]);
            }
            rows.add(new WithholdingTable.Row(v[0], v[1], List.copyOf(kou), v[10]));
            before = v;
        }
        WithholdingTable.Row last = rows.get(rows.size() - 1);
        if (last.lower() != LAST_LOWER || last.upper() != LAST_UPPER) {
            throw fail(name, RULE_LAST_ROW);
        }
        return List.copyOf(rows);
    }

    // ------------------------------------------------------------------ helpers

    private static JsonNode readJson(String name, String json) {
        JsonNode root;
        try {
            root = json == null ? null : JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw fail(name, RULE_NOT_JSON + " (" + e.getOriginalMessage() + ")");
        }
        if (root == null || !root.isObject()) {
            throw fail(name, RULE_OBJECT);
        }
        return root;
    }

    /** A JSON whole number that fits a long, else null (so 170.0, "170", true and 1e5 are refused). */
    private static Long whole(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        return node.longValue();
    }

    private static LocalDate date(String name, JsonNode node, String rule) {
        if (node == null || !node.isTextual()) {
            throw fail(name, rule);
        }
        try {
            return LocalDate.parse(node.asText());
        } catch (DateTimeParseException e) {
            throw fail(name, rule);
        }
    }

    private static String read(String resource) {
        ClassLoader loader = Objects.requireNonNullElse(WithholdingTableParser.class.getClassLoader(),
                ClassLoader.getSystemClassLoader());
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                throw fail(resource, RULE_MISSING);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Withholding table " + resource + ": cannot be read", e);
        }
    }

    private static IllegalStateException fail(String name, String rule) {
        return new IllegalStateException("Withholding table " + name + ": " + rule);
    }
}
