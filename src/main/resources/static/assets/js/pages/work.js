// "Sổ làm thêm" (/work, Members): the status of today's 7 dates (or today's long-vacation date), quick actions, shifts
// waiting for confirmation, the week Monday–Sunday, warnings with their official source, hours by workplace and the
// rules used. Dialogs: shift form (add, edit, confirm with other times, "Kiểm tra nhận thêm ca" with the live result of
// POST /shifts/check), the 409 WMSG-05 confirmation, "Chép tuần trước", workplaces (with their wage versions), long
// vacations, statistics, CSV. Phase 2/3 dialogs in their own modules, given the shared helpers below (`ctx`):
// "Thu nhập" (work-income.js), "Cài đặt" (work-settings.js). "Ca mẫu" was removed from the page (user decision
// 22/12/2026).
// Pure parts (wording of minutes and dates, models of each block, request bodies): lib/work-view.js; money and the
// night window: lib/work-money.js (the browser never computes money, it only words the server's amounts).
// Nothing of the sheet goes into the page address (only the export link carries its date range and options).
import { ApiError, apiClient } from "../api/client.js";
import "../components/date-field.js";
import "../components/time-field.js";
import { mountSiteHeader, showSiteNotice } from "../components/site-header.js";
import { esc, ic, loginUrl, showPressed } from "../lib/ui.js";
import * as V from "../lib/work-view.js";
import * as M from "../lib/work-money.js";
import { initIncome, openIncome } from "./work-income.js";
import { initPayroll, openPlaceTax } from "./work-payroll.js";
import { initSettings, openSettings } from "./work-settings.js";

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];

const els = {
    main: $("#work"),
    loading: $("#wk-loading"),
    failure: $("#wk-failure"),
    empty: $("#wk-empty"),
    body: $("#wk-main"),
    status: $("#wk-status"),
    pendingBtn: $("#wk-pending-btn"),
    pending: $("#wk-pending"),
    week: $("#wk-week"),
    warnings: $("#wk-warnings"),
    byPlace: $("#wk-byplace"),
    rules: $("#wk-rules"),
    // shift dialog
    shiftDlg: $("#dlg-shift"),
    shiftForm: $("#shift-form"),
    shiftTitle: $("#shift-title"),
    shiftIntro: $("#shift-intro"),
    shiftError: $("#shift-error"),
    shiftPlace: $("#shift-place"),
    shiftDate: $("#shift-date"),
    shiftStart: $("#shift-start"),
    shiftEnd: $("#shift-end"),
    shiftBreak: $("#shift-break"),
    shiftNote: $("#shift-note"),
    shiftNoteBox: $("#shift-note-box"),
    shiftNextDay: $("#shift-nextday"),
    shiftNextDayNote: $("#shift-nextday-note"),
    shiftNightBox: $("#shift-nightbreak-box"),
    shiftNight: $("#shift-nightbreak"),
    shiftDone: $("#shift-done"),
    shiftPreview: $("#shift-preview"),
    shiftSide: $("#shift-side"),
    shiftCheckNow: $("#shift-check-now"),
    shiftSubmit: $("#shift-submit"),
    // questions
    confirmDlg: $("#dlg-confirm"),
    confirmTitle: $("#confirm-title"),
    confirmText: $("#confirm-text"),
    confirmList: $("#confirm-list"),
    confirmNote: $("#confirm-note"),
    confirmNo: $("#confirm-no"),
    confirmYes: $("#confirm-yes"),
    askDlg: $("#dlg-ask"),
    askTitle: $("#ask-title"),
    askText: $("#ask-text"),
    askYes: $("#ask-yes"),
    askNo: $("#ask-no"),
    // copy week
    copyDlg: $("#dlg-copy"),
    copyForm: $("#copy-form"),
    copyIntro: $("#copy-intro"),
    copyError: $("#copy-error"),
    copyBody: $("#copy-body"),
    copySubmit: $("#copy-submit"),
    // workplaces
    placesDlg: $("#dlg-places"),
    placesTitle: $("#places-title"),
    placesListView: $("#places-list-view"),
    placesSummary: $("#places-summary"),
    placesList: $("#places-list"),
    placeForm: $("#place-form"),
    placeError: $("#place-error"),
    placeName: $("#place-name"),
    placeCategory: $("#place-category"),
    placeProhibited: $("#place-prohibited"),
    placePref: $("#place-pref"),
    placeColors: $("#place-colors"),
    placeStarted: $("#place-started"),
    placeEnded: $("#place-ended"),
    placeSubmit: $("#place-submit"),
    placeWage: $("#place-wage"),
    placeWageHourly: $("#place-wage-hourly"),
    placeWageNight: $("#place-wage-night"),
    placeWageTransport: $("#place-wage-transport"),
    placeWageNow: $("#place-wage-now"),
    placeWageNowText: $("#place-wage-now-text"),
    // a place's wage versions
    wagesView: $("#wages-view"),
    wagesSummary: $("#wages-summary"),
    wagesNotices: $("#wages-notices"),
    wagesList: $("#wages-list"),
    wagesMinWage: $("#wages-minwage"),
    wageForm: $("#wage-form"),
    wageError: $("#wage-error"),
    wageFrom: $("#wage-from"),
    wageHourly: $("#wage-hourly"),
    wageNight: $("#wage-night"),
    wageTransport: $("#wage-transport"),
    wageSubmit: $("#wage-submit"),
    // vacations
    vacDlg: $("#dlg-vacations"),
    vacTitle: $("#vac-title"),
    vacListView: $("#vac-list-view"),
    vacSummary: $("#vac-summary"),
    vacList: $("#vac-list"),
    vacForm: $("#vac-form"),
    vacError: $("#vac-error"),
    vacName: $("#vac-name"),
    vacStart: $("#vac-start"),
    vacEnd: $("#vac-end"),
    vacNote: $("#vac-note"),
    vacSubmit: $("#vac-submit"),
    // statistics
    statsDlg: $("#dlg-stats"),
    statsBody: $("#stats-body"),
    // export
    exportDlg: $("#dlg-export"),
    exportForm: $("#export-form"),
    exportFrom: $("#export-from"),
    exportTo: $("#export-to"),
    exportCompleted: $("#export-completed"),
    exportNote: $("#export-note"),
    exportProblem: $("#export-problem"),
    exportLink: $("#export-link")
};

/** "Vẫn lưu" was not chosen in the WMSG-05 dialog: nothing was saved, the form stays as it is. */
const CANCELLED = Symbol("cancelled");
const PREVIEW_DELAY_MS = 400;
const HASH_DIALOGS = {
    "#places": openPlaces, "#vacations": openVacations, "#stats": openStats, "#export": openExport,
    "#income": openIncome, "#settings": openSettings
};

const state = {
    user: null,
    overview: null,
    weekDate: null,          // the date whose week is shown (null = this week)
    ticket: 0,               // the overview request in flight; older answers are dropped
    places: null,            // GET /places?archived=all (kept until a workplace changes)
    prefectures: null,
    shifts: new Map(),       // every shift on the page (week and pending list), by id
    warnOpen: { main: false, info: false },   // "Xem thêm" pressed in a warning group (kept through redraws)
    shift: { mode: "add", id: null, original: null, timer: null, ticket: 0, timesTouched: false, busy: false },
    placeEditing: null,
    wages: null,             // { place, data: GET /places/{id}/wages } of the wage list shown
    wageEditing: null,
    placeFromEmpty: false,
    vacEditing: null,
    vacations: null,
    copy: null,
    statsBy: "WEEK",
    statsTicket: 0
};

// ---------------------------------------------------------------- loading and errors

/** Started at the end of this file, once every module-level constant exists. */
async function start() {
    state.user = await mountSiteHeader("work");
    if (!state.user) {
        location.replace(loginUrl());
        return;
    }
    wireDialogs();
    document.addEventListener("click", onClick);
    await loadOverview();
    const open = HASH_DIALOGS[location.hash];
    if (open && state.overview) {
        history.replaceState(null, "", location.pathname + location.search);
        open(null);
    }
}

/** What the member reads about an error: the server's message, never a script error in English. */
function messageOf(error) {
    if (error instanceof ApiError) return error.message;
    console.error(error);
    return "Chưa hiển thị được phần này. Hãy tải lại trang.";
}

function toLogin() {
    location.assign(loginUrl());
}

/** A 401 sends the member to sign in (and back here); true when it did. */
function signedOut(error) {
    if (error?.status === 401) {
        toLogin();
        return true;
    }
    return false;
}

async function loadOverview() {
    const mine = ++state.ticket;
    els.main.setAttribute("aria-busy", "true");
    try {
        const overview = await apiClient.workOverview(state.weekDate ?? undefined);
        if (mine !== state.ticket) return;
        state.overview = overview;
        els.failure.hidden = true;
        render();
    } catch (error) {
        if (mine !== state.ticket || signedOut(error)) return;
        els.failure.textContent = messageOf(error);
        els.failure.hidden = false;
    } finally {
        if (mine === state.ticket) {
            els.loading.hidden = true;
            els.main.removeAttribute("aria-busy");
        }
    }
}

/** Saved somewhere: the overview and the cached lists are read again. */
function changed({ places = false } = {}) {
    if (places) state.places = null;
    return loadOverview();
}

/** An error of an action on the page (not in a form): a notice; 404 / WMSG-06 also reload what is shown. */
function actionError(error) {
    if (signedOut(error)) return;
    showSiteNotice(messageOf(error), "error", "crit");
    if (error.status === 404 || error.status === 409) changed();
}

// ---------------------------------------------------------------- page

function render() {
    const o = state.overview;
    state.shifts = new Map();
    (o.days ?? []).forEach((day) => (day.shifts ?? []).forEach((s) => state.shifts.set(s.id, s)));
    (o.pending ?? []).forEach((s) => state.shifts.set(s.id, s));
    els.empty.hidden = Boolean(o.hasPlaces);
    els.body.hidden = !o.hasPlaces;
    if (!o.hasPlaces) return;
    // a redraw replaces the buttons: the one that had the focus (or the opener a dialog just gave it back to) keeps it
    const focused = document.activeElement?.closest?.("#wk-main [data-k]")?.dataset.k ?? null;
    renderStatus(o);
    renderPending(o);
    renderWeek(o);
    renderWarnings(o);
    renderByPlace(o);
    renderRules(o);
    if (focused && !document.activeElement?.closest?.("#wk-main [data-k]")) {
        const again = els.body.querySelector(`[data-k="${CSS.escape(focused)}"]`);
        if (again && !again.closest("[hidden]")) again.focus({ preventScroll: true });
        else if (document.activeElement === document.body) els.main.focus({ preventScroll: true });
    }
}

/** The HTML each block was last drawn with. */
const drawn = new WeakMap();

/** Only writes when the text changed: the status card is a live region and reading the same card again is noise. */
function setHtml(element, html) {
    if (drawn.get(element) !== html) {
        element.innerHTML = html;
        drawn.set(element, html);
    }
}

const levelBadge = (level) =>
    `<span class="wk-level tone-${esc(level.tone)}">${ic(level.icon)}<span>${esc(level.label)}</span></span>`;

function renderStatus(o) {
    const m = V.statusModel(o);
    els.status.className = `card wk-status tone-${m.level ? m.level.tone : "none"}`;
    const meter = m.meter
        ? `<div class="wk-meter${m.meter.over ? " over" : ""}" aria-hidden="true"><span style="width:${m.meter.percent}%"></span></div>`
        : "";
    setHtml(els.status, `
        <div class="wk-status-top">
            <div class="wk-status-what">
                <h3 id="wk-status-title">${esc(m.title)}</h3>
                ${m.sub ? `<p class="note">${esc(m.sub)}</p>` : ""}
            </div>
            ${m.level ? levelBadge(m.level) : ""}
        </div>
        ${m.figure ? `<p class="wk-figure"><b>${esc(m.figure)}</b> <span class="note">(${esc(m.basis)})</span></p>` : ""}
        ${meter}
        ${m.lines.map((line) => `<p>${esc(line)}</p>`).join("")}
        ${m.cross ? `<p class="wk-later tone-${esc(m.cross.level.tone)}">${ic(m.cross.level.icon)}<span><b>${esc(m.cross.where)}:</b>
            ${esc(m.cross.sentence)} <a class="link" href="#wk-warnings" data-act="goto-warnings" data-window="cross"
            data-k="goto-warnings-cross">Xem cảnh báo</a></span></p>` : ""}
        ${m.notes.length ? `<ul class="wk-notes">${m.notes.map((n) => `<li>${esc(n)}</li>`).join("")}</ul>` : ""}
        ${m.kind === "NONE" ? `<p class="note">Hôm nay không có giới hạn nào áp dụng.</p>` : ""}
        ${incomeLine(M.incomeStatusLine(o.income))}
        ${m.later ?`<p class="wk-later tone-${esc(m.later.tone)}">${ic(m.later.icon)}<span>Các ngày sắp tới: <b>${esc(m.later.label)}</b>.
            <a class="link" href="#wk-warnings" data-act="goto-warnings" data-k="goto-warnings">Xem cảnh báo</a></span></p>` : ""}
        <p class="note wk-disclaimer">${ic("info")}<span>${esc(o.disclaimer || V.DISCLAIMER)}</span></p>`);
}

