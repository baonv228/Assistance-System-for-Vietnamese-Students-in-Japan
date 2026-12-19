// "Sổ làm thêm" (/work): the parts of the page that need no DOM, tested by Node (src/test/js/work-view.test.mjs).
// Durations and dates are worded exactly as the server's WorkFormat (feature/work/calc), so the page's own lines read
// like the server's warnings: "28 giờ", "7 giờ 15 phút", "45 phút", "7:15", "05/12", "15–21/12", "28/11–04/12",
// "29/12/2026–04/01/2027" (en dash). Every date is a Japan date ("yyyy-MM-dd") and every time a Japan local time
// ("yyyy-MM-ddTHH:mm"), as the API sends them; nothing here reads the computer's time zone.
// Wording rule (BR-W15): the page only says how recorded or planned figures stand against a limit, never that the
// member is within the law; work-view.test.mjs scans this file, work.js and work.html for the forbidden phrases.

const DASH = "–";
const pad = (n) => String(n).padStart(2, "0");

// ---------------------------------------------------------------- durations and dates (= WorkFormat)

/** 0 → "0 phút", 45 → "45 phút", 1680 → "28 giờ", 435 → "7 giờ 15 phút"; a negative value gets a leading "-". */
export function formatMinutes(minutes) {
    const value = Math.trunc(Number(minutes) || 0);
    if (value < 0) return `-${formatMinutes(-value)}`;
    const hours = Math.floor(value / 60);
    const rest = value % 60;
    if (hours === 0) return `${rest} phút`;
    return rest === 0 ? `${hours} giờ` : `${hours} giờ ${rest} phút`;
}

/** 435 → "7:15", 1680 → "28:00" (h:mm, hours never wrapped). */
export function formatClock(minutes) {
    const value = Math.trunc(Number(minutes) || 0);
    if (value < 0) return `-${formatClock(-value)}`;
    return `${Math.floor(value / 60)}:${pad(value % 60)}`;
}

/** Parses "yyyy-MM-dd" into numbers; null when it is not a real date. */
export function parseIsoDate(iso) {
    const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(iso ?? ""));
    if (!m) return null;
    const y = Number(m[1]);
    const mo = Number(m[2]);
    const d = Number(m[3]);
    const check = new Date(Date.UTC(y, mo - 1, d));
    if (check.getUTCFullYear() !== y || check.getUTCMonth() !== mo - 1 || check.getUTCDate() !== d) return null;
    return { y, m: mo, d };
}

/** "2026-12-05" → "05/12". */
export function formatDate(iso) {
    const p = parseIsoDate(iso);
    return p ? `${pad(p.d)}/${pad(p.m)}` : "";
}

/** "2026-12-05" → "05/12/2026". */
export function formatFullDate(iso) {
    const p = parseIsoDate(iso);
    return p ? `${pad(p.d)}/${pad(p.m)}/${p.y}` : "";
}

/** "15–21/12"; across months "28/11–04/12"; across years "29/12/2026–04/01/2027"; one date "15/12". */
export function formatRange(from, to) {
    const a = parseIsoDate(from);
    const b = parseIsoDate(to);
    if (!a || !b) return a ? formatDate(from) : b ? formatDate(to) : "";
    if (from === to) return formatDate(from);
    if (a.y !== b.y) return `${formatFullDate(from)}${DASH}${formatFullDate(to)}`;
    if (a.m !== b.m) return `${formatDate(from)}${DASH}${formatDate(to)}`;
    return `${pad(a.d)}${DASH}${pad(b.d)}/${pad(b.m)}`;
}

const WEEKDAYS_SHORT = ["T2", "T3", "T4", "T5", "T6", "T7", "CN"];
const WEEKDAYS_LONG = ["Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ nhật"];

/** 0 = Monday … 6 = Sunday; -1 for a bad date. */
export function weekdayIndex(iso) {
    const p = parseIsoDate(iso);
    if (!p) return -1;
    return (new Date(Date.UTC(p.y, p.m - 1, p.d)).getUTCDay() + 6) % 7;
}

/** "T2" … "CN" (as the CSV). */
export const weekdayShort = (iso) => WEEKDAYS_SHORT[weekdayIndex(iso)] ?? "";
/** "Thứ Hai" … "Chủ nhật". */
export const weekdayLong = (iso) => WEEKDAYS_LONG[weekdayIndex(iso)] ?? "";

const toIso = (date) => `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())}`;

/** "2026-12-31" + 1 → "2027-01-01". */
export function addDays(iso, days) {
    const p = parseIsoDate(iso);
    if (!p) return "";
    return toIso(new Date(Date.UTC(p.y, p.m - 1, p.d + days)));
}

/** Whole months, the day kept within the month: "2026-05-31" − 3 → "2026-02-28". */
export function addMonths(iso, months) {
    const p = parseIsoDate(iso);
    if (!p) return "";
    const first = new Date(Date.UTC(p.y, p.m - 1 + months, 1));
    const last = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate();
    return toIso(new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth(), Math.min(p.d, last))));
}

/** First and last date of the month of the date. */
export function monthBounds(iso) {
    const p = parseIsoDate(iso);
    if (!p) return { from: "", to: "" };
    return {
        from: toIso(new Date(Date.UTC(p.y, p.m - 1, 1))),
        to: toIso(new Date(Date.UTC(p.y, p.m, 0)))
    };
}

/** Days from `from` to `to` (to − from); NaN when either is not a date. */
export function daysBetween(from, to) {
    const a = parseIsoDate(from);
    const b = parseIsoDate(to);
    if (!a || !b) return NaN;
    return Math.round((Date.UTC(b.y, b.m - 1, b.d) - Date.UTC(a.y, a.m - 1, a.d)) / 86400000);
}

/** The Monday of the date's week. */
export const mondayOf = (iso) => addDays(iso, -Math.max(0, weekdayIndex(iso)));

/** Japan local time now, "yyyy-MM-ddTHH:mm" (Japan has no daylight saving: UTC + 9 h). */
export function japanNow(ms = Date.now()) {
    return new Date(ms + 9 * 3600 * 1000).toISOString().slice(0, 16);
}

/** Japan date now, "yyyy-MM-dd". */
export const japanToday = (ms = Date.now()) => japanNow(ms).slice(0, 10);

/**
 * "dd/MM/yyyy" of a time stamp of the API: an instant with its zone ("…Z", "+07:00") read in Japan time, a local
 * "yyyy-MM-ddTHH:mm…" or a date by its own date; "" when it does not read.
 */
export function stampDate(value) {
    const text = String(value ?? "");
    if (/(Z|[+-]\d{2}:?\d{2})$/i.test(text) && text.includes("T")) {
        const ms = Date.parse(text);
        return Number.isFinite(ms) ? formatFullDate(japanToday(ms)) : "";
    }
    return parseIsoDate(text.slice(0, 10)) ? formatFullDate(text.slice(0, 10)) : "";
}

