package com.sep490.vsa.feature.work;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** "Xuất CSV" through the API (FR-12): scope, notes, headers, and nothing about the member in the file. */
class WorkExportFlowTest extends WorkTestSupport {

    private static final String EXPORT = "/api/me/work/export";

    private static String csv(ResultActions result) {
        byte[] bytes = result.andReturn().getResponse().getContentAsByteArray();
        assertThat(bytes.length).isGreaterThan(3);
        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
    }

    @Test
    void completedShiftsByDefaultEveryNonCancelledOneWithAll() throws Exception {
        long me = member();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, me);
        long lawson = place(me, "Lawson");
        shift(me, lawson, "2026-12-14T18:00", "2026-12-14T22:00", 15, true);
        shift(me, lawson, "2026-12-15T18:00", "2026-12-15T22:00");                    // waits for confirmation
        long cancelled = shift(me, lawson, "2026-12-17T10:00", "2026-12-17T12:00");
        postAs(me, "/api/me/work/shifts/" + cancelled + "/cancel", null);
        shift(me, lawson, "2026-12-18T22:00", "2026-12-19T03:00");                    // planned, across midnight
        postAs(me, "/api/me/work/vacations", "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-18\",\"endDate\":\"2026-12-31\"}");

        ResultActions completed = getAs(me, EXPORT + "?from=2026-12-01&to=2026-12-31");
        assertThat(status(completed)).isEqualTo(200);
        MockHttpServletResponse response = completed.andReturn().getResponse();
        assertThat(response.getContentType()).isEqualTo("text/csv;charset=UTF-8");
        assertThat(response.getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"so-lam-them_2026-12-01_2026-12-31.csv\"");
        assertThat(response.getHeader("Cache-Control")).contains("no-store").contains("private");
        String text = csv(completed);
        String[] lines = text.split("\r\n");
        assertThat(lines).hasSize(6);
        assertThat(lines[4]).startsWith("\"2026-12-14\",\"T2\",\"Lawson\",\"18:00\",\"22:00\",\"15\",")
                .endsWith("\"225\",\"Đã làm\",\"\"");
        assertThat(lines[5]).startsWith("\"Tổng\"").contains("\"225\"");
        assertThat(text).doesNotContain(email).doesNotContain("Work Test");

        String all = csv(getAs(me, EXPORT + "?from=2026-12-01&to=2026-12-31&include=ALL&note=true"));
        String[] allLines = all.split("\r\n");
        assertThat(allLines).hasSize(8);
        assertThat(allLines[3]).endsWith("\"Ghi chú (備考)\"");
        assertThat(allLines[5]).contains("\"Chờ xác nhận\"");
        assertThat(allLines[6]).startsWith("\"2026-12-18\",\"T6\",\"Lawson\",\"22:00\",\"03:00 (+1)\"")
                .contains("\"Đã lên lịch\",\"Có\"");
        assertThat(all).doesNotContain("2026-12-17");
    }

    @Test
    void theRangeAndTheChoicesAreChecked() throws Exception {
        long me = member();
        ResultActions defaults = getAs(me, EXPORT);
        assertThat(status(defaults)).isEqualTo(200);
        assertThat(defaults.andReturn().getResponse().getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"so-lam-them_2026-09-16_2026-12-16.csv\"");

        ResultActions tooLong = getAs(me, EXPORT + "?from=2025-01-01&to=2026-12-16");
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 400 ngày.");
        assertThat(status(getAs(me, EXPORT + "?include=CANCELLED"))).isEqualTo(400);
        assertThat(status(getAs(me, EXPORT + "?from=2026-12-31&to=2026-12-01"))).isEqualTo(400);
    }
}
