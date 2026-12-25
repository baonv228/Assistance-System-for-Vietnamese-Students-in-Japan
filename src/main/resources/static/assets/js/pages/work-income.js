// "Thu nhập" of /work (Phase 2, contract docs/contribution/so-lam-them-hop-dong-phase-2-3.md §6.3 and §6.5): the estimate
// of a year from the hours and wages the member typed (12 months as stacked bars, by workplace; "Bảng lương tháng (ước
// tính)" after tax stands above it, work-payroll.js), the notices
// (minimum wage first), the reference thresholds with their source, the rules used, and "Bảng lương đã nhận" (pay
// records of the year compared with the estimate: add, edit, delete). Opened by work.js (link "Thu nhập", #income),
// which hands over its shared helpers (`ctx`: dialogs, WMSG-05 question, field errors, cards).
// The browser never computes money: every amount is the server's, worded by lib/work-money.js. Every API text goes
// through esc(). Wording (BR-W15): amounts are "ước tính"; nothing here says what is owed or paid in tax.
import { apiClient } from "../api/client.js";
import { showSiteNotice } from "../components/site-header.js";
import { esc, ic } from "../lib/ui.js";
import * as V from "../lib/work-view.js";
import * as M from "../lib/work-money.js";
import * as P from "../lib/work-payroll.js";
import { connectIncome, drawDeductionFields, loadPayroll } from "./work-payroll.js";

const $ = (selector, root = document) => root.querySelector(selector);

const FIRST_YEAR = 2000;

let ctx = null;
const els = {};
const state = {
    year: null,
    ticket: 0,
    income: null,          // GET /income?year=
    pay: null,             // GET /pay-records?year=
    payError: "",
    payEditing: null,
    dedTouched: false,     // the deductions part was typed in: the save sends `deductions` (else the stored ones stay)
    placeList: []          // every workplace (archived too): a pay record may belong to one no longer used
};

/** Called once by work.js with its shared helpers. */
export function initIncome(context) {
    ctx = context;
    Object.assign(els, {
        dlg: $("#dlg-income"),
        year: $("#income-year"),
        prev: $("#income-prev"),
        next: $("#income-next"),
        status: $("#income-status"),
        body: $("#income-body"),
        pay: $("#income-pay"),
        payListView: $("#pay-list-view"),
        paySummary: $("#pay-summary"),
        payList: $("#pay-list"),
        payForm: $("#pay-form"),
        payFormTitle: $("#pay-form-title"),
        payError: $("#pay-error"),
        payPlace: $("#pay-place"),
        payMonth: $("#pay-month"),
        payGross: $("#pay-gross"),
        payTransport: $("#pay-transport"),
        payNet: $("#pay-net"),
        payNote: $("#pay-note"),
        payDed: $("#pay-ded"),
        payDedFields: $("#pay-ded-fields"),
        paySubmit: $("#pay-submit"),
        disclaimers: $("#income-disclaimers")
    });
    els.dlg.addEventListener("click", onClick);
    els.payForm.addEventListener("submit", submitPay);
    drawDeductionFields(els.payDedFields);
    els.payDedFields.addEventListener("input", () => {
        state.dedTouched = true;
    });
    connectIncome({ openPayRecord: openPayRecordFor });
    // a wage added from "Thêm lương ở Nơi làm" changes the estimate shown under it
    $("#dlg-places")?.addEventListener("close", () => {
        if (els.dlg.open) load();
    });
}

const thisYear = () => Number(ctx.today().slice(0, 4));

/** Opens the dialog on this year (or the year shown last). */
export async function openIncome(opener) {
    if (!ctx) return;
    state.year ??= thisYear();
    showPayList(false);
    ctx.openDialog(els.dlg, opener);
    await load();
}

function onClick(event) {
    const button = event.target.closest("[data-act], [data-year-step]");
    if (!button || !els.dlg.contains(button)) return;
    event.stopPropagation();                             // not the page's own actions
    if (button.dataset.yearStep) return stepYear(Number(button.dataset.yearStep));
    const record = (state.pay?.records ?? []).find((r) => String(r.id) === button.dataset.id);
    switch (button.dataset.act) {
        case "inc-places":
            return ctx.openPlaces(button);
        case "pay-new":
            return openPayForm(null);
        case "pay-edit":
            return record ? openPayForm(record) : undefined;
        case "pay-delete":
            return record ? deletePay(record) : undefined;
        case "pay-back":
            return showPayList(true);
        default:
            return undefined;
    }
}