/** Today's month in money (overview `income`): the estimate with "Thu nhập", or how to get one; nothing from an old server. */
function incomeLine(income) {
    if (!income) return "";
    if (!income.hasWages) {
        return `<p class="wk-income-line">${ic("payments")}<span><a class="link" href="#places" data-act="places" data-k="status-wage">${esc(income.text)}</a></span></p>`;
    }
    return `<p class="wk-income-line">${ic("payments")}<span>${esc(income.text)} ·
            <a class="link" href="#income" data-act="income" data-k="status-income">Thu nhập</a>${income.missing ? `<span class="note wk-income-note">${esc(income.missing)}</span>` : ""}</span></p>`;
}

function renderPending(o) {
    const list = o.pending ?? [];
    const count = Number(o.pendingCount) || list.length;
    els.pendingBtn.hidden = !count;
    els.pendingBtn.querySelector("span:last-child").textContent = `Xác nhận ca (${count})`;
    els.pending.hidden = !count;
    if (!count) return;
    setHtml(els.pending, `
        <h3 id="wk-pending-title">${ic("pending_actions")}Ca chờ xác nhận <span class="note">(${count})</span></h3>
        <p class="note">Ca đã qua giờ ra nhưng chưa xác nhận. “Đúng như lịch” ghi giờ đã làm bằng giờ đã lên lịch.</p>
        <ul class="wk-pend-list">${list.map(pendingRow).join("")}</ul>
        ${count > list.length ? `<p class="note">Đang hiện ${list.length} ca cũ nhất trong ${count} ca.</p>` : ""}`);
}

function pendingRow(shift) {
    const s = V.shiftView(shift);
    const id = esc(s.id);
    return `
        <li class="wk-pend ${esc(s.color)}">
            <div class="wk-pend-what" id="pend-${id}">
                <b>${s.prohibited ? ic("block", "wk-flag") : ""}${esc(s.placeName)}</b>
                <span>${esc(V.weekdayShort(s.date))} ${esc(V.formatDate(s.date))} · ${esc(s.time)}${s.nextDay ? " (+1 ngày)" : ""} · ${esc(s.minutes)}${s.breakText ? ` · ${esc(s.breakText)}` : ""}${s.nightMinutes ? ` · ${esc(M.nightText(s.nightMinutes))}` : ""}</span>
            </div>
            <div class="wk-pend-acts">
                <button class="btn sm pri" type="button" data-act="confirm-planned" data-id="${id}" data-k="pend-ok-${id}" aria-describedby="pend-${id}">${ic("check")}Đúng như lịch</button>
                <button class="btn sm" type="button" data-act="confirm-edit" data-id="${id}" data-k="pend-edit-${id}" aria-describedby="pend-${id}">Sửa giờ</button>
                <button class="btn sm" type="button" data-act="cancel-shift" data-id="${id}" data-k="pend-cancel-${id}" aria-describedby="pend-${id}">Không làm</button>
            </div>
        </li>`;
}

function renderWeek(o) {
    const w = V.weekModel(o);
    setHtml(els.week, `
        <div class="wk-week-head">
            <h3 id="wk-week-title">Tuần ${esc(w.title)}${w.isCurrent ? ` <span class="badge br">Tuần này</span>` : ""}</h3>
            <div class="wk-week-nav">
                <button class="btn sm" type="button" data-act="week-prev" data-k="week-prev" aria-label="Tuần trước">${ic("chevron_left")}</button>
                ${w.isCurrent ? "" : `<button class="btn sm" type="button" data-act="week-today" data-k="week-today">Tuần này</button>`}
                <button class="btn sm" type="button" data-act="week-next" data-k="week-next" aria-label="Tuần sau">${ic("chevron_right")}</button>
            </div>
        </div>
        <p class="note">${esc(w.totals)}. Tuần lịch T2–CN; giới hạn 28 giờ được xét trên mọi 7 ngày liên tiếp. Giờ của ca qua nửa đêm được chia vào từng ngày.</p>
        <ol class="wk-days">${w.days.map(dayHtml).join("")}</ol>`);
}

function dayHtml(d) {
    const classes = ["wk-day", d.isToday ? "today" : "", d.vacation ? "vac" : "", d.isPast ? "past" : ""].join(" ");
    return `
        <li class="${classes}">
            <div class="wk-day-head">
                <span class="wk-day-name"><b>${esc(d.weekday)}</b> <span>${esc(d.label)}</span></span>
                ${d.isToday ? `<span class="badge br">Hôm nay</span>` : ""}
                <button class="wk-add" type="button" data-act="add-day" data-date="${esc(d.date)}" data-k="add-${esc(d.date)}"
                        title="Thêm ca ${esc(d.weekdayLong)} ${esc(d.label)}">${ic("add")}<span class="sr-only">Thêm ca ${esc(d.weekdayLong)} ${esc(d.label)}</span></button>
            </div>
            <div class="wk-day-body">
                ${d.vacation ? `<p class="wk-vac">${ic("beach_access")}<span>${esc(d.vacationText)}${d.vacationName ? `<span class="wk-vac-name"> · ${esc(d.vacationName)}</span>` : ""}</span></p>` : ""}
                ${d.shifts.length ? `<ul class="wk-shifts">${d.shifts.map(shiftButton).join("")}</ul>` : ""}
                <div class="wk-day-foot">
                    ${d.hasMinutes ? `<span class="wk-day-total">Tổng ${esc(d.total)}</span>` : `<span class="note">Chưa có ca</span>`}
                    ${d.hasMinutes && d.carried ? `<span class="wk-carried">${ic("bedtime")}<span>${esc(d.carried.text)}</span></span>` : ""}
                    ${d.capacity ? `<span class="wk-cap${d.capacityZero ? " zero" : ""}">${d.capacityZero ? ic("block") : ""}<span>${esc(d.capacity)}</span></span>` : ""}
                </div>
            </div>
        </li>`;
}

function shiftButton(s) {
    const classes = ["wk-shift", s.color, `st-${s.state}`, s.prohibited ? "prohibited" : ""].join(" ");
    return `
        <li><button type="button" class="${esc(classes)}" data-act="open-shift" data-id="${esc(s.id)}" data-k="shift-${esc(s.id)}">
            <span class="wk-shift-place">${s.prohibited ? ic("block", "wk-flag") : ""}<span>${esc(s.placeName)}</span></span>
            <span class="wk-shift-time">${esc(s.time)}${s.nextDay ? ` <span class="wk-plus">+1 ngày</span>` : ""}</span>
            <span class="wk-shift-meta">${esc(s.minutes)} · <span class="wk-state">${esc(s.stateLabel)}</span></span>
            ${s.nightMinutes ? `<span class="wk-night">${ic("dark_mode")}<span>${esc(M.nightText(s.nightMinutes))}${s.nightEstimated ? " (ước tính)" : ""}</span></span>` : ""}
            ${s.prohibited ? `<span class="sr-only">, ${esc(V.PROHIBITED_GROUP)}</span>` : ""}
        </button></li>`;
}

/**
 * A warning as a card; `compact` = inside a dialog (no numbers line when it repeats the message). `items` = the preview
 * items a warning may name (shiftId −k), `itemLabel` how such an item is called (default "Ca chép sang").
 */
function warningCard(w, compact = false, { items = null, itemLabel = undefined, id = "", hidden = false } = {}) {
    const m = V.warningModel(w, { items, itemLabel });
    const source = m.source
        ? `<a class="link wk-src" href="${esc(m.source.url)}" target="_blank" rel="noopener noreferrer">${ic("open_in_new")}Nguồn${m.source.host ? ` (${esc(m.source.host)})` : ""}<span class="sr-only">, mở trang chính thức trong thẻ mới</span></a>`
        : "";
    return `
        <article class="wk-warn tone-${esc(m.level.tone)}${compact ? " compact" : ""}"${id ? ` id="${esc(id)}" tabindex="-1"` : ""}${hidden ? " hidden" : ""}>
            <p class="wk-warn-head">${levelBadge(m.level)}${m.where ? `<span class="wk-where">${esc(m.where)}</span>` : ""}
                ${m.unverified ? `<span class="badge warn">${ic("help")}${esc(V.UNVERIFIED_LABEL)}</span>` : ""}</p>
            ${m.shiftRef ? `<p class="wk-warn-ref">${ic("content_copy")}<span>${esc(m.shiftRef)}</span></p>` : ""}
            <p class="wk-warn-msg">${esc(m.message)}</p>
            ${m.numbers ? `<p class="wk-nums">${esc(m.numbers)}</p>` : ""}
            ${m.notes.length ? `<p class="note">${m.notes.map(esc).join(" ")}</p>` : ""}
            ${source}
        </article>`;
}

/** A link to an official source, in a new tab: "Nguồn (www.mhlw.go.jp)"; "" without one. */
function sourceLink(source, label = "Nguồn") {
    if (!source) return "";
    return `<a class="link wk-src" href="${esc(source.url)}" target="_blank" rel="noopener noreferrer">${ic("open_in_new")}${esc(label)}${source.host ? ` (${esc(source.host)})` : ""}<span class="sr-only">, mở trang chính thức trong thẻ mới</span></a>`;
}

/** An income notice (minimum wage, night premium, hours without a wage…) as a card: level, message, check date, source. */
function noticeCard(notice) {
    const level = M.noticeLevel(notice);
    const s = M.sourceModel(notice);
    return `
        <article class="wk-warn compact tone-${esc(level.tone)}">
            <p class="wk-warn-head">${levelBadge(level)}${s.unverified ? `<span class="badge warn">${ic("help")}${esc(M.SOURCE_UNVERIFIED)}</span>` : ""}</p>
            <p class="wk-warn-msg">${esc(notice?.message ?? "")}</p>
            ${s.checked || s.source ? `<p class="note wk-src-line">${esc(s.checked)}${s.checked && s.source ? " · " : ""}${sourceLink(s.source)}</p>` : ""}
        </article>`;
}

function renderWarnings(o) {
    const list = o.warnings ?? [];
    const from = [o.weekStart, o.today].filter(Boolean).sort()[0];
    const to = [V.addDays(o.weekStart, 12), V.addDays(o.today, 41)].filter(Boolean).sort().pop();
    const range = from && to ? V.formatRange(from, to) : "";
    const main = list.filter((w) => w.severity !== "INFO");
    const info = list.filter((w) => w.severity === "INFO");
    setHtml(els.warnings, `
        <h3 id="wk-warn-title">${ic("notifications_active")}Cảnh báo${list.length ? ` <span class="note">(${list.length})</span>` : ""}</h3>
        <p class="note">Xét các ngày ${esc(range)}, gồm cả ca đã lên lịch.</p>
        ${list.length ? "" : `<p class="wk-none">${ic("check_circle")}Không có cảnh báo nào cho các ngày này.</p>`}
        ${warningGroup("main", main, "cảnh báo")}
        ${info.length ? `<h4 class="wk-subhead">Lời nhắc</h4>${warningGroup("info", info, "lời nhắc")}` : ""}`);
}

/**
 * One group of warning cards, in the server's order: the first WARN_FOLD[group] shown, the rest behind "Xem thêm N …"
 * (cards stay in the page, hidden, so the button only has to show them).
 */
function warningGroup(group, list, noun) {
    if (!list.length) return "";
    const open = state.warnOpen[group];
    const fold = V.foldList(list, V.WARN_FOLD[group], open);
    const cards = list.map((w, i) => warningCard(w, false, { id: `wk-warn-${group}-${i}`, hidden: i >= fold.shown.length }));
    const label = open ? "Thu gọn" : `Xem thêm ${fold.hidden} ${noun}`;
    const button = fold.foldable
        ? `<p class="wk-fold"><button class="btn sm" type="button" data-act="warn-fold" data-group="${esc(group)}" data-k="warn-fold-${esc(group)}"
                aria-expanded="${open ? "true" : "false"}" aria-controls="wk-warn-list-${esc(group)}">${ic(open ? "expand_less" : "expand_more")}${esc(label)}</button></p>`
        : "";
    return `<div class="wk-warn-list" id="wk-warn-list-${esc(group)}">${cards.join("")}</div>` + button;
}

