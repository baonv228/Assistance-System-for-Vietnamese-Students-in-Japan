// Facebook-like cards of the Blog list (kind POST) and the Hỏi-Đáp list (kind QA): the author with avatar, tags and
// time on top, the title and excerpt with "Xem thêm", topics and places, the photo grid (lib/post-media.js), the
// counts, then "Thích", "Bình luận" / "Trả lời" and "Chia sẻ". "Xem thêm" shows the whole text in the card itself, as
// on Facebook (the title still opens the post page). "Thích" works in place for Members (not on their own post, which
// the server refuses); a guest goes to sign in and comes back to the list; staff accounts cannot like. The "…" button at
// the top right (lib/post-menu.js) holds "Lưu bài viết" / "Bỏ lưu bài viết" and "Báo cáo bài viết", in place too.
import { apiClient } from "../api/client.js";
import { touchOnly } from "./device.js";
import { openPostMenu, postMenuButton, postMenuItems, reportPostDialog } from "./post-menu.js";
import { bindMediaGrids, mediaGrid } from "./post-media.js";
import { ratingScore } from "./rating.js";
import { richText } from "./rich-text.js";
import { avatar, esc, fullDate, ic, loginUrl, placeChip, tagChips, timeAgo } from "./ui.js";

const KINDS = {
    POST: {
        path: "/blog", get: (id) => apiClient.blog(id), like: (id, on) => apiClient.likeBlog(id, on), word: "bài viết",
        save: (id, on) => apiClient.saveBlog(id, on), report: (id, body) => apiClient.reportBlog(id, body),
        replies: (p) => p.commentCount, repliesWord: "bình luận", reply: "Bình luận", replyIcon: "chat_bubble",
        processing: "Chỉ bạn thấy bài này cho đến khi kiểm duyệt xong"
    },
    QA: {
        path: "/qa", get: (id) => apiClient.question(id), like: (id, on) => apiClient.likeQuestion(id, on), word: "câu hỏi",
        save: (id, on) => apiClient.saveQuestion(id, on), report: (id, body) => apiClient.reportQuestion(id, body),
        replies: (p) => p.answerCount, repliesWord: "câu trả lời", reply: "Trả lời", replyIcon: "rate_review",
        processing: "Chỉ bạn thấy câu hỏi này cho đến khi kiểm duyệt xong"
    }
};

const NO_RIGHT = "Tài khoản của bạn không thực hiện được thao tác này.";

const number = (n) => n.toLocaleString("vi-VN");

/**
 * One card. `user` is the signed-in user from the header (null for a guest). Options, for pages other than the lists
 * ("Dành cho bạn" of the Home and /for-you): `top` = HTML drawn above the author (why the post was chosen),
 * `topicHref(topic)` = topics as links to that address instead of filter buttons of the list, `mark(text)` = the title
 * and excerpt as escaped HTML with the searched text marked (default: plain escaped text; give `bindFeedCards` the
 * same one for the whole text of "Xem thêm").
 * A post without the card's parts (a server not restarted since they were added answers "Dành cho bạn" with only
 * `authorName` and `topicName`) still draws: the author's name without a link, the topic without a link, no photos.
 */
