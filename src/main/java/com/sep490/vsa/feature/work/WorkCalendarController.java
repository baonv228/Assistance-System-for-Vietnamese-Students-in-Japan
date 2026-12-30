package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8): the Member's download {@code GET /api/me/work/calendar.ics}
 * (a Member API like WorkController: guests 401, staff 403, {@code app.work.enabled} 404 WMSG-00). The private link for
 * calendar applications was removed (user decision 22/12/2026): {@code /api/me/work/calendar-feed} and every
 * {@code /api/work-calendar/{token}.ics} made before answer 404.
 */
@RestController
public class WorkCalendarController {

    private static final Logger log = LoggerFactory.getLogger(WorkCalendarController.class);
    static final MediaType CALENDAR = new MediaType("text", "calendar", StandardCharsets.UTF_8);
    static final String PRIVATE = "no-store, private";

    private final AtomicBoolean notMigratedLogged = new AtomicBoolean();
    /** {@code app.work.enabled}; not final so a test can turn the module off without a new context. */
    private boolean enabled;
    private final WorkCalendarService service;

    public WorkCalendarController(@Value("${app.work.enabled:true}") boolean enabled, WorkCalendarService service) {
        this.enabled = enabled;
        this.service = service;
    }

    @GetMapping("/api/me/work/calendar.ics")
    public ResponseEntity<byte[]> download(@RequestParam(required = false) String from,
                                           @RequestParam(required = false) String to,
                                           @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        byte[] body = service.download(me, from, to);
        return ResponseEntity.ok()
                .contentType(CALENDAR)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + WorkCalendarService.FILE_NAME + "\"")
                .header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(body);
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
            log.warn("Part-time work calendar: {} does not exist in this database; apply every migration up to "
                    + "V48 (work_books_and_work_rules) with Flyway", missing);
        }
        return workError(WorkException.notMigrated());
    }

    private void on() {
        if (!enabled) {
            throw WorkException.featureOff();
        }
    }
}
