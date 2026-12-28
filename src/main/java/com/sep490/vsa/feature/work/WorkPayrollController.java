package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.work.WorkDtos.PayrollView;
import com.sep490.vsa.feature.work.WorkDtos.PlacePayrollUpdated;
import com.sep490.vsa.feature.work.WorkDtos.PlacePayrollView;
import com.sep490.vsa.feature.work.WorkDtos.TaxSettingsUpdated;
import com.sep490.vsa.feature.work.WorkDtos.TaxSettingsView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Bảng lương tháng (ước tính)" of "Sổ làm thêm" (after-tax contract §6.1–6.3, §11.21): its own controller on
 * {@code /api/me/work}, so {@link WorkController} stays as it was. A Member API like the rest of the module (guests 401,
 * staff 403 MSG18, every service call checks the member again); another member's place answers 404 like a missing one;
 * off with {@code app.work.enabled=false} (404 WMSG-00). Nothing of a member is logged.
 */
@RestController
@RequestMapping("/api/me/work")
public class WorkPayrollController {

    static final String PLACE_SAVED = "Đã lưu thông tin thuế và khấu trừ.";
    static final String TAX_SAVED = "Đã lưu thông tin thuế chung.";
    static final String NOTHING_CHANGED = "Không có thay đổi nào.";

    private static final Logger log = LoggerFactory.getLogger(WorkPayrollController.class);

    private final AtomicBoolean missingTableLogged = new AtomicBoolean();
    /** {@code app.work.enabled}; not final so a test can turn the module off without a new context. */
    private boolean enabled;
    private final WorkPayrollService payrollService;
    private final WorkPayrollSettingsService settingsService;

    public WorkPayrollController(@Value("${app.work.enabled:true}") boolean enabled,
                                 WorkPayrollService payrollService, WorkPayrollSettingsService settingsService) {
        this.enabled = enabled;
        this.payrollService = payrollService;
        this.settingsService = settingsService;
    }

    @GetMapping("/payroll")
    public ApiResponse<PayrollView> payroll(@RequestParam(required = false) String year,
                                            @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", payrollService.payroll(me, year));
    }

    @GetMapping("/places/{id}/payroll")
    public ApiResponse<PlacePayrollView> placePayroll(@PathVariable long id,
                                                      @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", settingsService.place(me, id));
    }

    @PutMapping("/places/{id}/payroll")
    public ApiResponse<PlacePayrollUpdated> savePlacePayroll(@PathVariable long id,
                                                             @RequestBody(required = false) JsonNode body,
                                                             @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        PlacePayrollUpdated saved = settingsService.savePlace(me, id, body);
        return ApiResponse.ok(saved.changed() ? PLACE_SAVED : NOTHING_CHANGED, saved);
    }

    @GetMapping("/tax-settings")
    public ApiResponse<TaxSettingsView> taxSettings(@AuthenticationPrincipal AppUserPrincipal me) {
        on();
        return ApiResponse.ok("OK", settingsService.tax(me));
    }

    @PutMapping("/tax-settings")
    public ApiResponse<TaxSettingsUpdated> saveTaxSettings(@RequestBody(required = false) JsonNode body,
                                                           @AuthenticationPrincipal AppUserPrincipal me) {
        on();
        TaxSettingsUpdated saved = settingsService.saveTax(me, body);
        return ApiResponse.ok(saved.changed() ? TAX_SAVED : NOTHING_CHANGED, saved);
    }

    // ---------------------------------------------------------------- errors

    @ExceptionHandler(WorkException.class)
    public ResponseEntity<ApiResponse<Object>> workError(WorkException ex) {
        return ResponseEntity.status(ex.getStatus()).body(ApiResponse.fail(ex.getMessage(), ex.getData()));
    }

    /**
     * A table of V32–V34 or a column of V33 / V45 is missing (the shared database keeps Flyway off): 503 WMSG-11, one
     * WARN per start naming the table or column, never anything of a member. Any other SQL error stays a 500.
     */
    @ExceptionHandler(BadSqlGrammarException.class)
    public ResponseEntity<ApiResponse<Object>> sqlError(BadSqlGrammarException ex) {
        String part = WorkSqlErrors.missingPart(ex);
        if (part == null) {
            throw ex;
        }
        if (missingTableLogged.compareAndSet(false, true)) {
            log.warn("Part-time work payroll (/api/me/work/payroll, /tax-settings): {} does not exist in this "
                    + "database; apply V32–V34 and V45__work_payroll_settings.sql with Flyway", part);
        }
        return workError(WorkException.notMigrated());
    }

    private void on() {
        if (!enabled) {
            throw WorkException.featureOff();
        }
    }
}
