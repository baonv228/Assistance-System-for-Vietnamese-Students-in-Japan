// "Sổ làm thêm" (/work), money parts (Phase 2/3): wording of yen amounts, the night window of a shift, the components of
// an income estimate, threshold and notice levels, wage and pay-record forms. No DOM; tested by Node
// (src/test/js/work-money.test.mjs). The browser never computes money: every amount comes from the server
// (feature/work/income), this file only words it ("88.000 yên", as the server's Yen.format). `nightSpanMinutes` only
// decides whether the shift form shows its night-break field.
// Wording rule (BR-W15, contract §0.8): money the server computed is always "ước tính"; no text here or in the pages that
// use it says the member is within the law, exempt from tax or what is paid in the end.
import { formatFullDate, formatMinutes, parseIsoDate, safeUrl, sourceHost } from "./work-view.js";

// ---------------------------------------------------------------- amounts (= Yen.format)

/** 88000 → "88.000 yên", 0 → "0 yên", -1500 → "-1.500 yên", 1234567 → "1.234.567 yên"; not a number → "0 yên". */
export function formatYen(yen) {
    const value = Math.trunc(Number(yen));
    if (!Number.isFinite(value) || value === 0) return "0 yên";
    const digits = String(Math.abs(value));
    const grouped = digits.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
    return `${value < 0 ? "-" : ""}${grouped} yên`;
}

/** "+2.000 yên", "-1.500 yên", "0 yên": a difference with its sign. */
export function formatSignedYen(yen) {
    const value = Math.trunc(Number(yen)) || 0;
    return value > 0 ? `+${formatYen(value)}` : formatYen(value);
}

/** The text of a yen box as a whole number: "" → null, "1200" / "1.200" / " 1 200 " → 1200, anything else → NaN. */
export function parseYen(text) {
    const raw = String(text ?? "").trim();
    if (raw === "") return null;
    const plain = raw.replace(/[.\s]/g, "");
    if (!/^\d{1,9}$/.test(plain)) return NaN;
    // dots only as thousands separators ("1.200", never "1.2")
    if (raw.includes(".") && !/^\d{1,3}(\.\d{3})+$/.test(raw.replace(/\s/g, ""))) return NaN;
    return Number(plain);
}

/** A whole number box (percent, minutes): "" → null, "25" → 25, anything else → NaN. */
export function parseWhole(text) {
    const raw = String(text ?? "").trim();
    if (raw === "") return null;
    return /^\d{1,7}$/.test(raw) ? Number(raw) : NaN;
}

// ---------------------------------------------------------------- the night window (= NightMinutes.span)

/** Start of the night window 22:00 and its length to 5:00 the next day, in minutes (Labour Standards Act art. 37 (4)). */
const NIGHT_FROM = 22 * 60;
const NIGHT_LENGTH = 7 * 60;
export const NIGHT_WINDOW = "22:00–5:00";

/** Minutes since 1970-01-01 00:00 of a Japan local time "yyyy-MM-ddTHH:mm", or null. */
function minuteOf(iso) {
    const m = /^(\d{4}-\d{2}-\d{2})T([01]\d|2[0-3]):([0-5]\d)$/.exec(String(iso ?? ""));
    const p = m && parseIsoDate(m[1]);
    if (!p) return null;
    return Date.UTC(p.y, p.m - 1, p.d) / 60000 + Number(m[2]) * 60 + Number(m[3]);
}

/**
 * Minutes of [start, end) inside 22:00–5:00 of any date, as the server's NightMinutes.span: 18:00–02:00 → 240,
 * 21:00–23:00 → 60, 04:00–06:00 → 60, 22:00–05:00 → 420, 05:00–22:00 → 0, 23:00–23:00 (+1 day) → 420. 0 when a time
 * does not read or the end is not after the start.
 */
export function nightSpanMinutes(startIso, endIso) {
    const a = minuteOf(startIso);
    const b = minuteOf(endIso);
    if (a == null || b == null || b <= a) return 0;
    let total = 0;
    // the window of the date before the start reaches into it (it ends at 5:00); a shift is at most a few days long
    for (let day = Math.floor(a / 1440) - 1, n = 0; day * 1440 + NIGHT_FROM < b && n < 400; day++, n++) {
        const from = day * 1440 + NIGHT_FROM;
        total += Math.max(0, Math.min(b, from + NIGHT_LENGTH) - Math.max(a, from));
    }
    return total;
}

