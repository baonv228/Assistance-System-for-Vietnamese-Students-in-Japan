// The Admin's activity log in words: every action code and kind of target the server writes has its Vietnamese name and
// its place in the filter, and only the answer to the newest choice of filters is drawn.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import {
    ACTION_CODES, actionBadgeClass, actionFilterOptions, actionLabel, hasTargetLabel, logRoleLabel, newestOnly,
    roleFilterOptions, targetText
} from "../../main/resources/static/assets/js/lib/admin-log-view.js";

const JAVA = fileURLToPath(new URL("../../main/java/", import.meta.url));
const read = (file) => readFileSync(join(JAVA, file), "utf8");

/** The arguments of a call, from just after its "(": split at the commas outside brackets and strings. */
function argumentsAt(text, from) {
    const args = [];
    let depth = 0;
    let start = from;
    for (let i = from; i < text.length; i++) {
        const c = text[i];
        if (c === '"') {
            i++;
            while (text[i] !== '"') i += text[i] === "\\" ? 2 : 1;
        } else if (c === "(" || c === "{") {
            depth++;
        } else if ((c === ")" || c === "}") && depth-- === 0) {
            return [...args, text.slice(start, i).trim()];
        } else if (c === "," && depth === 0) {
            args.push(text.slice(start, i).trim());
            start = i + 1;
        }
    }
    throw new Error("call without an end");
}

const LOG_SERVICE = "com/sep490/vsa/feature/admin/ActivityLogService.java";

