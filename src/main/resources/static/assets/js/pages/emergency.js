// "Khẩn cấp" (/emergency): for everyone, guests, Members and staff, and offline once opened.
// - 110 / 119 are in the HTML, so they work even when nothing else loads.
// - The numbers below them: GET /api/emergency-contacts (kept by the Admin on /admin/emergency), drawn by
//   lib/emergency-view.js with their official source and the date they were checked. Asked at once, while the header
//   is still being drawn.
// - "Đưa cho người xung quanh xem": full-screen Japanese phrases; the address and the station typed there fill two of
//   them (kept on this device only when "Nhớ địa chỉ trên máy này" is ticked).
// - Offline: static/emergency-sw.js (scope "/emergency": this page only) keeps this page, its files, its fonts and the
//   last list, asked once that worker is active. The site's own worker (/sw.js, chat notifications) is not involved.
// Staff accounts keep their own pages elsewhere (the member header sends them home), so here they get a small bar of
// their own with the way back. Only this page's own modules are imported up front: the member header is imported when
// needed, and a plain bar is drawn when it cannot load (offline).
// The page may be a kept copy of an older version of the HTML: every element is looked up with a check.
import { apiClient, currentUser } from "../api/client.js";
import { esc, ic, LOGO_SVG } from "../lib/ui.js";
import {
    GUIDE_SEARCHES, groupsHtml, guideSearchUrl, phraseGroups, phrasesHtml, updatedLabel
} from "../lib/emergency-view.js";

const ADDRESS_KEY = "asvsj.emergency.address";
const WORKER = "/emergency-sw.js";
const WORKER_SCOPE = "/emergency";
const KEEP_WAIT_MS = 30000;

const SAVED = "Trình duyệt đã lưu trang này trên máy: khi mất mạng vẫn mở lại được, danh sách số là bản lưu lần gần"
    + " nhất. Trình duyệt có thể xóa bản lưu khi lâu không mở trang (Safari: sau 7 ngày), nên hãy ghi lại những số"
    + " quan trọng.";
const CANNOT_SAVE = "Trình duyệt này không lưu được trang để mở khi mất mạng (ví dụ cửa sổ ẩn danh). Hãy ghi lại hoặc"
    + " chụp màn hình những số bạn cần.";
const NOT_SAVED_NOW = "Chưa lưu được trang này để mở khi mất mạng. Hãy mở lại trang khi mạng ổn định, và ghi lại những"
    + " số quan trọng.";

const $ = (selector) => document.querySelector(selector);
/** True once the worker said this page or its list is the kept copy (the server could not be reached). */
let showingCopy = false;
/** Draws the bar under the title: device offline, or the page shown from the kept copy (set by watchConnection). */
let drawBanner = () => {};

setUpPhrases();
watchConnection();
start();

/** The list does not wait for the header (which asks who is signed in and may import the member header). */
function start() {
    const numbers = loadNumbers();
    header().catch(() => null).then(drawLinks);
    numbers.then(keepForOffline);
}

// ---------------------------------------------------------------- header
async function header() {
    const user = await currentUser().catch(() => null);
    if (user && user.role !== "USER") {
        staffBar(user);
        return user;
    }
    try {
        const { mountSiteHeader } = await import("../components/site-header.js");
        return await mountSiteHeader("emergency");
    } catch {
        plainBar();
        return null;
    }
}

/** Staff: the logo and "Về trang quản lý" open the role's own home (their pages never link to the member site). */
function staffBar(user) {
    const home = typeof user.homePath === "string" && user.homePath.startsWith("/") ? user.homePath : "/";
    const bar = document.createElement("header");
    bar.className = "site-top staff-top";
    bar.innerHTML = `<a class="logo" href="${esc(home)}" aria-label="Senpai ơi">${LOGO_SVG}<span class="logo-txt">Senpai ơi</span></a>
        <span class="grow"></span>
        <a class="btn sm" href="${esc(home)}">${ic("arrow_back")}Về trang quản lý</a>`;
    document.body.prepend(bar);
    skipLink();
}

/** Offline (the member header could not load): the logo only. */
function plainBar() {
    const bar = document.createElement("header");
    bar.className = "site-top";
    bar.innerHTML = `<a class="logo" href="/" aria-label="Senpai ơi">${LOGO_SVG}<span class="logo-name">Senpai ơi</span></a>`;
    document.body.prepend(bar);
    skipLink();
}

/** "Bỏ qua, đến nội dung chính" first in the Tab order, as site-header.js addSkipLink does for the member header. */
function skipLink() {
    const main = document.querySelector("main");
    if (!main || document.querySelector(".skip-link")) return;
    if (!main.id) main.id = "main-content";
    main.setAttribute("tabindex", "-1");
    const skip = document.createElement("a");
    skip.className = "skip-link";
    skip.href = `#${main.id}`;
    skip.textContent = "Bỏ qua, đến nội dung chính";
    skip.addEventListener("click", (event) => {
        event.preventDefault();
        main.focus({ preventScroll: true });
        main.scrollIntoView({ block: "start" });
    });
    document.body.prepend(skip);
}

