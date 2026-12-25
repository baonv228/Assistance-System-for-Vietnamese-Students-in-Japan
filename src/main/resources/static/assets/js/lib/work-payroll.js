// "Sổ làm thêm" (/work), the estimated monthly payslip after tax (contract
// docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §8): the wording of the server's slips (GET /payroll), the
// forms "Thuế và khấu trừ" of a workplace (GET|PUT /places/{id}/payroll) and "Thông tin thuế chung" (GET|PUT
// /tax-settings), and the deductions of a pay record (§6.4). No DOM; tested by Node (src/test/js/work-payroll.test.mjs).
// The browser never computes money: every amount and every sum is the server's, worded by lib/work-money.js; the forms
// only turn what the member types into whole numbers and back.
// Wording (§0.9, §7.5): the label of the estimated net is the server's text (`labels`); nothing here says what the member owes or is spared in tax.
import { formatNumber, formatYen, monthLabel, parseMonth, parseYen } from "./work-money.js";
import { formatFullDate, safeUrl, sourceHost } from "./work-view.js";

// ---------------------------------------------------------------- texts (§8)

export const TEXT = {
    section: "Bảng lương tháng (ước tính)",
    sectionIntro: "Ước tính từng bảng lương theo tháng nhận lương: tổng lương, thuế và các khoản khấu trừ, từ giờ làm,"
        + " bảng lương và thông tin thuế bạn khai.",
    placeDialog: "Thuế và khấu trừ",
    memberGroup: "Thông tin thuế chung",
    deductionsPart: "Các khoản khấu trừ trên bảng lương (không bắt buộc)",
    gross: "Tổng lương trước thuế",
    taxable: "Thu nhập chịu thuế",
    nonTaxable: "đã trừ tiền đi lại / khoản không chịu thuế: ",
    deductions: "CÁC KHOẢN KHẤU TRỪ",
    insurance: "Bảo hiểm",
    total: "Tổng khấu trừ",
    recorded: "theo bảng lương đã nhập",
    mixed: "một phần theo bảng lương đã nhập",
    belowFirstRow: "dưới dòng đầu của bảng thuế",
    emptyMonth: "Tháng này chưa có lương nào được trả.",
    separate: "Đóng riêng (không trừ vào lương)",
    netFallback: "Sau khấu trừ (ước tính)",
    openMember: "Mở Thông tin thuế chung",
    memberPrompt: "Bạn chưa khai Thông tin thuế chung (cư trú, thuế cư trú, bảo hiểm tự đóng).",
    reasons: "Chưa ước tính được vì:",
    sourceLabel: "Trả chung bảng lương với…",
    sourceNone: "Không, nơi này trả riêng",
    sourceNote: "Chọn khi nơi này được trả chung một bảng lương với nơi làm khác (cùng công ty).",
    sharedPrefix: "Dùng thông tin thuế của ",
    placeIntro: "Trả lời vài câu theo bảng lương (給与明細) gần nhất. Câu nào chưa rõ cứ để “Chưa biết”, khai sau cũng được.",
    payPeriod: "Bạn nhận lương bao lâu một lần?",
    payPeriodNote: "Lương tính theo giờ nhưng mỗi tháng nhận một lần thì vẫn chọn “Mỗi tháng một lần”.",
    payPeriodOther: "Senpai ơi chưa ước tính được thuế của lương nhận theo ngày hoặc theo tuần."
        + " Bạn không cần điền các phần dưới.",
    payMonthOffset: "Lương được trả vào tháng nào?",
    payMonthNote: "Ví dụ: làm tháng 11, nhận lương tháng 12 là “Tháng sau”.",
    column: "Bạn đã nộp tờ khai 扶養控除等申告書 cho nơi này chưa?",
    columnNote: "Nơi làm thường đưa tờ này cho bạn điền khi mới vào làm. Nếu bảng lương có ghi 甲 hoặc 乙 thì chọn theo đó.",
    columnMove: "Đổi: tờ khai nộp ở nơi này",
    columnHelpButton: "Giải thích cột 甲 và 乙",
    dependents: "Số người phụ thuộc trên tờ khai",
    dependentsNote: "Không ghi ai thì chọn 0.",
    workingStudent: "Trên tờ khai có đánh dấu ô 勤労学生 (sinh viên đi làm) không?",
    items: "Ngoài thuế thu nhập, bảng lương có trừ khoản nào nữa không?",
    itemsNote: "Xem phần 控除 trên bảng lương: thuế cư trú, bảo hiểm, tiền nhà, tiền ăn…",
    itemsPick: "Chọn “Có trừ” ở những khoản có trên bảng lương rồi nhập số tiền.",
    missing: "Còn chưa khai: ",
    monthlyYen: "Số tiền mỗi tháng",
    installmentYen: "Số tiền mỗi kỳ",
    unknown: "Chưa biết"
};

