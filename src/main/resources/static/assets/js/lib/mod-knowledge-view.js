// What the Moderators' "Kho tri thức Trợ lý" (/moderator/knowledge, pages/mod-knowledge.js) draws from the server's
// answers: a document of the list, the passages "Thử hỏi" found with their scores and ranks, the preview answer, an
// answer the assistant could not give, the field rules of a MANUAL document and the link that opens "Quản lý FAQ" with
// a question filled in. No DOM here, so node --test checks it (src/test/js/mod-knowledge-view.test.mjs).
// Everything from the server goes through esc(); API shapes: ModeratorKnowledgeDtos.java.
import { esc, ic } from "./ui.js";
import { answerHtml, citationsHtml, safeHref, isExternal } from "./assistant-view.js";

export const SOURCE_LABELS = { GUIDE: "Cẩm nang", FAQ: "Câu hỏi thường gặp", MANUAL: "Tài liệu của Moderator" };
const SOURCE_ICONS = { GUIDE: "menu_book", FAQ: "quiz", MANUAL: "description" };
const SOURCE_BADGES = { GUIDE: "br", FAQ: "lan", MANUAL: "ok" };

export const ANSWER_TYPES = {
    ANSWERED: ["ok", "Đã trả lời"],
    NOT_FOUND: ["warn", "Không tìm thấy"],
    REFUSED: ["crit", "Từ chối trả lời"],
    BUSY: ["warn", "Trợ lý bận"],
    ERROR: ["crit", "Lỗi"]
};

export const MODES = { HYBRID: "Vector + từ khóa", KEYWORD: "Chỉ từ khóa", EMPTY: "Kho trống" };

/** The rules of a MANUAL document (ModeratorKnowledgeService); the server answers its own `limits` too. */
export const LIMITS = Object.freeze({ titleMax: 300, sourceUrlMax: 2000, bodyMin: 50, bodyMax: 50000 });
/** "Quản lý FAQ" takes a question of at most this many characters. */
export const FAQ_QUESTION_MAX = 300;

const nf = (digits) => new Intl.NumberFormat("vi-VN", { maximumFractionDigits: digits, minimumFractionDigits: digits });

/** 0.7312 → "73%" (null / not a number → "—"). */
export function percent(value) {
    const n = Number(value);
    return value === null || value === undefined || !Number.isFinite(n) ? "—" : `${Math.round(n * 100)}%`;
}

/** A number with a fixed number of decimals, Vietnamese style ("0,81"); "—" when missing. */
export function decimal(value, digits = 2) {
    const n = Number(value);
    return value === null || value === undefined || !Number.isFinite(n) ? "—" : nf(digits).format(n);
}

/** 12345 → "12.345". */
export const count = (value) => new Intl.NumberFormat("vi-VN").format(Number(value) || 0);

/** Characters of a text as the server counts them: code points, spaces at both ends dropped. */
export function textLength(text) {
    return [...String(text ?? "").replace(/^\s+|\s+$/g, "")].length;
}

/** A one-line text as the server stores it: runs of spaces and line breaks made one space. */
export const oneLine = (text) => String(text ?? "").replace(/\s+/g, " ").trim();

/** An absolute http(s) address with a host and no spaces. */
export function isWebAddress(url) {
    const text = String(url ?? "").trim();
    if (!text || /[\s\u0000-\u001f\u007f]/.test(text)) return false;
    try {
        const parsed = new URL(text);
        return (parsed.protocol === "http:" || parsed.protocol === "https:") && !!parsed.hostname;
    } catch {
        return false;
    }
}

/**
 * The problems of a MANUAL document's fields, as the server words them: { title, sourceUrl, body } (only the fields
 * with a problem). Empty object = it may be sent.
 */
export function checkDocument({ title, sourceUrl, body } = {}, limits = LIMITS) {
    const errors = {};
    const t = [...oneLine(title)].length;
    if (!t) errors.title = "Hãy nhập tiêu đề tài liệu.";
    else if (t > limits.titleMax) errors.title = `Tiêu đề tối đa ${limits.titleMax} ký tự.`;
    const url = String(sourceUrl ?? "").trim();
    if (!url) errors.sourceUrl = "Hãy nhập trang nguồn chính thức của tài liệu.";
    else if (url.length > limits.sourceUrlMax) errors.sourceUrl = `Đường dẫn tối đa ${count(limits.sourceUrlMax)} ký tự.`;
    else if (!isWebAddress(url)) {
        errors.sourceUrl = "Đường dẫn không hợp lệ. Hãy dán nguyên địa chỉ của trang, bắt đầu bằng https:// hoặc http://.";
    }
    const b = textLength(body);
    if (!b) errors.body = "Hãy nhập nội dung tài liệu.";
    else if (b < limits.bodyMin) errors.body = `Nội dung cần ít nhất ${limits.bodyMin} ký tự.`;
    else if (b > limits.bodyMax) errors.body = `Nội dung tối đa ${count(limits.bodyMax)} ký tự.`;
    return errors;
}

