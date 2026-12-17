package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.work.WorkDtos.CheckResult;
import com.sep490.vsa.feature.work.WorkDtos.CopyApplied;
import com.sep490.vsa.feature.work.WorkDtos.Deleted;
import com.sep490.vsa.feature.work.WorkDtos.Income;
import com.sep490.vsa.feature.work.WorkDtos.Overview;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordList;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordSaved;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordUpdated;
import com.sep490.vsa.feature.work.WorkDtos.PlaceDeleted;
import com.sep490.vsa.feature.work.WorkDtos.PlaceList;
import com.sep490.vsa.feature.work.WorkDtos.PlaceOnly;
import com.sep490.vsa.feature.work.WorkDtos.PlaceSaved;
import com.sep490.vsa.feature.work.WorkDtos.PlaceUpdated;
import com.sep490.vsa.feature.work.WorkDtos.Rules;
import com.sep490.vsa.feature.work.WorkDtos.ShiftList;
import com.sep490.vsa.feature.work.WorkDtos.ShiftOnly;
import com.sep490.vsa.feature.work.WorkDtos.ShiftSaved;
import com.sep490.vsa.feature.work.WorkDtos.ShiftUpdated;
import com.sep490.vsa.feature.work.WorkDtos.Statistics;
import com.sep490.vsa.feature.work.WorkDtos.TemplateList;
import com.sep490.vsa.feature.work.WorkDtos.TemplateSaved;
import com.sep490.vsa.feature.work.WorkDtos.TemplateUpdated;
import com.sep490.vsa.feature.work.WorkDtos.VacationDeleted;
import com.sep490.vsa.feature.work.WorkDtos.VacationList;
import com.sep490.vsa.feature.work.WorkDtos.VacationSaved;
import com.sep490.vsa.feature.work.WorkDtos.VacationUpdated;
import com.sep490.vsa.feature.work.WorkDtos.WageList;
import com.sep490.vsa.feature.work.WorkDtos.WageSaved;
import com.sep490.vsa.feature.work.WorkDtos.WageUpdated;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Sổ làm thêm" (contract §7). {@code /api/me/work/**} is a Member API (PageAccess.MEMBER_API: guests 401, staff 403
 * MSG18) and every service call checks the member again (MemberGuard). Only the member who owns the data reads or
 * changes it: every id of another member answers like a missing one (404). Nothing of a member is logged (only a
 * missing table, see {@link #sqlError}).
 */
@RestController
@RequestMapping("/api/me/work")
public class WorkController {

    private static final Logger log = LoggerFactory.getLogger(WorkController.class);

    private final AtomicBoolean missingTableLogged = new AtomicBoolean();
    /** {@code app.work.enabled}; not final so a test can turn the module off without a new context. */
    private boolean enabled;
    private final WorkPlaceService placeService;
    private final WorkShiftService shiftService;
    private final WorkVacationService vacationService;
    private final WorkInsightService insightService;
    private final WorkExportService exportService;
    private final WorkWageService wageService;
    private final WorkIncomeService incomeService;
    private final WorkTemplateService templateService;
    private final WorkPayRecordService payRecordService;

    public WorkController(@Value("${app.work.enabled:true}") boolean enabled, WorkPlaceService placeService,
                          WorkShiftService shiftService, WorkVacationService vacationService,
                          WorkInsightService insightService, WorkExportService exportService,
                          WorkWageService wageService, WorkIncomeService incomeService,
                          WorkTemplateService templateService, WorkPayRecordService payRecordService) {
        this.enabled = enabled;
        this.placeService = placeService;
        this.shiftService = shiftService;
        this.vacationService = vacationService;
        this.insightService = insightService;
        this.exportService = exportService;
        this.wageService = wageService;
        this.incomeService = incomeService;
        this.templateService = templateService;
        this.payRecordService = payRecordService;
    }

    // ---------------------------------------------------------------- places

    @GetMapping("/places")
    public ApiResponse<PlaceList> places(@RequestParam(required = false) String archived,
                                         @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", placeService.list(me, archived));
    }

    @PostMapping("/places")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlaceSaved> createPlace(@RequestBody(required = false) JsonNode body,
                                               @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã thêm nơi làm.", placeService.create(me, body(body)));
    }

    @PutMapping("/places/{id}")
    public ApiResponse<PlaceUpdated> updatePlace(@PathVariable long id, @RequestBody(required = false) JsonNode body,
                                                 @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        PlaceUpdated updated = placeService.update(me, id, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu nơi làm." : "Không có thay đổi nào.", updated);
    }

    @PutMapping("/places/{id}/archived")
    public ApiResponse<PlaceOnly> archivePlace(@PathVariable long id, @RequestBody(required = false) JsonNode body,
                                               @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        PlaceOnly place = placeService.archive(me, id, body(body));
        return ApiResponse.ok(place.place().archived() ? "Đã lưu trữ nơi làm." : "Đã bỏ lưu trữ nơi làm.", place);
    }

    @DeleteMapping("/places/{id}")
    public ApiResponse<PlaceDeleted> deletePlace(@PathVariable long id,
                                                 @RequestParam(required = false) String confirm,
                                                 @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa nơi làm.", placeService.delete(me, id, "true".equalsIgnoreCase(confirm)));
    }

    // ---------------------------------------------------------------- wages (contract §6.1)

    @GetMapping("/places/{id}/wages")
    public ApiResponse<WageList> wages(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", wageService.list(me, id));
    }

    @PostMapping("/places/{id}/wages")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WageSaved> createWage(@PathVariable long id, @RequestBody(required = false) JsonNode body,
                                             @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã lưu mức lương.", wageService.create(me, id, body(body)));
    }

    @PutMapping("/places/{id}/wages/{wageId}")
    public ApiResponse<WageUpdated> updateWage(@PathVariable long id, @PathVariable long wageId,
                                               @RequestBody(required = false) JsonNode body,
                                               @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        WageUpdated updated = wageService.update(me, id, wageId, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu mức lương." : "Không có thay đổi nào.", updated);
    }

    @DeleteMapping("/places/{id}/wages/{wageId}")
    public ApiResponse<Deleted> deleteWage(@PathVariable long id, @PathVariable long wageId,
                                           @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa mức lương.", wageService.delete(me, id, wageId));
    }

    // ---------------------------------------------------------------- shifts

    @GetMapping("/shifts")
    public ApiResponse<ShiftList> shifts(@RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", shiftService.list(me, from, to));
    }

    @PostMapping("/shifts")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ShiftSaved> createShift(@RequestBody(required = false) JsonNode body,
                                               @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã lưu ca làm.", shiftService.create(me, body(body)));
    }

    @PutMapping("/shifts/{id}")
    public ApiResponse<ShiftUpdated> updateShift(@PathVariable long id, @RequestBody(required = false) JsonNode body,
                                                 @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        ShiftUpdated updated = shiftService.update(me, id, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu ca làm." : "Không có thay đổi nào.", updated);
    }

    @PostMapping("/shifts/{id}/confirm")
    public ApiResponse<ShiftSaved> confirmShift(@PathVariable long id, @RequestBody(required = false) JsonNode body,
                                                @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã ghi nhận ca đã làm.", shiftService.confirm(me, id, body(body)));
    }

    @PostMapping("/shifts/{id}/cancel")
    public ApiResponse<ShiftOnly> cancelShift(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã hủy ca làm.", shiftService.cancel(me, id));
    }

    @DeleteMapping("/shifts/{id}")
    public ApiResponse<Deleted> deleteShift(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa ca làm.", shiftService.delete(me, id));
    }

    @PostMapping("/shifts/check")
    public ApiResponse<CheckResult> check(@RequestBody(required = false) JsonNode body,
                                          @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", insightService.check(me, body(body)));
    }

    /** {@code mode} PREVIEW (nothing written) or APPLY. */
    @PostMapping("/shifts/copy-week")
    public ApiResponse<?> copyWeek(@RequestBody(required = false) JsonNode body,
                                   @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        JsonNode request = body(body);
        String value = mode(request);
        if (value.equals("PREVIEW")) {
            return ApiResponse.ok("OK", shiftService.copyPreview(me, request));
        }
        if (value.equals("APPLY")) {
            CopyApplied applied = shiftService.copyApply(me, request);
            return ApiResponse.ok("Đã chép " + applied.created() + " ca.", applied);
        }
        throw ApiException.invalid(WorkInput.INVALID, Map.of("mode", "Chế độ không hợp lệ."));
    }

    // ---------------------------------------------------------------- templates (contract §6.4)

    @GetMapping("/templates")
    public ApiResponse<TemplateList> templates(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", templateService.list(me));
    }

    @PostMapping("/templates")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TemplateSaved> createTemplate(@RequestBody(required = false) JsonNode body,
                                                     @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã lưu ca mẫu.", templateService.create(me, body(body)));
    }

    @PutMapping("/templates/{id}")
    public ApiResponse<TemplateUpdated> updateTemplate(@PathVariable long id,
                                                       @RequestBody(required = false) JsonNode body,
                                                       @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        TemplateUpdated updated = templateService.update(me, id, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu ca mẫu." : "Không có thay đổi nào.", updated);
    }

    @DeleteMapping("/templates/{id}")
    public ApiResponse<Deleted> deleteTemplate(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa ca mẫu.", templateService.delete(me, id));
    }

    /** {@code mode} PREVIEW (nothing written) or APPLY. */
    @PostMapping("/templates/apply")
    public ApiResponse<?> applyTemplates(@RequestBody(required = false) JsonNode body,
                                         @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        JsonNode request = body(body);
        String value = mode(request);
        if (value.equals("PREVIEW")) {
            return ApiResponse.ok("OK", templateService.preview(me, request));
        }
        if (value.equals("APPLY")) {
            CopyApplied applied = templateService.apply(me, request);
            return ApiResponse.ok("Đã tạo " + applied.created() + " ca.", applied);
        }
        throw ApiException.invalid(WorkInput.INVALID, Map.of("mode", "Chế độ không hợp lệ."));
    }

    // ---------------------------------------------------------------- income, pay records, summary (§6.3, §6.5, §6.6)

    @GetMapping("/income")
    public ApiResponse<Income> income(@RequestParam(required = false) String year,
                                      @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", incomeService.income(me, year));
    }

    @GetMapping("/pay-records")
    public ApiResponse<PayRecordList> payRecords(@RequestParam(required = false) String year,
                                                 @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", payRecordService.list(me, year));
    }

    @PostMapping("/pay-records")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PayRecordSaved> createPayRecord(@RequestBody(required = false) JsonNode body,
                                                       @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã lưu bảng lương.", payRecordService.create(me, body(body)));
    }

    @PutMapping("/pay-records/{id}")
    public ApiResponse<PayRecordUpdated> updatePayRecord(@PathVariable long id,
                                                         @RequestBody(required = false) JsonNode body,
                                                         @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        PayRecordUpdated updated = payRecordService.update(me, id, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu bảng lương." : "Không có thay đổi nào.", updated);
    }

    @DeleteMapping("/pay-records/{id}")
    public ApiResponse<Deleted> deletePayRecord(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa bảng lương.", payRecordService.delete(me, id));
    }

    /** The member Home's card: {@code Summary}, or {@code {hasPlaces:false}} without places. */
    @GetMapping("/summary")
    public ApiResponse<Object> summary(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", insightService.summary(me));
    }

    // ---------------------------------------------------------------- vacations

    @GetMapping("/vacations")
    public ApiResponse<VacationList> vacations(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", vacationService.list(me));
    }

    @PostMapping("/vacations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VacationSaved> createVacation(@RequestBody(required = false) JsonNode body,
                                                     @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã lưu kỳ nghỉ.", vacationService.create(me, body(body)));
    }

    @PutMapping("/vacations/{id}")
    public ApiResponse<VacationUpdated> updateVacation(@PathVariable long id,
                                                       @RequestBody(required = false) JsonNode body,
                                                       @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        VacationUpdated updated = vacationService.update(me, id, body(body));
        return ApiResponse.ok(updated.changed() ? "Đã lưu kỳ nghỉ." : "Không có thay đổi nào.", updated);
    }

    @DeleteMapping("/vacations/{id}")
    public ApiResponse<VacationDeleted> deleteVacation(@PathVariable long id,
                                                       @RequestParam(required = false) String confirmToken,
                                                       @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("Đã xóa kỳ nghỉ.", vacationService.delete(me, id, confirmToken));
    }

    // ---------------------------------------------------------------- overview, statistics, export, rules

    @GetMapping("/overview")
    public ApiResponse<Overview> overview(@RequestParam(required = false) String date,
                                          @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", insightService.overview(me, date));
    }

    @GetMapping("/statistics")
    public ApiResponse<Statistics> statistics(@RequestParam(required = false) String from,
                                              @RequestParam(required = false) String to,
                                              @RequestParam(required = false) String by,
                                              @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", insightService.statistics(me, from, to, by));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @RequestParam(required = false) String include,
                                         @RequestParam(required = false) String note,
                                         @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        WorkExportService.Export export = exportService.export(me, from, to, include, note);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + export.fileName() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store, private")
                .body(export.content());
    }

    @GetMapping("/rules")
    public ApiResponse<Rules> rules(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", insightService.rules(me));
    }

    // ---------------------------------------------------------------- errors

    /** 404 with {@code data} null, 409 with {@code data = {code, …}} (contract §7). */
    @ExceptionHandler(WorkException.class)
    public ResponseEntity<ApiResponse<Object>> workError(WorkException ex) {
        return ResponseEntity.status(ex.getStatus()).body(ApiResponse.fail(ex.getMessage(), ex.getData()));
    }

    /**
     * A table of V32–V34 or a column of V33 is missing: this database has not run every migration of "Sổ làm thêm" yet
     * (the shared one keeps Flyway off, so a merged migration waits there until someone applies it). The member reads
     * 503 WMSG-11 instead of "Có lỗi xảy ra", the log names the missing table or column once per start (never anything
     * of a member). Any other SQL error stays a 500 (rethrown: Spring then handles the original exception as if no
     * handler had matched).
     */
    @ExceptionHandler(BadSqlGrammarException.class)
    public ResponseEntity<ApiResponse<Object>> sqlError(BadSqlGrammarException ex) {
        String part = missingWorkTable(ex);
        if (part == null) {
            throw ex;
        }
        if (missingTableLogged.compareAndSet(false, true)) {
            log.warn("Part-time work log (/api/me/work): {} does not exist in this database; "
                    + "apply V32–V34 (V32__part_time_work.sql, V33__part_time_work_income.sql, "
                    + "V34__part_time_work_figures.sql) with Flyway", part);
        }
        return workError(WorkException.notMigrated());
    }

    /** The missing {@code work_…} table (1146) or V33 column (1054) the error names, else null ({@link WorkSqlErrors}). */
    static String missingWorkTable(Throwable error) {
        return WorkSqlErrors.missingPart(error);
    }

    private static String mode(JsonNode request) {
        JsonNode mode = request.get("mode");
        return mode != null && mode.isTextual() ? mode.asText().strip().toUpperCase(java.util.Locale.ROOT) : "";
    }

    private void on() {
        if (!enabled) {
            throw WorkException.featureOff();
        }
    }

    private static JsonNode body(JsonNode body) {
        return body == null || !body.isObject() ? JsonNodeFactory.instance.objectNode() : body;
    }
}