function stepYear(step) {
    const year = state.year + step;
    if (year < FIRST_YEAR || year > thisYear() + 1) return;
    state.year = year;
    showPayList(false);
    load();
}

function updateYearButtons() {
    els.year.textContent = `Năm ${state.year}`;
    els.prev.disabled = state.year <= FIRST_YEAR;
    els.next.disabled = state.year >= thisYear() + 1;
}

// ---------------------------------------------------------------- loading

async function load() {
    const year = state.year;
    const mine = ++state.ticket;
    updateYearButtons();
    loadPayroll(year);
    els.body.setAttribute("aria-busy", "true");
    els.status.textContent = `Đang tải thu nhập ước tính năm ${year}…`;
    if (!state.income || state.income.year !== year) els.body.innerHTML = `<p class="note">Đang tải…</p>`;
    const [income, pay] = await Promise.allSettled([apiClient.workIncome(year), apiClient.workPayRecords(year)]);
    if (mine !== state.ticket) return;
    els.body.removeAttribute("aria-busy");
    if (income.status === "rejected") {
        const error = income.reason;
        if (ctx.signedOut(error)) return;
        state.income = null;
        els.body.innerHTML = `<p class="alert error">${esc(ctx.messageOf(error))}</p>`;
        els.pay.hidden = true;
        els.disclaimers.innerHTML = "";
        els.status.textContent = ctx.messageOf(error);
        return;
    }
    state.income = income.value;
    state.pay = pay.status === "fulfilled" ? pay.value : null;
    state.payError = pay.status === "rejected" ? ctx.messageOf(pay.reason) : "";
    els.body.innerHTML = incomeHtml(income.value);
    els.disclaimers.innerHTML = `<p class="note wk-disclaimer">${ic("info")}<span>${esc(income.value.disclaimer || V.DISCLAIMER)}</span></p>`;
    els.pay.hidden = false;
    renderPay();
    els.status.textContent = `Đã hiện thu nhập ước tính năm ${year}.`;
}

// ---------------------------------------------------------------- the estimate

// The year's totals before tax ("Cả năm": "Dự kiến cả năm" / "Đã làm") are no longer drawn (user decision 22/12/2026):
// "Bảng lương tháng (ước tính)" (after tax, work-payroll.js) stands first in the dialog instead. The API still sends
// `totals`; only the hours without a wage are kept from that part. `incomeDisclaimer` is not drawn either (user decision
// 22/12/2026); the general disclaimer stays at the end of the dialog.
function incomeHtml(d) {
    const without = Number(d.totals?.forecast?.minutesWithoutWage) || 0;
    return `
        ${without ? `<p class="wk-inc-missing">${ic("schedule")}<span>${esc(`${V.formatMinutes(without)} làm chưa có mức lương nên chưa được tính.`)}
            <button class="btn sm" type="button" data-act="inc-places">${ic("payments")}Thêm lương ở Nơi làm</button></span></p>` : ""}
        ${noticesHtml(d.notices)}
        ${thresholdsHtml(d.thresholds, d.year ?? state.year)}
        ${monthsHtml(d.months)}
        ${placesHtml(d.byPlace)}
        ${rulesHtml(d.rules)}`;
}

function noticesHtml(notices) {
    const list = M.sortNotices(notices);
    if (!list.length) return "";
    return `
        <section class="wk-inc-sec" aria-labelledby="inc-notices-title">
            <h4 class="wk-subhead" id="inc-notices-title">Lưu ý về lương <span class="note">(${esc(list.length)})</span></h4>
            <div class="wk-warn-list">${list.map(ctx.noticeCard).join("")}</div>
        </section>`;
}

function thresholdsHtml(thresholds, year) {
    const statuses = thresholds?.statuses ?? [];
    const body = statuses.length
        ? `<p>Thu nhập để so với mốc: <b>${esc(M.formatYen(thresholds.comparableYen))}</b> <span class="note">(ước tính)</span></p>
            ${thresholds.basis ? `<p class="note">${esc(thresholds.basis)}</p>` : ""}
            <div class="wk-warn-list">${statuses.map(thresholdCard).join("")}</div>`
        : `<p class="note">${esc(`Chưa có mốc tham khảo cho năm ${year}.`)}</p>`;
    return `
        <section class="wk-inc-sec" aria-labelledby="inc-thr-title">
            <h4 class="wk-subhead" id="inc-thr-title">Mốc thu nhập tham khảo</h4>
            ${body}
        </section>`;
}