/** The "?" of "Cột thuế" (§8.2, word for word). */
export const COLUMN_HELP = "甲 (kō): bạn đã nộp tờ khai 扶養控除等申告書 cho nơi làm này. Mỗi người chỉ nộp tờ khai cho"
    + " một nơi. 乙 (otsu): các nơi làm còn lại; thuế bị trừ nhiều hơn, phần trừ dư có thể được trả lại khi tự khai thuế"
    + " (確定申告).";

/** The words of `labels` (§6.1), used only when an answer lacks them; never the label of the estimated net. */
export const STATE_WORDS = {
    NONE: "Không phát sinh", NOT_APPLICABLE: "Không áp dụng", UNKNOWN: "Chưa xác định", UNSUPPORTED: "Chưa hỗ trợ"
};
export const STATUS_WORDS = {
    COMPLETE: "Đủ thông tin", INCOMPLETE: "Chưa đủ thông tin", UNSUPPORTED: "Chưa hỗ trợ", NO_INCOME: "Không có thu nhập"
};
export const SEPARATE_WORDS = {
    SEPARATE: "Đóng riêng", PAYROLL: "Trừ qua lương", NONE: "Không phát sinh", DEFERRED: "Được miễn hoặc hoãn",
    NOT_APPLICABLE: "Không áp dụng", UNKNOWN: "Chưa xác định"
};

/** Labels of the 6 lines (§7.4), when an answer lacks a line. */
export const LINE_LABELS = {
    WITHHOLDING_TAX: "Thuế thu nhập khấu trừ tại nguồn",
    RESIDENT_TAX: "Thuế cư trú (住民税)",
    HEALTH_INSURANCE: "Bảo hiểm y tế (健康保険)",
    PENSION_INSURANCE: "Bảo hiểm hưu trí (厚生年金)",
    EMPLOYMENT_INSURANCE: "Bảo hiểm thất nghiệp (雇用保険)",
    OTHER: "Các khoản khấu trừ khác"
};

/** The server's words (`labels` of GET /payroll) over the fallbacks above. */
export function labelsOf(view) {
    const labels = view?.labels ?? {};
    return {
        netEstimate: typeof labels.netEstimate === "string" && labels.netEstimate.trim() ? labels.netEstimate : TEXT.netFallback,
        states: { ...STATE_WORDS, ...(labels.states ?? {}) },
        statuses: { ...STATUS_WORDS, ...(labels.statuses ?? {}) },
        separateStates: { ...SEPARATE_WORDS, ...(labels.separateStates ?? {}) }
    };
}

/** The word of a line state that has no amount ("Không phát sinh"…); "" for AMOUNT and unknown states. */
export function stateWord(state, labels = labelsOf(null)) {
    if (state === "AMOUNT") return "";
    return labels.states?.[state] ?? STATE_WORDS[state] ?? "";
}

const STATUS_TONES = { COMPLETE: "ok", INCOMPLETE: "warn", UNSUPPORTED: "lan", NO_INCOME: "" };
const STATE_TONES = { AMOUNT: "amount", NONE: "none", NOT_APPLICABLE: "na", UNKNOWN: "unknown", UNSUPPORTED: "unsupported" };
const SOURCE_NOTES = { RECORDED: TEXT.recorded, SETTINGS: "theo khai báo của nơi làm", MEMBER: "theo Thông tin thuế chung" };

// ---------------------------------------------------------------- months

/** "2027-01" → "01/2027" (the fix button "Sửa bảng lương tháng {MM/yyyy}"). */
export function monthSlash(value) {
    const p = parseMonth(value);
    return p ? `${String(p.month).padStart(2, "0")}/${p.year}` : "";
}

/** The pay month shown first: this month (Japan) when it is in `year`, else January (§8.1). */
export function defaultPayMonth(year, today) {
    const y = Math.trunc(Number(year));
    const now = String(today ?? "");
    if (/^\d{4}-\d{2}/.test(now) && Number(now.slice(0, 4)) === y && parseMonth(now.slice(0, 7))) return now.slice(0, 7);
    return `${y}-01`;
}

/** The month `step` months away from `value`, or null when it leaves that year (the year has its own buttons). */
export function stepPayMonth(value, step) {
    const p = parseMonth(value);
    if (!p) return null;
    const m = p.month + Math.trunc(Number(step) || 0);
    if (m < 1 || m > 12) return null;
    return `${p.year}-${String(m).padStart(2, "0")}`;
}

/** The 12 month buttons of a year: { value, short "T3", label "Tháng 3/2026", srLabel (+ ", 2 bảng lương"), count, marked }. */
export function payMonths(view, year = view?.year) {
    const y = Math.trunc(Number(year));
    if (!Number.isFinite(y)) return [];
    return Array.from({ length: 12 }, (_, i) => {
        const value = `${y}-${String(i + 1).padStart(2, "0")}`;
        const count = payMonthOf(view, value)?.slips?.length ?? 0;
        const label = monthLabel(value, true);
        return { value, short: `T${i + 1}`, label, srLabel: count > 0 ? `${label}, ${count} bảng lương` : label, count, marked: count > 0 };
    });
}

