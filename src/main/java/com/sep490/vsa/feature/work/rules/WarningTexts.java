package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.WorkFormat;

/**
 * Vietnamese sentences of the warnings (contract §5, BR-W15): they state figures against a limit and never claim the
 * member is within the law. "dự kiến" (forecast) when the level comes from minutes still planned, "đã ghi nhận"
 * (recorded) when the completed minutes alone reach the same level; the figure shown is the one the word names
 * (forecast or actual), so the sentence stays true when planned minutes come on top. Spring-free.
 */
final class WarningTexts {

    static final String BASIS_ROLLING = "ROLLING_7_DAYS";
    static final String BASIS_PER_DAY = "PER_DAY";
    static final String BASIS_PER_SHIFT = "PER_SHIFT";
    static final String BASIS_PER_WEEK = "PER_WEEK";
    static final String WEEK_BASIS_NOTE =
            "Tuần tính từ thứ Hai đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ ngày khác.";
    static final String TERM_BASIS_NOTE = "Cách tính thận trọng: xét mọi 7 ngày liên tiếp.";
    static final String ALLOCATION_NOTE = "Kết quả phụ thuộc cách tính ca qua nửa đêm.";

    private WarningTexts() {
    }

    /** Warning code: rule code + level (TERM_WEEK_EXCEEDED, VACATION_DAY_REACHED, MIXED_WINDOW_INFO…). */
    static String code(String ruleCode, Severity severity) {
        String level = switch (severity) {
            case LIMIT_EXCEEDED -> "EXCEEDED";
            case LIMIT_REACHED -> "REACHED";
            case WARNING -> "WARNING";
            case INFO -> "INFO";
            case NORMAL -> "NORMAL";
        };
        return ruleCode + "_" + level;
    }

    static String basis(String ruleCode) {
        return switch (ruleCode) {
            case RuleBook.TERM_WEEK -> BASIS_ROLLING;
            case RuleBook.VACATION_DAY, RuleBook.LABOR_DAY -> BASIS_PER_DAY;
            case RuleBook.LABOR_BREAK -> BASIS_PER_SHIFT;
            case RuleBook.LABOR_WEEK -> BASIS_PER_WEEK;
            default -> null;
        };
    }

    static String basisNote(String ruleCode, boolean allocationSensitive) {
        if (RuleBook.TERM_WEEK.equals(ruleCode)) {
            return allocationSensitive ? TERM_BASIS_NOTE + " " + ALLOCATION_NOTE : TERM_BASIS_NOTE;
        }
        if (RuleBook.LABOR_WEEK.equals(ruleCode)) {
            return allocationSensitive ? WEEK_BASIS_NOTE + " " + ALLOCATION_NOTE : WEEK_BASIS_NOTE;
        }
        return allocationSensitive ? ALLOCATION_NOTE : null;
    }

    /** True when the completed minutes alone reach the check's level. */
    static boolean recorded(WindowCheck check) {
        return check.actualSeverity().compareTo(check.severity()) >= 0;
    }

