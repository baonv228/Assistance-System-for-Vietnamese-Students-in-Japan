package com.sep490.vsa.feature.work.income;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Comparison with reference thresholds (Phase 3, BR-W13, D-26). Spring-free. Never says what tax is owed and never
 * "miễn thuế" (REG-TAX-03).
 * <p>
 * CONTRACT (core agent implements and unit tests; signature fixed): one status per threshold, in the given order.
 * NEAR from 90 % ("cần chốt": {@link #NEAR_PERCENT}). Messages ({x} income, {a} amount, {r} |remaining|, all through
 * {@link Yen#format}; " (số liệu chưa xác minh)" appended to the label part when the row is UNVERIFIED):
 * <ul>
 *   <li>BELOW: "Thu nhập ước tính để so mốc là {x}, thấp hơn mốc tham khảo “{label}” ({a}) {r}."</li>
 *   <li>NEAR: "Thu nhập ước tính để so mốc là {x}, sắp đạt mốc tham khảo “{label}” ({a}), còn {r}."</li>
 *   <li>OVER: "Thu nhập ước tính để so mốc là {x}, cao hơn mốc tham khảo “{label}” ({a}) {r}. Hãy hỏi nơi làm hoặc
 *       cơ quan thuế về nghĩa vụ thuế của bạn."</li>
 * </ul>
 * Implementation notes (core agent): the label part is the quoted label, so an UNVERIFIED row reads "… mốc tham khảo
 * “{label}” (số liệu chưa xác minh) ({a}) …". NEAR = income × 100 ≥ amount × {@link #NEAR_PERCENT} and income ≤ amount
 * (whole-number arithmetic, no rounding); an amount of 0 is NEAR at income 0 and OVER above it.
 */
public final class ThresholdCheck {

    /** NEAR starts at this share of the amount. */
    public static final int NEAR_PERCENT = 90;

    public static final String BELOW = "BELOW";
    public static final String NEAR = "NEAR";
    public static final String OVER = "OVER";

    static final String UNVERIFIED_NOTE = " (số liệu chưa xác minh)";

    private ThresholdCheck() {
    }

    /** One status per threshold, in the given order. */
    public static List<ThresholdStatus> compare(long incomeYen, List<IncomeThreshold> thresholds) {
        Objects.requireNonNull(thresholds, "thresholds");
        List<ThresholdStatus> out = new ArrayList<>(thresholds.size());
        for (IncomeThreshold threshold : thresholds) {
            out.add(status(incomeYen, threshold));
        }
        return out;
    }

    private static ThresholdStatus status(long income, IncomeThreshold threshold) {
        long amount = threshold.amountYen();
        long remaining = amount - income;
        String level = level(income, amount);
        String label = "“" + threshold.label() + "”" + (threshold.verified() ? "" : UNVERIFIED_NOTE);
        String head = "Thu nhập ước tính để so mốc là " + Yen.format(income) + ", ";
        String a = Yen.format(amount);
        String r = Yen.format(Math.abs(remaining));
        String message = switch (level) {
            case OVER -> head + "cao hơn mốc tham khảo " + label + " (" + a + ") " + r + ". Hãy hỏi nơi làm hoặc cơ"
                    + " quan thuế về nghĩa vụ thuế của bạn.";
            case NEAR -> head + "sắp đạt mốc tham khảo " + label + " (" + a + "), còn " + r + ".";
            default -> head + "thấp hơn mốc tham khảo " + label + " (" + a + ") " + r + ".";
        };
        return new ThresholdStatus(threshold, income, level, remaining, message);
    }

    /** BELOW (&lt; 90 % of the amount), NEAR (90 % ≤ income ≤ amount), OVER (&gt; amount). */
    static String level(long income, long amount) {
        if (income > amount) {
            return OVER;
        }
        // income × 100 ≥ amount × 90 in whole numbers (amounts are at most 100,000,000 yen; overflow throws)
        return Math.multiplyExact(income, 100L) >= Math.multiplyExact(amount, (long) NEAR_PERCENT) ? NEAR : BELOW;
    }
}
