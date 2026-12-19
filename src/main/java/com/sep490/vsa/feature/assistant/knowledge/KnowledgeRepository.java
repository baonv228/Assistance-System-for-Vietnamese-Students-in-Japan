package com.sep490.vsa.feature.assistant.knowledge;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * SQL of the knowledge base: reads the sources exactly as their public pages show them (Cẩm nang: published and not
 * deleted, as {@code GuideService.detail}; FAQ: published, as {@code FaqService}, the answers kept in faq_sources included;
 * MANUAL documents: ACTIVE) and keeps kb_documents / kb_chunks. Vectors are stored as float32 little-endian.
 */
@Repository
public class KnowledgeRepository {

    /** A guide the public pages show (alias g of guide_items). */
    private static final String GUIDE_SHOWN = "g.published = TRUE AND g.deleted_at IS NULL";
    /** A FAQ entry the public pages show (alias f of faq_entries, joined to its FAQ_TOPIC row of catalog_items as t). */
    private static final String FAQ_SHOWN = "f.published = TRUE";
    /** A Moderator's document the assistant reads (alias d of kb_documents). */
    private static final String MANUAL_SHOWN = "d.source_type = 'MANUAL' AND d.status = 'ACTIVE'";

    private final JdbcTemplate jdbc;

    public KnowledgeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- sources

