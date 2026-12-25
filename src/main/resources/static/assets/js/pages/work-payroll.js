// "Bảng lương tháng (ước tính)" of /work (contract docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §8): the
// section of the "Thu nhập ước tính" dialog (GET /payroll: a month picker, one card per payslip, the month total, what
// is paid separately; the API's `notes` and disclaimers are not drawn, user decision 22/12/2026), the dialog "Thuế và khấu trừ" of a workplace
// (GET|PUT /places/{id}/payroll) and the group "Thông tin thuế chung" of "Cài đặt" (GET|PUT /tax-settings).
// Opened from work.js (each place), work-income.js (the section, the pay-record form a fix opens) and work-settings.js
// (the group), with work.js's shared helpers (`ctx`). Texts and models: lib/work-payroll.js. Every API text goes
// through esc(); the browser never computes money; the label of the estimated net is the
// server's text.
import { apiClient } from "../api/client.js";
import { showSiteNotice } from "../components/site-header.js";
import { esc, ic, showPressed } from "../lib/ui.js";
import * as P from "../lib/work-payroll.js";

const $ = (selector, root = document) => root.querySelector(selector);

let ctx = null;
let income = null;          // hooks of work-income.js: { openPayRecord(month, placeId) }
const els = {};
const state = {
    year: null,
    month: null,            // "yyyy-MM" shown
    view: null,             // GET /payroll?year=
    error: "",
    ticket: 0,
    refocus: null,          // data-k of the fix button that opened a form; focused again after the reload
    dirty: false,           // a form opened from here saved something: the section is read again on close
    place: { id: null, data: null, ticket: 0, busy: false },
    tax: { data: null, ticket: 0, busy: false }
};

/** Called once by work.js with its shared helpers. */
export function initPayroll(context) {
    ctx = context;
    Object.assign(els, {
        incomeDlg: $("#dlg-income"),
        section: $("#income-payroll"),
        title: $("#payroll-title"),
        intro: $("#payroll-intro"),
        picker: $("#payroll-picker"),
        prev: $("#payroll-prev"),
        next: $("#payroll-next"),
        monthLabel: $("#payroll-month"),
        months: $("#payroll-months"),
        status: $("#payroll-status"),
        body: $("#payroll-body"),
        placeDlg: $("#dlg-place-tax"),
        placeTitle: $("#ptax-title"),
        placeForm: $("#ptax-form"),
        placeName: $("#ptax-place"),
        placeError: $("#ptax-error"),
        placeBody: $("#ptax-body"),
        placeMissing: $("#ptax-missing"),
        placeSubmit: $("#ptax-submit"),
        settingsDlg: $("#dlg-settings"),
        taxSection: $("#set-tax"),
        taxTitle: $("#set-tax-title"),
        taxForm: $("#tax-form"),
        taxError: $("#tax-error"),
        taxBody: $("#tax-body"),
        taxStatus: $("#tax-status"),
        taxSubmit: $("#tax-submit")
    });
    els.title.textContent = P.TEXT.section;
    els.intro.textContent = P.TEXT.sectionIntro;
    els.placeTitle.textContent = P.TEXT.placeDialog;
    els.taxTitle.textContent = P.TEXT.memberGroup;
    els.section.addEventListener("click", onSectionClick);
    els.placeForm.addEventListener("submit", submitPlace);
    els.placeForm.addEventListener("change", onPlaceChange);
    els.placeForm.addEventListener("click", onPlaceClick);
    els.taxForm.addEventListener("submit", submitTax);
    els.taxForm.addEventListener("change", updateTaxForm);
    els.placeDlg.addEventListener("close", afterForm);
    els.settingsDlg.addEventListener("close", afterForm);
}

/** Called once by work-income.js. */
export function connectIncome(hooks) {
    income = hooks;
}

// ---------------------------------------------------------------- the section in "Thu nhập ước tính"

/** Reads the payslips of `year` (the dialog's year); a failure (503 WMSG-11…) stays inside the section. */
export async function loadPayroll(year) {
    if (!ctx) return;
    const mine = ++state.ticket;
    if (state.year !== year) {
        state.year = year;
        state.month = P.defaultPayMonth(year, ctx.today());
        state.view = null;
    }
    els.section.hidden = false;
    els.body.setAttribute("aria-busy", "true");
    if (!state.view) {
        els.picker.hidden = true;
        els.months.hidden = true;
        els.body.innerHTML = `<p class="note">Đang tải bảng lương…</p>`;
    }
    try {
        const view = await apiClient.workPayroll(year);
        if (mine !== state.ticket) return;
        state.view = view;
        state.error = "";
    } catch (error) {
        if (mine !== state.ticket || ctx.signedOut(error)) return;
        state.view = null;
        state.error = ctx.messageOf(error);
    }
    els.body.removeAttribute("aria-busy");
    render();
    refocus();
}

