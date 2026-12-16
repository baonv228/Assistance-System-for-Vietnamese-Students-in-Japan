// "Ca mẫu" of /work (Phase 1b, contract docs/contribution/so-lam-them-hop-dong-phase-2-3.md §6.4): shift templates by
// weekday (list with an "Đang dùng" switch, form) and "Áp dụng ca mẫu": a date range and the templates to use → the
// server's PREVIEW (each date's shift with its status, warnings) → the member keeps the OK ones → APPLY, with the same
// 409 WMSG-05 question and WMSG-08 refresh as "Chép tuần trước" (the list, the question and the APPLY loop are
// work.js's shared helpers, given in `ctx`). Every API text goes through esc().
import { apiClient } from "../api/client.js";
import "../components/date-field.js";
import "../components/time-field.js";
import { showSiteNotice } from "../components/site-header.js";
import { esc, ic } from "../lib/ui.js";
import * as V from "../lib/work-view.js";
import * as M from "../lib/work-money.js";

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];

const PREVIEW_DELAY_MS = 400;
const ITEM_LABEL = "Ca từ ca mẫu";

let ctx = null;
const els = {};
const state = {
    data: null,            // GET /templates
    editing: null,
    range: null,           // the last range of "Áp dụng ca mẫu" (kept while the page is open)
    preview: null,
    previewFor: null,      // { from, to, templateIds } the preview was made for (APPLY sends exactly these)
    timer: null,
    ticket: 0,
    busy: false
};

/** Called once by work.js with its shared helpers. */
export function initTemplates(context) {
    ctx = context;
    Object.assign(els, {
        dlg: $("#dlg-templates"),
        title: $("#tpl-title"),
        listView: $("#tpl-list-view"),
        summary: $("#tpl-summary"),
        list: $("#tpl-list"),
        form: $("#tpl-form"),
        error: $("#tpl-error"),
        place: $("#tpl-place"),
        name: $("#tpl-name"),
        weekdays: $("#tpl-weekdays"),
        start: $("#tpl-start"),
        end: $("#tpl-end"),
        nextDay: $("#tpl-nextday"),
        brk: $("#tpl-break"),
        nightBox: $("#tpl-nightbreak-box"),
        night: $("#tpl-nightbreak"),
        active: $("#tpl-active"),
        submit: $("#tpl-submit"),
        applyForm: $("#apply-form"),
        applyFrom: $("#apply-from"),
        applyTo: $("#apply-to"),
        applyTemplates: $("#apply-templates"),
        applyError: $("#apply-error"),
        applyBody: $("#apply-body"),
        applySubmit: $("#apply-submit")
    });
    els.weekdays.innerHTML = V.WEEKDAY_OPTIONS.map((d) => `
        <label class="wk-wd-pick" title="${esc(d.long)}">
            <input type="checkbox" name="weekday" value="${esc(d.value)}"><span aria-hidden="true">${esc(d.label)}</span><span class="sr-only">${esc(d.long)}</span>
        </label>`).join("");
    els.dlg.addEventListener("click", onClick);
    els.list.addEventListener("change", (event) => {
        const input = event.target.closest("input[data-act='tpl-active']");
        if (input) toggleActive(input);
    });
    [els.start, els.end, els.brk].forEach((input) => {
        input.addEventListener("input", updateTimes);
        input.addEventListener("change", updateTimes);
    });
    els.form.addEventListener("submit", submitTemplate);
    [els.applyFrom, els.applyTo].forEach((input) => {
        input.addEventListener("input", () => schedulePreview());
        input.addEventListener("change", () => schedulePreview());
    });
    els.applyTemplates.addEventListener("change", () => schedulePreview());
    els.applyBody.addEventListener("change", updateApplyButton);
    els.applyForm.addEventListener("submit", submitApply);
    els.dlg.addEventListener("close", () => {
        clearTimeout(state.timer);
        state.ticket++;
    });
}

/** Opens the dialog on the list of templates. */
export async function openTemplates(opener) {
    if (!ctx) return;
    showList(false);
    els.summary.textContent = "Đang tải…";
    els.list.innerHTML = "";
    ctx.openDialog(els.dlg, opener);
    await loadTemplates();
}

