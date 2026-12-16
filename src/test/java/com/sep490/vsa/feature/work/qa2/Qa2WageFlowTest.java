package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Wage versions (contract §6.1, BR-W19, D-09 option B, D-29): list, create, edit, delete, limits and errors. */
class Qa2WageFlowTest extends Qa2Support {

    private ResultActions postWage(long user, long place, Object body) throws Exception {
        return postAs(user, BASE + "/places/" + place + "/wages", js(body));
    }

    @Test
    void theListCarriesItsLimitsAndTheLawsNightRate() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        JsonNode data = wages(me, p);
        assertThat(data.path("wages").isArray()).isTrue();
        assertThat(data.path("wages")).isEmpty();
        JsonNode limits = data.path("limits");
        assertThat(limits.path("wageMin").asInt()).isEqualTo(1);
        assertThat(limits.path("wageMax").asInt()).isEqualTo(20_000);
        assertThat(limits.path("nightPctMin").asInt()).isZero();
        assertThat(limits.path("nightPctMax").asInt()).isEqualTo(100);
        assertThat(limits.path("transportMax").asInt()).isEqualTo(10_000);
        assertThat(limits.path("versionsMax").asInt()).isEqualTo(50);
        assertThat(data.path("lawNightPremiumPct").asInt()).isEqualTo(25);
        assertThat(data.path("minWage").isNull()).as("no prefecture").isTrue();
    }

    @Test
    void aWageGivenWithThePlaceAppliesFromTheStartAndDefaultsApply() throws Exception {
        long me = member();
        ResultActions created = postAs(me, BASE + "/places", js(obj("name", "Matsuya", "category", "RESTAURANT",
                "colorIndex", 3, "wage", obj("hourlyWageYen", 1150))));
        JsonNode data = ok(created, 201);
        JsonNode place = data.path("place");
        assertThat(data.has("notices")).as("place save answers carry notices: " + data).isTrue();
        assertThat(place.path("wageCount").asInt()).isEqualTo(1);
        assertThat(place.path("nextWage").isNull()).isTrue();
        JsonNode wage = place.path("wage");
        assertThat(wage.path("hourlyWageYen").asInt()).as(place.toString()).isEqualTo(1150);
        assertThat(wage.path("nightPremiumPct").asInt()).isEqualTo(25);
        assertThat(wage.path("transportYenPerDay").asInt()).isZero();
        assertThat(wage.path("effectiveFrom").isNull()).isTrue();
        assertThat(wage.path("endDate").isNull()).isTrue();
        assertThat(wage.path("current").asBoolean()).isTrue();
        long id = place.path("id").asLong();
        assertThat(jdbc.queryForObject("SELECT effective_from FROM work_place_wages WHERE work_place_id = ?",
                LocalDate.class, id)).as("stored as 2000-01-01").isEqualTo(LocalDate.of(2000, 1, 1));

        // a future version is "nextWage"; the current one stays "wage" (everywhere a place is shown)
        addWage(me, id, LocalDate.of(2027, 4, 1), 1250, 30, 300);
        JsonNode listed = null;
        for (JsonNode p : ok(getAs(me, BASE + "/places"), 200).path("places")) {
            if (p.path("id").asLong() == id) {
                listed = p;
            }
        }
        assertThat(listed).isNotNull();
        assertThat(listed.path("wageCount").asInt()).isEqualTo(2);
        assertThat(listed.at("/wage/hourlyWageYen").asInt()).isEqualTo(1150);
        assertThat(listed.at("/wage/endDate").asText()).isEqualTo("2027-03-31");
        assertThat(listed.at("/nextWage/hourlyWageYen").asInt()).isEqualTo(1250);
        assertThat(listed.at("/nextWage/effectiveFrom").asText()).isEqualTo("2027-04-01");
        assertThat(listed.at("/nextWage/current").asBoolean(true)).isFalse();

        // PUT /places ignores "wage"
        ok(putAs(me, BASE + "/places/" + id, js(obj("name", "Matsuya 2", "category", "RESTAURANT", "colorIndex", 3,
                "wage", obj("hourlyWageYen", 9999)))), 200);
        JsonNode after = wages(me, id).path("wages");
        assertThat(after).hasSize(2);
        assertThat(after.get(0).path("hourlyWageYen").asInt()).isEqualTo(1150);
    }

    @Test
    void aBadWageWithANewPlaceSavesNothingAndNamesItsFields() throws Exception {
        long me = member();
        int before = count("work_places", me);
        JsonNode fields = fields(postAs(me, BASE + "/places", js(obj("name", "", "category", "KONBINI",
                "wage", obj("hourlyWageYen", 0, "nightPremiumPct", 101, "transportYenPerDay", 10_001)))));
        assertThat(fields.has("name")).as(fields.toString()).isTrue();
        assertThat(fields.path("wage.hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(fields.path("wage.nightPremiumPct").asText()).isEqualTo("Phụ cấp đêm từ 0 đến 100%.");
        assertThat(fields.path("wage.transportYenPerDay").asText())
                .isEqualTo("Tiền đi lại từ 0 đến 10.000 yên một ngày.");
        assertThat(count("work_places", me)).isEqualTo(before);
        assertThat(count("work_place_wages", me)).isZero();
    }

    @Test
    void everyBadFieldIsNamedAtOnceAndTheBoundsAreAccepted() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        JsonNode fields = fields(postWage(me, p, obj("effectiveFrom", "2023-12-15", "hourlyWageYen", 0,
                "nightPremiumPct", 101, "transportYenPerDay", 10_001)));
        assertThat(fields.path("hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(fields.path("nightPremiumPct").asText()).isEqualTo("Phụ cấp đêm từ 0 đến 100%.");
        assertThat(fields.path("transportYenPerDay").asText()).isEqualTo("Tiền đi lại từ 0 đến 10.000 yên một ngày.");
        assertThat(fields.path("effectiveFrom").asText())
                .isEqualTo("Ngày áp dụng phải trong khoảng 3 năm trước đến 1 năm sau.");

        fields = fields(postWage(me, p, obj("effectiveFrom", "2027-12-17", "hourlyWageYen", 20_001,
                "nightPremiumPct", -1, "transportYenPerDay", -1)));
        assertThat(fields.has("effectiveFrom")).isTrue();
        assertThat(fields.has("hourlyWageYen")).isTrue();
        assertThat(fields.has("nightPremiumPct")).isTrue();
        assertThat(fields.has("transportYenPerDay")).isTrue();

        for (Object bad : new Object[]{1100.5, "abc", null, true}) {
            Map<String, Object> body = obj("effectiveFrom", "2026-11-01", "hourlyWageYen", bad);
            assertThat(fields(postWage(me, p, body)).has("hourlyWageYen")).as("hourlyWageYen " + bad).isTrue();
        }
        assertThat(fields(postWage(me, p, obj("effectiveFrom", "2026-02-30", "hourlyWageYen", 1000)))
                .has("effectiveFrom")).isTrue();
        assertThat(count("work_place_wages", me)).isZero();

        // lower bounds, then upper bounds (today 16/12/2026: 3 years back, 1 year on)
        JsonNode low = ok(postWage(me, p, obj("effectiveFrom", "2023-12-16", "hourlyWageYen", 1,
                "nightPremiumPct", 0, "transportYenPerDay", 0)), 201).path("wage");
        assertThat(low.path("effectiveFrom").asText()).isEqualTo("2023-12-16");
        assertThat(low.path("nightPremiumPct").asInt()).isZero();
        JsonNode high = ok(postWage(me, p, obj("effectiveFrom", "2027-12-16", "hourlyWageYen", 20_000,
                "nightPremiumPct", 100, "transportYenPerDay", 10_000)), 201).path("wage");
        assertThat(high.path("hourlyWageYen").asInt()).isEqualTo(20_000);
        assertThat(high.path("transportYenPerDay").asInt()).isEqualTo(10_000);
        assertThat(high.path("current").asBoolean(true)).isFalse();
        assertThat(high.path("workPlaceId").asLong()).isEqualTo(p);
    }

    @Test
    void theSameStartTwiceIsAConflictNamingTheOtherVersion() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1100);
        long nov = addWage(me, p, LocalDate.of(2026, 11, 1), 1200, null, null);
        JsonNode conflict = conflict(postWage(me, p, obj("effectiveFrom", "2026-11-01", "hourlyWageYen", 1300)),
                "WMSG-13");
        assertThat(conflict.path("message").asText()).isEqualTo("Nơi làm này đã có mức lương áp dụng từ 01/11/2026.");
        assertThat(conflict.at("/data/wageId").asLong()).isEqualTo(nov);
        JsonNode fromStart = conflict(postWage(me, p, obj("effectiveFrom", null, "hourlyWageYen", 1300)), "WMSG-13");
        assertThat(fromStart.path("message").asText()).isEqualTo("Nơi làm này đã có mức lương áp dụng từ đầu.");
        // moving a version onto another's date is the same conflict
        long dec = addWage(me, p, LocalDate.of(2026, 12, 1), 1250, null, null);
        conflict(putAs(me, BASE + "/places/" + p + "/wages/" + dec,
                js(obj("effectiveFrom", "2026-11-01", "hourlyWageYen", 1250))), "WMSG-13");
        assertThat(wages(me, p).path("wages")).hasSize(3);
    }

    @Test
    void editingMovingAndDeletingAVersion() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1100);
        long nov = addWage(me, p, LocalDate.of(2026, 11, 1), 1200, 25, 0);
        done(me, p, LocalDateTime.of(2026, 11, 10, 9, 0), LocalDateTime.of(2026, 11, 10, 13, 0), 0);

        String same = js(obj("effectiveFrom", "2026-11-01", "hourlyWageYen", 1200, "nightPremiumPct", 25,
                "transportYenPerDay", 0));
        JsonNode unchanged = ok(putAs(me, BASE + "/places/" + p + "/wages/" + nov, same), 200);
        assertThat(unchanged.path("changed").asBoolean(true)).isFalse();
        assertThat(unchanged.has("notices")).isTrue();

        // a typo fixed: every shift of that version is counted again (BR-W19)
        JsonNode fixed = ok(putAs(me, BASE + "/places/" + p + "/wages/" + nov, js(obj("effectiveFrom", "2026-11-01",
                "hourlyWageYen", 1210, "nightPremiumPct", 25, "transportYenPerDay", 0))), 200);
        assertThat(fixed.path("changed").asBoolean()).isTrue();
        assertThat(fixed.at("/wage/hourlyWageYen").asInt()).isEqualTo(1210);
        assertMoney(month(income(me, 2026), "2026-11").path("forecast"), 4_840, 0, 0, 0);

        // moved after the shift: the shift goes back to the first version
        ok(putAs(me, BASE + "/places/" + p + "/wages/" + nov, js(obj("effectiveFrom", "2026-11-11",
                "hourlyWageYen", 1210))), 200);
        assertMoney(month(income(me, 2026), "2026-11").path("forecast"), 4_400, 0, 0, 0);
        JsonNode list = wages(me, p).path("wages");
        assertThat(list.get(0).path("shiftCount").asInt()).isEqualTo(1);
        assertThat(list.get(1).path("shiftCount").asInt()).isZero();

        JsonNode deleted = ok(deleteAs(me, BASE + "/places/" + p + "/wages/" + nov), 200);
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        assertThat(wages(me, p).path("wages")).hasSize(1);
        assertThat(status(deleteAs(me, BASE + "/places/" + p + "/wages/" + nov))).isEqualTo(404);
        ResultActions missing = putAs(me, BASE + "/places/" + p + "/wages/" + nov, same);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).path("message").asText()).isEqualTo("Không tìm thấy mức lương này.");
    }

    @Test
    void aWageOfAnotherPlaceIsNotFoundThroughThisOne() throws Exception {
        long me = member();
        long a = placeWithWage(me, "A", 1100);
        long b = placeWithWage(me, "B", 1200);
        long ofB = wages(me, b).at("/wages/0/id").asLong();
        String body = js(obj("effectiveFrom", null, "hourlyWageYen", 1));
        ResultActions put = putAs(me, BASE + "/places/" + a + "/wages/" + ofB, body);
        assertThat(status(put)).isEqualTo(404);
        assertThat(tree(put).path("message").asText()).isEqualTo("Không tìm thấy mức lương này.");
        assertThat(status(deleteAs(me, BASE + "/places/" + a + "/wages/" + ofB))).isEqualTo(404);
        assertThat(wages(me, b).at("/wages/0/hourlyWageYen").asInt()).isEqualTo(1200);
    }

    @Test
    void anArchivedPlaceKeepsItsHistoryEditable() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Cũ", 1000);
        archive(me, p);
        long id = addWage(me, p, LocalDate.of(2026, 6, 1), 1100, null, null);
        ok(putAs(me, BASE + "/places/" + p + "/wages/" + id, js(obj("effectiveFrom", "2026-06-01",
                "hourlyWageYen", 1150))), 200);
        ok(deleteAs(me, BASE + "/places/" + p + "/wages/" + id), 200);
    }

    @Test
    void aPlaceHoldsAtMostFiftyVersions() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1000);
        for (int i = 1; i < 50; i++) {
            addWage(me, p, LocalDate.of(2025, 1, 1).plusDays(i * 7L), 1000 + i, null, null);
        }
        assertThat(wages(me, p).path("wages")).hasSize(50);
        JsonNode fields = fields(postWage(me, p, obj("effectiveFrom", "2027-06-01", "hourlyWageYen", 2000)));
        assertThat(fields.path("effectiveFrom").asText()).isEqualTo("Mỗi nơi làm có tối đa 50 mức lương.");
        assertThat(wages(me, p).path("wages")).hasSize(50);
        // oldest first
        JsonNode list = wages(me, p).path("wages");
        assertThat(list.get(0).path("effectiveFrom").isNull()).isTrue();
        for (int i = 2; i < list.size(); i++) {
            assertThat(list.get(i).path("effectiveFrom").asText())
                    .isGreaterThan(list.get(i - 1).path("effectiveFrom").asText());
        }
    }
}
