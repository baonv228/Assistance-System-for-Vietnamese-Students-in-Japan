package com.sep490.vsa.feature.assistant.moderation;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndex.SyncReport;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Deleted;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentDetail;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentPage;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.DocumentRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.GapPage;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.ReviewRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Reviewed;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Saved;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.Status;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.StatusRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TryRequest;
import com.sep490.vsa.feature.assistant.moderation.ModeratorKnowledgeDtos.TryResult;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Kho tri thức Trợ lý" (page {@code /moderator/knowledge}); {@code /api/moderator/**} needs the MODERATOR role
 * (SecurityConfig) and an ACTIVE account (SessionUserRefreshFilter ends the session of a locked one).
 */
@RestController
@RequestMapping("/api/moderator/knowledge")
public class ModeratorKnowledgeController {

    private final ModeratorKnowledgeService service;

    public ModeratorKnowledgeController(ModeratorKnowledgeService service) {
        this.service = service;
    }

    @GetMapping("/status")
    public ApiResponse<Status> status(@AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("OK", service.status(me.id()));
    }

    @GetMapping("/documents")
    public ApiResponse<DocumentPage> documents(@RequestParam(required = false) String type,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(required = false) String q,
                                               @RequestParam(required = false) Integer page) {
        return ApiResponse.ok("OK", service.documents(type, status, q, page));
    }

    @GetMapping("/documents/{id:\\d+}")
    public ApiResponse<DocumentDetail> document(@PathVariable long id) {
        return ApiResponse.ok("OK", service.document(id));
    }

    @PostMapping("/documents")
    public ApiResponse<Saved> create(@RequestBody(required = false) DocumentRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.create(me.id(), request);
        return ApiResponse.ok("Đã thêm tài liệu “" + saved.document().title() + "”. Trợ lý dùng được sau khi đồng bộ"
                + " xong (thường trong vài giây).", saved);
    }

    @PutMapping("/documents/{id:\\d+}")
    public ApiResponse<Saved> update(@PathVariable long id, @RequestBody(required = false) DocumentRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.update(me.id(), id, request);
        return ApiResponse.ok(saved.changed() ? "Đã lưu tài liệu “" + saved.document().title() + "”."
                : "Không có thay đổi nào.", saved);
    }

    @PutMapping("/documents/{id:\\d+}/status")
    public ApiResponse<Saved> status(@PathVariable long id, @RequestBody(required = false) StatusRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.setActive(me.id(), id, request == null ? null : request.active());
        String title = saved.document().title();
        String message = !saved.changed() ? "Không có thay đổi nào."
                : "ACTIVE".equals(saved.document().status()) ? "Đã hiện lại tài liệu “" + title + "”."
                : "Đã ẩn tài liệu “" + title + "”. Trợ lý không dùng tài liệu này nữa.";
        return ApiResponse.ok(message, saved);
    }

    @DeleteMapping("/documents/{id:\\d+}")
    public ApiResponse<Deleted> delete(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        Deleted deleted = service.delete(me.id(), id);
        return ApiResponse.ok("Đã xóa tài liệu “" + deleted.title() + "”.", deleted);
    }

    @PostMapping("/sync")
    public ApiResponse<SyncReport> sync(@AuthenticationPrincipal AppUserPrincipal me) {
        SyncReport report = service.sync(me.id());
        return ApiResponse.ok(report.error() == null ? "Đã đồng bộ kho tri thức."
                : "Đã đồng bộ nhưng có lỗi: " + report.error(), report);
    }

    @PostMapping("/try")
    public ApiResponse<TryResult> tryQuestion(@RequestBody(required = false) TryRequest request,
                                              @AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("OK", service.tryQuestion(me.id(), request));
    }

    @GetMapping("/gaps")
    public ApiResponse<GapPage> gaps(@RequestParam(required = false) String kind,
                                     @RequestParam(required = false) String reviewed,
                                     @RequestParam(required = false) Integer page) {
        return ApiResponse.ok("OK", service.gaps(kind, reviewed, page));
    }

    @PostMapping("/gaps/{messageId:\\d+}/reviewed")
    public ApiResponse<Reviewed> review(@PathVariable long messageId,
                                        @RequestBody(required = false) ReviewRequest request,
                                        @AuthenticationPrincipal AppUserPrincipal me) {
        Reviewed reviewed = service.review(me.id(), messageId, request == null ? null : request.reviewed());
        String message = !reviewed.changed() ? "Không có thay đổi nào."
                : reviewed.reviewed() ? "Đã đánh dấu đã xử lý." : "Đã bỏ đánh dấu đã xử lý.";
        return ApiResponse.ok(message, reviewed);
    }
}
