package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.work.WorkSettingsDtos.Settings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Cài đặt" of "Sổ làm thêm" (contract §8): {@code GET|PUT /api/me/work/settings}. A Member API like WorkController
 * (PageAccess.MEMBER_API: guests 401, staff 403 MSG18; MemberGuard checks again), off with {@code app.work.enabled}
 * (404 WMSG-00), 503 WMSG-11 on a database without the migrations of the module.
 */
@RestController
@RequestMapping("/api/me/work/settings")
public class WorkSettingsController {

    private static final Logger log = LoggerFactory.getLogger(WorkSettingsController.class);

    private final AtomicBoolean notMigratedLogged = new AtomicBoolean();
    /** {@code app.work.enabled}; not final so a test can turn the module off without a new context. */
    private boolean enabled;
    private final WorkSettingsService service;

    public WorkSettingsController(@Value("${app.work.enabled:true}") boolean enabled, WorkSettingsService service) {
        this.enabled = enabled;
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Settings> get(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", service.get(me));
    }

    @PutMapping
    public ApiResponse<Settings> update(@RequestBody(required = false) JsonNode body,
                                        @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        Settings settings = service.update(me, body);
        return ApiResponse.ok(settings.alertsEnabled() ? "Đã bật nhắc trên chuông thông báo."
                : "Đã tắt nhắc trên chuông thông báo.", settings);
    }

    @ExceptionHandler(WorkException.class)
    public ResponseEntity<ApiResponse<Object>> workError(WorkException ex) {
        return ResponseEntity.status(ex.getStatus()).body(ApiResponse.fail(ex.getMessage(), ex.getData()));
    }

    /** A table or column of the module is missing (V32–V48): 503 WMSG-11, one WARN per start; any other SQL error stays a 500. */
    @ExceptionHandler(BadSqlGrammarException.class)
    public ResponseEntity<ApiResponse<Object>> sqlError(BadSqlGrammarException ex) {
        String missing = WorkSqlErrors.missingPart(ex);
        if (missing == null) {
            throw ex;
        }
        if (notMigratedLogged.compareAndSet(false, true)) {
            log.warn("Part-time work settings (/api/me/work/settings): {} does not exist in this database; "
                    + "apply every migration up to V48 (work_books_and_work_rules) with Flyway", missing);
        }
        return workError(WorkException.notMigrated());
    }

    private void on() {
        if (!enabled) {
            throw WorkException.featureOff();
        }
    }
}
