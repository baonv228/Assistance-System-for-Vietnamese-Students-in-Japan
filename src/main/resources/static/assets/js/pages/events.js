// Lễ hội và sự kiện: two groups, "Sắp diễn ra" (happening now and coming, soonest first, under the prototype's
// headings đang diễn ra / trong 30 ngày tới / sau này) and "Đã diễn ra" (latest first), 12 events a page from the
// server (GET /api/events/page). Search text, group and page are kept in the address (?q=&tab=upcoming|past&page=),
// so a list can be shared, survives a reload and works with Back. Without ?tab= the server opens the group holding a
// match, upcoming first; a new search text goes back to that choice and to page 1.
import { apiClient } from "../api/client.js";
import { mountSiteHeader } from "../components/site-header.js";
import { coverHtml } from "../lib/fest-art.js";
import { pagerHtml } from "../lib/pager.js";
import { esc, eventRange, eventStateClass, eventStateLabel, ic, loginUrl, stars } from "../lib/ui.js";

const SEARCH_DELAY = 250;
const TABS = [
    { code: "UPCOMING", param: "upcoming", label: "Sắp diễn ra", what: "đang và sắp diễn ra", order: "sớm nhất trước" },
    { code: "PAST", param: "past", label: "Đã diễn ra", what: "đã diễn ra", order: "mới nhất trước" }
];
const tabOf = (code) => TABS.find((t) => t.code === code);

const $ = (selector) => document.querySelector(selector);
const els = {
    search: $("#search"), q: $("#q"), bar: $("#bar"), tabs: $("#tabs"), summary: $("#summary"), list: $("#list"),
    pager: $("#pager")
};

let user = null;
let ticket = 0;
let timer = null;
/** What the address asks for: q, tab (UPCOMING | PAST, null = the server picks) and page (1-based). */
let state = readAddress();

function readAddress() {
    const p = new URLSearchParams(location.search);
    const tab = TABS.find((t) => t.param === (p.get("tab") || "").toLowerCase());
    return {
        q: p.get("q") || "",
        tab: tab ? tab.code : null,
        page: Math.max(1, Number.parseInt(p.get("page"), 10) || 1)
    };
}

function writeAddress(push) {
    const p = new URLSearchParams();
    if (state.q.trim()) p.set("q", state.q.trim());
    if (state.tab) p.set("tab", tabOf(state.tab).param);
    if (state.page > 1) p.set("page", String(state.page));
    const query = p.toString();
    const url = `${location.pathname}${query ? `?${query}` : ""}`;
    if (url !== `${location.pathname}${location.search}`) {
        history[push ? "pushState" : "replaceState"](null, "", url);
    }
}

// ---------------------------------------------------------------- drawing

/** The review form, or sign in first and come back to it. */
const reviewHref = (e) => (user ? `/events/${e.id}/review` : loginUrl(`/events/${e.id}/review`));

function card(e) {
    const range = eventRange(e);
    const placeDetails = [e.locationName, e.costNote].filter(Boolean).join(" · ");
    const details = [range, placeDetails].filter(Boolean).join(" · ");
    const rating = e.reviewCount
        ? `<span class="stars" aria-label="${e.avgRating} trên 5 sao">${stars(Math.round(e.avgRating))}</span>
           <span class="note">${e.avgRating.toFixed(1)} · ${e.reviewCount} review</span>`
        : `<span class="note">Chưa có review</span>`;
    // Staff accounts read the events but do not write reviews
    const canWrite = e.canReview && (!user || user.role === "USER");
    return `<article class="card festcard">
        <div class="festcover">${coverHtml(e)}<span class="badge ${eventStateClass(e)}">${esc(eventStateLabel(e))}</span></div>
        <h3><a href="/events/${e.id}">${esc(e.title)}</a></h3>
        <div class="note">${ic("event")}${esc(eventRange(e))} · ${ic("location_on")}${esc(e.locationName)}${e.costNote ? ` · ${esc(e.costNote)}` : ""}</div>
        <div class="row">${rating}</div>
        <div class="row actions-row">
            <a class="btn sm" href="/events/${e.id}">${ic(e.lat != null ? "map" : "info")}Xem chi tiết</a>
            ${canWrite ? `<a class="btn sm" href="${esc(reviewHref(e))}">${ic("rate_review")}Viết review</a>` : ""}
        </div>
    </article>`;
}

const grid = (events) => `<div class="fest-grid">${events.map(card).join("")}</div>`;

function section(title, events) {
    if (!events.length) return "";
    return `<section class="events-section"><h2>${esc(title)}</h2>${grid(events)}</section>`;
}

const stateBox = (icon, message, action = "", error = false) =>
    `<div class="state${error ? " error" : ""}" role="${error ? "alert" : "status"}">
        ${ic(icon, "big")}<p>${esc(message)}</p>${action}</div>`;

const tabButton = (t, count) => `<button class="btn sm" type="button" data-tab="${t.code}">
    ${ic(t.code === "PAST" ? "history" : "event_upcoming")}Xem ${count} sự kiện ${t.what}</button>`;

