// Top navigation (desktop) and bottom tab bar (phone), as in the prototype.
// Usage: const user = await mountSiteHeader("home");  → returns the signed-in user or null.
// Desktop: the links that do not fit next to the account buttons (narrow windows, long names) move into a "Thêm" menu,
// lowest priority first. Phone: 5 tabs; "Thêm" opens a sheet with the other features and the account links.
import { apiClient, currentUser } from "../api/client.js";
import { liveOpen, onLive, startLive } from "../lib/live.js";
import { esc, ic, LOGO_SVG, loginUrl } from "../lib/ui.js";
import { mountNotifPopover } from "./notif-panel.js";

/**
 * [key, label, icon, href, on the phone tab bar, desktop priority: the lowest moves into "Thêm" first].
 * "Tôi" is the account button on desktop and sits in the "Thêm" sheet on phones.
 */
const TABS = [
    ["home", "Trang chủ", "home", "/", true, 9],
    ["map", "Bản đồ", "map", "/map", true, 8],
    ["learn", "Nhật ngữ", "translate", "/phrases", false, 1],
    ["fest", "Sự kiện", "celebration", "/events", false, 5],
    ["blog", "Blog", "forum", "/blog", true, 7],
    ["qa", "Hỏi-Đáp", "contact_support", "/qa", true, 6],
    ["guide", "Cẩm nang", "menu_book", "/guides", false, 4],
    ["work", "Sổ làm thêm", "schedule", "/work", false, 0]
    // "Câu hỏi thường gặp" (FAQ) is a tab of Hỏi-Đáp (/qa?tab=faq)
    // "Trợ lý Senpai" is the round button in the bottom right corner (assistantButton), not a link of the bar
];

/**
 * Pages without the "Trợ lý Senpai" corner button: the assistant itself, and pages whose own controls sit in the bottom
 * right corner (the message box of "Tin nhắn", the Map's tools and credit) or that must stay plain ("Khẩn cấp").
 */
const NO_ASSISTANT_BUTTON = new Set(["assistant", "messages", "map", "emergency"]);

const current = (key, active) => (key === active ? 'aria-current="page"' : "");
const link = ([key, label, icon, href, , priority], active) =>
    `<a href="${href}" data-key="${key}" data-priority="${priority}" ${current(key, active)}>${ic(icon)}<span>${esc(label)}</span></a>`;

/** The signed-in user's id, for what "Đăng xuất" clears in this browser. */
let signedInId = null;

export async function mountSiteHeader(active) {
    const user = await currentUser().catch(() => null);
    // The member site is for guests and Members: a staff account keeps to its own pages (the server sends it there;
    // this covers a page shown again from the browser's history, or a role changed while the page was open)
    if (user && user.role !== "USER") {
        window.location.replace(user.homePath);
        return new Promise(() => {});
    }
    signedInId = user?.id ?? null;

    const header = document.createElement("header");
    header.className = "site-top";
    header.innerHTML = `
        <a class="logo" href="/" aria-label="Senpai ơi">${LOGO_SVG}<span class="logo-name">Senpai ơi</span></a>
        <nav class="site-nav" aria-label="Chính">${TABS.map((t) => link(t, active)).join("")}
            <div class="nav-more" hidden>
                <button class="nav-more-btn" type="button" aria-expanded="false" aria-controls="nav-more-menu">${ic("more_horiz")}<span>Thêm</span>${ic("expand_more", "caret")}</button>
                <div class="nav-more-menu" id="nav-more-menu" hidden>${TABS.map((t) => link(t, active)).join("")}</div>
            </div>
        </nav>
        <span class="grow"></span>
        <div class="site-account">${emergencyButton(active)}${accountHtml(user, active)}</div>`;
    document.body.prepend(header);
    addSkipLink();
    fitNav(header);

    const inSheet = (key) => key === "me" || key === "messages" || key === "notifications"
        || TABS.some((t) => t[0] === key && !t[4]);
    const tabbar = document.createElement("nav");
    tabbar.className = "tabbar";
    tabbar.setAttribute("aria-label", "Điều hướng");
    tabbar.innerHTML = `${TABS.filter((t) => t[4]).map((t) => link(t, active)).join("")}
        <button type="button" class="tab-more ${inSheet(active) ? "on" : ""}" aria-haspopup="dialog" aria-controls="more-sheet">${ic("menu")}<span>Thêm</span></button>`;
    document.body.append(tabbar, moreSheet(user, active));
    document.body.classList.add("has-tabbar");
    tabbar.querySelector(".tab-more").addEventListener("click", openSheet);
    if (!NO_ASSISTANT_BUTTON.has(active)) {
        document.body.append(assistantButton());
        document.body.classList.add("has-assistant-fab");
    }

    header.querySelector("[data-logout]")?.addEventListener("click", logout);
    // Back to this page after signing in. Read again when pressed: list pages keep their filters in the address and
    // change it after the header is drawn.
    const login = header.querySelector("[data-login]");
    const refresh = () => { login.href = loginUrl(); };
    login?.addEventListener("pointerdown", refresh);
    login?.addEventListener("click", refresh);
    if (user) {
        watchNotifications(header, user, active === "notifications");
        // The "Tin nhắn" page asks for its own counts more often and updates the button itself
        watchChats(header, user, active === "messages");
        refreshPushSoon(user);
        startLive();
    }
    return user;
}

