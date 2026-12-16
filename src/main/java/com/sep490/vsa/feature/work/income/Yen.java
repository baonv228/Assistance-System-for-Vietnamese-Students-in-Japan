package com.sep490.vsa.feature.work.income;

/**
 * Money arithmetic of the income estimate (D-19). Amounts are whole yen in {@code long}; a component of one month at one
 * place is accumulated exactly as a numerator (e.g. wage × minutes, or wage × minutes × percent) and divided once,
 * rounding half up (0.5 yen → 1 yen). Never floating point. FINAL.
 */
public final class Yen {

    private Yen() {
    }

    /** numerator / denominator rounded half up; both ≥ 0, denominator &gt; 0. */
    public static long roundHalfUp(long numerator, long denominator) {
        if (numerator < 0 || denominator <= 0) {
            throw new IllegalArgumentException("numerator ≥ 0 and denominator > 0");
        }
        return (numerator + denominator / 2) / denominator;
    }

    /** Vietnamese wording: 88000 → "88.000 yên", 0 → "0 yên", -1500 → "-1.500 yên". */
    public static String format(long yen) {
        String sign = yen < 0 ? "-" : "";
        String digits = Long.toString(Math.abs(yen));
        StringBuilder out = new StringBuilder();
        int lead = digits.length() % 3;
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (i - lead) % 3 == 0) {
                out.append('.');
            }
            out.append(digits.charAt(i));
        }
        return sign + out + " yên";
    }
}
