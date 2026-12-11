// "Kho tri thức Trợ lý" (Moderator, page /moderator/knowledge = pages/moderator/knowledge.html, styles mod-knowledge.css;
// API ModeratorKnowledgeController). Drawn into the content column of components/staff-desk.js:
//   status card #kb-status (renderStatus)   → documents, passages, vectors, models, last synchronisation and its error,
//                                             "Đồng bộ ngay" (syncNow); read again while a synchronisation runs
//   tabs (selectTab; ?tab=docs|try|gaps)    → arrow keys, Home, End move between them
//   "Tài liệu" #panel-docs                  → filters, the list (loadDocs), "Thêm tài liệu" / "Sửa" (openEditor, save),
//                                             "Ẩn" / "Hiện" (setActive), "Xóa" (remove, asks first), "Xem các đoạn"
//                                             (openDetail: the passages the assistant searches)
//   "Thử hỏi" #panel-try                    → runTry: the 5 passages the assistant would read with their scores and, with
//                                             "Sinh câu trả lời", the answer it would give (read only)
//   "Câu chưa trả lời được" #panel-gaps     → loadGaps: answers that found nothing or that a Member disliked (never who
//                                             asked), "Thử hỏi câu này", "Tạo FAQ từ câu này", "Đánh dấu đã xử lý"
// GUIDE / FAQ documents mirror Cẩm nang and FAQ: they are edited on their own pages. API data goes into HTML only through
// esc() (lib/mod-knowledge-view.js, lib/assistant-view.js).
import { apiClient } from "../api/client.js";
import { mountStaffDesk } from "../components/staff-desk.js";
import { toast } from "../lib/mod-place-ui.js";
import { esc, fullDate, ic } from "../lib/ui.js";
import {
    checkDocument, count, documentHtml, gapHtml, hitHtml, LIMITS, pagerHtml, passageHtml, passagesText, previewHtml,
    SOURCE_LABELS, sourceBadge, textLength, verdictHtml
} from "../lib/mod-knowledge-view.js";

const TABS = [["docs", "Tài liệu", "library_books"], ["try", "Thử hỏi", "science"], ["gaps", "Câu chưa trả lời được", "help"]];
const QUESTION_MAX = 500;

/** The content column of the staff desk. */
let main = null;
const state = {
    tab: "docs",
    status: null,
    /** "Tài liệu": filters, the page shown, the view (list | editor | detail), the document open or edited. */
    docs: { type: "", status: "", q: "", page: 0, list: null },
    view: "list",
    editing: null,          // { id, title, sourceUrl, body } of the document being edited; id null for a new one
    detail: null,
    limits: LIMITS,
    busy: false,
    /** "Câu chưa trả lời được" */
    gaps: { kind: "ALL", reviewed: "false", page: 0, list: null, waiting: null },
    trying: false,
    statusTimer: null
};

const $ = (selector) => main.querySelector(selector);
const when = (iso) => (iso ? fullDate(iso) : "—");

// The page starts at the bottom of this file, once every const above and below is defined (no use before definition
// while the module waits for the staff desk).

// ---------------------------------------------------------------- layout