function thresholdCard(status) {
    const t = M.thresholdModel(status);
    return `
        <article class="wk-warn compact tone-${esc(t.level.tone)}">
            <p class="wk-warn-head">${ctx.levelBadge(t.level)}<span class="wk-where">${esc(t.amount)}</span>
                ${t.student ? `<span class="badge">Áp dụng khi có 勤労学生控除</span>` : ""}
                ${t.unverified ? `<span class="badge warn">${ic("help")}${esc(M.SOURCE_UNVERIFIED)}</span>` : ""}</p>
            <p><b>${esc(t.label)}</b></p>
            ${t.message ? `<p class="wk-warn-msg">${esc(t.message)}</p>` : ""}
            ${t.note ? `<p class="note">${esc(t.note)}</p>` : ""}
            ${t.checked || t.source ? `<p class="note wk-src-line">${esc(t.checked)}${t.checked && t.source ? " · " : ""}${ctx.sourceLink(t.source)}</p>` : ""}
        </article>`;
}

/** The 12 months: stacked bars of the forecast's parts, the actual gross as a line, the recorded pay as a diamond. */
function monthsHtml(months) {
    const rows = M.incomeMonthsModel(months);
    if (!rows.length) return "";
    const keys = M.incomeComponents({});
    return `
        <section class="wk-inc-sec" aria-labelledby="inc-months-title">
            <h4 class="wk-subhead" id="inc-months-title">Theo tháng</h4>
            <p class="wk-legend note" aria-hidden="true">${keys.map((c) => `<span><i class="wk-key ${esc(c.key)}"></i>${esc(c.label)}</span>`).join("")}
                <span><i class="wk-key mark-actual"></i>Đã làm</span><span><i class="wk-key mark-rec"></i>Bảng lương</span></p>
            <ol class="wk-inc-months">${rows.map((r) => `
                <li class="wk-inc-month${r.empty ? " empty" : ""}">
                    <span class="wk-inc-m">${esc(r.label)}</span>
                    <div class="wk-inc-bar" aria-hidden="true">
                        <div class="wk-inc-stack">${r.segments.map((s) => `<i class="${esc(s.key)}" style="width:${esc(s.pct)}%"></i>`).join("")}</div>
                        ${r.hasActual ? `<i class="wk-inc-actual" style="left:${esc(r.actualPct)}%"></i>` : ""}
                        ${r.recordedPct != null ? `<i class="wk-inc-rec" style="left:${esc(r.recordedPct)}%"></i>` : ""}
                    </div>
                    <span class="wk-inc-figs">${r.empty ? `<span class="note">Chưa có ca</span>`
                        : `Ước tính <b>${esc(r.forecast)}</b> · đã làm ${esc(r.actual)}${r.recorded ? ` · bảng lương ${esc(r.recorded)}` : ""}${r.withoutWage ? `<span class="note"> · ${esc(r.withoutWage)} chưa có lương</span>` : ""}`}</span>
                </li>`).join("")}</ol>
        </section>`;
}

function placesHtml(byPlace) {
    const list = byPlace ?? [];
    if (!list.length) return "";
    return `
        <section class="wk-inc-sec" aria-labelledby="inc-places-title">
            <h4 class="wk-subhead" id="inc-places-title">Theo nơi làm</h4>
            <ul class="wk-byplace-list wk-inc-places">${list.map((p) => `
                <li class="${esc(V.placeColor(p.colorIndex))}"><span class="wk-dot" aria-hidden="true"></span>
                    <b>${esc(p.name)}</b>${p.archived ? ` <span class="badge">${ic("inventory_2")}Đã lưu trữ</span>` : ""}
                    <span class="note">${esc([p.wage ? M.wageSummary(p.wage) : "Chưa có lương theo giờ", p.prefectureName].filter(Boolean).join(" · "))}</span>
                    <span class="wk-inc-place-figs">${esc(`Ước tính ${M.formatYen(M.grossOf(p.forecast))} · đã làm ${M.formatYen(M.grossOf(p.actual))}`)}</span></li>`).join("")}</ul>
        </section>`;
}

