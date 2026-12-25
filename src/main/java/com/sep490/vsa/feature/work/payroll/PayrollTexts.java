package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.rules.WorkWarnings;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every text of the monthly payslip estimate (contract §7.1–7.4) and the {@code labels} of {@code GET /payroll}
 * (contract §6.1, §11.12), exactly as the contract writes them. The calculation, the backend and the tests use these
 * constants rather than copies. None of them holds "thực nhận": the only texts allowed to are
 * {@link WorkWarnings#PAYROLL_ALLOWED_PHRASES}, which {@link #NET_ESTIMATE_LABEL} points to.
 */
public final class PayrollTexts {

    // ------------------------------------------------------------------ where the member fixes a reason

    public static final String FIX_MEMBER_SETTINGS = "MEMBER_SETTINGS";
    public static final String FIX_PLACE_PAYROLL = "PLACE_PAYROLL";
    public static final String FIX_PAY_RECORD = "PAY_RECORD";

    // ------------------------------------------------------------------ reasons (§7.1), in the row order of §2.4

    public static final String RESIDENCY_UNKNOWN = "RESIDENCY_UNKNOWN";
    public static final String NON_RESIDENT = "NON_RESIDENT";
    public static final String PAY_PERIOD_UNKNOWN = "PAY_PERIOD_UNKNOWN";
    public static final String PAY_PERIOD_OTHER = "PAY_PERIOD_OTHER";
    public static final String NO_TABLE = "NO_TABLE";
    public static final String COLUMN_UNKNOWN = "COLUMN_UNKNOWN";
    public static final String DEPENDENTS_UNKNOWN = "DEPENDENTS_UNKNOWN";
    public static final String WORKING_STUDENT_UNKNOWN = "WORKING_STUDENT_UNKNOWN";
    public static final String RESIDENT_TAX_UNKNOWN = "RESIDENT_TAX_UNKNOWN";
    public static final String HEALTH_INSURANCE_UNKNOWN = "HEALTH_INSURANCE_UNKNOWN";
    public static final String PENSION_INSURANCE_UNKNOWN = "PENSION_INSURANCE_UNKNOWN";
    public static final String EMPLOYMENT_INSURANCE_UNKNOWN = "EMPLOYMENT_INSURANCE_UNKNOWN";
    public static final String OTHER_DEDUCTION_UNKNOWN = "OTHER_DEDUCTION_UNKNOWN";
    public static final String ABOVE_TABLE = "ABOVE_TABLE";
    public static final String TOO_MANY_DEPENDENTS = "TOO_MANY_DEPENDENTS";

    /** Every reason code in the row order of contract §2.4 (the order a slip lists them in, §11.6). */
    public static final List<String> REASON_CODES = List.of(RESIDENCY_UNKNOWN, NON_RESIDENT, PAY_PERIOD_UNKNOWN,
            PAY_PERIOD_OTHER, NO_TABLE, COLUMN_UNKNOWN, DEPENDENTS_UNKNOWN, WORKING_STUDENT_UNKNOWN,
            RESIDENT_TAX_UNKNOWN, HEALTH_INSURANCE_UNKNOWN, PENSION_INSURANCE_UNKNOWN, EMPLOYMENT_INSURANCE_UNKNOWN,
            OTHER_DEDUCTION_UNKNOWN, ABOVE_TABLE, TOO_MANY_DEPENDENTS);

    /** Reasons of kind UNSUPPORTED (contract §2.4); every other reason is INCOMPLETE. */
    public static final Set<String> UNSUPPORTED_REASONS =
            Set.of(NON_RESIDENT, PAY_PERIOD_OTHER, NO_TABLE, ABOVE_TABLE, TOO_MANY_DEPENDENTS);

    // ------------------------------------------------------------------ warnings (§7.2), in the row order of §7.2

    public static final String PAY_MONTH_ASSUMED = "PAY_MONTH_ASSUMED";
    public static final String MULTIPLE_KOU = "MULTIPLE_KOU";
    public static final String NO_WAGE = "NO_WAGE";
    public static final String BASE_CLAMPED = "BASE_CLAMPED";
    public static final String NEGATIVE_NET = "NEGATIVE_NET";

    /** Every warning code in the row order of contract §7.2 (the order a slip lists them in, §11.6). */
    public static final List<String> WARNING_CODES =
            List.of(PAY_MONTH_ASSUMED, MULTIPLE_KOU, NO_WAGE, BASE_CLAMPED, NEGATIVE_NET);

    // ------------------------------------------------------------------ notes (§7.3)

    public static final String NOTE_OVER_WITHHOLDING = "OVER_WITHHOLDING";
    public static final String NOTE_PAY_DATE = "PAY_DATE";
    public static final String NOTE_TREATY = "TREATY";
    public static final String NOTE_NOT_INCLUDED = "NOT_INCLUDED";

    // ------------------------------------------------------------------ deduction lines (§7.4)

    public static final String LINE_WITHHOLDING_TAX = "WITHHOLDING_TAX";
    public static final String LINE_RESIDENT_TAX = "RESIDENT_TAX";
    public static final String LINE_HEALTH_INSURANCE = "HEALTH_INSURANCE";
    public static final String LINE_PENSION_INSURANCE = "PENSION_INSURANCE";
    public static final String LINE_EMPLOYMENT_INSURANCE = "EMPLOYMENT_INSURANCE";
    public static final String LINE_OTHER = "OTHER";

    /** The 6 line codes in the order of {@link Payroll.Slip#lines()}. */
    public static final List<String> LINE_CODES = List.of(LINE_WITHHOLDING_TAX, LINE_RESIDENT_TAX,
            LINE_HEALTH_INSURANCE, LINE_PENSION_INSURANCE, LINE_EMPLOYMENT_INSURANCE, LINE_OTHER);

    /** The tax line's label when the pay year has no table (with a table: its {@code labelVi}, Q-03). */
    public static final String LABEL_WITHHOLDING_WITHOUT_TABLE = "Thuế thu nhập khấu trừ tại nguồn";
    public static final String LABEL_RESIDENT_TAX = "Thuế cư trú (住民税)";
    public static final String LABEL_HEALTH_INSURANCE = "Bảo hiểm y tế (健康保険)";
    public static final String LABEL_PENSION_INSURANCE = "Bảo hiểm hưu trí (厚生年金)";
    public static final String LABEL_EMPLOYMENT_INSURANCE = "Bảo hiểm thất nghiệp (雇用保険)";
    public static final String LABEL_OTHER = "Các khoản khấu trừ khác";

    // ------------------------------------------------------------------ separately paid (§2.7, §7.4)

    public static final String SEPARATE_RESIDENT_TAX = "RESIDENT_TAX";
    public static final String SEPARATE_NATIONAL_HEALTH_INSURANCE = "NATIONAL_HEALTH_INSURANCE";
    public static final String SEPARATE_NATIONAL_PENSION = "NATIONAL_PENSION";

    /** The 3 separately paid codes in the order of {@link Payroll.Year#separatelyPaid()}. */
    public static final List<String> SEPARATE_CODES =
            List.of(SEPARATE_RESIDENT_TAX, SEPARATE_NATIONAL_HEALTH_INSURANCE, SEPARATE_NATIONAL_PENSION);

    public static final String LABEL_SEPARATE_RESIDENT_TAX = "Thuế cư trú tự nộp (住民税・普通徴収)";
    public static final String LABEL_SEPARATE_NATIONAL_HEALTH_INSURANCE = "Bảo hiểm y tế quốc dân (国民健康保険)";
    public static final String LABEL_SEPARATE_NATIONAL_PENSION = "Lương hưu quốc dân (国民年金)";

    /** States of a separately paid item ({@link Payroll.SeparateItem#state()}). */
    public static final String SEPARATE_STATE_SEPARATE = "SEPARATE";
    public static final String SEPARATE_STATE_PAYROLL = "PAYROLL";
    public static final String SEPARATE_STATE_NONE = "NONE";
    public static final String SEPARATE_STATE_DEFERRED = "DEFERRED";
    public static final String SEPARATE_STATE_NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String SEPARATE_STATE_UNKNOWN = "UNKNOWN";

    /** {@link Payroll.SeparateItem#per()} of a SEPARATE item. */
    public static final String PER_INSTALLMENT = "INSTALLMENT";
    public static final String PER_MONTH = "MONTH";

    // ------------------------------------------------------------------ labels of GET /payroll (§6.1, §11.12)

    /** {@code labels.netEstimate}: the label of {@code netEstimateYen} ({@link WorkWarnings#NET_ESTIMATE_LABEL}). */
    public static final String NET_ESTIMATE_LABEL = WorkWarnings.NET_ESTIMATE_LABEL;

    /** {@code labels.states}: the word shown for a deduction line without an amount. */
    public static final Map<String, String> STATES = ordered(
            "NONE", "Không phát sinh",
            "NOT_APPLICABLE", "Không áp dụng",
            "UNKNOWN", "Chưa xác định",
            "UNSUPPORTED", "Chưa hỗ trợ");

    /** {@code labels.statuses}: the status chip of a slip or a month. */
    public static final Map<String, String> STATUSES = ordered(
            "COMPLETE", "Đủ thông tin",
            "INCOMPLETE", "Chưa đủ thông tin",
            "UNSUPPORTED", "Chưa hỗ trợ",
            "NO_INCOME", "Không có thu nhập");

    /** {@code labels.separateStates}: the state of a separately paid item. */
    public static final Map<String, String> SEPARATE_STATES = ordered(
            "SEPARATE", "Đóng riêng",
            "PAYROLL", "Trừ qua lương",
            "NONE", "Không phát sinh",
            "DEFERRED", "Được miễn hoặc hoãn",
            "NOT_APPLICABLE", "Không áp dụng",
            "UNKNOWN", "Chưa xác định");

    // ------------------------------------------------------------------ the texts themselves

    /** code → {message, fix}; NO_TABLE holds "{yyyy}". */
    private static final Map<String, String[]> REASONS = Map.ofEntries(
            Map.entry(RESIDENCY_UNKNOWN, new String[]{
                    "Chưa khai bạn có phải là người cư trú (ở Nhật từ 1 năm trở lên) hay không.",
                    FIX_MEMBER_SETTINGS}),
            Map.entry(PAY_PERIOD_UNKNOWN, new String[]{
                    "Chưa khai nơi làm trả lương theo tháng hay theo cách khác.", FIX_PLACE_PAYROLL}),
            Map.entry(COLUMN_UNKNOWN, new String[]{
                    "Chưa khai nơi làm khấu trừ thuế theo cột 甲 hay cột 乙.", FIX_PLACE_PAYROLL}),
            Map.entry(DEPENDENTS_UNKNOWN, new String[]{
                    "Chưa khai số người phụ thuộc ghi trên tờ khai 扶養控除等申告書.", FIX_PLACE_PAYROLL}),
            Map.entry(WORKING_STUDENT_UNKNOWN, new String[]{
                    "Chưa khai bạn có đăng ký 勤労学生 trên tờ khai 扶養控除等申告書 hay không.", FIX_PLACE_PAYROLL}),
            Map.entry(RESIDENT_TAX_UNKNOWN, new String[]{
                    "Chưa khai thuế cư trú (住民税) có bị trừ qua lương ở nơi làm này hay không.", FIX_PLACE_PAYROLL}),
            Map.entry(HEALTH_INSURANCE_UNKNOWN, new String[]{
                    "Chưa khai bảo hiểm y tế (健康保険) có bị trừ qua lương hay không.", FIX_PLACE_PAYROLL}),
            Map.entry(PENSION_INSURANCE_UNKNOWN, new String[]{
                    "Chưa khai bảo hiểm hưu trí (厚生年金) có bị trừ qua lương hay không.", FIX_PLACE_PAYROLL}),
            Map.entry(EMPLOYMENT_INSURANCE_UNKNOWN, new String[]{
                    "Chưa khai bảo hiểm thất nghiệp (雇用保険) có bị trừ qua lương hay không.", FIX_PLACE_PAYROLL}),
            Map.entry(OTHER_DEDUCTION_UNKNOWN, new String[]{
                    "Chưa khai các khoản khấu trừ khác (tiền nhà, tiền ăn…) ở nơi làm này.", FIX_PLACE_PAYROLL}),
            Map.entry(NON_RESIDENT, new String[]{
                    "Chưa hỗ trợ ước tính thuế cho người không cư trú (ở Nhật dưới 1 năm).", FIX_MEMBER_SETTINGS}),
            Map.entry(PAY_PERIOD_OTHER, new String[]{
                    "Chưa hỗ trợ lương nhận theo ngày hoặc theo tuần. Nếu bạn nhận lương mỗi tháng một lần (kể cả"
                            + " lương tính theo giờ), hãy đổi lại thành “Mỗi tháng một lần”.",
                    FIX_PLACE_PAYROLL}),
            Map.entry(NO_TABLE, new String[]{
                    "Chưa có bảng thuế cho lương trả trong năm {yyyy}, nên chưa ước tính được thuế của tháng này.",
                    null}),
            Map.entry(ABOVE_TABLE, new String[]{
                    "Lương sau bảo hiểm từ 740.001 yên trở lên trong một tháng: chưa hỗ trợ.", null}),
            Map.entry(TOO_MANY_DEPENDENTS, new String[]{
                    "Số người phụ thuộc (tính cả 勤労学生) lớn hơn 7: chưa hỗ trợ.", FIX_PLACE_PAYROLL}));

    private static final Map<String, String[]> WARNINGS = Map.of(
            PAY_MONTH_ASSUMED, new String[]{
                    "Chưa khai tháng trả lương; đang tạm coi lương được trả ngay trong tháng làm.", FIX_PLACE_PAYROLL},
            MULTIPLE_KOU, new String[]{
                    "Bạn chọn cột 甲 ở nhiều nơi trả lương. Tờ khai 扶養控除等申告書 chỉ nộp cho một nơi; các nơi còn"
                            + " lại dùng cột 乙.", FIX_PLACE_PAYROLL},
            NO_WAGE, new String[]{
                    "Có ca chưa có mức lương nên chưa được tính vào tổng lương.", null},
            BASE_CLAMPED, new String[]{
                    "Bảo hiểm trừ qua lương lớn hơn thu nhập chịu thuế; số dùng để tra bảng thuế được tính là 0 yên.",
                    null},
            NEGATIVE_NET, new String[]{
                    "Các khoản khấu trừ lớn hơn tổng lương của tháng này.", FIX_PAY_RECORD});

    /** The notes of every year (§7.3): always these four, in this order, fix null. */
    public static final List<Payroll.Message> NOTES = List.of(
            new Payroll.Message(NOTE_OVER_WITHHOLDING, "Thuế bị trừ hằng tháng có thể cao hơn thuế của cả năm; phần"
                    + " trừ dư được trả lại khi điều chỉnh cuối năm (年末調整) hoặc khi tự khai thuế (確定申告).", null),
            new Payroll.Message(NOTE_PAY_DATE, "Năm của bảng thuế theo ngày trả lương: lương làm tháng 12 nhưng trả"
                    + " tháng 1 năm sau dùng bảng thuế của năm sau.", null),
            new Payroll.Message(NOTE_TREATY, "Điều 20 của hiệp định thuế Nhật – Việt chỉ áp dụng cho khoản tiền gửi"
                    + " từ nước ngoài để sinh sống và học tập; tiền làm thêm do nơi làm ở Nhật trả vẫn bị khấu trừ"
                    + " thuế.", null),
            new Payroll.Message(NOTE_NOT_INCLUDED, "Bảng này không tính thuế cả năm, số tiền có thể được hoàn lại,"
                    + " hay thuế cư trú của năm sau.", null));

    private PayrollTexts() {
    }

    /**
     * The reason {@code code} of contract §7.1; {@code payYear} fills NO_TABLE's "{yyyy}" (the pay month's year).
     * Unknown code → IllegalArgumentException.
     */
    public static Payroll.Message reason(String code, int payYear) {
        String[] text = REASONS.get(code);
        if (text == null) {
            throw new IllegalArgumentException("Unknown reason code: " + code);
        }
        return new Payroll.Message(code, text[0].replace("{yyyy}", Integer.toString(payYear)), text[1]);
    }

    /** The warning {@code code} of contract §7.2. Unknown code → IllegalArgumentException. */
    public static Payroll.Message warning(String code) {
        String[] text = WARNINGS.get(code);
        if (text == null) {
            throw new IllegalArgumentException("Unknown warning code: " + code);
        }
        return new Payroll.Message(code, text[0], text[1]);
    }

    /**
     * The label of a deduction line (§7.4). WITHHOLDING_TAX takes the table's {@code labelVi}, or
     * {@link #LABEL_WITHHOLDING_WITHOUT_TABLE} when {@code tableLabel} is null.
     */
    public static String lineLabel(String code, String tableLabel) {
        return switch (code) {
            case LINE_WITHHOLDING_TAX -> tableLabel == null ? LABEL_WITHHOLDING_WITHOUT_TABLE : tableLabel;
            case LINE_RESIDENT_TAX -> LABEL_RESIDENT_TAX;
            case LINE_HEALTH_INSURANCE -> LABEL_HEALTH_INSURANCE;
            case LINE_PENSION_INSURANCE -> LABEL_PENSION_INSURANCE;
            case LINE_EMPLOYMENT_INSURANCE -> LABEL_EMPLOYMENT_INSURANCE;
            case LINE_OTHER -> LABEL_OTHER;
            default -> throw new IllegalArgumentException("Unknown line code: " + code);
        };
    }

    /** The label of a separately paid item (§7.4). */
    public static String separateLabel(String code) {
        return switch (code) {
            case SEPARATE_RESIDENT_TAX -> LABEL_SEPARATE_RESIDENT_TAX;
            case SEPARATE_NATIONAL_HEALTH_INSURANCE -> LABEL_SEPARATE_NATIONAL_HEALTH_INSURANCE;
            case SEPARATE_NATIONAL_PENSION -> LABEL_SEPARATE_NATIONAL_PENSION;
            default -> throw new IllegalArgumentException("Unknown separately paid code: " + code);
        };
    }

    private static Map<String, String> ordered(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
