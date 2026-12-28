package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The deductions of a pay record (after-tax contract §4.3, §6.4, §11.22–24, §11.29): stored with the record, every
 * answer carries them, PUT without the key keeps them (checked again against the new gross and transport), null or an
 * all-null object clears them, and every check with its key and message (copied from the contract).
 */
class WorkPayRecordDeductionsFlowTest extends WorkTestSupport {

    private static final String RECORDS = "/api/me/work/pay-records";
    private static final String BAD_AMOUNT = "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên.";
    private static final String ABOVE_GROSS = "Tổng các khoản khấu trừ lớn hơn tổng lương.";
    private static final String NONTAXABLE_ABOVE = "Tiền đi lại và khoản không chịu thuế lớn hơn tổng lương.";
    private static final String TYPED = "{\"incomeTaxYen\":2420,\"residentTaxYen\":5700,"
            + "\"healthInsuranceYen\":null,\"pensionYen\":null,\"employmentInsuranceYen\":0,\"otherYen\":null,"
            + "\"nontaxableOtherYen\":null}";

    private JsonNode created(long me, String body) throws Exception {
        ResultActions result = postAs(me, RECORDS, body);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return tree(result).at("/data/record");
    }

    private JsonNode updated(long me, long id, String body) throws Exception {
        ResultActions result = putAs(me, RECORDS + "/" + id, body);
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return tree(result).get("data");
    }

    private Map<String, String> fields(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        assertThat(tree(result).get("message").asText()).isEqualTo(WorkInput.INVALID);
        Map<String, String> out = new LinkedHashMap<>();
        tree(result).get("data").fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
        return out;
    }

    private String stored(long id) {
        return jdbc.queryForObject("SELECT deductions FROM work_pay_records WHERE id = ?", String.class, id);
    }

