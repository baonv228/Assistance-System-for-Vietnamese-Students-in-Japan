package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks the QA fixtures themselves against the existing {@code /income} (no payroll code needed): the shifts of
 * {@link Qa3Support} give exactly the gross amounts the payroll tests assume (150,000 / 50,000 / 100,000 yen, no night or
 * overtime part, 10,000 yen of transport for one day), and a pay record keeps the amounts typed. If one of these fails,
 * a payroll flow test would fail for a reason that is not the payroll's.
 */
class Qa3FixtureSelfCheckFlowTest extends Qa3Support {

    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);

    private JsonNode november(long me) throws Exception {
        for (JsonNode m : ok(getAs(me, BASE + "/income?year=2026"), 200).path("months")) {
            if ("2026-11".equals(m.path("month").asText())) {
                return m;
            }
        }
        throw new AssertionError("no 2026-11 in /income");
    }

    @Test
    void theShiftFixturesGiveTheAmountsThePayrollTestsUse() throws Exception {
        long me = member();
        long a = placeWithWage(me, "Lawson");
        long id = shift150k(me, a, NOV_2);
        JsonNode actual = november(me).path("actual");
        assertThat(actual.path("grossYen").asLong()).isEqualTo(150_000);
        assertThat(actual.path("baseYen").asLong()).isEqualTo(150_000);
        assertThat(actual.path("nightYen").asLong()).isZero();
        assertThat(actual.path("overtimeYen").asLong()).isZero();
        assertThat(actual.path("transportYen").asLong()).isZero();

        long extra = shift50k(me, a, NOV_2.plusDays(1));
        assertThat(november(me).at("/actual/grossYen").asLong()).isEqualTo(200_000);
        ok(deleteAs(me, BASE + "/shifts/" + extra), 200);
        assertThat(november(me).at("/actual/grossYen").asLong()).isEqualTo(150_000);

        // the edit of Qa3PayrollFlowTest.tc20: 09:00–14:00 = 100,000
        Map<String, Object> body = obj("workPlaceId", a, "start", NOV_2.atTime(9, 0).format(MINUTE),
                "end", NOV_2.atTime(14, 0).format(MINUTE), "breakMinutes", 0, "completed", true);
        ResultActions edit = putAs(me, BASE + "/shifts/" + id, js(body));
        if (status(edit) == 409 && "WMSG-05".equals(tree(edit).at("/data/code").asText())) {
            body.put("confirmToken", tree(edit).at("/data/confirmToken").asText());
            edit = putAs(me, BASE + "/shifts/" + id, js(body));
        }
        ok(edit, 200);
        assertThat(november(me).at("/actual/grossYen").asLong()).isEqualTo(100_000);
    }

    @Test
    void transportIsCountedOncePerDay() throws Exception {
        long me = member();
        long a = place(me, "Lawson", WAGE, 10_000);
        shift150k(me, a, NOV_2);
        JsonNode actual = november(me).path("actual");
        assertThat(actual.path("transportYen").asLong()).isEqualTo(10_000);
        assertThat(actual.path("grossYen").asLong()).isEqualTo(160_000);
    }

    @Test
    void aPlaceWithoutWageEarnsNothingAndAPayRecordKeepsItsAmounts() throws Exception {
        long me = member();
        long a = place(me, "Chưa có lương", null, null);
        shift150k(me, a, NOV_2);
        JsonNode actual = november(me).path("actual");
        assertThat(actual.path("grossYen").asLong()).isZero();
        assertThat(actual.path("minutesWithoutWage").asInt()).isEqualTo(450);
        JsonNode rec = record(me, a, "2026-11", 150_000, 500L, 140_000L, null);
        assertThat(rec.path("grossYen").asLong()).isEqualTo(150_000);
        assertThat(rec.path("transportYen").asLong()).isEqualTo(500);
        assertThat(rec.path("netYen").asLong()).isEqualTo(140_000);
        assertThat(rec.path("month").asText()).isEqualTo("2026-11");
    }
}
