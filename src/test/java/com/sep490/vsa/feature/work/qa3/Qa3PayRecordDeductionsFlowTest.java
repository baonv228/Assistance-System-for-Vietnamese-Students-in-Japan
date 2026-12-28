package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of the pay-record deductions (contract §4.3, §6.4, §11.22, §11.23, §11.29; Phase 1 TC-24 for the
 * pay-record part).
 */
class Qa3PayRecordDeductionsFlowTest extends Qa3Support {

    private static final String RECORDS = BASE + "/pay-records";
    private static final List<String> FIELDS = List.of("incomeTaxYen", "residentTaxYen", "healthInsuranceYen",
            "pensionYen", "employmentInsuranceYen", "otherYen", "nontaxableOtherYen");

    private static void assertDeductions(JsonNode deductions, Long... values) {
        assertThat(deductions.isObject()).as(String.valueOf(deductions)).isTrue();
        for (int i = 0; i < FIELDS.size(); i++) {
            assertThat(yen(deductions.path(FIELDS.get(i)))).as(FIELDS.get(i) + " of " + deductions)
                    .isEqualTo(values[i]);
        }
    }

    private JsonNode listed(long me, long id) throws Exception {
        for (JsonNode r : ok(getAs(me, RECORDS + "?year=2026"), 200).path("records")) {
            if (r.path("id").asLong() == id) {
                return r;
            }
        }
        throw new AssertionError("record " + id + " not listed");
    }

    private JsonNode put(long me, long id, Map<String, Object> body) throws Exception {
        return ok(putAs(me, RECORDS + "/" + id, js(body)), 200);
    }