const TIME = /^([01]\d|2[0-3]):([0-5]\d)$/;
const timeMinutes = (hhmm) => {
    const m = TIME.exec(String(hhmm ?? ""));
    return m ? Number(m[1]) * 60 + Number(m[2]) : NaN;
};

// ---------------------------------------------------------------- shift form

/**
 * True when the end time is not after the start time: the shift ends the next day (the form says "+1 ngày"). Equal
 * times mean a 24-hour shift. False while either time is missing.
 */
export function endsNextDay(startTime, endTime) {
    const s = timeMinutes(startTime);
    const e = timeMinutes(endTime);
    return Number.isFinite(s) && Number.isFinite(e) && e <= s;
}

/** Length of the shift in minutes from its two times (next day when needed); NaN while a time is missing. */
export function spanMinutes(startTime, endTime) {
    const s = timeMinutes(startTime);
    const e = timeMinutes(endTime);
    if (!Number.isFinite(s) || !Number.isFinite(e)) return NaN;
    return e > s ? e - s : e + 1440 - s;
}

/** The break box as whole minutes; NaN when it is not a whole number ≥ 0 (empty = 0). */
export function parseBreak(value) {
    const text = String(value ?? "").trim();
    if (text === "") return 0;
    if (!/^\d{1,4}$/.test(text)) return NaN;
    return Number(text);
}

/**
 * The API body of a shift from the form: { placeId, date, startTime, endTime, breakMinutes, note } →
 * { workPlaceId, start, end, breakMinutes, note }. The end falls on the next date when its time is not after the start
 * time. The note is trimmed (empty → null). A missing date or time gives null start/end, which the server refuses with
 * its own field message.
 */
export function shiftPayload(values) {
    const date = parseIsoDate(values.date) ? values.date : null;
    const okStart = Number.isFinite(timeMinutes(values.startTime));
    const okEnd = Number.isFinite(timeMinutes(values.endTime));
    const start = date && okStart ? `${date}T${values.startTime}` : null;
    const endDate = date && endsNextDay(values.startTime, values.endTime) ? addDays(date, 1) : date;
    const end = date && okStart && okEnd ? `${endDate}T${values.endTime}` : null;
    const breakMinutes = parseBreak(values.breakMinutes);
    const note = String(values.note ?? "").trim();
    const placeId = Number(values.placeId);
    return {
        workPlaceId: Number.isInteger(placeId) && placeId > 0 ? placeId : null,
        start,
        end,
        breakMinutes: Number.isFinite(breakMinutes) ? breakMinutes : null,
        note: note || null
    };
}

/** An optional minutes box (the night break): "" → null ("chưa rõ"), "30" → 30, anything else → NaN. */
export function parseOptionalMinutes(value) {
    const text = String(value ?? "").trim();
    if (text === "") return null;
    return /^\d{1,4}$/.test(text) ? Number(text) : NaN;
}

/**
 * The night break the member declared for the counted side of a shift (actual once confirmed, else planned), null when
 * not declared; a server without the two fields gives its `nightBreakMinutes`.
 */
export function nightBreakOf(shift) {
    const own = shift?.status === "COMPLETED" ? shift?.actualNightBreakMinutes : shift?.plannedNightBreakMinutes;
    if (own !== undefined) return own ?? null;
    return shift?.nightBreakMinutes ?? null;
}

/** The form's values of a shift from the API (counted values: actual once confirmed, else planned). */
export function formFromShift(shift) {
    return {
        placeId: shift.workPlaceId,
        date: String(shift.start ?? "").slice(0, 10),
        startTime: String(shift.start ?? "").slice(11, 16),
        endTime: String(shift.end ?? "").slice(11, 16),
        breakMinutes: shift.breakMinutes ?? 0,
        note: shift.note ?? ""
    };
}

/** True once the shift's end ("yyyy-MM-ddTHH:mm", Japan time) is not after now: the form asks "Ca này đã làm xong?". */
export const isPastEnd = (end, now = japanNow()) => Boolean(end) && end <= now;

/** "18:00–22:00"; `nextDay` when the end is on a later date ("22:00–06:00" + "+1 ngày"). */
export function shiftTime(shift) {
    const start = String(shift.start ?? "");
    const end = String(shift.end ?? "");
    return {
        text: `${start.slice(11, 16)}${DASH}${end.slice(11, 16)}`,
        nextDay: end.slice(0, 10) > start.slice(0, 10)
    };
}

// ---------------------------------------------------------------- labels

/** Level of a warning or window: text, icon and colour tone (never the colour alone, BR-W15 wording). */
const LEVELS = {
    NORMAL: { label: "Chưa đến mức nhắc", icon: "check_circle", tone: "ok", rank: 0 },
    INFO: { label: "Lưu ý", icon: "info", tone: "info", rank: 1 },
    WARNING: { label: "Sắp đạt giới hạn", icon: "warning", tone: "warn", rank: 2 },
    LIMIT_REACHED: { label: "Đạt đúng giới hạn", icon: "error", tone: "reach", rank: 3 },
    LIMIT_EXCEEDED: { label: "Vượt giới hạn", icon: "report", tone: "crit", rank: 4 }
};
const PROHIBITED_LEVEL = { label: "Loại hình bị cấm", icon: "block", tone: "crit", rank: 4 };

/** { label, icon, tone, rank } of a severity; the PROHIBITED_WORKPLACE warning has its own label. */
export function levelOf(severity, code) {
    if (code === "PROHIBITED_WORKPLACE") return PROHIBITED_LEVEL;
    return LEVELS[severity] ?? LEVELS.NORMAL;
}

export const severityRank = (severity) => (LEVELS[severity] ?? LEVELS.NORMAL).rank;

/** Labels of a shift's state (the server's `state`). */
export const STATE_LABELS = {
    PLANNED: "Đã lên lịch",
    PENDING_CONFIRMATION: "Chờ xác nhận",
    COMPLETED: "Đã làm",
    CANCELLED: "Đã hủy"
};
export const stateLabel = (state) => STATE_LABELS[state] ?? "";

/** Short Vietnamese name of each rule (the "Cách Senpai ơi tính" list). */
const RULE_TITLES = {
    TERM_WEEK: "Kỳ học: tối đa 28 giờ trong 7 ngày liên tiếp",
    VACATION_DAY: "Kỳ nghỉ dài: tối đa 8 giờ mỗi ngày",
    MIXED_WINDOW: "7 ngày có cả ngày học và ngày nghỉ dài",
    LABOR_DAY: "Luật Lao động: giờ chuẩn 8 giờ mỗi ngày (lời nhắc)",
    LABOR_BREAK: "Luật Lao động: giờ nghỉ giữa ca (lời nhắc)",
    PROHIBITED_WORKPLACE: "Loại hình du học sinh không được làm thêm",
    // rules of the income estimate (Phase 2, V33)
    LABOR_WEEK: "Luật Lao động: giờ chuẩn 40 giờ mỗi tuần",
    NIGHT_PREMIUM: "Phụ cấp làm đêm (22:00–5:00)",
    OVERTIME_PREMIUM: "Phụ cấp làm thêm giờ",
    COMMUTE_NONTAX: "Tiền đi lại khi so với mốc thu nhập"
};
export const ruleTitle = (code) => RULE_TITLES[code] ?? code ?? "";