/**
 * The red "Khẩn cấp" button (pages/emergency.html: 110 / 119, the help numbers, phrases to show), for guests and
 * Members alike, on desktop and phones. Its label shows where the account names show (wide screens); elsewhere the
 * icon alone, with the name for screen readers.
 */
function emergencyButton(active) {
    // Narrower below 392 px (padding 12 px down to 4 px at 376 px and less), so the Member's buttons keep the bar's right
    // padding on phones; the label shows only where the bar shows names (the .who rules of site.css)
    return `<a class="btn sm dan solid em-btn" href="/emergency" style="padding-inline: clamp(4px, calc(50vw - 184px), 12px)" title="Khẩn cấp: số gọi cứu hộ, cảnh sát, cấp cứu" aria-label="Khẩn cấp" ${current("emergency", active)}>${ic("emergency")}<span class="who">Khẩn cấp</span></a>`;
}

/**
 * "Trợ lý Senpai" (/assistant) as a round button in the bottom right corner, above the phone tab bar, for guests and
 * Members (a guest is sent to sign in and comes back): the robot with an "AI" badge. Its name "Hỏi Trợ lý Senpai" shows
 * as a bubble on its left on hover and keyboard focus, and is always there for screen readers.
 */
function assistantButton() {
    const button = document.createElement("a");
    button.className = "assistant-fab";
    button.href = "/assistant";
    button.innerHTML = `${ic("smart_toy")}<span class="assistant-fab-ai" aria-hidden="true">AI</span><span class="assistant-fab-label">Hỏi Trợ lý Senpai</span>`;
    return button;
}

function accountHtml(user, active) {
    if (!user) {
        return `<a class="btn pri sm" href="${esc(loginUrl())}" data-login>${ic("login")}Đăng nhập</a>`;
    }
    // Members only from here: staff accounts were sent to their own pages (mountSiteHeader)
    const chat = `<a class="btn sm bell ${active === "messages" ? "on" : ""}" href="/messages" data-chat title="Tin nhắn">${ic("chat")}<span class="bell-count" data-chat-count hidden></span><span class="sr-only" data-chat-label>Tin nhắn</span></a>`;
    // the bell opens its panel on this page (components/notif-panel.js); the page /notifications is "Xem tất cả" there
    return `${chat}
        <button class="btn sm bell ${active === "notifications" ? "on" : ""}" type="button" data-bell title="Thông báo" aria-haspopup="dialog" aria-expanded="false" aria-controls="notif-pop">${ic("notifications")}<span class="bell-count" data-bell-count hidden></span><span class="sr-only" data-bell-label>Thông báo</span></button>
        <a class="btn sm me-link ${active === "me" ? "on" : ""}" href="/profile">${ic("account_circle")}<span class="who">${esc(user.displayName)}</span></a>
        <button class="btn sm" type="button" data-logout title="Đăng xuất">${ic("logout")}<span class="sr-only">Đăng xuất</span></button>`;
}

