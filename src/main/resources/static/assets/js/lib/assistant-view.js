// What "Trợ lý Senpai" (/assistant, pages/assistant.js) draws from the server's answers: a message as safe HTML (the
// answer's text with its [n] markers turned into links to its sources, the sources list, follow-up questions, 👍/👎,
// the actions when nothing was found, the reading of a photographed letter), the limits line and the emergency
// numbers. Everything from the server goes through esc(); links are kept only when they are a path of this site or an
// http(s) address. No DOM here, so node --test checks it (src/test/js/assistant-view.test.mjs).
// API shapes: docs/assistant/assistant-design.md, section 6.
import { esc, ic } from "./ui.js";
import { faqHref, Q_MAX } from "./qa-state.js";

/** The question's length as the server checks it (spaces at both ends dropped). */
export const QUESTION_MIN = 2;
export const QUESTION_MAX = 500;
/** Photos of one letter sent at once. */
export const PHOTOS_MAX = 3;
/** "Đặt câu hỏi" takes a title of at most this many characters (BlogWriteRules). */
export const QA_TITLE_MAX = 150;

// LETTER: the reading of a letter the member sent earlier in the conversation, cited by a question about it (no link:
// the photos are not kept, the reading is the card above in the conversation). CONTACT: a number of the "Khẩn cấp"
// list (links to /emergency, "Nguồn gốc" is the official page the number was read on)
export const SOURCE_TYPES = { GUIDE: "Cẩm nang", FAQ: "Câu hỏi thường gặp", MANUAL: "Tài liệu", LETTER: "Giấy tờ bạn gửi",
    CONTACT: "Danh bạ Khẩn cấp" };
const SOURCE_ICONS = { GUIDE: "menu_book", FAQ: "quiz", MANUAL: "description", LETTER: "mail", CONTACT: "contact_phone" };

/** Shown under every answer written from the documents. */
export const DISCLAIMER = "Thông tin để tham khảo, thủ tục có thể khác tùy địa phương. Hãy kiểm tra lại với cơ quan liên quan.";
export const DOCUMENT_DISCLAIMER = "Bản dịch máy, chỉ để tham khảo, không có giá trị pháp lý. Nếu chưa chắc, hãy hỏi lại nơi gửi giấy tờ.";

const DIAL = /^[0-9#*+]{2,20}$/;
/** Used when the emergency numbers cannot be read (offline, server error): the two numbers every phone in Japan can call. */
export const FALLBACK_URGENT = Object.freeze([
    Object.freeze({ name: "Cảnh sát", phone: "110", dial: "110", description: "Tai nạn giao thông, trộm cướp, bị tấn công" }),
    Object.freeze({ name: "Cứu hỏa và cấp cứu", phone: "119", dial: "119", description: "Cháy, cần xe cấp cứu" })
]);

const WEB_ADDRESS = /https?:\/\/[^\s<>[\]]+[^\s<>.,;:!?)[\]'"]/g;
const MARKER = /\[(\d{1,2}(?:\s*,\s*\d{1,2})*)\]/g;
const BULLET = /^[-•*]\s+/;
const NUMBERED = /^\d{1,2}[.)]\s+/;

/** Characters of the question as the server counts them: spaces at both ends dropped. */
export const questionLength = (text) => String(text ?? "").replace(/^\s+|\s+$/g, "").length;

/** True when the question may be sent (2–500 characters). */
export function questionFits(text) {
    const n = questionLength(text);
    return n >= QUESTION_MIN && n <= QUESTION_MAX;
}

/** At most `max` characters, never cutting a character outside the Basic Multilingual Plane in half. */
export function cut(text, max) {
    const chars = [...String(text ?? "")];
    return chars.length <= max ? chars.join("") : chars.slice(0, max).join("");
}

/**
 * A link the page may draw: a path of this site ("/guides/12", "/qa?tab=faq&id=9") or an http(s) address; null for
 * anything else (javascript:, data:, "//other.site", backslashes, spaces, control characters).
 */
