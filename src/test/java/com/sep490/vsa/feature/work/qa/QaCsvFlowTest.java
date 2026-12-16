package com.sep490.vsa.feature.work.qa;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Xuất bảng giờ" (QA): the file as a spreadsheet reads it. Parsed here with an RFC 4180 reader of its own: every
 * cell quoted, quotes doubled, CR/LF kept inside cells, a cell a spreadsheet would run as a formula starts with ',
 * BOM and CRLF, only the member's own non-cancelled shifts.
 */
class QaCsvFlowTest extends QaSupport {

    /** Names and notes a member may type; each must come back as typed (with a leading ' where needed). */
    private static final List<String> NASTY = List.of(
            "=HYPERLINK(\"http://x.test\",\"bấm\")", "+81-90-1234", "-2+3", "@SUM(A1:A2)", "=cmd|' /C calc'!A0",
            "Quán \"Bò\", Shinjuku", "Dòng 1\nDòng 2", "Dòng 1\r\nDòng 2\r", "コンビニ・セブン-イレブン", "Phở Hà Nội ạ",
            "a\tb", "'đã có nháy", "x,y,\"z\"");

    private static List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i += 2;
                        continue;
                    }
                    quoted = false;
                } else {
                    cell.append(c);
                }
                i++;
                continue;
            }
            if (c == '"') {
                assertThat(cell.length()).as("a quote inside an unquoted cell at " + i).isZero();
                quoted = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
                i++;
            } else {
                throw new AssertionError("character outside quotes: " + (int) c + " at " + i);
            }
            i++;
        }
        assertThat(quoted).as("file ends inside a quoted cell").isFalse();
        if (!row.isEmpty() || cell.length() > 0) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

    private static String expected(String typed) {
        String text = typed.strip();
        char first = text.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r'
                ? "'" + text : text;
    }

    @Test
    void nastyNamesAndNotesComeBackAsTextInTheirOwnCells() throws Exception {
        long me = member();
        long other = member();
        List<Long> places = new ArrayList<>();
        for (int i = 0; i < NASTY.size(); i++) {
            String name = NASTY.get(i);
            ResultActions created = postAs(me, BASE + "/places", json.writeValueAsString(java.util.Map.of(
                    "name", name, "category", "KONBINI", "colorIndex", i % 8)));
            if (status(created) == 400) {
                // too many places at once (≤ 10 active): archive the older ones
                for (long id : places) {
                    putAs(me, BASE + "/places/" + id + "/archived", "{\"archived\":true}");
                }
                created = postAs(me, BASE + "/places", json.writeValueAsString(java.util.Map.of(
                        "name", name, "category", "KONBINI", "colorIndex", i % 8)));
            }
            assertThat(status(created)).as(name + " " + body(created)).isEqualTo(201);
            long place = tree(created).at("/data/place/id").asLong();
            places.add(place);
            LocalDateTime start = LocalDateTime.of(2026, 12, 1 + i, 8, 0);
            // archived places cannot get new shifts: add the shift right after creating the place
            saveShift(me, place, start, start.plusHours(3), 15, true, NASTY.get(NASTY.size() - 1 - i));
        }
        // a cancelled and a planned shift (not in the default file), another member's shift (never)
        long planned = saveShiftId(me, places.get(places.size() - 1), LocalDateTime.of(2026, 12, 20, 8, 0),
                LocalDateTime.of(2026, 12, 20, 9, 0), 0);
        long cancelled = saveShiftId(me, places.get(places.size() - 1), LocalDateTime.of(2026, 12, 21, 8, 0),
                LocalDateTime.of(2026, 12, 21, 9, 0), 0);
        assertThat(status(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"))).isEqualTo(200);
        long otherPlace = place(other, "Bí mật của người khác");
        saveShift(other, otherPlace, LocalDateTime.of(2026, 12, 2, 8, 0), LocalDateTime.of(2026, 12, 2, 11, 0), 0, true,
                "ghi chú bí mật");

        MockHttpServletResponse response = getAs(me, BASE + "/export?from=2026-12-01&to=2026-12-31&note=true")
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).startsWith("text/csv").containsIgnoringCase("charset=UTF-8");
        assertThat(response.getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"so-lam-them_2026-12-01_2026-12-31.csv\"");
        assertThat(response.getHeader("Cache-Control")).contains("no-store").contains("private");
        byte[] bytes = response.getContentAsByteArray();
        assertThat(Arrays.copyOf(bytes, 3)).containsExactly(0xEF, 0xBB, 0xBF);
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(text).endsWith("\r\n").doesNotContain("Bí mật").doesNotContain("bí mật");
        List<List<String>> rows = parse(text);
        assertThat(rows.get(0)).hasSize(1);
        assertThat(rows.get(0).get(0)).startsWith("Số liệu do bạn tự nhập");
        assertThat(rows.get(1).get(0)).startsWith("Khoảng: 2026-12-01 – 2026-12-31");
        assertThat(rows.get(2)).containsExactly("");
        List<String> header = rows.get(3);
        assertThat(header).hasSize(11);
        List<List<String>> shifts = rows.subList(4, rows.size() - 1);
        assertThat(shifts).hasSize(NASTY.size());                    // the planned and cancelled ones are not there
        for (int i = 0; i < NASTY.size(); i++) {
            List<String> row = shifts.get(i);
            assertThat(row).as("row " + i).hasSize(11);
            assertThat(row.get(0)).isEqualTo("2026-12-" + String.format("%02d", 1 + i));
            assertThat(row.get(2)).as("place " + NASTY.get(i)).isEqualTo(expected(NASTY.get(i)));
            assertThat(row.get(10)).as("note " + NASTY.get(NASTY.size() - 1 - i))
                    .isEqualTo(expected(NASTY.get(NASTY.size() - 1 - i)));
            assertThat(row.get(5)).isEqualTo("15");
            assertThat(row.get(7)).isEqualTo("165");
            assertThat(row.get(8)).isEqualTo("Đã làm");
            for (String cell : row) {
                assertThat(cell.isEmpty() || "=+-@\t\r".indexOf(cell.charAt(0)) < 0).as("formula cell " + cell).isTrue();
            }
        }
        List<String> total = rows.get(rows.size() - 1);
        assertThat(total.get(0)).isEqualTo("Tổng");
        assertThat(total.get(7)).isEqualTo(String.valueOf(165 * NASTY.size()));

        // ALL adds the planned shift, never the cancelled one
        String all = new String(getAs(me, BASE + "/export?from=2026-12-01&to=2026-12-31&include=ALL")
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        List<List<String>> allRows = parse(all.substring(1));
        assertThat(allRows).hasSize(4 + NASTY.size() + 1 + 1);
        assertThat(allRows.stream().filter(r -> r.size() > 8 && r.get(0).equals("2026-12-21")).count()).isZero();
        assertThat(planned).isPositive();
        assertThat(allRows.stream().filter(r -> r.size() > 8 && r.get(0).equals("2026-12-20")).findFirst()
                .orElseThrow().get(8)).isEqualTo("Đã lên lịch");
    }

    @Test
    void aNightShiftAndAShiftEndingAtMidnightAreWrittenOnTheirStartDate() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        saveShift(me, place, LocalDateTime.of(2026, 12, 10, 22, 0), LocalDateTime.of(2026, 12, 11, 6, 0), 60, true, null);
        saveShift(me, place, LocalDateTime.of(2026, 12, 11, 16, 0), LocalDateTime.of(2026, 12, 12, 0, 0), 0, true, null);
        byte[] bytes = getAs(me, BASE + "/export?from=2026-12-11&to=2026-12-11").andReturn().getResponse()
                .getContentAsByteArray();
        List<List<String>> rows = parse(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8));
        // only the shift starting on 11/12 is in a file of 11/12 (the night shift belongs to 10/12)
        assertThat(rows).hasSize(4 + 1 + 1);
        assertThat(rows.get(4).get(3)).isEqualTo("16:00");
        assertThat(rows.get(4).get(6)).isEqualTo("8:00");
        bytes = getAs(me, BASE + "/export?from=2026-12-10&to=2026-12-10").andReturn().getResponse()
                .getContentAsByteArray();
        rows = parse(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8));
        assertThat(rows.get(4).get(4)).isEqualTo("06:00 (+1)");
        assertThat(rows.get(4).get(7)).isEqualTo("420");
    }
}