function onSectionClick(event) {
    const button = event.target.closest("[data-act], [data-month-step], [data-month]");
    if (!button || !els.section.contains(button)) return;
    if (button.dataset.act === "payroll-fix") return openFix(button);
    if (button.dataset.monthStep) {
        const month = P.stepPayMonth(state.month, Number(button.dataset.monthStep));
        return month ? showMonth(month, button) : undefined;
    }
    if (button.dataset.month) return showMonth(button.dataset.month, null);
    return undefined;
}

/** Shows another pay month; the focus stays on the button pressed (the month buttons are drawn again). */
function showMonth(month, stepButton) {
    if (!month || month === state.month) return;
    state.month = month;
    render();
    els.status.textContent = `Đã hiện bảng lương ${els.monthLabel.textContent.toLowerCase()}.`;
    if (!stepButton) els.months.querySelector(`[data-month="${CSS.escape(month)}"]`)?.focus();
    else if (stepButton.disabled) (stepButton === els.prev ? els.next : els.prev).focus();
}

function render() {
    const view = state.view;
    els.picker.hidden = !view;
    els.months.hidden = !view;
    if (!view) {
        els.body.innerHTML = state.error ? `<p class="alert error">${esc(state.error)}</p>` : "";
        els.status.textContent = state.error;
        return;
    }
    renderPicker();
    const labels = P.labelsOf(view);
    const month = P.payMonthOf(view, state.month);
    els.body.innerHTML = [
        view.memberSettingsSaved === false ? memberPromptHtml() : "",
        monthHtml(month, labels),
        separateHtml(view.separatelyPaid, labels)
    ].join("");
}

function renderPicker() {
    const months = P.payMonths(state.view, state.year);
    const shown = months.find((m) => m.value === state.month);
    els.monthLabel.textContent = shown?.label ?? "";
    els.prev.disabled = !P.stepPayMonth(state.month, -1);
    els.next.disabled = !P.stepPayMonth(state.month, 1);
    els.months.innerHTML = months.map((m) => `
        <button type="button" data-month="${esc(m.value)}" aria-pressed="${m.value === state.month}">
            <span aria-hidden="true">${esc(m.short)}</span>${m.marked ? `<i class="wk-mdot" aria-hidden="true"></i>` : ""}
            <span class="sr-only">${esc(m.srLabel)}</span>
        </button>`).join("");
    showPressed(els.months);
}

function memberPromptHtml() {
    const action = { kind: "member", text: P.TEXT.openMember, icon: "tune", focus: "residency" };
    return `<p class="wk-pr-prompt">${ic("info")}<span>${esc(P.TEXT.memberPrompt)}</span>${fixButton(action, "member-prompt")}</p>`;
}

function monthHtml(month, labels) {
    const slips = month?.slips ?? [];
    if (!slips.length) return `<p class="wk-pr-empty note">${esc(P.TEXT.emptyMonth)}</p>`;
    const total = P.summaryView(month.summary, labels, month.payMonth);
    return `<div class="wk-slips">${slips.map((slip) => slipHtml(P.slipModel(slip, month, labels))).join("")}</div>
        ${total ? totalHtml(total) : ""}`;
}

/** One payslip card, in the order of §8.1. */
function slipHtml(s) {
    const id = `slip-${s.key}`;
    return `
        <article class="wk-slip" id="${esc(id)}" tabindex="-1" aria-labelledby="${esc(id)}-t">
            <div class="wk-slip-head">
                <h5 id="${esc(id)}-t">${esc(s.title)}</h5>
                <span class="badge ${esc(s.statusTone)}">${esc(s.statusWord)}</span>
            </div>
            ${s.othersText ? `<p class="note">${esc(s.othersText)}</p>` : ""}
            ${s.whenText ? `<p class="note">${esc(s.whenText)}</p>` : ""}
            ${datasetHtml(s.dataset)}
            <dl class="wk-slip-rows">
                ${rowHtml(P.TEXT.gross, s.gross, s.basisText, "gross")}
                ${rowHtml(P.TEXT.taxable, s.taxable, s.nonTaxableText)}
            </dl>
            <p class="wk-slip-sub">${esc(P.TEXT.deductions)}</p>
            <dl class="wk-slip-rows ded">
                ${lineHtml(s.tax)}
                ${lineHtml(s.resident)}
                <div class="grp"><dt>${esc(P.TEXT.insurance)}</dt><dd><dl class="wk-slip-rows sub">${s.insurance.map(lineHtml).join("")}</dl></dd></div>
                ${lineHtml(s.other)}
                ${rowHtml(P.TEXT.total, s.total, "", "sum")}
            </dl>
            <p class="wk-slip-net${s.netKnown ? "" : " unknown"}"><span>${esc(s.netLabel)}</span><b>${esc(s.net)}</b></p>
            ${reasonsHtml(s)}
            ${s.recordedText ? `<p class="note wk-slip-rec">${ic("receipt_long")}<span>${esc(s.recordedText)}</span></p>` : ""}
            ${s.warnings.map((w) => `<p class="note wk-slip-warn">${ic("info")}<span>${esc(w.message)}</span>${fixButton(w.action, w.key)}</p>`).join("")}
        </article>`;
}