/** "Xem thêm" / "Thu gọn": opening moves the focus to the first card it showed. */
function toggleWarnings(group) {
    const opening = !state.warnOpen[group];
    state.warnOpen[group] = opening;
    renderWarnings(state.overview);
    const target = opening ? $(`#wk-warn-${group}-${V.WARN_FOLD[group]}`) : $(`[data-k="warn-fold-${group}"]`);
    target?.focus({ preventScroll: !opening });
    if (!opening) target?.scrollIntoView({ block: "nearest" });
}

/**
 * "Xem cảnh báo" of the status card: the card of the window it names (`window`, a window across two weeks), else the
 * first card of the level it names; opened first if it was folded away.
 */
function gotoWarnings(window = null) {
    const o = state.overview;
    const main = (o?.warnings ?? []).filter((w) => w.severity !== "INFO");
    const own = window ? V.windowWarningIndex(main, window) : -1;
    const index = own >= 0 ? own : V.warningTargetIndex(main, window?.severity ?? o?.status, o?.today ?? "");
    if (index < 0) return focusSection(els.warnings);
    if (index >= V.WARN_FOLD.main && !state.warnOpen.main) {
        state.warnOpen.main = true;
        renderWarnings(o);
    }
    const card = $(`#wk-warn-main-${index}`);
    if (!card || card.hidden) return focusSection(els.warnings);
    card.scrollIntoView({ block: "start", behavior: "smooth" });
    card.focus({ preventScroll: true });
}

function renderByPlace(o) {
    const list = o.byPlace ?? [];
    const month = o.monthTotals;
    const monthLabel = month?.month ? month.month.split("-").reverse().join("/") : "";
    setHtml(els.byPlace, `
        <h3 id="wk-byplace-title">${ic("storefront")}Theo nơi làm <span class="note">· tuần ${esc(V.formatRange(o.weekStart, o.weekEnd))}</span></h3>
        ${list.length ? `<ul class="wk-byplace-list">${list.map((p) => `
            <li class="${esc(V.placeColor(p.colorIndex))}"><span class="wk-dot" aria-hidden="true"></span>
                <b>${esc(p.name)}</b>
                <span class="note">Đã làm ${esc(V.formatMinutes(p.actualMinutes))} · Đã lên lịch ${esc(V.formatMinutes(p.plannedMinutes))}</span></li>`).join("")}</ul>`
            : `<p class="note">Tuần này chưa có ca nào.</p>`}
        ${month ? `<p class="note">Tháng ${esc(monthLabel)}: đã làm ${esc(V.formatMinutes(month.actualMinutes))} · đã lên lịch ${esc(V.formatMinutes(month.plannedMinutes))}.</p>` : ""}`);
}

function renderRules(o) {
    const rules = o.rules ?? [];
    setHtml(els.rules, `
        <summary>${ic("gavel")}<span>Cách Senpai ơi tính và nguồn chính thức</span></summary>
        <ul class="wk-rule-list">${rules.map((r) => {
            const url = V.safeUrl(r.sourceUrl);
            const verified = r.verification === "VERIFIED";
            return `<li>
                <p><b>${esc(V.ruleTitle(r.code))}</b>
                    ${verified ? `<span class="badge ok">${ic("verified")}Đã đối chiếu văn bản</span>` : `<span class="badge warn">${ic("help")}${esc(V.UNVERIFIED_LABEL)}</span>`}</p>
                ${r.note ? `<p class="note">${esc(r.note)}</p>` : ""}
                <p class="note">${r.verifiedOn ? `Kiểm tra ngày ${esc(V.formatFullDate(r.verifiedOn))}` : ""}${url ? `${r.verifiedOn ? " · " : ""}<a class="link" href="${esc(url)}" target="_blank" rel="noopener noreferrer">Nguồn (${esc(V.sourceHost(url))})<span class="sr-only">, mở trong thẻ mới</span></a>` : ""}</p>
            </li>`;
        }).join("")}</ul>
        <p class="note">Mức nhắc “Sắp đạt giới hạn” bắt đầu từ ${esc(V.formatMinutes(o.warnMinutes ?? 1440))} trong 7 ngày.
            Ca qua nửa đêm được tính theo cả hai cách (chia theo từng ngày và tính hết vào ngày bắt đầu), lấy kết quả nặng hơn.</p>`);
}

// ---------------------------------------------------------------- clicks

function onClick(event) {
    const target = event.target.closest("[data-act]");
    if (!target || target.closest("[aria-disabled='true']")) return;
    const act = target.dataset.act;
    const shiftId = V.realShiftId(target.dataset.id);   // 0 / −k (proposed or preview shifts) never open a shift
    switch (act) {
        case "add":
            return openShift({ mode: "add" }, target);
        case "add-day":
            return openShift({ mode: "add", date: target.dataset.date }, target);
        case "check":
            return openShift({ mode: "check" }, target);
        case "open-shift": {
            const shift = shiftId && state.shifts.get(shiftId);
            if (!shift) return;
            const mode = shift.state === "CANCELLED" ? "view"
                : shift.state === "PENDING_CONFIRMATION" ? "confirm" : "edit";
            return openShift({ mode, shift }, target);
        }
        case "confirm-planned":
            return shiftId && confirmAsPlanned(shiftId, target);
        case "confirm-edit": {
            const shift = shiftId && state.shifts.get(shiftId);
            return shift && openShift({ mode: "confirm", shift }, target);
        }
        case "cancel-shift":
            return shiftId && cancelShift(shiftId, target);
        case "goto-pending":
            return focusSection(els.pending);
        case "goto-warnings":
            event.preventDefault();
            return gotoWarnings(target.dataset.window === "cross" ? state.overview?.thisWeekWorst : null);
        case "warn-fold":
            return toggleWarnings(target.dataset.group === "info" ? "info" : "main");
        case "week-prev":
        case "week-next":
            state.weekDate = V.addDays(state.overview.weekStart, act === "week-prev" ? -7 : 7);
            return loadOverview();
        case "week-today":
            state.weekDate = null;
            return loadOverview();
        case "copy":
            return openCopy(target);
        case "export":
            event.preventDefault();
            return openExport(target);
        case "places":
            event.preventDefault();
            return openPlaces(target);
        case "first-place":
            return openPlaces(target, { form: true });
        case "vacations":
            event.preventDefault();
            return openVacations(target);
        case "stats":
            event.preventDefault();
            return openStats(target);
        case "income":
            event.preventDefault();
            return openIncome(target);
        case "settings":
            event.preventDefault();
            return openSettings(target);
        default:
            return undefined;
    }
}

function focusSection(section) {
    section.scrollIntoView({ block: "start", behavior: "smooth" });
    section.focus({ preventScroll: true });
}

// ---------------------------------------------------------------- dialogs (focus back to the opener, stacked questions)

function wireDialogs() {
    $$("dialog.wk-dlg").forEach((dialog) => {
        dialog.addEventListener("close", () => restoreFocus(dialog));
        dialog.addEventListener("click", (event) => {
            if (event.target.closest("[data-close]")) dialog.close();
        });
    });
    wireShiftForm();
    wireCopy();
    wirePlaces();
    wireVacations();
    wireStats();
    wireExport();
    initPayroll(ctx);
    initIncome(ctx);
    initSettings(ctx);
}

/** Opens the dialog; on close the focus goes back to `opener`, or to what replaced it after a redraw (same data-k). */
function openDialog(dialog, opener) {
    const el = opener instanceof Element ? opener : document.activeElement;
    dialog.opener = { el, key: el?.dataset?.k ?? null };
    if (!dialog.open) dialog.showModal();
}

function restoreFocus(dialog) {
    const from = dialog.opener;
    dialog.opener = null;
    if (!from) return;
    requestAnimationFrame(() => {
        let target = from.el?.isConnected && !from.el.closest("[hidden]") ? from.el : null;
        if (!target && from.key) target = document.querySelector(`[data-k="${CSS.escape(from.key)}"]`);
        target ??= els.main;
        const open = [...document.querySelectorAll("dialog[open]")].pop();
        if (open && !open.contains(target)) return;            // another dialog took over; it gives the focus back itself
        target.focus({ preventScroll: false });
    });
}

/** The 409 WMSG-05 question: the warnings the change would cause. True = "Vẫn lưu" ("Vẫn xóa" with the words of a delete). */
function askWarnings(message, warnings = [], { items = null, itemLabel = undefined, words = V.CONFIRM_SAVE } = {}) {
    const prohibited = warnings.some((w) => w.code === "PROHIBITED_WORKPLACE");
    els.confirmTitle.innerHTML = `${ic(prohibited ? "block" : "report")}${prohibited ? "Loại hình có thể bị cấm" : "Vượt giới hạn"}`;
    els.confirmText.textContent = message;
    els.confirmList.innerHTML = warnings.map((w) => warningCard(w, true, { items, itemLabel })).join("");
    els.confirmNote.textContent = words.note;
    els.confirmNo.textContent = words.no;
    els.confirmYes.textContent = words.yes;
    return askWith(els.confirmDlg, "save", els.confirmNo);
}

/** A yes / no question; "Giữ lại" (no) has the focus first. True = yes. */
function ask(title, text, yesLabel, { danger = true, noLabel = "Giữ lại" } = {}) {
    els.askTitle.textContent = title;
    els.askText.textContent = text;
    els.askYes.textContent = yesLabel;
    els.askNo.textContent = noLabel;
    els.askYes.className = danger ? "btn dan solid" : "btn pri";
    return askWith(els.askDlg, "yes", els.askNo);
}

function askWith(dialog, yesValue, firstFocus) {
    dialog.returnValue = "";
    openDialog(dialog, document.activeElement);
    firstFocus.focus();
    return new Promise((resolve) => {
        dialog.addEventListener("close", () => resolve(dialog.returnValue === yesValue), { once: true });
    });
}

/**
 * Sends a write; while the server answers 409 WMSG-05 (a limit would go over), asks and sends it again with the
 * confirmToken it gave. CANCELLED when the member chose "Sửa lại" (`options`: see askWarnings).
 */
async function withConfirm(send, options = {}) {
    let token = null;
    for (;;) {
        try {
            return await send(token);
        } catch (error) {
            const data = error.fields ?? {};
            if (error.status !== 409 || data.code !== "WMSG-05" || !data.confirmToken || data.confirmToken === token) {
                throw error;
            }
            if (!(await askWarnings(error.message, data.warnings, options))) return CANCELLED;
            token = data.confirmToken;
        }
    }
}

/** Field messages of a 400 under their fields (ids err-<prefix>-<field>); the rest in the form's alert. */
function showFieldErrors(prefix, alertEl, error, inputs = {}) {
    const fields = error.fields && typeof error.fields === "object" ? error.fields : {};
    const loose = [];
    Object.entries(fields).forEach(([field, message]) => {
        if (field === "code" || typeof message !== "string") return;
        const slot = document.getElementById(`err-${prefix}-${field}`);
        if (slot) {
            slot.textContent = message;
            slot.hidden = false;
            inputs[field]?.setAttribute("aria-invalid", "true");
        } else {
            loose.push(message);
        }
    });
    alertEl.textContent = [error.message, ...loose].filter(Boolean).join(" ");
    alertEl.hidden = false;
    const first = Object.keys(fields).map((f) => inputs[f]).find(Boolean);
    first?.focus();
}

function clearFieldErrors(root, alertEl) {
    $$(".wk-ferr", root).forEach((slot) => {
        slot.hidden = true;
        slot.textContent = "";
    });
    $$("[aria-invalid]", root).forEach((input) => input.removeAttribute("aria-invalid"));
    if (alertEl) alertEl.hidden = true;
}

function setFieldError(prefix, field, message, input) {
    const slot = document.getElementById(`err-${prefix}-${field}`);
    if (slot) {
        slot.textContent = message;
        slot.hidden = false;
    }
    input?.setAttribute("aria-invalid", "true");
}

// ---------------------------------------------------------------- workplaces cache

async function ensurePlaces(force = false) {
    if (!state.places || force) state.places = await apiClient.workPlaces("all");
    return state.places;
}

async function ensurePrefectures() {
    if (!state.prefectures) {
        try {
            state.prefectures = (await apiClient.areaPicker()).prefectures ?? [];
        } catch {
            state.prefectures = [];        // the list is optional: the select keeps "Không chọn"
        }
    }
    return state.prefectures;
}

const lastPlaceKey = () => `asvsj.work.lastPlace.${state.user.id}`;

function readLastPlace() {
    try {
        return Number(localStorage.getItem(lastPlaceKey())) || null;
    } catch {
        return null;
    }
}

function writeLastPlace(id) {
    try {
        localStorage.setItem(lastPlaceKey(), String(id));
    } catch {
        // storage blocked: the latest shift's place is the default then
    }
}

// ---------------------------------------------------------------- shift form

const SHIFT_INPUTS = () => ({
    workPlaceId: els.shiftPlace,
    date: els.shiftDate,
    start: els.shiftStart,
    end: els.shiftEnd,
    breakMinutes: els.shiftBreak,
    nightBreakMinutes: els.shiftNight,
    note: els.shiftNote
});

