// Post Detail (UC-10 View Blog Details): the post, its author, media and comment tree, with the actions the
// viewer may take. Guests can read; every action that writes data sends them to sign in first.
import { apiClient } from "../api/client.js";
import { mountSiteHeader } from "../components/site-header.js";
import { commentOrderButton, openCommentOrderMenu, RELEVANT, sortComments } from "../lib/comment-order.js";
import { commentHold, hasHeldComment, heldLabel, heldNote, heldToast, heldWordIn, noticeTime } from "../lib/held-view.js";
import { loadLeaflet, OSM_CREDIT, OSM_TILES } from "../lib/map.js";
import { closePostMenu, openMenu, openPostMenu, postMenuButton, postMenuItems } from "../lib/post-menu.js";
import { commentStarsButton, commentStarsMenuHtml, commentStarsSummary, countCommentStars, countMatches,
    filterCommentTree, starsFromMenu } from "../lib/star-filter.js";
import { bindMediaGrids, mediaGrid } from "../lib/post-media.js";
import { bindStarHints, commentRatingPicker, commentRatingStat, commentTarget, createLatestGate, formatAverage, levelClass,
    levelText, ratingPanel, ratingShown, rateTitle } from "../lib/rating.js";
import { richText } from "../lib/rich-text.js";
import { avatar, esc, fullDate, googleDirectionsUrl, ic, loginUrl, osmUrl, placeChip, tagChips, timeAgo } from "../lib/ui.js";

// Shared by two pages, which set <body data-kind="…">: pages/blog-detail.html (POST, Blog) and
// pages/qa-detail.html (QA, Hỏi-Đáp). Each kind has its own endpoints; comment actions are shared.
const QUESTION = document.body.dataset.kind === "QA";
const ROUTES = {
    list: QUESTION ? "/qa" : "/blog",
    listName: QUESTION ? "Hỏi-Đáp" : "Blog",
    topic: (id) => `${QUESTION ? "/qa" : "/blog"}?topics=${id}`,
    profile: (id) => `/users/${id}`,
    message: (userId) => `/messages?to=${userId}`,
    edit: (id) => `${QUESTION ? "/qa" : "/blog"}/${id}/edit`,
    login: loginUrl                     // back to this post after signing in
};
const API = QUESTION ? {
    get: apiClient.question, like: apiClient.likeQuestion, save: apiClient.saveQuestion,
    remove: apiClient.deleteQuestion, report: apiClient.reportQuestion, comment: apiClient.answerQuestion
} : {
    get: apiClient.blog, like: apiClient.likeBlog, save: apiClient.saveBlog,
    remove: apiClient.deleteBlog, report: apiClient.reportBlog, comment: apiClient.commentBlog
};
const WORD = QUESTION ? "câu hỏi" : "bài viết";

const MSG = {
    MSG19: "Không tìm thấy nội dung bạn yêu cầu. Bài viết có thể đã bị gỡ hoặc đã bị xóa.",
    MSG17: "Không tải được dữ liệu. Vui lòng thử lại.",
    MSG14: "Đã có lỗi xảy ra. Vui lòng thử lại sau.",
    MSG40: "Hãy chọn lý do báo cáo.",
    MSG16_POST: QUESTION
        ? "Bạn có chắc muốn xóa câu hỏi này? Các câu trả lời cũng bị xóa, và điểm câu hỏi đã nhận sẽ bị thu lại."
        : "Bạn có chắc muốn xóa bài viết này? Bình luận của bài cũng bị xóa, và điểm bài đã nhận sẽ bị thu lại.",
    MSG16_COMMENT: "Bạn có chắc muốn xóa bình luận này?"
};
const STATUS_NOTE = {
    PROCESSING: ["hourglass_top", "warn", "Ảnh hoặc video của bài đang được quét. Trong lúc này chỉ bạn thấy bài."],
    HIDDEN: ["visibility_off", "crit", "Bài đang tạm ẩn vì có nhiều báo cáo, chờ Moderator xem xét."],
    REJECTED: ["block", "crit", "Bài chưa được đăng vì chưa hợp với Quy tắc cộng đồng. Lý do có trong thông báo gửi cho bạn; bạn có thể sửa rồi gửi lại."]
};
const COMMENT_MAX = 2000;
const MAX_INDENT = 3;
/** Statuses the author can still edit (BlogWriteService.EDITABLE); a HIDDEN post cannot be opened in the editor. */
const EDITABLE = ["PUBLISHED", "PROCESSING", "REJECTED"];

const content = document.querySelector("#content");
const toastBox = document.querySelector("#toast");
// Address /blog/{id} or /qa/{id} (old ?id= links are moved there by the server)
const blogId = Number.parseInt(location.pathname.split("/").pop(), 10);

let user = null;            // signed-in user or null
let post = null;            // last BlogDetail from the API
let replyTo = null;         // comment id whose reply box is open
let editing = null;         // { id, draft }: the one comment being edited in place (Update Comment / Answer)
let ratingOpen = null;      // comment id whose row of stars ("Đánh giá") is open
let reportTarget = null;    // { kind: "blog" | "comment", id }
let commentOrder = RELEVANT; // "Phù hợp nhất" (the server's order) or "Mới nhất" (lib/comment-order.js), while the page is open
let commentStars = null;    // "Số sao": null = every comment, else 1–5 (lib/star-filter.js), while the page is open
const heldWords = new Map(); // comment id → the suspicious word its last save was held for (named by the answer only)

// ---------------------------------------------------------------- drafts
// What the user is typing in the comment box and in each reply box, so that redrawing the page (a like, the map, a
// reply box, an edit…) never throws it away. Once a call has answered 401 (session ended, or signed out in another
// tab) they are also kept in this tab's sessionStorage, so the trip to the sign-in page and back (?next=) brings them
// back, together with the open reply or edit box.

const drafts = new Map();   // "new" (the comment / answer box) or the parent comment id → text
let signedOut = false;
const DRAFT_STORE = `asvsj.commentDrafts.${blogId}`;
const draftKey = (parentId) => (parentId ? String(parentId) : "new");

function stashDrafts() {
    signedOut = true;
    try {
        sessionStorage.setItem(DRAFT_STORE, JSON.stringify({ drafts: [...drafts], replyTo, editing }));
    } catch {
        // storage blocked: the text stays on this page only
    }
}

function forgetStash() {
    signedOut = false;
    try {
        sessionStorage.removeItem(DRAFT_STORE);
    } catch {
        // storage blocked
    }
}

/** Signed in again: the drafts kept for this post (once). */
function restoreDrafts() {
    let saved = null;
    try {
        saved = JSON.parse(sessionStorage.getItem(DRAFT_STORE) || "null");
        sessionStorage.removeItem(DRAFT_STORE);
    } catch {
        saved = null;
    }
    if (!saved || typeof saved !== "object") return;
    (Array.isArray(saved.drafts) ? saved.drafts : []).forEach((entry) => {
        if (Array.isArray(entry) && typeof entry[1] === "string" && entry[1]) drafts.set(String(entry[0]), entry[1]);
    });
    if (Number.isInteger(saved.replyTo)) replyTo = saved.replyTo;
    if (saved.editing && Number.isInteger(saved.editing.id)) {
        editing = { id: saved.editing.id, draft: typeof saved.editing.draft === "string" ? saved.editing.draft : null };
    }
}

