package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lists, for one banned keyword, the harmless Vietnamese readings that collide with it, and asks the real filter
 * (through a {@link FilterProbe}) what it does with each. Offline developer tool behind the keyword collision report;
 * it never changes what the filter decides.
 *
 * <p>A keyword is analysed when it is written in Latin letters and at least one of its words reads as a Vietnamese
 * syllable once its accents are left out ({@link VietSyllables#spellings}); words that do not ("online", "fb88",
 * "game") stay as written in every candidate. Japanese and Chinese keywords are skipped ({@link Skip}).
 *
 * <p>Candidates, each a phrase of canonical syllables ({@link VietSyllables#canonical}) with the span
 * {@code [from, to)} where the keyword's letters sit (the span always folds to the keyword's folded words):
 * <ul>
 *   <li>{@link Kind#ACCENT}: the keyword's own letters with other accents ("co bac" → "có bác", "cô bác"; "nha tho" →
 *       "nhà thờ"), found by a beam search over the positions ({@link Settings#beamWidth} readings kept after each
 *       position). Never the keyword itself (compared canonically, so either tone-mark placement), nor its letters
 *       without any accent: that is the keyword typed without accents, which the filter must keep refusing.</li>
 *   <li>{@link Kind#COMPOUND}: a dictionary entry of two or more syllables lies inside the keyword's letters, covers
 *       them, or runs into or out of them: entry suffix = keyword prefix ("bạn gái" + "gọi" for "gái gọi"), entry
 *       prefix = keyword suffix ("mai" + "đám cưới" for "mại dâm", "đi" + "khách sạn" for "đi khách"), entry around
 *       the keyword ("nổi da gà" for "đá gà"). The entry's syllables over the keyword fold to the keyword's letters; at
 *       most {@link Settings#contextMax} of its syllables stand outside the keyword on each side. The keyword's
 *       positions the entry does not cover are filled with the keyword's own spelling and the other spellings of
 *       those letters the lexicon knows, commonest first ({@link Settings#fillMax} per position): "bận" + "đám cưới"
 *       and "bàn" + "đàm phán" for "bán dâm". A reading of the letters that holds such an entry is a compound
 *       too.</li>
 * </ul>
 *
 * <p>Score (plausibility as harmless Vietnamese; higher first, ties by phrase text, then span):
 * <pre>
 *   score = U + L − unknownPenalty × K
 *   U = mean over the syllables of log10(1 + corpus count of the syllable)
 *   L = mean over neighbouring pairs of: entryWeight when both lie inside one dictionary entry of ≥ 2 syllables
 *       found in the phrase, else log10(1 + corpus count of the pair)                      (0 for one syllable)
 *   K = number of syllables known neither from the dictionary nor from the corpus (words kept as written excluded)
 * </pre>
 * With the defaults ({@link Settings#defaults()}: entryWeight 3, unknownPenalty 1) a pair inside a dictionary word
 * weighs as much as a pair seen 999 times in the corpus.
 *
 * <p>Which candidates are kept ({@link Settings#topPerKeyword} at most): every reading of the same letters typed
 * without accents (same folded phrase and span) is one text for a writer who leaves accents out, so the list
 * groups them. The keyword's letters alone come first, with their best {@link Settings#accentReadings} readings;
 * then every other text, best text first (a text ranks by its best reading), with its best
 * {@link Settings#readingsPerFold} readings. The reading that keeps the keyword's own spelling inside a longer phrase
 * ("bán dâm" in "bán dâm ô") is always kept besides: the filter refuses it even written with accents. The readings
 * left out of a text are not lost from sight: those the filter refuses written with accents are named in the status
 * of the reading shown ({@link Status#sameLetters}).
 *
 * <p>Before that cut, a candidate holding any banned keyword word for word (same canonical syllables, either tone-mark
 * placement) is dropped unless a dictionary entry of the phrase crosses an edge of that keyword
 * ({@link #uncrossedKeyword}): "nhắn đi khách" is "đi khách" in other company and the filter is right to refuse it,
 * while "bạn gái gọi" ("bạn gái" crosses "gái gọi") and "số đề tài" ("đề tài" crosses "số đề") stay. The candidates
 * dropped so are counted ({@link Analysis#verbatimDropped}), and better ones take their places.
 *
 * <p>Evidence tier of a candidate ({@link Tier}), best first: A = a dictionary entry covers or crosses the keyword's
 * letters; B = no such entry, but a pair of neighbouring syllables touching them occurs in the corpus; C = only
 * single-syllable counts. When some of the letters are read differently from the keyword, the entry or pair must be
 * over one of those syllables ("công việc" says nothing about "nhé" in "công việc nhé lương cáo"); entries and pairs
 * made only of the keyword's own words, spelled as the keyword spells them, never count.
 *
 * <p>Status of each kept candidate ({@link Status}), from the real filter with every keyword: blocked written with
 * accents (both tone-mark placements tried, since the filter compares accented words letter for letter, "hoà" ≠
 * "hòa"), blocked typed without accents, which everyday phrases exempt a form that would be blocked without them,
 * and whether adding the phrase to the everyday list fixes it without opening a gap for people who drop accents to
 * hide the keyword. A phrase that holds a banned keyword word for word, or whose letters without accents are those of
 * such a reading, is never offered as safe to add: a person must decide ({@link Verdict#READER}, {@link Doubt}).
 *
 * <p>The lexicon must be built with {@code VietSyllables::canonical} as its canonicaliser.
 */
public final class CollisionFinder {

    /** How a candidate relates to the keyword. */
    public enum Kind {
        /** The keyword's own letters read with other accents, no dictionary entry involved. */
        ACCENT,
        /** A dictionary entry of two or more syllables lies inside, covers or runs into or out of the letters. */
        COMPOUND
    }

    /**
     * How well the dictionary and the corpus back a candidate as ordinary Vietnamese, best first. An entry or pair made
     * only of the keyword's own words, spelled as the keyword spells them ("hàng đầu" in "nhà cài hàng đầu" for "nhà
     * cái hàng đầu"), does not count.
     */
    public enum Tier {
        /** A dictionary entry of two or more syllables covers or crosses the keyword's letters. */
        A,
        /** No such entry, but a pair of neighbouring syllables touching the keyword's letters occurs in the corpus. */
        B,
        /** Only the counts of single syllables: usually not a real phrase ("cá do", "so đề"). */
        C
    }

    /** What the report advises for a blocked candidate ({@link Status#verdict}). */
    public enum Verdict {
        /**
         * Adding the phrase lets every form of it pass, and the keyword alone, its letters with accents partly left
         * out and the phrase typed without accents in an accented sentence stay refused: "thêm được, có đánh đổi".
         * Never free: under the filter's rule the accented phrase also exempts every text typed wholly without
         * accents that holds its letters, whatever follows, so an advertisement hiding a keyword in those letters
         * passes ({@link Status#cost}).
         */
        TRADE_OFF,
        /**
         * The phrase holds a banned keyword word for word, or reads as such a phrase without accents ({@link Doubt}):
         * adding it would let that text through, so a person decides ("cần người đọc quyết định").
         */
        READER,
        /** Adding the phrase would let a text hiding the keyword through ("mở kẽ hở"). */
        GAP,
        /** Adding the phrase is not enough: another keyword still refuses a form ("chưa đủ"). */
        NOT_ENOUGH
    }

    /**
     * Why adding a phrase needs a person's decision, and the text that shows it. Three cases: the phrase holds a
     * banned keyword word for word; its letters without accents are those of a reading that does ({@code
     * sharesWith}); or it holds the keyword with the accents of some of its letters left out ({@code hidden}), which
     * the filter reads as the keyword hidden in an accented text. In each, an advertisement passes once the phrase is
     * added, with accents in the first and third case.
     *
     * @param keyword        the banned keyword the phrase, or {@code sharesWith}, holds word for word, or that
     *                       {@code hidden} hides
     * @param sharesWith     null when the phrase itself holds the keyword; else the reading holding it whose letters
     *                       without accents are the phrase's ("em gái gọi giá rẻ" for "em gái gợi giá rẻ")
     * @param test           a text using the keyword in its harmful sense: the phrase (or {@code sharesWith}) in an
     *                       advertisement ({@link #advertisement}), typed without accents when {@code sharesWith} is
     *                       set
     * @param blockedToday   the keyword the filter finds in {@code test} today, null when it passes already
     * @param passesIfAdded  whether {@code test} passes once the phrase is added to the everyday list
     * @param hidden         the keyword's letters as the phrase writes them when they are the keyword with some
     *                       accents left out ("no hũ" in "ăn no hũ" for "nổ hũ") and neither case above applies; else
     *                       null
     */
    public record Doubt(String keyword, String sharesWith, String test, String blockedToday, boolean passesIfAdded,
                        String hidden) {
    }

    /** Typed after the phrase in a cost example: an ordinary advertisement's words, no keyword among them. */
    public static final String COST_TAIL = " uy tin, lien he ngay";

    /**
     * The price of adding a {@link Verdict#TRADE_OFF} phrase, shown with the row: an advertisement typed without
     * accents that the filter refuses today and lets through once the phrase is on the everyday list.
     *
     * @param keyword the banned keyword whose letters the phrase holds without accents, on word boundaries (the row's
     *                own keyword first, then any other, in list order)
     * @param reading the phrase with that keyword's own spelling in their place: what the text says ("cá cược họp"
     *                for "cả cuộc họp")
     * @param text    the reading typed without accents, then {@link #COST_TAIL}: "ca cuoc hop uy tin, lien he ngay"
     */
    public record Cost(String keyword, String reading, String text) {
    }

    /** Why a keyword is not analysed. */
    public enum Skip {
        /** Not written in Latin letters (Japanese, Chinese): the filter finds it anywhere, no accents to leave out. */
        NOT_LATIN,
        /** Latin letters, but no word reads as a Vietnamese syllable ("fb88", "casino online", "sugar daddy"). */
        NO_VIETNAMESE_SYLLABLE
    }

    /**
     * Limits and weights.
     *
     * @param topPerKeyword   candidates kept per keyword
     * @param accentReadings  readings kept of the keyword's letters alone (the text every keyword collides with once
     *                        typed without accents: "co bac" → "có bác", "cô bác", "cơ bậc"…)
     * @param readingsPerFold readings kept of any other text typed without accents (same folded phrase and span): they
     *                        are one text once accents are left out, so more of them would only push other collisions
     *                        out of the list. The reading that spells the keyword itself is always kept besides.
     * @param contextMax      dictionary syllables allowed outside the keyword on each side
     * @param beamWidth       readings kept after each position by the accent search
     * @param fillMax         spellings tried at a position a dictionary entry does not cover (the keyword's own one
     *                        included); also the number of fill combinations kept per entry
     * @param entryWeight     link of two neighbouring syllables inside a dictionary entry, in the score
     * @param unknownPenalty  taken off per syllable known neither from the dictionary nor from the corpus
     */
    public record Settings(int topPerKeyword, int accentReadings, int readingsPerFold, int contextMax, int beamWidth,
                           int fillMax, double entryWeight, double unknownPenalty) {

        public Settings {
            if (topPerKeyword < 1 || accentReadings < 1 || readingsPerFold < 1 || contextMax < 0 || beamWidth < 1
                    || fillMax < 1 || entryWeight < 0 || unknownPenalty < 0) {
                throw new IllegalArgumentException("invalid collision finder settings");
            }
        }

        /**
         * 80 per keyword, 8 readings of the keyword's letters, 2 of any other text without accents, 3 syllables of
         * context, beam 2000, 10 fills, entry link 3, unknown penalty 1. Two readings per text: the best two are often
         * a few hundredths apart, and one new document in the repository swaps them ("công việc nhé lương cáo" and
         * "… cao" after a page holding 18 "cao" and 8 "cáo" was added), so with one the list changed with the corpus.
         * 80 per keyword: with a dictionary of a few thousand entries the many compounds of a common syllable ("báo
         * cáo", "bảo hiểm", "báo trước"… for "gái bao") pushed "gái bao nhiêu" and "gái bao giờ" (everyday phrases of
         * the oracle test) past 30 readings at one per text, past 60 at two; at 80 they stay with 1,900 and 3,700
         * entries.
         */
        public static Settings defaults() {
            return new Settings(80, 8, 2, 3, 2000, 10, 3.0, 1.0);
        }

        public Settings withTopPerKeyword(int top) {
            return new Settings(top, accentReadings, readingsPerFold, contextMax, beamWidth, fillMax, entryWeight,
                    unknownPenalty);
        }

        public Settings withReadings(int accent, int perFold) {
            return new Settings(topPerKeyword, accent, perFold, contextMax, beamWidth, fillMax, entryWeight,
                    unknownPenalty);
        }

        public Settings withBeamWidth(int width) {
            return new Settings(topPerKeyword, accentReadings, readingsPerFold, contextMax, width, fillMax,
                    entryWeight, unknownPenalty);
        }

        public Settings withFillMax(int fills) {
            return new Settings(topPerKeyword, accentReadings, readingsPerFold, contextMax, beamWidth, fills,
                    entryWeight, unknownPenalty);
        }

        public Settings withEntryWeight(double weight) {
            return new Settings(topPerKeyword, accentReadings, readingsPerFold, contextMax, beamWidth, fillMax,
                    weight, unknownPenalty);
        }
    }

    /**
     * A harmless reading that collides with a keyword.
     *
     * @param keyword      the keyword, as written in the list
     * @param syllables    the phrase, canonical syllables (words without a Vietnamese reading as written, lower case)
     * @param from         first syllable of the keyword's letters
     * @param to           end (exclusive) of the keyword's letters; {@code to - from} = the keyword's word count
     * @param kind         how it relates to the keyword
     * @param keepsKeyword the span is the keyword itself (canonically): harmless only by the words around it
     * @param score        plausibility, see the class comment
     * @param tier         evidence tier, see {@link Tier}
     * @param entries      dictionary entries of two or more syllables found in the phrase, in order
     * @param evidence     the numbers behind the score
     */
    public record Candidate(String keyword, List<String> syllables, int from, int to, Kind kind,
                            boolean keepsKeyword, double score, Tier tier, List<String> entries, String evidence) {

        public Candidate {
            syllables = List.copyOf(syllables);
            entries = List.copyOf(entries);
        }

        /** The phrase, syllables joined with spaces. */
        public String phrase() {
            return String.join(" ", syllables);
        }

        /** The syllables over the keyword's letters. */
        public List<String> span() {
            return syllables.subList(from, to);
        }
    }

    /**
     * What the real filter does with a candidate, all keywords checked.
     *
     * @param accented             the phrase with accents, canonical tone-mark placement ("hòa")
     * @param accentedNewer        the phrase in the newer placement ("hoà"), null when it is spelled the same
     * @param blockedAccented      the keyword found in {@code accented}, null when it passes
     * @param blockedAccentedNewer the keyword found in {@code accentedNewer}, null when it passes or does not exist
     * @param unaccented           the phrase typed without accents
     * @param blockedUnaccented    the keyword found in {@code unaccented}, null when it passes
     * @param exemptAccented       everyday phrases that let an accented form pass (it would be blocked without them)
     * @param exemptUnaccented     the same for the form without accents
     * @param fixIfAdded           null when no form is blocked; else true when adding the phrase (both placements) to
     *                             the everyday list lets every form pass
     * @param stillBlocksEvasion   null when no form is blocked; else true when adding the phrase lets none of the
     *                             evasion texts through that the current list refuses. Evasion texts: every keyword
     *                             involved alone, as written and without accents, the keyword letters of the phrase
     *                             when they only leave accents out ({@link #partlyUnaccented}: "lo đề"), and the
     *                             phrase typed without accents inside an accented sentence ({@link #evasionSentence})
     * @param leaks                the evasion texts the current list refuses and the phrase would let through (empty
     *                             when {@code stillBlocksEvasion} is not false)
     * @param alreadyOpen          the evasion texts that pass even with the current list: a gap of the list as it is
     *                             ("lo de" alone, let through by "lo để"), not one this phrase would open
     * @param doubt                null when no form is blocked or nothing calls for a person; else why adding the
     *                             phrase needs one, its test text being one of the evasion texts
     * @param sameLetters          other readings of the same text typed without accents that the list does not show
     *                             and that the filter refuses written with accents ("ngày mai dâm" behind "ngày mai
     *                             đậm"), best first
     * @param cost                 for a {@link Verdict#TRADE_OFF} phrase, the first advertisement its addition lets
     *                             through; null otherwise, and null for such a phrase when none was found (the row
     *                             says so: an unexplained trade-off)
     */
    public record Status(String accented, String accentedNewer, String blockedAccented, String blockedAccentedNewer,
                         String unaccented, String blockedUnaccented, List<String> exemptAccented,
                         List<String> exemptUnaccented, Boolean fixIfAdded, Boolean stillBlocksEvasion,
                         List<String> leaks, List<String> alreadyOpen, Doubt doubt, List<String> sameLetters,
                         Cost cost) {

        public Status {
            exemptAccented = List.copyOf(exemptAccented);
            exemptUnaccented = List.copyOf(exemptUnaccented);
            leaks = List.copyOf(leaks);
            alreadyOpen = List.copyOf(alreadyOpen);
            sameLetters = List.copyOf(sameLetters);
        }

        /**
         * Null when no form is blocked; else {@link Verdict#READER} when there is a {@link #doubt}, then
         * {@link Verdict#NOT_ENOUGH}, {@link Verdict#GAP}, {@link Verdict#TRADE_OFF}.
         */
        public Verdict verdict() {
            if (fixIfAdded == null) {
                return null;
            }
            if (doubt != null) {
                return Verdict.READER;
            }
            if (!fixIfAdded) {
                return Verdict.NOT_ENOUGH;
            }
            return Boolean.TRUE.equals(stillBlocksEvasion) ? Verdict.TRADE_OFF : Verdict.GAP;
        }

        public boolean blockedWithAccents() {
            return blockedAccented != null || blockedAccentedNewer != null;
        }

        public boolean blockedWithoutAccents() {
            return blockedUnaccented != null;
        }

        public boolean blocked() {
            return blockedWithAccents() || blockedWithoutAccents();
        }

        public boolean exempted() {
            return !exemptAccented.isEmpty() || !exemptUnaccented.isEmpty();
        }

        /** Adding the phrase to the everyday list would fix it but let people hide the keyword. */
        public boolean opensGap() {
            return Boolean.TRUE.equals(fixIfAdded) && Boolean.FALSE.equals(stillBlocksEvasion);
        }

        /** A person must decide ({@link Verdict#READER}). */
        public boolean needsReader() {
            return verdict() == Verdict.READER;
        }

        /** The strings to add to the everyday list: the phrase, and its newer placement when there is one. */
        public List<String> everydayEntries() {
            return accentedNewer == null ? List.of(accented) : List.of(accented, accentedNewer);
        }
    }

    /** A candidate and what the filter does with it. */
    public record Finding(Candidate candidate, Status status) {
    }

    /**
     * The result for one keyword.
     *
     * @param keyword         as written in the list
     * @param skip            why it was not analysed, null when it was
     * @param findings        the kept candidates, best first (empty when skipped)
     * @param verbatimDropped candidates that would have been kept but hold a banned keyword word for word with no
     *                        dictionary entry crossing it ({@link #uncrossedKeyword}); others took their places
     * @param cutOff          readings the list would show but left out to stay within
     *                        {@link Settings#topPerKeyword} (0 when the keyword has fewer)
     */
    public record Analysis(String keyword, Skip skip, List<Finding> findings, int verbatimDropped, int cutOff) {

        public Analysis {
            findings = List.copyOf(findings);
        }

        public boolean analysed() {
            return skip == null;
        }
    }

    /** Words as the filter splits them: runs of letters, marks and digits. */
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Comparator<Partial> BEST_PARTIAL =
            Comparator.comparingDouble(Partial::gain).reversed().thenComparing(Partial::text);
    private static final Comparator<Candidate> BEST =
            Comparator.comparingDouble(Candidate::score).reversed().thenComparing(Candidate::phrase)
                    .thenComparingInt(Candidate::from);

    private final Lexicon lexicon;
    private final FilterProbe probe;
    private final List<String> keywords;
    private final Settings settings;
    private final Map<String, Long> unigrams = new HashMap<>();
    private final Map<String, Long> pairs = new HashMap<>();
    private final Map<String, Boolean> known = new HashMap<>();
    private final Map<List<String>, Boolean> isEntry = new HashMap<>();
    /** Every keyword's words for {@link #uncrossedKeyword}, by each spelling of its first word. */
    private final Map<String, List<Verbatim>> verbatimByFirst = new HashMap<>();
    /** The candidates of each keyword, worked out once ({@link #candidates}, {@link #analyse}, {@link #status}). */
    private final Map<String, Selection> selections = new HashMap<>();

    /** A banned keyword as its words, canonical. */
    private record Verbatim(String keyword, List<String> words) {
    }

    /**
     * @param lexicon  dictionary entries (optional) and corpus counts, built with {@code VietSyllables::canonical}
     * @param probe    the filter
     * @param keywords every banned keyword, used for the status of each candidate and the word-for-word rule
     * @param settings limits and weights
     */
    public CollisionFinder(Lexicon lexicon, FilterProbe probe, List<String> keywords, Settings settings) {
        this.lexicon = Objects.requireNonNull(lexicon, "lexicon");
        this.probe = Objects.requireNonNull(probe, "probe");
        this.keywords = List.copyOf(keywords);
        this.settings = Objects.requireNonNull(settings, "settings");
        for (String keyword : this.keywords) {
            List<String> words = verbatimWords(keyword);
            if (words.isEmpty()) {
                continue;
            }
            Set<String> firsts = new LinkedHashSet<>();
            firsts.add(words.get(0));
            firsts.addAll(VietSyllables.placements(words.get(0)));
            for (String first : firsts) {
                verbatimByFirst.computeIfAbsent(first, key -> new ArrayList<>()).add(new Verbatim(keyword, words));
            }
        }
    }

    /** Candidates of the keyword, best first, each with its status. */
    public Analysis analyse(String keyword) {
        Selection selection = selection(keyword);
        if (selection.skip() != null) {
            return new Analysis(keyword, selection.skip(), List.of(), 0, 0);
        }
        List<Finding> findings = new ArrayList<>();
        for (Candidate candidate : selection.kept()) {
            findings.add(new Finding(candidate, status(candidate)));
        }
        return new Analysis(keyword, null, findings, selection.verbatimDropped(), selection.cutOff());
    }

    /** Candidates of the keyword, best first, without statuses; empty when the keyword is skipped. */
    public List<Candidate> candidates(String keyword) {
        return selection(keyword).kept();
    }

    private Selection selection(String keyword) {
        Selection selection = selections.get(keyword);
        if (selection == null) {
            Parsed parsed = Parsed.of(keyword);
            selection = parsed.skip() != null ? Selection.skipped(parsed.skip()) : select(parsed);
            selections.put(keyword, selection);
        }
        return selection;
    }

    /**
     * The first banned keyword the phrase holds word for word (same canonical syllables, either tone-mark placement)
     * with no dictionary entry of the phrase crossing an edge of it, or empty. An entry crosses when it starts before
     * the keyword and ends inside it, or starts inside it and ends after it: "bạn gái" in "bạn gái gọi", "đề tài" in
     * "số đề tài", "cái gì" in "nhà cái gì". Without one the phrase is the keyword in other company ("nhắn đi khách"
     * holds "đi khách"): the filter is right to refuse it, so it is no collision.
     *
     * @param syllables a phrase, canonical syllables
     */
    public Optional<String> uncrossedKeyword(List<String> syllables) {
        List<int[]> entries = null;
        for (Occurrence occurrence : occurrences(syllables)) {
            if (entries == null) {
                entries = entryRanges(syllables);
            }
            if (!crossed(entries, occurrence.from(), occurrence.to())) {
                return Optional.of(occurrence.keyword());
            }
        }
        return Optional.empty();
    }

    /**
     * The first banned keyword the phrase holds word for word, crossed by a dictionary entry or not ("số đề" in "số đề
     * tài", "gái điếm" in "cô gái điếm"), or empty. Adding such a phrase to the everyday list lets the keyword through
     * in every text holding the phrase, whatever it means there, so the report never offers it as safe.
     *
     * @param syllables a phrase, canonical syllables
     */
    public Optional<String> heldKeyword(List<String> syllables) {
        List<Occurrence> occurrences = occurrences(syllables);
        return occurrences.isEmpty() ? Optional.empty() : Optional.of(occurrences.get(0).keyword());
    }

    /** Where a banned keyword stands word for word in a phrase. */
    private record Occurrence(String keyword, int from, int to) {
    }

    /** Every banned keyword the phrase holds word for word, by position, then keyword list order. */
    private List<Occurrence> occurrences(List<String> syllables) {
        List<Occurrence> found = new ArrayList<>();
        for (int a = 0; a < syllables.size(); a++) {
            for (Verbatim keyword : verbatimByFirst.getOrDefault(syllables.get(a), List.of())) {
                int b = a + keyword.words().size();
                if (b <= syllables.size() && sameWords(syllables.subList(a, b), keyword.words())) {
                    found.add(new Occurrence(keyword.keyword(), a, b));
                }
            }
        }
        return found;
    }

    /** Whether one of the entries {@code [start, end)} crosses an edge of {@code [a, b)}. */
    private static boolean crossed(List<int[]> entries, int a, int b) {
        for (int[] entry : entries) {
            if (entry[0] < a && a < entry[1] && entry[1] < b || a < entry[0] && entry[0] < b && b < entry[1]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The candidate as the finder would score it (for the tests): {@code syllables} canonical, the keyword's letters
     * starting at {@code from}.
     */
    Candidate candidate(String keyword, List<String> syllables, int from) {
        Parsed parsed = Parsed.of(keyword);
        int to = from + parsed.size();
        return scored(parsed, syllables, from, to, syllables.subList(from, to).equals(parsed.own()));
    }

    /** A keyword's words, canonical, as the candidates spell them; empty for a keyword not in Latin letters. */
    private static List<String> verbatimWords(String keyword) {
        Parsed parsed = Parsed.of(keyword);
        if (parsed.skip() == null) {
            return parsed.own();
        }
        if (parsed.skip() == Skip.NOT_LATIN) {
            return List.of();
        }
        List<String> words = new ArrayList<>();
        Matcher m = WORD.matcher(Normalizer.normalize(keyword, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        while (m.find()) {
            words.add(m.group());
        }
        return words;
    }

    /** Same words, each either equal or the other tone-mark placement of the same syllable. */
    private static boolean sameWords(List<String> phrase, List<String> words) {
        for (int i = 0; i < words.size(); i++) {
            String a = phrase.get(i);
            String b = words.get(i);
            if (!a.equals(b) && (a.length() != b.length() || !VietSyllables.placements(b).contains(a))) {
                return false;
            }
        }
        return true;
    }

    /** Why the keyword is not analysed, empty when it is. */
    public static Optional<Skip> skipOf(String keyword) {
        return Optional.ofNullable(Parsed.of(keyword).skip());
    }

    // ---------------------------------------------------------------- the keyword

    /**
     * A keyword split into words: {@code own} = the words canonical (as written, lower case, for words without a
     * Vietnamese reading), {@code folded} = without accents, {@code options} = the spellings of each position (the
     * word itself when it has no Vietnamese reading), {@code fixed} = positions without a Vietnamese reading.
     */
    private record Parsed(String keyword, Skip skip, List<String> own, List<String> folded,
                          List<List<String>> options, boolean[] fixed) {

        static Parsed of(String keyword) {
            String text = Normalizer.normalize(keyword, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            boolean anyLetter = false;
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                i += Character.charCount(cp);
                if (Character.isLetter(cp)) {
                    anyLetter = true;
                    if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                        return skipped(keyword, Skip.NOT_LATIN);
                    }
                }
            }
            if (!anyLetter) {
                return skipped(keyword, Skip.NO_VIETNAMESE_SYLLABLE);
            }
            List<String> own = new ArrayList<>();
            List<String> folded = new ArrayList<>();
            List<List<String>> options = new ArrayList<>();
            Matcher m = WORD.matcher(text);
            boolean anySyllable = false;
            while (m.find()) {
                String word = m.group();
                String fold = VietnameseText.fold(word);
                List<String> spellings = VietSyllables.spellings(fold);
                if (spellings.isEmpty()) {
                    own.add(word);
                    folded.add(fold);
                    options.add(List.of(word));
                } else {
                    anySyllable = true;
                    own.add(VietSyllables.canonical(word));
                    folded.add(fold);
                    options.add(spellings);
                }
            }
            if (!anySyllable) {
                return skipped(keyword, Skip.NO_VIETNAMESE_SYLLABLE);
            }
            boolean[] fixed = new boolean[own.size()];
            for (int i = 0; i < fixed.length; i++) {
                fixed[i] = VietSyllables.spellings(folded.get(i)).isEmpty();
            }
            return new Parsed(keyword, null, List.copyOf(own), List.copyOf(folded), List.copyOf(options), fixed);
        }

        private static Parsed skipped(String keyword, Skip skip) {
            return new Parsed(keyword, skip, List.of(), List.of(), List.of(), new boolean[0]);
        }

        int size() {
            return own.size();
        }

        /** The keyword's letters without any accent, as canonical syllables ("lo de"): the evasion itself. */
        List<String> bare() {
            List<String> bare = new ArrayList<>(folded.size());
            for (int i = 0; i < folded.size(); i++) {
                bare.add(fixed[i] ? own.get(i) : folded.get(i));
            }
            return bare;
        }
    }

    // ---------------------------------------------------------------- candidates

    /**
     * The candidates of one keyword.
     *
     * @param skip            why the keyword is not analysed, null when it is
     * @param kept            the candidates kept, best first
     * @param verbatimDropped how many the word-for-word rule took out of that list
     * @param cutOff          readings the list would show but left out to stay within
     *                        {@link Settings#topPerKeyword}
     * @param harmful         readings that hold a banned keyword word for word ({@link #harmfulReadings}), by their
     *                        text without accents ({@link VietnameseText#fold}); the first found of each text
     * @param hidden          for each kept reading of a longer text ({@link #key}), the other readings of the same
     *                        text without accents that the list does not show, best first
     */
    private record Selection(Skip skip, List<Candidate> kept, int verbatimDropped, int cutOff,
                             Map<String, String> harmful, Map<String, List<Candidate>> hidden) {

        static Selection skipped(Skip skip) {
            return new Selection(skip, List.of(), 0, 0, Map.of(), Map.of());
        }
    }

    /** One text typed without accents (folded phrase and span): the readings shown, then those left out. */
    private record Text(List<Candidate> shown, List<Candidate> hidden) {
    }

    private Selection select(Parsed keyword) {
        Map<String, Candidate> unique = new LinkedHashMap<>();
        for (List<String> reading : accentReadings(keyword)) {
            add(unique, keyword, reading, 0);
        }
        for (Placed placed : compounds(keyword)) {
            add(unique, keyword, placed.syllables(), placed.from());
        }
        List<Candidate> all = new ArrayList<>(unique.values());
        all.sort(BEST);
        List<Candidate> allowed = new ArrayList<>(all.size());
        Set<Candidate> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Candidate candidate : all) {
            if (uncrossedKeyword(candidate.syllables()).isPresent()) {
                dropped.add(candidate);
            } else {
                allowed.add(candidate);
            }
        }
        List<Candidate> lost = new ArrayList<>();
        for (Candidate candidate : kept(shown(texts(keyword, all)))) {
            if (dropped.contains(candidate)) {
                lost.add(candidate);
            }
        }
        List<Text> texts = texts(keyword, allowed);
        List<Candidate> shown = shown(texts);
        List<Candidate> kept = kept(shown);
        Map<String, List<Candidate>> hidden = new HashMap<>();
        for (Text text : texts) {
            if (!text.hidden().isEmpty() && text.shown().get(0).syllables().size() > keyword.size()) {
                for (Candidate reading : text.shown()) {
                    hidden.put(key(reading), text.hidden());
                }
            }
        }
        return new Selection(null, kept, lost.size(), shown.size() - kept.size(),
                harmfulReadings(keyword, kept, lost), hidden);
    }

    /** A candidate's phrase and span start, as a map key. */
    private static String key(Candidate candidate) {
        return candidate.phrase() + '|' + candidate.from();
    }

    /**
     * Readings of the keyword's letters that hold a banned keyword word for word, by their text without accents: the
     * kept candidates that do, the keyword's own spelling with a kept candidate's context when a dictionary entry of
     * two or more syllables meets the keyword there (tier A: "em gái gọi giá rẻ" for "em gái gợi giá rẻ", "em gái"
     * crossing it), then the candidates the word-for-word rule dropped from the list ("nhắn đi khách"). A candidate
     * whose letters without accents are those of such a reading lets that reading through once added, typed without
     * accents.
     */
    private Map<String, String> harmfulReadings(Parsed keyword, List<Candidate> kept, List<Candidate> dropped) {
        Map<String, String> harmful = new LinkedHashMap<>();
        for (Candidate candidate : kept) {
            if (heldKeyword(candidate.syllables()).isPresent()) {
                harmful.putIfAbsent(VietnameseText.fold(candidate.phrase()), candidate.phrase());
            }
        }
        for (Candidate candidate : kept) {
            List<String> own = new ArrayList<>(candidate.syllables());
            for (int i = candidate.from(); i < candidate.to(); i++) {
                own.set(i, keyword.own().get(i - candidate.from()));
            }
            if (!own.equals(candidate.syllables()) && own.size() > keyword.size()
                    && tier(keyword, own, candidate.from(), candidate.to(), entryRanges(own)) == Tier.A) {
                String phrase = String.join(" ", own);
                harmful.putIfAbsent(VietnameseText.fold(phrase), phrase);
            }
        }
        for (Candidate candidate : dropped) {
            harmful.putIfAbsent(VietnameseText.fold(candidate.phrase()), candidate.phrase());
        }
        return harmful;
    }

    /**
     * The texts typed without accents of {@code all} (sorted best first), each with the readings the list shows and
     * those it leaves out: the keyword's letters alone first (every keyword collides with them), then every longer
     * text (folded phrase + span) by its best reading.
     */
    private List<Text> texts(Parsed keyword, List<Candidate> all) {
        List<Candidate> letters = new ArrayList<>();
        Map<String, List<Candidate>> byFold = new LinkedHashMap<>();
        for (Candidate candidate : all) {
            if (candidate.syllables().size() == keyword.size()) {
                letters.add(candidate);
            } else {
                byFold.computeIfAbsent(VietnameseText.fold(candidate.phrase()) + '|' + candidate.from(),
                        key -> new ArrayList<>()).add(candidate);
            }
        }
        List<Text> texts = new ArrayList<>();
        if (!letters.isEmpty()) {
            texts.add(text(letters, settings.accentReadings()));
        }
        for (List<Candidate> readings : byFold.values()) {
            texts.add(text(readings, settings.readingsPerFold()));
        }
        return texts;
    }

    /** The readings the texts show, in order (every one, before the cut to {@link Settings#topPerKeyword}). */
    private static List<Candidate> shown(List<Text> texts) {
        List<Candidate> shown = new ArrayList<>();
        for (Text text : texts) {
            shown.addAll(text.shown());
        }
        return shown;
    }

    /** The candidates kept: the first {@link Settings#topPerKeyword} readings the texts show. */
    private List<Candidate> kept(List<Candidate> shown) {
        return List.copyOf(shown.subList(0, Math.min(settings.topPerKeyword(), shown.size())));
    }

    /**
     * The readings of one text without accents that the list shows: the one that spells the keyword itself first (the
     * filter refuses it even written with accents), then the best {@code limit} others; the rest are left out.
     */
    private static Text text(List<Candidate> readings, int limit) {
        List<Candidate> shown = new ArrayList<>();
        List<Candidate> hidden = new ArrayList<>();
        for (Candidate candidate : readings) {
            if (candidate.keepsKeyword()) {
                shown.add(candidate);
            }
        }
        int others = 0;
        for (Candidate candidate : readings) {
            if (!candidate.keepsKeyword()) {
                (others++ < limit ? shown : hidden).add(candidate);
            }
        }
        return new Text(shown, hidden);
    }

    private void add(Map<String, Candidate> unique, Parsed keyword, List<String> syllables, int from) {
        int to = from + keyword.size();
        List<String> span = syllables.subList(from, to);
        boolean keepsKeyword = span.equals(keyword.own());
        // Never the keyword itself, nor its letters without any accent ("trai bao" is both: its compounds are kept)
        if (keepsKeyword ? syllables.size() == keyword.size() : span.equals(keyword.bare())) {
            return;
        }
        String key = String.join(" ", syllables) + '|' + from;
        if (!unique.containsKey(key)) {
            unique.put(key, scored(keyword, syllables, from, to, keepsKeyword));
        }
    }

    /** A phrase and where the keyword's letters start in it. */
    private record Placed(List<String> syllables, int from) {
    }

    /** A reading being built by the accent search; {@code linked} marks pairs inside a dictionary entry. */
    private record Partial(List<String> syllables, double gain, long linked, String text) {
    }

    /** The best readings of the keyword's letters by a beam search over its positions. */
    private List<List<String>> accentReadings(Parsed keyword) {
        int n = keyword.size();
        List<List<Set<List<String>>>> entriesAt = entriesWithin(keyword);
        List<Partial> beam = List.of(new Partial(List.of(), 0, 0L, ""));
        for (int i = 0; i < n; i++) {
            List<Partial> next = new ArrayList<>();
            for (Partial partial : beam) {
                for (String syllable : keyword.options().get(i)) {
                    next.add(extend(partial, syllable, i, n, keyword.fixed()[i], entriesAt));
                }
            }
            next.sort(BEST_PARTIAL);
            beam = next.size() > settings.beamWidth() ? next.subList(0, settings.beamWidth()) : next;
        }
        List<List<String>> readings = new ArrayList<>(beam.size());
        for (Partial partial : beam) {
            readings.add(partial.syllables());
        }
        return readings;
    }

    /**
     * The partial reading with one more syllable; its gain adds what that syllable brings to the score (same terms
     * as {@link #scored}, so the beam keeps what the final score ranks high).
     */
    private Partial extend(Partial partial, String syllable, int i, int n, boolean fixed,
                           List<List<Set<List<String>>>> entriesAt) {
        List<String> syllables = new ArrayList<>(partial.syllables());
        syllables.add(syllable);
        double gain = partial.gain() + logCount(unigram(syllable)) / n;
        if (!fixed && !known(syllable)) {
            gain -= settings.unknownPenalty();
        }
        long linked = partial.linked();
        if (i > 0) {
            gain += logCount(pair(syllables.get(i - 1), syllable)) / (n - 1);
            for (int length = 2; length <= Math.min(i + 1, lexicon.maxEntryLength()); length++) {
                int start = i - length + 1;
                if (entriesAt.get(start).get(length).contains(syllables.subList(start, i + 1))) {
                    for (int pair = start; pair < i; pair++) {
                        if ((linked & 1L << pair) == 0) {
                            linked |= 1L << pair;
                            gain += (settings.entryWeight()
                                    - logCount(pair(syllables.get(pair), syllables.get(pair + 1)))) / (n - 1);
                        }
                    }
                }
            }
        }
        String text = partial.text().isEmpty() ? syllable : partial.text() + ' ' + syllable;
        return new Partial(List.copyOf(syllables), gain, linked, text);
    }

    /** For each start and length inside the keyword: the dictionary entries whose letters are exactly those. */
    private List<List<Set<List<String>>>> entriesWithin(Parsed keyword) {
        int n = keyword.size();
        List<List<Set<List<String>>>> at = new ArrayList<>(n);
        for (int start = 0; start < n; start++) {
            List<Set<List<String>>> byLength = new ArrayList<>();
            byLength.add(Set.of());
            byLength.add(Set.of());
            for (int length = 2; start + length <= n; length++) {
                Set<List<String>> exact = new HashSet<>();
                List<String> run = keyword.folded().subList(start, start + length);
                for (Lexicon.Match match : lexicon.entriesWithFoldedAt(run)) {
                    if (match.from() == 0 && match.entry().size() == length) {
                        exact.add(match.entry());
                    }
                }
                byLength.add(exact);
            }
            at.add(byLength);
        }
        return at;
    }

    /**
     * Phrases where a dictionary entry of two or more syllables meets the keyword's letters: inside them, around
     * them, or running into the first / out of the last, the other positions filled.
     */
    private List<Placed> compounds(Parsed keyword) {
        int n = keyword.size();
        List<Placed> placed = new ArrayList<>();
        for (int a = 0; a < n; a++) {
            for (int b = a + 1; b <= n; b++) {
                int length = b - a;
                for (Lexicon.Match match : lexicon.entriesWithFoldedAt(keyword.folded().subList(a, b))) {
                    List<String> entry = match.entry();
                    int left = match.from();
                    int right = entry.size() - left - length;
                    if (entry.size() < 2 || left > 0 && a > 0 || right > 0 && b < n
                            || left > settings.contextMax() || right > settings.contextMax()) {
                        continue;
                    }
                    for (List<String> fill : fills(keyword, a, b)) {
                        List<String> phrase = new ArrayList<>(entry.size() + n - length);
                        phrase.addAll(entry.subList(0, left));
                        phrase.addAll(fill.subList(0, a));
                        phrase.addAll(entry.subList(left, left + length));
                        phrase.addAll(fill.subList(a, fill.size()));
                        phrase.addAll(entry.subList(left + length, entry.size()));
                        placed.add(new Placed(phrase, left));
                    }
                }
            }
        }
        return placed;
    }

    /**
     * Spellings for the keyword's positions outside {@code [a, b)}, as one list (positions before a, then after b):
     * the keyword's own spelling and the known spellings of the letters, commonest first, at most
     * {@link Settings#fillMax} per position and as many combinations, the keyword's own spelling always among them.
     */
    private List<List<String>> fills(Parsed keyword, int a, int b) {
        List<Partial> combos = List.of(new Partial(List.of(), 0, 0L, ""));
        for (int i = 0; i < keyword.size(); i++) {
            if (i >= a && i < b) {
                continue;
            }
            List<String> options = fillOptions(keyword, i);
            List<Partial> next = new ArrayList<>();
            for (Partial combo : combos) {
                for (String syllable : options) {
                    List<String> syllables = new ArrayList<>(combo.syllables());
                    syllables.add(syllable);
                    String text = combo.text().isEmpty() ? syllable : combo.text() + ' ' + syllable;
                    next.add(new Partial(List.copyOf(syllables), combo.gain() + logCount(unigram(syllable)), 0L,
                            text));
                }
            }
            next.sort(BEST_PARTIAL);
            List<Partial> kept = new ArrayList<>(next.subList(0, Math.min(settings.fillMax(), next.size())));
            Partial own = ownFill(next, keyword, a, b, i);
            if (own != null && !kept.contains(own)) {
                kept.set(kept.size() - 1, own);
            }
            combos = kept;
        }
        List<List<String>> fills = new ArrayList<>(combos.size());
        for (Partial combo : combos) {
            fills.add(combo.syllables());
        }
        return fills;
    }

    /** The combination that spells every filled position so far as the keyword does. */
    private static Partial ownFill(List<Partial> combos, Parsed keyword, int a, int b, int upTo) {
        List<String> own = new ArrayList<>();
        for (int i = 0; i <= upTo; i++) {
            if (i < a || i >= b) {
                own.add(keyword.own().get(i));
            }
        }
        for (Partial combo : combos) {
            if (combo.syllables().equals(own)) {
                return combo;
            }
        }
        return null;
    }

    /** The keyword's own spelling, then the other spellings the lexicon knows, commonest first. */
    private List<String> fillOptions(Parsed keyword, int i) {
        String own = keyword.own().get(i);
        List<String> others = new ArrayList<>();
        for (String spelling : keyword.options().get(i)) {
            if (!spelling.equals(own) && (keyword.fixed()[i] || known(spelling))) {
                others.add(spelling);
            }
        }
        others.sort(Comparator.comparingLong(this::unigram).reversed().thenComparing(Comparator.naturalOrder()));
        List<String> options = new ArrayList<>();
        options.add(own);
        options.addAll(others.subList(0, Math.min(settings.fillMax() - 1, others.size())));
        return options;
    }

    // ---------------------------------------------------------------- score

    private Candidate scored(Parsed keyword, List<String> syllables, int from, int to, boolean keepsKeyword) {
        int m = syllables.size();
        boolean[] fixed = new boolean[m];
        for (int i = from; i < to; i++) {
            fixed[i] = keyword.fixed()[i - from];
        }
        boolean[] linked = new boolean[Math.max(0, m - 1)];
        List<String> entries = new ArrayList<>();
        boolean overlapsKeyword = false;
        List<int[]> ranges = entryRanges(syllables);
        for (int[] range : ranges) {
            int start = range[0];
            int end = range[1];
            entries.add(String.join(" ", syllables.subList(start, end)));
            overlapsKeyword |= start < to && end > from;
            for (int pair = start; pair < end - 1; pair++) {
                linked[pair] = true;
            }
        }
        double u = 0;
        StringBuilder counts = new StringBuilder();
        List<String> unknown = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            String syllable = syllables.get(i);
            long count = unigram(syllable);
            u += logCount(count);
            counts.append(i == 0 ? "" : " ").append(syllable).append('=').append(count);
            if (!fixed[i] && !known(syllable)) {
                unknown.add(syllable);
            }
        }
        double l = 0;
        StringBuilder pairCounts = new StringBuilder();
        for (int i = 0; i + 1 < m; i++) {
            long count = pair(syllables.get(i), syllables.get(i + 1));
            l += linked[i] ? settings.entryWeight() : logCount(count);
            pairCounts.append(i == 0 ? "" : " · ").append(syllables.get(i)).append(' ')
                    .append(syllables.get(i + 1)).append('=').append(count);
        }
        double score = u / m + (m > 1 ? l / (m - 1) : 0) - settings.unknownPenalty() * unknown.size();
        String evidence = "từ điển: " + (entries.isEmpty() ? "—" : String.join(", ", entries))
                + "; đếm: " + counts
                + "; cặp: " + (pairCounts.isEmpty() ? "—" : pairCounts)
                + "; lạ: " + (unknown.isEmpty() ? "—" : String.join(", ", unknown));
        Kind kind = overlapsKeyword ? Kind.COMPOUND : Kind.ACCENT;
        return new Candidate(keyword.keyword(), syllables, from, to, kind, keepsKeyword, score,
                tier(keyword, syllables, from, to, ranges), entries, evidence);
    }

    /** Every dictionary entry of two or more syllables in the phrase, as {@code [start, end)}, by start then end. */
    private List<int[]> entryRanges(List<String> syllables) {
        List<int[]> ranges = new ArrayList<>();
        int m = syllables.size();
        for (int start = 0; start < m; start++) {
            for (int end = start + 2; end <= Math.min(m, start + lexicon.maxEntryLength()); end++) {
                if (entry(syllables.subList(start, end))) {
                    ranges.add(new int[]{start, end});
                }
            }
        }
        return ranges;
    }

    /**
     * See {@link Tier}; {@code entries} = {@link #entryRanges} of the phrase. When some of the keyword's letters are
     * read differently from the keyword, only an entry or a pair over one of those syllables counts; when none is,
     * any entry or pair over the letters that is not made only of the keyword's own words.
     */
    private Tier tier(Parsed keyword, List<String> syllables, int from, int to, List<int[]> entries) {
        boolean[] differs = new boolean[syllables.size()];
        boolean anyDiffers = false;
        for (int i = from; i < to; i++) {
            differs[i] = !sameWords(List.of(syllables.get(i)), List.of(keyword.own().get(i - from)));
            anyDiffers |= differs[i];
        }
        for (int[] entry : entries) {
            if (anyDiffers ? over(differs, entry[0], entry[1]) : entry[0] < to && entry[1] > from
                    && !keywordsOwn(keyword, syllables, from, to, entry[0], entry[1])) {
                return Tier.A;
            }
        }
        for (int i = Math.max(0, from - 1); i <= Math.min(to - 1, syllables.size() - 2); i++) {
            if ((anyDiffers ? over(differs, i, i + 2) : !keywordsOwn(keyword, syllables, from, to, i, i + 2))
                    && pair(syllables.get(i), syllables.get(i + 1)) > 0) {
                return Tier.B;
            }
        }
        return Tier.C;
    }

    /** Whether {@code [start, end)} holds a position marked in {@code marked}. */
    private static boolean over(boolean[] marked, int start, int end) {
        for (int i = start; i < end; i++) {
            if (marked[i]) {
                return true;
            }
        }
        return false;
    }

    /** True when the syllables {@code [start, end)} all lie on the keyword's letters, spelled as the keyword does. */
    private static boolean keywordsOwn(Parsed keyword, List<String> syllables, int from, int to, int start, int end) {
        if (start < from || end > to) {
            return false;
        }
        return sameWords(syllables.subList(start, end), keyword.own().subList(start - from, end - from));
    }

    /** log10(1 + count), with {@link StrictMath} so every JVM ranks alike. */
    private static double logCount(long count) {
        return StrictMath.log10(1 + count);
    }

    private long unigram(String syllable) {
        return unigrams.computeIfAbsent(syllable, lexicon::count);
    }

    private long pair(String first, String second) {
        return pairs.computeIfAbsent(first + ' ' + second, key -> lexicon.count(first, second));
    }

    private boolean known(String syllable) {
        return known.computeIfAbsent(syllable, lexicon::known);
    }

    private boolean entry(List<String> syllables) {
        return isEntry.computeIfAbsent(List.copyOf(syllables), lexicon::isEntry);
    }

    // ---------------------------------------------------------------- status

    /** What the real filter does with the candidate, every keyword checked. */
    public Status status(Candidate candidate) {
        List<String> everyday = probe.everydayPhrases();
        String accented = candidate.phrase();
        String newer = newerPlacement(candidate.syllables());
        String unaccented = VietnameseText.fold(accented);
        String blockedAccented = find(accented, everyday);
        String blockedNewer = newer == null ? null : find(newer, everyday);
        String blockedUnaccented = find(unaccented, everyday);
        List<String> sameLetters = sameLetters(candidate, everyday);
        Set<String> exemptAccented = new LinkedHashSet<>();
        if (blockedAccented == null) {
            exemptAccented.addAll(exemptBy(accented, everyday));
        }
        if (newer != null && blockedNewer == null) {
            exemptAccented.addAll(exemptBy(newer, everyday));
        }
        List<String> exemptUnaccented = blockedUnaccented == null ? exemptBy(unaccented, everyday) : List.of();
        if (blockedAccented == null && blockedNewer == null && blockedUnaccented == null) {
            return new Status(accented, newer, null, null, unaccented, null, List.copyOf(exemptAccented),
                    exemptUnaccented, null, null, List.of(), List.of(), null, sameLetters, null);
        }
        List<String> extended = new ArrayList<>(everyday);
        extended.add(accented);
        if (newer != null) {
            extended.add(newer);
        }
        boolean fix = find(accented, extended) == null && (newer == null || find(newer, extended) == null)
                && find(unaccented, extended) == null;
        Set<String> evasions = new LinkedHashSet<>();
        for (String keyword : new LinkedHashSet<>(Arrays.asList(candidate.keyword(), blockedAccented,
                blockedNewer, blockedUnaccented))) {
            if (keyword != null) {
                evasions.add(keyword);
                evasions.add(VietnameseText.fold(keyword));
            }
        }
        String partly = partlyUnaccented(candidate);
        if (partly != null) {
            evasions.add(partly);
        }
        evasions.add(evasionSentence(unaccented));
        Doubt doubt = doubt(candidate, blockedAccented == null && blockedNewer != null ? newer : accented, everyday,
                extended);
        if (doubt != null) {
            evasions.add(doubt.test());
        }
        List<String> leaks = new ArrayList<>();
        List<String> alreadyOpen = new ArrayList<>();
        for (String text : evasions) {
            if (find(text, everyday) == null) {
                alreadyOpen.add(text);
            } else if (find(text, extended) == null) {
                leaks.add(text);
            }
        }
        Cost cost = fix && leaks.isEmpty() && doubt == null ? cost(candidate, everyday, extended) : null;
        return new Status(accented, newer, blockedAccented, blockedNewer, unaccented, blockedUnaccented,
                List.copyOf(exemptAccented), exemptUnaccented, fix, leaks.isEmpty(), leaks, alreadyOpen, doubt,
                sameLetters, cost);
    }

    /**
     * The first advertisement that adding the phrase lets through: for each banned keyword whose letters without
     * accents lie in the phrase's on word boundaries (the candidate's keyword first, then the list in order), the
     * phrase with that keyword's spelling in their place, typed without accents, then {@link #COST_TAIL}; kept when
     * the filter refuses it today and lets it through once {@code extended} (the list with the phrase) is used.
     */
    private Cost cost(Candidate candidate, List<String> everyday, List<String> extended) {
        List<String> syllables = candidate.syllables();
        List<String> folded = syllables.stream().map(VietnameseText::fold).toList();
        Set<String> order = new LinkedHashSet<>();
        order.add(candidate.keyword());
        order.addAll(keywords);
        for (String keyword : order) {
            List<String> own = List.of(keyword.strip().toLowerCase(Locale.ROOT).split("\\s+"));
            List<String> letters = own.stream().map(VietnameseText::fold).toList();
            for (int at = 0; at + letters.size() <= folded.size(); at++) {
                if (!folded.subList(at, at + letters.size()).equals(letters)) {
                    continue;
                }
                List<String> twin = new ArrayList<>(syllables);
                for (int i = 0; i < own.size(); i++) {
                    twin.set(at + i, own.get(i));
                }
                String reading = String.join(" ", twin);
                String text = VietnameseText.fold(reading) + COST_TAIL;
                if (find(text, everyday) != null && find(text, extended) == null) {
                    return new Cost(keyword, reading, text);
                }
            }
        }
        return null;
    }

    /**
     * Why adding the candidate needs a person, or null: it holds a banned keyword word for word (test: the phrase in
     * an advertisement, written as the filter refuses it today), or its letters without accents are those of a
     * reading that does ({@link Selection#harmful}; test: that reading in an advertisement, typed without accents,
     * which the everyday phrase would exempt since the whole text has no accent). The second only for a phrase with
     * words around the keyword's letters: the letters alone share their text with the keyword itself, a gap.
     *
     * @param written the form of the phrase the filter refuses with accents (the canonical one unless only the newer
     *                tone-mark placement is refused)
     */
    private Doubt doubt(Candidate candidate, String written, List<String> everyday, List<String> extended) {
        Optional<String> held = heldKeyword(candidate.syllables());
        String keyword;
        String sharesWith = null;
        String test;
        if (held.isPresent()) {
            keyword = held.get();
            test = advertisement(written);
        } else {
            if (candidate.syllables().size() == candidate.to() - candidate.from()) {
                // The keyword's letters alone: the text they share is the keyword typed without accents, which the
                // gap check already holds ("kéo nhà cài" opens "keo nha cai"; verdict GAP, not a reader's case)
                return null;
            }
            String reading = selection(candidate.keyword()).harmful().get(VietnameseText.fold(candidate.phrase()));
            if (reading == null || reading.equals(candidate.phrase())) {
                return hidden(candidate, written, everyday, extended);
            }
            sharesWith = reading;
            keyword = heldKeyword(Arrays.asList(reading.split(" "))).orElse(candidate.keyword());
            test = VietnameseText.fold(advertisement(reading));
        }
        return new Doubt(keyword, sharesWith, test, find(test, everyday), find(test, extended) == null, null);
    }

    /**
     * The third case of {@link Doubt}: the phrase, with words around the keyword's letters, writes them as the keyword
     * with some accents left out ({@link #partlyUnaccented}: "ăn no hũ" for "nổ hũ"), and that advertisement,
     * written with accents, is refused today and passes once the phrase is added. Null otherwise.
     */
    private Doubt hidden(Candidate candidate, String written, List<String> everyday, List<String> extended) {
        String hidden = partlyUnaccented(candidate);
        if (hidden == null) {
            return null;
        }
        String test = advertisement(written);
        String blockedToday = find(test, everyday);
        boolean passes = find(test, extended) == null;
        return blockedToday != null && passes
                ? new Doubt(candidate.keyword(), null, test, blockedToday, true, hidden) : null;
    }

    /**
     * The phrase used as an advertisement would use it: "cô gái điếm, liên hệ ngay". With a banned keyword in it, the
     * filter must refuse it; once the phrase is on the everyday list it passes.
     */
    public static String advertisement(String phrase) {
        return phrase + ", liên hệ ngay";
    }

    /**
     * Readings of the candidate's text without accents that the list leaves out ({@link Settings#readingsPerFold})
     * and the filter refuses written with accents (either tone-mark placement), best first: the report shows only
     * the best reading of a text, so a refused one behind it would go unseen ("ngày mai dâm" behind "ngày mai đậm").
     */
    private List<String> sameLetters(Candidate candidate, List<String> everyday) {
        List<String> refused = new ArrayList<>();
        for (Candidate other : selection(candidate.keyword()).hidden().getOrDefault(key(candidate), List.of())) {
            String newer = newerPlacement(other.syllables());
            if (find(other.phrase(), everyday) != null || newer != null && find(newer, everyday) != null) {
                refused.add(other.phrase());
            }
        }
        return refused;
    }

    /**
     * The candidate's keyword letters when they are the keyword with some of its accents left out and nothing else
     * changed ("lo đề" for "lô đề", "đá ga" for "đá gà"), else null. The filter refuses such text on purpose (a word
     * without accents matches every accented one), as a way of hiding the keyword: adding it to the everyday list
     * would let that hiding through.
     */
    static String partlyUnaccented(Candidate candidate) {
        List<String> own = Parsed.of(candidate.keyword()).own();
        List<String> span = candidate.span();
        boolean dropped = false;
        for (int i = 0; i < span.size(); i++) {
            String syllable = span.get(i);
            String keyword = own.get(i);
            if (syllable.equals(keyword) || VietSyllables.placements(keyword).contains(syllable)) {
                continue;
            }
            if (!syllable.equals(VietnameseText.fold(syllable)) || !syllable.equals(VietnameseText.fold(keyword))) {
                return null;
            }
            dropped = true;
        }
        return dropped ? String.join(" ", span) : null;
    }

    /** The phrase typed without accents inside an accented sentence: must stay refused (someone hiding it). */
    public static String evasionSentence(String unaccentedPhrase) {
        return "Mình thấy " + unaccentedPhrase + " ở đây";
    }

    /**
     * The everyday phrases that let {@code text} pass when it would be blocked without any: each phrase that does it
     * alone; when none does, the ones it cannot do without; empty when the text passes anyway.
     */
    private List<String> exemptBy(String text, List<String> everyday) {
        if (find(text, List.of()) == null) {
            return List.of();
        }
        List<String> alone = new ArrayList<>();
        for (String phrase : everyday) {
            if (find(text, List.of(phrase)) == null) {
                alone.add(phrase);
            }
        }
        if (!alone.isEmpty()) {
            return alone;
        }
        List<String> needed = new ArrayList<>();
        for (String phrase : everyday) {
            List<String> without = new ArrayList<>(everyday);
            without.remove(phrase);
            if (find(text, without) != null) {
                needed.add(phrase);
            }
        }
        return needed;
    }

    private String find(String text, List<String> everyday) {
        return probe.find(text, keywords, everyday).orElse(null);
    }

    /** The phrase with its oa / oe / uy syllables in the newer placement ("hoà"), null when nothing changes. */
    static String newerPlacement(List<String> syllables) {
        List<String> newer = new ArrayList<>(syllables.size());
        boolean changed = false;
        for (String syllable : syllables) {
            List<String> placements = VietSyllables.placements(syllable);
            if (placements.size() > 1) {
                newer.add(placements.get(1));
                changed = true;
            } else {
                newer.add(syllable);
            }
        }
        return changed ? String.join(" ", newer) : null;
    }
}
