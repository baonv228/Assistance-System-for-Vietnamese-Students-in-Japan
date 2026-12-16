/**
 * Times of day written "HH:mm" in 24 hours, for <time-field> (components/time-field.js). No DOM here, so Node tests
 * import it (src/test/js/time-field.test.mjs).
 */

export const pad2 = (n) => String(n).padStart(2, "0");

/** "00" … "23": the hours of the panel. */
export const HOURS = Object.freeze(Array.from({ length: 24 }, (_, i) => pad2(i)));

/** "00", "05" … "55": the minutes of the panel (any other minute is typed in the box). */
export const MINUTE_STEPS = Object.freeze(Array.from({ length: 12 }, (_, i) => pad2(i * 5)));

/** Hour and minute as numbers → "HH:mm", or "" when they are not a time of day. */
function timeOf(hour, minute) {
    const h = Number(hour);
    const m = Number(minute);
    if (!Number.isInteger(h) || !Number.isInteger(m) || h < 0 || h > 23 || m < 0 || m > 59) return "";
    return `${pad2(h)}:${pad2(m)}`;
}

/** "18:06", "8:5", "18:06:00" (what an API or an old input may give) → {hour: "18", minute: "06"}; anything else → null. */
export function parseTime24(value) {
    const match = /^\s*(\d{1,2}):(\d{1,2})(?::\d{1,2}(?:\.\d+)?)?\s*$/.exec(String(value ?? ""));
    if (!match) return null;
    const time = timeOf(match[1], match[2]);
    return time ? { hour: time.slice(0, 2), minute: time.slice(3) } : null;
}

/** "HH:mm" or "" for any value that is not a time of day. */
export function normalizeTime24(value) {
    const time = parseTime24(value);
    return time ? `${time.hour}:${time.minute}` : "";
}

/**
 * The value of the box while it is typed: "HH:mm" once the minutes have two digits ("7:30" and "07:30" count),
 * "" before ("22:3", "22:") and for anything that is not a time of day.
 */
export function readTimeTyped(text) {
    const match = /^\s*(\d{1,2}):(\d{2})\s*$/.exec(String(text ?? ""));
    return match ? timeOf(match[1], match[2]) : "";
}

/**
 * What the box holds once it is left, read loosely: "7" / "7h" / "7 giờ" → "07:00", "730" / "0730" → "07:30",
 * "2230", "22h30", "22g30", "22.30", "22 30", "22:3" (→ "22:03"), "22:30:00" → "HH:mm"; "" when it is no time of day
 * ("24:00", "12:60", "6:30 PM").
 */
export function readTimeLoose(text) {
    const s = String(text ?? "").trim().toLowerCase();
    if (!s) return "";
    const exact = normalizeTime24(s);
    if (exact) return exact;
    const parts = /^(\d{1,2})(?:\s*(?::|h|g|giờ|\.)\s*|\s+)(\d{1,2})?\s*(?:p|ph|phút)?$/u.exec(s);
    if (parts) return timeOf(parts[1], parts[2] ?? 0);
    const digits = /^\d{1,4}$/.exec(s)?.[0];
    if (!digits) return "";
    return digits.length <= 2 ? timeOf(digits, 0) : timeOf(digits.slice(0, -2), digits.slice(-2));
}

/**
 * The box while digits are typed at its end: "2230" → "22:30", the ":" added once the hour is whole ("22" → "22:",
 * "7" → "07:" since no hour starts with 3–9), a minute starting with 6–9 padded ("07:7" → "07:07"), ":", ".", "h",
 * "g" or a space after the hour close it ("7h" → "07:"); at most "HH:mm". An hour past 23 is kept as typed ("2400"
 * → "24:00", never read as 02:40), so the value stays empty and the form asks for the time again.
 */
export function maskTimeTyping(text) {
    let hour = "";
    let minute = "";
    let inMinute = false;
    for (const ch of String(text ?? "")) {
        if (ch >= "0" && ch <= "9") {
            if (!inMinute) {
                if (!hour && ch > "2") {
                    hour = `0${ch}`;
                    inMinute = true;
                } else {
                    hour += ch;
                    inMinute = hour.length === 2;
                }
            } else if (minute.length < 2) {
                minute = !minute && ch > "5" ? `0${ch}` : minute + ch;
            }
        } else if (!inMinute && hour && /[:.hg\s]/i.test(ch)) {
            hour = hour.padStart(2, "0");
            inMinute = true;
        }
    }
    return inMinute ? `${hour}:${minute}` : hour;
}

/** A minute "mm" → the minute of the panel at or just before it ("07" → "05"), where its tab stop goes. */
export function minuteStepOf(minute) {
    const m = Number(minute);
    return Number.isInteger(m) && m >= 0 && m <= 59 ? pad2(Math.floor(m / 5) * 5) : "00";
}