/**
 * The night-break field of a shift or template form: shown only when the shift meets the night window and has a
 * break; `max` = the most it may hold (the break, and the night minutes of the shift). → { show, span, max }.
 */
export function nightBreakField(startIso, endIso, breakMinutes) {
    const span = nightSpanMinutes(startIso, endIso);
    const pause = Number(breakMinutes);
    const show = span > 0 && Number.isInteger(pause) && pause > 0;
    return { show, span, max: show ? Math.min(span, pause) : 0 };
}

/** "đêm 3 giờ" for the worked night minutes of a shift ("" when none). */
export function nightText(minutes) {
    const value = Math.trunc(Number(minutes) || 0);
    return value > 0 ? `đêm ${formatMinutes(value)}` : "";
}

// ---------------------------------------------------------------- income estimate

/** The four parts of an estimate, in the order the page lists them. */
const COMPONENTS = [
    { key: "base", field: "baseYen", label: "Lương theo giờ" },
    { key: "night", field: "nightYen", label: "Phụ cấp làm đêm" },
    { key: "overtime", field: "overtimeYen", label: "Phụ cấp làm thêm giờ (ước tính)" },
    { key: "transport", field: "transportYen", label: "Tiền đi lại" }
];

/** Label of the sum of the components. */
export const GROSS_LABEL = "Tổng trước thuế (ước tính)";

/** Shown with every amount when the server sends none (same text as WorkWarnings.INCOME_DISCLAIMER). */
export const INCOME_DISCLAIMER = "Thu nhập là ước tính trước thuế và các khoản khấu trừ, tính từ giờ làm và mức lương"
    + " bạn nhập; không phải số tiền nơi làm sẽ trả hay số thuế bạn phải nộp.";

/** Money (an IncomeLine summed) → [{ key, label, yen }] for base, night, overtime, transport (missing parts = 0). */
export function incomeComponents(money) {
    return COMPONENTS.map(({ key, field, label }) => ({ key, label, yen: Math.trunc(Number(money?.[field]) || 0) }));
}

/** Gross of a Money: the server's grossYen, else the sum of its parts. */
export function grossOf(money) {
    const gross = Number(money?.grossYen);
    if (Number.isFinite(gross)) return Math.trunc(gross);
    return incomeComponents(money).reduce((sum, c) => sum + c.yen, 0);
}

/** "2026-12" → { year: 2026, month: 12 } or null. */
export function parseMonth(value) {
    const m = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(String(value ?? ""));
    return m ? { year: Number(m[1]), month: Number(m[2]) } : null;
}

/** "2026-12" → "Tháng 12"; with `withYear` "Tháng 12/2026". */
export function monthLabel(value, withYear = false) {
    const p = parseMonth(value);
    if (!p) return "";
    return withYear ? `Tháng ${p.month}/${p.year}` : `Tháng ${p.month}`;
}

/** The hours behind an estimate: "Giờ làm 120 giờ · đêm 12 giờ · có thể là làm thêm giờ 3 giờ · 15 ngày đi làm". */
export function hoursLine(money) {
    const parts = [`Giờ làm ${formatMinutes(money?.minutes)}`];
    if (Number(money?.nightMinutes) > 0) parts.push(`đêm ${formatMinutes(money.nightMinutes)}`);
    if (Number(money?.overtimeMinutes) > 0) parts.push(`có thể là làm thêm giờ ${formatMinutes(money.overtimeMinutes)}`);
    if (Number(money?.workDays) > 0) parts.push(`${Math.trunc(Number(money.workDays))} ngày đi làm`);
    return parts.join(" · ");
}

/**
 * The 12 months of GET /income as rows: label, the forecast's components as stacked segments (% of the largest
 * figure of the year, recorded pay included), the actual gross as a marker, texts for each figure.
 */