/**
 * The first thing the Tab key reaches: "Bỏ qua, đến nội dung chính" (hidden until focused), so a keyboard or screen
 * reader user does not go through every link of the top bar on each page. Also used by the staff pages.
 */
export function addSkipLink() {
    const main = document.querySelector("main");
    if (!main || document.querySelector(".skip-link")) return;
    if (!main.id) main.id = "main-content";
    if (!main.hasAttribute("tabindex")) main.setAttribute("tabindex", "-1");
    const skip = document.createElement("a");
    skip.className = "skip-link";
    skip.href = `#${main.id}`;
    skip.textContent = "Bỏ qua, đến nội dung chính";
    skip.addEventListener("click", (event) => {
        event.preventDefault();                 // focus without changing the address (pages keep filters there)
        main.focus({ preventScroll: true });
        main.scrollIntoView({ block: "start" });
    });
    document.body.prepend(skip);
}

// ---------------------------------------------------------------- desktop "Thêm" menu
/**
 * Puts every link back in the top bar, then moves the lowest-priority ones into "Thêm" until the bar fits (account
 * buttons included). Runs again when the window changes size and once the fonts have loaded (an icon is a wide word
 * until its font arrives). Nothing to do while the bar is hidden (phones).
 */
function fitNav(header) {
    const nav = header.querySelector(".site-nav");
    const more = nav.querySelector(".nav-more");
    const button = more.querySelector(".nav-more-btn");
    const menu = more.querySelector(".nav-more-menu");
    const links = [...nav.querySelectorAll(":scope > a")];
    const copies = new Map([...menu.querySelectorAll("a")].map((a) => [a.dataset.key, a]));
    const byPriority = [...links].sort((a, b) => a.dataset.priority - b.dataset.priority);

    const fit = () => {
        links.forEach((a) => { a.hidden = false; });
        copies.forEach((a) => { a.hidden = true; });
        more.hidden = true;
        if (getComputedStyle(nav).display === "none") return;
        for (const a of byPriority) {
            if (header.scrollWidth <= header.clientWidth) break;
            more.hidden = false;
            a.hidden = true;
            copies.get(a.dataset.key).hidden = false;
        }
        // the page shown is one of the links in the menu: "Thêm" is marked like a current link
        button.classList.toggle("on", [...copies.values()].some((a) => !a.hidden && a.hasAttribute("aria-current")));
    };
    const close = (focusButton = false) => {
        if (menu.hidden) return;
        menu.hidden = true;
        button.setAttribute("aria-expanded", "false");
        if (focusButton) button.focus();
    };
    let lastWidth = -1;
    new ResizeObserver(() => {
        if (header.clientWidth === lastWidth) return;
        lastWidth = header.clientWidth;
        close();
        fit();
    }).observe(header);
    document.fonts?.ready.then(fit);
    fit();

    button.addEventListener("click", () => {
        const open = menu.hidden;
        menu.hidden = !open;
        button.setAttribute("aria-expanded", String(open));
        if (open) menu.querySelector("a:not([hidden])")?.focus();
    });
    document.addEventListener("click", (event) => {
        if (!more.contains(event.target)) close();
    });
    more.addEventListener("keydown", (event) => {
        if (event.key === "Escape") close(true);
    });
    more.addEventListener("focusout", (event) => {
        if (event.relatedTarget && !more.contains(event.relatedTarget)) close();
    });
}

