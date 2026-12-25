package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The knowledge base against MySQL (own database {@code asvsj_kb_test_20261207}): published guides, FAQ entries and
 * the Moderators' documents become passages, drafts and deleted ones do not; an edit embeds only the passage that
 * changed; unpublishing removes; an embedding service that is busy leaves the passages keyword-searchable until the
 * next run; the status says what is indexed. The embedding model is a counting stand-in ("test-embed@256", treated like
 * Gemini: vectors stored); no outside service is called. Every test makes its own sources with made-up words and
 * deletes them at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_kb_test_20261207?createDatabaseIfNotExist=true"
                + "&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.places.osm.enabled=false",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.media.local-dir=target/kb-test-uploads",
        "app.assistant.knowledge.sync-on-start=false",
        "app.assistant.knowledge.sync-interval-ms=3600000",
        "app.assistant.knowledge.write=true"
})
@ActiveProfiles("local")
class KnowledgeIndexFlowTest {

    private static final String MODEL = "test-embed@256";

    @Autowired
    KnowledgeIndexService index;
    @Autowired
    HybridRetriever retriever;
    @Autowired
    KnowledgeRepository repository;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    CountingEmbeddings embeddings;

    private final Random random = new Random();
    private final List<Long> guides = new ArrayList<>();
    private final List<Long> faqs = new ArrayList<>();
    private final List<Long> manuals = new ArrayList<>();
    private long author;

    @TestConfiguration
    static class Embeddings {

        @Bean
        @Primary
        CountingEmbeddings countingEmbeddings() {
            return new CountingEmbeddings();
        }
    }

    /** Offline hashed vectors under a model name of its own, counted; can be made BUSY like Gemini on a 429. */
    static final class CountingEmbeddings implements EmbeddingClient {

        private final DevEmbeddingClient dev = new DevEmbeddingClient(256);
        final List<String> texts = new CopyOnWriteArrayList<>();
        final AtomicInteger queries = new AtomicInteger();
        volatile boolean documentsBusy;
        volatile boolean queriesBusy;

        @Override
        public boolean aiEnabled() {
            return true;
        }

        @Override
        public String model() {
            return MODEL;
        }

        @Override
        public int dimensions() {
            return 256;
        }

        @Override
        public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
            if (documentsBusy) {
                throw new LlmException(LlmException.Kind.BUSY, "HTTP 429 RESOURCE_EXHAUSTED");
            }
            inputs.forEach(input -> texts.add(input.text()));
            return dev.embedDocuments(inputs);
        }