function renderPage() {
    main.innerHTML = `
        <div><h2>Kho tri thức Trợ lý</h2>
            <p class="note">Trợ lý Senpai chỉ trả lời từ các tài liệu ở đây: Cẩm nang và Câu hỏi thường gặp đang xuất bản, cùng
                tài liệu Moderator viết lại từ nguồn chính thức. Bài viết và câu hỏi của cộng đồng không bao giờ được dùng.</p></div>
        <section class="card kb-status" id="kb-status" aria-labelledby="kb-status-title" aria-busy="true">
            <h3 class="sr-only" id="kb-status-title">Tình trạng kho tri thức</h3><p class="note">Đang tải…</p></section>
        <div class="kb-tabs" role="tablist" aria-label="Kho tri thức Trợ lý">
            ${TABS.map(([key, label, icon]) => `<button class="kb-tab" type="button" role="tab" id="tab-${key}"
                aria-controls="panel-${key}" aria-selected="false" tabindex="-1" data-tab="${key}">${ic(icon)}<span>${label}</span>
                ${key === "gaps" ? `<span class="kb-count" id="gaps-badge" hidden></span>` : ""}</button>`).join("")}
        </div>
        <section class="kb-panel" id="panel-docs" role="tabpanel" aria-labelledby="tab-docs" hidden>
            <div id="doc-browse" class="kb-stack">
                <div class="kb-toolbar">
                    <form id="doc-filters" class="kb-filters" role="search" aria-label="Lọc tài liệu">
                        <label class="sr-only" for="f-type">Loại tài liệu</label>
                        <select class="input" id="f-type"><option value="">Mọi loại</option>
                            ${Object.entries(SOURCE_LABELS).map(([k, v]) => `<option value="${k}">${esc(v)}</option>`).join("")}</select>
                        <label class="sr-only" for="f-status">Trạng thái</label>
                        <select class="input" id="f-status"><option value="">Đang dùng và đang ẩn</option>
                            <option value="ACTIVE">Đang dùng</option><option value="HIDDEN">Đang ẩn</option></select>
                        <label class="sr-only" for="f-q">Tìm theo tiêu đề hoặc nội dung</label>
                        <input class="input" id="f-q" type="search" maxlength="100" placeholder="Tìm theo tiêu đề hoặc nội dung" autocomplete="off">
                        <button class="btn" type="submit">${ic("search")}Tìm</button>
                    </form>
                    <button class="btn pri" type="button" id="doc-new">${ic("add")}Thêm tài liệu</button>
                </div>
                <p class="note" id="doc-count" role="status"></p>
                <ul class="kb-docs" id="doc-list"></ul>
                <div id="doc-pager"></div>
            </div>
            <section class="card kb-editor" id="doc-editor" aria-labelledby="editor-title" hidden></section>
            <section class="card kb-detail" id="doc-detail" aria-labelledby="detail-title" hidden></section>
        </section>
        <section class="kb-panel" id="panel-try" role="tabpanel" aria-labelledby="tab-try" hidden>
            <form class="card kb-try" id="try-form" novalidate>
                <label class="kb-label" for="try-q">Câu hỏi thử</label>
                <textarea class="input" id="try-q" rows="3" maxlength="${QUESTION_MAX}" aria-describedby="try-help try-error"
                    placeholder="Ví dụ: Mất thẻ cư trú thì phải làm gì?"></textarea>
                <div class="kb-try-row">
                    <label class="kb-check"><input type="checkbox" id="try-gen"> Sinh câu trả lời</label>
                    <span class="note" id="try-left"></span>
                    <span class="grow"></span>
                    <span class="note" id="try-len" aria-live="off">0/${QUESTION_MAX}</span>
                    <button class="btn pri" type="submit" id="try-btn">${ic("search")}Thử</button>
                </div>
                <p class="field-error" id="try-error" role="alert" hidden></p>
                <p class="note" id="try-help">Tìm đúng như Trợ lý (5 đoạn tốt nhất). Enter để thử, Shift + Enter để xuống dòng.
                    Câu hỏi thử không được lưu và không tính vào lượt của thành viên.</p>
            </form>
            <div id="try-result" class="kb-stack" aria-live="polite"></div>
        </section>
        <section class="kb-panel" id="panel-gaps" role="tabpanel" aria-labelledby="tab-gaps" hidden>
            <div class="kb-toolbar">
                <div class="kb-seg" role="group" aria-label="Loại câu" id="gap-kinds"></div>
                <label class="sr-only" for="g-reviewed">Tình trạng xử lý</label>
                <select class="input kb-narrow" id="g-reviewed"><option value="false">Chưa xử lý</option>
                    <option value="true">Đã xử lý</option><option value="all">Tất cả</option></select>
            </div>
            <p class="note">Câu hỏi của thành viên trong 90 ngày qua mà Trợ lý không tìm thấy thông tin, hoặc thành viên bấm 👎.
                Trang không cho biết ai đã hỏi; số giấy tờ trong câu được che thành “[số]”. Xử lý bằng cách thêm tài liệu,
                viết FAQ hoặc sửa Cẩm nang, rồi đánh dấu đã xử lý.</p>
            <p class="note" id="gap-count" role="status"></p>
            <ul class="kb-gaps" id="gap-list"></ul>
            <div id="gap-pager"></div>
        </section>`;

    const tabs = main.querySelector(".kb-tabs");
    tabs.addEventListener("click", (event) => {
        const b = event.target.closest("[data-tab]");
        if (b) selectTab(b.dataset.tab, true);
    });
    tabs.addEventListener("keydown", onTabKey);
    $("#kb-status").addEventListener("click", (event) => {
        if (event.target.closest("#sync-btn")) syncNow();
    });

    // "Tài liệu"
    $("#doc-filters").addEventListener("submit", (event) => {
        event.preventDefault();
        state.docs.q = $("#f-q").value.trim();
        loadDocs(0);
    });
    for (const id of ["#f-type", "#f-status"]) {
        $(id).addEventListener("change", () => {
            state.docs.type = $("#f-type").value;
            state.docs.status = $("#f-status").value;
            loadDocs(0);
        });
    }
    $("#doc-new").addEventListener("click", () => openEditor(null));
    $("#doc-list").addEventListener("click", onDocAction);
    $("#doc-pager").addEventListener("click", (event) => {
        const b = event.target.closest("[data-page]");
        if (b && !b.disabled) loadDocs(Number(b.dataset.page), true);
    });
    $("#doc-detail").addEventListener("click", onDocAction);
    $("#doc-editor").addEventListener("submit", (event) => {
        event.preventDefault();
        save();
    });
    $("#doc-editor").addEventListener("click", (event) => {
        if (event.target.closest("#d-cancel")) closeEditor();
    });
    $("#doc-editor").addEventListener("input", (event) => {
        if (event.target.id === "d-body") showBodyLength();
        const field = { "d-title": "title", "d-url": "sourceUrl", "d-body": "body" }[event.target.id];
        if (field) fieldError(field, "");
    });
    $("#doc-editor").addEventListener("keydown", (event) => {
        if (event.key === "Escape") {
            event.preventDefault();
            closeEditor();
        }
    });

    // "Thử hỏi"
    $("#try-form").addEventListener("submit", (event) => {
        event.preventDefault();
        runTry();
    });
    $("#try-q").addEventListener("keydown", (event) => {
        if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
            event.preventDefault();
            runTry();
        }
    });
    $("#try-q").addEventListener("input", () => {
        $("#try-len").textContent = `${textLength($("#try-q").value)}/${QUESTION_MAX}`;
        tryError("");
    });
    $("#try-result").addEventListener("click", (event) => {
        const doc = event.target.closest("[data-doc]");
        if (doc) {
            if (state.view === "editor") {
                toast("Hãy lưu hoặc hủy tài liệu đang sửa ở “Tài liệu” trước.", "error");
                return;
            }
            selectTab("docs", true);
            openDetail(Number(doc.dataset.doc));
            return;
        }
        const again = event.target.closest("[data-try]");
        if (again) {
            $("#try-q").value = again.dataset.try;
            $("#try-q").dispatchEvent(new Event("input"));
            runTry();
            return;
        }
        const cite = event.target.closest("a.as-cite");
        if (cite) {
            event.preventDefault();
            const target = main.querySelector(`#pv-${Number(cite.dataset.cite)}`);
            target?.focus();
        }
    });

    // "Câu chưa trả lời được"
    $("#gap-kinds").addEventListener("click", (event) => {
        const b = event.target.closest("[data-kind]");
        if (!b || b.dataset.kind === state.gaps.kind) return;
        state.gaps.kind = b.dataset.kind;
        loadGaps(0);
    });
    $("#g-reviewed").addEventListener("change", () => {
        state.gaps.reviewed = $("#g-reviewed").value;
        loadGaps(0);
    });
    $("#gap-list").addEventListener("click", onGapAction);
    $("#gap-pager").addEventListener("click", (event) => {
        const b = event.target.closest("[data-page]");
        if (b && !b.disabled) loadGaps(Number(b.dataset.page), true);
    });
}