// ---------------------------------------------------------------- phone "Thêm" sheet
/** "Tôi" (or sign in), the features that are not on the tab bar, then "Đã lưu", "Tin nhắn", "Thông báo". */
function moreSheet(user, active) {
    const sheet = document.createElement("dialog");
    sheet.className = "more-sheet";
    sheet.id = "more-sheet";
    sheet.setAttribute("aria-labelledby", "more-sheet-title");
    const item = (key, label, icon, href) =>
        `<a class="more-item" href="${esc(href)}" ${current(key, active)}>${ic(icon)}<span>${esc(label)}</span></a>`;
    const features = TABS.filter((t) => !t[4]).map(([key, label, icon, href]) => item(key, label, icon, href)).join("");
    let me;
    let account = "";
    if (!user) {
        me = `<div class="more-guest">
            <p class="note">Đăng nhập để viết review, đặt câu hỏi và lưu địa điểm.</p>
            <div class="row"><a class="btn pri" href="${esc(loginUrl())}" data-login>${ic("login")}Đăng nhập</a>
                <a class="btn" href="/register">${ic("person_add")}Đăng ký</a></div></div>`;
    } else {
        const initial = (user.displayName || "?").trim().charAt(0).toUpperCase();
        me = `<a class="more-me" href="/profile" ${current("me", active)}>
                <span class="more-avatar" aria-hidden="true">${esc(initial)}</span>
                <span class="more-who"><b>${esc(user.displayName)}</b><span class="note">Trang cá nhân, điểm và tag</span></span>
                ${ic("chevron_right")}</a>`;
        const member = item("saved", "Đã lưu", "bookmark", "/saved") + item("messages", "Tin nhắn", "chat", "/messages");
        account = `<div class="more-grid more-account">${member}${item("notifications", "Thông báo", "notifications", "/notifications")}</div>`;
    }
    sheet.innerHTML = `<div class="more-in">
        <div class="more-head"><h2 id="more-sheet-title">Thêm</h2>
            <button class="btn sm" type="button" data-close>${ic("close")}<span class="sr-only">Đóng</span></button></div>
        ${me}
        <div class="more-grid">${features}</div>
        ${account}
    </div>`;
    sheet.querySelector("[data-close]").addEventListener("click", () => sheet.close());
    // a tap on the dimmed page around the sheet closes it
    sheet.addEventListener("click", (event) => {
        if (event.target === sheet) sheet.close();
    });
    const login = sheet.querySelector("[data-login]");
    login?.addEventListener("click", () => { login.href = loginUrl(); });
    return sheet;
}

function openSheet() {
    const sheet = document.querySelector("#more-sheet");
    if (!sheet || sheet.open) return;
    if (typeof sheet.showModal === "function") sheet.showModal();
    else sheet.setAttribute("open", "");
}

export async function logout() {
    // The page drops what it kept for this member in the tab (e.g. the chat drafts) and keeps nothing more
    window.dispatchEvent(new Event("asvsj:signing-out"));
    await forgetThisBrowser();
    try {
        await apiClient.logout();
    } finally {
        window.location.replace("/login");
    }
}

/**
 * Before signing out (still signed in, so the server can drop the subscription): this browser stops getting the
 * account's chat notifications, and the chat encryption key kept in it is forgotten, as on a shared computer. Signing
 * in again asks once for the "mật khẩu khôi phục". Never makes the member wait more than 3 s.
 */
async function forgetThisBrowser() {
    const userId = signedInId;
    if (userId == null) return;
    const tasks = [
        import("../lib/push.js").then((push) => push.disablePush()),
        import("../lib/chat-crypto.js").then((crypto) => crypto.forgetLocalIdentity(userId))
    ];
    await Promise.race([Promise.allSettled(tasks), new Promise((resolve) => setTimeout(resolve, 3000))]);
}

