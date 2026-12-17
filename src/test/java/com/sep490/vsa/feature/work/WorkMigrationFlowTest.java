package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** V32: the seeded rule versions and setting, the Admin's view of the setting, and "Xóa tài khoản". */
class WorkMigrationFlowTest extends WorkTestSupport {

    @Autowired
    private WorkEvaluator evaluator;

    @Test
    void theSeededRuleVersionsAreTheDefaultsOfTheRuleBook() {
        Comparator<RuleVersion> order = Comparator.comparing(RuleVersion::ruleCode)
                .thenComparing(RuleVersion::effectiveFrom);
        List<RuleVersion> stored = evaluator.versions().stream().sorted(order).toList();
        List<RuleVersion> defaults = RuleBook.defaults().versions().stream().sorted(order).toList();
        assertThat(stored).containsExactlyElementsOf(defaults);
    }

    @Test
    void theWarnSettingIsSeededAndShownToTheAdmin() throws Exception {
        assertThat(jdbc.queryForObject("SELECT setting_value FROM system_settings WHERE setting_key = 'work_warn_minutes'",
                String.class)).isEqualTo("1440");
        long admin = user("ADMIN", "ACTIVE");
        ResultActions settings = getAs(admin, "ADMIN", "/api/admin/settings");
        assertThat(status(settings)).isEqualTo(200);
        JsonNode item = null;
        for (JsonNode candidate : tree(settings).get("data")) {
            if ("work_warn_minutes".equals(candidate.get("settingKey").asText())) {
                item = candidate;
            }
        }
        assertThat(item).isNotNull();
        assertThat(item.get("wired").asBoolean()).isTrue();
        assertThat(item.get("min").asInt()).isEqualTo(60);
        assertThat(item.get("max").asInt()).isEqualTo(1679);
        assertThat(item.get("group").asText()).isEqualTo("Sổ làm thêm");
        assertThat(item.get("label").asText()).isEqualTo("Mức nhắc sắp đạt giới hạn 7 ngày (phút)");
    }

    @Test
    void deletingTheAccountDeletesTheWholeBook() throws Exception {
        long me = member();
        long other = member();
        long lawson = place(me, "Lawson");
        shift(me, lawson, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        shift(me, lawson, "2026-12-18T18:00", "2026-12-18T22:00");
        postAs(me, "/api/me/work/vacations", "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-21\",\"endDate\":\"2027-01-05\"}");
        // Phase 2–3: a wage, a template, a pay record, the settings and a reminder mark
        assertThat(status(postAs(me, "/api/me/work/places/" + lawson + "/wages", "{\"hourlyWageYen\":1100}")))
                .isEqualTo(201);
        assertThat(status(postAs(me, "/api/me/work/templates", "{\"workPlaceId\":" + lawson
                + ",\"weekdays\":[2],\"start\":\"09:00\",\"end\":\"12:00\"}"))).isEqualTo(201);
        assertThat(status(postAs(me, "/api/me/work/pay-records", "{\"workPlaceId\":" + lawson
                + ",\"month\":\"2026-11\",\"grossYen\":50000}"))).isEqualTo(201);
        jdbc.update("INSERT INTO work_member_settings (user_id, alerts_enabled) VALUES (?, FALSE)", me);
        jdbc.update("""
                INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at)
                VALUES (?, 'PENDING', '2026-12-15', 'INFO', NOW())""", me);
        long otherPlace = place(other, "Lawson");
        shift(other, otherPlace, "2026-12-18T18:00", "2026-12-18T22:00");
        assertThat(status(postAs(other, "/api/me/work/places/" + otherPlace + "/wages", "{\"hourlyWageYen\":1200}")))
                .isEqualTo(201);
        assertThat(status(postAs(other, "/api/me/work/pay-records", "{\"workPlaceId\":" + otherPlace
                + ",\"month\":\"2026-11\",\"grossYen\":60000}"))).isEqualTo(201);

        ResultActions deleted = deleteAs(me, "/api/me");
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        assertThat(count("work_shifts", me)).isZero();
        assertThat(count("work_vacations", me)).isZero();
        assertThat(count("work_places", me)).isZero();
        for (String table : List.of("work_place_wages", "work_shift_templates", "work_pay_records",
                "work_member_settings", "work_alert_marks")) {
            assertThat(count(table, me)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, me)).isEqualTo("DELETED");
        // Another member's book stays
        assertThat(count("work_shifts", other)).isEqualTo(1);
        assertThat(count("work_places", other)).isEqualTo(1);
        assertThat(count("work_place_wages", other)).isEqualTo(1);
        assertThat(count("work_pay_records", other)).isEqualTo(1);
    }
}
