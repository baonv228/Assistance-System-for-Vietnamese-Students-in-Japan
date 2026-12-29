// Thẻ "Từ khóa cấm": mỗi từ có mức "Chặn ngay" hoặc "Chờ duyệt"; thêm, sửa tại chỗ (chữ và mức), xóa, lọc theo mức.
// HTML của từng từ khóa nằm ở lib/admin-keyword-view.js.
import { toast } from "../components/admin-layout.js";
import { adminClient } from "../api/admin-client.js";
import { countLevels, filterKeywords, keywordEditHtml, keywordHtml, levelOf, levelOptions, LEVELS } from "../lib/admin-keyword-view.js";
import { esc, ic } from "../lib/ui.js";

let root = null;
let keywords = [];
let editingId = null;
let saving = false;
let shown = { level: "ALL", q: "" };        // bộ lọc của danh sách

export async function mountKeywords(container) {
    root = container;
    keywords = await adminClient.getKeywords();
    renderCard();
    renderList();
}

async function reload() {
    keywords = await adminClient.getKeywords();
    renderList();
}

/** Khung của thẻ: ô thêm và bộ lọc, chỉ vẽ một lần nên chữ đang gõ không bị mất khi danh sách thay đổi. */
function renderCard() {
    root.innerHTML = `
        <section class="admin-panel" aria-labelledby="kwTitle">
            <h3 id="kwTitle">${ic("block")} Từ khóa cấm</h3>
            <ul class="admin-kw-levels">
                <li><b>${ic(LEVELS.BLOCK[1])} Chặn ngay:</b> không cho gửi. Dùng cho quảng cáo, mời gọi, tên nhà cái.</li>
                <li><b>${ic(LEVELS.REVIEW[1])} Chờ duyệt:</b> giữ bài lại, chỉ người viết thấy; Moderator đọc rồi cho đăng hoặc
                    từ chối. Dùng cho từ mà câu hỏi và lời cảnh báo cũng nhắc tới.</li>
            </ul>
            <details class="admin-kw-help">
                <summary>Bộ lọc đọc từ khóa thế nào?</summary>
                <p class="note">Từ “Chờ duyệt” mà viết che chữ (ví dụ “v.a.y n0ng”) thì vẫn bị chặn ngay. Tên hiển thị, tin nhắn và tên ghim
                    không có bước chờ duyệt nên cả hai mức đều bị chặn.</p>
                <p class="note">Trùng từ khóa bỏ qua chữ hoa/thường, khoảng trắng và ký hiệu nhưng vẫn phân biệt dấu tiếng Việt.
                    Khi lọc nội dung, từ khóa thiếu dấu có thể khớp từ có dấu tương ứng (ví dụ “vay nong” khớp “vay nóng”); các từ có dấu khác nhau vẫn được phân biệt.</p>
                <p class="note">Từ khóa và mức mới áp dụng cho nội dung gửi sau khi lưu và nội dung đang chờ; nội dung đã đăng không bị xét lại.</p>
            </details>
            <form class="admin-kw-form" id="kwForm" novalidate>
                <div class="field">
                    <label for="kwInput">Thêm từ khóa</label>
                    <input id="kwInput" class="admin-input" maxlength="100" autocomplete="off"
                           placeholder="Ví dụ: vay nóng, cá độ" aria-describedby="kwError">
                    <p class="field-error" id="kwError" role="alert" hidden></p>
                </div>
                <div class="field admin-kw-level">
                    <label for="kwLevel">Mức xử lý</label>
                    <select id="kwLevel" class="admin-filter-select">${levelOptions("BLOCK")}</select>
                </div>
                <button type="submit" class="btn pri" id="kwAdd">${ic("add")} Thêm</button>
            </form>
            <div class="admin-kw-tools">
                <div class="admin-search-box">${ic("search")}<input id="kwSearch" class="admin-search-input" type="search"
                    maxlength="100" autocomplete="off" placeholder="Tìm trong danh sách" aria-label="Tìm trong danh sách từ khóa"></div>
                <div class="admin-kw-filter" id="kwFilter" role="group" aria-label="Lọc theo mức xử lý">${[["ALL", "Tất cả"],
                    ...Object.entries(LEVELS).map(([key, [name]]) => [key, name])].map(([key, name]) =>
                    `<button type="button" class="btn sm" data-level="${key}">${esc(name)} <span data-count></span></button>`).join("")}</div>
            </div>
            <div id="kwList"></div>
        </section>`;
    document.getElementById("kwForm").addEventListener("submit", (e) => {
        e.preventDefault();
        add();
    });
    document.getElementById("kwInput").addEventListener("input", clearError);
    document.getElementById("kwLevel").addEventListener("change", clearError);
    document.getElementById("kwSearch").addEventListener("input", (e) => {
        shown.q = e.target.value;
        editingId = null;
        renderList();
    });
    document.getElementById("kwFilter").addEventListener("click", (e) => {
        const button = e.target.closest("[data-level]");
        if (!button || saving) return;
        shown.level = button.dataset.level;
        editingId = null;
        renderList();
    });
}