const MODES = {
    add: { title: "Thêm ca", submit: "Lưu ca", intro: "" },
    check: {
        title: "Kiểm tra nhận thêm ca", submit: "Lưu thành ca",
        intro: "Nhập ca bạn định nhận: Senpai ơi tính tổng giờ sau khi thêm ca, chưa lưu gì cả."
    },
    edit: { title: "Sửa ca", submit: "Lưu thay đổi", intro: "" },
    confirm: { title: "Xác nhận ca", submit: "Xác nhận đã làm", intro: "Nhập giờ bạn đã làm thực tế (giờ vào, giờ ra, giờ nghỉ)." },
    view: { title: "Ca đã hủy", submit: "", intro: "Ca đã hủy không tính vào tổng giờ và không sửa được; bạn có thể xóa hẳn." }
};

function wireShiftForm() {
    const onChange = () => {
        updateNextDay();
        updateNightBreak();
        updateDoneQuestion();
        schedulePreview();
    };
    [els.shiftDate, els.shiftStart, els.shiftEnd, els.shiftBreak].forEach((input) => {
        input.addEventListener("input", onChange);
        input.addEventListener("change", onChange);
    });
    [els.shiftStart, els.shiftEnd].forEach((input) => input.addEventListener("input", () => {
        state.shift.timesTouched = true;
    }));
    els.shiftBreak.addEventListener("input", () => {
        state.shift.timesTouched = true;
        markBreakChip();
    });
    els.shiftPlace.addEventListener("change", () => {
        if (state.shift.mode === "add" || state.shift.mode === "check") fillTimesFromPlace();
        onChange();
    });
    $$("[data-break]", els.shiftForm).forEach((chip) => chip.addEventListener("click", () => {
        els.shiftBreak.value = chip.dataset.break;
        state.shift.timesTouched = true;
        markBreakChip();
        onChange();
    }));
    els.shiftNight.addEventListener("input", () => schedulePreview());
    els.shiftCheckNow.addEventListener("click", () => runPreview());
    els.shiftSide.addEventListener("click", (event) => {
        const button = event.target.closest("[data-side]");
        if (!button) return;
        if (button.dataset.side === "delete") deleteShift(state.shift.id);
        else if (button.dataset.side === "cancel") cancelShift(state.shift.id, button);
    });
    els.shiftForm.addEventListener("submit", submitShift);
    els.shiftDlg.addEventListener("close", () => {
        clearTimeout(state.shift.timer);
        state.shift.ticket++;
    });
}

function markBreakChip() {
    const value = String(V.parseBreak(els.shiftBreak.value));
    $$("[data-break]", els.shiftForm).forEach((chip) => chip.setAttribute("aria-pressed", String(chip.dataset.break === value)));
}

function readShiftForm() {
    return {
        placeId: els.shiftPlace.value,
        date: els.shiftDate.value,
        startTime: els.shiftStart.value,
        endTime: els.shiftEnd.value,
        breakMinutes: els.shiftBreak.value,
        note: els.shiftNote.value
    };
}

function updateNextDay() {
    const next = V.endsNextDay(els.shiftStart.value, els.shiftEnd.value);
    els.shiftNextDay.hidden = !next;
    els.shiftNextDayNote.hidden = !next;
}

/**
 * "Phút nghỉ trong khung 22:00–5:00": shown only when the shift meets the night window and has a break (what is typed
 * stays while it is hidden, but is not sent). The browser only decides whether to ask; the server counts the minutes.
 */
function updateNightBreak() {
    const body = V.shiftPayload(readShiftForm());
    const field = M.nightBreakField(body.start, body.end, body.breakMinutes);
    els.shiftNightBox.hidden = !field.show;
    if (field.show) els.shiftNight.max = String(field.max);
    else els.shiftNight.removeAttribute("max");
}

/** The night break to send: null when not asked or left empty ("chưa rõ"), NaN when not a whole number. */
function readNightBreak() {
    return els.shiftNightBox.hidden ? null : V.parseOptionalMinutes(els.shiftNight.value);
}

/** "Ca này đã làm xong?" for a new shift whose end has passed (Japan time). */
function updateDoneQuestion() {
    const body = V.shiftPayload(readShiftForm());
    const show = state.shift.mode === "add" && V.isPastEnd(body.end, V.japanNow());
    els.shiftDone.hidden = !show;
}

/** New shift, times not typed yet: the times of the latest shift at the chosen place. */
function fillTimesFromPlace() {
    if (state.shift.timesTouched) return;
    const times = V.lastTimesAt(Number(els.shiftPlace.value), [...state.shifts.values()]);
    els.shiftStart.value = times?.startTime ?? "";
    els.shiftEnd.value = times?.endTime ?? "";
    els.shiftBreak.value = String(times?.breakMinutes ?? 0);
    markBreakChip();
}

async function openShift({ mode, shift = null, date = null }, opener) {
    let placesData;
    try {
        placesData = await ensurePlaces();
    } catch (error) {
        return actionError(error);
    }
    const places = placesData.places ?? [];
    const active = places.filter((p) => !p.archived);
    if (!shift && !active.length) {
        showSiteNotice("Hãy thêm nơi làm trước khi ghi ca.", "storefront", "crit");
        return openPlaces(opener, { form: true });
    }
    const s = state.shift;
    s.mode = mode;
    s.id = shift?.id ?? null;
    s.original = shift;
    s.timesTouched = Boolean(shift);
    s.ticket++;
    clearTimeout(s.timer);

    // places: the active ones, plus the shift's own place when it is archived now
    const options = [...active];
    if (shift && !options.some((p) => p.id === shift.workPlaceId)) {
        options.push(places.find((p) => p.id === shift.workPlaceId)
            ?? { id: shift.workPlaceId, name: shift.placeName, archived: true, prohibited: shift.prohibited });
    }
    els.shiftPlace.innerHTML = options.map((p) => `<option value="${esc(p.id)}">${esc(p.name)}${p.archived ? " (đã lưu trữ)" : ""}${p.prohibited ? ` · ${esc(V.PROHIBITED_GROUP)}` : ""}</option>`).join("");

    const o = state.overview;
    const today = o?.today ?? V.japanToday();
    const inWeek = o && o.weekStart <= today && today <= o.weekEnd;
    if (shift) {
        const form = V.formFromShift(shift);
        els.shiftPlace.value = String(form.placeId);
        els.shiftDate.value = form.date;
        els.shiftStart.value = form.startTime;
        els.shiftEnd.value = form.endTime;
        els.shiftBreak.value = String(form.breakMinutes);
        els.shiftNote.value = form.note;
        els.shiftNight.value = V.nightBreakOf(shift) ?? "";
    } else {
        const placeId = V.defaultPlaceId(places, readLastPlace(), [...state.shifts.values()]);
        els.shiftPlace.value = String(placeId);
        els.shiftDate.value = date ?? (inWeek || !o ? today : o.weekStart);
        els.shiftNote.value = "";
        els.shiftNight.value = "";
        fillTimesFromPlace();
    }
    els.shiftNoteBox.open = Boolean(els.shiftNote.value);
    markBreakChip();

    const look = MODES[mode];
    els.shiftTitle.textContent = look.title;
    els.shiftIntro.textContent = look.intro;
    els.shiftIntro.hidden = !look.intro;
    els.shiftSubmit.textContent = look.submit;
    els.shiftSubmit.hidden = !look.submit;
    els.shiftCheckNow.hidden = mode !== "check";
    const locked = mode === "view";
    [els.shiftDate, els.shiftStart, els.shiftEnd, els.shiftBreak, els.shiftNight, els.shiftNote].forEach((input) => { input.disabled = locked; });
    $$("[data-break]", els.shiftForm).forEach((chip) => { chip.disabled = locked; });
    els.shiftPlace.disabled = locked || mode === "confirm";

    const side = [];
    if (shift && (shift.state === "PLANNED" || shift.state === "PENDING_CONFIRMATION")) {
        side.push(`<button class="btn sm" type="button" data-side="cancel">${ic("event_busy")}${shift.state === "PENDING_CONFIRMATION" ? "Không làm ca này" : "Hủy ca"}</button>`);
    }
    if (shift) side.push(`<button class="btn sm dan" type="button" data-side="delete">${ic("delete")}Xóa ca</button>`);
    els.shiftSide.innerHTML = side.join("");
    els.shiftSide.hidden = !side.length;

    clearFieldErrors(els.shiftForm, els.shiftError);
    $("input[name='done'][value='yes']", els.shiftForm).checked = true;
    updateNextDay();
    updateNightBreak();
    updateDoneQuestion();
    els.shiftPreview.innerHTML = previewHint();
    openDialog(els.shiftDlg, opener);
    (shift ? els.shiftStart : date ? els.shiftStart : els.shiftDate).focus();
    if (mode !== "view") schedulePreview(0);
}

function previewHint() {
    return state.shift.mode === "view" ? ""
        : `<p class="note">${ic("calculate")}Nhập giờ vào và giờ ra để xem tổng giờ sau khi ${state.shift.mode === "add" || state.shift.mode === "check" ? "thêm" : "sửa"} ca.</p>`;
}

function schedulePreview(delay = PREVIEW_DELAY_MS) {
    clearTimeout(state.shift.timer);
    if (els.shiftPreview.querySelector(".wk-pv-min")) els.shiftPreview.setAttribute("aria-busy", "true");   // the numbers shown are being redone
    state.shift.timer = setTimeout(runPreview, delay);
}

async function runPreview() {
    const s = state.shift;
    if (s.mode === "view" || !els.shiftDlg.open) return;
    const body = V.shiftPayload(readShiftForm());
    const mine = ++s.ticket;
    if (!body.workPlaceId || !body.start || !body.end || body.breakMinutes == null) {
        els.shiftPreview.innerHTML = previewHint();
        els.shiftPreview.removeAttribute("aria-busy");
        return;
    }
    els.shiftPreview.setAttribute("aria-busy", "true");
    try {
        const night = readNightBreak();
        const result = await apiClient.workCheckShift({
            workPlaceId: body.workPlaceId, start: body.start, end: body.end, breakMinutes: body.breakMinutes,
            nightBreakMinutes: Number.isNaN(night) ? null : night, shiftId: s.id ?? null
        });
        if (mine !== s.ticket) return;
        els.shiftPreview.innerHTML = previewHtml(result);
    } catch (error) {
        if (mine !== s.ticket || signedOut(error)) return;
        const fields = error.status === 400 && error.fields ? Object.values(error.fields).filter((m) => typeof m === "string") : [];
        els.shiftPreview.innerHTML = `<p class="wk-pv-err">${ic("error")}<span>${esc(fields.length ? fields.join(" ") : messageOf(error))}</span></p>`;
    } finally {
        if (mine === s.ticket) els.shiftPreview.removeAttribute("aria-busy");
    }
}

function previewHtml(result) {
    const full = state.shift.mode === "check";
    const m = V.checkModel(result, { editing: Boolean(state.shift.id) });
    const warnings = result.warnings ?? [];
    const shown = full ? warnings : warnings.filter((w) => w.severity !== "INFO").slice(0, 3);
    // warnings of the dates around that this shift does not change: listed apart, never as the shift's result
    const others = (result.otherWarnings ?? []).filter((w) => full || w.severity !== "INFO");
    return `
        <p class="wk-pv-min">${ic("schedule")}<b>${esc(m.minutes)}</b></p>
        ${m.blocking.map((b) => `<p class="wk-pv-block">${ic("block")}<span>${esc(b)}</span></p>`).join("")}
        ${m.after ? `<p class="wk-pv-after tone-${esc(m.level.tone)}">${ic(m.level.icon)}<span>${esc(m.after)} · <b>${esc(m.level.label)}</b></span></p>` : ""}
        ${full && m.before ? `<p class="note">${esc(m.before)}</p>` : ""}
        ${m.startDayNote ? `<p class="note">${ic("bedtime")}${esc(m.startDayNote)}</p>` : ""}
        ${m.capacity ? `<p class="note">${esc(m.capacity)}</p>` : ""}
        ${m.confirm ? `<p class="wk-pv-confirm">${ic("report")}<span>Lưu ca này sẽ vượt giới hạn: Senpai ơi sẽ hỏi lại bạn trước khi lưu.</span></p>` : ""}
        ${shown.length ? `<div class="wk-warn-list">${shown.map((w) => warningCard(w, true)).join("")}</div>` : ""}
        ${!full && warnings.length > shown.length ? `<p class="note">và ${warnings.length - shown.length} cảnh báo hoặc lời nhắc khác.</p>` : ""}
        ${full && others.length ? `<h4 class="wk-subhead">Cảnh báo sẵn có ở các ngày gần đó (ca này không làm thay đổi)</h4>
            <div class="wk-warn-list">${others.map((w) => warningCard(w, true)).join("")}</div>` : ""}
        ${!full && others.length ? `<p class="note">${ic("info")}Các ngày gần đó có ${others.length} cảnh báo sẵn có, không do ca này.</p>` : ""}
        ${full ? `<p class="note wk-disclaimer">${ic("info")}<span>${esc(result.disclaimer || V.DISCLAIMER)}</span></p>` : ""}`;
}

