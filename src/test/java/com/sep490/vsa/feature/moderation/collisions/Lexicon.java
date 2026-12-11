package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The Vietnamese words the keyword collision finder knows: dictionary entries (from a word list) and how often each
 * syllable and each pair of neighbouring syllables occurs in the project's own Vietnamese text. The finder uses it to
 * find the compounds a banned keyword's unaccented letters run into ("mai dam" → "mai" + "đám cưới", "bàn" + "đàm
 * phán") and to rank the readings of those letters by how common they are ("có bác" above "cỗ bặc").
 *
 * <p>Syllables are kept lower case, NFC and through the caller's canonicaliser (one tone-mark placement), so "Hoà",
 * "hòa" and an NFD "hòa" are one syllable; every query canonicalises its input the same way. A syllable the
 * canonicaliser rejects (it answers null or empty, or throws, e.g. for a foreign word) is kept as written, so a real
 * word list full of names and loanwords never stops the tool.
 *
 * <p>Entries ({@link Builder#addWordList}, {@link Builder#addWords}): one per line, only the text before the first
 * TAB; blank lines and lines starting with {@code #} are ignored; syllables are split on spaces, {@code -} and
 * {@code _} ("ô-tô" = "ô tô"). An entry is kept only with 1–{@value #MAX_SYLLABLES} syllables, each made of Latin
 * letters and combining marks; any other line (digits, punctuation, longer sayings, other scripts such as Japanese,
 * whose words are not syllables) is skipped. Skipped lines and repeated entries are counted in {@link #stats()}.
 *
 * <p>Corpus ({@link Builder#addCorpusText}): only lines holding a Vietnamese letter (a vowel with a Vietnamese tone or
 * vowel mark, or đ) are read, so English documentation and code are not counted. A syllable is a run of Latin letters
 * and combining marks; a letter of another script ends it and is not counted (a Japanese word inside a Vietnamese line
 * is no syllable). Two syllables form a pair only when nothing but spaces (tabs and no-break spaces too) stands
 * between them: punctuation, digits, other scripts and line ends break pairs.
 *
 * <p>Immutable: a built lexicon never changes (the builder may go on and build another), the lists it returns are
 * unmodifiable, and entries come sorted by their text ({@link String#compareTo}), so no order depends on the JVM.
 */
public final class Lexicon {

    /** Longest entry kept, in syllables: longer lines of a word list are sayings or sentences, not words. */
    public static final int MAX_SYLLABLES = 6;

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    /** Between the syllables of a word-list entry: spaces, "_" and hyphens ("ô-tô"). */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Z}_\\-\\u2010\\u2011]+");
    /** The letters only Vietnamese text has: vowels with a tone or vowel mark, and đ, both cases. */
    private static final BitSet VIETNAMESE_LETTERS = vietnameseLetters();
    /** Low bits of an occurrence (see {@link Occurrences}) that hold the syllable's position in its entry (0–5). */
    private static final int POSITION_BITS = 3;
    private static final int POSITION_MASK = (1 << POSITION_BITS) - 1;

    /**
     * Where a folded run sits in an entry: {@code entry.subList(from, from + run length)} folds to the run.
     *
     * @param entry the dictionary entry, canonical syllables
     * @param from  index of the entry's syllable where the run starts
     */
    public record Match(List<String> entry, int from) {
    }

    /**
     * What the word lists gave, so a report can say how much of a dictionary was used.
     *
     * @param entries    entries kept (= {@link #entryCount()})
     * @param skipped    lines that were not an entry (digits, punctuation, other scripts, too many syllables);
     *                   blank lines and comments are not counted
     * @param duplicates lines that repeated an entry already kept (after canonicalising: "hoà bình" = "hòa bình")
     */
    public record Stats(int entries, int skipped, int duplicates) {
    }

    /**
     * Where one folded syllable occurs. {@code at}: one int per occurrence, the entry's index shifted left by
     * {@link #POSITION_BITS} plus the syllable's position, ascending (entry order, then position). {@code matches}
     * and {@code entries}: the answers of a one-syllable run, the commonest lookup, made once.
     */
    private record Occurrences(int[] at, List<Match> matches, List<List<String>> entries) {
    }

    private final UnaryOperator<String> canonical;
    private final List<List<String>> entries;
    private final Set<List<String>> entrySet;
    private final Set<String> entrySyllables;
    /** The folded syllables of each entry, same index as {@link #entries}. */
    private final String[][] foldedEntries;
    /** Folded syllable → where it occurs, so a lookup reads only the entries holding a syllable of the run. */
    private final Map<String, Occurrences> postings;
    private final int maxEntryLength;
    private final Map<String, Long> unigrams;
    private final Map<String, Long> pairs;
    private final long totalSyllables;
    private final Stats stats;

    private Lexicon(Builder builder) {
        this.canonical = builder.canonical;
        List<List<String>> sorted = sortedByText(builder.entries);
        this.entries = Collections.unmodifiableList(sorted);
        this.entrySet = Set.copyOf(sorted);
        this.foldedEntries = new String[sorted.size()][];
        Set<String> syllables = new HashSet<>();
        Map<String, String> folds = new HashMap<>();
        Map<String, IntList> occurrences = new HashMap<>();
        int longest = 0;
        for (int index = 0; index < sorted.size(); index++) {
            List<String> entry = sorted.get(index);
            String[] folded = new String[entry.size()];
            for (int position = 0; position < folded.length; position++) {
                String syllable = entry.get(position);
                syllables.add(syllable);
                folded[position] = folds.computeIfAbsent(syllable, VietnameseText::fold);
                occurrences.computeIfAbsent(folded[position], key -> new IntList())
                        .add(index << POSITION_BITS | position);
            }
            foldedEntries[index] = folded;
            longest = Math.max(longest, folded.length);
        }
        this.entrySyllables = Set.copyOf(syllables);
        this.postings = new HashMap<>(occurrences.size() * 2);
        occurrences.forEach((syllable, list) -> postings.put(syllable, occurrences(entries, list.toArray())));
        this.maxEntryLength = longest;
        this.unigrams = counts(builder.unigrams);
        this.pairs = counts(builder.pairs);
        this.totalSyllables = builder.totalSyllables;
        this.stats = new Stats(sorted.size(), builder.skipped, builder.duplicates);
    }

    /**
     * A builder whose syllables go through {@code canonicalSyllable} after lower case and NFC (the tool passes
     * {@code VietSyllables::canonical}).
     */
    public static Builder builder(UnaryOperator<String> canonicalSyllable) {
        return new Builder(canonicalSyllable);
    }

    /** Every entry, canonical syllables, sorted by its text joined with spaces. */
    public List<List<String>> entries() {
        return entries;
    }

    /** True when these syllables (any case, NFC or NFD, either tone-mark placement) are one entry. */
    public boolean isEntry(List<String> syllables) {
        List<String> key = new ArrayList<>(syllables.size());
        for (String syllable : syllables) {
            key.add(canonicalOf(canonical, Objects.requireNonNull(syllable, "syllable")));
        }
        return entrySet.contains(key);
    }

    public int entryCount() {
        return entries.size();
    }

    /** The most syllables of an entry, 0 without entries. */
    public int maxEntryLength() {
        return maxEntryLength;
    }

    /**
     * The entries whose folded syllables hold {@code foldedSyllables} as a consecutive run anywhere ("dam" →
     * "đám cưới", "đàm phán", "mưa dầm"), each once, in entry order. See {@link #entriesWithFoldedAt}.
     */
    public List<List<String>> entriesWithFolded(List<String> foldedSyllables) {
        String[] run = foldedRun(foldedSyllables);
        if (run.length == 1) {
            Occurrences occurrences = postings.get(run[0]);
            return occurrences == null ? List.of() : occurrences.entries();
        }
        List<List<String>> found = new ArrayList<>();
        int last = -1;
        for (int match : matchesOf(run)) {
            int index = match >>> POSITION_BITS;
            if (index != last) {
                last = index;
                found.add(entries.get(index));
            }
        }
        return Collections.unmodifiableList(found);
    }

    /**
     * Every place where the folded run occurs in an entry, sorted by entry and then position; an entry holding the
     * run twice gives two matches ("dam" in "đăm đắm" at 0 and 1). The syllables are expected folded (lower case, no
     * marks, đ as d); others are folded first. An empty run, or one longer than every entry, finds nothing.
     */
    public List<Match> entriesWithFoldedAt(List<String> foldedSyllables) {
        String[] run = foldedRun(foldedSyllables);
        if (run.length == 1) {
            Occurrences occurrences = postings.get(run[0]);
            return occurrences == null ? List.of() : occurrences.matches();
        }
        int[] found = matchesOf(run);
        List<Match> matches = new ArrayList<>(found.length);
        for (int match : found) {
            matches.add(new Match(entries.get(match >>> POSITION_BITS), match & POSITION_MASK));
        }
        return Collections.unmodifiableList(matches);
    }

    /** How often the syllable occurs in the corpus (any case or placement). */
    public long count(String syllable) {
        return unigrams.getOrDefault(canonicalOf(canonical, syllable), 0L);
    }

    /** How often {@code first} is followed by {@code second}, only spaces between them, in the corpus. */
    public long count(String first, String second) {
        return pairs.getOrDefault(pairKey(canonicalOf(canonical, first), canonicalOf(canonical, second)), 0L);
    }

    /** Every syllable counted in the corpus. */
    public long totalSyllables() {
        return totalSyllables;
    }

    /** True when the syllable is part of some entry or was counted in the corpus. */
    public boolean known(String syllable) {
        String key = canonicalOf(canonical, syllable);
        return entrySyllables.contains(key) || unigrams.containsKey(key);
    }

    public Stats stats() {
        return stats;
    }

    /**
     * Where the run starts, encoded like an occurrence (entry index, start), in order. Reads the occurrences of the
     * run's rarest syllable only and checks the rest of the run around each.
     */
    private int[] matchesOf(String[] run) {
        if (run.length == 0 || run.length > maxEntryLength) {
            return new int[0];
        }
        int pivot = -1;
        int[] fewest = null;
        for (int i = 0; i < run.length; i++) {
            Occurrences occurrences = postings.get(run[i]);
            if (occurrences == null) {
                return new int[0];
            }
            if (fewest == null || occurrences.at().length < fewest.length) {
                fewest = occurrences.at();
                pivot = i;
            }
        }
        IntList found = new IntList();
        for (int occurrence : fewest) {
            int index = occurrence >>> POSITION_BITS;
            int from = (occurrence & POSITION_MASK) - pivot;
            if (from >= 0 && runAt(foldedEntries[index], from, run)) {
                found.add(index << POSITION_BITS | from);
            }
        }
        return found.toArray();
    }

    /** The occurrences of one folded syllable with the answers of a one-syllable run made from them. */
    private static Occurrences occurrences(List<List<String>> entries, int[] at) {
        List<Match> matches = new ArrayList<>(at.length);
        List<List<String>> distinct = new ArrayList<>();
        for (int occurrence : at) {
            List<String> entry = entries.get(occurrence >>> POSITION_BITS);
            matches.add(new Match(entry, occurrence & POSITION_MASK));
            if (distinct.isEmpty() || distinct.get(distinct.size() - 1) != entry) {
                distinct.add(entry);
            }
        }
        return new Occurrences(at, Collections.unmodifiableList(matches), Collections.unmodifiableList(distinct));
    }

    private static boolean runAt(String[] folded, int from, String[] run) {
        if (from + run.length > folded.length) {
            return false;
        }
        for (int i = 0; i < run.length; i++) {
            if (!folded[from + i].equals(run[i])) {
                return false;
            }
        }
        return true;
    }

    private static String[] foldedRun(List<String> foldedSyllables) {
        String[] run = new String[foldedSyllables.size()];
        for (int i = 0; i < run.length; i++) {
            String syllable = Objects.requireNonNull(foldedSyllables.get(i), "folded syllable");
            run[i] = isLowerAscii(syllable) ? syllable : VietnameseText.fold(syllable);
        }
        return run;
    }

    private static boolean isLowerAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 'a' || c > 'z') {
                return false;
            }
        }
        return !text.isEmpty();
    }

    private static List<List<String>> sortedByText(Collection<List<String>> entries) {
        Map<String, List<String>> byText = new HashMap<>(entries.size() * 2);
        for (List<String> entry : entries) {
            byText.put(String.join(" ", entry), entry);
        }
        List<String> texts = new ArrayList<>(byText.keySet());
        Collections.sort(texts);
        List<List<String>> sorted = new ArrayList<>(texts.size());
        for (String text : texts) {
            sorted.add(byText.get(text));
        }
        return sorted;
    }

    private static Map<String, Long> counts(Map<String, long[]> counters) {
        Map<String, Long> counts = new HashMap<>(counters.size() * 2);
        counters.forEach((key, counter) -> counts.put(key, counter[0]));
        return counts;
    }

    private static String pairKey(String first, String second) {
        return first + ' ' + second;
    }

    /** Lower case, NFC, then the caller's canonical placement; as written when the canonicaliser rejects it. */
    private static String canonicalOf(UnaryOperator<String> canonical, String syllable) {
        String lower = Normalizer.normalize(
                Normalizer.normalize(syllable, Normalizer.Form.NFC).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
        String result;
        try {
            result = canonical.apply(lower);
        } catch (RuntimeException notAVietnameseSyllable) {
            return lower;
        }
        return result == null || result.isEmpty() ? lower : Normalizer.normalize(result, Normalizer.Form.NFC);
    }

    private static boolean isLatinLetter(int codePoint) {
        if (codePoint < 0x80) {
            int lower = codePoint | 0x20;
            return lower >= 'a' && lower <= 'z';
        }
        return Character.isLetter(codePoint) && Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN;
    }

    private static boolean isMark(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean isSpace(int codePoint) {
        return codePoint == '\t' || Character.isSpaceChar(codePoint);
    }

    /** A Latin letter followed by Latin letters and combining marks only. */
    private static boolean isLatinWord(String text) {
        int first = text.codePointAt(0);
        if (!isLatinLetter(first)) {
            return false;
        }
        for (int i = Character.charCount(first); i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            if (!isLatinLetter(codePoint) && !isMark(codePoint)) {
                return false;
            }
            i += Character.charCount(codePoint);
        }
        return true;
    }

    /** True when the NFC line holds a letter only Vietnamese uses (see {@link #VIETNAMESE_LETTERS}). */
    private static boolean hasVietnameseLetter(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c >= 0xC0 && VIETNAMESE_LETTERS.get(c)) {
                return true;
            }
        }
        return false;
    }

    /** The 12 vowels × 5 tone marks, the 6 bare vowels with a vowel mark, and đ; lower and upper case (134). */
    private static BitSet vietnameseLetters() {
        BitSet letters = new BitSet();
        String tones = "̣̀́̉̃";
        for (char vowel : "aăâeêioôơuưy".toCharArray()) {
            if (vowel > 0x7F) {
                addBothCases(letters, String.valueOf(vowel));
            }
            for (char tone : tones.toCharArray()) {
                addBothCases(letters, Normalizer.normalize("" + vowel + tone, Normalizer.Form.NFC));
            }
        }
        addBothCases(letters, "đ");
        return letters;
    }

    private static void addBothCases(BitSet letters, String letter) {
        letters.set(letter.charAt(0));
        letters.set(letter.toUpperCase(Locale.ROOT).charAt(0));
    }

    /** Collects entries and corpus counts; {@link #build()} copies them into an immutable {@link Lexicon}. */
    public static final class Builder {

        private final UnaryOperator<String> canonical;
        /** Raw token → canonical syllable: the canonicaliser runs once per distinct spelling. */
        private final Map<String, String> canonicalMemo = new HashMap<>();
        private final Set<List<String>> entries = new HashSet<>();
        private final Map<String, long[]> unigrams = new HashMap<>();
        private final Map<String, long[]> pairs = new HashMap<>();
        private long totalSyllables;
        private int skipped;
        private int duplicates;

        private Builder(UnaryOperator<String> canonical) {
            this.canonical = Objects.requireNonNull(canonical, "canonicalSyllable");
        }

        /**
         * Reads a word list: UTF-8 (a BOM is fine, bytes that are not UTF-8 make their line skipped), one entry per
         * line, any line ends.
         */
        public Builder addWordList(Path file) throws IOException {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    addEntryLine(line);
                }
            }
            return this;
        }

        /** Adds entries read like the lines of a word list (TAB, comments and skips included). */
        public Builder addWords(Collection<String> entries) {
            for (String entry : entries) {
                for (String line : LINE_BREAK.split(Objects.requireNonNull(entry, "entry"), -1)) {
                    addEntryLine(line);
                }
            }
            return this;
        }

        /** Counts the syllables and adjacent pairs of the text's Vietnamese lines. */
        public Builder addCorpusText(String text) {
            for (String line : LINE_BREAK.split(Normalizer.normalize(text, Normalizer.Form.NFC), -1)) {
                if (hasVietnameseLetter(line)) {
                    countLine(line);
                }
            }
            return this;
        }

        public Lexicon build() {
            return new Lexicon(this);
        }

        private void addEntryLine(String line) {
            String text = line;
            while (text.startsWith("﻿")) {
                text = text.substring(1);
            }
            int tab = text.indexOf('\t');
            text = (tab >= 0 ? text.substring(0, tab) : text).strip();
            if (text.isEmpty() || text.startsWith("#")) {
                return;
            }
            List<String> entry = parseEntry(text);
            if (entry == null) {
                skipped++;
            } else if (!entries.add(entry)) {
                duplicates++;
            }
        }

        /** The entry's canonical syllables, or null when the text is not an entry. */
        private List<String> parseEntry(String text) {
            List<String> syllables = new ArrayList<>();
            for (String piece : SEPARATORS.split(Normalizer.normalize(text, Normalizer.Form.NFC))) {
                if (piece.isEmpty()) {
                    continue;
                }
                if (!isLatinWord(piece) || syllables.size() == MAX_SYLLABLES) {
                    return null;
                }
                syllables.add(canonical(piece));
            }
            return syllables.isEmpty() ? null : List.copyOf(syllables);
        }

        private void countLine(String line) {
            String previous = null;
            boolean onlySpaces = false;
            int i = 0;
            while (i < line.length()) {
                int codePoint = line.codePointAt(i);
                if (!isLatinLetter(codePoint)) {
                    onlySpaces &= isSpace(codePoint);
                    i += Character.charCount(codePoint);
                    continue;
                }
                int end = i + Character.charCount(codePoint);
                while (end < line.length()) {
                    int next = line.codePointAt(end);
                    if (!isLatinLetter(next) && !isMark(next)) {
                        break;
                    }
                    end += Character.charCount(next);
                }
                String syllable = canonical(line.substring(i, end));
                increment(unigrams, syllable);
                totalSyllables++;
                if (previous != null && onlySpaces) {
                    increment(pairs, pairKey(previous, syllable));
                }
                previous = syllable;
                onlySpaces = true;
                i = end;
            }
        }

        private String canonical(String token) {
            return canonicalMemo.computeIfAbsent(token, raw -> canonicalOf(canonical, raw));
        }

        private static void increment(Map<String, long[]> counters, String key) {
            counters.computeIfAbsent(key, k -> new long[1])[0]++;
        }
    }

    /** A growable list of ints, so the index holds no boxed numbers. */
    private static final class IntList {

        private int[] items = new int[4];
        private int size;

        void add(int value) {
            if (size == items.length) {
                items = Arrays.copyOf(items, size * 2);
            }
            items[size++] = value;
        }

        int[] toArray() {
            return Arrays.copyOf(items, size);
        }
    }
}
