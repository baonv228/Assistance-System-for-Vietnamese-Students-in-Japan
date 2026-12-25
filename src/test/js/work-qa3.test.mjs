// Independent QA of the "Bảng lương tháng" front (contract docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md
// §7.5, §8, §11.15, §11.16, coordinator resolution 10): file scans only, no DOM, no network. It checks that the new files
// exist and are covered by the module's wording scans, that no front file of the module uses a forbidden or tax-status
// phrase, that the browser computes no money, that API text reaches HTML only through esc(), that the client methods
// exist and that the settled Vietnamese texts appear as written.
import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";

const STATIC = "../../main/resources/static/";
const url = (path) => new URL(path, import.meta.url);
const read = (path) => readFileSync(url(path), "utf8");
const exists = (path) => existsSync(url(path));

const PAYROLL_PAGE = "assets/js/pages/work-payroll.js";
const PAYROLL_LIB = "assets/js/lib/work-payroll.js";
const NEW_FILES = [PAYROLL_PAGE, PAYROLL_LIB];
/** The files of the page before this feature (work-view.test.mjs WORK_FILES of 16/12/2026) plus the new ones. */
const OLD_FILES = ["pages/work.html", "assets/js/pages/work.js", "assets/js/pages/work-income.js",
    "assets/js/pages/work-settings.js", "assets/js/lib/work-view.js",
    "assets/js/lib/work-money.js", "assets/css/work.css"];
const FRONT_FILES = [...OLD_FILES, ...NEW_FILES];