/** Checks in the browser before sending; the server checks everything again. */
function localShiftProblems(body) {
    const problems = [];
    if (!body.workPlaceId) problems.push(["workPlaceId", "Hãy chọn nơi làm.", els.shiftPlace]);
    if (!V.parseIsoDate(els.shiftDate.value)) problems.push(["date", "Hãy chọn ngày.", els.shiftDate]);
    if (!els.shiftStart.value) problems.push(["start", "Hãy nhập giờ vào.", els.shiftStart]);
    if (!els.shiftEnd.value) problems.push(["end", "Hãy nhập giờ ra.", els.shiftEnd]);
    if (body.breakMinutes == null) problems.push(["breakMinutes", "Số phút nghỉ phải là số nguyên từ 0.", els.shiftBreak]);
    const night = readNightBreak();
    if (Number.isNaN(night)) {
        problems.push(["nightBreakMinutes", "Số phút nghỉ trong khung đêm phải là số nguyên từ 0.", els.shiftNight]);
    } else if (night != null && night > M.nightBreakField(body.start, body.end, body.breakMinutes).max) {
        problems.push(["nightBreakMinutes", "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút của ca trong khung đêm.", els.shiftNight]);
    }
    return problems;
}

async function submitShift(event) {
    event.preventDefault();
    const s = state.shift;
    if (s.busy || s.mode === "view") return;
    clearFieldErrors(els.shiftForm, els.shiftError);
    const body = V.shiftPayload(readShiftForm());
    const problems = localShiftProblems(body);
    if (problems.length) {
        problems.forEach(([field, message, input]) => setFieldError("shift", field, message, input));
        problems[0][2].focus();
        return;
    }
    if (s.mode === "check") {
        // "Lưu thành ca": the same values become a new shift
        s.mode = "add";
        els.shiftTitle.textContent = MODES.add.title;
        els.shiftSubmit.textContent = MODES.add.submit;
        els.shiftCheckNow.hidden = true;
        els.shiftIntro.hidden = true;
        updateDoneQuestion();
        if (!els.shiftDone.hidden) {
            $("input[name='done']:checked", els.shiftForm).focus();
            return;                                   // the member answers "Ca này đã làm xong?" first
        }
    }
    const completed = s.mode === "add" && !els.shiftDone.hidden
        && $("input[name='done']:checked", els.shiftForm)?.value === "yes";
    const nightBreakMinutes = readNightBreak();
    const send = (confirmToken) => {
        if (s.mode === "add") return apiClient.workSaveShift(null, { ...body, nightBreakMinutes, completed, confirmToken });
        if (s.mode === "confirm") {
            return apiClient.workConfirmShift(s.id, {
                start: body.start, end: body.end, breakMinutes: body.breakMinutes, nightBreakMinutes, note: body.note, confirmToken
            });
        }
        return apiClient.workSaveShift(s.id, { ...body, nightBreakMinutes, confirmToken });
    };
    s.busy = true;
    els.shiftSubmit.disabled = true;
    try {
        const result = await withConfirm(send);
        if (result === CANCELLED) {
            els.shiftStart.focus();
            return;
        }
        writeLastPlace(body.workPlaceId);
        const mode = s.mode;
        els.shiftDlg.close();
        showSiteNotice(mode === "confirm" ? "Đã xác nhận ca."
            : mode === "edit" ? (result?.changed === false ? "Không có thay đổi nào." : "Đã lưu thay đổi.")
                : completed ? "Đã ghi ca đã làm." : "Đã lưu ca.");
        await changed({ places: true });
    } catch (error) {
        if (signedOut(error)) return;
        const data = error.fields ?? {};
        if (error.status === 400) {
            showFieldErrors("shift", els.shiftError, error, SHIFT_INPUTS());
        } else if (error.status === 409 && data.code === "WMSG-04") {
            els.shiftError.textContent = error.message;
            els.shiftError.hidden = false;
            els.shiftStart.focus();
        } else if (error.status === 404 || (error.status === 409 && data.code === "WMSG-06")) {
            els.shiftDlg.close();
            actionError(error);
        } else {
            els.shiftError.textContent = messageOf(error);
            els.shiftError.hidden = false;
        }
    } finally {
        s.busy = false;
        els.shiftSubmit.disabled = false;
    }
}

const shiftWords = (shift) => {
    const v = V.shiftView(shift);
    return `${v.placeName}, ${V.weekdayShort(v.date)} ${V.formatDate(v.date)} ${v.time}${v.nextDay ? " (+1 ngày)" : ""}`;
};

async function confirmAsPlanned(id, button) {
    button.disabled = true;
    try {
        const result = await withConfirm((confirmToken) =>
            apiClient.workConfirmShift(id, confirmToken ? { confirmToken } : {}));
        if (result === CANCELLED) return;
        showSiteNotice("Đã xác nhận ca đúng như lịch.");
        await changed({ places: true });
    } catch (error) {
        actionError(error);
    } finally {
        if (button.isConnected) button.disabled = false;
    }
}

async function cancelShift(id, button) {
    const shift = state.shifts.get(id) ?? state.shift.original;
    const yes = await ask("Không làm ca này?",
        `Ca ${shift ? shiftWords(shift) : ""} sẽ được đánh dấu “Đã hủy” và không tính vào tổng giờ. Ca đã hủy không sửa lại được.`,
        "Đánh dấu đã hủy", { danger: false });
    if (!yes) return;
    if (button?.isConnected) button.disabled = true;
    try {
        await apiClient.workCancelShift(id);
        if (els.shiftDlg.open) els.shiftDlg.close();
        showSiteNotice("Đã hủy ca.");
        await changed({ places: true });
    } catch (error) {
        actionError(error);
    } finally {
        if (button?.isConnected) button.disabled = false;
    }
}

async function deleteShift(id) {
    const shift = state.shifts.get(id) ?? state.shift.original;
    const yes = await ask("Xóa ca này?",
        `Ca ${shift ? shiftWords(shift) : ""} sẽ bị xóa khỏi sổ và không khôi phục được.`, "Xóa ca");
    if (!yes) return;
    try {
        await apiClient.workDeleteShift(id);
        if (els.shiftDlg.open) els.shiftDlg.close();
        showSiteNotice("Đã xóa ca.");
        await changed({ places: true });
    } catch (error) {
        actionError(error);
    }
}

// ---------------------------------------------------------------- "Chép tuần trước"

function wireCopy() {
    els.copyBody.addEventListener("change", updateCopyButton);
    els.copyForm.addEventListener("submit", submitCopy);
}

function copyWeek() {
    const weekStart = state.overview.weekStart;
    return { weekStart, sourceStart: V.addDays(weekStart, -7) };
}

async function openCopy(opener) {
    const { weekStart, sourceStart } = copyWeek();
    els.copyIntro.textContent = `Chép các ca của tuần ${V.formatRange(sourceStart, V.addDays(sourceStart, 6))} sang tuần `
        + `${V.formatRange(weekStart, V.addDays(weekStart, 6))}, cùng nơi làm và giờ. Ca chép sang là ca đã lên lịch.`;
    els.copyError.hidden = true;
    els.copyBody.innerHTML = `<p class="note">Đang tải…</p>`;
    els.copySubmit.hidden = true;
    openDialog(els.copyDlg, opener);
    await loadCopyPreview();
}

async function loadCopyPreview(notice = "") {
    const { weekStart } = copyWeek();
    els.copySubmit.disabled = true;
    try {
        const preview = await apiClient.workCopyWeek({ weekStart, mode: "PREVIEW" });
        state.copy = preview;
        renderCopy(preview, notice);
    } catch (error) {
        if (signedOut(error)) return;
        els.copyBody.innerHTML = "";
        els.copyError.textContent = messageOf(error);
        els.copyError.hidden = false;
    }
}

function renderCopy(preview, notice) {
    const items = V.copyItems(preview);
    if (notice) {
        els.copyError.textContent = notice;
        els.copyError.hidden = false;
    } else {
        els.copyError.hidden = true;
    }
    if (!items.length) {
        els.copyBody.innerHTML = `<p class="wk-none">${ic("event_note")}Tuần trước không có ca nào để chép.</p>`;
        els.copySubmit.hidden = true;
        return;
    }
    els.copyBody.innerHTML = previewListHtml(preview, items, {
        legend: "Chọn ca để chép",
        after: "Sau khi chép các ca được chọn sẵn",
        confirm: "Chép các ca này sẽ vượt giới hạn: Senpai ơi sẽ hỏi lại bạn trước khi lưu."
    });
    els.copySubmit.hidden = false;
    updateCopyButton();
}

/**
 * The checkbox list of the "Chép tuần trước" preview with its warnings: `items` from V.copyItems (OK ones checked, the others disabled with their reason, warnings under the item they
 * name), then the warnings of the whole preview and the note that saving will ask first (needsConfirmation).
 */
function previewListHtml(preview, items, { legend, after, confirm, itemLabel = undefined }) {
    const warnings = (preview.warnings ?? []).filter((w) => w.severity !== "INFO");
    return `
        <fieldset class="wk-copy">
            <legend class="field-title">${esc(legend)}</legend>
            <ul class="wk-copy-list">${items.map((item) => `
                <li class="${esc(item.color)}${item.ok ? "" : " off"}">
                    <label class="wk-copy-item">
                        <input type="checkbox" value="${esc(item.id)}" ${item.ok ? "checked" : "disabled"}>
                        <span class="wk-dot" aria-hidden="true"></span>
                        <span class="wk-copy-txt"><b>${esc(item.day)}</b> ${esc(item.time)}${item.nextDay ? " (+1 ngày)" : ""} · ${esc(item.placeName)} · ${esc(item.minutes)}
                            ${item.reason ? `<span class="wk-reason">${ic("block")}${esc(item.reason)}</span>` : ""}
                            ${item.warnings.map((w) => `<span class="wk-item-warn tone-${esc(w.level.tone)}">${ic(w.level.icon)}<span>${esc(w.message)}</span></span>`).join("")}</span>
                    </label>
                </li>`).join("")}</ul>
        </fieldset>
        ${warnings.length ? `<h4 class="wk-subhead">${esc(after)}</h4>
            <div class="wk-warn-list">${warnings.map((w) => warningCard(w, true, { items: preview.items ?? [], itemLabel })).join("")}</div>` : ""}
        ${preview.needsConfirmation ? `<p class="wk-pv-confirm">${ic("report")}<span>${esc(confirm)}</span></p>` : ""}`;
}

/** Values of the checked (and usable) boxes of a preview list. */
function selectedValues(root) {
    return $$("input[type=checkbox]:checked:not(:disabled)", root).map((input) => input.value);
}

/**
 * APPLY of the "Chép tuần trước" preview: asks on 409 WMSG-05 like every write; on 409 WMSG-08 (the schedule changed
 * since the preview) `reload(message)` draws the new preview and the answer is null. → the answer, CANCELLED or null.
 */
async function applyPreview(send, { items, itemLabel = undefined, reload }) {
    try {
        return await withConfirm(send, { items, itemLabel });
    } catch (error) {
        if (error.status === 409 && error.fields?.code === "WMSG-08") {
            await reload(error.message);                 // "Lịch vừa thay đổi, hãy xem lại."
            return null;
        }
        throw error;
    }
}

/** The messages of a failed write for one alert: the server's message and its field messages, no code. */
function errorText(error) {
    return [messageOf(error), ...Object.values(error?.fields ?? {})
        .filter((m) => typeof m === "string" && m !== error.message && !/^WMSG-/.test(m))].join(" ");
}

function selectedCopyIds() {
    return selectedValues(els.copyBody).map(Number);
}

function updateCopyButton() {
    const count = selectedCopyIds().length;
    els.copySubmit.textContent = count ? `Chép ${count} ca` : "Chưa chọn ca nào";
    els.copySubmit.disabled = !count;
}