function datasetHtml(d) {
    const parts = [esc(d.text), esc(d.checked), d.url ? ctx.sourceLink({ url: d.url, host: d.host }) : ""].filter(Boolean);
    return `<p class="note wk-src-line">${ic("table_view")}<span>${parts.join(" · ")}</span></p>`;
}

function rowHtml(label, value, sub = "", cls = "") {
    return `<div class="${esc(cls)}"><dt>${esc(label)}${sub ? `<span class="note">${esc(sub)}</span>` : ""}</dt><dd>${esc(value)}</dd></div>`;
}

function lineHtml(line) {
    return `<div class="st-${esc(line.tone)}"><dt>${esc(line.label)}${line.sub ? `<span class="note">${esc(line.sub)}</span>` : ""}</dt><dd>${esc(line.text)}</dd></div>`;
}

function reasonsHtml(s) {
    if (!s.reasons.length) return "";
    return `
        <div class="wk-slip-reasons">
            <p>${esc(P.TEXT.reasons)}</p>
            <ul>${s.reasons.map((r) => `<li>${esc(r.message)}</li>`).join("")}</ul>
            ${s.fixes.length ? `<div class="wk-slip-fixes">${s.fixes.map((f) => fixButton(f.action, f.key)).join("")}</div>` : ""}
        </div>`;
}

/** A fix button (one per form in a card, P.groupFixes); `key` brings the focus back to it after the form it opens. */
function fixButton(action, key) {
    if (!action) return "";
    return `<button class="btn sm" type="button" data-act="payroll-fix" data-kind="${esc(action.kind)}"
        data-place="${esc(action.placeId ?? "")}" data-month="${esc(action.month ?? "")}" data-focus="${esc(action.focus ?? "")}"
        data-k="payroll-${esc(key)}">${ic(action.icon)}${esc(action.text)}</button>`;
}

function totalHtml(t) {
    return `
        <article class="wk-slip wk-slip-total" aria-labelledby="payroll-total-t">
            <div class="wk-slip-head">
                <h5 id="payroll-total-t">${esc(t.title)}</h5>
                <span class="badge">${esc(t.statusWord)}</span>
            </div>
            <dl class="wk-slip-rows">
                ${rowHtml(P.TEXT.gross, t.gross, "", "gross")}
                ${rowHtml(P.TEXT.total, t.deductions, "", "sum")}
            </dl>
            <p class="wk-slip-net${t.net === "—" ? " unknown" : ""}"><span>${esc(t.netLabel)}</span><b>${esc(t.net)}</b></p>
            ${t.recordedNet ? `<p class="note wk-slip-rec">${ic("receipt_long")}<span>${esc(t.recordedNet)}</span></p>` : ""}
        </article>`;
}

function separateHtml(items, labels) {
    const list = (items ?? []).map((item) => P.separateView(item, labels));
    if (!list.length) return "";
    const action = { kind: "member", text: P.TEXT.openMember, icon: "tune", focus: "residentTax" };
    return `
        <section class="wk-pr-sep" aria-labelledby="payroll-sep-t">
            <h5 id="payroll-sep-t">${esc(P.TEXT.separate)}</h5>
            <ul class="wk-pr-seplist">${list.map((v) => `
                <li><span class="wk-pr-sepname">${esc(v.label)}</span>
                    <span class="badge ${esc(v.tone)}">${esc(v.word)}</span>${v.amount ? `<span class="wk-pr-sepyen">${esc(v.amount)}</span>` : ""}</li>`).join("")}</ul>
            <p>${fixButton(action, "separate")}</p>
        </section>`;
}

function openFix(button) {
    const { kind, place, month, focus } = button.dataset;
    state.refocus = button.dataset.k || null;
    if (kind === "member") return ctx.openSettings(button, { section: "tax", focus });
    if (kind === "place") return openPlaceTax(Number(place), button, { focus });
    if (kind === "payRecord") {
        state.refocus = null;
        return income?.openPayRecord(month, Number(place));
    }
    return undefined;
}

