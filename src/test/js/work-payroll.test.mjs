// "Sổ làm thêm", the estimated monthly payslips after tax (contract docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md
// §8): lib/work-payroll.js (state words and their fallbacks, the row of the tax table, which form a reason opens, the
// card model, the request bodies of "Thuế và khấu trừ", "Thông tin thuế chung" and the payslip deductions) and scans of
// the front files of the feature: the §8 texts word for word, no forbidden or tax wording, API text only through esc(),
// and no money computed in the browser.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const P = await import("../../main/resources/static/assets/js/lib/work-payroll.js");

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const STATIC = "../../main/resources/static/";
const LIB = read(`${STATIC}assets/js/lib/work-payroll.js`);
const PAGE = read(`${STATIC}assets/js/pages/work-payroll.js`);
const HTML = read(`${STATIC}pages/work.html`);
const WORK_WARNINGS = read("../../main/java/com/sep490/vsa/feature/work/rules/WorkWarnings.java");

/** The answer's `labels` as the contract (§6.1) gives them, with the server's own net label. */
const LABELS = {
    netEstimate: "NET-LABEL-FROM-SERVER",
    states: { NONE: "Không phát sinh", NOT_APPLICABLE: "Không áp dụng", UNKNOWN: "Chưa xác định", UNSUPPORTED: "Chưa hỗ trợ" },
    statuses: { COMPLETE: "Đủ thông tin", INCOMPLETE: "Chưa đủ thông tin", UNSUPPORTED: "Chưa hỗ trợ", NO_INCOME: "Không có thu nhập" },
    separateStates: {
        SEPARATE: "Đóng riêng", PAYROLL: "Trừ qua lương", NONE: "Không phát sinh", DEFERRED: "Được miễn hoặc hoãn",
        NOT_APPLICABLE: "Không áp dụng", UNKNOWN: "Chưa xác định"
    }
};

const line = (code, state, yen = null, source = null, label = undefined) => ({ code, label, state, yen, source });

/** A payslip as GET /payroll sends it (§5). */
function slip(overrides = {}) {
    return {
        sourcePlaceId: 7,
        sourceName: "Lawson Ueno",
        places: [{ id: 7, name: "Lawson Ueno" }, { id: 9, name: "Lawson Okachimachi" }],
        workMonths: ["2026-11"],
        basis: "ESTIMATE",
        status: "COMPLETE",
        reasons: [],
        settings: { residency: "RESIDENT", payPeriod: "MONTHLY", payMonthOffset: 1, payMonthAssumed: false,
            withholdingColumn: "KOU", dependents: 0, workingStudent: false, count: 0 },
        grossYen: 150000,
        transportYen: 0,
        nonTaxableYen: 0,
        taxableYen: 150000,
        socialInsuranceYen: 0,
        withholdingBaseYen: 150000,
        withholding: { state: "AMOUNT", yen: 2420, rowLower: 149000, rowUpper: 151000, rule: "ROW", label: "Thuế thu nhập khấu trừ tại nguồn (源泉所得税)" },
        lines: [
            line("WITHHOLDING_TAX", "AMOUNT", 2420, "TABLE", "Thuế thu nhập khấu trừ tại nguồn (源泉所得税)"),
            line("RESIDENT_TAX", "NONE", null, "MEMBER", "Thuế cư trú (住民税)"),
            line("HEALTH_INSURANCE", "NOT_APPLICABLE", null, "SETTINGS", "Bảo hiểm y tế (健康保険)"),
            line("PENSION_INSURANCE", "NOT_APPLICABLE", null, "SETTINGS", "Bảo hiểm hưu trí (厚生年金)"),
            line("EMPLOYMENT_INSURANCE", "AMOUNT", 750, "SETTINGS", "Bảo hiểm thất nghiệp (雇用保険)"),
            line("OTHER", "NONE", null, "SETTINGS", "Các khoản khấu trừ khác")
        ],
        totalDeductionsYen: 3170,
        netEstimateYen: 146830,
        recorded: null,
        warnings: [],
        ...overrides
    };
}

const MONTH = { payMonth: "2026-12", taxYear: 2026, dataset: { taxYear: 2026, version: "R8", titleJa: "令和8年分 源泉徴収税額表 月額表",
    labelVi: "Bảng thuế", sourceUrl: "https://www.nta.go.jp/x.pdf", verifiedOn: "2026-12-20" }, slips: [], summary: null };

// ---------------------------------------------------------------- words

test("labelsOf: the server's words first; the net label falls back to “Sau khấu trừ (ước tính)” only when missing", () => {
    assert.equal(P.labelsOf({ labels: LABELS }).netEstimate, "NET-LABEL-FROM-SERVER");
    assert.equal(P.labelsOf({ labels: { ...LABELS, states: { NONE: "X" } } }).states.NONE, "X");
    for (const view of [null, {}, { labels: {} }, { labels: { netEstimate: "  " } }]) {
        const labels = P.labelsOf(view);
        assert.equal(labels.netEstimate, "Sau khấu trừ (ước tính)");
        assert.equal(labels.states.UNKNOWN, "Chưa xác định");
        assert.equal(labels.statuses.NO_INCOME, "Không có thu nhập");
        assert.equal(labels.separateStates.DEFERRED, "Được miễn hoặc hoãn");
    }
    assert.deepEqual(P.STATE_WORDS, LABELS.states);
    assert.deepEqual(P.STATUS_WORDS, LABELS.statuses);
    assert.deepEqual(P.SEPARATE_WORDS, LABELS.separateStates);
});