// ---------------------------------------------------------------- notifications
// The bell opens the notification panel on the page itself (components/notif-panel.js, like Facebook's). Its number
// counts the unread notifications that came after the newest one this browser has shown in the panel or on the page
// /notifications (localStorage, shared by the tabs): opening the list clears it, while each notification stays unread
// (its dot) until it is clicked. While one of the user's own posts, questions or reviews waits for its photo/video
// scan, the count is asked again every few seconds; the result (CONTENT_PUBLISHED: published, CONTENT_REJECTED: refused
// with the reason) then pops up on whatever page the user is on, and the page hears of every new notification through
// an "asvsj:notification" event (the post, event or place it is about reloads what it shows; the open list adds it). A
// new notification is asked for at once when the live stream announces it (lib/live.js); otherwise the bell asks once
// a minute, and at once when the tab comes back to the front; never while the tab is hidden.

const FAST_MS = 5000;
const SLOW_MS = 60000;
const NOTICE_MS = 12000;
const NOTICES_MAX = 3;
/**
 * Pop up as a notice: the result of a photo/video scan and a streak milestone of "Nhiệm vụ hằng ngày" ("Bạn đã học 7
 * ngày liên tiếp. +50 xu."). The others only count on the bell.
 */
const NOTICE_TYPES = {
    CONTENT_PUBLISHED: ["check_circle", "ok"],
    CONTENT_REJECTED: ["block", "crit"],
    QUEST_STREAK: ["local_fire_department", "ok"]
};

let bell = null;
let checkNow = null;
let popover = null;
/** localStorage key of the newest notification id shown in the list (panel or page) in this browser. */
let shownStore = null;
let shownId = null;
/** The newest notification id the last summary gave. */
let latestKnown = 0;
/** The page /notifications is open: what arrives is shown there at once, so the bell stays at 0. */
let onNotificationsPage = false;

/**
 * Asks the bell at once: the page just sent content whose photos/video are being scanned without leaving the page
 * (a review or pin on the Map), so it starts asking every few seconds and the result pops up as soon as it is known.
 */
export function checkNotificationsSoon() {
    checkNow?.();
}

/** Shows this number on the bell: the unread notifications not shown in the list yet. */
export function setNotificationCount(count) {
    if (!bell) return;
    const badge = bell.querySelector("[data-bell-count]");
    const label = bell.querySelector("[data-bell-label]");
    badge.textContent = count > 99 ? "99+" : String(count);
    badge.hidden = !count;
    label.textContent = count ? `Thông báo (${count} mới)` : "Thông báo";
    bell.title = label.textContent;
}

/**
 * The list (the bell's panel or the page) shows the notifications up to this id: the bell's number goes, in every
 * tab of this browser (localStorage). Each one stays unread until it is clicked.
 */
export function markNotificationsSeen(id) {
    const newest = Number(id);
    if (!shownStore || !(newest > 0)) return;
    if (shownId === null || newest > shownId) {
        shownId = newest;
        writeLocal(shownStore, newest);
    }
    if (shownId >= latestKnown) setNotificationCount(0);
    else checkNow?.();
}

const listOnScreen = () => popover?.isOpen() || (onNotificationsPage && !document.hidden);

