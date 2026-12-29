package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Analysis;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Candidate;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Cost;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Doubt;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Finding;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Skip;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Status;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Verdict;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Renders the keyword collision report from the finder's analyses: {@code report.md}, in Vietnamese, for the people
 * who decide what goes into {@code ContentFilter.EVERYDAY_PHRASES}, and {@code report.csv} (UTF-8 with a byte order
 * mark so Excel reads the accents, RFC 4180 quoting, CRLF) for sorting and filtering. Both are deterministic: no time,
 * no absolute path, every list in a fixed order and numbers written alike on every JVM ({@link Locale#ROOT}), so two
 * runs on the same inputs give the same bytes.
 *
 * <p>Sections of the Markdown file, most urgent first ({@link #SECTIONS}): harmless text refused although written
 * with accents; phrases a person must judge because they hold a banned keyword word for word or read as such a phrase
 * without accents ({@link Verdict#READER}: no ready-to-paste line, an advertisement test that the filter would let
 * through instead); text refused when typed without accents and not exempted yet (one row per text without accents,
 * its readings listed); readings that would open a gap if added to the everyday list (people hiding a keyword by
 * leaving the accents out would pass); readings already exempted, with the phrase that does it; and every keyword's
 * table. Every row safe to add carries the Java string to paste into the everyday list, sample sentences for
 * {@code ContentFilterTest}, each checked with the real filter (refused today, accepted with the phrase added), and
 * the trade-off the filter's rule accepts (the phrase typed without accents passes). Sections 1, 1b and 2 go by
 * evidence tier ({@link CollisionFinder.Tier}), then score; the header counts the candidates the finder dropped for
 * holding a banned keyword word for word ({@link CollisionFinder#uncrossedKeyword}) and those left out by the limit
 * per keyword.
 */
public final class CollisionReport {

    /** Section titles of {@code report.md}, in order. */
    public static final List<String> SECTIONS = List.of(
            "1. Chặn nhầm khi viết CÓ dấu",
            "1b. Cần người đọc quyết định",
            "2. Chặn nhầm khi gõ KHÔNG dấu",
            "3. Thêm vào EVERYDAY_PHRASES sẽ mở kẽ hở",
            "4. Đã được miễn",
            "5. Ứng viên theo từng từ khóa");

    /** Header of {@code report.csv}. */
    public static final List<String> CSV_COLUMNS = List.of("keyword", "phrase", "kind", "from", "to", "score",
            "blocked_accented", "blocked_unaccented", "exempt_by", "fix_if_added", "still_blocks_evasion", "verdict",
            "evidence_tier", "holds_keyword", "shares_letters_with", "reader_test", "same_letters_blocked",
            "evidence", "cost_text", "cost_reading");

    /** Shown for {@link Verdict#TRADE_OFF}: never "safe", always with its price ({@link Status#cost}). */
    public static final String TRADE_OFF_LABEL = "thêm được, có đánh đổi";

    /** In the cost cell of a {@link Verdict#TRADE_OFF} row for which no advertisement was found. */
    public static final String COST_UNEXPLAINED = "**chưa giải thích được**";

    /** Written first in {@code report.csv} so Excel takes it as UTF-8. */
    public static final char BYTE_ORDER_MARK = (char) 0xFEFF;

    private static final String CRLF = "\r\n";
    private static final Comparator<Finding> BY_SCORE = Comparator
            .comparingDouble((Finding f) -> f.candidate().score()).reversed()
            .thenComparing(f -> f.candidate().phrase())
            .thenComparing(f -> f.candidate().keyword())
            .thenComparingInt(f -> f.candidate().from());
    private static final Comparator<Finding> BY_TIER = Comparator
            .comparing((Finding f) -> f.candidate().tier()).thenComparing(BY_SCORE);

    /**
     * What the report was made from, for its header.
     *
     * @param keywords           every keyword with the file it comes from, in list order
     * @param dictionary         the dictionary's file name (never its folder), null without a dictionary
     * @param dictionaryStats    entries read, lines skipped and duplicates; null without a dictionary
     * @param corpusFiles        repository files read as frequency material
     * @param corpusCharacters   their characters
     * @param corpusLinesLeftOut lines not counted because the current filter refuses them
     * @param corpusSyllables    Vietnamese syllables counted
     * @param settings           the finder's limits and weights
     * @param versionConflicts   versions held by more than one migration file
     *                           ({@link BannedKeywordSource#versionConflicts}), shown first as a warning
     */
    public record Inputs(List<SourcedKeyword> keywords, String dictionary, Lexicon.Stats dictionaryStats,
                         int corpusFiles, long corpusCharacters, int corpusLinesLeftOut, long corpusSyllables,
                         CollisionFinder.Settings settings, List<String> versionConflicts) {

        public Inputs {
            keywords = List.copyOf(keywords);
            versionConflicts = List.copyOf(versionConflicts);
            Objects.requireNonNull(settings, "settings");
        }
    }

    /**
     * The readings of one text typed without accents, best first (in the order of the section that lists them).
     *
     * @param unaccented the text without accents
     * @param readings   its readings (findings of one or more keywords), best first
     */
    public record TextGroup(String unaccented, List<Finding> readings) {

        public TextGroup {
            readings = List.copyOf(readings);
        }

        public Finding best() {
            return readings.get(0);
        }
    }

    private final Inputs inputs;
    private final List<Analysis> analyses;
    private final FilterProbe probe;
    private final List<String> keywords;

    /**
     * @param inputs   what was read
     * @param analyses one per keyword, in the order of {@code inputs.keywords()}
     * @param probe    the filter, asked again for the sample sentences
     */
    public CollisionReport(Inputs inputs, List<Analysis> analyses, FilterProbe probe) {
        this.inputs = Objects.requireNonNull(inputs, "inputs");
        this.analyses = List.copyOf(analyses);
        this.probe = Objects.requireNonNull(probe, "probe");
        this.keywords = inputs.keywords().stream().map(SourcedKeyword::keyword).toList();
    }

    // ---------------------------------------------------------------- sections

    /**
     * Section 1: blocked although written with accents, a person's judgement not needed, by evidence tier
     * ({@link CollisionFinder.Tier}), then score.
     */
    public List<Finding> blockedWithAccents() {
        return findings(f -> f.status().blockedWithAccents() && !f.status().needsReader(), BY_TIER);
    }

    /**
     * Section 1b: blocked phrases that hold a banned keyword word for word or read as such a phrase without accents
     * ({@link Verdict#READER}), with or without accents, by evidence tier, then score.
     */
    public List<Finding> needReader() {
        return findings(f -> f.status().needsReader(), BY_TIER);
    }

    /**
     * Section 2: blocked typed without accents only, not exempted, a person's judgement not needed, one group per
     * text without accents; readings and texts by evidence tier, then score (a text ranks by its best reading).
     */
    public List<TextGroup> blockedWithoutAccents() {
        return groups(f -> f.status().blockedWithoutAccents() && !f.status().blockedWithAccents()
                && !f.status().needsReader(), BY_TIER);
    }

    /** Section 3: readings that would open a gap if added to the everyday list, one group per text, by score. */
    public List<TextGroup> gaps() {
        return groups(f -> f.status().verdict() == Verdict.GAP, BY_SCORE);
    }

    /**
     * A banned text that the current everyday list already lets through: a keyword alone (as written or without
     * accents) or a sentence hiding it ({@link CollisionFinder#evasionSentence}).
     *
     * @param keyword the keyword
     * @param text    the text that passes
     * @param by      the everyday phrases that each let it through alone, or, when none does alone, those it needs
     */
    public record OpenGap(String keyword, String text, List<String> by) {

        public OpenGap {
            by = List.copyOf(by);
        }
    }

    /**
     * Section 3, first part: for every analysed keyword, the texts hiding it that pass today but would be refused
     * without any everyday phrase, in keyword order.
     */
    public List<OpenGap> openGaps() {
        List<String> current = probe.everydayPhrases();
        List<OpenGap> gaps = new ArrayList<>();
        for (Analysis analysis : analyses) {
            if (!analysis.analysed()) {
                continue;
            }
            String bare = VietnameseText.fold(analysis.keyword());
            for (String text : new LinkedHashSet<>(List.of(analysis.keyword(), bare,
                    CollisionFinder.evasionSentence(bare)))) {
                if (probe.find(text, keywords, current).isEmpty()
                        && probe.find(text, keywords, List.of()).isPresent()) {
                    gaps.add(new OpenGap(analysis.keyword(), text, letThrough(text, current)));
                }
            }
        }
        return gaps;
    }

    private List<String> letThrough(String text, List<String> current) {
        List<String> alone = new ArrayList<>();
        for (String phrase : current) {
            if (probe.find(text, keywords, List.of(phrase)).isEmpty()) {
                alone.add(phrase);
            }
        }
        if (!alone.isEmpty()) {
            return alone;
        }
        List<String> needed = new ArrayList<>();
        for (String phrase : current) {
            List<String> without = new ArrayList<>(current);
            without.remove(phrase);
            if (probe.find(text, keywords, without).isPresent()) {
                needed.add(phrase);
            }
        }
        return needed;
    }

    /** Section 4: forms that pass only thanks to a current everyday phrase, best first. */
    public List<Finding> exempted() {
        return findings(f -> f.status().exempted(), BY_SCORE);
    }

    private List<Finding> findings(Predicate<Finding> wanted, Comparator<Finding> order) {
        List<Finding> found = new ArrayList<>();
        for (Analysis analysis : analyses) {
            for (Finding finding : analysis.findings()) {
                if (wanted.test(finding)) {
                    found.add(finding);
                }
            }
        }
        found.sort(order);
        return found;
    }

    private List<TextGroup> groups(Predicate<Finding> wanted, Comparator<Finding> order) {
        Map<String, List<Finding>> byText = new LinkedHashMap<>();
        for (Finding finding : findings(wanted, order)) {
            byText.computeIfAbsent(finding.status().unaccented(), text -> new ArrayList<>()).add(finding);
        }
        List<TextGroup> groups = new ArrayList<>();
        byText.forEach((text, readings) -> groups.add(new TextGroup(text, readings)));
        return groups;
    }

    // ---------------------------------------------------------------- summary

    /** A few lines for the console. */
    public String summary() {
        int analysed = (int) analyses.stream().filter(Analysis::analysed).count();
        StringBuilder out = new StringBuilder();
        for (String conflict : inputs.versionConflicts()) {
            out.append("CẢNH BÁO migration: ").append(conflict).append('\n');
        }
        out.append("Va chạm từ khóa: ").append(analyses.size()).append(" từ khóa, phân tích ").append(analysed)
                .append(", bỏ qua ").append(analyses.size() - analysed).append("; ").append(candidateCount())
                .append(" ứng viên.\n");
        out.append("  ").append(SECTIONS.get(0)).append(": ").append(blockedWithAccents().size())
                .append(" (").append(TRADE_OFF_LABEL).append(": ")
                .append(blockedWithAccents().stream().filter(f -> f.status().verdict() == Verdict.TRADE_OFF).count())
                .append(")\n");
        out.append("  ").append(SECTIONS.get(1)).append(": ").append(needReader().size()).append('\n');
        out.append("  ").append(SECTIONS.get(2)).append(": ").append(blockedWithoutAccents().size())
                .append(" văn bản\n");
        out.append("  ").append(SECTIONS.get(3)).append(": ").append(gaps().size())
                .append(" văn bản; kẽ hở đã có hôm nay: ").append(openGaps().size()).append('\n');
        out.append("  ").append(SECTIONS.get(4)).append(": ").append(exempted().size()).append('\n');
        out.append("  Bỏ vì chứa nguyên văn từ khóa cấm: ").append(verbatimDropped()).append(" ứng viên\n");
        out.append("  Giới hạn ").append(inputs.settings().topPerKeyword()).append(" mỗi từ khóa: ")
                .append(cutOffKeywords().size()).append(" từ khóa chạm giới hạn, bỏ ").append(cutOff())
                .append(" cách đọc\n");
        out.append("  Từ điển: ").append(inputs.dictionary() == null ? "không có (chỉ văn bản trong repo)"
                : inputs.dictionary() + ", " + inputs.dictionaryStats().entries() + " mục");
        return out.toString();
    }

    private int candidateCount() {
        return analyses.stream().mapToInt(a -> a.findings().size()).sum();
    }

    /** Candidates the word-for-word rule took out of the kept lists, every keyword together. */
    public int verbatimDropped() {
        return analyses.stream().mapToInt(Analysis::verbatimDropped).sum();
    }

    /** Readings left out by the limit per keyword, every keyword together. */
    public int cutOff() {
        return analyses.stream().mapToInt(Analysis::cutOff).sum();
    }

    /** The keywords whose list reached the limit and left readings out, in list order. */
    public List<String> cutOffKeywords() {
        return analyses.stream().filter(a -> a.cutOff() > 0).map(Analysis::keyword).toList();
    }

    // ---------------------------------------------------------------- CSV

    /** {@code report.csv}: the byte order mark, the header, then one row per candidate (keyword order, best first). */
    public String csv() {
        StringBuilder out = new StringBuilder().append(BYTE_ORDER_MARK);
        csvRow(out, CSV_COLUMNS);
        for (Analysis analysis : analyses) {
            for (Finding finding : analysis.findings()) {
                Candidate c = finding.candidate();
                Status s = finding.status();
                String evidence = c.evidence() + (s.leaks().isEmpty() ? ""
                        : "; lọt qua nếu thêm: " + String.join(" | ", s.leaks()))
                        + (s.alreadyOpen().isEmpty() ? ""
                        : "; đã lọt với danh sách hiện tại: " + String.join(" | ", s.alreadyOpen()));
                Doubt d = s.doubt();
                Cost cost = s.cost();
                csvRow(out, List.of(c.keyword(), c.phrase(), c.kind().name(), Integer.toString(c.from()),
                        Integer.toString(c.to()), score(c.score()), blockedAccentedText(s),
                        Objects.toString(s.blockedUnaccented(), ""), String.join(" | ", exemptions(s)),
                        Objects.toString(s.fixIfAdded(), ""), Objects.toString(s.stillBlocksEvasion(), ""),
                        s.verdict() == null ? "" : s.verdict().name(), c.tier().name(),
                        d == null ? "" : d.keyword(), d == null || d.sharesWith() == null ? "" : d.sharesWith(),
                        d == null ? "" : d.test(), String.join(" | ", s.sameLetters()), evidence,
                        cost == null ? "" : cost.text(), cost == null ? "" : cost.reading()));
            }
        }
        return out.toString();
    }

    private static void csvRow(StringBuilder out, List<String> fields) {
        for (int i = 0; i < fields.size(); i++) {
            out.append(i == 0 ? "" : ",").append(csvField(fields.get(i)));
        }
        out.append(CRLF);
    }

    /** RFC 4180: quoted when it holds a comma, a quote or a line break; quotes doubled. */
    public static String csvField(String value) {
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0 && value.indexOf('\n') < 0
                && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /** The keyword found in the accented phrase, and in its newer tone-mark placement when that differs. */
    private static String blockedAccentedText(Status s) {
        if (s.blockedAccentedNewer() == null || s.blockedAccentedNewer().equals(s.blockedAccented())) {
            return Objects.toString(s.blockedAccented(), "");
        }
        return (s.blockedAccented() == null ? "" : s.blockedAccented() + "; ")
                + s.accentedNewer() + ": " + s.blockedAccentedNewer();
    }

    private static List<String> exemptions(Status s) {
        Set<String> all = new LinkedHashSet<>(s.exemptAccented());
        all.addAll(s.exemptUnaccented());
        return List.copyOf(all);
    }

    // ---------------------------------------------------------------- Markdown

    /** {@code report.md}. */
    public String markdown() {
        StringBuilder out = new StringBuilder();
        header(out);
        sectionAccented(out);
        sectionReader(out);
        sectionUnaccented(out);
        sectionGaps(out);
        sectionExempted(out);
        sectionPerKeyword(out);
        return out.toString();
    }

    private void header(StringBuilder out) {
        out.append("# Báo cáo va chạm từ khóa cấm\n\n");
        out.append("Với mỗi từ khóa cấm tiếng Việt, báo cáo liệt kê những cách viết vô hại trùng với nó (cùng chữ khi "
                + "bỏ dấu, hoặc một từ ghép chạy vào, ra khỏi hay bao quanh các chữ của từ khóa) và hỏi chính bộ lọc "
                + "thật (`ContentFilter.findKeyword`, với `EVERYDAY_PHRASES` hiện tại) xem nó làm gì với từng cách "
                + "viết. Công cụ chạy ngoại tuyến và không thay đổi bộ lọc: nhóm đọc báo cáo rồi tự quyết định thêm "
                + "cụm nào vào `ContentFilter.EVERYDAY_PHRASES` và câu nào vào `ContentFilterTest`. Ứng viên do máy "
                + "ghép từ từ điển, không phải ai cũng là câu tự nhiên: đọc kỹ trước khi thêm.\n\n");
        if (!inputs.versionConflicts().isEmpty()) {
            out.append("> **CẢNH BÁO: thư mục migration có phiên bản trùng.** Flyway từ chối chạy khi hai tệp cùng một "
                    + "phiên bản; công cụ vẫn đọc cả hai theo thứ tự tên tệp, nên danh sách từ khóa dưới đây có thể "
                    + "khác cơ sở dữ liệu thật. Đổi một tệp sang phiên bản khác rồi chạy lại báo cáo.\n>\n");
            for (String conflict : inputs.versionConflicts()) {
                out.append("> - ").append(cell(conflict)).append('\n');
            }
            out.append('\n');
        }

        out.append("## Đã phân tích những gì\n\n");
        Map<String, Integer> bySource = new LinkedHashMap<>();
        for (SourcedKeyword keyword : inputs.keywords()) {
            bySource.merge(keyword.source(), 1, Integer::sum);
        }
        List<String> sources = new ArrayList<>();
        bySource.forEach((source, count) -> sources.add("`" + cell(source) + "`: " + count));
        int analysed = (int) analyses.stream().filter(Analysis::analysed).count();
        out.append("- Từ khóa: **").append(analyses.size()).append("** (").append(String.join("; ", sources))
                .append("). Phân tích **").append(analysed).append("**, bỏ qua **")
                .append(analyses.size() - analysed).append("**:\n");
        for (Skip skip : Skip.values()) {
            List<String> skipped = analyses.stream().filter(a -> a.skip() == skip)
                    .map(a -> "`" + cell(a.keyword()) + "`").toList();
            out.append("  - ").append(skipReason(skip)).append(": ").append(skipped.size())
                    .append(skipped.isEmpty() ? "" : " — " + String.join(", ", skipped)).append('\n');
        }
        if (inputs.dictionary() == null) {
            out.append("- Từ điển: **không có từ điển — chỉ dùng văn bản trong repo, sẽ sót nhiều từ ghép.** Chạy lại "
                    + "với `-Dcollisions.dict=<tệp danh sách từ>` (mỗi dòng một từ, ví dụ Viet74K.txt) để tìm được "
                    + "các từ ghép.\n");
        } else {
            Lexicon.Stats stats = inputs.dictionaryStats();
            out.append("- Từ điển: `").append(cell(inputs.dictionary())).append("`, ").append(number(stats.entries()))
                    .append(" mục (bỏ qua ").append(number(stats.skipped())).append(" dòng không phải từ tiếng Việt 1–")
                    .append(Lexicon.MAX_SYLLABLES).append(" âm tiết, ").append(number(stats.duplicates()))
                    .append(" mục trùng).\n");
        }
        out.append("- Văn bản trong repo để đếm tần suất: ").append(number(inputs.corpusFiles())).append(" tệp, ")
                .append(number(inputs.corpusCharacters())).append(" ký tự, ")
                .append(number(inputs.corpusSyllables())).append(" âm tiết tiếng Việt được đếm; ")
                .append(number(inputs.corpusLinesLeftOut())).append(" dòng bộ lọc hiện tại chặn không được đếm.\n");
        out.append("- `EVERYDAY_PHRASES` hiện tại: ").append(probe.everydayPhrases().size()).append(" cụm.\n");
        out.append("- Ứng viên giữ lại: **").append(number(candidateCount())).append("** (tối đa ")
                .append(inputs.settings().topPerKeyword()).append(" mỗi từ khóa); mỗi ứng viên được hỏi bộ lọc với cả ")
                .append(keywords.size()).append(" từ khóa.\n");
        List<String> cutOffKeywords = cutOffKeywords();
        out.append("- Giới hạn ").append(inputs.settings().topPerKeyword()).append(" ứng viên mỗi từ khóa: ");
        if (cutOffKeywords.isEmpty()) {
            out.append("không từ khóa nào chạm giới hạn, không bỏ cách đọc nào.\n");
        } else {
            out.append("**").append(cutOffKeywords.size()).append("** từ khóa chạm giới hạn, bỏ **")
                    .append(number(cutOff())).append("** cách đọc điểm thấp hơn (")
                    .append(String.join(", ", cutOffKeywords.stream().map(k -> "`" + cell(k) + "`").toList()))
                    .append("). Từ điển càng lớn càng nhiều từ ghép tranh chỗ: cụm thường ngày có thể nằm ngoài "
                            + "danh sách.\n");
        }
        out.append("- Bỏ **").append(number(verbatimDropped())).append("** ứng viên lẽ ra được giữ vì chứa nguyên văn "
                + "một từ khóa cấm mà không có từ ghép nào của từ điển cắt ngang (\"nhắn đi khách\" chứa "
                + "\"đi khách\"): bộ lọc chặn chúng là đúng, đó không phải va chạm; chỗ của chúng nhường cho ứng viên "
                + "khác.\n\n");

        CollisionFinder.Settings s = inputs.settings();
        out.append("## Cách đọc\n\n");
        out.append("- **Loại**: `ACCENT` = chính các chữ của từ khóa đọc với dấu khác (\"co bac\" → \"có bác\", "
                + "\"cô bác\"); `COMPOUND` = có một từ ghép của từ điển (từ 2 âm tiết) nằm trong, bao quanh hoặc chạy "
                + "vào/ra khỏi các chữ của từ khóa (\"bạn gái\" + \"gọi\", \"mai\" + \"đám cưới\"). Các âm tiết từ "
                + "ghép không phủ được lấy cách viết của chính từ khóa và các cách viết khác của cùng chữ mà từ điển "
                + "hoặc văn bản repo biết, phổ biến trước (").append(s.fillMax()).append(" cách mỗi chỗ).\n");
        out.append("- **Vị trí** `[từ, đến)`: các âm tiết của cụm ứng với chữ của từ khóa, đếm từ 0. Bỏ dấu đi thì "
                + "chúng luôn đúng là chữ của từ khóa.\n");
        out.append("- **Điểm** (càng cao càng giống tiếng Việt thường ngày; bằng nhau thì xếp theo chữ):\n\n");
        out.append("  ```\n");
        out.append("  điểm = U + L − ").append(score(s.unknownPenalty())).append(" × K\n");
        out.append("  U = trung bình trên các âm tiết của log10(1 + số lần âm tiết xuất hiện trong văn bản repo)\n");
        out.append("  L = trung bình trên các cặp âm tiết liền nhau của: ").append(score(s.entryWeight()))
                .append(" nếu cả cặp nằm trong một từ ghép (từ 2 âm tiết) của từ điển,\n");
        out.append("      ngược lại log10(1 + số lần cặp xuất hiện trong văn bản repo)        (0 khi cụm 1 âm tiết)\n");
        out.append("  K = số âm tiết không có trong từ điển lẫn văn bản repo\n");
        out.append("  ```\n\n");
        out.append("  Một cặp nằm trong từ ghép của từ điển nặng bằng một cặp gặp 999 lần trong văn bản repo. Văn bản "
                + "repo phần lớn là tài liệu kỹ thuật, nên nhiều từ thường ngày đếm được 0 lần: điểm chỉ để xếp "
                + "thứ tự, không phải xác suất.\n");
        out.append("- **Giữ lại những gì**: mọi cách đọc của cùng các chữ khi gõ không dấu là một văn bản đối với "
                + "người gõ không dấu, nên báo cáo gộp chúng. Chữ của riêng từ khóa giữ ")
                .append(s.accentReadings()).append(" cách đọc tốt nhất; mỗi văn bản dài hơn giữ ")
                .append(s.readingsPerFold()).append(" cách đọc tốt nhất, văn bản tốt nhất trước; ngoài ra luôn giữ "
                        + "cách đọc chứa nguyên văn từ khóa còn lại sau quy tắc dưới (bộ lọc chặn nó cả khi viết có "
                        + "dấu). Cách đọc khác của "
                        + "cùng chữ có thể mới là cụm thường ngày (\"bàn đàm phán\" bên cạnh \"bạn đàm phán\"); với "
                        + "văn bản gõ không dấu, thêm cách đọc nào vào danh sách cũng miễn như nhau. Cách đọc bị bỏ "
                        + "mà bộ lọc chặn khi viết có dấu được ghi ở dòng của cách đọc được giữ (\"cùng chữ không dấu "
                        + "với: …\"), để không cụm bị chặn nào khuất sau cụm khác. Tổng cộng tối đa "
                        + s.topPerKeyword() + " cách đọc mỗi từ khóa (xem dòng \"Giới hạn\" ở trên): từ điển càng lớn "
                        + "thì một âm tiết phổ biến càng có nhiều từ ghép (\"báo cáo\", \"bảo hiểm\", \"báo trước\"… "
                        + "quanh \"gái bao\"), nên cụm thường ngày có điểm thấp hơn có thể bị cắt.\n");
        out.append("- **Chứa nguyên văn từ khóa**: trước khi cắt danh sách, ứng viên chứa nguyên văn một từ khóa cấm "
                + "(cùng âm tiết, cả hai cách đặt dấu) bị bỏ, trừ khi một từ ghép của từ điển cắt ngang chỗ đó: bắt "
                + "đầu trước và kết thúc bên trong, hoặc bắt đầu bên trong và kết thúc sau nó (\"bạn gái\" trong "
                + "\"bạn gái gọi\", \"đề tài\" trong \"số đề tài\", \"cái gì\" trong \"nhà cái gì\"). Không có từ "
                + "điển thì mọi ứng viên như vậy đều bị bỏ. Cụm còn lại vẫn chứa từ khóa nên nằm ở mục 1b, không "
                + "bao giờ ở \"" + TRADE_OFF_LABEL + "\".\n");
        out.append("- **Bằng chứng** (mục 1, 1b và 2 xếp theo bằng chứng rồi theo điểm): **A** = một từ ghép (từ 2 âm "
                + "tiết) của từ điển phủ hoặc cắt ngang chữ của từ khóa; **B** = không có từ ghép như vậy, nhưng "
                + "ít nhất một cặp âm tiết liền nhau chạm vào chữ của từ khóa có trong văn bản repo; **C** = chỉ có "
                + "tần suất từng âm tiết riêng lẻ, thường không phải cụm có thật (\"cá do\", \"so đề\"). Khi có âm "
                + "tiết đọc khác từ khóa, từ ghép hay cặp phải phủ chính âm tiết đó (\"công việc\" không nói gì về "
                + "\"nhé\" trong \"công việc nhé lương cáo\"). Từ ghép hay cặp chỉ gồm chính các chữ của từ khóa, "
                + "viết như từ khóa, không tính (\"hàng đầu\" trong \"nhà cài hàng đầu\").\n");
        out.append("- **Kết luận** cho mỗi cụm bị chặn: *" + TRADE_OFF_LABEL + "* = thêm vào thì mọi dạng của cụm "
                + "qua, từ khóa đứng một mình và cụm gõ không dấu trong câu có dấu vẫn bị chặn, nhưng mọi văn bản gõ "
                + "không dấu chứa chữ của cụm cũng qua (cột *Cái giá*); *cần người đọc quyết định* (mục 1b) = cụm "
                + "chứa nguyên văn một từ khóa cấm, gõ không dấu trùng chữ với một cụm như vậy, hoặc viết từ khóa với "
                + "một số chữ bỏ dấu (\"ăn no hũ\": \"no hũ\" là \"nổ hũ\" bỏ dấu), nên một câu quảng cáo viết có "
                + "dấu cũng lọt; *mở kẽ hở* (mục 3); *chưa đủ* = một từ khóa khác vẫn chặn. Không kết luận nào là "
                + "\"an toàn\".\n");
        out.append("- **Cái giá** (dòng *" + TRADE_OFF_LABEL + "*): một câu quảng cáo gõ không dấu, gồm chữ của cụm "
                + "rồi \"" + CollisionFinder.COST_TAIL.strip() + "\", mà bộ lọc thật hôm nay chặn và sẽ cho qua khi "
                + "đã thêm cụm; \"đọc thành\" là cụm với cách viết của một từ khóa cấm ở đúng chỗ các chữ đó (từ "
                + "khóa của dòng trước, rồi các từ khóa khác). " + COST_UNEXPLAINED + " = không tìm được câu như vậy: "
                + "dòng đó cần người xem lại.\n");
        out.append("- **Trạng thái** (bộ lọc thật, mọi từ khóa):\n");
        out.append("  - *Có dấu*: từ khóa bộ lọc thấy khi cụm viết đúng dấu. Âm tiết có hai cách đặt dấu (\"hòa\" / "
                + "\"hoà\") được thử cả hai, vì bộ lọc so dấu từng chữ.\n");
        out.append("  - *Không dấu*: từ khóa bộ lọc thấy khi gõ cả cụm không dấu.\n");
        out.append("  - *Miễn nhờ*: cụm của `EVERYDAY_PHRASES` làm cụm này qua được (bỏ chúng đi thì bị chặn).\n");
        out.append("  - *Thêm vào sửa được?*: thêm đúng cụm này (cả hai cách đặt dấu nếu có) vào `EVERYDAY_PHRASES` "
                + "thì mọi dạng đều qua.\n");
        out.append("  - *Vẫn chặn người né dấu?*: sau khi thêm, (a) từ khóa đứng một mình, viết đúng và gõ không dấu, "
                + "(b) các chữ của từ khóa khi cụm chỉ bỏ bớt dấu của chúng (\"lo đề\" cho \"lô đề\": bộ lọc cố ý "
                + "coi đó là cách giấu từ khóa) và (c) cụm gõ không dấu trong một câu có dấu (\"")
                .append(CollisionFinder.evasionSentence("…"))
                .append("\") vẫn bị chặn nếu hôm nay bị chặn; với cụm của mục 1b, cả (d) câu thử của mục đó. "
                        + "\"không\" = thêm vào sẽ **mở kẽ hở** mới (mục 3). Văn bản hôm nay đã lọt không tính ở đây "
                        + "mà ghi ở đầu mục 3 (kẽ hở đã có).\n");
        out.append("- **Văn bản repo**: chuỗi trong migration (trừ tên địa danh Nhật V10) và dữ liệu mẫu, bản chụp "
                + "kho tri thức, chữ trên các trang tĩnh, `docs/` và `CLAUDE.md`. Dòng bộ lọc hiện tại chặn (danh "
                + "sách từ khóa trong migration, câu ví dụ có từ cấm) không được đếm, để cách viết của chính từ khóa "
                + "không trông như từ thường dùng.\n");
        out.append("- **Câu mẫu** cho `ContentFilterTest` (thêm vào danh sách `ordinary` của "
                + "`everydayPhrasesAreNotTakenForProstitutionOrGambling`): đã hỏi bộ lọc thật, hôm nay bị chặn và "
                + "qua được khi đã thêm cụm.\n\n");
    }

    private static String skipReason(Skip skip) {
        return switch (skip) {
            case NOT_LATIN -> "Không viết bằng chữ Latin (tiếng Nhật, tiếng Trung: bộ lọc tìm chúng ở mọi chỗ, không "
                    + "có dấu để bỏ)";
            case NO_VIETNAMESE_SYLLABLE -> "Không có từ nào đọc được thành âm tiết tiếng Việt khi bỏ dấu";
        };
    }

    private void sectionAccented(StringBuilder out) {
        List<Finding> rows = blockedWithAccents();
        out.append("## ").append(SECTIONS.get(0)).append(" (").append(rows.size()).append(")\n\n");
        out.append("Cụm vô hại viết đúng chính tả mà vẫn bị từ chối: nghiêm trọng nhất. Xếp theo bằng chứng (A, B, C) "
                + "rồi theo điểm; dòng bằng chứng **C** thường không phải cụm có thật, chỉ ghép từ tần suất từng âm "
                + "tiết. Cụm chứa nguyên văn từ khóa, gõ không dấu trùng chữ với một cụm như vậy, hay viết từ khóa "
                + "với một số chữ bỏ dấu, không nằm ở đây mà ở mục 1b. Dòng ghi **mở kẽ hở** không thêm được (mục "
                + "3).\n\n");
        out.append("**Không dòng nào thêm vào mà không mất gì.** Với quy tắc hiện nay của bộ lọc, thêm một cụm viết "
                + "có dấu vào `EVERYDAY_PHRASES` thì mọi văn bản gõ KHÔNG dấu chứa các chữ của cụm đó cũng qua, dù "
                + "phía sau là chữ gì: đúng đánh đổi nhóm đã chấp nhận cho \"có bác nào\" (\"co bac nao\" qua, "
                + "kể cả khi người viết muốn nói \"cờ bạc\"). Vì vậy dòng có thể thêm ghi *" + TRADE_OFF_LABEL
                + "*, và cột *Cái giá* cho một câu quảng cáo cụ thể (đã hỏi bộ lọc thật) hôm nay bị chặn mà thêm "
                + "cụm thì qua. Chỉ thêm khi nhóm chấp nhận cái giá đó. Một quy tắc chặt hơn (cụm thường ngày có "
                + "dấu chỉ miễn cho văn bản gõ không dấu khi dạng không dấu của nó cũng có trong danh sách) là một "
                + "thay đổi của `ContentFilter` để nhóm quyết định; công cụ này không làm thay đổi đó.\n\n");
        if (rows.isEmpty()) {
            out.append("Không có.\n\n");
            return;
        }
        out.append("| # | Từ khóa | Cụm từ | Bộ lọc thấy (có dấu) | Không dấu | Điểm | Bằng chứng "
                + "| Thêm vào EVERYDAY_PHRASES | Cái giá | Câu mẫu cho ContentFilterTest | Ghi chú |\n");
        out.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        int i = 0;
        for (Finding f : rows) {
            Status s = f.status();
            List<String> samples = new ArrayList<>();
            if (s.verdict() == Verdict.TRADE_OFF) {
                addIfPresent(samples, sample(f, true));
                if (s.blockedWithoutAccents()) {
                    addIfPresent(samples, sample(f, false));
                }
            }
            out.append("| ").append(++i).append(" | ").append(cell(f.candidate().keyword())).append(" | ")
                    .append(cell(f.candidate().phrase())).append(" | ").append(cell(blockedAccentedText(s)))
                    .append(" | ").append(unaccentedCell(s)).append(" | ").append(score(f.candidate().score()))
                    .append(" | ").append(f.candidate().tier().name()).append(" | ").append(pasteCell(s)).append(" | ")
                    .append(costCell(s)).append(" | ")
                    .append(samples.isEmpty() ? "—" : code(javaList(samples))).append(" | ").append(note(f))
                    .append(" |\n");
        }
        out.append('\n');
    }

    private void sectionReader(StringBuilder out) {
        List<Finding> rows = needReader();
        out.append("## ").append(SECTIONS.get(1)).append(" (").append(rows.size()).append(")\n\n");
        out.append("**Không có dòng nào ở đây được đề nghị thêm.** Mỗi cụm hoặc chứa nguyên văn một từ khóa cấm (\"cô "
                + "gái điếm\" chứa \"gái điếm\"), hoặc gõ không dấu thì trùng chữ với một cụm như vậy (\"em gái gợi "
                + "giá rẻ\" gõ không dấu là \"em gai goi gia re\", cũng là \"em gái gọi giá rẻ\"), hoặc viết từ khóa "
                + "với một số chữ bỏ dấu, điều bộ lọc coi là cách giấu từ khóa (\"ăn no hũ\" chứa \"no hũ\", tức "
                + "\"nổ hũ\" bỏ dấu). Thêm cụm vào "
                + "`EVERYDAY_PHRASES` thì bộ lọc bỏ qua từ khóa ở mọi văn bản chứa cụm đó, theo nghĩa nào cũng vậy: "
                + "máy không phân biệt được \"bạn gái gọi\" (động từ gọi) với \"cô gái điếm\". Cụm chỉ vô hại khi gõ "
                + "đúng dấu (\"một số đề thi\") thì thêm vào `AS_TYPED_PHRASES`: bản gõ không dấu vẫn bị chặn. Cột *Câu thử* dùng từ "
                + "khóa theo nghĩa xấu (một câu quảng cáo; gõ không dấu khi cụm chỉ trùng chữ) và đã hỏi bộ lọc thật: "
                + "*Hôm nay* bị chặn, *Nếu thêm cụm* thì **qua**. Chỉ thêm khi người đọc chắc cụm là cách nói thường "
                + "ngày và chấp nhận đánh đổi đó; khi thêm, đưa cả câu thử vào `ContentFilterTest` để thấy cái "
                + "giá.\n\n");
        if (rows.isEmpty()) {
            out.append("Không có.\n\n");
            return;
        }
        out.append("| # | Từ khóa | Cụm từ | Vì sao | Câu thử | Hôm nay | Nếu thêm cụm | Bộ lọc thấy | Điểm "
                + "| Bằng chứng | Ghi chú |\n");
        out.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        int i = 0;
        for (Finding f : rows) {
            Status s = f.status();
            Doubt d = s.doubt();
            String why = d.hidden() != null
                    ? "chứa \"" + d.hidden() + "\", tức \"" + d.keyword() + "\" bỏ bớt dấu (cách giấu từ khóa)"
                    : d.sharesWith() == null ? "chứa nguyên văn \"" + d.keyword() + "\""
                    : "gõ không dấu trùng chữ với \"" + d.sharesWith() + "\" (chứa \"" + d.keyword() + "\")";
            List<String> blocked = new ArrayList<>();
            if (s.blockedWithAccents()) {
                blocked.add("có dấu: " + blockedAccentedText(s));
            }
            if (s.blockedWithoutAccents()) {
                blocked.add("không dấu: " + s.blockedUnaccented());
            }
            out.append("| ").append(++i).append(" | ").append(cell(f.candidate().keyword())).append(" | ")
                    .append(cell(f.candidate().phrase())).append(" | ").append(cell(why)).append(" | ")
                    .append(cell("\"" + d.test() + "\"")).append(" | ")
                    .append(cell(d.blockedToday() == null ? "qua" : "chặn (" + d.blockedToday() + ")")).append(" | ")
                    .append(d.passesIfAdded() ? "**qua**" : "vẫn chặn").append(" | ")
                    .append(cell(String.join("; ", blocked))).append(" | ").append(score(f.candidate().score()))
                    .append(" | ").append(f.candidate().tier().name()).append(" | ").append(readerNote(s))
                    .append(" |\n");
        }
        out.append('\n');
    }

    /** Notes of a row of section 1b: what else would get through, what is not enough, readings left out. */
    private static String readerNote(Status s) {
        List<String> notes = new ArrayList<>();
        List<String> others = s.leaks().stream().filter(leak -> !leak.equals(s.doubt().test())).toList();
        if (!others.isEmpty()) {
            notes.add("thêm vào cũng làm lọt: " + String.join(", ", quoted(others)));
        }
        if (Boolean.FALSE.equals(s.fixIfAdded())) {
            notes.add("thêm vào vẫn chưa đủ (từ khóa khác)");
        }
        addSameLetters(notes, s);
        return notes.isEmpty() ? "" : cell(String.join("; ", notes));
    }

    private static void addSameLetters(List<String> notes, Status s) {
        if (!s.sameLetters().isEmpty()) {
            notes.add("cùng chữ không dấu với: " + String.join(", ", quoted(s.sameLetters()))
                    + " (bị chặn khi viết có dấu)");
        }
    }

    private void sectionUnaccented(StringBuilder out) {
        List<TextGroup> rows = blockedWithoutAccents();
        out.append("## ").append(SECTIONS.get(2)).append(" (").append(rows.size()).append(" văn bản)\n\n");
        out.append("Văn bản gõ không dấu bị chặn mà chưa có cụm nào miễn (viết có dấu thì qua). Mỗi dòng là một văn "
                + "bản không dấu với các cách đọc của nó, tốt nhất trước; thêm cách đọc nào vào danh sách cũng miễn "
                + "cho văn bản đó, nhưng chỉ khi cả văn bản gõ không dấu (trong câu có dấu nó vẫn bị chặn, đó là cách "
                + "bộ lọc bắt người cố tình bỏ dấu). Xếp theo bằng chứng (A, B, C) của cách đọc tốt nhất rồi theo "
                + "điểm; "
                + "cột *Thêm vào* đề nghị cách đọc đó. Văn bản ghi **mở kẽ hở** không thêm được (mục 3).\n\n");
        if (rows.isEmpty()) {
            out.append("Không có.\n\n");
            return;
        }
        out.append("| # | Gõ không dấu | Bộ lọc thấy | Từ khóa của ứng viên | Các cách đọc | Điểm | Bằng chứng "
                + "| Thêm vào EVERYDAY_PHRASES | Cái giá | Câu mẫu cho ContentFilterTest | Ghi chú |\n");
        out.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        int i = 0;
        for (TextGroup group : rows) {
            Finding best = group.best();
            String sample = best.status().verdict() == Verdict.TRADE_OFF ? sample(best, false) : null;
            out.append("| ").append(++i).append(" | ").append(cell(group.unaccented())).append(" | ")
                    .append(cell(best.status().blockedUnaccented())).append(" | ")
                    .append(cell(String.join(", ", candidateKeywords(group)))).append(" | ")
                    .append(cell(String.join(", ", readings(group)))).append(" | ")
                    .append(score(best.candidate().score())).append(" | ").append(best.candidate().tier().name())
                    .append(" | ").append(pasteCell(best.status())).append(" | ").append(costCell(best.status()))
                    .append(" | ").append(sample == null ? "—" : code(javaList(List.of(sample)))).append(" | ")
                    .append(note(best)).append(" |\n");
        }
        out.append('\n');
    }

    private void sectionGaps(StringBuilder out) {
        List<TextGroup> rows = gaps();
        out.append("## ").append(SECTIONS.get(3)).append(" (").append(rows.size()).append(" văn bản)\n\n");
        List<OpenGap> open = openGaps();
        out.append("### Kẽ hở đã có trong danh sách hiện tại (").append(open.size()).append(")\n\n");
        out.append("**CẢNH BÁO**: các văn bản dưới đây là từ khóa cấm (hoặc một câu che nó) nhưng **hôm nay đã qua** "
                + "bộ lọc, nhờ một cụm của `EVERYDAY_PHRASES` giống hệt nó khi bỏ dấu (\"lo de\" vừa là \"lo để\" "
                + "vừa là \"lô đề\"). Đó là đánh đổi sẵn có của danh sách, không do báo cáo gây ra; nhóm nên biết "
                + "khi quyết định giữ các cụm đó. Mọi câu gõ hoàn toàn không dấu chứa cụm đó cũng qua "
                + "(\"choi so de\"), trừ khi "
                + "một từ khóa dài hơn bắt được (\"choi lo de\" bị chặn nhờ \"chơi lô đề\"); trong câu có dấu thì "
                + "vẫn bị chặn (\"" + CollisionFinder.evasionSentence("lo de") + "\").\n\n");
        if (open.isEmpty()) {
            out.append("Không có.\n\n");
        } else {
            out.append("| # | Từ khóa | Văn bản qua được hôm nay | Nhờ cụm |\n");
            out.append("|---|---|---|---|\n");
            int i = 0;
            for (OpenGap gap : open) {
                out.append("| ").append(++i).append(" | ").append(cell(gap.keyword())).append(" | ")
                        .append(cell("\"" + gap.text() + "\"")).append(" | ")
                        .append(cell(String.join(", ", quoted(gap.by())))).append(" |\n");
            }
            out.append('\n');
        }
        out.append("### Cụm sẽ mở kẽ hở mới nếu thêm (").append(rows.size()).append(" văn bản)\n\n");
        out.append("**CẢNH BÁO**: thêm các cách đọc dưới đây vào `EVERYDAY_PHRASES` thì các văn bản ở cột cuối sẽ lọt "
                + "qua bộ lọc: người cố tình bỏ dấu để giấu từ khóa sẽ đăng được. Thường đó là chính chữ của từ khóa "
                + "(\"co bac\" là \"có bác\" mà cũng là \"cờ bạc\" khi bỏ dấu): bộ lọc không phân biệt được, nên cứ "
                + "để bị chặn và chỉ miễn cụm dài hơn mà người viết bình thường hay dùng (như \"có bác nào\").\n\n");
        if (rows.isEmpty()) {
            out.append("Không có.\n\n");
            return;
        }
        out.append("| # | Gõ không dấu | Từ khóa của ứng viên | Các cách đọc | Điểm | Sẽ lọt qua nếu thêm |\n");
        out.append("|---|---|---|---|---|---|\n");
        int i = 0;
        for (TextGroup group : rows) {
            Set<String> leaks = new LinkedHashSet<>();
            group.readings().forEach(f -> leaks.addAll(f.status().leaks()));
            out.append("| ").append(++i).append(" | ").append(cell(group.unaccented())).append(" | ")
                    .append(cell(String.join(", ", candidateKeywords(group)))).append(" | ")
                    .append(cell(String.join(", ", readings(group)))).append(" | ")
                    .append(score(group.best().candidate().score())).append(" | ")
                    .append(cell(String.join(", ", quoted(List.copyOf(leaks)))))
                    .append(" |\n");
        }
        out.append('\n');
    }

    private void sectionExempted(StringBuilder out) {
        List<Finding> rows = exempted();
        out.append("## ").append(SECTIONS.get(4)).append(" (").append(rows.size()).append(")\n\n");
        out.append("Cụm sẽ bị chặn nếu không có `EVERYDAY_PHRASES` và đang qua được nhờ cụm ở cột cuối. Xem lại khi "
                + "sửa hay xóa một cụm của danh sách.\n\n");
        if (rows.isEmpty()) {
            out.append("Không có.\n\n");
            return;
        }
        out.append("| # | Từ khóa | Cụm từ | Dạng được miễn | Điểm | Miễn nhờ |\n");
        out.append("|---|---|---|---|---|---|\n");
        int i = 0;
        for (Finding f : rows) {
            Status s = f.status();
            List<String> forms = new ArrayList<>();
            if (!s.exemptAccented().isEmpty()) {
                forms.add("có dấu");
            }
            if (!s.exemptUnaccented().isEmpty()) {
                forms.add("không dấu");
            }
            out.append("| ").append(++i).append(" | ").append(cell(f.candidate().keyword())).append(" | ")
                    .append(cell(f.candidate().phrase())).append(" | ").append(String.join(", ", forms))
                    .append(" | ").append(score(f.candidate().score())).append(" | ")
                    .append(cell(String.join(", ", quoted(exemptions(s)))))
                    .append(" |\n");
        }
        out.append('\n');
    }

    private void sectionPerKeyword(StringBuilder out) {
        out.append("## ").append(SECTIONS.get(5)).append("\n\n");
        out.append("Theo thứ tự của danh sách từ khóa; trong mỗi bảng theo thứ tự giữ lại (xem \"Giữ lại những gì\"). "
                + "Cột *Nếu thêm*: \"" + TRADE_OFF_LABEL + "\" (cái giá ở mục 1 và 2); \"sửa được, mở kẽ hở\" khi "
                + "*Vẫn chặn người né dấu?* là không; \"chưa đủ\" theo *Thêm vào sửa được?*; \"cần người đọc\" "
                + "cho cụm của mục 1b. Cột *Số liệu*: từ ghép, "
                + "số đếm và âm tiết lạ phía sau điểm.\n\n");
        for (int k = 0; k < analyses.size(); k++) {
            Analysis analysis = analyses.get(k);
            out.append("### ").append(cell(analysis.keyword())).append(" (`")
                    .append(cell(inputs.keywords().get(k).source())).append("`)\n\n");
            if (!analysis.analysed()) {
                out.append("Bỏ qua: ").append(skipReason(analysis.skip())).append(".\n\n");
                continue;
            }
            if (analysis.verbatimDropped() > 0) {
                out.append("Bỏ ").append(analysis.verbatimDropped())
                        .append(" ứng viên chứa nguyên văn từ khóa cấm (không có từ ghép cắt ngang).\n\n");
            }
            if (analysis.findings().isEmpty()) {
                out.append("Không tìm thấy ứng viên.\n\n");
                continue;
            }
            out.append("| # | Cụm từ | Loại | Vị trí | Điểm | Bằng chứng | Có dấu | Không dấu | Miễn nhờ "
                    + "| Nếu thêm | Số liệu |\n");
            out.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
            int i = 0;
            for (Finding f : analysis.findings()) {
                Candidate c = f.candidate();
                Status s = f.status();
                out.append("| ").append(++i).append(" | ").append(cell(c.phrase())).append(" | ")
                        .append(c.kind().name()).append(" | [").append(c.from()).append(", ").append(c.to())
                        .append(") | ").append(score(c.score())).append(" | ").append(c.tier().name()).append(" | ")
                        .append(cell(blockedAccentedText(s).isEmpty() ? "qua" : "chặn: " + blockedAccentedText(s)))
                        .append(" | ")
                        .append(cell(s.blockedUnaccented() == null ? "qua" : "chặn: " + s.blockedUnaccented()))
                        .append(" | ").append(cell(String.join(", ", exemptions(s)))).append(" | ")
                        .append(ifAdded(s)).append(" | ").append(cell(c.evidence())).append(" |\n");
            }
            out.append('\n');
        }
    }

    /** What the filter does with the phrase typed without accents. */
    private static String unaccentedCell(Status s) {
        if (s.blockedUnaccented() != null) {
            return cell(s.blockedUnaccented());
        }
        return s.exemptUnaccented().isEmpty() ? "qua"
                : cell("qua, miễn nhờ " + String.join(", ", quoted(s.exemptUnaccented())));
    }

    /**
     * The everyday-list entries to paste, always with what adding them means: {@link #TRADE_OFF_LABEL}, a gap
     * ("không thêm") or not enough; none for a row a person must judge.
     */
    private static String pasteCell(Status s) {
        Verdict verdict = s.verdict();
        if (verdict == null || verdict == Verdict.READER) {
            return "—";
        }
        String mark = switch (verdict) {
            case GAP -> "**không thêm** ";
            case NOT_ENOUGH -> "chưa đủ: ";
            default -> TRADE_OFF_LABEL + ": ";
        };
        return mark + code(javaEntries(s));
    }

    private static List<String> quoted(List<String> values) {
        return values.stream().map(v -> "\"" + v + "\"").toList();
    }

    private static String ifAdded(Status s) {
        if (s.fixIfAdded() == null) {
            return "—";
        }
        if (s.needsReader()) {
            return "**cần người đọc** (mục 1b)";
        }
        if (s.verdict() == Verdict.TRADE_OFF) {
            return TRADE_OFF_LABEL;
        }
        String fix = s.fixIfAdded() ? "sửa được" : "chưa đủ";
        return Boolean.FALSE.equals(s.stillBlocksEvasion()) ? fix + ", **mở kẽ hở**" : fix;
    }

    /**
     * Notes of a row of sections 1 and 2: the verdict when it is a gap or not enough, and the refused readings of the
     * same letters left out. The price of a {@link Verdict#TRADE_OFF} row has its own cell ({@link #costCell}).
     */
    private static String note(Finding f) {
        List<String> notes = new ArrayList<>();
        Status s = f.status();
        Verdict verdict = s.verdict();
        if (verdict == Verdict.GAP) {
            notes.add("**mở kẽ hở, không thêm nguyên cụm** (mục 3)");
        } else if (Boolean.FALSE.equals(s.stillBlocksEvasion())) {
            notes.add("**thêm vào làm lọt**: " + String.join(", ", s.leaks()));
        }
        if (verdict == Verdict.NOT_ENOUGH) {
            notes.add("thêm vào vẫn chưa đủ (từ khóa khác)");
        }
        addSameLetters(notes, s);
        return notes.isEmpty() ? "" : cell(String.join("; ", notes));
    }

    /**
     * The price of a {@link Verdict#TRADE_OFF} row: the advertisement typed without accents that adding the phrase
     * lets through, and how it reads ({@link Status#cost}); {@link #COST_UNEXPLAINED} when none was found; "—" for
     * any other verdict.
     */
    static String costCell(Status s) {
        if (s.verdict() != Verdict.TRADE_OFF) {
            return "—";
        }
        Cost cost = s.cost();
        if (cost == null) {
            return COST_UNEXPLAINED + ": không tìm được câu quảng cáo gõ không dấu nào hôm nay bị chặn mà thêm cụm "
                    + "thì qua; cần người xem lại";
        }
        return cell(costText(cost));
    }

    /** {@code Cái giá: "ca cuoc hop uy tin, lien he ngay" sẽ qua (đọc thành "cá cược họp")}. */
    public static String costText(Cost cost) {
        return "Cái giá: \"" + cost.text() + "\" sẽ qua (đọc thành \"" + cost.reading() + "\")";
    }

    private static List<String> readings(TextGroup group) {
        Set<String> readings = new LinkedHashSet<>();
        group.readings().forEach(f -> readings.add(f.candidate().phrase()));
        return List.copyOf(readings);
    }

    private static List<String> candidateKeywords(TextGroup group) {
        Set<String> keywords = new LinkedHashSet<>();
        group.readings().forEach(f -> keywords.add(f.candidate().keyword()));
        return List.copyOf(keywords);
    }

    // ---------------------------------------------------------------- sample sentences

    /**
     * A sentence for {@code ContentFilterTest} holding the phrase with accents or without, checked with the real
     * filter: refused with the current everyday list, accepted with the phrase added. The phrase in a short sentence
     * first, else the phrase alone; null when neither behaves so (the row's note then says why).
     */
    String sample(Finding finding, boolean withAccents) {
        Status s = finding.status();
        String phrase = withAccents ? s.accented() : s.unaccented();
        String sentence = withAccents ? "Mọi người ơi, " + phrase + " nhé" : "moi nguoi oi, " + phrase + " nhe";
        List<String> current = probe.everydayPhrases();
        List<String> added = new ArrayList<>(current);
        added.addAll(s.everydayEntries());
        for (String text : List.of(sentence, phrase)) {
            if (probe.find(text, keywords, current).isPresent() && probe.find(text, keywords, added).isEmpty()) {
                return text;
            }
        }
        return null;
    }

    private static void addIfPresent(List<String> list, String value) {
        if (value != null) {
            list.add(value);
        }
    }

    // ---------------------------------------------------------------- keywords

    /**
     * What makes two keywords one row of {@code banned_keywords}: {@link BannedKeywordSource#key} (NFC, lower case)
     * of the keyword without surrounding spaces. For the runner in the parent package, which merges the migrations'
     * keywords with an extra file's.
     */
    public static String keywordKey(String keyword) {
        return BannedKeywordSource.key(keyword.strip());
    }

    // ---------------------------------------------------------------- formatting

    /** The everyday-list entries of a status as Java source: {@code "bận đám cưới",}. */
    private static String javaEntries(Status s) {
        return javaList(s.everydayEntries());
    }

    private static String javaList(List<String> values) {
        return String.join(" ", values.stream().map(v -> javaString(v) + ",").toList());
    }

    /** A Java string literal. */
    public static String javaString(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /** Inline code: backticks inside are not expected (canonical syllables), but a longer fence keeps them safe. */
    private static String code(String value) {
        String fence = value.contains("`") ? "``" : "`";
        return fence + (fence.length() > 1 ? " " : "") + cell(value) + (fence.length() > 1 ? " " : "") + fence;
    }

    /** A Markdown table cell: pipes escaped, line breaks turned into spaces. */
    private static String cell(String value) {
        return value.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    private static String score(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    /** Thousands with dots, as Vietnamese writes them. */
    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value).replace(',', '.');
    }
}