test("lineView: the yen of AMOUNT, else the state word; the label of the line, else the §7.4 label", () => {
    const labels = P.labelsOf({ labels: LABELS });
    assert.deepEqual(
        { ...P.lineView(line("EMPLOYMENT_INSURANCE", "AMOUNT", 750, "SETTINGS", "BH"), labels) },
        { code: "EMPLOYMENT_INSURANCE", label: "BH", text: "750 yên", tone: "amount", amount: true, sub: "theo khai báo của nơi làm" });
    assert.equal(P.lineView(line("OTHER", "AMOUNT", 0, "RECORDED"), labels).text, "0 yên");
    assert.equal(P.lineView(line("OTHER", "AMOUNT", 0, "RECORDED"), labels).sub, "theo bảng lương đã nhập");
    assert.equal(P.lineView(line("RESIDENT_TAX", "NONE"), labels).text, "Không phát sinh");
    assert.equal(P.lineView(line("HEALTH_INSURANCE", "NOT_APPLICABLE"), labels).text, "Không áp dụng");
    assert.equal(P.lineView(line("PENSION_INSURANCE", "UNKNOWN"), labels).text, "Chưa xác định");
    assert.equal(P.lineView(line("WITHHOLDING_TAX", "UNSUPPORTED"), labels).text, "Chưa hỗ trợ");
    assert.equal(P.lineView(line("RESIDENT_TAX", "NONE"), labels).label, "Thuế cư trú (住民税)");
    assert.equal(P.lineView(line("WITHHOLDING_TAX", "UNSUPPORTED"), labels).label, "Thuế thu nhập khấu trừ tại nguồn");
    assert.equal(P.lineView({ code: "OTHER" }, labels).text, "Chưa xác định", "a line without a state reads as unknown");
    assert.equal(P.stateWord("AMOUNT"), "");
});

test("withholdingRowText: the row used, the column and the dependents; below the first row; nothing else", () => {
    const kou = { withholdingColumn: "KOU", count: 0 };
    const row = { state: "AMOUNT", yen: 2420, rowLower: 149000, rowUpper: 151000, rule: "ROW" };
    assert.equal(P.withholdingRowText(row, kou), "tra dòng 149.000–151.000 yên, cột 甲 0 người");
    assert.equal(P.withholdingRowText(row, { withholdingColumn: "KOU", count: 2 }), "tra dòng 149.000–151.000 yên, cột 甲 2 người");
    assert.equal(P.withholdingRowText(row, { withholdingColumn: "OTSU", count: null }), "tra dòng 149.000–151.000 yên, cột 乙");
    assert.equal(P.withholdingRowText({ ...row, rule: "BELOW_FIRST_ROW", rowLower: null, rowUpper: null }, { withholdingColumn: "OTSU" }),
        "dưới dòng đầu của bảng thuế, cột 乙");
    assert.equal(P.withholdingRowText({ ...row, rule: null }, kou), "");
    assert.equal(P.withholdingRowText({ state: "UNKNOWN", rule: null }, { withholdingColumn: null }), "");
    assert.equal(P.withholdingRowText(null, kou), "");
});

// ---------------------------------------------------------------- the buttons of reasons and warnings

test("fixAction: each fix opens the right form with the §8 button text", () => {
    const s = slip({ workMonths: ["2026-12", "2026-11"] });
    assert.deepEqual(P.fixAction({ code: "RESIDENCY_UNKNOWN", message: "m", fix: "MEMBER_SETTINGS" }, s),
        { kind: "member", text: "Mở Thông tin thuế chung", icon: "tune", placeId: null, month: null, focus: "residency" });
    assert.deepEqual(P.fixAction({ code: "COLUMN_UNKNOWN", message: "m", fix: "PLACE_PAYROLL" }, s),
        { kind: "place", text: "Khai thông tin thuế của Lawson Ueno", icon: "receipt_long", placeId: 7, month: null, focus: "withholdingColumn" });
    // the record of the source place and the last work month
    assert.deepEqual(P.fixAction({ code: "NEGATIVE_NET", message: "m", fix: "PAY_RECORD" }, s),
        { kind: "payRecord", text: "Sửa bảng lương tháng 12/2026", icon: "edit", placeId: 7, month: "2026-12", focus: "" });
    assert.equal(P.fixAction({ code: "NO_TABLE", message: "m", fix: null }, s), null);
    assert.equal(P.fixAction({ code: "ABOVE_TABLE", message: "m" }, s), null);
    assert.equal(P.fixAction({ code: "NEGATIVE_NET", fix: "PAY_RECORD" }, slip({ workMonths: [] })), null);
    const focus = (code) => P.fixAction({ code, fix: "PLACE_PAYROLL" }, s).focus;
    assert.equal(focus("TOO_MANY_DEPENDENTS"), "dependents");
    assert.equal(focus("RESIDENT_TAX_UNKNOWN"), "residentTax");
    assert.equal(focus("HEALTH_INSURANCE_UNKNOWN"), "healthInsurance");
    assert.equal(focus("PAY_MONTH_ASSUMED"), "payMonthOffset");
    assert.equal(focus("MULTIPLE_KOU"), "withholdingColumn");
    assert.equal(focus("SOMETHING_NEW"), "");
});

// ---------------------------------------------------------------- one card

test("slipModel: a complete slip in the order of §8.1, figures as the server sent them", () => {
    const m = P.slipModel(slip(), MONTH, P.labelsOf({ labels: LABELS }));
    assert.equal(m.title, "Lawson Ueno");
    assert.equal(m.othersText, "Cùng bảng lương: Lawson Okachimachi");
    assert.equal(m.whenText, "Trả lương tháng 12/2026 · Lương làm tháng 11/2026");
    assert.equal(m.dataset.text, "Bảng thuế năm 2026 · 令和8年分 源泉徴収税額表 月額表");
    assert.equal(m.dataset.url, "https://www.nta.go.jp/x.pdf");
    assert.equal(m.statusWord, "Đủ thông tin");
    assert.equal(m.gross, "150.000 yên");
    assert.equal(m.basisText, "");
    assert.equal(m.taxable, "150.000 yên");
    assert.equal(m.nonTaxableText, "");
    assert.equal(m.tax.text, "2.420 yên");
    assert.equal(m.tax.sub, "tra dòng 149.000–151.000 yên, cột 甲 0 người");
    assert.equal(m.resident.text, "Không phát sinh");
    assert.deepEqual(m.insurance.map((l) => l.text), ["Không áp dụng", "Không áp dụng", "750 yên"]);
    assert.equal(m.other.text, "Không phát sinh");
    assert.equal(m.total, "3.170 yên");
    assert.equal(m.netLabel, "NET-LABEL-FROM-SERVER");
    assert.equal(m.net, "146.830 yên");
    assert.deepEqual(m.reasons, []);
    assert.equal(m.recordedText, "");
});

