package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BannedKeywordSourceTest {

    private static final Path REAL_MIGRATIONS = Path.of("src/main/resources/db/migration");

    @TempDir
    Path dir;

    private void write(String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static SourcedKeyword kw(String keyword, String source) {
        return new SourcedKeyword(keyword, source);
    }

    // ---------------------------------------------------------------- fake migration folders

    @Test
    void appliesMigrationsInVersionOrder() throws IOException {
        write("V1__init.sql", """
                CREATE TABLE banned_keywords (id BIGINT AUTO_INCREMENT PRIMARY KEY, keyword VARCHAR(100) NOT NULL UNIQUE);
                INSERT INTO banned_keywords (keyword) VALUES ('vay nóng'), ('cá độ');
                """);
        write("V2_5__more.sql", "INSERT IGNORE INTO banned_keywords (keyword) VALUES ('hai phẩy năm'), ('vay nóng');");
        write("V5__other_tables.sql", """
                INSERT INTO banned_keywords_archive (keyword) VALUES ('archive');
                INSERT INTO catalog_items (name) VALUES ('Khác');
                -- INSERT INTO banned_keywords (keyword) VALUES ('commented out');
                """);
        write("sub/V7__nested.sql", "INSERT INTO banned_keywords (keyword) VALUES ('nested');");
        write("V9__nine.sql", "INSERT INTO banned_keywords (keyword) VALUES ('chín');");
        write("V10__ten.sql", """
                DELETE FROM banned_keywords WHERE keyword = 'cá độ';
                INSERT INTO banned_keywords (keyword) VALUES ('mười');
                """);
        write("V11__nothing.sql", "ALTER TABLE banned_keywords MODIFY keyword VARCHAR(120) NOT NULL;");
        write("V26__twenty_six.sql", "INSERT INTO banned_keywords (keyword) VALUES ('cá độ');");
        write("V26_1__point_one.sql", """
                DELETE FROM banned_keywords WHERE keyword IN ('chín', 'never there');
                INSERT INTO banned_keywords (keyword) VALUES ('hai sáu chấm một');
                """);
        write("V28__b_second.sql", "INSERT INTO banned_keywords (keyword) VALUES ('hai tám b');");
        write("V28__a_first.sql", "INSERT INTO banned_keywords (keyword) VALUES ('hai tám a');");
        write("V100__hundred.sql", """
                INSERT INTO banned_keywords (keyword) VALUES ('  có khoảng trắng  '), ('VAY NÓNG'), ('vay nong'),
                 ('Mười'), ('');
                """);
        // other .sql files that leave the table alone are ignored (one naming it is refused, see below)
        write("R__repeatable.sql", "INSERT INTO places (name_vi) VALUES ('repeatable'); -- not banned_keywords");
        write("V3_notes.sql", "INSERT INTO catalog_items (name) VALUES ('one underscore');");
        write("readme.txt", "INSERT INTO banned_keywords (keyword) VALUES ('readme');");
        write("V4__old.sql.bak", "INSERT INTO banned_keywords (keyword) VALUES ('backup');");

        assertThat(BannedKeywordSource.fromMigrations(dir)).containsExactly(
                kw("vay nóng", "V1__init.sql"),
                kw("hai phẩy năm", "V2_5__more.sql"),
                kw("nested", "V7__nested.sql"),
                kw("mười", "V10__ten.sql"),
                kw("cá độ", "V26__twenty_six.sql"),
                kw("hai sáu chấm một", "V26_1__point_one.sql"),
                kw("hai tám a", "V28__a_first.sql"),
                kw("hai tám b", "V28__b_second.sql"),
                kw("có khoảng trắng", "V100__hundred.sql"),
                kw("vay nong", "V100__hundred.sql"));
    }

    @Test
    void truncateAndDeleteWithoutWhereDropEverythingBefore() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a'), ('b');");
        write("V2__b.sql", "TRUNCATE banned_keywords; INSERT INTO banned_keywords (keyword) VALUES ('c');");
        write("V3__c.sql", "INSERT INTO banned_keywords (keyword) VALUES ('d'); DELETE FROM banned_keywords;"
                + " INSERT INTO banned_keywords (keyword) VALUES ('e'), ('d');");
        assertThat(BannedKeywordSource.fromMigrations(dir))
                .containsExactly(kw("e", "V3__c.sql"), kw("d", "V3__c.sql"));
    }

    @Test
    void namesTheMigrationItCannotRead() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a');");
        write("V2__rename.sql", "-- fix a typo\nUPDATE banned_keywords SET keyword = 'b' WHERE keyword = 'a';");
        assertThatThrownBy(() -> BannedKeywordSource.fromMigrations(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("V2__rename.sql").hasMessageContaining("line 2");
    }

    @Test
    void namesTheMigrationThatEndsInsideAStringOrHidesAKeywordInARoutine() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a');");
        write("V2__open.sql", "INSERT INTO banned_keywords (keyword) VALUES\n ('b'),\n ('c);\n");
        assertThatThrownBy(() -> BannedKeywordSource.fromMigrations(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("V2__open.sql").hasMessageContaining("line 3");
        Files.delete(dir.resolve("V2__open.sql"));
        write("V3__routine.sql", "DELIMITER //\nCREATE PROCEDURE add_kw() BEGIN\n"
                + "  INSERT INTO banned_keywords (keyword) VALUES ('kèo mới');\nEND //\nDELIMITER ;\nCALL add_kw();\n");
        assertThatThrownBy(() -> BannedKeywordSource.fromMigrations(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("V3__routine.sql").hasMessageContaining("line 2");
    }

    // ---------------------------------------------------------------- versions held by two files

    @Test
    void reportsNoConflictWhenEveryVersionHasOneFile() throws IOException {
        write("V1__a.sql", "SELECT 1;");
        write("V2__b.sql", "SELECT 1;");
        write("V2_1__c.sql", "SELECT 1;");
        write("R__d.sql", "SELECT 1;");
        assertThat(BannedKeywordSource.versionConflicts(dir)).isEmpty();
    }

    @Test
    void reportsAVersionHeldByTwoFiles() throws IOException {
        write("V27__x.sql", "SELECT 1;");
        write("V28__b.sql", "INSERT INTO banned_keywords (keyword) VALUES ('b');");
        write("V28__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a');");
        assertThat(BannedKeywordSource.versionConflicts(dir))
                .containsExactly("V28: V28__a.sql, V28__b.sql — Flyway sẽ từ chối chạy");
        assertThat(BannedKeywordSource.fromMigrations(dir))
                .containsExactly(kw("a", "V28__a.sql"), kw("b", "V28__b.sql"));
    }

    @Test
    void reportsEveryFileOfAVersionAsFlywayComparesThem() throws IOException {
        write("V5__b.sql", "SELECT 1;");
        write("V5__a.sql", "SELECT 1;");
        write("V5_0__c.sql", "SELECT 1;");
        write("V6__alone.sql", "SELECT 1;");
        write("V26_1__x.sql", "SELECT 1;");
        write("sub/V26.1__y.sql", "SELECT 1;");
        assertThat(BannedKeywordSource.versionConflicts(dir)).containsExactly(
                "V5: V5_0__c.sql, V5__a.sql, V5__b.sql — Flyway sẽ từ chối chạy",
                "V26.1: V26.1__y.sql, V26_1__x.sql — Flyway sẽ từ chối chạy");
    }

    /**
     * Holds for any state of the real folder (with or without a clash): each reported line names files of the folder
     * that share one version, and every shared version is reported, compared with a grouping made here.
     */
    @Test
    void versionConflictsOfTheRealFolderNameFilesThatShareOneVersion() throws IOException {
        List<String> conflicts = BannedKeywordSource.versionConflicts(REAL_MIGRATIONS);
        System.out.println("[BannedKeywordSourceTest] version conflicts in the real folder: " + conflicts);

        List<String> names;
        try (Stream<Path> walk = Files.walk(REAL_MIGRATIONS)) {
            names = walk.filter(Files::isRegularFile).map(p -> p.getFileName().toString())
                    .filter(n -> BannedKeywordSource.version(n).isPresent()).sorted().toList();
        }
        assertThat(names).isNotEmpty();
        List<List<String>> groups = new ArrayList<>();
        for (String name : names) {
            List<Long> v = versionOf(name);
            groups.stream().filter(g -> BannedKeywordSource.compareVersions(versionOf(g.get(0)), v) == 0).findFirst()
                    .ifPresentOrElse(g -> g.add(name), () -> groups.add(new ArrayList<>(List.of(name))));
        }
        List<List<String>> shared = groups.stream().filter(g -> g.size() >= 2).map(g -> g.stream().sorted().toList())
                .toList();

        Pattern line = Pattern.compile("V(\\d+(?:\\.\\d+)*): (.+?) — Flyway sẽ từ chối chạy");
        List<List<String>> reported = new ArrayList<>();
        for (String conflict : conflicts) {
            Matcher m = line.matcher(conflict);
            assertThat(m.matches()).as("line format: " + conflict).isTrue();
            List<String> files = List.of(m.group(2).split(", "));
            assertThat(files).as(conflict).hasSizeGreaterThanOrEqualTo(2).allSatisfy(f -> assertThat(names).contains(f));
            List<Long> label = Stream.of(m.group(1).split("\\.")).map(Long::parseLong).toList();
            assertThat(files).as(conflict).allSatisfy(f ->
                    assertThat(BannedKeywordSource.compareVersions(versionOf(f), label)).isZero());
            reported.add(files.stream().sorted().toList());
        }
        assertThat(conflicts.isEmpty()).isEqualTo(shared.isEmpty());
        assertThat(reported).containsExactlyInAnyOrderElementsOf(shared);
    }

    private static List<Long> versionOf(String fileName) {
        return BannedKeywordSource.version(fileName).orElseThrow();
    }

    @Test
    void comparesVersionsPartByPartAsNumbers() {
        List<String> names = new ArrayList<>(List.of("V100__z.sql", "V28__y.sql", "V26_1__x.sql", "V26__w.sql",
                "V6__v.sql", "V5__u.sql", "V2.5__t.sql", "V2_10__s.sql", "V10__r.sql", "V1__q.sql"));
        names.sort((a, b) -> BannedKeywordSource.compareVersions(BannedKeywordSource.version(a).orElseThrow(),
                BannedKeywordSource.version(b).orElseThrow()));
        assertThat(names).containsExactly("V1__q.sql", "V2.5__t.sql", "V2_10__s.sql", "V5__u.sql", "V6__v.sql",
                "V10__r.sql", "V26__w.sql", "V26_1__x.sql", "V28__y.sql", "V100__z.sql");
        assertThat(BannedKeywordSource.version("V26_1__banned_keywords.sql")).contains(List.of(26L, 1L));
        assertThat(BannedKeywordSource.version("R__views.sql")).isEmpty();
        assertThat(BannedKeywordSource.version("V7_guide.sql")).isEmpty();
        assertThat(BannedKeywordSource.version("U3__undo.sql")).isEmpty();
        assertThat(BannedKeywordSource.version("V3__x.txt")).isEmpty();
    }

    // ---------------------------------------------------------------- the real migrations

    private static final List<String> FIRST_KEYWORD_MIGRATIONS = List.of("V1__init_schema.sql",
            "V5__prostitution_gambling_keywords.sql", "V6__general_prostitution_gambling_keywords.sql");

    /**
     * Exact contents, pinned only for V1, V5 and V6 (pushed migrations never change), read from a copy of those three
     * files, so a later migration that adds or deletes keywords cannot break it.
     */
    @Test
    void readsExactlyTheKeywordsOfTheFirstKeywordMigrations() throws IOException {
        for (String name : FIRST_KEYWORD_MIGRATIONS) {
            Files.copy(REAL_MIGRATIONS.resolve(name), dir.resolve(name));
        }
        List<SourcedKeyword> keywords = BannedKeywordSource.fromMigrations(dir);
        List<String> texts = keywords.stream().map(SourcedKeyword::keyword).toList();

        assertThat(keywords).contains(
                kw("vay nóng", "V1__init_schema.sql"), kw("cá độ", "V1__init_schema.sql"),
                kw("visa nhanh", "V1__init_schema.sql"), kw("việc nhẹ lương cao", "V1__init_schema.sql"),
                kw("kèo nhà cái", "V5__prostitution_gambling_keywords.sql"),
                kw("gái gọi cao cấp", "V5__prostitution_gambling_keywords.sql"),
                kw("パパ活", "V5__prostitution_gambling_keywords.sql"),
                kw("fb88", "V5__prostitution_gambling_keywords.sql"),
                kw("cờ bạc", "V6__general_prostitution_gambling_keywords.sql"),
                kw("mại dâm", "V6__general_prostitution_gambling_keywords.sql"),
                kw("gái gọi", "V6__general_prostitution_gambling_keywords.sql"),
                kw("đi khách", "V6__general_prostitution_gambling_keywords.sql"));
        assertThat(texts).doesNotHaveDuplicates().allSatisfy(k -> assertThat(k)
                .isNotBlank().isEqualTo(k.strip()).doesNotContain("  ").matches("[^'\"()\\\\;,]+"));

        // independent count: a plain regex over the INSERT … banned_keywords … ; blocks of the three migrations
        Map<String, List<String>> independent = independentKeywordsBySource(dir);
        Set<String> seen = new HashSet<>();
        List<String> expected = new ArrayList<>();
        int occurrences = 0;
        for (List<String> found : independent.values()) {
            occurrences += found.size();
            for (String k : found) {
                if (seen.add(k.toLowerCase(Locale.ROOT))) {
                    expected.add(k);
                }
            }
        }
        assertThat(texts).hasSize(expected.size()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(independent.get("V1__init_schema.sql")).hasSize(4);
        assertThat(independent.keySet()).containsExactlyInAnyOrderElementsOf(FIRST_KEYWORD_MIGRATIONS);

        // MySQL compared accents away when V1–V6 ran (utf8mb4_0900_ai_ci): no two keywords may differ only by accents,
        // or the database would hold one keyword fewer than this list
        Set<String> folded = new HashSet<>();
        for (String k : texts) {
            assertThat(folded.add(foldAccents(k))).as("accent-only duplicate: " + k).isTrue();
        }

        Map<String, Long> perSource = new TreeMap<>();
        keywords.forEach(k -> perSource.merge(k.source(), 1L, Long::sum));
        System.out.println("[BannedKeywordSourceTest] V1, V5, V6: " + keywords.size() + " keywords "
                + perSource + "; " + occurrences + " (' occurrences in the INSERT blocks, "
                + (occurrences - expected.size()) + " duplicates");
        assertThat(perSource).containsExactly(Map.entry("V1__init_schema.sql", 4L),
                Map.entry("V5__prostitution_gambling_keywords.sql", 93L),
                Map.entry("V6__general_prostitution_gambling_keywords.sql", 51L));
    }

    /**
     * The whole real folder, checked only by rules that hold whatever later migrations add, delete or fix: it is read
     * without error, and every keyword is clean, once, and written as a text literal in the migration it names.
     */
    @Test
    void readsTheWholeRealFolder() throws IOException {
        List<SourcedKeyword> keywords = readOrSkip(REAL_MIGRATIONS);
        assertThat(keywords).isNotEmpty();
        assertThat(keywords.stream().map(k -> BannedKeywordSource.key(k.keyword())).toList()).doesNotHaveDuplicates();

        Map<String, List<String>> literalsByFile = new TreeMap<>();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(REAL_MIGRATIONS)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(p -> BannedKeywordSource.version(p.getFileName().toString()).isPresent()).sorted().toList();
        }
        for (Path file : files) {
            literalsByFile.computeIfAbsent(file.getFileName().toString(), f -> new ArrayList<>()).addAll(
                    SqlStrings.textLiterals(Files.readString(file, StandardCharsets.UTF_8)).stream()
                            .map(String::strip).toList());
        }
        assertThat(keywords).allSatisfy(k -> {
            assertThat(k.keyword()).isNotBlank().isEqualTo(k.keyword().strip());
            assertThat(literalsByFile).as("source of " + k).containsKey(k.source());
            assertThat(literalsByFile.get(k.source())).as("literal of " + k).contains(k.keyword());
        });

        Map<String, Long> perSource = new TreeMap<>();
        keywords.forEach(k -> perSource.merge(k.source(), 1L, Long::sum));
        System.out.println("[BannedKeywordSourceTest] real folder: " + keywords.size() + " keywords " + perSource);
    }

    /**
     * The keywords of a folder of migrations; when one of them writes banned_keywords in a form {@link SqlStrings}
     * cannot read, the test is skipped with the reader's message instead of failing. A teammate's legitimate migration
     * must not turn the team's build red because this offline tool cannot read it; the tool itself still stops with
     * that message when it is run. Any other failure (an I/O error, a bug: even a subclass of
     * IllegalArgumentException such as NumberFormatException) still fails.
     */
    static List<SourcedKeyword> readOrSkip(Path folder) throws IOException {
        try {
            return BannedKeywordSource.fromMigrations(folder);
        } catch (IllegalStateException e) {
            if (e.getCause() != null && e.getCause().getClass() == IllegalArgumentException.class) {
                Assumptions.abort("The keyword collision tool cannot read a migration (run it to see the same "
                        + "message, then extend SqlStrings): " + e.getMessage());
            }
            throw e;
        }
    }

    @Test
    void aMigrationTheReaderCannotReadSkipsTheFolderCheckAndOtherErrorsStillFail() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a');");
        assertThat(readOrSkip(dir)).containsExactly(kw("a", "V1__a.sql"));

        write("V2__rename.sql", "-- fix a typo\nUPDATE banned_keywords SET keyword = 'b' WHERE keyword = 'a';");
        assertThatThrownBy(() -> readOrSkip(dir)).isInstanceOf(TestAbortedException.class)
                .hasMessageContaining("V2__rename.sql").hasMessageContaining("line 2")
                .hasMessageContaining("UPDATE of banned_keywords that sets keyword");

        assertThatThrownBy(() -> readOrSkip(dir.resolve("missing"))).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void refusesARepeatableMigrationOrCallbackThatNamesTheTable() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a');");
        write("R__views.sql", "CREATE OR REPLACE VIEW active_users AS SELECT * FROM users; -- not banned_keywords");
        write("beforeMigrate.sql", "SELECT 1; /* banned_keywords only in a comment */");
        write("notes.txt", "INSERT INTO banned_keywords (keyword) VALUES ('not a script');");
        assertThat(BannedKeywordSource.fromMigrations(dir)).containsExactly(kw("a", "V1__a.sql"));

        Map<String, String> others = new LinkedHashMap<>();
        others.put("R__seed_banned_keywords.sql", "INSERT IGNORE INTO banned_keywords (keyword) VALUES ('b');");
        others.put("afterMigrate.sql", "DELETE FROM `Banned_Keywords` WHERE keyword = 'a';");
        others.put("callbacks/afterEachMigrate.sql", "/*!80000 INSERT INTO banned_keywords (keyword) VALUES ('c') */;");
        others.put("U2__undo.SQL", "SELECT keyword FROM banned_keywords;");
        others.put("V3_one_underscore.sql", "INSERT INTO banned_keywords (keyword) VALUES ('d');"); // misnamed
        for (Map.Entry<String, String> other : others.entrySet()) {
            write(other.getKey(), other.getValue());
            String name = Path.of(other.getKey()).getFileName().toString();
            assertThatThrownBy(() -> BannedKeywordSource.fromMigrations(dir)).as(name)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(name + ": Cannot read the rows")
                    .hasCauseExactlyInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> readOrSkip(dir)).as(name).isInstanceOf(TestAbortedException.class);
            Files.delete(dir.resolve(other.getKey()));
        }
    }

    @Test
    void anUpdateOfAnotherColumnKeepsTheList() throws IOException {
        write("V1__a.sql", "INSERT INTO banned_keywords (keyword) VALUES ('a'), ('b');");
        write("V2__creator.sql", "UPDATE banned_keywords SET created_by = NULL WHERE created_by = 5;\n"
                + "UPDATE `banned_keywords` SET `created_at` = NOW();");
        assertThat(BannedKeywordSource.fromMigrations(dir))
                .containsExactly(kw("a", "V1__a.sql"), kw("b", "V1__a.sql"));
    }

    /** Keywords per migration by a plain regex, without SqlStrings: {@code ('…')} inside each INSERT block. */
    private static Map<String, List<String>> independentKeywordsBySource(Path folder) throws IOException {
        Pattern block = Pattern.compile("INSERT\\s+(?:IGNORE\\s+)?INTO\\s+banned_keywords\\s*\\(keyword\\)\\s*VALUES"
                + "(.*?);", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Pattern row = Pattern.compile("\\('([^']*)'\\)");
        Map<String, List<String>> bySource = new LinkedHashMap<>();
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) {
            files = list.sorted().toList();
        }
        for (Path file : files) {
            String sql = Files.readString(file, StandardCharsets.UTF_8);
            Matcher blocks = block.matcher(sql);
            while (blocks.find()) {
                Matcher rows = row.matcher(blocks.group(1));
                while (rows.find()) {
                    bySource.computeIfAbsent(file.getFileName().toString(), f -> new ArrayList<>())
                            .add(rows.group(1).strip());
                }
            }
        }
        return bySource;
    }

    private static String foldAccents(String text) {
        return Normalizer.normalize(text.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- a plain list

    @Test
    void readsAPlainKeywordList() throws IOException {
        String content = "﻿vay nóng\r\n"
                + "# keywords added on senpaioi.com\r\n"
                + "\r\n"
                + "   lừa đảo visa   \r\n"
                + "  # an indented comment\r\n"
                + "c#\r\n"
                + "đánh bạc online   # added 12/2026\r\n"
                + "\t\r\n"
                + "VAY NÓNG\r\n"
                + "lừa đảo visa\n"
                + "パパ活";
        Files.writeString(dir.resolve("extra.txt"), content, StandardCharsets.UTF_8);
        assertThat(BannedKeywordSource.fromFile(dir.resolve("extra.txt"))).containsExactly(
                kw("vay nóng", "extra.txt"), kw("lừa đảo visa", "extra.txt"), kw("c#", "extra.txt"),
                kw("đánh bạc online", "extra.txt"), kw("パパ活", "extra.txt"));
    }

    @Test
    void putsTheListsKeywordsInComposedForm() throws IOException {
        String decomposed = Normalizer.normalize("cờ bạc", Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo("cờ bạc");
        Files.writeString(dir.resolve("extra.txt"), decomposed + "\n" + "cờ bạc\n"
                + Normalizer.normalize("Đánh BẠC", Normalizer.Form.NFD) + "\nđánh bạc\n", StandardCharsets.UTF_8);
        List<SourcedKeyword> keywords = BannedKeywordSource.fromFile(dir.resolve("extra.txt"));
        assertThat(keywords).containsExactly(kw("cờ bạc", "extra.txt"), kw("Đánh BẠC", "extra.txt"));
        assertThat(keywords).allSatisfy(k -> assertThat(Normalizer.isNormalized(k.keyword(), Normalizer.Form.NFC)).isTrue());
    }
}
