// "Cài đặt" of /work (Phase 2/3, contract docs/contribution/so-lam-them-hop-dong-phase-2-3.md §6.6–6.7): the reminders on
// the notification bell (on/off; the notification never carries hours, money or a workplace).
// The calendar parts were removed (user decisions 22/12/2026): the .ics download (its API stays) and "Đăng ký lịch",
// the private calendar address (its API is gone too).
// Opened by work.js (link "Cài đặt", #settings) with its shared helpers (`ctx`). Plain text only (textContent).
// The group "Thông tin thuế chung" (after-tax payslips) is drawn and saved by work-payroll.js.
import { apiClient } from "../api/client.js";
import * as V from "../lib/work-view.js";
import { loadTaxSettings, showTaxGroup } from "./work-payroll.js";

const $ = (selector, root = document) => root.querySelector(selector);

let ctx = null;
const els = {};
const state = { ticket: 0 };

/** Called once by work.js with its shared helpers. */
export function initSettings(context) {
    ctx = context;
    Object.assign(els, {
        dlg: $("#dlg-settings"),
        error: $("#settings-error"),
        alerts: $("#set-alerts"),
        alertsStatus: $("#set-alerts-status"),
        disclaimer: $("#settings-disclaimer")
    });
    els.alerts.addEventListener("change", saveAlerts);
}

/** Opens the dialog and reads the member's settings; `section` "tax" brings "Thông tin thuế chung" into view. */
export async function openSettings(opener, { section = "", focus = "" } = {}) {
    if (!ctx) return;
    els.error.hidden = true;
    els.disclaimer.textContent = ctx.overview()?.disclaimer || V.DISCLAIMER;
    ctx.openDialog(els.dlg, opener);
    await Promise.all([load(), loadTaxSettings()]);
    if (section === "tax" && els.dlg.open) showTaxGroup(focus);
}

async function load() {
    const mine = ++state.ticket;
    els.alerts.disabled = true;
    try {
        const settings = await apiClient.workSettings();
        if (mine !== state.ticket) return;
        els.alerts.checked = settings?.alertsEnabled !== false;
        els.alerts.disabled = false;
    } catch (error) {
        if (mine !== state.ticket || ctx.signedOut(error)) return;
        els.error.textContent = ctx.messageOf(error);
        els.error.hidden = false;
    }
}

// ---------------------------------------------------------------- reminders

async function saveAlerts() {
    const alertsEnabled = els.alerts.checked;
    els.alerts.disabled = true;
    els.alertsStatus.textContent = "Đang lưu…";
    try {
        const settings = await apiClient.workSaveSettings({ alertsEnabled });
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