function onClick(event) {
    const button = event.target.closest("[data-act]");
    if (!button || !els.dlg.contains(button)) return;
    event.stopPropagation();                             // not the page's own actions
    const template = templateById(button.dataset.id);
    switch (button.dataset.act) {
        case "tpl-new":
            return openForm(null);
        case "tpl-edit":
            return template ? openForm(template) : undefined;
        case "tpl-delete":
            return template ? deleteTemplate(template) : undefined;
        case "tpl-apply":
            return openApply();
        case "tpl-back":
            return showList(true);
        default:
            return undefined;
    }
}

const templateById = (id) => (state.data?.templates ?? []).find((t) => String(t.id) === String(id)) ?? null;
const limits = () => ({ max: 20, nameMax: 60, applyMaxDays: V.APPLY_MAX_DAYS, ...(state.data?.limits ?? {}) });

// ---------------------------------------------------------------- list

async function loadTemplates(notice = "") {
    try {
        state.data = await apiClient.workTemplates();
        renderList(notice);
    } catch (error) {
        if (ctx.signedOut(error)) return;
        els.summary.textContent = ctx.messageOf(error);
    }
}

function showList(focus) {
    clearTimeout(state.timer);
    state.ticket++;
    els.form.hidden = true;
    els.applyForm.hidden = true;
    els.listView.hidden = false;
    els.title.textContent = "Ca mẫu";
    if (!focus) return;
    const again = state.editing && $(`[data-act='tpl-edit'][data-id='${CSS.escape(String(state.editing.id))}']`, els.list);
    (again || $("[data-act='tpl-new']", els.dlg)).focus();
}

function renderList(notice = "") {
    const templates = state.data?.templates ?? [];
    const { max } = limits();
    const active = templates.filter((t) => t.active !== false);
    els.summary.textContent = (notice ? `${notice} ` : "") + (templates.length
        ? `${templates.length}/${max} ca mẫu · ${active.length} đang dùng.`
        : "Chưa có ca mẫu nào. Thêm ca mẫu cho các ca lặp lại hằng tuần.");
    const add = $("[data-act='tpl-new']", els.dlg);
    add.disabled = templates.length >= max;
    add.title = add.disabled ? `Bạn có tối đa ${max} ca mẫu.` : "";
    const apply = $("[data-act='tpl-apply']", els.dlg);
    apply.disabled = !active.length;
    apply.title = apply.disabled ? "Chưa có ca mẫu đang dùng." : "";
    els.list.innerHTML = templates.map(templateItem).join("");
}

function templateItem(t) {
    const v = V.templateView(t);
    const id = esc(v.id);
    const title = esc(v.title);
    const days = V.normalizeWeekdays(t.weekdays);
    const when = esc(`${v.time}${v.nextDay ? " (+1 ngày)" : ""} · ${v.minutes}${v.breakText ? ` · ${v.breakText}` : ""}`);
    return `
        <li class="wk-item wk-tpl ${esc(v.color)}${v.active ? "" : " archived"}">
            <span class="wk-dot" aria-hidden="true"></span>
            <div class="wk-item-txt">
                <b>${title}</b>
                <span class="wk-wd-chips" aria-hidden="true">${days.map((d) => `<span class="wk-wd">${esc(V.WEEKDAY_OPTIONS[d - 1].label)}</span>`).join("")}</span>
                <span class="sr-only">${esc(v.weekdays)}</span>
                <span>${when}</span>
                ${v.name ? `<span class="note">${esc(v.placeName)}</span>` : ""}
                ${v.placeArchived ? `<span class="wk-badges"><span class="badge">${ic("inventory_2")}Nơi làm đã lưu trữ</span></span>` : ""}
            </div>
            <div class="wk-item-acts">
                <label class="wk-switch sm"><input type="checkbox" role="switch" data-act="tpl-active" data-id="${id}" ${v.active ? "checked" : ""}><span>Đang dùng<span class="sr-only"> ${title}</span></span></label>
                <button class="btn sm" type="button" data-act="tpl-edit" data-id="${id}">${ic("edit")}Sửa<span class="sr-only"> ${title}</span></button>
                <button class="btn sm dan" type="button" data-act="tpl-delete" data-id="${id}">${ic("delete")}Xóa<span class="sr-only"> ${title}</span></button>
            </div>
        </li>`;
}

/** The PUT body of a saved template, as the API gave it. */
function bodyOf(t, changes = {}) {
    return {
        workPlaceId: t.workPlaceId, name: t.name ?? null, weekdays: V.normalizeWeekdays(t.weekdays), start: t.start, end: t.end,
        breakMinutes: t.breakMinutes ?? 0, nightBreakMinutes: t.nightBreakMinutes ?? null, active: t.active !== false, ...changes
    };
}

