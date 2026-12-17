// QA of the "Sổ làm thêm" page's pure parts (lib/work-view.js), written apart from work-view.test.mjs:
// - wording parity with the server: the expected strings below were printed by the real Java class
//   com.sep490.vsa.feature.work.calc.WorkFormat (minutes, clock, range, date) on 15/12/2026, not typed by hand;
// - the shift form's next-day logic and request body over month, year and leap-day ends, checked against a plain
//   recount of the minutes between the two instants;
// - the CSV link and source links;
// - a scan of pages/work.js: no API string reaches innerHTML without esc().
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const V = await import("../../main/resources/static/assets/js/lib/work-view.js");
const WORK_JS = readFileSync(new URL("../../main/resources/static/assets/js/pages/work.js", import.meta.url), "utf8");

// ---------------------------------------------------------------- parity with WorkFormat (Java output)

/** minutes → [WorkFormat.minutes, WorkFormat.clock] as Java printed them. */
const JAVA_MINUTES = {
    0: ["0 phút", "0:00"], 1: ["1 phút", "0:01"], 7: ["7 phút", "0:07"], 45: ["45 phút", "0:45"],
    59: ["59 phút", "0:59"], 60: ["1 giờ", "1:00"], 61: ["1 giờ 1 phút", "1:01"], 90: ["1 giờ 30 phút", "1:30"],
    119: ["1 giờ 59 phút", "1:59"], 120: ["2 giờ", "2:00"], 435: ["7 giờ 15 phút", "7:15"],
    479: ["7 giờ 59 phút", "7:59"], 480: ["8 giờ", "8:00"], 481: ["8 giờ 1 phút", "8:01"],
    599: ["9 giờ 59 phút", "9:59"], 600: ["10 giờ", "10:00"], 1439: ["23 giờ 59 phút", "23:59"],
    1440: ["24 giờ", "24:00"], 1441: ["24 giờ 1 phút", "24:01"], 1679: ["27 giờ 59 phút", "27:59"],
    1680: ["28 giờ", "28:00"], 1681: ["28 giờ 1 phút", "28:01"], 1740: ["29 giờ", "29:00"],
    6000: ["100 giờ", "100:00"], 59999: ["999 giờ 59 phút", "999:59"], [-1]: ["-1 phút", "-0:01"],
    [-45]: ["-45 phút", "-0:45"], [-59]: ["-59 phút", "-0:59"], [-60]: ["-1 giờ", "-1:00"],
    [-61]: ["-1 giờ 1 phút", "-1:01"], [-90]: ["-1 giờ 30 phút", "-1:30"], [-1680]: ["-28 giờ", "-28:00"],
    [-1681]: ["-28 giờ 1 phút", "-28:01"], 2147483647: ["35791394 giờ 7 phút", "35791394:07"],
    [-2147483648]: ["-35791394 giờ 8 phút", "-35791394:08"]
};

/** [from, to, WorkFormat.range(from, to), WorkFormat.date(from)] as Java printed them. */
const JAVA_RANGES = [
    ["2026-12-15", "2026-12-21", "15–21/12", "15/12"],
    ["2026-11-28", "2026-12-04", "28/11–04/12", "28/11"],
    ["2026-12-29", "2027-01-04", "29/12/2026–04/01/2027", "29/12"],
    ["2026-12-15", "2026-12-15", "15/12", "15/12"],
    ["2028-02-23", "2028-02-29", "23–29/02", "23/02"],
    ["2028-02-29", "2028-03-06", "29/02–06/03", "29/02"],
    ["2027-12-31", "2028-01-01", "31/12/2027–01/01/2028", "31/12"],
    ["2026-01-01", "2026-12-31", "01/01–31/12", "01/01"],
    ["2026-12-01", "2026-12-09", "01–09/12", "01/12"]
];

test("formatMinutes and formatClock print what the server's WorkFormat prints", () => {
    for (const [value, [words, clock]] of Object.entries(JAVA_MINUTES)) {
        assert.equal(V.formatMinutes(Number(value)), words, `formatMinutes(${value})`);
        assert.equal(V.formatClock(Number(value)), clock, `formatClock(${value})`);
    }
});

test("formatRange and formatDate print what the server's WorkFormat prints", () => {
    for (const [from, to, range, date] of JAVA_RANGES) {
        assert.equal(V.formatRange(from, to), range, `formatRange(${from}, ${to})`);
        assert.equal(V.formatDate(from), date, `formatDate(${from})`);
    }
});

