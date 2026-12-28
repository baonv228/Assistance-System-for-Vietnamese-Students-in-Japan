package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkTestSupport;
import jakarta.servlet.http.Cookie;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Helpers of the independent QA tests of "Bảng lương tháng" (contract
 * docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §6). Black box: everything goes through the HTTP API, as JSON
 * trees; no production DTO and no {@code PayrollTexts} (§11.35). Same Spring context, database and clean-up as the
 * module's flow tests ({@link WorkTestSupport}: run with {@code -Dwork.test.db=asvsj_work_qa3_20261222}).
 * <p>
 * Pay amounts come from pay records ("Bảng lương", which replace the estimate, §2.2) or from daytime shifts at
 * 20,000 yen an hour (the module's maximum), short enough to stay clear of night and overtime premiums.
 */
public abstract class Qa3Support extends WorkTestSupport {

    static final String BASE = "/api/me/work";
    static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";
    static final String WMSG00 = "Sổ làm thêm đang tạm tắt.";
    static final String WMSG01 = "Không tìm thấy nơi làm này.";
    static final int WAGE = 20_000;
    static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm");

    /** An ordered JSON object with nulls kept: obj("a", 1, "b", null). */
    static Map<String, Object> obj(Object... keyValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            out.put((String) keyValues[i], keyValues[i + 1]);
        }
        return out;
    }

    String js(Object value) throws Exception {
        return json.writeValueAsString(value);
    }

    ResultActions send(HttpMethod method, String url, String body, MockHttpSession session, boolean csrf)
            throws Exception {
        MockHttpServletRequestBuilder builder = request(method, url);
        if (session != null) {
            builder.session(session);
        }
        if (csrf) {
            builder.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        }
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(builder);
    }

    /** The data of an answer with the expected status; every text in it passes the §7.5 wording check. */
    JsonNode ok(ResultActions result, int expected) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(expected);
        JsonNode node = tree(result);
        assertThat(node.path("success").asBoolean()).as(body(result)).isTrue();
        Qa3Texts.assertCleanJson(node);
        return node.get("data");
    }

    /** The {@code fields} of a 400 validation answer (§6: flat dotted keys, §11.29). */
    JsonNode fields(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        JsonNode node = tree(result);
        assertThat(node.path("success").asBoolean(true)).isFalse();
        assertThat(node.path("message").asText()).as(body(result)).isEqualTo(Qa3Texts.INVALID);
        return node.path("data");
    }

    /** One field error of a 400 answer: exactly that message under that key. */
    void assertField(ResultActions result, String key, String message) throws Exception {
        JsonNode fields = fields(result);
        assertThat(fields.path(key).asText(null)).as(key + " in " + fields).isEqualTo(message);
    }

    /** A 404 with the given message. */
    void assertNotFound(ResultActions result, String message) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(404);
        assertThat(tree(result).path("message").asText()).as(body(result)).isEqualTo(message);
    }

    // ---------------------------------------------------------------- places, shifts, pay records

    /** A KONBINI place; with a wage of {@code wage} yen an hour from the start and an optional daily transport. */
    long place(long user, String name, Integer wage, Integer transportPerDay) throws Exception {
        Map<String, Object> body = obj("name", name, "category", "KONBINI", "colorIndex", 3);
        if (wage != null) {
            Map<String, Object> w = obj("hourlyWageYen", wage);
            if (transportPerDay != null) {
                w.put("transportYenPerDay", transportPerDay);
            }
            body.put("wage", w);
        }
        return ok(postAs(user, BASE + "/places", js(body)), 201).at("/place/id").asLong();
    }

    long placeWithWage(long user, String name) throws Exception {
        return place(user, name, WAGE, null);
    }

    void archive(long user, long place) throws Exception {
        ok(putAs(user, BASE + "/places/" + place + "/archived", "{\"archived\":true}"), 200);
    }

    private String shiftBody(long place, LocalDateTime start, LocalDateTime end, boolean completed, String token)
            throws Exception {
        Map<String, Object> body = obj("workPlaceId", place, "start", start.format(MINUTE), "end", end.format(MINUTE),
                "breakMinutes", 0, "completed", completed);
        if (token != null) {
            body.put("confirmToken", token);
        }
        return js(body);
    }

    /** A daytime shift through the API (a 409 WMSG-05 is confirmed with its token); its id. */
    long shift(long user, long place, LocalDate day, int fromHour, int fromMinute, int toHour, int toMinute,
               boolean completed) throws Exception {
        LocalDateTime start = day.atTime(fromHour, fromMinute);
        LocalDateTime end = day.atTime(toHour, toMinute);
        ResultActions first = postAs(user, BASE + "/shifts", shiftBody(place, start, end, completed, null));
        JsonNode answer = tree(first);
        if (status(first) == 409 && "WMSG-05".equals(answer.at("/data/code").asText())) {
            first = postAs(user, BASE + "/shifts", shiftBody(place, start, end, completed,
                    answer.at("/data/confirmToken").asText()));
        }
        return ok(first, 201).at("/shift/id").asLong();
    }

    /** 09:00–16:30 without a break at 20,000 yen an hour = 150,000 yen, completed. */
    long shift150k(long user, long place, LocalDate day) throws Exception {
        return shift(user, place, day, 9, 0, 16, 30, true);
    }

    /** 09:00–11:30 = 50,000 yen, completed. */
    long shift50k(long user, long place, LocalDate day) throws Exception {
        return shift(user, place, day, 9, 0, 11, 30, true);
    }

    Map<String, Object> recordBody(long place, String month, long gross, Long transport, Long net, Object deductions,
                                   boolean withDeductionsKey) {
        Map<String, Object> body = obj("workPlaceId", place, "month", month, "grossYen", gross,
                "transportYen", transport, "netYen", net);
        if (withDeductionsKey) {
            body.put("deductions", deductions);
        }
        return body;
    }

    /** A pay record; {@code deductions} null = no "deductions" key. Its answer's record. */
    JsonNode record(long user, long place, String month, long gross, Long transport, Long net,
                    Map<String, Object> deductions) throws Exception {
        return ok(postAs(user, BASE + "/pay-records", js(recordBody(place, month, gross, transport, net, deductions,
                deductions != null))), 201).path("record");
    }

    /** §4.3 object: incomeTax, residentTax, health, pension, employment, other, nontaxableOther. */
    static Map<String, Object> deductions(Long incomeTax, Long residentTax, Long health, Long pension,
                                          Long employment, Long other, Long nontaxableOther) {
        return obj("incomeTaxYen", incomeTax, "residentTaxYen", residentTax, "healthInsuranceYen", health,
                "pensionYen", pension, "employmentInsuranceYen", employment, "otherYen", other,
                "nontaxableOtherYen", nontaxableOther);
    }

    // ---------------------------------------------------------------- settings bodies (§4.1, §4.2)

    static final List<String> ITEMS = List.of("residentTax", "healthInsurance", "pensionInsurance",
            "employmentInsurance", "otherDeduction");

    static Map<String, Object> na() {
        return obj("mode", "NOT_APPLICABLE");
    }

    static Map<String, Object> deducted(long yen) {
        return obj("mode", "DEDUCTED", "monthlyYen", yen);
    }

    /** A whole §4.1 object. */
    static Map<String, Object> payroll(Long source, String period, Integer offset, String column, Integer dependents,
                                       Boolean student, Object resident, Object health, Object pension,
                                       Object employment, Object other) {
        return obj("paySourcePlaceId", source, "payPeriod", period, "payMonthOffset", offset,
                "withholdingColumn", column, "dependents", dependents, "workingStudent", student,
                "residentTax", resident, "healthInsurance", health, "pensionInsurance", pension,
                "employmentInsurance", employment, "otherDeduction", other);
    }

    /** Monthly, paid in the work month, 甲 with {@code dependents}, not 勤労学生, nothing else withheld. */
    static Map<String, Object> kou(int dependents) {
        return payroll(null, "MONTHLY", 0, "KOU", dependents, false, na(), na(), na(), na(), na());
    }

    /** Monthly, paid in the work month, 乙, nothing else withheld. */
    static Map<String, Object> otsu() {
        return payroll(null, "MONTHLY", 0, "OTSU", null, null, na(), na(), na(), na(), na());
    }

    /** A copy of a body with some keys changed: with(kou(0), "payMonthOffset", 1). */
    static Map<String, Object> with(Map<String, Object> body, Object... keyValues) {
        Map<String, Object> out = new LinkedHashMap<>(body);
        for (int i = 0; i < keyValues.length; i += 2) {
            out.put((String) keyValues[i], keyValues[i + 1]);
        }
        return out;
    }

    JsonNode putPlacePayroll(long user, long place, Map<String, Object> body) throws Exception {
        return ok(putAs(user, BASE + "/places/" + place + "/payroll", js(body)), 200);
    }

    JsonNode getPlacePayroll(long user, long place) throws Exception {
        return ok(getAs(user, BASE + "/places/" + place + "/payroll"), 200);
    }

    /** A whole §4.2 object. */
    static Map<String, Object> taxSettings(String residency, Object residentTax, Object nhi, Object pension) {
        return obj("residency", residency, "residentTax", residentTax, "nationalHealthInsurance", nhi,
                "nationalPension", pension);
    }

    /** A resident, no resident tax yet, no national insurance to list. */
    static Map<String, Object> resident() {
        return taxSettings("RESIDENT", obj("status", "NOT_YET"), obj("status", "NOT_APPLICABLE"),
                obj("status", "NOT_APPLICABLE"));
    }

    JsonNode putTax(long user, Map<String, Object> body) throws Exception {
        return ok(putAs(user, BASE + "/tax-settings", js(body)), 200);
    }

    // ---------------------------------------------------------------- the payroll answer (§6.1)

    JsonNode payroll(long user, int year) throws Exception {
        return ok(getAs(user, BASE + "/payroll?year=" + year), 200);
    }

    static JsonNode month(JsonNode payroll, String payMonth) {
        for (JsonNode m : payroll.path("months")) {
            if (payMonth.equals(m.path("payMonth").asText())) {
                return m;
            }
        }
        throw new AssertionError("no month " + payMonth + " in " + payroll.path("months"));
    }

    static JsonNode slip(JsonNode month, long source) {
        for (JsonNode s : month.path("slips")) {
            if (s.path("sourcePlaceId").asLong() == source) {
                return s;
            }
        }
        throw new AssertionError("no slip of " + source + " in " + month);
    }

    static JsonNode line(JsonNode slip, String code) {
        for (JsonNode l : slip.path("lines")) {
            if (code.equals(l.path("code").asText())) {
                return l;
            }
        }
        throw new AssertionError("no line " + code + " in " + slip);
    }

    static List<String> codes(JsonNode messages) {
        List<String> out = new ArrayList<>();
        messages.forEach(m -> out.add(m.path("code").asText()));
        return out;
    }

    static List<Long> ids(JsonNode refs) {
        List<Long> out = new ArrayList<>();
        refs.forEach(r -> out.add(r.path("id").asLong()));
        return out;
    }

    /** A JSON number or null: null when the node is missing or JSON null. */
    static Long yen(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asLong();
    }
}