async function toggleActive(input) {
    const template = templateById(input.dataset.id);
    if (!template) return;
    const active = input.checked;
    input.disabled = true;
    try {
        await apiClient.workSaveTemplate(template.id, bodyOf(template, { active }));
        showSiteNotice(active ? `Đã dùng lại ca mẫu “${V.templateView(template).title}”.` : `Đã tạm ngưng ca mẫu “${V.templateView(template).title}”.`);
        await loadTemplates();
        $(`input[data-act='tpl-active'][data-id='${CSS.escape(String(template.id))}']`, els.list)?.focus();
    } catch (error) {
        if (ctx.signedOut(error)) return;
        input.checked = !active;
        showSiteNotice(ctx.errorText(error), "error", "crit");
        if (error.status === 404) await loadTemplates();
    } finally {
        if (input.isConnected) input.disabled = false;
    }
}

async function deleteTemplate(template) {
    const named = V.templateView(template).title;
    const yes = await ctx.ask("Xóa ca mẫu?", `Xóa ca mẫu “${named}”? Các ca đã tạo từ ca mẫu này vẫn giữ nguyên.`, "Xóa ca mẫu");
    if (!yes) return;
    try {
        await apiClient.workDeleteTemplate(template.id);
        showSiteNotice(`Đã xóa ca mẫu “${named}”.`);
        state.editing = null;
        await loadTemplates();
        $("[data-act='tpl-new']", els.dlg).focus();
    } catch (error) {
        if (ctx.signedOut(error)) return;
        showSiteNotice(ctx.messageOf(error), "error", "crit");
        if (error.status === 404) await loadTemplates();
    }
}

// ---------------------------------------------------------------- form

const INPUTS = () => ({
    workPlaceId: els.place,
    name: els.name,
    weekdays: $("input[name='weekday']", els.weekdays),
    start: els.start,
    end: els.end,
    breakMinutes: els.brk,
    nightBreakMinutes: els.night
});

async function openForm(template) {
    let places = [];
    try {
        places = (await ctx.ensurePlaces()).places ?? [];
    } catch (error) {
        if (ctx.signedOut(error)) return;
        showSiteNotice(ctx.messageOf(error), "error", "crit");
        return;
    }
    const active = places.filter((p) => !p.archived);
    if (!template && !active.length) {
        showSiteNotice("Hãy thêm nơi làm trước khi tạo ca mẫu.", "storefront", "crit");
        return;
    }
    state.editing = template;
    const options = [...active];
    if (template && !options.some((p) => p.id === template.workPlaceId)) {
        options.push(places.find((p) => p.id === template.workPlaceId)
            ?? { id: template.workPlaceId, name: template.placeName, archived: true });
    }
    els.place.innerHTML = options.map((p) => `<option value="${esc(p.id)}">${esc(p.name)}${p.archived ? " (đã lưu trữ)" : ""}</option>`).join("");
    els.place.value = String(template?.workPlaceId ?? options[0]?.id ?? "");
    els.name.value = template?.name ?? "";
    const days = new Set(V.normalizeWeekdays(template?.weekdays));
    $$("input[name='weekday']", els.weekdays).forEach((input) => { input.checked = days.has(Number(input.value)); });
    els.start.value = template?.start ?? "";
    els.end.value = template?.end ?? "";
    els.brk.value = String(template?.breakMinutes ?? 0);
    els.night.value = template?.nightBreakMinutes ?? "";
    els.active.checked = template ? template.active !== false : true;
    ctx.clearFieldErrors(els.form, els.error);
    updateTimes();
    els.title.textContent = template ? "Sửa ca mẫu" : "Thêm ca mẫu";
    els.listView.hidden = true;
    els.applyForm.hidden = true;
    els.form.hidden = false;
    els.place.focus();
}

/** "+1 ngày" and the night-break field follow the times typed (a sample date is enough: the window is daily). */
function updateTimes() {
    const next = V.endsNextDay(els.start.value, els.end.value);
    els.nextDay.hidden = !next;
    const span = V.templateSampleSpan(els.start.value, els.end.value);
    const field = M.nightBreakField(span.start, span.end, V.parseBreak(els.brk.value));
    els.nightBox.hidden = !field.show;
    if (field.show) els.night.max = String(field.max);
    else els.night.removeAttribute("max");
}