export function incomeMonthsModel(months = []) {
    const list = Array.isArray(months) ? months : [];
    const top = Math.max(1, ...list.map((m) => Math.max(grossOf(m.forecast), grossOf(m.actual), Number(m.recorded?.grossYen) || 0)));
    const pct = (yen) => Math.round((Math.max(0, yen) / top) * 1000) / 10;
    return list.map((m) => {
        const forecast = grossOf(m.forecast);
        const actual = grossOf(m.actual);
        const recorded = m.recorded && Number.isFinite(Number(m.recorded.grossYen)) ? m.recorded : null;
        return {
            month: m.month,
            label: monthLabel(m.month),
            segments: incomeComponents(m.forecast).filter((c) => c.yen > 0).map((c) => ({ ...c, pct: pct(c.yen) })),
            forecast: formatYen(forecast),
            actual: formatYen(actual),
            actualPct: pct(actual),
            hasActual: actual > 0,
            empty: forecast <= 0 && actual <= 0 && !recorded,
            recorded: recorded ? formatYen(recorded.grossYen) : "",
            recordedPct: recorded ? pct(Number(recorded.grossYen)) : null,
            withoutWage: Number(m.forecast?.minutesWithoutWage) > 0 ? formatMinutes(m.forecast.minutesWithoutWage) : ""
        };
    });
}

/**
 * The line of the status card for today's month (overview `income`): with wages "Tháng 12: ước tính 88.000 yên · đã
 * làm 40.000 yên" (+ `missing` when some hours have no wage); without wages the invitation to add one. Null when the
 * server sent no `income`.
 */
export function incomeStatusLine(income) {
    if (!income || typeof income !== "object") return null;
    if (!income.hasWages) return { hasWages: false, text: "Thêm lương theo giờ để xem thu nhập ước tính.", missing: "" };
    const month = monthLabel(income.month) || "Tháng này";
    const without = Number(income.minutesWithoutWage) || 0;
    return {
        hasWages: true,
        text: `${month}: ước tính ${formatYen(income.forecastGrossYen)} · đã làm ${formatYen(income.actualGrossYen)}`,
        missing: without > 0 ? `${formatMinutes(without)} làm chưa có mức lương nên chưa được tính.` : ""
    };
}

// ---------------------------------------------------------------- thresholds and notices

const THRESHOLD_LEVELS = {
    BELOW: { label: "Thấp hơn mốc", icon: "info", tone: "info" },
    NEAR: { label: "Sắp đạt mốc", icon: "warning", tone: "warn" },
    OVER: { label: "Cao hơn mốc", icon: "error", tone: "reach" }
};

/** Text of a threshold level: BELOW "Thấp hơn mốc", NEAR "Sắp đạt mốc", OVER "Cao hơn mốc"; else "". */
export const thresholdLevelLabel = (level) => THRESHOLD_LEVELS[level]?.label ?? "";

/** { label, icon, tone } of a threshold level (text + icon + colour, never the colour alone). */
export const thresholdLevel = (level) => THRESHOLD_LEVELS[level] ?? { label: "", icon: "info", tone: "info" };

/** A notice's level: the minimum wage gets its own words; WARNING "Cần xem lại", INFO "Lưu ý". */
export function noticeLevel(notice) {
    if (notice?.code === "MIN_WAGE_BELOW") return { label: "Thấp hơn lương tối thiểu", icon: "report", tone: "warn" };
    if (notice?.severity === "WARNING") return { label: "Cần xem lại", icon: "warning", tone: "warn" };
    return { label: "Lưu ý", icon: "info", tone: "info" };
}

/** Notices with the minimum wage first, then the other WARNINGs, then the rest, each group in the server's order. */
export function sortNotices(notices = []) {
    const rank = (n) => (n?.code === "MIN_WAGE_BELOW" ? 0 : n?.severity === "WARNING" ? 1 : 2);
    return (Array.isArray(notices) ? notices : []).map((n, i) => ({ n, i }))
        .sort((x, y) => rank(x.n) - rank(y.n) || x.i - y.i).map((x) => x.n);
}

/**
 * A notice or a threshold as a card: { level, message, source: { url, host } | null, checked ("Kiểm tra ngày
 * 16/12/2026" | ""), unverified }. Plain texts (the page escapes them).
 */
