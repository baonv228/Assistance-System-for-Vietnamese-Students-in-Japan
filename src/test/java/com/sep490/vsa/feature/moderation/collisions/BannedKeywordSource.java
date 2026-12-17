package com.sep490.vsa.feature.moderation.collisions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The banned keywords the collision tool analyses: exactly the rows the Flyway migrations put into
 * {@code banned_keywords} (a keyword missed here would never be checked, an invented one would only add noise), plus
 * an optional plain list of the keywords an Admin added on the live site.
 *
 * <p>Keywords are kept as written, without surrounding spaces, in the order the database gets them. Two keywords that
 * differ only by letter case are one keyword (the first is kept): the column is UNIQUE under a case-insensitive
 * collation, so the database keeps only the first of them too ({@code INSERT IGNORE}). Keywords that differ by
 * accents are different (the collation is accent-sensitive since V26_1/V28; before that MySQL would also have refused
 * an accent-only duplicate, of which the migrations hold none: {@code BannedKeywordSourceTest} checks it).
 */
public final class BannedKeywordSource {

    private BannedKeywordSource() {
    }

    /** A keyword and where it comes from: the migration's or the list's file name. */
    public record SourcedKeyword(String keyword, String source) {
    }

    static final String TABLE = "banned_keywords";
    static final String COLUMN = "keyword";

    /** Flyway's versioned migration name: {@code V<version>__<description>.sql}, version parts split by _ or . */
    private static final Pattern MIGRATION = Pattern.compile("V(\\d+(?:[._]\\d+)*)__.*\\.sql");

    private static final Pattern INLINE_COMMENT = Pattern.compile("\\s+#.*$");

    /**
     * The keywords of every versioned migration under {@code migrationDir} (subfolders too, as Flyway scans them) in
     * version order: versions are compared part by part as numbers (V5 &lt; V6 &lt; V26 &lt; V26_1 &lt; V28 &lt;
     * V100). Two files of one version, which Flyway refuses to run, are still read, in file name order, so the tool
     * keeps working while the team fixes them: {@link #versionConflicts} lists them for the report. Other
     * {@code .sql} files, which Flyway may run too (repeatable {@code R__} migrations, SQL callbacks such as
     * {@code afterMigrate.sql}), are refused when they name {@code banned_keywords} and ignored otherwise; files of
     * other types are ignored. Statements are applied in
     * order: INSERT adds (a duplicate keeps its first source), DELETE of a keyword drops it (inserted again later, it
     * comes back with the later source, at its new place), TRUNCATE / DROP TABLE / DELETE without WHERE drop all.
     *
     * @throws IllegalStateException when a migration writes {@code banned_keywords} in a way {@link SqlStrings} cannot
     *                               read, or ends inside a string or comment (the message names the file and line),
     *                               or another {@code .sql} file of the folder names the table (the message names
     *                               the file); its cause is then an {@link IllegalArgumentException}
     */
    public static List<SourcedKeyword> fromMigrations(Path migrationDir) throws IOException {
        refuseOtherScriptsNamingTheTable(migrationDir);
        Map<String, SourcedKeyword> kept = new LinkedHashMap<>();
        for (Migration migration : migrations(migrationDir)) {
            List<SqlStrings.RowChange> changes;
            try {
                changes = SqlStrings.rowChanges(read(migration.file()), TABLE, COLUMN);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException(migration.name() + ": " + e.getMessage(), e);
            }
            for (SqlStrings.RowChange change : changes) {
                apply(change, migration.name(), kept);
            }
        }
        return List.copyOf(kept.values());
    }

    /**
     * One line per version held by more than one versioned migration under {@code migrationDir} (versions equal as
     * Flyway compares them, so V5, V5_0 and V5.0 are one), in version order, files in name order, e.g.
     * {@code "V28: V28__assistant.sql, V28__banned_keywords_accent_sensitive_collation.sql — Flyway sẽ từ chối chạy"}.
     * Empty when every version has one file. {@link #fromMigrations} still reads such files; the report shows these
     * lines so the team fixes the folder.
     */
    public static List<String> versionConflicts(Path migrationDir) throws IOException {
        List<Migration> migrations = migrations(migrationDir);
        List<String> conflicts = new ArrayList<>();
        int i = 0;
        while (i < migrations.size()) {
            int j = i + 1;
            while (j < migrations.size() && compareVersions(migrations.get(i).version(), migrations.get(j).version()) == 0) {
                j++;
            }
            if (j - i > 1) {
                List<String> names = migrations.subList(i, j).stream().map(Migration::name).toList();
                conflicts.add("V" + versionLabel(migrations.get(i).version()) + ": " + String.join(", ", names)
                        + " — Flyway sẽ từ chối chạy");
            }
            i = j;
        }
        return conflicts;
    }