/** The month of the answer whose payMonth is `value`, or null. */
export function payMonthOf(view, value) {
    return (view?.months ?? []).find((m) => m?.payMonth === value) ?? null;
}

/** The months a pay record of `year` may name, plus `extra` (a work month of another year a fix button opens). */
export function payRecordMonthChoices(year, extra = null) {
    const y = Math.trunc(Number(year));
    const months = Number.isFinite(y)
        ? Array.from({ length: 12 }, (_, i) => `${y}-${String(i + 1).padStart(2, "0")}`) : [];
    if (parseMonth(extra) && !months.includes(extra)) months.push(extra);
    return months.sort().map((value) => ({ value, label: monthLabel(value, true) }));
}

// ---------------------------------------------------------------- one slip

/** "Bảng thuế năm 2026 · 令和8年分 源泉徴収税額表 月額表" with its official link, or the line saying there is none. */
export function datasetLine(month) {
    const d = month?.dataset;
    if (!d) {
        const year = month?.taxYear ?? parseMonth(month?.payMonth)?.year ?? "";
        return { text: `Chưa có bảng thuế năm ${year}`, url: null, host: "", checked: "" };
    }
    const url = safeUrl(d.sourceUrl);
    return {
        text: [`Bảng thuế năm ${d.taxYear}`, d.titleJa].filter(Boolean).join(" · "),
        url,
        host: url ? sourceHost(url) : "",
        checked: d.verifiedOn ? `Đối chiếu ngày ${formatFullDate(d.verifiedOn)}` : ""
    };
}

/** "tra dòng 149.000–151.000 yên, cột 甲 0 người", "dưới dòng đầu của bảng thuế, cột 乙", or "". */
export function withholdingRowText(withholding, settings) {
    if (!withholding) return "";
    const column = settings?.withholdingColumn;
    const count = settings?.count;
    const columnText = column === "KOU" ? (Number.isInteger(count) ? `cột 甲 ${count} người` : "cột 甲")
        : column === "OTSU" ? "cột 乙" : "";
    let where = "";
    if (withholding.rule === "ROW" && withholding.rowLower != null && withholding.rowUpper != null) {
        where = `tra dòng ${formatNumber(withholding.rowLower)}–${formatNumber(withholding.rowUpper)} yên`;
    } else if (withholding.rule === "BELOW_FIRST_ROW") {
        where = TEXT.belowFirstRow;
    }
    if (!where) return "";
    return columnText ? `${where}, ${columnText}` : where;
}

/** A deduction line: { code, label, text (yen or the state word), tone, amount, sub (where the figure comes from) }. */
export function lineView(line, labels = labelsOf(null)) {
    const code = line?.code ?? "";
    const state = line?.state ?? "UNKNOWN";
    const amount = (state === "AMOUNT") && line?.yen != null;
    return {
        code,
        label: line?.label || LINE_LABELS[code] || "",
        text: amount ? formatYen(line.yen) : (stateWord(state, labels) || stateWord("UNKNOWN", labels)),
        tone: STATE_TONES[state] ?? "unknown",
        amount,
        sub: SOURCE_NOTES[line?.source] ?? ""
    };
}

/** Which field of the place form or the tax group a reason or warning is about (focus on opening). */
export const FIX_FOCUS = {
    RESIDENCY_UNKNOWN: "residency", NON_RESIDENT: "residency",
    PAY_PERIOD_UNKNOWN: "payPeriod", PAY_PERIOD_OTHER: "payPeriod", PAY_MONTH_ASSUMED: "payMonthOffset",
    COLUMN_UNKNOWN: "withholdingColumn", MULTIPLE_KOU: "withholdingColumn",
    DEPENDENTS_UNKNOWN: "dependents", TOO_MANY_DEPENDENTS: "dependents", WORKING_STUDENT_UNKNOWN: "workingStudent",
    RESIDENT_TAX_UNKNOWN: "residentTax", HEALTH_INSURANCE_UNKNOWN: "healthInsurance",
    PENSION_INSURANCE_UNKNOWN: "pensionInsurance", EMPLOYMENT_INSURANCE_UNKNOWN: "employmentInsurance",
    OTHER_DEDUCTION_UNKNOWN: "otherDeduction"
};

/**
 * The button of a reason or warning (§8.1, §11.16): MEMBER_SETTINGS → "Mở Thông tin thuế chung"; PLACE_PAYROLL → the
 * source place's form "Khai thông tin thuế của {nơi}"; PAY_RECORD → "Sửa bảng lương tháng {MM/yyyy}" of (source place,
 * last work month). null without a fix.
 */