function readForm() {
    return {
        placeId: els.place.value,
        name: els.name.value,
        weekdays: $$("input[name='weekday']:checked", els.weekdays).map((input) => Number(input.value)),
        startTime: els.start.value,
        endTime: els.end.value,
        breakMinutes: els.brk.value,
        nightBreakMinutes: els.nightBox.hidden ? "" : els.night.value,
        active: els.active.checked
    };
}

async function submitTemplate(event) {
    event.preventDefault();
    if (state.busy) return;
    ctx.clearFieldErrors(els.form, els.error);
    const values = readForm();
    const inputs = INPUTS();
    const problems = V.templateProblems(values, limits());
    const night = V.parseOptionalMinutes(values.nightBreakMinutes);
    if (Number.isNaN(night)) {
        problems.push(["nightBreakMinutes", "Số phút nghỉ trong khung đêm phải là số nguyên từ 0."]);
    } else if (night != null && night > Number(els.night.max || 0)) {
        problems.push(["nightBreakMinutes", "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút của ca trong khung đêm."]);
    }
    if (problems.length) {
        problems.forEach(([field, message]) => ctx.setFieldError("tpl", field, message, inputs[field]));
        inputs[problems[0][0]]?.focus();
        return;
    }
    const templateId = state.editing?.id ?? null;
    state.busy = true;
    els.submit.disabled = true;
    try {
        const result = await apiClient.workSaveTemplate(templateId, V.templateBody(values));
        showSiteNotice(templateId && result?.changed === false ? "Không có thay đổi nào." : templateId ? "Đã lưu ca mẫu." : "Đã thêm ca mẫu.");
        if (result?.template) state.editing = result.template;
        await loadTemplates();
        showList(true);
    } catch (error) {
        if (ctx.signedOut(error)) return;
        if (error.status === 400) {
            ctx.showFieldErrors("tpl", els.error, error, inputs);
        } else if (error.status === 404) {
            await loadTemplates(error.message);
            showList(true);
        } else {
            els.error.textContent = ctx.messageOf(error);
            els.error.hidden = false;
        }
    } finally {
        state.busy = false;
        els.submit.disabled = false;
    }
}

// ---------------------------------------------------------------- "Áp dụng ca mẫu"

function openApply() {
    const active = (state.data?.templates ?? []).filter((t) => t.active !== false);
    if (!active.length) return;
    state.range ??= V.applyDefaultRange(ctx.today());
    els.applyFrom.value = state.range.from;
    els.applyTo.value = state.range.to;
    els.applyTemplates.innerHTML = active.map((t) => {
        const v = V.templateView(t);
        return `
            <li class="${esc(v.color)}">
                <label class="wk-copy-item">
                    <input type="checkbox" value="${esc(v.id)}" checked>
                    <span class="wk-dot" aria-hidden="true"></span>
                    <span class="wk-copy-txt"><b>${esc(v.title)}</b>
                        <span>${esc(`${v.weekdays} · ${v.time}${v.nextDay ? " (+1 ngày)" : ""}`)}${v.name ? `<span class="note"> · ${esc(v.placeName)}</span>` : ""}</span></span>
                </label>
            </li>`;
    }).join("");
    ctx.clearFieldErrors(els.applyForm, els.applyError);
    state.preview = null;
    state.previewFor = null;
    els.applyBody.innerHTML = "";
    els.applySubmit.hidden = true;
    els.title.textContent = "Áp dụng ca mẫu";
    els.listView.hidden = true;
    els.form.hidden = true;
    els.applyForm.hidden = false;
    els.applyFrom.focus();
    schedulePreview(0);
}

function chosenTemplateIds() {
    return $$("input[type=checkbox]:checked", els.applyTemplates).map((input) => Number(input.value));
}

function schedulePreview(delay = PREVIEW_DELAY_MS) {
    clearTimeout(state.timer);
    state.ticket++;                                      // an answer for older choices is dropped
    els.applySubmit.disabled = true;
    if (els.applyBody.firstElementChild) els.applyBody.setAttribute("aria-busy", "true");
    state.timer = setTimeout(() => runPreview(), delay);
}

