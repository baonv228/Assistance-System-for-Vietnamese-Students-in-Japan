// <date-field> (components/date-field.js): the dd/mm/yyyy reading and the calendar grid of lib/date-field.js, and that
// "Sổ làm thêm" no longer uses the browser's <input type="date"> (mm/dd/yyyy in an English browser; user request
// 16/12/2026).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const D = await import("../../main/resources/static/assets/js/lib/date-field.js");

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");

test("an ISO day is shown dd/mm/yyyy, and only a day that exists", () => {
    assert.equal(D.formatDayVi("2026-12-20"), "20/12/2026");
    assert.equal(D.formatDayVi("2026-01-05"), "05/01/2026");
    assert.equal(D.formatDayVi("2028-02-29"), "29/02/2028");
    for (const bad of ["", null, undefined, "2026-02-30", "2027-02-29", "2026-13-01", "2026-00-10", "20/12/2026", "2026-1-5"]) {
        assert.equal(D.formatDayVi(bad), "", String(bad));
    }
    assert.equal(D.normalizeIsoDay(" 2026-12-20 "), "2026-12-20");
    assert.equal(D.normalizeIsoDay("2026-02-30"), "");
});

test("the value while typing: day / month / four-digit year, day first", () => {
    assert.equal(D.parseDayVi("20/12/2026"), "2026-12-20");
    assert.equal(D.parseDayVi("2/1/2026"), "2026-01-02");
    assert.equal(D.parseDayVi("20-12-2026"), "2026-12-20");
    assert.equal(D.parseDayVi("20.12.2026"), "2026-12-20");
    assert.equal(D.parseDayVi(" 20 / 12 / 2026 "), "2026-12-20");
    // mm/dd would be another day or none: the field never reads the American order
    assert.equal(D.parseDayVi("12/20/2026"), "");
    for (const unfinished of ["", "20", "20/", "20/12", "20/12/", "20/12/2", "20/12/20", "20/12/202", "31/02/2026",
        "29/02/2027", "00/12/2026", "20/00/2026", "20122026", "2026-12-20", "20/12/20266"]) {
        assert.equal(D.parseDayVi(unfinished), "", unfinished);
    }
});

test("on leaving the field: eight digits, a two-digit year and a pasted ISO day are read too", () => {
    assert.equal(D.readDayLoose("20122026"), "2026-12-20");
    assert.equal(D.readDayLoose("20/12/26"), "2026-12-20");
    assert.equal(D.readDayLoose("2/1/26"), "2026-01-02");
    assert.equal(D.readDayLoose("2026-12-20"), "2026-12-20");
    assert.equal(D.readDayLoose("  5/1/2027 "), "2027-01-05");
    for (const bad of ["", "abc", "2012202", "31/02/26", "12/31/2026", "2026/12/20"]) {
        assert.equal(D.readDayLoose(bad), "", bad);
    }
});

test("typing adds the slashes and keeps dd/mm/yyyy", () => {
    const steps = { "2": "2", "20": "20/", "201": "20/1", "2012": "20/12/", "20122": "20/12/2", "201220261": "20/12/2026" };
    for (const [typed, shown] of Object.entries(steps)) assert.equal(D.maskDateTyping(typed), shown, typed);
    assert.equal(D.maskDateTyping("2/"), "2/");
    assert.equal(D.maskDateTyping("2/1"), "2/1");
    assert.equal(D.maskDateTyping("2/12"), "2/12/");
    assert.equal(D.maskDateTyping("20//"), "20/");
    assert.equal(D.maskDateTyping("/"), "");
    assert.equal(D.maskDateTyping("20-12-2026"), "20/12/2026");
    assert.equal(D.maskDateTyping("20.12."), "20/12/");
    assert.equal(D.maskDateTyping("20 12 2026"), "20/12/2026");
    assert.equal(D.maskDateTyping("2a0b"), "20/");
    assert.equal(D.maskDateTyping("20/12/20261"), "20/12/2026");
    // what the mask leaves at the end is what the field reads
    assert.equal(D.parseDayVi(D.maskDateTyping("20122026")), "2026-12-20");
});

