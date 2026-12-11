package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Analysis;
import com.sep490.vsa.feature.moderation.collisions.CollisionReport;
import com.sep490.vsa.feature.moderation.collisions.CorpusSources;
import com.sep490.vsa.feature.moderation.collisions.CorpusSources.CorpusText;
import com.sep490.vsa.feature.moderation.collisions.FilterProbe;
import com.sep490.vsa.feature.moderation.collisions.Lexicon;
import com.sep490.vsa.feature.moderation.collisions.VietSyllables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes the keyword collision report ({@code report.md} + {@code report.csv}, see {@link CollisionReport}): for every
 * Vietnamese banned keyword, the harmless readings that collide with it and what the real filter does with each.
 * An offline developer tool, run on demand only:
 * <pre>
 *   mvn -o test -Dtest=KeywordCollisionReport -Dcollisions.report=true
 *       [-Dcollisions.dict=tools/dict/Viet74K.txt] [-Dcollisions.keywords=extra.txt] [-Dcollisions.out=folder]
 * </pre>
 * or {@link #main} with the same system properties. Without {@code collisions.report=true} the test does nothing, so
 * an ordinary {@code mvn test} never writes the report (the class name does not end in "Test" either).
 *
 * <p>Inputs: the keywords of the Flyway migrations (plus the optional extra file, one keyword per line), and a
 * {@link Lexicon} made of the optional dictionary (one entry per line) and the repository's own Vietnamese text
 * ({@link CorpusSources#repositoryTexts}) as frequency material. Tests that pin what the tool finds give it fixed
 * inputs instead ({@link Options#fixed}: a folder of migrations and a corpus that never change), so a teammate's
 * commit to the documents cannot change their outcome. Lines of that text the current filter refuses (the
 * keyword lists of the migrations, sample sentences holding a banned word) are not counted: they would make the
 * keyword's own spelling look like an everyday word. Output folder: {@code collisions.out}, default
 * {@code target/keyword-collisions}.
 */
@EnabledIfSystemProperty(named = "collisions.report", matches = "true")
public class KeywordCollisionReport {

    static final String MIGRATIONS = "src/main/resources/db/migration";
    static final String DEFAULT_OUT = "target/keyword-collisions";

    /**
     * Where to read and write.
     *
     * @param repoRoot      the repository whose text is the corpus when {@code corpus} is null; null otherwise
     * @param dictionary    word list, null for none
     * @param extraKeywords extra keywords file, null for none
     * @param outDir        folder of {@code report.md} and {@code report.csv}
     * @param migrations    the Flyway folder whose keywords (and versions shared by two files) are read
     * @param corpus        the frequency material, null for the repository's text
     */
    public record Options(Path repoRoot, Path dictionary, Path extraKeywords, Path outDir, Path migrations,
                          List<CorpusText> corpus) {

        public Options {
            Objects.requireNonNull(migrations, "migrations");
            if (corpus == null) {
                Objects.requireNonNull(repoRoot, "repoRoot or corpus");
            } else {
                corpus = List.copyOf(corpus);
            }
        }

        /** The repository's own migrations and text. */
        public Options(Path repoRoot, Path dictionary, Path extraKeywords, Path outDir) {
            this(repoRoot, dictionary, extraKeywords, outDir, repoRoot.resolve(MIGRATIONS), null);
        }

        /** Fixed inputs: the keywords of the migrations in {@code migrations} and {@code corpus}, no repository. */
        public static Options fixed(Path migrations, List<CorpusText> corpus, Path dictionary, Path extraKeywords,
                                    Path outDir) {
            return new Options(null, dictionary, extraKeywords, outDir, migrations, Objects.requireNonNull(corpus));
        }

        /** From {@code collisions.dict}, {@code collisions.keywords}, {@code collisions.out}; repository = here. */
        public static Options fromSystemProperties() {
            return new Options(Path.of(""), optionalPath("collisions.dict"), optionalPath("collisions.keywords"),
                    Path.of(System.getProperty("collisions.out", DEFAULT_OUT)));
        }

        private static Path optionalPath(String property) {
            String value = System.getProperty(property, "").strip();
            return value.isEmpty() ? null : Path.of(value);
        }
    }

    /**
     * Everything the finder reads, built once.
     *
     * @param keywords every keyword with its source, in list order (migrations first, then the extra file)
     * @param lexicon  dictionary entries and corpus counts
     * @param inputs   the same, described for the report's header (with the default settings)
     */
    public record Material(List<SourcedKeyword> keywords, Lexicon lexicon, CollisionReport.Inputs inputs) {

        public List<String> keywordTexts() {
            return keywords.stream().map(SourcedKeyword::keyword).toList();
        }
    }

    /** The files written and the console summary. */
    public record Result(Path markdown, Path csv, String summary) {
    }

    @Test
    void writesTheReport() throws IOException {
        System.out.println(write(Options.fromSystemProperties()).summary());
    }

    public static void main(String[] args) throws IOException {
        System.out.println(write(Options.fromSystemProperties()).summary());
    }

    /** Builds the inputs, runs the finder for every keyword and writes both files, asking the live filter. */
    public static Result write(Options options) throws IOException {
        return write(options, new ContentFilterProbe());
    }

    /**
     * The same with another probe: tests that pin a row pass {@code FrozenInputs.probe()}, the filter with a frozen
     * copy of the everyday list.
     */
    public static Result write(Options options, FilterProbe probe) throws IOException {
        Material material = material(options, probe);
        CollisionFinder finder = new CollisionFinder(material.lexicon(), probe, material.keywordTexts(),
                material.inputs().settings());
        List<Analysis> analyses = new ArrayList<>();
        for (String keyword : material.keywordTexts()) {
            analyses.add(finder.analyse(keyword));
        }
        CollisionReport report = new CollisionReport(material.inputs(), analyses, probe);
        Files.createDirectories(options.outDir());
        Path markdown = options.outDir().resolve("report.md");
        Path csv = options.outDir().resolve("report.csv");
        Files.writeString(markdown, report.markdown(), StandardCharsets.UTF_8);
        Files.writeString(csv, report.csv(), StandardCharsets.UTF_8);
        return new Result(markdown, csv, report.summary() + "\n  Đã ghi: " + markdown + " và " + csv.getFileName());
    }

    /**
     * Keywords and lexicon. A dictionary or keywords file that does not exist fails at once with the property's
     * name, instead of a report that silently lacks it.
     */
    public static Material material(Options options, FilterProbe probe) throws IOException {
        requireFile(options.dictionary(), "collisions.dict", "tệp từ điển");
        requireFile(options.extraKeywords(), "collisions.keywords", "tệp từ khóa thêm");
        List<SourcedKeyword> keywords = keywords(options);
        List<String> keywordTexts = keywords.stream().map(SourcedKeyword::keyword).toList();
        Lexicon.Builder builder = Lexicon.builder(VietSyllables::canonical);
        if (options.dictionary() != null) {
            builder.addWordList(options.dictionary());
        }
        List<CorpusText> corpus = options.corpus() != null ? options.corpus()
                : CorpusSources.repositoryTexts(options.repoRoot());
        long characters = 0;
        int linesLeftOut = 0;
        for (CorpusText text : corpus) {
            characters += text.text().length();
            StringBuilder kept = new StringBuilder();
            for (String line : text.text().split("\r\n|\r|\n", -1)) {
                if (probe.find(line, keywordTexts, probe.everydayPhrases()).isPresent()) {
                    linesLeftOut++;
                } else {
                    kept.append(line).append('\n');
                }
            }
            builder.addCorpusText(kept.toString());
        }
        Lexicon lexicon = builder.build();
        CollisionReport.Inputs inputs = new CollisionReport.Inputs(keywords,
                options.dictionary() == null ? null : options.dictionary().getFileName().toString(),
                options.dictionary() == null ? null : lexicon.stats(), corpus.size(), characters, linesLeftOut,
                lexicon.totalSyllables(), CollisionFinder.Settings.defaults(),
                BannedKeywordSource.versionConflicts(options.migrations()));
        return new Material(keywords, lexicon, inputs);
    }

    /**
     * The migrations' keywords, then those of the extra file not already listed: one row of banned_keywords is one
     * keyword ({@link CollisionReport#keywordKey}: NFC, case ignored).
     */
    static List<SourcedKeyword> keywords(Options options) throws IOException {
        Map<String, SourcedKeyword> keywords = new LinkedHashMap<>();
        List<SourcedKeyword> all = new ArrayList<>(BannedKeywordSource.fromMigrations(options.migrations()));
        if (options.extraKeywords() != null) {
            all.addAll(BannedKeywordSource.fromFile(options.extraKeywords()));
        }
        for (SourcedKeyword keyword : all) {
            keywords.putIfAbsent(CollisionReport.keywordKey(keyword.keyword()), keyword);
        }
        return List.copyOf(keywords.values());
    }

    private static void requireFile(Path file, String property, String what) {
        if (file != null && !Files.isRegularFile(file)) {
            throw new IllegalArgumentException(property + ": không tìm thấy " + what + " \"" + file + "\"");
        }
    }
}