export function sourceModel(item) {
    const url = safeUrl(item?.sourceUrl);
    return {
        source: url ? { url, host: sourceHost(url) } : null,
        checked: item?.verifiedOn ? `Kiểm tra ngày ${formatFullDate(item.verifiedOn)}` : "",
        unverified: item?.verification === "UNVERIFIED"
    };
}

/** Badge of a notice, threshold or rule whose source the team has not checked against the official text yet. */
export const SOURCE_UNVERIFIED = "Chưa đối chiếu văn bản chính thức";

/** A threshold status (GET /income `thresholds.statuses`) as a card. */
export function thresholdModel(status) {
    return {
        level: thresholdLevel(status?.level),
        label: status?.label ?? "",
        amount: formatYen(status?.amountYen),
        student: status?.appliesTo === "STUDENT",
        message: status?.message ?? "",
        note: status?.note ?? "",
        ...sourceModel(status)
    };
}

// ---------------------------------------------------------------- wages

/** The limits of a wage version when the server sends none (contract §6.1). */
export const WAGE_LIMITS = { wageMin: 1, wageMax: 20000, nightPctMin: 0, nightPctMax: 100, transportMax: 10000, versionsMax: 50 };
export const DEFAULT_NIGHT_PCT = 25;

/** "Từ đầu" or "Từ 01/10/2026". */
export const wageFrom = (wage) => (wage?.effectiveFrom ? `Từ ${formatFullDate(wage.effectiveFrom)}` : "Từ đầu");

/** "Từ đầu đến 30/09/2026", "Từ 01/10/2026" (still applies). */
export function wagePeriod(wage) {
    const from = wageFrom(wage);
    return wage?.endDate ? `${from} đến ${formatFullDate(wage.endDate)}` : from;
}

/** "1.200 yên/giờ · phụ cấp đêm 25% · đi lại 500 yên/ngày" (no transport part when 0). */
export function wageSummary(wage) {
    if (!wage) return "";
    const parts = [`${formatYen(wage.hourlyWageYen)}/giờ`, `phụ cấp đêm ${Math.trunc(Number(wage.nightPremiumPct) || 0)}%`];
    if (Number(wage.transportYenPerDay) > 0) parts.push(`đi lại ${formatYen(wage.transportYenPerDay)}/ngày`);
    return parts.join(" · ");
}

/** The wage of a place in its list: "Lương 1.200 yên/giờ" (+ "· mức mới từ 01/01/2027") or "Chưa có lương theo giờ". */
export function placeWageText(place) {
    if (!place?.wage) {
        return place?.nextWage ? `Lương ${formatYen(place.nextWage.hourlyWageYen)}/giờ ${wageFrom(place.nextWage).toLowerCase()}`
            : "Chưa có lương theo giờ";
    }
    const next = place.nextWage ? ` · mức mới ${wageFrom(place.nextWage).toLowerCase()}` : "";
    return `Lương ${formatYen(place.wage.hourlyWageYen)}/giờ${next}`;
}

/**
 * Problems of a wage form, in the server's words (contract §6.1): values { hourly, nightPct, transport } as typed.
 * `requireHourly` false (the optional group of a new place) lets an empty form through. → [[field, message]].
 */
export function wageProblems(values, { limits = WAGE_LIMITS, requireHourly = true } = {}) {
    const l = { ...WAGE_LIMITS, ...(limits ?? {}) };
    const problems = [];
    const hourly = parseYen(values?.hourly);
    const night = parseWhole(values?.nightPct);
    const transport = parseYen(values?.transport);
    const anything = hourly != null || (night != null && night !== DEFAULT_NIGHT_PCT) || (transport != null && transport !== 0);
    if (!requireHourly && hourly == null && !anything) return problems;
    if (hourly == null || Number.isNaN(hourly) || hourly < l.wageMin || hourly > l.wageMax) {
        problems.push(["hourlyWageYen", `Lương giờ từ ${formatNumber(l.wageMin)} đến ${formatNumber(l.wageMax)} yên.`]);
    }
    if (night != null && (Number.isNaN(night) || night < l.nightPctMin || night > l.nightPctMax)) {
        problems.push(["nightPremiumPct", `Phụ cấp đêm từ ${l.nightPctMin} đến ${l.nightPctMax}%.`]);
    }
    if (transport != null && (Number.isNaN(transport) || transport < 0 || transport > l.transportMax)) {
        problems.push(["transportYenPerDay", `Tiền đi lại từ 0 đến ${formatNumber(l.transportMax)} yên một ngày.`]);
    }
    return problems;
}

