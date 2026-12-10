package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.SqlStrings.Op;
import com.sep490.vsa.feature.moderation.collisions.SqlStrings.RowChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Third review pass of the keyword collision tool: statements MySQL and Flyway run that change the keyword list but
 * that the reader neither reads nor refuses, and a test of the set that still opens files other teams change.
 */
class CollisionReview3Test {

    private static final String TABLE = "banned_keywords";
    private static final String COLUMN = "keyword";
    private static final String NEW_KEYWORD = "vay nặng lãi";

    /**
     * Rebuilding the table under another name and renaming it back (CREATE … LIKE, INSERT … SELECT DISTINCT, DROP,
     * ALTER TABLE … RENAME TO) puts the other table's rows in place of the list. RENAME TABLE kw_new TO
     * banned_keywords is refused, but the ALTER TABLE form only checks the table being altered, so the reader ends with
     * an empty list (the DROP) while the database holds every row of kw_new.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "ALTER TABLE kw_new RENAME TO banned_keywords;",
            "ALTER TABLE kw_new RENAME AS banned_keywords;",
            "ALTER TABLE kw_new RENAME banned_keywords;",
            "ALTER TABLE `kw_new` RENAME TO `banned_keywords`;"})
    void renamingAnotherTableIntoTheListIsRefused(String rename) {
        String sql = "CREATE TABLE kw_new LIKE banned_keywords;\n"
                + "INSERT INTO kw_new (keyword) SELECT DISTINCT TRIM(keyword) FROM banned_keywords;\n"
                + "DROP TABLE banned_keywords;\n" + rename + "\n";

        assertThatThrownBy(() -> SqlStrings.rowChanges(sql, TABLE, COLUMN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("Cannot read the rows");
    }

    /**
     * MySQL runs the text of an executable comment ({@code /*! … *}{@code /}, {@code /*!80000 … *}{@code /} on 8.0 and
     * later); Flyway sends it unchanged. The reader skips it as a comment, so a keyword inserted or a list emptied
     * there is missed.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "/*!80000 INSERT INTO banned_keywords (keyword) VALUES ('vay nặng lãi') */;",
            "/*! INSERT INTO banned_keywords (keyword) VALUES ('vay nặng lãi') */;"})
    void anInsertInAnExecutableCommentIsReadOrRefused(String sql) {
        assertReadOrRefused(sql, changes -> changes.stream()
                .anyMatch(c -> c.op() == Op.INSERT && c.keywords().contains(NEW_KEYWORD)));
    }

    @Test
    void aDeleteInAnExecutableCommentIsReadOrRefused() {
        String sql = "INSERT INTO banned_keywords (keyword) VALUES ('a');\n/*!50000 DELETE FROM banned_keywords */;\n";
        assertReadOrRefused(sql, changes -> changes.stream().anyMatch(c -> c.op() == Op.DELETE_ALL));
    }

    /**
     * A view over banned_keywords is updatable: an INSERT or DELETE through it writes the table. The reader ignores
     * both (another table's name).
     */
    @Test
    void writingTheListThroughAViewIsReadOrRefused() {
        String sql = "CREATE VIEW kw AS SELECT id, keyword FROM banned_keywords;\n"
                + "INSERT INTO kw (keyword) VALUES ('vay nặng lãi');\n";
        assertReadOrRefused(sql, changes -> changes.stream()
                .anyMatch(c -> c.op() == Op.INSERT && c.keywords().contains(NEW_KEYWORD)));
    }

    /**
     * Flyway also runs, from the same folder, repeatable migrations ({@code R__…sql}, after the versioned ones and
     * again whenever they change) and SQL callbacks ({@code afterMigrate.sql} after every migrate). The reader reads
     * only {@code V…__…sql}, so a keyword seeded there is silently left out of the report.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"R__seed_banned_keywords.sql", "afterMigrate.sql"})
    void aRepeatableMigrationOrCallbackThatWritesTheListIsReadOrRefused(String file, @TempDir Path dir)
            throws IOException {
        Path migrations = FrozenInputs.migrations(dir.resolve("m"));
        Files.writeString(migrations.resolve(file),
                "INSERT IGNORE INTO banned_keywords (keyword) VALUES ('vay nặng lãi');\n", StandardCharsets.UTF_8);

        List<SourcedKeyword> keywords;
        try {
            keywords = BannedKeywordSource.fromMigrations(migrations);
        } catch (IllegalStateException | IllegalArgumentException refused) {
            return;
        }
        assertThat(keywords).extracting(SourcedKeyword::keyword).as("keywords read with %s in the folder", file)
                .contains(NEW_KEYWORD);
    }

    /**
     * The frozen inputs exist so that no test of the set opens a file another team or a teammate changes: the
     * assistant's snapshot (refreshed by the evaluation) or one migration by its file name. CorpusSourcesTest, whose
     * job is to read the repository, is left out.
     */
    @Test
    void noTestOfTheSetOpensAnotherTeamsFileByName() throws IOException {
        Path root = Path.of("src/test/java/com/sep490/vsa/feature/moderation");
        List<Path> sources = new ArrayList<>();
        try (Stream<Path> files = Files.list(root.resolve("collisions"))) {
            files.filter(f -> f.getFileName().toString().endsWith("Test.java")).forEach(sources::add);
        }
        try (Stream<Path> files = Files.list(root)) {
            files.filter(f -> f.getFileName().toString().matches("(KeywordCollision.*|ContentFilterProbe)Test\\.java"))
                    .forEach(sources::add);
        }
        Pattern live = Pattern.compile("Path\\.of\\(\"(src/test/resources/assistant/|src/main/resources/db/migration/V"
                + "|docs/|CLAUDE\\.md|src/main/resources/dev/)[^\"]*\"");
        List<String> found = new ArrayList<>();
        for (Path source : sources) {
            String name = source.getFileName().toString();
            if (name.equals("CorpusSourcesTest.java") || name.equals("CollisionReview3Test.java")) {
                continue;
            }
            List<String> lines = Files.readAllLines(source, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = live.matcher(lines.get(i));
                while (m.find()) {
                    found.add(name + ":" + (i + 1) + " " + m.group());
                }
            }
        }
        assertThat(sources).hasSizeGreaterThan(10);
        assertThat(found).as("tests of the set opening a file others change").isEmpty();
    }

    private static void assertReadOrRefused(String sql, Predicate<List<RowChange>> read) {
        List<RowChange> changes;
        try {
            changes = SqlStrings.rowChanges(sql, TABLE, COLUMN);
        } catch (IllegalArgumentException refused) {
            assertThat(refused).hasMessageStartingWith("Cannot read the rows");
            return;
        }
        assertThat(read).as("neither read nor refused; read as %s", changes).accepts(changes);
    }
}