// ---------------------------------------------------------------- tabs

function selectTab(key, user = false) {
    if (!TABS.some(([k]) => k === key)) key = "docs";
    state.tab = key;
    for (const [k] of TABS) {
        const tab = $(`#tab-${k}`);
        const on = k === key;
        tab.setAttribute("aria-selected", String(on));
        tab.tabIndex = on ? 0 : -1;
        $(`#panel-${k}`).hidden = !on;
    }
    const url = new URL(window.location.href);
    if (key === "docs") url.searchParams.delete("tab");
    else url.searchParams.set("tab", key);
    history.replaceState(null, "", url.pathname + url.search);
    if (key === "docs" && !state.docs.list) loadDocs(0);
    if (key === "gaps" && !state.gaps.list) loadGaps(0);
    if (key === "try") renderPreviewsLeft();
    if (user && key === "try") $("#try-q").focus();
}

/** ← → Home End between the tabs (focus follows, the tab opens). */
function onTabKey(event) {
    const keys = TABS.map(([k]) => k);
    const index = keys.indexOf(state.tab);
    const next = { ArrowRight: index + 1, ArrowLeft: index - 1, Home: 0, End: keys.length - 1 }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    const key = keys[(next + keys.length) % keys.length];
    selectTab(key);
    $(`#tab-${key}`).focus();
}

// ---------------------------------------------------------------- status

async function loadStatus() {
    try {
        state.status = await apiClient.kbStatus();
    } catch (error) {
        $("#kb-status").innerHTML = `<p class="note">${esc(error.message)}</p>`;
        $("#kb-status").setAttribute("aria-busy", "false");
        return null;
    }
    renderStatus();
    return state.status;
}

function renderStatus() {
    const s = state.status;
    const box = $("#kb-status");
    box.setAttribute("aria-busy", "false");
    const types = (s.types || []).map((t) => `${esc(t.label)} ${count(t.active)}${t.hidden ? ` (${count(t.hidden)} đang ẩn)` : ""}`)
        .join(" · ");
    box.innerHTML = `
        <h3 class="sr-only" id="kb-status-title">Tình trạng kho tri thức</h3>
        <div class="kb-stats">
            <p class="kb-stat"><b>${count(s.documents)}</b><span>tài liệu Trợ lý đang dùng</span></p>
            <p class="kb-stat"><b>${count(s.chunks)}</b><span>đoạn trong chỉ mục tìm kiếm</span></p>
            <p class="kb-stat"><b>${count(s.embeddedChunks)}</b><span>đoạn có vector</span></p>
        </div>
        <div class="kb-status-side">
            <p class="note">${types}</p>
            <p class="note">Vector: ${esc(s.embeddingModel || "—")}${s.aiEmbeddings ? "" : " (chưa có khóa AI: tìm theo cách viết, chưa theo nghĩa)"}
                · Trả lời: ${s.aiAnswers ? esc(s.answerModel || "Gemini") : "chưa có khóa AI, Trợ lý trích nguyên văn các đoạn"}</p>
            <p class="note">${s.syncing ? `${ic("sync")}Đang đồng bộ…` : `Đồng bộ lần cuối: ${esc(when(s.lastSyncAt))}`}</p>
            ${s.lastError ? `<p class="kb-error">${ic("error")}<span>Lần đồng bộ cuối có lỗi: ${esc(s.lastError)}</span></p>` : ""}
        </div>
        <button class="btn" type="button" id="sync-btn" ${state.busy || s.syncing ? "disabled" : ""}>${ic("sync")}Đồng bộ ngay</button>`;
    renderPreviewsLeft();
}

