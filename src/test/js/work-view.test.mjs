// "Sổ làm thêm" page: lib/work-view.js (wording parity with the server's WorkFormat, dates, request bodies, models of
// each block, templates, calendar links, the Home card) and the BR-W15 wording rule over every file of the page (the
// phrases are read from WorkWarnings.FORBIDDEN_PHRASES, so the page and the server keep one list; the money parts add
// the tax and take-home words of contract §0.8). The money helpers are tested in work-money.test.mjs.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const V = await import("../../main/resources/static/assets/js/lib/work-view.js");

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const STATIC = "../../main/resources/static/";
const WORK_WARNINGS = read("../../main/java/com/sep490/vsa/feature/work/rules/WorkWarnings.java");

/** The Java list `FORBIDDEN_PHRASES = List.of("…", …)`. */
function forbiddenPhrases() {
    const block = /FORBIDDEN_PHRASES\s*=\s*List\.of\(([^)]*)\)/s.exec(WORK_WARNINGS);
    assert.ok(block, "WorkWarnings.FORBIDDEN_PHRASES not found");
    return [...block[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
}

/** Every file of the page (Phase 1 and Phase 1b–3). */
const WORK_FILES = ["pages/work.html", "assets/js/pages/work.js", "assets/js/pages/work-income.js",
    "assets/js/pages/work-templates.js", "assets/js/pages/work-settings.js", "assets/js/lib/work-view.js",
    "assets/js/lib/work-money.js", "assets/css/work.css"];
/** Contract §0.8: never "exempt from tax", "no tax to pay", nor "take-home pay" as a figure. */
const MONEY_PHRASES = ["miễn thuế", "không phải nộp thuế", "thực nhận"];

/** The "Giờ làm tuần này" part of home.js (the rest of the Home is not this module's). */
function homeWorkCard() {
    const home = read(`${STATIC}assets/js/pages/home.js`);
    const start = home.indexOf('"Giờ làm tuần này" (Sổ làm thêm)');
    const end = home.indexOf("/** The greeting", start);
    assert.ok(start > 0 && end > start, "work card section of home.js");
    return home.slice(start, end);
}

/** The Java string constant `NAME = "…" + "…";`. */
function javaString(name) {
    const block = new RegExp(`${name}\\s*=\\s*((?:"(?:[^"\\\\]|\\\\.)*"\\s*\\+?\\s*)+);`).exec(WORK_WARNINGS);
    assert.ok(block, `${name} not found`);
    return [...block[1].matchAll(/"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1]).join("");
}

// ---------------------------------------------------------------- formatting (= WorkFormat)

test("formatMinutes words durations like the server", () => {
    assert.equal(V.formatMinutes(0), "0 phút");
    assert.equal(V.formatMinutes(45), "45 phút");
    assert.equal(V.formatMinutes(60), "1 giờ");
    assert.equal(V.formatMinutes(435), "7 giờ 15 phút");
    assert.equal(V.formatMinutes(1680), "28 giờ");
    assert.equal(V.formatMinutes(1740), "29 giờ");
    assert.equal(V.formatMinutes(-90), "-1 giờ 30 phút");
    assert.equal(V.formatMinutes(null), "0 phút");
});

test("formatClock keeps hours past 24", () => {
    assert.equal(V.formatClock(435), "7:15");
    assert.equal(V.formatClock(1680), "28:00");
    assert.equal(V.formatClock(5), "0:05");
});

test("dates and ranges use dd/MM and an en dash", () => {
    assert.equal(V.formatDate("2026-12-05"), "05/12");
    assert.equal(V.formatFullDate("2026-12-05"), "05/12/2026");
    assert.equal(V.formatRange("2026-12-15", "2026-12-21"), "15–21/12");
    assert.equal(V.formatRange("2026-12-01", "2026-12-07"), "01–07/12");
    assert.equal(V.formatRange("2026-11-28", "2026-12-04"), "28/11–04/12");
    assert.equal(V.formatRange("2026-12-29", "2027-01-04"), "29/12/2026–04/01/2027");
    assert.equal(V.formatRange("2026-12-15", "2026-12-15"), "15/12");
    assert.equal(V.formatDate("2026-02-30"), "");
    assert.equal(V.parseIsoDate("2026-13-01"), null);
});

test("weekdays start on Monday", () => {
    assert.equal(V.weekdayShort("2026-12-14"), "T2");
    assert.equal(V.weekdayShort("2026-12-20"), "CN");
    assert.equal(V.weekdayLong("2026-12-16"), "Thứ Tư");
    assert.equal(V.mondayOf("2026-12-20"), "2026-12-14");
    assert.equal(V.mondayOf("2026-12-14"), "2026-12-14");
});

test("date arithmetic crosses months and years", () => {
    assert.equal(V.addDays("2026-12-31", 1), "2027-01-01");
    assert.equal(V.addDays("2026-03-01", -1), "2026-02-28");
    assert.equal(V.addMonths("2026-05-31", -3), "2026-02-28");
    assert.equal(V.addMonths("2026-12-16", 1), "2027-01-16");
    assert.deepEqual(V.monthBounds("2028-02-10"), { from: "2028-02-01", to: "2028-02-29" });
    assert.equal(V.daysBetween("2026-12-01", "2027-01-01"), 31);
    assert.ok(Number.isNaN(V.daysBetween("", "2027-01-01")));
});

test("Japan time does not depend on the computer's time zone", () => {
    const ms = Date.UTC(2026, 11, 15, 15, 48);           // 15/12 15:48 UTC = 16/12 00:48 in Japan
    assert.equal(V.japanNow(ms), "2026-12-16T00:48");
    assert.equal(V.japanToday(ms), "2026-12-16");
});

// ---------------------------------------------------------------- shift form

test("an end time not after the start time ends the next day", () => {
    assert.equal(V.endsNextDay("22:00", "06:00"), true);
    assert.equal(V.endsNextDay("09:00", "09:00"), true);
    assert.equal(V.endsNextDay("18:00", "22:00"), false);
    assert.equal(V.endsNextDay("18:00", ""), false);
    assert.equal(V.spanMinutes("22:00", "06:00"), 480);
    assert.equal(V.spanMinutes("09:00", "09:00"), 1440);
});

test("shiftPayload builds the API body", () => {
    assert.deepEqual(V.shiftPayload({
        placeId: "3", date: "2026-12-31", startTime: "22:00", endTime: "06:00", breakMinutes: "60", note: "  thay ca  "
    }), { workPlaceId: 3, start: "2026-12-31T22:00", end: "2027-01-01T06:00", breakMinutes: 60, note: "thay ca" });
    assert.deepEqual(V.shiftPayload({
        placeId: "1", date: "2026-12-16", startTime: "18:00", endTime: "22:00", breakMinutes: "", note: ""
    }), { workPlaceId: 1, start: "2026-12-16T18:00", end: "2026-12-16T22:00", breakMinutes: 0, note: null });
    const bad = V.shiftPayload({ placeId: "", date: "", startTime: "25:00", endTime: "x", breakMinutes: "1.5" });
    assert.deepEqual(bad, { workPlaceId: null, start: null, end: null, breakMinutes: null, note: null });
});

test("parseBreak takes whole minutes only", () => {
    assert.equal(V.parseBreak(""), 0);
    assert.equal(V.parseBreak(" 45 "), 45);
    assert.ok(Number.isNaN(V.parseBreak("-5")));
    assert.ok(Number.isNaN(V.parseBreak("abc")));
});

test("formFromShift and shiftTime read the counted values", () => {
    const shift = {
        id: 7, workPlaceId: 2, start: "2026-12-20T22:00", end: "2026-12-21T06:00", breakMinutes: 60, note: null,
        state: "PLANNED", minutes: 420, placeName: "Yamato", colorIndex: 2
    };
    assert.deepEqual(V.formFromShift(shift),
        { placeId: 2, date: "2026-12-20", startTime: "22:00", endTime: "06:00", breakMinutes: 60, note: "" });
    assert.deepEqual(V.shiftTime(shift), { text: "22:00–06:00", nextDay: true });
    const view = V.shiftView(shift);
    assert.equal(view.minutes, "7 giờ");
    assert.equal(view.breakText, "nghỉ 1 giờ");
    assert.equal(view.stateLabel, "Đã lên lịch");
    assert.equal(view.color, "wk-c2");
    assert.equal(view.date, "2026-12-20");
});

test("isPastEnd compares Japan local times", () => {
    assert.equal(V.isPastEnd("2026-12-16T00:30", "2026-12-16T00:48"), true);
    assert.equal(V.isPastEnd("2026-12-16T00:48", "2026-12-16T00:48"), true);
    assert.equal(V.isPastEnd("2026-12-16T09:00", "2026-12-16T00:48"), false);
    assert.equal(V.isPastEnd(null, "2026-12-16T00:48"), false);
});

test("default place: last used while active, else the latest shift's, else the first active", () => {
    const places = [{ id: 1, archived: false }, { id: 2, archived: false }, { id: 3, archived: true }];
    const shifts = [
        { workPlaceId: 1, start: "2026-12-10T09:00", state: "COMPLETED" },
        { workPlaceId: 2, start: "2026-12-12T09:00", state: "COMPLETED" },
        { workPlaceId: 1, start: "2026-12-14T09:00", state: "CANCELLED" }
    ];
    assert.equal(V.defaultPlaceId(places, 1, shifts), 1);
    assert.equal(V.defaultPlaceId(places, 3, shifts), 2);
    assert.equal(V.defaultPlaceId(places, null, []), 1);
    assert.equal(V.defaultPlaceId([{ id: 3, archived: true }], null, []), null);
    assert.deepEqual(V.lastTimesAt(2, [{ workPlaceId: 2, start: "2026-12-12T09:00", end: "2026-12-12T13:30", breakMinutes: 15, state: "PLANNED" }]),
        { startTime: "09:00", endTime: "13:30", breakMinutes: 15 });
    assert.equal(V.lastTimesAt(9, shifts), null);
});

// ---------------------------------------------------------------- labels and levels

test("levels pair a text and an icon with the colour", () => {
    assert.equal(V.levelOf("LIMIT_EXCEEDED").label, "Vượt giới hạn");
    assert.equal(V.levelOf("LIMIT_REACHED").label, "Đạt đúng giới hạn");
    assert.equal(V.levelOf("WARNING").label, "Sắp đạt giới hạn");
    assert.equal(V.levelOf("INFO").label, "Lưu ý");
    assert.equal(V.levelOf("NORMAL").tone, "ok");
    assert.equal(V.levelOf("LIMIT_EXCEEDED", "PROHIBITED_WORKPLACE").label, "Loại hình bị cấm");
    assert.equal(V.levelOf("whatever").label, "Chưa đến mức nhắc");
    for (const severity of ["NORMAL", "INFO", "WARNING", "LIMIT_REACHED", "LIMIT_EXCEEDED"]) {
        const level = V.levelOf(severity);
        assert.ok(level.label && level.icon && level.tone, severity);
    }
    assert.ok(V.severityRank("LIMIT_EXCEEDED") > V.severityRank("LIMIT_REACHED"));
    assert.equal(V.stateLabel("PENDING_CONFIRMATION"), "Chờ xác nhận");
});

test("categories split into the prohibited group", () => {
    const groups = V.categoryGroups([
        { code: "KONBINI", label: "Cửa hàng tiện lợi", prohibited: false },
        { code: "PACHINKO", label: "Pachinko", prohibited: true },
        { code: "RESTAURANT", label: "Nhà hàng", prohibited: false }
    ]);
    assert.deepEqual(groups.normal.map((c) => c.code), ["KONBINI", "RESTAURANT"]);
    assert.deepEqual(groups.prohibited.map((c) => c.code), ["PACHINKO"]);
    assert.equal(V.PROHIBITED_GROUP, "Có thể là cơ sở bị cấm");
});

test("source links: http(s) only", () => {
    const url = "https://www.moj.go.jp/isa/applications/procedures/16-8.html";
    assert.equal(V.safeUrl(url), url);
    assert.equal(V.safeUrl("javascript:alert(1)"), null);
    assert.equal(V.safeUrl("https://x.example/\"><script>"), null);
    assert.equal(V.sourceHost(url), "moj.go.jp");
    assert.equal(V.sourceHost("https://laws.e-gov.go.jp/law/322AC0000000049"), "laws.e-gov.go.jp");
    assert.equal(V.placeColor(5), "wk-c5");
    assert.equal(V.placeColor(12), "wk-c0");
});

// ---------------------------------------------------------------- status card, warnings, week

const termWindow = {
    rule: "TERM_WEEK", from: "2026-12-10", to: "2026-12-16", limitMinutes: 1680, actualMinutes: 1320,
    plannedMinutes: 240, forecastMinutes: 1560, remainingMinutes: 120, exceededMinutes: 0, severity: "WARNING",
    actualSeverity: "NORMAL", includesUnconfirmed: true, allocationSensitive: false, mixed: false
};

test("statusModel: term window with figure, meter and a planned basis", () => {
    const m = V.statusModel({ current: termWindow, pendingCount: 2, status: "LIMIT_EXCEEDED" });
    assert.equal(m.kind, "TERM");
    assert.equal(m.title, "7 ngày 10–16/12");
    assert.equal(m.figure, "26 giờ / 28 giờ");
    assert.equal(m.basis, "dự kiến");
    assert.equal(m.level.label, "Sắp đạt giới hạn");
    assert.equal(m.lines[0], "Đã làm 22 giờ · Đã lên lịch 4 giờ · 2 ca chờ xác nhận");
    assert.equal(m.lines[1], "Tổng giờ dự kiến sắp đạt giới hạn: còn 2 giờ đến 28 giờ.");
    assert.deepEqual(m.notes, ["Có ca chưa xác nhận trong khoảng này."]);
    assert.deepEqual(m.meter, { value: 1560, max: 1680, percent: 93, over: false });
    assert.equal(m.later.label, "Vượt giới hạn");
});

test("statusModel: long-vacation date", () => {
    const m = V.statusModel({
        current: {
            rule: "VACATION_DAY", from: "2026-12-26", to: "2026-12-26", limitMinutes: 480, actualMinutes: 540,
            plannedMinutes: 0, forecastMinutes: 540, remainingMinutes: 0, exceededMinutes: 60,
            severity: "LIMIT_EXCEEDED", actualSeverity: "LIMIT_EXCEEDED"
        },
        currentVacation: { name: "Nghỉ đông" },
        status: "LIMIT_EXCEEDED"
    });
    assert.equal(m.kind, "VACATION");
    assert.equal(m.title, "Hôm nay 26/12");
    assert.equal(m.sub, "Kỳ nghỉ dài “Nghỉ đông” · tối đa 8 giờ/ngày");
    assert.equal(m.lines[1], "Tổng giờ đã ghi nhận là 9 giờ, vượt 1 giờ so với giới hạn 8 giờ/ngày. Hãy kiểm tra thêm với nhà trường.");
    assert.equal(m.meter.over, true);
    assert.equal(m.later, null);
});

// The card follows the week calendar, Monday–Sunday (user request 16/12/2026); the check stays on every 7 dates.
const thisWeek = {
    rule: "TERM_WEEK", from: "2026-12-14", to: "2026-12-20", limitMinutes: 1680, actualMinutes: 240,
    plannedMinutes: 840, forecastMinutes: 1080, remainingMinutes: 600, exceededMinutes: 0, severity: "NORMAL",
    actualSeverity: "NORMAL", includesUnconfirmed: true, allocationSensitive: false, mixed: false
};
const acrossWeeks = {
    rule: "TERM_WEEK", from: "2026-12-18", to: "2026-12-24", limitMinutes: 1680, actualMinutes: 0,
    plannedMinutes: 1800, forecastMinutes: 1800, remainingMinutes: 0, exceededMinutes: 120, severity: "LIMIT_EXCEEDED",
    actualSeverity: "NORMAL"
};

test("statusModel: this week Monday–Sunday, as the week calendar under it", () => {
    const m = V.statusModel({ current: termWindow, thisWeek, thisWeekWorst: null, pendingCount: 1, status: "NORMAL" });
    assert.equal(m.kind, "TERM");
    assert.equal(m.title, "Tuần 14–20/12");
    assert.equal(m.sub, "Tuần này (T2–CN) · Kỳ học");
    assert.equal(m.figure, "18 giờ / 28 giờ");
    assert.equal(m.basis, "dự kiến");
    assert.equal(m.level.label, "Chưa đến mức nhắc");
    assert.equal(m.lines[0], "Đã làm 4 giờ · Đã lên lịch 14 giờ · 1 ca chờ xác nhận");
    assert.equal(m.lines[1], "Còn 10 giờ đến giới hạn 28 giờ.");
    assert.deepEqual(m.notes, ["Có ca chưa xác nhận trong tuần này."]);
    assert.deepEqual(m.meter, { value: 1080, max: 1680, percent: 64, over: false });
    assert.equal(m.cross, null);
    assert.equal(m.later, null);
    assert.ok(!/7 ngày liên tiếp tính đến hôm nay/.test(JSON.stringify(m)));
});

test("statusModel: a worse 7-day window across two weeks is named under the week", () => {
    const m = V.statusModel({ current: termWindow, thisWeek, thisWeekWorst: acrossWeeks, status: "LIMIT_EXCEEDED" });
    assert.equal(m.title, "Tuần 14–20/12");
    assert.equal(m.level.label, "Chưa đến mức nhắc");
    assert.equal(m.cross.level.label, "Vượt giới hạn");
    assert.equal(m.cross.where, "7 ngày 18–24/12 (vắt qua hai tuần)");
    assert.equal(m.cross.sentence, "Tổng giờ dự kiến là 30 giờ, vượt 2 giờ so với giới hạn 28 giờ. Hãy kiểm tra thêm với nhà trường.");
    assert.deepEqual([m.cross.from, m.cross.to, m.cross.rule], ["2026-12-18", "2026-12-24", "TERM_WEEK"]);
    assert.equal(m.later, null, "the status is no worse than the window already named");
    const mixedWeek = { ...thisWeek, mixed: true, includesUnconfirmed: false };
    assert.deepEqual(V.statusModel({ current: termWindow, thisWeek: mixedWeek }).notes,
        ["Tuần này có cả ngày nghỉ dài; giờ của ngày nghỉ dài không tính vào đây."]);
});

test("statusModel: a long-vacation date stays per day; an old server without thisWeek keeps the 7 days", () => {
    const vacation = V.statusModel({
        current: { rule: "VACATION_DAY", from: "2026-12-16", to: "2026-12-16", limitMinutes: 480, actualMinutes: 0,
            plannedMinutes: 300, forecastMinutes: 300, remainingMinutes: 180, severity: "NORMAL", actualSeverity: "NORMAL" },
        thisWeek, thisWeekWorst: acrossWeeks, currentVacation: { name: "Nghỉ đông" }, status: "NORMAL"
    });
    assert.equal(vacation.kind, "VACATION");
    assert.equal(vacation.title, "Hôm nay 16/12");
    assert.equal(vacation.cross, null);
    const old = V.statusModel({ current: termWindow, status: "WARNING" });
    assert.equal(old.title, "7 ngày 10–16/12");
    assert.equal(old.sub, "Kỳ học · 7 ngày liên tiếp tính đến hôm nay");
});

test("crossWeekModel: only a window at least WARNING and worse than the week; vacation dates keep their day", () => {
    const level = V.levelOf("NORMAL");
    assert.equal(V.crossWeekModel(null, thisWeek, level), null);
    assert.equal(V.crossWeekModel(acrossWeeks, null, level), null);
    assert.equal(V.crossWeekModel({ ...acrossWeeks, severity: "NORMAL" }, thisWeek, level), null);
    assert.equal(V.crossWeekModel(acrossWeeks, thisWeek, V.levelOf("LIMIT_EXCEEDED")), null);
    const inside = V.crossWeekModel({ ...acrossWeeks, from: "2026-12-14", to: "2026-12-20", severity: "WARNING",
        forecastMinutes: 1500, remainingMinutes: 180, exceededMinutes: 0 }, thisWeek, level);
    assert.equal(inside.where, "7 ngày 14–20/12");
    const day = V.crossWeekModel({ rule: "VACATION_DAY", from: "2026-12-19", to: "2026-12-19", limitMinutes: 480,
        forecastMinutes: 540, remainingMinutes: 0, exceededMinutes: 60, severity: "LIMIT_EXCEEDED",
        actualSeverity: "NORMAL" }, thisWeek, level);
    assert.equal(day.where, "Ngày 19/12 (kỳ nghỉ dài)");
    assert.match(day.sentence, /8 giờ\/ngày/);
    assert.equal(V.windowWhere({}), "");
});

test("windowWarningIndex: the warning card of the same rule and dates", () => {
    const cards = [
        { ruleCode: "TERM_WEEK", code: "TERM_WEEK_WARNING", from: "2026-12-12", to: "2026-12-18", severity: "WARNING" },
        { ruleCode: "TERM_WEEK", code: "TERM_WEEK_EXCEEDED", from: "2026-12-18", to: "2026-12-24", severity: "LIMIT_EXCEEDED" }
    ];
    assert.equal(V.windowWarningIndex(cards, acrossWeeks), 1);
    assert.equal(V.windowWarningIndex(cards, { ...acrossWeeks, rule: "VACATION_DAY" }), -1);
    assert.equal(V.windowWarningIndex(cards, null), -1);
});

test("levelSentence for each level", () => {
    const base = { limitMinutes: 1680, remainingMinutes: 0, exceededMinutes: 0 };
    // worded as the server's TERM_WEEK_EXCEEDED: "… là {x}, vượt {e} so với giới hạn {L}."
    assert.equal(V.levelSentence({ ...base, severity: "LIMIT_EXCEEDED", actualSeverity: "WARNING", actualMinutes: 1500,
        forecastMinutes: 1815, exceededMinutes: 135 }),
        "Tổng giờ dự kiến là 30 giờ 15 phút, vượt 2 giờ 15 phút so với giới hạn 28 giờ. Hãy kiểm tra thêm với nhà trường.");
    // "đã ghi nhận": the confirmed minutes alone are over, so {x} and {e} come from them (the server's rule)
    assert.equal(V.levelSentence({ ...base, severity: "LIMIT_EXCEEDED", actualSeverity: "LIMIT_EXCEEDED", actualMinutes: 1740,
        forecastMinutes: 1800, exceededMinutes: 120 }),
        "Tổng giờ đã ghi nhận là 29 giờ, vượt 1 giờ so với giới hạn 28 giờ. Hãy kiểm tra thêm với nhà trường.");
    assert.equal(V.levelSentence({ rule: "VACATION_DAY", limitMinutes: 480, severity: "LIMIT_REACHED", actualSeverity: "NORMAL",
        forecastMinutes: 480 }), "Tổng giờ dự kiến đạt đúng giới hạn 8 giờ/ngày.");
    assert.equal(V.levelSentence({ ...base, severity: "LIMIT_REACHED", actualSeverity: "NORMAL" }),
        "Tổng giờ dự kiến đạt đúng giới hạn 28 giờ.");
    assert.equal(V.levelSentence({ ...base, severity: "NORMAL", actualSeverity: "NORMAL", remainingMinutes: 600 }),
        "Còn 10 giờ đến giới hạn 28 giờ.");
});

test("warningModel: numbers, notes, unverified badge and source", () => {
    const m = V.warningModel({
        code: "MIXED_WINDOW_INFO", severity: "INFO", message: "7 ngày này có cả ngày học và ngày nghỉ dài.",
        from: "2026-12-21", to: "2026-12-27", actualMinutes: 0, forecastMinutes: 1500, limitMinutes: 1680,
        sourceUrl: "https://www.moj.go.jp/isa/applications/procedures/nyuukokukanri07_00003.html",
        verification: "UNVERIFIED", basisNote: "Tính ca qua nửa đêm theo từng ngày.", allocationSensitive: true,
        includesUnconfirmed: false
    });
    assert.equal(m.where, "7 ngày 21–27/12");
    assert.equal(m.level.label, "Lưu ý");
    assert.equal(m.numbers, "Đã làm 0 phút · Tổng dự kiến 25 giờ · Giới hạn 28 giờ");
    assert.deepEqual(m.notes, ["Tính ca qua nửa đêm theo từng ngày."]);
    assert.equal(m.unverified, true);
    assert.equal(m.source.host, "moj.go.jp");
    const exceeded = V.warningModel({
        code: "VACATION_DAY_EXCEEDED", severity: "LIMIT_EXCEEDED", from: "2026-12-26", to: "2026-12-26",
        actualMinutes: 540, forecastMinutes: 540, limitMinutes: 480, exceededMinutes: 60, sourceUrl: "javascript:x",
        verification: "VERIFIED", allocationSensitive: true
    });
    assert.equal(exceeded.where, "Ngày 26/12");
    assert.equal(exceeded.numbers, "Đã làm 9 giờ · Tổng dự kiến 9 giờ · Giới hạn 8 giờ · Vượt 1 giờ");
    assert.deepEqual(exceeded.notes, ["Kết quả phụ thuộc cách tính ca qua nửa đêm."]);
    assert.equal(exceeded.source, null);
    assert.equal(V.warningWhere({ code: "LABOR_BREAK_INFO", from: "2026-12-18", to: "2026-12-18" }), "Ca ngày 18/12");
    assert.equal(V.warningWhere({ code: "PROHIBITED_WORKPLACE" }), "");
});

test("capacityText under each date", () => {
    assert.equal(V.capacityText(null), "");
    assert.equal(V.capacityText(0), "Không còn giờ trong giới hạn");
    assert.equal(V.capacityText(-30), "Không còn giờ trong giới hạn");
    assert.equal(V.capacityText(270), "còn nhận được tối đa 4 giờ 30 phút");
});

test("weekModel lays out Monday to Sunday with vacation labels", () => {
    const days = Array.from({ length: 7 }, (_, i) => ({
        date: V.addDays("2026-12-21", i), vacation: i >= 3, vacationName: i >= 3 ? "Nghỉ đông" : null,
        actualMinutes: 0, plannedMinutes: i === 0 ? 240 : 0, forecastMinutes: i === 0 ? 240 : 0,
        capacityMinutes: i === 6 ? null : 120, shifts: []
    }));
    const m = V.weekModel({
        today: "2026-12-22", weekStart: "2026-12-21", weekEnd: "2026-12-27", days,
        weekTotals: { actualMinutes: 0, plannedMinutes: 240 },
        rules: [{ code: "VACATION_DAY", limitMinutes: 480 }]
    });
    assert.equal(m.title, "21–27/12");
    assert.equal(m.isCurrent, true);
    assert.equal(m.totals, "Đã làm 0 phút · Đã lên lịch 4 giờ");
    assert.equal(m.days[0].weekday, "T2");
    assert.equal(m.days[0].isPast, true);
    assert.equal(m.days[1].isToday, true);
    assert.equal(m.days[0].total, "4 giờ");
    assert.equal(m.days[3].vacationText, "Kỳ nghỉ dài · tối đa 8 giờ");
    assert.equal(m.days[1].capacity, "còn nhận được tối đa 2 giờ");
    assert.equal(m.days[6].capacity, "");
});

test("checkModel words the live preview", () => {
    const m = V.checkModel({
        minutes: 420, crossesMidnight: true,
        blocking: [{ code: "OVERLAP", message: "Ca này trùng giờ với ca ở Lawson 18/12 18:00–22:00." }],
        before: { ...termWindow, forecastMinutes: 1200 },
        after: { ...termWindow, forecastMinutes: 1740, severity: "LIMIT_EXCEEDED", exceededMinutes: 60 },
        warnings: [], needsConfirmation: true, maxAdditionalMinutes: 0, maxAdditionalDate: "2026-12-16"
    }, { editing: true });
    assert.equal(m.minutes, "Ca này 7 giờ (qua nửa đêm)");
    assert.deepEqual(m.blocking, ["Ca này trùng giờ với ca ở Lawson 18/12 18:00–22:00."]);
    assert.equal(m.after, "7 ngày 10–16/12: 29 giờ / 28 giờ sau khi sửa ca này");
    // an edit: the same window without the shift being edited (a server without addedMinutes: no "tính" part)
    assert.equal(m.before, "Không tính ca đang sửa: 20 giờ · vượt 1 giờ");
    assert.equal(m.startDayNote, "");
    assert.deepEqual(m.others, []);
    assert.equal(m.level.label, "Vượt giới hạn");
    assert.equal(m.capacity, "Ngày 16/12 không còn giờ trong giới hạn nếu không đổi lịch khác (không tính ca đang sửa).");
    assert.equal(m.confirm, true);
    const plain = V.checkModel({ minutes: 240, maxAdditionalMinutes: 270, maxAdditionalDate: "2026-12-17" });
    assert.equal(plain.capacity, "Tối đa 4 giờ 30 phút vào ngày 17/12 nếu không đổi lịch khác.");
    assert.equal(plain.after, "");
    assert.equal(V.summaryLine({ rule: "VACATION_DAY", from: "2026-12-26", to: "2026-12-26", forecastMinutes: 480, limitMinutes: 480 }),
        "Ngày 26/12 (kỳ nghỉ dài): 8 giờ / 8 giờ");
});

test("checkModel: the simulation speaks of its own date, before + added = after (QA report BUG-W002 / BUG-W003)", () => {
    const day = (minutes, severity) => ({ rule: "VACATION_DAY", from: "2026-12-25", to: "2026-12-25", limitMinutes: 480,
        forecastMinutes: minutes, remainingMinutes: Math.max(0, 480 - minutes), exceededMinutes: Math.max(0, minutes - 480), severity });
    const m = V.checkModel({
        minutes: 479, before: day(0, "NORMAL"), after: day(479, "NORMAL"), addedMinutes: 479, allocation: "SPLIT",
        warnings: [],
        otherWarnings: [{ code: "VACATION_DAY_REACHED", severity: "LIMIT_REACHED", ruleCode: "VACATION_DAY",
            from: "2026-12-27", to: "2026-12-27", message: "Ngày 27/12 (kỳ nghỉ dài): tổng giờ dự kiến đạt đúng giới hạn 8 giờ/ngày." }]
    });
    assert.equal(m.after, "Ngày 25/12 (kỳ nghỉ dài): 7 giờ 59 phút / 8 giờ sau khi thêm ca này");
    assert.equal(m.level.label, "Chưa đến mức nhắc");
    assert.equal(m.before, "Trước khi thêm ca: 0 phút · ca này thêm 7 giờ 59 phút · còn 1 phút trong giới hạn");
    assert.equal(m.startDayNote, "");
    assert.equal(m.warnings.length, 0);
    assert.equal(m.others.length, 1);
    assert.equal(m.others[0].level.label, "Đạt đúng giới hạn");

    const reached = V.checkModel({ minutes: 480, before: day(0, "NORMAL"), after: day(480, "LIMIT_REACHED"), addedMinutes: 480 });
    assert.equal(reached.before, "Trước khi thêm ca: 0 phút · ca này thêm 8 giờ · còn 0 phút trong giới hạn");
    const edited = V.checkModel({ minutes: 300, before: day(180, "NORMAL"), after: day(480, "LIMIT_REACHED"), addedMinutes: 300 },
        { editing: true });
    assert.equal(edited.before, "Không tính ca đang sửa: 3 giờ · ca này tính 5 giờ · còn 0 phút trong giới hạn");

    // a night shift read on its start date (the stricter way): said under the result
    const night = V.checkModel({ minutes: 480, crossesMidnight: true, before: day(0, "NORMAL"),
        after: day(480, "LIMIT_REACHED"), addedMinutes: 480, allocation: "START_DAY" });
    assert.equal(night.startDayNote, V.START_DAY_NOTE);
    for (const phrase of ["hợp pháp", "an toàn", "được phép làm", "không vi phạm", "tuân thủ", "chắc chắn"]) {
        assert.ok(!V.START_DAY_NOTE.toLowerCase().includes(phrase), phrase);
        assert.ok(!m.before.toLowerCase().includes(phrase), phrase);
    }
    // nothing to compare: no before line, no note
    const none = V.checkModel({ minutes: 120, allocation: null });
    assert.equal(none.before, "");
    assert.equal(none.startDayNote, "");
});

test("copyItems: only OK items are copyable, with a reason otherwise", () => {
    const items = V.copyItems({
        items: [
            { sourceShiftId: 1, placeName: "Lawson", colorIndex: 0, start: "2026-12-21T18:00", end: "2026-12-21T22:00", minutes: 240, status: "OK" },
            { sourceShiftId: 2, placeName: "Yamato", colorIndex: 2, start: "2026-12-22T22:00", end: "2026-12-23T06:00", minutes: 420, status: "OVERLAP" },
            { sourceShiftId: 3, placeName: "Gia sư", colorIndex: 4, start: "2026-12-23T10:00", end: "2026-12-23T12:00", minutes: 120, status: "SOMETHING_NEW" }
        ]
    });
    assert.deepEqual(items.map((i) => i.ok), [true, false, false]);
    assert.equal(items[0].day, "T2 21/12");
    assert.equal(items[1].reason, "Trùng giờ với một ca khác");
    assert.equal(items[1].nextDay, true);
    assert.equal(items[2].reason, "Không chép được");
});

test("statsModel scales bars and places the 28-hour line by week only", () => {
    const week = V.statsModel({
        by: "WEEK", limitMinutes: 1680,
        buckets: [
            { label: "07–13/12", actualMinutes: 1500, plannedMinutes: 0, forecastMinutes: 1500, vacationDays: 0 },
            { label: "14–20/12", actualMinutes: 600, plannedMinutes: 1200, forecastMinutes: 1800, vacationDays: 0 }
        ]
    });
    assert.equal(week.markerPct, Math.round((1680 / 1932) * 1000) / 10);
    assert.equal(week.bars[1].over, true);
    assert.equal(week.bars[1].overText, "vượt 2 giờ");
    assert.equal(week.bars[1].clock, "30:00");
    assert.equal(V.statsModel({ by: "WEEK", buckets: [{ start: "2026-12-07", end: "2026-12-13", forecastMinutes: 0 }] }).bars[0].clock, "");
    assert.equal(week.bars[0].over, false);
    const month = V.statsModel({ by: "MONTH", buckets: [{ start: "2026-12-01", end: "2026-12-31", actualMinutes: 6000, plannedMinutes: 0, forecastMinutes: 6000 }] });
    assert.equal(month.markerPct, null);
    assert.equal(month.bars[0].actualPct, 100);
    assert.equal(month.bars[0].over, false);
    assert.equal(month.bars[0].label, "01–31/12");
});

// ---------------------------------------------------------------- export, vacations

test("export presets and the download address", () => {
    assert.deepEqual(V.exportPresetRange("3m", "2026-12-16"), { from: "2026-09-17", to: "2026-12-16" });
    assert.deepEqual(V.exportPresetRange("month", "2026-12-16"), { from: "2026-12-01", to: "2026-12-31" });
    assert.deepEqual(V.exportPresetRange("lastMonth", "2026-12-16"), { from: "2026-11-01", to: "2026-11-30" });
    assert.equal(V.exportRangeProblem("", "2026-12-16"), "Hãy chọn ngày bắt đầu và ngày kết thúc.");
    assert.equal(V.exportRangeProblem("2026-12-16", "2026-12-15"), "Ngày kết thúc phải sau ngày bắt đầu.");
    assert.equal(V.exportRangeProblem("2025-01-01", "2026-12-16"), "Khoảng ngày tối đa 400 ngày.");
    assert.equal(V.exportRangeProblem("2026-12-16", "2026-12-16"), null);
    assert.equal(V.exportHref({ from: "2026-09-17", to: "2026-12-16" }),
        "/api/me/work/export?from=2026-09-17&to=2026-12-16&include=COMPLETED&note=false");
    assert.equal(V.exportHref({ from: "2026-12-01", to: "2026-12-31", completedOnly: false, withNote: true }),
        "/api/me/work/export?from=2026-12-01&to=2026-12-31&include=ALL&note=true");
});

test("vacationLine", () => {
    assert.equal(V.vacationLine({ startDate: "2026-12-24", endDate: "2027-01-07", days: 15 }), "24/12/2026–07/01/2027 · 15 ngày");
    assert.equal(V.vacationLine({ startDate: "2026-08-01", endDate: "2026-08-31" }), "01/08/2026–31/08/2026 · 31 ngày");
});

// ---------------------------------------------------------------- the page's wording (BR-W15) and parity

test("the page never uses a forbidden phrase (WorkWarnings.FORBIDDEN_PHRASES)", () => {
    const phrases = forbiddenPhrases();
    assert.ok(phrases.length >= 6 && phrases.includes("an toàn"), "phrase list read from WorkWarnings.java");
    const files = Object.fromEntries(WORK_FILES.map((name) => [name, read(`${STATIC}${name}`)]));
    files["assets/js/pages/home.js (Giờ làm tuần này)"] = homeWorkCard();
    for (const [name, text] of Object.entries(files)) {
        const lower = text.normalize("NFC").toLocaleLowerCase("vi");
        for (const phrase of [...phrases, ...MONEY_PHRASES]) {
            assert.ok(!lower.includes(phrase.normalize("NFC").toLocaleLowerCase("vi")), `${name} contains “${phrase}”`);
        }
    }
});

test("the disclaimer is the server's text", () => {
    assert.equal(V.DISCLAIMER, javaString("DISCLAIMER"));
});

test("the navigation has the Sổ làm thêm row and the client has the work calls", () => {
    const header = read(`${STATIC}assets/js/components/site-header.js`);
    assert.match(header, /\["work", "Sổ làm thêm", "schedule", "\/work", false, 0\]/);
    const client = read(`${STATIC}assets/js/api/client.js`);
    for (const name of ["workOverview", "workPlaces", "workSaveShift", "workConfirmShift", "workCheckShift", "workCopyWeek",
        "workVacations", "workDeleteVacation", "workStatistics", "workDeletePlace",
        "workWages", "workSaveWage", "workDeleteWage", "workIncome", "workPayRecords", "workSavePayRecord",
        "workDeletePayRecord", "workTemplates", "workSaveTemplate", "workDeleteTemplate", "workApplyTemplates",
        "workSummary", "workSettings", "workSaveSettings", "workCreateCalendarFeed", "workDeleteCalendarFeed"]) {
        assert.match(client, new RegExp(`\\b${name}: \\(`), name);
    }
});

test("warnings fold after 4 (Lời nhắc after 2) in the server's order", () => {
    const list = Array.from({ length: 7 }, (_, i) => i);
    assert.deepEqual(V.foldList(list, V.WARN_FOLD.main, false), { shown: [0, 1, 2, 3], hidden: 3, foldable: true });
    assert.deepEqual(V.foldList(list, V.WARN_FOLD.main, true), { shown: list, hidden: 3, foldable: true });
    assert.deepEqual(V.foldList([0, 1], V.WARN_FOLD.info, false), { shown: [0, 1], hidden: 0, foldable: false });
    assert.deepEqual(V.foldList([0, 1, 2], V.WARN_FOLD.info, false).shown, [0, 1]);
    assert.deepEqual(V.foldList(undefined, 4, false), { shown: [], hidden: 0, foldable: false });
});

test("only a positive shiftId is a saved shift; −k is the k-th copy-week preview item", () => {
    for (const id of [0, -1, -3, "abc", null, undefined, 1.5]) assert.equal(V.realShiftId(id), null, String(id));
    assert.equal(V.realShiftId("640"), 640);
    const items = [
        { sourceShiftId: 11, start: "2026-12-14T18:00", end: "2026-12-14T22:00", placeName: "Lawson Nippori" },
        { sourceShiftId: 12, start: "2026-12-18T22:00", end: "2026-12-19T06:00", placeName: "Yamato kho Kawaguchi" }
    ];
    assert.equal(V.previewItemOf(-1, items), items[0]);
    assert.equal(V.previewItemOf(-2, items), items[1]);
    assert.equal(V.previewItemOf(-3, items), null);
    assert.equal(V.previewItemOf(0, items), null);
    assert.equal(V.previewItemOf(12, items), null);
    const warning = { code: "LABOR_BREAK_INFO", severity: "INFO", from: "2026-12-18", to: "2026-12-18", shiftId: -2 };
    assert.equal(V.warningModel(warning, { items }).shiftRef, "Ca chép sang: T6 18/12 · 22:00–06:00 (+1 ngày) · Yamato kho Kawaguchi");
    assert.equal(V.warningModel(warning).shiftRef, "");
    assert.equal(V.warningModel({ ...warning, shiftId: 640 }, { items }).shiftRef, "");
});

test("splitParts shares the break as the server's SPLIT rule", () => {
    assert.deepEqual(V.splitParts("2026-12-18T22:00", "2026-12-19T06:00", 60),
        [{ date: "2026-12-18", minutes: 105 }, { date: "2026-12-19", minutes: 315 }]);
    assert.deepEqual(V.splitParts("2026-12-18T09:00", "2026-12-18T17:00", 60), [{ date: "2026-12-18", minutes: 420 }]);
    // remainder to the larger remainder, ties to the earlier date
    assert.deepEqual(V.splitParts("2026-12-31T23:00", "2027-01-01T01:00", 15),
        [{ date: "2026-12-31", minutes: 52 }, { date: "2027-01-01", minutes: 53 }]);
    assert.deepEqual(V.splitParts("2026-12-18T22:00", "2026-12-19T00:00", 0), [{ date: "2026-12-18", minutes: 120 }]);
    assert.deepEqual(V.splitParts("2028-02-28T20:00", "2028-02-29T04:00", 45),
        [{ date: "2028-02-28", minutes: 217 }, { date: "2028-02-29", minutes: 218 }]);
    assert.deepEqual(V.splitParts("bad", "2026-12-19T06:00", 0), []);
});

test("a date names the minutes it holds from a night shift of the day before", () => {
    const night = { id: 7, state: "PLANNED", start: "2026-12-18T22:00", end: "2026-12-19T06:00", breakMinutes: 60 };
    const days = [
        { date: "2026-12-18", forecastMinutes: 105, shifts: [night] },
        { date: "2026-12-19", forecastMinutes: 315, shifts: [] },
        { date: "2026-12-20", forecastMinutes: 735, shifts: [
            { id: 8, state: "PLANNED", start: "2026-12-20T09:00", end: "2026-12-20T16:00", breakMinutes: 0 }] }
    ];
    const m = V.weekModel({ today: "2026-12-16", weekStart: "2026-12-18", weekEnd: "2026-12-20", days });
    assert.equal(m.days[0].carried, null);
    assert.deepEqual(m.days[1].carried, { minutes: 315, from: "2026-12-18", text: "gồm 5 giờ 15 phút của ca từ 18/12" });
    assert.equal(m.days[2].carried, null);
    // a cancelled night shift carries nothing
    const cancelled = V.carriedInto(days[1], [{ ...night, state: "CANCELLED" }]);
    assert.equal(cancelled, null);
    // the first date of the week has no day before in the overview: what its total holds beyond its own shifts
    assert.deepEqual(V.carriedInto(days[2]), { minutes: 315, from: "2026-12-19", text: "gồm 5 giờ 15 phút của ca từ 19/12" });
    assert.equal(V.carriedInto({ date: "2026-12-21", forecastMinutes: 0, shifts: [] }), null);
});

test("copyItems puts a warning about a copied shift (shiftId −k) under the k-th item", () => {
    const preview = {
        items: [
            { sourceShiftId: 11, start: "2026-12-14T18:00", end: "2026-12-14T22:00", status: "EXISTS", placeName: "Lawson" },
            { sourceShiftId: 12, start: "2026-12-16T08:00", end: "2026-12-16T15:30", breakMinutes: 30, status: "OK", placeName: "Sukiya" }
        ],
        warnings: [
            { code: "LABOR_BREAK_INFO", severity: "INFO", shiftId: -2, message: "Ca 16/12 08:00 làm 7 giờ nhưng chỉ nghỉ 30 phút; …" },
            { code: "TERM_WEEK_WARNING", severity: "WARNING", shiftId: null, message: "Tổng giờ dự kiến …" },
            { code: "LABOR_BREAK_INFO", severity: "INFO", shiftId: 0, message: "the proposed shift" },
            { code: "LABOR_BREAK_INFO", severity: "INFO", shiftId: 2, message: "a saved shift with id 2" }
        ]
    };
    const items = V.copyItems(preview);
    assert.deepEqual(items[0].warnings, []);
    assert.equal(items[1].warnings.length, 1);
    assert.equal(items[1].warnings[0].message, "Ca 16/12 08:00 làm 7 giờ nhưng chỉ nghỉ 30 phút; …");
    assert.equal(items[1].warnings[0].level.tone, "info");
    assert.deepEqual(V.copyItems({ items: preview.items }).map((i) => i.warnings), [[], []]);
});

test("\"Xem cảnh báo\" leads to the first card of the coming dates' level", () => {
    const cards = [
        { severity: "LIMIT_EXCEEDED", code: "TERM_WEEK_EXCEEDED", from: "2026-12-08", to: "2026-12-14" },
        { severity: "LIMIT_EXCEEDED", code: "TERM_WEEK_EXCEEDED", from: "2026-12-12", to: "2026-12-18" },
        { severity: "WARNING", code: "TERM_WEEK_WARNING", from: "2026-12-14", to: "2026-12-20" }
    ];
    assert.equal(V.warningTargetIndex(cards, "LIMIT_EXCEEDED", "2026-12-16"), 1);
    assert.equal(V.warningTargetIndex(cards, "LIMIT_EXCEEDED", "2026-12-30"), 0);
    assert.equal(V.warningTargetIndex(cards, "WARNING", "2026-12-16"), 2);
    assert.equal(V.warningTargetIndex(cards, "LIMIT_REACHED", "2026-12-16"), 0);
    assert.equal(V.warningTargetIndex([], "WARNING", "2026-12-16"), -1);
    assert.equal(V.warningTargetIndex([{ severity: "LIMIT_EXCEEDED", code: "PROHIBITED_WORKPLACE", from: "2026-12-16", to: "2026-12-16" }],
        "LIMIT_EXCEEDED", "2026-12-16"), 0);
});

// ---------------------------------------------------------------- Phase 1b–3: night break, templates, calendar, Home

test("the night break of a shift: optional minutes, the counted side", () => {
    assert.equal(V.parseOptionalMinutes(""), null);
    assert.equal(V.parseOptionalMinutes("  "), null);
    assert.equal(V.parseOptionalMinutes("30"), 30);
    assert.equal(V.parseOptionalMinutes(0), 0);
    for (const bad of ["-5", "1.5", "abc", "12345"]) assert.ok(Number.isNaN(V.parseOptionalMinutes(bad)), bad);
    assert.equal(V.nightBreakOf({ status: "PLANNED", plannedNightBreakMinutes: 30, actualNightBreakMinutes: 45 }), 30);
    assert.equal(V.nightBreakOf({ status: "COMPLETED", plannedNightBreakMinutes: 30, actualNightBreakMinutes: 45 }), 45);
    assert.equal(V.nightBreakOf({ status: "COMPLETED", plannedNightBreakMinutes: 30, actualNightBreakMinutes: null }), null);
    assert.equal(V.nightBreakOf({ status: "PLANNED", nightBreakMinutes: 15 }), 15);       // a server with one field
    assert.equal(V.nightBreakOf({ status: "PLANNED" }), null);
    // the body of a shift keeps exactly its Phase 1 keys (the night break is sent beside it)
    assert.deepEqual(Object.keys(V.shiftPayload({ placeId: 1, date: "2026-12-14", startTime: "18:00", endTime: "02:00",
        breakMinutes: "30", nightBreakMinutes: "15" })).sort(), ["breakMinutes", "end", "note", "start", "workPlaceId"]);
    const view = V.shiftView({ id: 1, start: "2026-12-14T18:00", end: "2026-12-15T02:00", state: "PLANNED", minutes: 450,
        nightMinutes: 210, nightEstimated: true, templateId: 4 });
    assert.equal(view.nightMinutes, 210);
    assert.equal(view.nightEstimated, true);
    assert.equal(view.fromTemplate, true);
});

test("weekdays of a template", () => {
    assert.deepEqual(V.normalizeWeekdays([5, 1, 3, 3, 9, 0, "2", null]), [1, 2, 3, 5]);
    assert.deepEqual(V.normalizeWeekdays(undefined), []);
    assert.equal(V.weekdaysText([1, 3, 5]), "T2, T4, T6");
    assert.equal(V.weekdaysText([1, 2, 3, 4, 5]), "T2–T6");
    assert.equal(V.weekdaysText([1, 2]), "T2, T3");
    assert.equal(V.weekdaysText([6, 7]), "T7, CN");
    assert.equal(V.weekdaysText([1, 2, 3, 5, 6, 7]), "T2–T4, T6–CN");
    assert.equal(V.weekdaysText([7, 6, 5, 4, 3, 2, 1]), "Mỗi ngày");
    assert.equal(V.weekdaysText([]), "");
    assert.deepEqual(V.WEEKDAY_OPTIONS.map((d) => d.value), [1, 2, 3, 4, 5, 6, 7]);
    assert.equal(V.WEEKDAY_OPTIONS[6].label, "CN");
});

test("a template: list view, problems and body", () => {
    const view = V.templateView({ id: 3, name: "", placeName: "Lawson", colorIndex: 2, weekdays: [1, 3, 5], start: "22:00",
        end: "05:00", crossesMidnight: true, breakMinutes: 60, minutes: 360, active: false, placeArchived: true });
    assert.equal(view.title, "Lawson");
    assert.equal(view.weekdays, "T2, T4, T6");
    assert.equal(view.time, "22:00–05:00");
    assert.equal(view.nextDay, true);
    assert.equal(view.minutes, "6 giờ");
    assert.equal(view.breakText, "nghỉ 1 giờ");
    assert.equal(view.active, false);
    assert.equal(view.color, "wk-c2");
    const good = { placeId: "2", name: " Ca tối ", weekdays: [5, 1], startTime: "18:00", endTime: "22:00", breakMinutes: "0",
        nightBreakMinutes: "", active: true };
    assert.deepEqual(V.templateProblems(good), []);
    assert.deepEqual(V.templateBody(good), { workPlaceId: 2, name: "Ca tối", weekdays: [1, 5], start: "18:00", end: "22:00",
        breakMinutes: 0, nightBreakMinutes: null, active: true });
    assert.equal(V.templateBody({ ...good, name: "", nightBreakMinutes: "30", active: false }).name, null);
    assert.equal(V.templateBody({ ...good, nightBreakMinutes: "30" }).nightBreakMinutes, 30);
    const bad = V.templateProblems({ placeId: "", name: "x".repeat(61), weekdays: [], startTime: "25:00", endTime: "", breakMinutes: "-1" });
    assert.deepEqual(bad.map(([f]) => f), ["workPlaceId", "name", "weekdays", "start", "end", "breakMinutes"]);
    assert.deepEqual(V.templateProblems({ ...good, breakMinutes: "240" }).map(([f]) => f), ["breakMinutes"]);
    // the night-window check of a template runs on a sample date, the end on the next day when it crosses midnight
    assert.deepEqual(V.templateSampleSpan("22:00", "05:00"), { start: "2001-01-01T22:00", end: "2001-01-02T05:00" });
    assert.deepEqual(V.templateSampleSpan("09:00", "17:00"), { start: "2001-01-01T09:00", end: "2001-01-01T17:00" });
});

test("templateItems: the key is the checkbox value, the statuses say why an item cannot be made", () => {
    const preview = {
        items: [
            { key: "4:2026-12-21", templateId: 4, templateName: "Ca tối", workPlaceId: 2, placeName: "Lawson", colorIndex: 1,
                date: "2026-12-21", start: "22:00", end: "05:00", minutes: 420, status: "OK" },
            { key: "4:2026-12-23", templateId: 4, templateName: "Ca tối", placeName: "Lawson", date: "2026-12-23",
                start: "22:00", end: "05:00", minutes: 420, status: "EXISTS", conflictShiftId: 77 },
            { key: "5:2026-12-23", templateId: 5, templateName: "", placeName: "Yamato", date: "2026-12-23",
                start: "23:00", end: "04:00", minutes: 300, status: "OVERLAP", conflictKey: "4:2026-12-23" },
            { key: "5:2026-12-24", templateId: 5, placeName: "Yamato", date: "2026-12-24", start: "09:00", end: "12:00",
                minutes: 180, status: "SOMETHING_NEW" }
        ],
        warnings: [{ shiftId: -1, severity: "WARNING", code: "TERM_WEEK", message: "Sắp đạt giới hạn." }]
    };
    const items = V.templateItems(preview);
    assert.deepEqual(items.map((i) => i.id), ["4:2026-12-21", "4:2026-12-23", "5:2026-12-23", "5:2026-12-24"]);
    assert.deepEqual(items.map((i) => i.ok), [true, false, false, false]);
    assert.equal(items[0].reason, "");
    assert.equal(items[0].name, "Ca tối");
    assert.equal(items[0].day, "T2 21/12");
    assert.equal(items[0].time, "22:00–05:00");
    assert.equal(items[0].nextDay, true);
    assert.equal(items[0].warnings.length, 1);
    assert.equal(items[1].reason, V.TEMPLATE_REASONS.EXISTS);
    assert.equal(items[2].reason, "Trùng giờ với một ca khác trong danh sách này");
    assert.equal(items[3].reason, "Không tạo được");
    assert.deepEqual(V.itemTimes({ date: "2026-12-31", start: "22:00", end: "05:00" }),
        { start: "2026-12-31T22:00", end: "2027-01-01T05:00" });
    assert.deepEqual(V.itemTimes({ start: "2026-12-31T22:00", end: "2027-01-01T05:00" }),
        { start: "2026-12-31T22:00", end: "2027-01-01T05:00" });
    // copy week keeps its own ids and reasons
    assert.equal(V.copyItems({ items: [{ sourceShiftId: 9, start: "2026-12-21T18:00", end: "2026-12-21T22:00", status: "OK" }] })[0].id, 9);
});

test("ranges of Áp dụng ca mẫu and of the calendar file", () => {
    assert.deepEqual(V.applyDefaultRange("2026-12-16"), { from: "2026-12-21", to: "2026-12-27" });
    assert.deepEqual(V.applyDefaultRange("2026-12-21"), { from: "2026-12-28", to: "2027-01-03" });
    assert.equal(V.applyRangeProblem("2026-12-01", "2027-01-31"), null);              // 62 dates
    assert.match(V.applyRangeProblem("2026-12-01", "2027-02-01"), /62/);              // 63
    assert.ok(V.applyRangeProblem("2026-12-10", "2026-12-09"));
    assert.ok(V.applyRangeProblem("", "2026-12-09"));
    assert.equal(V.rangeProblem("2026-12-01", "2026-12-01", 1), null);
    assert.deepEqual(V.calendarDefaultRange("2026-12-16"), { from: "2026-11-16", to: "2027-03-16" });
    assert.equal(V.calendarRangeProblem("2026-01-01", "2027-02-04"), null);           // 400 dates
    assert.match(V.calendarRangeProblem("2026-01-01", "2027-02-05"), /400/);
    const href = V.calendarHref({ from: "2026-11-16", to: "2027-03-16" });
    assert.equal(href, "/api/me/work/calendar.ics?from=2026-11-16&to=2027-03-16");
    const sneaky = new URL(V.calendarHref({ from: "2026-12-01&x=1", to: "2026-12-02" }), "https://senpaioi.com");
    assert.equal(sneaky.searchParams.get("from"), "2026-12-01&x=1");
    assert.equal(sneaky.searchParams.get("x"), null);
});

test("calendar subscription links: webcal and Google Calendar's add-by-URL page", () => {
    const feed = { url: "https://senpaioi.com/api/work/calendar/abcDEF123.ics", webcalUrl: "webcal://senpaioi.com/api/work/calendar/abcDEF123.ics" };
    assert.equal(V.webcalUrlOf(feed), feed.webcalUrl);
    assert.equal(V.webcalUrlOf({ url: feed.url }), "webcal://senpaioi.com/api/work/calendar/abcDEF123.ics");
    assert.equal(V.webcalUrlOf({ url: "javascript:alert(1)", webcalUrl: "javascript:x" }), null);
    assert.equal(V.webcalUrlOf({ webcalUrl: "webcal://x.test/a\" onclick=\"x" }), null);
    assert.equal(V.googleCalendarUrl(feed.webcalUrl),
        "https://calendar.google.com/calendar/r?cid=webcal%3A%2F%2Fsenpaioi.com%2Fapi%2Fwork%2Fcalendar%2FabcDEF123.ics");
    assert.equal(V.googleCalendarUrl("https://x.test/a.ics"), null);
    assert.equal(V.googleCalendarUrl(null), null);
    assert.equal(V.stampDate("2026-12-16T10:00:00Z"), "16/12/2026");
    assert.equal(V.stampDate("2026-12-16T20:00:00Z"), "17/12/2026");               // read in Japan time
    assert.equal(V.stampDate("2026-12-16T23:30:00"), "16/12/2026");
    assert.equal(V.stampDate("2026-12-16"), "16/12/2026");
    assert.equal(V.stampDate(null), "");
    assert.equal(V.stampDate("bad"), "");
});

test("workCardModel: the Home's card only with a workplace", () => {
    assert.equal(V.workCardModel(null), null);
    assert.equal(V.workCardModel({ hasPlaces: false }), null);
    const model = V.workCardModel({
        hasPlaces: true, today: "2026-12-16", status: "LIMIT_EXCEEDED", pendingCount: 2,
        current: { rule: "TERM_WEEK", from: "2026-12-10", to: "2026-12-16", limitMinutes: 1680, forecastMinutes: 1500,
            actualMinutes: 1200, remainingMinutes: 180, severity: "WARNING", actualSeverity: "NORMAL" },
        nextShift: { start: "2026-12-17T22:00", end: "2026-12-18T05:00", placeName: "Yamato", colorIndex: 3 },
        disclaimer: "D"
    });
    assert.equal(model.window.title, "7 ngày 10–16/12");
    assert.equal(model.window.figure, "25 giờ / 28 giờ");
    assert.equal(model.window.percent, 89);
    assert.equal(model.window.over, false);
    assert.equal(model.window.level.label, "Sắp đạt giới hạn");
    assert.match(model.window.sentence, /còn 3 giờ/);
    assert.equal(model.later.label, "Vượt giới hạn");
    assert.equal(model.pending, "2 ca chờ xác nhận");
    assert.equal(model.next.text, "T5 17/12 · 22:00–05:00 (+1 ngày)");
    assert.equal(model.next.placeName, "Yamato");
    assert.equal(model.disclaimer, "D");
    const quiet = V.workCardModel({ hasPlaces: true, status: "NORMAL", pendingCount: 0, current: null, nextShift: null });
    assert.deepEqual([quiet.window, quiet.later, quiet.pending, quiet.next], [null, null, "", null]);
    assert.equal(quiet.disclaimer, V.DISCLAIMER);
    const vacation = V.workCardModel({ hasPlaces: true, current: { rule: "VACATION_DAY", from: "2026-12-16", to: "2026-12-16",
        limitMinutes: 480, forecastMinutes: 540, remainingMinutes: 0, severity: "LIMIT_EXCEEDED" } });
    assert.equal(vacation.window.figure, "9 giờ / 8 giờ/ngày");
    assert.equal(vacation.window.over, true);
    assert.equal(vacation.window.percent, 100);
});

test("workCardModel: the Home's card shows this week Monday–Sunday and a worse window across two weeks", () => {
    const model = V.workCardModel({ hasPlaces: true, status: "LIMIT_EXCEEDED", pendingCount: 0, current: termWindow,
        thisWeek, thisWeekWorst: acrossWeeks, nextShift: null });
    assert.equal(model.window.title, "Tuần 14–20/12");
    assert.equal(model.window.figure, "18 giờ / 28 giờ");
    assert.equal(model.window.level.label, "Chưa đến mức nhắc");
    assert.equal(model.cross.where, "7 ngày 18–24/12 (vắt qua hai tuần)");
    assert.equal(model.later, null);
    const home = read(`${STATIC}assets/js/pages/home.js`);
    assert.match(home, /model\.cross \?/);
    const work = read(`${STATIC}assets/js/pages/work.js`);
    assert.match(work, /m\.cross \?/);
    assert.match(work, /data-window="cross"/);
});

test("the bell shows WORK_ALERT with the schedule badge; guide 39 links to /work for Members", async () => {
    const N = await import("../../main/resources/static/assets/js/lib/notif-view.js");
    assert.deepEqual(N.badgeOf({ type: "WORK_ALERT" }), ["schedule", "warn"]);
    const guide = read(`${STATIC}assets/js/pages/guide-browse.js`);
    assert.match(guide, /const WORK_GUIDE_ID = 39;/);
    assert.match(guide, /link\("", "\/work", "btn sm"\)/);
    // after `if (!viewer.member) return;`: guests and staff never get it
    assert.ok(guide.indexOf("WORK_GUIDE_ID) {") > guide.indexOf("if (!viewer.member) return;"));
});

/**
 * The new page modules and the Home card put API text into HTML only through esc() (same rule as work-qa's scan of
 * work.js): a bare `${value}` on an HTML line must be a local whose every `const x = …` is esc(…), or reviewed here.
 */
test("the Phase 1b–3 modules put no API text into HTML without esc()", () => {
    const REVIEWED_NEW = new Set([]);
    const sources = {
        "work-income.js": read(`${STATIC}assets/js/pages/work-income.js`),
        "work-templates.js": read(`${STATIC}assets/js/pages/work-templates.js`),
        "work-settings.js": read(`${STATIC}assets/js/pages/work-settings.js`),
        "home.js (work card)": homeWorkCard()
    };
    const problems = [];
    for (const [name, source] of Object.entries(sources)) {
        const escapedLocal = (identifier) => {
            const values = [...source.matchAll(new RegExp(`const ${identifier} = ([^;\\n]*)`, "g"))].map((m) => m[1]);
            return values.length > 0 && values.every((v) => v.startsWith("esc("));
        };
        source.split("\n").forEach((line, i) => {
            if (!line.includes("<")) return;
            for (const m of line.matchAll(/\$\{((?:[^{}]|\{[^{}]*\})*)\}/g)) {
                const expr = m[1].trim();
                if (/^(esc|ic)\(/.test(expr)) continue;
                if (/^[\w.]+( [+-] \d+)?$/.test(expr) && !REVIEWED_NEW.has(expr) && !(/^\w+$/.test(expr) && escapedLocal(expr))) {
                    problems.push(`${name}:${i + 1} \${${expr}}`);
                }
            }
        });
    }
    assert.deepEqual(problems, []);
});
