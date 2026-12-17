// "Quy định làm thêm" (/admin/work-rules, Admin only): the regulatory figures "Sổ làm thêm" reads. API
// /api/admin/work/** (feature/work/admin/WorkRuleAdminController): versions of the work-hour and premium rules
// (append-only: a new version starts after the latest, only the latest of a rule that has an earlier one can be
// deleted, an edit never moves dates), minimum wages by prefecture and yearly income figures. Every row keeps its
// official source and whether it was verified. Values from the server go into HTML through esc(); a row's JSON sits
// in data-x.
import { initAdminPage, showModal, toast } from "../components/admin-layout.js";
import "../components/date-field.js";
import { esc, ic } from "../lib/ui.js";

const API = "/api/admin/work";
const TABS = [
    { key: "rules", label: "Quy định giờ làm và phụ cấp", icon: "gavel" },
    { key: "wages", label: "Lương tối thiểu", icon: "payments" },
    { key: "thresholds", label: "Mốc thu nhập", icon: "flag" }
];
const KIND_LABELS = { MINUTES: "Số phút", PERCENT: "Tỷ lệ (%)", YEN: "Số tiền (yên)", NONE: "Không có giá trị số" };
const APPLIES = { ALL: "Mọi người", STUDENT: "Chỉ người được 勤労学生控除" };
const CURRENT_WAGES = "";   // filter value of "Mức đang áp dụng của mọi tỉnh"
const NUMBER = new Intl.NumberFormat("vi-VN");

let main = null;
let tab = "rules";
let rules = null;           // { codes, versions }
let wages = null;           // { prefectures, rows }
let thresholds = null;      // { rows }
let wageFilter = CURRENT_WAGES;

start();

async function start() {
    const user = await initAdminPage("work-rules");
    if (!user) return;
    main = document.getElementById("adminMainContent");
    const asked = new URLSearchParams(window.location.search).get("tab");
    if (TABS.some((t) => t.key === asked)) tab = asked;
    main.innerHTML = `
        <div class="admin-page-header">
            <div>
                <h2>Quy định làm thêm</h2>
                <p>Các số liệu Sổ làm thêm dùng để nhắc thành viên: giới hạn giờ làm, phụ cấp, lương tối thiểu theo tỉnh và
                    các mốc thu nhập năm. Mỗi dòng cần trang nguồn chính thức. Quy định giờ làm và phụ cấp chỉ thêm phiên
                    bản mới (phiên bản trước kết thúc vào ngày phiên bản mới bắt đầu); chỉ xóa được phiên bản mới nhất.</p>
            </div>
        </div>
        <div class="admin-period wr-tabs" role="tablist" aria-label="Loại số liệu">
            ${TABS.map((t) => `<button type="button" class="btn sm" role="tab" id="wr-tab-${t.key}" data-tab="${t.key}"
                aria-controls="wrPanel">${ic(t.icon)}${esc(t.label)}</button>`).join("")}
        </div>
        <section id="wrPanel" class="wr-panel" role="tabpanel" tabindex="-1"><p class="note">Đang tải…</p></section>`;
    const list = main.querySelector(".wr-tabs");
    list.addEventListener("click", (event) => {
        const button = event.target.closest("[data-tab]");
        if (button) selectTab(button.dataset.tab, false);
    });
    list.addEventListener("keydown", (event) => {
        const keys = { ArrowRight: 1, ArrowLeft: -1, Home: "first", End: "last" };
        if (!(event.key in keys)) return;
        event.preventDefault();
        const index = TABS.findIndex((t) => t.key === tab);
        const step = keys[event.key];
        const next = step === "first" ? 0 : step === "last" ? TABS.length - 1
            : (index + step + TABS.length) % TABS.length;
        selectTab(TABS[next].key, true);
    });
    main.querySelector("#wrPanel").addEventListener("click", onPanelClick);
    main.querySelector("#wrPanel").addEventListener("change", (event) => {
        if (event.target.id === "wrWageFilter") {
            wageFilter = event.target.value;
            drawWages();
        }
    });
    await selectTab(tab, false);
}

async function selectTab(key, focusTab) {
    tab = key;
    for (const t of TABS) {
        const button = document.getElementById(`wr-tab-${t.key}`);
        const on = t.key === key;
        button.classList.toggle("on", on);
        button.setAttribute("aria-selected", on ? "true" : "false");
        button.tabIndex = on ? 0 : -1;
    }
    document.getElementById("wrPanel").setAttribute("aria-labelledby", `wr-tab-${key}`);
    if (focusTab) document.getElementById(`wr-tab-${key}`).focus();
    const url = new URL(window.location.href);
    url.searchParams.set("tab", key);
    window.history.replaceState(null, "", url.pathname + url.search);
    await reload();
}

