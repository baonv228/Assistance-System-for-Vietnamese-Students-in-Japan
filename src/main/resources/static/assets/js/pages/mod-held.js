// "Chờ duyệt" (Moderator, /moderator/held): content the filter kept back because it holds a suspicious word and that
// the AI did not settle. Left: two tabs, "Chờ duyệt" (longest waiting first) and "Đã xử lý" (the last 30 days, newest
// first), 10 a page, filtered by kind. Right: the item with the word marked in its text, its files, the writer and the
// AI's opinion (a suggestion only); "Đăng" or "Từ chối" with a reason. `?id=` opens one item. The pieces of HTML are
// in lib/mod-held-view.js.
import { apiClient } from "../api/client.js";
import { mountStaffDesk } from "../components/staff-desk.js";
import { toast } from "../lib/mod-place-ui.js";
import { detailHtml, itemHtml, itemToOpen, kindName, KINDS, neighbour, readState, stateSearch, TABS } from "../lib/mod-held-view.js";
import { esc, ic } from "../lib/ui.js";

let main = null;
let page = { ready: true, items: [], page: 0, size: 10, total: 0, waitingCount: 0 };
let state = readState(location.search);
let detail = null;
let busy = false;
let listTicket = 0;         // only the newest list and the newest item asked for are drawn
let itemTicket = 0;
const gone = new Set();     // items the server no longer had when opened: never opened by themselves again

function renderPage() {
    main.innerHTML = `
        <div><h2>Chờ duyệt</h2>
            <p class="note">Nội dung có từ nghi ngờ được giữ lại, chưa ai thấy ngoài người viết. Đọc cả câu rồi quyết định:
                câu hỏi hay lời cảnh báo thì đăng, quảng cáo hay mời gọi thì từ chối.</p></div>
        <div id="held-off" hidden></div>
        <div class="stack" id="held-main">
            <div class="row mod-tabs" id="tabs" role="tablist" aria-label="Tình trạng">${TABS.map(([key, label]) => `<button
                class="btn sm" type="button" role="tab" data-tab="${key}" aria-controls="held-panel">${label}<span data-count></span></button>`).join("")}</div>
            <div class="row mod-filters">
                <label class="sr-only" for="f-kind">Loại nội dung</label>
                <select class="input" id="f-kind"><option value="">Mọi loại nội dung</option>
                    ${Object.entries(KINDS).map(([key, [label]]) => `<option value="${key}">${esc(label)}</option>`).join("")}</select>
                <button class="btn sm" type="button" id="reload">${ic("refresh")}Tải lại</button>
            </div>
            <div class="mod-master" id="held-panel" role="tabpanel" aria-label="Nội dung">
                <div><div class="mod-list" id="list" aria-live="polite"></div><div class="row mod-pager" id="pager"></div></div>
                <section class="mod-detail" id="detail" aria-label="Nội dung đang xem"></section>
            </div>
        </div>`;
    const tabs = main.querySelector("#tabs");
    tabs.addEventListener("click", (event) => {
        const b = event.target.closest("[data-tab]");
        if (b && b.dataset.tab !== state.tab) show({ tab: b.dataset.tab });
    });
    tabs.addEventListener("keydown", (event) => {
        if (event.key !== "ArrowLeft" && event.key !== "ArrowRight") return;
        event.preventDefault();
        const other = tabs.querySelector('[aria-selected="false"]');
        other.focus();
        show({ tab: other.dataset.tab });
    });
    main.querySelector("#f-kind").addEventListener("change", (event) => show({ kind: event.target.value }));
    main.querySelector("#reload").addEventListener("click", () => load());
    main.querySelector("#list").addEventListener("click", (event) => {
        if (event.target.closest("[data-all]")) {
            main.querySelector("#f-kind").focus();
            show({ kind: "" });
            return;
        }
        const row = event.target.closest("[data-id]");
        if (row && !busy) open(Number(row.dataset.id), true);
    });
    main.querySelector("#pager").addEventListener("click", (event) => {
        const b = event.target.closest("[data-page]");
        if (b) show({ page: Number(b.dataset.page) });
    });
    main.querySelector("#detail").addEventListener("click", (event) => {
        if (event.target.closest('[data-act="approve"]')) approve();
    });
    main.querySelector("#detail").addEventListener("submit", (event) => {
        event.preventDefault();
        refuse();
    });
    main.querySelector("#detail").addEventListener("change", (event) => {
        if (event.target.id === "refuse-reason") reasonError("");
    });
}