    /**
     * The sentence of a warning standing for {@code windowCount} consecutive windows / dates whose worst is
     * {@code check}; {@code shift} is the shift of a LABOR_BREAK check (null otherwise or when unknown).
     */
    static String message(WindowCheck check, int windowCount, ShiftSpan shift) {
        return switch (check.ruleCode()) {
            case RuleBook.TERM_WEEK -> termWeek(check) + windows(windowCount);
            case RuleBook.VACATION_DAY -> vacationDay(check) + days(windowCount);
            case RuleBook.MIXED_WINDOW -> "7 ngày " + WorkFormat.range(check.from(), check.to())
                    + " có cả ngày học và ngày nghỉ dài, tổng cộng " + WorkFormat.minutes(check.forecastMinutes())
                    + ". Quy định không nói rõ cách tính trường hợp này; hãy hỏi nhà trường." + windows(windowCount);
            case RuleBook.LABOR_DAY -> "Ngày " + WorkFormat.date(check.to()) + " bạn làm "
                    + WorkFormat.minutes(check.forecastMinutes()) + " ở tất cả nơi làm cộng lại, quá "
                    + WorkFormat.minutes(limitOr(check, 480)) + "/ngày giờ chuẩn của Luật Lao động; phần vượt có thể"
                    + " được tính là làm thêm giờ.";
            case RuleBook.LABOR_BREAK -> laborBreak(check, shift);
            case RuleBook.LABOR_WEEK -> "Tuần " + WorkFormat.range(check.from(), check.to()) + " bạn làm "
                    + WorkFormat.minutes(check.forecastMinutes()) + " ở tất cả nơi làm cộng lại, quá "
                    + WorkFormat.minutes(limitOr(check, 2400)) + "/tuần giờ chuẩn của Luật Lao động; phần vượt có thể"
                    + " được tính là làm thêm giờ.";
            default -> "Ngày " + WorkFormat.range(check.from(), check.to()) + ": tổng giờ "
                    + WorkFormat.minutes(check.forecastMinutes()) + ".";
        };
    }

    private static String termWeek(WindowCheck check) {
        boolean recorded = recorded(check);
        int shown = recorded ? check.actualMinutes() : check.forecastMinutes();
        int limit = limitOr(check, 0);
        String head = "Tổng giờ " + (recorded ? "đã ghi nhận" : "dự kiến") + " của 7 ngày "
                + WorkFormat.range(check.from(), check.to());
        return switch (check.severity()) {
            case LIMIT_EXCEEDED -> head + " là " + WorkFormat.minutes(shown) + ", vượt "
                    + WorkFormat.minutes(shown - limit) + " so với giới hạn " + WorkFormat.minutes(limit) + ".";
            case LIMIT_REACHED -> head + " đạt đúng giới hạn " + WorkFormat.minutes(limit) + ".";
            default -> head + " là " + WorkFormat.minutes(shown) + ", sắp đạt giới hạn " + WorkFormat.minutes(limit)
                    + ".";
        };
    }

    private static String vacationDay(WindowCheck check) {
        boolean recorded = recorded(check);
        int shown = recorded ? check.actualMinutes() : check.forecastMinutes();
        int limit = limitOr(check, 0);
        String head = "Ngày " + WorkFormat.date(check.to()) + " (kỳ nghỉ dài): tổng giờ "
                + (recorded ? "đã ghi nhận" : "dự kiến");
        if (check.severity() == Severity.LIMIT_REACHED) {
            return head + " đạt đúng giới hạn " + WorkFormat.minutes(limit) + "/ngày.";
        }
        return head + " là " + WorkFormat.minutes(shown) + ", vượt " + WorkFormat.minutes(shown - limit)
                + " so với giới hạn " + WorkFormat.minutes(limit) + "/ngày.";
    }

    private static String laborBreak(WindowCheck check, ShiftSpan shift) {
        String rule = "; Luật Lao động yêu cầu nghỉ ít nhất 45 phút khi làm quá 6 giờ, 60 phút khi quá 8 giờ.";
        if (shift == null) {
            return "Ca ngày " + WorkFormat.date(check.to()) + " làm " + WorkFormat.minutes(check.forecastMinutes())
                    + " nhưng thời gian nghỉ ngắn hơn mức này" + rule;
        }
        return "Ca " + WorkFormat.date(shift.start().toLocalDate()) + " " + WorkFormat.time(shift.start()) + " làm "
                + WorkFormat.minutes(shift.minutes()) + " nhưng chỉ nghỉ " + shift.breakMinutes() + " phút" + rule;
    }

    private static String windows(int windowCount) {
        return windowCount > 1 ? " (" + windowCount + " khoảng 7 ngày liên tiếp ở mức này.)" : "";
    }

    private static String days(int windowCount) {
        return windowCount > 1 ? " (" + windowCount + " ngày liên tiếp ở mức này.)" : "";
    }

    private static int limitOr(WindowCheck check, int fallback) {
        return check.limitMinutes() == null ? fallback : check.limitMinutes();
    }
}
