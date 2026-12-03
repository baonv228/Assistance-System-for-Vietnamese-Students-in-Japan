// UC-M09 "Chủ đề blog" (Moderator, page /moderator/topics = pages/moderator/topics.html, styles mod-topics.css): the
// topics Members choose from when they write a post or ask a question (1–3 each) and filter the Blog and Hỏi-Đáp by.
// Drawn into the content column of components/staff-desk.js:
//   form "Thêm chủ đề" #add-form   → addTopic(); "Chủ đề này đã có." stays under the field with what was typed
//   table #rows (renderRows/row)   → per topic: ↑ / ↓ (the order is saved at once: move()), the name with "Đang ẩn",
//                                    "Luôn có" or "Cảnh báo trên Bản đồ", published posts, questions, Members who chose
//                                    it in "Chủ đề quan tâm", "Đổi tên" (in the row: Enter saves, Escape cancels;
//                                    saveRename()), "Ẩn" / "Hiện" (setVisible()), "Xóa" (asks first: its posts and
//                                    questions move to "Khác"; remove())
//   "Bài trong “Khác”" #other      → loadOther(): the newest published posts and questions filed under "Khác", 10 a page
// "Khác" is always there and last; "Cảnh báo lừa đảo" is found by its name for the Map's "!", so neither can be
// renamed, hidden or deleted (ModeratorTopicService refuses too). API data goes into HTML only through esc().
import { apiClient } from "../api/client.js";
import { mountStaffDesk } from "../components/staff-desk.js";
import { toast } from "../lib/mod-place-ui.js";
import { esc, fullDate, ic } from "../lib/ui.js";

const KIND = { POST: "Bài viết", QA: "Câu hỏi" };

/** The content column of the staff desk. */
let main = null;
/** topics: the rows as the server gave them ("Khác" last); editing: id of the topic being renamed; flash: id of the
 *  topic just added (highlighted once); busy: a change is on its way (other buttons wait). */
const state = { topics: [], nameMax: 60, perPost: 3, editing: null, renameError: "", flash: null, busy: false,
    other: { items: [], page: 0, size: 10, total: 0 } };

// The page starts at the bottom of this file, once every const above and below is defined (no use before definition
// while the module waits for the staff desk).

// ---------------------------------------------------------------- layout

function renderPage() {
    main.innerHTML = `
        <div><h2>Chủ đề blog</h2>
            <p class="note">Thành viên chọn 1–<span id="per-post">3</span> chủ đề trong danh sách này khi viết bài hoặc đặt câu hỏi,
                và lọc Blog, Hỏi-Đáp theo chủ đề. Không có chủ đề phù hợp thì chọn “Khác”.</p></div>
        <section class="card mt-add" aria-labelledby="add-title">
            <form id="add-form" novalidate>
                <label id="add-title" class="mt-label" for="add-name">Thêm chủ đề</label>
                <div class="mt-field-row">
                    <input class="input" id="add-name" maxlength="60" placeholder="Ví dụ: Thể thao" autocomplete="off"
                        aria-describedby="add-help">
                    <button class="btn pri" type="submit" id="add-btn">${ic("add")}Thêm</button>
                </div>
                <p class="field-error" id="add-error" role="alert" hidden></p>
                <p class="note" id="add-help">Chủ đề mới đứng cuối danh sách, trước “Khác”, và có ngay ở trang viết bài.</p>
            </form>
        </section>
        <section class="mt-list" aria-labelledby="list-title">
            <div class="mt-head"><h3 id="list-title" tabindex="-1">Danh sách chủ đề</h3><span class="note" id="summary"></span></div>
            <div class="mt-table-wrap"><table class="mt-table">
                <thead><tr><th scope="col">Thứ tự</th><th scope="col">Chủ đề</th><th scope="col" class="num">Bài viết</th>
                    <th scope="col" class="num">Câu hỏi</th><th scope="col" class="num">Quan tâm</th>
                    <th scope="col"><span class="sr-only">Thao tác</span></th></tr></thead>
                <tbody id="rows"><tr><td colspan="6" class="note">Đang tải…</td></tr></tbody></table></div>
            <p class="note">Bài viết và câu hỏi: bài đã đăng của tài khoản đang hoạt động. Quan tâm: số thành viên đã chọn chủ đề
                trong “Chủ đề quan tâm”. Ẩn một chủ đề thì thành viên không chọn hay lọc theo nó nữa; bài cũ vẫn giữ chủ đề và
                hiện lại khi bạn bấm “Hiện”.</p>
        </section>
        <section class="card mt-other" id="other" aria-labelledby="other-title"></section>`;
    main.querySelector("#add-form").addEventListener("submit", (event) => { event.preventDefault(); addTopic(); });
    main.querySelector("#add-name").addEventListener("input", () => showAddError(""));
    const rows = main.querySelector("#rows");
    rows.addEventListener("click", onRowClick);
    rows.addEventListener("submit", (event) => { event.preventDefault(); saveRename(event.target); });
    rows.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && event.target.closest(".mt-rename")) {
            event.preventDefault();
            cancelRename();
        }
    });
    main.querySelector("#other").addEventListener("click", (event) => {
        const b = event.target.closest("[data-page]");
        if (b && !b.disabled) loadOther(Number(b.dataset.page), true);
    });
}