/** "Quản lý FAQ" with "Tạo FAQ mới" open and the question filled in (mod-faq.js reads ?new=1&question=). */
export function faqPrefillHref(question) {
    const text = [...oneLine(question)].slice(0, FAQ_QUESTION_MAX).join("");
    return `/moderator/faqs?${new URLSearchParams({ new: "1", question: text })}`;
}

/** A type badge: icon + name. */
export function sourceBadge(type) {
    const key = SOURCE_LABELS[type] ? type : "MANUAL";
    return `<span class="badge ${SOURCE_BADGES[key]}">${ic(SOURCE_ICONS[key])}${esc(SOURCE_LABELS[key])}</span>`;
}

/** An answer type badge ("Không tìm thấy"…). */
export function answerTypeBadge(type) {
    const [tone, label] = ANSWER_TYPES[type] || ["", String(type ?? "")];
    return `<span class="badge ${tone}">${esc(label)}</span>`;
}

/** "Vector #1 · Từ khóa #3" of a passage found; "—" for a search that did not find it. */
export function ranksText(hit) {
    const rank = (r) => (Number.isInteger(r) && r > 0 ? `#${r}` : "—");
    return `Vector ${rank(hit?.vectorRank)} · Từ khóa ${rank(hit?.keywordRank)}`;
}

/** The official source as an external link (only http(s)), or "". */
function originLink(url, label = "Nguồn chính thức") {
    const href = safeHref(url);
    return href && isExternal(href)
        ? `<a class="link" href="${esc(href)}" target="_blank" rel="noopener noreferrer">${esc(label)}${ic("open_in_new")}</a>`
        : "";
}

// ---------------------------------------------------------------- "Tài liệu"

/** The passages line of a document: "12 đoạn · 12 trong chỉ mục · 12 có vector". */
export function passagesText(doc) {
    const parts = [`${count(doc?.chunks)} đoạn`];
    if (doc?.status !== "HIDDEN") {
        parts.push(`${count(doc?.indexed)} trong chỉ mục`, `${count(doc?.embedded)} có vector`);
    }
    return parts.join(" · ");
}

/**
 * One document of the list as a card: title, type, status, passages, last change and the buttons ("Xem các đoạn";
 * MANUAL: "Sửa", "Ẩn" / "Hiện", "Xóa"; a mirror: where it is edited). `when` formats a date.
 */
export function documentHtml(doc, when = (iso) => String(iso ?? "")) {
    const id = Number(doc?.id);
    const hidden = doc?.status === "HIDDEN";
    const manage = doc?.manageHref && /^\/moderator\/[a-z-]+$/.test(doc.manageHref) ? doc.manageHref : null;
    const actions = doc?.editable
        ? `<button class="btn sm" type="button" data-act="edit" data-id="${id}">${ic("edit")}Sửa</button>
           <button class="btn sm" type="button" data-act="${hidden ? "show" : "hide"}" data-id="${id}">${ic(hidden ? "visibility" : "visibility_off")}${hidden ? "Hiện" : "Ẩn"}</button>
           <button class="btn sm dan" type="button" data-act="delete" data-id="${id}">${ic("delete")}Xóa</button>`
        : manage ? `<a class="btn sm" href="${esc(manage)}">${ic("edit_note")}Sửa ở trang ${esc(SOURCE_LABELS[doc.sourceType] || "nguồn")}</a>` : "";
    return `<li class="kb-doc${hidden ? " off" : ""}" data-id="${id}">
        <div class="kb-doc-main">
            <p class="kb-doc-badges">${sourceBadge(doc?.sourceType)}${hidden ? `<span class="badge warn">${ic("visibility_off")}Đang ẩn</span>` : ""}</p>
            <h4 class="kb-doc-title"><button class="kb-linkish" type="button" data-act="open" data-id="${id}">${esc(doc?.title)}</button></h4>
            <p class="note">${esc(passagesText(doc))}${doc?.bodyLength ? ` · ${count(doc.bodyLength)} ký tự` : ""}</p>
            <p class="note">Cập nhật ${esc(when(doc?.updatedAt))}${doc?.updatedBy ? ` · ${esc(doc.updatedBy)}` : ""}
                ${originLink(doc?.sourceUrl) ? ` · ${originLink(doc.sourceUrl)}` : ""}</p>
        </div>
        <div class="kb-doc-actions">
            <button class="btn sm" type="button" data-act="open" data-id="${id}">${ic("segment")}Xem các đoạn</button>
            ${actions}
        </div>
    </li>`;
}

