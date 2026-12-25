package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of {@code GET|PUT /api/me/work/tax-settings} (contract §4.2, §6.3, §11.25, §11.29, §11.30, §11.32).
 */
class Qa3TaxSettingsFlowTest extends Qa3Support {

    private static final String URL = BASE + "/tax-settings";

    private Map<?, ?> settings(JsonNode answer) {
        return json.convertValue(answer.path("settings"), Map.class);
    }

    private static Map<String, Object> unknownEverywhere() {
        return taxSettings(null, obj("status", null, "separateYen", null), obj("status", null, "monthlyYen", null),
                obj("status", null, "monthlyYen", null));
    }

    @Test
    void aMemberWithoutSettingsReadsEveryKeyUnknownAndUnsaved() throws Exception {
        long me = member();
        JsonNode answer = ok(getAs(me, URL), 200);
        assertThat(settings(answer)).isEqualTo(unknownEverywhere());
        assertThat(answer.path("saved").asBoolean(true)).isFalse();
        assertThat(payroll(me, 2026).path("memberSettingsSaved").asBoolean(true)).isFalse();
    }

    @Test
    void theFirstSaveWritesEvenWhenEverythingIsUnknown_11_25_11_32() throws Exception {
        long me = member();
        JsonNode first = putTax(me, obj());
        assertThat(first.path("changed").asBoolean()).isTrue();
        assertThat(first.path("saved").asBoolean()).isTrue();
        assertThat(settings(first)).isEqualTo(unknownEverywhere());
        assertThat(ok(getAs(me, URL), 200).path("saved").asBoolean()).isTrue();
        assertThat(payroll(me, 2026).path("memberSettingsSaved").asBoolean()).isTrue();
        assertThat(putTax(me, unknownEverywhere()).path("changed").asBoolean(true)).isFalse();
    }

    @Test
    void savingNormalisesAndDropsAmountsOfOtherStatuses() throws Exception {
        long me = member();
        Map<String, Object> body = taxSettings("RESIDENT", obj("status", "SEPARATE", "separateYen", 9_000),
                obj("status", "PAID_SEPARATELY", "monthlyYen", 2_000),
                obj("status", "EXEMPTED_OR_DEFERRED", "monthlyYen", 17_000));
        JsonNode saved = putTax(me, body);
        assertThat(saved.path("changed").asBoolean()).isTrue();
        Map<String, Object> normalised = taxSettings("RESIDENT", obj("status", "SEPARATE", "separateYen", 9_000),
                obj("status", "PAID_SEPARATELY", "monthlyYen", 2_000),
                obj("status", "EXEMPTED_OR_DEFERRED", "monthlyYen", null));
        assertThat(settings(saved)).isEqualTo(normalised);
        assertThat(settings(ok(getAs(me, URL), 200))).isEqualTo(normalised);
        assertThat(putTax(me, body).path("changed").asBoolean(true)).isFalse();
        // amounts are optional, and dropped (unchecked) under another status
        JsonNode other = putTax(me, taxSettings("NON_RESIDENT", obj("status", "PAYROLL", "separateYen", "abc"),
                obj("status", "NOT_APPLICABLE", "monthlyYen", -1), obj("status", "PAID_SEPARATELY")));
        assertThat(other.path("changed").asBoolean()).isTrue();
        assertThat(settings(other)).isEqualTo(taxSettings("NON_RESIDENT", obj("status", "PAYROLL", "separateYen", null),
                obj("status", "NOT_APPLICABLE", "monthlyYen", null), obj("status", "PAID_SEPARATELY", "monthlyYen", null)));
        // the top of each range
        putTax(me, taxSettings("RESIDENT", obj("status", "SEPARATE", "separateYen", 1_000_000),
                obj("status", "PAID_SEPARATELY", "monthlyYen", 200_000), obj("status", "PAID_SEPARATELY",
                        "monthlyYen", 0)));
    }

