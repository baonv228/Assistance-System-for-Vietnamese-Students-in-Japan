package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The texts of the payroll contract (docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §6, §7), copied verbatim
 * from the contract as §11.35 asks: the QA tests never import {@code PayrollTexts} nor a production DTO. When a test
 * fails on one of these strings, the contract decides which side is wrong.
 */
final class Qa3Texts {

    private Qa3Texts() {
    }

    /** A message of §7.1 / §7.2 / §7.3: its text and where the member fixes it (null = nowhere). */
    record Text(String message, String fix) {
    }

    // ---------------------------------------------------------------- §7.1 reasons

    static final Map<String, Text> REASONS = new LinkedHashMap<>();
    /** The row order of the §2.4 table: the order of {@code reasons} on a slip (§11.6). */
    static final List<String> REASON_ORDER = List.of("RESIDENCY_UNKNOWN", "NON_RESIDENT", "PAY_PERIOD_UNKNOWN",
            "PAY_PERIOD_OTHER", "NO_TABLE", "COLUMN_UNKNOWN", "DEPENDENTS_UNKNOWN", "WORKING_STUDENT_UNKNOWN",
            "RESIDENT_TAX_UNKNOWN", "HEALTH_INSURANCE_UNKNOWN", "PENSION_INSURANCE_UNKNOWN",
            "EMPLOYMENT_INSURANCE_UNKNOWN", "OTHER_DEDUCTION_UNKNOWN", "ABOVE_TABLE", "TOO_MANY_DEPENDENTS");

    static {
        REASONS.put("RESIDENCY_UNKNOWN", new Text(
                "Chưa khai bạn có phải là người cư trú (ở Nhật từ 1 năm trở lên) hay không.", "MEMBER_SETTINGS"));
        REASONS.put("PAY_PERIOD_UNKNOWN", new Text(
                "Chưa khai nơi làm trả lương theo tháng hay theo cách khác.", "PLACE_PAYROLL"));
        REASONS.put("COLUMN_UNKNOWN", new Text(
                "Chưa khai nơi làm khấu trừ thuế theo cột 甲 hay cột 乙.", "PLACE_PAYROLL"));
        REASONS.put("DEPENDENTS_UNKNOWN", new Text(
                "Chưa khai số người phụ thuộc ghi trên tờ khai 扶養控除等申告書.", "PLACE_PAYROLL"));
        REASONS.put("WORKING_STUDENT_UNKNOWN", new Text(
                "Chưa khai bạn có đăng ký 勤労学生 trên tờ khai 扶養控除等申告書 hay không.", "PLACE_PAYROLL"));
        REASONS.put("RESIDENT_TAX_UNKNOWN", new Text(
                "Chưa khai thuế cư trú (住民税) có bị trừ qua lương ở nơi làm này hay không.", "PLACE_PAYROLL"));
        REASONS.put("HEALTH_INSURANCE_UNKNOWN", new Text(
                "Chưa khai bảo hiểm y tế (健康保険) có bị trừ qua lương hay không.", "PLACE_PAYROLL"));
        REASONS.put("PENSION_INSURANCE_UNKNOWN", new Text(
                "Chưa khai bảo hiểm hưu trí (厚生年金) có bị trừ qua lương hay không.", "PLACE_PAYROLL"));
        REASONS.put("EMPLOYMENT_INSURANCE_UNKNOWN", new Text(
                "Chưa khai bảo hiểm thất nghiệp (雇用保険) có bị trừ qua lương hay không.", "PLACE_PAYROLL"));
        REASONS.put("OTHER_DEDUCTION_UNKNOWN", new Text(
                "Chưa khai các khoản khấu trừ khác (tiền nhà, tiền ăn…) ở nơi làm này.", "PLACE_PAYROLL"));
        REASONS.put("NON_RESIDENT", new Text(
                "Chưa hỗ trợ ước tính thuế cho người không cư trú (ở Nhật dưới 1 năm).", "MEMBER_SETTINGS"));
        REASONS.put("PAY_PERIOD_OTHER", new Text(
                "Chưa hỗ trợ lương nhận theo ngày hoặc theo tuần. Nếu bạn nhận lương mỗi tháng một lần (kể cả"
                        + " lương tính theo giờ), hãy đổi lại thành “Mỗi tháng một lần”.",
                "PLACE_PAYROLL"));
        REASONS.put("NO_TABLE", new Text(
                "Chưa có bảng thuế cho lương trả trong năm {yyyy}, nên chưa ước tính được thuế của tháng này.", null));
        REASONS.put("ABOVE_TABLE", new Text(
                "Lương sau bảo hiểm từ 740.001 yên trở lên trong một tháng: chưa hỗ trợ.", null));
        REASONS.put("TOO_MANY_DEPENDENTS", new Text(
                "Số người phụ thuộc (tính cả 勤労学生) lớn hơn 7: chưa hỗ trợ.", "PLACE_PAYROLL"));
    }