function watchNotifications(header, user, notificationsPage) {
    bell = header.querySelector("[data-bell]");
    onNotificationsPage = notificationsPage;
    shownStore = `asvsj.notifications.shown.${user.id}`;
    shownId = readLocal(shownStore);
    popover = mountNotifPopover(bell, { onSeen: markNotificationsSeen });
    // The newest notification this tab has dealt with, kept across pages: a scan result that arrives while the user
    // moves to another page still pops up there. Without it (a new tab) older notifications are only counted.
    const store = `asvsj.notifications.seen.${user.id}`;
    let seen = readSeen(store);
    let timer = null;
    let running = false;
    let again = false;                          // asked again while a request was out: ask once more right after

    async function check() {
        if (running) {
            again = true;
            return;
        }
        clearTimeout(timer);
        timer = null;
        if (document.hidden) return;
        running = true;
        let next = SLOW_MS;
        try {
            const summary = await apiClient.notificationSummary(seen ?? undefined, shownId ?? undefined);
            latestKnown = Number(summary.latestId) || 0;
            if (listOnScreen()) {
                // the open list adds what came (asvsj:notification below): already in sight
                if (latestKnown > (shownId ?? 0)) {
                    shownId = latestKnown;
                    writeLocal(shownStore, shownId);
                }
                setNotificationCount(0);
            } else {
                setNotificationCount(summary.unseen ?? summary.unread);
            }
            if (seen !== null) {
                // oldest first, so the newest notice ends up on top
                summary.fresh.slice().reverse().forEach(announce);
            }
            seen = summary.latestId;
            writeSeen(store, seen);
            if (summary.processing > 0) next = FAST_MS;
        } catch (error) {
            if (error.status === 401) {
                running = false;
                return;                         // signed out (or locked): stop asking
            }
        }
        running = false;
        if (again) {
            again = false;
            check();
        } else if (!document.hidden) {
            timer = setTimeout(check, next);
        }
    }

    document.addEventListener("visibilitychange", () => {
        if (!document.hidden && !timer) check();
    });
    // the list was opened in another tab of this browser: the number goes here too
    window.addEventListener("storage", (event) => {
        if (event.key !== shownStore) return;
        const stored = readLocal(shownStore);
        if (stored === null || stored <= (shownId ?? 0)) return;
        shownId = stored;
        if (shownId >= latestKnown) setNotificationCount(0);
        else check();
    });
    window.addEventListener("asvsj:notification", () => popover.refresh());
    onLive("notification", check);
    onLive("open", check);                          // (re)connected: what came while it was down
    checkNow = check;
    check();
}

// ---------------------------------------------------------------- messages
// The "Tin nhắn" button shows how many conversations have unread messages (requests included), and the tab title starts
// with "(n) ". Asked at once when the live stream announces a change (lib/live.js), every 25 s while the tab is in front
// without the stream (every minute with it) and at once when the tab comes back; never while it is hidden. On
// every page but "Tin nhắn", a message newer than the last one this tab has dealt with pops up as a notice ("Tin nhắn
// mới từ …", never its text). The newest message id the tab has dealt with is kept across pages in sessionStorage; a new
// tab only records it, so messages older than the tab never pop up. The "Tin nhắn" page shows every message itself and
// sets the count (setChatCount): the page after it starts afresh, so nothing seen there pops up again.

const CHAT_MS = 25000;
/** While the live stream is open it announces every change; asking is only a safety net then. */
const CHAT_LIVE_MS = 60000;
/** Coming back to the tab asks at once, but not again within this time (switching tabs back and forth). */
const CHAT_GAP_MS = 5000;
let chatButton = null;
let chatUnread = 0;
let titlePrefix = "";                           // "(3) " as last put in front of the title
let titleWatch = null;

/** Shows this number of conversations with unread messages on the "Tin nhắn" button and as "(n) " in the tab title. */
export function setChatCount(unread) {
    chatUnread = Number.isFinite(unread) && unread > 0 ? Math.floor(unread) : 0;
    applyTitle();
    if (!chatButton) return;
    const count = chatButton.querySelector("[data-chat-count]");
    const label = chatButton.querySelector("[data-chat-label]");
    count.textContent = chatUnread > 99 ? "99+" : String(chatUnread);
    count.hidden = !chatUnread;
    label.textContent = chatUnread ? `Tin nhắn (${chatUnread} cuộc trò chuyện chưa đọc)` : "Tin nhắn";
    chatButton.title = label.textContent;
}

function applyTitle() {
    let base = document.title;
    if (titlePrefix && base.startsWith(titlePrefix)) base = base.slice(titlePrefix.length);
    titlePrefix = chatUnread ? `(${chatUnread > 99 ? "99+" : chatUnread}) ` : "";
    if (document.title !== titlePrefix + base) document.title = titlePrefix + base;
}

