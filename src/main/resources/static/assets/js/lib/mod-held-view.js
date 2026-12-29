// Parts of the Moderator's "Chờ duyệt" page (pages/mod-held.js) that need no DOM (Node test mod-held-view.test.mjs):
// the names of kinds, results and AI opinions, the waiting time, the address of the page and the two cards of an item.
// Everything of the API goes through esc(); the suspicious word is marked by markKeyword (lib/search-text.js).
import { markKeyword } from "./search-text.js";
import { esc, fullDate, ic, timeAgo } from "./ui.js";

export const TABS = [["WAITING", "Chờ duyệt"], ["DONE", "Đã xử lý"]];

/** kind → [label, icon]; the filter lists them in this order */
export const KINDS = {
    POST: ["Bài viết", "article"], QA: ["Câu hỏi", "help"], ANSWER: ["Câu trả lời", "question_answer"],
    COMMENT: ["Bình luận", "chat_bubble"], REVIEW: ["Review địa điểm", "rate_review"],
    EVENT_REVIEW: ["Review sự kiện", "festival"]
};
export const NOTE_MAX = 200;

const AI = {
    PUBLISH: ["nên đăng", "thumb_up"], REFUSE: ["nên từ chối", "thumb_down"],
    MODERATOR: ["chưa chắc", "help"], UNAVAILABLE: ["chưa đọc được", "cloud_off"]
};
const RESULTS = { APPROVED: ["Đã đăng", "ok", "check_circle"], REFUSED: ["Đã từ chối", "crit", "block"] };
/** kind → the words before the title of the thing it belongs to */
const BELONGS_TO = {
    ANSWER: "Trả lời cho câu hỏi", COMMENT: "Bình luận trong", REVIEW: "Review về địa điểm",
    EVENT_REVIEW: "Review về sự kiện"
};

export const kindName = (kind) => (KINDS[kind] || ["Nội dung"])[0];
const kindIcon = (kind) => (KINDS[kind] || ["", "notes"])[1];

/** The opinion in a few words ("nên đăng"), or null when the AI has not read it. */
export const aiOpinion = (ai) => (ai?.decision ? (AI[ai.decision] || [String(ai.decision)])[0] : null);

/** "Chờ 3 giờ", from the moment it was held; under a minute "Vừa gửi". */
export function waitingTime(iso, now = Date.now()) {
    const minutes = Math.floor((now - new Date(iso).getTime()) / 60000);
    if (!iso || Number.isNaN(minutes)) return "";
    if (minutes < 1) return "Vừa gửi";
    if (minutes < 60) return `Chờ ${minutes} phút`;
    const hours = Math.floor(minutes / 60);
    return hours < 24 ? `Chờ ${hours} giờ` : `Chờ ${Math.floor(hours / 24)} ngày`;
}

/** Why the word stopped the content, in a sentence; none for a word simply written in the text. */
export function whyText(why) {
    if (why === "ACROSS_SENTENCES") return "Từ này chỉ khớp khi nối chữ ở hai câu cạnh nhau, có thể là bắt nhầm.";
    if (why === "MEDIA") return "Từ này được đọc trong ảnh hoặc video đính kèm, không nằm trong phần chữ. Hãy xem kỹ các tệp bên dưới.";
    return "";
}

/** Who decided, for the tab "Đã xử lý": the server sends "AI" or a Moderator's name. */
export const decidedByText = (item) => (!item.decidedBy ? "" : item.decidedBy === "AI" ? "AI quyết định" : `${item.decidedBy} quyết định`);

/** Address of the page → what it shows; anything unknown falls back to the first tab, every kind, the first page. */
export function readState(search) {
    const params = new URLSearchParams(search);
    const whole = (text) => (/^\d{1,15}$/.test(text || "") ? Number(text) : null);
    return {
        tab: params.get("tab") === "done" ? "DONE" : "WAITING",
        kind: Object.hasOwn(KINDS, params.get("kind") || "") ? params.get("kind") : "",
        page: Math.max((whole(params.get("page")) || 1) - 1, 0),
        id: whole(params.get("id")) || null
    };
}