export function fixAction(message, slip) {
    const code = message?.code ?? "";
    switch (message?.fix) {
        case "MEMBER_SETTINGS":
            return { kind: "member", text: TEXT.openMember, icon: "tune", placeId: null, month: null, focus: FIX_FOCUS[code] ?? "" };
        case "PLACE_PAYROLL": {
            if (!(Number(slip?.sourcePlaceId) > 0)) return null;
            return {
                kind: "place",
                text: `${code === "MULTIPLE_KOU" ? "Tờ khai nộp ở" : "Khai thông tin thuế của"} ${slip.sourceName ?? ""}`, icon: "receipt_long",
                placeId: Number(slip.sourcePlaceId), month: null, focus: FIX_FOCUS[code] ?? ""
            };
        }
        case "PAY_RECORD": {
            const months = (slip?.workMonths ?? []).filter((m) => parseMonth(m));
            const month = months.length ? [...months].sort().pop() : null;
            if (!month || !(Number(slip?.sourcePlaceId) > 0)) return null;
            return {
                kind: "payRecord", text: `Sửa bảng lương tháng ${monthSlash(month)}`, icon: "edit",
                placeId: Number(slip.sourcePlaceId), month, focus: ""
            };
        }
        default:
            return null;
    }
}

/** The form a fix opens: "member" (the tax group), "place-<id>" or "payRecord-<id>-<yyyy-MM>"; "" without a fix. */
export function fixTarget(action) {
    if (!action) return "";
    if (action.kind === "member") return "member";
    return [action.kind, action.placeId ?? "", action.month ?? ""].filter((part) => part !== "").join("-");
}

/**
 * The reasons and warnings of one card with their fix buttons grouped (lead request 22/12/2026): every reason is a
 * plain line; after the list comes one button per form to open, in order of first appearance, focusing the field of
 * the first reason that led to it; a warning keeps its own button only when no button of the card opens that form.
 * Button keys come from the form, so the focus finds the same button again after the payroll is reloaded.
 */
export function groupFixes(slip, key = "") {
    const seen = new Set();
    const fixes = [];
    const reasons = (slip?.reasons ?? []).map((r, i) => {
        const action = fixAction(r, slip);
        const target = fixTarget(action);
        if (target && !seen.has(target)) {
            seen.add(target);
            fixes.push({ key: `${key}-fix-${target}`, target, action });
        }
        return { key: `${key}-r${i}`, code: r?.code ?? "", message: r?.message ?? "" };
    });
    const warnings = (slip?.warnings ?? []).map((w, i) => {
        let action = fixAction(w, slip);
        const target = fixTarget(action);
        if (seen.has(target)) action = null;
        else if (target) seen.add(target);
        return { key: `${key}-w${i}`, code: w?.code ?? "", message: w?.message ?? "", action };
    });
    return { reasons, fixes, warnings };
}

const LINE_CODES = ["WITHHOLDING_TAX", "RESIDENT_TAX", "HEALTH_INSURANCE", "PENSION_INSURANCE", "EMPLOYMENT_INSURANCE", "OTHER"];

/** "Theo bảng lương bạn nhập: tổng N yên, sau khấu trừ (差引支給額) M yên, thuế đã trừ T yên"; a null figure drops its part. */
export function recordedText(recorded) {
    if (!recorded) return "";
    const parts = [];
    if (recorded.grossYen != null) parts.push(`tổng ${formatYen(recorded.grossYen)}`);
    if (recorded.netYen != null) parts.push(`sau khấu trừ (差引支給額) ${formatYen(recorded.netYen)}`);
    if (recorded.incomeTaxYen != null) parts.push(`thuế đã trừ ${formatYen(recorded.incomeTaxYen)}`);
    return parts.length ? `Theo bảng lương bạn nhập: ${parts.join(", ")}` : "";
}

/** Everything a payslip card shows, in the order of §8.1, as plain text (the page escapes it). */
export function slipModel(slip, month, labels = labelsOf(null)) {
    const s = slip ?? {};
    const lines = Object.fromEntries(LINE_CODES.map((code) => {
        const line = (s.lines ?? []).find((l) => l?.code === code) ?? { code, state: "UNKNOWN" };
        return [code, lineView(line, labels)];
    }));
    const taxLine = { ...lines.WITHHOLDING_TAX };
    taxLine.label = (s.lines ?? []).find((l) => l?.code === "WITHHOLDING_TAX")?.label || s.withholding?.label
        || LINE_LABELS.WITHHOLDING_TAX;
    const rowText = withholdingRowText(s.withholding, s.settings);
    if (rowText) taxLine.sub = rowText;
    const sourceId = s.sourcePlaceId;
    const key = `${month?.payMonth ?? ""}-${sourceId ?? ""}`;
    const grouped = groupFixes(s, key);
    const others = (s.places ?? []).filter((p) => p && p.id !== sourceId).map((p) => p.name ?? "");
    const work = (s.workMonths ?? []).map((m) => monthLabel(m, true).toLowerCase()).filter(Boolean);
    const pay = monthLabel(month?.payMonth, true).toLowerCase();
    const netKnown = s.netEstimateYen != null;
    const status = s.status ?? "INCOMPLETE";
    return {
        key,
        title: s.sourceName ?? "",
        othersText: others.length ? `Cùng bảng lương: ${others.join(", ")}` : "",
        whenText: [pay ? `Trả lương ${pay}` : "", work.length ? `Lương làm ${work.join(", ")}` : ""].filter(Boolean).join(" · "),
        dataset: datasetLine(month),
        status,
        statusWord: labels.statuses?.[status] ?? STATUS_WORDS[status] ?? "",
        statusTone: STATUS_TONES[status] ?? "",
        gross: formatYen(s.grossYen),
        basisText: s.basis === "RECORDED" ? TEXT.recorded : s.basis === "MIXED" ? TEXT.mixed : "",
        taxable: formatYen(s.taxableYen),
        nonTaxableText: Number(s.nonTaxableYen) > 0 ? `${TEXT.nonTaxable}${formatYen(s.nonTaxableYen)}` : "",
        tax: taxLine,
        resident: lines.RESIDENT_TAX,
        insurance: [lines.HEALTH_INSURANCE, lines.PENSION_INSURANCE, lines.EMPLOYMENT_INSURANCE],
        other: lines.OTHER,
        total: s.totalDeductionsYen == null ? "—" : formatYen(s.totalDeductionsYen),
        netLabel: labels.netEstimate,
        net: netKnown ? formatYen(s.netEstimateYen) : "—",
        netKnown,
        reasons: grouped.reasons,
        fixes: grouped.fixes,
        recordedText: recordedText(s.recorded),
        warnings: grouped.warnings
    };
}