export const UNVERIFIED_LABEL = "Chưa có quy định chính thức";

/** Name of the category group that may be a venue where students may not work at all (BR-W14). */
export const PROHIBITED_GROUP = "Có thể là cơ sở bị cấm";

/** The categories of GET /places split for the select: { normal, prohibited }, each in the server's order. */
export function categoryGroups(categories = []) {
    return {
        normal: categories.filter((c) => !c.prohibited),
        prohibited: categories.filter((c) => c.prohibited)
    };
}

/** Colour class of a place: wk-c0 … wk-c7 (anything else → wk-c0). */
export function placeColor(index) {
    const n = Number(index);
    return `wk-c${Number.isInteger(n) && n >= 0 && n <= 7 ? n : 0}`;
}

/** An http(s) address to link to, else null (a source link never runs script). */
export function safeUrl(url) {
    const text = String(url ?? "").trim();
    return /^https?:\/\/[^\s"'<>]+$/i.test(text) ? text : null;
}

/** "https://www.moj.go.jp/isa/…" → "moj.go.jp" (shown next to "Nguồn"). */
export function sourceHost(url) {
    const safe = safeUrl(url);
    if (!safe) return "";
    try {
        return new URL(safe).hostname.replace(/^www\./, "");
    } catch {
        return "";
    }
}

/** Shown when the server sends none (same text as WorkWarnings.DISCLAIMER). */
export const DISCLAIMER = "Số liệu do bạn tự nhập, để bạn tự theo dõi; không phải xác nhận của Cục Quản lý Xuất nhập"
    + " cảnh (出入国在留管理庁), nhà trường hay cơ quan thuế.";

// ---------------------------------------------------------------- status card

/**
 * Where a window of the rule engine is: "7 ngày 12–18/12" for a TERM_WEEK window, "Ngày 18/12 (kỳ nghỉ dài)" for a
 * VACATION_DAY date; "" without dates.
 */
export function windowWhere(summary) {
    if (!summary?.from || !summary?.to) return "";
    return summary.rule === "VACATION_DAY" ? `Ngày ${formatDate(summary.to)} (kỳ nghỉ dài)`
        : `7 ngày ${formatRange(summary.from, summary.to)}`;
}

/**
 * A window or date reaching into this week that is worse than the week's own total (overview / summary
 * `thisWeekWorst`), shown when it is at least WARNING and worse than `level`:
 * → { level, where ("7 ngày 18–24/12 (vắt qua hai tuần)"), sentence, from, to, rule } | null.
 */
export function crossWeekModel(worst, week, level) {
    if (!worst || !week) return null;
    const worstLevel = levelOf(worst.severity);
    if (worstLevel.rank < LEVELS.WARNING.rank || (level && worstLevel.rank <= level.rank)) return null;
    const across = worst.rule !== "VACATION_DAY" && (worst.from < week.from || worst.to > week.to);
    return {
        level: worstLevel,
        where: `${windowWhere(worst)}${across ? " (vắt qua hai tuần)" : ""}`,
        sentence: levelSentence(worst),
        from: worst.from,
        to: worst.to,
        rule: worst.rule
    };
}

/**
 * The status card of the overview: this calendar week, Monday–Sunday, as the week calendar under it (`thisWeek`;
 * user request 16/12/2026), or today's date on a long-vacation date; a server without `thisWeek` gives today's 7-date
 * window as before. The 28-hour check itself stays on every 7 consecutive dates: `cross` names a worse window across
 * two weeks (`thisWeekWorst`), `later` a worse level of the coming dates.
 * → { kind: TERM | VACATION | NONE, title, sub, figure, basis ("dự kiến" | "đã ghi nhận"), level, lines[], notes[],
 *     meter: { value, max, percent, over } | null, cross: crossWeekModel | null, later: level | null }
 */
export function statusModel(overview) {
    const current = overview?.current ?? null;
    const pendingCount = Number(overview?.pendingCount) || 0;
    const statusLevel = overview?.status ? levelOf(overview.status) : null;
    if (!current) {
        return {
            kind: "NONE",
            title: "Hôm nay",
            sub: "",
            figure: "",
            basis: "",
            level: null,
            lines: pendingCount ? [`${pendingCount} ca chờ xác nhận`] : [],
            notes: [],
            meter: null,
            cross: null,
            later: statusLevel && statusLevel.rank >= LEVELS.WARNING.rank ? statusLevel : null
        };
    }
    const vacation = current.rule === "VACATION_DAY";
    const week = !vacation && overview?.thisWeek ? overview.thisWeek : null;
    const shown = week ?? current;
    const level = levelOf(shown.severity);
    const basis = shown.plannedMinutes > 0 ? "dự kiến" : "đã ghi nhận";
    const lines = [];
    const breakdown = [`Đã làm ${formatMinutes(shown.actualMinutes)}`,
        `Đã lên lịch ${formatMinutes(shown.plannedMinutes)}`];
    if (pendingCount) breakdown.push(`${pendingCount} ca chờ xác nhận`);
    lines.push(breakdown.join(" · "));
    lines.push(levelSentence(shown));
    const notes = [];
    if (shown.mixed) {
        notes.push(`${week ? "Tuần này" : "7 ngày này"} có cả ngày nghỉ dài; giờ của ngày nghỉ dài không tính vào đây.`);
    }
    if (shown.includesUnconfirmed) notes.push(`Có ca chưa xác nhận trong ${week ? "tuần này" : "khoảng này"}.`);
    if (shown.allocationSensitive) notes.push("Kết quả phụ thuộc cách tính ca qua nửa đêm.");
    const limit = Number(shown.limitMinutes) || 0;
    const value = Number(shown.forecastMinutes) || 0;
    const vacationName = overview?.currentVacation?.name;
    const cross = week ? crossWeekModel(overview?.thisWeekWorst, week, level) : null;
    const shownRank = Math.max(level.rank, cross ? cross.level.rank : -1);
    return {
        kind: vacation ? "VACATION" : "TERM",
        title: vacation ? `Hôm nay ${formatDate(current.to)}`
            : week ? `Tuần ${formatRange(week.from, week.to)}` : `7 ngày ${formatRange(current.from, current.to)}`,
        sub: vacation ? `Kỳ nghỉ dài${vacationName ? ` “${vacationName}”` : ""} · tối đa ${formatMinutes(limit)}/ngày`
            : week ? "Tuần này (T2–CN) · Kỳ học" : "Kỳ học · 7 ngày liên tiếp tính đến hôm nay",
        figure: `${formatMinutes(value)} / ${formatMinutes(limit)}`,
        basis,
        level,
        lines,
        notes,
        meter: limit > 0 ? { value, max: limit, percent: Math.min(100, Math.round((value / limit) * 100)), over: value > limit } : null,
        cross,
        later: statusLevel && statusLevel.rank > shownRank && statusLevel.rank >= LEVELS.WARNING.rank ? statusLevel : null
    };
}

/**
 * The level in words (the sentences BR-W15 allows), worded as the server's warnings (WarningTexts): "đã ghi nhận"
 * and the confirmed minutes when they alone reach the level, else "dự kiến" and the forecast; a long-vacation date
 * reads its limit "/ngày".
 */
export function levelSentence(summary) {
    const perDay = summary.rule === "VACATION_DAY" ? "/ngày" : "";
    const limitMinutes = Number(summary.limitMinutes) || 0;
    const limit = formatMinutes(limitMinutes) + perDay;
    const recorded = severityRank(summary.actualSeverity) >= severityRank(summary.severity);
    const basis = recorded ? "đã ghi nhận" : "dự kiến";
    const shown = Number(recorded ? summary.actualMinutes : summary.forecastMinutes) || 0;
    switch (summary.severity) {
        case "LIMIT_EXCEEDED":
            return `Tổng giờ ${basis} là ${formatMinutes(shown)}, vượt ${formatMinutes(shown - limitMinutes)} so với giới hạn ${limit}.`
                + " Hãy kiểm tra thêm với nhà trường.";
        case "LIMIT_REACHED":
            return `Tổng giờ ${basis} đạt đúng giới hạn ${limit}.`;
        case "WARNING":
            return `Tổng giờ ${basis} sắp đạt giới hạn: còn ${formatMinutes(summary.remainingMinutes)} đến ${limit}.`;
        default:
            return `Còn ${formatMinutes(summary.remainingMinutes)} đến giới hạn ${limit}.`;
    }
}

// ---------------------------------------------------------------- warnings

/** Where a warning is: "7 ngày 15–21/12", "Ngày 26/12", "Ca ngày 26/12"; "" without dates. */
export function warningWhere(w) {
    if (!w?.from || !w?.to) return "";
    if (w.code === "LABOR_BREAK_INFO") return `Ca ngày ${formatDate(w.from)}`;
    if (String(w.code).startsWith("TERM_WEEK") || w.code === "MIXED_WINDOW_INFO") {
        return `7 ngày ${formatRange(w.from, w.to)}`;
    }
    return `Ngày ${formatRange(w.from, w.to)}`;
}

/**
 * A warning card: { level, where, message, numbers (one line), notes[], unverified, source: { url, host } | null }.
 * Every text is plain (the page escapes it).
 */
/** Cards shown before "Xem thêm": warnings of a level, and "Lời nhắc". */
export const WARN_FOLD = { main: 4, info: 2 };

/** A list folded after `limit` items unless open: { shown, hidden: count left out, foldable }. */
export function foldList(list = [], limit = 4, open = false) {
    const foldable = list.length > limit;
    return { shown: foldable && !open ? list.slice(0, limit) : list, hidden: foldable ? list.length - limit : 0, foldable };
}

/**
 * Where "Các ngày sắp tới: <level>. Xem cảnh báo" leads among the WARNING-and-above cards (server order): the first
 * card of that level still reaching today or later, else the first of that level, else the first card; -1 when none.
 */
export function warningTargetIndex(cards = [], status, today = "") {
    if (!cards.length) return -1;
    const rank = levelOf(status).rank;
    const ofLevel = (w) => levelOf(w.severity, w.code).rank === rank;
    const coming = cards.findIndex((w) => ofLevel(w) && String(w.to ?? w.from ?? "") >= today);
    if (coming >= 0) return coming;
    return Math.max(0, cards.findIndex(ofLevel));
}

/** The warning card (WARNING and above, server order) of the same rule and dates as a window; -1 when none. */
export function windowWarningIndex(cards = [], summary) {
    if (!summary?.from || !summary?.to) return -1;
    return cards.findIndex((w) => w.ruleCode === summary.rule && w.from === summary.from && w.to === summary.to);
}

/** The real id of a saved shift, or null: 0 is the proposed shift (check, create), −k a copy-week preview item. */
export function realShiftId(id) {
    const n = Number(id);
    return Number.isInteger(n) && n > 0 ? n : null;
}

/** The copy-week preview item a warning's shiftId −k points to (items[k − 1]), or null. */
export function previewItemOf(shiftId, items = []) {
    const n = Number(shiftId);
    if (!Number.isInteger(n) || n >= 0) return null;
    return items[-n - 1] ?? null;
}

/**
 * A warning in words. `items` = the preview items (copy week, templates), so a warning about one of them (shiftId −k)
 * names it: `shiftRef` "Ca chép sang: T7 19/12 · 10:00–12:00 · Lawson Nippori" (`itemLabel` for templates: "Ca từ ca
 * mẫu").
 */
export function warningModel(w, { items = null, itemLabel = "Ca chép sang" } = {}) {
    const numbers = [];
    if (w.actualMinutes != null) numbers.push(`Đã làm ${formatMinutes(w.actualMinutes)}`);
    if (w.forecastMinutes != null) numbers.push(`Tổng dự kiến ${formatMinutes(w.forecastMinutes)}`);
    if (w.limitMinutes != null) numbers.push(`Giới hạn ${formatMinutes(w.limitMinutes)}`);
    if (w.exceededMinutes) numbers.push(`Vượt ${formatMinutes(w.exceededMinutes)}`);
    else if (w.remainingMinutes != null && w.severity === "WARNING") numbers.push(`Còn ${formatMinutes(w.remainingMinutes)}`);
    const notes = [];
    if (w.basisNote) notes.push(w.basisNote);
    if (w.allocationSensitive && !String(w.basisNote ?? "").includes("nửa đêm")) {
        notes.push("Kết quả phụ thuộc cách tính ca qua nửa đêm.");
    }
    if (w.includesUnconfirmed) notes.push("Có ca chưa xác nhận trong khoảng này.");
    const url = safeUrl(w.sourceUrl);
    return {
        level: levelOf(w.severity, w.code),
        where: warningWhere(w),
        message: w.message ?? "",
        numbers: numbers.join(" · "),
        notes,
        unverified: w.verification === "UNVERIFIED",
        source: url ? { url, host: sourceHost(url) } : null,
        shiftRef: previewShiftText(previewItemOf(w.shiftId, items ?? []), itemLabel)
    };
}

function previewShiftText(item, label = "Ca chép sang") {
    const times = itemTimes(item);
    if (!times.start) return "";
    const date = times.start.slice(0, 10);
    const time = shiftTime(times);
    return `${label}: ${weekdayShort(date)} ${formatDate(date)} · ${time.text}${time.nextDay ? " (+1 ngày)" : ""}`
        + (item.placeName ? ` · ${item.placeName}` : "");
}

/**
 * Start and end of a preview item as "yyyy-MM-ddTHH:mm": copy-week items carry them so; a template item may carry its
 * `date` and "HH:mm" times (the end on the next date when it is not after the start).
 */
export function itemTimes(item) {
    const start = String(item?.start ?? "");
    const end = String(item?.end ?? "");
    const clock = /^([01]\d|2[0-3]):[0-5]\d$/;
    if (clock.test(start) && parseIsoDate(item?.date)) {
        const endDate = clock.test(end) && endsNextDay(start, end) ? addDays(item.date, 1) : item.date;
        return { start: `${item.date}T${start}`, end: clock.test(end) ? `${endDate}T${end}` : end };
    }
    return { start, end };
}

// ---------------------------------------------------------------- week grid

/** Text under a date: how much more fits (null capacity = no limit applies, nothing shown). */
export function capacityText(capacity) {
    if (capacity == null || !Number.isFinite(Number(capacity))) return "";
    const value = Number(capacity);
    if (value <= 0) return "Không còn giờ trong giới hạn";
    return `còn nhận được tối đa ${formatMinutes(value)}`;
}

/** A shift as the grid and the lists draw it. */
export function shiftView(shift) {
    const time = shiftTime(shift);
    return {
        id: shift.id,
        placeName: shift.placeName ?? "",
        color: placeColor(shift.colorIndex),
        state: shift.state,
        stateLabel: stateLabel(shift.state),
        time: time.text,
        nextDay: time.nextDay,
        minutes: formatMinutes(shift.minutes),
        breakText: shift.breakMinutes ? `nghỉ ${formatMinutes(shift.breakMinutes)}` : "",
        cancelled: shift.state === "CANCELLED",
        pending: shift.state === "PENDING_CONFIRMATION",
        prohibited: Boolean(shift.prohibited),
        note: shift.note ?? "",
        date: String(shift.start ?? "").slice(0, 10),
        nightMinutes: Math.max(0, Math.trunc(Number(shift.nightMinutes) || 0)),   // worked minutes in 22:00–5:00
        nightEstimated: Boolean(shift.nightEstimated),
        fromTemplate: Boolean(shift.templateId)
    };
}

/**
 * Minutes of a shift on each Japan date it touches (the server's SPLIT rule): the break is shared in proportion to
 * the parts, largest remainder first, ties to the earlier date. → [{ date, minutes }]; [] when the times do not read.
 */
export function splitParts(start, end, breakMinutes = 0) {
    const at = (t) => {
        const m = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})/.exec(String(t ?? ""));
        if (!m || !parseIsoDate(m[1])) return null;
        return { date: m[1], minute: Number(m[2]) * 60 + Number(m[3]) };
    };
    const a = at(start);
    const b = at(end);
    if (!a || !b) return [];
    const parts = [];
    for (let date = a.date, from = a.minute; ; date = addDays(date, 1), from = 0) {
        const last = date === b.date;
        const to = last ? b.minute : 1440;
        if (to > from) parts.push({ date, minutes: to - from });
        if (last || date > b.date || parts.length > 3) break;
    }
    const span = parts.reduce((sum, p) => sum + p.minutes, 0);
    const pause = Math.min(Math.max(Number(breakMinutes) || 0, 0), span);
    if (!span) return [];
    const shares = parts.map((p, i) => ({ i, base: Math.floor((pause * p.minutes) / span), rest: (pause * p.minutes) % span }));
    let left = pause - shares.reduce((sum, x) => sum + x.base, 0);
    [...shares].sort((x, y) => y.rest - x.rest || x.i - y.i).forEach((x) => { if (left > 0) { x.base += 1; left -= 1; } });
    return parts.map((p, i) => ({ date: p.date, minutes: p.minutes - shares[i].base }));
}