/** The address of a state; the first page is 1 there, as on the other pages. */
export function stateSearch({ tab, kind, page, id }) {
    const params = new URLSearchParams();
    if (tab === "DONE") params.set("tab", "done");
    if (kind) params.set("kind", kind);
    if (page > 0) params.set("page", page + 1);
    if (id) params.set("id", id);
    return params.size ? `?${params}` : "";
}

/**
 * The item to open once the list is read: the one asked for (`wanted`, even when it is on another page), else `prefer`
 * when it is still listed, else on "Chờ duyệt" the oldest one; "Đã xử lý" opens nothing by itself.
 */
export function itemToOpen(items, tab, wanted = null, prefer = null) {
    if (wanted) return wanted;
    if (prefer && items.some((item) => item.id === prefer)) return prefer;
    return tab === "WAITING" && items.length ? items[0].id : null;
}

/** The one after a decided item, so the Moderator goes on down the list (the one before it at the end), or null. */
export function neighbour(items, id) {
    const at = items.findIndex((item) => item.id === id);
    return at < 0 ? null : (items[at + 1] || items[at - 1])?.id ?? null;
}

function resultBadge(item) {
    const known = RESULTS[item.result];
    return known ? `<span class="badge ${known[1]}">${ic(known[2])}${known[0]}</span>` : "";
}

const keywordBadge = (item) => `<span class="badge warn held-word" title="Từ nghi ngờ">${ic("spellcheck")}<span class="sr-only">Từ nghi ngờ: </span>${esc(item.keyword)}</span>`;

/** One card of the list; `open` = the item shown beside it. */
export function itemHtml(item, open, now = Date.now()) {
    const opinion = aiOpinion(item.ai);
    return `<button type="button" class="card mod-item" data-id="${esc(item.id)}"${open ? ' aria-current="true"' : ""}>
        <span class="row"><span class="badge">${ic(kindIcon(item.kind))}${esc(kindName(item.kind))}</span>${keywordBadge(item)}${resultBadge(item)}</span>
        <b class="held-title">${esc(item.title)}</b>
        <span class="note held-excerpt">${markKeyword(item.excerpt, item.keyword)}</span>
        <span class="note">${esc(item.authorName)} · ${item.result
            ? `${esc(decidedByText(item))} · ${esc(timeAgo(item.decidedAt))}`
            : esc(waitingTime(item.heldAt, now))}${item.files ? ` · ${esc(item.files)} ảnh/video` : ""}${item.edited ? " · đã sửa" : ""}</span>
        ${!item.result && opinion ? `<span class="note held-ai">${ic("smart_toy")}AI: ${esc(opinion)}</span>` : ""}
    </button>`;
}

const mediaHtml = (media) => (!media?.length ? "" : `<div class="mod-media held-media">${media.map((m, i) => (m.type === "VIDEO"
    ? `<video src="${esc(m.url)}" controls preload="metadata" aria-label="Video đính kèm"></video>`
    : `<a href="${esc(m.url)}" target="_blank" rel="noopener"><img src="${esc(m.url)}" alt="Ảnh đính kèm ${i + 1}, bấm để xem cỡ lớn"></a>`)).join("")}</div>`);

function aiHtml(ai) {
    const opinion = aiOpinion(ai);
    if (!opinion) return "";
    return `<div class="info held-opinion"><p><b>${ic("smart_toy")} Gợi ý của AI: ${esc(opinion)}</b></p>
        ${ai.note ? `<p>${esc(ai.note)}</p>` : ""}
        <p class="note">AI có thể sai. Bạn là người quyết định.</p></div>`;
}

/** Facts about the writer that help to decide, never the email. */
function authorHtml(author) {
    if (!author) return "";
    const refused = Number(author.refusedBefore) || 0;
    return `<dl class="mod-facts"><dt>Người viết</dt><dd><b>${esc(author.name)}</b></dd>
        ${author.joinedAt ? `<dt>Tham gia</dt><dd>${esc(timeAgo(author.joinedAt))}</dd>` : ""}
        <dt>Trước đây</dt><dd>${refused ? `${esc(refused)} nội dung bị từ chối` : "Chưa có nội dung nào bị từ chối"}</dd></dl>`;
}