/** Pages set their own title after loading (a post, a conversation): the count goes back in front of it. */
function keepTitlePrefix() {
    if (titleWatch || typeof MutationObserver !== "function" || !document.head) return;
    titleWatch = new MutationObserver(() => {
        if (titlePrefix && !document.title.startsWith(titlePrefix)) applyTitle();
    });
    titleWatch.observe(document.head, { childList: true, subtree: true, characterData: true });
}

function watchChats(header, user, onMessagesPage) {
    chatButton = header.querySelector("[data-chat]");
    keepTitlePrefix();
    const store = `asvsj.chat.seen.${user.id}`;
    if (onMessagesPage) {
        forgetSeen(store);
        return;
    }
    let seen = readSeen(store);
    let timer = null;
    let running = false;
    let again = false;                          // announced while a request was out: ask once more right after
    let stopped = false;
    let lastAsked = 0;

    async function check() {
        if (stopped) return;
        if (running) {
            again = true;
            return;
        }
        clearTimeout(timer);
        timer = null;
        if (document.hidden) return;
        running = true;
        lastAsked = Date.now();
        try {
            const counts = await apiClient.chatCounts();
            setChatCount(counts.unread);
            const latest = counts.latest;
            const id = Number(latest?.messageId) || 0;
            if (seen === null) {
                seen = id;                      // a new tab: what is unread now is not news
            } else if (latest && id > seen) {
                showChatNotice(latest);
                seen = id;
            }
            writeSeen(store, seen);
        } catch (error) {
            if (error.status === 401 || error.status === 403) {
                stopped = true;                 // signed out, locked or no longer a Member: stop asking
            }
        }
        running = false;
        if (again && !stopped) {
            again = false;
            check();
        } else if (!stopped && !document.hidden) {
            timer = setTimeout(check, liveOpen() ? CHAT_LIVE_MS : CHAT_MS);
        }
    }

    document.addEventListener("visibilitychange", () => {
        if (stopped) return;
        if (document.hidden) {
            clearTimeout(timer);
            timer = null;
            return;
        }
        const since = Date.now() - lastAsked;
        if (since >= CHAT_GAP_MS) {
            check();
        } else if (!timer && !running) {
            timer = setTimeout(check, CHAT_GAP_MS - since);
        }
    });
    // "đang soạn tin" changes no count; everything else may
    onLive("chat", (event) => {
        if (event?.kind !== "typing") check();
    });
    onLive("open", check);
    check();
}

/** Seconds after the page loads before the push subscription is renewed (the page's own requests go first). */
const PUSH_REFRESH_MS = 4000;

/**
 * Once per tab session, on a browser where this Member turned Web Push on: hands the current subscription to the server
 * again (enablePush asks nothing when the permission is already granted). Push services replace subscriptions now and
 * then and sw.js does not handle "pushsubscriptionchange", so without this the server would keep pushing to a dead one.
 * Skipped while the member-wide switch is off, because enablePush would turn it back on. Errors are ignored.
 */
function refreshPushSoon(user) {
    const store = `asvsj.push.refreshed.${user.id}`;
    try {
        if (sessionStorage.getItem(store)) return;
        sessionStorage.setItem(store, "1");           // set first: a failure is not tried again on every page
    } catch {
        return;                                     // storage blocked: not on every page load either
    }
    if (!globalThis.isSecureContext || !("serviceWorker" in navigator)) return;
    setTimeout(async () => {
        try {
            const push = await import("../lib/push.js");
            if (!push.pushSupported() || (await push.pushState()) !== "on") return;
            if ((await apiClient.chatNotifySettings())?.pushEnabled !== true) return;
            await push.enablePush();
        } catch {
            // offline, push service down, signed out: the next tab session tries again
        }
    }, PUSH_REFRESH_MS);
}

