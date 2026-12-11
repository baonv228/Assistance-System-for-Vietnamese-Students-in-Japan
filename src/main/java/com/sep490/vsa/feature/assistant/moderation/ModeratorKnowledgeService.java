package com.sep490.vsa.feature.assistant.moderation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.assistant.AssistantDtos.Message;
import com.sep490.vsa.feature.assistant.AssistantService;
import com.sep490.vsa.feature.assistant.PersonalNumbers;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndex.KnowledgeStatus;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndex.SyncReport;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndexService;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;
import com.sep490.vsa.feature.assistant.knowledge.Passage;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Deleted;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentDetail;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentPage;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentRow;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Gap;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.GapCounts;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.GapPage;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Limits;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.PassageRow;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Previews;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Reviewed;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Saved;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Status;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Thresholds;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TryHit;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TryRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TryResult;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TypeCount;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeRepository.ChunkRow;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeRepository.Doc;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeRepository.GapRow;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeRepository.TypeRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * "Kho tri thức Trợ lý" of the Moderators (page {@code /moderator/knowledge}; design: docs/assistant/assistant-design.md
 * sections 6 and 8):
 * <ul>
 *   <li>"Tài liệu": every document the assistant answers from. GUIDE and FAQ rows mirror the published Cẩm nang and FAQ
 *       (read only here: they are edited on their own pages, a change answers 409); MANUAL documents are the
 *       Moderators' own, written from an official source (title 1–300, source http(s) ≤ 2,000, text 50–50,000
 *       characters), hidden, shown and deleted here.</li>
 *   <li>"Thử hỏi": what the assistant would find for a question (passages with their scores and ranks) and, on
 *       request, the answer it would give ({@link AssistantService#preview}, saved and counted nowhere; at most
 *       {@link KnowledgePreviewLimiter#perDay()} a Moderator a Japan day when it calls the model).</li>
 *   <li>"Câu chưa trả lời được": answers to typed questions of the last {@link #GAP_DAYS} days that found nothing or
 *       that a Member disliked (not "Trợ lý đang bận" or an error), never who asked; "Đánh dấu đã xử lý".</li>
 * </ul>
 * Every change of a document is written to the activity log (target {@link #TARGET}) and starts a synchronisation of
 * the knowledge base after the commit ({@link KnowledgeSyncTrigger}); the answer does not wait for it. Changes lock the
 * document row first (READ COMMITTED).
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ModeratorKnowledgeService {

    static final String TARGET = "KB_DOCUMENT";
    static final String CREATED = "KB_DOCUMENT_CREATED";
    static final String UPDATED = "KB_DOCUMENT_UPDATED";
    static final String HIDDEN = "KB_DOCUMENT_HIDDEN";
    static final String SHOWN = "KB_DOCUMENT_SHOWN";
    static final String DELETED = "KB_DOCUMENT_DELETED";
    static final String SYNCED = "KB_SYNCED";

    static final int TITLE_MAX = 300;
    static final int URL_MAX = 2000;
    static final int BODY_MIN = 50;
    static final int BODY_MAX = 50_000;
    static final int PAGE_SIZE = 20;
    /** Pages of the lists are kept within 0–199, as the other lists of the site. */
    static final int MAX_PAGE = 199;
    static final int Q_MAX = 100;
    static final int QUESTION_MIN = 2;
    static final int QUESTION_MAX = 500;
    /** Passages "Thử hỏi" shows: the number the assistant reads for an answer. */
    static final int TRY_TOP_K = 5;
    static final int EXCERPT = 300;
    static final int GAP_DAYS = 90;

    static final String MIRROR = "Tài liệu này lấy từ Cẩm nang/FAQ, hãy sửa ở trang của nó.";
    static final String NOT_FOUND = "Không tìm thấy tài liệu này. Có thể nó vừa bị xóa.";
    static final String INVALID = "Thông tin chưa hợp lệ. Hãy sửa các ô được đánh dấu.";
    static final String TITLE_EMPTY = "Hãy nhập tiêu đề tài liệu.";
    static final String TITLE_LONG = "Tiêu đề tối đa 300 ký tự.";
    static final String URL_EMPTY = "Hãy nhập trang nguồn chính thức của tài liệu.";
    static final String URL_LONG = "Đường dẫn tối đa 2.000 ký tự.";
    static final String URL_INVALID = "Đường dẫn không hợp lệ. Hãy dán nguyên địa chỉ của trang, bắt đầu bằng https://"
            + " hoặc http://.";
    static final String BODY_EMPTY = "Hãy nhập nội dung tài liệu.";
    static final String BODY_SHORT = "Nội dung cần ít nhất 50 ký tự.";
    static final String BODY_LONG = "Nội dung tối đa 50.000 ký tự.";
    static final String TYPE_INVALID = "Loại tài liệu không hợp lệ.";
    static final String STATUS_INVALID = "Trạng thái không hợp lệ.";
    static final String ACTIVE_MISSING = "Hãy chọn hiện hay ẩn tài liệu.";
    static final String QUESTION_RULE = "Câu hỏi cần từ 2 đến 500 ký tự.";
    static final String PREVIEW_LIMIT = "Bạn đã dùng hết %d lượt sinh câu trả lời thử hôm nay. Bạn vẫn xem được các đoạn"
            + " tìm thấy (bỏ chọn “Sinh câu trả lời”).";
    static final String GAP_KIND_INVALID = "Loại câu không hợp lệ.";
    static final String GAP_REVIEWED_INVALID = "Bộ lọc xử lý không hợp lệ.";
    static final String GAP_NOT_FOUND = "Không tìm thấy câu này trong danh sách.";
    static final String REVIEWED_MISSING = "Hãy chọn đã xử lý hay chưa.";

    /** Source types in the order the page shows them, with their Vietnamese names. */
    static final Map<String, String> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put("GUIDE", "Cẩm nang");
        TYPES.put("FAQ", "Câu hỏi thường gặp");
        TYPES.put("MANUAL", "Tài liệu của Moderator");
    }

    /** Where a mirror's source is edited. */
    private static final Map<String, String> MANAGE = Map.of("GUIDE", "/moderator/guides", "FAQ", "/moderator/faqs");

    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");
    /** Line breaks, tabs, Unicode spaces and control characters of a one-line text become one space. */
    private static final Pattern LINE_SPACES = Pattern.compile("[\\s\\p{Z}\\p{Cc}]+");
    /** Spaces inside a line of the body. */
    private static final Pattern BODY_SPACES = Pattern.compile("[\\t\\x0B\\f\\p{Zs}]+");
    private static final Pattern BODY_CONTROLS = Pattern.compile("[\\p{Cc}&&[^\\n]]+");
    private static final Pattern TRAILING_SPACES = Pattern.compile("(?m) +$");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    private final ModeratorKnowledgeRepository repository;
    private final KnowledgeIndexService index;
    private final HybridRetriever retriever;
    private final AssistantService assistant;
    private final AssistantLlm llm;
    private final KnowledgeSyncTrigger trigger;
    private final KnowledgePreviewLimiter previews;
    private final ActivityLogService activityLog;
    private final ObjectMapper json;
    private final Clock clock;

    public ModeratorKnowledgeService(ModeratorKnowledgeRepository repository, KnowledgeIndexService index,
                                     HybridRetriever retriever, AssistantService assistant, AssistantLlm llm,
                                     KnowledgeSyncTrigger trigger, KnowledgePreviewLimiter previews,
                                     ActivityLogService activityLog, ObjectMapper json, Clock clock) {
        this.repository = repository;
        this.index = index;
        this.retriever = retriever;
        this.assistant = assistant;
        this.llm = llm;
        this.trigger = trigger;
        this.previews = previews;
        this.activityLog = activityLog;
        this.json = json;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- status

    @Transactional(readOnly = true)
    public Status status(long moderatorId) {
        KnowledgeStatus s = index.status();
        Map<String, TypeRow> rows = new HashMap<>();
        for (TypeRow row : repository.typeCounts()) {
            rows.put(row.sourceType(), row);
        }
        List<TypeCount> types = TYPES.entrySet().stream().map(e -> {
            TypeRow row = rows.getOrDefault(e.getKey(), new TypeRow(e.getKey(), 0, 0, 0));
            return new TypeCount(e.getKey(), e.getValue(), row.documents(), row.active(),
                    row.documents() - row.active(), row.chunks());
        }).toList();
        return new Status(s.documents(), s.chunks(), s.embeddedChunks(), s.embeddingModel(), s.aiEmbeddings(),
                s.lastSyncAt(), s.lastError(), trigger.busy(), llm.aiEnabled(), llm.model(), types,
                previewsOf(moderatorId));
    }

    private Previews previewsOf(long moderatorId) {
        int used = previews.used(moderatorId);
        return new Previews(used, previews.perDay(), Math.max(0, previews.perDay() - used));
    }

    // ---------------------------------------------------------------- documents

    @Transactional(readOnly = true)
    public DocumentPage documents(String rawType, String rawStatus, String rawQ, Integer rawPage) {
        String type = type(rawType);
        String status = status(rawStatus);
        String q = rawQ == null ? "" : cutCodePoints(line(rawQ), Q_MAX);
        String like = q.isEmpty() ? null : "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        int page = page(rawPage);
        long total = repository.count(type, status, like);
        Map<Long, int[]> stats = indexStats();
        List<DocumentRow> items = repository.page(type, status, like, PAGE_SIZE, page * PAGE_SIZE).stream()
                .map(d -> row(d, stats)).toList();
        return new DocumentPage(items, page, PAGE_SIZE, total, type, status, q);
    }

    @Transactional(readOnly = true)
    public DocumentDetail document(long id) {
        Doc doc = repository.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        Map<Long, Passage> indexed = new LinkedHashMap<>();
        for (Passage p : index.engine().passages()) {
            if (p.documentId() == id) {
                indexed.put(p.chunkId(), p);
            }
        }
        List<PassageRow> passages = new ArrayList<>();
        int lastNo = -1;
        for (ChunkRow c : repository.chunks(id)) {
            Passage p = indexed.remove(c.id());
            String content = c.content() == null ? "" : c.content();
            passages.add(new PassageRow(c.id(), c.chunkNo(), c.heading(), content,
                    content.codePointCount(0, content.length()), p != null, p != null && p.vector() != null));
            lastNo = Math.max(lastNo, c.chunkNo());
        }
        // Passages the index holds but kb_chunks does not (an index built without writing the tables): shown too
        for (Passage p : indexed.values()) {
            String content = p.content() == null ? "" : p.content();
            passages.add(new PassageRow(p.chunkId(), ++lastNo, p.heading(), content,
                    content.codePointCount(0, content.length()), true, p.vector() != null));
        }
        String body = "MANUAL".equals(doc.sourceType()) ? repository.body(id) : null;
        return new DocumentDetail(row(doc, indexStats()), body, passages, limits());
    }

    static Limits limits() {
        return new Limits(TITLE_MAX, URL_MAX, BODY_MIN, BODY_MAX);
    }

    /** "Thêm tài liệu": a MANUAL document, ACTIVE at once; its passages are cut by the synchronisation after commit. */
    public Saved create(long moderatorId, DocumentRequest request) {
        Values v = validate(request);
        Instant now = now();
        long id = repository.insertManual(v.title(), v.sourceUrl(), v.body(), hash(v), moderatorId, now);
        activityLog.recordLog(moderatorId, CREATED, TARGET, id, null, logValues(v.title(), v.sourceUrl(), v.body(),
                "ACTIVE"), "Thêm tài liệu “" + v.title() + "” vào kho tri thức Trợ lý");
        trigger.afterCommit();
        return new Saved(row(repository.find(id).orElseThrow(), indexStats()), true);
    }

    /** "Sửa": title, source and text of a MANUAL document; the same values change nothing. */
    public Saved update(long moderatorId, long id, DocumentRequest request) {
        Doc doc = lockManual(id);
        Values v = validate(request);
        String oldBody = repository.body(id);
        if (v.title().equals(doc.title()) && v.sourceUrl().equals(doc.sourceUrl()) && v.body().equals(oldBody)) {
            return new Saved(row(doc, indexStats()), false);
        }
        repository.updateManual(id, v.title(), v.sourceUrl(), v.body(), hash(v), moderatorId, now());
        activityLog.recordLog(moderatorId, UPDATED, TARGET, id,
                logValues(doc.title(), doc.sourceUrl(), oldBody, doc.status()),
                logValues(v.title(), v.sourceUrl(), v.body(), doc.status()),
                "Sửa tài liệu “" + v.title() + "” trong kho tri thức Trợ lý");
        trigger.afterCommit();
        return new Saved(row(repository.find(id).orElseThrow(), indexStats()), true);
    }

    /** "Ẩn" / "Hiện": a HIDDEN document leaves the assistant's search at the next synchronisation (kept, not deleted). */
    public Saved setActive(long moderatorId, long id, Boolean active) {
        Doc doc = lockManual(id);
        if (active == null) {
            throw ApiException.invalid(ACTIVE_MISSING, Map.of("active", ACTIVE_MISSING));
        }
        String status = active ? "ACTIVE" : "HIDDEN";
        if (status.equals(doc.status())) {
            return new Saved(row(doc, indexStats()), false);
        }
        repository.setStatus(id, status, moderatorId, now());
        activityLog.recordLog(moderatorId, active ? SHOWN : HIDDEN, TARGET, id, Map.of("status", doc.status()),
                Map.of("status", status), (active ? "Hiện lại tài liệu “" : "Ẩn tài liệu “") + doc.title()
                        + (active ? "” trong kho tri thức Trợ lý" : "” khỏi kho tri thức Trợ lý"));
        trigger.afterCommit();
        return new Saved(row(repository.find(id).orElseThrow(), indexStats()), true);
    }

    /** "Xóa": the document and its passages are deleted (no undo; "Ẩn" keeps it). */
    public Deleted delete(long moderatorId, long id) {
        Doc doc = lockManual(id);
        String body = repository.body(id);
        repository.deleteManual(id);
        activityLog.recordLog(moderatorId, DELETED, TARGET, id,
                logValues(doc.title(), doc.sourceUrl(), body, doc.status()), null,
                "Xóa tài liệu “" + doc.title() + "” khỏi kho tri thức Trợ lý");
        trigger.afterCommit();
        return new Deleted(id, doc.title());
    }

    /** The MANUAL document locked for a change: 404 when gone, 409 for a GUIDE / FAQ mirror. */
    private Doc lockManual(long id) {
        Doc doc = repository.lock(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        if (!"MANUAL".equals(doc.sourceType())) {
            throw ApiException.conflict(MIRROR);
        }
        return doc;
    }

    /** "Đồng bộ ngay": runs now and answers its report (waits for a run in progress first). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SyncReport sync(long moderatorId) {
        SyncReport report = index.syncNow();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("documents", report.documents());
        values.put("chunks", report.chunks());
        values.put("embedded", report.embedded());
        values.put("added", report.added());
        values.put("changed", report.changed());
        values.put("removed", report.removed());
        values.put("millis", report.millis());
        if (report.error() != null) {
            values.put("error", report.error());
        }
        activityLog.recordLog(moderatorId, SYNCED, TARGET, null, null, values, "Đồng bộ kho tri thức Trợ lý: "
                + report.documents() + " tài liệu, " + report.chunks() + " đoạn" + (report.error() == null ? ""
                : " (có lỗi)"));
        return report;
    }

    // ---------------------------------------------------------------- "Thử hỏi"

    /**
     * The passages the assistant would read for {@code question}, with their measures, and with {@code generate} the
     * answer it would give (429 once the day's previews are used, only while the model is on).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TryResult tryQuestion(long moderatorId, TryRequest request) {
        String question = line(request == null ? null : request.question());
        int length = question.codePointCount(0, question.length());
        if (length < QUESTION_MIN || length > QUESTION_MAX) {
            throw ApiException.invalid(QUESTION_RULE, Map.of("question", QUESTION_RULE));
        }
        boolean generate = request.generate() != null && request.generate();
        if (generate && llm.aiEnabled() && !previews.tryTake(moderatorId)) {
            throw ApiException.tooManyRequests(String.format(PREVIEW_LIMIT, previews.perDay()));
        }
        long started = System.nanoTime();
        KnowledgeSearchEngine.Settings settings = retriever.settings(index.engine());
        KnowledgeSearchEngine.Outcome outcome = retriever.search(question, TRY_TOP_K);
        long latency = (System.nanoTime() - started) / 1_000_000;
        List<TryHit> hits = new ArrayList<>();
        int rank = 0;
        for (KnowledgeSearchEngine.Hit hit : outcome.hits()) {
            Passage p = hit.passage();
            hits.add(new TryHit(++rank, p.chunkId(), p.documentId(), p.sourceType(), p.title(), p.heading(),
                    cutCodePoints(p.content() == null ? "" : p.content().strip(), EXCERPT), p.sourceUrl(),
                    round(hit.score(), 5), hit.cosine() == null ? null : round(hit.cosine(), 4),
                    round(hit.coverage(), 4), hit.vectorRank(), hit.keywordRank(), hit.phrase()));
        }
        Message preview = null;
        Long previewMs = null;
        if (generate) {
            long previewStarted = System.nanoTime();
            preview = assistant.preview(question);
            previewMs = (System.nanoTime() - previewStarted) / 1_000_000;
        }
        return new TryResult(question, hits, outcome.confident(), outcome.mode(), round(outcome.bestCosine(), 4),
                round(outcome.bestCoverage(), 4), new Thresholds(settings.minVectorScore(),
                settings.minKeywordCoverage()), latency, preview, previewMs, previewsOf(moderatorId));
    }

    // ---------------------------------------------------------------- "Câu chưa trả lời được"

    @Transactional(readOnly = true)
    public GapPage gaps(String rawKind, String rawReviewed, Integer rawPage) {
        String kind = rawKind == null || rawKind.isBlank() ? "ALL" : rawKind.strip().toUpperCase(Locale.ROOT);
        String kindSql = switch (kind) {
            case "NOT_FOUND" -> ModeratorKnowledgeRepository.NOT_FOUND;
            case "DISLIKED" -> ModeratorKnowledgeRepository.DISLIKED;
            case "ALL" -> ModeratorKnowledgeRepository.NOT_FOUND + " OR " + ModeratorKnowledgeRepository.DISLIKED;
            default -> throw ApiException.badRequest(GAP_KIND_INVALID);
        };
        String reviewedText = rawReviewed == null || rawReviewed.isBlank() ? "false"
                : rawReviewed.strip().toLowerCase(Locale.ROOT);
        Boolean reviewed = switch (reviewedText) {
            case "false" -> Boolean.FALSE;
            case "true" -> Boolean.TRUE;
            case "all" -> null;
            default -> throw ApiException.badRequest(GAP_REVIEWED_INVALID);
        };
        int page = page(rawPage);
        Instant since = clock.instant().minus(Duration.ofDays(GAP_DAYS));
        long total = repository.countGaps(kindSql, reviewed, since);
        List<Gap> items = repository.gaps(kindSql, reviewed, since, PAGE_SIZE, page * PAGE_SIZE).stream()
                .map(this::gap).toList();
        long[] waiting = repository.waitingGaps(since);
        return new GapPage(items, page, PAGE_SIZE, total, kind, reviewedText, GAP_DAYS,
                new GapCounts(waiting[0], waiting[1], waiting[2]));
    }

    private Gap gap(GapRow row) {
        String question = row.question() == null ? null : PersonalNumbers.mask(row.question());
        String excerpt = row.content() == null ? "" : cutCodePoints(PersonalNumbers.mask(row.content().strip()), EXCERPT);
        return new Gap(row.id(), question, row.answerType(), row.feedback(), excerpt, citedTitles(row.citations()),
                row.createdAt(), row.reviewedAt() != null, row.reviewedAt());
    }

    /** Titles of the stored citations ({@code [{"n":1,"title":"…",…}]}) in their order, each once. */
    List<String> citedTitles(String citations) {
        if (citations == null || citations.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = json.readTree(citations);
            if (node == null || !node.isArray()) {
                return List.of();
            }
            TreeMap<Integer, List<String>> byN = new TreeMap<>();
            int order = 1000;
            for (JsonNode c : node) {
                String title = c.path("title").asText("").strip();
                if (!title.isEmpty()) {
                    int n = c.path("n").canConvertToInt() ? c.path("n").asInt() : order++;
                    byN.computeIfAbsent(n, k -> new ArrayList<>()).add(title);
                }
            }
            Set<String> titles = new LinkedHashSet<>();
            byN.values().forEach(titles::addAll);
            return List.copyOf(titles);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** "Đánh dấu đã xử lý" / "Bỏ đánh dấu" of a gap. */
    public Reviewed review(long moderatorId, long messageId, Boolean reviewed) {
        if (reviewed == null) {
            throw ApiException.invalid(REVIEWED_MISSING, Map.of("reviewed", REVIEWED_MISSING));
        }
        Instant before = repository.lockGap(messageId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, GAP_NOT_FOUND))[0];
        if (reviewed == (before != null)) {
            return new Reviewed(messageId, reviewed, before, false);
        }
        Instant at = reviewed ? now() : null;
        repository.setReviewed(messageId, at, reviewed ? moderatorId : null);
        return new Reviewed(messageId, reviewed, at, true);
    }

    // ---------------------------------------------------------------- helpers

    private record Values(String title, String sourceUrl, String body) {
    }

    /** Every field checked, all problems answered at once in {@code fields}. */
    static Values validate(DocumentRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        String title = line(request == null ? null : request.title());
        int titleLength = title.codePointCount(0, title.length());
        if (titleLength == 0) {
            errors.put("title", TITLE_EMPTY);
        } else if (titleLength > TITLE_MAX) {
            errors.put("title", TITLE_LONG);
        }
        String url = request == null || request.sourceUrl() == null ? "" : request.sourceUrl().strip();
        if (url.isEmpty()) {
            errors.put("sourceUrl", URL_EMPTY);
        } else if (url.length() > URL_MAX) {
            errors.put("sourceUrl", URL_LONG);
        } else if (!isWebAddress(url)) {
            errors.put("sourceUrl", URL_INVALID);
        }
        String body = body(request == null ? null : request.body());
        int bodyLength = body.codePointCount(0, body.length());
        if (bodyLength == 0) {
            errors.put("body", BODY_EMPTY);
        } else if (bodyLength < BODY_MIN) {
            errors.put("body", BODY_SHORT);
        } else if (bodyLength > BODY_MAX) {
            errors.put("body", BODY_LONG);
        }
        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        return new Values(title, url, body);
    }

    /** One line as stored: NFC, invisible characters dropped, runs of spaces and line breaks made one space. */
    static String line(String raw) {
        if (raw == null) {
            return "";
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC);
        return LINE_SPACES.matcher(INVISIBLE.matcher(text).replaceAll("")).replaceAll(" ").strip();
    }

    /**
     * A document's text as stored: NFC, line breaks as "\n", invisible and control characters dropped, tabs and
     * Unicode spaces made one space, spaces at line ends dropped, at most one blank line in a row, no blank start or
     * end.
     */
    static String body(String raw) {
        if (raw == null) {
            return "";
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC)
                .replace("\r\n", "\n").replace('\r', '\n').replace(' ', '\n').replace(' ', '\n');
        text = INVISIBLE.matcher(text).replaceAll("");
        text = BODY_SPACES.matcher(text).replaceAll(" ");
        text = BODY_CONTROLS.matcher(text).replaceAll("");
        text = TRAILING_SPACES.matcher(text).replaceAll("");
        text = BLANK_LINES.matcher(text).replaceAll("\n\n");
        return text.strip();
    }

    /** An absolute http(s) address with a host, without spaces. */
    static boolean isWebAddress(String url) {
        if (url.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            return false;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return (scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null
                    && !uri.getHost().isBlank();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static String hash(Values v) {
        return KnowledgeText.sha256(v.title() + "\n" + v.sourceUrl() + "\n" + v.body());
    }

    private static Map<String, Object> logValues(String title, String sourceUrl, String body, String status) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("title", title);
        values.put("sourceUrl", sourceUrl);
        values.put("bodyLength", body == null ? 0 : body.codePointCount(0, body.length()));
        values.put("bodyHash", body == null ? null : KnowledgeText.sha256(body).substring(0, 16));
        values.put("status", status);
        return values;
    }

    /** documentId → {passages in the index, of them with a vector}. */
    private Map<Long, int[]> indexStats() {
        Map<Long, int[]> stats = new HashMap<>();
        for (Passage p : index.engine().passages()) {
            int[] s = stats.computeIfAbsent(p.documentId(), k -> new int[2]);
            s[0]++;
            if (p.vector() != null) {
                s[1]++;
            }
        }
        return stats;
    }

    private static DocumentRow row(Doc d, Map<Long, int[]> stats) {
        int[] s = stats.getOrDefault(d.id(), new int[2]);
        boolean manual = "MANUAL".equals(d.sourceType());
        // passages stored, or those of the index when it was built without writing kb_chunks
        return new DocumentRow(d.id(), d.sourceType(), d.sourceId(), d.title(), d.sourceUrl(), d.status(), manual,
                MANAGE.get(d.sourceType()), Math.max(d.chunks(), s[0]), s[0], s[1], manual ? d.bodyLength() : null,
                manual ? d.updatedBy() : null, d.createdAt(), d.updatedAt());
    }

    private static String type(String raw) {
        if (raw == null || raw.isBlank() || raw.strip().equalsIgnoreCase("ALL")) {
            return null;
        }
        String type = raw.strip().toUpperCase(Locale.ROOT);
        if (!TYPES.containsKey(type)) {
            throw ApiException.badRequest(TYPE_INVALID);
        }
        return type;
    }

    private static String status(String raw) {
        if (raw == null || raw.isBlank() || raw.strip().equalsIgnoreCase("ALL")) {
            return null;
        }
        String status = raw.strip().toUpperCase(Locale.ROOT);
        if (!status.equals("ACTIVE") && !status.equals("HIDDEN")) {
            throw ApiException.badRequest(STATUS_INVALID);
        }
        return status;
    }

    static int page(Integer raw) {
        return raw == null ? 0 : Math.max(0, Math.min(raw, MAX_PAGE));
    }

    /** At most {@code max} characters (code points), "…" when cut. */
    static String cutCodePoints(String text, int max) {
        if (text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        int end = text.offsetByCodePoints(0, max - 1);
        return text.substring(0, end).stripTrailing() + "…";
    }

    private static double round(double value, int digits) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0;
        }
        double scale = Math.pow(10, digits);
        return Math.round(value * scale) / scale;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
