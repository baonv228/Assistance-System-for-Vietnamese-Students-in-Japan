// "Cài đặt" of /work (Phase 2/3, contract docs/contribution/so-lam-them-hop-dong-phase-2-3.md §6.6–6.7): the reminders on
// the notification bell (on/off; the notification never carries hours, money or a workplace), the calendar file of a
// date range (a plain download link) and the private calendar address: created on request, shown once with "Sao chép",
// "Mở bằng ứng dụng lịch" (webcal) and Google Calendar's "add by URL" page, replaced by a new one or turned off.
// Opened by work.js (link "Cài đặt", #settings) with its shared helpers (`ctx`). Plain text only (textContent).
import { apiClient } from "../api/client.js";
import "../components/date-field.js";
import { showSiteNotice } from "../components/site-header.js";
import * as V from "../lib/work-view.js";

const $ = (selector, root = document) => root.querySelector(selector);

let ctx = null;
const els = {};
const state = { settings: null, ticket: 0, busy: false };

/** Called once by work.js with its shared helpers. */
export function initSettings(context) {
    ctx = context;
    Object.assign(els, {
        dlg: $("#dlg-settings"),
        error: $("#settings-error"),
        alerts: $("#set-alerts"),
        alertsStatus: $("#set-alerts-status"),
        icsFrom: $("#ics-from"),
        icsTo: $("#ics-to"),
        icsProblem: $("#ics-problem"),
        icsLink: $("#ics-link"),
        feedState: $("#feed-state"),
        feedOut: $("#feed-out"),
        feedUrl: $("#feed-url"),
        feedCopy: $("#feed-copy"),
        feedWebcal: $("#feed-webcal"),
        feedGoogle: $("#feed-google"),
        feedCopied: $("#feed-copied"),
        feedCreate: $("#feed-create"),
        feedDelete: $("#feed-delete"),
        disclaimer: $("#settings-disclaimer")
    });
    els.alerts.addEventListener("change", saveAlerts);
    [els.icsFrom, els.icsTo].forEach((input) => input.addEventListener("input", updateIcsLink));
    els.icsLink.addEventListener("click", (event) => {
        if (els.icsLink.getAttribute("aria-disabled") === "true") {
            event.preventDefault();
            return;
        }
        showSiteNotice("Đang tải file lịch…", "download");
    });
    els.feedCreate.addEventListener("click", createFeed);
    els.feedDelete.addEventListener("click", deleteFeed);
    els.feedCopy.addEventListener("click", copyFeed);
    els.feedUrl.addEventListener("focus", () => els.feedUrl.select());
    // the private address is shown once: it leaves the page with the dialog
    els.dlg.addEventListener("close", hideFeedUrl);
}

/** Opens the dialog and reads the member's settings. */
export async function openSettings(opener) {
    if (!ctx) return;
    hideFeedUrl();
    els.error.hidden = true;
    const range = V.calendarDefaultRange(ctx.today());
    els.icsFrom.value = range.from;
    els.icsTo.value = range.to;
    updateIcsLink();
    els.disclaimer.textContent = ctx.overview()?.disclaimer || V.DISCLAIMER;
    ctx.openDialog(els.dlg, opener);
    await load();
}

async function load() {
    const mine = ++state.ticket;
    els.alerts.disabled = true;
    els.feedCreate.disabled = true;
    els.feedState.textContent = "Đang tải…";
    try {
        const settings = await apiClient.workSettings();
        if (mine !== state.ticket) return;
        state.settings = settings;
        els.alerts.checked = settings?.alertsEnabled !== false;
        els.alerts.disabled = false;
        els.feedCreate.disabled = false;
        renderFeedState();
    } catch (error) {
        if (mine !== state.ticket || ctx.signedOut(error)) return;
        els.error.textContent = ctx.messageOf(error);
        els.error.hidden = false;
        els.feedState.textContent = "";
    }
}

// ---------------------------------------------------------------- reminders

async function saveAlerts() {
    const alertsEnabled = els.alerts.checked;
    els.alerts.disabled = true;
    els.alertsStatus.textContent = "Đang lưu…";
    try {
        const settings = await apiClient.workSaveSettings({ alertsEnabled });
        state.settings = { ...state.settings, ...settings };
        els.alerts.checked = settings?.alertsEnabled ?? alertsEnabled;
        els.alertsStatus.textContent = els.alerts.checked ? "Đã bật nhắc trên chuông thông báo." : "Đã tắt nhắc trên chuông thông báo.";
    } catch (error) {
        if (ctx.signedOut(error)) return;
        els.alerts.checked = !alertsEnabled;
        els.alertsStatus.textContent = "";
        els.error.textContent = ctx.messageOf(error);
        els.error.hidden = false;
    } finally {
        els.alerts.disabled = false;
        els.alerts.focus();
    }
}