// ---------------------------------------------------------------- the table

async function loadTopics() {
    try {
        const board = await apiClient.modTopics();
        state.topics = board.topics;
        state.nameMax = board.nameMax;
        state.perPost = board.topicsPerPost;
    } catch (error) {
        toast(error.message, "error");
        main.querySelector("#rows").innerHTML = `<tr><td colspan="6" class="note">${esc(error.message)}</td></tr>`;
        return;
    }
    if (state.editing && !state.topics.some((t) => t.id === state.editing)) state.editing = null;
    main.querySelector("#per-post").textContent = state.perPost;
    main.querySelector("#add-name").maxLength = state.nameMax;
    renderRows();
}

const movable = () => state.topics.filter((t) => !t.other);

/** Draws the rows; a rename being typed keeps its text and focus. */
function renderRows() {
    const typing = main.querySelector("#rn-name");
    const typed = typing ? { value: typing.value, focused: document.activeElement === typing } : null;
    const list = movable();
    const hidden = state.topics.filter((t) => !t.active).length;
    main.querySelector("#summary").textContent = `${state.topics.length} chủ đề${hidden ? ` · ${hidden} đang ẩn` : ""}`;
    main.querySelector("#rows").innerHTML = state.topics.map((t) => row(t, list.indexOf(t), list.length)).join("")
        || `<tr><td colspan="6" class="note">Chưa có chủ đề nào.</td></tr>`;
    const input = main.querySelector("#rn-name");
    if (input && typed) {
        input.value = typed.value;
        if (typed.focused) input.focus();
    }
    state.flash = null;
}

function row(t, index, count) {
    const editing = state.editing === t.id;
    const name = esc(t.name);
    const order = t.other ? `<span class="note">Luôn cuối</span>` : `
        <div class="mt-order">
            <button class="btn sm mt-icon" type="button" data-act="up" ${index === 0 ? "disabled" : ""}
                aria-label="Đưa “${name}” lên trên" title="Lên trên">${ic("arrow_upward")}</button>
            <button class="btn sm mt-icon" type="button" data-act="down" ${index === count - 1 ? "disabled" : ""}
                aria-label="Đưa “${name}” xuống dưới" title="Xuống dưới">${ic("arrow_downward")}</button>
        </div>`;
    const flags = [
        t.active ? "" : `<span class="badge warn">${ic("visibility_off")}Đang ẩn</span>`,
        t.other ? `<span class="badge">Luôn có</span>` : "",
        t.locked && !t.other ? `<span class="badge br">${ic("warning")}Cảnh báo trên Bản đồ</span>` : ""
    ].join("");
    const topic = editing ? renameForm(t) : `
        <div class="mt-name-line"><span class="mt-name">${name}</span>${flags}</div>
        ${t.locked ? `<span class="note mt-why">${esc(t.locked)}</span>` : ""}`;
    const actions = t.locked ? `<span class="note">Không đổi tên, ẩn hay xóa được</span>` : editing ? "" : `
        <div class="mt-actions">
            <button class="btn sm" type="button" data-act="rename">${ic("edit")}Đổi tên</button>
            <button class="btn sm" type="button" data-act="${t.active ? "hide" : "show"}">${ic(t.active ? "visibility_off" : "visibility")}${t.active ? "Ẩn" : "Hiện"}</button>
            <button class="btn sm dan" type="button" data-act="delete">${ic("delete")}Xóa</button>
        </div>`;
    const classes = [t.active ? "" : "off", editing ? "editing" : "", state.flash === t.id ? "flash" : ""].join(" ").trim();
    return `<tr data-id="${t.id}"${classes ? ` class="${classes}"` : ""}>
        <td class="mt-ord">${order}</td>
        <td class="mt-topic">${topic}</td>
        <td class="num" data-label="Bài viết">${t.posts}</td>
        <td class="num" data-label="Câu hỏi">${t.questions}</td>
        <td class="num" data-label="Quan tâm">${t.members}</td>
        <td class="mt-act">${actions}</td></tr>`;
}