test("slipModel: UNSUPPORTED with TOO_MANY_DEPENDENTS and *_UNKNOWN lists every reason, one button per form; no net", () => {
    const s = slip({
        status: "UNSUPPORTED",
        basis: "MIXED",
        nonTaxableYen: 5000,
        netEstimateYen: null,
        totalDeductionsYen: null,
        reasons: [
            { code: "TOO_MANY_DEPENDENTS", message: "Senpai ơi chưa hỗ trợ trên 7 người phụ thuộc.", fix: "PLACE_PAYROLL" },
            { code: "HEALTH_INSURANCE_UNKNOWN", message: "Chưa biết bảo hiểm y tế.", fix: "PLACE_PAYROLL" },
            { code: "RESIDENCY_UNKNOWN", message: "Chưa biết tình trạng cư trú.", fix: "MEMBER_SETTINGS" }
        ],
        warnings: [{ code: "BASE_CLAMPED", message: "w", fix: null }]
    });
    const m = P.slipModel(s, MONTH, P.labelsOf({ labels: LABELS }));
    assert.equal(m.statusWord, "Chưa hỗ trợ");
    assert.equal(m.basisText, "một phần theo bảng lương đã nhập");
    assert.equal(m.nonTaxableText, "đã trừ tiền đi lại / khoản không chịu thuế: 5.000 yên");
    assert.equal(m.net, "—");
    assert.equal(m.netKnown, false);
    assert.equal(m.total, "—");
    assert.deepEqual(m.reasons.map((r) => [r.code, r.message]), [
        ["TOO_MANY_DEPENDENTS", "Senpai ơi chưa hỗ trợ trên 7 người phụ thuộc."],
        ["HEALTH_INSURANCE_UNKNOWN", "Chưa biết bảo hiểm y tế."],
        ["RESIDENCY_UNKNOWN", "Chưa biết tình trạng cư trú."]
    ]);
    assert.deepEqual(m.fixes.map((f) => [f.action.kind, f.action.text, f.action.focus]), [
        ["place", "Khai thông tin thuế của Lawson Ueno", "dependents"],
        ["member", "Mở Thông tin thuế chung", "residency"]
    ]);
    assert.deepEqual(m.warnings.map((w) => [w.message, w.action]), [["w", null]]);
    assert.equal(P.slipModel(slip({ basis: "RECORDED" }), MONTH).basisText, "theo bảng lương đã nhập");
    // a slip whose lines are missing still draws, each line unknown
    const bare = P.slipModel({ sourcePlaceId: 1, sourceName: "A", status: "INCOMPLETE" }, MONTH);
    assert.equal(bare.resident.text, "Chưa xác định");
    assert.equal(bare.netLabel, "Sau khấu trừ (ước tính)");
});

test("groupFixes: six reasons for one form give one button, focused on the first reason's field", () => {
    const codes = ["PAY_PERIOD_UNKNOWN", "COLUMN_UNKNOWN", "HEALTH_INSURANCE_UNKNOWN", "PENSION_INSURANCE_UNKNOWN",
        "EMPLOYMENT_INSURANCE_UNKNOWN", "OTHER_DEDUCTION_UNKNOWN"];
    const s = slip({
        sourcePlaceId: 3, sourceName: "Quán cà phê Nippori", status: "INCOMPLETE",
        reasons: codes.map((code) => ({ code, message: `m-${code}`, fix: "PLACE_PAYROLL" })),
        warnings: [{ code: "PAY_MONTH_ASSUMED", message: "Chưa khai tháng trả lương.", fix: "PLACE_PAYROLL" }]
    });
    const g = P.groupFixes(s, "k");
    assert.deepEqual(g.reasons.map((r) => r.message), codes.map((code) => `m-${code}`));
    assert.ok(g.reasons.every((r) => !("action" in r)), "reasons are plain lines");
    assert.equal(g.fixes.length, 1);
    assert.deepEqual([g.fixes[0].key, g.fixes[0].action.kind, g.fixes[0].action.placeId, g.fixes[0].action.focus, g.fixes[0].action.text],
        ["k-fix-place-3", "place", 3, "payPeriod", "Khai thông tin thuế của Quán cà phê Nippori"]);
    // the warning opens the same form: its text stays, without a button of its own
    assert.deepEqual(g.warnings.map((w) => [w.message, w.action]), [["Chưa khai tháng trả lương.", null]]);
    assert.deepEqual(P.slipModel(s, MONTH).fixes.map((f) => f.target), ["place-3"]);
});

test("groupFixes: mixed forms keep the order of first appearance; a warning keeps its button only for a new form", () => {
    const s = slip({
        sourcePlaceId: 7, workMonths: ["2026-10", "2026-11"],
        reasons: [
            { code: "RESIDENCY_UNKNOWN", message: "a", fix: "MEMBER_SETTINGS" },
            { code: "COLUMN_UNKNOWN", message: "b", fix: "PLACE_PAYROLL" },
            { code: "NON_RESIDENT", message: "c", fix: "MEMBER_SETTINGS" },
            { code: "TOO_MANY_DEPENDENTS", message: "d", fix: "PLACE_PAYROLL" },
            { code: "NO_TABLE", message: "e", fix: null }
        ],
        warnings: [
            { code: "PAY_MONTH_ASSUMED", message: "w1", fix: "PLACE_PAYROLL" },
            { code: "NEGATIVE_NET", message: "w2", fix: "PAY_RECORD" },
            { code: "NEGATIVE_NET", message: "w3", fix: "PAY_RECORD" },
            { code: "BASE_CLAMPED", message: "w4", fix: null }
        ]
    });
    const g = P.groupFixes(s, "k");
    assert.deepEqual(g.reasons.map((r) => r.message), ["a", "b", "c", "d", "e"]);
    assert.deepEqual(g.fixes.map((f) => [f.target, f.action.focus]), [["member", "residency"], ["place-7", "withholdingColumn"]]);
    assert.deepEqual(g.warnings.map((w) => [w.message, w.action?.kind ?? null, w.action?.month ?? null]),
        [["w1", null, null], ["w2", "payRecord", "2026-11"], ["w3", null, null], ["w4", null, null]]);
    // without reasons a warning keeps its button; a fix that cannot open anything gives none
    const alone = P.groupFixes(slip({ warnings: [{ code: "PAY_MONTH_ASSUMED", message: "w", fix: "PLACE_PAYROLL" }] }), "k");
    assert.deepEqual([alone.fixes, alone.warnings[0].action?.kind], [[], "place"]);
    const none = P.groupFixes(slip({ sourcePlaceId: null, reasons: [{ code: "COLUMN_UNKNOWN", message: "x", fix: "PLACE_PAYROLL" }] }), "k");
    assert.deepEqual([none.reasons.length, none.fixes], [1, []]);
    assert.deepEqual([P.fixTarget(null), P.fixTarget({ kind: "member", placeId: 7 }), P.fixTarget({ kind: "payRecord", placeId: 7, month: "2026-11" })],
        ["", "member", "payRecord-7-2026-11"]);
});