function render(page) {
    // The server may pick the group or move a page past the end back to the last one: keep the address in step
    state.page = page.page + 1;
    writeAddress(false);

    const counts = Object.fromEntries(page.tabs.map((t) => [t.code, t.count]));
    const any = page.tabs.some((t) => t.count > 0);
    const q = (page.q || "").trim();
    const tab = tabOf(page.tab);
    const other = TABS.find((t) => t.code !== page.tab);

    els.tabs.hidden = !any;
    els.tabs.innerHTML = TABS.map((t) => `<button type="button" data-tab="${t.code}" aria-pressed="${t.code === page.tab}"
        aria-label="${esc(t.label)}, ${counts[t.code] ?? 0} sự kiện">${esc(t.label)}<span class="count" aria-hidden="true">${counts[t.code] ?? 0}</span></button>`).join("");

    els.pager.innerHTML = pagerHtml(state.page, page.totalPages);
    els.pager.hidden = page.totalPages <= 1;

    if (!page.items.length) {
        els.summary.textContent = "";
        els.summary.hidden = true;
        if (!any) {
            els.list.innerHTML = q
                ? stateBox("search_off", `Không có sự kiện nào khớp “${q}”.`,
                    `<button class="btn sm" type="button" data-clear>${ic("close")}Xóa từ khóa</button>`)
                : stateBox("event_busy", "Chưa có sự kiện nào. Moderator sẽ đăng lễ hội và sự kiện ở đây.");
        } else {
            const none = q ? `Không có sự kiện ${tab.what} nào khớp “${q}”.` : `Chưa có sự kiện nào ${tab.what}.`;
            els.list.innerHTML = stateBox("event_busy", none, tabButton(other, counts[other.code]));
        }
        return;
    }

    const from = page.page * page.size + 1;
    const to = page.page * page.size + page.items.length;
    els.summary.hidden = false;
    els.summary.textContent = `${page.totalItems} sự kiện ${tab.what}${q ? ` khớp “${q}”` : ""}, ${tab.order}.`
        + (page.tab === "PAST" ? " Ai đã đi vẫn viết review được." : "")
        + (page.totalPages <= 1 ? "" : from === to ? ` Đang xem sự kiện thứ ${from}.` : ` Đang xem ${from}–${to}.`);

    if (page.tab === "PAST") {
        els.list.innerHTML = grid(page.items);
    } else {
        const upcoming = page.items.filter((e) => e.state === "UPCOMING");
        els.list.innerHTML = section("Đang diễn ra", page.items.filter((e) => e.state === "NOW"))
            + section("Trong 30 ngày tới", upcoming.filter((e) => e.daysUntil <= 30))
            + section("Sau này", upcoming.filter((e) => e.daysUntil > 30));
    }
}

/** After a page change: the start of the new page in view (below the sticky header) and focus there. */
function showTop() {
    if (els.bar.getBoundingClientRect().top < 72) {
        const smooth = !matchMedia("(prefers-reduced-motion: reduce)").matches;
        els.bar.scrollIntoView({ behavior: smooth ? "smooth" : "auto", block: "start" });
    }
    if (!els.summary.hidden) els.summary.focus({ preventScroll: true });
}

// ---------------------------------------------------------------- loading

async function load({ top = false } = {}) {
    const mine = ++ticket;
    if (els.list.querySelector(".festcard")) {
        // The cards on screen stay, dimmed, until the next page arrives
        els.list.classList.add("dim");
        els.list.setAttribute("aria-busy", "true");
    }
    try {
        const page = await apiClient.eventPage({ q: state.q.trim(), tab: state.tab, page: state.page - 1 });
        if (mine !== ticket) return;                     // an answer for an older text or page
        render(page);
        if (top) showTop();
    } catch (error) {
        if (mine !== ticket) return;
        els.summary.hidden = true;
        els.pager.hidden = true;
        els.list.innerHTML = stateBox("cloud_off", error.message || "Không tải được danh sách sự kiện.",
            `<button class="btn sm" type="button" data-retry>${ic("refresh")}Thử lại</button>`, true);
    } finally {
        if (mine === ticket) {
            els.list.classList.remove("dim");
            els.list.removeAttribute("aria-busy");
        }
    }
}

/** Changes what is shown and reloads; a new search text goes back to the server's group and to page 1. */
function go(changes, { push = true, top = false } = {}) {
    state = { ...state, ...changes };
    writeAddress(push);
    load({ top });
}

function search() {
    clearTimeout(timer);
    if (els.q.value.trim() === state.q.trim()) return;
    go({ q: els.q.value, tab: null, page: 1 }, { push: false });
}

els.q.addEventListener("input", () => {
    clearTimeout(timer);
    timer = setTimeout(search, SEARCH_DELAY);
});
els.search.addEventListener("submit", (event) => {
    event.preventDefault();
    search();
});
els.tabs.addEventListener("click", (event) => {
    const button = event.target.closest("[data-tab]");
    if (button && button.getAttribute("aria-pressed") !== "true") {
        els.tabs.querySelectorAll("[data-tab]").forEach((b) => b.setAttribute("aria-pressed", String(b === button)));
        go({ tab: button.dataset.tab, page: 1 });
    }
});
els.pager.addEventListener("click", (event) => {
    const button = event.target.closest("button[data-page]");
    if (button && !button.disabled) go({ page: Number(button.dataset.page) }, { top: true });
});
els.list.addEventListener("click", (event) => {
    const target = event.target.closest("[data-tab],[data-clear],[data-retry]");
    if (!target) return;
    if (target.dataset.tab) {
        go({ tab: target.dataset.tab, page: 1 });
    } else if (target.hasAttribute("data-clear")) {
        clearTimeout(timer);
        els.q.value = "";
        go({ q: "", tab: null, page: 1 });
        els.q.focus();
    } else {
        els.list.innerHTML = `<p class="note">Đang tải…</p>`;
        load();
    }
});
window.addEventListener("popstate", () => {
    clearTimeout(timer);
    state = readAddress();
    els.q.value = state.q;
    load();
});

els.q.value = state.q;
user = await mountSiteHeader("fest");
await load();