/** A form opened from the section closed: read the payslips again when it saved something. */
function afterForm() {
    if (!state.dirty) {
        state.refocus = null;
        return;
    }
    state.dirty = false;
    if (els.incomeDlg.open && state.year != null) loadPayroll(state.year);
    else state.refocus = null;
}

/** After a reload, the fix button that opened the form (or the section's title when the reason is gone). */
function refocus() {
    const key = state.refocus;
    state.refocus = null;
    if (!key) return;
    const top = [...document.querySelectorAll("dialog[open]")].pop();
    if (top !== els.incomeDlg) return;
    const active = document.activeElement;
    if (active && active !== document.body && els.incomeDlg.contains(active) && active.isConnected) return;
    const again = els.section.querySelector(`[data-k="${CSS.escape(key)}"]`);
    (again ?? els.title).focus();
}

// ---------------------------------------------------------------- deductions of the pay-record form (work-income.js)

/** Draws the 7 boxes of "Các khoản khấu trừ trên bảng lương (không bắt buộc)" (ids pay-ded-<key>, slots err-pay-deductions.<key>). */
export function drawDeductionFields(container) {
    container.innerHTML = P.DEDUCTION_FIELDS.map(({ key, label }) => `
        <div class="field">
            <label for="pay-ded-${esc(key)}">${esc(label)}</label>
            <span class="wk-inline"><input class="wk-input wk-yen" id="pay-ded-${esc(key)}" data-ded="${esc(key)}" type="text" inputmode="numeric"
                autocomplete="off" aria-describedby="err-pay-deductions.${esc(key)} err-pay-deductions"> yên</span>
            <p class="wk-ferr" id="err-pay-deductions.${esc(key)}" hidden></p>
        </div>`).join("");
}

// ---------------------------------------------------------------- "Thuế và khấu trừ" of a workplace

/** Opens the dialog of a place; `focus` names the field a reason is about. */
export async function openPlaceTax(placeId, opener, { focus = "" } = {}) {
    if (!ctx || !(placeId > 0)) return;
    const p = state.place;
    const mine = ++p.ticket;
    p.id = placeId;
    p.data = null;
    ctx.clearFieldErrors(els.placeForm, els.placeError);
    els.placeName.textContent = "";
    els.placeMissing.hidden = true;
    els.placeBody.innerHTML = `<p class="note">Đang tải…</p>`;
    els.placeSubmit.disabled = true;
    ctx.openDialog(els.placeDlg, opener);
    try {
        const data = await apiClient.workPlacePayroll(placeId);
        if (mine !== p.ticket) return;
        p.data = data;
        drawPlaceForm(P.openingPlaceForm(data?.settings));
        els.placeSubmit.disabled = false;
        focusPlaceField(focus);
    } catch (error) {
        if (mine !== p.ticket || ctx.signedOut(error)) return;
        els.placeBody.innerHTML = "";
        els.placeError.textContent = ctx.messageOf(error);
        els.placeError.hidden = false;
    }
}

function radios(name, options, value, describedBy = "") {
    return `<div class="wk-presets">${options.map(([v, label]) => `
        <label class="wk-radio"><input type="radio" name="${esc(name)}" value="${esc(v)}"${v === value ? " checked" : ""}${describedBy ? ` aria-describedby="${esc(describedBy)}"` : ""}> ${esc(label)}</label>`).join("")}</div>`;
}

const err = (prefix, key) => `<p class="wk-ferr" id="err-${esc(prefix)}-${esc(key)}" hidden></p>`;

