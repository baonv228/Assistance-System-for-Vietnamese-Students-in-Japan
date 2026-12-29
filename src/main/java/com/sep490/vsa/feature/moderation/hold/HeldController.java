package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.ApproveRequest;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.Detail;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.HeldPage;
import com.sep490.vsa.feature.moderation.hold.HeldDtos.RefuseRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** "Chờ duyệt" ({@code /moderator/held}): content held because of a suspicious word. Moderators only (SecurityConfig). */
@RestController
@RequestMapping("/api/moderator/held")
public class HeldController {

    private final HeldDecisionService service;

    public HeldController(HeldDecisionService service) {
        this.service = service;
    }

    /** {@code tab} WAITING (longest waiting first) or DONE (last 30 days, latest first); pages from 0, 10 a page. */
    @GetMapping
    public ApiResponse<HeldPage> list(@RequestParam(defaultValue = "WAITING") String tab,
                                      @RequestParam(required = false) String kind,
                                      @RequestParam(defaultValue = "0") int page) {
        return ApiResponse.ok("OK", service.list(tab, kind, page));
    }

    @GetMapping("/{id:\\d+}")
    public ApiResponse<Detail> detail(@PathVariable long id) {
        return ApiResponse.ok("OK", service.detail(id));
    }

    @PostMapping("/{id:\\d+}/approve")
    public ApiResponse<Void> approve(@PathVariable long id, @RequestBody(required = false) ApproveRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        service.approve(me, id, request);
        return ApiResponse.ok("Đã duyệt. Nội dung đã được đăng.", null);
    }

    @PostMapping("/{id:\\d+}/refuse")
    public ApiResponse<Void> refuse(@PathVariable long id, @RequestBody(required = false) RefuseRequest request,
                                    @AuthenticationPrincipal AppUserPrincipal me) {
        service.refuse(me, id, request);
        return ApiResponse.ok("Đã từ chối. Tác giả đã được báo lý do.", null);
    }
}