        @Override
        public float[] embedQuery(String text) {
            queries.incrementAndGet();
            if (queriesBusy) {
                throw new LlmException(LlmException.Kind.BUSY, "HTTP 429 RESOURCE_EXHAUSTED");
            }
            return dev.embedQuery(text);
        }
    }

    @BeforeEach
    void start() {
        embeddings.documentsBusy = false;
        embeddings.queriesBusy = false;
        String tag = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO users(email, display_name, role, status, is_adult_confirmed) "
                + "VALUES (?, ?, 'MODERATOR', 'ACTIVE', TRUE)", tag + "@kb.test.local", "KB " + tag.substring(0, 6));
        author = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, tag + "@kb.test.local");
        // Whatever the database holds already (sample data, rows of an earlier run) is indexed before counting
        assertThat(index.syncNow().error()).isNull();
        embeddings.texts.clear();
    }

    @AfterEach
    void cleanUp() {
        // A run a retrieval asked for finishes first, so it never runs into the next test
        await("no run waiting or running", () -> !index.busy());
        embeddings.documentsBusy = false;
        embeddings.queriesBusy = false;
        guides.forEach(id -> jdbc.update("DELETE FROM guide_items WHERE id = ?", id));
        faqs.forEach(id -> jdbc.update("DELETE FROM faq_entries WHERE id = ?", id));
        manuals.forEach(id -> jdbc.update("DELETE FROM kb_documents WHERE id = ?", id));
        index.syncNow();
        jdbc.update("DELETE FROM users WHERE id = ?", author);
    }

    // ---------------------------------------------------------------- what is indexed

    @Test
    void publishedGuidesFaqEntriesAndActiveDocumentsAreIndexedTheRestIsNot() {
        String intro = word();
        String papers = word();
        String office = word();
        String task = word();
        long guide = guide("Đổi thẻ cư trú " + intro, "Tóm tắt " + intro + " cho người mới đến.", true, false, true,
                section("Hồ sơ cần mang", "Mang hộ chiếu và ảnh " + papers + " đến quầy."),
                section("Nơi nộp", "Nộp tại Cục Xuất nhập cảnh " + office + "."));
        task(guide, "Chụp ảnh " + task, "Ảnh 4 x 3 cm");
        String draft = word();
        long draftGuide = guide("Bản nháp " + draft, null, false, false, false, section("Mục", "Nội dung " + draft));
        String deleted = word();
        long deletedGuide = guide("Đã xóa " + deleted, null, true, true, false, section("Mục", "Nội dung " + deleted));
        String faqWord = word();
        String fromAnswers = word();
        long faq = faq("Hỏi về " + faqWord + "?", "", true);
        faqAnswer(faq, "Trả lời thứ nhất " + fromAnswers + ".");
        faqAnswer(faq, "Trả lời thứ hai " + fromAnswers + " nữa.");
        String hiddenFaq = word();
        long unpublishedFaq = faq("Câu " + hiddenFaq + "?", "Trả lời " + hiddenFaq + ".", false);
        String noAnswer = word();
        long emptyFaq = faq("Câu chưa có trả lời " + noAnswer + "?", " ", true);
        String manualWord = word();
        long manual = manual("Tài liệu " + manualWord, "# Gia hạn\nNộp đơn " + manualWord + " trước 3 tháng.",
                "ACTIVE");
        String hiddenManual = word();
        long hidden = manual("Tài liệu ẩn " + hiddenManual, "Nội dung " + hiddenManual + ".", "HIDDEN");
        String hiddenBefore = hiddenDocumentRow(hidden);

        KnowledgeIndex.SyncReport report = index.syncNow();
        assertThat(report.error()).isNull();
        // Guide: introduction, two sections, the checklist; FAQ: one passage; document: one
        assertThat(report.added()).isEqualTo(4 + 1 + 1);
        assertThat(embeddings.texts).hasSize(6);

        Map<String, Object> mirror = jdbc.queryForMap(
                "SELECT id, title, link, status, created_by FROM kb_documents WHERE source_type = 'GUIDE' AND source_id = ?",
                guide);
        assertThat(mirror.get("link")).isEqualTo("/guides/" + guide);
        assertThat(mirror.get("status")).isEqualTo("ACTIVE");
        assertThat(mirror.get("created_by")).isNull();
        List<Map<String, Object>> chunks = jdbc.queryForList("""
                SELECT chunk_no, heading, embedding_model, embedding_dims, LENGTH(embedding) AS bytes FROM kb_chunks
                WHERE document_id = ? ORDER BY chunk_no""", mirror.get("id"));
        assertThat(chunks).extracting(c -> c.get("heading"))
                .containsExactly("Giới thiệu", "Hồ sơ cần mang", "Nơi nộp", "Việc cần chuẩn bị");
        assertThat(chunks).extracting(c -> ((Number) c.get("chunk_no")).intValue()).containsExactly(0, 1, 2, 3);
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.get("embedding_model")).isEqualTo(MODEL);
            assertThat(((Number) c.get("embedding_dims")).intValue()).isEqualTo(256);
            assertThat(((Number) c.get("bytes")).intValue()).isEqualTo(256 * 4);
        });
        assertThat(mirrorCount("GUIDE", draftGuide)).isZero();
        assertThat(mirrorCount("GUIDE", deletedGuide)).isZero();
        assertThat(mirrorCount("FAQ", faq)).isEqualTo(1);
        assertThat(mirrorCount("FAQ", unpublishedFaq)).isZero();
        assertThat(mirrorCount("FAQ", emptyFaq)).isZero();
        assertThat(chunkCount(manual)).isEqualTo(1);
        assertThat(chunkCount(hidden)).isZero();
        // A Moderator's row is only read: a hidden one stays exactly as it was
        assertThat(hiddenDocumentRow(hidden)).isEqualTo(hiddenBefore);

        RetrievedChunk papersHit = first("ảnh " + papers);
        assertThat(papersHit.sourceType()).isEqualTo("GUIDE");
        assertThat(papersHit.sourceId()).isEqualTo(guide);
        assertThat(papersHit.title()).isEqualTo("Đổi thẻ cư trú " + intro);
        assertThat(papersHit.heading()).isEqualTo("Hồ sơ cần mang");
        assertThat(papersHit.link()).isEqualTo("/guides/" + guide);
        assertThat(papersHit.keywordRank()).isEqualTo(1);
        assertThat(first(task).heading()).isEqualTo("Việc cần chuẩn bị");
        assertThat(first("tóm tắt " + intro).heading()).isEqualTo("Giới thiệu");
        RetrievedChunk faqHit = first(fromAnswers);
        assertThat(faqHit.sourceType()).isEqualTo("FAQ");
        assertThat(faqHit.sourceId()).isEqualTo(faq);
        assertThat(faqHit.link()).isEqualTo("/qa?tab=faq&id=" + faq);
        assertThat(faqHit.content()).contains("Trả lời thứ nhất", "Trả lời thứ hai");
        RetrievedChunk manualHit = first(manualWord);
        assertThat(manualHit.sourceType()).isEqualTo("MANUAL");
        assertThat(manualHit.sourceId()).isNull();
        assertThat(manualHit.link()).isNull();
        assertThat(manualHit.heading()).isEqualTo("Gia hạn");
        for (String absent : List.of(draft, deleted, hiddenFaq, noAnswer, hiddenManual)) {
            assertThat(found(absent)).as(absent).isFalse();
        }
    }

    // ---------------------------------------------------------------- changes

    @Test
    void editingOneSectionEmbedsThatPassageOnly() {
        String before = word();
        String after = word();
        long guide = guide("Mở tài khoản " + word(), "Tóm tắt " + word() + ".", true, false, true,
                section("Giấy tờ", "Thẻ cư trú và con dấu " + word() + "."),
                section("Thời gian", "Ngân hàng mở cửa đến 15 giờ " + before + "."));
        task(guide, "Làm con dấu " + word(), null);
        assertThat(index.syncNow().added()).isEqualTo(4);
        long document = mirrorId("GUIDE", guide);
        Map<Integer, Object[]> stored = chunkRows(document);
        embeddings.texts.clear();

        jdbc.update("UPDATE guide_sections SET content = ? WHERE guide_id = ? AND heading = 'Thời gian'",
                "Ngân hàng mở cửa đến 15 giờ, thứ Bảy nghỉ " + after + ".", guide);
        KnowledgeIndex.SyncReport report = index.syncNow();
        assertThat(report.error()).isNull();
        assertThat(report.changed()).isEqualTo(1);
        assertThat(report.added()).isZero();
        assertThat(report.removed()).isZero();
        assertThat(embeddings.texts).containsExactly("Ngân hàng mở cửa đến 15 giờ, thứ Bảy nghỉ " + after + ".");
        Map<Integer, Object[]> now = chunkRows(document);
        // Same rows (ids); the unchanged passages keep their vectors byte for byte
        for (int no : List.of(0, 1, 3)) {
            assertThat(now.get(no)[0]).isEqualTo(stored.get(no)[0]);
            assertThat((byte[]) now.get(no)[1]).isEqualTo((byte[]) stored.get(no)[1]);
        }
        assertThat(now.get(2)[0]).isEqualTo(stored.get(2)[0]);
        assertThat((byte[]) now.get(2)[1]).isNotEqualTo((byte[]) stored.get(2)[1]);
        assertThat(first(after).sourceId()).isEqualTo(guide);
        assertThat(found(before)).isFalse();

        // Nothing changed: nothing written, nothing embedded
        embeddings.texts.clear();
        KnowledgeIndex.SyncReport idle = index.syncNow();
        assertThat(idle.added() + idle.changed() + idle.removed()).isZero();
        assertThat(embeddings.texts).isEmpty();

        // The section in the middle goes: the checklist moves up a place and keeps its vector, the last row goes
        jdbc.update("DELETE FROM guide_sections WHERE guide_id = ? AND heading = 'Thời gian'", guide);
        KnowledgeIndex.SyncReport shorter = index.syncNow();
        assertThat(shorter.changed()).isEqualTo(1);
        assertThat(shorter.removed()).isEqualTo(1);
        assertThat(embeddings.texts).isEmpty();
        Map<Integer, Object[]> moved = chunkRows(document);
        assertThat(moved).hasSize(3);
        assertThat((byte[]) moved.get(2)[1]).isEqualTo((byte[]) stored.get(3)[1]);

        // A new title changes every passage (it is part of what is embedded)
        String title = "Mở tài khoản ngân hàng " + word();
        jdbc.update("UPDATE guide_items SET title = ? WHERE id = ?", title, guide);
        KnowledgeIndex.SyncReport renamed = index.syncNow();
        assertThat(renamed.changed()).isEqualTo(3);
        assertThat(embeddings.texts).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT title FROM kb_documents WHERE id = ?", String.class, document))
                .isEqualTo(title);
    }

    @Test
    void unpublishingOrDeletingRemovesThePassages() {
        String guideWord = word();
        long guide = guide("Đổ rác " + guideWord, null, true, false, false,
                section("Ngày đổ", "Rác cháy được đổ thứ Hai " + guideWord + "."),
                section("Túi rác", "Dùng túi của phường " + word() + "."));
        String faqWord = word();
        long faq = faq("Mua túi rác ở đâu " + faqWord + "?", "Ở cửa hàng tiện lợi " + faqWord + ".", true);
        index.syncNow();
        long guideDocument = mirrorId("GUIDE", guide);
        assertThat(found(guideWord)).isTrue();
        assertThat(found(faqWord)).isTrue();

        jdbc.update("UPDATE guide_items SET published = FALSE WHERE id = ?", guide);
        jdbc.update("UPDATE faq_entries SET published = FALSE WHERE id = ?", faq);
        KnowledgeIndex.SyncReport report = index.syncNow();
        assertThat(report.error()).isNull();
        assertThat(report.removed()).isEqualTo(2 + 1);
        assertThat(mirrorCount("GUIDE", guide)).isZero();
        assertThat(mirrorCount("FAQ", faq)).isZero();
        assertThat(chunkCount(guideDocument)).isZero();
        assertThat(found(guideWord)).isFalse();
        assertThat(found(faqWord)).isFalse();

        // Published again: back, embedded again; then deleted (soft): gone
        jdbc.update("UPDATE guide_items SET published = TRUE WHERE id = ?", guide);
        embeddings.texts.clear();
        assertThat(index.syncNow().added()).isEqualTo(2);
        assertThat(embeddings.texts).hasSize(2);
        assertThat(found(guideWord)).isTrue();
        jdbc.update("UPDATE guide_items SET deleted_at = NOW() WHERE id = ?", guide);
        assertThat(index.syncNow().removed()).isEqualTo(2);
        assertThat(found(guideWord)).isFalse();
    }

    @Test
    void aModeratorsDocumentIsReadNeverWrittenAndAHiddenOneLeavesTheIndex() {
        String first = word();
        long manual = manual("Hướng dẫn nội bộ " + word(), "# Chuyển nhà\nBáo địa chỉ mới " + first + " trong 14 ngày.",
                "ACTIVE");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT title, body, status, content_hash, created_by, updated_at FROM kb_documents WHERE id = ?", manual);
        assertThat(index.syncNow().added()).isEqualTo(1);
        assertThat(found(first)).isTrue();
        assertThat(jdbc.queryForMap(
                "SELECT title, body, status, content_hash, created_by, updated_at FROM kb_documents WHERE id = ?", manual))
                .isEqualTo(row);

        // Edited by the Moderator: the passage follows
        String second = word();
        jdbc.update("UPDATE kb_documents SET body = ? WHERE id = ?",
                "# Chuyển nhà\nBáo địa chỉ mới " + second + " trong 14 ngày.", manual);
        embeddings.texts.clear();
        assertThat(index.syncNow().changed()).isEqualTo(1);
        assertThat(embeddings.texts).hasSize(1);
        assertThat(found(second)).isTrue();
        assertThat(found(first)).isFalse();

        // Hidden: kept as it is, out of the index
        jdbc.update("UPDATE kb_documents SET status = 'HIDDEN' WHERE id = ?", manual);
        KnowledgeIndex.SyncReport hidden = index.syncNow();
        assertThat(hidden.removed()).isZero();
        assertThat(chunkCount(manual)).isEqualTo(1);
        assertThat(found(second)).isFalse();

        // Active again with an empty body: no passage
        jdbc.update("UPDATE kb_documents SET status = 'ACTIVE', body = '' WHERE id = ?", manual);
        assertThat(index.syncNow().removed()).isEqualTo(1);
        assertThat(chunkCount(manual)).isZero();
    }

    // ---------------------------------------------------------------- the embedding service failing

    @Test
    void whileEmbeddingIsBusyPassagesAreFoundByTheirWordsAndAreEmbeddedAtTheNextRun() {
        String busyWord = word();
        long guide = guide("Bảo hiểm y tế " + busyWord, null, true, false, false,
                section("Đăng ký", "Đăng ký bảo hiểm tại phường " + busyWord + "."));
        embeddings.documentsBusy = true;
        KnowledgeIndex.SyncReport busy = index.syncNow();
        assertThat(busy.error()).contains("Embedding (BUSY)");
        assertThat(busy.added()).isEqualTo(1);
        long document = mirrorId("GUIDE", guide);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_chunks WHERE document_id = ? AND embedding IS NULL",
                Integer.class, document)).isEqualTo(1);
        KnowledgeIndex.KnowledgeStatus status = index.status();
        assertThat(status.lastError()).contains("BUSY");
        assertThat(status.embeddedChunks()).isLessThan(status.chunks());
        RetrievalResult byWords = retriever.retrieve(busyWord, 5);
        assertThat(byWords.mode()).isEqualTo("HYBRID");
        assertThat(byWords.chunks().get(0).sourceId()).isEqualTo(guide);
        assertThat(byWords.chunks().get(0).vectorRank()).isNull();
        assertThat(byWords.confident()).isTrue();

        embeddings.documentsBusy = false;
        KnowledgeIndex.SyncReport next = index.syncNow();
        assertThat(next.error()).isNull();
        assertThat(next.added() + next.changed() + next.removed()).isZero();
        assertThat(embeddings.texts).containsExactly("Đăng ký bảo hiểm tại phường " + busyWord + ".");
        assertThat(jdbc.queryForObject("SELECT embedding_model FROM kb_chunks WHERE document_id = ?", String.class,
                document)).isEqualTo(MODEL);
        assertThat(index.status().lastError()).isNull();
        assertThat(index.status().embeddedChunks()).isEqualTo(index.status().chunks());

        // The question cannot be embedded: keyword search only
        embeddings.queriesBusy = true;
        RetrievalResult keyword = retriever.retrieve(busyWord, 5);
        assertThat(keyword.mode()).isEqualTo("KEYWORD");
        assertThat(keyword.chunks().get(0).sourceId()).isEqualTo(guide);
        assertThat(keyword.confident()).isTrue();
    }

    // ---------------------------------------------------------------- changed between two runs

    @Test
    void aSourceNoLongerShownSinceTheLastRunLeavesTheAnswersAtOnceAndTheNextRunIsAskedFor() {
        String shared = word();
        String guideWord = word();
        // The guide to be unpublished holds the shared word in its title too, so it comes first for it
        long guide = guide("Tiền lễ " + shared + " " + guideWord, null, true, false, false,
                section("Tiền lễ", "Tiền lễ " + shared + " không được trả lại " + guideWord + "."));
        String otherWord = word();
        long other = guide("Tiền cọc " + otherWord, null, true, false, false,
                section("Tiền cọc", "Tiền cọc " + shared + " được trả lại khi trả phòng " + otherWord + "."));
        String deletedWord = word();
        long deletedGuide = guide("Hợp đồng thuê " + deletedWord, null, true, false, false,
                section("Gia hạn", "Gia hạn hợp đồng " + deletedWord + " trước một tháng."));
        String faqWord = word();
        long faq = faq("Tiền lễ là gì " + faqWord + "?", "Tiền lễ " + faqWord + " là tiền cảm ơn chủ nhà.", true);
        String manualWord = word();
        long manual = manual("Ghi chú " + manualWord, "Nội dung " + manualWord + " cho người thuê nhà.", "ACTIVE");
        assertThat(index.syncNow().error()).isNull();
        assertThat(retriever.retrieve(shared, 1).chunks()).extracting(RetrievedChunk::sourceId).containsExactly(guide);
        for (String present : List.of(guideWord, otherWord, deletedWord, faqWord, manualWord)) {
            assertThat(found(present)).as(present).isTrue();
        }

        // Changed on the Cẩm nang and FAQ pages (nothing tells the index) and by a Moderator, without a run
        jdbc.update("UPDATE guide_items SET published = FALSE WHERE id = ?", guide);
        jdbc.update("UPDATE guide_items SET deleted_at = NOW() WHERE id = ?", deletedGuide);
        jdbc.update("DELETE FROM faq_entries WHERE id = ?", faq);
        jdbc.update("UPDATE kb_documents SET status = 'HIDDEN' WHERE id = ?", manual);
        KnowledgeSearchEngine stale = index.engine();
        assertThat(stale.passages()).anyMatch(p -> "GUIDE".equals(p.sourceType()) && p.sourceId() == guide);
        assertThat(index.busy()).isFalse();

        // Left out at once; the top 1 comes from what is left
        RetrievalResult left = retriever.retrieve(shared, 1);
        assertThat(left.chunks()).extracting(RetrievedChunk::sourceId).containsExactly(other);
        assertThat(left.confident()).isTrue();
        for (String gone : List.of(guideWord, deletedWord, faqWord, manualWord)) {
            RetrievalResult result = retriever.retrieve(gone, 5);
            assertThat(result.chunks()).as(gone)
                    .noneMatch(c -> (c.title() + " " + c.heading() + " " + c.content()).contains(gone));
            assertThat(result.confident()).as(gone).isFalse();
        }

        // The run the retrieval asked for (on the synchronisation thread) removes the mirrors
        await("the mirrors of the guides and the FAQ entry removed", () -> mirrorCount("GUIDE", guide) == 0
                && mirrorCount("GUIDE", deletedGuide) == 0 && mirrorCount("FAQ", faq) == 0 && !index.busy());
        assertThat(index.engine()).isNotSameAs(stale);
        assertThat(index.engine().passages()).noneMatch(p -> "GUIDE".equals(p.sourceType())
                && (p.sourceId() == guide || p.sourceId() == deletedGuide));
        assertThat(index.engine().passages()).noneMatch(p -> p.documentId() == manual);
        // The Moderator's hidden document is kept as it is
        assertThat(chunkCount(manual)).isEqualTo(1);
        assertThat(found(otherWord)).isTrue();
    }

    @Test
    void aReadOnlyServerBuildsTheIndexInMemoryReusesTheStoredVectorsAndWritesNothing() {
        String keptWord = word();
        long kept = guide("Đăng ký địa chỉ " + keptWord, null, true, false, false,
                section("Thời hạn", "Trong 14 ngày sau khi chuyển đến " + keptWord + "."),
                section("Nơi làm", "Tại quầy của phường " + word() + "."));
        String hiddenWord = word();
        long hiddenGuide = guide("Thuế cư trú " + hiddenWord, null, true, false, false,
                section("Khi nào", "Đóng thuế cư trú từ năm thứ hai " + hiddenWord + "."));
        assertThat(index.syncNow().error()).isNull();
        long keptDocument = mirrorId("GUIDE", kept);
        Map<Integer, Object[]> keptRows = chunkRows(keptDocument);
        // A Moderator hides one guide's mirror; then, before the writer's next run: a new guide, an edited section and
        // a new document
        jdbc.update("UPDATE kb_documents SET status = 'HIDDEN' WHERE source_type = 'GUIDE' AND source_id = ?",
                hiddenGuide);
        String newWord = word();
        long fresh = guide("Lương hưu " + newWord, null, true, false, false,
                section("Miễn đóng", "Sinh viên được miễn đóng " + newWord + "."));
        String editWord = word();
        jdbc.update("UPDATE guide_sections SET content = ? WHERE guide_id = ? AND heading = 'Nơi làm'",
                "Tại quầy số 3 của phường " + editWord + ".", kept);
        String manualWord = word();
        long manual = manual("Ghi chú " + manualWord, "Nội dung " + manualWord + " cho người mới.", "ACTIVE");
        List<Map<String, Object>> tables = checksums();

        KnowledgeIndexService readOnly = new KnowledgeIndexService(repository, embeddings, transactions,
                Clock.systemUTC(), false, false, null);
        try {
            assertThat(readOnly.mode()).isEqualTo(KnowledgeIndexService.MODE_READ_ONLY);
            assertThat(index.mode()).isEqualTo(KnowledgeIndexService.MODE_WRITE);
            embeddings.texts.clear();
            KnowledgeIndex.SyncReport report = readOnly.syncNow();
            assertThat(report.error()).isNull();
            assertThat(report.added() + report.changed() + report.removed()).isZero();
            assertThat(checksums()).isEqualTo(tables);
            // Embedded in memory: only what the writer has no vector for
            assertThat(embeddings.texts).containsExactlyInAnyOrder("Sinh viên được miễn đóng " + newWord + ".",
                    "Tại quầy số 3 của phường " + editWord + ".", "Nội dung " + manualWord + " cho người mới.");
            assertThat(report.embedded()).isEqualTo(report.chunks());

            // The writer's ids where the stored passage matches, and its vector byte for byte
            Map<Long, Passage> memory = byChunkId(readOnly.engine());
            Passage unchanged = memory.get((Long) keptRows.get(0)[0]);
            assertThat(unchanged).isNotNull();
            assertThat(unchanged.documentId()).isEqualTo(keptDocument);
            assertThat(unchanged.vector()).isEqualTo(KnowledgeRepository.toVector((byte[]) keptRows.get(0)[1]));
            Passage edited = holding(readOnly.engine(), editWord);
            assertThat(edited.documentId()).isEqualTo(keptDocument);
            assertThat(edited.chunkId()).isNegative();
            Passage added = holding(readOnly.engine(), newWord);
            assertThat(added.documentId()).isEqualTo(-(1_000_000_000L + fresh));
            assertThat(added.sourceId()).isEqualTo(fresh);
            assertThat(added.link()).isEqualTo("/guides/" + fresh);
            Passage document = holding(readOnly.engine(), manualWord);
            assertThat(document.documentId()).isEqualTo(manual);
            assertThat(document.sourceId()).isNull();
            assertThat(readOnly.engine().passages()).noneMatch(p -> p.content().contains(hiddenWord));
            KnowledgeSearchEngine.Outcome outcome = readOnly.engine().search(newWord, embeddings, 5,
                    retriever.settings(readOnly.engine()));
            assertThat(outcome.mode()).isEqualTo("HYBRID");
            assertThat(outcome.confident()).isTrue();
            assertThat(outcome.hits().get(0).passage().content()).contains(newWord);

            // The writer's next run stores the same passages; the read-only server then has its ids and its vectors
            assertThat(index.syncNow().error()).isNull();
            embeddings.texts.clear();
            tables = checksums();
            assertThat(readOnly.syncNow().error()).isNull();
            assertThat(embeddings.texts).isEmpty();
            assertThat(checksums()).isEqualTo(tables);
            assertThat(keys(readOnly.engine())).isEqualTo(keys(index.engine()));
            assertThat(readOnly.engine().vectorCount()).isEqualTo(index.engine().vectorCount());
            assertThat(readOnly.status().documents()).isEqualTo(index.status().documents());
            assertThat(readOnly.status().chunks()).isEqualTo(index.status().chunks());
            assertThat(holding(readOnly.engine(), newWord).documentId()).isEqualTo(mirrorId("GUIDE", fresh));
        } finally {
            readOnly.stop();
        }
    }

    // ---------------------------------------------------------------- status

    @Test
    void theStatusSaysWhatIsIndexed() {
        guide("Đi tàu " + word(), "Tóm tắt " + word() + ".", true, false, false,
                section("Thẻ IC", "Nạp tiền vào thẻ Suica " + word() + "."));
        Instant before = Instant.now().minusSeconds(1);
        KnowledgeIndex.SyncReport report = index.syncNow();
        KnowledgeIndex.KnowledgeStatus status = index.status();
        assertThat(status.lastError()).isNull();
        assertThat(status.embeddingModel()).isEqualTo(MODEL);
        assertThat(status.aiEmbeddings()).isTrue();
        assertThat(status.lastSyncAt()).isBetween(before, Instant.now().plus(Duration.ofSeconds(1)));
        assertThat(status.documents()).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM kb_documents WHERE status = 'ACTIVE'", Integer.class));
        Integer activeChunks = jdbc.queryForObject("""
                SELECT COUNT(*) FROM kb_chunks c JOIN kb_documents d ON d.id = c.document_id WHERE d.status = 'ACTIVE'
                """, Integer.class);
        // Passages with the same text count once
        assertThat(status.chunks()).isPositive().isLessThanOrEqualTo(activeChunks);
        assertThat(status.chunks()).isEqualTo(index.engine().size());
        assertThat(status.embeddedChunks()).isEqualTo(index.engine().vectorCount()).isEqualTo(status.chunks());
        assertThat(report.documents()).isEqualTo(status.documents());
        assertThat(report.chunks()).isEqualTo(status.chunks());
        assertThat(report.embedded()).isEqualTo(status.embeddedChunks());
        assertThat(index.engine().vectorModel()).isEqualTo(MODEL);
        assertThat(index.mode()).isEqualTo(KnowledgeIndexService.MODE_WRITE);
    }

    // ---------------------------------------------------------------- helpers

    /** A made-up word no source holds: "kb" + 10 letters. */
    private String word() {
        StringBuilder word = new StringBuilder("kb");
        for (int i = 0; i < 10; i++) {
            word.append((char) ('a' + random.nextInt(26)));
        }
        return word.toString();
    }

    private record Section(String heading, String content) {
    }

    private static Section section(String heading, String content) {
        return new Section(heading, content);
    }

    private long guide(String title, String summary, boolean published, boolean deleted, boolean checklist,
                       Section... sections) {
        long id = insert("""
                INSERT INTO guide_items(stage_code, title, summary, published, topic_id, source_url,
                                        preparation_enabled, deleted_at, created_by)
                VALUES ('ARR', ?, ?, ?, (SELECT id FROM catalog_items WHERE scope = 'GUIDE_TOPIC' AND code = 'PROCEDURES'),
                        'https://www.moj.go.jp/isa/', ?, ?, ?)""",
                title, summary, published, checklist, deleted ? java.sql.Timestamp.from(Instant.now()) : null, author);
        guides.add(id);
        int order = 1;
        for (Section section : sections) {
            jdbc.update("INSERT INTO guide_sections(guide_id, sort_order, heading, content) VALUES (?, ?, ?, ?)", id,
                    order++, section.heading(), section.content());
        }
        return id;
    }

    private void task(long guide, String title, String notes) {
        jdbc.update("INSERT INTO guide_preparation_tasks(guide_id, title, notes, sort_order) VALUES (?, ?, ?, 1)",
                guide, title, notes);
    }

    private long faq(String question, String answer, boolean published) {
        long id = insert("""
                INSERT INTO faq_entries(question, answer, topic_id, published, created_by, updated_by)
                VALUES (?, ?, (SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code = 'LIVING'), ?, ?, ?)""",
                question, answer, published, author, author);
        faqs.add(id);
        return id;
    }

    private void faqAnswer(long faq, String content) {
        // Made-up source ids (no foreign key on them since V38): only the text is read. A USED faq_sources row
        long source = 9_000_000_000L + random.nextInt(1_000_000_000);
        Long author = jdbc.queryForObject("SELECT created_by FROM faq_entries WHERE id = ?", Long.class, faq);
        jdbc.update("""
                INSERT INTO faq_sources (question_id, answer_id, status, faq_id, content, processed_by)
                VALUES (?, ?, 'USED', ?, ?, ?)""", source, source + 1, faq, content, author);
    }

    private long manual(String title, String body, String status) {
        long id = insert("""
                INSERT INTO kb_documents(source_type, source_id, title, body, status, content_hash, created_by,
                                         updated_by)
                VALUES ('MANUAL', NULL, ?, ?, ?, ?, ?, ?)""", title, body, status,
                KnowledgeText.sha256(title + "\n" + body), author, author);
        manuals.add(id);
        return id;
    }

    private String hiddenDocumentRow(long id) {
        return jdbc.queryForMap("SELECT * FROM kb_documents WHERE id = ?", id).toString();
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    private int mirrorCount(String type, long sourceId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents WHERE source_type = ? AND source_id = ?",
                Integer.class, type, sourceId);
    }

    private long mirrorId(String type, long sourceId) {
        return jdbc.queryForObject("SELECT id FROM kb_documents WHERE source_type = ? AND source_id = ?", Long.class,
                type, sourceId);
    }

    private int chunkCount(long documentId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM kb_chunks WHERE document_id = ?", Integer.class, documentId);
    }

    /** chunk_no → {id, embedding}. */
    private Map<Integer, Object[]> chunkRows(long documentId) {
        Map<Integer, Object[]> rows = new java.util.TreeMap<>();
        jdbc.query("SELECT chunk_no, id, embedding FROM kb_chunks WHERE document_id = ?", rs -> {
            rows.put(rs.getInt(1), new Object[]{rs.getLong(2), rs.getBytes(3)});
        }, documentId);
        return rows;
    }

    /** The best passage for the question; fails when the search finds nothing for it. */
    private RetrievedChunk first(String query) {
        RetrievalResult result = retriever.retrieve(query, 5);
        assertThat(result.chunks()).as(query).isNotEmpty();
        assertThat(result.confident()).as(query).isTrue();
        assertThat(result.chunks().get(0).content() + " " + result.chunks().get(0).title() + " "
                + result.chunks().get(0).heading()).as(query).containsIgnoringCase(lastWord(query));
        return result.chunks().get(0);
    }

    /** CHECKSUM TABLE of kb_documents and kb_chunks: changes with any row written. */
    private List<Map<String, Object>> checksums() {
        return jdbc.queryForList("CHECKSUM TABLE kb_documents, kb_chunks");
    }

    private static Map<Long, Passage> byChunkId(KnowledgeSearchEngine engine) {
        Map<Long, Passage> out = new java.util.HashMap<>();
        engine.passages().forEach(p -> out.put(p.chunkId(), p));
        return out;
    }

    /** The one passage of the index holding the made-up word. */
    private static Passage holding(KnowledgeSearchEngine engine, String word) {
        List<Passage> passages = engine.passages().stream().filter(p -> p.content().contains(word)).toList();
        assertThat(passages).as(word).hasSize(1);
        return passages.get(0);
    }

    /** Every passage of the index as "chunk id|document id|source|heading|content". */
    private static java.util.Set<String> keys(KnowledgeSearchEngine engine) {
        return engine.passages().stream().map(p -> p.chunkId() + "|" + p.documentId() + "|" + p.sourceType() + ":"
                + p.sourceId() + "|" + p.title() + "|" + p.heading() + "|" + p.content())
                .collect(java.util.stream.Collectors.toSet());
    }

    private static void await(String what, java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(deadline);
            java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(50).toNanos());
        }
    }

    /** True when a passage of the result holds the made-up word (vector hits of other passages do not count). */
    private boolean found(String word) {
        return retriever.retrieve(word, 5).chunks().stream()
                .anyMatch(c -> (c.title() + " " + c.heading() + " " + c.content()).contains(word));
    }

    private static String lastWord(String query) {
        String[] words = query.split(" ");
        return words[words.length - 1];
    }
}