async function submitCopy(event) {
    event.preventDefault();
    const ids = selectedCopyIds();
    if (!ids.length || !state.copy) return;
    const { weekStart } = copyWeek();
    els.copySubmit.disabled = true;
    try {
        // a warning's shiftId −k is the k-th item of the preview (contract), never a saved shift
        const result = await applyPreview((confirmToken) => apiClient.workCopyWeek({
            weekStart, mode: "APPLY", sourceShiftIds: ids, previewToken: state.copy.previewToken, confirmToken
        }), { items: state.copy.items ?? [], reload: loadCopyPreview });
        if (result === null) return;                    // a new preview is shown
        if (result === CANCELLED) {
            updateCopyButton();
            return;
        }
        els.copyDlg.close();
        const created = Number(result?.created ?? result?.shifts?.length) || ids.length;
        showSiteNotice(`Đã chép ${created} ca.`);
        await changed({ places: true });
    } catch (error) {
        if (signedOut(error)) return;
        els.copyError.textContent = errorText(error);
        els.copyError.hidden = false;
        updateCopyButton();
    }
}

// ---------------------------------------------------------------- "Nơi làm"

const PLACE_INPUTS = () => ({
    name: els.placeName,
    category: els.placeCategory,
    prefectureCode: els.placePref,
    colorIndex: els.placeColors.querySelector("input"),
    startedOn: els.placeStarted,
    endedOn: els.placeEnded,
    "wage.hourlyWageYen": els.placeWageHourly,
    "wage.nightPremiumPct": els.placeWageNight,
    "wage.transportYenPerDay": els.placeWageTransport
});

const WAGE_INPUTS = () => ({
    effectiveFrom: els.wageFrom,
    hourlyWageYen: els.wageHourly,
    nightPremiumPct: els.wageNight,
    transportYenPerDay: els.wageTransport
});

function wirePlaces() {
    els.placesDlg.addEventListener("click", (event) => {
        const button = event.target.closest("[data-act]");
        if (!button || !els.placesDlg.contains(button)) return;
        event.stopPropagation();                        // not the page's own actions
        const id = Number(button.dataset.id);
        const place = state.places?.places?.find((p) => p.id === id);
        switch (button.dataset.act) {
            case "place-new": return openPlaceForm(null);
            case "place-back": return backToPlaces(button);
            case "place-edit": return place && openPlaceForm(place);
            case "place-archive": return place && archivePlace(place, button);
            case "place-delete": return place && deletePlace(place);
            case "place-wages": return place && openWages(place);
            case "place-wages-form": return state.placeEditing && openWages(state.placeEditing);
            case "place-payroll": return place && openPlaceTax(place.id, button);
            case "place-payroll-form": return state.placeEditing && openPlaceTax(state.placeEditing.id, button);
            case "wage-new": return openWageForm(null);
            case "wage-edit": return openWageForm(wageById(button.dataset.wage));
            case "wage-delete": return deleteWage(wageById(button.dataset.wage));
            case "wage-back": return showWages();
            default: return undefined;
        }
    });
    els.placeCategory.addEventListener("change", updateProhibitedNote);
    els.placeForm.addEventListener("submit", submitPlace);
    $$("input[name='wageFrom']", els.wageForm).forEach((radio) => radio.addEventListener("change", updateWageFrom));
    els.wageForm.addEventListener("submit", submitWage);
}

async function openPlaces(opener, { form = false } = {}) {
    state.placeFromEmpty = form && !state.overview?.hasPlaces;
    showPlacesList();
    els.placesSummary.textContent = "Đang tải…";
    els.placesList.innerHTML = "";
    openDialog(els.placesDlg, opener);
    try {
        await Promise.all([ensurePlaces(true), ensurePrefectures()]);
        renderPlacesList();
        if (form) await openPlaceForm(null);
    } catch (error) {
        if (signedOut(error)) return;
        els.placesSummary.textContent = messageOf(error);
    }
}

function showPlacesList() {
    els.placeForm.hidden = true;
    els.wagesView.hidden = true;
    els.wageForm.hidden = true;
    els.placesListView.hidden = false;
    els.placesTitle.textContent = "Nơi làm";
}

/** "Quay lại" of the place form or the wage list: the list, the focus on the place's own button when it is there. */
function backToPlaces(button) {
    const id = state.wages?.place?.id ?? state.placeEditing?.id;
    const fromWages = !els.wagesView.hidden;
    showPlacesList();
    state.wages = null;
    renderPlacesList();
    const again = id && $(`[data-act='${fromWages ? "place-wages" : "place-edit"}'][data-id='${CSS.escape(String(id))}']`, els.placesDlg);
    (again || $("[data-act='place-new']", els.placesDlg) || button).focus();
}

function renderPlacesList() {
    const { places = [], limits = {} } = state.places ?? {};
    const active = places.filter((p) => !p.archived);
    const archived = places.filter((p) => p.archived);
    const activeMax = limits.activeMax ?? 10;
    const totalMax = limits.totalMax ?? 30;
    els.placesSummary.textContent = places.length
        ? `${active.length}/${activeMax} nơi đang dùng · ${places.length}/${totalMax} nơi đã lưu.`
        : "Chưa có nơi làm nào.";
    const full = active.length >= activeMax || places.length >= totalMax;
    const addButton = $("[data-act='place-new']", els.placesDlg);
    addButton.disabled = full;
    addButton.title = full ? "Đã đủ số nơi làm: hãy lưu trữ hoặc xóa một nơi trước." : "";
    els.placesList.innerHTML = [...active, ...archived].map(placeItem).join("");
}

function placeItem(p) {
    const id = esc(p.id);
    const name = esc(p.name);
    const facts = [p.categoryLabel, p.prefectureName, `${Number(p.shiftCount) || 0} ca`].filter(Boolean).map(esc).join(" · ");
    return `
        <li class="wk-item ${esc(V.placeColor(p.colorIndex))}${p.archived ? " archived" : ""}">
            <span class="wk-dot" aria-hidden="true"></span>
            <div class="wk-item-txt">
                <b>${name}</b>
                <span class="note">${facts}</span>
                <span class="note wk-wage-line">${ic("payments")}${esc(M.placeWageText(p))}</span>
                <span class="wk-badges">
                    ${p.prohibited ? `<span class="badge crit">${ic("block")}${esc(V.PROHIBITED_GROUP)}</span>` : ""}
                    ${p.archived ? `<span class="badge">${ic("inventory_2")}Đã lưu trữ</span>` : ""}
                    ${p.endedOn ? `<span class="badge">Ngày làm cuối ${esc(V.formatFullDate(p.endedOn))}</span>` : ""}
                </span>
            </div>
            <div class="wk-item-acts">
                <button class="btn sm" type="button" data-act="place-edit" data-id="${id}">${ic("edit")}Sửa<span class="sr-only"> ${name}</span></button>
                <button class="btn sm" type="button" data-act="place-wages" data-id="${id}">${ic("payments")}Lương<span class="sr-only"> ${name}</span></button>
                <button class="btn sm" type="button" data-act="place-payroll" data-id="${id}" data-k="place-payroll-${id}">${ic("receipt_long")}Thuế và khấu trừ<span class="sr-only"> ${name}</span></button>
                <button class="btn sm" type="button" data-act="place-archive" data-id="${id}">${p.archived ? `${ic("unarchive")}Dùng lại` : `${ic("archive")}Lưu trữ`}<span class="sr-only"> ${name}</span></button>
                <button class="btn sm dan" type="button" data-act="place-delete" data-id="${id}">${ic("delete")}Xóa<span class="sr-only"> ${name}</span></button>
            </div>
        </li>`;
}

async function openPlaceForm(place) {
    state.placeEditing = place;
    const { categories = [], colors = 8, places = [] } = state.places ?? {};
    const groups = V.categoryGroups(categories);
    const option = (c) => `<option value="${esc(c.code)}">${esc(c.label)}</option>`;
    els.placeCategory.innerHTML = `<option value="">Chọn loại hình…</option>
        <optgroup label="Loại hình">${groups.normal.map(option).join("")}</optgroup>
        ${groups.prohibited.length ? `<optgroup label="${esc(V.PROHIBITED_GROUP)}">${groups.prohibited.map(option).join("")}</optgroup>` : ""}`;
    const prefectures = await ensurePrefectures();
    els.placePref.innerHTML = `<option value="">Không chọn</option>${prefectures.map((p) =>
        `<option value="${esc(p.code)}">${esc(p.nameEn)}${p.nameJa ? ` (${esc(p.nameJa)})` : ""}</option>`).join("")}`;
    const used = new Set(places.filter((p) => !p.archived).map((p) => p.colorIndex));
    const firstFree = [...Array(colors).keys()].find((i) => !used.has(i)) ?? 0;
    const chosen = place ? place.colorIndex : firstFree;
    els.placeColors.innerHTML = [...Array(Math.min(8, colors)).keys()].map((i) => `
        <label class="wk-swatch ${esc(V.placeColor(i))}">
            <input type="radio" name="colorIndex" value="${i}" ${i === chosen ? "checked" : ""}>
            <span class="wk-dot" aria-hidden="true"></span><span>Màu ${i + 1}</span>
        </label>`).join("");
    els.placeName.value = place?.name ?? "";
    els.placeCategory.value = place?.category ?? "";
    els.placePref.value = place?.prefectureCode ?? "";
    els.placeStarted.value = place?.startedOn ?? "";
    els.placeEnded.value = place?.endedOn ?? "";
    // a new place may carry its first wage; a saved one has its wage list ("Mức lương")
    els.placeWage.hidden = Boolean(place);
    els.placeWageHourly.value = "";
    els.placeWageNight.value = String(M.DEFAULT_NIGHT_PCT);
    els.placeWageTransport.value = "";
    els.placeWageNow.hidden = !place;
    els.placeWageNowText.textContent = place ? M.placeWageText(place) : "";
    clearFieldErrors(els.placeForm, els.placeError);
    updateProhibitedNote();
    els.placesTitle.textContent = place ? "Sửa nơi làm" : "Thêm nơi làm";
    els.placesListView.hidden = true;
    els.wagesView.hidden = true;
    els.wageForm.hidden = true;
    els.placeForm.hidden = false;
    els.placeName.focus();
}

function updateProhibitedNote() {
    const category = (state.places?.categories ?? []).find((c) => c.code === els.placeCategory.value);
    els.placeProhibited.hidden = !category?.prohibited;
}

async function submitPlace(event) {
    event.preventDefault();
    clearFieldErrors(els.placeForm, els.placeError);
    const body = {
        name: els.placeName.value.trim(),
        prefectureCode: els.placePref.value || null,
        category: els.placeCategory.value || null,
        colorIndex: Number($("input[name='colorIndex']:checked", els.placeForm)?.value ?? 0),
        startedOn: els.placeStarted.value || null,
        endedOn: els.placeEnded.value || null
    };
    const problems = [];
    if (!body.name) problems.push(["name", "Hãy nhập tên nơi làm.", els.placeName]);
    if (!body.category) problems.push(["category", "Hãy chọn loại hình.", els.placeCategory]);
    if (body.startedOn && body.endedOn && body.endedOn < body.startedOn) {
        problems.push(["endedOn", "Ngày làm cuối phải sau ngày bắt đầu.", els.placeEnded]);
    }
    const id = state.placeEditing?.id ?? null;
    if (!id) {
        // the optional first wage (contract: `wage` on POST /places only); an untouched group sends nothing
        const values = { hourly: els.placeWageHourly.value, nightPct: els.placeWageNight.value, transport: els.placeWageTransport.value };
        const inputs = PLACE_INPUTS();
        const wageProblems = M.wageProblems(values, { requireHourly: false });
        wageProblems.forEach(([field, message]) => problems.push([`wage.${field}`, message, inputs[`wage.${field}`]]));
        if (!wageProblems.length && M.parseYen(values.hourly) != null) body.wage = M.wageBody(values);
    }
    if (problems.length) {
        problems.forEach(([field, message, input]) => setFieldError("place", field, message, input));
        problems[0][2].focus();
        return;
    }
    els.placeSubmit.disabled = true;
    try {
        const result = await withConfirm((confirmToken) => apiClient.workSavePlace(id, { ...body, confirmToken }));
        if (result === CANCELLED) {
            els.placeCategory.focus();
            return;
        }
        const saved = id && result?.changed === false ? "Không có thay đổi nào." : id ? "Đã lưu nơi làm." : `Đã thêm nơi làm “${body.name}”.`;
        const notice = M.sortNotices(result?.notices)[0];    // e.g. the wage is below the prefecture's minimum wage
        showSiteNotice(notice?.message ? `${saved} ${notice.message}` : saved, notice ? "info" : undefined);
        if (!id && result?.place?.id) writeLastPlace(result.place.id);
        await ensurePlaces(true);
        if (state.placeFromEmpty) {
            els.placesDlg.close();
            state.placeFromEmpty = false;
        } else {
            renderPlacesList();
            showPlacesList();
            $("[data-act='place-new']", els.placesDlg).focus();
        }
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        if (error.status === 400) showFieldErrors("place", els.placeError, error, PLACE_INPUTS());
        else {
            els.placeError.textContent = messageOf(error);
            els.placeError.hidden = false;
            if (error.status === 404) await ensurePlaces(true).then(renderPlacesList).catch(() => {});
        }
    } finally {
        els.placeSubmit.disabled = false;
    }
}