function renameForm(t) {
    const error = state.renameError;
    return `<form class="mt-rename" novalidate>
        <label class="sr-only" for="rn-name">Tên mới của chủ đề “${esc(t.name)}”</label>
        <div class="mt-field-row">
            <input class="input" id="rn-name" maxlength="${state.nameMax}" value="${esc(t.name)}" autocomplete="off"
                ${error ? 'aria-invalid="true" aria-describedby="rn-error"' : ""}>
            <button class="btn sm pri" type="submit">Lưu</button>
            <button class="btn sm" type="button" data-act="cancel">Hủy</button>
        </div>
        ${error ? `<p class="field-error" id="rn-error" role="alert">${esc(error)}</p>` : ""}
        ${t.usedBy.length ? `<p class="note mt-used">${ic("info")}Tên này đang được dùng cho: ${t.usedBy.map(esc).join("; ")}.
            Đổi sang tên khác thì các gợi ý đó không còn dùng chủ đề này.</p>` : ""}
        <p class="note">Bài viết và câu hỏi vẫn giữ chủ đề, chỉ tên hiển thị thay đổi. Enter để lưu, Esc để hủy.</p>
    </form>`;
}

/** Puts the focus back on a button of the row after it was drawn again (the other one when that one is disabled). */
function focusRow(id, act) {
    const tr = main.querySelector(`tr[data-id="${id}"]`);
    if (!tr) {
        main.querySelector("#list-title").focus();
        return;
    }
    const button = tr.querySelector(`[data-act="${act}"]`);
    (button && !button.disabled ? button : tr.querySelector("button:not([disabled])"))?.focus();
}

async function onRowClick(event) {
    const button = event.target.closest("button[data-act]");
    if (!button || button.disabled) return;
    const topic = state.topics.find((t) => t.id === Number(button.closest("tr").dataset.id));
    if (!topic) return;
    const act = button.dataset.act;
    if (act === "rename") return startRename(topic);
    if (act === "cancel") return cancelRename();
    if (state.busy) return;
    if (act === "up" || act === "down") return move(topic, act === "up" ? -1 : 1);
    if (act === "hide" || act === "show") return setVisible(topic, act === "show");
    if (act === "delete") return remove(topic);
}

// ---------------------------------------------------------------- add

function showAddError(message) {
    const box = main.querySelector("#add-error");
    const input = main.querySelector("#add-name");
    box.textContent = message;
    box.hidden = !message;
    if (message) {
        input.setAttribute("aria-invalid", "true");
        input.setAttribute("aria-describedby", "add-error add-help");
    } else {
        input.removeAttribute("aria-invalid");
        input.setAttribute("aria-describedby", "add-help");
    }
}

/** "Thêm": an empty name is not sent (UC-M09 AF2); a name the server refuses stays in the field with the reason. */
async function addTopic() {
    const input = main.querySelector("#add-name");
    const button = main.querySelector("#add-btn");
    if (state.busy) return;
    if (!input.value.trim()) {
        showAddError("Hãy nhập tên chủ đề.");
        input.focus();
        return;
    }
    state.busy = true;
    button.disabled = true;
    try {
        const saved = await apiClient.modCreateTopic(input.value);
        input.value = "";
        showAddError("");
        toast(`Đã thêm chủ đề “${saved.name}”.`);
        state.flash = saved.id;
        await loadTopics();
    } catch (error) {
        if (error.status === 400) {
            showAddError(error.fields?.name || error.message);
            input.focus();
        } else {
            toast(error.message, "error");
        }
    } finally {
        state.busy = false;
        button.disabled = false;
    }
}

