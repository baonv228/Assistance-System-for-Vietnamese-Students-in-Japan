package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The search over the real knowledge base of senpaioi.com (snapshot, see {@link LiveKbSnapshot}) with the offline
 * embeddings, the configuration of a server without a Gemini key: Members' questions find the right guide or FAQ entry
 * in the first three passages, questions outside the knowledge base are not confident. Prints the table of hits.
 */
class LiveSnapshotSearchTest {

    private static KnowledgeSearchEngine engine;
    private static DevEmbeddingClient embeddings;
    private static KnowledgeSearchEngine.Settings settings;
    private static List<Chunker.Document> documents;

    @BeforeAll
    static void index() {
        documents = LiveKbSnapshot.load().documents();
        embeddings = new DevEmbeddingClient();
        engine = KnowledgeSearchEngine.index(documents, embeddings);
        settings = KnowledgeSearchEngine.Settings.defaultsFor(embeddings.model());
    }

    @Test
    void snapshotIsIndexedOnceWithEveryPassageEmbedded() {
        int chunks = documents.stream().mapToInt(d -> d.chunks().size()).sum();
        report(String.format("Snapshot %s: %d documents, %d passages, %d indexed (%d duplicates), %d vectors",
                LiveKbSnapshot.load().fetchedAt(), documents.size(), chunks, engine.size(), engine.duplicates(),
                engine.vectorCount()));
        assertThat(documents).hasSize(28 + 11);
        // Guides 34/44 and 35/45 repeat passages: kept once
        assertThat(engine.duplicates()).isGreaterThan(0);
        assertThat(engine.size()).isEqualTo(chunks - engine.duplicates());
        assertThat(engine.vectorCount()).isEqualTo(engine.size());
        assertThat(engine.vectorModel()).isEqualTo("dev-hash@768");
    }

    /**
     * @param expected  source:id of the documents that answer it
     * @param within    the first passages one of them must be in (3; 5 = the passages the assistant sends the model)
     * @param confident whether the offline search must be confident: false where the question's words are not the
     *                  passage's ("visa" for "thời gian lưu trú", "lấy lại tiền" for "khoản thanh toán"), which only
     *                  Gemini's vectors connect
     */
    record Case(String query, Set<String> expected, int within, boolean confident) {

        Case(String query, Set<String> expected) {
            this(query, expected, 3, true);
        }
    }

    private static final List<Case> ON_TOPIC = List.of(
            new Case("Nếu làm mất thẻ cư trú thì phải làm gì?", Set.of("FAQ:8", "GUIDE:22")),
            new Case("mat the cu tru", Set.of("FAQ:8", "GUIDE:22")),
            new Case("gọi cấp cứu số mấy", Set.of("GUIDE:43", "FAQ:9")),
            new Case("gia hạn visa", Set.of("GUIDE:34", "GUIDE:44"), 3, false),
            new Case("đổ rác", Set.of("GUIDE:25", "FAQ:5")),
            new Case("mở tài khoản ngân hàng", Set.of("GUIDE:37")),
            new Case("在留カード", Set.of("GUIDE:22", "FAQ:8")),
            new Case("Động đất thì nên làm gì?", Set.of("GUIDE:42")),
            new Case("Bị mất hộ chiếu ở Nhật", Set.of("GUIDE:41", "FAQ:10")),
            new Case("du học sinh được làm thêm bao nhiêu tiếng một tuần", Set.of("GUIDE:39", "FAQ:6", "FAQ:11")),
            new Case("đăng ký bảo hiểm y tế quốc dân", Set.of("GUIDE:38")),
            new Case("mua sim điện thoại", Set.of("FAQ:4")),
            new Case("thuê nhà cần tiền cọc bao nhiêu", Set.of("GUIDE:23")),
            new Case("cách đi tàu điện ở Nhật", Set.of("GUIDE:24")),
            new Case("mang bao nhiêu tiền mặt khi nhập cảnh thì phải khai báo", Set.of("GUIDE:33", "FAQ:3")),
            new Case("về nước rồi có lấy lại tiền nenkin được không", Set.of("GUIDE:49"), 5, false),
            new Case("xin giấy chứng nhận COE", Set.of("GUIDE:29")));

