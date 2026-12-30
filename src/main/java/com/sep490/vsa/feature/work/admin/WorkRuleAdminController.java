package com.sep490.vsa.feature.work.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.work.WorkException;
import com.sep490.vsa.feature.work.WorkSqlErrors;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.MinWageView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.MinWages;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.RuleVersionView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.RuleVersions;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.Saved;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.ThresholdView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.Thresholds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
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

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Quy định làm thêm" of the Admin ({@code /admin/work-rules}, contract §9): {@code /api/admin/work/**}, role ADMIN by
 * the {@code /api/admin/**} rule of SecurityConfig (a Member gets 403, a guest 401). 400 answers carry the problems
 * per field ({@code ApiException.invalid}); 404 WMSG-18 and the 409s WMSG-19…22 are WorkExceptions.
 */
@RestController
@RequestMapping("/api/admin/work")
public class WorkRuleAdminController {

    private static final Logger log = LoggerFactory.getLogger(WorkRuleAdminController.class);

    private final AtomicBoolean notMigratedLogged = new AtomicBoolean();
    private final WorkRuleAdminService service;

    public WorkRuleAdminController(WorkRuleAdminService service) {
        this.service = service;
    }

    // ---------------------------------------------------------------- rule versions

    @GetMapping("/rule-versions")
    public ApiResponse<RuleVersions> ruleVersions() {
        return ApiResponse.ok("Quy định làm thêm", service.ruleVersions());
    }

    @PostMapping("/rule-versions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RuleVersionView> createRuleVersion(@RequestBody(required = false) JsonNode body,
                                                          @AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("Đã thêm phiên bản quy định.", service.createRuleVersion(body, me));
    }

    @PutMapping("/rule-versions/{id}")
    public ApiResponse<Saved<RuleVersionView>> updateRuleVersion(@PathVariable long id,
                                                                 @RequestBody(required = false) JsonNode body,
                                                                 @AuthenticationPrincipal AppUserPrincipal me) {
        Saved<RuleVersionView> saved = service.updateRuleVersion(id, body, me);
        return ApiResponse.ok(saved.changed() ? "Đã lưu phiên bản quy định." : WorkRuleAdminService.NO_CHANGE,
                saved);
    }

    @DeleteMapping("/rule-versions/{id}")
    public ApiResponse<Void> deleteRuleVersion(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        service.deleteRuleVersion(id, me);
        return ApiResponse.ok("Đã xóa phiên bản quy định; phiên bản trước áp dụng lại.", null);
    }

    // ---------------------------------------------------------------- minimum wages

    @GetMapping("/min-wages")
    public ApiResponse<MinWages> minWages(@RequestParam(required = false) String prefecture) {
        return ApiResponse.ok("Lương tối thiểu", service.minWages(prefecture));
    }

    @PostMapping("/min-wages")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<MinWageView> createMinWage(@RequestBody(required = false) JsonNode body,
                                                  @AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("Đã thêm mức lương tối thiểu.", service.createMinWage(body, me));
    }

    @PutMapping("/min-wages/{id}")
    public ApiResponse<Saved<MinWageView>> updateMinWage(@PathVariable long id,
                                                         @RequestBody(required = false) JsonNode body,
                                                         @AuthenticationPrincipal AppUserPrincipal me) {
        Saved<MinWageView> saved = service.updateMinWage(id, body, me);
        return ApiResponse.ok(saved.changed() ? "Đã lưu mức lương tối thiểu." : WorkRuleAdminService.NO_CHANGE,
                saved);
    }

    @DeleteMapping("/min-wages/{id}")
    public ApiResponse<Void> deleteMinWage(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        service.deleteMinWage(id, me);
        return ApiResponse.ok("Đã xóa mức lương tối thiểu.", null);
    }

    // ---------------------------------------------------------------- income thresholds

    @GetMapping("/income-thresholds")
    public ApiResponse<Thresholds> thresholds() {
        return ApiResponse.ok("Mốc thu nhập", service.thresholds());
    }

    @PostMapping("/income-thresholds")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ThresholdView> createThreshold(@RequestBody(required = false) JsonNode body,
                                                      @AuthenticationPrincipal AppUserPrincipal me) {
        return ApiResponse.ok("Đã thêm mốc thu nhập.", service.createThreshold(body, me));
    }

    @PutMapping("/income-thresholds/{id}")
    public ApiResponse<Saved<ThresholdView>> updateThreshold(@PathVariable long id,
                                                             @RequestBody(required = false) JsonNode body,
                                                             @AuthenticationPrincipal AppUserPrincipal me) {
        Saved<ThresholdView> saved = service.updateThreshold(id, body, me);
        return ApiResponse.ok(saved.changed() ? "Đã lưu mốc thu nhập." : WorkRuleAdminService.NO_CHANGE, saved);
    }

    @DeleteMapping("/income-thresholds/{id}")
    public ApiResponse<Void> deleteThreshold(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        service.deleteThreshold(id, me);
        return ApiResponse.ok("Đã xóa mốc thu nhập.", null);
    }

    // ---------------------------------------------------------------- errors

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
            log.warn("Part-time work rules (/api/admin/work): {} does not exist in this database; apply every "
                    + "migration up to V48 (work_books_and_work_rules) with Flyway", missing);
        }
        return workError(WorkException.notMigrated());
    }
}
