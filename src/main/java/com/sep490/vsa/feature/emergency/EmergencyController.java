package com.sep490.vsa.feature.emergency;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.feature.emergency.EmergencyDtos.PublicList;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * The numbers of the "Khẩn cấp" page, for everyone (guests, Members, staff; {@code GET /api/**} is public). Browsers
 * and proxies may keep the answer {@link #CACHE} (the page's service worker also keeps the last answer for offline
 * use), so an Admin's change reaches everyone within that time.
 */
@RestController
public class EmergencyController {

    static final Duration CACHE = Duration.ofMinutes(5);

    private final EmergencyService service;

    public EmergencyController(EmergencyService service) {
        this.service = service;
    }

    @GetMapping("/api/emergency-contacts")
    public ResponseEntity<ApiResponse<PublicList>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(CACHE).cachePublic())
                .body(ApiResponse.ok("Danh sách số khẩn cấp", service.publicList()));
    }
}
