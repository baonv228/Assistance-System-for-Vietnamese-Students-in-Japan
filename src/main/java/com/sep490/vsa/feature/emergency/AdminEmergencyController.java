package com.sep490.vsa.feature.emergency;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.emergency.EmergencyDtos.ActiveRequest;
import com.sep490.vsa.feature.emergency.EmergencyDtos.AdminContact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.AdminList;
import com.sep490.vsa.feature.emergency.EmergencyDtos.OrderRequest;
import com.sep490.vsa.feature.emergency.EmergencyDtos.OrderResult;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Saved;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Write;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Số khẩn cấp" of the Admin ({@code /admin/emergency}); {@code /api/admin/**} needs role ADMIN. */
@RestController
@RequestMapping("/api/admin/emergency-contacts")
public class AdminEmergencyController {

    private final EmergencyService service;

    public AdminEmergencyController(EmergencyService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<AdminList> list() {
        return ApiResponse.ok("Danh sách số khẩn cấp", service.adminList());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminContact> create(@RequestBody(required = false) Write body,
                                            @AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("Đã thêm số khẩn cấp.", service.create(body, me));
    }

    @PutMapping("/{id}")
    public ApiResponse<Saved> update(@PathVariable long id, @RequestBody(required = false) Write body,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.update(id, body, me);
        return ApiResponse.ok(saved.changed() ? "Đã lưu số khẩn cấp." : EmergencyService.NO_CHANGE, saved);
    }

    @PutMapping("/{id}/active")
    public ApiResponse<Saved> setActive(@PathVariable long id, @RequestBody(required = false) ActiveRequest body,
                                        @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.setActive(id, body == null ? null : body.active(), me);
        String message = !saved.changed() ? EmergencyService.NO_CHANGE
                : saved.contact().active() ? "Số này đã hiện trên trang Khẩn cấp."
                : "Số này đã được ẩn khỏi trang Khẩn cấp.";
        return ApiResponse.ok(message, saved);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        service.delete(id, me);
        return ApiResponse.ok("Đã xóa số khẩn cấp.", null);
    }

    @PutMapping("/order")
    public ApiResponse<OrderResult> reorder(@RequestBody(required = false) OrderRequest body,
                                            @AuthenticationPrincipal AppUserPrincipal me) {
        OrderResult result = service.reorder(body, me);
        return ApiResponse.ok(result.changed() ? "Đã lưu thứ tự." : EmergencyService.NO_CHANGE, result);
    }
}