/**
 * Minutes a date holds from a shift that started the day before (listed on that day, not here):
 * { minutes, from, text: "gồm 5 giờ 15 phút của ca từ 18/12" } or null. `previousShifts` = the shifts of the day
 * before when the overview has it; without it (Monday) the minutes are what the date's total holds beyond its own
 * shifts. Cancelled shifts count nowhere.
 */
export function carriedInto(day, previousShifts = null) {
    const date = day?.date;
    if (!date) return null;
    const counted = (s) => s && s.state !== "CANCELLED";
    const partOn = (s) => splitParts(s.start, s.end, s.breakMinutes).find((p) => p.date === date)?.minutes ?? 0;
    let minutes;
    if (Array.isArray(previousShifts)) {
        minutes = previousShifts.filter(counted).reduce((sum, s) => sum + partOn(s), 0);
    } else {
        const own = (day.shifts ?? []).filter(counted).reduce((sum, s) => sum + partOn(s), 0);
        minutes = (Number(day.forecastMinutes) || 0) - own;
    }
    if (!(minutes > 0)) return null;
    const from = addDays(date, -1);
    return { minutes, from, text: `gồm ${formatMinutes(minutes)} của ca từ ${formatDate(from)}` };
}

/**
 * The week of the overview, Monday first: { title, from, to, isCurrent, totals, days: [{ date, weekday, weekdayLong,
 * label, isToday, isPast, vacation, vacationName, vacationText, total, hasMinutes, carried, capacity, shifts }] }.
 * `vacationLimit` = minutes of the VACATION_DAY rule (480 when the overview has no rule list).
 */