export function feedCard(p, kind, user, { top = "", topicHref = null, mark = esc } = {}) {
    const k = KINDS[kind];
    const href = `${k.path}/${p.id}`;
    const a = p.author ?? { id: null, displayName: p.authorName ?? "", avatarUrl: null, tags: [] };
    const profile = a.id == null ? null : `/users/${encodeURIComponent(a.id)}`;
    const topics = p.topics ?? (p.topicName ? [{ id: null, name: p.topicName }] : []);
    const flags = [
        p.pinned ? `<span class="badge">${ic("keep")}Đã ghim</span>` : "",
        kind === "QA" && p.solved ? `<span class="badge ok">${ic("check_circle")}Đã giải quyết</span>` : "",
        kind === "QA" && !p.solved && p.unanswered ? `<span class="badge lan">${ic("hourglass_empty")}Chưa ai trả lời</span>` : "",
        p.status === "PROCESSING" ? `<span class="badge warn" title="${esc(k.processing)}">${ic("hourglass_top")}Đang kiểm duyệt</span>` : ""
    ].join("");
    const tags = topics.map((t) => {
        if (t.id == null) return `<span class="badge topic">${esc(t.name)}</span>`;
        return topicHref
            ? `<a class="badge topic" href="${esc(topicHref(t))}" title="Xem các bài thuộc chủ đề này">${esc(t.name)}</a>`
            : `<button class="badge topic" type="button" data-topic="${esc(t.id)}" title="Lọc theo chủ đề này">${esc(t.name)}</button>`;
    }).join("") + (p.places ?? []).map(placeChip).join("");
    const menu = menuButton(p, k, user);
    // The community's score sits in the top right corner, last before "…" (questions are not rated); it stays with the
    // flags, so on a narrow phone a pinned post moves both to the next line together, still on the right
    const side = flags + (kind === "POST" ? ratingScore(p.rating, `${href}#rating`) : "");
    return `
        <article class="card fbp${p.status === "PROCESSING" ? " processing" : ""}" data-post="${esc(p.id)}" aria-labelledby="fbp-t-${esc(p.id)}">
            ${top ? `<div class="fbp-top">${top}</div>` : ""}
            <header class="fbp-head${menu ? " has-menu" : ""}">
                ${profile ? `<a class="fbp-avatar" href="${profile}" tabindex="-1" aria-hidden="true">${avatar(a)}</a>`
                    : `<span class="fbp-avatar" aria-hidden="true">${avatar(a)}</span>`}
                <div class="fbp-who">
                    <div class="fbp-name">${profile ? `<a href="${profile}">${esc(a.displayName)}</a>` : `<b>${esc(a.displayName)}</b>`}${tagChips(a.tags)}</div>
                    <div class="fbp-sub">
                        <a href="${href}" title="${esc(fullDate(p.createdAt))}"><time datetime="${esc(p.createdAt)}">${timeAgo(p.createdAt)}</time></a>
                        <span aria-hidden="true">·</span>
                        <span title="${p.status === "PROCESSING" ? esc(k.processing) : "Công khai"}">${ic(p.status === "PROCESSING" ? "lock" : "public")}<span class="sr-only">${p.status === "PROCESSING" ? "Chỉ mình bạn" : "Công khai"}</span></span>
                    </div>
                </div>
                ${side ? `<div class="fbp-flags">${side}</div>` : ""}
                ${menu}
            </header>
            <div class="fbp-text">
                <h3 class="fbp-title" id="fbp-t-${esc(p.id)}"><a href="${href}">${mark(p.title ?? "")}</a></h3>
                ${bodyHtml(p, mark)}
            </div>
            ${tags ? `<div class="row tags fbp-tags">${tags}</div>` : ""}
            ${mediaGrid(p.media ?? [])}
            ${countsHtml(p, kind)}
            ${actionsHtml(p, kind, user)}
        </article>`;
}

/**
 * The text under the title: the list's excerpt, with "Xem thêm" when the server cut it (it then ends with "…"), or,
 * once "Xem thêm" read the whole text into the post's data (`content`, shown while `expanded`), all of it as on the
 * post page (paragraphs, line breaks, links) with "Ẩn bớt". Nothing without an excerpt (a question with no description).
 */
function bodyHtml(p, mark) {
    if (!p.excerpt) return "";
    const id = `fbp-b-${esc(p.id)}`;
    if (p.expanded && typeof p.content === "string") {
        return `<div class="fbp-body expanded" id="${id}">
                <div class="fbp-full" tabindex="-1">${richText(p.content, mark)}</div>
                <button class="fbp-more" type="button" data-fbp="less" aria-expanded="true" aria-controls="${id}">Ẩn bớt</button>
            </div>`;
    }
    const more = p.excerpt.endsWith("…")
        ? ` <button class="fbp-more" type="button" data-fbp="more" aria-expanded="false" aria-controls="${id}">Xem thêm</button>`
        : "";
    return `<div class="fbp-body" id="${id}"><p class="fbp-excerpt">${mark(p.excerpt)}${more}</p></div>`;
}

/** Grey placeholders of `n` cards while the list loads. */
export const feedSkeleton = (n) => Array.from({ length: n }, () => `
    <div class="card fbp-skel" aria-hidden="true">
        <div class="sk-head"><span class="sk-avatar"></span><span class="sk-lines"><span></span><span></span></span></div>
        <span class="sk-line"></span><span class="sk-line short"></span><span class="sk-media"></span>
    </div>`).join("") + `<span class="sr-only">Đang tải…</span>`;

/**
 * "♥ 12 · 3 bình luận"; hidden while there is nothing to count (shown again after a like). The community's stars are
 * not here but in the top right corner of the card (lib/rating.js ratingScore).
 */
function countsHtml(p, kind) {
    const k = KINDS[kind];
    const likes = Number(p.likeCount) || 0;
    const replies = Number(k.replies(p)) || 0;
    return `<div class="fbp-counts"${likes || replies ? "" : " hidden"}>
        <span class="fbp-likes">${likes ? `<span class="fbp-heart" aria-hidden="true">${ic("favorite")}</span>${number(likes)}<span class="sr-only"> lượt thích</span>` : ""}</span>
        ${replies ? `<a class="fbp-replies${kind === "QA" && p.solved ? " solved" : ""}" href="${k.path}/${p.id}#comments">${number(replies)} ${k.repliesWord}</a>` : ""}
    </div>`;
}