    /** Published guides (not deleted) with their sections and, when the guide shows it, its checklist; id order. */
    public List<Chunker.Guide> publishedGuides() {
        String visible = GUIDE_SHOWN;
        Map<Long, List<Chunker.Section>> sections = new HashMap<>();
        jdbc.query("""
                SELECT s.guide_id, s.heading, s.content FROM guide_sections s JOIN guide_items g ON g.id = s.guide_id
                WHERE %s ORDER BY s.guide_id, s.sort_order, s.id
                """.formatted(visible), rs -> {
            sections.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Chunker.Section(rs.getString(2), rs.getString(3)));
        });
        Map<Long, List<Chunker.Task>> tasks = new HashMap<>();
        jdbc.query("""
                SELECT t.guide_id, t.title, t.notes FROM guide_preparation_tasks t JOIN guide_items g ON g.id = t.guide_id
                WHERE %s AND g.preparation_enabled = TRUE ORDER BY t.guide_id, t.sort_order, t.id
                """.formatted(visible), rs -> {
            tasks.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Chunker.Task(rs.getString(2), rs.getString(3)));
        });
        return jdbc.query("""
                SELECT g.id, g.title, g.summary, g.source_url, s.name AS stage_name,
                       COALESCE(t.name, s.name) AS topic_name
                FROM guide_items g
                LEFT JOIN catalog_items s ON s.scope = 'GUIDE_STAGE' AND s.code = g.stage_code
                LEFT JOIN catalog_items t ON t.id = g.topic_id AND t.scope = 'GUIDE_TOPIC'
                WHERE %s ORDER BY g.id
                """.formatted(visible), (rs, n) -> {
            long id = rs.getLong("id");
            return new Chunker.Guide(id, rs.getString("title"), rs.getString("summary"), rs.getString("stage_name"),
                    rs.getString("topic_name"), rs.getString("source_url"), sections.getOrDefault(id, List.of()),
                    tasks.getOrDefault(id, List.of()));
        });
    }

    /** Published FAQ entries with the answers kept from best answers (USED faq_sources rows, oldest first); id order. */
    public List<Chunker.Faq> publishedFaqs() {
        Map<Long, List<String>> answers = new HashMap<>();
        jdbc.query("""
                SELECT s.faq_id, s.content FROM faq_sources s JOIN faq_entries f ON f.id = s.faq_id
                WHERE %s AND s.status = 'USED' AND s.content IS NOT NULL ORDER BY s.faq_id, s.id
                """.formatted(FAQ_SHOWN), rs -> {
            answers.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2));
        });
        return jdbc.query("""
                SELECT f.id, f.question, f.answer FROM faq_entries f
                JOIN catalog_items t ON t.id = f.topic_id AND t.scope = 'FAQ_TOPIC'
                WHERE %s ORDER BY f.id
                """.formatted(FAQ_SHOWN), (rs, n) -> new Chunker.Faq(rs.getLong(1), rs.getString(2), rs.getString(3),
                answers.getOrDefault(rs.getLong(1), List.of())));
    }

    /** MANUAL documents a Moderator left ACTIVE; id order. */
    public List<Chunker.Manual> activeManuals() {
        return jdbc.query("""
                SELECT d.id, d.title, d.source_url, d.body FROM kb_documents d WHERE %s ORDER BY d.id
                """.formatted(MANUAL_SHOWN),
                (rs, n) -> new Chunker.Manual(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
    }

    /**
     * Which of these sources are still shown, by the rules the three readers above use: guides published and not
     * deleted, FAQ entries published, MANUAL documents ACTIVE (by kb_documents id). One query by primary keys; keys
     * "GUIDE:12", "FAQ:3", "MANUAL:40".
     */
    public Set<String> stillShown(Collection<Long> guideIds, Collection<Long> faqIds, Collection<Long> manualIds) {
        List<String> parts = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (!guideIds.isEmpty()) {
            parts.add("SELECT 'GUIDE' AS kind, g.id FROM guide_items g WHERE g.id IN (" + marks(guideIds.size())
                    + ") AND " + GUIDE_SHOWN);
            args.addAll(guideIds);
        }
        if (!faqIds.isEmpty()) {
            parts.add("SELECT 'FAQ' AS kind, f.id FROM faq_entries f"
                    + " JOIN catalog_items t ON t.id = f.topic_id AND t.scope = 'FAQ_TOPIC'"
                    + " WHERE f.id IN (" + marks(faqIds.size()) + ") AND " + FAQ_SHOWN);
            args.addAll(faqIds);
        }
        if (!manualIds.isEmpty()) {
            parts.add("SELECT 'MANUAL' AS kind, d.id FROM kb_documents d WHERE d.id IN (" + marks(manualIds.size())
                    + ") AND " + MANUAL_SHOWN);
            args.addAll(manualIds);
        }
        if (parts.isEmpty()) {
            return Set.of();
        }
        Set<String> shown = new HashSet<>();
        jdbc.query(String.join(" UNION ALL ", parts), rs -> {
            shown.add(rs.getString(1) + ":" + rs.getLong(2));
        }, args.toArray());
        return shown;
    }

    private static String marks(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    // ---------------------------------------------------------------- kb_documents

    /** A kb_documents row (no body). {@code sourceId} = the source's id, or the row's own id for MANUAL. */
    public record DocumentRow(long id, String sourceType, long sourceId, String status, String contentHash,
                              String title, String link, String sourceUrl) {

        public String key() {
            return sourceType + ":" + sourceId;
        }
    }

    public List<DocumentRow> documents() {
        return jdbc.query("""
                SELECT id, source_type, source_id, status, content_hash, title, link, source_url
                FROM kb_documents ORDER BY id
                """, (rs, n) -> {
            long id = rs.getLong("id");
            Long sourceId = rs.getObject("source_id", Long.class);
            return new DocumentRow(id, rs.getString("source_type"), sourceId == null ? id : sourceId,
                    rs.getString("status"), rs.getString("content_hash"), rs.getString("title"), rs.getString("link"),
                    rs.getString("source_url"));
        });
    }

    /** A GUIDE or FAQ mirror (status ACTIVE, nobody's): its id. */
    public long insertMirror(Chunker.Document document) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO kb_documents(source_type, source_id, title, link, source_url, content_hash)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, document.sourceType());
            ps.setLong(2, document.sourceId());
            ps.setString(3, document.title());
            ps.setString(4, document.link());
            ps.setString(5, document.sourceUrl());
            ps.setString(6, document.contentHash());
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    /** Title, link, source and hash of a GUIDE or FAQ mirror (its status, which a Moderator may set, is kept). */
    public void updateMirror(long id, Chunker.Document document) {
        jdbc.update("""
                UPDATE kb_documents SET title = ?, link = ?, source_url = ?, content_hash = ?
                WHERE id = ? AND source_type IN ('GUIDE', 'FAQ')
                """, document.title(), document.link(), document.sourceUrl(), document.contentHash(), id);
    }

    /** Deletes a GUIDE or FAQ mirror with its passages (cascade); never a MANUAL document. */
    public int deleteMirror(long id) {
        return jdbc.update("DELETE FROM kb_documents WHERE id = ? AND source_type IN ('GUIDE', 'FAQ')", id);
    }

    // ---------------------------------------------------------------- kb_chunks

    /** A passage row without its text; {@code embeddingModel} null until embedded. */
    public record ChunkRow(long id, long documentId, int chunkNo, String contentHash, String embeddingModel) {
    }

    /** Every passage row, by document then chunk number. */
    public Map<Long, List<ChunkRow>> chunksByDocument() {
        Map<Long, List<ChunkRow>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id, document_id, chunk_no, content_hash, embedding_model FROM kb_chunks
                ORDER BY document_id, chunk_no
                """, rs -> {
            ChunkRow row = new ChunkRow(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getString(5));
            out.computeIfAbsent(row.documentId(), k -> new ArrayList<>()).add(row);
        });
        return out;
    }

    /** A stored vector that a rewritten passage with the same hash can take over instead of being embedded again. */
    public record StoredVector(byte[] embedding, String model, int dims) {
    }

    /** Every stored vector of one model, by content hash (read-only mode: reused, never written). */
    public Map<String, byte[]> vectorsOfModel(String model) {
        Map<String, byte[]> out = new HashMap<>();
        jdbc.query("""
                SELECT content_hash, embedding FROM kb_chunks
                WHERE embedding_model = ? AND embedding IS NOT NULL
                """, rs -> {
            out.putIfAbsent(rs.getString(1), rs.getBytes(2));
        }, model);
        return out;
    }

    /** The vectors of a document's passages, by content hash. */
    public Map<String, StoredVector> vectorsByHash(long documentId) {
        Map<String, StoredVector> out = new HashMap<>();
        jdbc.query("""
                SELECT content_hash, embedding, embedding_model, embedding_dims FROM kb_chunks
                WHERE document_id = ? AND embedding IS NOT NULL AND embedding_model IS NOT NULL
                """, rs -> {
            out.putIfAbsent(rs.getString(1), new StoredVector(rs.getBytes(2), rs.getString(3), rs.getInt(4)));
        }, documentId);
        return out;
    }

    public void insertChunk(long documentId, Chunker.Chunk chunk, StoredVector vector) {
        jdbc.update("""
                INSERT INTO kb_chunks(document_id, chunk_no, heading, content, content_hash, embedding, embedding_model,
                                      embedding_dims)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, documentId, chunk.chunkNo(), chunk.heading(), chunk.content(), chunk.contentHash(),
                vector == null ? null : vector.embedding(), vector == null ? null : vector.model(),
                vector == null ? null : vector.dims());
    }

    /** Rewrites a passage whose text changed; its old vector goes (or the one given is taken over). */
    public void rewriteChunk(long chunkId, Chunker.Chunk chunk, StoredVector vector) {
        jdbc.update("""
                UPDATE kb_chunks SET heading = ?, content = ?, content_hash = ?, embedding = ?, embedding_model = ?,
                                     embedding_dims = ?
                WHERE id = ?
                """, chunk.heading(), chunk.content(), chunk.contentHash(),
                vector == null ? null : vector.embedding(), vector == null ? null : vector.model(),
                vector == null ? null : vector.dims(), chunkId);
    }

    /** Passages of a document from {@code fromChunkNo} on (the document got shorter). */
    public int deleteChunksFrom(long documentId, int fromChunkNo) {
        return jdbc.update("DELETE FROM kb_chunks WHERE document_id = ? AND chunk_no >= ?", documentId, fromChunkNo);
    }

    /** Stores a vector unless the passage changed meanwhile (hash checked). */
    public boolean saveEmbedding(long chunkId, String contentHash, float[] vector, String model) {
        return jdbc.update("""
                UPDATE kb_chunks SET embedding = ?, embedding_model = ?, embedding_dims = ?
                WHERE id = ? AND content_hash = ?
                """, toBytes(vector), model, vector.length, chunkId, contentHash) == 1;
    }

    /** A passage of an ACTIVE document, ready for the index; {@code embedding} null when none is stored. */
    public record IndexRow(long chunkId, long documentId, int chunkNo, String sourceType, Long sourceId, String title,
                           String heading, String content, String contentHash, String link, String sourceUrl,
                           byte[] embedding, String embeddingModel) {
    }

    /** Every passage of the ACTIVE documents, by document then chunk number. */
    public List<IndexRow> activeChunks() {
        return jdbc.query("""
                SELECT c.id, c.document_id, c.chunk_no, d.source_type, d.source_id, d.title, c.heading, c.content,
                       c.content_hash, d.link, d.source_url, c.embedding, c.embedding_model
                FROM kb_chunks c JOIN kb_documents d ON d.id = c.document_id
                WHERE d.status = 'ACTIVE'
                ORDER BY c.document_id, c.chunk_no
                """, (rs, n) -> new IndexRow(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4),
                rs.getObject(5, Long.class), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getString(11), rs.getBytes(12), rs.getString(13)));
    }

    /** Count of ACTIVE documents. */
    public int activeDocumentCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents WHERE status = 'ACTIVE'",
                Integer.class);
        return count == null ? 0 : count;
    }

    // ---------------------------------------------------------------- vectors

    public static byte[] toBytes(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        buffer.asFloatBuffer().put(vector);
        return buffer.array();
    }

    /** Null for null or a length that is not a whole number of floats. */
    public static float[] toVector(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length % Float.BYTES != 0) {
            return null;
        }
        float[] vector = new float[bytes.length / Float.BYTES];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector);
        return vector;
    }
}