async function reload() {
    const panel = document.getElementById("wrPanel");
    const key = tab;
    try {
        if (key === "rules") {
            rules = await request("/rule-versions");
            if (tab === key) drawRules();
        } else if (key === "wages") {
            wages = await request("/min-wages");
            if (tab === key) drawWages();
        } else {
            thresholds = await request("/income-thresholds");
            if (tab === key) drawThresholds();
        }
    } catch (err) {
        if (tab !== key) return;
        panel.innerHTML = `<div class="alert error ema-failure">${esc(err.message || "Không tải được dữ liệu.")}
            <button type="button" class="btn sm" data-act="retry">${ic("refresh")}Thử lại</button></div>`;
    }
}

// ================================================================ drawing

function drawRules() {
    const panel = document.getElementById("wrPanel");
    const versions = Array.isArray(rules?.versions) ? rules.versions : [];
    panel.innerHTML = `
        <div class="wr-bar">
            <p class="note">Mỗi quy định có các phiên bản theo ngày bắt đầu áp dụng. Khi luật thay đổi, hãy thêm phiên bản
                mới thay vì sửa số của phiên bản cũ.</p>
            <button type="button" class="btn sm pri" data-act="rule-new">${ic("add")}Thêm phiên bản</button>
        </div>
        ${(rules?.codes || []).map((code) => {
            const rows = versions.filter((v) => v.ruleCode === code.code)
                .sort((a, b) => String(b.effectiveFrom).localeCompare(String(a.effectiveFrom)));
            return `<section class="admin-panel ema-group" aria-labelledby="wr-c-${esc(code.code)}">
                <div class="ema-group-head">
                    <h3 id="wr-c-${esc(code.code)}">${esc(code.label)}
                        <span class="note ema-count wr-code">${esc(code.code)} · ${esc(KIND_LABELS[code.valueKind] || code.valueKind)}</span></h3>
                    <button type="button" class="btn sm" data-act="rule-new" data-code="${esc(code.code)}"
                        aria-label="Thêm phiên bản cho “${esc(code.label)}”">${ic("add")}Thêm phiên bản</button>
                </div>
                ${rows.length
                    ? `<ol class="ema-list">${rows.map((row, i) => ruleRow(row, code, i === 0 && rows.length > 1)).join("")}</ol>`
                    : `<p class="note">Chưa có phiên bản nào; quy định này chưa được kiểm tra trong Sổ làm thêm.</p>`}
            </section>`;
        }).join("")}`;
}

function ruleRow(row, code, deletable) {
    const past = row.effectiveTo && !row.current;
    const until = row.effectiveTo ? `đến hết ${esc(dayLabel(previousDay(row.effectiveTo)))}` : "không có ngày kết thúc";
    return `<li class="ema-row wr-row${past ? " past" : ""}" data-id="${esc(row.id)}" data-x="${esc(JSON.stringify(row))}" tabindex="-1">
        <div class="ema-main">
            <div class="ema-title">
                <span class="wr-value">${esc(ruleValue(row, code.valueKind))}</span>
                ${row.current ? `<span class="badge ok">${ic("check_circle")}Đang áp dụng</span>` : ""}
                ${verifiedBadge(row)}
            </div>
            <p class="note wr-dates">Từ ${esc(dayLabel(row.effectiveFrom))}, ${until}</p>
            ${row.note ? `<p class="wr-note">${esc(row.note)}</p>` : ""}
            ${sourceLine(row)}
        </div>
        <div class="ema-actions">
            <button type="button" class="btn sm" data-act="rule-edit" aria-label="Sửa phiên bản từ ${esc(dayLabel(row.effectiveFrom))}">${ic("edit")}Sửa</button>
            ${deletable ? `<button type="button" class="btn sm dan" data-act="rule-delete"
                aria-label="Xóa phiên bản từ ${esc(dayLabel(row.effectiveFrom))}">${ic("delete")}Xóa</button>` : ""}
        </div>
    </li>`;
}