test("values the API never sends do not throw and read as zero or nothing", () => {
    for (const odd of [undefined, null, "", "abc", NaN, Infinity, {}, []]) {
        assert.equal(typeof V.formatMinutes(odd), "string");
        assert.equal(typeof V.formatClock(odd), "string");
    }
    assert.equal(V.formatMinutes(-0), "0 phút");
    assert.equal(V.formatRange("2026-02-30", "2026-03-01"), "01/03");
    assert.equal(V.formatRange("bad", "bad"), "");
});

// ---------------------------------------------------------------- dates

test("parseIsoDate accepts real dates only", () => {
    assert.deepEqual(V.parseIsoDate("2028-02-29"), { y: 2028, m: 2, d: 29 });
    for (const bad of ["2027-02-29", "2026-02-30", "2026-13-01", "2026-00-10", "2026-12-32", "2026-1-01",
        "2026-12-01T00:00", " 2026-12-01", "20261201", "", null, undefined, "2100-02-29"]) {
        assert.equal(V.parseIsoDate(bad), null, String(bad));
    }
    assert.deepEqual(V.parseIsoDate("2000-02-29"), { y: 2000, m: 2, d: 29 });
});

test("days, Mondays and months over month, year and leap-day ends", () => {
    assert.equal(V.addDays("2026-12-31", 1), "2027-01-01");
    assert.equal(V.addDays("2028-02-28", 1), "2028-02-29");
    assert.equal(V.addDays("2027-02-28", 1), "2027-03-01");
    assert.equal(V.addDays("2027-01-01", -1), "2026-12-31");
    assert.equal(V.mondayOf("2027-01-03"), "2026-12-28");   // Sunday → Monday of the year before
    assert.equal(V.mondayOf("2026-12-14"), "2026-12-14");
    assert.equal(V.mondayOf("2028-03-05"), "2028-02-28");
    assert.equal(V.daysBetween("2028-02-01", "2028-03-01"), 29);
    assert.equal(V.addMonths("2026-05-31", -3), "2026-02-28");
    assert.equal(V.addMonths("2028-03-31", -1), "2028-02-29");
    assert.deepEqual(V.monthBounds("2028-02-10"), { from: "2028-02-01", to: "2028-02-29" });
    assert.equal(V.weekdayShort("2026-12-20"), "CN");
    assert.equal(V.weekdayShort("2026-12-14"), "T2");
});

test("Japan's date turns at 15:00 UTC whatever the computer's zone", () => {
    assert.equal(V.japanNow(Date.UTC(2026, 11, 15, 14, 59)), "2026-12-15T23:59");
    assert.equal(V.japanNow(Date.UTC(2026, 11, 15, 15, 0)), "2026-12-16T00:00");
    assert.equal(V.japanToday(Date.UTC(2026, 11, 31, 15, 0)), "2027-01-01");
    assert.equal(V.japanToday(Date.UTC(2028, 1, 28, 15, 0)), "2028-02-29");
});

// ---------------------------------------------------------------- shift form

/** Minutes between two "yyyy-MM-ddTHH:mm" Japan times, counted with plain UTC arithmetic. */
function minutesBetween(start, end) {
    const ms = (t) => Date.UTC(+t.slice(0, 4), +t.slice(5, 7) - 1, +t.slice(8, 10), +t.slice(11, 13), +t.slice(14, 16));
    return (ms(end) - ms(start)) / 60000;
}

test("the next-day rule: an end not after the start is the next day, equal times are 24 hours", () => {
    const cases = [
        ["08:00", "17:00", false, 540], ["22:00", "06:00", true, 480], ["22:00", "00:00", true, 120],
        ["23:59", "00:00", true, 1], ["00:00", "00:00", true, 1440], ["08:00", "08:00", true, 1440],
        ["08:00", "08:01", false, 1], ["08:01", "08:00", true, 1439], ["00:00", "23:59", false, 1439]
    ];
    for (const [s, e, next, span] of cases) {
        assert.equal(V.endsNextDay(s, e), next, `${s}–${e}`);
        assert.equal(V.spanMinutes(s, e), span, `${s}–${e}`);
    }
    for (const [s, e] of [["24:00", "08:00"], ["8:00", "09:00"], ["", "09:00"], ["08:00", null], ["08:60", "09:00"]]) {
        assert.equal(V.endsNextDay(s, e), false, `${s}–${e}`);
        assert.ok(Number.isNaN(V.spanMinutes(s, e)), `${s}–${e}`);
    }
});