/** One passage of a document: number, heading, whether the assistant searches it, the text. */
export function passageHtml(p, documentHidden = false) {
    const state = documentHidden ? `<span class="badge">${ic("visibility_off")}Tài liệu đang ẩn</span>`
        : p?.indexed ? `<span class="badge ok">${ic("check")}Trong chỉ mục</span>${p.embedded
            ? `<span class="badge">${ic("hub")}Có vector</span>` : `<span class="badge warn">Chưa có vector</span>`}`
        : `<span class="badge warn" title="Chờ đồng bộ, hoặc trùng nội dung với một đoạn khác (mỗi nội dung chỉ tìm một lần)">${ic("schedule")}Chưa vào chỉ mục</span>`;
    return `<li class="kb-passage">
        <p class="kb-passage-head"><span class="kb-num" aria-hidden="true">${Number(p?.chunkNo) + 1}</span>
            <b>${p?.heading ? esc(p.heading) : `<span class="note">Không có tiêu đề</span>`}</b>
            <span class="note">${count(p?.length)} ký tự</span>${state}</p>
        <p class="kb-passage-text">${esc(p?.content)}</p>
    </li>`;
}

// ---------------------------------------------------------------- "Thử hỏi"

/** "Trợ lý sẽ trả lời từ các đoạn này" or "… sẽ nói chưa tìm thấy", with why. */
export function verdictHtml(result) {
    const t = result?.thresholds || {};
    const why = `Cosine cao nhất ${decimal(result?.bestCosine)} (cần ${decimal(t.minVectorScore)}) · Từ khóa khớp cao nhất
        ${percent(result?.bestCoverage)} (cần ${percent(t.minKeywordCoverage)}) · ${esc(MODES[result?.mode] || result?.mode || "")}
        · ${count(result?.latencyMs)} ms`;
    return result?.confident
        ? `<p class="kb-verdict ok">${ic("check_circle")}<span><b>Trợ lý sẽ trả lời từ các đoạn này.</b><span class="note">${why}</span></span></p>`
        : `<p class="kb-verdict warn">${ic("help")}<span><b>Trợ lý sẽ nói chưa tìm thấy thông tin.</b><span class="note">${why}</span></span></p>`;
}

/** One passage found, with its measures. The title opens the document in "Tài liệu" (data-doc). */
export function hitHtml(hit) {
    const doc = Number(hit?.documentId);
    return `<li class="kb-hit">
        <span class="kb-num" aria-hidden="true">${Number(hit?.rank) || ""}</span>
        <div class="kb-hit-body">
            <p class="kb-hit-title">${sourceBadge(hit?.sourceType)}
                <button class="kb-linkish" type="button" data-doc="${doc}">${esc(hit?.title)}</button>${hit?.heading
                    && String(hit.heading).trim().toLowerCase() !== String(hit?.title ?? "").trim().toLowerCase()
                    ? `<span class="note"> › ${esc(hit.heading)}</span>` : ""}</p>
            <p class="kb-hit-text">${esc(hit?.excerpt)}</p>
            <p class="kb-metrics">
                <span title="Điểm sau khi trộn hai cách tìm (Reciprocal Rank Fusion)">Điểm ${decimal(hit?.score, 4)}</span>
                <span title="Độ giống nghĩa giữa câu hỏi và đoạn (0–1)">Cosine ${decimal(hit?.cosine)}</span>
                <span title="Phần từ của câu hỏi có trong đoạn">Từ khóa ${percent(hit?.coverage)}${hit?.phrase ? " · có cụm từ" : ""}</span>
                <span>${esc(ranksText(hit))}</span>
                ${originLink(hit?.sourceUrl) ? `<span>${originLink(hit.sourceUrl)}</span>` : ""}
            </p>
        </div>
    </li>`;
}

/**
 * The citations of a preview answer for a staff page: the links into the member site (/guides/…, /qa?…) dropped,
 * since staff accounts cannot open those pages; the official source stays.
 */
export function staffCitations(citations) {
    return (Array.isArray(citations) ? citations : []).map((c) => ({ ...c, link: isExternal(c?.link) ? c.link : null }));
}