/** After a change: the synchronisation runs in the background; the status (and the list) are read again until it ends. */
function refreshAfterChange() {
    clearTimeout(state.statusTimer);
    let tries = 0;
    const tick = async () => {
        tries += 1;
        const s = await loadStatus();
        if (s?.syncing && tries < 10) {
            state.statusTimer = setTimeout(tick, 2500);
            return;
        }
        if (state.view === "list" && state.docs.list) await loadDocs(state.docs.page);
        if (state.view === "detail" && state.detail) await openDetail(state.detail.document.id, false);
    };
    state.statusTimer = setTimeout(tick, 1500);
}

async function syncNow() {
    if (state.busy) return;
    state.busy = true;
    const button = $("#sync-btn");
    if (button) {
        button.disabled = true;
        button.innerHTML = `${ic("sync")}Đang đồng bộ…`;
    }
    try {
        const r = await apiClient.kbSync();
        toast(r.error ? `Đã đồng bộ nhưng có lỗi: ${r.error}`
            : `Đã đồng bộ: ${count(r.documents)} tài liệu, ${count(r.chunks)} đoạn (thêm ${count(r.added)}, sửa ${count(r.changed)}, bỏ ${count(r.removed)}).`,
            r.error ? "error" : "ok");
    } catch (error) {
        toast(error.message, "error");
    } finally {
        state.busy = false;
    }
    await loadStatus();
    if (state.view === "list") await loadDocs(state.docs.page);
    else if (state.view === "detail" && state.detail) await openDetail(state.detail.document.id, false);
    $("#sync-btn")?.focus();
}

// ---------------------------------------------------------------- "Tài liệu": the list

async function loadDocs(page = 0, focus = false) {
    const d = state.docs;
    $("#doc-list").setAttribute("aria-busy", "true");
    try {
        d.list = await apiClient.kbDocuments({ type: d.type, status: d.status, q: d.q, page });
    } catch (error) {
        $("#doc-count").textContent = error.message;
        $("#doc-list").innerHTML = "";
        $("#doc-pager").innerHTML = "";
        return;
    } finally {
        $("#doc-list").setAttribute("aria-busy", "false");
    }
    const list = d.list;
    const pages = Math.max(1, Math.ceil(list.total / list.size));
    if (!list.items.length && list.page > 0 && list.total > 0) {
        await loadDocs(Math.min(list.page, pages) - 1, focus);   // the page emptied meanwhile: the last one
        return;
    }
    d.page = list.page;
    $("#doc-count").textContent = list.total ? `${count(list.total)} tài liệu` : "";
    $("#doc-list").innerHTML = list.items.map((doc) => documentHtml(doc, when)).join("")
        || `<li class="kb-empty note">${d.q || d.type || d.status ? "Không có tài liệu nào khớp bộ lọc."
            : "Chưa có tài liệu nào. Bấm “Đồng bộ ngay” để lấy Cẩm nang và FAQ, hoặc “Thêm tài liệu”."}</li>`;
    $("#doc-pager").innerHTML = pagerHtml(list, "Phân trang tài liệu");
    if (focus) $("#doc-list .kb-doc-title button")?.focus();
}

const findDoc = (id) => state.docs.list?.items.find((doc) => doc.id === id)
    || (state.detail?.document.id === id ? state.detail.document : null);

async function onDocAction(event) {
    const b = event.target.closest("[data-act]");
    if (!b) return;
    const id = Number(b.dataset.id);
    switch (b.dataset.act) {
        case "open": return openDetail(id);
        case "back": return showView("list", id);
        case "edit": return openEditor(id);
        case "hide": return setActive(id, false);
        case "show": return setActive(id, true);
        case "delete": return remove(id);
        default:
    }
}

/** list | editor | detail; going back to the list puts the focus on the document's row. */
function showView(view, focusId = null) {
    state.view = view;
    $("#doc-browse").hidden = view !== "list";
    $("#doc-editor").hidden = view !== "editor";
    $("#doc-detail").hidden = view !== "detail";
    if (view !== "detail") state.detail = null;
    if (view === "list") {
        const row = focusId && main.querySelector(`.kb-doc[data-id="${focusId}"] [data-act="open"]`);
        if (row) row.focus();
        else $("#doc-new").focus();
    }
}

// ---------------------------------------------------------------- "Tài liệu": one document and its passages

