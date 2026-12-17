// "Sổ làm thêm" money parts: lib/work-money.js (yen wording = the server's Yen.format, the night window = NightMinutes.span
// of contract §5, the components of an estimate, threshold and notice levels, wage and pay-record forms).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const M = await import("../../main/resources/static/assets/js/lib/work-money.js");

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const WORK_WARNINGS = read("../../main/java/com/sep490/vsa/feature/work/rules/WorkWarnings.java");

/** The Java string constant `NAME = "…" + "…";` of WorkWarnings. */
function javaString(name) {
    const block = new RegExp(`${name}\\s*=\\s*((?:"(?:[^"\\\\]|\\\\.)*"\\s*\\+?\\s*)+);`).exec(WORK_WARNINGS);
    assert.ok(block, `${name} not found`);
    return [...block[1].matchAll(/"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1]).join("");
}

// ---------------------------------------------------------------- amounts

test("formatYen words amounts like the server's Yen.format", () => {
    assert.equal(M.formatYen(88000), "88.000 yên");
    assert.equal(M.formatYen(0), "0 yên");
    assert.equal(M.formatYen(-0), "0 yên");
    assert.equal(M.formatYen(-1500), "-1.500 yên");
    assert.equal(M.formatYen(999), "999 yên");
    assert.equal(M.formatYen(1000), "1.000 yên");
    assert.equal(M.formatYen(1234567), "1.234.567 yên");
    assert.equal(M.formatYen(12000000), "12.000.000 yên");
    assert.equal(M.formatYen(-2000000), "-2.000.000 yên");
    assert.equal(M.formatYen("1200"), "1.200 yên");
    for (const bad of [null, undefined, "", "abc", NaN, Infinity]) assert.equal(M.formatYen(bad), "0 yên", String(bad));
    assert.equal(M.formatSignedYen(2000), "+2.000 yên");
    assert.equal(M.formatSignedYen(-1500), "-1.500 yên");
    assert.equal(M.formatSignedYen(0), "0 yên");
    assert.equal(M.formatNumber(20000), "20.000");
});

test("parseYen and parseWhole read what members type", () => {
    assert.equal(M.parseYen(""), null);
    assert.equal(M.parseYen("   "), null);
    assert.equal(M.parseYen("1200"), 1200);
    assert.equal(M.parseYen("1.200"), 1200);
    assert.equal(M.parseYen(" 1 200 "), 1200);
    assert.equal(M.parseYen("1.234.567"), 1234567);
    assert.equal(M.parseYen("0"), 0);
    for (const bad of ["1.2", "12,5", "-5", "1e3", "abc", "1.20"]) assert.ok(Number.isNaN(M.parseYen(bad)), bad);
    assert.equal(M.parseWhole(""), null);
    assert.equal(M.parseWhole("25"), 25);
    assert.ok(Number.isNaN(M.parseWhole("2.5")));
    assert.ok(Number.isNaN(M.parseWhole("-1")));
});

// ---------------------------------------------------------------- night window (contract §5)

test("nightSpanMinutes = NightMinutes.span on the contract's examples", () => {
    assert.equal(M.nightSpanMinutes("2026-12-14T18:00", "2026-12-15T02:00"), 240);
    assert.equal(M.nightSpanMinutes("2026-12-14T21:00", "2026-12-14T23:00"), 60);
    assert.equal(M.nightSpanMinutes("2026-12-14T04:00", "2026-12-14T06:00"), 60);
    assert.equal(M.nightSpanMinutes("2026-12-14T22:00", "2026-12-15T05:00"), 420);
    assert.equal(M.nightSpanMinutes("2026-12-14T05:00", "2026-12-14T22:00"), 0);
    assert.equal(M.nightSpanMinutes("2026-12-14T23:00", "2026-12-15T23:00"), 420);
    // across a month and a year end, and a shift ending exactly at 22:00 / starting at 5:00
    assert.equal(M.nightSpanMinutes("2026-12-31T20:00", "2027-01-01T06:00"), 420);
    assert.equal(M.nightSpanMinutes("2026-12-14T17:00", "2026-12-14T22:00"), 0);
    assert.equal(M.nightSpanMinutes("2026-12-14T05:00", "2026-12-14T09:00"), 0);
    // bad input or an end not after the start
    assert.equal(M.nightSpanMinutes("2026-12-14T23:00", "2026-12-14T23:00"), 0);
    assert.equal(M.nightSpanMinutes("2026-12-15T02:00", "2026-12-14T23:00"), 0);
    assert.equal(M.nightSpanMinutes("2026-12-14 23:00", "2026-12-15T01:00"), 0);
    assert.equal(M.nightSpanMinutes(null, undefined), 0);
});

test("nightBreakField shows the field only when the shift meets 22:00–5:00 and has a break", () => {
    assert.deepEqual(M.nightBreakField("2026-12-14T18:00", "2026-12-15T02:00", 60), { show: true, span: 240, max: 60 });
    assert.deepEqual(M.nightBreakField("2026-12-14T21:00", "2026-12-14T23:00", 90), { show: true, span: 60, max: 60 });
    assert.deepEqual(M.nightBreakField("2026-12-14T18:00", "2026-12-15T02:00", 0), { show: false, span: 240, max: 0 });
    assert.deepEqual(M.nightBreakField("2026-12-14T09:00", "2026-12-14T17:00", 60), { show: false, span: 0, max: 0 });
    assert.equal(M.nightBreakField("2026-12-14T18:00", "2026-12-15T02:00", NaN).show, false);
    assert.equal(M.nightText(180), "đêm 3 giờ");
    assert.equal(M.nightText(75), "đêm 1 giờ 15 phút");
    assert.equal(M.nightText(0), "");
    assert.equal(M.nightText(null), "");
});

// ---------------------------------------------------------------- estimate

test("incomeComponents lists base, night, overtime, transport in order (missing parts = 0)", () => {
    const money = { baseYen: 72000, nightYen: 4500, overtimeYen: 1500, transportYen: 6000, grossYen: 84000 };
    assert.deepEqual(M.incomeComponents(money), [
        { key: "base", label: "Lương theo giờ", yen: 72000 },
        { key: "night", label: "Phụ cấp làm đêm", yen: 4500 },
        { key: "overtime", label: "Phụ cấp làm thêm giờ (ước tính)", yen: 1500 },
        { key: "transport", label: "Tiền đi lại", yen: 6000 }
    ]);
    assert.deepEqual(M.incomeComponents(null).map((c) => c.yen), [0, 0, 0, 0]);
    assert.deepEqual(M.incomeComponents({ baseYen: "1000.9" }).map((c) => c.yen), [1000, 0, 0, 0]);
    assert.equal(M.grossOf(money), 84000);
    assert.equal(M.grossOf({ baseYen: 1000, nightYen: 250 }), 1250);          // no grossYen: the sum of the parts
    assert.equal(M.grossOf(undefined), 0);
    assert.equal(M.GROSS_LABEL, "Tổng trước thuế (ước tính)");
    assert.ok(M.incomeComponents(money).filter((c) => c.key === "overtime").every((c) => c.label.includes("ước tính")));
});

test("the income disclaimer is the server's text", () => {
    assert.equal(M.INCOME_DISCLAIMER, javaString("INCOME_DISCLAIMER"));
});

test("hoursLine and month labels", () => {
    assert.equal(M.hoursLine({ minutes: 7200, nightMinutes: 720, overtimeMinutes: 180, workDays: 15 }),
        "Giờ làm 120 giờ · đêm 12 giờ · có thể là làm thêm giờ 3 giờ · 15 ngày đi làm");
    assert.equal(M.hoursLine({}), "Giờ làm 0 phút");
    assert.deepEqual(M.parseMonth("2026-12"), { year: 2026, month: 12 });
    assert.equal(M.parseMonth("2026-13"), null);
    assert.equal(M.monthLabel("2026-03"), "Tháng 3");
    assert.equal(M.monthLabel("2026-03", true), "Tháng 3/2026");
    assert.equal(M.monthLabel("x"), "");
    assert.deepEqual(M.monthOptions(2026).map((o) => o.value), Array.from({ length: 12 }, (_, i) => `2026-${String(i + 1).padStart(2, "0")}`));
    assert.equal(M.monthOptions(2026)[0].label, "Tháng 1/2026");
    assert.deepEqual(M.monthOptions("abc"), []);
});

test("incomeMonthsModel scales the 12 months to the largest figure (recorded pay included)", () => {
    const months = [
        { month: "2026-01", forecast: { baseYen: 80000, nightYen: 0, overtimeYen: 0, transportYen: 20000, grossYen: 100000 },
            actual: { grossYen: 50000 }, recorded: { grossYen: 200000 } },
        { month: "2026-02", forecast: { grossYen: 0, minutesWithoutWage: 0 }, actual: { grossYen: 0 }, recorded: null },
        { month: "2026-03", forecast: { baseYen: 40000, grossYen: 40000, minutesWithoutWage: 90 }, actual: {}, recorded: null }
    ];
    const rows = M.incomeMonthsModel(months);
    assert.equal(rows.length, 3);
    assert.deepEqual(rows[0].segments.map((s) => [s.key, s.pct]), [["base", 40], ["transport", 10]]);
    assert.equal(rows[0].actualPct, 25);
    assert.equal(rows[0].recordedPct, 100);
    assert.equal(rows[0].forecast, "100.000 yên");
    assert.equal(rows[0].recorded, "200.000 yên");
    assert.equal(rows[0].hasActual, true);
    assert.equal(rows[1].empty, true);
    assert.equal(rows[1].recordedPct, null);
    assert.equal(rows[2].withoutWage, "1 giờ 30 phút");
    assert.equal(rows[2].label, "Tháng 3");
    assert.deepEqual(M.incomeMonthsModel(undefined), []);
});

test("incomeStatusLine: the month's estimate, or the invitation to add a wage", () => {
    assert.equal(M.incomeStatusLine(null), null);
    assert.deepEqual(M.incomeStatusLine({ month: "2026-12", hasWages: false }),
        { hasWages: false, text: "Thêm lương theo giờ để xem thu nhập ước tính.", missing: "" });
    assert.deepEqual(M.incomeStatusLine({ month: "2026-12", hasWages: true, forecastGrossYen: 88000, actualGrossYen: 40000, minutesWithoutWage: 0 }),
        { hasWages: true, text: "Tháng 12: ước tính 88.000 yên · đã làm 40.000 yên", missing: "" });
    assert.equal(M.incomeStatusLine({ month: "2026-12", hasWages: true, minutesWithoutWage: 240 }).missing,
        "4 giờ làm chưa có mức lương nên chưa được tính.");
});

// ---------------------------------------------------------------- thresholds and notices

test("thresholdLevelLabel words the three levels and nothing else", () => {
    assert.equal(M.thresholdLevelLabel("BELOW"), "Thấp hơn mốc");
    assert.equal(M.thresholdLevelLabel("NEAR"), "Sắp đạt mốc");
    assert.equal(M.thresholdLevelLabel("OVER"), "Cao hơn mốc");
    assert.equal(M.thresholdLevelLabel("SAFE"), "");
    assert.equal(M.thresholdLevelLabel(undefined), "");
    assert.deepEqual(M.thresholdLevel("NEAR"), { label: "Sắp đạt mốc", icon: "warning", tone: "warn" });
    for (const level of ["BELOW", "NEAR", "OVER"]) assert.ok(M.thresholdLevel(level).icon, `${level} has an icon, not a colour alone`);
});

test("thresholdModel and sourceModel keep the source, the check date and UNVERIFIED", () => {
    const t = M.thresholdModel({ code: "RESIDENT_TAX", amountYen: 1100000, appliesTo: "STUDENT", label: "Mốc A", level: "NEAR",
        message: "Còn 50.000 yên đến mốc.", note: "Ghi chú", sourceUrl: "https://www.nta.go.jp/x", verification: "UNVERIFIED",
        verifiedOn: "2026-12-16" });
    assert.equal(t.amount, "1.100.000 yên");
    assert.equal(t.student, true);
    assert.equal(t.unverified, true);
    assert.equal(t.checked, "Kiểm tra ngày 16/12/2026");
    assert.equal(t.source.host, "nta.go.jp");
    assert.equal(t.level.label, "Sắp đạt mốc");
    assert.equal(M.sourceModel({ sourceUrl: "javascript:alert(1)" }).source, null);
    assert.equal(M.sourceModel({}).checked, "");
});

test("notices: the minimum wage first, then warnings, each group in the server's order", () => {
    const list = [
        { code: "NO_WAGE", severity: "INFO" },
        { code: "NIGHT_PREMIUM_LOW", severity: "INFO" },
        { code: "OTHER_WARN", severity: "WARNING" },
        { code: "MIN_WAGE_BELOW", severity: "WARNING", placeId: 2 },
        { code: "MIN_WAGE_BELOW", severity: "WARNING", placeId: 1 }
    ];
    assert.deepEqual(M.sortNotices(list).map((n) => n.code + (n.placeId ?? "")),
        ["MIN_WAGE_BELOW2", "MIN_WAGE_BELOW1", "OTHER_WARN", "NO_WAGE", "NIGHT_PREMIUM_LOW"]);
    assert.deepEqual(M.sortNotices(null), []);
    assert.equal(M.noticeLevel({ code: "MIN_WAGE_BELOW", severity: "WARNING" }).label, "Thấp hơn lương tối thiểu");
    assert.equal(M.noticeLevel({ code: "X", severity: "WARNING" }).label, "Cần xem lại");
    assert.equal(M.noticeLevel({ code: "NO_WAGE", severity: "INFO" }).label, "Lưu ý");
});

// ---------------------------------------------------------------- wages

test("wage wording: period, summary and the place's line", () => {
    assert.equal(M.wageFrom({ effectiveFrom: null }), "Từ đầu");
    assert.equal(M.wageFrom({ effectiveFrom: "2026-10-01" }), "Từ 01/10/2026");
    assert.equal(M.wagePeriod({ effectiveFrom: null, endDate: "2026-09-30" }), "Từ đầu đến 30/09/2026");
    assert.equal(M.wagePeriod({ effectiveFrom: "2026-10-01", endDate: null }), "Từ 01/10/2026");
    assert.equal(M.wageSummary({ hourlyWageYen: 1200, nightPremiumPct: 25, transportYenPerDay: 500 }),
        "1.200 yên/giờ · phụ cấp đêm 25% · đi lại 500 yên/ngày");
    assert.equal(M.wageSummary({ hourlyWageYen: 1200, nightPremiumPct: 30, transportYenPerDay: 0 }), "1.200 yên/giờ · phụ cấp đêm 30%");
    assert.equal(M.placeWageText({ wage: null }), "Chưa có lương theo giờ");
    assert.equal(M.placeWageText({ wage: { hourlyWageYen: 1200 } }), "Lương 1.200 yên/giờ");
    assert.equal(M.placeWageText({ wage: { hourlyWageYen: 1200 }, nextWage: { hourlyWageYen: 1300, effectiveFrom: "2027-01-01" } }),
        "Lương 1.200 yên/giờ · mức mới từ 01/01/2027");
});

test("wageProblems answers in the server's words; an untouched optional group passes", () => {
    assert.deepEqual(M.wageProblems({ hourly: "1200", nightPct: "25", transport: "" }), []);
    assert.deepEqual(M.wageProblems({ hourly: "", nightPct: "25", transport: "" }, { requireHourly: false }), []);
    assert.deepEqual(M.wageProblems({ hourly: "", nightPct: "25", transport: "" }).map(([f]) => f), ["hourlyWageYen"]);
    // a typed night % or transport without the hourly wage is not an untouched group
    assert.deepEqual(M.wageProblems({ hourly: "", nightPct: "30", transport: "" }, { requireHourly: false }).map(([f]) => f), ["hourlyWageYen"]);
    const all = M.wageProblems({ hourly: "20001", nightPct: "101", transport: "10001" });
    assert.deepEqual(all, [
        ["hourlyWageYen", "Lương giờ từ 1 đến 20.000 yên."],
        ["nightPremiumPct", "Phụ cấp đêm từ 0 đến 100%."],
        ["transportYenPerDay", "Tiền đi lại từ 0 đến 10.000 yên một ngày."]
    ]);
    assert.deepEqual(M.wageProblems({ hourly: "0" }).map(([f]) => f), ["hourlyWageYen"]);
    assert.deepEqual(M.wageProblems({ hourly: "12.5" }).map(([f]) => f), ["hourlyWageYen"]);
    assert.deepEqual(M.wageBody({ hourly: "1.200", nightPct: "", transport: "" }),
        { hourlyWageYen: 1200, nightPremiumPct: 25, transportYenPerDay: 0 });
    assert.deepEqual(M.wageBody({ hourly: "1500", nightPct: "30", transport: "640" }),
        { hourlyWageYen: 1500, nightPremiumPct: 30, transportYenPerDay: 640 });
});

// ---------------------------------------------------------------- pay records

test("payRecordProblems and payRecordBody", () => {
    const ok = { placeId: "3", month: "2026-11", gross: "120.000", transport: "8000", net: "", note: "  Bảng lương tháng 11 " };
    assert.deepEqual(M.payRecordProblems(ok), []);
    assert.deepEqual(M.payRecordBody(ok),
        { workPlaceId: 3, month: "2026-11", grossYen: 120000, transportYen: 8000, netYen: null, note: "Bảng lương tháng 11" });
    const bad = M.payRecordProblems({ placeId: "", month: "2026-13", gross: "2000001", transport: "x", net: "", note: "a".repeat(201) });
    assert.deepEqual(bad.map(([f]) => f), ["workPlaceId", "month", "grossYen", "transportYen", "note"]);
    assert.deepEqual(M.payRecordProblems({ placeId: 1, month: "2026-01", gross: "1000", transport: "2000", net: "1500" }).map(([f]) => f),
        ["transportYen", "netYen"]);
    assert.equal(M.payRecordBody({ placeId: 1, month: "2026-01", gross: "0", note: "" }).note, null);
});

test("differenceText compares the record with the estimate", () => {
    assert.equal(M.differenceText({ grossYen: 100000, estimate: null }), "");
    assert.equal(M.differenceText({ grossYen: 102000, estimate: { grossYen: 100000 }, differenceYen: 2000 }), "Cao hơn ước tính 2.000 yên");
    assert.equal(M.differenceText({ grossYen: 98500, estimate: { grossYen: 100000 }, differenceYen: -1500 }), "Thấp hơn ước tính 1.500 yên");
    assert.equal(M.differenceText({ grossYen: 100000, estimate: { grossYen: 100000 }, differenceYen: 0 }), "Bằng ước tính");
    assert.equal(M.differenceText({ grossYen: 90000, estimate: { grossYen: 100000 } }), "Thấp hơn ước tính 10.000 yên");
});