/** The answer the assistant would give (read only). Follow-up questions become buttons that try them (data-try). */
export function previewHtml(message, { aiAnswers = true } = {}) {
    if (!message) return "";
    const type = message.answerType || "ANSWERED";
    const citations = staffCitations(message.citations);
    const followUps = (Array.isArray(message.followUps) ? message.followUps : []).filter((q) => typeof q === "string" && q.trim());
    const body = type === "ANSWERED"
        ? `<div class="as-answer">${answerHtml(message.text, citations, "pv")}</div>${citationsHtml(citations, "pv")}`
        : `<div class="as-answer">${answerHtml(message.text, [], "pv")}</div>`;
    return `<div class="kb-preview-head">${answerTypeBadge(type)}${message.emergency
            ? `<span class="badge crit">${ic("emergency")}Kèm số khẩn cấp</span>` : ""}${aiAnswers ? ""
            : `<span class="badge warn">Chưa có khóa AI: Trợ lý trích nguyên văn các đoạn</span>`}</div>
        ${body}
        ${followUps.length ? `<div class="kb-followups"><p class="note">Câu hỏi gợi ý tiếp theo:</p>${followUps.slice(0, 3)
            .map((q) => `<button class="btn sm" type="button" data-try="${esc(q)}">${ic("subdirectory_arrow_right")}${esc(q)}</button>`).join("")}</div>` : ""}`;
}

// ---------------------------------------------------------------- "Câu chưa trả lời được"

/** One answer the assistant could not give (or a Member disliked), with its buttons. Never who asked. */
export function gapHtml(gap, when = (iso) => String(iso ?? "")) {
    const id = Number(gap?.messageId);
    const question = gap?.question ?? "";
    const titles = Array.isArray(gap?.citedTitles) ? gap.citedTitles : [];
    const disliked = Number(gap?.feedback) === -1;
    return `<li class="kb-gap${gap?.reviewed ? " done" : ""}" data-id="${id}">
        <p class="kb-gap-meta">${answerTypeBadge(gap?.answerType)}${disliked
            ? `<span class="badge crit">${ic("thumb_down")}Thành viên chê</span>` : ""}${gap?.reviewed
            ? `<span class="badge ok">${ic("task_alt")}Đã xử lý</span>` : ""}<span class="note">${esc(when(gap?.createdAt))}</span></p>
        <p class="kb-gap-q">${question ? esc(question) : `<span class="note">Câu hỏi không còn lưu.</span>`}</p>
        ${gap?.excerpt ? `<details class="kb-gap-answer"><summary>Trợ lý đã trả lời</summary><p>${esc(gap.excerpt)}</p></details>` : ""}
        ${titles.length ? `<p class="note">Nguồn đã dẫn: ${titles.map(esc).join("; ")}</p>` : ""}
        <div class="kb-gap-actions">
            ${question ? `<button class="btn sm" type="button" data-act="try" data-id="${id}">${ic("science")}Thử hỏi câu này</button>
            <a class="btn sm" href="${esc(faqPrefillHref(question))}">${ic("quiz")}Tạo FAQ từ câu này</a>` : ""}
            <button class="btn sm ${gap?.reviewed ? "" : "pri"}" type="button" data-act="${gap?.reviewed ? "unreview" : "review"}"
                data-id="${id}">${ic(gap?.reviewed ? "undo" : "task_alt")}${gap?.reviewed ? "Bỏ đánh dấu" : "Đánh dấu đã xử lý"}</button>
        </div>
    </li>`;
}

/** ‹ Trang 2/5 › of a list ({ page, size, total }; page from 0); "" when one page holds everything. */
export function pagerHtml(list, label = "Phân trang") {
    const size = Number(list?.size) || 1;
    const total = Number(list?.total) || 0;
    const page = Number(list?.page) || 0;
    const pages = Math.max(1, Math.ceil(total / size));
    if (total <= size && page === 0) return "";
    return `<nav class="row mod-pager" aria-label="${esc(label)}">
        <button class="btn sm" type="button" data-page="${page - 1}" ${page <= 0 ? "disabled" : ""} aria-label="Trang trước">‹</button>
        <span class="note">Trang ${Math.min(page + 1, Math.max(pages, page + 1))}/${Math.max(pages, page + 1)}</span>
        <button class="btn sm" type="button" data-page="${page + 1}" ${page + 1 >= pages ? "disabled" : ""} aria-label="Trang sau">›</button>
    </nav>`;
}
