package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.WorkWarnings;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * The CSV of "Xuất CSV" (FR-12, contract §7): UTF-8 with a BOM (Excel opens it in the right encoding), CRLF line ends,
 * every cell in double quotes with quotes doubled, and a cell that a spreadsheet would read as a formula (first
 * character TAB or CR, or {@code = + - @} after any leading blanks) starts with {@code '}. Never holds the member's
 * name or email.
 */
final class WorkCsv {

    static final String CRLF = "\r\n";
    static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    static final List<String> HEADER = List.of("Ngày (日付)", "Thứ (曜日)", "Nơi làm (勤務先)", "Giờ vào (開始)",
            "Giờ ra (終了)", "Nghỉ (phút) (休憩)", "Giờ làm (勤務時間)", "Phút làm (分)", "Trạng thái (状態)",
            "Kỳ nghỉ dài (長期休業)");
    static final String NOTE_HEADER = "Ghi chú (備考)";
    static final String TOTAL = "Tổng";
    static final String VACATION_YES = "Có";

    static final String DONE = "Đã làm";
    static final String SCHEDULED = "Đã lên lịch";
    static final String PENDING = "Chờ xác nhận";

    /** One shift of the file; times Japan local. */
    record Row(LocalDateTime start, LocalDateTime end, String placeName, int breakMinutes, int minutes,
               String statusLabel, boolean vacation, String note) {
    }

    private WorkCsv() {
    }

    /** The whole file, BOM included. */
    static byte[] build(LocalDate from, LocalDate to, Instant exportedAt, List<Row> rows, boolean withNote) {
        StringBuilder out = new StringBuilder();
        line(out, List.of(WorkWarnings.DISCLAIMER));
        line(out, List.of("Khoảng: " + WorkTime.format(from) + " – " + WorkTime.format(to) + " · Xuất lúc: "
                + WorkTime.stamp(exportedAt) + " (giờ Nhật)"));
        out.append(CRLF);
        List<String> header = new ArrayList<>(HEADER);
        if (withNote) {
            header.add(NOTE_HEADER);
        }
        line(out, header);
        int total = 0;
        for (Row row : rows) {
            List<String> cells = new ArrayList<>();
            LocalDate day = row.start().toLocalDate();
            cells.add(WorkTime.format(day));
            cells.add(WorkTime.weekday(day));
            cells.add(row.placeName());
            cells.add(WorkTime.clock(row.start()));
            String end = WorkTime.clock(row.end());
            if (row.end().toLocalDate().isAfter(day)) {
                end += " (+1)";
            }
            cells.add(end);
            cells.add(String.valueOf(row.breakMinutes()));
            cells.add(WorkFormat.clock(row.minutes()));
            cells.add(String.valueOf(row.minutes()));
            cells.add(row.statusLabel());
            cells.add(row.vacation() ? VACATION_YES : "");
            if (withNote) {
                cells.add(row.note() == null ? "" : row.note());
            }
            line(out, cells);
            total += row.minutes();
        }
        List<String> last = new ArrayList<>(List.of(TOTAL, "", "", "", "", "", WorkFormat.clock(total),
                String.valueOf(total), "", ""));
        if (withNote) {
            last.add("");
        }
        line(out, last);
        byte[] text = out.toString().getBytes(StandardCharsets.UTF_8);
        byte[] file = new byte[BOM.length + text.length];
        System.arraycopy(BOM, 0, file, 0, BOM.length);
        System.arraycopy(text, 0, file, BOM.length, text.length);
        return file;
    }

    private static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(cell(cells.get(i)));
        }
        out.append(CRLF);
    }

    /** One quoted cell; a leading {@code '} when a spreadsheet would read it as a formula. */
    static String cell(String value) {
        String text = value == null ? "" : value;
        if (readAsFormula(text)) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /**
     * The text starts with TAB or CR, or its first character after blanks is {@code = + - @}: spreadsheets may drop
     * leading spaces (Unicode ones too: no-break space U+00A0, U+2007, U+202F, ideographic space U+3000…) and invisible
     * format characters (zero-width space, BOM, direction marks) before reading a formula.
     */
    static boolean readAsFormula(String text) {
        if (text.isEmpty()) {
            return false;
        }
        char first = text.charAt(0);
        if (first == '\t' || first == '\r') {
            return true;
        }
        int i = 0;
        while (i < text.length()) {
            int c = text.codePointAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && Character.getType(c) != Character.FORMAT) {
                return c == '=' || c == '+' || c == '-' || c == '@';
            }
            i += Character.charCount(c);
        }
        return false;
    }
}