async function openDetail(id, focus = true) {
    let detail;
    try {
        detail = await apiClient.kbDocument(id);
    } catch (error) {
        toast(error.message, "error");
        if (error.status === 404 && state.view === "detail") {
            showView("list");
            loadDocs(state.docs.page);
        }
        return;
    }
    state.detail = detail;
    state.limits = detail.limits || LIMITS;
    const doc = detail.document;
    const hidden = doc.status === "HIDDEN";
    $("#doc-detail").innerHTML = `
        <div class="row"><button class="btn sm" type="button" data-act="back" data-id="${doc.id}">${ic("arrow_back")}Danh sách tài liệu</button></div>
        <div class="kb-detail-head">
            <p class="kb-doc-badges">${sourceBadge(doc.sourceType)}${hidden ? `<span class="badge warn">${ic("visibility_off")}Đang ẩn</span>` : ""}</p>
            <h3 id="detail-title" tabindex="-1">${esc(doc.title)}</h3>
        </div>
        <dl class="mod-facts">
            <dt>Trang nguồn</dt><dd>${doc.sourceUrl ? `<a class="link" href="${esc(safeUrl(doc.sourceUrl))}" target="_blank" rel="noopener noreferrer">${esc(doc.sourceUrl)}</a>` : "—"}</dd>
            <dt>Cập nhật</dt><dd>${esc(when(doc.updatedAt))}${doc.updatedBy ? ` · ${esc(doc.updatedBy)}` : ""}</dd>
            <dt>Đoạn</dt><dd>${esc(passagesText(doc))}</dd>
        </dl>
        ${hidden ? `<p class="note">${ic("info")}Tài liệu đang ẩn: Trợ lý không tìm trong đó. Sửa khi đang ẩn thì các đoạn được cắt lại lúc bấm “Hiện”.</p>` : ""}
        <div class="kb-doc-actions">${doc.editable ? `
            <button class="btn sm" type="button" data-act="edit" data-id="${doc.id}">${ic("edit")}Sửa</button>
            <button class="btn sm" type="button" data-act="${hidden ? "show" : "hide"}" data-id="${doc.id}">${ic(hidden ? "visibility" : "visibility_off")}${hidden ? "Hiện" : "Ẩn"}</button>
            <button class="btn sm dan" type="button" data-act="delete" data-id="${doc.id}">${ic("delete")}Xóa</button>`
            : doc.manageHref ? `<a class="btn sm" href="${esc(doc.manageHref)}">${ic("edit_note")}Sửa ở trang ${esc(SOURCE_LABELS[doc.sourceType])}</a>
                <span class="note">Tài liệu này lấy từ ${esc(SOURCE_LABELS[doc.sourceType])}: Trợ lý cập nhật theo khi trang đó thay đổi.</span>` : ""}</div>
        <h4>Các đoạn Trợ lý tìm trong tài liệu (${count(detail.passages.length)})</h4>
        ${detail.passages.length ? `<ol class="kb-passages">${detail.passages.map((p) => passageHtml(p, hidden)).join("")}</ol>`
            : `<p class="note">Chưa có đoạn nào: tài liệu mới được cắt thành đoạn trong lần đồng bộ tới (vài giây sau khi lưu).</p>`}`;
    if (state.view !== "detail") showView("detail");
    if (focus) $("#detail-title").focus();
}

/** Only http(s) addresses become links. */
function safeUrl(url) {
    try {
        const parsed = new URL(url);
        return parsed.protocol === "http:" || parsed.protocol === "https:" ? parsed.href : "#";
    } catch {
        return "#";
    }
}

// ---------------------------------------------------------------- "Tài liệu": add and edit (MANUAL)

async function openEditor(id) {
    let values = { id: null, title: "", sourceUrl: "", body: "" };
    if (id) {
        try {
            const detail = state.detail?.document.id === id ? state.detail : await apiClient.kbDocument(id);
            if (!detail.document.editable) {
                toast("Tài liệu này lấy từ Cẩm nang/FAQ, hãy sửa ở trang của nó.", "error");
                return;
            }
            state.limits = detail.limits || LIMITS;
            values = { id, title: detail.document.title, sourceUrl: detail.document.sourceUrl || "", body: detail.body || "" };
        } catch (error) {
            toast(error.message, "error");
            return;
        }
    }
    state.editing = { ...values, from: state.view };
    const l = state.limits;
    $("#doc-editor").innerHTML = `
        <form id="doc-form" class="kb-form" novalidate>
            <h3 id="editor-title" tabindex="-1">${id ? "Sửa tài liệu" : "Thêm tài liệu"}</h3>
            <p class="note">Viết lại từ một nguồn chính thức (trang của cơ quan nhà nước, đại sứ quán, trường…) bằng tiếng Việt dễ hiểu.
                Trợ lý chỉ trả lời từ những gì có ở đây. Một dòng ngắn không có dấu chấm cuối được coi là tiêu đề của các đoạn bên dưới nó.</p>
            <div class="field">
                <label for="d-title">Tiêu đề <span aria-hidden="true">*</span></label>
                <input class="input" id="d-title" maxlength="${l.titleMax}" required aria-describedby="e-title" autocomplete="off">
                <p class="field-error" id="e-title" hidden></p>
            </div>
            <div class="field">
                <label for="d-url">Trang nguồn chính thức <span aria-hidden="true">*</span></label>
                <input class="input" id="d-url" type="url" inputmode="url" maxlength="${l.sourceUrlMax}" required
                    placeholder="https://…" aria-describedby="e-sourceUrl" autocomplete="off">
                <p class="field-error" id="e-sourceUrl" hidden></p>
            </div>
            <div class="field">
                <label for="d-body">Nội dung <span aria-hidden="true">*</span></label>
                <textarea class="input kb-body" id="d-body" rows="16" required aria-describedby="body-len e-body"></textarea>
                <p class="note" id="body-len"></p>
                <p class="field-error" id="e-body" hidden></p>
            </div>
            <p class="field-error" id="e-form" role="alert" hidden></p>
            <div class="row end">
                <button class="btn" type="button" id="d-cancel">Hủy</button>
                <button class="btn pri" type="submit" id="d-save">${ic("save")}Lưu</button>
            </div>
        </form>`;
    $("#d-title").value = values.title;
    $("#d-url").value = values.sourceUrl;
    $("#d-body").value = values.body;
    showBodyLength();
    showView("editor");
    $("#editor-title").focus();
}