/** How the estimate is made, with the official sources of the rules (law text, 国税庁). */
function rulesHtml(rules) {
    if (!rules) return "";
    const pct = (value) => `${Math.trunc(Number(value) || 0)}%`;
    const sources = rules.sources ?? [];
    return `
        <details class="wk-inc-rules">
            <summary>${ic("gavel")}<span>Cách Senpai ơi ước tính và nguồn chính thức</span></summary>
            <ul class="wk-notes">
                <li>Lương theo giờ: giờ làm (đã trừ giờ nghỉ) × mức lương áp dụng vào ngày của ca.</li>
                <li>${esc(`Phụ cấp làm đêm: giờ làm trong khung ${rules.nightWindow || M.NIGHT_WINDOW} × lương giờ × % bạn nhập cho nơi làm (Luật Lao động: tối thiểu ${pct(rules.nightPremiumPct)}).`)}</li>
                <li>${esc(`Phụ cấp làm thêm giờ (ước tính): giờ làm vượt 8 giờ một ngày hoặc 40 giờ một tuần T2–CN, cộng giờ ở mọi nơi làm, × ${pct(rules.overtimePremiumPct)}. Nơi nào trả phần này tùy hợp đồng.`)}</li>
                <li>Tiền đi lại: số ngày đi làm × tiền đi lại mỗi ngày bạn nhập.</li>
                ${rules.commuteNontaxYen ? `<li>${esc(`Khi so với mốc thu nhập, tiền đi lại được trừ ra, tối đa ${M.formatYen(rules.commuteNontaxYen)} mỗi tháng.`)}</li>` : ""}
            </ul>
            ${sources.length ? `<ul class="wk-rule-list">${sources.map(ruleItem).join("")}</ul>` : ""}
        </details>`;
}

function ruleItem(rule) {
    const s = M.sourceModel(rule);
    return `<li>
        <p><b>${esc(V.ruleTitle(rule.code))}</b>
            ${s.unverified ? `<span class="badge warn">${ic("help")}${esc(M.SOURCE_UNVERIFIED)}</span>` : `<span class="badge ok">${ic("verified")}Đã đối chiếu văn bản</span>`}</p>
        ${rule.note ? `<p class="note">${esc(rule.note)}</p>` : ""}
        ${s.checked || s.source ? `<p class="note">${esc(s.checked)}${s.checked && s.source ? " · " : ""}${ctx.sourceLink(s.source)}</p>` : ""}
    </li>`;
}

// ---------------------------------------------------------------- "Bảng lương đã nhận"

const PAY_INPUTS = () => ({
    workPlaceId: els.payPlace,
    month: els.payMonth,
    grossYen: els.payGross,
    transportYen: els.payTransport,
    netYen: els.payNet,
    note: els.payNote,
    deductions: dedInput(P.DEDUCTION_FIELDS[0].key),
    ...Object.fromEntries(P.DEDUCTION_FIELDS.map(({ key }) => [`deductions.${key}`, dedInput(key)]))
});

const dedInput = (key) => els.payDedFields.querySelector(`[data-ded="${CSS.escape(key)}"]`);

/** The deduction boxes' texts by key. */
function dedValues() {
    return Object.fromEntries(P.DEDUCTION_FIELDS.map(({ key }) => [key, dedInput(key)?.value ?? ""]));
}

function showPayList(focus) {
    els.payForm.hidden = true;
    els.payListView.hidden = false;
    if (!focus) return;
    const again = state.payEditing && $(`[data-act='pay-edit'][data-id='${CSS.escape(String(state.payEditing.id))}']`, els.pay);
    (again || $("[data-act='pay-new']", els.pay)).focus();
}

function renderPay() {
    const year = state.year;
    if (!state.pay) {
        els.paySummary.textContent = state.payError || "Chưa tải được bảng lương.";
        els.payList.innerHTML = "";
        return;
    }
    const records = state.pay.records ?? [];
    els.paySummary.textContent = records.length ? `${records.length} bảng lương năm ${year}.` : `Chưa có bảng lương nào của năm ${year}.`;
    els.payList.innerHTML = records.map(payItem).join("");
}

