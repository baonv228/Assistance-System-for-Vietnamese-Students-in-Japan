package com.sep490.vsa.feature.work.calc;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** iCalendar (RFC 5545) written by hand: CRLF, folding at 75 octets, TEXT escaping, UTC times. */
class IcsWriterTest {

    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
    private static final Instant STAMP = Instant.parse("2026-12-16T03:04:05Z");

    private static Instant tokyo(int y, int m, int d, int h, int min) {
        return LocalDateTime.of(y, m, d, h, min).atZone(TOKYO).toInstant();
    }

    private static IcsEvent event(String uid, String summary, String description, boolean cancelled) {
        return new IcsEvent(uid, tokyo(2026, 12, 15, 18, 0), tokyo(2026, 12, 16, 2, 0), summary, description,
                cancelled, 3);
    }

    /** The physical lines (without their CRLF); fails on a bare CR or LF. */
    private static List<String> physicalLines(String ics) {
        assertThat(ics).endsWith("\r\n");
        String[] parts = ics.split("\r\n", -1);
        List<String> out = new ArrayList<>(Arrays.asList(parts).subList(0, parts.length - 1));
        for (String line : out) {
            assertThat(line).doesNotContain("\r").doesNotContain("\n");
        }
        return out;
    }

    /** The content lines after unfolding (RFC 5545 §3.1). */
    private static List<String> unfolded(String ics) {
        List<String> out = new ArrayList<>();
        for (String line : physicalLines(ics)) {
            if (line.startsWith(" ")) {
                out.set(out.size() - 1, out.get(out.size() - 1) + line.substring(1));
            } else {
                out.add(line);
            }
        }
        return out;
    }

    @Test
    void theWholeFile() {
        String ics = IcsWriter.write("Sổ làm thêm", List.of(event("work-shift-501@senpaioi.com", "Làm thêm · Lawson",
                null, false)), STAMP);
        assertThat(ics).isEqualTo("BEGIN:VCALENDAR\r\n"
                + "VERSION:2.0\r\n"
                + "PRODID:-//Senpai oi//So lam them//VI\r\n"
                + "CALSCALE:GREGORIAN\r\n"
                + "METHOD:PUBLISH\r\n"
                + "X-WR-CALNAME:Sổ làm thêm\r\n"
                + "X-WR-TIMEZONE:Asia/Tokyo\r\n"
                + "REFRESH-INTERVAL;VALUE=DURATION:PT6H\r\n"
                + "X-PUBLISHED-TTL:PT6H\r\n"
                + "BEGIN:VEVENT\r\n"
                + "UID:work-shift-501@senpaioi.com\r\n"
                + "DTSTAMP:20261216T030405Z\r\n"
                + "DTSTART:20261215T090000Z\r\n"
                + "DTEND:20261215T170000Z\r\n"
                + "SUMMARY:Làm thêm · Lawson\r\n"
                + "STATUS:CONFIRMED\r\n"
                + "SEQUENCE:3\r\n"
                + "TRANSP:OPAQUE\r\n"
                + "END:VEVENT\r\n"
                + "END:VCALENDAR\r\n");
    }

    @Test
    void noEventsAndEventsInTheGivenOrder() {
        List<String> empty = unfolded(IcsWriter.write("X", List.of(), STAMP));
        assertThat(empty).hasSize(10).startsWith("BEGIN:VCALENDAR").endsWith("END:VCALENDAR");
        assertThat(empty).noneMatch(l -> l.startsWith("BEGIN:VEVENT"));
        List<String> two = unfolded(IcsWriter.write("X", List.of(event("b", "B", null, false),
                event("a", "A", null, false)), STAMP));
        assertThat(two.stream().filter(l -> l.startsWith("UID:")).toList()).containsExactly("UID:b", "UID:a");
    }

    @Test
    void cancelledEventsAndDescriptions() {
        List<String> lines = unfolded(IcsWriter.write("X", List.of(event("u", "S", "Ghi chú\nDòng 2", true)), STAMP));
        assertThat(lines).contains("STATUS:CANCELLED", "DESCRIPTION:Ghi chú\\nDòng 2");
        assertThat(lines).doesNotContain("STATUS:CONFIRMED");
        List<String> nullSummary = unfolded(IcsWriter.write("X", List.of(event("u", null, null, false)), STAMP));
        assertThat(nullSummary).contains("SUMMARY:").noneMatch(l -> l.startsWith("DESCRIPTION"));
    }

