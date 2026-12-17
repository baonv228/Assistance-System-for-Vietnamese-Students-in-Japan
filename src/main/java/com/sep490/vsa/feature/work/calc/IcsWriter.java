package com.sep490.vsa.feature.work.calc;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * Writes an iCalendar (RFC 5545) file of shifts (Phase 3, "Lịch cá nhân", D-25). Spring-free, no library.
 * <p>
 * CONTRACT (core agent implements and unit tests; signature fixed):
 * <ul>
 *   <li>Lines end with CRLF; content lines longer than 75 octets (UTF-8) are folded (CRLF + one space), never inside a
 *       UTF-8 character.</li>
 *   <li>BEGIN:VCALENDAR, VERSION:2.0, PRODID:-//Senpai oi//So lam them//VI, CALSCALE:GREGORIAN, METHOD:PUBLISH,
 *       X-WR-CALNAME:{calendarName}, X-WR-TIMEZONE:Asia/Tokyo, REFRESH-INTERVAL;VALUE=DURATION:PT6H,
 *       X-PUBLISHED-TTL:PT6H, then one VEVENT per event in the given order, END:VCALENDAR.</li>
 *   <li>VEVENT: UID, DTSTAMP ({@code stamp}), DTSTART, DTEND (UTC, "yyyyMMdd'T'HHmmss'Z'"), SUMMARY, DESCRIPTION (only
 *       when not null), STATUS:CONFIRMED|CANCELLED, SEQUENCE, TRANSP:OPAQUE.</li>
 *   <li>TEXT values escaped: backslash → \\, ";" → \;, "," → \,, line break (CRLF, CR or LF) → \n; other control
 *       characters dropped.</li>
 * </ul>
 * Implementation notes (core agent): X-WR-CALNAME, UID, SUMMARY and DESCRIPTION are escaped as TEXT; a null SUMMARY is
 * written empty. A folded line holds at most 75 octets including the leading space of a continuation line, and a cut
 * never falls inside a character (a supplementary character, 4 octets, stays whole).
 */
public final class IcsWriter {

    /** Longest content line, in octets, before it is folded (RFC 5545 §3.1). */
    static final int MAX_OCTETS = 75;

    private static final String CRLF = "\r\n";
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    private IcsWriter() {
    }

    /** The whole calendar file, every line ending with CRLF. */
    public static String write(String calendarName, List<IcsEvent> events, Instant stamp) {
        Objects.requireNonNull(calendarName, "calendarName");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(stamp, "stamp");
        StringBuilder out = new StringBuilder(512 + events.size() * 320);
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//Senpai oi//So lam them//VI");
        line(out, "CALSCALE:GREGORIAN");
        line(out, "METHOD:PUBLISH");
        line(out, "X-WR-CALNAME:" + escape(calendarName));
        line(out, "X-WR-TIMEZONE:Asia/Tokyo");
        line(out, "REFRESH-INTERVAL;VALUE=DURATION:PT6H");
        line(out, "X-PUBLISHED-TTL:PT6H");
        String dtstamp = utc(stamp);
        for (IcsEvent event : events) {
            Objects.requireNonNull(event, "event");
            line(out, "BEGIN:VEVENT");
            line(out, "UID:" + escape(Objects.requireNonNull(event.uid(), "uid")));
            line(out, "DTSTAMP:" + dtstamp);
            line(out, "DTSTART:" + utc(Objects.requireNonNull(event.start(), "start")));
            line(out, "DTEND:" + utc(Objects.requireNonNull(event.end(), "end")));
            line(out, "SUMMARY:" + escape(event.summary() == null ? "" : event.summary()));
            if (event.description() != null) {
                line(out, "DESCRIPTION:" + escape(event.description()));
            }
            line(out, "STATUS:" + (event.cancelled() ? "CANCELLED" : "CONFIRMED"));
            line(out, "SEQUENCE:" + event.sequence());
            line(out, "TRANSP:OPAQUE");
            line(out, "END:VEVENT");
        }
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    /** "yyyyMMdd'T'HHmmss'Z'" of the instant in UTC. */
    static String utc(Instant instant) {
        return UTC.format(instant);
    }

    /**
     * A TEXT value (RFC 5545 §3.3.11): backslash, semicolon and comma escaped, every line break (CRLF, CR, LF) as
     * "\n", other control characters dropped.
     */
    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case ';' -> out.append("\\;");
                case ',' -> out.append("\\,");
                case '\r' -> {
                    out.append("\\n");
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                }
                case '\n' -> out.append("\\n");
                default -> {
                    if (!Character.isISOControl(c)) {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    /** Appends one content line, folded at {@link #MAX_OCTETS} octets of UTF-8, then CRLF. */
    static void line(StringBuilder out, String content) {
        int octets = 0;
        for (int i = 0; i < content.length(); ) {
            int codePoint = content.codePointAt(i);
            int size = utf8Length(codePoint);
            if (octets + size > MAX_OCTETS) {
                out.append(CRLF).append(' ');
                octets = 1;
            }
            out.appendCodePoint(codePoint);
            octets += size;
            i += Character.charCount(codePoint);
        }
        out.append(CRLF);
    }

    /**
     * Octets of the code point in UTF-8. An unpaired surrogate (which Java's encoder writes as one "?") counts as 3, so
     * the line is only ever folded earlier than needed.
     */
    private static int utf8Length(int codePoint) {
        if (codePoint < 0x80) {
            return 1;
        }
        if (codePoint < 0x800) {
            return 2;
        }
        if (codePoint < 0x10000) {
            return 3;
        }
        return 4;
    }
}
