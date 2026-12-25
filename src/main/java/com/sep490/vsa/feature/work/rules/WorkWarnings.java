package com.sep490.vsa.feature.work.rules;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared wording and helpers of the module (BR-W15). FINAL except {@link #prohibitedWorkplace}, which the core agent
 * implements.
 */
public final class WorkWarnings {

    /** Shown with every figure and as the first line of the CSV. */
    public static final String DISCLAIMER = "Số liệu do bạn tự nhập, để bạn tự theo dõi; không phải xác nhận của"
            + " Cục Quản lý Xuất nhập cảnh (出入国在留管理庁), nhà trường hay cơ quan thuế.";

    /** Shown with every amount of money (Phase 2/3): estimates before tax, never the pay or the tax. */
    public static final String INCOME_DISCLAIMER = "Thu nhập là ước tính trước thuế và các khoản khấu trừ, tính từ giờ"
            + " làm và mức lương bạn nhập; không phải số tiền nơi làm sẽ trả hay số thuế bạn phải nộp.";

    /**
     * The estimated payslips (GET /payroll): the requirement's own sentence (Q-02 A). It holds "thực nhận", allowed only
     * in {@link #PAYROLL_ALLOWED_PHRASES}.
     */
    public static final String PAYROLL_DISCLAIMER = "Lương thực nhận được hệ thống ước tính dựa trên thông tin công"
            + " việc và bảng thuế chính thức của Nhật Bản. Số tiền thực tế có thể thay đổi tùy theo bảng lương của"
            + " doanh nghiệp và kết quả quyết toán thuế.";

    /** Label of {@code netEstimateYen} on a payslip card (Q-02 A); always next to the gross and the word "ước tính". */
    public static final String NET_ESTIMATE_LABEL = "Lương thực nhận dự kiến";

    /**
     * The only texts that may hold "thực nhận" (contract §7.5): a wording check removes them first, then looks for
     * {@link #FORBIDDEN_PHRASES} and the money phrases "miễn thuế", "không phải nộp thuế", "thực nhận"…
     */
    public static final List<String> PAYROLL_ALLOWED_PHRASES = List.of(PAYROLL_DISCLAIMER, NET_ESTIMATE_LABEL);

    /**
     * Phrases no message of the module may contain (it must never claim the member is within the law). Tests scan the
     * Java messages and lib/work-view.js for them, case-insensitive.
     */
    public static final List<String> FORBIDDEN_PHRASES =
            List.of("hợp pháp", "an toàn", "được phép làm", "không vi phạm", "tuân thủ", "chắc chắn");

    private WorkWarnings() {
    }

    /**
     * PROHIBITED_WORKPLACE warning (severity LIMIT_EXCEEDED, ruleCode PROHIBITED_WORKPLACE, source and verification
     * from the rule's version, basis null, windowCount 1, dates null) for a place whose category is in the
     * "Có thể là cơ sở bị cấm" group. Message: "“{placeName}” thuộc loại “{categoryLabel}”. Du học sinh không được
     * làm thêm ở cơ sở thuộc loại này, kể cả việc rửa bát hay dọn dẹp. Hãy kiểm tra lại với nhà trường."
     * <p>
     * Never null: the version is the one in force on {@code today}; without one, the latest version of the rule; without
     * any, the official page {@link RuleBook#ISA_CONDITIONS_URL} marked UNVERIFIED (a danger warning is never dropped).
     * actualSeverity is LIMIT_EXCEEDED too (it is about the place, not about minutes); every number is null.
     */
    public static WorkWarning prohibitedWorkplace(String placeName, String categoryLabel, RuleBook rules,
                                                  java.time.LocalDate today) {
        Objects.requireNonNull(placeName, "placeName");
        Objects.requireNonNull(categoryLabel, "categoryLabel");
        Objects.requireNonNull(rules, "rules");
        Optional<RuleVersion> version = today == null ? Optional.empty()
                : rules.at(RuleBook.PROHIBITED_WORKPLACE, today);
        if (version.isEmpty()) {
            version = rules.versions().stream()
                    .filter(v -> RuleBook.PROHIBITED_WORKPLACE.equals(v.ruleCode()))
                    .max(Comparator.comparing(RuleVersion::effectiveFrom));
        }
        String sourceUrl = version.map(RuleVersion::sourceUrl).orElse(RuleBook.ISA_CONDITIONS_URL);
        String verification = version.map(RuleVersion::verification).orElse("UNVERIFIED");
        String message = "“" + placeName + "” thuộc loại “" + categoryLabel + "”. Du học sinh không được làm thêm ở"
                + " cơ sở thuộc loại này, kể cả việc rửa bát hay dọn dẹp. Hãy kiểm tra lại với nhà trường.";
        return new WorkWarning(RuleBook.PROHIBITED_WORKPLACE, Severity.LIMIT_EXCEEDED, Severity.LIMIT_EXCEEDED,
                RuleBook.PROHIBITED_WORKPLACE, message, null, null, null, null, null, null, null, sourceUrl,
                verification, null, null, false, false, 1, null);
    }

    /** Lowercase hex SHA-256 of the UTF-8 text. */
    public static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