    @Test
    void textIsEscaped() {
        assertThat(IcsWriter.escape("a\\b;c,d")).isEqualTo("a\\\\b\\;c\\,d");
        assertThat(IcsWriter.escape("1\r\n2\r3\n4")).isEqualTo("1\\n2\\n3\\n4");
        assertThat(IcsWriter.escape("\r\n\r\n")).isEqualTo("\\n\\n");
        assertThat(IcsWriter.escape("tab\there\u0000\u0007\u007f!")).isEqualTo("tabhere!");
        assertThat(IcsWriter.escape("Ca: 18:00–22:00 · 居酒屋")).isEqualTo("Ca: 18:00–22:00 · 居酒屋");
        List<String> lines = unfolded(IcsWriter.write("Lịch, của tôi; \\", List.of(event("id;1,2",
                "Làm thêm, ca tối; quán", "a,b;c\\d\r\ne", false)), STAMP));
        assertThat(lines).contains("X-WR-CALNAME:Lịch\\, của tôi\\; \\\\", "UID:id\\;1\\,2",
                "SUMMARY:Làm thêm\\, ca tối\\; quán", "DESCRIPTION:a\\,b\\;c\\\\d\\ne");
    }

    @Test
    void timesAreUtc() {
        assertThat(IcsWriter.utc(tokyo(2027, 1, 1, 6, 0))).isEqualTo("20261231T210000Z");
        assertThat(IcsWriter.utc(Instant.parse("2026-03-08T00:00:59Z"))).isEqualTo("20260308T000059Z");
        IcsEvent night = new IcsEvent("n", tokyo(2026, 12, 31, 22, 0), tokyo(2027, 1, 1, 6, 0), "Đêm giao thừa", null,
                false, 0);
        List<String> lines = unfolded(IcsWriter.write("X", List.of(night), STAMP));
        assertThat(lines).contains("DTSTART:20261231T130000Z", "DTEND:20261231T210000Z", "SEQUENCE:0");
    }

    @Test
    void longLinesAreFoldedAt75OctetsNeverInsideACharacter() {
        String vietnamese = "Ca làm thêm ở cửa hàng tiện lợi gần nhà ga Ueno, nhớ mang đồng phục và thẻ nhân viên. "
                .repeat(4);
        String japanese = "居酒屋の夜勤シフト、上野駅前店。制服と名札を忘れずに。".repeat(5);
        String emoji = "😀🍜🏮".repeat(20) + "x";
        String ascii = "A".repeat(74) + "BCD";
        for (String text : List.of(vietnamese, japanese, emoji, ascii, vietnamese + japanese + emoji)) {
            String ics = IcsWriter.write(text, List.of(event("u", text, text + "\n" + text, false)), STAMP);
            List<String> physical = physicalLines(ics);
            boolean folded = false;
            for (String line : physical) {
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                assertThat(bytes.length).as(line).isLessThanOrEqualTo(75);
                // a cut inside a character would leave an unpaired surrogate or replacement on decoding
                assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(line);
                for (int i = 0; i < line.length(); i++) {
                    char c = line.charAt(i);
                    if (Character.isHighSurrogate(c)) {
                        assertThat(i + 1).as(line).isLessThan(line.length());
                        assertThat(Character.isLowSurrogate(line.charAt(i + 1))).isTrue();
                    }
                }
                folded |= line.startsWith(" ");
            }
            assertThat(folded).isTrue();
            List<String> lines = unfolded(ics);
            assertThat(lines).contains("SUMMARY:" + IcsWriter.escape(text),
                    "DESCRIPTION:" + IcsWriter.escape(text + "\n" + text), "X-WR-CALNAME:" + IcsWriter.escape(text));
        }
    }

    @Test
    void foldingIsTight() {
        // exactly 75 octets stays on one line; 76 folds after 75
        StringBuilder out = new StringBuilder();
        IcsWriter.line(out, "X".repeat(75));
        assertThat(out.toString()).isEqualTo("X".repeat(75) + "\r\n");
        out.setLength(0);
        IcsWriter.line(out, "X".repeat(76));
        assertThat(out.toString()).isEqualTo("X".repeat(75) + "\r\n X\r\n");
        // a continuation line holds the space + 74 octets
        out.setLength(0);
        IcsWriter.line(out, "X".repeat(75 + 74 + 1));
        assertThat(out.toString()).isEqualTo("X".repeat(75) + "\r\n " + "X".repeat(74) + "\r\n X\r\n");
        // 74 ASCII + a 3-octet character: the character moves to the next line whole
        out.setLength(0);
        IcsWriter.line(out, "X".repeat(74) + "ệ");
        assertThat(out.toString()).isEqualTo("X".repeat(74) + "\r\n ệ\r\n");
        // 72 + a 3-octet character fits exactly
        out.setLength(0);
        IcsWriter.line(out, "X".repeat(72) + "ệ");
        assertThat(out.toString()).isEqualTo("X".repeat(72) + "ệ\r\n");
        // a 4-octet character after 72 octets moves whole
        out.setLength(0);
        IcsWriter.line(out, "X".repeat(72) + "😀");
        assertThat(out.toString()).isEqualTo("X".repeat(72) + "\r\n 😀\r\n");
        out.setLength(0);
        IcsWriter.line(out, "");
        assertThat(out.toString()).isEqualTo("\r\n");
    }
}