function payItem(r) {
    const id = esc(r.id);
    const what = esc(`${M.monthLabel(r.month, true)} · ${r.placeName ?? ""}`);
    const amounts = [`Tổng lương ${M.formatYen(r.grossYen)}`];
    if (r.transportYen != null) amounts.push(`đi lại ${M.formatYen(r.transportYen)}`);
    if (r.netYen != null) amounts.push(`sau khấu trừ ${M.formatYen(r.netYen)}`);
    const estimate = r.estimate
        ? `Ước tính ${M.formatYen(r.estimate.grossYen)} (${Number(r.estimate.shifts) || 0} ca) · ${M.differenceText(r)}` : "";
    const without = Number(r.estimate?.minutesWithoutWage) || 0;
    return `
        <li class="wk-item ${esc(V.placeColor(r.colorIndex))}">
            <span class="wk-dot" aria-hidden="true"></span>
            <div class="wk-item-txt">
                <b>${what}</b>
                <span>${esc(amounts.join(" · "))}</span>
                ${estimate ? `<span class="note">${esc(estimate)}</span>` : ""}
                ${without ? `<span class="note">${esc(`${V.formatMinutes(without)} làm trong tháng chưa có mức lương nên ước tính thấp hơn.`)}</span>` : ""}
                ${r.note ? `<span class="note">${esc(r.note)}</span>` : ""}
            </div>
            <div class="wk-item-acts">
                <button class="btn sm" type="button" data-act="pay-edit" data-id="${id}">${ic("edit")}Sửa<span class="sr-only"> ${what}</span></button>
                <button class="btn sm dan" type="button" data-act="pay-delete" data-id="${id}">${ic("delete")}Xóa<span class="sr-only"> ${what}</span></button>
            </div>
        </li>`;
}

/** The month a new record names first: last month in this year, December of a past year, January of the next. */
function defaultMonth(year) {
    const today = ctx.today();
    const now = Number(today.slice(0, 4));
    if (now > year) return `${year}-12`;
    if (year > now) return `${year}-01`;
    const month = Math.max(1, Number(today.slice(5, 7)) - 1);
    return `${year}-${String(month).padStart(2, "0")}`;
}

/**
 * A "Sửa bảng lương tháng MM/yyyy" button of a payslip (`fix` PAY_RECORD): the record of that place and month when it
 * exists (read from its own year, which may not be the dialog's), else a new form preset to them.
 */
async function openPayRecordFor(month, placeId) {
    const year = Number(String(month).slice(0, 4));
    let records = year === state.year ? state.pay?.records ?? null : null;
    if (!records) {
        try {
            records = (await apiClient.workPayRecords(year))?.records ?? [];
        } catch (error) {
            if (ctx.signedOut(error)) return;
            showSiteNotice(ctx.messageOf(error), "error", "crit");
            return;
        }
    }
    const record = records.find((r) => r.workPlaceId === placeId && r.month === month) ?? null;
    els.pay.hidden = false;
    await openPayForm(record, record ? null : { placeId, month });
    els.payForm.scrollIntoView({ block: "start" });
}

async function openPayForm(record, preset = null) {
    state.payEditing = record;
    let places = [];
    try {
        places = (await ctx.ensurePlaces()).places ?? [];
    } catch (error) {
        if (ctx.signedOut(error)) return;
        showSiteNotice(ctx.messageOf(error), "error", "crit");
        return;
    }
    // places in use first; an archived one only when it is the record's
    const placeId = record?.workPlaceId ?? preset?.placeId;
    const shown = places.filter((p) => !p.archived || p.id === placeId);
    els.payPlace.innerHTML = `<option value="">Chọn nơi làm…</option>${shown.map((p) =>
        `<option value="${esc(p.id)}">${esc(p.name)}${p.archived ? " (đã lưu trữ)" : ""}</option>`).join("")}`;
    els.payMonth.innerHTML = P.payRecordMonthChoices(state.year, record?.month ?? preset?.month)
        .map((o) => `<option value="${esc(o.value)}">${esc(o.label)}</option>`).join("");
    const active = shown.filter((p) => !p.archived);
    els.payPlace.value = String(placeId ?? (active.length === 1 ? active[0].id : ""));
    els.payMonth.value = record?.month ?? preset?.month ?? defaultMonth(state.year);
    els.payGross.value = record ? String(record.grossYen ?? "") : "";
    els.payTransport.value = record?.transportYen != null ? String(record.transportYen) : "";
    els.payNet.value = record?.netYen != null ? String(record.netYen) : "";
    els.payNote.value = record?.note ?? "";
    const deductions = P.deductionsFormOf(record?.deductions);
    P.DEDUCTION_FIELDS.forEach(({ key }) => {
        dedInput(key).value = deductions[key];
    });
    els.payDed.open = P.hasDeductions(record?.deductions);
    state.dedTouched = false;
    ctx.clearFieldErrors(els.payForm, els.payError);
    els.payFormTitle.textContent = record ? `Sửa bảng lương ${M.monthLabel(record.month, true)}` : "Thêm bảng lương";
    els.payListView.hidden = true;
    els.payForm.hidden = false;
    (record || (preset && els.payPlace.value) ? els.payGross : els.payPlace).focus();
}

