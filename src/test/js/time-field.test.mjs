// <time-field> (components/time-field.js): the 24-hour reading and typing of lib/time-field.js, and that "Sổ làm thêm"
// no longer uses the browser's <input type="time"> (its AM/PM follows the browser's language; user request 16/12/2026).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const T = await import("../../main/resources/static/assets/js/lib/time-field.js");

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");

test("the panel offers the hours 00–23 and the minutes 00, 05 … 55, two digits each", () => {
    assert.equal(T.HOURS.length, 24);
    assert.equal(T.HOURS[0], "00");
    assert.equal(T.HOURS[23], "23");
    assert.deepEqual([...T.MINUTE_STEPS], ["00", "05", "10", "15", "20", "25", "30", "35", "40", "45", "50", "55"]);
    assert.ok(!T.HOURS.some((h) => /AM|PM|SA|CH/i.test(h)));
});

test("times from the API or an old input read as 24-hour HH:mm", () => {
    assert.deepEqual(T.parseTime24("18:06"), { hour: "18", minute: "06" });
    assert.deepEqual(T.parseTime24("8:5"), { hour: "08", minute: "05" });
    assert.deepEqual(T.parseTime24("00:00"), { hour: "00", minute: "00" });
    assert.deepEqual(T.parseTime24("23:59:30"), { hour: "23", minute: "59" });
    assert.deepEqual(T.parseTime24(" 22:00:00.000 "), { hour: "22", minute: "00" });
    assert.equal(T.normalizeTime24("9:30"), "09:30");
});

test("anything that is not a time of day reads as empty", () => {
    for (const bad of ["", null, undefined, "24:00", "12:60", "6:06 PM", "18h06", "1806", "18:", ":30", "ab:cd", 1806]) {
        assert.equal(T.parseTime24(bad), null, String(bad));
        assert.equal(T.normalizeTime24(bad), "", String(bad));
    }
});

test("the value while typing: only once the minutes have two digits", () => {
    assert.equal(T.readTimeTyped("22:30"), "22:30");
    assert.equal(T.readTimeTyped("7:30"), "07:30");
    assert.equal(T.readTimeTyped("00:00"), "00:00");
    for (const unfinished of ["", "2", "22", "22:", "22:3", "24:00", "12:60", "22:30:00", "2230", "22h30", null]) {
        assert.equal(T.readTimeTyped(unfinished), "", String(unfinished));
    }
});

test("on leaving the box, loose writing is tidied to HH:mm", () => {
    const cases = {
        "7": "07:00", "07": "07:00", "22": "22:00", "0": "00:00",
        "730": "07:30", "0730": "07:30", "2230": "22:30", "1806": "18:06", "000": "00:00",
        "7h": "07:00", "7 giờ": "07:00", "22h30": "22:30", "22H30": "22:30", "22g30": "22:30", "7 giờ 30 phút": "07:30",
        "22h30p": "22:30", "22.30": "22:30", "22 30": "22:30", "22:3": "22:03", "22:": "22:00",
        " 22:30 ": "22:30", "22:30:00": "22:30", "9:5": "09:05"
    };
    for (const [typed, time] of Object.entries(cases)) assert.equal(T.readTimeLoose(typed), time, typed);
    for (const bad of ["", "24", "2400", "24:00", "12:60", "960", "12345", "6:30 PM", "ab", "22:30x", ":30", null]) {
        assert.equal(T.readTimeLoose(bad), "", String(bad));
    }
});

test("typing digits adds the colon and never leaves a wrong hour or minute", () => {
    const cases = {
        "": "", "1": "1", "2": "2", "22": "22:", "223": "22:3", "2230": "22:30", "22305": "22:30",
        "0": "0", "07": "07:", "7": "07:", "730": "07:30", "9": "09:",
        "24": "24:", "2400": "24:00", "25": "25:", "2930": "29:30",
        "077": "07:07", "076": "07:06", "075": "07:5",
        "7h": "07:", "7:": "07:", "1.": "01:", "1 ": "01:", "22:h": "22:", "22h30": "22:30", "22::30": "22:30"
    };
    for (const [typed, shown] of Object.entries(cases)) assert.equal(T.maskTimeTyping(typed), shown, typed);
    // What the mask shows is what the value reads once the minutes are whole.
    assert.equal(T.readTimeTyped(T.maskTimeTyping("2230")), "22:30");
    assert.equal(T.readTimeTyped(T.maskTimeTyping("77")), "07:07");
    // An hour past 23 is never turned into another time ("2400" is not 02:40): the value stays empty.
    assert.equal(T.readTimeTyped(T.maskTimeTyping("2400")), "");
    assert.equal(T.readTimeLoose(T.maskTimeTyping("2400")), "");
});

test("the minutes' tab stop sits on the step at or just before the minute", () => {
    assert.equal(T.minuteStepOf("00"), "00");
    assert.equal(T.minuteStepOf("07"), "05");
    assert.equal(T.minuteStepOf("30"), "30");
    assert.equal(T.minuteStepOf("59"), "55");
    assert.equal(T.minuteStepOf("xx"), "00");
});

test("Sổ làm thêm asks every time of day with <time-field>, never with <input type=\"time\">", () => {
    const page = read("../../main/resources/static/pages/work.html");
    assert.doesNotMatch(page, /type=["']?time\b/i);
    for (const id of ["shift-start", "shift-end", "tpl-start", "tpl-end"]) {
        assert.match(page, new RegExp(`<time-field id="${id}" input-class="wk-input"[^>]*></time-field>`), id);
        assert.match(page, new RegExp(`<label for="${id}"`), `label of ${id}`);
    }
    for (const script of ["work.js", "work-templates.js"]) {
        const source = read(`../../main/resources/static/assets/js/pages/${script}`);
        assert.match(source, /^import "\.\.\/components\/time-field\.js";$/m, `${script} imports the element first`);
    }
});

test("<date-field> and <time-field> share one floating panel, never two copies of it", () => {
    for (const name of ["date-field", "time-field"]) {
        const source = read(`../../main/resources/static/assets/js/components/${name}.js`);
        assert.match(source, /^import \{ FieldPanel \} from "\.\/field-panel\.js";$/m, name);
        assert.doesNotMatch(source, /showPopover|pointerdown/, `${name} leaves the panel to field-panel.js`);
    }
});