test("recordedText: a clause per figure the server sent; null drops it (§11.31)", () => {
    const full = { count: 1, grossYen: 152000, netYen: 140100, incomeTaxYen: 2520 };
    assert.equal(P.recordedText(full),
        "Theo bảng lương bạn nhập: tổng 152.000 yên, sau khấu trừ (差引支給額) 140.100 yên, thuế đã trừ 2.520 yên");
    assert.equal(P.recordedText({ ...full, netYen: null }), "Theo bảng lương bạn nhập: tổng 152.000 yên, thuế đã trừ 2.520 yên");
    assert.equal(P.recordedText({ ...full, incomeTaxYen: null }),
        "Theo bảng lương bạn nhập: tổng 152.000 yên, sau khấu trừ (差引支給額) 140.100 yên");
    assert.equal(P.recordedText({ grossYen: null, netYen: null, incomeTaxYen: null }), "");
    assert.equal(P.recordedText(null), "");
});

test("summaryView: only from 2 slips; the server's sums, “—” where it sends none", () => {
    const labels = P.labelsOf({ labels: LABELS });
    assert.equal(P.summaryView({ status: "COMPLETE", grossYen: 1, slipCount: 1 }, labels), null);
    assert.equal(P.summaryView(null, labels), null);
    const t = P.summaryView({ status: "INCOMPLETE", grossYen: 250000, withholdingYen: null, deductionsYen: null,
        netEstimateYen: null, recordedNetYen: 230000, slipCount: 2 }, labels, "2026-12");
    assert.equal(t.title, "Cả tháng 12/2026: 2 bảng lương");
    assert.equal(t.gross, "250.000 yên");
    assert.equal(t.deductions, "—");
    assert.equal(t.net, "—");
    assert.equal(t.netLabel, "NET-LABEL-FROM-SERVER");
    assert.equal(t.recordedNet, "Sau khấu trừ (差引支給額) theo bảng lương bạn nhập: 230.000 yên");
    assert.equal(P.summaryView({ status: "COMPLETE", grossYen: 2, deductionsYen: 0, netEstimateYen: 2, recordedNetYen: null,
        slipCount: 3 }, labels).recordedNet, "");
});

test("separateView and datasetLine", () => {
    const labels = P.labelsOf({ labels: LABELS });
    assert.deepEqual(P.separateView({ code: "RESIDENT_TAX", label: "Thuế cư trú tự nộp (住民税・普通徴収)", state: "SEPARATE", yen: 9000, per: "INSTALLMENT" }, labels),
        { code: "RESIDENT_TAX", label: "Thuế cư trú tự nộp (住民税・普通徴収)", word: "Đóng riêng", amount: "9.000 yên mỗi kỳ", tone: "" });
    assert.equal(P.separateView({ state: "SEPARATE", yen: 17510, per: "MONTH" }, labels).amount, "17.510 yên mỗi tháng");
    assert.equal(P.separateView({ state: "SEPARATE", yen: null, per: "MONTH" }, labels).amount, "");
    assert.equal(P.separateView({ state: "UNKNOWN" }, labels).tone, "warn");
    assert.equal(P.separateView({ state: "DEFERRED" }, labels).word, "Được miễn hoặc hoãn");
    assert.deepEqual(P.datasetLine({ payMonth: "2027-01", taxYear: 2027, dataset: null }),
        { text: "Chưa có bảng thuế năm 2027", url: null, host: "", checked: "" });
    const unsafe = P.datasetLine({ ...MONTH, dataset: { ...MONTH.dataset, sourceUrl: "javascript:alert(1)" } });
    assert.equal(unsafe.url, null);
    assert.equal(P.datasetLine(MONTH).checked, "Đối chiếu ngày 20/12/2026");
});

// ---------------------------------------------------------------- months

test("the month picker: this month when in the year, else January; steps stay in the year; slips marked", () => {
    assert.equal(P.defaultPayMonth(2026, "2026-12-22"), "2026-12");
    assert.equal(P.defaultPayMonth(2025, "2026-12-22"), "2025-01");
    assert.equal(P.defaultPayMonth(2027, "2026-12-22"), "2027-01");
    assert.equal(P.stepPayMonth("2026-12", 1), null);
    assert.equal(P.stepPayMonth("2026-01", -1), null);
    assert.equal(P.stepPayMonth("2026-09", 1), "2026-10");
    const view = { months: [{ payMonth: "2026-03", slips: [{}, {}] }, { payMonth: "2026-04", slips: [] }] };
    const months = P.payMonths(view, 2026);
    assert.equal(months.length, 12);
    assert.deepEqual(months[2], { value: "2026-03", short: "T3", label: "Tháng 3/2026", srLabel: "Tháng 3/2026, 2 bảng lương",
        count: 2, marked: true });
    assert.equal(months[3].marked, false);
    assert.equal(months[3].srLabel, "Tháng 4/2026");
    assert.equal(P.monthSlash("2027-01"), "01/2027");
    assert.deepEqual(P.payRecordMonthChoices(2027, "2026-12").map((o) => o.value).slice(0, 2), ["2026-12", "2027-01"]);
    assert.equal(P.payRecordMonthChoices(2027, "2027-05").length, 12);
});

// ---------------------------------------------------------------- "Thuế và khấu trừ" of a workplace

const NEVER_SAVED = {
    paySourcePlaceId: null, payPeriod: null, payMonthOffset: null, withholdingColumn: null, dependents: null, workingStudent: null,
    residentTax: { mode: null, monthlyYen: null }, healthInsurance: { mode: null, monthlyYen: null },
    pensionInsurance: { mode: null, monthlyYen: null }, employmentInsurance: { mode: null, monthlyYen: null },
    otherDeduction: { mode: null, monthlyYen: null }
};

