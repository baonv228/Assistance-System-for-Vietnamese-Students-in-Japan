package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;

/** Long vacations (FR-08, BR-W05): fields, the 120-day limit and overlaps (WMSG-09). */
class WorkVacationFlowTest extends WorkTestSupport {

    private static final String VACATIONS = "/api/me/work/vacations";

    private static String vacation(String name, String start, String end) {
        return "{\"name\":\"" + name + "\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\"}";
    }

    @Test
    void aVacationIsSavedListedChangedAndDeleted() throws Exception {
        long me = member();
        ResultActions created = postAs(me, VACATIONS,
                "{\"name\":\"  Nghỉ đông \",\"startDate\":\"2026-12-21\",\"endDate\":\"2027-01-05\",\"note\":\"Theo lịch trường\"}");
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode saved = tree(created).at("/data/vacation");
        long id = saved.get("id").asLong();
        assertThat(saved.get("name").asText()).isEqualTo("Nghỉ đông");
        assertThat(saved.get("startDate").asText()).isEqualTo("2026-12-21");
        assertThat(saved.get("endDate").asText()).isEqualTo("2027-01-05");
        assertThat(saved.get("days").asInt()).isEqualTo(16);
        assertThat(saved.get("note").asText()).isEqualTo("Theo lịch trường");
        assertThat(tree(created).at("/data/warnings").isArray()).isTrue();

        JsonNode list = tree(getAs(me, VACATIONS)).get("data");
        assertThat(list.get("vacations")).hasSize(1);
        assertThat(list.at("/limits/maxDays").asInt()).isEqualTo(120);
        assertThat(list.at("/limits/nameMax").asInt()).isEqualTo(60);

        ResultActions same = putAs(me, VACATIONS + "/" + id,
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-21\",\"endDate\":\"2027-01-05\",\"note\":\"Theo lịch trường\"}");
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        ResultActions changed = putAs(me, VACATIONS + "/" + id, vacation("Nghỉ đông", "2026-12-22", "2027-01-06"));
        assertThat(status(changed)).isEqualTo(200);
        assertThat(tree(changed).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(changed).at("/data/vacation/startDate").asText()).isEqualTo("2026-12-22");
        assertThat(tree(changed).at("/data/vacation/note").isNull()).isTrue();

        ResultActions deleted = deleteAs(me, VACATIONS + "/" + id);
        assertThat(status(deleted)).isEqualTo(200);
        assertThat(tree(deleted).at("/data/deleted").asBoolean()).isTrue();
        assertThat(tree(deleted).at("/data/warnings").isArray()).isTrue();
        assertThat(count("work_vacations", me)).isZero();
        ResultActions missing = deleteAs(me, VACATIONS + "/" + id);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).get("message").asText()).isEqualTo("Không tìm thấy kỳ nghỉ này.");
    }

    @Test
    void theFieldsAndTheLengthAreChecked() throws Exception {
        long me = member();
        ResultActions refused = postAs(me, VACATIONS, "{\"name\":\" \",\"startDate\":\"2026-12-21\",\"endDate\":\"2026-12-20\"}");
        assertThat(status(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/name").asText()).isEqualTo("Hãy nhập tên kỳ nghỉ.");
        assertThat(tree(refused).at("/data/endDate").asText()).isEqualTo("Ngày kết thúc không được trước ngày bắt đầu.");

        ResultActions noDates = postAs(me, VACATIONS, "{\"name\":\"Hè\"}");
        assertThat(tree(noDates).at("/data/startDate").asText()).isEqualTo("Ngày không hợp lệ.");
        assertThat(tree(noDates).at("/data/endDate").asText()).isEqualTo("Ngày không hợp lệ.");

        ResultActions longName = postAs(me, VACATIONS, vacation("a".repeat(61), "2027-01-10", "2027-01-11"));
        assertThat(tree(longName).at("/data/name").asText()).isEqualTo("Tên kỳ nghỉ tối đa 60 ký tự.");

        // 120 dates (end − start = 119 days) is the most
        assertThat(status(postAs(me, VACATIONS, vacation("Hè dài", "2027-03-01", "2027-06-28")))).isEqualTo(201);
        ResultActions tooLong = postAs(me, VACATIONS, vacation("Quá dài", "2027-07-01", "2027-10-29"));
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/endDate").asText()).isEqualTo("Kỳ nghỉ dài tối đa 120 ngày.");

        ResultActions far = postAs(me, VACATIONS, vacation("Xa", "2027-12-10", "2027-12-20"));
        assertThat(status(far)).isEqualTo(400);
        assertThat(tree(far).at("/data/endDate").asText())
                .isEqualTo("Ngày của kỳ nghỉ phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.");
        assertThat(count("work_vacations", me)).isEqualTo(1);
    }

    @Test
    void vacationsNeverOverlap() throws Exception {
        long me = member();
        long winter = tree(postAs(me, VACATIONS, vacation("Nghỉ đông", "2026-12-21", "2027-01-05")))
                .at("/data/vacation/id").asLong();
        ResultActions overlap = postAs(me, VACATIONS, vacation("Tết", "2027-01-05", "2027-01-10"));
        assertThat(status(overlap)).isEqualTo(409);
        assertThat(tree(overlap).at("/data/code").asText()).isEqualTo("WMSG-09");
        assertThat(tree(overlap).at("/data/conflictVacationId").asLong()).isEqualTo(winter);
        assertThat(tree(overlap).get("message").asText()).startsWith("Kỳ nghỉ này trùng với kỳ nghỉ “Nghỉ đông” (");

        // The next day is fine; editing a vacation does not meet itself
        long tet = tree(postAs(me, VACATIONS, vacation("Tết", "2027-01-06", "2027-01-10")))
                .at("/data/vacation/id").asLong();
        assertThat(status(putAs(me, VACATIONS + "/" + winter, vacation("Nghỉ đông", "2026-12-20", "2027-01-05"))))
                .isEqualTo(200);
        ResultActions grow = putAs(me, VACATIONS + "/" + winter, vacation("Nghỉ đông", "2026-12-20", "2027-01-07"));
        assertThat(status(grow)).isEqualTo(409);
        assertThat(tree(grow).at("/data/conflictVacationId").asLong()).isEqualTo(tet);
    }
}