export function weekModel(overview) {
    const today = overview?.today ?? "";
    const vacationRule = (overview?.rules ?? []).find((r) => r.code === "VACATION_DAY");
    const vacationLimit = Number(vacationRule?.limitMinutes) || 480;
    const source = overview?.days ?? [];
    const days = source.map((day, index) => {
        const shifts = (day.shifts ?? []).map(shiftView);
        const before = source[index - 1];
        const carried = carriedInto(day, before && before.date === addDays(day.date, -1) ? before.shifts ?? [] : null);
        return {
            date: day.date,
            weekday: weekdayShort(day.date),
            weekdayLong: weekdayLong(day.date),
            label: formatDate(day.date),
            isToday: day.date === today,
            isPast: Boolean(today) && day.date < today,
            vacation: Boolean(day.vacation),
            vacationName: day.vacationName ?? "",
            vacationText: day.vacation ? `Kỳ nghỉ dài · tối đa ${formatMinutes(vacationLimit)}` : "",
            total: formatMinutes(day.forecastMinutes),
            hasMinutes: (Number(day.forecastMinutes) || 0) > 0,
            carried,
            actual: formatMinutes(day.actualMinutes),
            planned: formatMinutes(day.plannedMinutes),
            capacity: capacityText(day.capacityMinutes),
            capacityZero: day.capacityMinutes != null && Number(day.capacityMinutes) <= 0,
            shifts
        };
    });
    const from = overview?.weekStart ?? days[0]?.date ?? "";
    const to = overview?.weekEnd ?? days[days.length - 1]?.date ?? "";
    const totals = overview?.weekTotals ?? {};
    return {
        title: formatRange(from, to),
        from,
        to,
        isCurrent: Boolean(today) && from <= today && today <= to,
        totals: `Đã làm ${formatMinutes(totals.actualMinutes)} · Đã lên lịch ${formatMinutes(totals.plannedMinutes)}`,
        days
    };
}

