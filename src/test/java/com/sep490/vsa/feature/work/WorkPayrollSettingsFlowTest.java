package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Thuế và khấu trừ" of a place and "Thông tin thuế chung" (after-tax contract §6.2, §6.3, §11.14, §11.22, §11.25,
 * §11.26, §11.29, §11.30, §11.32, §11.33; TC-24): every key and message, the sharing rules, the normalised stored
 * object, {@code changed}, and the delete clean-up. The messages are copied from the contract.
 */
class WorkPayrollSettingsFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String TAX = BASE + "/tax-settings";

    private static final String EMPTY_ITEM = "{\"mode\":null,\"monthlyYen\":null}";
    private static final String EMPTY_PLACE = "{\"paySourcePlaceId\":null,\"payPeriod\":null,\"payMonthOffset\":null,"
            + "\"withholdingColumn\":null,\"dependents\":null,\"workingStudent\":null,\"residentTax\":" + EMPTY_ITEM
            + ",\"healthInsurance\":" + EMPTY_ITEM + ",\"pensionInsurance\":" + EMPTY_ITEM
            + ",\"employmentInsurance\":" + EMPTY_ITEM + ",\"otherDeduction\":" + EMPTY_ITEM + "}";
    private static final String EMPTY_TAX = "{\"residency\":null,\"residentTax\":{\"status\":null,\"separateYen\":null},"
            + "\"nationalHealthInsurance\":{\"status\":null,\"monthlyYen\":null},"
            + "\"nationalPension\":{\"status\":null,\"monthlyYen\":null}}";

    private static final String FULL = """
            {"payPeriod":"MONTHLY","payMonthOffset":1,"withholdingColumn":"KOU","dependents":0,"workingStudent":false,
             "residentTax":{"mode":"DEDUCTED","monthlyYen":5700},"healthInsurance":{"mode":"NOT_APPLICABLE"},
             "pensionInsurance":{"mode":"NOT_APPLICABLE","monthlyYen":300},"employmentInsurance":{"mode":"DEDUCTED","monthlyYen":0},
             "otherDeduction":null}""";

    private static String placeUrl(long id) {
        return BASE + "/places/" + id + "/payroll";
    }

    private String stored(long placeId) {
        return jdbc.queryForObject("SELECT payroll_settings FROM work_places WHERE id = ?", String.class, placeId);
    }

    private JsonNode storedTree(long placeId) throws Exception {
        return json.readTree(stored(placeId));
    }

    private JsonNode ok(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return tree(result);
    }

    private Map<String, String> fields(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        JsonNode answer = tree(result);
        assertThat(answer.get("success").asBoolean()).isFalse();
        assertThat(answer.get("message").asText()).isEqualTo(WorkInput.INVALID);
        Map<String, String> out = new LinkedHashMap<>();
        answer.get("data").fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
        return out;
    }

    private static List<Long> ids(JsonNode list) {
        return java.util.stream.StreamSupport.stream(list.spliterator(), false).map(n -> n.get("id").asLong()).toList();
    }

    // ---------------------------------------------------------------- place: reading and saving

    @Test
    void aPlaceNeverSavedAnswersEveryKeyAsNotDeclared() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long seven = place(me, "7-Eleven");
        JsonNode data = ok(getAs(me, placeUrl(lawson))).get("data");
        assertThat(data.get("placeId").asLong()).isEqualTo(lawson);
        assertThat(data.get("placeName").asText()).isEqualTo("Lawson");
        assertThat(data.get("archived").asBoolean()).isFalse();
        assertThat(data.get("settings").toString()).isEqualTo(EMPTY_PLACE);
        assertThat(data.get("sharedBy")).isEmpty();
        assertThat(data.get("sourceOptions").toString()).isEqualTo("[{\"id\":" + seven + ",\"name\":\"7-Eleven\"}]");
        assertThat(data.get("otherKouSources")).isEmpty();
        assertThat(stored(lawson)).isNull();
    }

    @Test
    void savingStoresTheNormalisedObjectAndChangedFollowsIt() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");

        JsonNode first = ok(putAs(me, placeUrl(lawson), FULL));
        assertThat(first.get("message").asText()).isEqualTo("Đã lưu thông tin thuế và khấu trừ.");
        JsonNode data = first.get("data");
        assertThat(data.get("changed").asBoolean()).isTrue();
        assertThat(data.get("settings").toString()).isEqualTo("{\"paySourcePlaceId\":null,\"payPeriod\":\"MONTHLY\","
                + "\"payMonthOffset\":1,\"withholdingColumn\":\"KOU\",\"dependents\":0,\"workingStudent\":false,"
                + "\"residentTax\":{\"mode\":\"DEDUCTED\",\"monthlyYen\":5700},"
                + "\"healthInsurance\":{\"mode\":\"NOT_APPLICABLE\",\"monthlyYen\":null},"
                + "\"pensionInsurance\":{\"mode\":\"NOT_APPLICABLE\",\"monthlyYen\":null},"
                + "\"employmentInsurance\":{\"mode\":\"DEDUCTED\",\"monthlyYen\":0},"
                + "\"otherDeduction\":{\"mode\":null,\"monthlyYen\":null}}");
        assertThat(data.get("placeName").asText()).isEqualTo("Lawson");
        // the GET answers the same settings
        assertThat(ok(getAs(me, placeUrl(lawson))).at("/data/settings")).isEqualTo(data.get("settings"));
        // stored: declared values only (an amount under NOT_APPLICABLE and an undeclared item are left out)
        JsonNode stored = storedTree(lawson);
        assertThat(stored.has("otherDeduction")).isFalse();
        assertThat(stored.has("paySourcePlaceId")).isFalse();
        assertThat(stored.at("/pensionInsurance").toString()).isEqualTo("{\"mode\":\"NOT_APPLICABLE\"}");
        assertThat(stored.at("/residentTax/monthlyYen").asLong()).isEqualTo(5700);

        // the same values again, with the undeclared item written three ways and an unknown key: nothing changes
        for (String other : List.of("\"otherDeduction\":{\"mode\":null}", "\"otherDeduction\":null",
                "\"unknownKey\":42")) {
            String again = FULL.replace("\"otherDeduction\":null", other);
            JsonNode same = ok(putAs(me, placeUrl(lawson), again));
            assertThat(same.get("message").asText()).as(other).isEqualTo("Không có thay đổi nào.");
            assertThat(same.at("/data/changed").asBoolean()).as(other).isFalse();
        }
        // a real change is written
        JsonNode changed = ok(putAs(me, placeUrl(lawson), FULL.replace("\"dependents\":0", "\"dependents\":2")));
        assertThat(changed.at("/data/changed").asBoolean()).isTrue();
        assertThat(storedTree(lawson).get("dependents").asInt()).isEqualTo(2);
    }

    @Test
    void anEmptyObjectIsStillAFirstSave() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        JsonNode first = ok(putAs(me, placeUrl(lawson), "{}"));
        assertThat(first.at("/data/changed").asBoolean()).isTrue();
        assertThat(first.at("/data/settings").toString()).isEqualTo(EMPTY_PLACE);
        assertThat(stored(lawson)).isNotNull();
        assertThat(storedTree(lawson).size()).isZero();
        assertThat(ok(putAs(me, placeUrl(lawson), "{}")).at("/data/changed").asBoolean()).isFalse();
    }

    @Test
    void everyRuleOfThePlaceFormAtOnceTc24() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        Map<String, String> fields = fields(putAs(me, placeUrl(lawson), """
                {"paySourcePlaceId":999999999,"payPeriod":"WEEKLY","payMonthOffset":3,"withholdingColumn":"HEI",
                 "dependents":8,"workingStudent":"yes",
                 "residentTax":{"mode":"DEDUCTED"},
                 "healthInsurance":{"mode":"DEDUCTED","monthlyYen":-1},
                 "pensionInsurance":{"mode":"MAYBE"},
                 "employmentInsurance":"abc",
                 "otherDeduction":{"mode":"DEDUCTED","monthlyYen":1000001}}"""));
        assertThat(fields).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("paySourcePlaceId", "Nơi làm này không có trong sổ của bạn."),
                Map.entry("payPeriod", "Hãy chọn cách trả lương."),
                Map.entry("payMonthOffset", "Tháng trả lương phải là 0, 1 hoặc 2 tháng sau tháng làm."),
                Map.entry("withholdingColumn", "Cột thuế phải là 甲 hoặc 乙."),
                Map.entry("dependents", "Số người phụ thuộc phải từ 0 đến 7."),
                Map.entry("workingStudent", "Giá trị không hợp lệ."),
                Map.entry("residentTax.monthlyYen", "Hãy nhập số tiền trừ mỗi tháng."),
                Map.entry("healthInsurance.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên."),
                Map.entry("pensionInsurance.mode", "Hãy chọn “Trừ qua lương” hoặc “Không áp dụng”."),
                Map.entry("employmentInsurance", "Giá trị không hợp lệ."),
                Map.entry("otherDeduction.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên.")));
        assertThat(stored(lawson)).as("nothing written").isNull();

        // numbers are JSON integers only (§11.22): fractions, text and booleans get the field's message
        for (String bad : List.of("1.0", "\"1\"", "true", "-1")) {
            assertThat(fields(putAs(me, placeUrl(lawson), "{\"payMonthOffset\":" + bad + "}")))
                    .as(bad).containsExactly(Map.entry("payMonthOffset",
                            "Tháng trả lương phải là 0, 1 hoặc 2 tháng sau tháng làm."));
        }
        for (String bad : List.of("4.5", "\"4\"", "false", "-1")) {
            assertThat(fields(putAs(me, placeUrl(lawson), "{\"dependents\":" + bad + "}")))
                    .as(bad).containsExactly(Map.entry("dependents", "Số người phụ thuộc phải từ 0 đến 7."));
        }
        for (String bad : List.of("5700.5", "\"5700\"", "true", "5700.0")) {
            assertThat(fields(putAs(me, placeUrl(lawson),
                    "{\"residentTax\":{\"mode\":\"DEDUCTED\",\"monthlyYen\":" + bad + "}}")))
                    .as(bad).containsExactly(Map.entry("residentTax.monthlyYen",
                            "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên."));
        }
        assertThat(fields(putAs(me, placeUrl(lawson), "{\"residentTax\":{\"mode\":\"DEDUCTED\",\"monthlyYen\":null}}")))
                .containsExactly(Map.entry("residentTax.monthlyYen", "Hãy nhập số tiền trừ mỗi tháng."));
        assertThat(fields(putAs(me, placeUrl(lawson), "{\"payPeriod\":\"monthly\",\"withholdingColumn\":1}")))
                .containsExactlyInAnyOrderEntriesOf(Map.of("payPeriod", "Hãy chọn cách trả lương.",
                        "withholdingColumn", "Cột thuế phải là 甲 hoặc 乙."));
        assertThat(fields(putAs(me, placeUrl(lawson), "{\"healthInsurance\":[1]}")))
                .containsExactly(Map.entry("healthInsurance", "Giá trị không hợp lệ."));
        // a body that is not an object
        for (String bad : List.of("[]", "\"text\"", "12", "null")) {
            assertThat(fields(putAs(me, placeUrl(lawson), bad))).as(bad)
                    .containsExactly(Map.entry("body", "Dữ liệu gửi lên không hợp lệ."));
        }
        // the limits themselves are accepted
        JsonNode edge = ok(putAs(me, placeUrl(lawson), """
                {"payMonthOffset":2,"dependents":7,"residentTax":{"mode":"DEDUCTED","monthlyYen":1000000},
                 "healthInsurance":{"mode":"NOT_APPLICABLE","monthlyYen":"not read"}}"""));
        assertThat(edge.at("/data/settings/dependents").asInt()).isEqualTo(7);
        assertThat(edge.at("/data/settings/residentTax/monthlyYen").asLong()).isEqualTo(1_000_000);
        assertThat(edge.at("/data/settings/healthInsurance/monthlyYen").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- place: sharing one payslip

    @Test
    void sharingOnePayslipFollowsTheRulesInTheirOrder() throws Exception {
        long me = member();
        long a = place(me, "A Lawson");
        long b = place(me, "B FamilyMart");
        long c = place(me, "C Sukiya");
        long d = place(me, "D Matsuya");
        assertThat(ok(putAs(me, BASE + "/places/" + d + "/archived", "{\"archived\":true}"))).isNotNull();
        long stranger = member();
        long hers = place(stranger, "Her place");

        ok(putAs(me, placeUrl(a), "{\"withholdingColumn\":\"KOU\"}"));
        ok(putAs(me, placeUrl(c), "{\"withholdingColumn\":\"KOU\"}"));
        ok(putAs(me, placeUrl(d), "{\"withholdingColumn\":\"KOU\"}"));
        // B is paid on A's payslip; the other fields are still validated and stored (§11.30)
        assertThat(fields(putAs(me, placeUrl(b), "{\"paySourcePlaceId\":" + a + ",\"dependents\":9}")))
                .containsExactly(Map.entry("dependents", "Số người phụ thuộc phải từ 0 đến 7."));
        JsonNode shared = ok(putAs(me, placeUrl(b), "{\"paySourcePlaceId\":" + a
                + ",\"payPeriod\":\"MONTHLY\",\"withholdingColumn\":\"OTSU\"}")).get("data");
        assertThat(shared.at("/settings/paySourcePlaceId").asLong()).isEqualTo(a);
        assertThat(shared.at("/settings/payPeriod").asText()).isEqualTo("MONTHLY");
        // B's options: every other place without a source of its own (archived D too); KOU sources A, C, D
        assertThat(ids(shared.get("sourceOptions"))).containsExactly(a, c, d);
        assertThat(ids(shared.get("otherKouSources"))).containsExactly(a, c, d);
        assertThat(shared.get("sharedBy")).isEmpty();

        JsonNode ofA = ok(getAs(me, placeUrl(a))).get("data");
        assertThat(ofA.get("sharedBy").toString()).isEqualTo("[{\"id\":" + b + ",\"name\":\"B FamilyMart\"}]");
        assertThat(ids(ofA.get("sourceOptions"))).containsExactly(c, d);
        assertThat(ids(ofA.get("otherKouSources"))).containsExactly(c, d);
        JsonNode ofD = ok(getAs(me, placeUrl(d))).get("data");
        assertThat(ofD.get("archived").asBoolean()).isTrue();
        assertThat(ids(ofD.get("otherKouSources"))).containsExactly(a, c);

        String unknown = "Nơi làm này không có trong sổ của bạn.";
        // rule 1: not a place of the member (another member's, unknown, not a whole number)
        for (String bad : List.of(String.valueOf(hers), "999999999", "1.5", "\"" + a + "\"", "true", "0", "-3")) {
            assertThat(fields(putAs(me, placeUrl(c), "{\"paySourcePlaceId\":" + bad + "}"))).as(bad)
                    .containsExactly(Map.entry("paySourcePlaceId", unknown));
        }
        // rule 2: itself (A is also the source of B: the first rule wins)
        assertThat(fields(putAs(me, placeUrl(a), "{\"paySourcePlaceId\":" + a + "}")))
                .containsExactly(Map.entry("paySourcePlaceId", "Không thể chọn chính nơi làm này."));
        // rule 3: the chosen place is itself paid on another's payslip
        assertThat(fields(putAs(me, placeUrl(c), "{\"paySourcePlaceId\":" + b + "}")))
                .containsExactly(Map.entry("paySourcePlaceId",
                        "Nơi làm được chọn cũng đang trả chung với nơi khác; hãy chọn nơi trả lương chính."));
        // rule 4: this place is the source of others
        assertThat(fields(putAs(me, placeUrl(a), "{\"paySourcePlaceId\":" + c + "}")))
                .containsExactly(Map.entry("paySourcePlaceId", "Nơi làm này đang là nguồn trả lương chung của nơi khác."));
        // an archived place may be the source
        ok(putAs(me, placeUrl(c), "{\"paySourcePlaceId\":" + d + "}"));
        assertThat(ids(ok(getAs(me, placeUrl(d))).at("/data/sharedBy"))).containsExactly(c);
        // the stranger's place is not readable either
        ResultActions foreign = getAs(me, placeUrl(hers));
        assertThat(status(foreign)).isEqualTo(404);
        assertThat(tree(foreign).get("message").asText()).isEqualTo(WorkException.PLACE_NOT_FOUND);
        assertThat(stored(hers)).isNull();
    }

    @Test
    void deletingTheSourceMakesItsPlacesPaidOnTheirOwn() throws Exception {
        long me = member();
        long a = place(me, "A Lawson");
        long b = place(me, "B FamilyMart");
        long c = place(me, "C Sukiya");
        ok(putAs(me, placeUrl(b), "{\"paySourcePlaceId\":" + a + ",\"payPeriod\":\"MONTHLY\",\"dependents\":1}"));
        ok(putAs(me, placeUrl(c), "{\"paySourcePlaceId\":" + a + "}"));
        long other = member();
        long hers = place(other, "Her place");
        long herSecond = place(other, "Her second");
        ok(putAs(other, placeUrl(herSecond), "{\"paySourcePlaceId\":" + hers + "}"));

        assertThat(ok(deleteAs(me, BASE + "/places/" + a))).isNotNull();
        JsonNode ofB = ok(getAs(me, placeUrl(b))).at("/data/settings");
        assertThat(ofB.get("paySourcePlaceId").isNull()).isTrue();
        assertThat(ofB.get("payPeriod").asText()).isEqualTo("MONTHLY");
        assertThat(ofB.get("dependents").asInt()).isEqualTo(1);
        assertThat(storedTree(b).has("paySourcePlaceId")).isFalse();
        assertThat(storedTree(c).size()).isZero();
        // another member's book is untouched
        assertThat(storedTree(herSecond).get("paySourcePlaceId").asLong()).isEqualTo(hers);
    }

    // ---------------------------------------------------------------- the member's tax settings

    @Test
    void taxSettingsReadSaveAndChanged() throws Exception {
        long me = member();
        JsonNode before = ok(getAs(me, TAX)).get("data");
        assertThat(before.get("settings").toString()).isEqualTo(EMPTY_TAX);
        assertThat(before.get("saved").asBoolean()).isFalse();
        assertThat(count("work_member_settings", me)).isZero();

        String full = """
                {"residency":"RESIDENT","residentTax":{"status":"SEPARATE","separateYen":9000},
                 "nationalHealthInsurance":{"status":"PAID_SEPARATELY","monthlyYen":2000},
                 "nationalPension":{"status":"EXEMPTED_OR_DEFERRED","monthlyYen":16000}}""";
        JsonNode saved = ok(putAs(me, TAX, full));
        assertThat(saved.get("message").asText()).isEqualTo("Đã lưu thông tin thuế chung.");
        assertThat(saved.at("/data/changed").asBoolean()).isTrue();
        assertThat(saved.at("/data/saved").asBoolean()).isTrue();
        String expected = "{\"residency\":\"RESIDENT\",\"residentTax\":{\"status\":\"SEPARATE\",\"separateYen\":9000},"
                + "\"nationalHealthInsurance\":{\"status\":\"PAID_SEPARATELY\",\"monthlyYen\":2000},"
                + "\"nationalPension\":{\"status\":\"EXEMPTED_OR_DEFERRED\",\"monthlyYen\":null}}";
        assertThat(saved.at("/data/settings").toString()).isEqualTo(expected);
        JsonNode read = ok(getAs(me, TAX)).get("data");
        assertThat(read.get("settings").toString()).isEqualTo(expected);
        assertThat(read.get("saved").asBoolean()).isTrue();
        // the row was made with the reminders on
        assertThat(jdbc.queryForObject("SELECT alerts_enabled FROM work_member_settings WHERE user_id = ?",
                Boolean.class, me)).isTrue();
        JsonNode stored = json.readTree(jdbc.queryForObject(
                "SELECT tax_settings FROM work_member_settings WHERE user_id = ?", String.class, me));
        assertThat(stored.at("/nationalPension").toString()).isEqualTo("{\"status\":\"EXEMPTED_OR_DEFERRED\"}");

        JsonNode same = ok(putAs(me, TAX, full));
        assertThat(same.get("message").asText()).isEqualTo("Không có thay đổi nào.");
        assertThat(same.at("/data/changed").asBoolean()).isFalse();

        // an amount under another status is dropped; SEPARATE without an amount is fine
        JsonNode other = ok(putAs(me, TAX, """
                {"residency":"NON_RESIDENT","residentTax":{"status":"PAYROLL","separateYen":"ignored"},
                 "nationalHealthInsurance":{"status":"PAID_SEPARATELY"},"nationalPension":null}"""));
        assertThat(other.at("/data/settings").toString()).isEqualTo("{\"residency\":\"NON_RESIDENT\","
                + "\"residentTax\":{\"status\":\"PAYROLL\",\"separateYen\":null},"
                + "\"nationalHealthInsurance\":{\"status\":\"PAID_SEPARATELY\",\"monthlyYen\":null},"
                + "\"nationalPension\":{\"status\":null,\"monthlyYen\":null}}");

        // PUT /settings (reminders) keeps the tax settings
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"));
        assertThat(ok(getAs(me, TAX)).at("/data/settings")).isEqualTo(other.at("/data/settings"));
        assertThat(ok(getAs(me, TAX)).at("/data/saved").asBoolean()).isTrue();
    }

    @Test
    void aFirstEmptySaveCountsAsSavedAndTheRemindersRowIsKept() throws Exception {
        long me = member();
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"));
        JsonNode first = ok(putAs(me, TAX, "{}"));
        assertThat(first.at("/data/changed").asBoolean()).isTrue();
        assertThat(first.at("/data/saved").asBoolean()).isTrue();
        assertThat(first.at("/data/settings").toString()).isEqualTo(EMPTY_TAX);
        assertThat(ok(getAs(me, TAX)).at("/data/saved").asBoolean()).isTrue();
        assertThat(ok(putAs(me, TAX, "{}")).at("/data/changed").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT alerts_enabled FROM work_member_settings WHERE user_id = ?",
                Boolean.class, me)).isFalse();
        assertThat(count("work_member_settings", me)).isEqualTo(1);
    }

    @Test
    void everyRuleOfTheTaxFormTc24() throws Exception {
        long me = member();
        Map<String, String> fields = fields(putAs(me, TAX, """
                {"residency":"TOURIST","residentTax":{"status":"SEPARATE","separateYen":1000001},
                 "nationalHealthInsurance":{"status":"PAID_SEPARATELY","monthlyYen":200001},
                 "nationalPension":"abc"}"""));
        assertThat(fields).containsExactlyInAnyOrderEntriesOf(Map.of(
                "residency", "Hãy chọn tình trạng cư trú.",
                "residentTax.separateYen", "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên.",
                "nationalHealthInsurance.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên.",
                "nationalPension", "Giá trị không hợp lệ."));
        assertThat(fields(putAs(me, TAX, """
                {"residentTax":{"status":"LATER"},"nationalHealthInsurance":{"status":"NO"},
                 "nationalPension":{"status":3}}""")))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "residentTax.status", "Hãy chọn tình trạng thuế cư trú.",
                        "nationalHealthInsurance.status", "Hãy chọn tình trạng đóng bảo hiểm.",
                        "nationalPension.status", "Hãy chọn tình trạng đóng bảo hiểm."));
        for (String bad : List.of("9000.5", "\"9000\"", "true", "-1")) {
            assertThat(fields(putAs(me, TAX, "{\"residentTax\":{\"status\":\"SEPARATE\",\"separateYen\":" + bad + "}}")))
                    .as(bad).containsExactly(Map.entry("residentTax.separateYen",
                            "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên."));
            assertThat(fields(putAs(me, TAX,
                    "{\"nationalPension\":{\"status\":\"PAID_SEPARATELY\",\"monthlyYen\":" + bad + "}}")))
                    .as(bad).containsExactly(Map.entry("nationalPension.monthlyYen",
                            "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên."));
        }
        assertThat(fields(putAs(me, TAX, "{\"residentTax\":7,\"residency\":\"RESIDENT\"}")))
                .containsExactly(Map.entry("residentTax", "Giá trị không hợp lệ."));
        for (String bad : List.of("[]", "\"text\"", "null")) {
            assertThat(fields(putAs(me, TAX, bad))).as(bad)
                    .containsExactly(Map.entry("body", "Dữ liệu gửi lên không hợp lệ."));
        }
        assertThat(count("work_member_settings", me)).as("nothing written").isZero();
        // the limits themselves are accepted
        JsonNode edge = ok(putAs(me, TAX, """
                {"residentTax":{"status":"SEPARATE","separateYen":1000000},
                 "nationalHealthInsurance":{"status":"PAID_SEPARATELY","monthlyYen":200000},
                 "nationalPension":{"status":"PAID_SEPARATELY","monthlyYen":0}}"""));
        assertThat(edge.at("/data/settings/residentTax/separateYen").asLong()).isEqualTo(1_000_000);
        assertThat(edge.at("/data/settings/nationalHealthInsurance/monthlyYen").asLong()).isEqualTo(200_000);
        assertThat(edge.at("/data/settings/nationalPension/monthlyYen").asLong()).isZero();
    }

    @Test
    void soleKouMovesTheOtherActivePlacesTo乙AndNothingElse() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long ramen = place(me, "Ramen");
        long old = place(me, "Quán cũ");
        for (long id : List.of(lawson, ramen, old)) {
            ok(putAs(me, placeUrl(id), FULL));
        }
        ok(putAs(me, BASE + "/places/" + old + "/archived", "{\"archived\":true}"));
        long other = member();
        long hers = place(other, "Lawson");
        ok(putAs(other, placeUrl(hers), FULL));

        // both hold 甲: each names the other one in use, never the archived one
        assertThat(ids(ok(getAs(me, placeUrl(ramen))).at("/data/activeKouSources"))).containsExactly(lawson);
        assertThat(ids(ok(getAs(me, placeUrl(old))).at("/data/activeKouSources"))).isEmpty();
        JsonNode before = storedTree(lawson);

        // the same values saved with soleKou: Ramen stays, Lawson moves, so something changed
        String sole = FULL.replaceFirst("\\{", "{\"soleKou\":true,");
        JsonNode saved = ok(putAs(me, placeUrl(ramen), sole)).get("data");
        assertThat(saved.get("changed").asBoolean()).isTrue();
        assertThat(saved.get("activeKouSources")).isEmpty();
        assertThat(storedTree(ramen).get("withholdingColumn").asText()).isEqualTo("KOU");
        assertThat(storedTree(ramen).has("soleKou")).isFalse();
        ((com.fasterxml.jackson.databind.node.ObjectNode) before).put("withholdingColumn", "OTSU");
        assertThat(storedTree(lawson)).isEqualTo(before);
        assertThat(storedTree(old).get("withholdingColumn").asText()).isEqualTo("KOU");
        assertThat(storedTree(hers).get("withholdingColumn").asText()).isEqualTo("KOU");
        assertThat(ids(ok(getAs(me, placeUrl(lawson))).at("/data/activeKouSources"))).containsExactly(ramen);
        assertThat(ok(putAs(me, placeUrl(ramen), sole)).at("/data/changed").asBoolean()).isFalse();

        // 乙 with soleKou, and an archived place with it, move nothing
        ok(putAs(me, placeUrl(lawson), sole.replace("KOU\",\"dep", "OTSU\",\"dep")));
        ok(putAs(me, placeUrl(old), sole));
        assertThat(storedTree(ramen).get("withholdingColumn").asText()).isEqualTo("KOU");
    }

    @Test
    void storedValuesOutOfRangeReadAsNotDeclared() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        jdbc.update("UPDATE work_places SET payroll_settings = ? WHERE id = ?", """
                {"payPeriod":"DAILY","payMonthOffset":5,"withholdingColumn":"KOU","dependents":12,
                 "workingStudent":"no","residentTax":{"mode":"DEDUCTED"},"healthInsurance":{"mode":"NOT_APPLICABLE"},
                 "extra":{"x":1}}""", lawson);
        JsonNode settings = ok(getAs(me, placeUrl(lawson))).at("/data/settings");
        assertThat(settings.get("payPeriod").isNull()).isTrue();
        assertThat(settings.get("payMonthOffset").isNull()).isTrue();
        assertThat(settings.get("withholdingColumn").asText()).isEqualTo("KOU");
        assertThat(settings.get("dependents").isNull()).isTrue();
        assertThat(settings.get("workingStudent").isNull()).isTrue();
        assertThat(settings.get("residentTax").toString()).isEqualTo(EMPTY_ITEM);
        assertThat(settings.at("/healthInsurance/mode").asText()).isEqualTo("NOT_APPLICABLE");
        // a save compares with what is stored: different, so it is written in the normalised form
        JsonNode saved = ok(putAs(me, placeUrl(lawson), "{\"withholdingColumn\":\"KOU\","
                + "\"healthInsurance\":{\"mode\":\"NOT_APPLICABLE\"}}"));
        assertThat(saved.at("/data/changed").asBoolean()).isTrue();
        assertThat(storedTree(lawson).has("extra")).isFalse();
    }
}