test("a never-saved place starts on “Chưa biết” everywhere and is sent back with every key, items as objects (§11.30)", () => {
    const form = P.placeFormOf(NEVER_SAVED);
    assert.equal(form.payPeriod, "");
    assert.equal(form.withholdingColumn, "");
    assert.deepEqual(form.items.residentTax, { mode: "", yen: "" });
    assert.deepEqual(P.placePayrollBody(form), NEVER_SAVED);
    assert.deepEqual(P.placePayrollBody(P.placeFormOf(null)), NEVER_SAVED);
});

test("placePayrollBody: whole numbers, “Không áp dụng” without an amount, values out of range read as unknown", () => {
    const saved = { ...NEVER_SAVED, payPeriod: "MONTHLY", payMonthOffset: 1, withholdingColumn: "KOU", dependents: 2, workingStudent: true,
        residentTax: { mode: "DEDUCTED", monthlyYen: 8000 }, employmentInsurance: { mode: "NOT_APPLICABLE", monthlyYen: null } };
    const form = P.placeFormOf(saved);
    assert.equal(form.payMonthOffset, "1");
    assert.equal(form.dependents, "2");
    assert.equal(form.workingStudent, "true");
    assert.deepEqual(form.items.residentTax, { mode: "DEDUCTED", yen: "8000" });
    assert.deepEqual(P.placePayrollBody(form), saved);
    form.items.healthInsurance = { mode: "DEDUCTED", yen: "7.500" };
    form.items.employmentInsurance = { mode: "NOT_APPLICABLE", yen: "999" };
    form.workingStudent = "false";
    const body = P.placePayrollBody(form);
    assert.deepEqual(body.healthInsurance, { mode: "DEDUCTED", monthlyYen: 7500 });
    assert.deepEqual(body.employmentInsurance, { mode: "NOT_APPLICABLE", monthlyYen: null });
    assert.equal(body.workingStudent, false);
    assert.equal(body.payMonthOffset, 1);
    // stored values the form does not offer read as "Chưa biết" (never guessed)
    const odd = P.placeFormOf({ ...NEVER_SAVED, payMonthOffset: 3, withholdingColumn: "X", dependents: 9, payPeriod: "DAILY" });
    assert.deepEqual([odd.payMonthOffset, odd.withholdingColumn, odd.dependents, odd.payPeriod], ["", "", "", ""]);
});

test("placePayrollBody while sharing a payslip: the source, and the other groups exactly as loaded (§11.14)", () => {
    const loaded = { ...NEVER_SAVED, payPeriod: "OTHER", withholdingColumn: "OTSU", otherDeduction: { mode: "DEDUCTED", monthlyYen: 500 } };
    const form = P.placeFormOf(loaded);
    form.paySourcePlaceId = "12";
    form.payPeriod = "MONTHLY";                       // changed while hidden: not sent
    form.items.otherDeduction = { mode: "", yen: "" };
    assert.deepEqual(P.placePayrollBody(form, loaded), { ...loaded, paySourcePlaceId: 12 });
    assert.deepEqual(P.placePayrollProblems({ ...form, items: { residentTax: { mode: "DEDUCTED", yen: "" } } }), []);
    assert.equal(P.sharedLine("12", [{ id: 12, name: "FamilyMart" }]), "Dùng thông tin thuế của FamilyMart.");
    assert.equal(P.sharedLine("", [{ id: 12, name: "FamilyMart" }]), "");
});

test("placePayrollProblems: the server's messages under the flat dotted keys (§11.29)", () => {
    const form = P.placeFormOf(NEVER_SAVED);
    form.items.residentTax = { mode: "DEDUCTED", yen: "" };
    form.items.healthInsurance = { mode: "DEDUCTED", yen: "1000001" };
    form.items.pensionInsurance = { mode: "DEDUCTED", yen: "12,5" };
    form.items.employmentInsurance = { mode: "DEDUCTED", yen: "1.000.000" };
    form.items.otherDeduction = { mode: "NOT_APPLICABLE", yen: "abc" };
    assert.deepEqual(P.placePayrollProblems(form), [
        ["residentTax.monthlyYen", "Hãy nhập số tiền trừ mỗi tháng."],
        ["healthInsurance.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên."],
        ["pensionInsurance.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên."]
    ]);
    assert.equal(P.kouHint([{ id: 3, name: "Sukiya" }]).includes("Sukiya"), true);
    assert.equal(P.kouHint([]), "");
    assert.equal(P.sharedByLine([{ id: 4, name: "Matsuya" }]), "Nơi làm này đang là nguồn trả lương chung của: Matsuya.");
});

test("a place never saved opens on “Mỗi tháng một lần”; a saved one exactly as stored", () => {
    assert.equal(P.openingPlaceForm(NEVER_SAVED).payPeriod, "MONTHLY");
    assert.deepEqual({ ...P.openingPlaceForm(null), payPeriod: "" }, P.placeFormOf(null));
    for (const saved of [{ payPeriod: "OTHER" }, { payMonthOffset: 0 }, { withholdingColumn: "OTSU" }, { paySourcePlaceId: 4 },
        { dependents: 0 }, { workingStudent: false }, { otherDeduction: { mode: "NOT_APPLICABLE", monthlyYen: null } }]) {
        const settings = { ...NEVER_SAVED, ...saved };
        assert.deepEqual(P.openingPlaceForm(settings), P.placeFormOf(settings));
    }
});

test("one question stands for the five items: “Không trừ gì thêm” declares all, “Chưa biết” none, “Có” keeps the rows", () => {
    const rows = P.placeFormOf({ ...NEVER_SAVED, healthInsurance: { mode: "DEDUCTED", monthlyYen: 7500 } }).items;
    assert.equal(P.itemsAnyOf(rows), "YES");
    assert.equal(P.itemsFor("YES", rows), rows);
    const none = P.itemsFor("NO", rows);
    assert.equal(P.itemsAnyOf(none), "NO");
    assert.equal(P.itemsAnyOf(P.itemsFor("", rows)), "");
    const body = P.placePayrollBody({ ...P.placeFormOf(NEVER_SAVED), items: none });
    for (const { key } of P.PLACE_ITEMS) assert.deepEqual(body[key], { mode: "NOT_APPLICABLE", monthlyYen: null }, key);
    // what is folded away is never checked
    assert.deepEqual(P.placePayrollProblems({ items: P.itemsFor("NO", { residentTax: { mode: "DEDUCTED", yen: "" } }) }), []);
});