/** Danh sách theo thứ tự tạo (từ khóa mới nằm cuối), theo bộ lọc đang chọn, và số từ khóa của từng mức. */
function renderList() {
    keywords.sort((a, b) => a.id - b.id);
    const counts = countLevels(keywords, shown.q);
    root.querySelectorAll("#kwFilter [data-level]").forEach((b) => {
        const on = b.dataset.level === shown.level;
        b.classList.toggle("on", on);
        b.setAttribute("aria-pressed", String(on));
        b.querySelector("[data-count]").textContent = `(${counts[b.dataset.level]})`;
    });
    const items = filterKeywords(keywords, shown);
    root.querySelector("#kwList").innerHTML = !keywords.length ? `<p class="note">Chưa có từ khóa cấm nào.</p>`
        : !items.length ? `<p class="note">Không có từ khóa nào khớp bộ lọc.</p>`
            : `<ul class="admin-kw-list">${items.map((kw) => (kw.id === editingId ? keywordEditHtml(kw) : keywordHtml(kw))).join("")}</ul>`;
    root.querySelectorAll("[data-edit]").forEach((b) =>
        b.addEventListener("click", () => startEdit(Number(b.dataset.edit)))
    );
    root.querySelectorAll("[data-del]").forEach((b) =>
        b.addEventListener("click", () => remove(Number(b.dataset.del)))
    );
    root.querySelectorAll("[data-edit-form]").forEach((f) =>
        f.addEventListener("submit", (e) => {
            e.preventDefault();
            saveEdit(Number(f.dataset.editForm), f.elements.keyword.value, f.elements.level.value);
        })
    );
    root.querySelectorAll("[data-cancel]").forEach((b) =>
        b.addEventListener("click", () => {
            if (!saving) closeEdit();
        })
    );
    root.querySelector("[data-edit-form]")?.addEventListener("keydown", (e) => {
        if (e.key === "Escape" && !saving) closeEdit();
    });
    setSaving(saving);
    root.querySelector("[data-edit-form] input")?.focus();
}

/** Đóng ô sửa, trả con trỏ bàn phím về từ khóa vừa sửa. */
function closeEdit() {
    const id = editingId;
    editingId = null;
    renderList();
    focusKeyword(id);
}

function focusKeyword(id) {
    // Không còn trên màn hình (vừa đổi sang mức đang bị lọc bỏ, hoặc đã bị xóa) thì về ô tìm
    (root.querySelector(`[data-edit="${id}"]`) || document.getElementById("kwSearch")).focus();
}

/** Keep the card's actions in order until the mutation and its refreshed list have both finished. */
function setSaving(value) {
    saving = value;
    root.querySelectorAll("button, input, select").forEach((control) => {
        control.disabled = value;
    });
}

