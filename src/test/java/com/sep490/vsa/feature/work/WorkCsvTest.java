package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The CSV file of "Xuất CSV" (FR-12), without Spring: encoding, quoting and formula injection. */
class WorkCsvTest {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 31);
    /** 2026-12-16 12:34 in Japan. */
    private static final Instant NOW = Instant.parse("2026-12-16T03:34:00Z");

    private static WorkCsv.Row row(String place, String start, String end, int breakMinutes, String status,
                                   boolean vacation, String note) {
        LocalDateTime s = LocalDateTime.parse(start);
        LocalDateTime e = LocalDateTime.parse(end);
        int minutes = (int) java.time.Duration.between(s, e).toMinutes() - breakMinutes;
        return new WorkCsv.Row(s, e, place, breakMinutes, minutes, status, vacation, note);
    }

    private static String text(byte[] file) {
        return new String(file, 3, file.length - 3, StandardCharsets.UTF_8);
    }

    @Test
    void theFileStartsWithABomAndEndsLinesWithCrlf() {
        byte[] file = WorkCsv.build(FROM, TO, NOW, List.of(row("Lawson", "2026-12-15T18:00", "2026-12-15T22:00", 0,
                WorkCsv.DONE, false, null)), false);
        assertThat(Arrays.copyOf(file, 3)).containsExactly((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        String text = text(file);
        assertThat(text).endsWith("\r\n");
        assertThat(text.replace("\r\n", "")).doesNotContain("\n").doesNotContain("\r");
        String[] lines = text.split("\r\n", -1);
        assertThat(lines[0]).isEqualTo("\"" + WorkWarnings.DISCLAIMER.replace("\"", "\"\"") + "\"");
        assertThat(lines[1]).isEqualTo("\"Khoảng: 2026-12-01 – 2026-12-31 · Xuất lúc: 2026-12-16 12:34 (giờ Nhật)\"");
        assertThat(lines[2]).isEmpty();
        assertThat(lines[3]).isEqualTo("\"Ngày (日付)\",\"Thứ (曜日)\",\"Nơi làm (勤務先)\",\"Giờ vào (開始)\","
                + "\"Giờ ra (終了)\",\"Nghỉ (phút) (休憩)\",\"Giờ làm (勤務時間)\",\"Phút làm (分)\","
                + "\"Trạng thái (状態)\",\"Kỳ nghỉ dài (長期休業)\"");
        assertThat(lines[4]).startsWith("\"2026-12-15\",\"T3\",\"Lawson\",\"18:00\",\"22:00\",\"0\",\"");
        assertThat(lines[4]).endsWith("\"240\",\"Đã làm\",\"\"");
        assertThat(lines[5]).startsWith("\"Tổng\",\"\",\"\",\"\",\"\",\"\",\"");
        assertThat(lines[5]).endsWith("\"240\",\"\",\"\"");
        assertThat(lines).hasSize(7);
        assertThat(lines[6]).isEmpty();
    }

    @Test
    void everyCellIsQuotedAndFormulasAreDefused() {
        assertThat(WorkCsv.cell("Lawson \"Ueno\"")).isEqualTo("\"Lawson \"\"Ueno\"\"\"");
        assertThat(WorkCsv.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(WorkCsv.cell("=SUM(A1)")).isEqualTo("\"'=SUM(A1)\"");
        assertThat(WorkCsv.cell("+1")).isEqualTo("\"'+1\"");
        assertThat(WorkCsv.cell("-1")).isEqualTo("\"'-1\"");
        assertThat(WorkCsv.cell("@x")).isEqualTo("\"'@x\"");
        assertThat(WorkCsv.cell("\tx")).isEqualTo("\"'\tx\"");
        assertThat(WorkCsv.cell("\rx")).isEqualTo("\"'\rx\"");
        assertThat(WorkCsv.cell("x=1")).isEqualTo("\"x=1\"");
        assertThat(WorkCsv.cell("")).isEqualTo("\"\"");
        assertThat(WorkCsv.cell(null)).isEqualTo("\"\"");

        byte[] file = WorkCsv.build(FROM, TO, NOW, List.of(row("=HYPERLINK(\"x\")", "2026-12-15T18:00",
                "2026-12-15T22:00", 0, WorkCsv.DONE, false, "@cmd")), true);
        String text = text(file);
        assertThat(text).contains("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(text).contains("\"'@cmd\"");
    }

    /** Spreadsheets may drop leading blanks before reading a formula: ASCII, Unicode spaces and invisible characters. */
    @Test
    void aFormulaAfterLeadingBlanksIsDefusedToo() {
        for (String blanks : List.of(" ", "  ", "\n", " ", " ", " ", "　", " ", "​",
                "﻿", "‎", "  　")) {
            for (String formula : List.of("=1+1", "+81", "-2", "@SUM(A1)")) {
                String typed = blanks + formula;
                assertThat(WorkCsv.cell(typed)).as("U+%04X…", (int) typed.charAt(0)).isEqualTo("\"'" + typed + "\"");
            }
        }
        // text after the blanks, or blanks only: as typed
        assertThat(WorkCsv.cell(" Lawson -1")).isEqualTo("\" Lawson -1\"");
        assertThat(WorkCsv.cell(" Phở")).isEqualTo("\" Phở\"");
        assertThat(WorkCsv.cell("  ")).isEqualTo("\"  \"");
        assertThat(WorkCsv.cell("a\t=1")).isEqualTo("\"a\t=1\"");

        byte[] file = WorkCsv.build(FROM, TO, NOW, List.of(row(" =HYPERLINK(\"x\")", "2026-12-15T18:00",
                "2026-12-15T22:00", 0, WorkCsv.DONE, false, " @cmd")), true);
        String text = text(file);
        assertThat(text).contains("\"' =HYPERLINK(\"\"x\"\")\"");
        assertThat(text).contains("\"' @cmd\"");
    }

    @Test
    void aShiftAcrossMidnightEndsWithPlusOneAndTheNoteColumnIsOptional() {
        List<WorkCsv.Row> rows = List.of(
                row("Lawson", "2026-12-19T22:00", "2026-12-20T05:00", 30, WorkCsv.SCHEDULED, true, "Ca đêm"),
                row("FamilyMart", "2026-12-20T18:00", "2026-12-21T00:00", 0, WorkCsv.PENDING, true, null));
        String[] without = text(WorkCsv.build(FROM, TO, NOW, rows, false)).split("\r\n");
        assertThat(without[4]).startsWith("\"2026-12-19\",\"T7\",\"Lawson\",\"22:00\",\"05:00 (+1)\",\"30\",");
        assertThat(without[4]).endsWith("\"390\",\"Đã lên lịch\",\"Có\"");
        assertThat(without[4]).doesNotContain("Ca đêm");
        assertThat(without[3]).doesNotContain("Ghi chú");
        assertThat(without[5]).startsWith("\"2026-12-20\",\"CN\",\"FamilyMart\",\"18:00\",\"00:00 (+1)\"");
        assertThat(without[5]).contains("\"Chờ xác nhận\"");
        assertThat(without[6]).contains("\"750\"");

        String[] with = text(WorkCsv.build(FROM, TO, NOW, rows, true)).split("\r\n");
        assertThat(with[3]).endsWith(",\"Ghi chú (備考)\"");
        assertThat(with[4]).endsWith("\"Có\",\"Ca đêm\"");
        assertThat(with[5]).endsWith("\"Có\",\"\"");
        assertThat(with[6].split(",", -1)).hasSize(11);
    }

    @Test
    void anEmptyRangeStillHasItsHeaderAndTotal() {
        String[] lines = text(WorkCsv.build(FROM, TO, NOW, List.of(), false)).split("\r\n");
        assertThat(lines).hasSize(5);
        assertThat(lines[4]).startsWith("\"Tổng\"").contains("\"0\"");
    }
}