function drawWages() {
    const panel = document.getElementById("wrPanel");
    const prefectures = Array.isArray(wages?.prefectures) ? wages.prefectures : [];
    const all = Array.isArray(wages?.rows) ? wages.rows : [];
    const rows = wageFilter === CURRENT_WAGES ? all.filter((r) => r.current)
        : all.filter((r) => r.prefectureCode === wageFilter);
    const options = prefectures.map((p) => `<option value="${esc(p.code)}" ${p.code === wageFilter ? "selected" : ""}>
        ${esc(p.code)} · ${esc(p.name)}</option>`).join("");
    panel.innerHTML = `
        <div class="wr-bar">
            <div class="field">
                <label for="wrWageFilter">Xem</label>
                <select id="wrWageFilter" class="admin-input">
                    <option value="${CURRENT_WAGES}" ${wageFilter === CURRENT_WAGES ? "selected" : ""}>Mức đang áp dụng của mọi tỉnh</option>
                    <optgroup label="Mọi mức của một tỉnh">${options}</optgroup>
                </select>
            </div>
            <button type="button" class="btn sm pri" data-act="wage-new">${ic("add")}Thêm mức lương</button>
        </div>
        <section class="admin-panel" aria-label="Lương tối thiểu">
            <p class="note">${esc(rows.length)} dòng${wageFilter === CURRENT_WAGES ? " (mỗi tỉnh một mức đang áp dụng)" : ""}.
                Lương tối thiểu theo giờ của từng tỉnh (地域別最低賃金), áp dụng từ ngày ghi trên trang nguồn.</p>
            ${rows.length ? `<ol class="ema-list">${rows.map(wageRow).join("")}</ol>`
                : `<p class="note">Chưa có mức lương nào.</p>`}
        </section>`;
}

function wageRow(row) {
    const until = row.endDate ? `đến hết ${esc(dayLabel(row.endDate))}` : "đến khi có mức mới";
    return `<li class="ema-row wr-row${!row.current && row.endDate ? " past" : ""}" data-id="${esc(row.id)}" data-x="${esc(JSON.stringify(row))}" tabindex="-1">
        <div class="ema-main">
            <div class="ema-title">
                <b>${esc(row.prefectureName)}</b>
                <span class="wr-value">${esc(NUMBER.format(row.hourlyYen))} yên/giờ</span>
                ${row.current ? `<span class="badge ok">${ic("check_circle")}Đang áp dụng</span>` : ""}
                ${verifiedBadge(row)}
            </div>
            <p class="note wr-dates">Từ ${esc(dayLabel(row.effectiveFrom))}, ${until}${row.fiscalYear ? ` · Năm tài khóa ${esc(row.fiscalYear)}` : ""}</p>
            ${row.note ? `<p class="wr-note">${esc(row.note)}</p>` : ""}
            ${sourceLine(row)}
        </div>
        <div class="ema-actions">
            <button type="button" class="btn sm" data-act="wage-edit" aria-label="Sửa mức của ${esc(row.prefectureName)} từ ${esc(dayLabel(row.effectiveFrom))}">${ic("edit")}Sửa</button>
            <button type="button" class="btn sm dan" data-act="wage-delete" aria-label="Xóa mức của ${esc(row.prefectureName)} từ ${esc(dayLabel(row.effectiveFrom))}">${ic("delete")}Xóa</button>
        </div>
    </li>`;
}

function drawThresholds() {
    const panel = document.getElementById("wrPanel");
    const rows = Array.isArray(thresholds?.rows) ? thresholds.rows : [];
    const codes = [...new Set(rows.map((r) => r.code))];
    panel.innerHTML = `
        <div class="wr-bar">
            <p class="note">Các mốc để thành viên tự so sánh thu nhập năm, không phải kết luận về thuế của từng người.
                Nội dung mốc không được dùng những cụm từ khẳng định như “miễn thuế”.</p>
            <button type="button" class="btn sm pri" data-act="threshold-new">${ic("add")}Thêm mốc</button>
        </div>
        ${codes.length ? codes.map((code) => {
            const group = rows.filter((r) => r.code === code);
            return `<section class="admin-panel ema-group" aria-labelledby="wr-t-${esc(code)}">
                <div class="ema-group-head">
                    <h3 id="wr-t-${esc(code)}"><span class="wr-code">${esc(code)}</span></h3>
                    <button type="button" class="btn sm" data-act="threshold-new" data-code="${esc(code)}"
                        aria-label="Thêm năm cho mốc ${esc(code)}">${ic("add")}Thêm năm</button>
                </div>
                <ol class="ema-list">${group.map(thresholdRow).join("")}</ol>
            </section>`;
        }).join("") : `<section class="admin-panel"><p class="note">Chưa có mốc thu nhập nào.</p></section>`}`;
}