function drawPlaceForm(form) {
    const d = state.place.data ?? {};
    const folded = P.columnFolded(d.settings, d.activeKouSources);
    if (folded) form.withholdingColumn = "OTSU";
    els.placeName.textContent = d.archived ? `${d.placeName ?? ""} (đã lưu trữ)` : (d.placeName ?? "");
    const options = [...(d.sourceOptions ?? [])];
    const current = Number(form.paySourcePlaceId) || null;
    if (current && !options.some((o) => o.id === current)) options.push({ id: current, name: `#${current}` });
    const sharedBy = P.sharedByLine(d.sharedBy);
    // "Trả chung bảng lương với…" only where there is another place to choose
    const withSource = options.length > 0 || Boolean(sharedBy);
    els.placeBody.innerHTML = `
        <p class="note">${esc(P.TEXT.placeIntro)}</p>
        <div class="field"${withSource ? "" : " hidden"}>
            <label for="ptax-source">${esc(P.TEXT.sourceLabel)}</label>
            <select class="select" id="ptax-source" name="paySourcePlaceId" aria-describedby="ptax-source-note err-ptax-paySourcePlaceId"${sharedBy && !current ? " disabled" : ""}>
                <option value="">${esc(P.TEXT.sourceNone)}</option>
                ${options.map((o) => `<option value="${esc(o.id)}">${esc(o.name)}</option>`).join("")}
            </select>
            <p class="note" id="ptax-source-note">${esc(sharedBy || P.TEXT.sourceNote)}</p>
            ${err("ptax", "paySourcePlaceId")}
        </div>
        <p class="wk-ptax-shared" id="ptax-shared" hidden></p>
        <div class="wk-ptax-own" id="ptax-own">
            <fieldset class="field" id="ptax-g-payPeriod">
                <legend class="field-title">${esc(P.TEXT.payPeriod)}</legend>
                ${radios("payPeriod", P.PAY_PERIODS, form.payPeriod, "ptax-period-note")}
                <p class="note" id="ptax-period-note">${esc(P.TEXT.payPeriodNote)}</p>
                <p class="wk-ptax-stop" id="ptax-period-other" role="status">${ic("info")}<span></span></p>
                ${err("ptax", "payPeriod")}
            </fieldset>
            <fieldset class="field" id="ptax-g-payMonthOffset">
                <legend class="field-title">${esc(P.TEXT.payMonthOffset)}</legend>
                ${radios("payMonthOffset", P.PAY_MONTH_OFFSETS, form.payMonthOffset, "ptax-offset-note")}
                <p class="note" id="ptax-offset-note">${esc(P.TEXT.payMonthNote)}</p>
                ${err("ptax", "payMonthOffset")}
            </fieldset>
            <div class="wk-ptax-folded" id="ptax-col-folded"${folded ? "" : " hidden"}>
                <p>${esc(P.columnFoldedLine(d.activeKouSources))}</p>
                <button class="btn sm" type="button" data-act="ptax-kou-move">${esc(P.TEXT.columnMove)}</button>
            </div>
            <fieldset class="field" id="ptax-g-withholdingColumn"${folded ? " hidden" : ""}>
                <legend class="field-title">${esc(P.TEXT.column)}
                    <button class="btn sm wk-help-btn" type="button" data-act="ptax-help" aria-expanded="false" aria-controls="ptax-col-help">${ic("help")}<span class="sr-only">${esc(P.TEXT.columnHelpButton)}</span></button></legend>
                <p class="wk-help" id="ptax-col-help" hidden>${esc(P.COLUMN_HELP)}</p>
                ${radios("withholdingColumn", P.COLUMNS, form.withholdingColumn, "ptax-col-note")}
                <p class="note" id="ptax-col-note">${esc(P.TEXT.columnNote)}</p>
                <p class="note wk-ptax-hint" id="ptax-kou-hint" hidden>${esc(P.soleKouHint(d.activeKouSources) || P.kouHint(d.otherKouSources))}</p>
                ${err("ptax", "withholdingColumn")}
            </fieldset>
            <div class="wk-ptax-kou" id="ptax-kou" hidden>
                <div class="field">
                    <label for="ptax-dependents">${esc(P.TEXT.dependents)}</label>
                    <select class="select wk-ptax-dep" id="ptax-dependents" name="dependents" aria-describedby="ptax-dep-note err-ptax-dependents">
                        ${P.DEPENDENT_OPTIONS.map(([v, label]) => `<option value="${esc(v)}"${v === form.dependents ? " selected" : ""}>${esc(label)}</option>`).join("")}
                    </select>
                    <p class="note" id="ptax-dep-note">${esc(P.TEXT.dependentsNote)}</p>
                    ${err("ptax", "dependents")}
                </div>
                <fieldset class="field" id="ptax-g-workingStudent">
                    <legend class="field-title">${esc(P.TEXT.workingStudent)}</legend>
                    ${radios("workingStudent", P.YES_NO, form.workingStudent)}
                    ${err("ptax", "workingStudent")}
                </fieldset>
            </div>
            <fieldset class="field" id="ptax-g-itemsAny">
                <legend class="field-title">${esc(P.TEXT.items)}</legend>
                ${radios("itemsAny", P.ITEMS_ANY, P.itemsAnyOf(form.items), "ptax-items-note")}
                <p class="note" id="ptax-items-note">${esc(P.TEXT.itemsNote)}</p>
            </fieldset>
            <div class="wk-ptax-items" id="ptax-items" hidden>
                <p class="note">${esc(P.TEXT.itemsPick)}</p>
                ${P.PLACE_ITEMS.map((item) => itemHtml(item, form.items[item.key])).join("")}
            </div>
        </div>`;
    els.placeForm.elements.namedItem("paySourcePlaceId").value = form.paySourcePlaceId;
    updatePlaceForm();
}