export function safeHref(url) {
    const text = String(url ?? "").trim();
    if (!text || /[\u0000- \u007f\\]/.test(text)) return null;
    if (/^\/(?![/])/.test(text)) return text;
    if (!/^https?:\/\//i.test(text)) return null;
    try {
        const parsed = new URL(text);
        return parsed.protocol === "http:" || parsed.protocol === "https:" ? parsed.href : null;
    } catch {
        return null;
    }
}

/** An address of another site (opened in a new tab). */
export const isExternal = (href) => /^https?:/i.test(String(href ?? ""));

/** Plain text as HTML: escaped, line breaks kept. */
export const plainHtml = (text) => esc(String(text ?? "").replace(/\r\n?/g, "\n")).replace(/\n/g, "<br>");

/** "Đặt câu hỏi" of Hỏi-Đáp with the question already typed (the page reads ?title=). */
export function askQaHref(question) {
    const title = cut(String(question ?? "").replace(/\s+/g, " ").trim(), QA_TITLE_MAX);
    return title ? `/qa/ask?${new URLSearchParams({ title })}` : "/qa/ask";
}

/** "Câu hỏi thường gặp" searching the question. */
export const faqSearchHref = (question) =>
    faqHref({ q: cut(String(question ?? "").replace(/\s+/g, " ").trim(), Q_MAX) });

/** The `tel:` link of a number ("#7119" → "tel:%237119"), or null when it is not a number one can dial. */
export function telHref(dial) {
    const text = String(dial ?? "").trim();
    return DIAL.test(text) ? `tel:${text.replace(/#/g, "%23")}` : null;
}

// ---------------------------------------------------------------- the answer's text

const citationMap = (citations) => {
    const map = new Map();
    (Array.isArray(citations) ? citations : []).forEach((c) => {
        const n = Number(c?.n);
        if (Number.isInteger(n) && n > 0 && !map.has(n)) map.set(n, c);
    });
    return map;
};

/** One [n] marker as a link to source n of this message (`prefix`-n); unknown numbers are dropped. */
function markerHtml(numbers, byN, prefix) {
    const links = numbers.split(",").map((part) => Number(part.trim()))
        .filter((n, i, all) => byN.has(n) && all.indexOf(n) === i)
        .map((n) => `<a class="as-cite" href="#${esc(prefix)}-${n}" data-cite="${n}"
            aria-label="Nguồn ${n}: ${esc(byN.get(n).title ?? "")}">${n}</a>`);
    return links.length ? `<sup class="as-cites">${links.join("")}</sup>` : "";
}

/** A line: escaped text, **bold**, web addresses as links (new tab), [n] markers as links to the sources. */
function inlineHtml(line, byN, prefix) {
    let html = "";
    let last = 0;
    const pattern = new RegExp(`${WEB_ADDRESS.source}|${MARKER.source}`, "g");
    for (const found of line.matchAll(pattern)) {
        html += textHtml(line.slice(last, found.index));
        if (found[1] !== undefined) {
            html += markerHtml(found[1], byN, prefix);
        } else {
            const href = safeHref(found[0]);
            html += href
                ? `<a href="${esc(href)}" target="_blank" rel="nofollow noopener noreferrer">${esc(found[0])}</a>`
                : esc(found[0]);
        }
        last = found.index + found[0].length;
    }
    return html + textHtml(line.slice(last));
}

/** Escaped text; **bold** kept as <strong> (the escaped text inside it cannot hold markup). */
const textHtml = (text) => esc(text).replace(/\*\*([^*\n]+?)\*\*/g, "<strong>$1</strong>");

/**
 * The answer's text as HTML: a blank line ends a paragraph, "- " / "• " lines become a list, "1. " lines a numbered
 * list, other line breaks are kept; [n] and [1, 2] link to the citations of this message (ids `prefix`-n).
 */
export function answerHtml(text, citations = [], prefix = "c") {
    const byN = citationMap(citations);
    const out = [];
    let paragraph = [];
    let list = null;            // { tag, items }
    const closeParagraph = () => {
        if (paragraph.length) out.push(`<p>${paragraph.join("<br>")}</p>`);
        paragraph = [];
    };
    const closeList = () => {
        if (list) out.push(`<${list.tag}>${list.items.map((item) => `<li>${item}</li>`).join("")}</${list.tag}>`);
        list = null;
    };
    for (const raw of String(text ?? "").replace(/\r\n?/g, "\n").split("\n")) {
        const line = raw.trim();
        const bullet = BULLET.test(line) ? "ul" : NUMBERED.test(line) ? "ol" : null;
        if (!line) {
            closeParagraph();
            closeList();
        } else if (bullet) {
            closeParagraph();
            if (list?.tag !== bullet) {
                closeList();
                list = { tag: bullet, items: [] };
            }
            list.items.push(inlineHtml(line.replace(bullet === "ul" ? BULLET : NUMBERED, ""), byN, prefix));
        } else {
            closeList();
            paragraph.push(inlineHtml(line, byN, prefix));
        }
    }
    closeParagraph();
    closeList();
    return out.join("");
}

/** The numbered sources of a message (or "Cẩm nang liên quan" of a letter); ids `prefix`-n for the [n] links. */
export function citationsHtml(citations, prefix = "c", heading = "Nguồn") {
    const items = [...citationMap(citations).entries()].sort((a, b) => a[0] - b[0]);
    if (!items.length) return "";
    return `<div class="as-sources">
        <p class="as-sources-title">${ic("library_books")}${esc(heading)}</p>
        <ol>${items.map(([n, c]) => sourceItem(n, c, prefix)).join("")}</ol>
    </div>`;
}

/** A heading worth showing after the title: a FAQ entry's heading is its question, the same as its title. */
export function otherHeading(title, heading) {
    const h = String(heading ?? "").trim();
    return h !== "" && h.toLowerCase() !== String(title ?? "").trim().toLowerCase();
}

function sourceItem(n, c, prefix) {
    const type = SOURCE_TYPES[c.sourceType] ? c.sourceType : "MANUAL";
    const link = safeHref(c.link);
    const origin = safeHref(c.sourceUrl);
    const title = esc(c.title || SOURCE_TYPES[type]);
    const name = link
        ? `<a class="as-src-title" href="${esc(link)}"${isExternal(link) ? ' target="_blank" rel="noopener noreferrer"' : ""}>${title}</a>`
        : `<span class="as-src-title">${title}</span>`;
    return `<li id="${esc(prefix)}-${n}" tabindex="-1">
        <span class="as-src-n" aria-hidden="true">${n}</span>
        <div class="as-src-body">
            <p>${name}${otherHeading(c.title, c.heading) ? `<span class="as-src-heading"> › ${esc(c.heading)}</span>` : ""}</p>
            <p class="as-src-meta"><span class="badge">${ic(SOURCE_ICONS[type])}${SOURCE_TYPES[type]}</span>
                ${origin && isExternal(origin) ? `<a class="link" href="${esc(origin)}" target="_blank" rel="noopener noreferrer">Nguồn gốc${ic("open_in_new")}</a>` : ""}</p>
        </div>
    </li>`;
}

/** Up to 3 follow-up questions as buttons that ask them (data-ask holds the question). */
export function followUpsHtml(followUps) {
    const questions = (Array.isArray(followUps) ? followUps : [])
        .filter((q) => typeof q === "string" && questionFits(q)).slice(0, 3);
    if (!questions.length) return "";
    return `<div class="as-followups" role="group" aria-label="Hỏi tiếp">
        ${questions.map((q) => `<button class="as-chip" type="button" data-ask="${esc(q)}">${ic("subdirectory_arrow_right")}<span>${esc(q)}</span></button>`).join("")}
    </div>`;
}

// ---------------------------------------------------------------- a photographed letter

const URGENCY = {
    HIGH: ["crit", "priority_high", "Cần xử lý sớm"],
    MEDIUM: ["warn", "schedule", "Nên xem sớm"],
    LOW: ["ok", "check_circle", "Không gấp"]
};

const list = (value) => (Array.isArray(value) ? value.filter((item) => item !== null && item !== undefined) : []);

/** "date — what" of a deadline or an amount ({date, what} / {amount, what}, or a plain string). */
function pairHtml(item, key) {
    if (typeof item !== "object") return esc(item);
    const lead = item[key] ? `<b>${esc(item[key])}</b>` : "";
    const what = item.what ? esc(item.what) : "";
    return [lead, what].filter(Boolean).join(" · ");
}

const section = (icon, title, body) => `<section class="as-doc-part"><h4>${ic(icon)}${esc(title)}</h4>${body}</section>`;

/** The reading of a letter: type, sender, urgency, summary, deadlines, amounts, what to do, translation, original. */
export function documentHtml(doc, prefix = "d") {
    if (!doc || typeof doc !== "object") return "";
    const urgency = URGENCY[doc.urgency];
    const deadlines = list(doc.deadlines);
    const amounts = list(doc.amounts);
    const actions = list(doc.actions);
    const related = list(doc.related);
    return `<div class="as-doc">
        <div class="as-doc-head">
            <span class="as-doc-icon" aria-hidden="true">${ic("description")}</span>
            <div class="as-doc-who">
                <p class="as-doc-type">${esc(doc.docType || "Giấy tờ")}</p>
                ${doc.sender ? `<p class="note">Nơi gửi: ${esc(doc.sender)}</p>` : ""}
            </div>
            ${urgency ? `<span class="badge ${urgency[0]}">${ic(urgency[1])}${urgency[2]}</span>` : ""}
        </div>
        ${doc.summary ? `<p class="as-doc-summary">${plainHtml(doc.summary)}</p>` : ""}
        ${deadlines.length ? section("event", "Hạn chót", `<ul>${deadlines.map((d) => `<li>${pairHtml(d, "date")}</li>`).join("")}</ul>`) : ""}
        ${amounts.length ? section("payments", "Số tiền", `<ul>${amounts.map((a) => `<li>${pairHtml(a, "amount")}</li>`).join("")}</ul>`) : ""}
        ${actions.length ? section("checklist", "Bạn cần làm", `<ol>${actions.map((a) => `<li>${pairHtml(a, "action")}</li>`).join("")}</ol>`) : ""}
        ${doc.translation ? section("translate", "Bản dịch", answerHtml(doc.translation, [], prefix)) : ""}
        ${doc.originalText ? `<details class="as-doc-orig"><summary>${ic("article")}Văn bản gốc (tiếng Nhật)</summary>
            <p class="ja" lang="ja">${plainHtml(doc.originalText)}</p></details>` : ""}
        <p class="note as-disclaimer">${ic("info")}${esc(DOCUMENT_DISCLAIMER)}</p>
        ${related.length ? citationsHtml(related, prefix, "Cẩm nang liên quan") : ""}
    </div>`;
}

// ---------------------------------------------------------------- messages

const FEEDBACK_TYPES = new Set(["ANSWERED", "NOT_FOUND"]);

/**
 * An answer the assistant wrote itself, without the knowledge base: ANSWERED without sources (a greeting, "cảm ơn",
 * asking to say more). It has no disclaimer and no 👍/👎.
 */
export const ownAnswer = (message) => (message?.answerType || "ANSWERED") === "ANSWERED"
    && message?.kind !== "DOCUMENT" && !(Array.isArray(message?.citations) && message.citations.length);

/**
 * 👍/👎 only under an answer to a question from the knowledge base (ANSWERED with sources or NOT_FOUND, saved: numeric
 * id); never under the reading of a letter, which the server refuses to rate (400 "Chỉ đánh giá được câu trả lời cho
 * câu hỏi."), nor under the assistant's own replies.
 */
const canRate = (message, type, id) => FEEDBACK_TYPES.has(type) && Number.isFinite(id) && message?.kind !== "DOCUMENT"
    && !ownAnswer(message);

/** 👍/👎 of an answer; `feedback` 1, -1 or null (the pressed one has aria-pressed="true"). */
export function feedbackHtml(feedback) {
    const button = (value, icon, label) => `<button class="as-fb" type="button" data-feedback="${value}"
        aria-pressed="${feedback === value}" title="${label}">${ic(icon)}<span class="sr-only">${label}</span></button>`;
    return `<div class="as-feedback" role="group" aria-label="Câu trả lời này có giúp được bạn không?">
        <span class="note">Có giúp được bạn không?</span>
        ${button(1, "thumb_up", "Có, hữu ích")}${button(-1, "thumb_down", "Chưa tốt")}
    </div>`;
}

/** The two numbers to call at once (URGENT group of /api/emergency-contacts), or 110 / 119 when it cannot be read. */
export function urgentContacts(payload) {
    const group = (Array.isArray(payload?.groups) ? payload.groups : []).find((g) => g?.category === "URGENT");
    const contacts = (Array.isArray(group?.contacts) ? group.contacts : []).filter((c) => c && telHref(c.dial));
    return contacts.length ? contacts : FALLBACK_URGENT;
}

const callable = (contacts) => {
    const usable = (Array.isArray(contacts) ? contacts : []).filter((c) => c && telHref(c.dial));
    return usable.length ? usable : FALLBACK_URGENT;
};

/** The tel: links the call buttons of `contacts` have, in order (to tell whether a drawn card shows other numbers). */
export const callNumbers = (contacts) => callable(contacts).map((c) => telHref(c.dial));

/** The big call buttons of the emergency card (the inside of `.as-calls`). */
export function callsHtml(contacts) {
    return callable(contacts).map((c) => `<a class="as-call" href="${esc(telHref(c.dial))}">
            <span class="as-call-num">${esc(c.phone || c.dial)}</span>
            <span class="as-call-name">${esc(c.name)}</span></a>`).join("");
}

/** The emergency card shown on top of an answer about an emergency: big call buttons and the "Khẩn cấp" page. */
export function emergencyCardHtml(contacts = FALLBACK_URGENT) {
    return `<div class="as-sos-head">${ic("emergency")}<p><b>Nếu đang nguy hiểm, hãy gọi ngay.</b>
            <span>Nói chậm: bạn ở đâu, chuyện gì đang xảy ra.</span></p></div>
        <div class="as-calls">${callsHtml(contacts)}</div>
        <a class="link" href="/emergency">${ic("sos")}Xem tất cả số khẩn cấp và câu nói khi gọi</a>`;
}

/**
 * One message of the conversation. `question` = the text of the question an answer replies to (for "Đặt câu hỏi cho
 * cộng đồng", "Tìm trong FAQ" and "Hỏi lại"); `pending` draws a question still being sent; `urgent` = the URGENT
 * numbers once read (the card is then drawn with them and marked data-filled; without them it shows 110 / 119 and the
 * page fills it in later); `afterLetter` = a letter was read earlier in the conversation (`letterBefore`): a NOT_FOUND
 * then offers neither the community nor the FAQ (the question is about that letter; the text says to send it again).
 */
export function messageHtml(message, { question = "", pending = false, urgent = null, afterLetter = false } = {}) {
    const id = Number(message?.id);
    const key = Number.isFinite(id) ? id : "new";
    if (message?.role === "USER") {
        const document = message.kind === "DOCUMENT";
        return `<div class="as-msg me${pending ? " pending" : ""}" data-id="${esc(key)}">
            <div class="as-bubble">${document ? ic("photo_library") : ""}${plainHtml(message.text)}</div>
            ${pending ? `<p class="note as-sending">Đang gửi…</p>` : ""}
        </div>`;
    }
    const type = message?.answerType || "ANSWERED";
    const prefix = `m${key}`;
    return `<article class="as-msg bot as-${esc(type.toLowerCase())}" data-id="${esc(key)}" aria-label="Trả lời của Trợ lý">
        <span class="as-avatar" aria-hidden="true">${ic("smart_toy")}</span>
        <div class="as-bubble">
            ${message?.emergency ? `<div class="as-sos" data-emergency${urgent ? " data-filled" : ""}>${emergencyCardHtml(urgent ?? FALLBACK_URGENT)}</div>` : ""}
            ${bodyHtml(message, type, prefix, question, afterLetter)}
            ${canRate(message, type, id) ? feedbackHtml(message.feedback ?? null) : ""}
        </div>
    </article>`;
}

/** The disclaimers of an answer: the machine-translation one when it cites the letter, the usual one for other sources. */
function disclaimersHtml(citations) {
    const types = (Array.isArray(citations) ? citations : []).map((c) => c?.sourceType);
    const letter = types.includes("LETTER");
    const others = !letter || types.some((t) => t !== "LETTER");
    return [letter ? DOCUMENT_DISCLAIMER : null, others ? DISCLAIMER : null].filter(Boolean)
        .map((line) => `<p class="note as-disclaimer">${ic("info")}${esc(line)}</p>`).join("");
}

function bodyHtml(message, type, prefix, question, afterLetter) {
    const text = message?.text ?? "";
    if (type === "NOT_FOUND" && afterLetter) {
        return `<div class="as-answer">${answerHtml(text, [], prefix)}</div>`;
    }
    if (type === "NOT_FOUND") {
        return `<div class="as-answer">${answerHtml(text, [], prefix)}</div>
            <div class="as-actions">
                <a class="btn sm pri" href="${esc(askQaHref(question))}">${ic("forum")}Đặt câu hỏi cho cộng đồng</a>
                <a class="btn sm" href="${esc(faqSearchHref(question))}">${ic("quiz")}Tìm trong Câu hỏi thường gặp</a>
            </div>`;
    }
    if (type === "REFUSED") {
        return `<p class="as-refused">${ic("block")}<span>${plainHtml(text)}</span></p>`;
    }
    if (type === "BUSY" || type === "ERROR") {
        const retry = message?.kind !== "DOCUMENT" && questionFits(question);
        return `<p class="as-problem">${ic(type === "BUSY" ? "hourglass_top" : "error")}<span>${plainHtml(text)}</span></p>
            ${retry ? `<div class="as-actions"><button class="btn sm" type="button" data-ask="${esc(question)}">${ic("refresh")}Hỏi lại</button></div>` : ""}
            ${message?.kind === "DOCUMENT" ? `<p class="note">Ảnh không được lưu lại: bạn chọn ảnh lần nữa để thử lại nhé.</p>` : ""}`;
    }
    if (message?.kind === "DOCUMENT" && message.document) {
        // The server's text of a reading is its summary, which the card already shows: the text only stands in for a
        // card without a summary.
        const summary = String(message.document.summary ?? "").trim();
        const lead = !summary && text.trim() ? `<div class="as-answer">${answerHtml(text, [], prefix)}</div>` : "";
        return `${lead}${documentHtml(message.document, prefix)}`;
    }
    return `<div class="as-answer">${answerHtml(text, message?.citations, prefix)}</div>
        ${citationsHtml(message?.citations, prefix)}
        ${followUpsHtml(message?.followUps)}
        ${ownAnswer(message) ? "" : disclaimersHtml(message?.citations)}`;
}

// ---------------------------------------------------------------- limits

/** "Còn 12 câu hỏi hôm nay" / "Bạn đã dùng hết 30 câu hỏi hôm nay." (null when the server did not say). */
export function questionsLeftText(limits) {
    const left = Number(limits?.questionsLeft);
    const perDay = Number(limits?.questionsPerDay);
    if (!Number.isFinite(left)) return null;
    return left > 0 ? `Còn ${left} câu hỏi hôm nay`
        : `Bạn đã dùng hết ${Number.isFinite(perDay) ? `${perDay} ` : ""}câu hỏi hôm nay. Hẹn bạn ngày mai nhé.`;
}

/** "Còn 4 lần đọc giấy tờ hôm nay" / "Hôm nay bạn đã dùng hết lượt đọc giấy tờ." (null when unknown). */
export function documentsLeftText(limits) {
    const left = Number(limits?.documentsLeft);
    if (!Number.isFinite(left)) return null;
    return left > 0 ? `Còn ${left} lần đọc giấy tờ hôm nay` : "Hôm nay bạn đã dùng hết lượt đọc giấy tờ.";
}

/** The question an answer at `index` of `messages` replies to: the closest USER text message before it. */
export function questionBefore(messages, index) {
    for (let i = index - 1; i >= 0; i -= 1) {
        if (messages[i]?.role === "USER") return messages[i].kind === "DOCUMENT" ? "" : String(messages[i].text ?? "");
    }
    return "";
}

/** True when a letter was read (an ANSWERED reading) before the message at `index` of `messages`. */
export function letterBefore(messages, index) {
    for (let i = Math.min(index, messages.length) - 1; i >= 0; i -= 1) {
        const m = messages[i];
        if (m?.role === "ASSISTANT" && m.kind === "DOCUMENT" && (m.answerType || "ANSWERED") === "ANSWERED") return true;
    }
    return false;
}