/**
 * "…" of a published card. Who looks (guest, Member, staff) and whether it is their own post do not change while the
 * page is open, so they ride on the button; whether it is saved is read from the post's data when the menu opens.
 */
function menuButton(p, k, user) {
    if (p.status !== "PUBLISHED") return "";
    const own = Boolean(user) && p.author?.id != null && user.id === p.author.id;
    return postMenuButton(k.word, { viewer: !user ? "guest" : user.role === "USER" ? "member" : "staff", own: own ? 1 : 0 });
}

/** Nothing while the post waits for its scan (only its author sees it). */
function actionsHtml(p, kind, user) {
    if (p.status !== "PUBLISHED") return "";
    const k = KINDS[kind];
    const own = Boolean(user) && p.author?.id != null && user.id === p.author.id;
    return `<div class="fbp-actions${own ? " two" : ""}">
        ${own ? "" : likeButton(p, user)}
        <a class="fbp-act" href="${k.path}/${p.id}#reply">${ic(k.replyIcon)}<span>${k.reply}</span></a>
        <button class="fbp-act" type="button" data-fbp="share">${ic("share")}<span>Chia sẻ</span></button>
    </div>`;
}

function likeButton(p, user) {
    const inner = `${ic("favorite")}<span>Thích</span>`;
    if (!user) return `<a class="fbp-act" href="${esc(loginUrl())}" title="Đăng nhập để thích">${inner}</a>`;
    if (user.role !== "USER") return `<button class="fbp-act" type="button" disabled title="${NO_RIGHT}">${inner}</button>`;
    return `<button class="fbp-act${p.liked ? " on" : ""}" type="button" data-fbp="like" aria-pressed="${Boolean(p.liked)}">${inner}</button>`;
}

/**
 * Photo viewer, "Xem thêm" / "Ẩn bớt", "Thích", "Chia sẻ" and the "…" menu (save, report) of the cards inside `root`.
 * `find(id)` returns the card's data (kept by the page), which a like updates (`liked`, `likeCount`), "Lưu" too
 * (`saved`) and "Xem thêm" too (`content`, `expanded`). `notify(text, icon, kind)` shows a short notice (the header's `showSiteNotice`; kind "crit" for an
 * error). `mark(text)`: the page's `mark` of `feedCard`, for the whole text shown by "Xem thêm" (default: escaped).
 */
export function bindFeedCards(root, { kind, find, notify, mark = esc }) {
    const k = KINDS[kind];
    bindMediaGrids(root, (tile) => {
        const p = postOf(tile, find);
        return p ? { media: p.media, title: p.title, href: `${k.path}/${p.id}` } : null;
    });
    root.addEventListener("click", (event) => {
        const menu = event.target.closest("[data-post-menu]");
        if (menu && root.contains(menu)) {
            const p = postOf(menu, find);
            if (p) openMenu(menu, p, kind, notify);
            return;
        }
        const button = event.target.closest("[data-fbp]");
        if (!button || !root.contains(button)) return;
        const p = postOf(button, find);
        if (!p) return;
        const action = button.dataset.fbp;
        if (action === "like") like(button, p, kind, notify);
        else if (action === "share") share(p, k, notify);
        else if (action === "more") showAll(button, p, k, mark, notify);
        else if (action === "less") showLess(button, p, mark);
    });
}

/**
 * "Xem thêm": the whole text in the card, without leaving the page. It is read once from the post page's API (public,
 * so guests too; the same rules decide who may see the post), then kept in the post's data.
 */
async function showAll(button, p, k, mark, notify) {
    if (button.getAttribute("aria-busy") === "true") return;
    const card = button.closest("[data-post]");
    if (typeof p.content !== "string") {
        button.setAttribute("aria-busy", "true");
        button.textContent = "Đang tải…";
        try {
            p.content = String((await k.get(p.id))?.content ?? "");
        } catch (error) {
            notify(error.message || "Không tải được nội dung. Vui lòng thử lại.", "error", "crit");
            button.removeAttribute("aria-busy");
            button.textContent = "Xem thêm";
            return;
        }
    }
    p.expanded = true;
    if (!card.isConnected) return;                  // the list was drawn again meanwhile
    card.querySelector(".fbp-body").outerHTML = bodyHtml(p, mark);
    // Keyboard and screen reader users go on reading from the start of the text; the page does not move
    card.querySelector(".fbp-full")?.focus({ preventScroll: true });
}