// ---------------------------------------------------------------- calendar file

function updateIcsLink() {
    const problem = V.calendarRangeProblem(els.icsFrom.value, els.icsTo.value);
    els.icsProblem.textContent = problem ?? "";
    els.icsProblem.hidden = !problem;
    if (problem) {
        els.icsLink.removeAttribute("href");
        els.icsLink.setAttribute("aria-disabled", "true");
        return;
    }
    els.icsLink.href = V.calendarHref({ from: els.icsFrom.value, to: els.icsTo.value });
    els.icsLink.removeAttribute("aria-disabled");
}

// ---------------------------------------------------------------- calendar address

function renderFeedState() {
    const calendar = state.settings?.calendar ?? {};
    if (calendar.enabled) {
        const created = V.stampDate(calendar.createdAt);
        const used = V.stampDate(calendar.lastUsedAt);
        els.feedState.textContent = `Đường dẫn đăng ký đang bật${created ? ` (tạo ngày ${created})` : ""}.`
            + (used ? ` Ứng dụng lịch đọc lần gần nhất ngày ${used}.` : " Chưa có ứng dụng lịch nào đọc.")
            + " Đường dẫn chỉ hiện một lần lúc tạo; nếu không còn giữ, hãy tạo đường dẫn mới.";
    } else {
        els.feedState.textContent = "Chưa bật đường dẫn đăng ký lịch.";
    }
    els.feedCreate.querySelector("span:last-child").textContent = calendar.enabled ? "Tạo đường dẫn mới" : "Tạo đường dẫn đăng ký lịch";
    els.feedDelete.hidden = !calendar.enabled;
}

function hideFeedUrl() {
    els.feedUrl.value = "";
    els.feedOut.hidden = true;
    els.feedCopied.textContent = "";
    els.feedWebcal.removeAttribute("href");
    els.feedGoogle.removeAttribute("href");
}

async function createFeed() {
    if (state.busy) return;
    if (state.settings?.calendar?.enabled) {
        const yes = await ctx.ask("Tạo đường dẫn mới?",
            "Đường dẫn cũ sẽ ngừng hoạt động: ứng dụng lịch đang dùng nó cần đăng ký lại bằng đường dẫn mới.",
            "Tạo đường dẫn mới", { danger: false });
        if (!yes) return;
    }
    state.busy = true;
    els.feedCreate.disabled = true;
    try {
        const feed = await apiClient.workCreateCalendarFeed();
        const webcal = V.webcalUrlOf(feed);
        const google = V.googleCalendarUrl(webcal);
        els.feedUrl.value = V.safeUrl(feed?.url) ?? webcal ?? "";
        if (webcal) els.feedWebcal.href = webcal;
        els.feedWebcal.hidden = !webcal;
        if (google) els.feedGoogle.href = google;
        els.feedGoogle.hidden = !google;
        els.feedOut.hidden = !els.feedUrl.value;
        state.settings = {
            ...state.settings,
            calendar: { enabled: true, createdAt: feed?.createdAt ?? null, lastUsedAt: null }
        };
        renderFeedState();
        els.feedUrl.scrollLeft = 0;
        els.feedCopy.focus();                              // the address stays readable from its start
    } catch (error) {
        if (ctx.signedOut(error)) return;
        els.error.textContent = ctx.messageOf(error);
        els.error.hidden = false;
    } finally {
        state.busy = false;
        els.feedCreate.disabled = false;
    }
}

async function deleteFeed() {
    if (state.busy) return;
    const yes = await ctx.ask("Tắt đường dẫn đăng ký lịch?",
        "Ứng dụng lịch đang dùng đường dẫn này sẽ không nhận ca nữa. Bạn có thể tạo đường dẫn mới sau.", "Tắt đường dẫn");
    if (!yes) return;
    state.busy = true;
    try {
        await apiClient.workDeleteCalendarFeed();
        hideFeedUrl();
        state.settings = { ...state.settings, calendar: { enabled: false, createdAt: null, lastUsedAt: null } };
        renderFeedState();
        showSiteNotice("Đã tắt đường dẫn đăng ký lịch.");
        els.feedCreate.focus();
    } catch (error) {
        if (ctx.signedOut(error)) return;
        els.error.textContent = ctx.messageOf(error);
        els.error.hidden = false;
    } finally {
        state.busy = false;
    }
}

async function copyFeed() {
    const url = els.feedUrl.value;
    if (!url) return;
    try {
        await navigator.clipboard.writeText(url);
        els.feedCopied.textContent = "Đã sao chép đường dẫn.";
    } catch {
        els.feedUrl.focus();
        els.feedUrl.select();
        els.feedCopied.textContent = "Trình duyệt không cho sao chép tự động: đường dẫn đã được chọn, hãy sao chép bằng tay.";
    }
}