test("the 扶養控除等申告書 goes to one place: the question folds elsewhere, saving 甲 here moves the other to 乙", () => {
    const lawson = [{ id: 7, name: "Lawson Nippori" }];
    assert.equal(P.columnFolded(NEVER_SAVED, lawson), true);
    assert.equal(P.columnFolded({ ...NEVER_SAVED, withholdingColumn: "OTSU" }, lawson), true);
    assert.equal(P.columnFolded({ ...NEVER_SAVED, withholdingColumn: "KOU" }, lawson), false);
    assert.equal(P.columnFolded(NEVER_SAVED, []), false);
    assert.equal(P.columnFolded(NEVER_SAVED, undefined), false);
    assert.equal(P.columnFoldedLine(lawson), "Bạn đã nộp tờ khai ở Lawson Nippori, nên nơi này tính theo cột 乙.");
    assert.equal(P.soleKouHint(lawson), "Tờ khai chỉ nộp cho một nơi: khi bạn lưu, Lawson Nippori sẽ chuyển sang cột 乙.");
    assert.equal(P.soleKouHint([]), "");
    const form = { ...P.placeFormOf(NEVER_SAVED), withholdingColumn: "KOU" };
    assert.equal(P.movesKou(form, lawson), true);
    assert.equal(P.movesKou(form, []), false);
    assert.equal(P.movesKou({ ...form, withholdingColumn: "OTSU" }, lawson), false);
    assert.equal(P.movesKou({ ...form, paySourcePlaceId: "7" }, lawson), false);
    assert.equal(P.fixAction({ code: "MULTIPLE_KOU", fix: "PLACE_PAYROLL" }, slip({ sourcePlaceId: 3, sourceName: "Ramen" })).text,
        "Tờ khai nộp ở Ramen");
});

test("missingLine names what the estimate still lacks from the place", () => {
    const form = P.openingPlaceForm(NEVER_SAVED);
    assert.equal(P.missingLine(form), "Còn chưa khai: tháng trả lương, tờ khai 扶養控除等申告書, các khoản trừ khác.");
    form.payMonthOffset = "1";
    form.withholdingColumn = "KOU";
    form.dependents = "0";
    form.items = { ...P.itemsFor("NO", {}), pensionInsurance: { mode: "", yen: "" } };
    assert.equal(P.missingLine(form), "Còn chưa khai: ô 勤労学生, bảo hiểm hưu trí.");
    form.workingStudent = "false";
    form.items = P.itemsFor("NO", {});
    assert.equal(P.missingLine(form), "");
    assert.equal(P.missingLine({ ...P.placeFormOf(null), payPeriod: "OTHER" }), "");
    assert.equal(P.missingLine({ ...P.placeFormOf(null), paySourcePlaceId: "12" }), "");
});

// ---------------------------------------------------------------- "Thông tin thuế chung"

test("tax settings: every key sent, an amount only with “Tự nộp riêng” / “Đóng riêng”, amounts optional", () => {
    const empty = { residency: null, residentTax: { status: null, separateYen: null },
        nationalHealthInsurance: { status: null, monthlyYen: null }, nationalPension: { status: null, monthlyYen: null } };
    assert.deepEqual(P.taxSettingsBody(P.taxFormOf(empty)), empty);
    assert.deepEqual(P.taxSettingsBody(P.taxFormOf(null)), empty);
    const form = P.taxFormOf({ residency: "RESIDENT", residentTax: { status: "SEPARATE", separateYen: 9000 },
        nationalHealthInsurance: { status: "PAID_SEPARATELY", monthlyYen: null }, nationalPension: { status: "EXEMPTED_OR_DEFERRED", monthlyYen: 17510 } });
    assert.deepEqual(form.residentTax, { status: "SEPARATE", yen: "9000" });
    assert.deepEqual(form.nationalPension, { status: "EXEMPTED_OR_DEFERRED", yen: "" });
    assert.deepEqual(P.taxSettingsBody(form), { residency: "RESIDENT", residentTax: { status: "SEPARATE", separateYen: 9000 },
        nationalHealthInsurance: { status: "PAID_SEPARATELY", monthlyYen: null }, nationalPension: { status: "EXEMPTED_OR_DEFERRED", monthlyYen: null } });
    assert.deepEqual(P.taxSettingsProblems(form), []);
    form.residentTax.yen = "1000001";
    form.nationalHealthInsurance.yen = "200001";
    form.nationalPension = { status: "PAID_SEPARATELY", yen: "200.000" };
    assert.deepEqual(P.taxSettingsProblems(form), [
        ["residentTax.separateYen", "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên."],
        ["nationalHealthInsurance.monthlyYen", "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên."]
    ]);
    assert.equal(P.taxSettingsBody(form).nationalPension.monthlyYen, 200000);
});

// ---------------------------------------------------------------- payslip deductions

test("deductions of a pay record: no key while untouched, null when emptied, else every field (§6.4)", () => {
    const base = { workPlaceId: 7, month: "2026-11", grossYen: 150000 };
    const untouched = P.withDeductions(base, P.deductionsBody({ incomeTaxYen: "2420" }, false));
    assert.equal(Object.hasOwn(untouched, "deductions"), false);
    const cleared = P.withDeductions(base, P.deductionsBody({ incomeTaxYen: " ", otherYen: "" }, true));
    assert.equal(Object.hasOwn(cleared, "deductions"), true);
    assert.equal(cleared.deductions, null);
    assert.deepEqual(P.deductionsBody({ incomeTaxYen: "2.420", employmentInsuranceYen: "750" }, true), {
        incomeTaxYen: 2420, residentTaxYen: null, healthInsuranceYen: null, pensionYen: null, employmentInsuranceYen: 750,
        otherYen: null, nontaxableOtherYen: null });
    assert.deepEqual(P.deductionsProblems({ incomeTaxYen: "2000001", otherYen: "-5", pensionYen: "2.000.000" }), [
        ["deductions.incomeTaxYen", "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên."],
        ["deductions.otherYen", "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên."]
    ]);
    assert.deepEqual(P.deductionsFormOf({ incomeTaxYen: 2420, otherYen: null }).incomeTaxYen, "2420");
    assert.equal(P.deductionsFormOf(null).otherYen, "");
    assert.equal(P.hasDeductions({ incomeTaxYen: null, otherYen: 0 }), true);
    assert.equal(P.hasDeductions(null), false);
    assert.deepEqual(P.DEDUCTION_FIELDS.map((f) => f.label), ["Thuế thu nhập đã trừ (所得税)", "Thuế cư trú (住民税)",
        "Bảo hiểm y tế (健康保険)", "Bảo hiểm hưu trí (厚生年金)", "Bảo hiểm thất nghiệp (雇用保険)", "Khoản khấu trừ khác",
        "Khoản không chịu thuế khác (ngoài tiền đi lại)"]);
});