/**
 * The place a new shift starts on: the one used last (if still active), else the place of the latest shift among
 * `shifts`, else the first active place; null without an active place.
 */
export function defaultPlaceId(places = [], lastUsedId = null, shifts = []) {
    const active = places.filter((p) => !p.archived);
    if (!active.length) return null;
    const ids = new Set(active.map((p) => p.id));
    if (lastUsedId != null && ids.has(Number(lastUsedId))) return Number(lastUsedId);
    const latest = shifts.filter((s) => s.state !== "CANCELLED" && ids.has(s.workPlaceId))
        .sort((a, b) => String(b.start).localeCompare(String(a.start)))[0];
    return latest ? latest.workPlaceId : active[0].id;
}

/** Times of the latest shift at the place (to fill a new one): { startTime, endTime, breakMinutes } or null. */
export function lastTimesAt(placeId, shifts = []) {
    const latest = shifts.filter((s) => s.workPlaceId === Number(placeId) && s.state !== "CANCELLED")
        .sort((a, b) => String(b.start).localeCompare(String(a.start)))[0];
    if (!latest) return null;
    const form = formFromShift(latest);
    return { startTime: form.startTime, endTime: form.endTime, breakMinutes: form.breakMinutes };
}

// ---------------------------------------------------------------- "Kiểm tra" (POST /shifts/check)

/** One window or date of the simulation: "7 ngày 15–21/12: 26 giờ / 28 giờ". */
export function summaryLine(summary) {
    if (!summary) return "";
    const where = summary.rule === "VACATION_DAY"
        ? `Ngày ${formatDate(summary.to)} (kỳ nghỉ dài)` : `7 ngày ${formatRange(summary.from, summary.to)}`;
    return `${where}: ${formatMinutes(summary.forecastMinutes)} / ${formatMinutes(summary.limitMinutes)}`;
}

/** Said under the simulation's result when it reads night shifts on their start date (the stricter way, BR-W03). */
export const START_DAY_NOTE = "Có ca qua nửa đêm: con số trên tính cả ca vào ngày bắt đầu vì cách tính này cho kết quả nặng hơn, nên có thể khác số giờ chia theo từng ngày trên lịch.";

/**
 * "Trước khi thêm ca: 0 phút · ca này thêm 7 giờ 59 phút · còn 1 phút trong giới hạn": the same window or date as
 * `after`, without the shift (an edit: without its old version too, "Không tính ca đang sửa"), and what the shift adds.
 */
function beforeLine(before, after, added, editing) {
    if (!before) return "";
    const parts = [`${editing ? "Không tính ca đang sửa" : "Trước khi thêm ca"}: ${formatMinutes(before.forecastMinutes)}`];
    if (added != null) parts.push(`ca này ${editing ? "tính" : "thêm"} ${formatMinutes(added)}`);
    if (after && Number(after.exceededMinutes) > 0) parts.push(`vượt ${formatMinutes(after.exceededMinutes)}`);
    else if (after && after.remainingMinutes != null) parts.push(`còn ${formatMinutes(after.remainingMinutes)} trong giới hạn`);
    return parts.join(" · ");
}

/**
 * The live preview of the shift form / the result of "Kiểm tra nhận thêm ca":
 * { minutes, blocking[], after, before, level, startDayNote, capacity, confirm, warnings[], others[] } (plain texts).
 * `after` / `before` speak of one window or date the shift counts in (server: `after`, `before`, `addedMinutes`);
 * `others` = warnings of the dates around that the shift does not change (`otherWarnings`).
 * `editing` = the check is about an existing shift (its old version is left out of the numbers).
 */
export function checkModel(result, { editing = false } = {}) {
    const worked = Number(result?.minutes) || 0;
    const after = result?.after ?? null;
    const before = result?.before ?? null;
    const added = result?.addedMinutes == null ? null : Number(result.addedMinutes);
    let capacity = "";
    if (result?.maxAdditionalDate && result.maxAdditionalMinutes != null) {
        const day = formatDate(result.maxAdditionalDate);
        const without = editing ? " (không tính ca đang sửa)" : "";
        capacity = Number(result.maxAdditionalMinutes) <= 0
            ? `Ngày ${day} không còn giờ trong giới hạn nếu không đổi lịch khác${without}.`
            : `Tối đa ${formatMinutes(result.maxAdditionalMinutes)} vào ngày ${day} nếu không đổi lịch khác${without}.`;
    }
    return {
        minutes: `Ca này ${formatMinutes(worked)}${result?.crossesMidnight ? " (qua nửa đêm)" : ""}`,
        blocking: (result?.blocking ?? []).map((b) => b.message).filter(Boolean),
        after: after ? `${summaryLine(after)} sau khi ${editing ? "sửa" : "thêm"} ca này` : "",
        before: beforeLine(before, after, added, editing),
        level: after ? levelOf(after.severity) : null,
        startDayNote: after && result?.allocation === "START_DAY" ? START_DAY_NOTE : "",
        capacity,
        confirm: Boolean(result?.needsConfirmation),
        warnings: (result?.warnings ?? []).map(warningModel),
        others: (result?.otherWarnings ?? []).map(warningModel)
    };
}

// ---------------------------------------------------------------- copy week

/** Why an item of "Chép tuần trước" cannot be copied (status other than OK). */
export const COPY_REASONS = {
    EXISTS: "Tuần này đã có ca này",
    OVERLAP: "Trùng giờ với một ca khác",
    PLACE_INACTIVE: "Nơi làm đã lưu trữ hoặc đã nghỉ",
    LIMIT: "Vượt giới hạn nhập (6 ca một ngày, hoặc ngoài khoảng ngày ghi được)"
};

/** Why an item of "Áp dụng ca mẫu" cannot be made (status other than OK). */
export const TEMPLATE_REASONS = {
    EXISTS: "Đã có ca này",
    OVERLAP: "Trùng giờ với một ca khác",
    PLACE_INACTIVE: "Nơi làm đã lưu trữ hoặc chưa làm / đã nghỉ vào ngày này",
    LIMIT: "Vượt giới hạn nhập (6 ca một ngày, hoặc ngoài khoảng ngày ghi được)"
};

/**
 * Items of a preview (copy week, templates) for the list of checkboxes, in the server's order: the OK ones can be
 * chosen, the others say why not; a warning about an item (shiftId −k = items[k − 1], contract) is listed under it.
 * `idOf` = the value its checkbox sends (copy week: sourceShiftId; templates: key).
 */