/** Another tab, kind or page: from the first page unless a page was asked for, with no item chosen yet. */
function show(change) {
    if (busy) return;
    state = { ...state, page: 0, id: null, ...change };
    load();
}

const keepAddress = () => history.replaceState(null, "", `${location.pathname}${stateSearch(state)}`);

// ---------------------------------------------------------------- list

function emptyHtml() {
    const kind = state.kind ? kindName(state.kind).toLowerCase() : "nội dung";
    const text = state.tab === "DONE" ? `Không có ${kind} nào được xử lý trong 30 ngày qua.`
        : state.kind ? `Không có ${kind} nào chờ duyệt.` : "Không còn nội dung nào chờ duyệt. Cảm ơn bạn!";
    return `<div class="card held-empty"><p tabindex="-1" id="held-empty">${esc(text)}</p>
        ${state.kind ? `<button class="btn sm" type="button" data-all>Xem mọi loại</button>` : ""}</div>`;
}

function renderList() {
    main.querySelectorAll("#tabs [data-tab]").forEach((b) => {
        const on = b.dataset.tab === state.tab;
        b.setAttribute("aria-selected", String(on));
        b.tabIndex = on ? 0 : -1;
        b.classList.toggle("pri", on);
        if (b.dataset.tab === "WAITING") b.querySelector("[data-count]").textContent = ` (${page.waitingCount})`;
    });
    main.querySelector("#f-kind").value = state.kind;
    main.querySelector("#list").innerHTML = page.items.length
        ? page.items.map((item) => itemHtml(item, item.id === state.id)).join("") : emptyHtml();
    const pages = Math.max(1, Math.ceil(page.total / page.size));
    main.querySelector("#pager").innerHTML = page.total > page.size ? `
        <button class="btn sm" type="button" data-page="${state.page - 1}" ${state.page === 0 ? "disabled" : ""} aria-label="Trang trước">‹</button>
        <span class="note">Trang ${state.page + 1}/${pages} · ${page.total} nội dung</span>
        <button class="btn sm" type="button" data-page="${state.page + 1}" ${state.page + 1 >= pages ? "disabled" : ""} aria-label="Trang sau">›</button>`
        : "";
}

/** The server's database does not know held content yet: say so instead of an empty queue. */
function renderOff(off) {
    main.querySelector("#held-main").hidden = off;
    const box = main.querySelector("#held-off");
    box.hidden = !off;
    box.innerHTML = off ? `<div class="info">${ic("construction")} <b>Phần này chưa dùng được trên máy chủ</b> vì cơ sở dữ liệu
        chưa được cập nhật. Trong lúc chờ, bài có từ khóa cấm vẫn bị chặn ngay như trước, nên không có nội dung nào phải duyệt ở đây.</div>` : "";
}

/**
 * Reads the list and opens the item in the address, else `prefer`, else the oldest one waiting. `focus` moves the focus
 * to it (after a decision: the button pressed is gone); reading the page first leaves the focus where it is.
 */
async function load({ focus = false, prefer = null } = {}) {
    const ticket = ++listTicket;
    itemTicket++;
    let read;
    try {
        read = await apiClient.modHeld({ tab: state.tab, kind: state.kind, page: state.page });
    } catch (error) {
        if (ticket !== listTicket) return;
        renderOff(false);
        detail = null;
        renderDetail();
        main.querySelector("#list").innerHTML = `<div class="alert error" role="alert">${esc(error.message)}</div>`;
        main.querySelector("#pager").innerHTML = "";
        return;
    }
    if (ticket !== listTicket) return;
    page = read;
    renderOff(page.ready === false);
    if (page.ready === false) return;
    if (!page.items.length && page.total > 0 && state.page > 0) {       // the last item of the last page was decided
        state.page = Math.ceil(page.total / page.size) - 1;
        await load({ focus, prefer });
        return;
    }
    const id = itemToOpen(page.items.filter((item) => !gone.has(item.id)), state.tab, state.id, prefer);
    if (id) {
        await open(id, focus);
        return;
    }
    detail = null;
    keepAddress();
    renderList();
    renderDetail();
    if (focus) main.querySelector("#held-empty")?.focus();
}

