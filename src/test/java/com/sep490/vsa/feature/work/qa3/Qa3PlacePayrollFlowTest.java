package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of {@code GET|PUT /api/me/work/places/{id}/payroll} (contract §4.1, §6.2, §11.14, §11.22, §11.25,
 * §11.26, §11.29, §11.30, §11.33; Phase 1 TC-24 for the settings part).
 */
class Qa3PlacePayrollFlowTest extends Qa3Support {

    private String url(long place) {
        return BASE + "/places/" + place + "/payroll";
    }

    /** The answer's settings as a map, every key present (§11.30). */
    private Map<?, ?> settings(JsonNode answer) {
        return json.convertValue(answer.path("settings"), Map.class);
    }

    private static Map<String, Object> item(Object mode, Object yen) {
        return obj("mode", mode, "monthlyYen", yen);
    }

    @Test
    void aNeverSavedPlaceAnswersEveryKeyUnknown_11_30() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        JsonNode answer = getPlacePayroll(me, a);
        assertThat(answer.path("placeId").asLong()).isEqualTo(a);
        assertThat(answer.path("placeName").asText()).isEqualTo("Lawson");
        assertThat(answer.path("archived").asBoolean(true)).isFalse();
        Map<String, Object> expected = payroll(null, null, null, null, null, null, item(null, null),
                item(null, null), item(null, null), item(null, null), item(null, null));
        assertThat(settings(answer)).isEqualTo(expected);
        assertThat(answer.path("sharedBy")).isEmpty();
        assertThat(answer.path("sourceOptions")).isEmpty();
        assertThat(answer.path("otherKouSources")).isEmpty();
        assertThat(answer.has("changed")).isFalse();
    }

    @Test
    void savingNormalisesStoresAndSaysWhetherAnythingChanged() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        // §11.25: the first save writes even when every key is unknown
        JsonNode first = putPlacePayroll(me, a, obj());
        assertThat(first.path("changed").asBoolean()).isTrue();
        assertThat(putPlacePayroll(me, a, obj()).path("changed").asBoolean(true)).isFalse();
        // §11.14: an item null, absent or {"mode": null} is the same thing
        assertThat(putPlacePayroll(me, a, obj("residentTax", null, "healthInsurance", obj("mode", null)))
                .path("changed").asBoolean(true)).isFalse();

        Map<String, Object> full = payroll(null, "MONTHLY", 1, "KOU", 2, true, deducted(5_700),
                obj("mode", "NOT_APPLICABLE", "monthlyYen", 999), null, obj("mode", null), deducted(0));
        JsonNode saved = putPlacePayroll(me, a, full);
        assertThat(saved.path("changed").asBoolean()).isTrue();
        Map<String, Object> normalised = payroll(null, "MONTHLY", 1, "KOU", 2, true, item("DEDUCTED", 5_700),
                item("NOT_APPLICABLE", null), item(null, null), item(null, null), item("DEDUCTED", 0));
        assertThat(settings(saved)).isEqualTo(normalised);                         // monthlyYen dropped under NA
        assertThat(settings(getPlacePayroll(me, a))).isEqualTo(normalised);
        assertThat(putPlacePayroll(me, a, full).path("changed").asBoolean(true)).isFalse();
        // the normalised form is the same value
        assertThat(putPlacePayroll(me, a, payroll(null, "MONTHLY", 1, "KOU", 2, true, deducted(5_700), na(),
                item(null, null), null, deducted(0))).path("changed").asBoolean(true)).isFalse();
        // absent key = null
        JsonNode cleared = putPlacePayroll(me, a, obj("payPeriod", "OTHER"));
        assertThat(cleared.path("changed").asBoolean()).isTrue();
        assertThat(settings(cleared)).isEqualTo(payroll(null, "OTHER", null, null, null, null, item(null, null),
                item(null, null), item(null, null), item(null, null), item(null, null)));
    }

    @Test
    void underAnotherModeTheAmountIsDroppedWithoutBeingChecked_11_26() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        JsonNode saved = putPlacePayroll(me, a, with(kou(0), "healthInsurance",
                obj("mode", "NOT_APPLICABLE", "monthlyYen", "abc"), "otherDeduction",
                obj("mode", null, "monthlyYen", -5)));
        assertThat(saved.at("/settings/healthInsurance/monthlyYen").isNull()).isTrue();
        assertThat(saved.at("/settings/otherDeduction/monthlyYen").isNull()).isTrue();
    }

    @Test
    void tc24_everyRuleHasItsKeyAndMessage_6_2() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        record Case(Map<String, Object> body, String key, String message) {
        }
        List<Case> cases = List.of(
                new Case(obj("payPeriod", "WEEKLY"), "payPeriod", Qa3Texts.BAD_PAY_PERIOD),
                new Case(obj("payPeriod", 1), "payPeriod", Qa3Texts.BAD_PAY_PERIOD),
                new Case(obj("payMonthOffset", 3), "payMonthOffset", Qa3Texts.BAD_OFFSET),
                new Case(obj("payMonthOffset", -1), "payMonthOffset", Qa3Texts.BAD_OFFSET),
                new Case(obj("payMonthOffset", 1.5), "payMonthOffset", Qa3Texts.BAD_OFFSET),
                new Case(obj("payMonthOffset", "1"), "payMonthOffset", Qa3Texts.BAD_OFFSET),
                new Case(obj("payMonthOffset", true), "payMonthOffset", Qa3Texts.BAD_OFFSET),
                new Case(obj("withholdingColumn", "HEI"), "withholdingColumn", Qa3Texts.BAD_COLUMN),
                new Case(obj("withholdingColumn", "kou"), "withholdingColumn", Qa3Texts.BAD_COLUMN),
                new Case(obj("dependents", 8), "dependents", Qa3Texts.BAD_DEPENDENTS),
                new Case(obj("dependents", -1), "dependents", Qa3Texts.BAD_DEPENDENTS),
                new Case(obj("dependents", 4.5), "dependents", Qa3Texts.BAD_DEPENDENTS),
                new Case(obj("dependents", "4"), "dependents", Qa3Texts.BAD_DEPENDENTS),
                new Case(obj("workingStudent", "yes"), "workingStudent", Qa3Texts.BAD_VALUE),
                new Case(obj("workingStudent", 1), "workingStudent", Qa3Texts.BAD_VALUE),
                new Case(obj("residentTax", obj("mode", "SOMETIMES")), "residentTax.mode", Qa3Texts.BAD_MODE),
                new Case(obj("pensionInsurance", obj("mode", "DEDUCTED")), "pensionInsurance.monthlyYen",
                        Qa3Texts.MISSING_MONTHLY),
                new Case(obj("pensionInsurance", obj("mode", "DEDUCTED", "monthlyYen", null)),
                        "pensionInsurance.monthlyYen", Qa3Texts.MISSING_MONTHLY),
                new Case(obj("employmentInsurance", deducted(1_000_001)), "employmentInsurance.monthlyYen",
                        Qa3Texts.BAD_MONTHLY),
                new Case(obj("employmentInsurance", deducted(-1)), "employmentInsurance.monthlyYen",
                        Qa3Texts.BAD_MONTHLY),
                new Case(obj("otherDeduction", obj("mode", "DEDUCTED", "monthlyYen", 4.5)),
                        "otherDeduction.monthlyYen", Qa3Texts.BAD_MONTHLY),
                new Case(obj("otherDeduction", obj("mode", "DEDUCTED", "monthlyYen", "5000")),
                        "otherDeduction.monthlyYen", Qa3Texts.BAD_MONTHLY),
                new Case(obj("healthInsurance", "DEDUCTED"), "healthInsurance", Qa3Texts.BAD_VALUE),
                new Case(obj("healthInsurance", List.of()), "healthInsurance", Qa3Texts.BAD_VALUE),
                new Case(obj("healthInsurance", 5), "healthInsurance", Qa3Texts.BAD_VALUE),
                new Case(obj("paySourcePlaceId", "abc"), "paySourcePlaceId", Qa3Texts.SOURCE_NOT_MINE),
                new Case(obj("paySourcePlaceId", 999_999_999L), "paySourcePlaceId", Qa3Texts.SOURCE_NOT_MINE),
                new Case(obj("paySourcePlaceId", a), "paySourcePlaceId", Qa3Texts.SOURCE_ITSELF));
        for (Case c : cases) {
            JsonNode fields = fields(putAs(me, url(a), js(c.body())));
            assertThat(fields.path(c.key()).asText(null)).as(c.body() + " → " + fields).isEqualTo(c.message());
        }
        // 1,000,000 is the top of the range
        putPlacePayroll(me, a, obj("employmentInsurance", deducted(1_000_000)));
        // every problem at once
        JsonNode all = fields(putAs(me, url(a), js(obj("payPeriod", "X", "payMonthOffset", 9, "dependents", 8,
                "residentTax", obj("mode", "DEDUCTED")))));
        assertThat(all.path("payPeriod").asText()).isEqualTo(Qa3Texts.BAD_PAY_PERIOD);
        assertThat(all.path("payMonthOffset").asText()).isEqualTo(Qa3Texts.BAD_OFFSET);
        assertThat(all.path("dependents").asText()).isEqualTo(Qa3Texts.BAD_DEPENDENTS);
        assertThat(all.path("residentTax.monthlyYen").asText()).isEqualTo(Qa3Texts.MISSING_MONTHLY);
        // a body that is not an object
        for (String body : List.of("[]", "\"x\"", "5")) {
            assertField(putAs(me, url(a), body), "body", Qa3Texts.BAD_BODY);
        }
        // nothing was stored by the refused requests
        assertThat(getPlacePayroll(me, a).at("/settings/payPeriod").isNull()).isTrue();
    }

    @Test
    void sharingRulesFirstMatchingRuleWins_11_29() throws Exception {
        long me = member();
        long other = member();
        long a = place(me, "A Lawson", null, null);
        long b = place(me, "B kho", null, null);
        long c = place(me, "C FamilyMart", null, null);
        long theirs = place(other, "Của người khác", null, null);
        assertField(putAs(me, url(b), js(obj("paySourcePlaceId", theirs))), "paySourcePlaceId",
                Qa3Texts.SOURCE_NOT_MINE);
        JsonNode saved = putPlacePayroll(me, b, obj("paySourcePlaceId", a));
        assertThat(saved.at("/settings/paySourcePlaceId").asLong()).isEqualTo(a);
        // C → B, but B is paid on A's payslip
        assertField(putAs(me, url(c), js(obj("paySourcePlaceId", b))), "paySourcePlaceId", Qa3Texts.SOURCE_HAS_SOURCE);
        // A is the source of B: A cannot be paid on another payslip
        assertField(putAs(me, url(a), js(obj("paySourcePlaceId", c))), "paySourcePlaceId", Qa3Texts.SOURCE_OF_OTHERS);
        // A choosing itself: the "itself" rule comes first in the table
        assertField(putAs(me, url(a), js(obj("paySourcePlaceId", a))), "paySourcePlaceId", Qa3Texts.SOURCE_ITSELF);
        // A may still change its other fields while it is a source
        putPlacePayroll(me, a, kou(0));
        // with a source set, the other fields are still checked and stored as sent (§11.30)
        assertField(putAs(me, url(b), js(obj("paySourcePlaceId", a, "dependents", 9))), "dependents",
                Qa3Texts.BAD_DEPENDENTS);
        JsonNode kept = putPlacePayroll(me, b, with(otsu(), "paySourcePlaceId", a));
        assertThat(kept.at("/settings/withholdingColumn").asText()).isEqualTo("OTSU");
        assertThat(kept.at("/settings/paySourcePlaceId").asLong()).isEqualTo(a);

        JsonNode ofA = getPlacePayroll(me, a);
        assertThat(ids(ofA.path("sharedBy"))).containsExactly(b);
        assertThat(ids(ofA.path("sourceOptions"))).containsExactlyInAnyOrder(c);       // B has a source itself
        JsonNode ofC = getPlacePayroll(me, c);
        assertThat(ids(ofC.path("sourceOptions"))).containsExactlyInAnyOrder(a);
        assertThat(ids(ofC.path("otherKouSources"))).containsExactlyInAnyOrder(a);
        assertThat(ofC.path("sharedBy")).isEmpty();
        assertThat(ofC.path("sourceOptions").get(0).path("name").asText()).isEqualTo("A Lawson");
    }

    @Test
    void archivedPlacesCountAndCanBeEdited_11_33() throws Exception {
        long me = member();
        long a = place(me, "A", null, null);
        long old = place(me, "Cũ", null, null);
        putPlacePayroll(me, old, kou(0));
        archive(me, old);
        JsonNode archived = getPlacePayroll(me, old);
        assertThat(archived.path("archived").asBoolean()).isTrue();
        assertThat(putPlacePayroll(me, old, otsu()).path("changed").asBoolean()).isTrue();
        putPlacePayroll(me, old, kou(1));
        JsonNode ofA = getPlacePayroll(me, a);
        assertThat(ids(ofA.path("sourceOptions"))).containsExactly(old);
        assertThat(ids(ofA.path("otherKouSources"))).containsExactly(old);
        // a 甲 place paid on another's payslip is no source: not listed
        putPlacePayroll(me, old, with(kou(0), "paySourcePlaceId", a));
        assertThat(getPlacePayroll(me, a).path("otherKouSources")).isEmpty();
    }

    @Test
    void deletingASourceClearsTheReferences_6_2() throws Exception {
        long me = member();
        long a = place(me, "A", null, null);
        long b = place(me, "B", null, null);
        putPlacePayroll(me, a, kou(0));
        putPlacePayroll(me, b, with(otsu(), "paySourcePlaceId", a));
        ok(deleteAs(me, BASE + "/places/" + a), 200);
        JsonNode ofB = getPlacePayroll(me, b);
        assertThat(ofB.at("/settings/paySourcePlaceId").isNull()).as(ofB.toString()).isTrue();
        assertThat(ofB.at("/settings/withholdingColumn").asText()).isEqualTo("OTSU");   // the rest is kept
    }

    @Test
    void anotherMembersOrAMissingPlaceIsNotFound() throws Exception {
        long me = member();
        long other = member();
        long theirs = place(other, "Của người khác", null, null);
        putPlacePayroll(other, theirs, kou(0));
        assertNotFound(getAs(me, url(theirs)), WMSG01);
        assertNotFound(putAs(me, url(theirs), js(otsu())), WMSG01);
        assertNotFound(getAs(me, url(999_999_999L)), WMSG01);
        assertNotFound(putAs(me, url(999_999_999L), js(otsu())), WMSG01);
        assertThat(getPlacePayroll(other, theirs).at("/settings/withholdingColumn").asText()).isEqualTo("KOU");
    }
}