/** PREVIEW for the range and templates chosen; `notice` (WMSG-08) is shown above the new list. */
async function runPreview(notice = "") {
    if (!els.dlg.open || els.applyForm.hidden) return;
    ctx.clearFieldErrors(els.applyForm, els.applyError);
    const from = els.applyFrom.value;
    const to = els.applyTo.value;
    const templateIds = chosenTemplateIds();
    const problem = V.applyRangeProblem(from, to);
    const stop = (field, message, input) => {
        ctx.setFieldError("apply", field, message, input);
        state.preview = null;
        state.previewFor = null;
        els.applyBody.innerHTML = "";
        els.applyBody.removeAttribute("aria-busy");
        els.applySubmit.hidden = true;
    };
    if (problem) return stop(V.parseIsoDate(from) ? "to" : "from", problem, V.parseIsoDate(from) ? els.applyTo : els.applyFrom);
    if (!templateIds.length) return stop("selected", "Hãy chọn ít nhất một ca mẫu.", null);
    state.range = { from, to };
    const mine = ++state.ticket;
    els.applyBody.setAttribute("aria-busy", "true");
    if (!els.applyBody.firstElementChild) els.applyBody.innerHTML = `<p class="note">Đang xem trước…</p>`;
    try {
        const preview = await apiClient.workApplyTemplates({ from, to, templateIds, mode: "PREVIEW" });
        if (mine !== state.ticket) return;
        state.preview = preview;
        state.previewFor = { from, to, templateIds };
        renderPreview(preview, notice);
    } catch (error) {
        if (mine !== state.ticket || ctx.signedOut(error)) return;
        state.preview = null;
        els.applyBody.innerHTML = "";
        els.applySubmit.hidden = true;
        if (error.status === 400) {
            ctx.showFieldErrors("apply", els.applyError, error, { from: els.applyFrom, to: els.applyTo });
        } else {
            els.applyError.textContent = ctx.messageOf(error);
            els.applyError.hidden = false;
        }
    } finally {
        if (mine === state.ticket) els.applyBody.removeAttribute("aria-busy");
    }
}

function renderPreview(preview, notice) {
    if (notice) {
        els.applyError.textContent = notice;
        els.applyError.hidden = false;
    }
    const items = V.templateItems(preview);
    if (!items.length) {
        els.applyBody.innerHTML = `<p class="wk-none">${ic("event_note")}Không có ngày nào trong khoảng này khớp với các ca mẫu đã chọn.</p>`;
        els.applySubmit.hidden = true;
        return;
    }
    els.applyBody.innerHTML = ctx.previewListHtml(preview, items, {
        legend: "Chọn ca để tạo",
        after: "Sau khi tạo các ca được chọn sẵn",
        confirm: "Tạo các ca này sẽ vượt giới hạn: Senpai ơi sẽ hỏi lại bạn trước khi lưu.",
        itemLabel: ITEM_LABEL
    });
    els.applySubmit.hidden = false;
    updateApplyButton();
}

function updateApplyButton() {
    const count = ctx.selectedValues(els.applyBody).length;
    els.applySubmit.textContent = count ? `Tạo ${count} ca` : "Chưa chọn ca nào";
    els.applySubmit.disabled = !count || !state.preview;
}

async function submitApply(event) {
    event.preventDefault();
    const selected = ctx.selectedValues(els.applyBody);
    const preview = state.preview;
    const target = state.previewFor;
    if (!selected.length || !preview || !target || state.busy) return;
    state.busy = true;
    els.applySubmit.disabled = true;
    try {
        // a warning's shiftId −k is the k-th item of the preview (contract), never a saved shift
        const result = await ctx.applyPreview((confirmToken) => apiClient.workApplyTemplates({
            ...target, mode: "APPLY", previewToken: preview.previewToken, confirmToken, selected
        }), { items: preview.items ?? [], itemLabel: ITEM_LABEL, reload: (message) => runPreview(message) });
        if (result === null) return;                     // a new preview is shown
        if (result === ctx.CANCELLED) return;
        els.dlg.close();
        const created = Number(result?.created ?? result?.shifts?.length) || selected.length;
        showSiteNotice(`Đã tạo ${created} ca từ ca mẫu.`);
        await ctx.changed({ places: true });
    } catch (error) {
        if (ctx.signedOut(error)) return;
        if (error.status === 400) {
            ctx.showFieldErrors("apply", els.applyError, error, { from: els.applyFrom, to: els.applyTo });
        } else {
            els.applyError.textContent = ctx.errorText(error);
            els.applyError.hidden = false;
        }
    } finally {
        state.busy = false;
        if (els.applyForm.isConnected && !els.applyForm.hidden) updateApplyButton();
    }
}