    /** The NO_TABLE reason of a pay year (§7.1: {yyyy} = the year of the pay month). */
    static Text noTable(int year) {
        Text text = REASONS.get("NO_TABLE");
        return new Text(text.message().replace("{yyyy}", String.valueOf(year)), text.fix());
    }

    static Text reason(String code) {
        Text text = REASONS.get(code);
        if (text == null) {
            throw new IllegalArgumentException("no reason " + code);
        }
        return text;
    }

    // ---------------------------------------------------------------- §7.2 warnings (map order = §7.2 row order, §11.6)

    static final Map<String, Text> WARNINGS = new LinkedHashMap<>();

    static {
        WARNINGS.put("PAY_MONTH_ASSUMED", new Text(
                "Chưa khai tháng trả lương; đang tạm coi lương được trả ngay trong tháng làm.", "PLACE_PAYROLL"));
        WARNINGS.put("MULTIPLE_KOU", new Text(
                "Bạn chọn cột 甲 ở nhiều nơi trả lương. Tờ khai 扶養控除等申告書 chỉ nộp cho một nơi; các nơi còn lại"
                        + " dùng cột 乙.", "PLACE_PAYROLL"));
        WARNINGS.put("NO_WAGE", new Text(
                "Có ca chưa có mức lương nên chưa được tính vào tổng lương.", null));
        WARNINGS.put("BASE_CLAMPED", new Text(
                "Bảo hiểm trừ qua lương lớn hơn thu nhập chịu thuế; số dùng để tra bảng thuế được tính là 0 yên.",
                null));
        WARNINGS.put("NEGATIVE_NET", new Text(
                "Các khoản khấu trừ lớn hơn tổng lương của tháng này.", "PAY_RECORD"));
    }

    static Text warning(String code) {
        Text text = WARNINGS.get(code);
        if (text == null) {
            throw new IllegalArgumentException("no warning " + code);
        }
        return text;
    }

    // ---------------------------------------------------------------- §7.3 notes (always these four, in this order)

    static final List<String> NOTE_CODES = List.of("OVER_WITHHOLDING", "PAY_DATE", "TREATY", "NOT_INCLUDED");
    static final List<String> NOTE_MESSAGES = List.of(
            "Thuế bị trừ hằng tháng có thể cao hơn thuế của cả năm; phần trừ dư được trả lại khi điều chỉnh cuối năm"
                    + " (年末調整) hoặc khi tự khai thuế (確定申告).",
            "Năm của bảng thuế theo ngày trả lương: lương làm tháng 12 nhưng trả tháng 1 năm sau dùng bảng thuế của năm"
                    + " sau.",
            "Điều 20 của hiệp định thuế Nhật – Việt chỉ áp dụng cho khoản tiền gửi từ nước ngoài để sinh sống và học"
                    + " tập; tiền làm thêm do nơi làm ở Nhật trả vẫn bị khấu trừ thuế.",
            "Bảng này không tính thuế cả năm, số tiền có thể được hoàn lại, hay thuế cư trú của năm sau.");

    // ---------------------------------------------------------------- §7.4 labels

    /** Q-03 / §5.1: the tax line of a 2026 payment. */
    static final String LABEL_2026 = "Thuế thu nhập và thuế phục hưng";
    /** Q-03 / §5.1: the tax line of a 2027 payment. */
    static final String LABEL_2027 = "Thuế thu nhập, thuế phục hưng và thuế quốc phòng";
    /** §7.4: the tax line when there is no table. */
    static final String LABEL_NO_TABLE = "Thuế thu nhập khấu trừ tại nguồn";

    /** The six lines of a slip, always in this order (Payroll.Slip javadoc). */
    static final List<String> LINE_CODES = List.of("WITHHOLDING_TAX", "RESIDENT_TAX", "HEALTH_INSURANCE",
            "PENSION_INSURANCE", "EMPLOYMENT_INSURANCE", "OTHER");
    static final Map<String, String> LINE_LABELS = Map.of(
            "RESIDENT_TAX", "Thuế cư trú (住民税)",
            "HEALTH_INSURANCE", "Bảo hiểm y tế (健康保険)",
            "PENSION_INSURANCE", "Bảo hiểm hưu trí (厚生年金)",
            "EMPLOYMENT_INSURANCE", "Bảo hiểm thất nghiệp (雇用保険)",
            "OTHER", "Các khoản khấu trừ khác");

    static final List<String> SEPARATE_CODES = List.of("RESIDENT_TAX", "NATIONAL_HEALTH_INSURANCE",
            "NATIONAL_PENSION");
    static final Map<String, String> SEPARATE_LABELS = Map.of(
            "RESIDENT_TAX", "Thuế cư trú tự nộp (住民税・普通徴収)",
            "NATIONAL_HEALTH_INSURANCE", "Bảo hiểm y tế quốc dân (国民健康保険)",
            "NATIONAL_PENSION", "Lương hưu quốc dân (国民年金)");

    // ---------------------------------------------------------------- §6.1 labels and disclaimers

