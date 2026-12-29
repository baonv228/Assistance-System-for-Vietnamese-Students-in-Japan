package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Material;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Options;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Result;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder;
import com.sep490.vsa.feature.moderation.collisions.CollisionReport;
import com.sep490.vsa.feature.moderation.collisions.CorpusSources.CorpusText;
import com.sep490.vsa.feature.moderation.collisions.FilterProbe;
import com.sep490.vsa.feature.moderation.collisions.FrozenInputs;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link KeywordCollisionReport} writes both files, in order, deterministically, and finds the known gap. The tests
 * that pin what it finds (a reading, a tier, a verdict) read the frozen inputs ({@link FrozenInputs}): a teammate's
 * commit to the documents or a new migration cannot change them. The one test on the live repository
 * ({@link #theLiveRepositoryReportKeepsItsInvariants}) checks only what holds for any corpus and any migration.
 */
class KeywordCollisionReportTest {

    /** An extra keyword holding a comma and quotes, so the CSV must quote it. */
    private static final String ODD_KEYWORD = "lô \"đề\", online";
    private static final Pattern DRIVE_PATH = Pattern.compile("[A-Za-z]:[\\\\/]");
    private static final Pattern TABLE_ROW = Pattern.compile("\\| \\d+ \\|.*");

    @TempDir
    Path temp;

    /** The report of the frozen inputs (frozen everyday list too), with the odd extra keyword. */
    private Result write(String folder, Path dictionary) throws IOException {
        return KeywordCollisionReport.write(FrozenInputs.options(temp.resolve(folder + "-migrations"), dictionary,
                extraKeywords(), temp.resolve(folder)), FrozenInputs.probe());
    }

    private Path extraKeywords() throws IOException {
        Path extra = temp.resolve("extra-keywords.txt");
        Files.writeString(extra, "# thêm để thử CSV\n" + ODD_KEYWORD + "\n", StandardCharsets.UTF_8);
        return extra;
    }

    @Test
    void writesBothFilesDeterministicallyWithoutADictionary() throws IOException {
        Result first = write("a", null);
        Result second = write("b", null);
        byte[] markdown = Files.readAllBytes(first.markdown());
        byte[] csv = Files.readAllBytes(first.csv());
        assertThat(Files.readAllBytes(second.markdown())).isEqualTo(markdown);
        assertThat(Files.readAllBytes(second.csv())).isEqualTo(csv);

        String md = new String(markdown, StandardCharsets.UTF_8);
        assertSectionsInOrder(md);
        assertThat(md).contains("không có từ điển — chỉ dùng văn bản trong repo, sẽ sót nhiều từ ghép");
        assertThat(md).contains("`extra-keywords.txt`: 1");
        assertNoPaths(md);
        assertNoPaths(new String(csv, StandardCharsets.UTF_8));

        // The known gap of the current list: "co bac" typed alone is refused ("có bác" is exempt only inside "có
        // bác nào / sĩ / ai"), and adding "có bác" would let "cờ bạc" typed without accents through
        String unaccented = section(md, 2);
        assertThat(rowOf(unaccented, "| co bac |")).contains("có bác").contains("cờ bạc").contains("mở kẽ hở");
        assertThat(rowOf(section(md, 3), "| co bac |")).contains("có bác").contains("\"co bac\"");
        // Gaps the current list already has are reported too: "lo de" alone passes thanks to "lo để"
        assertThat(section(md, 3)).contains("Kẽ hở đã có").contains("| lô đề | \"lo de\" | \"lo để\" |");
        assertThat(first.summary()).contains("phân tích").contains(CollisionReport.SECTIONS.get(0));

        List<List<String>> rows = csvRows(csv);
        List<String> coBac = rows.stream().filter(r -> r.get(0).equals("cờ bạc") && r.get(1).equals("có bác"))
                .findFirst().orElseThrow();
        assertThat(coBac.subList(2, 12)).containsExactly("ACCENT", "0", "2", coBac.get(5), "", "cờ bạc", "", "true",
                "false", "GAP");
        // Evidence C: no dictionary, and the frozen corpus never has "có bác" side by side
        assertThat(coBac.get(12)).isEqualTo("C");
        assertThat(coBac.get(17)).contains("cặp: có bác=0").contains("lọt qua nếu thêm: co bac");
        // Without a dictionary nothing crosses a keyword written out word for word: all such phrases are dropped
        assertThat(rows).noneMatch(row -> row.get(1).equals("bạn gái gọi"));
        assertInvariants(md, rows, first.summary());
        assertNoNoise(rows);
        assertThat(droppedVerbatim(md)).isPositive();
        // The odd keyword comes back exactly through the quoting
        assertThat(rows).anyMatch(row -> row.get(0).equals(ODD_KEYWORD));
        assertThat(new String(csv, StandardCharsets.UTF_8)).contains("\"lô \"\"đề\"\", online\"");
    }

    @Test
    void namesTheDictionaryAndFindsItsCompounds() throws IOException {
        Result result = write("dict", KeywordCollisionOracleTest.ORACLE_WORDS);
        String md = Files.readString(result.markdown(), StandardCharsets.UTF_8);
        assertSectionsInOrder(md);
        assertThat(md).contains("- Từ điển: `oracle-words.txt`, ").doesNotContain("không có từ điển");
        assertNoPaths(md);
        // A compound exempted today: "co bac si" by "có bác sĩ"
        assertThat(section(md, 4)).contains("\"có bác sĩ\"");
        // Section 5 has a table per keyword, skipped ones say why
        assertThat(section(md, 5)).contains("### cờ bạc (`V6__general_prostitution_gambling_keywords.sql`)")
                .contains("### パパ活 (`V5__prostitution_gambling_keywords.sql`)\n\nBỏ qua: Không viết bằng chữ Latin");
        assertThat(result.summary()).contains("oracle-words.txt");

        List<List<String>> rows = csvRows(Files.readAllBytes(result.csv()));
        assertInvariants(md, rows, result.summary());
        assertNoNoise(rows);
        assertThat(droppedVerbatim(md)).isPositive();
        assertThat(assertSortedByTierThenScore(md)).contains("A", "B", "C");
        // Kept: a dictionary word crosses the keyword ("bạn gái" / "gái gọi", "đề tài" / "số đề")
        assertThat(rows).anyMatch(row -> row.get(0).equals("gái gọi") && row.get(1).equals("bạn gái gọi"));
        // "số đề xuất" is refused today although harmless, but it holds "số đề" word for word: adding it would let
        // "số đề xuất, liên hệ ngay" through, so a person decides (section 1b) and no line is offered to paste. The
        // same letters read "so đề xuất" pass: in a text typed with accents the filter reads one bare word as written
        // ("so"), so no refused reading is named on this row
        List<String> soDeXuat = rows.stream().filter(r -> r.get(0).equals("số đề") && r.get(1).equals("số đề xuất"))
                .findFirst().orElseThrow();
        assertThat(soDeXuat.subList(2, 17)).containsExactly("COMPOUND", "0", "2", soDeXuat.get(5), "số đề", "",
                "số để", "true", "false", "READER", "A", "số đề", "", "số đề xuất, liên hệ ngay", "");
        assertThat(rowOf(section(md, 1), "| số đề | số đề xuất |")).contains("| chứa nguyên văn \"số đề\" | "
                + "\"số đề xuất, liên hệ ngay\" | chặn (số đề) | **qua** | có dấu: số đề | ");
        assertThat(section(md, 0)).doesNotContain("| số đề xuất |");
        // "lo đề xuất" and "ăn no hũ" write a keyword with one accent left out ("lo" for "lô", "no" for "nổ"): the
        // filter reads that one bare word as written, and their texts without accents pass thanks to "lo để" and
        // "nó hư", so nothing refuses them and there is nothing to decide
        for (String[] pair : new String[][]{{"lô đề", "lo đề xuất"}, {"nổ hũ", "ăn no hũ"}}) {
            List<String> row = rows.stream().filter(r -> r.get(0).equals(pair[0]) && r.get(1).equals(pair[1]))
                    .findFirst().orElseThrow();
            assertThat(row.subList(6, 8)).as(pair[1]).containsExactly("", "");
            assertThat(row.get(11)).as(pair[1]).isEmpty();
            assertThat(section(md, 1)).doesNotContain("| " + pair[1] + " |");
        }
        // Two bare words in a row still count as accents left out: "điểm danh lo đề" is "đánh lô đề" hidden
        assertThat(rows).anyMatch(row -> row.get(0).equals("đánh lô đề") && row.get(16).contains("điểm danh lo đề"));
        // Every other row offered to add shows its price: "cả cuộc họp" lets "cá cược họp" typed without accents in
        List<String> caCuocHop = rows.stream()
                .filter(r -> r.get(0).equals("cá cược") && r.get(1).equals("cả cuộc họp")).findFirst().orElseThrow();
        assertThat(caCuocHop.get(11)).isEqualTo("TRADE_OFF");
        assertThat(caCuocHop.subList(18, 20)).containsExactly("ca cuoc hop uy tin, lien he ngay", "cá cược họp");
        List<String> keywords = KeywordCollisionReport.keywords(
                FrozenInputs.options(temp.resolve("keywords"), null, null, temp)).stream()
                .map(SourcedKeyword::keyword).toList();
        assertThat(FrozenInputs.probe().find("Số đề xuất hiện hôm nay", keywords, FrozenInputs.everydayPhrases()))
                .contains("số đề");
        assertCostsAreReal(rows);
    }

    /**
     * No row is free: every TRADE_OFF row of the frozen report shows its price, an advertisement typed without
     * accents that the real filter refuses today and lets through once the phrase is on the everyday list.
     */
    private void assertCostsAreReal(List<List<String>> rows) throws IOException {
        List<String> keywords = KeywordCollisionReport.keywords(FrozenInputs.options(temp.resolve("cost-keywords"),
                null, extraKeywords(), temp)).stream().map(SourcedKeyword::keyword).toList();
        FilterProbe probe = FrozenInputs.probe();
        List<List<String>> tradeOffs = rows.stream().filter(row -> row.get(11).equals("TRADE_OFF")).toList();
        assertThat(tradeOffs).isNotEmpty();
        for (List<String> row : tradeOffs) {
            String cost = row.get(18);
            assertThat(cost).as(row.get(1)).isNotEmpty();
            List<String> added = new ArrayList<>(probe.everydayPhrases());
            added.add(row.get(1));
            assertThat(probe.find(cost, keywords, probe.everydayPhrases())).as(cost).isPresent();
            assertThat(probe.find(cost, keywords, added)).as(cost + " once \"" + row.get(1) + "\" is added")
                    .isEmpty();
        }
    }

    /**
     * The report of the live repository (its migrations, its documents, pages and sample data) with the fixture
     * dictionary and the live everyday list: only what holds for any corpus, any future migration and any list.
     * Teammates change these files every day.
     */
    @Test
    void theLiveRepositoryReportKeepsItsInvariants() throws IOException {
        requireReadableMigrations(Path.of(KeywordCollisionReport.MIGRATIONS));
        Path out = temp.resolve("live");
        Result result = KeywordCollisionReport.write(new Options(Path.of(""), KeywordCollisionOracleTest.ORACLE_WORDS,
                extraKeywords(), out));
        assertThat(result.markdown()).isEqualTo(out.resolve("report.md")).isRegularFile();
        assertThat(result.csv()).isEqualTo(out.resolve("report.csv")).isRegularFile();
        String md = Files.readString(result.markdown(), StandardCharsets.UTF_8);
        byte[] csv = Files.readAllBytes(result.csv());
        assertSectionsInOrder(md);
        assertNoPaths(md);
        assertNoPaths(new String(csv, StandardCharsets.UTF_8));
        assertInvariants(md, csvRows(csv), result.summary());
        // Whatever versions two migrations of the folder share today (none is fine) are named first in both
        assertConflictsNamed(md, result.summary(),
                BannedKeywordSource.versionConflicts(Path.of(KeywordCollisionReport.MIGRATIONS)));
    }

    /**
     * Skips the calling test, with the reader's own message, when a migration of {@code folder} writes
     * banned_keywords in a form the reader cannot read: a teammate's legitimate new migration must not turn the build
     * red. Running the report on such a folder still fails ({@link #anUnreadableMigrationFailsTheReport}); any other
     * failure here still fails the test.
     */
    private static void requireReadableMigrations(Path folder) throws IOException {
        try {
            BannedKeywordSource.fromMigrations(folder);
        } catch (IllegalStateException e) {
            // Exactly SqlStrings' refusal (as BannedKeywordSourceTest.readOrSkip): a NumberFormatException still fails
            if (e.getCause() != null && e.getCause().getClass() == IllegalArgumentException.class) {
                Assumptions.abort(e.getMessage());
            }
            throw e;
        }
    }

    /**
     * A migration the reader cannot read fails the report loudly, naming the file; the live test is skipped for it,
     * with the reader's message, instead of failing.
     */
    @Test
    void anUnreadableMigrationFailsTheReport() throws IOException {
        Path migrations = FrozenInputs.migrations(temp.resolve("unreadable"));
        Files.writeString(migrations.resolve("V99__load_keywords.sql"),
                "LOAD DATA INFILE 'keywords.csv' INTO TABLE banned_keywords (keyword);\n", StandardCharsets.UTF_8);
        Options options = Options.fixed(migrations, List.of(new CorpusText("a.txt", "Có bác sĩ ở phòng khám.")),
                null, null, temp.resolve("unreadable-out"));
        assertThatThrownBy(() -> KeywordCollisionReport.write(options, FrozenInputs.probe()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("V99__load_keywords.sql");
        assertThatThrownBy(() -> requireReadableMigrations(migrations))
                .isInstanceOf(TestAbortedException.class).hasMessageContaining("V99__load_keywords.sql");
        // Any other failure still fails
        assertThatThrownBy(() -> requireReadableMigrations(temp.resolve("no-such-folder")))
                .isNotInstanceOf(TestAbortedException.class);
    }

    /** Versions two migrations share are named at the top of the report and of the summary; none, no warning. */
    private static void assertConflictsNamed(String md, String summary, List<String> conflicts) {
        for (String line : conflicts) {
            assertThat(md).contains("> - " + line + "\n");
            assertThat(summary).contains("CẢNH BÁO migration: " + line + "\n");
        }
        if (conflicts.isEmpty()) {
            assertThat(md).doesNotContain("CẢNH BÁO: thư mục migration");
            assertThat(summary).doesNotContain("CẢNH BÁO migration");
        } else {
            assertThat(md.indexOf("> **CẢNH BÁO: thư mục migration có phiên bản trùng.**"))
                    .isPositive().isLessThan(md.indexOf("\n## Đã phân tích những gì"));
            assertThat(summary).startsWith("CẢNH BÁO migration: ");
        }
    }

    /** Fixed inputs are read as given: no keyword, text or version clash of the repository comes in. */
    @Test
    void fixedInputsReadOnlyWhatTheyAreGiven() throws IOException {
        Path migrations = Files.createDirectories(temp.resolve("m"));
        Files.writeString(migrations.resolve("V1__a.sql"),
                "INSERT INTO banned_keywords (keyword, created_by) VALUES ('cờ bạc', 1);", StandardCharsets.UTF_8);
        Files.writeString(migrations.resolve("V1__b.sql"), "SELECT 1;", StandardCharsets.UTF_8);
        String text = "Có bác sĩ ở phòng khám gần trường.\nChơi cờ bạc ở đâu?\n";
        Options options = Options.fixed(migrations, List.of(new CorpusText("a.txt", text)), null, null, temp);
        Material material = KeywordCollisionReport.material(options, FrozenInputs.probe());
        assertThat(material.keywordTexts()).containsExactly("cờ bạc");
        assertThat(material.inputs().corpusFiles()).isEqualTo(1);
        assertThat(material.inputs().corpusCharacters()).isEqualTo(text.length());
        assertThat(material.inputs().corpusLinesLeftOut()).isEqualTo(1);
        assertThat(material.inputs().versionConflicts()).hasSize(1).allMatch(line -> line.startsWith("V1: "));
        assertThat(options.repoRoot()).isNull();
        assertThatThrownBy(() -> new Options(null, null, null, temp, migrations, null))
                .isInstanceOf(NullPointerException.class);
    }

    /**
     * Two migrations of one version (Flyway refuses to run them) are named at the top of the report and of the
     * console summary; a folder without such a clash shows no warning.
     */
    @Test
    void warnsFirstAboutMigrationsSharingAVersion() throws IOException {
        String conflict = "V28: V28__a.sql, V28__b.sql — Flyway sẽ từ chối chạy";
        CollisionReport warned = new CollisionReport(inputs(List.of(conflict)), List.of(), FrozenInputs.probe());
        String md = warned.markdown();
        assertThat(md.indexOf("> **CẢNH BÁO: thư mục migration có phiên bản trùng.**"))
                .isPositive().isLessThan(md.indexOf("\n## Đã phân tích những gì"));
        assertThat(md).contains("> - " + conflict + "\n");
        assertThat(warned.summary()).startsWith("CẢNH BÁO migration: " + conflict + "\n");

        CollisionReport quiet = new CollisionReport(inputs(List.of()), List.of(), FrozenInputs.probe());
        assertConflictsNamed(quiet.markdown(), quiet.summary(), List.of());

        // From a folder to the files: a second V6 next to the frozen migrations
        Path migrations = FrozenInputs.migrations(temp.resolve("clash"));
        Files.writeString(migrations.resolve("V6__second.sql"), "SELECT 1;", StandardCharsets.UTF_8);
        List<String> conflicts = BannedKeywordSource.versionConflicts(migrations);
        assertThat(conflicts).hasSize(1);
        Result result = KeywordCollisionReport.write(Options.fixed(migrations,
                List.of(new CorpusText("a.txt", "Có bác sĩ ở phòng khám gần trường.")), null, null, temp.resolve("o")),
                FrozenInputs.probe());
        assertConflictsNamed(Files.readString(result.markdown(), StandardCharsets.UTF_8), result.summary(), conflicts);
    }

    private static CollisionReport.Inputs inputs(List<String> conflicts) {
        return new CollisionReport.Inputs(List.of(), null, null, 0, 0, 0, 0, CollisionFinder.Settings.defaults(),
                conflicts);
    }

    @Test
    void aMissingDictionaryFailsClearly() {
        Options options = new Options(Path.of(""), temp.resolve("missing.txt"), null, temp.resolve("out"));
        assertThatThrownBy(() -> KeywordCollisionReport.write(options))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("collisions.dict").hasMessageContaining("missing.txt");
        assertThat(temp.resolve("out")).doesNotExist();
    }

    @Test
    void quotesCsvFieldsAsRfc4180Says() {
        assertThat(CollisionReport.csvField("có bác")).isEqualTo("có bác");
        assertThat(CollisionReport.csvField("a, b")).isEqualTo("\"a, b\"");
        assertThat(CollisionReport.csvField("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CollisionReport.csvField("two\nlines")).isEqualTo("\"two\nlines\"");
        assertThat(CollisionReport.javaString("a \"b\" \\ c")).isEqualTo("\"a \\\"b\\\" \\\\ c\"");
    }

    // ---------------------------------------------------------------- what holds for any input

    /**
     * What every report keeps, whatever its keywords and corpus: the CSV's shape, the counts of the header, the
     * sections and the console summary agree, sections 1, 1b and 2 are ordered, and the verdicts sit where they
     * belong.
     */
    private static void assertInvariants(String md, List<List<String>> rows, String summary) {
        assertThat(rows.get(0)).isEqualTo(CollisionReport.CSV_COLUMNS);
        assertThat(rows).allMatch(row -> row.size() == CollisionReport.CSV_COLUMNS.size());
        assertThat(rows.subList(1, rows.size())).allMatch(row -> List.of("A", "B", "C").contains(row.get(12)));
        assertCountsAgree(md, summary);
        assertSortedByTierThenScore(md);
        assertVerdicts(md, rows);
    }

    /**
     * The count of each section in its heading equals the console summary's and the rows of its table; the
     * header's count of the candidates dropped for holding a keyword word for word equals section 5's and the
     * summary's.
     */
    private static void assertCountsAgree(String md, String summary) {
        for (int index = 0; index < 5; index++) {
            String title = CollisionReport.SECTIONS.get(index);
            int heading = number(md, "\n## " + Pattern.quote(title) + " \\((\\d+)(?: văn bản)?\\)\n");
            assertThat(number(summary, "(?m)^  " + Pattern.quote(title) + ": (\\d+)")).as(title).isEqualTo(heading);
            if (index == 3) {
                String gaps = section(md, 3);
                int split = gaps.indexOf("\n### Cụm sẽ mở kẽ hở mới nếu thêm (");
                int open = number(gaps, "\n### Kẽ hở đã có trong danh sách hiện tại \\((\\d+)\\)\n");
                assertThat(number(summary, "kẽ hở đã có hôm nay: (\\d+)")).isEqualTo(open);
                assertThat(tableRows(gaps.substring(0, split))).hasSize(open);
                assertThat(number(gaps, "\n### Cụm sẽ mở kẽ hở mới nếu thêm \\((\\d+) văn bản\\)\n"))
                        .isEqualTo(heading);
                assertThat(tableRows(gaps.substring(split))).hasSize(heading);
            } else {
                assertThat(tableRows(section(md, index))).as(title).hasSize(heading);
            }
        }
        int tradeOffs = (int) tableRows(section(md, 0)).stream()
                .filter(line -> cell(line, column(md, 0, "Thêm vào EVERYDAY_PHRASES"))
                        .startsWith(CollisionReport.TRADE_OFF_LABEL + ": `")).count();
        assertThat(number(summary, "\\(" + Pattern.quote(CollisionReport.TRADE_OFF_LABEL) + ": (\\d+)\\)"))
                .isEqualTo(tradeOffs);

        int dropped = droppedVerbatim(md);
        int perKeyword = 0;
        Matcher each = Pattern.compile("\nBỏ (\\d+) ứng viên chứa nguyên văn từ khóa cấm").matcher(section(md, 5));
        while (each.find()) {
            perKeyword += Integer.parseInt(each.group(1));
        }
        assertThat(dropped).isEqualTo(perKeyword);
        assertThat(summary).contains("Bỏ vì chứa nguyên văn từ khóa cấm: " + dropped + " ứng viên");
    }

    /** The header's count of the candidates dropped for holding a banned keyword with no dictionary word across. */
    private static int droppedVerbatim(String md) {
        Matcher total = Pattern.compile("\n- Bỏ \\*\\*([0-9.]+)\\*\\* ứng viên lẽ ra được giữ vì chứa nguyên văn một "
                + "từ khóa cấm mà không có từ ghép nào của từ điển cắt ngang").matcher(md);
        assertThat(total.find()).as("the header line").isTrue();
        return Integer.parseInt(total.group(1).replace(".", ""));
    }

    /** A banned keyword in other company with no dictionary word across it is never a candidate (frozen inputs). */
    private static void assertNoNoise(List<List<String>> rows) {
        assertThat(rows).noneMatch(row -> List.of("nhắn đi khách", "nhân đi khách", "nhà cái hàng dấu",
                "nhà cái bóng đã", "chối lô đề").contains(row.get(1)));
    }

    /** Sections 1, 1b and 2 go by evidence tier, then by score; returns the tiers met, in order. */
    private static List<String> assertSortedByTierThenScore(String md) {
        List<String> tiers = new ArrayList<>();
        for (int index : new int[]{0, 1, 2}) {
            String previousTier = "";
            double previousScore = Double.MAX_VALUE;
            if (section(md, index).contains("\n\nKhông có.\n")) {
                continue;
            }
            int scoreAt = column(md, index, "Điểm");
            int tierAt = column(md, index, "Bằng chứng");
            assertThat(scoreAt).as(CollisionReport.SECTIONS.get(index)).isPositive();
            assertThat(tierAt).isEqualTo(scoreAt + 1);
            for (String line : tableRows(section(md, index))) {
                String tier = cell(line, tierAt);
                double score = Double.parseDouble(cell(line, scoreAt));
                assertThat(tier).as(line).isGreaterThanOrEqualTo(previousTier);
                if (tier.equals(previousTier)) {
                    assertThat(score).as(line).isLessThanOrEqualTo(previousScore);
                } else {
                    tiers.add(tier);
                }
                previousTier = tier;
                previousScore = score;
            }
        }
        return tiers;
    }

    /**
     * A row a person must judge (verdict READER) is only in section 1b, never with a line to paste; no other row
     * holds a keyword or carries a test sentence. No row is offered as free: every line to paste in sections 1 and 2
     * says "thêm được, có đánh đổi" and shows its price, the text without accents and an advertisement's words
     * ({@link CollisionFinder#COST_TAIL}) read as a keyword, or says that it found none.
     */
    private static void assertVerdicts(String md, List<List<String>> rows) {
        List<List<String>> data = rows.subList(1, rows.size());
        assertThat(data).allMatch(row -> List.of("", "TRADE_OFF", "READER", "GAP", "NOT_ENOUGH")
                .contains(row.get(11)));
        assertThat(data).filteredOn(row -> row.get(11).equals("READER"))
                .allMatch(row -> !row.get(13).isEmpty() && !row.get(15).isEmpty());
        assertThat(data).filteredOn(row -> !row.get(11).equals("READER"))
                .allMatch(row -> row.get(13).isEmpty() && row.get(15).isEmpty());
        long readers = data.stream().filter(row -> row.get(11).equals("READER")).count();
        assertThat(section(md, 1)).startsWith("\n## " + CollisionReport.SECTIONS.get(1) + " (" + readers + ")\n");
        assertThat(section(md, 1)).doesNotContain("`\"");
        for (List<String> row : data) {
            String cells = "| " + row.get(0) + " | " + row.get(1) + " |";
            if (row.get(11).equals("READER")) {
                assertThat(rowOf(section(md, 1), cells)).contains("\"" + row.get(15) + "\"");
                assertThat(section(md, 0)).doesNotContain(cells);
            }
            if (!row.get(11).equals("TRADE_OFF")) {
                assertThat(row.subList(18, 20)).as(cells).containsOnly("");
            } else if (!row.get(18).isEmpty()) {
                assertThat(row.get(18)).isEqualTo(VietnameseText.fold(row.get(1)) + CollisionFinder.COST_TAIL);
                assertThat(VietnameseText.fold(row.get(19))).isEqualTo(VietnameseText.fold(row.get(1)));
                if (!row.get(6).isEmpty()) {
                    assertThat(rowOf(section(md, 0), cells)).as(cells).contains("| Cái giá: \"" + row.get(18)
                            + "\" sẽ qua (đọc thành \"" + row.get(19) + "\") |");
                }
            }
        }
        for (int index : new int[]{0, 2}) {
            int paste = column(md, index, "Thêm vào EVERYDAY_PHRASES");
            int cost = column(md, index, "Cái giá");
            int text = column(md, index, index == 0 ? "Cụm từ" : "Gõ không dấu");
            for (String line : tableRows(section(md, index))) {
                String pasted = cell(line, paste);
                assertThat(pasted).as(line).doesNotStartWith("`");
                if (pasted.startsWith(CollisionReport.TRADE_OFF_LABEL + ": ")) {
                    assertThat(cell(line, cost)).as(line).satisfiesAnyOf(
                            c -> assertThat(c).startsWith("Cái giá: \"" + VietnameseText.fold(cell(line, text))
                                    + CollisionFinder.COST_TAIL + "\" sẽ qua (đọc thành \""),
                            c -> assertThat(c).startsWith(CollisionReport.COST_UNEXPLAINED));
                } else {
                    assertThat(cell(line, cost)).as(line).isEqualTo("—");
                }
            }
        }
    }

    private static void assertSectionsInOrder(String md) {
        int at = -1;
        for (String title : CollisionReport.SECTIONS) {
            int next = md.indexOf("\n## " + title);
            assertThat(next).as(title).isGreaterThan(at);
            at = next;
        }
    }

    private void assertNoPaths(String text) {
        assertThat(text).doesNotContain(temp.toAbsolutePath().toString())
                .doesNotContain(Path.of("").toAbsolutePath().toString());
        assertThat(DRIVE_PATH.matcher(text).find()).as("a drive path").isFalse();
    }

    /** The text of section {@code index} (0-based) of {@link CollisionReport#SECTIONS}. */
    private static String section(String md, int index) {
        int from = md.indexOf("\n## " + CollisionReport.SECTIONS.get(index));
        int to = index + 1 < CollisionReport.SECTIONS.size()
                ? md.indexOf("\n## " + CollisionReport.SECTIONS.get(index + 1)) : md.length();
        return md.substring(from, to);
    }

    private static String rowOf(String section, String cell) {
        return section.lines().filter(line -> line.contains(cell)).findFirst().orElseThrow();
    }

    /** The numbered rows of the tables in {@code text}. */
    private static List<String> tableRows(String text) {
        return text.lines().filter(line -> TABLE_ROW.matcher(line).matches()).toList();
    }

    /** Where the column {@code name} is in the table of section {@code index}, as an index of {@link #cell}. */
    private static int column(String md, int index, String name) {
        List<String> header = section(md, index).lines().filter(line -> line.startsWith("| # |")).findFirst()
                .map(line -> List.of(line.substring(2, line.length() - 2).split(" \\| "))).orElse(List.of());
        int at = header.indexOf(name);
        assertThat(at).as(name + " in " + CollisionReport.SECTIONS.get(index)).isPositive();
        return at + 1;
    }

    /** Cell {@code at} of a table row (1 = the row number), its escaped pipes kept. */
    private static String cell(String line, int at) {
        return line.split("(?<!\\\\)\\|")[at].trim();
    }

    private static int number(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        assertThat(m.find()).as(regex).isTrue();
        return Integer.parseInt(m.group(1));
    }

    /** RFC 4180 rows, after checking the byte order mark and CRLF line ends. */
    private static List<List<String>> csvRows(byte[] bytes) {
        assertThat(bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(text).endsWith("\r\n");
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' && text.charAt(i + 1) == '\n') {
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
                i++;
            } else {
                field.append(c);
            }
        }
        return rows;
    }
}
