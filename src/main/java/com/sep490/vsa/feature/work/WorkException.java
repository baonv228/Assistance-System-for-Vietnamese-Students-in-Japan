package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.rules.WorkWarning;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An answer of "Sổ làm thêm" that is not a field error (contract §7, §8): 404 with {@code data} null, 409 with
 * {@code data = {code, …}}. Field errors (400) stay {@code ApiException.invalid}. Handled by
 * {@link WorkController#workError}, so the shared ApiExceptionHandler is not changed.
 */
public class WorkException extends RuntimeException {

    public static final String FEATURE_OFF = "Sổ làm thêm đang tạm tắt.";
    public static final String PLACE_NOT_FOUND = "Không tìm thấy nơi làm này.";
    public static final String SHIFT_NOT_FOUND = "Không tìm thấy ca làm này.";
    public static final String VACATION_NOT_FOUND = "Không tìm thấy kỳ nghỉ này.";
    public static final String SCHEDULE_CHANGED = "Lịch vừa thay đổi, hãy xem lại.";
    public static final String WAGE_NOT_FOUND = "Không tìm thấy mức lương này.";
    public static final String TEMPLATE_NOT_FOUND = "Không tìm thấy ca mẫu này.";
    public static final String PAY_RECORD_NOT_FOUND = "Không tìm thấy bảng lương này.";
    public static final String ASK_TO_SAVE = " Bạn vẫn muốn lưu?";
    public static final String ASK_TO_DELETE_VACATION = " Bạn vẫn muốn xóa kỳ nghỉ này?";
    public static final String NOT_MIGRATED =
            "Sổ làm thêm chưa sẵn sàng vì cơ sở dữ liệu của máy chủ chưa được cập nhật. Hãy thử lại sau.";

    private final HttpStatus status;
    private final transient Object data;

    public WorkException(HttpStatus status, String message, Object data) {
        super(message);
        this.status = status;
        this.data = data;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public Object getData() {
        return data;
    }

    /** WMSG-00. */
    public static WorkException featureOff() {
        return new WorkException(HttpStatus.NOT_FOUND, FEATURE_OFF, null);
    }

    /** WMSG-11: a table or column of the module is missing (the database has not run every migration up to V48 yet). */
    public static WorkException notMigrated() {
        return new WorkException(HttpStatus.SERVICE_UNAVAILABLE, NOT_MIGRATED, Map.of("code", "WMSG-11"));
    }

    /** WMSG-01. */
    public static WorkException placeNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, PLACE_NOT_FOUND, null);
    }

    /** WMSG-02. */
    public static WorkException shiftNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, SHIFT_NOT_FOUND, null);
    }

    public static WorkException vacationNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, VACATION_NOT_FOUND, null);
    }

    /** WMSG-04: the shift overlaps another one of the member. */
    public static WorkException overlap(String message, long conflictShiftId) {
        return conflict("WMSG-04", message, Map.of("conflictShiftId", conflictShiftId));
    }

    /** WMSG-05: the change needs the member's confirmation; the page resends it with {@code confirmToken}. */
    public static WorkException confirmation(String message, List<WorkWarning> warnings, String confirmToken) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("warnings", warnings);
        extra.put("confirmToken", confirmToken);
        return conflict("WMSG-05", message, extra);
    }

    /** WMSG-06: "Ca này không thể {sửa|xác nhận|hủy} ở trạng thái hiện tại." */
    public static WorkException wrongState(String action) {
        return conflict("WMSG-06", "Ca này không thể " + action + " ở trạng thái hiện tại.", Map.of());
    }

    /** WMSG-08. */
    public static WorkException scheduleChanged() {
        return conflict("WMSG-08", SCHEDULE_CHANGED, Map.of());
    }

    /** WMSG-09: the vacation overlaps another one of the member. */
    public static WorkException vacationOverlap(String message, long conflictVacationId) {
        return conflict("WMSG-09", message, Map.of("conflictVacationId", conflictVacationId));
    }

    /** WMSG-10: the place still has shifts; deleting it needs {@code ?confirm=true}. */
    public static WorkException placeHasShifts(int shiftCount) {
        return placeHasShifts(shiftCount, 0, 0);
    }

    /**
     * WMSG-10 with the pay records and shift templates a delete would take too: "Nơi làm này còn 2 ca và 1 bảng
     * lương. Xóa nơi làm sẽ xóa cả các mục đó." (only shifts: the Phase 1 text, "… sẽ xóa cả các ca đó.").
     */
    public static WorkException placeHasShifts(int shiftCount, int payRecordCount, int templateCount) {
        Map<String, Object> data = Map.of("shiftCount", shiftCount, "payRecordCount", payRecordCount,
                "templateCount", templateCount);
        if (payRecordCount == 0 && templateCount == 0) {
            return conflict("WMSG-10", "Nơi làm này còn " + shiftCount + " ca. Xóa nơi làm sẽ xóa cả các ca đó.", data);
        }
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (shiftCount > 0) {
            parts.add(shiftCount + " ca");
        }
        if (payRecordCount > 0) {
            parts.add(payRecordCount + " bảng lương");
        }
        if (templateCount > 0) {
            parts.add(templateCount + " ca mẫu");
        }
        String listed = parts.size() == 1 ? parts.get(0)
                : String.join(", ", parts.subList(0, parts.size() - 1)) + " và " + parts.get(parts.size() - 1);
        return conflict("WMSG-10", "Nơi làm này còn " + listed + ". Xóa nơi làm sẽ xóa cả các mục đó.", data);
    }

    /** WMSG-12: unknown wage version, or one of another place or member. */
    public static WorkException wageNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, WAGE_NOT_FOUND, null);
    }

    /**
     * WMSG-13: "Nơi làm này đã có mức lương áp dụng từ {dd/MM/yyyy|đầu}." ({@code from} null = "từ đầu"), data
     * {@code {code, wageId}} of the version already there.
     */
    public static WorkException wageExists(LocalDate from, long wageId) {
        String when = from == null ? "đầu" : from.format(DAY_MONTH_YEAR);
        return conflict("WMSG-13", "Nơi làm này đã có mức lương áp dụng từ " + when + ".", Map.of("wageId", wageId));
    }

    /** WMSG-14. */
    public static WorkException templateNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, TEMPLATE_NOT_FOUND, null);
    }

    /** WMSG-15. */
    public static WorkException payRecordNotFound() {
        return new WorkException(HttpStatus.NOT_FOUND, PAY_RECORD_NOT_FOUND, null);
    }

    /** WMSG-16: "Tháng {MM/yyyy} của “{place}” đã có bảng lương.", data {@code {code, recordId}}. */
    public static WorkException payRecordExists(YearMonth month, String placeName, long recordId) {
        return conflict("WMSG-16", "Tháng " + month.format(MONTH_YEAR) + " của “" + placeName + "” đã có bảng lương.",
                Map.of("recordId", recordId));
    }

    private static final DateTimeFormatter DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MM/uuuu");

    private static WorkException conflict(String code, String message, Map<String, Object> extra) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.putAll(extra);
        return new WorkException(HttpStatus.CONFLICT, message, data);
    }
}