/** The 401 message under a form: a link to sign in that comes back here; what was typed in the comment boxes stays. */
function signedOutHtml(report = false) {
    return `Phiên đăng nhập đã hết. <a class="link" href="${esc(ROUTES.login())}">Đăng nhập</a> lại rồi gửi `
        + (report ? "báo cáo lần nữa." : "lần nữa; nội dung bạn đang viết vẫn được giữ.");
}

// ---------------------------------------------------------------- loading

async function load() {
    if (!Number.isInteger(blogId) || blogId <= 0) {
        renderState("error", MSG.MSG19, `<a class="btn sm" href="${ROUTES.list}">Về ${ROUTES.listName}</a>`);
        return;
    }
    try {
        render(await API.get(blogId));
    } catch (error) {
        if (error.status === 404 && await openOtherKind()) {
            return;
        }
        if (error.status === 404) {
            renderState("empty", MSG.MSG19, `<a class="btn sm" href="${ROUTES.list}">Về ${ROUTES.listName}</a>`);
        } else {
            renderState("error", MSG.MSG17, `<button class="btn sm" type="button" data-retry>${ic("refresh")}Thử lại</button>`);
        }
    }
}

/**
 * Reads the post again behind what the member is doing: nothing changes when it cannot be read, and a box being typed
 * in keeps its text (drafts, `editing`), the focus and the place of the cursor.
 */
async function reloadQuietly() {
    let data;
    try {
        data = await API.get(blogId);
    } catch {
        return;
    }
    const box = document.activeElement?.closest?.(".comment-form textarea");
    const typing = box && { edit: box.form.dataset.edit, id: box.id, start: box.selectionStart, end: box.selectionEnd };
    render(data);
    const again = typing && content.querySelector(typing.edit ? `[data-edit="${typing.edit}"] textarea` : `#${typing.id}`);
    if (again) {
        again.focus({ preventScroll: true });
        again.setSelectionRange(typing.start, typing.end);
    }
}

/**
 * Questions used to open on the Blog detail page, so old bookmarks and shared links point there. When the id belongs to
 * the other kind, move to that page (keeping the query string) instead of showing "not found".
 */
async function openOtherKind() {
    try {
        await (QUESTION ? apiClient.blog(blogId) : apiClient.question(blogId));
    } catch {
        return false;
    }
    location.replace(`${QUESTION ? "/blog" : "/qa"}/${blogId}${location.search}${location.hash}`);
    return true;
}

function renderState(kind, message, action) {
    document.title = `${QUESTION ? "Câu hỏi" : "Bài viết"} – Senpai ơi`;
    content.innerHTML = `<div class="state ${kind}" role="${kind === "error" ? "alert" : "status"}">
        ${ic(kind === "error" ? "cloud_off" : "search_off", "big")}<p>${esc(message)}</p>${action}</div>`;
}

// ---------------------------------------------------------------- post

function render(data) {
    closePostMenu();                                // its "…" button is drawn again
    post = data;
    document.title = `${data.title} – Senpai ơi`;
    const question = data.type === "QA";
    const v = data.viewer;
    const status = data.held && data.status === "PROCESSING"       // waits for approval (its files are scanned first)
        ? [STATUS_NOTE.PROCESSING[0], "warn", heldNote(data.type, data.held)] : STATUS_NOTE[data.status];
    content.innerHTML = `
        <article class="card post-full">
            ${status ? `<div class="alert ${status[1] === "crit" ? "error" : "warnbox"}">${ic(status[0])} ${esc(status[2])}</div>` : ""}
            <div class="row meta">
                <span class="badge ${question ? "lan" : "br"}">${ic(question ? "help" : "article")}${question ? "Hỏi đáp" : "Bài viết"}</span>
                ${heldLabel(data) ? `<span class="badge warn">${ic("hourglass_top")}${heldLabel(data)}</span>` : ""}
                ${question && data.bestCommentId ? `<span class="badge ok">${ic("check_circle")}Đã giải quyết</span>` : ""}
                ${question && !data.bestCommentId && data.status === "PUBLISHED" ? `<span class="badge">${ic("contact_support")}Câu hỏi chờ trả lời</span>` : ""}
                ${data.pinned ? `<span class="badge">${ic("keep")}Đã ghim</span>` : ""}
                ${question ? "" : `<span class="rating-slot">${ratingBadge(data)}</span>`}
                ${menuItems(data).length ? postMenuButton(WORD, { act: "post-menu" }) : ""}
            </div>
            <h1>${esc(data.title)}</h1>
            <div class="row byline">
                ${authorHtml(data.author)}
                <span class="note">·</span>
                <time class="note" datetime="${esc(data.createdAt)}" title="${esc(fullDate(data.createdAt))}">${timeAgo(data.createdAt)}</time>
                ${data.edited ? `<span class="note">· đã sửa</span>` : ""}
                ${v.author ? "" : messageButton(data.author, true)}
            </div>
            ${data.topics.length || data.places.length ? `<div class="row tags">
                ${data.topics.map((t) => `<a class="badge topic" href="${ROUTES.topic(t.id)}">${esc(t.name)}</a>`).join("")}
                ${data.places.map(placeChip).join("")}
            </div>` : ""}
            <div class="post-body">${richText(data.content)}</div>
            ${mediaGrid(data.media)}
            ${placeMapHtml(data.places)}
            ${postRatingHtml(data)}
            <div class="row actions-bar">${postActions(data)}</div>
        </article>
        <section class="card comments" id="comments" aria-labelledby="comments-title">
            <h2 id="comments-title">${question ? "Câu trả lời" : "Bình luận"} <span class="note">(${data.commentCount})</span></h2>
            ${commentForm(null)}
            <div class="comment-thread">${commentThreadHtml(data)}</div>
        </section>`;
    mountPlaceMap(data.places);
}

/**
 * The comments (answers) in the order the reader chose, with "Phù hợp nhất ▾" / "Mới nhất ▾" above them once there are
 * two top-level ones to order, and "Số sao ▾" once one of them (at any depth) has an average shown: the list then
 * keeps the comments whose average rounds to that many stars, plus the comments above a matching reply as context
 * (lib/star-filter.js filterCommentTree).
 */
function commentThreadHtml(data) {
    const question = data.type === "QA";
    if (!data.comments.length) {
        return `<p class="note empty-comments">${question ? "Chưa có câu trả lời. Bạn biết câu trả lời thì chia sẻ nhé." : "Chưa có bình luận nào."}</p>`;
    }
    const tools = [];
    if (data.comments.length > 1) tools.push(commentOrderButton(commentOrder, question));
    if (commentStars !== null || countCommentStars(data.comments).some((n) => n > 0)) {
        tools.push(commentStarsButton(commentStars, question));
    }
    const tree = filterCommentTree(sortComments(data.comments, commentOrder), commentStars);
    return `${tools.length ? `<div class="row comment-order">${tools.join("")}</div>` : ""}
        ${commentStarsSummary(commentStars, countMatches(tree), question)}
        ${tree.length ? `<ol class="comment-list">${tree.map((c) => commentHtml(c, 0)).join("")}</ol>` : ""}`;
}

/** Redraws the list only (as {@link setCommentOrder}) and gives the focus to the control named by `act`. */
function redrawCommentThread(act) {
    const thread = content.querySelector(".comment-thread");
    if (!thread || !post) return;
    thread.innerHTML = commentThreadHtml(post);
    thread.querySelector(`[data-act="${act}"]`)?.focus();
}

/**
 * Another order chosen: only the list is drawn again (the post, its video or map and the comment box stay as they are;
 * reply and edit boxes keep their text through `drafts` / `editing`), and the focus returns to the button.
 */