/** The API body of a wage form (no problems left): { hourlyWageYen, nightPremiumPct, transportYenPerDay }. */
export function wageBody(values) {
    const night = parseWhole(values?.nightPct);
    const transport = parseYen(values?.transport);
    return {
        hourlyWageYen: parseYen(values?.hourly),
        nightPremiumPct: night == null || Number.isNaN(night) ? DEFAULT_NIGHT_PCT : night,
        transportYenPerDay: transport == null || Number.isNaN(transport) ? 0 : transport
    };
}

/** 20000 → "20.000" (a count, no unit). */
export const formatNumber = (n) => formatYen(n).replace(/ yên$/, "");

// ---------------------------------------------------------------- pay records ("Bảng lương")

export const PAY_LIMITS = { grossMax: 2000000, noteMax: 200 };

/**
 * Problems of a pay-record form (contract §6.5): values { placeId, month ("yyyy-MM"), gross, transport, net, note }.
 * → [[field, message]].
 */
export function payRecordProblems(values, { limits = PAY_LIMITS } = {}) {
    const l = { ...PAY_LIMITS, ...(limits ?? {}) };
    const problems = [];
    if (!(Number(values?.placeId) > 0)) problems.push(["workPlaceId", "Hãy chọn nơi làm."]);
    if (!parseMonth(values?.month)) problems.push(["month", "Tháng không hợp lệ."]);
    const gross = parseYen(values?.gross);
    const grossOk = gross != null && !Number.isNaN(gross) && gross >= 0 && gross <= l.grossMax;
    if (!grossOk) problems.push(["grossYen", `Tổng lương từ 0 đến ${formatNumber(l.grossMax)} yên.`]);
    for (const [field, key] of [["transportYen", "transport"], ["netYen", "net"]]) {
        const value = parseYen(values?.[key]);
        if (value == null) continue;
        if (Number.isNaN(value)) problems.push([field, "Hãy nhập số tiền là số nguyên."]);
        else if (grossOk && value > gross) problems.push([field, "Không được lớn hơn tổng lương."]);
    }
    if (String(values?.note ?? "").trim().length > l.noteMax) problems.push(["note", `Ghi chú tối đa ${l.noteMax} ký tự.`]);
    return problems;
}

/** The API body of a pay-record form (no problems left). */
export function payRecordBody(values) {
    const note = String(values?.note ?? "").trim();
    return {
        workPlaceId: Number(values.placeId),
        month: values.month,
        grossYen: parseYen(values.gross),
        transportYen: parseYen(values.transport),
        netYen: parseYen(values.net),
        note: note || null
    };
}

/** "Cao hơn ước tính 2.000 yên", "Thấp hơn ước tính 1.500 yên", "Bằng ước tính"; "" without an estimate. */
export function differenceText(record) {
    const estimate = record?.estimate;
    if (!estimate) return "";
    const diff = Math.trunc(Number(record.differenceYen ?? (Number(record.grossYen) - Number(estimate.grossYen))) || 0);
    if (diff === 0) return "Bằng ước tính";
    return diff > 0 ? `Cao hơn ước tính ${formatYen(diff)}` : `Thấp hơn ước tính ${formatYen(-diff)}`;
}

/** The months a pay record of `year` may name, as select options: [{ value: "2026-01", label: "Tháng 1/2026" }…]. */
export function monthOptions(year) {
    const y = Math.trunc(Number(year));
    if (!Number.isFinite(y)) return [];
    return Array.from({ length: 12 }, (_, i) => {
        const value = `${y}-${String(i + 1).padStart(2, "0")}`;
        return { value, label: monthLabel(value, true) };
    });
}