function thresholdRow(row) {
    return `<li class="ema-row wr-row" data-id="${esc(row.id)}" data-x="${esc(JSON.stringify(row))}" tabindex="-1">
        <div class="ema-main">
            <div class="ema-title">
                <b>Năm ${esc(row.taxYear)}</b>
                <span class="wr-value">${esc(NUMBER.format(row.amountYen))} yên</span>
                ${row.current ? `<span class="badge ok">${ic("check_circle")}Năm gần nhất</span>` : ""}
                ${verifiedBadge(row)}
            </div>
            <p class="wr-fixed">${esc(row.label)}</p>
            <p class="note">Áp dụng cho: ${esc(APPLIES[row.appliesTo] || row.appliesTo)}</p>
            ${row.note ? `<p class="wr-note">${esc(row.note)}</p>` : ""}
            ${sourceLine(row)}
        </div>
        <div class="ema-actions">
            <button type="button" class="btn sm" data-act="threshold-edit" aria-label="Sửa mốc ${esc(row.code)} năm ${esc(row.taxYear)}">${ic("edit")}Sửa</button>
            <button type="button" class="btn sm dan" data-act="threshold-delete" aria-label="Xóa mốc ${esc(row.code)} năm ${esc(row.taxYear)}">${ic("delete")}Xóa</button>
        </div>
    </li>`;
}

function verifiedBadge(row) {
    return row.verification === "VERIFIED"
        ? `<span class="badge lan">${ic("verified")}Đã xác minh${row.verifiedOn ? ` ${esc(dayLabel(row.verifiedOn))}` : ""}</span>`
        : `<span class="badge warn">${ic("help")}Chưa xác minh</span>`;
}

function sourceLine(row) {
    const url = webAddress(row.sourceUrl);
    return `<p class="note ema-src">Nguồn: ${url
        ? `<a href="${esc(url)}" target="_blank" rel="noopener noreferrer">${esc(hostOf(url))}</a>`
        : esc(row.sourceUrl || "-")}</p>`;
}

function ruleValue(row, kind) {
    if (kind === "MINUTES" && row.limitMinutes !== null && row.limitMinutes !== undefined) {
        const hours = row.limitMinutes / 60;
        const asHours = Number.isInteger(hours) ? ` (${NUMBER.format(hours)} giờ)` : "";
        return `${NUMBER.format(row.limitMinutes)} phút${asHours}`;
    }
    if (kind === "PERCENT" && row.ratePct !== null && row.ratePct !== undefined) {
        return `${NUMBER.format(row.ratePct)} %`;
    }
    if (kind === "YEN" && row.amountYen !== null && row.amountYen !== undefined) {
        return `${NUMBER.format(row.amountYen)} yên`;
    }
    return "Không có giá trị số";
}

// ================================================================ actions

function onPanelClick(event) {
    const button = event.target.closest("[data-act]");
    if (!button) return;
    const act = button.dataset.act;
    if (act === "retry") {
        reload();
        return;
    }
    if (act === "rule-new") {
        openRuleForm(null, button.dataset.code || "");
        return;
    }
    if (act === "wage-new") {
        openWageForm(null);
        return;
    }
    if (act === "threshold-new") {
        openThresholdForm(null, button.dataset.code || "");
        return;
    }
    const item = button.closest(".wr-row");
    let row;
    try {
        row = JSON.parse(item.dataset.x);
    } catch {
        return;
    }
    if (act === "rule-edit") openRuleForm(row, row.ruleCode);
    else if (act === "rule-delete") confirmDelete(`/rule-versions/${row.id}`, "Xóa phiên bản quy định?",
        `<p>Xóa phiên bản <b>${esc(row.ruleCode)}</b> từ ${esc(dayLabel(row.effectiveFrom))}? Phiên bản trước đó sẽ áp
            dụng lại từ ngày này. Không lấy lại được.</p>`);
    else if (act === "wage-edit") openWageForm(row);
    else if (act === "wage-delete") confirmDelete(`/min-wages/${row.id}`, "Xóa mức lương tối thiểu?",
        `<p>Xóa mức <b>${esc(NUMBER.format(row.hourlyYen))} yên/giờ</b> của ${esc(row.prefectureName)} từ
            ${esc(dayLabel(row.effectiveFrom))}? Không lấy lại được.</p>`);
    else if (act === "threshold-edit") openThresholdForm(row, row.code);
    else if (act === "threshold-delete") confirmDelete(`/income-thresholds/${row.id}`, "Xóa mốc thu nhập?",
        `<p>Xóa mốc <b>${esc(row.code)}</b> năm ${esc(row.taxYear)}? Không lấy lại được.</p>`);
}