export function previewItems(preview, { idOf = (item) => item.sourceShiftId, reasons = COPY_REASONS, fallback = "Không chép được" } = {}) {
    const all = preview?.items ?? [];
    const warnings = preview?.warnings ?? [];
    return all.map((item) => {
        const times = itemTimes(item);
        const time = shiftTime(times);
        const date = times.start.slice(0, 10);
        const own = warnings.filter((w) => previewItemOf(w.shiftId, all) === item);
        let reason = item.status === "OK" ? "" : (reasons[item.status] ?? fallback);
        if (item.status === "OVERLAP" && item.conflictKey && !item.conflictShiftId) reason = "Trùng giờ với một ca khác trong danh sách này";
        return {
            warnings: own.map((w) => ({ level: levelOf(w.severity, w.code), message: w.message ?? "" })),
            id: idOf(item),
            ok: item.status === "OK",
            reason,
            placeName: item.placeName ?? "",
            name: item.templateName ?? "",
            color: placeColor(item.colorIndex),
            date,
            day: `${weekdayShort(date)} ${formatDate(date)}`,
            time: time.text,
            nextDay: time.nextDay,
            minutes: formatMinutes(item.minutes)
        };
    });
}

/** Items of the "Chép tuần trước" preview: copyable ones checked. */
export const copyItems = (preview) => previewItems(preview);

/** Items of the "Áp dụng ca mẫu" preview (checkbox value = the item's key). */
export const templateItems = (preview) =>
    previewItems(preview, { idOf: (item) => item.key, reasons: TEMPLATE_REASONS, fallback: "Không tạo được" });

// ---------------------------------------------------------------- statistics

/**
 * Bars of GET /statistics: { bars: [{ label, actual, planned, forecast, actualPct, plannedPct, over, vacationDays,
 * text }], markerPct (the 28-hour line, WEEK only, else null), limit }. Heights are % of the highest bar or, by week,
 * at least a little above the limit, so the line always shows.
 */
export function statsModel(stats) {
    const buckets = stats?.buckets ?? [];
    const byWeek = stats?.by !== "MONTH";
    const limit = Number(stats?.limitMinutes) || 1680;
    const top = Math.max(60, ...buckets.map((b) => Number(b.forecastMinutes) || 0), byWeek ? Math.round(limit * 1.15) : 0);
    const pct = (v) => Math.round(((Number(v) || 0) / top) * 1000) / 10;
    return {
        limit,
        markerPct: byWeek ? pct(limit) : null,
        bars: buckets.map((b) => {
            const forecast = Number(b.forecastMinutes) || 0;
            return {
                label: b.label ?? formatRange(b.start, b.end),
                actual: formatMinutes(b.actualMinutes),
                planned: formatMinutes(b.plannedMinutes),
                forecast: formatMinutes(forecast),
                clock: forecast ? formatClock(forecast) : "",            // an empty bar carries no number
                actualPct: pct(b.actualMinutes),
                plannedPct: pct(b.plannedMinutes),
                over: byWeek && forecast > limit,
                overText: byWeek && forecast > limit ? `vượt ${formatMinutes(forecast - limit)}` : "",
                vacationDays: Number(b.vacationDays) || 0
            };
        })
    };
}

// ---------------------------------------------------------------- export (CSV)

export const EXPORT_MAX_DAYS = 400;

/** Date range of an export preset: "3m" (3 tháng gần nhất, the default), "month" (tháng này), "lastMonth". */
export function exportPresetRange(preset, today) {
    if (preset === "month") return monthBounds(today);
    if (preset === "lastMonth") return monthBounds(addMonths(monthBounds(today).from, -1));
    return { from: addDays(addMonths(today, -3), 1), to: today };
}

/** Why a date range cannot be used (both ends included, at most `max` dates), or null. */
export function rangeProblem(from, to, max) {
    if (!parseIsoDate(from) || !parseIsoDate(to)) return "Hãy chọn ngày bắt đầu và ngày kết thúc.";
    const days = daysBetween(from, to);
    if (days < 0) return "Ngày kết thúc phải sau ngày bắt đầu.";
    if (days + 1 > max) return `Khoảng ngày tối đa ${max} ngày.`;
    return null;
}

/** Why the range cannot be exported, or null. */
export const exportRangeProblem = (from, to) => rangeProblem(from, to, EXPORT_MAX_DAYS);

/**
 * The CSV download address: "/api/me/work/export?from=…&to=…&include=COMPLETED&note=false". Only the date range and
 * the two options go into it (never any hours or notes).
 */
export function exportHref({ from, to, completedOnly = true, withNote = false }) {
    const query = new URLSearchParams({
        from: String(from),
        to: String(to),
        include: completedOnly ? "COMPLETED" : "ALL",
        note: withNote ? "true" : "false"
    });
    return `/api/me/work/export?${query}`;
}

// ---------------------------------------------------------------- vacations

/** "15/12/2026–07/01/2027 · 24 ngày". */
export function vacationLine(v) {
    const days = Number(v?.days) || (daysBetween(v?.startDate, v?.endDate) + 1) || 0;
    const range = v?.startDate === v?.endDate ? formatFullDate(v?.startDate)
        : `${formatFullDate(v?.startDate)}${DASH}${formatFullDate(v?.endDate)}`;
    return `${range} · ${days} ngày`;
}

// ---------------------------------------------------------------- "Ca mẫu định kỳ" (templates)

/** ISO weekdays of a template: 1 = Monday … 7 = Sunday, with their short names. */
export const WEEKDAY_OPTIONS = WEEKDAYS_SHORT.map((label, i) => ({ value: i + 1, label, long: WEEKDAYS_LONG[i] }));

/** The weekdays as a sorted list of distinct numbers 1–7 (anything else dropped). */
export function normalizeWeekdays(days = []) {
    return [...new Set((Array.isArray(days) ? days : []).map(Number).filter((d) => Number.isInteger(d) && d >= 1 && d <= 7))]
        .sort((a, b) => a - b);
}

/** [1, 3, 5] → "T2, T4, T6"; [1…5] → "T2–T6"; all seven → "Mỗi ngày"; runs of three or more joined with a dash. */
export function weekdaysText(days = []) {
    const list = normalizeWeekdays(days);
    if (list.length === 7) return "Mỗi ngày";
    const runs = [];
    for (const d of list) {
        const last = runs[runs.length - 1];
        if (last && d === last[1] + 1) last[1] = d;
        else runs.push([d, d]);
    }
    return runs.flatMap(([a, b]) => {
        const name = (d) => WEEKDAYS_SHORT[d - 1];
        if (b - a >= 2) return [`${name(a)}–${name(b)}`];
        return a === b ? [name(a)] : [name(a), name(b)];
    }).join(", ");
}

/** Start and end of a template's times on a sample date (2001-01-01, a Monday), for the night-window check. */
export function templateSampleSpan(startTime, endTime) {
    const body = shiftPayload({ placeId: 1, date: "2001-01-01", startTime, endTime });
    return { start: body.start, end: body.end };
}

/** A template (GET /templates) as the list draws it. */
export function templateView(t) {
    const start = String(t?.start ?? "");
    const end = String(t?.end ?? "");
    return {
        id: t?.id,
        title: t?.name || t?.placeName || "",
        name: t?.name ?? "",
        placeName: t?.placeName ?? "",
        color: placeColor(t?.colorIndex),
        weekdays: weekdaysText(t?.weekdays),
        time: `${start}${DASH}${end}`,
        nextDay: t?.crossesMidnight ?? endsNextDay(start, end),
        minutes: formatMinutes(t?.minutes),
        breakText: Number(t?.breakMinutes) > 0 ? `nghỉ ${formatMinutes(t.breakMinutes)}` : "",
        active: t?.active !== false,
        placeArchived: Boolean(t?.placeArchived)
    };
}