test("the request body's two instants are exactly the span the form shows, on every date end", () => {
    const dates = ["2026-12-31", "2026-11-30", "2027-02-28", "2028-02-28", "2028-02-29", "2027-03-13", "2026-12-14"];
    const times = [];
    for (let m = 0; m < 1440; m += 30) times.push(`${String(Math.floor(m / 60)).padStart(2, "0")}:${String(m % 60).padStart(2, "0")}`);
    times.push("23:59", "00:01");
    let checked = 0;
    for (const date of dates) {
        for (const s of times) {
            for (const e of times) {
                const body = V.shiftPayload({ placeId: 7, date, startTime: s, endTime: e, breakMinutes: "", note: "" });
                assert.equal(body.start, `${date}T${s}`);
                assert.ok(V.parseIsoDate(body.end.slice(0, 10)), body.end);
                const span = minutesBetween(body.start, body.end);
                assert.equal(span, V.spanMinutes(s, e), `${date} ${s}–${e}`);
                assert.ok(span >= 1 && span <= 1440, `${date} ${s}–${e} → ${span}`);
                checked++;
            }
        }
    }
    assert.ok(checked > 10000);
    assert.equal(V.shiftPayload({ placeId: 1, date: "2026-12-31", startTime: "22:00", endTime: "06:00" }).end,
        "2027-01-01T06:00");
    assert.equal(V.shiftPayload({ placeId: 1, date: "2028-02-28", startTime: "22:00", endTime: "06:00" }).end,
        "2028-02-29T06:00");
    assert.equal(V.shiftPayload({ placeId: 1, date: "2027-02-28", startTime: "22:00", endTime: "06:00" }).end,
        "2027-03-01T06:00");
});

test("the request body refuses to guess: bad break, place or date become null for the server to word", () => {
    const base = { placeId: "12", date: "2026-12-15", startTime: "08:00", endTime: "12:00", breakMinutes: "45", note: "  ca sáng  " };
    assert.deepEqual(V.shiftPayload(base), {
        workPlaceId: 12, start: "2026-12-15T08:00", end: "2026-12-15T12:00", breakMinutes: 45, note: "ca sáng"
    });
    for (const brk of ["1.5", "-5", "1e3", "１５", "abc", "12345", " 6 0 "]) {
        assert.equal(V.shiftPayload({ ...base, breakMinutes: brk }).breakMinutes, null, `break ${brk}`);
    }
    assert.equal(V.shiftPayload({ ...base, breakMinutes: " 60 " }).breakMinutes, 60);
    assert.equal(V.shiftPayload({ ...base, breakMinutes: null }).breakMinutes, 0);
    for (const place of ["abc", "0", "-3", "1.5", "", null]) {
        assert.equal(V.shiftPayload({ ...base, placeId: place }).workPlaceId, null, `place ${place}`);
    }
    for (const date of ["2026-02-30", "", "15/12/2026"]) {
        const body = V.shiftPayload({ ...base, date });
        assert.equal(body.start, null, `date ${date}`);
        assert.equal(body.end, null, `date ${date}`);
    }
    assert.equal(V.shiftPayload({ ...base, note: " \n\t " }).note, null);
    assert.equal(V.shiftPayload({ ...base, endTime: "" }).end, null);
    // the body never carries an owner or a status
    assert.deepEqual(Object.keys(V.shiftPayload(base)).sort(), ["breakMinutes", "end", "note", "start", "workPlaceId"]);
});

test("a shift ending at 00:00 is shown with +1 ngày and its form gives back the same times", () => {
    const shift = { id: 1, workPlaceId: 3, start: "2026-12-15T16:00", end: "2026-12-16T00:00", breakMinutes: 0, note: null };
    assert.deepEqual(V.shiftTime(shift), { text: "16:00–00:00", nextDay: true });
    const form = V.formFromShift(shift);
    assert.deepEqual(V.shiftPayload(form), {
        workPlaceId: 3, start: "2026-12-15T16:00", end: "2026-12-16T00:00", breakMinutes: 0, note: null
    });
    assert.equal(V.shiftTime({ start: "2026-12-31T22:00", end: "2027-01-01T06:00" }).nextDay, true);
});

// ---------------------------------------------------------------- links