function confirmDelete(path, title, bodyHtml) {
    showModal({
        title,
        bodyHtml,
        confirmText: "Xóa",
        confirmClass: "dan solid",
        onConfirm: async () => {
            try {
                await request(path, { method: "DELETE" });
                toast("Đã xóa.", "success");
            } catch (err) {
                toast(err.message || "Không xóa được dòng này.", "error");
            }
            await reload();
            return false;
        }
    });
}

// ================================================================ forms

function openRuleForm(row, chosenCode) {
    const codes = rules?.codes || [];
    const code = codes.find((c) => c.code === chosenCode) || null;
    const kindOf = (value) => (codes.find((c) => c.code === value) || {}).valueKind || "NONE";
    const head = row
        ? `<p class="wr-fixed"><b>${esc(code ? code.label : row.ruleCode)}</b> <span class="wr-code">${esc(row.ruleCode)}</span><br>
            Từ ${esc(dayLabel(row.effectiveFrom))}${row.effectiveTo ? `, đến hết ${esc(dayLabel(previousDay(row.effectiveTo)))}` : ""}
            <span class="note">(không sửa được ngày; muốn đổi ngày hãy thêm phiên bản mới)</span></p>`
        : `${field("ruleCode", "Quy định", `<select id="wr-f-ruleCode" class="admin-input" aria-describedby="wr-f-ruleCode-err">
                ${code ? "" : `<option value="" selected>Chọn quy định…</option>`}
                ${codes.map((c) => `<option value="${esc(c.code)}" ${c.code === chosenCode ? "selected" : ""}>${esc(c.label)}</option>`).join("")}
            </select>`, "", "wide")}
           ${field("effectiveFrom", "Áp dụng từ ngày", `<date-field id="wr-f-effectiveFrom" input-class="admin-input"
                min="2000-01-01" max="2100-12-31" aria-describedby="wr-f-effectiveFrom-help wr-f-effectiveFrom-err"></date-field>`,
                "Phải sau ngày bắt đầu của phiên bản mới nhất. Phiên bản đang áp dụng sẽ kết thúc vào ngày này.")}`;
    const value = row ? (row.limitMinutes ?? row.ratePct ?? row.amountYen ?? "") : "";
    const body = `<form id="wrForm" class="wr-form" novalidate>
        <div class="ema-fields">
            ${head}
            <div id="wrValueSlot" class="ema-f wide"></div>
            ${sourceFields(row)}
        </div>
        <p class="alert error" id="wrFormError" role="alert" tabindex="-1" hidden></p>
    </form>`;
    showModal({
        title: row ? "Sửa phiên bản quy định" : "Thêm phiên bản quy định",
        bodyHtml: body,
        confirmText: row ? "Lưu" : "Thêm phiên bản",
        confirmClass: "pri",
        onConfirm: () => saveForm(async () => {
            const selected = row ? row.ruleCode : document.getElementById("wr-f-ruleCode").value;
            const payload = { value: kindOf(selected) === "NONE" ? null : toNumber(readValue("value")), ...readSource() };
            if (row) {
                return request(`/rule-versions/${row.id}`, { method: "PUT", body: payload });
            }
            return request("/rule-versions", {
                method: "POST",
                body: { ruleCode: selected, effectiveFrom: readValue("effectiveFrom"), ...payload }
            });
        }, row)
    });
    const drawValue = (selected) => {
        const kind = kindOf(selected);
        const slot = document.getElementById("wrValueSlot");
        const previous = document.getElementById("wr-f-value")?.value ?? value;
        slot.innerHTML = kind === "NONE" || !selected
            ? `<p class="note">${selected ? "Quy định này không có giá trị số." : "Chọn quy định để nhập giá trị."}</p>`
            : innerField("value", KIND_LABELS[kind], `<input id="wr-f-value" class="admin-input" inputmode="numeric"
                value="${esc(previous)}" autocomplete="off" aria-describedby="wr-f-value-help wr-f-value-err">`,
                kind === "MINUTES" ? "Từ 1 đến 10.080 phút (ví dụ 28 giờ = 1.680 phút)."
                    : kind === "PERCENT" ? "Từ 0 đến 1.000, ví dụ 25 nghĩa là trả thêm ít nhất 25 %."
                        : "Từ 0 đến 10.000.000 yên.");
    };
    drawValue(row ? row.ruleCode : chosenCode);
    document.getElementById("wr-f-ruleCode")?.addEventListener("change", (event) => drawValue(event.target.value));
    wireForm();
}