/** WorkWarnings.FORBIDDEN_PHRASES, read from the Java source (one list for server and page). */
function forbiddenPhrases() {
    const java = read("../../main/java/com/sep490/vsa/feature/work/rules/WorkWarnings.java");
    const block = /FORBIDDEN_PHRASES\s*=\s*List\.of\(([^)]*)\)/s.exec(java);
    assert.ok(block, "WorkWarnings.FORBIDDEN_PHRASES not found");
    return [...block[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
}
/** §7.5: the five tax-status / take-home phrases, nothing allowed in front files. */
const TAX_PHRASES = ["miễn thuế", "không phải nộp thuế", "không cần nộp thuế", "không bị đánh thuế", "thực nhận"];

/** Missing files are named, so a run before the front agent delivers says exactly what is missing. */
function readAll(files) {
    const missing = files.filter((f) => !exists(`${STATIC}${f}`));
    assert.deepEqual(missing, [], `missing front files: ${missing.join(", ")}`);
    return Object.fromEntries(files.map((f) => [f, read(`${STATIC}${f}`)]));
}

/** JavaScript without comments, every string and template text replaced by "" (interpolations kept). */
function codeOnly(source) {
    let out = "";
    let i = 0;
    const n = source.length;
    const stack = []; // template nesting: brace depth inside each ${…}
    while (i < n) {
        const c = source[i];
        const next = source[i + 1];
        if (c === "/" && next === "/") {
            while (i < n && source[i] !== "\n") i++;
            continue;
        }
        if (c === "/" && next === "*") {
            const end = source.indexOf("*/", i + 2);
            i = end < 0 ? n : end + 2;
            out += " ";
            continue;
        }
        if (c === '"' || c === "'") {
            i++;
            while (i < n && source[i] !== c) i += source[i] === "\\" ? 2 : 1;
            i++;
            out += '""';
            continue;
        }
        if (c === "`" || (c === "}" && stack.length && stack[stack.length - 1] === 0)) {
            if (c === "}") stack.pop();
            i++;
            out += c === "}" ? ') + ""' : '""';
            while (i < n && source[i] !== "`") {
                if (source[i] === "\\") { i += 2; continue; }
                if (source[i] === "$" && source[i + 1] === "{") {
                    stack.push(0);
                    i += 2;
                    out += " + (";
                    break;
                }
                i++;
            }
            if (i < n && source[i] === "`") { i++; }
            continue;
        }
        if (stack.length) {
            if (c === "{") stack[stack.length - 1]++;
            if (c === "}") stack[stack.length - 1]--;
        }
        out += c;
        i++;
    }
    return out;
}

/** Text with JS string joins removed and white space folded, so a long text split over lines still matches. */
function folded(source) {
    return source.replace(/(["'`])\s*\+\s*\1/g, "").replace(/\s+/g, " ");
}

// ================================================================= files and wiring

test("the two new front files exist (§8.5)", () => {
    const missing = NEW_FILES.filter((f) => !exists(`${STATIC}${f}`));
    assert.deepEqual(missing, [], `missing: ${missing.join(", ")}`);
});

test("the module's own wording scan covers the new files (§8.5, §11.15)", () => {
    const view = read("./work-view.test.mjs");
    const block = /const WORK_FILES = \[([^\]]*)\]/s.exec(view);
    assert.ok(block, "WORK_FILES not found in work-view.test.mjs");
    const listed = [...block[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
    for (const file of NEW_FILES) assert.ok(listed.includes(file), `${file} not in WORK_FILES`);
});

test("client.js has the five payroll methods on the agreed addresses (§11.15)", () => {
    const client = read(`${STATIC}assets/js/api/client.js`);
    /** The definition of a method: from `name:` / `name(` to the next `work…:` definition or 400 characters. */
    const method = (name) => {
        const m = new RegExp(`\\b${name}\\s*(?::|\\()`).exec(client);
        assert.ok(m, `client.js has no ${name}`);
        const rest = client.slice(m.index + m[0].length, m.index + 400);
        const next = /\n\s*(?:\/\/[^\n]*\n\s*)*work[A-Z]\w*\s*[:(]/.exec(rest);
        return rest.slice(0, next ? next.index : rest.length);
    };
    assert.match(method("workPayroll"), /\/payroll/);
    assert.match(method("workPlacePayroll"), /\/places\/.*\/payroll/);
    assert.match(method("workSavePlacePayroll"), /\/places\/.*\/payroll/);
    assert.match(method("workSavePlacePayroll"), /PUT|put\(/);
    assert.match(method("workTaxSettings"), /\/tax-settings/);
    assert.match(method("workSaveTaxSettings"), /\/tax-settings/);
    assert.match(method("workSaveTaxSettings"), /PUT|put\(/);
});

test("the new files never call the network themselves (CLAUDE.md: through client.js)", () => {
    const files = readAll(NEW_FILES);
    for (const [name, source] of Object.entries(files)) {
        const code = codeOnly(source);
        assert.doesNotMatch(code, /\bfetch\s*\(/, `${name} calls fetch`);
        assert.doesNotMatch(code, /XMLHttpRequest|EventSource|sendBeacon/, `${name} opens a connection`);
    }
});

// ================================================================= wording (§7.5)

test("no front file of the module uses a forbidden or tax-status phrase, nothing allowed (§7.5)", () => {
    const phrases = [...forbiddenPhrases(), ...TAX_PHRASES];
    const files = readAll(FRONT_FILES);
    const problems = [];
    for (const [name, source] of Object.entries(files)) {
        const text = source.toLocaleLowerCase("vi");
        for (const phrase of phrases) {
            if (text.includes(phrase.toLocaleLowerCase("vi"))) problems.push(`${name}: “${phrase}”`);
        }
    }
    assert.deepEqual(problems, []);
});

test("the net label is the server's, never written in the page (§6.1 labels.netEstimate)", () => {
    const files = readAll(NEW_FILES);
    for (const [name, source] of Object.entries(files)) {
        assert.ok(!source.includes("Lương thực nhận dự kiến"), `${name} writes the server's label itself`);
    }
});

// ================================================================= the browser computes no money (§8, §11.16)

test("the payroll front holds no tax figure and does no money arithmetic (§8: the browser never computes money)", () => {
    const files = readAll(NEW_FILES);
    const problems = [];
    for (const [name, source] of Object.entries(files)) {
        const code = codeOnly(source);
        const rules = [
            [/\b1\.021\b/, "surtax 1.021"],
            [/\b0?\.0?3063\b|\b3063\b|\b3\.063\b/, "乙 rate 3.063 %"],
            [/\b740_?00[01]\b/, "table end 740,000"],
            [/\b(?:105|111)_?000\b/, "first row of a table"],
            [/\b150_?000\b/, "commuting cap"],
            [/[\w$.\])]*Yen\b[\])]*\s*[-*/%]\s*[\w$.(]/, "Yen value in - * / %"],
            [/[\w$)\]]\s*[-*/%]\s*[\w$.]*Yen\b/, "- * / % applied to a Yen value"],
            [/[\w$.]*Yen\b[\])]*\s*\+\s*\(?\s*[\w$.]*Yen\b/, "Yen + Yen"],
            [/[\w$.]*Yen\b\s*[-+*/]=/, "Yen compound assignment"],
            [/[-+*/]=\s*[\w$.]*Yen\b/, "a Yen value added into a total"],
            [/\.reduce\s*\([^;]*Yen/s, "reduce over Yen values"],
            [/Math\.(?:floor|round|ceil|trunc|min|max)\s*\([^;)]*Yen/, "Math on a Yen value"]
        ];
        for (const [re, what] of rules) {
            const m = re.exec(code);
            if (m) problems.push(`${name}: ${what} near “${code.slice(Math.max(0, m.index - 30), m.index + 40).trim()}”`);
        }
    }
    assert.deepEqual(problems, []);
});

// ================================================================= esc()

test("the payroll front puts API text into HTML only through esc() (§8)", () => {
    const files = readAll(NEW_FILES);
    const problems = [];
    for (const [name, source] of Object.entries(files)) {
        const escapedLocal = (identifier) => {
            const values = [...source.matchAll(new RegExp(`const ${identifier} = ([^;\\n]*)`, "g"))].map((m) => m[1]);
            return values.length > 0 && values.every((v) => v.startsWith("esc("));
        };
        source.split("\n").forEach((line, i) => {
            if (!line.includes("<")) return;
            for (const m of line.matchAll(/\$\{((?:[^{}]|\{[^{}]*\})*)\}/g)) {
                const expr = m[1].trim();
                if (/^(esc|ic)\(/.test(expr)) continue;
                if (/^[\w.]+( [+-] \d+)?$/.test(expr) && !(/^\w+$/.test(expr) && escapedLocal(expr))) {
                    problems.push(`${name}:${i + 1} \${${expr}}`);
                }
            }
        });
        assert.doesNotMatch(codeOnly(source), /\.innerHTML\s*\+?=\s*[\w$.]+\s*;/, `${name}: innerHTML from a bare value`);
    }
    assert.deepEqual(problems, []);
});

// ================================================================= texts settled in §8 and §11.16

test("the texts of §8 and §11.16 appear as written", () => {
    const all = folded(Object.values(readAll(FRONT_FILES)).join("\n"));
    const texts = [
        // §8.1 the monthly payslip
        "Bảng lương tháng (ước tính)", "Bảng lương đã nhận", "Tổng lương trước thuế", "Thu nhập chịu thuế",
        "đã trừ tiền đi lại / khoản không chịu thuế:", "Thuế cư trú", "Bảo hiểm", "Các khoản khấu trừ khác",
        "Tổng khấu trừ", "tra dòng", "Theo bảng lương bạn nhập: tổng", "sau khấu trừ (差引支給額)", "thuế đã trừ",
        "Đóng riêng (không trừ vào lương)", "Tháng này chưa có lương nào được trả.", "theo bảng lương đã nhập",
        // §8.2 a place's settings
        "Thuế và khấu trừ", "Trả chung bảng lương với…", "Không, nơi này trả riêng", "Dùng thông tin thuế của",
        "Bạn nhận lương bao lâu một lần?", "Mỗi tháng một lần", "Theo ngày hoặc theo tuần", "Chưa biết",
        "Lương được trả vào tháng nào?", "Trong tháng làm", "Tháng sau", "2 tháng sau",
        "Bạn đã nộp tờ khai 扶養控除等申告書 cho nơi này chưa?", "Đã nộp (cột 甲)", "Chưa, hoặc đã nộp cho nơi khác (cột 乙)",
        "甲 (kō): bạn đã nộp tờ khai 扶養控除等申告書 cho nơi làm này. Mỗi người chỉ nộp tờ khai cho một nơi. 乙 (otsu): "
            + "các nơi làm còn lại; thuế bị trừ nhiều hơn, phần trừ dư có thể được trả lại khi tự khai thuế (確定申告).",
        "Số người phụ thuộc trên tờ khai", "Trên tờ khai có đánh dấu ô 勤労学生 (sinh viên đi làm) không?",
        "Ngoài thuế thu nhập, bảng lương có trừ khoản nào nữa không?", "Không trừ gì thêm", "Có trừ", "Không trừ",
        "Số tiền mỗi tháng",
        // §8.3 general tax information
        "Thông tin thuế chung", "Ở Nhật từ 1 năm trở lên", "Dưới 1 năm", "Chưa phát sinh", "Tự nộp riêng",
        "Số tiền mỗi kỳ", "国民健康保険", "国民年金", "Đóng riêng", "Được miễn hoặc hoãn", "学生納付特例",
        // §8.4 pay record form
        "Các khoản khấu trừ trên bảng lương (không bắt buộc)", "Thuế thu nhập đã trừ (所得税)", "Thuế cư trú (住民税)",
        "Bảo hiểm y tế (健康保険)", "Bảo hiểm hưu trí (厚生年金)", "Bảo hiểm thất nghiệp (雇用保険)", "Khoản khấu trừ khác",
        "Khoản không chịu thuế khác (ngoài tiền đi lại)",
        // §11.16
        "một phần theo bảng lương đã nhập", "dưới dòng đầu của bảng thuế", "Khai thông tin thuế của",
        "Mở Thông tin thuế chung", "Sửa bảng lương tháng", "Sau khấu trừ (ước tính)"
    ];
    const missing = texts.filter((t) => !all.includes(t));
    assert.deepEqual(missing, []);
    // the heading is printed in capitals in the contract; CSS may raise it, so its letters are compared without case
    assert.ok(all.toLocaleLowerCase("vi").includes("các khoản khấu trừ"), "heading “CÁC KHOẢN KHẤU TRỪ”");
});

test("the payroll front never shows the datasets list nor computes a status (§11.16)", () => {
    const files = readAll(NEW_FILES);
    for (const [name, source] of Object.entries(files)) {
        const code = codeOnly(source);
        assert.doesNotMatch(code, /\.datasets\b/, `${name} reads datasets (not shown, §11.16)`);
    }
});