function formValues() {
    return { title: $("#d-title").value, sourceUrl: $("#d-url").value, body: $("#d-body").value };
}

function showBodyLength() {
    const n = textLength($("#d-body")?.value);
    const l = state.limits;
    const box = $("#body-len");
    if (!box) return;
    box.textContent = `${count(n)}/${count(l.bodyMax)} ký tự${n && n < l.bodyMin ? ` · cần ít nhất ${l.bodyMin}` : ""}`;
    box.classList.toggle("warn", n > l.bodyMax || (n > 0 && n < l.bodyMin));
}

/** The message under a field ("" clears it); the field is marked aria-invalid. */
function fieldError(field, message) {
    const box = $(`#e-${field}`);
    const input = { title: "#d-title", sourceUrl: "#d-url", body: "#d-body" }[field];
    if (box) {
        box.textContent = message;
        box.hidden = !message;
    }
    if (input && $(input)) $(input).setAttribute("aria-invalid", message ? "true" : "false");
}

function showErrors(errors) {
    for (const field of ["title", "sourceUrl", "body"]) fieldError(field, errors[field] || "");
    const first = ["title", "sourceUrl", "body"].find((f) => errors[f]);
    if (first) $({ title: "#d-title", sourceUrl: "#d-url", body: "#d-body" }[first]).focus();
}

async function save() {
    if (state.busy || !state.editing) return;
    const values = formValues();
    const errors = checkDocument(values, state.limits);
    const formError = $("#e-form");
    formError.hidden = true;
    if (Object.keys(errors).length) {
        showErrors(errors);
        return;
    }
    state.busy = true;
    $("#d-save").disabled = true;
    try {
        const saved = await apiClient.kbSaveDocument(state.editing.id, values);
        const doc = saved.document;
        toast(!saved.changed ? "Không có thay đổi nào."
            : state.editing.id ? `Đã lưu tài liệu “${doc.title}”. Trợ lý dùng bản mới sau khi đồng bộ xong.`
            : `Đã thêm tài liệu “${doc.title}”. Trợ lý dùng được sau khi đồng bộ xong (thường trong vài giây).`);
        state.editing = null;
        if (saved.changed) refreshAfterChange();
        await loadDocs(state.docs.page);
        await openDetail(doc.id);
    } catch (error) {
        if (error.fields && Object.keys(error.fields).length && error.status === 400) {
            showErrors(error.fields);
        } else {
            formError.textContent = error.message;
            formError.hidden = false;
        }
        if (error.status === 404 || error.status === 409) {
            toast(error.message, "error");
        }
    } finally {
        state.busy = false;
        const button = $("#d-save");
        if (button) button.disabled = false;
    }
}

async function closeEditor() {
    const editing = state.editing;
    if (!editing) return;
    const now = formValues();
    const dirty = now.title !== editing.title || now.sourceUrl !== editing.sourceUrl || now.body !== editing.body;
    if (dirty && !await confirmBox("Bỏ các thay đổi?", "<p>Nội dung bạn vừa nhập chưa được lưu.</p>", "Bỏ thay đổi", "undo")) {
        $("#d-title").focus();
        return;
    }
    state.editing = null;
    if (editing.from === "detail" && editing.id) {
        await openDetail(editing.id);
    } else {
        showView("list", editing.id);
    }
}

// ---------------------------------------------------------------- "Tài liệu": hide, show, delete (MANUAL)