/** The codes an argument can hold: its own strings, or the String constants it names (of its file or the log service). */
function codesIn(argument, text) {
    // of "active ? A : B" the condition holds no code
    const choices = argument.includes("?") ? argument.slice(argument.indexOf("?") + 1) : argument;
    const strings = [...choices.matchAll(/"([A-Z0-9_]+)"/g)].map((m) => m[1]);
    const constants = [...choices.replace(/"[^"]*"/g, "").matchAll(/\b[A-Z][A-Z0-9_]+\b/g)].map((m) => m[0]);
    for (const name of constants) {
        const value = new RegExp(`String ${name}\\s*=\\s*"([A-Z0-9_]+)"`);
        const found = value.exec(text) || value.exec(read(LOG_SERVICE));
        assert.ok(found, `the constant ${name} has a value`);
        strings.push(found[1]);
    }
    return strings;
}

/** Every place of the server that writes a row of the log. */
function writtenRows() {
    const rows = [];
    for (const file of readdirSync(JAVA, { recursive: true }).filter((f) => f.endsWith(".java"))) {
        if (file.endsWith("ActivityLogService.java")) continue;
        const text = read(file);
        for (const call of text.matchAll(/\.(recordLog|recordPlaceEvent)\(/g)) {
            const args = argumentsAt(text, call.index + call[0].length);
            const where = `${file}:${text.slice(0, call.index).split("\n").length}`;
            rows.push({
                where,
                actions: codesIn(args[1], text),
                target: args[2],
                targets: call[1] === "recordPlaceEvent" ? ["PLACE"] : codesIn(args[2], text)
            });
        }
    }
    return rows;
}

const optionValues = (html) => [...html.matchAll(/<option value="([^"]*)"/g)].map((m) => m[1]);

test("every action code the server writes has a Vietnamese label and a place in the filter", () => {
    const rows = writtenRows();
    assert.ok(rows.length > 50, `the calls are found (${rows.length})`);
    const offered = new Set(optionValues(actionFilterOptions()));
    for (const row of rows) {
        assert.ok(row.actions.length > 0, `${row.where}: the action is a code this test can read`);
        for (const code of row.actions) {
            assert.notEqual(actionLabel(code), code, `${row.where}: ${code} has no label in lib/admin-log-view.js`);
            assert.ok(offered.has(code), `${row.where}: ${code} is not in the filter`);
        }
    }
    const written = new Set(rows.flatMap((row) => row.actions));
    for (const code of ["GUIDE_CREATED", "GUIDE_UPDATED", "GUIDE_DELETED", "FAQ_CREATED", "FAQ_UPDATED", "FAQ_SHOWN",
        "FAQ_HIDDEN", "FAQ_SUGGESTION_SKIPPED", "SIGN_IN", "REPORT_REMOVED", "TAG_APPROVED", "KB_SYNCED"]) {
        assert.ok(written.has(code), `${code} is written by the server`);
    }
    assert.deepEqual(ACTION_CODES.filter((code) => !written.has(code)), [], "no label for a code nobody writes");
});

test("every kind of target the server writes has a Vietnamese name", () => {
    const dynamic = [];
    for (const row of writtenRows()) {
        if (row.targets.length === 0) dynamic.push(row);
        for (const type of row.targets) {
            assert.ok(hasTargetLabel(type), `${row.where}: ${type} has no name in lib/admin-log-view.js`);
        }
    }
    // Reported content keeps the kind of its report case
    assert.ok(dynamic.length > 0 && dynamic.every((row) => row.target === "c.targetType()"),
        JSON.stringify(dynamic.map((row) => [row.where, row.target])));
    for (const type of ["BLOG", "COMMENT", "REVIEW", "MESSAGE"]) assert.ok(hasTargetLabel(type), type);
});

test("labels tell the codes apart, in the table and in the filter", () => {
    assert.equal(new Set(ACTION_CODES).size, ACTION_CODES.length, "a code stands once");
    assert.equal(new Set(ACTION_CODES.map(actionLabel)).size, ACTION_CODES.length);
    const html = actionFilterOptions();
    const texts = [...html.matchAll(/<option value="[^"]*">([^<]*)</g)].map((m) => m[1]);
    assert.equal(new Set(texts).size, texts.length);
    assert.deepEqual(optionValues(html), ["", ...ACTION_CODES], "first every action, then each code once");
    assert.ok((html.match(/<optgroup /g) || []).length >= 5, "grouped");
});

test("an action, target or role without a name keeps its code instead of an empty cell", () => {
    assert.equal(actionLabel("SOMETHING_NEW"), "SOMETHING_NEW");
    assert.equal(actionBadgeClass("SOMETHING_NEW"), "");
    assert.equal(actionLabel("constructor"), "constructor");
    assert.equal(targetText({ targetType: "SOMETHING", targetId: 4 }), "SOMETHING #4");
    assert.equal(targetText({ targetType: "toString", targetId: null }), "toString");
    assert.equal(logRoleLabel("SOMEONE"), "SOMEONE");
});

test("targets and roles in words", () => {
    assert.equal(targetText({ targetType: "PLACE", targetId: 12 }), "Địa điểm #12");
    assert.equal(targetText({ targetType: "GUIDE", targetId: 0 }), "Cẩm nang #0");
    assert.equal(targetText({ targetType: "SETTING", targetId: null }), "Cấu hình");
    assert.equal(targetText({ targetType: null, targetId: null }), "-");
    assert.equal(logRoleLabel("ADMIN"), "Quản trị viên");
    assert.equal(logRoleLabel("MODERATOR"), "Kiểm duyệt viên");
    assert.equal(logRoleLabel("USER"), "Thành viên");
    assert.equal(logRoleLabel(null), "Chưa lưu");
    assert.deepEqual(optionValues(roleFilterOptions()), ["", "STAFF", "ADMIN", "MODERATOR", "ACADEMIC_MANAGER", "USER"]);
});

// ---------------------------------------------------------------- only the newest answer

/** A list whose requests are answered by hand, in any order. */
function loader() {
    const asked = [];
    const seen = [];
    let choice = "";
    const load = newestOnly(() => new Promise((resolve, reject) => asked.push({ choice, resolve, reject })), {
        busy: (on) => seen.push(on ? "busy" : "ready"),
        draw: (result) => seen.push(`draw ${result}`),
        fail: (error) => seen.push(`fail ${error.message}`)
    });
    return { asked, seen, choose: (value) => { choice = value; return load(); } };
}

test("an answer to an older choice that comes in last is not drawn", async () => {
    const list = loader();
    const first = list.choose("role=ADMIN");
    const second = list.choose("role=MODERATOR");
    list.asked[1].resolve("moderators");
    await second;
    list.asked[0].resolve("admins");
    await first;
    assert.deepEqual(list.seen, ["busy", "busy", "ready", "draw moderators"]);
});

test("the list stays busy when the older answer comes first, and only the newest is drawn", async () => {
    const list = loader();
    const first = list.choose("a");
    const second = list.choose("b");
    list.asked[0].resolve("old");
    await first;
    assert.deepEqual(list.seen, ["busy", "busy"]);
    list.asked[1].resolve("new");
    await second;
    assert.deepEqual(list.seen, ["busy", "busy", "ready", "draw new"]);
});

test("a late failure of an older choice does not replace the list, the newest one's does", async () => {
    const list = loader();
    const first = list.choose("a");
    const second = list.choose("b");
    list.asked[1].resolve("new");
    await second;
    list.asked[0].reject(new Error("too late"));
    await first;
    assert.deepEqual(list.seen, ["busy", "busy", "ready", "draw new"]);

    const third = list.choose("c");
    list.asked[2].reject(new Error("no connection"));
    await third;
    assert.deepEqual(list.seen.slice(4), ["busy", "ready", "fail no connection"]);
});
