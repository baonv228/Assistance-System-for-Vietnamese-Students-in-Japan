// "Trợ lý Senpai" (/assistant, Members; docs/assistant/assistant-design.md §6 and §8). A question about life or
// procedures in Japan is answered from Cẩm nang and the FAQ with its sources ([n] links, "Nguồn"), follow-up questions
// and 👍/👎; nothing found → "Đặt câu hỏi cho cộng đồng" / "Tìm trong Câu hỏi thường gặp"; an emergency → the call
// buttons on top. "Đọc giấy tờ": 1–3 photos of a Japanese letter, personal details covered by the member (the boxes are
// burnt into the copy that is sent; the original never leaves the device), read and summarised in Vietnamese.
// Address: /assistant (a new conversation), ?c=<id> (one conversation), ?q=<text> (typed into the box, never sent by
// itself). Everything the server sends goes through esc() in lib/assistant-view.js, which node --test checks.
import { apiClient, ApiError } from "../api/client.js";
import { mountSiteHeader, showSiteNotice } from "../components/site-header.js";
import {
    callNumbers, callsHtml, documentsLeftText, letterBefore, messageHtml, PHOTOS_MAX, QUESTION_MAX, QUESTION_MIN,
    questionBefore, questionFits, questionLength, questionsLeftText, urgentContacts
} from "../lib/assistant-view.js";
import { touchOnly } from "../lib/device.js";
import { isImageFile, unreadableImage } from "../lib/media-files.js";
import {
    addRect, burnRects, clampRect, edit, isTooSmall, KEY_STEP, outputSize, rectFromPoints, startBox, stepBox, toDisplay,
    toNatural, undo
} from "../lib/redact.js";
import { esc, fullDate, ic, loginUrl, timeAgo } from "../lib/ui.js";

const $ = (selector) => document.querySelector(selector);
const els = {
    log: $("#log"), thinking: $("#thinking"), thinkingText: $("#thinking-text"), composer: $("#composer"),
    question: $("#question"), send: $("#send"), sendError: $("#send-error"), counter: $("#counter"), left: $("#left"),
    readDoc: $("#read-doc"), docFiles: $("#doc-files"), quoted: $("#quoted"), loadError: $("#load-error"),
    title: $("#as-title"), del: $("#delete"), history: $("#open-history"), sheet: $("#history-sheet"),
    deleteDlg: $("#delete-dlg")
};
const mask = {
    dlg: $("#mask-dlg"), pages: $("#mask-pages"), stage: $("#mask-stage"), canvas: $("#mask-canvas"),
    undo: $("#mask-undo"), clear: $("#mask-clear"), remove: $("#mask-remove"), count: $("#mask-count"),
    error: $("#mask-error"), send: $("#mask-send"), sendLabel: $("#mask-send-label"), docLeft: $("#doc-left"),
    keys: $("#mask-keys")
};