function openWageForm(row) {
    const prefectures = wages?.prefectures || [];
    const chosen = row ? row.prefectureCode : (wageFilter || "");
    const body = `<form id="wrForm" class="wr-form" novalidate>
        <div class="ema-fields">
            ${field("prefectureCode", "Tỉnh", `<select id="wr-f-prefectureCode" class="admin-input" aria-describedby="wr-f-prefectureCode-err">
                ${chosen ? "" : `<option value="" selected>Chọn tỉnh…</option>`}
                ${prefectures.map((p) => `<option value="${esc(p.code)}" ${p.code === chosen ? "selected" : ""}>${esc(p.code)} · ${esc(p.name)}</option>`).join("")}
            </select>`)}
            ${field("effectiveFrom", "Áp dụng từ ngày", `<date-field id="wr-f-effectiveFrom" input-class="admin-input"
                min="2000-01-01" max="2100-12-31" value="${esc(row ? row.effectiveFrom : "")}" aria-describedby="wr-f-effectiveFrom-err"></date-field>`)}
            ${field("hourlyYen", "Lương tối thiểu (yên/giờ)", `<input id="wr-f-hourlyYen" class="admin-input" inputmode="numeric"
                autocomplete="off" value="${esc(row ? row.hourlyYen : "")}" aria-describedby="wr-f-hourlyYen-err">`)}
            ${field("fiscalYear", "Năm tài khóa (không bắt buộc)", `<input id="wr-f-fiscalYear" class="admin-input" inputmode="numeric"
                autocomplete="off" value="${esc(row?.fiscalYear ?? "")}" aria-describedby="wr-f-fiscalYear-help wr-f-fiscalYear-err">`,
                "Để trống: tính từ ngày áp dụng (năm tài khóa bắt đầu tháng 4).")}
            ${sourceFields(row)}
        </div>
        <p class="alert error" id="wrFormError" role="alert" tabindex="-1" hidden></p>
    </form>`;
    showModal({
        title: row ? `Sửa lương tối thiểu ${row.prefectureName}` : "Thêm mức lương tối thiểu",
        bodyHtml: body,
        confirmText: row ? "Lưu" : "Thêm mức lương",
        confirmClass: "pri",
        onConfirm: () => saveForm(() => {
            const payload = {
                prefectureCode: readValue("prefectureCode"),
                effectiveFrom: readValue("effectiveFrom"),
                hourlyYen: toNumber(readValue("hourlyYen")),
                fiscalYear: toNumber(readValue("fiscalYear")),
                ...readSource()
            };
            return row ? request(`/min-wages/${row.id}`, { method: "PUT", body: payload })
                : request("/min-wages", { method: "POST", body: payload });
        }, row)
    });
    wireForm();
}

function openThresholdForm(row, chosenCode) {
    const body = `<form id="wrForm" class="wr-form" novalidate>
        <div class="ema-fields">
            ${field("code", "Mã mốc", `<input id="wr-f-code" class="admin-input" autocomplete="off" maxlength="40"
                value="${esc(row ? row.code : chosenCode)}" placeholder="Ví dụ: NO_TAX_SALARY" aria-describedby="wr-f-code-help wr-f-code-err">`,
                "3–40 chữ in hoa (A–Z) hoặc dấu gạch dưới; cùng mã cho các năm của một mốc.")}
            ${field("taxYear", "Năm", `<input id="wr-f-taxYear" class="admin-input" inputmode="numeric" autocomplete="off"
                value="${esc(row ? row.taxYear : "")}" aria-describedby="wr-f-taxYear-err">`)}
            ${field("amountYen", "Số tiền (yên/năm)", `<input id="wr-f-amountYen" class="admin-input" inputmode="numeric" autocomplete="off"
                value="${esc(row ? row.amountYen : "")}" aria-describedby="wr-f-amountYen-err">`)}
            ${field("appliesTo", "Áp dụng cho", `<select id="wr-f-appliesTo" class="admin-input" aria-describedby="wr-f-appliesTo-err">
                ${Object.entries(APPLIES).map(([key, label]) => `<option value="${key}" ${(row ? row.appliesTo : "ALL") === key ? "selected" : ""}>${esc(label)}</option>`).join("")}
            </select>`)}
            ${field("label", "Nội dung mốc", `<input id="wr-f-label" class="admin-input" maxlength="200" autocomplete="off"
                value="${esc(row ? row.label : "")}" aria-describedby="wr-f-label-help wr-f-label-err">`,
                "Thành viên đọc câu này. Viết như một mốc tham khảo, không khẳng định về thuế của người đọc.", "wide")}
            ${sourceFields(row)}
        </div>
        <p class="alert error" id="wrFormError" role="alert" tabindex="-1" hidden></p>
    </form>`;
    showModal({
        title: row ? `Sửa mốc ${row.code} năm ${row.taxYear}` : "Thêm mốc thu nhập",
        bodyHtml: body,
        confirmText: row ? "Lưu" : "Thêm mốc",
        confirmClass: "pri",
        onConfirm: () => saveForm(() => {
            const payload = {
                code: readValue("code"),
                taxYear: toNumber(readValue("taxYear")),
                amountYen: toNumber(readValue("amountYen")),
                appliesTo: readValue("appliesTo"),
                label: readValue("label"),
                ...readSource()
            };
            return row ? request(`/income-thresholds/${row.id}`, { method: "PUT", body: payload })
                : request("/income-thresholds", { method: "POST", body: payload });
        }, row)
    });
    wireForm();
}

