// Pure parts of <date-field> (components/date-field.js): a day written dd/mm/yyyy whatever the browser's language, and
// the month grid of its calendar (weeks from Monday, as Vietnamese calendars). No DOM, so Node tests it
// (src/test/js/date-field.test.mjs). Days are ISO "yyyy-mm-dd" strings, as the value of <input type="date">.

export const pad2 = (n) => String(n).padStart(2, "0");

/** Column heads of the calendar, Monday first, and their full names (screen readers, `abbr`). */
export const WEEKDAYS = Object.freeze(["T2", "T3", "T4", "T5", "T6", "T7", "CN"]);
export const WEEKDAY_NAMES = Object.freeze(["Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ Nhật"]);

const DAY_MS = 86_400_000;

/** Days in a month (1–12). */
export function daysInMonth(year, month) {
    return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/** "yyyy-mm-dd" for a real calendar day with a four-digit year, else "". */
export function isoDay(year, month, day) {
    if (![year, month, day].every(Number.isInteger)) return "";
    if (year < 1000 || year > 9999 || month < 1 || month > 12 || day < 1 || day > daysInMonth(year, month)) return "";
    return `${year}-${pad2(month)}-${pad2(day)}`;
}

/** {year, month, day} of an ISO day "yyyy-mm-dd" that exists, else null ("2026-02-30" is null). */
export function parseIsoDay(value) {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(value ?? "").trim());
    if (!match) return null;
    const [year, month, day] = match.slice(1).map(Number);
    return isoDay(year, month, day) ? { year, month, day } : null;
}

/** The ISO day as stored ("" when it is not one). */
export function normalizeIsoDay(value) {
    const day = parseIsoDay(value);
    return day ? isoDay(day.year, day.month, day.day) : "";
}

/** "dd/mm/yyyy" of an ISO day, "" when it is not one. */
export function formatDayVi(value) {
    const day = parseIsoDay(value);
    return day ? `${pad2(day.day)}/${pad2(day.month)}/${day.year}` : "";
}

const SEP = String.raw`\s*[/.\-]\s*`;
const DAY_MONTH_YEAR = new RegExp(String.raw`^\s*(\d{1,2})${SEP}(\d{1,2})${SEP}(\d{4})\s*$`);
const SHORT_YEAR = new RegExp(String.raw`^\s*(\d{1,2})${SEP}(\d{1,2})${SEP}(\d{2})\s*$`);

/**
 * The day the field holds while the member types: day / month / four-digit year ("20/12/2026", "2/1/2026",
 * "20-12-2026", "20.12.2026"), as an ISO day; anything else, an unfinished day included, is "".
 */
export function parseDayVi(text) {
    const match = DAY_MONTH_YEAR.exec(String(text ?? ""));
    return match ? isoDay(Number(match[3]), Number(match[2]), Number(match[1])) : "";
}

/**
 * Read once the member leaves the field (or pastes): also eight digits "20122026", a two-digit year (20yy) and an ISO
 * day "2026-12-20"; "" when none fits.
 */
export function readDayLoose(text) {
    const value = String(text ?? "").trim();
    const strict = parseDayVi(value);
    if (strict) return strict;
    let match = /^(\d{2})(\d{2})(\d{4})$/.exec(value);
    if (match) return isoDay(Number(match[3]), Number(match[2]), Number(match[1]));
    match = SHORT_YEAR.exec(value);
    if (match) return isoDay(2000 + Number(match[3]), Number(match[2]), Number(match[1]));
    return normalizeIsoDay(value);
}

/**
 * What typing at the end of the field leaves: ".", "-" and spaces become "/", other characters are dropped, a "/" is
 * added once the day or the month has two digits, a digit typed past a full day or month starts the next part, and
 * the year keeps four digits ("201" → "20/1", "2012" → "20/12/", "2/" → "2/").
 */