/** "Ẩn bớt": back to the excerpt; a card whose top went above the screen (a long text) is brought back into view. */
function showLess(button, p, mark) {
    const card = button.closest("[data-post]");
    p.expanded = false;
    card.querySelector(".fbp-body").outerHTML = bodyHtml(p, mark);
    const headerBottom = document.querySelector(".site-top")?.getBoundingClientRect().bottom ?? 0;
    if (card.getBoundingClientRect().top < Math.max(0, headerBottom)) card.scrollIntoView({ block: "start" });
    card.querySelector('[data-fbp="more"]')?.focus({ preventScroll: true });
}

function postOf(element, find) {
    const card = element.closest("[data-post]");
    return card ? find(Number(card.dataset.post)) : null;
}

async function like(button, p, kind, notify) {
    if (button.disabled) return;
    const card = button.closest("[data-post]");
    button.disabled = true;
    button.setAttribute("aria-busy", "true");
    try {
        const state = await KINDS[kind].like(p.id, !p.liked);
        p.liked = state.active;
        p.likeCount = state.count;
        if (card.isConnected) {
            button.classList.toggle("on", p.liked);
            button.setAttribute("aria-pressed", String(p.liked));
            card.querySelector(".fbp-counts").outerHTML = countsHtml(p, kind);
        }
    } catch (error) {
        if (error.status === 401) {
            location.href = loginUrl();             // the session ended: sign in and come back to this list
            return;
        }
        notify(error.message || "Không thực hiện được. Vui lòng thử lại.", "error", "crit");
    } finally {
        button.disabled = false;
        button.removeAttribute("aria-busy");
    }
}

/** The "…" menu of one card: save or unsave in place, or report through the dialog. */
function openMenu(button, p, kind, notify) {
    const k = KINDS[kind];
    const viewer = button.dataset.viewer;
    const items = postMenuItems({ word: k.word, signedIn: viewer !== "guest", own: button.dataset.own === "1",
        saved: Boolean(p.saved), published: true, canInteract: viewer === "member" });
    openPostMenu(button, items, k.word, (act) => {
        if (act === "save") save(button, p, k, notify);
        else if (act === "report") report(button, p, k, notify);
    });
}

async function save(button, p, k, notify) {
    if (button.getAttribute("aria-busy") === "true") return;
    button.setAttribute("aria-busy", "true");
    try {
        const state = await k.save(p.id, !p.saved);
        p.saved = Boolean(state?.saved);
        notify(p.saved ? `Đã lưu ${k.word}. Xem lại ở Tôi → Đã lưu.` : `Đã bỏ lưu ${k.word}.`,
            p.saved ? "bookmark_added" : "bookmark_remove");
    } catch (error) {
        if (error.status === 401) {
            location.href = loginUrl();             // the session ended: sign in and come back to this list
            return;
        }
        notify(error.message || "Không thực hiện được. Vui lòng thử lại.", "error", "crit");
    } finally {
        button.removeAttribute("aria-busy");
    }
}

/** The report reasons (Lừa đảo, Sai sự thật…) are those of the post page's API, read once for the whole page. */
let reasonsOnce = null;

async function report(button, p, k, notify) {
    if (button.getAttribute("aria-busy") === "true") return;
    button.setAttribute("aria-busy", "true");
    let reasons;
    try {
        reasonsOnce ??= k.get(p.id).then((detail) => detail.reportReasons ?? []);
        reasons = await reasonsOnce;
    } catch (error) {
        reasonsOnce = null;                         // try again next time
        notify(error.message || "Không tải được dữ liệu. Vui lòng thử lại.", "error", "crit");
        return;
    } finally {
        button.removeAttribute("aria-busy");
    }
    if (!reasons.length) {
        reasonsOnce = null;
        notify("Không tải được dữ liệu. Vui lòng thử lại.", "error", "crit");
        return;
    }
    if (await reportPostDialog({ word: k.word, reasons, send: (body) => k.report(p.id, body) })) {
        notify("Cảm ơn bạn. Báo cáo đã được gửi.", "flag");                       // MSG38
    }
}

/** Phones: the share sheet. Elsewhere (or when it is not there): the link is copied. */
async function share(p, k, notify) {
    const url = new URL(`${k.path}/${p.id}`, location.origin).href;
    if (touchOnly() && navigator.share) {
        try {
            await navigator.share({ title: p.title, url });
            return;
        } catch (error) {
            if (error?.name === "AbortError") return;      // closed by the user
        }
    }
    try {
        await navigator.clipboard.writeText(url);
        notify(`Đã sao chép liên kết ${k.word}.`, "link");
    } catch {
        notify(`Không sao chép được. Liên kết ${k.word}: ${url}`, "link", "crit");
    }
}