/** sourceUrl, verification, verifiedOn, note: the same four fields in every form. */
function sourceFields(row) {
    const verification = row ? row.verification : "VERIFIED";
    const today = japanToday();
    return `
        ${field("sourceUrl", "Trang nguồn chính thức", `<input id="wr-f-sourceUrl" class="admin-input" type="url" maxlength="500"
            inputmode="url" autocomplete="off" placeholder="https://" value="${esc(row ? row.sourceUrl : "")}"
            aria-describedby="wr-f-sourceUrl-help wr-f-sourceUrl-err">`,
            "Trang của cơ quan nhà nước nêu số liệu này (https://…).", "wide")}
        ${field("verification", "Trạng thái", `<select id="wr-f-verification" class="admin-input" aria-describedby="wr-f-verification-err">
            <option value="VERIFIED" ${verification === "VERIFIED" ? "selected" : ""}>Đã xác minh</option>
            <option value="UNVERIFIED" ${verification === "UNVERIFIED" ? "selected" : ""}>Chưa xác minh</option>
        </select>`)}
        ${field("verifiedOn", "Ngày kiểm tra", `<date-field id="wr-f-verifiedOn" input-class="admin-input" max="${esc(today)}"
            value="${esc(row ? (row.verifiedOn || "") : today)}" aria-describedby="wr-f-verifiedOn-help wr-f-verifiedOn-err"></date-field>`,
            "Ngày bạn mở trang nguồn và thấy đúng số liệu này (giờ Nhật).")}
        ${field("note", "Ghi chú (không bắt buộc)", `<textarea id="wr-f-note" class="admin-input" rows="3" maxlength="500"
            aria-describedby="wr-f-note-err">${esc(row?.note || "")}</textarea>`, "", "wide")}`;
}

function field(key, label, control, help = "", extra = "") {
    return `<div class="field ema-f${extra ? ` ${extra}` : ""}">${innerField(key, label, control, help)}</div>`;
}

function innerField(key, label, control, help = "") {
    return `<label for="wr-f-${key}">${esc(label)}</label>
        ${control}
        ${help ? `<p class="note ema-help" id="wr-f-${key}-help">${esc(help)}</p>` : ""}
        <p class="field-error" id="wr-f-${key}-err" hidden></p>`;
}

function wireForm() {
    const form = document.getElementById("wrForm");
    if (!form) return;
    const clear = (event) => {
        const key = (event.target.id || "").replace(/^wr-f-/, "");
        const error = document.getElementById(`wr-f-${key}-err`);
        event.target.removeAttribute("aria-invalid");
        if (error) {
            error.hidden = true;
            error.textContent = "";
        }
    };
    form.addEventListener("input", clear);
    form.addEventListener("change", clear);
    form.addEventListener("submit", (event) => {
        event.preventDefault();
        document.getElementById("modalConfirmBtn")?.click();
    });
    const first = form.querySelector("select, input, textarea");
    first?.focus();
}

/**
 * Sends the open form; true keeps the dialog open (problems shown in it), false closes it. A row deleted meanwhile
 * (404) closes the dialog and reads the list again.
 */
async function saveForm(send, row) {
    document.getElementById("wrFormError").hidden = true;
    try {
        const answer = await send();
        const changed = row ? answer?.changed !== false : true;
        toast(changed ? (row ? "Đã lưu." : "Đã thêm.") : "Không có thay đổi nào để lưu.", changed ? "success" : "info");
        await reload();
        return false;
    } catch (err) {
        if (err.status === 404) {
            toast(err.message || "Không tìm thấy dòng này.", "error");
            await reload();
            return false;
        }
        showErrors(err.message || "Không lưu được.", err.status === 400 ? err.fields : null);
        return true;
    }
}