function setCommentOrder(order) {
    if (order === commentOrder) return;
    commentOrder = order;
    redrawCommentThread("comment-order");
}

/** Another number of stars chosen (null = "Tất cả"): the list is drawn again the same way. */
function setCommentStars(stars) {
    if (stars === commentStars) return;
    commentStars = stars;
    redrawCommentThread("comment-stars");
}

// ---------------------------------------------------------------- rating ("Đánh giá từ cộng đồng", lib/rating.js)
// Posts have the block and the badge; questions have neither (they are not rated), but their answers, comments and
// replies keep their stars. One rating request per item at a time (RT-03): while it runs, that item's stars and
// "Bỏ đánh giá" are aria-disabled and ignored (also in any redraw meanwhile, which reads `rateGate`), and only the
// newest answer is drawn.

const rateGate = createLatestGate();
const POST_KEY = "post";
const commentKey = (id) => `comment:${id}`;

/** "★ 4,3 · Cộng đồng đánh giá cao" at the top of a post once the average shows; it jumps to the rating block. */
function ratingBadge(data) {
    if (data.type === "QA" || !ratingShown(data.rating)) return "";
    const r = data.rating;
    return `<a class="badge rating-badge ${levelClass(r)}" href="#rating">${ic("star")}${formatAverage(r.average)}
        <span class="rb-sep" aria-hidden="true">·</span>${esc(levelText(r))}</a>`;
}

/** The rating block of a published post (none for a question, nor for a post still scanned, hidden or rejected). */
function postRatingHtml(data) {
    if (data.type === "QA" || data.status !== "PUBLISHED") return "";
    const v = data.viewer;
    const viewer = !user ? "guest" : v.author ? "own" : v.canInteract ? "member" : "staff";
    return ratingPanel(data.rating, { viewer, loginHref: ROUTES.login(), busy: rateGate.busy(POST_KEY),
        reportAct: "report-post" });
}

/** Redraws the rating block and the badge in place; nothing when the page no longer shows the block. */
function refreshPostRating() {
    const box = content.querySelector("#rating");
    if (!box) return;
    box.outerHTML = postRatingHtml(post);
    const slot = content.querySelector(".post-full .rating-slot");
    if (slot) slot.innerHTML = ratingBadge(post);
}

/**
 * Marks the stars and "Bỏ đánh giá" of a rating box already drawn as unavailable while its request runs (redraws mark
 * them from `rateGate`, and draw them available again once it ended). aria-disabled, not disabled: the pressed star
 * keeps the focus and screen readers keep their place; the handlers ignore them while the item is busy.
 */
function lockStars(box) {
    if (!box) return;
    box.classList.add("busy");
    box.querySelectorAll('.star-btn, [data-act^="unrate"]').forEach((b) => b.setAttribute("aria-disabled", "true"));
    box.querySelector(".star-input")?.setAttribute("aria-busy", "true");
}

/** The gate key of the item a star (or "Bỏ đánh giá") belongs to: a comment's row, else the post's block. */
function rateKeyOf(element) {
    const row = element.closest(".comment-rate");
    return row ? commentKey(Number(row.closest("[data-id]")?.dataset.id)) : POST_KEY;
}

/**
 * Once a rating request answered, the focus goes back into its item (`node`) only when it is still there or nowhere:
 * never taken from a box the user went on to meanwhile.
 */
function mayRefocus(node) {
    const now = document.activeElement;
    return !now || now === document.body || Boolean(node?.contains(now));
}

/** True when the focus is nowhere: the focused control was just redrawn away, or the user clicked outside any. */
function focusLost() {
    const now = document.activeElement;
    return !now || now === document.body;
}

/** Gives (1–5) or removes (null) the member's stars of the post. */
async function ratePost(stars) {
    if (rateGate.busy(POST_KEY)) return;                    // one request at a time; the stars wait meanwhile
    const token = rateGate.begin(POST_KEY);
    lockStars(content.querySelector("#rating .star-box"));
    const state = await guarded(() => apiClient.rateBlog(blogId, stars));
    if (!rateGate.end(POST_KEY, token)) return;             // an older answer: the newest request draws instead
    const refocus = mayRefocus(content.querySelector("#rating"));
    if (state) post.rating = state;
    refreshPostRating();                                    // available again; after an error the rating as it was
    if (refocus) {
        // The chosen star (the first one after "Bỏ đánh giá"); after an error the control that was pressed
        const target = stars != null ? `.star-btn[data-stars="${stars}"]`
            : state ? ".star-btn" : '[data-act="unrate-post"]';
        content.querySelector(`#rating ${target}`)?.focus();
    }
    if (state) toast(stars == null ? "Đã bỏ đánh giá." : `Đã lưu đánh giá ${stars} sao của bạn.`);
}

/**
 * Gives (1–5) or removes (null) the member's stars of a comment, answer or reply. After 1 or 2 stars its row stays open
 * with the hint to report it; otherwise the row closes, as before. A row the member closed meanwhile (or left for
 * another comment's row) is neither opened again nor closed: only the stored rating and the comment's own row of
 * actions ("Đánh giá" / "Bạn: n★", its stars) change.
 */
async function rateComment(commentId, stars) {
    const key = commentKey(commentId);
    if (rateGate.busy(key)) return;
    const token = rateGate.begin(key);
    lockStars(content.querySelector(`#c-${commentId} .comment-rate`));
    const state = await guarded(() => apiClient.rateComment(commentId, stars));
    if (!rateGate.end(key, token)) return;
    if (!content.querySelector(".post-full")) return;       // a 404 reloaded the page and it shows a message now
    if (state) {
        const comment = findComment(post.comments, commentId);
        if (comment) comment.rating = state;
    }
    if (ratingOpen !== commentId) {
        refreshCommentActions(commentId);
        if (state) toast(stars == null ? "Đã bỏ đánh giá." : `Đã lưu đánh giá ${stars} sao của bạn.`);
        return;
    }
    if (state && stars !== 1 && stars !== 2) ratingOpen = null;
    // Only this comment's rows are drawn again (available again; after an error as they were): a reply or comment box
    // the member went on to type in meanwhile keeps its text and the focus.
    refreshCommentRating(commentId);
    if (focusLost()) {                                      // the focus was on a control of the row just redrawn
        let target = '[data-act="open-rate"]';
        if (ratingOpen === commentId) {
            target = stars != null ? `.comment-rate .star-btn[data-stars="${stars}"]` : '.comment-rate [data-act="unrate-comment"]';
        }
        content.querySelector(`#c-${commentId} ${target}`)?.focus();
    }
    if (state) toast(stars == null ? "Đã bỏ đánh giá." : `Đã lưu đánh giá ${stars} sao của bạn.`);
}

function authorHtml(author) {
    return `<a class="author" href="${ROUTES.profile(author.id)}">${avatar(author)}<b>${esc(author.displayName)}</b></a>
        ${tagChips(author.tags)}
        ${author.rankName ? `<span class="badge rank" title="Cấp bậc">${ic("workspace_premium")}${esc(author.rankName)}</span>` : ""}`;
}

/**
 * "Nhắn tin": a private message to the writer, for questions that do not belong in the comments (page /messages).
 * Members only: staff accounts do not chat. Guests see it on the post (it sends them to sign in and on to the
 * conversation), not on every comment.
 */
