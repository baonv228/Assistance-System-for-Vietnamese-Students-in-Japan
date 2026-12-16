// Independent QA of the "Sổ làm thêm" Phase 1b–3 browser helpers (contract docs/contribution/so-lam-them-hop-dong-
// phase-2-3.md §10), written from the contract only:
// - lib/work-money.js: formatYen (same wording as the Java Yen.format), nightSpanMinutes (as NightMinutes.span, checked
//   against a minute-by-minute count), incomeComponents (labels and order of the contract), thresholdLevelLabel;
// - wording: no string of the new modules says the member is legal / safe / tax exempt (BR-W15, REG-TAX-03);
// - a scan of the new page modules: API texts (names, messages, labels, notes, sources) never reach HTML without esc().
// A missing module fails with its name, not with an import error for the whole file.
import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";

const STATIC = new URL("../../main/resources/static/assets/js/", import.meta.url);
const MONEY_URL = new URL("lib/work-money.js", STATIC);
const NEW_MODULES = ["pages/work-income.js", "pages/work-templates.js", "pages/work-settings.js"];

let M = null;
let importError = null;
try {
    M = await import(MONEY_URL.href);
} catch (e) {
    importError = e;
}

function money() {
    assert.ok(M, `lib/work-money.js could not be loaded (not implemented yet?): ${importError && importError.message}`);
    return M;
}

// ---------------------------------------------------------------- formatYen = Yen.format

/** Expected strings follow com.sep490.vsa.feature.work.income.Yen.format (dot every three digits, " yên"). */
const YEN = [
    [0, "0 yên"], [1, "1 yên"], [12, "12 yên"], [100, "100 yên"], [999, "999 yên"], [1000, "1.000 yên"],
    [1005, "1.005 yên"], [12345, "12.345 yên"], [88000, "88.000 yên"], [96000, "96.000 yên"], [100000, "100.000 yên"],
    [150000, "150.000 yên"], [1234567, "1.234.567 yên"], [1780000, "1.780.000 yên"], [2000000, "2.000.000 yên"],
    [-1, "-1 yên"], [-999, "-999 yên"], [-1500, "-1.500 yên"], [-1234567, "-1.234.567 yên"],
    [9007199254740991, "9.007.199.254.740.991 yên"]
];

test("formatYen writes amounts like the server", () => {
    const { formatYen } = money();
    for (const [n, expected] of YEN) {
        assert.equal(formatYen(n), expected, `formatYen(${n})`);
    }
});

test("formatYen agrees with a plain grouping on random whole numbers", () => {
    const { formatYen } = money();
    let seed = 20261216;
    const next = () => (seed = (seed * 1103515245 + 12345) % 2147483648);
    for (let i = 0; i < 2000; i++) {
        const n = (next() % 2 === 0 ? 1 : -1) * Math.floor((next() / 2147483648) * 10 ** (next() % 13));
        const digits = String(Math.abs(n));
        const grouped = digits.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
        const expected = (n < 0 ? "-" : "") + grouped + " yên";
        assert.equal(formatYen(n), expected, `formatYen(${n})`);
    }
});

// ---------------------------------------------------------------- nightSpanMinutes = NightMinutes.span

function parse(iso) {
    const [d, t] = iso.split("T");
    const [y, mo, da] = d.split("-").map(Number);
    const [h, mi] = t.split(":").map(Number);
    return Date.UTC(y, mo - 1, da, h, mi);
}

function iso(ms) {
    const d = new Date(ms);
    const p = (x) => String(x).padStart(2, "0");
    return `${d.getUTCFullYear()}-${p(d.getUTCMonth() + 1)}-${p(d.getUTCDate())}T${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`;
}

/** Minutes of [start, end) whose wall-clock hour is 22, 23, 0, 1, 2, 3 or 4. */
function spanByMinute(startIso, endIso) {
    let n = 0;
    for (let t = parse(startIso); t < parse(endIso); t += 60000) {
        const h = new Date(t).getUTCHours();
        if (h >= 22 || h < 5) n++;
    }
    return n;
}

test("nightSpanMinutes: the contract's examples", () => {
    const { nightSpanMinutes } = money();
    const cases = [
        ["2026-12-01T18:00", "2026-12-02T02:00", 240],
        ["2026-12-01T21:00", "2026-12-01T23:00", 60],
        ["2026-12-01T04:00", "2026-12-01T06:00", 60],
        ["2026-12-01T22:00", "2026-12-02T05:00", 420],
        ["2026-12-01T05:00", "2026-12-01T22:00", 0],
        ["2026-12-01T23:00", "2026-12-02T23:00", 420],
        ["2026-12-31T22:00", "2027-01-01T03:00", 300],
        ["2028-02-28T21:57", "2028-02-29T05:03", 420],
        ["2026-12-01T21:57", "2026-12-01T22:03", 3],
        ["2026-12-01T09:00", "2026-12-01T09:00", 0],
        ["2026-12-01T10:00", "2026-12-01T09:00", 0]
    ];
    for (const [s, e, expected] of cases) {
        assert.equal(nightSpanMinutes(s, e), expected, `${s} → ${e}`);
    }
});

test("nightSpanMinutes agrees with a minute-by-minute count", () => {
    const { nightSpanMinutes } = money();
    let seed = 7;
    const next = () => (seed = (seed * 1103515245 + 12345) % 2147483648);
    for (let i = 0; i < 1500; i++) {
        const start = Date.UTC(2026, 0, 1) + (next() % (400 * 1440)) * 60000;
        const length = 1 + (next() % 1440);
        const s = iso(start);
        const e = iso(start + length * 60000);
        assert.equal(nightSpanMinutes(s, e), spanByMinute(s, e), `${s} → ${e}`);
    }
});