async function submitPay(event) {
    event.preventDefault();
    ctx.clearFieldErrors(els.payForm, els.payError);
    const values = {
        placeId: els.payPlace.value,
        month: els.payMonth.value,
        gross: els.payGross.value,
        transport: els.payTransport.value,
        net: els.payNet.value,
        note: els.payNote.value
    };
    const inputs = PAY_INPUTS();
    const deductions = dedValues();
    const problems = [...M.payRecordProblems(values, { limits: state.pay?.limits }), ...P.deductionsProblems(deductions)];
    if (problems.length) {
        if (problems.some(([field]) => field.startsWith("deductions"))) els.payDed.open = true;
        problems.forEach(([field, message]) => ctx.setFieldError("pay", field, message, inputs[field]));
        inputs[problems[0][0]]?.focus();
        return;
    }
    const recordId = state.payEditing?.id ?? null;
    els.paySubmit.disabled = true;
    try {
        const body = P.withDeductions(M.payRecordBody(values), P.deductionsBody(deductions, state.dedTouched));
        const result = await apiClient.workSavePayRecord(recordId, body);
        showSiteNotice(recordId && result?.changed === false ? "Không có thay đổi nào." : "Đã lưu bảng lương.");
        if (result?.record) state.payEditing = result.record;
        await load();
        showPayList(true);
    } catch (error) {
        if (ctx.signedOut(error)) return;
        const data = error.fields ?? {};
        if (error.status === 400) {
            if (Object.keys(data).some((field) => field.startsWith("deductions"))) els.payDed.open = true;
            ctx.showFieldErrors("pay", els.payError, error, inputs);
        } else if (error.status === 409 && data.code === "WMSG-16") {
            // that month of that place already has a record: offer it
            els.payError.textContent = error.message;
            const existing = (state.pay?.records ?? []).find((r) => r.id === data.recordId);
            if (existing && existing.id !== recordId) {
                const open = document.createElement("button");
                open.type = "button";
                open.className = "btn sm";
                open.dataset.act = "pay-edit";
                open.dataset.id = String(existing.id);
                open.textContent = "Mở bảng lương đã có";
                els.payError.append(" ", open);
            }
            els.payError.hidden = false;
            els.payMonth.focus();
        } else if (error.status === 404) {
            showSiteNotice(ctx.messageOf(error), "error", "crit");
            await load();
            showPayList(true);
        } else {
            els.payError.textContent = ctx.messageOf(error);
            els.payError.hidden = false;
        }
    } finally {
        els.paySubmit.disabled = false;
    }
}

async function deletePay(record) {
    const yes = await ctx.ask("Xóa bảng lương?",
        `Xóa bảng lương ${M.monthLabel(record.month, true)} của “${record.placeName ?? ""}”? Giờ làm và ước tính không thay đổi.`,
        "Xóa bảng lương");
    if (!yes) return;
    try {
        await apiClient.workDeletePayRecord(record.id);
        showSiteNotice("Đã xóa bảng lương.");
        state.payEditing = null;
        await load();
        $("[data-act='pay-new']", els.pay).focus();
    } catch (error) {
        if (ctx.signedOut(error)) return;
        showSiteNotice(ctx.messageOf(error), "error", "crit");
        if (error.status === 404) await load();
    }
}