function messageButton(author, forGuests = false) {
    if (user ? user.role !== "USER" || user.id === author.id : !forGuests) return "";
    const href = user ? ROUTES.message(author.id) : ROUTES.login(ROUTES.message(author.id));
    return `<a class="btn sm ghost" href="${esc(href)}" title="Nhắn tin riêng cho ${esc(author.displayName)}">${ic("chat")}Nhắn tin</a>`;
}

// ---------------------------------------------------------------- places map
// The linked places, each with a link to openstreetmap.org and directions in Google Maps (the app on phones), plus a
// small OpenStreetMap map (Leaflet + OSM tiles, free, no key) hidden until "Hiện bản đồ". Leaflet is loaded only when
// the map is first shown. The map lives in its own element, moved into each new render, so liking or commenting does
// not rebuild it.

const placeMap = { el: null, map: null, key: "", ticket: 0, open: false };

const mappable = (places) => places.filter((p) => p.lat != null && p.lng != null);

function placeMapHtml(places) {
    if (!places.length) return "";
    const canMap = mappable(places).length > 0;
    return `<section class="place-map-box" aria-labelledby="place-map-title">
            <div class="row place-map-head">
                <h2 id="place-map-title">${ic("map")}Địa điểm liên quan</h2>
                ${canMap ? `<button class="btn sm" type="button" data-act="toggle-map" aria-expanded="${placeMap.open}"
                    aria-controls="place-map-slot">${ic(placeMap.open ? "visibility_off" : "visibility")}${placeMap.open ? "Ẩn bản đồ" : "Hiện bản đồ"}</button>` : ""}
            </div>
            <ul class="place-list">${places.map((p) => `<li>
                <a class="place-name" href="${esc(osmUrl(p))}" target="_blank" rel="noopener" title="Xem trên OpenStreetMap">
                    ${ic("location_on")}<span><b>${esc(p.name)}</b>${p.category ? `<small>${esc(p.category)}</small>` : ""}</span></a>
                <a class="btn sm" href="${esc(googleDirectionsUrl(p))}" target="_blank" rel="noopener"
                    title="Chỉ đường bằng Google Maps">${ic("directions")}Chỉ đường</a>
            </li>`).join("")}</ul>
            ${canMap && placeMap.open ? `<div id="place-map-slot"></div>` : ""}
        </section>`;
}

function placePopup(p) {
    const line = [p.category, p.address].filter(Boolean).join(" · ");
    return `<b>${esc(p.name)}</b>${line ? `<br><small>${esc(line)}</small>` : ""}
        <br><a href="${esc(osmUrl(p))}" target="_blank" rel="noopener">Xem trên OpenStreetMap</a>
        <br><a href="${esc(googleDirectionsUrl(p))}" target="_blank" rel="noopener">Chỉ đường bằng Google Maps</a>`;
}

async function mountPlaceMap(places) {
    const slot = document.getElementById("place-map-slot");
    const spots = mappable(places);
    if (!slot || !spots.length) return;
    if (!placeMap.el) {
        placeMap.el = document.createElement("div");
        placeMap.el.className = "place-map";
        placeMap.el.setAttribute("role", "region");
        placeMap.el.setAttribute("aria-label", "Bản đồ các địa điểm liên quan");
    }
    slot.replaceWith(placeMap.el);
    const key = spots.map((p) => `${p.id}@${p.lat},${p.lng}`).join("|");
    if (placeMap.map && placeMap.key === key) {
        placeMap.map.invalidateSize();
        return;
    }
    const ticket = ++placeMap.ticket;
    let L;
    try {
        L = await loadLeaflet();
    } catch {
        if (ticket === placeMap.ticket) {
            placeMap.el.innerHTML = `<p class="map-off">${ic("map")}Không tải được bản đồ lúc này. Các địa điểm vẫn ở phần thẻ phía trên.</p>`;
        }
        return;
    }
    // A newer render is drawing the map, or the map was hidden while Leaflet loaded: never build it on an element that
    // is not on the page. It has no size there, so the view fits nothing (zoom 16, the places off screen) and the next
    // "Hiện bản đồ" would only reuse that map; the next render builds it on the shown element instead.
    if (ticket !== placeMap.ticket || !placeMap.el.isConnected) return;
    if (placeMap.map) placeMap.map.remove();
    placeMap.el.innerHTML = "";
    const map = L.map(placeMap.el, { scrollWheelZoom: false });
    L.tileLayer(OSM_TILES, { maxZoom: 19, attribution: OSM_CREDIT }).addTo(map);
    const pin = L.divIcon({ className: "map-pin", html: ic("location_on"), iconSize: [34, 34], iconAnchor: [17, 32],
        popupAnchor: [0, -28] });
    const markers = spots.map((p) => L.marker([p.lat, p.lng], { icon: pin, title: p.name, alt: p.name })
        .bindPopup(placePopup(p))
        .addTo(map));
    if (spots.length === 1) {
        map.setView([spots[0].lat, spots[0].lng], 16);
    } else {
        map.fitBounds(L.featureGroup(markers).getBounds(), { padding: [32, 32], maxZoom: 16 });
    }
    placeMap.map = map;
    placeMap.key = key;
}

/**
 * The "…" at the top right of the post, as on Facebook (lib/post-menu.js): "Lưu bài viết" / "Bỏ lưu bài viết" (one's
 * own post too) and "Báo cáo bài viết" (not on one's own), once the post is published.
 */
function menuItems(data) {
    const v = data.viewer;
    return postMenuItems({ word: WORD, signedIn: Boolean(user), own: v.author, saved: v.saved,
        published: data.status === "PUBLISHED", canInteract: v.canInteract });
}

let saving = false;

/** "Lưu" / "Bỏ lưu" from the "…" menu; the menu reads `viewer.saved` again when it next opens. */
async function toggleSave() {
    if (saving) return;
    saving = true;
    try {
        const state = await guarded(() => API.save(blogId, !post.viewer.saved));
        if (state) {
            post.viewer.saved = state.saved;
            toast(state.saved ? `Đã lưu ${WORD}. Xem lại ở Tôi → Đã lưu.` : `Đã bỏ lưu ${WORD}.`);
        }
    } finally {
        saving = false;
    }
}

function postActions(data) {
    const v = data.viewer;
    const published = data.status === "PUBLISHED";
    const parts = [];
    // Like: not on one's own post (the count is still shown)
    if (v.author) {
        parts.push(`<span class="stat">${ic("favorite")}${data.likeCount} lượt thích</span>`);
    } else {
        parts.push(actionButton({ act: "like-post", pressed: v.liked, icon: "favorite", label: `Thích · ${data.likeCount}`,
            disabled: v.signedIn && !v.canInteract }));
    }
    if (published) {
        parts.push(`<button class="btn sm" type="button" data-act="focus-comment">${ic("chat_bubble")}Bình luận</button>`);
    }
    parts.push(`<span class="grow"></span>`);
    if (v.author) {
        if (EDITABLE.includes(data.status)) {
            parts.push(`<a class="btn sm" href="${ROUTES.edit(data.id)}">${ic("edit")}Sửa</a>`);
        }
        parts.push(`<button class="btn sm dan" type="button" data-act="delete-post">${ic("delete")}Xóa</button>`);
    }
    return parts.join("");
}

/** A guest gets a link to sign in instead of the button. */
function actionButton({ act, pressed, icon, label, disabled = false, small = true }) {
    if (!user) {
        return `<a class="btn ${small ? "sm" : ""}" href="${esc(ROUTES.login())}">${ic(icon)}${esc(label)}</a>`;
    }
    const aria = pressed === undefined ? "" : `aria-pressed="${pressed}"`;
    return `<button class="btn ${small ? "sm" : ""}${pressed ? " on" : ""}" type="button" data-act="${act}" ${aria}
        ${disabled ? `disabled title="Tài khoản của bạn không thực hiện được thao tác này."` : ""}>${ic(icon)}${esc(label)}</button>`;
}