// ---------------------------------------------------------------- incomeComponents

test("incomeComponents lists the four parts of the money in the contract's order and words", () => {
    const { incomeComponents } = money();
    const parts = incomeComponents({
        shifts: 3, minutes: 480, baseYen: 8400, nightYen: 900, overtimeYen: 150, transportYen: 500, grossYen: 9950
    });
    assert.deepEqual(parts.map((p) => p.label), [
        "Lương theo giờ", "Phụ cấp làm đêm", "Phụ cấp làm thêm giờ (ước tính)", "Tiền đi lại"
    ]);
    assert.deepEqual(parts.map((p) => p.yen), [8400, 900, 150, 500]);
    assert.deepEqual(parts.map((p) => p.key), ["base", "night", "overtime", "transport"],
        "keys read from the contract's words base / night / overtime / transport");
    const sum = parts.reduce((a, p) => a + p.yen, 0);
    assert.equal(sum, 9950, "the parts add up to grossYen");
});

test("incomeComponents keeps zero parts and never invents money", () => {
    const { incomeComponents } = money();
    const parts = incomeComponents({ baseYen: 0, nightYen: 0, overtimeYen: 0, transportYen: 0, grossYen: 0 });
    assert.equal(parts.length, 4);
    for (const p of parts) {
        assert.equal(p.yen, 0, p.label);
        assert.equal(typeof p.yen, "number");
    }
    const big = incomeComponents({ baseYen: 9007199254740000, nightYen: 991, overtimeYen: 0, transportYen: 0,
        grossYen: 9007199254740991 });
    assert.equal(big[0].yen + big[1].yen, 9007199254740991, "whole yen, no floating point loss below 2^53");
});

// ---------------------------------------------------------------- thresholdLevelLabel

const BANNED = ["hợp pháp", "an toàn", "được phép làm", "không vi phạm", "tuân thủ", "chắc chắn", "miễn thuế",
    "không phải nộp thuế"];

function assertClean(text, where) {
    const lower = String(text).toLowerCase();
    for (const phrase of BANNED) {
        assert.ok(!lower.includes(phrase), `${where}: "${phrase}" in ${text}`);
    }
}

test("thresholdLevelLabel names the three levels differently and carefully", () => {
    const { thresholdLevelLabel } = money();
    const labels = ["BELOW", "NEAR", "OVER"].map((level) => thresholdLevelLabel(level));
    for (const [i, label] of labels.entries()) {
        assert.equal(typeof label, "string");
        assert.ok(label.trim().length > 0, `label of ${["BELOW", "NEAR", "OVER"][i]}`);
        assertClean(label, "thresholdLevelLabel");
    }
    assert.equal(new Set(labels).size, 3, `three different labels: ${labels.join(" / ")}`);
    assert.doesNotThrow(() => thresholdLevelLabel("UNKNOWN"));
});

// ---------------------------------------------------------------- wording and esc() of the new modules

function source(path) {
    const url = new URL(path, STATIC);
    assert.ok(existsSync(url), `${path} is missing (not implemented yet?)`);
    return readFileSync(url, "utf8");
}

/** The string literals of a script (quotes and template texts), comments left out. */
function literals(code) {
    const withoutComments = code.replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|[^:"'`\\])\/\/[^\n]*/g, "$1");
    const out = [];
    const re = /"((?:[^"\\\n]|\\.)*)"|'((?:[^'\\\n]|\\.)*)'|`((?:[^`\\]|\\.)*)`/g;
    let m;
    while ((m = re.exec(withoutComments))) {
        out.push(m[1] ?? m[2] ?? m[3]);
    }
    return out;
}

test("no text of the new modules says legal, safe or tax exempt", () => {
    for (const path of ["lib/work-money.js", ...NEW_MODULES]) {
        for (const text of literals(source(path))) {
            assertClean(text, path);
        }
    }
});

/** Fields of API answers that hold text typed by members, Admins or the sources. */
const API_TEXT = /\.(name|placeName|templateName|message|label|note|sourceUrl|url|webcalUrl|basis|title|disclaimer|incomeDisclaimer|prefectureName|groupName)\b/;

test("the new modules put no API text into HTML without esc()", () => {
    for (const path of NEW_MODULES) {
        const lines = source(path).split("\n");
        lines.forEach((line, i) => {
            if (!line.includes("<") && !/innerHTML|insertAdjacentHTML/.test(line)) return;
            // Innermost ${…} only: in `${c ? `<p>${esc(x)}</p>` : ""}` the condition c is never written out.
            for (const m of line.matchAll(/\$\{((?:(?!\$\{)[^}])*)\}/g)) {
                const expr = m[1].trim();
                if (/^(esc|ic|formatYen|safeUrl|escAttr)\(/.test(expr)) continue;
                assert.ok(!API_TEXT.test(expr), `${path}:${i + 1} puts \${${expr}} into HTML without esc()`);
            }
        });
    }
});

test("source links of the new modules open safely in a new tab", () => {
    for (const path of NEW_MODULES) {
        const code = source(path);
        for (const m of code.matchAll(/<a\b[^>]*target="_blank"[^>]*>/g)) {
            assert.match(m[0], /rel="[^"]*noopener[^"]*"/, `${path}: ${m[0]}`);
        }
    }
});