/**
 * Lỗi mà người quản trị cần đọc nguyên văn: chữ hoặc mức không hợp lệ, từ không bao giờ bắt được gì (400), cơ sở dữ
 * liệu của máy chủ chưa có mức xử lý (503).
 */
const explains = (err) => err.status === 400 || err.status === 503;

async function add() {
    if (saving) return;
    const input = document.getElementById("kwInput");
    const value = input.value.trim();
    clearError();
    if (!value) {
        showError("Hãy nhập một từ khóa hợp lệ.");
        input.focus();
        return;
    }
    setSaving(true);
    try {
        await adminClient.addKeyword(value, document.getElementById("kwLevel").value);
        toast("Đã cập nhật danh sách từ khóa.", "success");
        input.value = "";
        shown = { level: "ALL", q: "" };            // từ vừa thêm luôn hiện trong danh sách
        document.getElementById("kwSearch").value = "";
        await reload();
    } catch (err) {
        // Lỗi do người dùng (rỗng, quá ngắn/dài, trùng) hiện dưới ô nhập và giữ chữ đã gõ; lỗi khác là toast
        if (explains(err)) showError(err.message);
        else toast("Đã xảy ra lỗi. Vui lòng thử lại sau.", "error");
    } finally {
        setSaving(false);
        input.focus();
    }
}

function startEdit(id) {
    if (saving) return;
    editingId = id;
    renderList();
}

async function saveEdit(id, value, level) {
    if (saving) return;
    const text = value.trim();
    if (!text) {
        showEditError("Hãy nhập một từ khóa hợp lệ.");
        return;
    }
    const before = levelOf(keywords.find((kw) => kw.id === id));
    setSaving(true);
    try {
        // Mức không đổi thì không gửi, để không ghi đè mức mà Admin khác vừa chọn
        const saved = await adminClient.updateKeyword(id, text, level === before ? undefined : level);
        editingId = null;
        toast(saved ? "Đã cập nhật danh sách từ khóa." : "Không có thay đổi nào.", saved ? "success" : "info");
        await reload();
    } catch (err) {
        if (err.status === 404) {
            // Admin khác vừa xóa từ khóa này: tải lại danh sách
            editingId = null;
            toast("Từ khóa này không còn trong danh sách.", "error");
            await reload();
        } else if (explains(err)) {
            showEditError(err.message);
        } else {
            toast("Đã xảy ra lỗi. Vui lòng thử lại sau.", "error");
        }
    } finally {
        setSaving(false);
        if (editingId === null) focusKeyword(id);
        else root.querySelector("[data-edit-form] input")?.focus();
    }
}

async function remove(id) {
    if (saving) return;
    const at = [...root.querySelectorAll("[data-del]")].findIndex((b) => Number(b.dataset.del) === id);
    setSaving(true);
    try {
        try {
            await adminClient.deleteKeyword(id);
            toast("Đã cập nhật danh sách từ khóa.", "success");
        } catch (err) {
            // Already deleted in another tab: refresh the list as after a successful deletion.
            if (err.status !== 400 && err.status !== 404) throw err;
        }
        await reload();
    } catch (err) {
        toast("Đã xảy ra lỗi. Vui lòng thử lại sau.", "error");
    } finally {
        setSaving(false);
        const buttons = root.querySelectorAll("[data-del]");
        (buttons[Math.min(at, buttons.length - 1)] || document.getElementById("kwSearch")).focus();
    }
}

function showError(text) {
    const error = document.getElementById("kwError");
    document.getElementById("kwInput").setAttribute("aria-invalid", "true");
    error.textContent = text;
    error.hidden = false;
}

function clearError() {
    document.getElementById("kwInput")?.removeAttribute("aria-invalid");
    const error = document.getElementById("kwError");
    if (error) error.hidden = true;
}

function showEditError(text) {
    const error = document.getElementById("kwEditError");
    if (!error) return;
    root.querySelector("[data-edit-form] input")?.setAttribute("aria-invalid", "true");
    error.textContent = text;
    error.hidden = false;
}
