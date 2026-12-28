package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.AiHint;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.ApproveRequest;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.Author;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.Detail;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.File;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.HeldPage;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.Item;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.RefuseRequest;
import com.sep490.vsa.feature.moderation.hold.HeldQueueRepository.Row;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * "Chờ duyệt" for Moderators: the content held because of a suspicious word, and the decision about it.
 * <p>
 * A decision locks the content first (a comment: its post, then the comment), then the hold, then the author's users
 * row, the order of every other action on that content; so two Moderators at once, or a Moderator and the author who
 * edits or deletes, run one after the other and the second one hears {@link #CHANGED}. It is about the version the
 * Moderator read ({@code version}): nothing they did not see is ever published.
 */
@Service
public class HeldDecisionService {

    static final String NOT_FOUND = "Không tìm thấy nội dung này.";
    static final String CHANGED = "Nội dung này vừa được sửa hoặc đã được xử lý.";
    static final String NO_REASON = "Hãy chọn lý do từ chối.";
    static final String OWN = "Bạn không thể duyệt nội dung của chính mình.";
    /** "cần chốt" */
    static final List<String> REASONS = List.of("Quảng cáo hoặc mời gọi", "Có dấu hiệu lừa đảo",
            "Hướng dẫn hoặc cổ vũ việc bị cấm", "Nội dung không phù hợp với cộng đồng");
    static final int NOTE_MAX = 200;

    static final int PAGE_SIZE = 10;
    private static final int LAST_PAGE = 199;
    private static final int EXCERPT = 200;
    /** "Đã xử lý" goes back this far. */
    static final Duration DONE_DAYS = Duration.ofDays(30);
    private static final Set<String> KINDS = Set.of("POST", "QA", "ANSWER", "COMMENT", "REVIEW", "EVENT_REVIEW");

    private final ModerationSchema schema;
    private final HeldQueueRepository queue;
    private final HoldRepository holds;
    private final HoldGate gate;
    private final HeldLog heldLog;
    private final List<HeldContent> contents;
    private final Clock clock;
    private final String mediaBaseUrl;

    public HeldDecisionService(ModerationSchema schema, HeldQueueRepository queue, HoldRepository holds, HoldGate gate,
                               HeldLog heldLog, List<HeldContent> contents, Clock clock,
                               @Value("${app.media.public-base-url:/media/}") String mediaBaseUrl) {
        this.schema = schema;
        this.queue = queue;
        this.holds = holds;
        this.gate = gate;
        this.heldLog = heldLog;
        this.contents = contents;
        this.clock = clock;
        this.mediaBaseUrl = mediaBaseUrl;
    }

    // ---------------------------------------------------------------- reading

    /** @param tab DONE, or WAITING for anything else; an unknown {@code kind} shows every kind */
    @Transactional(readOnly = true)
    public HeldPage list(String tab, String kind, int page) {
        int p = Math.max(0, Math.min(page, LAST_PAGE));
        if (!schema.ready()) {
            return new HeldPage(false, List.of(), p, PAGE_SIZE, 0, 0);
        }
        String only = kind != null && KINDS.contains(kind) ? kind : null;
        long waiting = queue.countWaiting(null);
        List<Row> rows;
        long total;
        if ("DONE".equals(tab)) {
            Instant since = clock.instant().minus(DONE_DAYS);
            rows = queue.done(since, only, p * PAGE_SIZE, PAGE_SIZE);
            total = queue.countDone(since, only);
        } else {
            rows = queue.waiting(only, p * PAGE_SIZE, PAGE_SIZE);
            total = only == null ? waiting : queue.countWaiting(only);
        }
        return new HeldPage(true, rows.stream().map(HeldDecisionService::item).toList(), p, PAGE_SIZE, total, waiting);
    }

    @Transactional(readOnly = true)
    public Detail detail(long holdId) {
        Row row = find(holdId);
        Hold hold = row.hold();
        Item i = item(row);
        // A Moderator may open the files while the hold is open (MediaAccess); afterwards only published ones
        List<File> media = hold.open() || "PUBLISHED".equals(row.status())
                ? queue.files(hold).stream().map(f -> new File(f.id(), f.type(), mediaBaseUrl + f.storageKey())).toList()
                : List.of();
        return new Detail(i.id(), i.kind(), i.title(), i.excerpt(), i.keyword(), i.why(), i.authorName(), i.heldAt(),
                i.files(), i.edited(), i.ai(), i.result(), i.decidedBy(), i.decidedAt(), i.reason(), readText(row),
                row.context(), media,
                new Author(row.authorId(), row.authorName(), row.joinedAt(),
                        queue.refusedBefore(row.authorId(), hold.id())), REASONS, hold.version());
    }

    /**
     * The hold and its content. 409 when it was closed meanwhile: a newer version of the content, a removal, a pin
     * rejected or places merged. 404 when there is no such hold or its content was deleted by its author.
     */
    private Row find(long holdId) {
        Optional<Row> row = schema.ready() ? queue.find(holdId) : Optional.empty();
        if (row.filter(r -> !Hold.CLOSED.equals(r.hold().state())).isPresent()) {
            return row.get();
        }
        if (row.isPresent() || schema.ready() && holds.droppedByModerator(holdId)) {
            throw changed();
        }
        throw new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND);
    }

    private static Item item(Row row) {
        Hold h = row.hold();
        boolean decided = !h.open();
        String decidedBy = !decided ? null : h.decidedBy() == null ? "AI" : row.moderator();
        return new Item(h.id(), row.kind(), row.about(), excerpt(readText(row)), h.keyword(), h.why(),
                row.authorName(), h.createdAt(), row.files(), row.edited(),
                h.ai() == null ? null : new AiHint(h.ai().decision(), h.ai().note()), decided ? h.state() : null,
                decidedBy, h.decidedAt(), h.reason());
    }

    /**
     * The text the hold is about. Once decided, what the author wrote afterwards is not shown under the old decision:
     * empty.
     */
    private static String readText(Row row) {
        return row.hold().open() || HoldGate.unchanged(row.hold(), row.texts()) ? row.text() : "";
    }

    private static String excerpt(String text) {
        String flat = text.strip().replaceAll("\\s+", " ");
        if (flat.codePointCount(0, flat.length()) <= EXCERPT) {
            return flat;
        }
        return flat.substring(0, flat.offsetByCodePoints(0, EXCERPT)).stripTrailing() + "…";
    }

    // ---------------------------------------------------------------- deciding

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void approve(AppUserPrincipal me, long holdId, ApproveRequest request) {
        Waiting w = lock(me, holdId, request == null ? null : request.version());
        holds.decide(w.hold(), me.id(), w.hold().ai(), null, clock.instant());
        w.content().publish(w.item(), w.hold().announced());
        heldLog.record(me.id(), w.item(), w.hold(), null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void refuse(AppUserPrincipal me, long holdId, RefuseRequest request) {
        String chosen = request == null || request.reason() == null ? "" : request.reason().strip();
        if (!REASONS.contains(chosen)) {
            throw ApiException.badRequest(NO_REASON);
        }
        String note = request.note() == null ? "" : request.note().strip().replaceAll("\\s+", " ");
        if (note.codePointCount(0, note.length()) > NOTE_MAX) {
            throw ApiException.badRequest("Ghi chú tối đa " + NOTE_MAX + " ký tự.");
        }
        String reason = note.isEmpty() ? chosen : chosen + ": " + note;
        Waiting w = lock(me, holdId, request.version());
        holds.decide(w.hold(), me.id(), w.hold().ai(), reason, clock.instant());
        w.content().refuse(w.item(), RefusalText.why(w.hold(), chosen, note));
        heldLog.record(me.id(), w.item(), w.hold(), reason);
    }

    private record Waiting(HeldContent content, HeldItem item, Hold hold) {
    }

    /**
     * The content and its hold, locked in that order; 404 and 409 as {@link #find}, 400 the Moderator's own content
     * (written while they were a Member), 409 also when it is no longer what they read.
     */
    private Waiting lock(AppUserPrincipal me, long holdId, String version) {
        Hold seen = find(holdId).hold();
        for (HeldContent content : contents) {
            HeldItem item = content.type().equals(seen.type()) ? content.find(seen.targetId(), true).orElse(null) : null;
            if (item == null) {
                continue;
            }
            if (item.authorId() == me.id()) {
                throw ApiException.badRequest(OWN);
            }
            Hold hold = holds.lock(holdId).orElseThrow(HeldDecisionService::changed);
            if (!hold.waitsForModerator() || !hold.version().equals(version) || !item.waiting() || !item.live()
                    || !item.filesPassed() || !HoldGate.unchanged(hold, item.texts())
                    || gate.refusal(item.fileIds(), item.texts()).isPresent()) {
                throw changed();
            }
            // Points and notifications come next: an Admin lock or "Xóa tài khoản" running now is waited for and seen
            boolean paid = !HoldGate.COMMENT.equals(hold.type());
            if (!"ACTIVE".equals(holds.lockAuthor(item.authorId(), paid).orElse(null))) {
                throw changed();
            }
            return new Waiting(content, item, hold);
        }
        throw changed();
    }

    private static ApiException changed() {
        return ApiException.conflict(CHANGED);
    }
}