    @Test
    void everyRuleHasItsKeyAndMessage_6_3() throws Exception {
        long me = member();
        record Case(Map<String, Object> body, String key, String message) {
        }
        List<Case> cases = List.of(
                new Case(obj("residency", "TOURIST"), "residency", Qa3Texts.BAD_RESIDENCY),
                new Case(obj("residency", 1), "residency", Qa3Texts.BAD_RESIDENCY),
                new Case(obj("residentTax", obj("status", "LATER")), "residentTax.status", Qa3Texts.BAD_RESIDENT_TAX),
                new Case(obj("residentTax", obj("status", "SEPARATE", "separateYen", 1_000_001)),
                        "residentTax.separateYen", Qa3Texts.BAD_SEPARATE_YEN),
                new Case(obj("residentTax", obj("status", "SEPARATE", "separateYen", -1)),
                        "residentTax.separateYen", Qa3Texts.BAD_SEPARATE_YEN),
                new Case(obj("residentTax", obj("status", "SEPARATE", "separateYen", "9000")),
                        "residentTax.separateYen", Qa3Texts.BAD_SEPARATE_YEN),
                new Case(obj("residentTax", obj("status", "SEPARATE", "separateYen", 9000.5)),
                        "residentTax.separateYen", Qa3Texts.BAD_SEPARATE_YEN),
                new Case(obj("nationalHealthInsurance", obj("status", "STUDENT")), "nationalHealthInsurance.status",
                        Qa3Texts.BAD_INSURANCE_STATUS),
                new Case(obj("nationalPension", obj("status", "DEFERRED")), "nationalPension.status",
                        Qa3Texts.BAD_INSURANCE_STATUS),
                new Case(obj("nationalHealthInsurance", obj("status", "PAID_SEPARATELY", "monthlyYen", 200_001)),
                        "nationalHealthInsurance.monthlyYen", Qa3Texts.BAD_INSURANCE_YEN),
                new Case(obj("nationalPension", obj("status", "PAID_SEPARATELY", "monthlyYen", 4.5)),
                        "nationalPension.monthlyYen", Qa3Texts.BAD_INSURANCE_YEN),
                new Case(obj("nationalPension", obj("status", "PAID_SEPARATELY", "monthlyYen", true)),
                        "nationalPension.monthlyYen", Qa3Texts.BAD_INSURANCE_YEN),
                new Case(obj("residentTax", "SEPARATE"), "residentTax", Qa3Texts.BAD_VALUE),
                new Case(obj("nationalHealthInsurance", List.of()), "nationalHealthInsurance", Qa3Texts.BAD_VALUE),
                new Case(obj("nationalPension", 3), "nationalPension", Qa3Texts.BAD_VALUE));
        for (Case c : cases) {
            JsonNode fields = fields(putAs(me, URL, js(c.body())));
            assertThat(fields.path(c.key()).asText(null)).as(c.body() + " → " + fields).isEqualTo(c.message());
        }
        JsonNode all = fields(putAs(me, URL, js(obj("residency", "X", "residentTax", obj("status", "X"),
                "nationalPension", obj("status", "PAID_SEPARATELY", "monthlyYen", -5)))));
        assertThat(all.path("residency").asText()).isEqualTo(Qa3Texts.BAD_RESIDENCY);
        assertThat(all.path("residentTax.status").asText()).isEqualTo(Qa3Texts.BAD_RESIDENT_TAX);
        assertThat(all.path("nationalPension.monthlyYen").asText()).isEqualTo(Qa3Texts.BAD_INSURANCE_YEN);
        for (String body : List.of("[]", "\"x\"", "5")) {
            assertField(putAs(me, URL, body), "body", Qa3Texts.BAD_BODY);
        }
        assertThat(ok(getAs(me, URL), 200).path("saved").asBoolean(true)).as("nothing stored").isFalse();
    }

    @Test
    void theAlertSwitchKeepsTheTaxSettings_6_3() throws Exception {
        long me = member();
        putTax(me, resident());
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"), 200);
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":true}"), 200);
        JsonNode answer = ok(getAs(me, URL), 200);
        assertThat(answer.path("saved").asBoolean()).isTrue();
        assertThat(answer.at("/settings/residency").asText()).isEqualTo("RESIDENT");
        assertThat(answer.at("/settings/residentTax/status").asText()).isEqualTo("NOT_YET");
        // and the tax settings keep the alert switch
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"), 200);
        putTax(me, with(resident(), "residency", "NON_RESIDENT"));
        assertThat(ok(getAs(me, BASE + "/settings"), 200).path("alertsEnabled").asBoolean(true)).isFalse();
    }

    @Test
    void eachMemberHasTheirOwnSettings() throws Exception {
        long me = member();
        long other = member();
        putTax(me, resident());
        assertThat(ok(getAs(other, URL), 200).path("saved").asBoolean(true)).isFalse();
        assertThat(ok(getAs(other, URL), 200).at("/settings/residency").isNull()).isTrue();
    }
}
