package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The run of {@link KnowledgeIndexService} without a database (the repository is a mock; the flow against MySQL is
 * {@code KnowledgeIndexFlowTest}): a failed run keeps the index, runs go to the "kb-sync" thread and the scheduled call
 * only hands them over, one run at a time, offline vectors never stored, stored vectors of the model reused; the
 * read-only mode builds the same passages in memory and writes nothing; the first run can be searched by words while its
 * passages are being embedded, and the vectors a read-only server made survive a restart in {@link VectorFile}.
 */
class KnowledgeIndexServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T01:00:00Z");
    private static final String LOST = "Nếu làm mất thẻ cư trú, hãy báo cảnh sát và xin cấp lại trong 14 ngày.";

    private final KnowledgeRepository repository = mock(KnowledgeRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static KnowledgeRepository.IndexRow row(long chunkId, String content, byte[] embedding, String model) {
        return new KnowledgeRepository.IndexRow(chunkId, chunkId, 0, "GUIDE", chunkId + 100, "Tiêu đề " + chunkId,
                "Mục", content, KnowledgeText.sha256(content), "/guides/" + (chunkId + 100), null, embedding, model);
    }

    private static final List<KnowledgeRepository.IndexRow> TWO = List.of(
            row(1, "Nếu làm mất thẻ cư trú, hãy báo cảnh sát.", null, null),
            row(2, "Rác cháy được đổ vào ngày quy định.", null, null));

    private KnowledgeIndexService writer(EmbeddingClient client, boolean syncOnStart) {
        return new KnowledgeIndexService(repository, client, transactions, clock, syncOnStart, true, null);
    }

    private KnowledgeIndexService readOnly(EmbeddingClient client) {
        return readOnly(client, null);
    }

    private KnowledgeIndexService readOnly(EmbeddingClient client, Path vectorFile) {
        return new KnowledgeIndexService(repository, client, transactions, clock, false, false,
                vectorFile == null ? null : vectorFile.toString());
    }

    // ---------------------------------------------------------------- runs

    @Test
    void aFailedRunKeepsTheIndexItHadAndSaysWhy() {
        when(repository.activeChunks()).thenReturn(TWO);
        when(repository.activeDocumentCount()).thenReturn(2);
        KnowledgeIndexService service = writer(new DevEmbeddingClient(16), false);
        assertThat(service.mode()).isEqualTo(KnowledgeIndexService.MODE_WRITE);
        KnowledgeIndex.SyncReport good = service.syncNow();
        assertThat(good.error()).isNull();
        assertThat(good.chunks()).isEqualTo(2);
        assertThat(good.embedded()).isEqualTo(2);
        KnowledgeSearchEngine before = service.engine();
        assertThat(before.size()).isEqualTo(2);

        when(repository.publishedGuides()).thenThrow(new DataAccessResourceFailureException("Communications link failure"));
        KnowledgeIndex.SyncReport failed = service.syncNow();
        assertThat(failed.error()).startsWith("Synchronisation failed: ").contains("Communications link failure");
        assertThat(failed.chunks()).isEqualTo(2);
        assertThat(failed.added() + failed.changed() + failed.removed()).isZero();
        assertThat(service.engine()).isSameAs(before);
        KnowledgeIndex.KnowledgeStatus status = service.status();
        assertThat(status.lastError()).isEqualTo(failed.error());
        assertThat(status.lastSyncAt()).isEqualTo(NOW);
        assertThat(status.documents()).isEqualTo(2);
        assertThat(status.chunks()).isEqualTo(2);
        assertThat(status.embeddingModel()).isEqualTo("dev-hash@16");
        assertThat(status.aiEmbeddings()).isFalse();
        assertThatCode(service::scheduledSync).doesNotThrowAnyException();
        service.stop();
    }

    @Test
    void theRunAtStartGoesToTheSyncThreadAndItsFailureThrowsNothing() {
        AtomicReference<String> thread = new AtomicReference<>();
        when(repository.publishedGuides()).thenAnswer(i -> {
            thread.set(Thread.currentThread().getName());
            throw new DataAccessResourceFailureException("database not reachable");
        });
        KnowledgeIndexService service = writer(new DevEmbeddingClient(16), true);
        assertThat(service.status().lastSyncAt()).isNull();
        assertThatCode(service::syncAtStart).doesNotThrowAnyException();
        verify(repository, timeout(5_000)).publishedGuides();
        assertThat(thread.get()).isEqualTo("kb-sync");
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (service.status().lastError() == null && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(service.status().lastError()).contains("database not reachable");
        assertThat(service.engine().size()).isZero();
        // Nothing was read: a search that finds nothing must not say "not in the knowledge base"
        assertThat(service.starting()).isTrue();
        service.stop();
    }

    @Test
    void noRunAtStartWhenItIsTurnedOff() {
        KnowledgeIndexService service = writer(new DevEmbeddingClient(16), false);
        service.syncAtStart();
        verify(repository, after(300).never()).publishedGuides();
        assertThat(service.status().lastSyncAt()).isNull();
        assertThat(service.queued()).isFalse();
    }

    @Test
    void oneRunAtATimeASecondCallerRunsAfterTheFirst() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger mostAtOnce = new AtomicInteger();
        when(repository.publishedGuides()).thenAnswer(i -> {
            mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                if (runs.incrementAndGet() == 1) {
                    inside.countDown();
                    release.await(5, TimeUnit.SECONDS);
                }
            } finally {
                running.decrementAndGet();
            }
            return List.of();
        });
        KnowledgeIndexService service = writer(new DevEmbeddingClient(16), false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<KnowledgeIndex.SyncReport> first = pool.submit(service::syncNow);
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
            Future<KnowledgeIndex.SyncReport> second = pool.submit(service::syncNow);
            Thread.sleep(200);
            assertThat(second.isDone()).isFalse();
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).error()).isNull();
            assertThat(second.get(5, TimeUnit.SECONDS).error()).isNull();
        } finally {
            pool.shutdownNow();
        }
        assertThat(runs).hasValue(2);
        assertThat(mostAtOnce).hasValue(1);
    }

    /** Spring's scheduler has one thread for the whole application: the scheduled call never waits for a run. */
    @Test
    void theScheduledCallHandsTheRunOverAndSkipsWhileOneIsWaitingOrRunning() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> threads = new CopyOnWriteArrayList<>();
        when(repository.publishedGuides()).thenAnswer(i -> {
            threads.add(Thread.currentThread().getName());
            if (threads.size() == 1) {
                inside.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            return List.of();
        });
        KnowledgeIndexService service = writer(new DevEmbeddingClient(16), false);
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(1), service::scheduledSync);
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
            // A run holds the lock: the scheduled call returns at once and queues nothing
            assertTimeoutPreemptively(Duration.ofSeconds(1), service::scheduledSync);
            assertThat(service.queued()).isFalse();
            // A request (a passage left out of an answer) queues one run behind it, once
            assertThat(service.requestSync()).isTrue();
            assertThat(service.requestSync()).isFalse();
            assertThat(service.queued()).isTrue();
            // One waiting: the scheduled call skips too
            assertTimeoutPreemptively(Duration.ofSeconds(1), service::scheduledSync);
            release.countDown();
            verify(repository, timeout(5_000).times(2)).publishedGuides();
            verify(repository, after(300).times(2)).publishedGuides();
            assertThat(threads).containsExactly("kb-sync", "kb-sync");
            assertThat(service.queued()).isFalse();

            // syncNow (a Moderator's change) runs on the caller's thread and waits for its result
            assertThat(service.syncNow().error()).isNull();
            assertThat(threads).hasSize(3).last().isEqualTo(Thread.currentThread().getName());
        } finally {
            release.countDown();
            service.stop();
        }
        // After the shutdown nothing is queued any more
        assertThat(service.requestSync()).isFalse();
    }

    // ---------------------------------------------------------------- vectors (write mode)

    @Test
    void offlineVectorsAreMadeOnceInMemoryAndNeverStored() {
        when(repository.activeChunks()).thenReturn(TWO);
        Counting offline = new Counting("dev-hash@16", false);
        KnowledgeIndexService service = writer(offline, false);
        assertThat(service.syncNow().embedded()).isEqualTo(2);
        assertThat(offline.texts).hasSize(2);
        // The same passages again: from memory
        assertThat(service.syncNow().embedded()).isEqualTo(2);
        assertThat(offline.texts).hasSize(2);
        verify(repository, never()).saveEmbedding(anyLong(), anyString(), any(), anyString());
        assertThat(service.engine().vectorCount()).isEqualTo(2);
    }

    @Test
    void storedVectorsOfTheModelAreUsedTheOthersEmbeddedAndStored() {
        float[] stored = {1, 0, 0, 0};
        List<KnowledgeRepository.IndexRow> rows = List.of(
                row(1, "Thẻ cư trú cấp lại trong 14 ngày.", KnowledgeRepository.toBytes(stored), "m@4"),
                row(2, "Rác không cháy được đổ thứ Năm.", KnowledgeRepository.toBytes(stored), "old@4"),
                row(3, "Mở tài khoản ngân hàng cần thẻ cư trú.", null, null),
                // Same content as passage 3 (another guide): indexed and embedded once
                row(4, "Mở tài khoản ngân hàng cần thẻ cư trú.", null, null));
        when(repository.activeChunks()).thenReturn(rows);
        when(repository.saveEmbedding(anyLong(), anyString(), any(), eq("m@4"))).thenReturn(true);
        Counting gemini = new Counting("m@4", true);
        KnowledgeIndexService service = writer(gemini, false);
        KnowledgeIndex.SyncReport report = service.syncNow();
        assertThat(report.error()).isNull();
        assertThat(gemini.texts).containsExactly("Rác không cháy được đổ thứ Năm.",
                "Mở tài khoản ngân hàng cần thẻ cư trú.");
        verify(repository).saveEmbedding(eq(2L), eq(rows.get(1).contentHash()), any(), eq("m@4"));
        verify(repository).saveEmbedding(eq(3L), eq(rows.get(2).contentHash()), any(), eq("m@4"));
        verify(repository, never()).saveEmbedding(eq(1L), anyString(), any(), anyString());
        verify(repository, never()).saveEmbedding(eq(4L), anyString(), any(), anyString());
        assertThat(report.chunks()).isEqualTo(3);
        assertThat(report.embedded()).isEqualTo(3);
        assertThat(service.status().aiEmbeddings()).isTrue();
    }

    @Test
    void anEmbeddingFailureLeavesThePassagesKeywordSearchable() {
        when(repository.activeChunks()).thenReturn(TWO);
        Counting gemini = new Counting("m@4", true);
        gemini.busy = true;
        KnowledgeIndexService service = writer(gemini, false);
        KnowledgeIndex.SyncReport report = service.syncNow();
        assertThat(report.error()).contains("Embedding (BUSY)");
        assertThat(report.chunks()).isEqualTo(2);
        assertThat(report.embedded()).isZero();
        assertThat(service.status().lastError()).isEqualTo(report.error());
        assertThat(service.engine().search("mất thẻ cư trú", (float[]) null, 5,
                KnowledgeSearchEngine.Settings.defaultsFor("m@4")).hits().get(0).passage().chunkId()).isEqualTo(1);
        verify(repository, never()).saveEmbedding(anyLong(), anyString(), any(), anyString());
    }

    // ---------------------------------------------------------------- read-only mode

    @Test
    void readOnlyBuildsThePassagesFromTheSourcesWithTheWritersIdsAndWritesNothing() {
        Chunker.Guide guide = new Chunker.Guide(7, "Thẻ cư trú", "Tóm tắt về thẻ cư trú.", "Mới đến", "Thủ tục", null,
                List.of(new Chunker.Section("Khi bị mất", LOST),
                        new Chunker.Section("Gia hạn", "Nộp đơn gia hạn trước khi hết hạn 3 tháng.")), List.of());
        Chunker.Document guideDocument = Chunker.guide(guide);
        assertThat(guideDocument.chunks()).hasSize(3);
        when(repository.publishedGuides()).thenReturn(List.of(guide));
        when(repository.publishedFaqs()).thenReturn(List.of(
                new Chunker.Faq(9, "Gọi số nào khi có cháy?", "Gọi 119 cho cứu hỏa.", List.of()),
                new Chunker.Faq(10, "Đổ rác ngày nào?", "Theo lịch của phường.", List.of())));
        when(repository.activeManuals()).thenReturn(List.of(
                new Chunker.Manual(40, "Ghi chú nội bộ", null, "Báo địa chỉ mới cho phường trong 14 ngày."),
                new Chunker.Manual(41, "Trống", null, "   ")));
        // The writer's rows: the guide (passage 0 as it is, passage 1 changed since, passage 2 new), FAQ 10's mirror
        // hidden by a Moderator, FAQ 9 not mirrored yet, both documents
        when(repository.documents()).thenReturn(List.of(
                new KnowledgeRepository.DocumentRow(3, "GUIDE", 7, "ACTIVE", "old", "Thẻ cư trú", "/guides/7", null),
                new KnowledgeRepository.DocumentRow(5, "FAQ", 10, "HIDDEN", "h", "Đổ rác ngày nào?",
                        "/qa?tab=faq&id=10", null),
                new KnowledgeRepository.DocumentRow(40, "MANUAL", 40, "ACTIVE", "m", "Ghi chú nội bộ (bản gốc)", null,
                        "https://www.city.example.jp/"),
                new KnowledgeRepository.DocumentRow(41, "MANUAL", 41, "ACTIVE", "e", "Trống", null, null)));
        when(repository.chunksByDocument()).thenReturn(Map.of(
                3L, List.of(new KnowledgeRepository.ChunkRow(30, 3, 0, guideDocument.chunks().get(0).contentHash(),
                                "x@4"),
                        new KnowledgeRepository.ChunkRow(31, 3, 1, "changed since", null)),
                40L, List.of(new KnowledgeRepository.ChunkRow(400, 40, 0, "an older text", null))));

        KnowledgeIndexService service = readOnly(new DevEmbeddingClient(16));
        assertThat(service.mode()).isEqualTo(KnowledgeIndexService.MODE_READ_ONLY);
        KnowledgeIndex.SyncReport report = service.syncNow();
        assertThat(report.error()).isNull();
        assertThat(report.added() + report.changed() + report.removed()).isZero();
        // The guide, FAQ 9 and both documents (FAQ 10 hidden; document 41 has no text, so no passage)
        assertThat(report.documents()).isEqualTo(4);
        assertThat(report.chunks()).isEqualTo(5);
        assertThat(report.embedded()).isEqualTo(5);
        assertThat(service.status().documents()).isEqualTo(4);

        Map<Long, Passage> byId = service.engine().passages().stream()
                .collect(Collectors.toMap(Passage::chunkId, Function.identity()));
        long faqDocument = -(2_000_000_000L + 9);
        assertThat(byId).containsOnlyKeys(30L, -(3 * 10_000L + 1 + 1), -(3 * 10_000L + 2 + 1),
                -(-faqDocument * 10_000L + 1), -(40 * 10_000L + 1));
        assertThat(byId.get(30L).documentId()).isEqualTo(3);
        assertThat(byId.get(30L).heading()).isEqualTo("Giới thiệu");
        assertThat(byId.get(-30_002L).content()).isEqualTo(LOST);
        assertThat(byId.get(-30_002L).documentId()).isEqualTo(3);
        assertThat(byId.get(-30_002L).sourceId()).isEqualTo(7);
        assertThat(byId.get(-30_002L).link()).isEqualTo("/guides/7");
        Passage faq = byId.get(-(-faqDocument * 10_000L + 1));
        assertThat(faq.documentId()).isEqualTo(faqDocument);
        assertThat(faq.sourceType()).isEqualTo("FAQ");
        assertThat(faq.sourceId()).isEqualTo(9);
        // A document: its kb_documents id, no source id, title and source as the row holds them (as in write mode)
        Passage manual = byId.get(-400_001L);
        assertThat(manual.documentId()).isEqualTo(40);
        assertThat(manual.sourceId()).isNull();
        assertThat(manual.title()).isEqualTo("Ghi chú nội bộ (bản gốc)");
        assertThat(manual.sourceUrl()).isEqualTo("https://www.city.example.jp/");
        assertThat(service.engine().vectorCount()).isEqualTo(5);
        assertThat(service.engine().search("mất thẻ cư trú", (float[]) null, 5,
                KnowledgeSearchEngine.Settings.defaultsFor("dev-hash@16")).hits().get(0).passage().chunkId())
                .isEqualTo(-30_002L);

        verifyNothingWritten();
        // The offline model's vectors are never stored, so none is read either
        verify(repository, never()).vectorsOfModel(anyString());
        verify(repository, never()).activeChunks();
        verifyNoInteractions(transactions);
        service.stop();
    }

    @Test
    void readOnlyReusesTheWritersVectorsAndEmbedsTheRestInMemoryOnly() {
        Chunker.Guide guide = new Chunker.Guide(7, "Thẻ cư trú", null, null, null, null,
                List.of(new Chunker.Section("Khi bị mất", LOST),
                        new Chunker.Section("Gia hạn", "Nộp đơn gia hạn trước khi hết hạn 3 tháng.")), List.of());
        Chunker.Document document = Chunker.guide(guide);
        when(repository.publishedGuides()).thenReturn(List.of(guide));
        float[] stored = {0, 1, 0, 0};
        when(repository.vectorsOfModel("m@4")).thenReturn(Map.of(
                document.chunks().get(0).contentHash(), KnowledgeRepository.toBytes(stored),
                "a passage of another text", KnowledgeRepository.toBytes(new float[]{1, 0, 0, 0})));
        Counting gemini = new Counting("m@4", true);
        KnowledgeIndexService service = readOnly(gemini);

        KnowledgeIndex.SyncReport report = service.syncNow();
        assertThat(report.error()).isNull();
        assertThat(report.embedded()).isEqualTo(2);
        assertThat(gemini.texts).containsExactly("Nộp đơn gia hạn trước khi hết hạn 3 tháng.");
        Passage first = service.engine().passages().stream().filter(p -> p.content().equals(LOST)).findFirst()
                .orElseThrow();
        assertThat(first.vector()).isEqualTo(stored);
        assertThat(service.engine().vectorModel()).isEqualTo("m@4");

        // Again: every vector is in memory, the stored ones are not read again, nothing is embedded
        gemini.texts.clear();
        assertThat(service.syncNow().embedded()).isEqualTo(2);
        assertThat(gemini.texts).isEmpty();
        verify(repository, times(1)).vectorsOfModel("m@4");

        // A new section while Gemini is busy: found by its words, embedded at a later run
        Chunker.Guide longer = new Chunker.Guide(7, "Thẻ cư trú", null, null, null, null,
                List.of(new Chunker.Section("Khi bị mất", LOST),
                        new Chunker.Section("Gia hạn", "Nộp đơn gia hạn trước khi hết hạn 3 tháng."),
                        new Chunker.Section("Lệ phí", "Lệ phí cấp lại là 4.000 yên.")), List.of());
        when(repository.publishedGuides()).thenReturn(List.of(longer));
        gemini.busy = true;
        KnowledgeIndex.SyncReport busy = service.syncNow();
        assertThat(busy.error()).contains("Embedding (BUSY)");
        assertThat(busy.chunks()).isEqualTo(3);
        assertThat(busy.embedded()).isEqualTo(2);
        assertThat(service.engine().search("lệ phí cấp lại", (float[]) null, 5,
                KnowledgeSearchEngine.Settings.defaultsFor("m@4")).hits().get(0).passage().content())
                .contains("4.000 yên");
        gemini.busy = false;
        assertThat(service.syncNow().embedded()).isEqualTo(3);
        assertThat(gemini.texts).containsExactly("Lệ phí cấp lại là 4.000 yên.");

        verifyNothingWritten();
        verifyNoInteractions(transactions);
        service.stop();
    }

    // ---------------------------------------------------------------- the first run since the start

    private static final KnowledgeSearchEngine.Settings M4 = KnowledgeSearchEngine.Settings.defaultsFor("m@4");
    private static final String RENEW = "Nộp đơn gia hạn trước khi hết hạn 3 tháng.";

    private static Chunker.Guide cardGuide(String... sections) {
        return new Chunker.Guide(7, "Thẻ cư trú", null, null, null, null,
                java.util.Arrays.stream(sections).map(s -> new Chunker.Section("Mục", s)).toList(), List.of());
    }

    /**
     * 23/12/2026: 169 passages took two minutes to embed and nothing was found meanwhile ("Mất thẻ cư trú thì làm
     * gì?" → chưa tìm thấy). The passages are searched by their words as soon as they are read.
     */
    @Test
    void theFirstRunIsSearchedByWordsWhileItsPassagesAreEmbedded() throws Exception {
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, RENEW)));
        when(repository.activeChunks()).thenReturn(TWO);
        when(repository.saveEmbedding(anyLong(), anyString(), any(), eq("m@4"))).thenReturn(true);
        for (boolean write : new boolean[]{false, true}) {
            Counting gemini = new Counting("m@4", true);
            gemini.entered = new CountDownLatch(1);
            gemini.release = new CountDownLatch(1);
            KnowledgeIndexService service = write ? writer(gemini, false) : readOnly(gemini);
            assertThat(service.starting()).isTrue();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<KnowledgeIndex.SyncReport> run = pool.submit(service::syncNow);
                assertThat(gemini.entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(service.starting()).isFalse();
                assertThat(service.status().chunks()).isEqualTo(2);
                assertThat(service.status().embeddedChunks()).isZero();
                assertThat(service.status().lastSyncAt()).isNull();
                KnowledgeSearchEngine opened = service.engine();
                KnowledgeSearchEngine.Outcome found = opened.search("Mất thẻ cư trú thì làm gì?", gemini, 5, M4);
                assertThat(found.mode()).isEqualTo("KEYWORD");
                assertThat(found.confident()).isTrue();
                assertThat(found.hits().get(0).passage().content()).contains("báo cảnh sát");

                gemini.release.countDown();
                assertThat(run.get(5, TimeUnit.SECONDS).embedded()).isEqualTo(2);
                assertThat(service.engine()).isNotSameAs(opened);
                assertThat(service.engine().vectorCount()).isEqualTo(2);
                assertThat(service.status().lastSyncAt()).isEqualTo(NOW);
            } finally {
                gemini.release.countDown();
                pool.shutdownNow();
                service.stop();
            }
        }
    }

    @Test
    void anIndexInUseIsKeptWholeWhileALaterRunEmbeds() throws Exception {
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST)));
        Counting gemini = new Counting("m@4", true);
        KnowledgeIndexService service = readOnly(gemini);
        service.syncNow();
        KnowledgeSearchEngine before = service.engine();
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, RENEW)));
        gemini.entered = new CountDownLatch(1);
        gemini.release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<KnowledgeIndex.SyncReport> run = pool.submit(service::syncNow);
            assertThat(gemini.entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.engine()).isSameAs(before);
            gemini.release.countDown();
            assertThat(run.get(5, TimeUnit.SECONDS).embedded()).isEqualTo(2);
        } finally {
            gemini.release.countDown();
            pool.shutdownNow();
            service.stop();
        }
    }

    @Test
    void aKnowledgeBaseWithoutPassagesIsEmptyNotStarting() {
        KnowledgeIndexService service = readOnly(new Counting("m@4", true));
        assertThat(service.starting()).isTrue();
        assertThat(service.syncNow().error()).isNull();
        assertThat(service.engine().size()).isZero();
        assertThat(service.starting()).isFalse();
        service.stop();
    }

    // ---------------------------------------------------------------- the file of vectors

    @Test
    void aRestartReadsTheVectorsItMadeAndEmbedsOnlyWhatChanged(@TempDir Path folder) {
        Path file = folder.resolve("made").resolve("vectors.bin");
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, RENEW)));
        Counting first = new Counting("m@4", true);
        KnowledgeIndexService before = readOnly(first, file);
        before.syncNow();
        assertThat(first.texts).hasSize(2);
        assertThat(file).isRegularFile();
        assertThat(folder.resolve("made")).isDirectoryNotContaining("glob:**.tmp");
        before.stop();

        // The same content: nothing asked of Google, the same vectors, not even the writer's are read
        Counting second = new Counting("m@4", true);
        KnowledgeIndexService restarted = readOnly(second, file);
        assertThat(restarted.syncNow().embedded()).isEqualTo(2);
        assertThat(second.texts).isEmpty();
        assertThat(vectorsOf(restarted)).usingRecursiveComparison().isEqualTo(vectorsOf(before));
        verify(repository, times(1)).vectorsOfModel("m@4");
        restarted.stop();

        // One text changed: only that one; the file then holds what is in use, not the old text's
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, "Lệ phí cấp lại là 4.000 yên.")));
        Counting third = new Counting("m@4", true);
        KnowledgeIndexService changed = readOnly(third, file);
        changed.syncNow();
        assertThat(third.texts).containsExactly("Lệ phí cấp lại là 4.000 yên.");
        assertThat(VectorFile.at(file.toString()).read("m@4", 4)).hasSize(2);
        changed.stop();
        verifyNothingWritten();
    }

    @Test
    void theBatchesMadeBeforeTheQuotaRanOutAreKept(@TempDir Path folder) {
        Path file = folder.resolve("vectors.bin");
        when(repository.activeManuals()).thenReturn(IntStream.range(0, 120).mapToObj(i ->
                new Chunker.Manual(1_000 + i, "Tài liệu " + i, null, "Nội dung riêng số " + i + ".")).toList());
        Counting gemini = new Counting("m@4", true);
        gemini.quota = 100;
        KnowledgeIndexService service = readOnly(gemini, file);
        KnowledgeIndex.SyncReport cut = service.syncNow();
        assertThat(cut.error()).contains("Embedding (BUSY)");
        assertThat(cut.embedded()).isEqualTo(100);
        service.stop();

        Counting tomorrow = new Counting("m@4", true);
        KnowledgeIndexService restarted = readOnly(tomorrow, file);
        assertThat(restarted.syncNow().embedded()).isEqualTo(120);
        assertThat(tomorrow.texts).hasSize(20);
        restarted.stop();
    }

    @Test
    void aFileThatCannotBeUsedIsMadeAgainAndNeverFailsARun(@TempDir Path folder) throws Exception {
        Path file = folder.resolve("vectors.bin");
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, RENEW)));
        KnowledgeIndexService made = readOnly(new Counting("m@4", true), file);
        made.syncNow();
        made.stop();
        byte[] good = Files.readAllBytes(file);

        // Cut short, something else, empty: embedded again and the file whole again
        for (byte[] bad : List.of(java.util.Arrays.copyOf(good, good.length - 3), "not vectors".getBytes(), new byte[0])) {
            Files.write(file, bad);
            Counting gemini = new Counting("m@4", true);
            KnowledgeIndexService service = readOnly(gemini, file);
            KnowledgeIndex.SyncReport report = service.syncNow();
            assertThat(report.error()).isNull();
            assertThat(report.embedded()).isEqualTo(2);
            assertThat(gemini.texts).hasSize(2);
            assertThat(VectorFile.at(file.toString()).read("m@4", 4)).hasSize(2);
            service.stop();
        }

        // Vectors of another model are not mixed in
        Counting other = new Counting("other@4", true);
        KnowledgeIndexService service = readOnly(other, file);
        service.syncNow();
        assertThat(other.texts).hasSize(2);
        service.stop();
        assertThat(VectorFile.at(file.toString()).read("m@4", 4)).isEmpty();

        // A place that cannot be written (a folder of that name): in memory as before
        KnowledgeIndexService nowhere = readOnly(new Counting("m@4", true), folder);
        assertThat(nowhere.syncNow().error()).isNull();
        assertThat(nowhere.engine().vectorCount()).isEqualTo(2);
        nowhere.stop();
    }

    @Test
    void onlyAReadOnlyServerWithAnAiModelKeepsAFile(@TempDir Path folder) {
        Path file = folder.resolve("vectors.bin");
        when(repository.publishedGuides()).thenReturn(List.of(cardGuide(LOST, RENEW)));
        when(repository.activeChunks()).thenReturn(TWO);
        KnowledgeIndexService offline = readOnly(new DevEmbeddingClient(16), file);
        offline.syncNow();
        offline.stop();
        KnowledgeIndexService writing = new KnowledgeIndexService(repository, new Counting("m@4", true), transactions,
                clock, false, true, file.toString());
        writing.syncNow();
        writing.stop();
        assertThat(file).doesNotExist();
        assertThat(VectorFile.at("  ").enabled()).isFalse();
        assertThat(VectorFile.at(null).read("m@4", 4)).isEmpty();
    }

    private static Map<String, float[]> vectorsOf(KnowledgeIndexService service) {
        return service.engine().passages().stream().collect(Collectors.toMap(Passage::content, Passage::vector));
    }

    // ---------------------------------------------------------------- the size of a run

    @Test
    void readOnlyEmbedsAtMostTwoHundredPassagesARun() {
        List<Chunker.Manual> manuals = IntStream.range(0, 250)
                .mapToObj(i -> new Chunker.Manual(1_000 + i, "Tài liệu " + i, null, "Nội dung riêng số " + i + "."))
                .toList();
        when(repository.activeManuals()).thenReturn(manuals);
        Counting gemini = new Counting("m@4", true);
        KnowledgeIndexService service = readOnly(gemini);
        KnowledgeIndex.SyncReport first = service.syncNow();
        assertThat(first.error()).isNull();
        assertThat(first.chunks()).isEqualTo(250);
        assertThat(first.embedded()).isEqualTo(KnowledgeIndexService.READ_ONLY_EMBED_PER_RUN).isEqualTo(200);
        assertThat(gemini.texts).hasSize(200);
        assertThat(service.syncNow().embedded()).isEqualTo(250);
        assertThat(gemini.texts).hasSize(250).doesNotHaveDuplicates();
        assertThat(service.syncNow().embedded()).isEqualTo(250);
        assertThat(gemini.texts).hasSize(250);
        verifyNothingWritten();
        service.stop();
    }

    @Test
    void theSyntheticIdsOfReadOnlyPassagesNeverMeetARowsId() {
        Chunker.Document guide = Chunker.guide(new Chunker.Guide(12, "T", null, null, null, null,
                List.of(new Chunker.Section("H", "Nội dung.")), List.of()));
        Chunker.Document faq = Chunker.faq(new Chunker.Faq(12, "Hỏi?", "Đáp.", List.of()));
        long guideId = KnowledgeIndexService.syntheticDocumentId(guide);
        long faqId = KnowledgeIndexService.syntheticDocumentId(faq);
        assertThat(guideId).isEqualTo(-1_000_000_012L);
        assertThat(faqId).isEqualTo(-2_000_000_012L);
        // Passages: negative, distinct for every (document, number), those of real rows apart from synthetic ones
        assertThat(KnowledgeIndexService.syntheticChunkId(3, 0)).isEqualTo(-30_001L);
        assertThat(KnowledgeIndexService.syntheticChunkId(3, 9_998)).isEqualTo(-39_999L);
        assertThat(KnowledgeIndexService.syntheticChunkId(4, 0)).isEqualTo(-40_001L);
        assertThat(KnowledgeIndexService.syntheticChunkId(guideId, 0)).isLessThan(-10_000_000_000_000L);
        assertThat(KnowledgeIndexService.syntheticChunkId(faqId, 0))
                .isNotEqualTo(KnowledgeIndexService.syntheticChunkId(guideId, 0));
    }

    private void verifyNothingWritten() {
        verify(repository, never()).insertMirror(any());
        verify(repository, never()).updateMirror(anyLong(), any());
        verify(repository, never()).deleteMirror(anyLong());
        verify(repository, never()).insertChunk(anyLong(), any(), any());
        verify(repository, never()).rewriteChunk(anyLong(), any(), any());
        verify(repository, never()).deleteChunksFrom(anyLong(), anyInt());
        verify(repository, never()).saveEmbedding(anyLong(), anyString(), any(), anyString());
        verify(repository, never()).vectorsByHash(anyLong());
        verify(repository, never()).activeDocumentCount();
    }

    /** Hashed vectors of 4 dimensions under any model name; records what it was asked to embed. */
    private static final class Counting implements EmbeddingClient {

        private final String model;
        private final boolean ai;
        private final DevEmbeddingClient dev = new DevEmbeddingClient(8);
        final List<String> texts = new CopyOnWriteArrayList<>();
        volatile boolean busy;
        /** Texts embedded before Google answers that the quota is used up. */
        volatile int quota = Integer.MAX_VALUE;
        /** Set together: the first call says it came in, then waits. */
        volatile CountDownLatch entered;
        volatile CountDownLatch release;

        Counting(String model, boolean ai) {
            this.model = model;
            this.ai = ai;
        }

        @Override
        public boolean aiEnabled() {
            return ai;
        }

        @Override
        public String model() {
            return model;
        }

        @Override
        public int dimensions() {
            return Integer.parseInt(model.substring(model.indexOf('@') + 1));
        }

        @Override
        public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
            if (entered != null) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (busy || texts.size() + inputs.size() > quota) {
                throw new LlmException(LlmException.Kind.BUSY, "429 RESOURCE_EXHAUSTED");
            }
            List<float[]> out = new ArrayList<>();
            for (EmbeddingInput input : inputs) {
                texts.add(input.text());
                float[] full = dev.embedDocuments(List.of(input)).get(0);
                out.add(normalised(java.util.Arrays.copyOf(full, dimensions())));
            }
            return out;
        }

        @Override
        public float[] embedQuery(String text) {
            return normalised(java.util.Arrays.copyOf(dev.embedQuery(text), dimensions()));
        }

        private static float[] normalised(float[] v) {
            double sum = 0;
            for (float x : v) {
                sum += x * x;
            }
            if (sum == 0) {
                v[0] = 1;
                return v;
            }
            float scale = (float) (1 / Math.sqrt(sum));
            for (int i = 0; i < v.length; i++) {
                v[i] *= scale;
            }
            return v;
        }
    }
}