async function archivePlace(place, button) {
    button.disabled = true;
    try {
        await apiClient.workArchivePlace(place.id, !place.archived);
        showSiteNotice(place.archived ? `Đã dùng lại “${place.name}”.` : `Đã lưu trữ “${place.name}”. Ca cũ vẫn giữ nguyên.`);
        await ensurePlaces(true);
        renderPlacesList();
        $(`[data-act='place-archive'][data-id='${CSS.escape(String(place.id))}']`, els.placesDlg)?.focus();
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        const fields = Object.values(error.fields ?? {}).filter((m) => typeof m === "string");
        showSiteNotice([messageOf(error), ...fields].join(" "), "error", "crit");
        if (button.isConnected) button.disabled = false;
    }
}

async function deletePlace(place) {
    let count = Number(place.shiftCount) || 0;
    if (!count) {
        const yes = await ask("Xóa nơi làm?", `Xóa “${place.name}” khỏi sổ? Nơi làm này chưa có ca nào.`, "Xóa nơi làm");
        if (!yes) return;
    }
    try {
        let result;
        try {
            result = await apiClient.workDeletePlace(place.id, false);
        } catch (error) {
            if (!(error.status === 409 && error.fields?.code === "WMSG-10")) throw error;
            count = Number(error.fields.shiftCount) || 0;
            const others = (Number(error.fields.payRecordCount) || 0) + (Number(error.fields.templateCount) || 0);
            const yes = others
                ? await ask("Xóa nơi làm và dữ liệu đi kèm?", error.message, "Xóa tất cả")
                : await ask("Xóa nơi làm và các ca?", error.message, `Xóa nơi làm và ${count} ca`);
            if (!yes) return;
            result = await apiClient.workDeletePlace(place.id, true);
        }
        const deleted = Number(result?.deletedShifts) || 0;
        showSiteNotice(deleted ? `Đã xóa “${place.name}” và ${deleted} ca.` : `Đã xóa “${place.name}”.`);
        await ensurePlaces(true);
        renderPlacesList();
        $("[data-act='place-new']", els.placesDlg).focus();
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        showSiteNotice(messageOf(error), "error", "crit");
    }
}

// ---------------------------------------------------------------- a place's wage versions ("Mức lương")

const wageById = (id) => (state.wages?.data?.wages ?? []).find((w) => String(w.id) === String(id)) ?? null;

async function openWages(place) {
    state.wages = { place, data: null };
    els.placeForm.hidden = true;
    els.placesListView.hidden = true;
    els.wageForm.hidden = true;
    els.wagesView.hidden = false;
    els.placesTitle.textContent = `Mức lương · ${place.name}`;
    els.wagesSummary.textContent = "Đang tải…";
    els.wagesList.innerHTML = "";
    els.wagesNotices.innerHTML = "";
    els.wagesMinWage.innerHTML = "";
    $("[data-act='wage-new']", els.placesDlg).focus();
    await loadWages();
}

function showWages() {
    els.wageForm.hidden = true;
    els.wagesView.hidden = false;
    els.placesTitle.textContent = `Mức lương · ${state.wages?.place?.name ?? ""}`;
    const again = state.wageEditing && $(`[data-act='wage-edit'][data-wage='${CSS.escape(String(state.wageEditing.id))}']`, els.placesDlg);
    (again || $("[data-act='wage-new']", els.placesDlg)).focus();
}

async function loadWages(notice = "") {
    const place = state.wages?.place;
    if (!place) return;
    try {
        const data = await apiClient.workWages(place.id);
        if (state.wages?.place !== place) return;
        state.wages.data = data;
        renderWages(notice);
    } catch (error) {
        if (signedOut(error)) return;
        els.wagesSummary.textContent = messageOf(error);
        if (error.status === 404) await ensurePlaces(true).catch(() => {});
    }
}

function renderWages(notice = "") {
    const data = state.wages.data ?? {};
    const wages = data.wages ?? [];
    const limits = { ...M.WAGE_LIMITS, ...(data.limits ?? {}) };
    const count = wages.length;
    els.wagesSummary.textContent = (notice ? `${notice} ` : "") + (count
        ? `${count} mức lương (tối đa ${limits.versionsMax}).`
        : "Chưa có mức lương nào. Thêm lương theo giờ để xem thu nhập ước tính.");
    const add = $("[data-act='wage-new']", els.placesDlg);
    add.disabled = count >= limits.versionsMax;
    add.title = add.disabled ? `Mỗi nơi làm có tối đa ${limits.versionsMax} mức lương.` : "";
    els.wagesNotices.innerHTML = M.sortNotices(data.notices).map(noticeCard).join("");
    // newest first: the version that applies now is usually the one to change
    els.wagesList.innerHTML = [...wages].reverse().map((w) => {
        const wid = esc(w.id);
        const period = esc(M.wagePeriod(w));
        return `
            <li class="wk-item${w.current ? " current" : ""}">
                <span class="ic wk-item-ic" aria-hidden="true">payments</span>
                <div class="wk-item-txt">
                    <b>${period}</b>
                    <span>${esc(M.wageSummary(w))}</span>
                    <span class="note">${esc(`${Number(w.shiftCount) || 0} ca tính theo mức này`)}</span>
                    ${w.current ? `<span class="wk-badges"><span class="badge ok">${ic("check_circle")}Đang áp dụng</span></span>` : ""}
                </div>
                <div class="wk-item-acts">
                    <button class="btn sm" type="button" data-act="wage-edit" data-wage="${wid}">${ic("edit")}Sửa<span class="sr-only"> mức lương ${period}</span></button>
                    <button class="btn sm dan" type="button" data-act="wage-delete" data-wage="${wid}">${ic("delete")}Xóa<span class="sr-only"> mức lương ${period}</span></button>
                </div>
            </li>`;
    }).join("");
    els.wagesMinWage.innerHTML = minWageHtml(data.minWage);
}

/** The prefecture's minimum wage that applies today, with its source and check date (GET /places/{id}/wages minWage). */
function minWageHtml(minWage) {
    if (!minWage) return "";
    const s = M.sourceModel(minWage);
    const from = minWage.effectiveFrom ? ` từ ${V.formatFullDate(minWage.effectiveFrom)}` : "";
    return `<p class="note wk-src-line">${ic("info")}<span>${esc(`Lương tối thiểu theo vùng của ${minWage.prefectureName ?? ""}: ${M.formatYen(minWage.hourlyYen)}/giờ${from}.`)}
        ${esc(s.checked)}${s.checked && s.source ? " · " : ""}${sourceLink(s.source)}</span></p>`;
}

function updateWageFrom() {
    const fromStart = $("input[name='wageFrom']:checked", els.wageForm)?.value === "start";
    els.wageFrom.disabled = fromStart;
}

function openWageForm(wage) {
    const data = state.wages?.data ?? {};
    const wages = data.wages ?? [];
    state.wageEditing = wage;
    const latest = wage ?? wages.find((w) => w.current) ?? wages[wages.length - 1] ?? null;
    const today = state.overview?.today ?? V.japanToday();
    const fromStart = wage ? !wage.effectiveFrom : !wages.length;
    $(`input[name='wageFrom'][value='${fromStart ? "start" : "date"}']`, els.wageForm).checked = true;
    els.wageFrom.value = wage?.effectiveFrom ?? today;
    els.wageHourly.value = wage ? String(wage.hourlyWageYen ?? "") : "";
    els.wageNight.value = String(latest?.nightPremiumPct ?? data.lawNightPremiumPct ?? M.DEFAULT_NIGHT_PCT);
    els.wageTransport.value = latest?.transportYenPerDay ? String(latest.transportYenPerDay) : "";
    updateWageFrom();
    clearFieldErrors(els.wageForm, els.wageError);
    els.placesTitle.textContent = wage ? "Sửa mức lương" : "Thêm mức lương";
    els.wagesView.hidden = true;
    els.wageForm.hidden = false;
    els.wageHourly.focus();
}

async function submitWage(event) {
    event.preventDefault();
    const place = state.wages?.place;
    if (!place) return;
    clearFieldErrors(els.wageForm, els.wageError);
    const values = { hourly: els.wageHourly.value, nightPct: els.wageNight.value, transport: els.wageTransport.value };
    const inputs = WAGE_INPUTS();
    const fromStart = $("input[name='wageFrom']:checked", els.wageForm)?.value === "start";
    const problems = M.wageProblems(values, { limits: state.wages.data?.limits });
    if (!fromStart && !V.parseIsoDate(els.wageFrom.value)) problems.unshift(["effectiveFrom", "Hãy chọn ngày áp dụng."]);
    if (problems.length) {
        problems.forEach(([field, message]) => setFieldError("wage", field, message, inputs[field]));
        inputs[problems[0][0]]?.focus();
        return;
    }
    const body = { effectiveFrom: fromStart ? null : els.wageFrom.value, ...M.wageBody(values) };
    const wageId = state.wageEditing?.id ?? null;
    els.wageSubmit.disabled = true;
    try {
        const result = await apiClient.workSaveWage(place.id, wageId, body);
        const saved = wageId && result?.changed === false ? "Không có thay đổi nào." : "Đã lưu mức lương.";
        const notice = M.sortNotices(result?.notices)[0];
        showSiteNotice(notice?.message ? `${saved} ${notice.message}` : saved, notice ? "info" : undefined);
        if (!wageId && result?.wage) state.wageEditing = result.wage;
        await loadWages();
        showWages();
        await ensurePlaces(true).catch(() => {});
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        const data = error.fields ?? {};
        if (error.status === 400) {
            showFieldErrors("wage", els.wageError, error, inputs);
        } else if (error.status === 409 && data.code === "WMSG-13") {
            // another version already starts on that date: the message names it
            els.wageError.textContent = error.message;
            els.wageError.hidden = false;
            (fromStart ? $("input[name='wageFrom'][value='date']", els.wageForm) : els.wageFrom).focus();
        } else if (error.status === 404) {
            await loadWages(error.message);
            showWages();
        } else {
            els.wageError.textContent = messageOf(error);
            els.wageError.hidden = false;
        }
    } finally {
        els.wageSubmit.disabled = false;
    }
}

async function deleteWage(wage) {
    const place = state.wages?.place;
    if (!wage || !place) return;
    const shifts = Number(wage.shiftCount) || 0;
    const yes = await ask("Xóa mức lương?",
        `Xóa mức lương ${M.wagePeriod(wage).toLowerCase()} (${M.wageSummary(wage)}) của “${place.name}”?`
        + (shifts ? ` ${shifts} ca đang tính theo mức này sẽ tính theo mức lương liền trước, hoặc chưa có lương nếu không có mức nào.` : ""),
        "Xóa mức lương");
    if (!yes) return;
    try {
        await apiClient.workDeleteWage(place.id, wage.id);
        showSiteNotice("Đã xóa mức lương.");
        state.wageEditing = null;
        await loadWages();
        $("[data-act='wage-new']", els.placesDlg).focus();
        await ensurePlaces(true).catch(() => {});
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        showSiteNotice(messageOf(error), "error", "crit");
        if (error.status === 404) await loadWages();
    }
}

// ---------------------------------------------------------------- "Kỳ nghỉ dài"

const VAC_INPUTS = () => ({ name: els.vacName, startDate: els.vacStart, endDate: els.vacEnd, note: els.vacNote });

function wireVacations() {
    els.vacDlg.addEventListener("click", (event) => {
        const button = event.target.closest("[data-act]");
        if (!button || !els.vacDlg.contains(button)) return;
        event.stopPropagation();
        const id = Number(button.dataset.id);
        const vacation = state.vacations?.vacations?.find((v) => v.id === id);
        switch (button.dataset.act) {
            case "vac-new": return openVacationForm(null);
            case "vac-back": return showVacationList();
            case "vac-edit": return vacation && openVacationForm(vacation);
            case "vac-delete": return vacation && deleteVacation(vacation);
            default: return undefined;
        }
    });
    els.vacForm.addEventListener("submit", submitVacation);
}

async function openVacations(opener) {
    showVacationList();
    els.vacSummary.textContent = "Đang tải…";
    els.vacList.innerHTML = "";
    openDialog(els.vacDlg, opener);
    await loadVacations();
}

async function loadVacations() {
    try {
        state.vacations = await apiClient.workVacations();
        renderVacations();
    } catch (error) {
        if (signedOut(error)) return;
        els.vacSummary.textContent = messageOf(error);
    }
}

function showVacationList() {
    els.vacForm.hidden = true;
    els.vacListView.hidden = false;
    els.vacTitle.textContent = "Kỳ nghỉ dài";
}

