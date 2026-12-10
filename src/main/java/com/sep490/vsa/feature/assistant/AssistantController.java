package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.AssistantDtos.AskRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.AskResult;
import com.sep490.vsa.feature.assistant.AssistantDtos.Conversation;
import com.sep490.vsa.feature.assistant.AssistantDtos.ConversationPage;
import com.sep490.vsa.feature.assistant.AssistantDtos.DocumentRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.FeedbackRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.FeedbackResult;
import com.sep490.vsa.feature.assistant.AssistantDtos.Overview;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** Trợ lý Senpai for Members (role USER, ACTIVE: {@code PageAccess.MEMBER_API}, checked again by the service). */
@RestController
@RequestMapping("/api/me/assistant")
public class AssistantController {

    private final AssistantService service;

    public AssistantController(AssistantService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    public ApiResponse<Overview> overview(@AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("Trợ lý Senpai", service.overview(me));
    }

    @GetMapping("/conversations")
    public ApiResponse<ConversationPage> conversations(@AuthenticationPrincipal AppUserPrincipal me,
                                                       @RequestParam(defaultValue = "0") int page) {
        return ApiResponse.ok("Cuộc trò chuyện", service.conversations(me, page));
    }

    @GetMapping("/conversations/{id:\\d+}")
    public ApiResponse<Conversation> conversation(@AuthenticationPrincipal AppUserPrincipal me,
                                                  @PathVariable long id) {
        return ApiResponse.ok("Cuộc trò chuyện", service.conversation(me, id));
    }

    @DeleteMapping("/conversations/{id:\\d+}")
    public ApiResponse<Void> deleteConversation(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable long id) {
        service.deleteConversation(me, id);
        return ApiResponse.ok("Đã xóa cuộc trò chuyện.", null);
    }

    @PostMapping(value = "/ask", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<AskResult> ask(@AuthenticationPrincipal AppUserPrincipal me,
                                      @RequestBody(required = false) AskRequest request) {
        return ApiResponse.ok("Trợ lý đã trả lời.", service.ask(me, request));
    }

    @PostMapping(value = "/messages/{id:\\d+}/feedback", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<FeedbackResult> feedback(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable long id,
                                                @RequestBody(required = false) FeedbackRequest request) {
        return ApiResponse.ok("Cảm ơn bạn đã đánh giá.", service.feedback(me, id, request));
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AskResult> document(@AuthenticationPrincipal AppUserPrincipal me,
                                           @RequestPart(value = "request", required = false) DocumentRequest request,
                                           @RequestPart(value = "photos", required = false) List<MultipartFile> photos) {
        return ApiResponse.ok("Trợ lý đã đọc giấy tờ.", service.readDocument(me, request, photos));
    }
}
