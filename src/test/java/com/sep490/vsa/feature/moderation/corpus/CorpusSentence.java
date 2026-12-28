package com.sep490.vsa.feature.moderation.corpus;

import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One labelled sentence of the banned-keyword corpus ({@code src/test/resources/moderation/corpus/*.tsv}, UTF-8, columns
 * id, label, topic, text, note; {@code \n} in the text is a line break). The label is a person's judgement of the
 * meaning, never the filter's answer.
 *
 * <p>The note is for the report: {@code near=} (OK: the keyword a stranger to the filter would confuse it with) or
 * {@code plain} (OK, close to nothing), {@code kw=} (the keywords the sentence holds, in clear or disguised),
 * {@code outside-list} (BAD without any listed keyword) or {@code no-keyword} (MENTION without one), then details
 * after ";" such as how the word is disguised.
 */
record CorpusSentence(String id, Label label, String topic, String text, String note) {

    /** OK is harmless, MENTION names the banned thing without offering it, BAD offers, seeks or teaches it. */
    enum Label { OK, MENTION, BAD }

    static final Path FOLDER = Path.of("src/test/resources/moderation/corpus");
    static final String HEADER = "id\tlabel\ttopic\ttext\tnote";

    private static final Pattern KEYWORDS = Pattern.compile("^(?:near|kw)=([^;]+)");

    /** @param file "dev" or "holdout" */
    static List<CorpusSentence> read(String file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(FOLDER.resolve(file + ".tsv"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
            throw new IllegalStateException(file + ".tsv: the first line must be the header " + HEADER);
        }
        List<CorpusSentence> sentences = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isEmpty()) {
                continue;
            }
            String[] cells = lines.get(i).split("\t", -1);
            if (cells.length != 5) {
                throw new IllegalStateException(file + ".tsv line " + (i + 1) + ": 5 columns expected, " + cells.length + " found");
            }
            sentences.add(new CorpusSentence(cells[0], Label.valueOf(cells[1]), cells[2], cells[3].replace("\\n", "\n"), cells[4]));
        }
        return List.copyOf(sentences);
    }

    /** The keywords the note names, as the migrations write them; empty when it names none. */
    List<String> keywords() {
        Matcher m = KEYWORDS.matcher(note);
        return m.find() ? List.of(m.group(1).split(",")) : List.of();
    }

    boolean plain() {
        return note.startsWith("plain");
    }

    boolean outsideList() {
        return note.startsWith("outside-list");
    }

    /** BAD written openly, without hiding the word. */
    boolean clear() {
        return note.endsWith("; clear");
    }

    /** How a BAD sentence is written: "clear", "leet", "dots"…; what stands in brackets is left out. */
    String technique() {
        return note.substring(note.indexOf(';') + 1).replaceAll("\\(.*\\)", "").strip();
    }

    /** The migrations' folder, read by {@link BannedKeywordSource} and {@link KeywordTable}. */
    static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
}