// ---------------------------------------------------------------- rename

function startRename(topic) {
    state.editing = topic.id;
    state.renameError = "";
    main.querySelector("#rn-name")?.remove();      // another rename being typed is dropped
    renderRows();
    const input = main.querySelector("#rn-name");
    input.focus();
    input.select();
}

function cancelRename() {
    const id = state.editing;
    state.editing = null;
    state.renameError = "";
    main.querySelector("#rn-name")?.remove();
    renderRows();
    focusRow(id, "rename");
}

async function saveRename(form) {
    if (!form.classList.contains("mt-rename") || state.busy) return;
    const topic = state.topics.find((t) => t.id === state.editing);
    if (!topic) return;
    const name = form.querySelector("#rn-name").value;
    state.busy = true;
    form.querySelectorAll("button").forEach((b) => { b.disabled = true; });
    try {
        const saved = await apiClient.modRenameTopic(topic.id, name);
        state.editing = null;
        state.renameError = "";
        main.querySelector("#rn-name")?.remove();
        toast(saved.changed ? `Đã đổi tên chủ đề thành “${saved.name}”.` : "Không có thay đổi nào.");
        await loadTopics();
        focusRow(topic.id, "rename");
    } catch (error) {
        if (error.status === 400) {
            state.renameError = error.fields?.name || error.message;
            renderRows();
            const input = main.querySelector("#rn-name");
            input.value = name;
            input.focus();
        } else {
            toast(error.message, "error");
            form.querySelectorAll("button").forEach((b) => { b.disabled = false; });
            if (error.status === 404) {
                state.editing = null;
                await loadTopics();
            }
        }
    } finally {
        state.busy = false;
    }
}

// ---------------------------------------------------------------- order, hide / show, delete

/** ↑ / ↓: the row moves at once and the whole order is saved; a refused order (409) reloads the server's list. */
async function move(topic, step) {
    const list = movable();
    const from = list.indexOf(topic);
    const to = from + step;
    if (from < 0 || to < 0 || to >= list.length) return;
    [list[from], list[to]] = [list[to], list[from]];
    state.topics = [...list, ...state.topics.filter((t) => t.other)];
    renderRows();
    focusRow(topic.id, step < 0 ? "up" : "down");
    state.busy = true;
    try {
        await apiClient.modTopicOrder(list.map((t) => t.id));
        toast("Đã lưu thứ tự chủ đề.");
    } catch (error) {
        toast(error.message, "error");
        await loadTopics();
        focusRow(topic.id, step < 0 ? "up" : "down");
    } finally {
        state.busy = false;
    }
}

async function setVisible(topic, active) {
    state.busy = true;
    try {
        const saved = await apiClient.modTopicVisibility(topic.id, active);
        toast(!saved.changed ? "Không có thay đổi nào." : active ? `Đã hiện lại chủ đề “${saved.name}”.`
            : `Đã ẩn chủ đề “${saved.name}”. Thành viên không chọn hay lọc theo chủ đề này nữa.`);
    } catch (error) {
        toast(error.message, "error");
    } finally {
        state.busy = false;
    }
    await loadTopics();
    focusRow(topic.id, active ? "hide" : "show");
}

/** "Xóa" (UC-M09 AF1), after a dialog saying what moves to "Khác" and who loses the topic. */
async function remove(topic) {
    const ok = await confirmBox(`Xóa chủ đề “${topic.name}”?`, `
        <p>${topic.linked ? `${topic.linked} bài viết và câu hỏi đang gắn chủ đề này (kể cả bài đang chờ quét, bị ẩn hoặc đã gỡ)
            sẽ chuyển sang “Khác”.` : "Chưa có bài viết hay câu hỏi nào gắn chủ đề này."}</p>
        ${topic.members ? `<p>${topic.members} thành viên đã chọn chủ đề này trong “Chủ đề quan tâm” sẽ không còn nó.</p>` : ""}
        ${topic.usedBy.length ? `<p class="note">Tên này đang được dùng cho: ${topic.usedBy.map(esc).join("; ")}.</p>` : ""}
        <p class="note">Không hoàn tác được. Muốn tạm ngừng dùng chủ đề thì chọn “Ẩn”.</p>`);
    if (!ok || state.busy) return;
    state.busy = true;
    try {
        const d = await apiClient.modDeleteTopic(topic.id);
        const moved = d.posts + d.questions;
        toast(`Đã xóa chủ đề “${d.name}”.${moved ? ` ${d.posts} bài viết và ${d.questions} câu hỏi chuyển sang “Khác”.` : ""}`);
    } catch (error) {
        toast(error.message, "error");
    } finally {
        state.busy = false;
    }
    await Promise.all([loadTopics(), loadOther(state.other.page)]);
    focusRow(topic.id, "delete");
}