    @Test
    void deductionsAreStoredAndAnsweredEverywhere() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        JsonNode created = record(me, a, "2026-11", 150_000, 10_000L, 140_000L,
                deductions(2_420L, 5_700L, null, null, 0L, null, null));
        assertDeductions(created.path("deductions"), 2_420L, 5_700L, null, null, 0L, null, null);
        long id = created.path("id").asLong();
        assertDeductions(listed(me, id).path("deductions"), 2_420L, 5_700L, null, null, 0L, null, null);
        // the existing fields are unchanged
        assertThat(created.path("grossYen").asLong()).isEqualTo(150_000);
        assertThat(created.path("transportYen").asLong()).isEqualTo(10_000);
        assertThat(created.path("netYen").asLong()).isEqualTo(140_000);
    }

    @Test
    void noDeductionsReadNull() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        assertThat(record(me, a, "2026-07", 1_000, null, null, null).path("deductions").isNull()).isTrue();
        assertThat(ok(postAs(me, RECORDS, js(recordBody(a, "2026-08", 1_000, null, null, null, true))), 201)
                .at("/record/deductions").isNull()).isTrue();
        assertThat(ok(postAs(me, RECORDS, js(recordBody(a, "2026-09", 1_000, null, null, obj(), true))), 201)
                .at("/record/deductions").isNull()).isTrue();
        assertThat(record(me, a, "2026-10", 1_000, null, null,
                deductions(null, null, null, null, null, null, null)).path("deductions").isNull()).isTrue();
    }

    @Test
    void aPutWithoutTheKeyKeepsThemNullOrAllNullClears_6_4() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        long id = record(me, a, "2026-11", 150_000, null, null, deductions(2_420L, null, null, null, null, null, null))
                .path("id").asLong();
        JsonNode same = put(me, id, recordBody(a, "2026-11", 150_000, null, null, null, false));
        assertThat(same.path("changed").asBoolean(true)).isFalse();
        assertDeductions(same.at("/record/deductions"), 2_420L, null, null, null, null, null, null);
        JsonNode grossChanged = put(me, id, recordBody(a, "2026-11", 160_000, null, null, null, false));
        assertThat(grossChanged.path("changed").asBoolean()).isTrue();
        assertDeductions(grossChanged.at("/record/deductions"), 2_420L, null, null, null, null, null, null);
        JsonNode replaced = put(me, id, recordBody(a, "2026-11", 160_000, null, null,
                deductions(null, 5_700L, null, null, null, null, null), true));
        assertThat(replaced.path("changed").asBoolean()).isTrue();
        assertDeductions(replaced.at("/record/deductions"), null, 5_700L, null, null, null, null, null);
        JsonNode cleared = put(me, id, recordBody(a, "2026-11", 160_000, null, null, null, true));
        assertThat(cleared.path("changed").asBoolean()).isTrue();
        assertThat(cleared.at("/record/deductions").isNull()).isTrue();
        put(me, id, recordBody(a, "2026-11", 160_000, null, null, deductions(1L, null, null, null, null, null, null),
                true));
        JsonNode allNull = put(me, id, recordBody(a, "2026-11", 160_000, null, null,
                deductions(null, null, null, null, null, null, null), true));
        assertThat(allNull.path("changed").asBoolean()).isTrue();
        assertThat(allNull.at("/record/deductions").isNull()).isTrue();
        assertThat(listed(me, id).path("deductions").isNull()).isTrue();
    }

    @Test
    void tc24_everyRuleHasItsKeyAndMessage_6_4() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        for (String field : FIELDS) {
            for (Object bad : new Object[]{-1, 2_000_001, 4.5, "5", true}) {
                Map<String, Object> d = deductions(null, null, null, null, null, null, null);
                d.put(field, bad);
                assertField(postAs(me, RECORDS, js(recordBody(a, "2026-11", 2_000_000, null, null, d, true))),
                        "deductions." + field, Qa3Texts.BAD_DEDUCTION_YEN);
            }
        }
        // Σ of the six withheld amounts ≤ gross (nontaxableOther is not one of them)
        assertField(postAs(me, RECORDS, js(recordBody(a, "2026-11", 10_000, null, null,
                deductions(6_000L, 2_000L, 1_000L, 500L, 300L, 201L, null), true))), "deductions",
                Qa3Texts.DEDUCTIONS_OVER_GROSS);
        // transport + nontaxableOther ≤ gross
        assertField(postAs(me, RECORDS, js(recordBody(a, "2026-11", 10_000, 6_000L, null,
                deductions(null, null, null, null, null, null, 4_001L), true))), "deductions.nontaxableOtherYen",
                Qa3Texts.NONTAXABLE_OVER_GROSS);
        assertField(postAs(me, RECORDS, js(recordBody(a, "2026-11", 10_000, null, null,
                deductions(null, null, null, null, null, null, 10_001L), true))), "deductions.nontaxableOtherYen",
                Qa3Texts.NONTAXABLE_OVER_GROSS);
        // not an object
        for (Object bad : new Object[]{"x", 5, List.of(), true}) {
            assertField(postAs(me, RECORDS, js(recordBody(a, "2026-11", 10_000, null, null, bad, true))),
                    "deductions", Qa3Texts.BAD_VALUE);
        }
        assertThat(ok(getAs(me, RECORDS + "?year=2026"), 200).path("records")).as("nothing stored").isEmpty();
        // the limits themselves are accepted: Σ = gross, transport + nontaxableOther = gross, 2,000,000
        JsonNode atLimits = record(me, a, "2026-11", 10_000, 6_000L, null,
                deductions(6_000L, 2_000L, 1_000L, 500L, 300L, 200L, 4_000L));
        assertDeductions(atLimits.path("deductions"), 6_000L, 2_000L, 1_000L, 500L, 300L, 200L, 4_000L);
        record(me, a, "2026-10", 2_000_000, null, null, deductions(2_000_000L, null, null, null, null, null, null));
    }

    @Test
    void aPutWithoutTheKeyChecksTheKeptDeductionsAgain_11_23() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        long id = record(me, a, "2026-11", 100_000, null, null,
                deductions(30_000L, 60_000L, null, null, null, null, null)).path("id").asLong();
        assertField(putAs(me, RECORDS + "/" + id, js(recordBody(a, "2026-11", 80_000, null, null, null, false))),
                "deductions", Qa3Texts.DEDUCTIONS_OVER_GROSS);
        long other = record(me, a, "2026-10", 100_000, null, null,
                deductions(null, null, null, null, null, null, 50_000L)).path("id").asLong();
        assertField(putAs(me, RECORDS + "/" + other, js(recordBody(a, "2026-10", 100_000, 60_000L, null, null,
                false))), "deductions.nontaxableOtherYen", Qa3Texts.NONTAXABLE_OVER_GROSS);
        // nothing changed
        assertThat(listed(me, id).path("grossYen").asLong()).isEqualTo(100_000);
        assertThat(listed(me, other).path("transportYen").isNull()).isTrue();
    }
}