async function setActive(id, active) {
    if (state.busy) return;
    state.busy = true;
    try {
        const saved = await apiClient.kbDocumentActive(id, active);
        toast(!saved.changed ? "Không có thay đổi nào." : active ? `Đã hiện lại tài liệu “${saved.document.title}”.`
            : `Đã ẩn tài liệu “${saved.document.title}”. Trợ lý không dùng tài liệu này nữa.`);
        if (saved.changed) refreshAfterChange();
    } catch (error) {
        toast(error.message, "error");
    } finally {
        state.busy = false;
    }
    if (state.view === "detail") {
        await openDetail(id, false);
        $(`#doc-detail [data-act="${active ? "hide" : "show"}"]`)?.focus();
    } else {
        await loadDocs(state.docs.page);
        main.querySelector(`.kb-doc[data-id="${id}"] [data-act="${active ? "hide" : "show"}"]`)?.focus();
    }
    loadStatus();
}

async function remove(id) {
    const doc = findDoc(id);
    const ok = await confirmBox(`Xóa tài liệu “${doc?.title ?? ""}”?`, `
        <p>Tài liệu và ${count(doc?.chunks)} đoạn của nó bị xóa hẳn; Trợ lý không trả lời từ đó nữa.</p>
        <p class="note">Không hoàn tác được. Muốn tạm ngừng dùng thì chọn “Ẩn”.</p>`, "Xóa", "delete");
    if (!ok || state.busy) return;
    state.busy = true;
    try {
        const deleted = await apiClient.kbDeleteDocument(id);
        toast(`Đã xóa tài liệu “${deleted.title}”.`);
        refreshAfterChange();
    } catch (error) {
        toast(error.message, "error");
    } finally {
        state.busy = false;
    }
    if (state.view !== "list") showView("list");
    await loadDocs(state.docs.page);
    $("#doc-new").focus();
    loadStatus();
}

/** A "Hủy" / confirm dialog; resolves true when the confirm button is pressed (Escape, "Hủy" or outside = false). */
function confirmBox(title, html, yes = "Xóa", icon = "delete") {
    return new Promise((resolve) => {
        const dlg = document.createElement("dialog");
        dlg.className = "dlg";
        dlg.setAttribute("aria-labelledby", "confirm-title");
        dlg.innerHTML = `<form method="dialog"><h3 id="confirm-title">${esc(title)}</h3>${html}
            <div class="row end"><button class="btn" type="button" value="no">Hủy</button>
            <button class="btn dan solid" type="button" value="yes">${ic(icon)}${esc(yes)}</button></div></form>`;
        document.body.append(dlg);
        let done = false;
        const finish = (ok) => {
            if (done) return;
            done = true;
            if (dlg.open) dlg.close();
            dlg.remove();
            resolve(ok);
        };
        dlg.addEventListener("click", (event) => {
            const b = event.target.closest("button[value]");
            if (b || event.target === dlg) finish(b?.value === "yes");
        });
        dlg.addEventListener("close", () => finish(false));
        dlg.showModal();
        dlg.querySelector('button[value="no"]').focus();
    });
}

// ---------------------------------------------------------------- "Thử hỏi"

function renderPreviewsLeft() {
    const p = state.status?.previews;
    const box = $("#try-left");
    if (!box) return;
    if (!state.status) {
        box.textContent = "";
    } else if (!state.status.aiAnswers) {
        box.textContent = "(chưa có khóa AI: Trợ lý trích nguyên văn, không tính lượt)";
    } else if (p) {
        box.textContent = `Còn ${p.left}/${p.limit} lượt hôm nay`;
    }
}

function tryError(message) {
    const box = $("#try-error");
    box.textContent = message;
    box.hidden = !message;
    $("#try-q").setAttribute("aria-invalid", message ? "true" : "false");
}

async function runTry() {
    if (state.trying) return;
    const question = $("#try-q").value.trim();
    const length = textLength(question);
    if (length < 2 || length > QUESTION_MAX) {
        tryError("Câu hỏi cần từ 2 đến 500 ký tự.");
        $("#try-q").focus();
        return;
    }
    tryError("");
    const generate = $("#try-gen").checked;
    state.trying = true;
    const button = $("#try-btn");
    button.disabled = true;
    const box = $("#try-result");
    box.setAttribute("aria-busy", "true");
    box.innerHTML = `<p class="note">${generate ? "Đang tìm và soạn câu trả lời thử…" : "Đang tìm…"}</p>`;
    try {
        const r = await apiClient.kbTry(question, generate);
        if (state.status && r.previews) state.status.previews = r.previews;
        renderPreviewsLeft();
        box.innerHTML = `
            <section class="card kb-found" aria-labelledby="found-title">
                <h3 id="found-title">Các đoạn Trợ lý sẽ đọc (${count(r.hits.length)})</h3>
                ${verdictHtml(r)}
                ${r.hits.length ? `<ol class="kb-hits">${r.hits.map(hitHtml).join("")}</ol>`
                    : `<p class="note">Không tìm thấy đoạn nào. Có thể kho chưa có thông tin này: thêm tài liệu hoặc viết FAQ.</p>`}
                <p class="note">Điểm: thứ hạng sau khi trộn hai cách tìm. Cosine: độ giống nghĩa (0–1). Từ khóa: phần từ của câu hỏi có
                    trong đoạn. “—”: cách tìm đó không thấy đoạn này.</p>
            </section>
            ${r.preview ? `<section class="card kb-preview" aria-labelledby="preview-title">
                <h3 id="preview-title">Câu trả lời thử${r.previewMs != null ? ` <span class="note">(${count(r.previewMs)} ms)</span>` : ""}</h3>
                ${previewHtml(r.preview, { aiAnswers: state.status?.aiAnswers !== false })}
                <p class="note">Chỉ để xem trước: không lưu, thành viên không thấy câu trả lời này.</p>
            </section>` : ""}`;
    } catch (error) {
        box.innerHTML = "";
        if (error.status === 400 && error.fields?.question) tryError(error.fields.question);
        else tryError(error.message);
        if (error.status === 429) loadStatus();
    } finally {
        box.setAttribute("aria-busy", "false");
        state.trying = false;
        button.disabled = false;
    }
}