/** The month total (§8.1): only with ≥ 2 slips; the server's sums, "—" where it sends none. */
export function summaryView(summary, labels = labelsOf(null), payMonth = null) {
    if (!summary || !(Number(summary.slipCount) >= 2)) return null;
    const yen = (value) => (value == null ? "—" : formatYen(value));
    const count = Number(summary.slipCount);
    return {
        count,
        title: [`Cả tháng ${monthSlash(payMonth)}`.trim(), `${count} bảng lương`].join(": "),
        statusWord: labels.statuses?.[summary.status] ?? STATUS_WORDS[summary.status] ?? "",
        gross: formatYen(summary.grossYen),
        deductions: yen(summary.deductionsYen),
        netLabel: labels.netEstimate,
        net: yen(summary.netEstimateYen),
        recordedNet: summary.recordedNetYen == null ? ""
            : `Sau khấu trừ (差引支給額) theo bảng lương bạn nhập: ${formatYen(summary.recordedNetYen)}`
    };
}

const PER_WORDS = { MONTH: "mỗi tháng", INSTALLMENT: "mỗi kỳ" };

/** One "Đóng riêng" item: { code, label, word, amount ("9.000 yên mỗi kỳ" or ""), tone }. */
export function separateView(item, labels = labelsOf(null)) {
    const state = item?.state ?? "UNKNOWN";
    const per = PER_WORDS[item?.per] ?? "";
    return {
        code: item?.code ?? "",
        label: item?.label ?? "",
        word: labels.separateStates?.[state] ?? SEPARATE_WORDS[state] ?? "",
        amount: item?.yen == null ? "" : [formatYen(item.yen), per].filter(Boolean).join(" "),
        tone: state === "UNKNOWN" ? "warn" : ""
    };
}

// ---------------------------------------------------------------- "Thuế và khấu trừ" of a workplace (§6.2, §8.2)

export const PAY_PERIODS = [["MONTHLY", "Mỗi tháng một lần"], ["OTHER", "Theo ngày hoặc theo tuần"], ["", TEXT.unknown]];
export const PAY_MONTH_OFFSETS = [["0", "Trong tháng làm"], ["1", "Tháng sau"], ["2", "2 tháng sau"], ["", TEXT.unknown]];
export const COLUMNS = [["KOU", "Đã nộp (cột 甲)"], ["OTSU", "Chưa, hoặc đã nộp cho nơi khác (cột 乙)"], ["", TEXT.unknown]];
export const DEPENDENT_OPTIONS = [["", TEXT.unknown], ...Array.from({ length: 8 }, (_, i) => [String(i), String(i)])];
export const YES_NO = [["true", "Có"], ["false", "Không"], ["", TEXT.unknown]];
export const ITEM_MODES = [["DEDUCTED", "Có trừ"], ["NOT_APPLICABLE", "Không trừ"], ["", TEXT.unknown]];
/** The one question before the five items: "NO" answers them all at once, "YES" shows them. */
export const ITEMS_ANY = [["NO", "Không trừ gì thêm"], ["YES", "Có"], ["", TEXT.unknown]];
export const PLACE_ITEMS = [
    { key: "residentTax", label: "Thuế cư trú (住民税)", short: "thuế cư trú" },
    { key: "healthInsurance", label: "Bảo hiểm y tế (健康保険)", short: "bảo hiểm y tế" },
    { key: "pensionInsurance", label: "Bảo hiểm hưu trí (厚生年金)", short: "bảo hiểm hưu trí" },
    { key: "employmentInsurance", label: "Bảo hiểm thất nghiệp (雇用保険)", short: "bảo hiểm thất nghiệp" },
    { key: "otherDeduction", label: "Khoản khác (tiền nhà, tiền ăn…)", short: "khoản khác" }
];
export const PLACE_YEN_MAX = 1000000;