const PAGE_TITLE = "Trợ lý Senpai";
/** The box keeps what was typed when the session ended, for this member only, until they are back. */
const DRAFT_KEY = "asvsj.assistantDraft";
/** The overview lists the newest 20 conversations; "Xem thêm" asks the next pages. */
const LIST_PAGE = 20;
/** After this long the waiting line says the answer is still coming. */
const SLOW_MS = 9000;
const smooth = () => (matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth");

let user = null;
let overview = null;        // { aiEnabled, documentsEnabled, limits, keepDays, suggestions }
let conversation = null;    // { id, title, messages } on screen; null = a new conversation
let view = 0;               // changes whenever another conversation is shown: an answer for an older view is not drawn
let showing = null;         // id of the conversation on screen or being loaded; null = a new conversation
let busy = false;           // a question or a letter on its way (the server takes one at a time)
let slowTimer = 0;
let list = { items: [], page: 0, hasMore: false, loading: false };
let urgent = null;          // promise of the URGENT numbers of /api/emergency-contacts (null when it failed)
let urgentNow = null;       // those numbers once read: new emergency cards are drawn with them straight away
// A question that failed after its conversation left the screen waits here, by conversation id (0 = a new one), and
// comes back in the box when that conversation is shown again with an empty box.
const unsent = new Map();
// photos: { canvas, width, height, rects, past }; cursor = the keyboard box of the current page (photo pixels);
// revision changes with every change of the photos or boxes (a send prepared before it is not sent).
let doc = { photos: [], current: 0, drawing: null, cursor: null, revision: 0, sending: false };

// ------------------------------------------------------------------ start

async function start() {
    user = await mountSiteHeader("assistant");
    if (!user) {                       // shown again from the history after the session ended
        location.replace(loginUrl());
        return;
    }
    bindComposer();
    bindLog();
    bindConversations();
    bindDelete();
    bindDocuments();
    window.addEventListener("popstate", () => openFromAddress(false));
    if (!(await loadOverview())) return;
    list = {
        items: Array.isArray(overview.conversations) ? overview.conversations : [],
        page: 0,
        hasMore: (overview.conversations?.length ?? 0) >= LIST_PAGE,
        loading: false
    };
    renderList();
    loadUrgent();                       // so the first emergency card already shows the numbers of the server
    await openFromAddress(true);
}

async function loadOverview() {
    els.loadError.hidden = true;
    try {
        overview = await apiClient.assistantOverview();
    } catch (error) {
        if (error instanceof ApiError && error.status === 401) {
            location.replace(loginUrl());
            return false;
        }
        els.loadError.innerHTML = `${esc(error.message || "Chưa tải được Trợ lý.")}
            <button class="link" type="button" data-reload>Thử lại</button>`;
        els.loadError.hidden = false;
        els.loadError.querySelector("[data-reload]").addEventListener("click", () => location.reload());
        els.composer.hidden = true;
        return false;
    }
    els.quoted.hidden = overview.aiEnabled !== false;
    els.readDoc.hidden = !documentsAvailable();
    updateLimits(overview.limits);
    return true;
}

/** "Đọc giấy tờ" needs the setting on and the AI connected. */
const documentsAvailable = () => Boolean(overview?.documentsEnabled) && overview?.aiEnabled !== false;

/** ?c= opens a conversation, ?q= is typed into the box (then dropped from the address); else a new conversation. */
async function openFromAddress(initial) {
    const params = new URLSearchParams(location.search);
    const id = Number(params.get("c"));
    const q = params.get("q");
    if (initial && q && q.trim()) {
        setBox(q.slice(0, 2000));
    } else if (initial) {
        restoreDraft();
    }
    if (params.has("q")) {
        params.delete("q");
        history.replaceState(history.state, "", addressOf(params));
    }
    if (Number.isSafeInteger(id) && id > 0) {
        if (id !== conversation?.id) await showConversation(id, { push: false });
    } else {
        showNew({ push: false });
    }
    if (initial && (!touchOnly() || (q && q.trim()))) els.question.focus({ preventScroll: true });
}

const addressOf = (params) => {
    const query = params.toString();
    return `/assistant${query ? `?${query}` : ""}`;
};

// ------------------------------------------------------------------ what is on screen

/** A new conversation: the welcome, suggestions and notices. */
function showNew({ push }) {
    view += 1;
    showing = null;
    conversation = null;
    setHeading(PAGE_TITLE);
    els.del.hidden = true;
    setLog(welcomeHtml(), true);
    markCurrent();
    restoreUnsent(null);
    if (push && location.search) history.pushState(null, "", "/assistant");
}

async function showConversation(id, { push }) {
    const mine = ++view;
    showing = id;
    conversation = null;
    els.del.hidden = true;
    setLog(`<p class="note as-loading" role="status">Đang tải cuộc trò chuyện…</p>`, true);
    markCurrent(id);
    try {
        const loaded = await apiClient.assistantConversation(id);
        if (mine !== view) return;
        conversation = { id: loaded.id, title: loaded.title, messages: Array.isArray(loaded.messages) ? loaded.messages : [] };
        if (push) history.pushState(null, "", `/assistant?c=${encodeURIComponent(loaded.id)}`);
        drawConversation();
    } catch (error) {
        if (mine !== view) return;
        if (error instanceof ApiError && error.status === 401) {
            sessionEnded();
            setLog(`<p class="alert error" role="alert">${esc(error.message)}</p>`, true);
            return;
        }
        if (error instanceof ApiError && error.status === 404) {
            showSiteNotice(error.message || "Không tìm thấy cuộc trò chuyện.", "error", "crit");
            dropFromList(id);
            history.replaceState(null, "", "/assistant");
            showNew({ push: false });
            return;
        }
        setLog(`<div class="alert error" role="alert">${esc(error.message)}
            <button class="link" type="button" data-reopen="${esc(id)}">Thử lại</button></div>`, true);
    }
}

function drawConversation() {
    setHeading(conversation.title || PAGE_TITLE);
    els.del.hidden = false;
    const messages = conversation.messages;
    setLog(messages.length
        ? messages.map((m, i) => messageHtml(m, {
            question: questionBefore(messages, i), urgent: urgentNow, afterLetter: letterBefore(messages, i)
        })).join("")
        : welcomeHtml(), true);
    fillEmergency();
    markCurrent();
    restoreUnsent(conversation.id);
    // the latest question and the start of its answer in sight
    const lastQuestion = [...els.log.querySelectorAll(".as-msg.me")].pop();
    (lastQuestion || els.log.lastElementChild)?.scrollIntoView({ block: "start" });
}

function setHeading(title) {
    els.title.textContent = title;
    els.title.title = title;
    document.title = title === PAGE_TITLE ? "Trợ lý Senpai – Senpai ơi" : `${title} – Trợ lý Senpai`;
}

/** Replaces the whole log; `quiet` keeps screen readers from reading a whole conversation out on opening it. */
function setLog(html, quiet = false) {
    if (quiet) els.log.setAttribute("aria-live", "off");
    els.log.innerHTML = html;
    if (quiet) setTimeout(() => els.log.setAttribute("aria-live", "polite"), 100);
}

function welcomeHtml() {
    const name = String(user?.displayName || "").trim().split(/\s+/).pop() || "bạn";
    const suggestions = (Array.isArray(overview?.suggestions) ? overview.suggestions : [])
        .filter((q) => typeof q === "string" && questionFits(q)).slice(0, 6);
    return `<div class="as-welcome">
        <span class="as-welcome-icon" aria-hidden="true">${ic("smart_toy")}</span>
        <h2>Chào ${esc(name)}, mình là Trợ lý Senpai</h2>
        <p>Mình trả lời câu hỏi về thủ tục và đời sống ở Nhật bằng tiếng Việt, dựa trên Cẩm nang và Câu hỏi thường gặp của
            Senpai ơi, kèm nguồn để bạn kiểm tra.${documentsAvailable()
                ? " Mình cũng đọc và tóm tắt giúp giấy tờ tiếng Nhật: bấm “Đọc giấy tờ”." : ""}</p>
        ${suggestions.length ? `<div class="as-suggest" role="group" aria-label="Gợi ý câu hỏi">
            ${suggestions.map((q) => `<button class="as-chip" type="button" data-ask="${esc(q)}">${ic("help")}<span>${esc(q)}</span></button>`).join("")}
        </div>` : ""}
    </div>`;
}

/** The URGENT numbers of /api/emergency-contacts, read once (null when they cannot be read: asked again next time). */
function loadUrgent() {
    urgent ??= apiClient.emergencyContacts().then(urgentContacts).then((contacts) => {
        urgentNow = contacts;
        return contacts;
    }).catch(() => {
        urgent = null;
        return null;
    });
    return urgent;
}

/**
 * Emergency cards drawn before the URGENT numbers were read show 110 / 119: once read, only their call buttons are
 * replaced, and only when the numbers differ (the log stays a live region throughout, so the answer itself is read out).
 */
function fillEmergency() {
    const boxes = [...els.log.querySelectorAll("[data-emergency]:not([data-filled])")];
    if (!boxes.length) return;
    loadUrgent().then((contacts) => {
        if (!contacts) return;
        const numbers = callNumbers(contacts).join(" ");
        boxes.forEach((box) => {
            if (!box.isConnected || box.hasAttribute("data-filled")) return;
            box.dataset.filled = "";
            const calls = box.querySelector(".as-calls");
            const shown = [...(calls?.querySelectorAll(".as-call") ?? [])].map((a) => a.getAttribute("href")).join(" ");
            if (calls && shown !== numbers) calls.innerHTML = callsHtml(contacts);
        });
    });
}

// ------------------------------------------------------------------ asking

function bindComposer() {
    // the keyboard's Enter key says what it does: a new line on a touch screen (see below), else "send"
    if (touchOnly()) els.question.enterKeyHint = "enter";
    els.composer.addEventListener("submit", (event) => {
        event.preventDefault();
        sendBox();
    });
    els.question.addEventListener("keydown", (event) => {
        if (event.key !== "Enter" || event.shiftKey || event.altKey || event.isComposing || event.keyCode === 229) return;
        // Enter sends on a computer; on a touch screen it makes a new line and only the button (or Ctrl+Enter) sends
        if (touchOnly() && !event.ctrlKey && !event.metaKey) return;
        event.preventDefault();
        sendBox();
    });
    els.question.addEventListener("input", () => {
        fitBox();
        syncBox();
    });
    els.question.addEventListener("focus", typing);
    els.question.addEventListener("blur", () => setTimeout(typing, 50));
    window.addEventListener("resize", fitBox);
    syncBox();
}

/** Phones: the tab bar hides while the member types (it would sit on or above the keyboard). */
function typing() {
    document.body.classList.toggle("as-typing", touchOnly() && document.activeElement === els.question);
}

function sendBox() {
    if (!els.question.value.trim()) {
        els.question.focus();
        return;
    }
    ask(els.question.value, { fromBox: true });
}

function setBox(text) {
    els.question.value = text;
    fitBox();
    syncBox();
}

/** The box grows with its text up to 200 px (then scrolls). */
function fitBox() {
    els.question.style.height = "auto";
    const height = els.question.scrollHeight;
    els.question.style.height = `${Math.min(height, 200)}px`;
    els.question.style.overflowY = height > 200 ? "auto" : "hidden";
}

function syncBox() {
    const n = questionLength(els.question.value);
    els.counter.textContent = `${n}/${QUESTION_MAX}`;
    els.counter.classList.toggle("over", n > QUESTION_MAX);
    els.send.disabled = busy || n < QUESTION_MIN || n > QUESTION_MAX || outOfQuestions();
    els.del.disabled = busy;
}

const outOfQuestions = () => Number(overview?.limits?.questionsLeft) <= 0;

function updateLimits(limits) {
    if (!limits || typeof limits !== "object") return;
    if (overview) overview.limits = limits;
    els.left.textContent = questionsLeftText(limits) ?? "";
    els.left.classList.toggle("out", Number(limits.questionsLeft) <= 0);
    mask.docLeft.textContent = documentsLeftText(limits) ?? "";
    syncBox();
}

/** Sends a question (typed, a suggestion, a follow-up or "Hỏi lại"). */
async function ask(raw, { fromBox = false } = {}) {
    const question = String(raw ?? "").replace(/^\s+|\s+$/g, "").replace(/\r\n?/g, "\n");
    if (busy) {
        showSendError("Bạn đợi câu trả lời trước xong đã nhé.");
        return;
    }
    if (!questionFits(question)) {
        showSendError(`Câu hỏi cần từ ${QUESTION_MIN} đến ${QUESTION_MAX} ký tự.`);
        els.question.focus();
        return;
    }
    if (outOfQuestions()) {
        showSendError(questionsLeftText(overview.limits));
        return;
    }
    hideSendError();
    if (fromBox) setBox("");
    const mine = view;
    const sentTo = conversation?.id ?? null;
    const pending = addPending({ role: "USER", kind: "TEXT", text: question });
    setBusy(true, "Senpai đang tìm trong Cẩm nang…");
    try {
        const result = await apiClient.askAssistant({ conversationId: sentTo, question });
        received(result, mine, pending);
    } catch (error) {
        failed(error, { mine, sentTo, pending, question });
    } finally {
        setBusy(false);
    }
}

/** The member's question (or letter) shown at once while the answer is on its way. */
function addPending(message) {
    if (!conversation) els.log.querySelector(".as-welcome")?.remove();
    els.log.insertAdjacentHTML("beforeend", messageHtml(message, { pending: true }));
    const pending = els.log.lastElementChild;
    pending.scrollIntoView({ block: "nearest", behavior: smooth() });
    return pending;
}

function setBusy(on, text = "") {
    busy = on;
    clearTimeout(slowTimer);
    if (on) {
        els.thinkingText.textContent = text;
        els.thinking.hidden = false;
        slowTimer = setTimeout(() => {
            els.thinkingText.textContent = "Senpai vẫn đang soạn câu trả lời, bạn chờ thêm chút nhé…";
        }, SLOW_MS);
    } else {
        els.thinking.hidden = true;
        els.thinkingText.textContent = "";
    }
    els.question.readOnly = on;
    els.composer.setAttribute("aria-busy", String(on));
    els.readDoc.disabled = on;
    els.log.querySelectorAll("[data-ask]").forEach((button) => { button.disabled = on; });
    syncBox();
}

/** The answer of the server: { conversationId, title, question, answer, limits }. */
function received(result, mine, pending) {
    updateLimits(result.limits);
    const updatedAt = result.answer?.createdAt || new Date().toISOString();
    upsertListItem({ id: result.conversationId, title: result.title, updatedAt });
    if (mine !== view) {                // another conversation was opened meanwhile: this one is in the list
        pending.remove();
        if (conversation?.id === result.conversationId) {   // ...and it is on screen again, read before the answer
            const known = new Set(conversation.messages.map((m) => m?.id));
            const missing = [result.question, result.answer].filter((m) => m && !known.has(m.id));
            if (missing.length) {
                conversation.messages.push(...missing);
                drawConversation();
            }
        } else {
            showSiteNotice(`Trợ lý đã trả lời trong “${result.title || "cuộc trò chuyện trước"}”.`, "smart_toy");
        }
        return;
    }
    if (!conversation) {
        conversation = { id: result.conversationId, title: result.title, messages: [] };
        showing = conversation.id;
        history.replaceState(null, "", `/assistant?c=${encodeURIComponent(result.conversationId)}`);
        setHeading(result.title || PAGE_TITLE);
        els.del.hidden = false;
    }
    conversation.messages.push(result.question, result.answer);
    // the question stays where it is (screen readers do not read it twice); a letter's line comes from the server
    if (result.question?.kind === "DOCUMENT") {
        pending.outerHTML = messageHtml(result.question);
    } else {
        pending.classList.remove("pending");
        pending.dataset.id = String(result.question?.id ?? "");
        pending.querySelector(".as-sending")?.remove();
    }
    const asked = result.question?.kind === "DOCUMENT" ? "" : String(result.question?.text ?? "");
    // an emergency card comes with the answer, already holding the numbers when they were read (nothing redrawn after)
    const afterLetter = letterBefore(conversation.messages, conversation.messages.length - 1);
    els.log.insertAdjacentHTML("beforeend",
        messageHtml(result.answer, { question: asked, urgent: urgentNow, afterLetter }));
    const answer = els.log.lastElementChild;
    fillEmergency();
    markCurrent();
    answer.scrollIntoView({ block: "start", behavior: smooth() });
    if (result.answer?.answerType === "BUSY" || result.answer?.answerType === "ERROR") syncBox();
}

/**
 * A question or letter the server did not take. While the conversation it was sent to (`sentTo`, null = a new one) is
 * on screen: its text back in the box, the reason above it. When the member opened another conversation meanwhile, that
 * one is left as it is (`failedElsewhere`).
 */
function failed(error, { mine, sentTo, pending, question = "", document: isDocument = false }) {
    pending.remove();
    const status = error instanceof ApiError ? error.status : 0;
    const message = error?.message || "Có lỗi xảy ra, vui lòng thử lại.";
    if (isDocument && status === 403 && overview) {    // "Chức năng đọc giấy tờ đang tắt." (for every conversation)
        overview.documentsEnabled = false;
        els.readDoc.hidden = true;
    }
    if (status === 429) refreshLimits();
    if (showing !== sentTo) {
        failedElsewhere(status, message, { sentTo, question, isDocument });
        return;
    }
    if (mine === view && !conversation && !els.log.querySelector(".as-msg")) setLog(welcomeHtml(), true);
    if (!isDocument && !els.question.value.trim()) setBox(question);
    if (status === 401) {
        sessionEnded();
        return;
    }
    if (status === 409 && sentTo !== null) {
        showSendError(message, `<button class="link" type="button" data-new-keep>Bắt đầu cuộc trò chuyện mới</button>`);
        return;
    }
    if (status === 404 && sentTo !== null) {        // deleted meanwhile (another tab, or kept too long)
        dropFromList(sentTo);
        history.replaceState(null, "", "/assistant");
        showNew({ push: false });
        showSendError("Cuộc trò chuyện này không còn nữa. Câu hỏi của bạn vẫn ở trong ô, bạn gửi lại nhé.");
        return;
    }
    showSendError(isDocument && status !== 403 ? `${message} ${PHOTOS_NOT_KEPT}` : message);
}

const PHOTOS_NOT_KEPT = "Ảnh không được lưu lại: bạn chọn ảnh lần nữa để thử lại nhé.";

/**
 * The question (or letter) failed after the member opened another conversation: the one on screen and its box stay as
 * they are; a notice says what happened and the question waits for its own conversation (a deleted one: for a new one).
 */
function failedElsewhere(status, message, { sentTo, question, isDocument }) {
    const keep = !isDocument && Boolean(question);
    if (status === 404 && sentTo !== null) {          // deleted meanwhile (another tab, or kept too long)
        dropFromList(sentTo);
        if (keep) unsent.set(0, question);
        showSiteNotice(`Cuộc trò chuyện bạn vừa hỏi không còn nữa.${keep
            ? " Câu hỏi của bạn sẽ có sẵn trong ô khi bạn bắt đầu cuộc trò chuyện mới." : ""}`, "error", "crit");
        return;
    }
    if (keep) unsent.set(sentTo ?? 0, question);
    if (status === 401) {
        sessionEnded();
        return;
    }
    const title = list.items.find((c) => c.id === sentTo)?.title;
    const where = sentTo === null ? "cuộc trò chuyện mới" : `“${title || "cuộc trò chuyện trước"}”`;
    showSiteNotice(`Chưa gửi được ${isDocument ? "ảnh giấy tờ" : "câu hỏi"} trong ${where}: ${message}${isDocument
        ? ` ${PHOTOS_NOT_KEPT}` : " Câu hỏi sẽ có sẵn trong ô khi bạn mở lại cuộc trò chuyện đó."}`, "error", "crit");
}

async function refreshLimits() {
    try {
        updateLimits((await apiClient.assistantOverview()).limits);
    } catch {
        // the line keeps what it had
    }
}

function showSendError(text, actionHtml = "") {
    els.sendError.innerHTML = `${esc(text)}${actionHtml ? ` ${actionHtml}` : ""}`;
    els.sendError.hidden = false;
}

function hideSendError() {
    els.sendError.hidden = true;
    els.sendError.textContent = "";
}

/** The session ended: what is typed is kept for this member and they sign in again (coming back here). */
function sessionEnded() {
    saveDraft(els.question.value);
    showSendError("Phiên đăng nhập đã hết. Câu bạn đang gõ được giữ lại.",
        `<a class="link" href="${esc(loginUrl())}">Đăng nhập lại</a>`);
}

function saveDraft(text) {
    if (!text?.trim()) return;
    try {
        sessionStorage.setItem(DRAFT_KEY, JSON.stringify({ userId: user?.id ?? null, text }));
    } catch {
        // storage blocked
    }
}

/** A question that failed while another conversation was on screen, back in the box of its own (`id` null = new). */
function restoreUnsent(id) {
    const key = id ?? 0;
    if (!unsent.has(key) || els.question.value.trim()) return;
    setBox(unsent.get(key));
    unsent.delete(key);
}

function restoreDraft() {
    try {
        const saved = JSON.parse(sessionStorage.getItem(DRAFT_KEY) || "null");
        sessionStorage.removeItem(DRAFT_KEY);
        if (saved && saved.userId === (user?.id ?? null) && typeof saved.text === "string") setBox(saved.text.slice(0, 2000));
    } catch {
        // nothing kept
    }
}

// ------------------------------------------------------------------ inside the log

function bindLog() {
    els.log.addEventListener("click", (event) => {
        const cite = event.target.closest(".as-cite");
        if (cite) {
            event.preventDefault();
            showSource(cite);
            return;
        }
        const askButton = event.target.closest("[data-ask]");
        if (askButton) {
            ask(askButton.dataset.ask);
            return;
        }
        const fb = event.target.closest(".as-fb");
        if (fb) {
            feedback(fb);
            return;
        }
        const reopen = event.target.closest("[data-reopen]");
        if (reopen) showConversation(Number(reopen.dataset.reopen), { push: false });
    });
    els.sendError.addEventListener("click", (event) => {
        if (!event.target.closest("[data-new-keep]")) return;
        hideSendError();
        showNew({ push: true });
        els.question.focus();
    });
}

/** [n]: the source n of that answer comes into view and takes the focus (the address is left alone). */
function showSource(cite) {
    const target = document.getElementById(cite.getAttribute("href").slice(1));
    if (!target) return;
    target.scrollIntoView({ block: "nearest", behavior: smooth() });
    target.focus({ preventScroll: true });
    target.classList.remove("flash");
    void target.offsetWidth;            // restart the highlight
    target.classList.add("flash");
}

/** 👍/👎: pressing the pressed one again takes it back (value 0). */
async function feedback(button) {
    const message = button.closest(".as-msg");
    const id = Number(message?.dataset.id);
    if (!Number.isSafeInteger(id)) return;
    const value = Number(button.dataset.feedback);
    const next = button.getAttribute("aria-pressed") === "true" ? 0 : value;
    const buttons = [...message.querySelectorAll(".as-fb")];
    buttons.forEach((b) => { b.disabled = true; });
    try {
        const result = await apiClient.assistantFeedback(id, next);
        const chosen = result?.feedback ?? null;
        buttons.forEach((b) => b.setAttribute("aria-pressed", String(Number(b.dataset.feedback) === chosen)));
        const stored = conversation?.messages.find((m) => m?.id === id);
        if (stored) stored.feedback = chosen;
        const note = message.querySelector(".as-feedback .note");
        if (note) note.textContent = chosen ? "Cảm ơn bạn đã cho biết." : "Có giúp được bạn không?";
    } catch (error) {
        if (error instanceof ApiError && error.status === 401) sessionEnded();
        else showSiteNotice(error.message || "Chưa lưu được góp ý.", "error", "crit");
    } finally {
        buttons.forEach((b) => { b.disabled = false; });
    }
}

// ------------------------------------------------------------------ conversations

function bindConversations() {
    document.querySelectorAll("[data-convs]").forEach((box) => box.addEventListener("click", (event) => {
        if (event.target.closest("[data-more]")) {
            loadMore();
            return;
        }
        const link = event.target.closest(".as-conv");
        if (!link || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        const id = Number(link.dataset.id);
        closeSheet(true);
        if (id !== conversation?.id) {
            showConversation(id, { push: true }).then(() => els.title.focus({ preventScroll: true }));
        }
    }));
    document.querySelectorAll("[data-new]").forEach((button) => button.addEventListener("click", () => {
        closeSheet(true);
        hideSendError();
        showNew({ push: true });
        els.question.focus();
    }));
    els.title.tabIndex = -1;
    els.history.addEventListener("click", () => {
        els.sheet.showModal();
        (els.sheet.querySelector(".as-conv[aria-current='page']") || els.sheet.querySelector("[data-new]"))?.focus();
    });
    els.sheet.querySelector("[data-close]").addEventListener("click", () => closeSheet(false));
    els.sheet.addEventListener("click", (event) => {
        if (event.target === els.sheet) closeSheet(false);          // the backdrop
    });
}

/** Closes the phone sheet; the focus goes back to "Lịch sử" unless a conversation was chosen (`chosen`). */
function closeSheet(chosen) {
    if (!els.sheet.open) return;
    els.sheet.close();
    if (!chosen) els.history.focus();
}

/**
 * Draws both lists (side column and phone sheet). The keyboard's focus stays where it was: on the same conversation, on
 * "Xem thêm" (after it loaded: on the first conversation it added, `firstNew`), else on the list's first conversation
 * or "Cuộc trò chuyện mới" when the one it was on is gone.
 */
function renderList({ firstNew = -1 } = {}) {
    const focus = listFocus();
    const items = list.items;
    const keepDays = Number(overview?.keepDays) || 30;
    // while loading "Xem thêm" stays focusable (aria-disabled): a disabled button would drop the focus
    const html = `${items.length
        ? `<ul class="as-conv-list">${items.map(conversationItem).join("")}</ul>`
        : '<p class="note as-convs-empty">Chưa có cuộc trò chuyện nào.</p>'}
        ${list.hasMore ? `<button class="btn sm as-more" type="button" data-more aria-disabled="${list.loading}">${list.loading
            ? "Đang tải…" : "Xem thêm"}</button>` : ""}
        <p class="note as-convs-empty">Cuộc trò chuyện được giữ ${keepDays} ngày.</p>`;
    document.querySelectorAll("[data-convs]").forEach((box) => { box.innerHTML = html; });
    markCurrent();
    if (!focus) return;
    const { box } = focus;
    const conv = (id) => [...box.querySelectorAll(".as-conv")].find((link) => link.dataset.id === id);
    const target = (focus.id && conv(focus.id))
        || (focus.more && ((firstNew >= 0 && box.querySelectorAll(".as-conv")[firstNew]) || box.querySelector("[data-more]")))
        || box.querySelector(".as-conv")
        || box.parentElement?.querySelector("[data-new]");
    target?.focus();
}

/** Where the keyboard's focus is in a conversation list, if it is in one: { box, id } or { box, more }. */
function listFocus() {
    const active = document.activeElement;
    const box = active?.closest?.("[data-convs]");
    if (!box) return null;
    return { box, id: active.matches(".as-conv") ? active.dataset.id : null, more: active.matches("[data-more]") };
}

function conversationItem(c) {
    const when = c.updatedAt ? `<time class="note" datetime="${esc(c.updatedAt)}" title="${esc(fullDate(c.updatedAt))}">${esc(timeAgo(c.updatedAt))}</time>` : "";
    return `<li><a class="as-conv" href="/assistant?c=${encodeURIComponent(c.id)}" data-id="${esc(c.id)}">
        <span class="as-conv-title">${esc(c.title || "Cuộc trò chuyện")}</span>${when}</a></li>`;
}

/** The conversation on screen is marked in both lists. */
function markCurrent(id = conversation?.id) {
    document.querySelectorAll(".as-conv").forEach((link) => {
        if (Number(link.dataset.id) === id) link.setAttribute("aria-current", "page");
        else link.removeAttribute("aria-current");
    });
}

function upsertListItem(item) {
    if (!item?.id) return;
    list.items = [item, ...list.items.filter((c) => c.id !== item.id)];
    renderList();
}

function dropFromList(id) {
    list.items = list.items.filter((c) => c.id !== id);
    renderList();
}

async function loadMore() {
    if (list.loading) return;
    list.loading = true;
    renderList();
    const firstNew = list.items.length;
    let added = false;
    try {
        const next = await apiClient.assistantConversations(list.page + 1);
        const known = new Set(list.items.map((c) => c.id));
        list.items = [...list.items, ...(Array.isArray(next?.items) ? next.items : []).filter((c) => !known.has(c.id))];
        list.page = Number.isInteger(next?.page) ? next.page : list.page + 1;
        list.hasMore = Boolean(next?.hasMore);
        added = list.items.length > firstNew;
    } catch (error) {
        if (error instanceof ApiError && error.status === 401) sessionEnded();
        else showSiteNotice(error.message || "Chưa tải được thêm.", "error", "crit");
    } finally {
        list.loading = false;
        renderList({ firstNew: added ? firstNew : -1 });
    }
}

function bindDelete() {
    els.del.addEventListener("click", () => {
        if (!conversation || busy) return;
        els.deleteDlg.returnValue = "";
        els.deleteDlg.showModal();
    });
    els.deleteDlg.addEventListener("close", () => {
        if (els.deleteDlg.returnValue === "delete") deleteConversation();
        else els.del.focus();
    });
}

async function deleteConversation() {
    const id = conversation?.id;
    if (!id) return;
    els.del.disabled = true;
    try {
        await apiClient.deleteAssistantConversation(id);
        gone(id);
        showSiteNotice("Đã xóa cuộc trò chuyện.", "delete");
    } catch (error) {
        if (error instanceof ApiError && error.status === 404) {
            gone(id);
        } else if (error instanceof ApiError && error.status === 401) {
            sessionEnded();
        } else {
            showSiteNotice(error.message || "Chưa xóa được.", "error", "crit");
            els.del.focus();
        }
    } finally {
        els.del.disabled = busy;
    }

    function gone(deletedId) {
        dropFromList(deletedId);
        history.replaceState(null, "", "/assistant");
        showNew({ push: false });
        els.question.focus();
    }
}

// ------------------------------------------------------------------ "Đọc giấy tờ"

function bindDocuments() {
    els.readDoc.addEventListener("click", () => {
        if (busy) return;
        if (Number(overview?.limits?.documentsLeft) <= 0) {
            showSendError(documentsLeftText(overview.limits));
            return;
        }
        hideSendError();
        pickPhotos();
    });
    els.docFiles.addEventListener("change", async () => {
        const files = [...els.docFiles.files];
        els.docFiles.value = "";
        if (files.length) await addPhotos(files);
    });
    mask.pages.addEventListener("click", (event) => {
        const page = event.target.closest("[data-page]");
        if (page) {
            doc.current = Number(page.dataset.page);
            doc.cursor = null;
            drawMaskDialog();
        } else if (event.target.closest("[data-add-page]")) {
            pickPhotos();
        }
    });
    mask.undo.addEventListener("click", () => changePage(undo));
    mask.clear.addEventListener("click", () => changePage((page) => edit(page, [])));
    mask.remove.addEventListener("click", removePage);
    mask.send.addEventListener("click", sendDocument);
    mask.dlg.addEventListener("close", () => {
        const sent = doc.sending;
        discardPhotos();                // also what tells a send still being prepared that it was cancelled
        if (!sent) els.readDoc.focus();
        else if (!touchOnly()) els.question.focus({ preventScroll: true });
    });
    mask.keys.hidden = touchOnly();
    bindDrawing();
    bindKeyboardBox();
    window.addEventListener("resize", () => {
        if (mask.dlg.open) drawMask();
    });
}

function pickPhotos() {
    els.docFiles.click();
}

/** Opens the photos picked (at most 3 in all) and shows the masking dialog. */
async function addPhotos(files) {
    const errors = [];
    const room = PHOTOS_MAX - doc.photos.length;
    const images = files.filter((file) => {
        if (isImageFile(file)) return true;
        errors.push(`“${file.name}” không phải ảnh JPG, PNG hay HEIC.`);
        return false;
    });
    if (images.length > room) errors.push(`Mỗi lần đọc tối đa ${PHOTOS_MAX} trang: Senpai lấy ${room} ảnh đầu tiên.`);
    els.readDoc.disabled = true;
    const before = doc.photos.length;
    for (const file of images.slice(0, Math.max(0, room))) {
        try {
            doc.photos.push(await openPhoto(file));
            doc.revision += 1;
        } catch {
            errors.push(unreadableImage(file));
        }
    }
    els.readDoc.disabled = busy;
    if (!doc.photos.length) {
        if (errors.length) showSendError(errors.join(" "));
        return;
    }
    // the first page just added is shown
    doc.current = doc.photos.length > before ? before : Math.min(doc.current, doc.photos.length - 1);
    mask.error.textContent = errors.join(" ");
    mask.error.hidden = !errors.length;
    if (!mask.dlg.open) {
        doc.sending = false;
        mask.dlg.showModal();
    }
    drawMaskDialog();
}

/** A photo drawn on a canvas at most 1600 px wide or tall (EXIF rotation applied, transparent parts white). */
async function openPhoto(file) {
    const { source, width, height, release } = await decode(file);
    try {
        const size = outputSize({ width, height });
        const canvas = document.createElement("canvas");
        canvas.width = size.width;
        canvas.height = size.height;
        const ctx = canvas.getContext("2d");
        ctx.fillStyle = "#fff";
        ctx.fillRect(0, 0, size.width, size.height);
        ctx.imageSmoothingQuality = "high";
        ctx.drawImage(source, 0, 0, size.width, size.height);
        return { canvas, width: size.width, height: size.height, rects: [], past: [] };
    } finally {
        release();
    }
}

/** createImageBitmap applies the EXIF rotation; an <img> is the fallback (Safari opens HEIC this way). */
async function decode(file) {
    if ("createImageBitmap" in window) {
        try {
            const bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
            return { source: bitmap, width: bitmap.width, height: bitmap.height, release: () => bitmap.close() };
        } catch {
            // fall through to <img>
        }
    }
    const url = URL.createObjectURL(file);
    const img = new Image();
    img.src = url;
    try {
        await img.decode();
    } catch (error) {
        URL.revokeObjectURL(url);
        throw error;
    }
    return { source: img, width: img.naturalWidth, height: img.naturalHeight, release: () => URL.revokeObjectURL(url) };
}

function drawMaskDialog() {
    const total = doc.photos.length;
    mask.pages.innerHTML = `${doc.photos.map((photo, i) => `<button class="btn sm ${i === doc.current ? "on" : ""}" type="button"
            data-page="${i}" aria-pressed="${i === doc.current}">Trang ${i + 1}${photo.rects.length ? ` · ${photo.rects.length} chỗ che` : ""}</button>`).join("")}
        ${total < PHOTOS_MAX ? `<button class="btn sm" type="button" data-add-page>${ic("add_photo_alternate")}Thêm trang</button>` : ""}`;
    mask.sendLabel.textContent = total > 1 ? `Gửi ${total} trang để đọc` : "Gửi để đọc";
    mask.docLeft.textContent = documentsLeftText(overview?.limits) ?? "";
    const photo = doc.photos[doc.current];
    const n = photo?.rects.length ?? 0;
    mask.count.textContent = n ? `Đã che ${n} chỗ trên trang ${doc.current + 1}.` : "";
    mask.undo.disabled = !photo?.past.length;
    mask.clear.disabled = !n;
    const how = touchOnly() ? "Kéo trên ảnh để che."
        : "Kéo trên ảnh để che, hoặc dùng phím mũi tên để dời khung, Shift cùng phím mũi tên để đổi cỡ, Enter để che.";
    mask.canvas.setAttribute("aria-label", `Ảnh trang ${doc.current + 1}${n ? `, đã che ${n} chỗ` : ""}. ${how}`);
    drawMask();
}

/** The current page with its black boxes (`draft` = the box being dragged, in preview pixels). */
function drawMask(draft = null) {
    const photo = doc.photos[doc.current];
    if (!photo) return;
    const maxWidth = Math.max(200, mask.stage.clientWidth - 16);
    const maxHeight = Math.max(220, Math.min(window.innerHeight * 0.58, 900));
    const scale = Math.min(maxWidth / photo.width, maxHeight / photo.height);
    const width = Math.max(1, Math.floor(photo.width * scale));
    const height = Math.max(1, Math.floor(photo.height * scale));
    const ratio = window.devicePixelRatio || 1;
    const canvas = mask.canvas;
    canvas.style.width = `${width}px`;
    canvas.style.height = `${height}px`;
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
    const ctx = canvas.getContext("2d");
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    ctx.imageSmoothingQuality = "high";
    ctx.drawImage(photo.canvas, 0, 0, width, height);
    ctx.fillStyle = "#000";
    photo.rects.forEach((rect) => {
        const shown = toDisplay(rect, { width, height }, photo);
        ctx.fillRect(shown.x, shown.y, shown.w, shown.h);
    });
    const box = draft || (doc.cursor && toDisplay(doc.cursor, { width, height }, photo));
    if (box) {
        ctx.fillStyle = "rgba(0, 0, 0, .55)";
        ctx.fillRect(box.x, box.y, box.w, box.h);
        ctx.strokeStyle = "#C2456E";
        ctx.lineWidth = 2;
        ctx.setLineDash(draft ? [] : [6, 4]);           // the keyboard box: dashed until Enter covers it
        ctx.strokeRect(box.x, box.y, box.w, box.h);
        ctx.setLineDash([]);
    }
}

/** Mouse, pen and finger: drag to draw a box (a tap draws nothing). */
function bindDrawing() {
    const canvas = mask.canvas;
    const point = (event) => {
        const box = canvas.getBoundingClientRect();
        return {
            x: Math.min(Math.max(event.clientX - box.left, 0), box.width),
            y: Math.min(Math.max(event.clientY - box.top, 0), box.height)
        };
    };
    canvas.addEventListener("pointerdown", (event) => {
        if (event.pointerType === "mouse" && event.button !== 0) return;
        if (doc.drawing || !doc.photos[doc.current]) return;
        event.preventDefault();
        canvas.setPointerCapture(event.pointerId);
        doc.cursor = null;                              // the mouse or finger takes over from the keyboard box
        const at = point(event);
        doc.drawing = { id: event.pointerId, start: at };
    });
    canvas.addEventListener("pointermove", (event) => {
        if (doc.drawing?.id !== event.pointerId) return;
        drawMask(rectFromPoints(doc.drawing.start, point(event)));
    });
    canvas.addEventListener("pointerup", (event) => {
        if (doc.drawing?.id !== event.pointerId) return;
        const drawn = rectFromPoints(doc.drawing.start, point(event));
        doc.drawing = null;
        const photo = doc.photos[doc.current];
        if (photo && !isTooSmall(drawn)) {
            const box = canvas.getBoundingClientRect();
            const shown = { width: box.width, height: box.height };
            const a = toNatural({ x: drawn.x, y: drawn.y }, shown, photo);
            const b = toNatural({ x: drawn.x + drawn.w, y: drawn.y + drawn.h }, shown, photo);
            const rect = clampRect(rectFromPoints(a, b), photo.width, photo.height);
            changePage((page) => edit(page, addRect(page.rects, rect)));
        } else {
            drawMaskDialog();
        }
    });
    const cancel = (event) => {
        if (doc.drawing?.id !== event.pointerId) return;
        doc.drawing = null;
        drawMask();
    };
    canvas.addEventListener("pointercancel", cancel);
    canvas.addEventListener("lostpointercapture", cancel);
    canvas.addEventListener("contextmenu", (event) => event.preventDefault());
}

/**
 * Without a mouse or finger: Tab to the photo, the arrow keys move a dashed box, Shift + arrow keys change its size,
 * Enter (or Space) covers it, Escape puts the box away (a second Escape closes the dialog as everywhere in it). The box
 * shows only while the photo has the keyboard's focus.
 */
function bindKeyboardBox() {
    const canvas = mask.canvas;
    const show = (box) => {
        doc.cursor = box;
        drawMask();
    };
    canvas.addEventListener("focus", () => {
        const photo = doc.photos[doc.current];
        if (photo && !doc.cursor && canvas.matches(":focus-visible")) show(startBox(photo));
    });
    canvas.addEventListener("blur", () => {
        if (doc.cursor) show(null);
    });
    canvas.addEventListener("keydown", (event) => {
        const photo = doc.photos[doc.current];
        if (!photo || doc.drawing || event.altKey || event.ctrlKey || event.metaKey) return;
        if (event.key === "Escape") {
            if (!doc.cursor) return;
            event.preventDefault();                     // the dialog stays open
            show(null);
            return;
        }
        if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            if (!doc.cursor) {
                show(startBox(photo));
                return;
            }
            const rect = clampRect(doc.cursor, photo.width, photo.height);
            changePage((page) => edit(page, addRect(page.rects, rect)));
            return;
        }
        const step = Math.max(1, Math.round(Math.max(photo.width, photo.height) * KEY_STEP));
        const next = stepBox(doc.cursor ?? startBox(photo), event.key, { resize: event.shiftKey, step, size: photo });
        if (!next) return;
        event.preventDefault();
        show(next);
    });
}

/** A change of the current page's boxes: `change` takes and gives { rects, past } (redact.js `edit` / `undo`). */
function changePage(change) {
    const photo = doc.photos[doc.current];
    if (!photo) return;
    const next = change({ rects: photo.rects, past: photo.past });
    if (next.rects !== photo.rects) doc.revision += 1;
    photo.rects = next.rects;
    photo.past = next.past;
    drawMaskDialog();
}

function removePage() {
    const [removed] = doc.photos.splice(doc.current, 1);
    freeCanvas(removed?.canvas);
    doc.revision += 1;
    doc.cursor = null;
    if (!doc.photos.length) {
        mask.dlg.close();
        return;
    }
    doc.current = Math.min(doc.current, doc.photos.length - 1);
    drawMaskDialog();
}

function discardPhotos() {
    doc.photos.forEach((photo) => freeCanvas(photo.canvas));
    doc = { photos: [], current: 0, drawing: null, cursor: null, revision: 0, sending: false };
    mask.error.hidden = true;
}

/** Lets the browser give the memory of a canvas back at once (Safari keeps it otherwise). */
function freeCanvas(canvas) {
    if (!canvas) return;
    canvas.width = 0;
    canvas.height = 0;
}

/** The copy that is sent: the page with its boxes burnt into the pixels, as JPG (no EXIF). */
function burn(photo) {
    const out = document.createElement("canvas");
    out.width = photo.width;
    out.height = photo.height;
    const ctx = out.getContext("2d");
    ctx.drawImage(photo.canvas, 0, 0);
    ctx.fillStyle = "#000";
    burnRects(photo.rects, 1, photo).forEach((r) => ctx.fillRect(r.x, r.y, r.w, r.h));
    return new Promise((resolve, reject) => out.toBlob((blob) => {
        freeCanvas(out);
        if (blob) resolve(blob);
        else reject(new Error("encode"));
    }, "image/jpeg", 0.9));
}

async function sendDocument() {
    if (busy || !doc.photos.length || doc.sending) return;
    const batch = doc;                  // "Hủy", "Đóng" or Escape meanwhile replaces it (discardPhotos)
    const revision = doc.revision;
    mask.send.disabled = true;
    let blobs = null;
    try {
        blobs = await Promise.all(batch.photos.map(burn));
    } catch {
        blobs = null;
    }
    mask.send.disabled = false;
    if (doc !== batch || !mask.dlg.open) return;      // cancelled while the copies were made: nothing is sent
    if (!blobs) {
        mask.error.textContent = "Không chuẩn bị được ảnh để gửi. Bạn thử chọn lại ảnh nhé.";
        mask.error.hidden = false;
        return;
    }
    if (doc.revision !== revision) {    // a box or a page changed meanwhile: what is on screen now is sent
        sendDocument();
        return;
    }
    const pages = blobs.length;
    const sentTo = conversation?.id ?? null;
    const form = new FormData();
    if (sentTo !== null) {
        form.append("request", new Blob([JSON.stringify({ conversationId: sentTo })], { type: "application/json" }));
    }
    blobs.forEach((blob, i) => form.append("photos", blob, `trang-${i + 1}.jpg`));
    doc.sending = true;
    mask.dlg.close();                   // its "close" frees the photos
    hideSendError();
    const mine = view;
    const pending = addPending({ role: "USER", kind: "DOCUMENT", text: `Ảnh giấy tờ (${pages} trang)` });
    setBusy(true, "Senpai đang đọc giấy tờ…");
    try {
        const result = await apiClient.readAssistantDocument(form);
        received(result, mine, pending);
    } catch (error) {
        failed(error, { mine, sentTo, pending, document: true });
    } finally {
        setBusy(false);
    }
}

await start();