// ---------------------------------------------------------------- comments

function commentForm(parentId) {
    const question = post.type === "QA";
    if (post.status !== "PUBLISHED") {
        return parentId ? "" : `<p class="note">Bài chưa được đăng nên chưa nhận bình luận.</p>`;
    }
    if (!user) {
        return parentId ? "" : `<div class="login-box"><span>Đăng nhập để ${question ? "trả lời" : "bình luận"} và thích ${WORD}.</span>
            <a class="btn pri sm" href="${esc(ROUTES.login())}">${ic("login")}Đăng nhập</a></div>`;
    }
    if (!post.viewer.canInteract) {
        return parentId ? "" : `<p class="note">Tài khoản của bạn chỉ xem được, không bình luận được.</p>`;
    }
    const id = parentId ? `reply-${parentId}` : "comment-new";
    const placeholder = parentId ? "Viết câu trả lời cho bình luận này"
        : question ? "Viết câu trả lời của bạn" : "Chia sẻ thêm kinh nghiệm hoặc góp ý";
    const draft = drafts.get(draftKey(parentId)) || "";
    return `<form class="comment-form" data-parent="${parentId ?? ""}">
        <label class="sr-only" for="${id}">${placeholder}</label>
        <textarea id="${id}" name="content" rows="${parentId ? 2 : 3}" maxlength="${COMMENT_MAX}" placeholder="${placeholder}" required>${esc(draft)}</textarea>
        <p class="field-error" role="alert" hidden></p>
        <div class="row">
            <span class="note counter" aria-live="polite">${draft.length}/${COMMENT_MAX}</span><span class="grow"></span>
            ${parentId ? `<button class="btn sm" type="button" data-act="cancel-reply">Hủy</button>` : ""}
            <button class="btn pri sm" type="submit">${ic("send")}Gửi</button>
        </div>
    </form>`;
}

function commentHtml(c, depth) {
    const indent = Math.min(depth, MAX_INDENT);
    const replies = c.replies.length ? `<ol class="comment-list">${c.replies.map((r) => commentHtml(r, depth + 1)).join("")}</ol>` : "";
    if (c.removed) {
        return `<li class="comment removed depth-${indent}" id="c-${c.id}">
            <p class="note">${ic("delete")} Bình luận đã bị xóa.</p>${replies}</li>`;
    }
    const { canAct, rateable, target, editable, hold } = commentFlags(c, depth);
    return `<li class="comment depth-${indent}${c.best ? " best" : ""}${hold ? " held" : ""}${c.starMatch === false ? " cstars-ctx" : ""}" id="c-${c.id}" data-id="${c.id}" data-depth="${depth}">
        ${c.starMatch === false ? `<p class="note cstars-ctx-note">${ic("subdirectory_arrow_right")}Không khớp số sao đã chọn, hiện để bạn xem trả lời bên dưới.</p>` : ""}
        ${c.best && !hold ? `<span class="badge ok best-badge">${ic("verified")}Câu trả lời hay nhất</span>` : ""}
        <div class="row byline">${authorHtml(c.author)}<span class="note">·</span>
            <time class="note" datetime="${esc(c.createdAt)}" title="${esc(fullDate(c.createdAt))}">${timeAgo(c.createdAt)}</time>
            ${c.edited ? `<span class="note">· đã sửa</span>` : ""}</div>
        ${hold ? `<p class="comment-hold"><span class="badge ${hold.tone}">${ic(hold.icon)}${esc(hold.label)}</span>
            <span class="note">${esc(hold.note)}</span></p>` : ""}
        ${editing?.id === c.id && editable ? editForm(c) : `<div class="comment-body">${richText(c.content)}</div>
        <div class="row comment-actions">${commentActions(c, depth)}</div>`}
        ${rateable && canAct && ratingOpen === c.id && editing?.id !== c.id
            ? commentRatingPicker(c.rating, { target, busy: rateGate.busy(commentKey(c.id)), reportAct: "report-comment" })
            : ""}
        <div class="reply-slot">${replyTo === c.id && !hold ? commentForm(c.id) : ""}</div>
        ${replies}
    </li>`;
}

/**
 * What the viewer may do with a comment at `depth` (0 = top level). `hold` = the viewer's own comment that waits for
 * approval or was refused (nobody else gets it from the server): only "Sửa" and "Xóa" are left.
 */
function commentFlags(c, depth) {
    const canAct = user && post.viewer.canInteract;
    return {
        canAct,
        hold: commentHold(c, post.type === "QA" && depth === 0 ? "ANSWER" : "COMMENT", c.held || heldWords.get(c.id)),
        rateable: !c.mine && post.status === "PUBLISHED",
        target: commentTarget(post.type === "QA", depth),        // answer, comment or reply: its labels and wording
        editable: c.mine && canAct && post.status === "PUBLISHED"
    };
}

/** The row under a comment: Thích, its stars and "Đánh giá", Trả lời, Sửa / Xóa or Nhắn tin / Báo cáo, best answer. */
function commentActions(c, depth) {
    const v = post.viewer;
    const { canAct, rateable, target, editable, hold } = commentFlags(c, depth);
    const actions = [];
    if (hold) return ownCommentButtons(editable);
    if (c.mine) {
        if (c.likeCount) actions.push(`<span class="stat sm">${ic("favorite")}${c.likeCount}</span>`);
    } else {
        actions.push(actionButton({ act: "like-comment", pressed: c.liked, icon: "favorite",
            label: c.likeCount ? `Thích · ${c.likeCount}` : "Thích", disabled: user && !canAct }));
    }
    actions.push(commentRatingStat(c.rating));
    if (rateable) actions.push(rateButton(c, canAct, target));
    if (post.status === "PUBLISHED") {
        actions.push(user
            ? `<button class="btn sm ghost" type="button" data-act="reply" ${canAct ? "" : "disabled"}>${ic("reply")}Trả lời</button>`
            : `<a class="btn sm ghost" href="${esc(ROUTES.login())}">${ic("reply")}Trả lời</a>`);
    }
    if (c.mine) {
        actions.push(ownCommentButtons(editable));
    } else {
        actions.push(messageButton(c.author));
        actions.push(actionButton({ act: "report-comment", icon: "flag", label: "Báo cáo", disabled: user && !canAct }));
    }
    // The asker picks the best answer among direct answers written by other people
    if (post.type === "QA" && v.author && v.canInteract && depth === 0 && !c.mine && !c.best) {
        actions.push(`<button class="btn sm ghost okbtn" type="button" data-act="best">${ic("verified")}Chọn là câu trả lời hay nhất</button>`);
    }
    return actions.join("");
}

const ownCommentButtons = (editable) =>
    `${editable ? `<button class="btn sm ghost" type="button" data-act="edit-comment">${ic("edit")}Sửa</button>` : ""}`
    + `<button class="btn sm ghost dan" type="button" data-act="delete-comment">${ic("delete")}Xóa</button>`;

/**
 * Redraws only a comment's row of actions (its stars, "Đánh giá" / "Bạn: n★"), leaving the rest of the page as it is;
 * a focused button of the row is focused again.
 */