function itemHtml(item, value) {
    const key = item.key;
    return `
        <fieldset class="field wk-ptax-item" id="ptax-g-${esc(key)}">
            <legend class="field-title">${esc(item.label)}</legend>
            ${radios(`${key}.mode`, P.ITEM_MODES, value?.mode ?? "")}
            <div class="field wk-ptax-yen" id="ptax-yen-${esc(key)}" hidden>
                <label for="ptax-${esc(key)}-yen">${esc(P.TEXT.monthlyYen)}</label>
                <span class="wk-inline"><input class="wk-input wk-yen" id="ptax-${esc(key)}-yen" name="${esc(key)}.monthlyYen" type="text"
                    inputmode="numeric" autocomplete="off" value="${esc(value?.yen ?? "")}" aria-describedby="err-ptax-${esc(key)}.monthlyYen"> yên</span>
            </div>
            ${err("ptax", `${key}.mode`)}
            ${err("ptax", `${key}.monthlyYen`)}
            ${err("ptax", key)}
        </fieldset>`;
}

const fieldValue = (form, name) => form.elements.namedItem(name)?.value ?? "";

function readPlaceForm() {
    const f = els.placeForm;
    const rows = {};
    P.PLACE_ITEMS.forEach(({ key }) => {
        rows[key] = { mode: fieldValue(f, `${key}.mode`), yen: fieldValue(f, `${key}.monthlyYen`) };
    });
    return {
        paySourcePlaceId: fieldValue(f, "paySourcePlaceId"),
        payPeriod: fieldValue(f, "payPeriod"),
        payMonthOffset: fieldValue(f, "payMonthOffset"),
        withholdingColumn: fieldValue(f, "withholdingColumn"),
        dependents: fieldValue(f, "dependents"),
        workingStudent: fieldValue(f, "workingStudent"),
        items: P.itemsFor(fieldValue(f, "itemsAny"), rows)
    };
}

/** Answers that follow from the one just given, always shown so the member can change them; never over a given answer. */
function onPlaceChange(event) {
    const { name, value } = event.target;
    if (name === "itemsAny" && value === "YES") {
        P.PLACE_ITEMS.forEach(({ key }) => {
            const mode = els.placeForm.elements.namedItem(`${key}.mode`);
            if (!mode.value) mode.value = "NOT_APPLICABLE";
        });
    }
    if (name === "withholdingColumn" && value === "KOU") {
        const dependents = $("#ptax-dependents", els.placeForm);
        if (!dependents.value) dependents.value = "0";
    }
    updatePlaceForm();
}

/** Shows what applies: the shared line or the groups, the 甲 part and its hint, the items and the amounts of "Có trừ". */
function updatePlaceForm() {
    const own = $("#ptax-own", els.placeForm);
    if (!own) return;
    const form = readPlaceForm();
    const d = state.place.data ?? {};
    const shared = P.sharedLine(form.paySourcePlaceId, [...(d.sourceOptions ?? [])]);
    const line = $("#ptax-shared", els.placeForm);
    line.textContent = shared;
    line.hidden = !shared;
    own.hidden = Boolean(shared);
    const stop = $("#ptax-period-other", els.placeForm);
    const stopText = form.payPeriod === "OTHER" ? P.TEXT.payPeriodOther : "";
    stop.classList.toggle("on", Boolean(stopText));
    stop.lastElementChild.textContent = stopText;
    $("#ptax-items", els.placeForm).hidden = fieldValue(els.placeForm, "itemsAny") !== "YES";
    const missing = P.missingLine(form);
    els.placeMissing.textContent = missing;
    els.placeMissing.hidden = !missing;
    const kou = form.withholdingColumn === "KOU";
    $("#ptax-kou", els.placeForm).hidden = !kou;
    const hint = $("#ptax-kou-hint", els.placeForm);
    hint.hidden = !kou || !hint.textContent;
    P.PLACE_ITEMS.forEach(({ key }) => {
        $(`#ptax-yen-${CSS.escape(key)}`, els.placeForm).hidden = form.items[key].mode !== "DEDUCTED";
    });
}

function onPlaceClick(event) {
    if (event.target.closest("[data-act='ptax-kou-move']")) return moveKouHere();
    const button = event.target.closest("[data-act='ptax-help']");
    if (!button) return;
    event.preventDefault();
    const help = $("#ptax-col-help", els.placeForm);
    help.hidden = !help.hidden;
    button.setAttribute("aria-expanded", String(!help.hidden));
}