test("the CSV link carries only the range and the two options, each in its own parameter", () => {
    const href = V.exportHref({ from: "2026-12-01&include=ALL&note=true", to: "2026-12-31", completedOnly: true });
    const query = new URLSearchParams(href.split("?")[1]);
    assert.equal(query.getAll("include").length, 1);
    assert.equal(query.get("include"), "COMPLETED");
    assert.equal(query.get("note"), "false");
    assert.equal(query.get("from"), "2026-12-01&include=ALL&note=true");
    assert.ok(href.startsWith("/api/me/work/export?"));
    assert.equal(V.exportRangeProblem("2026-01-01", "2027-02-04"), null);   // 400 days
    assert.match(V.exportRangeProblem("2026-01-01", "2027-02-05"), /400/);   // 401 days
    assert.ok(V.exportRangeProblem("2026-12-02", "2026-12-01"));
});

test("a source link is http(s) only and cannot leave its attribute", () => {
    assert.equal(V.safeUrl("https://www.moj.go.jp/isa/x.html"), "https://www.moj.go.jp/isa/x.html");
    for (const bad of ["javascript:alert(1)", "JAVASCRIPT:alert(1)", " javascript:alert(1)", "data:text/html,x",
        "https://x.test/\" onmouseover=\"alert(1)", "https://x.test/'x", "https://x.test/<b>", "//x.test/a",
        "https://x.test/a b", "vbscript:x", "http:/x", ""]) {
        assert.equal(V.safeUrl(bad), null, bad);
    }
});

// ---------------------------------------------------------------- work.js: API strings into HTML

/**
 * Every `${…}` of pages/work.js on a line that builds HTML ("<" on the line) and that is not esc(…) / ic(…) must be one
 * of the expressions reviewed by QA on 15/12/2026 (numbers, fixed strings, HTML already built from esc()); a new bare
 * interpolation fails here until someone reads it.
 */
const REVIEWED = new Set([
    "m.level ? m.level.tone : \"none\"", "m.meter.over ? \" over\" : \"\"", "m.meter.percent", "meter", "count",
    "list.length", "id", "name", "facts", "classes", "source", "i", "i + 1", "i === chosen ? \"checked\" : \"\"",
    "marker", "b.over ? \" over\" : \"\"", "b.actualPct", "b.plannedPct", "b.over ? \"▲\" : \"\"", "m.markerPct",
    "m.bars.length", "unit", "b.vacationDays", "byWeek ? \"tuần\" : \"tháng\"", "compact ? \" compact\" : \"\"",
    "levelBadge(m.level)", "item.ok ? \"\" : \" off\"", "item.ok ? \"checked\" : \"disabled\"",
    "Number(p.shiftCount) || 0", "p.archived ? \" archived\" : \"\"", "active.length", "activeMax", "places.length",
    "totalMax"
]);
/** Fields that hold text typed by a member or sent by the server. */
const API_TEXT = /(^|\.)(name|placeName|note|vacationName|message|title|reason|nameJa|nameEn|basisNote|sourceUrl|url|label|text|where|numbers|sub|figure|disclaimer|time|after|before|capacity|total|host|code|state|category|prefectureName)$/;

/** A bare local whose every `const x = …` in work.js is `esc(…)` (e.g. `const name = esc(p.name)`). */
function escapedLocal(identifier) {
    if (!/^\w+$/.test(identifier)) return false;
    const values = [...WORK_JS.matchAll(new RegExp(`const ${identifier} = ([^;\\n]*)`, "g"))].map((m) => m[1]);
    return values.length > 0 && values.every((v) => v.startsWith("esc("));
}

test("pages/work.js puts no API text into HTML without esc()", () => {
    const unreviewed = [];
    const bareApiText = [];
    WORK_JS.split("\n").forEach((line, i) => {
        if (!line.includes("<")) return;
        for (const m of line.matchAll(/\$\{((?:[^{}]|\{[^{}]*\})*)\}/g)) {
            const expr = m[1].trim();
            if (/^(esc|ic)\(/.test(expr)) continue;
            if (API_TEXT.test(expr) && !escapedLocal(expr)) bareApiText.push(`work.js:${i + 1} \${${expr}}`);
            // a bare value (identifier or property path, maybe with arithmetic) is the risky shape; ternaries of
            // fixed strings / ic() and `.map(renderer).join("")` build HTML whose own lines are scanned here too
            const bareValue = /^[\w.]+( [+-] \d+)?$/.test(expr);
            if (bareValue && !REVIEWED.has(expr) && !escapedLocal(expr)) unreviewed.push(`work.js:${i + 1} \${${expr}}`);
        }
    });
    assert.deepEqual(bareApiText, []);
    assert.deepEqual(unreviewed, []);
});