function refreshCommentActions(commentId) {
    const node = content.querySelector(`#c-${commentId}`);
    const row = node?.querySelector(":scope > .comment-actions");
    const c = findComment(post.comments, commentId);
    if (!row || !c) return;
    const focused = row.contains(document.activeElement) ? document.activeElement.dataset.act : null;
    row.innerHTML = commentActions(c, Number(node.dataset.depth) || 0);
    if (focused) row.querySelector(`[data-act="${focused}"]`)?.focus();
}

/**
 * Redraws a comment's row of actions and its row of stars (shown while `ratingOpen` is that comment) in place, leaving
 * the rest of the page as it is: opening, closing or answering one comment's stars never replaces a box being typed in.
 */
function refreshCommentRating(commentId) {
    const node = content.querySelector(`#c-${commentId}`);
    const c = findComment(post.comments, commentId);
    if (!node || !c || c.removed) return;
    refreshCommentActions(commentId);
    node.querySelector(":scope > .comment-rate")?.remove();
    const { canAct, rateable, target } = commentFlags(c, Number(node.dataset.depth) || 0);
    if (rateable && canAct && ratingOpen === c.id && editing?.id !== c.id) {
        node.querySelector(":scope > .reply-slot")?.insertAdjacentHTML("beforebegin",
            commentRatingPicker(c.rating, { target, busy: rateGate.busy(commentKey(c.id)), reportAct: "report-comment" }));
    }
}

/**
 * "Đánh giá" of someone else's comment, answer or reply (`target`, lib/rating.js commentTarget): opens the row of stars
 * under it ("Bạn: 4★" once rated). A guest signs in first; a staff account cannot rate.
 */
function rateButton(c, canAct, target) {
    const mine = c.rating?.mine;
    const label = esc(mine ? `Bạn: ${mine}★` : "Đánh giá");
    if (!user) {
        return `<a class="btn sm ghost" href="${esc(ROUTES.login())}" title="Đăng nhập để đánh giá">${ic("star")}${label}</a>`;
    }
    const title = canAct ? rateTitle(target) : "Tài khoản của bạn không thực hiện được thao tác này.";
    return `<button class="btn sm ghost rate-btn${mine ? " on" : ""}" type="button" data-act="open-rate"
        aria-expanded="${ratingOpen === c.id}" title="${esc(title)}" ${canAct ? "" : "disabled"}>${ic("star")}${label}</button>`;
}

/** One's own comment, reply or answer opened for editing: the text in place, "Lưu" and "Hủy". */
function editForm(c) {
    const text = editing.draft ?? c.content;
    return `<form class="comment-form comment-edit" data-edit="${c.id}">
        <textarea name="content" rows="3" maxlength="${COMMENT_MAX}" aria-label="Sửa bình luận" required>${esc(text)}</textarea>
        <p class="field-error" role="alert" hidden></p>
        <div class="row">
            <span class="note counter" aria-live="polite">${text.length}/${COMMENT_MAX}</span><span class="grow"></span>
            <button class="btn sm" type="button" data-act="cancel-edit">Hủy</button>
            <button class="btn pri sm" type="submit">${ic("check")}Lưu</button>
        </div>
    </form>`;
}

function openEdit(commentId) {
    editing = { id: commentId, draft: null };
    render(post);
    const box = content.querySelector(`[data-edit="${commentId}"] textarea`);
    if (box) {
        box.focus();
        box.setSelectionRange(box.value.length, box.value.length);
    }
}

function closeEdit() {
    const id = editing?.id;
    editing = null;
    render(post);
    content.querySelector(`#c-${id} [data-act="edit-comment"]`)?.focus();
}

async function saveEdit(form) {
    const commentId = Number(form.dataset.edit);
    const text = form.content.value.trim();
    const error = form.querySelector(".field-error");
    if (!text) {
        error.textContent = "Hãy viết nội dung bình luận.";
        error.hidden = false;
        form.content.focus();
        return;
    }
    if (text === findComment(post.comments, commentId)?.content) {
        closeEdit();                                      // nothing changed: nothing to save
        return;
    }
    try {
        const { data, message } = await busy(form.querySelector('[type="submit"]'), () => apiClient.updateComment(commentId, text));
        editing = null;
        if (signedOut) forgetStash();                      // signed in again (in another tab): nothing to bring back
        heldWords.set(commentId, heldWordIn(message));
        render(data);
        const saved = findComment(data.comments, commentId);
        const answer = QUESTION && !saved?.parentId;
        toast(saved?.status === "PROCESSING"
            ? heldToast(answer ? "ANSWER" : "COMMENT", saved.held || heldWords.get(commentId), { edited: true })
            : answer ? "Đã lưu câu trả lời." : "Đã lưu bình luận.");
        content.querySelector(`#c-${commentId}`)?.classList.add("flash");
    } catch (err) {
        if (err.status === 401) {
            // Stay here with the text; after signing in, the edit opens again with it
            if (editing?.id === commentId) editing.draft = form.content.value;
            stashDrafts();
            error.innerHTML = signedOutHtml();
            error.hidden = false;
            return;
        }
        // The edit stays open with the text so the user can fix it (keyword, link, length)
        error.textContent = err.message || MSG.MSG14;
        error.hidden = false;
        if (err.status === 404) {
            editing = null;
            await load();
        }
    }
}

const findComment = (nodes, id) => {
    for (const n of nodes) {
        const found = n.id === id ? n : findComment(n.replies, id);
        if (found) return found;
    }
    return null;
};

// ---------------------------------------------------------------- actions

async function guarded(action, { onNotFound = true } = {}) {
    try {
        return await action();
    } catch (error) {
        if (error.status === 401) {
            stashDrafts();                              // what is typed comes back after signing in
            location.href = ROUTES.login();
        } else if (error.status === 404 && onNotFound) {
            toast(error.message || MSG.MSG19, "error");
            await load();
        } else {
            toast(error.message || MSG.MSG14, "error");
        }
        return undefined;
    }
}

/** Scrolls to the comments (answers); `focus` also puts the cursor in the box (or on "Đăng nhập" for a guest). */
function showComments(focus) {
    const section = content.querySelector(".comments");
    if (!section) return;
    if (focus) content.querySelector("#comment-new, .login-box a")?.focus({ preventScroll: true });
    section.scrollIntoView({ behavior: "smooth", block: "start" });
}

// A photo or video of the post opens full screen (lib/post-media.js)
bindMediaGrids(content, () => post && { media: post.media, title: post.title });