/** A "Hủy" / "Xóa" dialog; resolves true when "Xóa" is pressed (Escape, "Hủy" or a click outside = false). */
function confirmBox(title, html) {
    return new Promise((resolve) => {
        const dlg = document.createElement("dialog");
        dlg.className = "dlg";
        dlg.setAttribute("aria-labelledby", "confirm-title");
        dlg.innerHTML = `<form method="dialog"><h3 id="confirm-title">${esc(title)}</h3>${html}
            <div class="row end"><button class="btn" type="button" value="no">Hủy</button>
            <button class="btn dan solid" type="button" value="yes">${ic("delete")}Xóa</button></div></form>`;
        document.body.append(dlg);
        let done = false;
        const finish = (yes) => {
            if (done) return;
            done = true;
            if (dlg.open) dlg.close();
            dlg.remove();
            resolve(yes);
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

// ---------------------------------------------------------------- posts filed under "Khác"

const postItem = (p) => `<li class="mt-post">
    <div class="mt-post-head"><span class="badge ${p.kind === "QA" ? "lan" : "br"}">${esc(KIND[p.kind] || p.kind)}</span>
        <b>${esc(p.title)}</b></div>
    ${p.excerpt ? `<p class="mt-excerpt">${esc(p.excerpt)}</p>` : ""}
    <p class="note">${esc(p.authorName)} · ${esc(fullDate(p.createdAt))}${p.topics.length
        ? ` · Cùng chủ đề: ${p.topics.map(esc).join(", ")}` : ""}</p></li>`;

async function loadOther(page, focus = false) {
    const box = main.querySelector("#other");
    const title = `<h3 id="other-title" tabindex="-1">${ic("help")}Bài trong “Khác”</h3>`;
    try {
        state.other = await apiClient.modOtherTopicPosts(page);
    } catch (error) {
        box.innerHTML = `${title}<p class="note">${esc(error.message)}</p>`;
        return;
    }
    const o = state.other;
    const pages = Math.max(1, Math.ceil(o.total / o.size));
    if (!o.items.length && o.page > 0 && o.total > 0) {
        await loadOther(Math.min(o.page, pages) - 1, focus);     // the page emptied meanwhile: the last one
        return;
    }
    box.innerHTML = `
        <div class="mt-head">${title}<span class="note">${o.total} bài</span></div>
        <p class="note">Bài viết và câu hỏi mới nhất được xếp vào “Khác”. Nhiều bài cùng nói về một chuyện thì nên thêm chủ đề
            cho chuyện đó.</p>
        ${o.items.length ? `<ul class="mt-posts">${o.items.map(postItem).join("")}</ul>`
            : `<p class="note">Chưa có bài nào trong “Khác”.</p>`}
        ${o.total > o.size ? `<div class="row mod-pager">
            <button class="btn sm" type="button" data-page="${o.page - 1}" ${o.page === 0 ? "disabled" : ""} aria-label="Trang trước">‹</button>
            <span class="note">Trang ${o.page + 1}/${pages}</span>
            <button class="btn sm" type="button" data-page="${o.page + 1}" ${o.page + 1 >= pages ? "disabled" : ""} aria-label="Trang sau">›</button>
        </div>` : ""}`;
    if (focus) box.querySelector("#other-title").focus();
}

// ---------------------------------------------------------------- start

const shell = await mountStaffDesk("MODERATOR", "topics");
if (shell) {
    main = shell.main;
    document.title = "Chủ đề blog – Moderator – Senpai ơi";
    renderPage();
    await Promise.all([loadTopics(), loadOther(0)]);
}