const text = (value) => (value == null ? "" : String(value));
/** The value of a choice when it is one of `options`, else "" ("Chưa biết": stored values out of range read so, §11.10). */
const choice = (value, options) => (options.some(([v]) => v !== "" && v === text(value)) ? text(value) : "");
const wholeOrNull = (value) => {
    const raw = text(value).trim();
    return /^\d{1,9}$/.test(raw) ? Number(raw) : null;
};

/** GET /places/{id}/payroll `settings` → the form's values (strings, "" = "Chưa biết"); never-saved = all "". */
export function placeFormOf(settings) {
    const s = settings ?? {};
    const items = {};
    for (const { key } of PLACE_ITEMS) {
        const mode = choice(s[key]?.mode, ITEM_MODES);
        items[key] = { mode, yen: mode === "DEDUCTED" && s[key]?.monthlyYen != null ? text(s[key].monthlyYen) : "" };
    }
    return {
        paySourcePlaceId: Number.isInteger(s.paySourcePlaceId) && s.paySourcePlaceId > 0 ? String(s.paySourcePlaceId) : "",
        payPeriod: choice(s.payPeriod, PAY_PERIODS),
        payMonthOffset: choice(s.payMonthOffset, PAY_MONTH_OFFSETS),
        withholdingColumn: choice(s.withholdingColumn, COLUMNS),
        dependents: choice(s.dependents, DEPENDENT_OPTIONS),
        workingStudent: choice(s.workingStudent, YES_NO),
        items
    };
}

/**
 * The form as the dialog opens it (user request 22/12/2026): the stored values, and for a place never saved "Mỗi tháng
 * một lần" already picked, as nearly every part-time job pays so; the member sees it and saves it.
 */
export function openingPlaceForm(settings) {
    const form = placeFormOf(settings);
    const blank = !form.paySourcePlaceId && !form.payPeriod && !form.payMonthOffset && !form.withholdingColumn
        && !form.dependents && !form.workingStudent && itemsAnyOf(form.items) === "";
    return blank ? { ...form, payPeriod: "MONTHLY" } : form;
}

/** The answer of "…có trừ khoản nào nữa không?" the five items stand for: all "Không trừ" NO, none declared "", else YES. */
export function itemsAnyOf(items) {
    const modes = PLACE_ITEMS.map(({ key }) => items?.[key]?.mode ?? "");
    if (modes.every((mode) => mode === "NOT_APPLICABLE")) return "NO";
    return modes.every((mode) => mode === "") ? "" : "YES";
}

/** The five items to save: the rows' own under YES; under NO "Không trừ" and under "Chưa biết" nothing, for every one. */
export function itemsFor(any, rows) {
    if (any === "YES") return rows;
    const mode = any === "NO" ? "NOT_APPLICABLE" : "";
    return Object.fromEntries(PLACE_ITEMS.map(({ key }) => [key, { mode, yen: "" }]));
}

/** "Còn chưa khai: …" under the form: what the estimate still lacks from this place; "" when nothing, or nothing helps. */
export function missingLine(form) {
    if (wholeOrNull(form?.paySourcePlaceId) != null || form?.payPeriod === "OTHER") return "";
    const missing = [];
    if (!form?.payPeriod) missing.push("cách nhận lương");
    if (!form?.payMonthOffset) missing.push("tháng trả lương");
    if (!form?.withholdingColumn) missing.push("tờ khai 扶養控除等申告書");
    if (form?.withholdingColumn === "KOU") {
        if (!form.dependents) missing.push("số người phụ thuộc");
        if (!form.workingStudent) missing.push("ô 勤労学生");
    }
    if (itemsAnyOf(form?.items) === "") missing.push("các khoản trừ khác");
    else PLACE_ITEMS.forEach(({ key, short }) => { if (!form?.items?.[key]?.mode) missing.push(short); });
    return missing.length ? `${TEXT.missing}${missing.join(", ")}.` : "";
}

/**
 * The PUT body (the whole §4.1 object, items always objects, §11.30). While "Trả chung bảng lương với…" names a place,
 * the other groups are sent as they were loaded (`loaded`, §11.14), whatever the hidden fields hold.
 */
export function placePayrollBody(form, loaded = null) {
    const source = wholeOrNull(form?.paySourcePlaceId);
    if (source != null && loaded) return { ...placePayrollBody(placeFormOf(loaded)), paySourcePlaceId: source };
    const f = form ?? {};
    const body = {
        paySourcePlaceId: source,
        payPeriod: f.payPeriod || null,
        payMonthOffset: wholeOrNull(f.payMonthOffset),
        withholdingColumn: f.withholdingColumn || null,
        dependents: wholeOrNull(f.dependents),
        workingStudent: f.workingStudent === "true" ? true : f.workingStudent === "false" ? false : null
    };
    for (const { key } of PLACE_ITEMS) {
        const mode = f.items?.[key]?.mode || null;
        const yen = mode === "DEDUCTED" ? parseYen(f.items[key].yen) : null;
        body[key] = { mode, monthlyYen: Number.isFinite(yen) ? yen : null };
    }
    return body;
}