/** "Đổi: tờ khai nộp ở nơi này": the folded question opens on "Đã nộp"; nothing moves before the save. */
function moveKouHere() {
    $("#ptax-col-folded", els.placeForm).hidden = true;
    $("#ptax-g-withholdingColumn", els.placeForm).hidden = false;
    const kou = $("[name='withholdingColumn'][value='KOU']", els.placeForm);
    kou.checked = true;
    kou.dispatchEvent(new Event("change", { bubbles: true }));
    kou.focus();
}

/** The element each `fields` key of a 400 marks and focuses. */
function placeInputs() {
    const f = els.placeForm;
    const first = (name) => f.querySelector(`[name="${CSS.escape(name)}"]`);
    const inputs = {
        paySourcePlaceId: first("paySourcePlaceId"),
        payPeriod: first("payPeriod"),
        payMonthOffset: first("payMonthOffset"),
        withholdingColumn: first("withholdingColumn"),
        dependents: first("dependents"),
        workingStudent: first("workingStudent")
    };
    P.PLACE_ITEMS.forEach(({ key }) => {
        inputs[key] = first(`${key}.mode`);
        inputs[`${key}.mode`] = first(`${key}.mode`);
        inputs[`${key}.monthlyYen`] = first(`${key}.monthlyYen`);
    });
    return inputs;
}

/** Focuses the field a reason is about; an item whose rows are folded → the question that opens them. */
function focusPlaceField(focus) {
    const item = P.PLACE_ITEMS.some(({ key }) => key === focus);
    const inGroup = (name) => {
        const group = $(`#ptax-g-${CSS.escape(name)}`, els.placeForm);
        return group && ($("input:checked", group) ?? $("input", group));
    };
    const target = [
        focus === "dependents" ? $("#ptax-dependents", els.placeForm) : focus ? inGroup(focus) : null,
        item ? inGroup("itemsAny") : null,
        focus === "withholdingColumn" ? $("[data-act='ptax-kou-move']", els.placeForm) : null,
        $("#ptax-source", els.placeForm),
        inGroup("payPeriod")
    ].find((el) => el && !el.disabled && !el.closest("[hidden]"));
    if (!target) return;
    target.focus();
    target.scrollIntoView({ block: "center" });
}

async function submitPlace(event) {
    event.preventDefault();
    const p = state.place;
    if (!p.data || p.busy) return;
    ctx.clearFieldErrors(els.placeForm, els.placeError);
    const form = readPlaceForm();
    const inputs = placeInputs();
    const problems = P.placePayrollProblems(form);
    if (problems.length) {
        problems.forEach(([field, message]) => ctx.setFieldError("ptax", field, message, inputs[field]));
        inputs[problems[0][0]]?.focus();
        return;
    }
    p.busy = true;
    els.placeSubmit.disabled = true;
    const moves = P.movesKou(form, p.data.activeKouSources);
    const moved = moves ? ` ${p.data.activeKouSources.map((o) => o.name).join(", ")} chuyển sang cột 乙.` : "";
    try {
        const body = P.placePayrollBody(form, p.data.settings);
        const result = await apiClient.workSavePlacePayroll(p.id, moves ? { ...body, soleKou: true } : body);
        const name = result?.placeName ?? p.data.placeName ?? "";
        if (result?.changed === false) {
            showSiteNotice("Không có thay đổi nào.");
        } else {
            showSiteNotice(`Đã lưu thông tin thuế của “${name}”.${moved}`);
            state.dirty = true;
        }
        if (result) p.data = result;
        els.placeDlg.close();
    } catch (error) {
        if (ctx.signedOut(error)) return;
        if (error.status === 400) {
            ctx.showFieldErrors("ptax", els.placeError, error, inputs);
        } else {
            els.placeError.textContent = ctx.messageOf(error);
            els.placeError.hidden = false;
        }
    } finally {
        p.busy = false;
        els.placeSubmit.disabled = !p.data;
    }
}

// ---------------------------------------------------------------- "Thông tin thuế chung" in "Cài đặt"

/** Called by work-settings.js each time the dialog opens. */
export async function loadTaxSettings() {
    if (!ctx) return;
    const t = state.tax;
    const mine = ++t.ticket;
    ctx.clearFieldErrors(els.taxForm, els.taxError);
    els.taxStatus.textContent = "";
    els.taxSubmit.disabled = true;
    if (!t.data) els.taxBody.innerHTML = `<p class="note">Đang tải…</p>`;
    try {
        const data = await apiClient.workTaxSettings();
        if (mine !== t.ticket) return;
        t.data = data;
        drawTaxForm(P.taxFormOf(data?.settings));
        els.taxSubmit.disabled = false;
    } catch (error) {
        if (mine !== t.ticket || ctx.signedOut(error)) return;
        t.data = null;
        els.taxBody.innerHTML = "";
        els.taxError.textContent = ctx.messageOf(error);
        els.taxError.hidden = false;
    }
}