    /** The version as Flyway prints it: parts joined by ".", trailing zero parts dropped (26.1, 28, 5). */
    private static String versionLabel(List<Long> version) {
        int size = version.size();
        while (size > 1 && version.get(size - 1) == 0L) {
            size--;
        }
        return version.subList(0, size).stream().map(String::valueOf).collect(Collectors.joining("."));
    }

    /**
     * Flyway also runs, from the same folder, repeatable migrations ({@code R__…sql}, after the versioned ones and
     * again whenever they change) and SQL callbacks ({@code beforeMigrate.sql}, {@code afterMigrate.sql},
     * {@code afterEachMigrate.sql}…). This reader does not place them among the versioned ones, so any {@code .sql}
     * file that is not a versioned migration and names the table (outside comments) is refused, file in name order.
     */
    private static void refuseOtherScriptsNamingTheTable(Path migrationDir) throws IOException {
        List<Path> others;
        try (Stream<Path> files = Files.walk(migrationDir)) {
            others = files.filter(Files::isRegularFile)
                    .filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
                    .filter(f -> version(f.getFileName().toString()).isEmpty())
                    .sorted(Comparator.comparing((Path f) -> f.getFileName().toString()).thenComparing(Path::toString))
                    .toList();
        }
        for (Path file : others) {
            if (SqlStrings.namesTable(read(file), TABLE)) {
                String message = "Cannot read the rows of this script (not a versioned migration, but Flyway runs "
                        + "repeatable migrations and SQL callbacks too, and it names " + TABLE + "); extend "
                        + "BannedKeywordSource rather than miss a keyword";
                throw new IllegalStateException(file.getFileName() + ": " + message,
                        new IllegalArgumentException(message));
            }
        }
    }

    /** Every versioned migration under the folder (subfolders too), by version, then file name, then path. */
    private static List<Migration> migrations(Path migrationDir) throws IOException {
        List<Migration> migrations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(migrationDir)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                version(name).ifPresent(version -> migrations.add(new Migration(file, name, version)));
            }
        }
        migrations.sort(Comparator.comparing(Migration::version, BannedKeywordSource::compareVersions)
                .thenComparing((Migration a, Migration b) -> a.name().compareTo(b.name()))
                .thenComparing((Migration a, Migration b) -> a.file().toString().compareTo(b.file().toString())));
        return migrations;
    }

    /**
     * Keywords from a plain list: UTF-8 (a byte order mark is skipped), one keyword per line, surrounding spaces
     * removed, blank lines and lines starting with {@code #} skipped, a {@code #} after a space starts a comment
     * ({@code vay nóng  # added 12/2026}; a {@code #} inside a word stays, as in "c#"). Each keyword is put in NFC
     * (composed) form, as a keyword pasted from macOS or some editors comes decomposed, so it meets the migrations'
     * keyword of the same text. Duplicates once (case ignored). The source is the file name.
     */
    public static List<SourcedKeyword> fromFile(Path file) throws IOException {
        String source = file.getFileName().toString();
        Map<String, SourcedKeyword> kept = new LinkedHashMap<>();
        for (String line : read(file).split("\r\n|\r|\n")) {
            String keyword = line.strip();
            if (keyword.isEmpty() || keyword.startsWith("#")) {
                continue;
            }
            keyword = Normalizer.normalize(INLINE_COMMENT.matcher(keyword).replaceFirst("").strip(), Normalizer.Form.NFC);
            kept.putIfAbsent(key(keyword), new SourcedKeyword(keyword, source));
        }
        return List.copyOf(kept.values());
    }

    private static void apply(SqlStrings.RowChange change, String source, Map<String, SourcedKeyword> kept) {
        switch (change.op()) {
            case INSERT -> change.keywords().stream().map(String::strip).filter(k -> !k.isEmpty())
                    .forEach(k -> kept.putIfAbsent(key(k), new SourcedKeyword(k, source)));
            case DELETE -> change.keywords().forEach(k -> kept.remove(key(k.strip())));
            case DELETE_ALL -> kept.clear();
        }
    }

    /** What makes two keywords the same row: NFC, lower case (the column's collation ignores case). */
    static String key(String keyword) {
        return Normalizer.normalize(keyword, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /** The version parts of a versioned migration's file name, or empty for any other file. */
    static Optional<List<Long>> version(String fileName) {
        Matcher m = MIGRATION.matcher(fileName);
        if (!m.matches()) {
            return Optional.empty();
        }
        List<Long> parts = new ArrayList<>();
        for (String part : m.group(1).split("[._]")) {
            parts.add(Long.parseLong(part));
        }
        return Optional.of(List.copyOf(parts));
    }

    /** Part by part as numbers; missing parts count as 0, so V26 = V26_0 &lt; V26_1 (as in Flyway). */
    static int compareVersions(List<Long> a, List<Long> b) {
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            int c = Long.compare(i < a.size() ? a.get(i) : 0L, i < b.size() ? b.get(i) : 0L);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static String read(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    private record Migration(Path file, String name, List<Long> version) {
    }
}
