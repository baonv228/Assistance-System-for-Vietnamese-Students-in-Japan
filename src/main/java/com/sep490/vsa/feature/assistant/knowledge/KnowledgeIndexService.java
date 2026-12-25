package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Keeps the knowledge base in step (see {@link KnowledgeIndex}). Two modes ({@code app.assistant.knowledge.write},
 * default false): one server per database writes, every other one only reads.
 * <p>
 * <b>Write mode</b> ({@link #MODE_WRITE}), one run:
 * <ol>
 *   <li>reads the sources as the public pages show them ({@link KnowledgeRepository}) and cuts them into passages
 *       ({@link Chunker});</li>
 *   <li>mirrors them in kb_documents / kb_chunks, one small transaction per document: a passage whose hash is
 *       unchanged keeps its row and its vector, a changed one is rewritten in place (it takes over a stored vector of
 *       the same hash, else its vector is cleared), the mirror of a guide or FAQ entry that is gone or no longer
 *       published is deleted with its passages; a MANUAL document's row belongs to the Moderators and is only read
 *       (its passages are written here, HIDDEN ones are left as they are and kept out of the index);</li>
 *   <li>with Gemini: embeds the passages of ACTIVE documents that have no vector of the current model, in batches of
 *       {@link KnowledgeSearchEngine#EMBED_BATCH}, each stored only if the passage did not change meanwhile; a failure
 *       (BUSY, ERROR) stops the embedding for this run, the passages stay keyword-searchable and the next run tries
 *       again. The offline {@code DevEmbeddingClient} costs nothing, so its vectors are made in memory and never
 *       stored: a development PC pointed at a shared database cannot overwrite Gemini's vectors with its own;</li>
 *   <li>builds a new {@link KnowledgeSearchEngine} from the database and swaps it in (searches in flight finish on the
 *       old one). Passages with the same content are indexed (and embedded) once.</li>
 * </ol>
 * <b>Read-only mode</b> ({@link #MODE_READ_ONLY}): the same passages built in memory from the same sources and the
 * MANUAL documents of kb_documents (a GUIDE / FAQ mirror a Moderator set HIDDEN is left out, as in write mode); ids of
 * the kb rows when a row matches (document by source, passage by number and hash), else negative ids of its own;
 * vectors of the current model stored by the writer are reused by content hash, the missing ones embedded in memory
 * (Gemini: at most {@link #READ_ONLY_EMBED_PER_RUN} a run, paced by the client's own request budget) and kept in a file
 * of this machine ({@link VectorFile}, {@code app.assistant.knowledge.vector-file}), so a restart embeds only what
 * changed. Never an INSERT, UPDATE or DELETE of kb_documents / kb_chunks.
 * <p>
 * Embedding takes its time (Google's free tier: 90 texts a minute, so two minutes for the 169 passages of 12/2026).
 * While the index still holds nothing, a run therefore puts its passages in before it embeds them, found by their words
 * (and by the vectors already known), and swaps in the whole index at its end: until 23/12/2026 every question of
 * those two minutes heard "chưa tìm thấy thông tin này". Until that first index {@link #starting()} is true.
 * <p>
 * Runs on a thread of its own ("kb-sync"): after the application is ready ({@code app.assistant.knowledge.sync-on-start}),
 * every {@code app.assistant.knowledge.sync-interval-ms} (10 minutes; the scheduled call only hands the run over, and
 * skips when a run is already waiting or running, so Spring's one scheduler thread is never held) and on
 * {@link #requestSync()}. {@link #syncNow()} (Moderator changes) runs on the caller's thread and waits for a run in
 * progress. One run at a time. Never throws: a failed run keeps the index it had and says why in its report and in
 * {@link #status()}.
 */
@Service
public class KnowledgeIndexService implements KnowledgeIndex {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexService.class);

    public static final String MODE_WRITE = "WRITE";
    public static final String MODE_READ_ONLY = "READ_ONLY";
    /** Passages a read-only run embeds at most with an AI model (4 requests); the rest wait for the next run. */
    static final int READ_ONLY_EMBED_PER_RUN = 200;
    /** Name of the thread the runs of {@link #requestSync()} go to. */
    static final String THREAD_NAME = "kb-sync";

    private final KnowledgeRepository repository;
    private final EmbeddingClient embeddings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean syncOnStart;
    private final boolean write;
    /** Read-only mode with an AI model: the vectors made here, kept over a restart. */
    private final VectorFile vectorFile;
    private final ReentrantLock running = new ReentrantLock();
    /** A run handed to {@link #worker} that has not started yet. */
    private final AtomicBoolean queued = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, THREAD_NAME);
        thread.setDaemon(true);
        return thread;
    });

    private volatile KnowledgeSearchEngine engine = KnowledgeSearchEngine.empty();
    private volatile KnowledgeStatus status;
    /**
     * Vectors made (or, read-only, read) in memory, by content hash: the offline model's, and in read-only mode the AI
     * model's. Touched under {@link #running} only.
     */
    private Map<String, float[]> memoryVectors = new HashMap<>();
    /** {@link #vectorFile} was read (once, by the first run). Touched under {@link #running} only. */
    private boolean vectorFileRead;

    public KnowledgeIndexService(KnowledgeRepository repository, EmbeddingClient embeddings,
                                 PlatformTransactionManager transactions, Clock clock,
                                 @Value("${app.assistant.knowledge.sync-on-start:true}") boolean syncOnStart,
                                 @Value("${app.assistant.knowledge.write:false}") boolean write,
                                 @Value("${app.assistant.knowledge.vector-file:}") String vectorFile) {
        this.repository = repository;
        this.embeddings = embeddings;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.syncOnStart = syncOnStart;
        this.write = write;
        this.vectorFile = VectorFile.at(write || !embeddings.aiEnabled() ? null : vectorFile);
        this.status = new KnowledgeStatus(0, 0, 0, embeddings.model(), embeddings.aiEnabled(), null, null);
        if (write) {
            log.info("Knowledge base mode {} (app.assistant.knowledge.write=true): this server keeps kb_documents /"
                    + " kb_chunks in step and stores the vectors of {}. Run one such server per database.",
                    MODE_WRITE, embeddings.model());
        } else {
            log.info("Knowledge base mode {} (app.assistant.knowledge.write=false): the index is built in memory from"
                    + " the sources and the vectors stored by the writing server; kb_documents / kb_chunks are never"
                    + " written here.", MODE_READ_ONLY);
            if (this.vectorFile.enabled()) {
                log.info("Knowledge base: the vectors made here are kept in {}", this.vectorFile);
            }
        }
    }

    /** The first run, on the synchronisation thread, so the application answers at once. */
    @EventListener(ApplicationReadyEvent.class)
    public void syncAtStart() {
        if (syncOnStart) {
            requestSync();
        }
    }

    /** Hands a run to the synchronisation thread and returns at once; nothing when a run is waiting or running. */
    @Scheduled(fixedDelayString = "${app.assistant.knowledge.sync-interval-ms:600000}",
            initialDelayString = "${app.assistant.knowledge.sync-interval-ms:600000}")
    public void scheduledSync() {
        if (running.isLocked() || queued.get()) {
            log.debug("Knowledge base: a run is already waiting or running, the scheduled one is skipped");
            return;
        }
        requestSync();
    }

    /**
     * Hands a run to the synchronisation thread and returns at once (a run in progress may have read the sources
     * before the change that asks for this one, so one more waits behind it); nothing when a run is already waiting.
     *
     * @return true when a run was queued
     */
    public boolean requestSync() {
        if (!queued.compareAndSet(false, true)) {
            return false;
        }
        try {
            worker.execute(() -> {
                queued.set(false);
                syncNow();
            });
            return true;
        } catch (RejectedExecutionException e) {
            queued.set(false); // shutting down
            return false;
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /** The index in use (never null; empty until the first run). */
    public KnowledgeSearchEngine engine() {
        return engine;
    }

    /**
     * True while nothing can be found yet because no run has filled the index since the start: a search that finds
     * nothing then says nothing about the knowledge base. Still true after a run that failed (the database not
     * reachable); false once it holds a passage, or a run found none to hold.
     */
    public boolean starting() {
        return engine.size() == 0 && status.lastSyncAt() == null;
    }

    @Override
    public KnowledgeStatus status() {
        return status;
    }

    /** {@link #MODE_WRITE} or {@link #MODE_READ_ONLY} ({@code app.assistant.knowledge.write}). */
    public String mode() {
        return write ? MODE_WRITE : MODE_READ_ONLY;
    }

    @Override
    public SyncReport syncNow() {
        long started = System.nanoTime();
        running.lock();
        try {
            return write ? runWrite(started) : runReadOnly(started);
        } catch (RuntimeException e) {
            String error = "Synchronisation failed: " + describe(e);
            log.warn("Knowledge base synchronisation failed ({} mode), the index in use is kept: {}", mode(),
                    describe(e));
            KnowledgeStatus old = status;
            status = new KnowledgeStatus(old.documents(), old.chunks(), old.embeddedChunks(), embeddings.model(),
                    embeddings.aiEnabled(), old.lastSyncAt(), error);
            return new SyncReport(old.documents(), old.chunks(), old.embeddedChunks(), 0, 0, 0, millisSince(started),
                    error);
        } finally {
            running.unlock();
        }
    }

    // ---------------------------------------------------------------- the sources

    /** Guides and FAQ entries cut into passages, and the ACTIVE MANUAL documents by kb_documents id (null: no text). */
    private record Sources(List<Chunker.Document> mirrors, Map<Long, Chunker.Document> manuals) {
    }

    private Sources sources() {
        List<Chunker.Document> mirrors = new ArrayList<>();
        for (Chunker.Guide guide : repository.publishedGuides()) {
            mirrors.add(Chunker.guide(guide));
        }
        for (Chunker.Faq faq : repository.publishedFaqs()) {
            Chunker.Document document = Chunker.faq(faq);
            if (document != null) {
                mirrors.add(document);
            }
        }
        Map<Long, Chunker.Document> manuals = new LinkedHashMap<>();
        for (Chunker.Manual manual : repository.activeManuals()) {
            manuals.put(manual.id(), Chunker.manual(manual));
        }
        return new Sources(mirrors, manuals);
    }

    private static Map<String, KnowledgeRepository.DocumentRow> byKey(List<KnowledgeRepository.DocumentRow> rows) {
        Map<String, KnowledgeRepository.DocumentRow> byKey = new HashMap<>();
        for (KnowledgeRepository.DocumentRow row : rows) {
            byKey.put(row.key(), row);
        }
        return byKey;
    }

    // ---------------------------------------------------------------- write mode

    private SyncReport runWrite(long started) {
        Counts counts = new Counts();
        List<String> errors = new ArrayList<>();
        Sources sources = sources();

        // kb_documents / kb_chunks
        List<KnowledgeRepository.DocumentRow> rows = repository.documents();
        Map<Long, List<KnowledgeRepository.ChunkRow>> chunkRows = repository.chunksByDocument();
        Map<String, KnowledgeRepository.DocumentRow> byKey = byKey(rows);
        Set<String> wanted = new HashSet<>();
        for (Chunker.Document document : sources.mirrors()) {
            String key = document.sourceType() + ":" + document.sourceId();
            wanted.add(key);
            KnowledgeRepository.DocumentRow row = byKey.get(key);
            try {
                if (row == null) {
                    tx.executeWithoutResult(s -> {
                        long id = repository.insertMirror(document);
                        for (Chunker.Chunk chunk : document.chunks()) {
                            repository.insertChunk(id, chunk, null);
                        }
                    });
                    counts.added += document.chunks().size();
                } else {
                    boolean rowChanged = !document.contentHash().equals(row.contentHash());
                    writeChunks(row.id(), document.chunks(), chunkRows.getOrDefault(row.id(), List.of()),
                            rowChanged ? () -> repository.updateMirror(row.id(), document) : null, counts);
                }
            } catch (RuntimeException e) {
                errors.add(key + ": " + describe(e));
                log.warn("Knowledge base: could not store {} {}: {}", document.sourceType(), document.sourceId(),
                        describe(e));
            }
        }
        for (KnowledgeRepository.DocumentRow row : rows) {
            try {
                if ("MANUAL".equals(row.sourceType())) {
                    // Hidden or deleted between the two reads: left alone
                    if ("ACTIVE".equals(row.status()) && sources.manuals().containsKey(row.id())) {
                        Chunker.Document document = sources.manuals().get(row.id()); // null: a body without text
                        writeChunks(row.id(), document == null ? List.of() : document.chunks(),
                                chunkRows.getOrDefault(row.id(), List.of()), null, counts);
                    }
                } else if (!wanted.contains(row.key())) {
                    int removed = chunkRows.getOrDefault(row.id(), List.of()).size();
                    if (tx.execute(s -> repository.deleteMirror(row.id())) == 1) {
                        counts.removed += removed;
                    }
                }
            } catch (RuntimeException e) {
                errors.add(row.key() + ": " + describe(e));
                log.warn("Knowledge base: could not update document {}: {}", row.id(), describe(e));
            }
        }

        // Vectors, then the index
        int before = engine.size();
        Built built = buildIndex(repository.activeChunks(), counts, errors, null);
        return finish(started, repository.activeDocumentCount(), built, before, counts, errors);
    }

    /**
     * Brings one document's passage rows to {@code chunks} in one transaction (nothing when all hashes match):
     * same number → kept, other hash → rewritten in place, new numbers inserted, numbers past the end deleted.
     */
    private void writeChunks(long documentId, List<Chunker.Chunk> chunks, List<KnowledgeRepository.ChunkRow> old,
                             Runnable updateRow, Counts counts) {
        Map<Integer, KnowledgeRepository.ChunkRow> byNo = byNumber(old);
        int inserts = 0;
        int rewrites = 0;
        for (Chunker.Chunk chunk : chunks) {
            KnowledgeRepository.ChunkRow row = byNo.get(chunk.chunkNo());
            if (row == null) {
                inserts++;
            } else if (!row.contentHash().equals(chunk.contentHash())) {
                rewrites++;
            }
        }
        int deletes = (int) old.stream().filter(row -> row.chunkNo() >= chunks.size()).count();
        if (updateRow == null && inserts + rewrites + deletes == 0) {
            return;
        }
        boolean writes = inserts + rewrites > 0;
        tx.executeWithoutResult(s -> {
            if (updateRow != null) {
                updateRow.run();
            }
            Map<String, KnowledgeRepository.StoredVector> reusable = writes
                    ? repository.vectorsByHash(documentId) : Map.of();
            for (Chunker.Chunk chunk : chunks) {
                KnowledgeRepository.ChunkRow row = byNo.get(chunk.chunkNo());
                KnowledgeRepository.StoredVector vector = reusable.get(chunk.contentHash());
                if (row == null) {
                    repository.insertChunk(documentId, chunk, vector);
                } else if (!row.contentHash().equals(chunk.contentHash())) {
                    repository.rewriteChunk(row.id(), chunk, vector);
                }
            }
            if (deletes > 0) {
                repository.deleteChunksFrom(documentId, chunks.size());
            }
        });
        counts.added += inserts;
        counts.changed += rewrites;
        counts.removed += deletes;
    }

    // ---------------------------------------------------------------- read-only mode

    private SyncReport runReadOnly(long started) {
        Counts counts = new Counts();
        List<String> errors = new ArrayList<>();
        Sources sources = sources();
        Map<String, KnowledgeRepository.DocumentRow> byKey = byKey(repository.documents());
        Map<Long, List<KnowledgeRepository.ChunkRow>> chunkRows = repository.chunksByDocument();

        List<KnowledgeRepository.IndexRow> active = new ArrayList<>();
        int documents = 0;
        for (Chunker.Document document : sources.mirrors()) {
            KnowledgeRepository.DocumentRow row = byKey.get(document.sourceType() + ":" + document.sourceId());
            if (row != null && !"ACTIVE".equals(row.status())) {
                continue; // a mirror a Moderator hid
            }
            documents++;
            long documentId = row != null ? row.id() : syntheticDocumentId(document);
            addRows(active, documentId, document.sourceId(), document, document.title(), document.link(),
                    document.sourceUrl(), row != null ? chunkRows.getOrDefault(row.id(), List.of()) : List.of());
        }
        for (Map.Entry<Long, Chunker.Document> manual : sources.manuals().entrySet()) {
            documents++;
            Chunker.Document document = manual.getValue();
            if (document == null) {
                continue; // a body without text
            }
            // As in write mode: title, link and source as the kb_documents row holds them
            KnowledgeRepository.DocumentRow row = byKey.get("MANUAL:" + manual.getKey());
            addRows(active, manual.getKey(), null, document, row != null ? row.title() : document.title(),
                    row != null ? row.link() : document.link(), row != null ? row.sourceUrl() : document.sourceUrl(),
                    chunkRows.getOrDefault(manual.getKey(), List.of()));
        }

        int before = engine.size();
        Supplier<Map<String, byte[]>> stored = embeddings.aiEnabled()
                ? () -> repository.vectorsOfModel(embeddings.model()) : null;
        Built built = buildIndex(active, counts, errors, stored);
        return finish(started, documents, built, before, counts, errors);
    }

    /** One index row per passage, with the kb_chunks id when the stored passage of that number has the same hash. */
    private static void addRows(List<KnowledgeRepository.IndexRow> into, long documentId, Long sourceId,
                                Chunker.Document document, String title, String link, String sourceUrl,
                                List<KnowledgeRepository.ChunkRow> stored) {
        Map<Integer, KnowledgeRepository.ChunkRow> byNo = byNumber(stored);
        for (Chunker.Chunk chunk : document.chunks()) {
            KnowledgeRepository.ChunkRow row = byNo.get(chunk.chunkNo());
            long chunkId = row != null && row.contentHash().equals(chunk.contentHash()) ? row.id()
                    : syntheticChunkId(documentId, chunk.chunkNo());
            into.add(new KnowledgeRepository.IndexRow(chunkId, documentId, chunk.chunkNo(), document.sourceType(),
                    sourceId, title, chunk.heading(), chunk.content(), chunk.contentHash(), link, sourceUrl, null,
                    null));
        }
    }

    /** A guide or FAQ entry without a kb_documents row yet: −(10⁹ + guide id) or −(2·10⁹ + FAQ id). */
    static long syntheticDocumentId(Chunker.Document document) {
        long base = "GUIDE".equals(document.sourceType()) ? 1_000_000_000L : 2_000_000_000L;
        return -(base + document.sourceId());
    }

    /** A passage without its kb_chunks row: negative, unique per (document id, number), never a row's id. */
    static long syntheticChunkId(long documentId, int chunkNo) {
        return -(Math.abs(documentId) * 10_000L + chunkNo + 1);
    }

    // ---------------------------------------------------------------- vectors and the index

    private record Built(KnowledgeSearchEngine engine, int duplicates) {
    }

    /**
     * Indexes the passages (the same content once, lowest document then chunk id first) with their vectors and swaps
     * the new engine in. {@code stored} null in write mode (Gemini: stored vectors from the rows, new ones embedded and
     * stored); in read-only mode with an AI model, the stored vectors by content hash, read only when a passage has no
     * vector in memory. Passages an AI model still has to embed are first made searchable as they are when the index in
     * use holds nothing ({@link #openWith}).
     */
    private Built buildIndex(List<KnowledgeRepository.IndexRow> rows, Counts counts, List<String> errors,
                             Supplier<Map<String, byte[]>> stored) {
        List<KnowledgeRepository.IndexRow> active = new ArrayList<>(rows);
        active.sort(Comparator.comparingLong(KnowledgeRepository.IndexRow::documentId)
                .thenComparingLong(KnowledgeRepository.IndexRow::chunkId));
        List<KnowledgeRepository.IndexRow> distinct = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (KnowledgeRepository.IndexRow row : active) {
            if (row.content() != null && !row.content().isBlank() && seen.add(KnowledgeText.dedupeKey(row.content()))) {
                distinct.add(row);
            }
        }
        Map<Long, float[]> vectors;
        if (!embeddings.aiEnabled()) {
            vectors = memoryVectors(distinct, null, Integer.MAX_VALUE, counts, errors);
        } else if (write) {
            vectors = storedAndNewVectors(distinct, counts, errors);
        } else {
            vectors = memoryVectors(distinct, stored, READ_ONLY_EMBED_PER_RUN, counts, errors);
        }
        KnowledgeSearchEngine built = engineOf(distinct, vectors);
        engine = built;
        return new Built(built, active.size() - distinct.size());
    }

    private KnowledgeSearchEngine engineOf(List<KnowledgeRepository.IndexRow> rows, Map<Long, float[]> vectors) {
        List<Passage> passages = new ArrayList<>(rows.size());
        for (KnowledgeRepository.IndexRow row : rows) {
            passages.add(new Passage(row.chunkId(), row.documentId(), row.sourceType(), row.sourceId(), row.title(),
                    row.heading(), row.content(), row.link(), row.sourceUrl(), vectors.get(row.chunkId())));
        }
        return KnowledgeSearchEngine.build(passages, embeddings.model());
    }

    /**
     * Before an AI model is asked for the vectors of {@code waiting} passages: when the index in use holds nothing (the
     * first run since the start), every passage goes in with the vectors already {@code known}, the others found by
     * their words. An index in use stays as it is until the run has finished.
     */
    private void openWith(List<KnowledgeRepository.IndexRow> rows, Map<Long, float[]> known, int waiting) {
        if (waiting == 0 || engine.size() > 0 || !embeddings.aiEnabled()) {
            return;
        }
        KnowledgeSearchEngine opened = engineOf(rows, known);
        KnowledgeStatus old = status;
        status = new KnowledgeStatus((int) rows.stream().map(KnowledgeRepository.IndexRow::documentId).distinct().count(),
                opened.size(), opened.vectorCount(), old.embeddingModel(), old.aiEmbeddings(), old.lastSyncAt(),
                old.lastError());
        engine = opened;
        log.info("Knowledge base: {} passages can be searched now ({} with a vector, the others by their words); {} are"
                + " being embedded with {}", opened.size(), opened.vectorCount(), waiting, embeddings.model());
    }

    private SyncReport finish(long started, int documents, Built built, int sizeBefore, Counts counts,
                              List<String> errors) {
        KnowledgeSearchEngine index = built.engine();
        String error = errors.isEmpty() ? null : cut(String.join("; ", errors), 1000);
        status = new KnowledgeStatus(documents, index.size(), index.vectorCount(), embeddings.model(),
                embeddings.aiEnabled(), clock.instant(), error);
        long millis = millisSince(started);
        if (counts.added + counts.changed + counts.removed + counts.embedded + counts.inMemory > 0
                || index.size() != sizeBefore || error != null) {
            log.info("Knowledge base synchronised ({} mode) in {} ms: {} documents, {} passages ({} with a vector of"
                            + " {}, {} duplicates left out); passages added {}, changed {}, removed {}, embedded and"
                            + " stored {}, embedded in memory {}{}",
                    mode(), millis, documents, index.size(), index.vectorCount(), embeddings.model(),
                    built.duplicates(), counts.added, counts.changed, counts.removed, counts.embedded, counts.inMemory,
                    error == null ? "" : "; errors: " + error);
        }
        return new SyncReport(documents, index.size(), index.vectorCount(), counts.added, counts.changed,
                counts.removed, millis, error);
    }

    /** Write mode, AI model: stored vectors of the current model; the passages without one embedded now and stored. */
    private Map<Long, float[]> storedAndNewVectors(List<KnowledgeRepository.IndexRow> rows, Counts counts,
                                                   List<String> errors) {
        String model = embeddings.model();
        int dims = embeddings.dimensions();
        Map<Long, float[]> vectors = new HashMap<>();
        List<KnowledgeRepository.IndexRow> pending = new ArrayList<>();
        for (KnowledgeRepository.IndexRow row : rows) {
            float[] stored = model.equals(row.embeddingModel()) ? KnowledgeRepository.toVector(row.embedding()) : null;
            if (stored != null && stored.length == dims) {
                vectors.put(row.chunkId(), stored);
            } else {
                pending.add(row);
            }
        }
        openWith(rows, vectors, pending.size());
        for (int from = 0; from < pending.size(); from += KnowledgeSearchEngine.EMBED_BATCH) {
            List<KnowledgeRepository.IndexRow> batch =
                    pending.subList(from, Math.min(pending.size(), from + KnowledgeSearchEngine.EMBED_BATCH));
            List<float[]> made;
            try {
                made = embeddings.embedDocuments(batch.stream().map(KnowledgeIndexService::input).toList());
            } catch (LlmException e) {
                errors.add("Embedding (" + e.kind() + "): " + describe(e));
                log.warn("Knowledge base: embedding stopped ({}), {} passages stay keyword-only until the next run: {}",
                        e.kind(), pending.size() - from, describe(e));
                break;
            }
            if (made == null || made.size() != batch.size()) {
                errors.add("Embedding: " + (made == null ? 0 : made.size()) + " vectors for " + batch.size()
                        + " passages");
                break;
            }
            for (int i = 0; i < batch.size(); i++) {
                float[] vector = made.get(i);
                KnowledgeRepository.IndexRow row = batch.get(i);
                if (!KnowledgeSearchEngine.usable(vector, dims)) {
                    continue;
                }
                if (repository.saveEmbedding(row.chunkId(), row.contentHash(), vector, model)) {
                    vectors.put(row.chunkId(), vector);
                    counts.embedded++;
                }
            }
        }
        return vectors;
    }

    /**
     * Vectors that are never stored (the offline model in both modes; an AI model in read-only mode): from memory by
     * content hash, else from {@code stored} (the writer's vectors of this model, read once and only when needed),
     * else embedded now, at most {@code limit} passages (the rest are found by their words until a later run). What
     * this run uses is kept in memory for the next; an AI model's also in {@link #vectorFile}, written after every
     * batch (a restart in the middle, or the end of the day's quota, loses none that was made) and read by the first
     * run.
     */
    private Map<Long, float[]> memoryVectors(List<KnowledgeRepository.IndexRow> rows,
                                             Supplier<Map<String, byte[]>> stored, int limit, Counts counts,
                                             List<String> errors) {
        int dims = embeddings.dimensions();
        if (!vectorFileRead) {
            vectorFileRead = true;
            memoryVectors.putAll(vectorFile.read(embeddings.model(), dims));
        }
        Map<String, float[]> kept = new HashMap<>();
        Map<Long, float[]> vectors = new HashMap<>();
        List<KnowledgeRepository.IndexRow> missing = new ArrayList<>();
        for (KnowledgeRepository.IndexRow row : rows) {
            float[] known = memoryVectors.get(row.contentHash());
            if (known != null) {
                kept.put(row.contentHash(), known);
                vectors.put(row.chunkId(), known);
            } else {
                missing.add(row);
            }
        }
        if (!missing.isEmpty() && stored != null) {
            Map<String, byte[]> bytes = stored.get();
            List<KnowledgeRepository.IndexRow> still = new ArrayList<>();
            for (KnowledgeRepository.IndexRow row : missing) {
                float[] vector = KnowledgeRepository.toVector(bytes.get(row.contentHash()));
                if (KnowledgeSearchEngine.usable(vector, dims)) {
                    kept.put(row.contentHash(), vector);
                    vectors.put(row.chunkId(), vector);
                } else {
                    still.add(row);
                }
            }
            missing = still;
        }
        int todo = Math.min(missing.size(), limit);
        openWith(rows, vectors, todo);
        if (todo < missing.size()) {
            log.info("Knowledge base ({} mode): {} passages embedded in memory this run, {} more at the next runs",
                    mode(), todo, missing.size() - todo);
        }
        try {
            for (int from = 0; from < todo; from += KnowledgeSearchEngine.EMBED_BATCH) {
                List<KnowledgeRepository.IndexRow> batch =
                        missing.subList(from, Math.min(todo, from + KnowledgeSearchEngine.EMBED_BATCH));
                List<float[]> made = embeddings.embedDocuments(batch.stream().map(KnowledgeIndexService::input).toList());
                if (made == null || made.size() != batch.size()) {
                    errors.add("Embedding: " + (made == null ? 0 : made.size()) + " vectors for " + batch.size()
                            + " passages");
                    break;
                }
                for (int i = 0; i < batch.size(); i++) {
                    float[] vector = made.get(i);
                    if (KnowledgeSearchEngine.usable(vector, dims)) {
                        kept.put(batch.get(i).contentHash(), vector);
                        vectors.put(batch.get(i).chunkId(), vector);
                        counts.inMemory++;
                    }
                }
                vectorFile.write(embeddings.model(), dims, kept);
            }
        } catch (LlmException e) {
            errors.add("Embedding (" + e.kind() + "): " + describe(e));
            log.warn("Knowledge base: embedding stopped ({}), passages without a vector stay keyword-only until the"
                    + " next run: {}", e.kind(), describe(e));
        }
        memoryVectors = kept;
        return vectors;
    }

    private static EmbeddingClient.EmbeddingInput input(KnowledgeRepository.IndexRow row) {
        String title = row.heading() == null || row.heading().isBlank() ? row.title()
                : row.title() + " › " + row.heading();
        return new EmbeddingClient.EmbeddingInput(title, row.content());
    }

    // ---------------------------------------------------------------- helpers

    private static final class Counts {
        int added;
        int changed;
        int removed;
        /** Embedded and stored (write mode, AI model). */
        int embedded;
        /** Embedded and kept in memory only. */
        int inMemory;
    }

    private static Map<Integer, KnowledgeRepository.ChunkRow> byNumber(List<KnowledgeRepository.ChunkRow> rows) {
        Map<Integer, KnowledgeRepository.ChunkRow> byNo = new LinkedHashMap<>();
        for (KnowledgeRepository.ChunkRow row : rows) {
            byNo.put(row.chunkNo(), row);
        }
        return byNo;
    }

    private static long millisSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? root.getClass().getSimpleName()
                : root.getClass().getSimpleName() + ": " + root.getMessage();
        return cut(message, 300);
    }

    private static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    /** For tests: when the last run finished. */
    Instant lastSyncAt() {
        return status.lastSyncAt();
    }

    /** For tests: a run is waiting on the synchronisation thread. */
    boolean queued() {
        return queued.get();
    }

    /** For tests: a run is waiting or running. */
    boolean busy() {
        return queued.get() || running.isLocked();
    }
}