/** Brings the group into view (a "Mở Thông tin thuế chung" button); `focus` names its field. */
export function showTaxGroup(focus = "") {
    els.taxSection.scrollIntoView({ block: "start" });
    const group = focus ? $(`#tax-g-${CSS.escape(focus)}`, els.taxForm) : null;
    const target = group ? ($("input:checked", group) ?? $("input", group)) : null;
    (target ?? els.taxSection).focus({ preventScroll: Boolean(!target) });
}

function drawTaxForm(form) {
    els.taxBody.innerHTML = P.TAX_GROUPS.map((g) => {
        const value = g.key === "residency" ? form.residency : form[g.key]?.status ?? "";
        const yenName = `${g.key}.${g.yenField}`;
        return `
            <fieldset class="field wk-tax-g" id="tax-g-${esc(g.key)}">
                <legend class="field-title">${esc(g.label)}</legend>
                ${radios(g.statusField, g.options, value, `tax-note-${g.key}`)}
                ${g.yenField ? `
                <div class="field wk-ptax-yen" id="tax-yen-${esc(g.key)}" hidden>
                    <label for="tax-${esc(g.key)}-yen">${esc(g.yenLabel)}</label>
                    <span class="wk-inline"><input class="wk-input wk-yen" id="tax-${esc(g.key)}-yen" name="${esc(yenName)}" type="text"
                        inputmode="numeric" autocomplete="off" value="${esc(form[g.key]?.yen ?? "")}" aria-describedby="err-tax-${esc(yenName)}"> yên</span>
                </div>` : ""}
                <p class="note" id="tax-note-${esc(g.key)}">${esc(g.note)}</p>
                ${err("tax", g.statusField)}
                ${g.yenField ? err("tax", yenName) : ""}
                ${g.key === "residency" ? "" : err("tax", g.key)}
            </fieldset>`;
    }).join("");
    updateTaxForm();
}

function readTaxForm() {
    const f = els.taxForm;
    const form = {};
    P.TAX_GROUPS.forEach((g) => {
        if (g.key === "residency") form.residency = fieldValue(f, "residency");
        else form[g.key] = { status: fieldValue(f, g.statusField), yen: fieldValue(f, `${g.key}.${g.yenField}`) };
    });
    return form;
}

function updateTaxForm() {
    const form = readTaxForm();
    P.TAX_GROUPS.forEach((g) => {
        const box = g.yenField && $(`#tax-yen-${CSS.escape(g.key)}`, els.taxForm);
        if (box) box.hidden = form[g.key]?.status !== g.yenWhen;
    });
}

function taxInputs() {
    const first = (name) => els.taxForm.querySelector(`[name="${CSS.escape(name)}"]`);
    const inputs = {};
    P.TAX_GROUPS.forEach((g) => {
        inputs[g.statusField] = first(g.statusField);
        if (g.key !== "residency") {
            inputs[g.key] = first(g.statusField);
            inputs[`${g.key}.${g.yenField}`] = first(`${g.key}.${g.yenField}`);
        }
    });
    return inputs;
}

async function submitTax(event) {
    event.preventDefault();
    const t = state.tax;
    if (!t.data || t.busy) return;
    ctx.clearFieldErrors(els.taxForm, els.taxError);
    els.taxStatus.textContent = "";
    const form = readTaxForm();
    const inputs = taxInputs();
    const problems = P.taxSettingsProblems(form);
    if (problems.length) {
        problems.forEach(([field, message]) => ctx.setFieldError("tax", field, message, inputs[field]));
        inputs[problems[0][0]]?.focus();
        return;
    }
    t.busy = true;
    els.taxSubmit.disabled = true;
    els.taxStatus.textContent = "Đang lưu…";
    try {
        const result = await apiClient.workSaveTaxSettings(P.taxSettingsBody(form));
        if (result) t.data = result;
        if (result?.changed === false) {
            els.taxStatus.textContent = "Không có thay đổi nào.";
        } else {
            els.taxStatus.textContent = "Đã lưu thông tin thuế chung.";
            state.dirty = true;
        }
    } catch (error) {
        els.taxStatus.textContent = "";
        if (ctx.signedOut(error)) return;
        if (error.status === 400) {
            ctx.showFieldErrors("tax", els.taxError, error, inputs);
        } else {
            els.taxError.textContent = ctx.messageOf(error);
            els.taxError.hidden = false;
        }
    } finally {
        t.busy = false;
        els.taxSubmit.disabled = !t.data;
    }
}