content.addEventListener("click", async (event) => {
    if (event.target.closest("[data-retry]")) {
        content.innerHTML = `<p class="note">Đang tải…</p>`;
        await load();
        return;
    }
    const button = event.target.closest("[data-act]");
    // aria-disabled: the stars and "Bỏ đánh giá" of an item whose rating request runs (they keep the focus)
    if (!button || button.disabled || button.getAttribute("aria-disabled") === "true") return;
    const commentId = Number(button.closest("[data-id]")?.dataset.id);
    switch (button.dataset.act) {
        case "toggle-map": {
            placeMap.open = !placeMap.open;
            if (!placeMap.open) placeMap.ticket++;      // a map still waiting for Leaflet is not drawn any more
            render(post);
            content.querySelector('[data-act="toggle-map"]')?.focus();
            break;
        }
        case "like-post": {
            const on = button.getAttribute("aria-pressed") !== "true";
            const state = await busy(button, () => guarded(() => API.like(blogId, on)));
            if (state) {
                post.viewer.liked = state.active;
                post.likeCount = state.count;
                if (button.isConnected) {
                    button.outerHTML = actionButton({ act: "like-post", pressed: state.active, icon: "favorite", label: `Thích · ${state.count}` });
                } else {
                    render(post);                       // redrawn meanwhile (map, reply box…) from the old state
                }
            }
            break;
        }
        case "post-menu":
            openPostMenu(button, menuItems(post), WORD, (act) => {
                if (act === "save") toggleSave();
                else if (act === "report") openReport({ kind: "blog", id: blogId });
            });
            break;
        case "focus-comment":
            showComments(true);
            break;
        case "comment-order":
            openCommentOrderMenu(button, commentOrder, QUESTION, setCommentOrder);
            break;
        case "comment-stars":
            openMenu(button, commentStarsMenuHtml(commentStars, countCommentStars(post.comments), QUESTION),
                (value) => setCommentStars(starsFromMenu(value)), { align: "start" });
            break;
        case "comment-stars-clear":
            setCommentStars(null);
            break;
        case "delete-post":
            if (await confirmDialog(MSG.MSG16_POST)) {
                const ok = await guarded(() => API.remove(blogId).then(() => true));
                if (ok) {
                    toast(`Đã xóa ${WORD}.`);
                    setTimeout(() => location.replace(ROUTES.list), 900);
                }
            }
            break;
        case "like-comment": {
            const on = button.getAttribute("aria-pressed") !== "true";
            const state = await busy(button, () => guarded(() => apiClient.likeComment(commentId, on)));
            if (state) {
                // Kept in the post too, so the next redraw (a reply box, the map…) shows it
                const liked = findComment(post.comments, commentId);
                if (liked) {
                    liked.liked = state.active;
                    liked.likeCount = state.count;
                }
                if (button.isConnected) {
                    button.outerHTML = actionButton({ act: "like-comment", pressed: state.active, icon: "favorite",
                        label: state.count ? `Thích · ${state.count}` : "Thích" });
                } else if (liked && content.querySelector(`#c-${commentId}`)) {
                    render(post);                       // redrawn meanwhile from the old state
                }
            }
            break;
        }
        case "rate-post":
            await ratePost(Number(button.dataset.stars));
            break;
        case "unrate-post":
            await ratePost(null);
            break;
        case "report-post":                             // "Báo cáo" of the rating block after 1–2 stars
            openReport({ kind: "blog", id: blogId });
            break;
        case "open-rate": {
            const before = ratingOpen;
            ratingOpen = ratingOpen === commentId ? null : commentId;
            if (before != null && before !== commentId) refreshCommentRating(before);   // one row open at a time
            refreshCommentRating(commentId);
            const mine = findComment(post.comments, commentId)?.rating?.mine;
            content.querySelector(ratingOpen
                ? `#c-${commentId} .comment-rate .star-btn[data-stars="${mine || 1}"]`
                : `#c-${commentId} [data-act="open-rate"]`)?.focus();
            break;
        }
        case "close-rate":
            ratingOpen = null;
            refreshCommentRating(commentId);
            content.querySelector(`#c-${commentId} [data-act="open-rate"]`)?.focus();
            break;
        case "rate-comment":
            await rateComment(commentId, Number(button.dataset.stars));
            break;
        case "unrate-comment":
            await rateComment(commentId, null);
            break;
        case "reply":
            replyTo = commentId;
            render(post);
            content.querySelector(`#reply-${commentId}`)?.focus();
            break;
        case "cancel-reply":
            drafts.delete(draftKey(replyTo));           // "Hủy" drops this reply only; the other boxes keep their text
            replyTo = null;
            render(post);
            break;
        case "report-comment":
            openReport({ kind: "comment", id: commentId });
            break;
        case "edit-comment":
            openEdit(commentId);
            break;
        case "cancel-edit":
            closeEdit();
            break;
        case "delete-comment":
            if (await confirmDialog(MSG.MSG16_COMMENT)) {
                const data = await guarded(() => apiClient.deleteComment(commentId));
                if (data) {
                    render(data);
                    toast("Đã xóa bình luận.");
                } else if (data === null) {
                    // Deleted, but the post can no longer be shown (hidden or being scanned meanwhile): reload it
                    toast("Đã xóa bình luận.");
                    await load();
                }
            }
            break;
        case "best": {
            const data = await busy(button, () => guarded(() => apiClient.chooseBestAnswer(blogId, commentId)));
            if (data) {
                render(data);
                toast("Đã chọn câu trả lời hay nhất. Người trả lời được +5 điểm.");
                document.querySelector(`#c-${commentId}`)?.scrollIntoView({ behavior: "smooth", block: "center" });
            }
            break;
        }
        default:
            break;
    }
});

// Comment and reply forms
content.addEventListener("input", (event) => {
    if (event.target.matches(".comment-form textarea")) {
        const form = event.target.closest("form");
        form.querySelector(".counter").textContent = `${event.target.value.length}/${COMMENT_MAX}`;
        form.querySelector(".field-error").hidden = true;
        // Kept if another action redraws the page
        if (form.dataset.edit) {
            editing.draft = event.target.value;
        } else {
            drafts.set(draftKey(form.dataset.parent), event.target.value);
        }
        if (signedOut) stashDrafts();                   // also what is typed after the 401 survives signing in
    }
});

// Stars: ← → move between them (Enter or Space chooses one); while the item's rating request runs its stars take no
// keys (RT-03): the focus stays on the pressed star. Escape on any control of the row of stars under a comment (a star,
// "Bỏ đánh giá", "Đóng", the "Báo cáo" hint) closes the row; a request still running then only updates "Bạn: n★".
content.addEventListener("keydown", (event) => {
    const row = event.target.closest?.(".comment-rate");
    if (event.key === "Escape" && row) {
        event.preventDefault();
        const id = Number(row.closest("[data-id]")?.dataset.id);
        ratingOpen = null;
        refreshCommentRating(id);
        content.querySelector(`#c-${id} [data-act="open-rate"]`)?.focus();
        return;
    }
    const star = event.target.closest?.(".star-btn");
    if (!star || rateGate.busy(rateKeyOf(star))) return;
    if (event.key === "ArrowRight" || event.key === "ArrowLeft") {
        event.preventDefault();
        const next = event.key === "ArrowRight" ? star.nextElementSibling : star.previousElementSibling;
        next?.focus();
    }
});
bindStarHints(content);

// In the edit box Enter saves (Shift+Enter starts a new line) and Escape cancels
content.addEventListener("keydown", (event) => {
    if (!event.target.matches(".comment-edit textarea") || event.isComposing) return;
    if (event.key === "Enter" && !event.shiftKey) {
        event.preventDefault();
        event.target.form.requestSubmit();
    } else if (event.key === "Escape") {
        event.preventDefault();
        closeEdit();
    }
});