/** Problems of the place form, in the server's words (§6.2) → [[field, message]]; none while it shares a payslip. */
export function placePayrollProblems(form) {
    if (wholeOrNull(form?.paySourcePlaceId) != null) return [];
    const problems = [];
    for (const { key } of PLACE_ITEMS) {
        const item = form?.items?.[key];
        if (item?.mode !== "DEDUCTED") continue;
        const yen = parseYen(item.yen);
        if (yen == null) problems.push([`${key}.monthlyYen`, "Hãy nhập số tiền trừ mỗi tháng."]);
        else if (Number.isNaN(yen) || yen > PLACE_YEN_MAX) {
            problems.push([`${key}.monthlyYen`, "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên."]);
        }
    }
    return problems;
}

/** "Dùng thông tin thuế của X." for the place the form shares a payslip with. */
export function sharedLine(sourceId, options = []) {
    const id = wholeOrNull(sourceId);
    if (id == null) return "";
    const place = (options ?? []).find((o) => o?.id === id);
    return `${TEXT.sharedPrefix}${place?.name ?? `#${id}`}.`;
}

/** The hint under 甲 when other payslips of the member also use 甲 (`otherKouSources`, V-03). */
export function kouHint(others = []) {
    const names = (others ?? []).map((o) => o?.name).filter(Boolean);
    if (!names.length) return "";
    return `Bạn cũng chọn cột 甲 ở: ${names.join(", ")}. Tờ khai 扶養控除等申告書 chỉ nộp cho một nơi; các nơi còn lại dùng cột 乙.`;
}

const namesOf = (places) => (places ?? []).map((o) => o?.name).filter(Boolean).join(", ");

/**
 * The 扶養控除等申告書 goes to one place only (user request 22/12/2026): once another active place holds it
 * (`activeKouSources`) and this one does not, the question is folded into this line and the place takes 乙.
 */
export function columnFolded(settings, active = []) {
    return Boolean(namesOf(active)) && settings?.withholdingColumn !== "KOU";
}

export function columnFoldedLine(active = []) {
    return `Bạn đã nộp tờ khai ở ${namesOf(active)}, nên nơi này tính theo cột 乙.`;
}

/** What saving 甲 here does to the places that hold it now; "" when there is none. */
export function soleKouHint(active = []) {
    const names = namesOf(active);
    return names ? `Tờ khai chỉ nộp cho một nơi: khi bạn lưu, ${names} sẽ chuyển sang cột 乙.` : "";
}

/** True when the save moves the other active places to 乙 (the PUT's `soleKou`). */
export function movesKou(form, active = []) {
    return wholeOrNull(form?.paySourcePlaceId) == null && form?.withholdingColumn === "KOU" && Boolean(namesOf(active));
}

/** The note under "Trả chung bảng lương với…" when other places are paid on this one's payslip (`sharedBy`). */
export function sharedByLine(sharedBy = []) {
    const names = (sharedBy ?? []).map((o) => o?.name).filter(Boolean);
    return names.length ? `Nơi làm này đang là nguồn trả lương chung của: ${names.join(", ")}.` : "";
}

// ---------------------------------------------------------------- "Thông tin thuế chung" (§6.3, §8.3)

export const TAX_GROUPS = [
    {
        key: "residency", statusField: "residency", label: "Tình trạng cư trú",
        options: [["RESIDENT", "Ở Nhật từ 1 năm trở lên"], ["NON_RESIDENT", "Dưới 1 năm"], ["", TEXT.unknown]],
        note: "Senpai ơi chỉ ước tính thuế cho người cư trú (ở Nhật từ 1 năm trở lên)."
    },
    {
        key: "residentTax", statusField: "residentTax.status", label: "Thuế cư trú (住民税)",
        options: [["NOT_YET", "Chưa phát sinh"], ["PAYROLL", "Trừ qua lương"], ["SEPARATE", "Tự nộp riêng"], ["", TEXT.unknown]],
        yenWhen: "SEPARATE", yenField: "separateYen", yenLabel: TEXT.installmentYen, yenMax: 1000000,
        yenMessage: "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên.",
        note: "Xem giấy báo thuế cư trú hoặc bảng lương: khoản này trừ qua lương ở nơi làm, hay bạn tự nộp theo từng kỳ."
    },
    {
        key: "nationalHealthInsurance", statusField: "nationalHealthInsurance.status",
        label: "Bảo hiểm y tế quốc dân (国民健康保険)",
        options: [["PAID_SEPARATELY", "Đóng riêng"], ["EXEMPTED_OR_DEFERRED", "Được miễn hoặc hoãn"], ["NOT_APPLICABLE", "Không áp dụng"], ["", TEXT.unknown]],
        yenWhen: "PAID_SEPARATELY", yenField: "monthlyYen", yenLabel: TEXT.monthlyYen, yenMax: 200000,
        yenMessage: "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên.",
        note: "国民健康保険: chọn “Không áp dụng” khi bạn không tham gia bảo hiểm này."
    },
    {
        key: "nationalPension", statusField: "nationalPension.status", label: "Lương hưu quốc dân (国民年金)",
        options: [["PAID_SEPARATELY", "Đóng riêng"], ["EXEMPTED_OR_DEFERRED", "Được miễn hoặc hoãn"], ["NOT_APPLICABLE", "Không áp dụng"], ["", TEXT.unknown]],
        yenWhen: "PAID_SEPARATELY", yenField: "monthlyYen", yenLabel: TEXT.monthlyYen, yenMax: 200000,
        yenMessage: "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên.",
        note: "国民年金: chỉ chọn “Được miễn hoặc hoãn” khi bạn đã được duyệt 学生納付特例."
    }
];