// ---------------------------------------------------------------- "Câu chưa trả lời được"

function renderGapKinds() {
    const w = state.gaps.waiting;
    const kinds = [["ALL", "Tất cả", null], ["NOT_FOUND", "Không tìm thấy", w?.notFound], ["DISLIKED", "Bị chê", w?.disliked]];
    $("#gap-kinds").innerHTML = kinds.map(([key, label, n]) => `<button type="button" data-kind="${key}"
        aria-pressed="${state.gaps.kind === key}">${label}${n ? ` <span class="kb-count" title="Chưa xử lý">${count(n)}</span>` : ""}</button>`).join("");
}

function renderGapsBadge() {
    const badge = $("#gaps-badge");
    const n = Number(state.gaps.waiting?.all) || 0;
    badge.hidden = !n;
    badge.textContent = n ? count(n) : "";
    badge.setAttribute("aria-label", n ? `${n} câu chưa xử lý` : "");
}

async function loadGaps(page = 0, focus = false) {
    const g = state.gaps;
    $("#gap-list").setAttribute("aria-busy", "true");
    try {
        g.list = await apiClient.kbGaps({ kind: g.kind, reviewed: g.reviewed, page });
    } catch (error) {
        $("#gap-count").textContent = error.message;
        $("#gap-list").innerHTML = "";
        $("#gap-pager").innerHTML = "";
        return;
    } finally {
        $("#gap-list").setAttribute("aria-busy", "false");
    }
    const list = g.list;
    g.waiting = list.waiting;
    const pages = Math.max(1, Math.ceil(list.total / list.size));
    if (!list.items.length && list.page > 0 && list.total > 0) {
        await loadGaps(Math.min(list.page, pages) - 1, focus);
        return;
    }
    g.page = list.page;
    renderGapKinds();
    renderGapsBadge();
    $("#gap-count").textContent = list.total ? `${count(list.total)} câu` : "";
    $("#gap-list").innerHTML = list.items.map((gap) => gapHtml(gap, when)).join("")
        || `<li class="kb-empty note">${g.reviewed === "false" ? "Không còn câu nào chờ xử lý. Tốt lắm!" : "Không có câu nào."}</li>`;
    $("#gap-pager").innerHTML = pagerHtml(list, "Phân trang câu chưa trả lời được");
    const first = $("#gap-list .kb-gap-q");
    if (focus && first) {
        first.tabIndex = -1;
        first.focus();
    }
}

async function onGapAction(event) {
    const b = event.target.closest("[data-act]");
    if (!b) return;
    const id = Number(b.dataset.id);
    const gap = state.gaps.list?.items.find((g) => g.messageId === id);
    if (!gap) return;
    if (b.dataset.act === "try") {
        selectTab("try");
        $("#try-q").value = gap.question || "";
        $("#try-q").dispatchEvent(new Event("input"));
        $("#try-q").focus();
        runTry();
        return;
    }
    const reviewed = b.dataset.act === "review";
    b.disabled = true;
    try {
        const r = await apiClient.kbReviewGap(id, reviewed);
        toast(!r.changed ? "Không có thay đổi nào." : reviewed ? "Đã đánh dấu đã xử lý." : "Đã bỏ đánh dấu đã xử lý.");
    } catch (error) {
        toast(error.message, "error");
    }
    await loadGaps(state.gaps.page);
    // the same answer when it is still listed, else the next one's button, else the tab
    const target = main.querySelector(`.kb-gap[data-id="${id}"] [data-act="review"], .kb-gap[data-id="${id}"] [data-act="unreview"]`)
        || main.querySelector("#gap-list [data-act='review'], #gap-list [data-act='unreview']")
        || $("#tab-gaps");
    target.focus();
}

// ---------------------------------------------------------------- start

const shell = await mountStaffDesk("MODERATOR", "knowledge");
if (shell) {
    main = shell.main;
    main.classList.add("kb-page");
    document.title = "Kho tri thức Trợ lý – Moderator – Senpai ơi";
    renderPage();
    const tab = new URLSearchParams(window.location.search).get("tab");
    selectTab(TABS.some(([k]) => k === tab) ? tab : "docs");
    await Promise.all([loadStatus(), state.tab === "gaps" ? null : loadGaps(0)]);
}