// ---------------------------------------------------------------- §8 texts, word for word

test("the §8 texts are used word for word", () => {
    assert.equal(P.COLUMN_HELP, "甲 (kō): bạn đã nộp tờ khai 扶養控除等申告書 cho nơi làm này. Mỗi người chỉ nộp tờ khai cho"
        + " một nơi. 乙 (otsu): các nơi làm còn lại; thuế bị trừ nhiều hơn, phần trừ dư có thể được trả lại khi tự khai thuế"
        + " (確定申告).");
    const expect = {
        section: "Bảng lương tháng (ước tính)", placeDialog: "Thuế và khấu trừ", memberGroup: "Thông tin thuế chung",
        deductionsPart: "Các khoản khấu trừ trên bảng lương (không bắt buộc)", gross: "Tổng lương trước thuế",
        taxable: "Thu nhập chịu thuế", deductions: "CÁC KHOẢN KHẤU TRỪ", insurance: "Bảo hiểm", total: "Tổng khấu trừ",
        emptyMonth: "Tháng này chưa có lương nào được trả.", separate: "Đóng riêng (không trừ vào lương)",
        sourceLabel: "Trả chung bảng lương với…", sourceNone: "Không, nơi này trả riêng", payPeriod: "Bạn nhận lương bao lâu một lần?",
        payMonthOffset: "Lương được trả vào tháng nào?", column: "Bạn đã nộp tờ khai 扶養控除等申告書 cho nơi này chưa?",
        dependents: "Số người phụ thuộc trên tờ khai",
        workingStudent: "Trên tờ khai có đánh dấu ô 勤労学生 (sinh viên đi làm) không?",
        items: "Ngoài thuế thu nhập, bảng lương có trừ khoản nào nữa không?", monthlyYen: "Số tiền mỗi tháng", openMember: "Mở Thông tin thuế chung"
    };
    for (const [key, text] of Object.entries(expect)) assert.equal(P.TEXT[key], text, key);
    const opts = (list) => list.map(([, label]) => label);
    assert.deepEqual(opts(P.PAY_PERIODS), ["Mỗi tháng một lần", "Theo ngày hoặc theo tuần", "Chưa biết"]);
    assert.deepEqual(opts(P.PAY_MONTH_OFFSETS), ["Trong tháng làm", "Tháng sau", "2 tháng sau", "Chưa biết"]);
    assert.deepEqual(opts(P.COLUMNS), ["Đã nộp (cột 甲)", "Chưa, hoặc đã nộp cho nơi khác (cột 乙)", "Chưa biết"]);
    assert.deepEqual(opts(P.YES_NO), ["Có", "Không", "Chưa biết"]);
    assert.deepEqual(opts(P.ITEM_MODES), ["Có trừ", "Không trừ", "Chưa biết"]);
    assert.deepEqual(opts(P.ITEMS_ANY), ["Không trừ gì thêm", "Có", "Chưa biết"]);
    assert.deepEqual(P.DEPENDENT_OPTIONS.slice(1).map(([v]) => v), ["0", "1", "2", "3", "4", "5", "6", "7"]);
    const group = (key) => P.TAX_GROUPS.find((g) => g.key === key);
    assert.deepEqual(opts(group("residency").options), ["Ở Nhật từ 1 năm trở lên", "Dưới 1 năm", "Chưa biết"]);
    assert.deepEqual(opts(group("residentTax").options), ["Chưa phát sinh", "Trừ qua lương", "Tự nộp riêng", "Chưa biết"]);
    for (const key of ["nationalHealthInsurance", "nationalPension"]) {
        assert.deepEqual(opts(group(key).options), ["Đóng riêng", "Được miễn hoặc hoãn", "Không áp dụng", "Chưa biết"]);
    }
    assert.equal(group("nationalPension").note, "国民年金: chỉ chọn “Được miễn hoặc hoãn” khi bạn đã được duyệt 学生納付特例.");
    // the page: the section, the dialog, the settings group and the folded part are in work.html
    for (const text of ["Bảng lương tháng (ước tính)", "Thuế và khấu trừ", "Thông tin thuế chung",
        "Các khoản khấu trừ trên bảng lương (không bắt buộc)"]) {
        assert.ok(HTML.includes(text), text);
    }
});

// ---------------------------------------------------------------- scans of the feature's front files

const FILES = {
    "lib/work-payroll.js": LIB,
    "pages/work-payroll.js": PAGE,
    "pages/work-income.js": read(`${STATIC}assets/js/pages/work-income.js`),
    "pages/work-settings.js": read(`${STATIC}assets/js/pages/work-settings.js`),
    "pages/work.js": read(`${STATIC}assets/js/pages/work.js`),
    "work.html": HTML,
    "work.css": read(`${STATIC}assets/css/work.css`),
    "api/client.js": read(`${STATIC}assets/js/api/client.js`)
};