/**
 * Problems of a template form, checked before sending (the server checks everything again): values { placeId, name,
 * weekdays, startTime, endTime, breakMinutes }. → [[field, message]].
 */
export function templateProblems(values, { nameMax = 60 } = {}) {
    const problems = [];
    if (!(Number(values?.placeId) > 0)) problems.push(["workPlaceId", "Hãy chọn nơi làm."]);
    if (String(values?.name ?? "").trim().length > nameMax) problems.push(["name", `Tên ca mẫu tối đa ${nameMax} ký tự.`]);
    if (!normalizeWeekdays(values?.weekdays).length) problems.push(["weekdays", "Hãy chọn ít nhất một thứ."]);
    const span = spanMinutes(values?.startTime, values?.endTime);
    if (!TIME.test(String(values?.startTime ?? ""))) problems.push(["start", "Giờ không hợp lệ."]);
    if (!TIME.test(String(values?.endTime ?? ""))) problems.push(["end", "Giờ không hợp lệ."]);
    const pause = parseBreak(values?.breakMinutes);
    if (Number.isNaN(pause)) problems.push(["breakMinutes", "Số phút nghỉ phải là số nguyên từ 0."]);
    else if (Number.isFinite(span) && pause >= span) problems.push(["breakMinutes", "Thời gian nghỉ phải ngắn hơn ca."]);
    return problems;
}

/** The API body of a template form: { workPlaceId, name, weekdays, start, end, breakMinutes, nightBreakMinutes, active }. */
export function templateBody(values) {
    const name = String(values?.name ?? "").trim();
    const night = parseOptionalMinutes(values?.nightBreakMinutes);
    return {
        workPlaceId: Number(values?.placeId) || null,
        name: name || null,
        weekdays: normalizeWeekdays(values?.weekdays),
        start: values?.startTime ?? null,
        end: values?.endTime ?? null,
        breakMinutes: Number.isFinite(parseBreak(values?.breakMinutes)) ? parseBreak(values.breakMinutes) : null,
        nightBreakMinutes: Number.isNaN(night) ? null : night,
        active: values?.active !== false
    };
}

/** The most dates one "Áp dụng ca mẫu" covers. */
export const APPLY_MAX_DAYS = 62;

/** The dates "Áp dụng ca mẫu" offers first: next week, Monday to Sunday. */
export function applyDefaultRange(today) {
    const from = addDays(mondayOf(today), 7);
    return { from, to: addDays(from, 6) };
}

export const applyRangeProblem = (from, to) => rangeProblem(from, to, APPLY_MAX_DAYS);

// ---------------------------------------------------------------- calendar (.ics) and settings

export const CALENDAR_MAX_DAYS = 400;

/** The range the .ics download offers first: 30 days back to 90 days ahead (the server's default). */
export const calendarDefaultRange = (today) => ({ from: addDays(today, -30), to: addDays(today, 90) });

export const calendarRangeProblem = (from, to) => rangeProblem(from, to, CALENDAR_MAX_DAYS);

/** "/api/me/work/calendar.ics?from=…&to=…" (only the range goes into the address). */
export function calendarHref({ from, to }) {
    return `/api/me/work/calendar.ics?${new URLSearchParams({ from: String(from), to: String(to) })}`;
}

/** The subscription address for calendar apps: the server's webcalUrl, else the https address as webcal://; or null. */
export function webcalUrlOf(feed) {
    const given = String(feed?.webcalUrl ?? "").trim();
    if (/^webcals?:\/\/[^\s"'<>]+$/i.test(given)) return given;
    const url = safeUrl(feed?.url);
    return url ? url.replace(/^https?:\/\//i, "webcal://") : null;
}

/** Google Calendar's "add by URL" page for a webcal address (Google reads the feed itself); null without one. */
export function googleCalendarUrl(webcalUrl) {
    const given = String(webcalUrl ?? "").trim();
    if (!/^webcals?:\/\/[^\s"'<>]+$/i.test(given)) return null;
    return `https://calendar.google.com/calendar/r?cid=${encodeURIComponent(given)}`;
}

// ---------------------------------------------------------------- member Home card "Giờ làm tuần này"

/**
 * GET /api/me/work/summary as the Home's side card; null when the member has no workplace (the card stays hidden).
 * The window is this calendar week, Monday–Sunday (`thisWeek`), or today on a long-vacation date; a server without
 * `thisWeek` gives today's 7-date window as before. `cross` = a worse window across two weeks (crossWeekModel).
 * → { window: { title, figure, level, percent, over, sentence } | null, cross | null, later (level of the coming dates
 *     when worse) | null, pending ("2 ca chờ xác nhận" | ""), next: { text, placeName, color } | null, disclaimer }.
 */
export function workCardModel(summary) {
    if (!summary?.hasPlaces) return null;
    const current = summary.current ?? null;
    let window = null;
    let cross = null;
    if (current) {
        const vacation = current.rule === "VACATION_DAY";
        const week = !vacation && summary.thisWeek ? summary.thisWeek : null;
        const shown = week ?? current;
        const limit = Number(shown.limitMinutes) || 0;
        const value = Number(shown.forecastMinutes) || 0;
        window = {
            title: vacation ? `Hôm nay ${formatDate(current.to)} · kỳ nghỉ dài`
                : week ? `Tuần ${formatRange(week.from, week.to)}` : `7 ngày ${formatRange(current.from, current.to)}`,
            figure: `${formatMinutes(value)} / ${formatMinutes(limit)}${vacation ? "/ngày" : ""}`,
            level: levelOf(shown.severity),
            percent: limit > 0 ? Math.min(100, Math.round((value / limit) * 100)) : 0,
            over: limit > 0 && value > limit,
            sentence: levelSentence(shown)
        };
        cross = week ? crossWeekModel(summary.thisWeekWorst, week, window.level) : null;
    }
    const status = summary.status ? levelOf(summary.status) : null;
    const shownRank = Math.max(window ? window.level.rank : -1, cross ? cross.level.rank : -1);
    const later = status && status.rank >= LEVELS.WARNING.rank && status.rank > shownRank ? status : null;
    const pending = Math.max(0, Math.trunc(Number(summary.pendingCount) || 0));
    const shift = summary.nextShift;
    let next = null;
    if (shift?.start) {
        const date = String(shift.start).slice(0, 10);
        const time = shiftTime(shift);
        next = {
            text: `${weekdayShort(date)} ${formatDate(date)} · ${time.text}${time.nextDay ? " (+1 ngày)" : ""}`,
            placeName: shift.placeName ?? "",
            color: placeColor(shift.colorIndex)
        };
    }
    return { window, cross, later, pending: pending ? `${pending} ca chờ xác nhận` : "", next, disclaimer: summary.disclaimer || DISCLAIMER };
}