    static final String NET_ESTIMATE = "Lương thực nhận dự kiến";
    /** The requirement's disclaimer (spec §7), = WorkWarnings.PAYROLL_DISCLAIMER (§1 Q-02). */
    static final String PAYROLL_DISCLAIMER = "Lương thực nhận được hệ thống ước tính dựa trên thông tin công việc và"
            + " bảng thuế chính thức của Nhật Bản. Số tiền thực tế có thể thay đổi tùy theo bảng lương của doanh nghiệp"
            + " và kết quả quyết toán thuế.";
    static final Map<String, String> STATES = Map.of("NONE", "Không phát sinh", "NOT_APPLICABLE", "Không áp dụng",
            "UNKNOWN", "Chưa xác định", "UNSUPPORTED", "Chưa hỗ trợ");
    static final Map<String, String> STATUSES = Map.of("COMPLETE", "Đủ thông tin", "INCOMPLETE", "Chưa đủ thông tin",
            "UNSUPPORTED", "Chưa hỗ trợ", "NO_INCOME", "Không có thu nhập");
    static final Map<String, String> SEPARATE_STATES = Map.of("SEPARATE", "Đóng riêng", "PAYROLL", "Trừ qua lương",
            "NONE", "Không phát sinh", "DEFERRED", "Được miễn hoặc hoãn", "NOT_APPLICABLE", "Không áp dụng",
            "UNKNOWN", "Chưa xác định");

    // ---------------------------------------------------------------- §6.2 – §6.4 validation messages

    static final String INVALID = "Thông tin chưa hợp lệ.";
    static final String BAD_BODY = "Dữ liệu gửi lên không hợp lệ.";
    static final String BAD_VALUE = "Giá trị không hợp lệ.";
    static final String BAD_PAY_PERIOD = "Hãy chọn cách trả lương.";
    static final String BAD_OFFSET = "Tháng trả lương phải là 0, 1 hoặc 2 tháng sau tháng làm.";
    static final String BAD_COLUMN = "Cột thuế phải là 甲 hoặc 乙.";
    static final String BAD_DEPENDENTS = "Số người phụ thuộc phải từ 0 đến 7.";
    static final String BAD_MODE = "Hãy chọn “Trừ qua lương” hoặc “Không áp dụng”.";
    static final String MISSING_MONTHLY = "Hãy nhập số tiền trừ mỗi tháng.";
    static final String BAD_MONTHLY = "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên.";
    static final String SOURCE_NOT_MINE = "Nơi làm này không có trong sổ của bạn.";
    static final String SOURCE_ITSELF = "Không thể chọn chính nơi làm này.";
    static final String SOURCE_HAS_SOURCE =
            "Nơi làm được chọn cũng đang trả chung với nơi khác; hãy chọn nơi trả lương chính.";
    static final String SOURCE_OF_OTHERS = "Nơi làm này đang là nguồn trả lương chung của nơi khác.";

    static final String BAD_RESIDENCY = "Hãy chọn tình trạng cư trú.";
    static final String BAD_RESIDENT_TAX = "Hãy chọn tình trạng thuế cư trú.";
    static final String BAD_SEPARATE_YEN = "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên.";
    static final String BAD_INSURANCE_STATUS = "Hãy chọn tình trạng đóng bảo hiểm.";
    static final String BAD_INSURANCE_YEN = "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên.";

    static final String BAD_DEDUCTION_YEN = "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên.";
    static final String DEDUCTIONS_OVER_GROSS = "Tổng các khoản khấu trừ lớn hơn tổng lương.";
    static final String NONTAXABLE_OVER_GROSS = "Tiền đi lại và khoản không chịu thuế lớn hơn tổng lương.";

    // ---------------------------------------------------------------- wording (§0.9, §7.5)

    /** Phrases no text may hold once the allowed phrases are taken out (§7.5). */
    static final List<String> BANNED;

    static {
        List<String> banned = new ArrayList<>(WorkWarnings.FORBIDDEN_PHRASES);
        banned.addAll(List.of("miễn thuế", "không phải nộp thuế", "không cần nộp thuế", "không bị đánh thuế",
                "thực nhận"));
        BANNED = List.copyOf(banned);
    }

    /** §7.5: remove every PAYROLL_ALLOWED_PHRASES occurrence, then none of the banned phrases (case-insensitive). */
    static void assertClean(String text, String where) {
        String rest = text;
        for (String allowed : WorkWarnings.PAYROLL_ALLOWED_PHRASES) {
            rest = rest.replace(allowed, " ");
        }
        String lower = rest.toLowerCase(Locale.ROOT);
        for (String phrase : BANNED) {
            assertThat(lower).as(where + ": banned phrase “" + phrase + "” in: " + text)
                    .doesNotContain(phrase.toLowerCase(Locale.ROOT));
        }
    }

    /** Every text value anywhere in a JSON answer is clean (§7.5). */
    static void assertCleanJson(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            assertClean(node.asText(), "answer");
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                assertCleanJson(fields.next().getValue());
            }
        } else if (node.isArray()) {
            node.forEach(Qa3Texts::assertCleanJson);
        }
    }
}