// ---------------------------------------------------------------- one item

function renderDetail() {
    main.querySelector("#detail").innerHTML = detail ? detailHtml(detail)
        : page.items.length ? `<div class="card note">Chọn một nội dung để xem chi tiết.</div>` : "";
}

async function open(id, focus = false) {
    const ticket = ++itemTicket;
    state.id = id;
    keepAddress();
    renderList();
    if (focus) main.querySelector(`#list [data-id="${id}"]`)?.focus({ preventScroll: true });
    main.querySelector("#detail").setAttribute("aria-busy", "true");
    let read;
    try {
        read = await apiClient.modHeldItem(id);
    } catch (error) {
        if (ticket !== itemTicket) return;
        main.querySelector("#detail").removeAttribute("aria-busy");
        detail = null;
        renderDetail();
        toast(error.message, "error");
        if (error.status === 404 || error.status === 409) {    // deleted, edited or handled meanwhile, or an old link: the list again
            gone.add(id);
            state.id = null;
            await load({ focus });
        }
        return;
    }
    if (ticket !== itemTicket) return;
    main.querySelector("#detail").removeAttribute("aria-busy");
    // Somebody else decided it after this list was read: say so, and the list goes on without it
    if (read.result && state.tab === "WAITING" && page.items.some((item) => item.id === id)) {
        toast("Nội dung này vừa được xử lý.");
        gone.add(id);
        const fresh = await apiClient.modHeld({ tab: state.tab, kind: state.kind, page: state.page }).catch(() => null);
        if (ticket !== itemTicket) return;
        if (!fresh?.items?.length) {            // the only one of this page, or the list cannot be read: as at the start
            state.id = null;
            await load({ focus });
            return;
        }
        page = fresh;
        renderList();
    }
    detail = read;
    renderDetail();
    // The heading takes the focus: screen readers read on from there, and on a phone the item comes into view
    if (focus) main.querySelector("#held-title")?.focus();
}


function showError(message) {
    const box = main.querySelector("#act-error");
    if (!box) {
        toast(message, "error");
        return;
    }
    box.textContent = message;
    box.hidden = !message;
    if (message) box.focus();
}

function reasonError(message) {
    const select = main.querySelector("#refuse-reason");
    const line = main.querySelector("#refuse-reason-error");
    line.textContent = message;
    line.hidden = !message;
    if (message) {
        select.setAttribute("aria-invalid", "true");
        select.focus();
    } else {
        select.removeAttribute("aria-invalid");
    }
}

function approve() {
    const { id, version } = detail || {};
    if (id) decide(() => apiClient.modApproveHeld(id, version), "Đã đăng. Người viết sẽ nhận được thông báo.");
}

function refuse() {
    if (!detail) return;
    const reason = main.querySelector("#refuse-reason").value;
    if (!reason) {
        reasonError("Hãy chọn lý do từ chối.");
        return;
    }
    const { id, version } = detail;
    const note = main.querySelector("#refuse-note").value.trim() || null;
    decide(() => apiClient.modRefuseHeld(id, { version, reason, note }),
        "Đã từ chối. Người viết sẽ nhận được lý do.");
}

/**
 * Sends one decision; every control of the item waits meanwhile. Then the next item opens. Edited or decided meanwhile
 * (409) or gone (404): the message, and the list again; an edited item that still waits opens in its new version.
 */
async function decide(send, done) {
    if (busy) return;
    busy = true;
    const id = detail.id;
    const next = neighbour(page.items, id);
    const controls = [...main.querySelectorAll("#detail button, #detail select, #detail input")];
    controls.forEach((c) => { c.disabled = true; });
    showError("");
    try {
        await send();
        toast(done);
        state.id = null;
        detail = null;
        await load({ focus: true, prefer: next });
    } catch (error) {
        controls.forEach((c) => { c.disabled = false; });
        if (error.status === 409 || error.status === 404) {
            toast(error.message, "error");
            detail = null;
            state.id = null;
            await load({ focus: true, prefer: error.status === 409 ? id : next });
        } else if (error.fields?.reason) {
            reasonError(error.fields.reason);
        } else {
            showError(error.message);
        }
    } finally {
        busy = false;
    }
}

const shell = await mountStaffDesk("MODERATOR", "held");
if (shell) {
    main = shell.main;
    renderPage();
    await load();
}