export function maskDateTyping(text) {
    const parts = ["", "", ""];
    const size = [2, 2, 4];
    let at = 0;
    for (const char of String(text ?? "").replace(/[.\-\s]/g, "/")) {
        if (char === "/") {
            if (at < 2 && parts[at]) at += 1;
        } else if (char >= "0" && char <= "9") {
            if (parts[at].length === size[at] && at < 2) at += 1;
            if (parts[at].length < size[at]) parts[at] += char;
        }
    }
    let out = parts.slice(0, at + 1).join("/");
    if (at < 2 && parts[at].length === size[at]) out += "/";
    return out;
}

/** Today in the browser's time zone, as an ISO day. */
export function todayIso(now = new Date()) {
    return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())}`;
}

function fromUtc(ms) {
    const at = new Date(ms);
    return `${at.getUTCFullYear()}-${pad2(at.getUTCMonth() + 1)}-${pad2(at.getUTCDate())}`;
}

function utcOf(iso) {
    const day = parseIsoDay(iso);
    return day ? Date.UTC(day.year, day.month - 1, day.day) : NaN;
}

/** The ISO day `days` later (earlier when negative). */
export function addDays(iso, days) {
    const ms = utcOf(iso);
    return Number.isNaN(ms) ? "" : fromUtc(ms + days * DAY_MS);
}

/** The same day `months` later, the 31st kept within a shorter month (31/01 + 1 → 28/02 or 29/02). */
export function addMonths(iso, months) {
    const day = parseIsoDay(iso);
    if (!day) return "";
    const index = day.year * 12 + (day.month - 1) + months;
    const year = Math.floor(index / 12);
    const month = index - year * 12 + 1;
    return isoDay(year, month, Math.min(day.day, daysInMonth(year, month)));
}

/** 0 for Monday … 6 for Sunday. */
export function weekdayIndex(iso) {
    const ms = utcOf(iso);
    return Number.isNaN(ms) ? -1 : (new Date(ms).getUTCDay() + 6) % 7;
}

/** "Chủ Nhật, 20 tháng 12 năm 2026": the name a screen reader gives a day of the calendar. */
export function dayLabel(iso) {
    const day = parseIsoDay(iso);
    if (!day) return "";
    return `${WEEKDAY_NAMES[weekdayIndex(iso)]}, ${day.day} tháng ${day.month} năm ${day.year}`;
}

/** Six weeks from the Monday on or before the 1st: [{iso, day, inMonth}] × 7 per week, so the calendar keeps its height. */
export function monthGrid(year, month) {
    const first = Date.UTC(year, month - 1, 1);
    const start = first - ((new Date(first).getUTCDay() + 6) % 7) * DAY_MS;
    return Array.from({ length: 6 }, (_, week) => Array.from({ length: 7 }, (__, column) => {
        const iso = fromUtc(start + (week * 7 + column) * DAY_MS);
        const day = parseIsoDay(iso);
        return { iso, day: day.day, inMonth: day.month === month && day.year === year };
    }));
}

/** Whether an ISO day lies within min…max, both included; a bound that is not a day is no bound. */
export function inRange(iso, min, max) {
    if (!parseIsoDay(iso)) return false;
    const low = normalizeIsoDay(min);
    const high = normalizeIsoDay(max);
    return (!low || iso >= low) && (!high || iso <= high);
}

/** The day itself when within min…max, else the nearer bound. */
export function clampDay(iso, min, max) {
    const low = normalizeIsoDay(min);
    const high = normalizeIsoDay(max);
    if (low && iso < low) return low;
    if (high && iso > high) return high;
    return iso;
}

/**
 * Years offered by the calendar's year list: from min (else 10 years before today) to max (else 5 years after
 * today), always holding the year shown.
 */
export function yearRange(min, max, today, shownYear) {
    const thisYear = parseIsoDay(today)?.year ?? new Date().getFullYear();
    let from = parseIsoDay(min)?.year ?? thisYear - 10;
    let to = parseIsoDay(max)?.year ?? thisYear + 5;
    if (to < from) to = from;
    if (Number.isInteger(shownYear)) {
        from = Math.min(from, shownYear);
        to = Math.max(to, shownYear);
    }
    return Array.from({ length: to - from + 1 }, (_, i) => from + i);
}