    @Test
    void deductionsAreStoredWithTheRecordAndShownInEveryAnswer() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        JsonNode record = created(me, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"netYen":141880,
                 "deductions":{"incomeTaxYen":2420,"residentTaxYen":5700,"employmentInsuranceYen":0,"unknown":1}}"""
                .formatted(lawson));
        assertThat(record.get("deductions").toString()).isEqualTo(TYPED);
        long id = record.get("id").asLong();
        assertThat(json.readTree(stored(id))).isEqualTo(json.readTree(TYPED));

        // the list and the update answer carry them too
        JsonNode list = tree(getAs(me, RECORDS + "?year=2026")).at("/data/records");
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("deductions").toString()).isEqualTo(TYPED);

        // a record without them answers null, and stores NULL
        JsonNode plain = created(me, """
                {"workPlaceId":%d,"month":"2026-10","grossYen":90000}""".formatted(lawson));
        assertThat(plain.get("deductions").isNull()).isTrue();
        assertThat(stored(plain.get("id").asLong())).isNull();
        // an object of nulls, or {}, is no deductions
        for (String none : List.of("{}", "{\"incomeTaxYen\":null,\"otherYen\":null}", "null")) {
            long other = place(me, "Other " + none.length());
            JsonNode r = created(me, """
                    {"workPlaceId":%d,"month":"2026-09","grossYen":1000,"deductions":%s}""".formatted(other, none));
            assertThat(r.get("deductions").isNull()).as(none).isTrue();
            assertThat(stored(r.get("id").asLong())).as(none).isNull();
        }
    }

    @Test
    void putWithoutTheKeyKeepsThemNullOrAllNullClearsThem() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long id = created(me, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"deductions":{"incomeTaxYen":2420,"residentTaxYen":5700,"employmentInsuranceYen":0}}"""
                .formatted(lawson)).get("id").asLong();

        // without the key: kept, nothing changed
        JsonNode same = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000}""".formatted(lawson));
        assertThat(same.get("changed").asBoolean()).isFalse();
        assertThat(same.at("/record/deductions").toString()).isEqualTo(TYPED);
        // the same deductions sent again: nothing changed
        JsonNode again = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"deductions":{"incomeTaxYen":2420,"residentTaxYen":5700,"employmentInsuranceYen":0}}"""
                .formatted(lawson));
        assertThat(again.get("changed").asBoolean()).isFalse();
        // only the deductions change: changed
        JsonNode other = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"deductions":{"incomeTaxYen":2520}}"""
                .formatted(lawson));
        assertThat(other.get("changed").asBoolean()).isTrue();
        assertThat(other.at("/record/deductions/incomeTaxYen").asLong()).isEqualTo(2520);
        assertThat(other.at("/record/deductions/residentTaxYen").isNull()).isTrue();
        // another field changes without the key: the deductions stay
        JsonNode note = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"note":"Có phụ cấp"}""".formatted(lawson));
        assertThat(note.get("changed").asBoolean()).isTrue();
        assertThat(note.at("/record/deductions/incomeTaxYen").asLong()).isEqualTo(2520);

        // an object of nulls clears them
        JsonNode cleared = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"note":"Có phụ cấp","deductions":{"incomeTaxYen":null}}"""
                .formatted(lawson));
        assertThat(cleared.get("changed").asBoolean()).isTrue();
        assertThat(cleared.at("/record/deductions").isNull()).isTrue();
        assertThat(stored(id)).isNull();
        // and null too
        updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"note":"Có phụ cấp","deductions":{"otherYen":100}}"""
                .formatted(lawson));
        JsonNode nulled = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"note":"Có phụ cấp","deductions":null}"""
                .formatted(lawson));
        assertThat(nulled.get("changed").asBoolean()).isTrue();
        assertThat(nulled.at("/record/deductions").isNull()).isTrue();
        assertThat(stored(id)).isNull();
        // clearing what is not there changes nothing
        assertThat(updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"note":"Có phụ cấp","deductions":{}}"""
                .formatted(lawson)).get("changed").asBoolean()).isFalse();
    }

    @Test
    void everyCheckWithItsKeyAndMessage() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        String base = "{\"workPlaceId\":" + lawson + ",\"month\":\"2026-11\",\"grossYen\":100000,\"transportYen\":10000";

        // each field: null or a JSON integer 0 … 2,000,000
        for (String field : List.of("incomeTaxYen", "residentTaxYen", "healthInsuranceYen", "pensionYen",
                "employmentInsuranceYen", "otherYen", "nontaxableOtherYen")) {
            for (String bad : List.of("-1", "2000001", "1.5", "\"100\"", "true", "[]")) {
                assertThat(fields(postAs(me, RECORDS, base + ",\"deductions\":{\"" + field + "\":" + bad + "}}")))
                        .as(field + "=" + bad).containsExactly(Map.entry("deductions." + field, BAD_AMOUNT));
            }
        }
        // two wrong fields: two keys; no sum is checked over them
        assertThat(fields(postAs(me, RECORDS, base + ",\"deductions\":{\"incomeTaxYen\":-5,\"otherYen\":\"x\","
                + "\"residentTaxYen\":999999}}")))
                .containsExactlyInAnyOrderEntriesOf(Map.of("deductions.incomeTaxYen", BAD_AMOUNT,
                        "deductions.otherYen", BAD_AMOUNT));
        // not an object
        for (String bad : List.of("[]", "\"abc\"", "12", "true")) {
            assertThat(fields(postAs(me, RECORDS, base + ",\"deductions\":" + bad + "}")))
                    .as(bad).containsExactly(Map.entry("deductions", "Giá trị không hợp lệ."));
        }
        // Σ of the six withheld amounts > gross (non-taxable other does not count)
        assertThat(fields(postAs(me, RECORDS, base + ",\"deductions\":{\"incomeTaxYen\":50000,\"residentTaxYen\":30000,"
                + "\"healthInsuranceYen\":10000,\"pensionYen\":5000,\"employmentInsuranceYen\":4000,\"otherYen\":1001}}")))
                .containsExactly(Map.entry("deductions", ABOVE_GROSS));
        // equal to the gross is fine
        JsonNode exact = created(me, base + ",\"deductions\":{\"incomeTaxYen\":50000,\"residentTaxYen\":30000,"
                + "\"healthInsuranceYen\":10000,\"pensionYen\":5000,\"employmentInsuranceYen\":4000,\"otherYen\":1000,"
                + "\"nontaxableOtherYen\":90000}}");
        assertThat(exact.at("/deductions/nontaxableOtherYen").asLong()).isEqualTo(90_000);
        long id = exact.get("id").asLong();
        // transport + non-taxable other > gross
        String put = "{\"workPlaceId\":" + lawson + ",\"month\":\"2026-11\",\"grossYen\":100000";
        assertThat(fields(putAs(me, RECORDS + "/" + id, put + ",\"transportYen\":10000,"
                + "\"deductions\":{\"nontaxableOtherYen\":90001}}")))
                .containsExactly(Map.entry("deductions.nontaxableOtherYen", NONTAXABLE_ABOVE));
        // transport null counts 0
        assertThat(updated(me, id, put + ",\"deductions\":{\"nontaxableOtherYen\":100000}}").get("changed").asBoolean())
                .isTrue();
        // both sums at once
        assertThat(fields(putAs(me, RECORDS + "/" + id, put + ",\"transportYen\":60000,\"deductions\":"
                + "{\"incomeTaxYen\":100001,\"nontaxableOtherYen\":40001}}")))
                .containsExactlyInAnyOrderEntriesOf(Map.of("deductions", ABOVE_GROSS,
                        "deductions.nontaxableOtherYen", NONTAXABLE_ABOVE));
        // with the other fields' problems: every problem at once
        assertThat(fields(postAs(me, RECORDS, "{\"workPlaceId\":" + lawson + ",\"month\":\"2026-08\","
                + "\"grossYen\":-1,\"deductions\":{\"incomeTaxYen\":-1}}")))
                .containsKeys("grossYen", "deductions.incomeTaxYen");
    }

    @Test
    void keptDeductionsAreCheckedAgainstTheNewGrossAndTransport() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long id = created(me, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":100000,"transportYen":10000,
                 "deductions":{"incomeTaxYen":20000,"residentTaxYen":30000,"nontaxableOtherYen":10000}}"""
                .formatted(lawson)).get("id").asLong();
        // a lower gross without the key: the kept deductions no longer fit
        assertThat(fields(putAs(me, RECORDS + "/" + id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":49999,"transportYen":0}""".formatted(lawson))))
                .containsExactly(Map.entry("deductions", ABOVE_GROSS));
        // a higher transport without the key: transport + non-taxable other > gross
        assertThat(fields(putAs(me, RECORDS + "/" + id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":100000,"transportYen":90001}""".formatted(lawson))))
                .containsExactly(Map.entry("deductions.nontaxableOtherYen", NONTAXABLE_ABOVE));
        // nothing was written
        assertThat(jdbc.queryForObject("SELECT gross_yen FROM work_pay_records WHERE id = ?", Long.class, id))
                .isEqualTo(100_000);
        // clearing them in the same request lets the lower gross through
        JsonNode lower = updated(me, id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":40000,"deductions":null}""".formatted(lawson));
        assertThat(lower.at("/record/grossYen").asLong()).isEqualTo(40_000);
        assertThat(lower.at("/record/deductions").isNull()).isTrue();
    }

    @Test
    void anotherMembersRecordStaysNotFound() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long id = created(me, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"deductions":{"incomeTaxYen":2420}}"""
                .formatted(lawson)).get("id").asLong();
        long other = member();
        ResultActions foreign = putAs(other, RECORDS + "/" + id, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":150000,"deductions":null}""".formatted(lawson));
        assertThat(status(foreign)).isEqualTo(404);
        assertThat(stored(id)).isNotNull();
    }
}