// ---------------------------------------------------------------- numbers
async function loadNumbers() {
    const summary = $("#summary");
    const failure = $("#failure");
    const groups = $("#groups");
    try {
        const data = await apiClient.emergencyContacts();
        if (groups) groups.innerHTML = groupsHtml(data);
        const count = (data?.groups || []).reduce((sum, group) => sum + (group.contacts?.length || 0), 0);
        const when = updatedLabel(data?.updatedAt);
        if (summary) {
            summary.hidden = false;
            summary.textContent = count
                ? `${count} số liên hệ, mỗi số kèm trang nguồn chính thức và ngày kiểm tra.`
                    + (when ? ` Danh sách cập nhật lúc ${when} (giờ Nhật).` : "")
                : "Chưa có số liên hệ nào khác. 110 và 119 ở trên luôn gọi được.";
        }
        if (failure) failure.hidden = true;
    } catch (error) {
        if (summary) summary.hidden = true;
        if (failure) {
            failure.hidden = false;
            failure.textContent = error?.status === 0
                ? "Không tải được danh sách số: máy đang mất mạng và chưa lưu bản nào. 110 và 119 ở trên vẫn gọi được."
                : (error?.message || "Không tải được danh sách số. 110 và 119 ở trên vẫn gọi được.");
        }
    }
}

function drawLinks(user) {
    const list = $("#links");
    if (!list) return;
    // Cẩm nang and Trợ lý Senpai belong to the member site, which sends staff accounts back to their own home
    if (user && user.role !== "USER") {
        list.hidden = true;
        const title = $("#more-title");
        if (title) title.textContent = "Khi mất mạng";
        return;
    }
    const links = GUIDE_SEARCHES.map(([icon, label, q]) =>
        `<li><a class="em-link" href="${esc(guideSearchUrl(q))}">${ic(icon)}<span>Cẩm nang: ${esc(label)}</span></a></li>`);
    // Trợ lý Senpai is for Members (a guest signs in first, the server sends /assistant to /login?next=…)
    links.push(`<li><a class="em-link" href="/assistant">${ic("smart_toy")}<span>Hỏi Trợ lý Senpai</span></a></li>`);
    list.innerHTML = links.join("");
}

function watchConnection() {
    const banner = $("#offline");
    if (!banner) return;
    drawBanner = () => {
        const offline = navigator.onLine === false;
        banner.hidden = !offline && !showingCopy;
        banner.innerHTML = offline
            ? `${ic("wifi_off")}<span>Máy đang mất mạng. Gọi điện vẫn được: 110 và 119 ở trên; các số bên dưới là bản tải lần gần nhất.</span>`
            : `${ic("cloud_off")}<span>Chưa kết nối được máy chủ Senpai ơi, đây là bản lưu trên máy. Gọi điện vẫn được: 110 và 119 ở trên; các số bên dưới là bản tải lần gần nhất.</span>`;
    };
    window.addEventListener("online", drawBanner);
    window.addEventListener("offline", drawBanner);
    drawBanner();
}