function showErrors(message, fields) {
    let first = null;
    for (const error of document.querySelectorAll("#wrForm .field-error")) {
        const key = error.id.replace(/^wr-f-/, "").replace(/-err$/, "");
        const input = document.getElementById(`wr-f-${key}`);
        const text = fields && typeof fields[key] === "string" ? fields[key] : "";
        error.textContent = text;
        error.hidden = !text;
        if (input) {
            if (text) input.setAttribute("aria-invalid", "true");
            else input.removeAttribute("aria-invalid");
        }
        if (text && input && !first) first = input;
    }
    const box = document.getElementById("wrFormError");
    box.textContent = message;
    box.hidden = false;
    (first || box).focus?.();
}

function readValue(key) {
    const input = document.getElementById(`wr-f-${key}`);
    return input ? input.value.trim() : "";
}

function readSource() {
    return {
        sourceUrl: readValue("sourceUrl"),
        verification: readValue("verification"),
        verifiedOn: readValue("verifiedOn") || null,
        note: readValue("note") || null
    };
}

/**
 * A whole number typed plainly ("1226") or with thousands dots ("1.226", "1.780.000") → number; empty → null; anything
 * else ("25.5", "abc") is sent as typed, so the server names the field.
 */
function toNumber(text) {
    const value = String(text ?? "").trim();
    if (!value) return null;
    if (/^-?\d{1,12}$/.test(value)) return Number(value);
    if (/^\d{1,3}(\.\d{3})+$/.test(value)) return Number(value.replace(/\./g, ""));
    return value;
}

// ================================================================ helpers

/** "yyyy-mm-dd" → "dd/mm/yyyy". */
function dayLabel(day) {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(day || ""));
    return match ? `${match[3]}/${match[2]}/${match[1]}` : String(day || "-");
}

/** The day before "yyyy-mm-dd" (an exclusive end shown as the last day it applies). */
function previousDay(day) {
    const time = Date.parse(`${day}T00:00:00Z`);
    if (Number.isNaN(time)) return day;
    return new Date(time - 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}

function japanToday() {
    return new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Tokyo", year: "numeric", month: "2-digit", day: "2-digit" })
        .format(new Date());
}

/** An http(s) address to link to, else null (never a javascript: or data: link). */
function webAddress(text) {
    try {
        const url = new URL(String(text || ""));
        return url.protocol === "https:" || url.protocol === "http:" ? url.href : null;
    } catch {
        return null;
    }
}

function hostOf(url) {
    try {
        const parsed = new URL(url);
        return parsed.hostname + (parsed.pathname.length > 1 ? parsed.pathname : "");
    } catch {
        return url;
    }
}

// ================================================================ HTTP
// The calls of this page; they mirror api/admin-client.js (CSRF header, one resend after Spring's own CSRF 403, 401 →
// sign-in) and can move there as adminClient methods.

async function csrfHeader(fresh) {
    const match = document.cookie.match(/(^|;)\s*XSRF-TOKEN=([^;]+)/);
    if (match && !fresh) return { "X-XSRF-TOKEN": decodeURIComponent(match[2]) };
    try {
        const res = await fetch("/api/auth/csrf", { credentials: "same-origin" });
        const payload = await res.json();
        return { [payload.data.headerName]: payload.data.token };
    } catch {
        return { "X-XSRF-TOKEN": "" };
    }
}

async function request(path, { method = "GET", body } = {}, retried = false) {
    const headers = { Accept: "application/json" };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (method !== "GET") Object.assign(headers, await csrfHeader(retried));
    let response;
    try {
        response = await fetch(`${API}${path}`, {
            method,
            headers,
            credentials: "same-origin",
            body: body === undefined ? undefined : JSON.stringify(body)
        });
    } catch {
        const error = new Error("Không kết nối được máy chủ. Hãy kiểm tra mạng rồi thử lại.");
        error.status = 0;
        throw error;
    }
    if (response.status === 401) {
        window.location.replace("/login");
        const error = new Error("Phiên đăng nhập đã hết. Vui lòng đăng nhập lại.");
        error.status = 401;
        throw error;
    }
    let payload = null;
    try {
        payload = await response.json();
    } catch {
        payload = null;
    }
    // Spring Security's own CSRF rejection has no "success": fetch a new token and send once more
    if (response.status === 403 && method !== "GET" && !retried && (payload === null || !("success" in payload))) {
        return request(path, { method, body }, true);
    }
    if (!response.ok || payload?.success === false) {
        const error = new Error(payload?.message || "Đã xảy ra lỗi khi thực hiện thao tác.");
        error.status = response.status;
        error.fields = payload?.data && typeof payload.data === "object" ? payload.data : {};
        throw error;
    }
    return payload?.data;
}