function renderVacations() {
    const list = state.vacations?.vacations ?? [];
    els.vacSummary.textContent = list.length ? `${list.length} kỳ nghỉ đã khai.` : "Chưa khai kỳ nghỉ dài nào.";
    els.vacList.innerHTML = list.map((v) => {
        const id = esc(v.id);
        const name = esc(v.name);
        return `
            <li class="wk-item">
                <span class="ic wk-item-ic" aria-hidden="true">beach_access</span>
                <div class="wk-item-txt"><b>${name}</b>
                    <span class="note">${esc(V.vacationLine(v))}</span>
                    ${v.note ? `<span class="note">${esc(v.note)}</span>` : ""}</div>
                <div class="wk-item-acts">
                    <button class="btn sm" type="button" data-act="vac-edit" data-id="${id}">${ic("edit")}Sửa<span class="sr-only"> ${name}</span></button>
                    <button class="btn sm dan" type="button" data-act="vac-delete" data-id="${id}">${ic("delete")}Xóa<span class="sr-only"> ${name}</span></button>
                </div>
            </li>`;
    }).join("");
}

function openVacationForm(vacation) {
    state.vacEditing = vacation;
    els.vacName.value = vacation?.name ?? "";
    els.vacStart.value = vacation?.startDate ?? "";
    els.vacEnd.value = vacation?.endDate ?? "";
    els.vacNote.value = vacation?.note ?? "";
    clearFieldErrors(els.vacForm, els.vacError);
    els.vacTitle.textContent = vacation ? "Sửa kỳ nghỉ dài" : "Thêm kỳ nghỉ dài";
    els.vacListView.hidden = true;
    els.vacForm.hidden = false;
    els.vacName.focus();
}

async function submitVacation(event) {
    event.preventDefault();
    clearFieldErrors(els.vacForm, els.vacError);
    const body = {
        name: els.vacName.value.trim(),
        startDate: els.vacStart.value || null,
        endDate: els.vacEnd.value || null,
        note: els.vacNote.value.trim() || null
    };
    const problems = [];
    if (!body.name) problems.push(["name", "Hãy nhập tên kỳ nghỉ.", els.vacName]);
    if (!body.startDate) problems.push(["startDate", "Hãy chọn ngày bắt đầu.", els.vacStart]);
    if (!body.endDate) problems.push(["endDate", "Hãy chọn ngày kết thúc.", els.vacEnd]);
    else if (body.startDate && body.endDate < body.startDate) problems.push(["endDate", "Ngày kết thúc phải sau ngày bắt đầu.", els.vacEnd]);
    if (problems.length) {
        problems.forEach(([field, message, input]) => setFieldError("vac", field, message, input));
        problems[0][2].focus();
        return;
    }
    const id = state.vacEditing?.id ?? null;
    els.vacSubmit.disabled = true;
    try {
        const result = await withConfirm((confirmToken) => apiClient.workSaveVacation(id, { ...body, confirmToken }));
        if (result === CANCELLED) return;
        showSiteNotice(id && result?.changed === false ? "Không có thay đổi nào." : id ? "Đã lưu kỳ nghỉ." : `Đã thêm kỳ nghỉ “${body.name}”.`);
        await loadVacations();
        showVacationList();
        $("[data-act='vac-new']", els.vacDlg).focus();
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        if (error.status === 400) showFieldErrors("vac", els.vacError, error, VAC_INPUTS());
        else {
            els.vacError.textContent = messageOf(error);          // WMSG-09: overlaps another vacation
            els.vacError.hidden = false;
        }
    } finally {
        els.vacSubmit.disabled = false;
    }
}

async function deleteVacation(vacation) {
    const yes = await ask("Xóa kỳ nghỉ?",
        `Xóa “${vacation.name}” (${V.vacationLine(vacation)})? Các ngày này sẽ được tính như ngày học (28 giờ trong 7 ngày).`,
        "Xóa kỳ nghỉ");
    if (!yes) return;
    try {
        const result = await withConfirm((confirmToken) => apiClient.workDeleteVacation(vacation.id, confirmToken ?? undefined),
            { words: V.CONFIRM_DELETE_VACATION });
        if (result === CANCELLED) return;
        showSiteNotice(`Đã xóa kỳ nghỉ “${vacation.name}”.`);
        await loadVacations();
        $("[data-act='vac-new']", els.vacDlg).focus();
        await changed();
    } catch (error) {
        if (signedOut(error)) return;
        showSiteNotice(messageOf(error), "error", "crit");
    }
}

// ---------------------------------------------------------------- "Thống kê"

function wireStats() {
    $$("[data-by]", els.statsDlg).forEach((button) => button.addEventListener("click", () => {
        state.statsBy = button.dataset.by;
        loadStats();
    }));
    els.statsBody.addEventListener("click", (event) => {
        const toggle = event.target.closest("[data-table]");
        if (!toggle) return;
        const table = $("#stats-table-box", els.statsBody);
        const show = table.classList.contains("sr-only");
        table.classList.toggle("sr-only", !show);
        toggle.setAttribute("aria-expanded", String(show));
        toggle.textContent = show ? "Ẩn bảng số liệu" : "Hiện bảng số liệu";
    });
}

async function openStats(opener) {
    openDialog(els.statsDlg, opener);
    await loadStats();
}

async function loadStats() {
    const by = state.statsBy;
    const seg = $(".seg", els.statsDlg);
    $$("[data-by]", seg).forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.by === by)));
    showPressed(seg);
    const mine = ++state.statsTicket;
    els.statsBody.setAttribute("aria-busy", "true");
    const today = state.overview?.today ?? V.japanToday();
    const params = by === "MONTH"
        ? { by, from: V.addMonths(V.monthBounds(today).from, -11), to: V.monthBounds(today).to }
        : { by };
    try {
        const stats = await apiClient.workStatistics(params);
        if (mine !== state.statsTicket) return;
        els.statsBody.innerHTML = statsHtml(stats);
        const chart = $(".wk-chart", els.statsBody);
        if (chart) chart.scrollLeft = chart.scrollWidth;                // the latest weeks first in view on a phone
    } catch (error) {
        if (mine !== state.statsTicket || signedOut(error)) return;
        els.statsBody.innerHTML = `<p class="alert error">${esc(messageOf(error))}</p>`;
    } finally {
        if (mine === state.statsTicket) els.statsBody.removeAttribute("aria-busy");
    }
}

function statsHtml(stats) {
    const m = V.statsModel(stats);
    const byWeek = stats.by !== "MONTH";
    const unit = byWeek ? "Tuần" : "Tháng";
    const totals = stats.totals ?? {};
    const limitText = V.formatMinutes(m.limit);
    const marker = m.markerPct != null
        ? `<div class="wk-marker" style="bottom:${m.markerPct}%"></div>` : "";       // named in the legend: a label on the line hit the bars' numbers
    return `
        <p>Từ ${esc(V.formatFullDate(stats.from))} đến ${esc(V.formatFullDate(stats.to))}: đã làm <b>${esc(V.formatMinutes(totals.actualMinutes))}</b>,
            đã lên lịch <b>${esc(V.formatMinutes(totals.plannedMinutes))}</b>.</p>
        <div class="wk-chart" style="--n:${m.bars.length}" aria-hidden="true" tabindex="-1">
            <div class="wk-plot">
                ${marker}
                ${m.bars.map((b) => `
                    <div class="wk-bar${b.over ? " over" : ""}" title="${esc(b.label)}: ${esc(b.forecast)}">
                        <div class="wk-bar-actual" style="height:${b.actualPct}%"></div>
                        <div class="wk-bar-planned" style="height:${b.plannedPct}%"></div>
                        <span class="wk-bar-val">${b.over ? "▲" : ""}${esc(b.clock)}</span>
                    </div>`).join("")}
            </div>
            <div class="wk-bar-labels">${m.bars.map((b) => `<span>${esc(b.label)}${b.vacationDays ? `<br><span class="wk-bar-vac">nghỉ ${b.vacationDays} ngày</span>` : ""}</span>`).join("")}</div>
        </div>
        <p class="wk-legend note" aria-hidden="true"><span><i class="wk-key actual"></i>Đã làm</span><span><i class="wk-key planned"></i>Đã lên lịch</span>
            ${byWeek ? `<span><i class="wk-key line"></i>Vạch ${esc(limitText)}</span><span>▲ tuần trên vạch</span>` : ""}</p>
        ${byWeek ? `<p class="note">Mỗi cột là một tuần lịch T2–CN. Giới hạn 28 giờ được xét trên mọi 7 ngày liên tiếp, nên một tuần
            thấp hơn vạch vẫn có thể có cảnh báo; tuần có ngày nghỉ dài (“nghỉ”) tính 8 giờ mỗi ngày nghỉ.</p>` : ""}
        <p><button class="btn sm" type="button" data-table aria-expanded="false" aria-controls="stats-table-box">Hiện bảng số liệu</button></p>
        <div class="wk-table-box sr-only" id="stats-table-box">
            <table class="wk-table">
                <caption>Giờ làm theo ${byWeek ? "tuần" : "tháng"}</caption>
                <thead><tr><th scope="col">${unit}</th><th scope="col">Đã làm</th><th scope="col">Đã lên lịch</th><th scope="col">Tổng</th>
                    <th scope="col">Ngày nghỉ dài</th>${byWeek ? `<th scope="col">So với ${esc(limitText)}</th>` : ""}</tr></thead>
                <tbody>${m.bars.map((b) => `<tr><th scope="row">${esc(b.label)}</th><td>${esc(b.actual)}</td><td>${esc(b.planned)}</td>
                    <td>${esc(b.forecast)}</td><td>${b.vacationDays}</td>${byWeek ? `<td>${esc(b.overText || "Không vượt")}</td>` : ""}</tr>`).join("")}</tbody>
            </table>
        </div>
        ${(stats.byPlace ?? []).length ? `<h4 class="wk-subhead">Theo nơi làm</h4>
            <ul class="wk-byplace-list">${stats.byPlace.map((p) => `
                <li class="${esc(V.placeColor(p.colorIndex))}"><span class="wk-dot" aria-hidden="true"></span><b>${esc(p.name)}</b>
                    <span class="note">Đã làm ${esc(V.formatMinutes(p.actualMinutes))} · Đã lên lịch ${esc(V.formatMinutes(p.plannedMinutes))}</span></li>`).join("")}</ul>` : ""}`;
}

// ---------------------------------------------------------------- "Xuất bảng giờ"

function wireExport() {
    $$("input[name='preset']", els.exportForm).forEach((radio) => radio.addEventListener("change", () => {
        applyExportPreset();
        updateExportLink();
    }));
    [els.exportFrom, els.exportTo].forEach((input) => input.addEventListener("input", () => {
        $("input[name='preset'][value='custom']", els.exportForm).checked = true;
        updateExportLink();
    }));
    [els.exportCompleted, els.exportNote].forEach((input) => input.addEventListener("change", updateExportLink));
    els.exportLink.addEventListener("click", (event) => {
        if (els.exportLink.getAttribute("aria-disabled") === "true") {
            event.preventDefault();
            return;
        }
        showSiteNotice("Đang tải file CSV…", "download");
    });
    els.exportForm.addEventListener("submit", (event) => {
        event.preventDefault();
        els.exportLink.click();
    });
}

function applyExportPreset() {
    const preset = $("input[name='preset']:checked", els.exportForm)?.value ?? "3m";
    if (preset === "custom") return;
    const range = V.exportPresetRange(preset, state.overview?.today ?? V.japanToday());
    els.exportFrom.value = range.from;
    els.exportTo.value = range.to;
}

function updateExportLink() {
    const problem = V.exportRangeProblem(els.exportFrom.value, els.exportTo.value);
    els.exportProblem.textContent = problem ?? "";
    els.exportProblem.hidden = !problem;
    if (problem) {
        els.exportLink.removeAttribute("href");
        els.exportLink.setAttribute("aria-disabled", "true");
        return;
    }
    els.exportLink.href = V.exportHref({
        from: els.exportFrom.value,
        to: els.exportTo.value,
        completedOnly: els.exportCompleted.checked,
        withNote: els.exportNote.checked
    });
    els.exportLink.removeAttribute("aria-disabled");
}

function openExport(opener) {
    applyExportPreset();
    updateExportLink();
    openDialog(els.exportDlg, opener);
    $("input[name='preset']:checked", els.exportForm).focus();
}

// ---------------------------------------------------------------- shared with the Phase 2/3 dialogs

/** What work-income.js, work-payroll.js and work-settings.js use of this page (they never import it back). */
const ctx = {
    CANCELLED,
    today: () => state.overview?.today ?? V.japanToday(),
    overview: () => state.overview,
    openDialog, ask, withConfirm, showFieldErrors, clearFieldErrors, setFieldError,
    warningCard, levelBadge, noticeCard, sourceLink,
    signedOut, messageOf, errorText, changed, ensurePlaces, openPlaces, openSettings, openPlaceTax
};

await start();