// ---------------------------------------------------------------- "Đưa cho người xung quanh xem"
function setUpPhrases() {
    const dialog = $("#phrases");
    const address = $("#address");
    const station = $("#station");
    const remember = $("#remember");
    const list = $("#phrase-list");
    const zoom = $("#zoom");
    const showButton = $("#show-phrases");
    const zoomClose = $("#zoom-close");
    if (!dialog || !address || !station || !remember || !list || !zoom || !showButton || !zoomClose) {
        if (showButton) showButton.hidden = true;
        return;
    }
    // While a phrase is shown big, the list behind it is out of reach (Tab, screen readers, clicks)
    const inner = dialog.querySelector(".em-dlg-in");
    const showZoom = (shown) => {
        zoom.hidden = !shown;
        if (inner) inner.inert = shown;
    };
    let groups = [];

    const saved = readSavedAddress();
    if (saved) {
        address.value = saved;
        remember.checked = true;
    }
    const draw = () => {
        groups = phraseGroups(address.value, station.value);
        list.innerHTML = phrasesHtml(groups);
    };
    // Typing redraws only the two phrases that use what is typed, so the focus stays in the field
    const refill = () => {
        groups = phraseGroups(address.value, station.value);
        const fresh = document.createElement("div");
        fresh.innerHTML = phrasesHtml(groups);
        for (const key of ["address", "station"]) {
            const now = list.querySelector(`[data-key="${key}"]`);
            const next = fresh.querySelector(`[data-key="${key}"]`);
            if (now && next) now.replaceWith(next);
        }
        if (remember.checked) saveAddress(address.value);
    };
    draw();
    address.addEventListener("input", refill);
    station.addEventListener("input", refill);
    remember.addEventListener("change", () => saveAddress(remember.checked ? address.value : ""));

    const open = () => {
        showZoom(false);
        if (typeof dialog.showModal === "function") dialog.showModal();
        else dialog.setAttribute("open", "");
    };
    showButton.addEventListener("click", open);
    dialog.querySelector("[data-close]")?.addEventListener("click", () => {
        if (typeof dialog.close === "function") dialog.close();
        else dialog.removeAttribute("open");
    });
    dialog.addEventListener("close", () => showZoom(false));

    let lastCard = null;
    list.addEventListener("click", (event) => {
        const card = event.target.closest("[data-phrase]");
        if (!card) return;
        const phrase = groups.flatMap((group) => group.phrases)[Number(card.dataset.phrase)];
        if (!phrase) return;
        lastCard = card.dataset.phrase;
        for (const [id, text] of [["#zoom-ja", phrase.ja], ["#zoom-romaji", phrase.romaji], ["#zoom-vi", phrase.vi]]) {
            const target = $(id);
            if (target) target.textContent = text;
        }
        showZoom(true);
        zoomClose.focus();
    });
    const unzoom = () => {
        if (zoom.hidden) return false;
        showZoom(false);
        list.querySelector(`[data-phrase="${lastCard}"]`)?.focus();
        return true;
    };
    zoomClose.addEventListener("click", unzoom);
    // Escape first leaves the big phrase, then closes the dialog
    dialog.addEventListener("cancel", (event) => {
        if (unzoom()) event.preventDefault();
    });
}

function readSavedAddress() {
    try {
        return localStorage.getItem(ADDRESS_KEY) || "";
    } catch {
        return "";
    }
}

function saveAddress(value) {
    try {
        const text = String(value || "").trim().slice(0, 120);
        if (text) localStorage.setItem(ADDRESS_KEY, text);
        else localStorage.removeItem(ADDRESS_KEY);
    } catch {
        // storage refused (private window): nothing kept
    }
}

// ---------------------------------------------------------------- offline
/**
 * Registers static/emergency-sw.js for this page only and asks it to keep this page, its files, the fonts it loaded
 * and the list just shown. The note says the page was saved only once the worker answered that every file was kept;
 * a browser that refuses (no service worker, a private window of Firefox, storage blocked) says so.
 */
async function keepForOffline() {
    const note = $("#save-note");
    const say = (text) => {
        if (note) note.textContent = text;
    };
    if (!("serviceWorker" in navigator) || !window.isSecureContext) {
        say(CANNOT_SAVE);
        return;
    }
    let registration;
    try {
        registration = await navigator.serviceWorker.register(WORKER, { scope: WORKER_SCOPE });
    } catch {
        say(CANNOT_SAVE);
        return;
    }
    try {
        const worker = await activated(registration);
        const fonts = performance.getEntriesByType("resource").map((entry) => entry.name)
            .filter((url) => /^https:\/\/fonts\.(googleapis|gstatic)\.com\//.test(url));
        const answer = await ask(worker, { type: "emergency-keep", urls: fonts });
        if (answer?.ok) say(SAVED);
        else if (answer) say(NOT_SAVED_NOW);
        if (answer?.fromCopy) {
            showingCopy = true;
            drawBanner();
        }
    } catch {
        // the default note stays
    }
}

/**
 * The registration's newest worker once it is active. While a new version installs, the active worker is the one of
 * before (navigator.serviceWorker.ready answers with it), so the new one is awaited (at most KEEP_WAIT_MS); when it
 * fails or does not get there, the active one.
 */
function activated(registration) {
    const newest = registration.installing || registration.waiting;
    if (!newest) return Promise.resolve(registration.active);
    return new Promise((resolve) => {
        const done = (worker) => {
            clearTimeout(timer);
            newest.removeEventListener("statechange", check);
            resolve(worker);
        };
        const check = () => {
            if (newest.state === "activated") done(newest);
            else if (newest.state === "redundant") done(registration.active);
        };
        const timer = setTimeout(() => done(registration.active), KEEP_WAIT_MS);
        newest.addEventListener("statechange", check);
        check();
    });
}

function ask(worker, message) {
    return new Promise((resolve) => {
        if (!worker) {
            resolve(null);
            return;
        }
        const channel = new MessageChannel();
        const timer = setTimeout(() => resolve(null), KEEP_WAIT_MS);
        channel.port1.onmessage = (event) => {
            clearTimeout(timer);
            resolve(event.data);
        };
        worker.postMessage(message, [channel.port2]);
    });
}