/** GET /tax-settings `settings` → { residency, residentTax: { status, yen }, nationalHealthInsurance…, nationalPension… }. */
export function taxFormOf(settings) {
    const s = settings ?? {};
    const form = {};
    for (const g of TAX_GROUPS) {
        if (g.key === "residency") {
            form.residency = choice(s.residency, g.options);
            continue;
        }
        const status = choice(s[g.key]?.status, g.options);
        const yen = s[g.key]?.[g.yenField];
        form[g.key] = { status, yen: status === g.yenWhen && yen != null ? text(yen) : "" };
    }
    return form;
}

/** The PUT body (the whole §4.2 object, every key present); an amount only with SEPARATE / PAID_SEPARATELY. */
export function taxSettingsBody(form) {
    const body = { residency: form?.residency || null };
    for (const g of TAX_GROUPS) {
        if (g.key === "residency") continue;
        const status = form?.[g.key]?.status || null;
        const yen = status === g.yenWhen ? parseYen(form[g.key].yen) : null;
        body[g.key] = { status, [g.yenField]: Number.isFinite(yen) ? yen : null };
    }
    return body;
}

/** Problems of the tax group (§6.3; amounts are optional) → [[field, message]]. */
export function taxSettingsProblems(form) {
    const problems = [];
    for (const g of TAX_GROUPS) {
        if (g.key === "residency" || form?.[g.key]?.status !== g.yenWhen) continue;
        const yen = parseYen(form[g.key].yen);
        if (yen != null && (Number.isNaN(yen) || yen > g.yenMax)) problems.push([`${g.key}.${g.yenField}`, g.yenMessage]);
    }
    return problems;
}

// ---------------------------------------------------------------- deductions of a pay record (§6.4, §8.4)

export const DEDUCTION_FIELDS = [
    { key: "incomeTaxYen", label: "Thuế thu nhập đã trừ (所得税)" },
    { key: "residentTaxYen", label: "Thuế cư trú (住民税)" },
    { key: "healthInsuranceYen", label: "Bảo hiểm y tế (健康保険)" },
    { key: "pensionYen", label: "Bảo hiểm hưu trí (厚生年金)" },
    { key: "employmentInsuranceYen", label: "Bảo hiểm thất nghiệp (雇用保険)" },
    { key: "otherYen", label: "Khoản khấu trừ khác" },
    { key: "nontaxableOtherYen", label: "Khoản không chịu thuế khác (ngoài tiền đi lại)" }
];
export const DEDUCTION_MAX = 2000000;

/** A record's `deductions` → the boxes' texts ("" for null). */
export function deductionsFormOf(deductions) {
    return Object.fromEntries(DEDUCTION_FIELDS.map(({ key }) => [key, deductions?.[key] == null ? "" : text(deductions[key])]));
}

/** True when a record holds at least one deduction (its part opens by itself). */
export function hasDeductions(deductions) {
    return DEDUCTION_FIELDS.some(({ key }) => deductions?.[key] != null);
}

/** Each box: empty, or a whole number 0 … 2,000,000 (§6.4). The sums are the server's rules (§11.16). */
export function deductionsProblems(values) {
    const problems = [];
    for (const { key } of DEDUCTION_FIELDS) {
        const yen = parseYen(values?.[key]);
        if (yen != null && (Number.isNaN(yen) || yen > DEDUCTION_MAX)) {
            problems.push([`deductions.${key}`, "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên."]);
        }
    }
    return problems;
}

/**
 * `deductions` of the request: undefined (no key) while the part was not touched, so an edit keeps what is stored;
 * null when it was touched and every box is empty (clears them); else every field, null where empty.
 */
export function deductionsBody(values, touched) {
    if (!touched) return undefined;
    const body = Object.fromEntries(DEDUCTION_FIELDS.map(({ key }) => {
        const yen = parseYen(values?.[key]);
        return [key, Number.isFinite(yen) ? yen : null];
    }));
    return Object.values(body).every((v) => v == null) ? null : body;
}

/** The pay-record body with `deductions` only when there is something to say about it. */
export function withDeductions(body, deductions) {
    return deductions === undefined ? body : { ...body, deductions };
}