/** No text: a question without a description, or a decided item its author rewrote since (the server hides that). */
function noText(item) {
    if (!item.result) return "(không có phần chữ)";
    return item.kind === "QA" ? "(không có phần chữ, hoặc người viết đã sửa sau quyết định này)"
        : "Người viết đã sửa nội dung sau quyết định này nên không hiện ở đây.";
}

function decisionHtml(item) {
    return `<div class="info"><b>${item.result === "APPROVED" ? "Đã đăng" : "Đã từ chối"}</b>
        · ${esc(decidedByText(item))}${item.decidedAt ? ` · ${esc(fullDate(item.decidedAt))}` : ""}
        ${item.reason ? `<br>Lý do: ${esc(item.reason)}` : ""}</div>`;
}

/** The two decisions: "Đăng", or a reason (required) with a note for "Từ chối". */
function decisionForm(item) {
    return `<div class="alert error" id="act-error" role="alert" tabindex="-1" hidden></div>
        <div class="mod-actions">
            <div class="mod-act">
                <button type="button" class="btn pri" data-act="approve">${ic("check")}Đăng</button>
                <span class="note">Mọi người thấy ngay, người viết được báo.</span>
            </div>
            <form class="mod-act held-refuse" novalidate>
                <div class="held-fields">
                    <div class="field"><label for="refuse-reason">Lý do từ chối</label>
                        <select id="refuse-reason" class="select" aria-describedby="refuse-reason-error">
                            <option value="">Chọn lý do</option>
                            ${(item.refuseReasons || []).map((r) => `<option value="${esc(r)}">${esc(r)}</option>`).join("")}
                        </select>
                        <p class="field-error" id="refuse-reason-error" role="alert" hidden></p></div>
                    <div class="field"><label for="refuse-note">Ghi chú cho người viết (không bắt buộc)</label>
                        <input id="refuse-note" class="input" maxlength="${NOTE_MAX}" autocomplete="off"
                            placeholder="Ví dụ: bỏ số điện thoại đi"></div>
                </div>
                <button type="submit" class="btn dan" data-act="refuse">${ic("block")}Từ chối</button>
                <span class="note">Chỉ người viết còn thấy nội dung. Họ nhận được lý do và có thể sửa rồi gửi lại.</span>
            </form>
        </div>`;
}

/** The whole item: the text with the word marked, what it belongs to, its files, the writer, the AI's opinion. */
export function detailHtml(item, now = Date.now()) {
    const why = item.why === "MEDIA" && !item.media?.length ? "Từ này được đọc trong ảnh hoặc video đính kèm." : whyText(item.why);
    const belongs = BELONGS_TO[item.kind];
    const title = belongs || !item.title ? esc(kindName(item.kind)) : markKeyword(item.title, item.keyword);
    const text = item.why === "MEDIA" ? esc(item.text) : markKeyword(item.text, item.keyword);
    const shown = (title + text).includes("<mark>");
    return `<article class="card mod-card held-card">
        <div class="mod-card-head"><div>
            <h3 tabindex="-1" id="held-title">${title}</h3>
            <p class="note">${belongs ? `${esc(belongs)} “${esc(item.title)}”` : esc(kindName(item.kind))} · ${esc(fullDate(item.heldAt))}${item.edited ? " · đã sửa" : ""}</p>
        </div>${resultBadge(item) || `<span class="badge">${ic("schedule")}${esc(waitingTime(item.heldAt, now))}</span>`}</div>
        <p class="row">${keywordBadge(item)}<span class="note held-why">${esc(why || (shown ? "Từ nghi ngờ, được tô vàng trong nội dung." : "Từ nghi ngờ của nội dung này."))}</span></p>
        ${item.context ? `<div class="held-context"><p class="note">Đang trả lời</p><p class="mod-text">${esc(item.context)}</p></div>` : ""}
        <div class="mod-review"><div class="mod-text held-text">${text || `<span class="note">${noText(item)}</span>`}</div>${mediaHtml(item.media)}</div>
        ${authorHtml(item.author)}
        ${aiHtml(item.ai)}
        ${item.result ? decisionHtml(item) : decisionForm(item)}
    </article>`;
}