/** "Tin nhắn mới từ Lan" / "Lan muốn nhắn tin với bạn." with "Xem"; a newer one of the same conversation replaces it. */
function showChatNotice(latest) {
    const name = latest.peerName || "một thành viên";
    const conversation = Number(latest.conversationId);
    const box = noticeBox();
    box.querySelectorAll(`[data-chat-notice="${conversation}"]`).forEach((old) => old.remove());
    const notice = document.createElement("div");
    notice.className = "site-notice chat";
    notice.dataset.chatNotice = String(conversation);
    // brand colour instead of the green of a scan result (site.css has no rule for chat notices)
    notice.style.borderLeftColor = "var(--brand)";
    notice.innerHTML = `${ic(latest.request ? "person_add" : "chat")}
        <div class="site-notice-txt"><p>${esc(latest.request ? `${name} muốn nhắn tin với bạn.` : `Tin nhắn mới từ ${name}`)}</p>
            <a class="link" href="/messages/${esc(conversation)}">Xem</a></div>
        <button class="site-notice-x" type="button" title="Đóng">${ic("close")}<span class="sr-only">Đóng</span></button>`;
    notice.querySelector(".ic").style.color = "var(--brand)";
    addNotice(box, notice);
}

function announce(notification) {
    window.dispatchEvent(new CustomEvent("asvsj:notification", { detail: notification }));
    if (NOTICE_TYPES[notification.type]) showNotice(notification);
}

function noticeBox() {
    let box = document.querySelector(".site-notices");
    if (!box) {
        box = document.createElement("div");
        box.className = "site-notices";
        box.setAttribute("role", "status");
        box.setAttribute("aria-live", "polite");
        document.body.append(box);
    }
    return box;
}

function showNotice(notification) {
    const [icon, kind] = NOTICE_TYPES[notification.type];
    const box = noticeBox();
    const notice = document.createElement("div");
    notice.className = `site-notice ${kind}`;
    notice.innerHTML = `${ic(icon)}
        <div class="site-notice-txt"><p>${esc(notification.content)}</p>
            ${notification.link ? `<a class="link" href="${esc(notification.link)}">Xem</a>` : ""}</div>
        <button class="site-notice-x" type="button" title="Đóng">${ic("close")}<span class="sr-only">Đóng</span></button>`;
    addNotice(box, notice);
}

/**
 * A short notice of the page itself in the same box (e.g. "Xong nhiệm vụ “Nghe câu tiếng Nhật hôm nay” · +10 xu." on
 * the Home), green by default; it closes by itself like the others.
 */
export function showSiteNotice(text, icon = "check_circle", kind = "ok") {
    const notice = document.createElement("div");
    notice.className = `site-notice ${kind}`;
    notice.innerHTML = `${ic(icon)}
        <div class="site-notice-txt"><p>${esc(text)}</p></div>
        <button class="site-notice-x" type="button" title="Đóng">${ic("close")}<span class="sr-only">Đóng</span></button>`;
    addNotice(noticeBox(), notice);
}

/** Newest on top, at most NOTICES_MAX, each closes by itself after NOTICE_MS. */
function addNotice(box, notice) {
    notice.querySelector(".site-notice-x").addEventListener("click", () => notice.remove());
    box.prepend(notice);
    [...box.children].slice(NOTICES_MAX).forEach((old) => old.remove());
    setTimeout(() => notice.remove(), NOTICE_MS);
}

function forgetSeen(store) {
    try {
        sessionStorage.removeItem(store);
    } catch {
        // storage blocked
    }
}

function readSeen(store) {
    try {
        const value = Number.parseInt(sessionStorage.getItem(store) ?? "", 10);
        return Number.isInteger(value) && value >= 0 ? value : null;
    } catch {
        return null;                            // storage blocked: this page only
    }
}

function writeSeen(store, id) {
    try {
        sessionStorage.setItem(store, String(id));
    } catch {
        // storage blocked
    }
}

function readLocal(store) {
    try {
        const value = Number.parseInt(localStorage.getItem(store) ?? "", 10);
        return Number.isInteger(value) && value >= 0 ? value : null;
    } catch {
        return null;                            // storage blocked: the bell counts every unread one
    }
}

function writeLocal(store, id) {
    try {
        localStorage.setItem(store, String(id));
    } catch {
        // storage blocked
    }
}