test("days and months move across ends of months and years", () => {
    assert.equal(D.addDays("2026-12-31", 1), "2027-01-01");
    assert.equal(D.addDays("2026-03-01", -1), "2026-02-28");
    assert.equal(D.addDays("2028-03-01", -1), "2028-02-29");
    assert.equal(D.addMonths("2026-01-31", 1), "2026-02-28");
    assert.equal(D.addMonths("2028-01-31", 1), "2028-02-29");
    assert.equal(D.addMonths("2026-12-15", 1), "2027-01-15");
    assert.equal(D.addMonths("2026-01-15", -1), "2025-12-15");
    assert.equal(D.addMonths("2026-05-31", -12), "2025-05-31");
    assert.equal(D.addMonths("bad", 1), "");
    assert.equal(D.weekdayIndex("2026-12-14"), 0); // Monday
    assert.equal(D.weekdayIndex("2026-12-20"), 6); // Sunday
    assert.equal(D.dayLabel("2026-12-20"), "Chủ Nhật, 20 tháng 12 năm 2026");
    assert.equal(D.dayLabel("2026-12-14"), "Thứ Hai, 14 tháng 12 năm 2026");
});

test("the month grid has six weeks from Monday and marks the days of the month", () => {
    const grid = D.monthGrid(2026, 12);
    assert.equal(grid.length, 6);
    assert.ok(grid.every((week) => week.length === 7));
    assert.deepEqual(grid[0][0], { iso: "2026-11-30", day: 30, inMonth: false }); // 1/12/2026 is a Tuesday
    assert.deepEqual(grid[0][1], { iso: "2026-12-01", day: 1, inMonth: true });
    const days = grid.flat();
    assert.equal(days.filter((cell) => cell.inMonth).length, 31);
    assert.ok(days.every((cell, i) => i === 0 || cell.iso === D.addDays(days[i - 1].iso, 1)));
    assert.ok(grid.every((week) => D.weekdayIndex(week[0].iso) === 0));
    // February 2027 starts on a Monday: the first cell is the 1st
    assert.equal(D.monthGrid(2027, 2)[0][0].iso, "2027-02-01");
    assert.deepEqual(D.WEEKDAYS, ["T2", "T3", "T4", "T5", "T6", "T7", "CN"]);
});

test("min and max bound the calendar; the year list holds the year shown", () => {
    assert.ok(D.inRange("2026-12-20", "", ""));
    assert.ok(D.inRange("2026-12-20", "2026-12-20", "2026-12-20"));
    assert.ok(!D.inRange("2026-12-19", "2026-12-20", ""));
    assert.ok(!D.inRange("2026-12-21", "", "2026-12-20"));
    assert.ok(!D.inRange("bad", "", ""));
    assert.equal(D.clampDay("2026-12-25", "", "2026-12-20"), "2026-12-20");
    assert.equal(D.clampDay("1999-01-01", "2000-01-01", "2100-12-31"), "2000-01-01");
    assert.equal(D.clampDay("2026-12-20", "nope", ""), "2026-12-20");
    assert.deepEqual(D.yearRange("", "", "2026-12-16", 2026), Array.from({ length: 16 }, (_, i) => 2016 + i));
    const admin = D.yearRange("2000-01-01", "2100-12-31", "2026-12-16", 2026);
    assert.equal(admin[0], 2000);
    assert.equal(admin.at(-1), 2100);
    const old = D.yearRange("", "", "2026-12-16", 2003);
    assert.equal(old[0], 2003);
    assert.equal(old.at(-1), 2031);
    assert.equal(D.todayIso(new Date(2026, 11, 6, 23, 59)), "2026-12-06");
});

test("Sổ làm thêm uses <date-field> for every day it asks, never the browser's date input", () => {
    const page = read("../../main/resources/static/pages/work.html");
    assert.ok(!/type="date"/.test(page), "work.html still holds <input type=\"date\">");
    const ids = ["shift-date", "place-started", "place-ended", "wage-from", "vac-start", "vac-end", "export-from",
        "export-to", "apply-from", "apply-to", "ics-from", "ics-to"];
    for (const id of ids) {
        assert.match(page, new RegExp(`<date-field id="${id}" input-class="wk-input"[^>]*></date-field>`), id);
        assert.match(page, new RegExp(`<label[^>]* for="${id}"`), `label of ${id}`);
    }
    for (const script of ["work.js", "work-templates.js", "work-settings.js", "adminWorkRules.js"]) {
        const code = read(`../../main/resources/static/assets/js/pages/${script}`);
        assert.ok(code.includes(`import "../components/date-field.js";`), `${script} imports date-field`);
        assert.ok(!/type="date"/.test(code), `${script} still builds <input type="date">`);
    }
    const admin = read("../../main/resources/static/assets/js/pages/adminWorkRules.js");
    assert.equal((admin.match(/<date-field id="wr-f-(effectiveFrom|verifiedOn)" input-class="admin-input"/g) || []).length, 3);
});