    private static final List<String> OFF_TOPIC = List.of(
            "cách nấu phở",
            "viết code Java",
            "ai là tổng thống Mỹ",
            "công thức làm bánh mì",
            "giá vàng hôm nay",
            "kết quả bóng đá tối qua",
            "thời tiết Hà Nội ngày mai",
            "học lập trình Python ở đâu");

    @Test
    void membersQuestionsFindTheRightDocumentInTheFirstThree() {
        List<String> misses = new ArrayList<>();
        report("query | confident | best cosine | best coverage | first 5 (source:id cosine/coverage, * = no word pair of"
                + " the question, k/v = keyword/vector rank)");
        for (Case c : ON_TOPIC) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(c.query(), embeddings, 5, settings);
            print(c.query(), outcome);
            List<String> first = outcome.hits().stream().limit(c.within())
                    .map(h -> h.passage().sourceType() + ":" + h.passage().sourceId()).toList();
            if (first.stream().noneMatch(c.expected()::contains)) {
                misses.add(c.query() + " → " + first);
            }
            if (c.confident() && !outcome.confident()) {
                misses.add(c.query() + " not confident");
            }
            assertThat(outcome.mode()).isEqualTo("HYBRID");
        }
        assertThat(misses).isEmpty();
    }

    /** The embedding service down (BUSY): the words alone still find them. */
    @Test
    void keywordSearchAloneFindsThemToo() {
        List<String> misses = new ArrayList<>();
        report("keyword search only:");
        for (Case c : ON_TOPIC) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(c.query(), (float[]) null, 5, settings);
            print(c.query(), outcome);
            assertThat(outcome.mode()).isEqualTo("KEYWORD");
            List<String> first = outcome.hits().stream().limit(c.within())
                    .map(h -> h.passage().sourceType() + ":" + h.passage().sourceId()).toList();
            if (first.stream().noneMatch(c.expected()::contains)) {
                misses.add(c.query() + " → " + first);
            }
        }
        assertThat(misses).isEmpty();
    }

    @Test
    void questionsOutsideTheKnowledgeBaseAreNotConfident() {
        for (String query : OFF_TOPIC) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(query, embeddings, 5, settings);
            print(query, outcome);
            assertThat(outcome.confident()).as(query).isFalse();
        }
    }

    private static final StringBuilder REPORT = new StringBuilder();

    private static void report(String line) {
        System.out.println(line);
        synchronized (REPORT) {
            REPORT.append(line.stripTrailing()).append(System.lineSeparator());
        }
    }

    /** The table in UTF-8 (the Windows console cannot show Vietnamese): target/assistant/live-snapshot-hits.txt. */
    @AfterAll
    static void writeReport() throws IOException {
        Path file = Path.of("target", "assistant", "live-snapshot-hits.txt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, REPORT, StandardCharsets.UTF_8);
    }

    private static void print(String query, KnowledgeSearchEngine.Outcome outcome) {
        StringBuilder line = new StringBuilder();
        line.append(query).append(" | ").append(outcome.confident()).append(" | ")
                .append(String.format(Locale.ROOT, "%.3f", outcome.bestCosine())).append(" | ")
                .append(String.format(Locale.ROOT, "%.2f", outcome.bestCoverage())).append(" |");
        for (KnowledgeSearchEngine.Hit hit : outcome.hits().subList(0, Math.min(5, outcome.hits().size()))) {
            Passage p = hit.passage();
            line.append(' ').append(p.sourceType()).append(':').append(p.sourceId())
                    .append(String.format(Locale.ROOT, "(%.2f/%.2f%s k%s v%s)",
                            hit.cosine() == null ? 0 : hit.cosine(), hit.coverage(), hit.phrase() ? "" : "*",
                            hit.keywordRank() == null ? "-" : hit.keywordRank(),
                            hit.vectorRank() == null ? "-" : hit.vectorRank()));
        }
        report(line.toString());
    }
}
