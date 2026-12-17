package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.work.WorkCalendarService.FeedAnswer;
import com.sep490.vsa.feature.work.WorkSettingsDtos.FeedCreated;
import com.sep490.vsa.feature.work.WorkSettingsDtos.FeedOff;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8): the Member's download {@code GET /api/me/work/calendar.ics}
 * and private link {@code POST|DELETE /api/me/work/calendar-feed} (Member APIs like WorkController: guests 401, staff
 * 403, {@code app.work.enabled} 404 WMSG-00), and the link itself, {@code GET /api/work-calendar/{token}.ics}: public
 * (GET /api/** needs no session; a calendar application has none), answered in plain text when it does not work. No
 * line of this class logs the address of a request (it holds the token).
 */
@RestController
public class WorkCalendarController {

    private static final Logger log = LoggerFactory.getLogger(WorkCalendarController.class);
    static final MediaType CALENDAR = new MediaType("text", "calendar", StandardCharsets.UTF_8);
    static final MediaType TEXT = new MediaType("text", "plain", StandardCharsets.UTF_8);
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

    @PostMapping("/api/me/work/calendar-feed")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeedCreated> createFeed(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        // scheme, host, port and context path of this request (behind a proxy: what Tomcat read from X-Forwarded-*)
        String requestBase = ServletUriComponentsBuilder.fromCurrentContextPath().replaceQuery(null).build()
                .toUriString();
        return ApiResponse.ok("Đã tạo đường dẫn lịch. Hãy sao chép ngay: đường dẫn chỉ hiện một lần.",
                service.createFeed(me, requestBase));
    }

    @DeleteMapping("/api/me/work/calendar-feed")
    public ApiResponse<FeedOff> revokeFeed(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã tắt đường dẫn lịch.", service.revokeFeed(me));
    }

    /** The private link: the calendar, or 404 WMSG-17 / 429 as plain text; never cached, never indexed. */
    @GetMapping("/api/work-calendar/{file}")
    public ResponseEntity<byte[]> feed(@PathVariable String file) {
        if (!enabled) {
            return text(HttpStatus.NOT_FOUND, WorkCalendarService.LINK_GONE);
        }
        FeedAnswer answer = service.feed(file);
        return switch (answer.kind()) {
            case OK -> privateHeaders(ResponseEntity.ok()).contentType(CALENDAR).body(answer.body());
            case BUSY -> privateHeaders(ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS))
                    .header(HttpHeaders.RETRY_AFTER, "60").contentType(TEXT)
                    .body(WorkCalendarService.TOO_MANY.getBytes(StandardCharsets.UTF_8));
            case GONE -> text(HttpStatus.NOT_FOUND, WorkCalendarService.LINK_GONE);
        };
    }

    @ExceptionHandler(WorkException.class)
    public ResponseEntity<ApiResponse<Object>> workError(WorkException ex) {
        return ResponseEntity.status(ex.getStatus()).body(ApiResponse.fail(ex.getMessage(), ex.getData()));
    }

    /**
     * A table or column of V32–V34 is missing: 503 WMSG-11 (plain text on the public link), one WARN per start; any
     * other SQL error stays a 500.
     */
    @ExceptionHandler(BadSqlGrammarException.class)
    public ResponseEntity<?> sqlError(BadSqlGrammarException ex, HttpServletRequest request) {
        String missing = WorkSqlErrors.missingPart(ex);
        if (missing == null) {
            throw ex;
        }
        if (notMigratedLogged.compareAndSet(false, true)) {
            log.warn("Part-time work calendar: {} does not exist in this database; apply V32–V34 (part_time_work) "
                    + "with Flyway", missing);
        }
        if (request.getRequestURI().startsWith(WorkCalendarService.FEED_PATH)) {
            return text(HttpStatus.SERVICE_UNAVAILABLE, WorkException.NOT_MIGRATED);
        }
        return workError(WorkException.notMigrated());
    }

    private static ResponseEntity<byte[]> text(HttpStatus status, String message) {
        return privateHeaders(ResponseEntity.status(status)).contentType(TEXT)
                .body(message.getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity.BodyBuilder privateHeaders(ResponseEntity.BodyBuilder builder) {
        return builder.header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer");
    }

    private void on() {
        if (!enabled) {
            throw WorkException.featureOff();
        }
    }
}
