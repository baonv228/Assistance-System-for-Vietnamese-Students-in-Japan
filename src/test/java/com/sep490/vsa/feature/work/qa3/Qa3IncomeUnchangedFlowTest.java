package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract §6.5: saving payroll settings, tax settings and pay-record deductions changes none of the existing answers
 * ({@code /income}, {@code /overview}, {@code /summary}, {@code /export}, {@code /settings}): they are compared before
 * and after, for the same shifts and pay records.
 */
class Qa3IncomeUnchangedFlowTest extends Qa3Support {

    private Map<String, String> answers(long me) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        for (String url : new String[]{"/income?year=2026", "/income?year=2027", "/overview", "/summary",
                "/settings", "/export?from=2026-11-01&to=2026-12-31"}) {
            var result = getAs(me, BASE + url);
            assertThat(status(result)).as(url + ": " + body(result)).isEqualTo(200);
            out.put(url, body(result));
        }
        return out;
    }

    /** The answer without ApiResponse's own {@code timestamp} (the moment of the answer, not data). */
    private JsonNode withoutTimestamp(String answer) throws Exception {
        ObjectNode node = (ObjectNode) json.readTree(answer);
        node.remove("timestamp");
        return node;
    }

    @Test
    void theExistingAnswersStayTheSame() throws Exception {
        long me = member();
        long a = place(me, "Lawson", WAGE, 500);
        long b = place(me, "Kho", WAGE, null);
        shift150k(me, a, LocalDate.of(2026, 11, 2));
        shift50k(me, b, LocalDate.of(2026, 11, 4));
        shift(me, a, LocalDate.of(2026, 12, 21), 9, 0, 13, 0, false);                 // planned, next week
        JsonNode rec = record(me, a, "2026-11", 150_000, 500L, 140_000L, null);
        long recordId = rec.path("id").asLong();
        setJapanTime(LocalDateTime.of(2026, 12, 16, 12, 0));
        Map<String, String> before = answers(me);

        putPlacePayroll(me, a, with(kou(0), "residentTax", deducted(5_700), "payMonthOffset", 1));
        putPlacePayroll(me, b, with(otsu(), "paySourcePlaceId", a));
        putTax(me, taxSettings("RESIDENT", obj("status", "SEPARATE", "separateYen", 9_000),
                obj("status", "PAID_SEPARATELY", "monthlyYen", 2_000), obj("status", "EXEMPTED_OR_DEFERRED")));
        ok(putAs(me, BASE + "/pay-records/" + recordId, js(recordBody(a, "2026-11", 150_000, 500L, 140_000L,
                deductions(2_420L, 5_700L, 0L, null, null, null, null), true))), 200);

        Map<String, String> after = answers(me);
        for (String url : before.keySet()) {
            if (url.startsWith("/export")) {
                assertThat(after.get(url)).as(url).isEqualTo(before.get(url));
            } else {
                assertThat(withoutTimestamp(after.get(url))).as(url).isEqualTo(withoutTimestamp(before.get(url)));
            }
        }
    }
}
