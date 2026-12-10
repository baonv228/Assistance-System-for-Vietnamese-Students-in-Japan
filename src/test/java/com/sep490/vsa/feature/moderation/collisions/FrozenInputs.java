package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.ContentFilterProbe;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Options;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.CorpusSources.CorpusText;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixed inputs for the collision tests that pin what the tool finds (a reading, a tier, an order of scores, the
 * verdict of a phrase, the oracle recall). They run in every {@code mvn test} of the team, so they must not read what
 * teammates keep changing (docs/, CLAUDE.md, the static pages, new migrations): only files that never change.
 * <ul>
 *   <li>Keywords: the three pushed migrations that insert them today, V1, V5 and V6 (a pushed migration is never
 *       edited or renamed), copied into a test's temporary folder and read there through
 *       {@link BannedKeywordSource#fromMigrations}. A later migration that adds or deletes a keyword changes the live
 *       report, not these tests.</li>
 *   <li>Corpus: two files of our own under {@code src/test/resources/moderation/collisions/}: {@code kb-text.txt}
 *       (the text of the assistant's knowledge-base snapshot, the 28 guides and 11 FAQ entries of senpaioi.com on
 *       07/12/2026, copied once so the assistant team may refresh their snapshot) and {@code everyday-text.txt}
 *       (ordinary sentences written for these tests), see their headers.</li>
 *   <li>Everyday phrases: {@code everyday-phrases.txt}, a copy of the whole {@code ContentFilter.EVERYDAY_PHRASES}
 *       on 09/12/2026 (44 phrases). {@link #probe()} asks the real filter with it, so a teammate adding a phrase the
 *       report suggests does not change a pinned verdict; its 39 Latin-script phrases are what the oracle must
 *       rediscover ({@link #oraclePhrases()}).</li>
 * </ul>
 * Tests that read the live repository keep to what holds for any corpus and any future migration.
 */
public final class FrozenInputs {

    /** Where the pushed migrations are. */
    public static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    /** The migrations whose keywords the frozen tests use. */
    public static final List<String> MIGRATION_FILES = List.of("V1__init_schema.sql",
            "V5__prostitution_gambling_keywords.sql", "V6__general_prostitution_gambling_keywords.sql");
    /** The knowledge-base text (header: lines starting with "#" before the first line that does not). */
    public static final Path KB_TEXT = Path.of("src/test/resources/moderation/collisions/kb-text.txt");
    /** Ordinary sentences; lines starting with "#" are left out. */
    public static final Path EVERYDAY_TEXT = Path.of("src/test/resources/moderation/collisions/everyday-text.txt");
    /** The frozen everyday list, one phrase per line; lines starting with "#" and blank lines are left out. */
    public static final Path EVERYDAY_PHRASES =
            Path.of("src/test/resources/moderation/collisions/everyday-phrases.txt");

    private FrozenInputs() {
    }

    /** Copies {@link #MIGRATION_FILES} into {@code dir} (a test's temporary folder) and returns {@code dir}. */
    public static Path migrations(Path dir) throws IOException {
        return migrations(MIGRATIONS, dir);
    }

    /**
     * Copies {@link #MIGRATION_FILES} of {@code from} into {@code dir}.
     *
     * @throws IllegalStateException naming the file and FrozenInputs when one of them is not in {@code from}
     */
    static Path migrations(Path from, Path dir) throws IOException {
        Files.createDirectories(dir);
        for (String file : MIGRATION_FILES) {
            Path source = from.resolve(file);
            if (!Files.isRegularFile(source)) {
                throw new IllegalStateException("FrozenInputs needs the pushed migration " + file + " in " + from
                        + " (the frozen keywords are read from " + String.join(", ", MIGRATION_FILES) + "), but it "
                        + "is not there. A pushed migration is never renamed or deleted: restore it, or point "
                        + "FrozenInputs.MIGRATION_FILES at its new name and check the tests that pin keywords.");
            }
            Files.copy(source, dir.resolve(file), StandardCopyOption.REPLACE_EXISTING);
        }
        return dir;
    }

    /** The keywords of the three migrations, in list order (read from a copy made in {@code dir}). */
    public static List<String> keywords(Path dir) throws IOException {
        return BannedKeywordSource.fromMigrations(migrations(dir)).stream().map(SourcedKeyword::keyword).toList();
    }

    /** The frozen corpus: the knowledge-base text, then the everyday text without its comment lines. */
    public static List<CorpusText> corpus() throws IOException {
        List<CorpusText> corpus = new ArrayList<>();
        corpus.add(new CorpusText(slashed(KB_TEXT), kbText()));
        List<String> kept = new ArrayList<>();
        for (String line : Files.readAllLines(EVERYDAY_TEXT, StandardCharsets.UTF_8)) {
            if (!line.startsWith("#")) {
                kept.add(line);
            }
        }
        corpus.add(new CorpusText(slashed(EVERYDAY_TEXT), lines(String.join("\n", kept))));
        return corpus;
    }

    /**
     * The knowledge-base text of {@link #KB_TEXT}: the snapshot's string values joined by line breaks, as the
     * repository corpus reads the snapshot.
     */
    public static String kbText() throws IOException {
        return withoutHeader(KB_TEXT);
    }

    /**
     * The real filter ({@code ContentFilter.findKeyword} with three arguments) whose
     * {@link FilterProbe#everydayPhrases} is the frozen copy {@link #everydayPhrases()} instead of the live list. For
     * every test that pins a verdict, a status, a report row or the oracle recall. A new probe each call: it keeps
     * every list it prepares.
     */
    public static FilterProbe probe() {
        return new ContentFilterProbe(everydayPhrases());
    }

    /** The frozen copy of {@code ContentFilter.EVERYDAY_PHRASES} ({@link #EVERYDAY_PHRASES}), in the list's order. */
    public static List<String> everydayPhrases() {
        List<String> phrases = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(EVERYDAY_PHRASES, StandardCharsets.UTF_8)) {
                String phrase = line.strip();
                if (!phrase.isEmpty() && !phrase.startsWith("#")) {
                    phrases.add(phrase);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("FrozenInputs needs " + EVERYDAY_PHRASES, e);
        }
        return List.copyOf(phrases);
    }

    /** The phrases the oracle must rediscover: the Latin-script ones of {@link #everydayPhrases()}, in order. */
    public static List<String> oraclePhrases() {
        return everydayPhrases().stream().filter(FrozenInputs::latinScript).toList();
    }

    /** Every letter of {@code text} is a Latin one (Vietnamese, not Japanese). */
    public static boolean latinScript(String text) {
        return text.codePoints().allMatch(cp -> !Character.isLetter(cp)
                || Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN);
    }

    /**
     * The text of a fixture after its header (the lines starting with "#" before the first line that does not; later
     * lines are text whatever they start with), line breaks as "\n", without the file's final line break.
     */
    static String withoutHeader(Path file) throws IOException {
        String text = lines(Files.readString(file, StandardCharsets.UTF_8));
        int start = 0;
        while (start < text.length() && text.charAt(start) == '#') {
            int end = text.indexOf('\n', start);
            start = end < 0 ? text.length() : end + 1;
        }
        text = text.substring(start);
        return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
    }

    /**
     * Report options over the frozen inputs: keywords of the migrations copied into {@code dir}, the frozen corpus,
     * the given dictionary (null for none) and extra keywords file (null for none).
     */
    public static Options options(Path dir, Path dictionary, Path extraKeywords, Path outDir) throws IOException {
        return Options.fixed(migrations(dir), corpus(), dictionary, extraKeywords, outDir);
    }

    private static String lines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String slashed(Path path) {
        return path.toString().replace('\\', '/');
    }
}
