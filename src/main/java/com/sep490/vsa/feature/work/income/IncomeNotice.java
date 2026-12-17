package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.rules.Severity;

import java.time.LocalDate;

/**
 * A notice about money (Phase 2/3), sent as JSON as it is. Hour warnings stay {@code WorkWarning}. FINAL.
 * <p>
 * Codes: MIN_WAGE_BELOW (WARNING), NIGHT_PREMIUM_LOW (INFO), NO_WAGE (INFO), NIGHT_ESTIMATED (INFO),
 * OVERTIME_ESTIMATED (INFO), NO_PREFECTURE (INFO).
 *
 * @param message      Vietnamese sentence; never claims the member is "legal", "safe", "exempt" (BR-W15,
 *                     {@code WorkWarnings.FORBIDDEN_PHRASES})
 * @param placeId      the place it is about, null when about all
 * @param from         first date it is about (Japan), or null
 * @param to           last date it is about (inclusive), or null
 * @param amountYen    the member's figure (e.g. the hourly wage), or null
 * @param referenceYen the reference (e.g. the minimum wage), or null
 * @param minutes      minutes it is about (e.g. without a wage), or null
 * @param sourceUrl    official source, or null
 * @param verification "VERIFIED" / "UNVERIFIED" of the source, or null
 * @param verifiedOn   when the team checked the source, or null
 */
public record IncomeNotice(String code, Severity severity, String message, Long placeId, LocalDate from, LocalDate to,
                           Long amountYen, Long referenceYen, Integer minutes, String sourceUrl, String verification,
                           LocalDate verifiedOn) {
}