function forbiddenPhrases() {
    const block = /FORBIDDEN_PHRASES\s*=\s*List\.of\(([^)]*)\)/s.exec(WORK_WARNINGS);
    assert.ok(block, "WorkWarnings.FORBIDDEN_PHRASES not found");
    return [...block[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
}

test("no front file of the feature holds a forbidden, tax-exempt or take-home phrase (comments included)", () => {
    const phrases = [...forbiddenPhrases(), "miễn thuế", "không phải nộp thuế", "không cần nộp thuế", "không bị đánh thuế",
        "thực nhận"];
    assert.ok(phrases.length >= 10);
    for (const [name, text] of Object.entries(FILES)) {
        const lower = text.toLowerCase();
        for (const phrase of phrases) assert.ok(!lower.includes(phrase), `${name}: "${phrase}"`);
    }
});

test("the label of the estimated net comes from the server only; the tax notes and disclaimers are not drawn", () => {
    for (const name of ["lib/work-payroll.js", "pages/work-payroll.js"]) {
        assert.ok(!/PAYROLL_DISCLAIMER|payrollDisclaimer\s*[:=]\s*["`]/.test(FILES[name]), name);
    }
    // user decision 22/12/2026: "Lưu ý về thuế" and both disclaimers left the section
    assert.ok(!/view\.(notes|disclaimer|payrollDisclaimer)\b/.test(PAGE));
    assert.match(LIB, /labels\.netEstimate/);
});

/** Fields of API answers that hold text typed by members or the sources (the QA scan's list, plus the payslip's own). */
const API_TEXT = /\.(name|placeName|sourceName|templateName|message|label|note|sourceUrl|url|titleJa|labelVi|basis|title|disclaimer|payrollDisclaimer|text|word|amount|statusWord|othersText|whenText|recordedText|recordedNet|netLabel)\b/;

test("pages/work-payroll.js puts API text into HTML only through esc()", () => {
    const problems = [];
    PAGE.split("\n").forEach((lineText, i) => {
        if (!lineText.includes("<") && !/innerHTML|insertAdjacentHTML/.test(lineText)) return;
        for (const m of lineText.matchAll(/\$\{((?:(?!\$\{)[^}])*)\}/g)) {
            const expr = m[1].trim();
            if (/^(esc|ic)\(/.test(expr)) continue;
            if (API_TEXT.test(expr) || /^[\w.?]+$/.test(expr)) problems.push(`${i + 1}: \${${expr}}`);
        }
    });
    assert.deepEqual(problems, []);
    assert.ok(!/<a\b[^>]*target="_blank"(?![^>]*noopener)[^>]*>/.test(PAGE), "links in a new tab carry rel=noopener");
    assert.ok(!/textContent\s*=\s*`[^`]*<|outerHTML/.test(PAGE));
});

/** The code of a script with comments and the text of every string blanked (template `${…}` parts kept). */
function codeOnly(src) {
    let out = "";
    let mode = "code";
    const depth = [];                    // braces open inside each `${` being read
    for (let i = 0; i < src.length; i++) {
        const c = src[i];
        const n = src[i + 1];
        const blank = c === "\n" ? c : " ";
        if (mode === "code") {
            if (c === "/" && (n === "/" || n === "*")) {
                mode = n === "/" ? "line" : "block";
                out += "  ";
                i++;
            } else if (c === '"' || c === "'" || c === "`") {
                mode = c;
                out += c;
            } else if (c === "}" && depth.length && depth[depth.length - 1] === 0) {
                depth.pop();
                mode = "`";
                out += c;
            } else {
                if (depth.length && c === "{") depth[depth.length - 1]++;
                if (depth.length && c === "}") depth[depth.length - 1]--;
                out += c;
            }
        } else if (mode === "line") {
            if (c === "\n") mode = "code";
            out += blank;
        } else if (mode === "block") {
            if (c === "*" && n === "/") {
                mode = "code";
                out += " ";
                i++;
            }
            out += blank;
        } else if (c === "\\") {
            out += "  ";
            i++;
        } else if (c === mode) {
            mode = "code";
            out += c;
        } else if (mode === "`" && c === "$" && n === "{") {
            depth.push(0);
            mode = "code";
            out += "${";
            i++;
        } else {
            out += blank;
        }
    }
    return out;
}

test("codeOnly keeps code and template expressions, blanks texts and comments", () => {
    const code = codeOnly('const a = "x-yen"; // b - yen\nconst t = `<i class="wk-yen">${esc(p.yen)}</i>`; /* c + yen */');
    assert.ok(!/x-yen|b - yen|wk-yen|c \+ yen/.test(code), code);
    assert.match(code, /\$\{esc\(p\.yen\)\}/);
});

test("no money is computed in the browser: no arithmetic on a yen figure in the feature's scripts", () => {
    const YEN = String.raw`[\w.?]*(?:Yen|yen)\b`;
    const arithmetic = new RegExp(String.raw`(?:${YEN}\s*[-+*/%]=?\s*[\w(]|[\w)]\s*[-+*/%]=?\s*${YEN}|\breduce\s*\()`);
    for (const name of ["lib/work-payroll.js", "pages/work-payroll.js"]) {
        codeOnly(FILES[name]).split("\n").forEach((lineText, i) => {
            assert.ok(!arithmetic.test(lineText), `${name}:${i + 1} ${lineText.trim()}`);
        });
    }
    // the rule itself catches a sum
    assert.ok(arithmetic.test(codeOnly("const net = s.grossYen - s.totalDeductionsYen;")));
    assert.ok(arithmetic.test(codeOnly("const t = lines.reduce((a, l) => a + l.yen, 0);")));
    // the only numbers the library makes are whole numbers parsed from what the member typed
    assert.ok(!/Math\.(round|floor|ceil)|toFixed|parseFloat/.test(LIB + PAGE));
});

test("the client has the five payroll calls on their paths", () => {
    const client = FILES["api/client.js"];
    assert.match(client, /workPayroll: \(year\) => request\(`\/me\/work\/payroll\?\$\{toQuery\(\{ year \}\)\}`\)/);
    assert.match(client, /workPlacePayroll: \(id\) => request\(`\/me\/work\/places\/\$\{encodeURIComponent\(id\)\}\/payroll`\)/);
    assert.match(client, /workSavePlacePayroll: \(id, body\) =>\s*request\(`\/me\/work\/places\/\$\{encodeURIComponent\(id\)\}\/payroll`, \{ method: "PUT"/);
    assert.match(client, /workTaxSettings: \(\) => request\("\/me\/work\/tax-settings"\)/);
    assert.match(client, /workSaveTaxSettings: \(body\) => request\("\/me\/work\/tax-settings", \{ method: "PUT"/);
});