content.addEventListener("submit", async (event) => {
    const form = event.target.closest(".comment-form");
    if (!form) return;
    event.preventDefault();
    if (form.dataset.edit) {
        await saveEdit(form);
        return;
    }
    const text = form.content.value.trim();
    const error = form.querySelector(".field-error");
    if (!text) {
        error.textContent = QUESTION && !form.dataset.parent ? "Hãy viết câu trả lời." : "Hãy viết nội dung bình luận.";
        error.hidden = false;
        form.content.focus();
        return;
    }
    const submit = form.querySelector('[type="submit"]');
    const parentId = form.dataset.parent ? Number(form.dataset.parent) : null;
    drafts.set(draftKey(parentId), form.content.value);
    try {
        const { data, message } = await busy(submit, () => API.comment(blogId, { content: text, parentId }));
        const before = new Set(allIds(post.comments));
        const added = allIds(data.comments).find((id) => !before.has(id));
        const sent = added && findComment(data.comments, added);
        const held = sent?.status === "PROCESSING";         // waits for approval: only its writer sees it
        if (held) heldWords.set(added, heldWordIn(message));
        // This box is sent: empty it (a reply box closes); any other open box keeps its text
        drafts.delete(draftKey(parentId));
        if (parentId !== null && replyTo === parentId) replyTo = null;
        if (signedOut) forgetStash();                   // signed in again (in another tab): nothing to bring back
        // A new comment has no stars yet: the star filter would hide it, so it is turned off to show it
        const unfiltered = commentStars !== null;
        commentStars = null;
        render(data);
        const answer = QUESTION && !parentId;
        toast((held ? heldToast(answer ? "ANSWER" : "COMMENT", sent.held || heldWords.get(added))
            : answer ? "Đã đăng câu trả lời." : "Đã đăng bình luận.")
            + (unfiltered ? " Đã bỏ lọc số sao để bạn thấy nội dung vừa gửi." : ""));
        const node = added && document.querySelector(`#c-${added}`);
        if (node) {
            node.classList.add("flash");
            node.scrollIntoView({ behavior: "smooth", block: "center" });
        }
    } catch (err) {
        if (err.status === 401) {
            // Stay here with the text: the link signs in and comes back, and the text is filled in again
            stashDrafts();
            error.innerHTML = signedOutHtml();
            error.hidden = false;
            return;
        }
        // Keep the text so the user can fix it (keyword, link, length)
        error.textContent = err.message || MSG.MSG14;
        error.hidden = false;
        if (err.status === 404) await load();
    }
});

const allIds = (nodes) => nodes.flatMap((n) => [n.id, ...allIds(n.replies)]);

async function busy(button, action) {
    button.disabled = true;
    try {
        return await action();
    } finally {
        if (button.isConnected) button.disabled = false;
    }
}

// ---------------------------------------------------------------- report dialog

const reportDlg = document.querySelector("#report-dlg");
const reportForm = document.querySelector("#report-form");
const reportError = document.querySelector("#report-error");

function openReport(target) {
    reportTarget = target;
    document.querySelector("#report-title").textContent = target.kind === "blog" ? `Báo cáo ${WORD}` : "Báo cáo bình luận";
    document.querySelector("#report-reasons").innerHTML = `<legend class="sr-only">Lý do</legend>`
        + post.reportReasons.map((r) => `<label class="check"><input type="radio" name="reason" value="${r.id}"><span>${esc(r.label)}</span></label>`).join("");
    document.querySelector("#report-note").value = "";
    reportError.hidden = true;
    reportDlg.showModal();
}

reportForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    const reason = reportForm.querySelector('input[name="reason"]:checked');
    if (!reason) {
        reportError.textContent = MSG.MSG40;
        reportError.hidden = false;
        return;
    }
    const body = { reasonId: Number(reason.value), note: document.querySelector("#report-note").value.trim() || null };
    const submit = document.querySelector("#report-submit");
    try {
        const result = await busy(submit, () => reportTarget.kind === "blog"
            ? API.report(reportTarget.id, body)
            : apiClient.reportComment(reportTarget.id, body));
        reportDlg.close();
        toast("Cảm ơn bạn. Báo cáo đã được gửi.");                       // MSG38
        if (result && reportTarget.kind === "comment") render(result);
    } catch (err) {
        if (err.status === 401) {
            stashDrafts();                                             // comment boxes come back after signing in
            reportError.innerHTML = signedOutHtml(true);
            reportError.hidden = false;
            return;
        }
        reportError.textContent = err.message || MSG.MSG14;           // e.g. MSG39 already reported
        reportError.hidden = false;
    }
});

// ---------------------------------------------------------------- confirm dialog and toast

const confirmDlg = document.querySelector("#confirm-dlg");

function confirmDialog(text) {
    document.querySelector("#confirm-text").textContent = text;
    confirmDlg.showModal();
    return new Promise((resolve) => {
        const ok = document.querySelector("#confirm-ok");
        const done = (value) => {
            ok.removeEventListener("click", onOk);
            confirmDlg.removeEventListener("close", onClose);
            if (confirmDlg.open) confirmDlg.close();
            resolve(value);
        };
        const onOk = () => done(true);
        const onClose = () => done(false);
        ok.addEventListener("click", onOk);
        confirmDlg.addEventListener("close", onClose);
    });
}

document.querySelectorAll("dialog [data-close]").forEach((b) => b.addEventListener("click", () => b.closest("dialog").close()));
document.querySelectorAll("dialog").forEach((d) => d.addEventListener("click", (event) => {
    if (event.target === d) d.close();          // click on the backdrop
}));

let toastTimer;
function toast(message, kind = "ok") {
    toastBox.textContent = message;
    toastBox.className = `toast ${kind}`;
    toastBox.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toastBox.hidden = true; }, noticeTime(message));
}

// ---------------------------------------------------------------- start

user = await mountSiteHeader(QUESTION ? "qa" : "blog");
if (user) restoreDrafts();      // back from signing in after a 401: the boxes are filled in again
// The bell heard that this post, or one of the member's own comments on it that waited for approval, was published or
// refused: show the page as it is now. Listened to before the first load, which may have read the post just before.
let firstLoad = null;
window.addEventListener("asvsj:notification", async ({ detail }) => {
    if (detail.link !== `${ROUTES.list}/${blogId}`) return;
    await firstLoad;
    if (post?.status === "PROCESSING") load();
    else if (/^CONTENT_/.test(detail.type) && hasHeldComment(post?.comments)) reloadQuietly();
});
firstLoad = load();
await firstLoad;
announceCreated();
// From the cards of the Blog and Hỏi-Đáp lists: "N bình luận" (#comments) shows them, "Bình luận" / "Trả lời"
// (#reply) also opens the box, the score in the corner of a post card (#rating) shows "Đánh giá từ cộng đồng". The
// browser looked for these before the post was drawn.
if (location.hash === "#comments" || location.hash === "#reply") showComments(location.hash === "#reply");
else if (location.hash === "#rating") content.querySelector("#rating")?.scrollIntoView({ behavior: "smooth", block: "start" });

/**
 * Arriving from Write Post (?created=1): say whether the post is public or still being scanned (MSG34).
 * Arriving from the edit form (?edited=1): "Đã lưu thay đổi.", plus the scan note when new media is being scanned.
 */
function announceCreated() {
    const params = new URLSearchParams(location.search);
    const edited = params.has("edited");
    if (!(params.has("created") || edited) || !post) return;
    params.delete("created");
    params.delete("edited");
    history.replaceState(null, "", `${location.pathname}${params.size ? `?${params}` : ""}`);
    if (edited) {
        toast(post.status === "PROCESSING"
            ? post.held ? heldToast(post.type, post.held, { edited: true })
                : `Đã lưu thay đổi. Ảnh và video đang được quét, trong lúc này chỉ bạn thấy ${QUESTION ? "câu hỏi" : "bài"}.`
            : "Đã lưu thay đổi.");
    } else if (post.status === "PROCESSING") {
        toast(post.held ? heldToast(post.type, post.held) : "Đã gửi. Ảnh và video đang được quét, trong lúc này chỉ bạn thấy bài.");
    } else if (post.status === "PUBLISHED") {
        toast(QUESTION ? "Câu hỏi của bạn đã được đăng." : "Bài viết của bạn đã được đăng.");
    }
}
