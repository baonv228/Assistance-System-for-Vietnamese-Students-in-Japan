// "Số khẩn cấp" (/admin/emergency, Admin only): the numbers the "Khẩn cấp" page (/emergency) shows below 110 and 119,
// in five fixed groups. API /api/admin/emergency-contacts (feature/emergency/AdminEmergencyController): list (hidden
// numbers too), add, edit, hide/show, delete and the order inside a group. Every number keeps its official source page
// and the day the Admin checked it there. Values from the server go into HTML through esc(); a row's JSON sits in
// data-x.
import { initAdminPage, showModal, toast } from "../components/admin-layout.js";
import { adminClient } from "../api/admin-client.js";
import { esc, ic } from "../lib/ui.js";
import { dayLabel, sourceLabel, updatedLabel, webAddress } from "../lib/emergency-view.js";

/** "cần chốt": a number whose check is older than this is marked, so the Admin opens its source again. */
const STALE_DAYS = 365;
const DAY_MS = 24 * 60 * 60 * 1000;

let main = null;
let data = null;           // { categories, contacts, limits, today }
let form = null;           // null = closed; { row } = edit; { row: null, category } = new
let dirty = false;         // something typed in the open form
let busy = false;          // a row action is on its way
let focusAfter = null;     // { id, act } to focus once the list is drawn again

start();

async function start() {
    const user = await initAdminPage("emergency");
    if (!user) return;
    main = document.getElementById("adminMainContent");
    main.innerHTML = `
        <div class="admin-page-header">
            <div>
                <h2>Số khẩn cấp</h2>
                <p>Các số hiện trên trang “Khẩn cấp”, dưới hai nút 110 và 119 (hai nút này viết sẵn trong trang, luôn có).
                    Mỗi số cần trang nguồn chính thức và ngày bạn kiểm tra số trên trang đó. Trình duyệt của người xem
                    giữ danh sách tối đa 5 phút, nên thay đổi có thể cần đến 5 phút mới hiện ở đó.</p>
            </div>
            <div class="ema-head-actions">
                <a class="btn sm" href="/emergency" target="_blank" rel="noopener">${ic("open_in_new")}Xem trang Khẩn cấp</a>
                <button type="button" class="btn sm pri" id="emaAdd">${ic("add")}Thêm số</button>
            </div>
        </div>
        <div id="emaFormSlot"></div>
        <div id="emaGroups" class="ema-groups"><p class="note">Đang tải số khẩn cấp…</p></div>`;
    document.getElementById("emaAdd").addEventListener("click", () => openForm(null, null));
    main.querySelector("#emaGroups").addEventListener("click", onGroupsClick);
    window.addEventListener("beforeunload", (event) => {
        if (form && dirty) event.preventDefault();
    });
    await reload();
}

async function reload() {
    const groups = document.getElementById("emaGroups");
    try {
        data = await adminClient.getEmergencyContacts();
        drawGroups();
    } catch (err) {
        groups.innerHTML = `<div class="alert error ema-failure">${esc(err.message || "Không tải được danh sách số.")}
            <button type="button" class="btn sm" id="emaRetry">${ic("refresh")}Thử lại</button></div>`;
        document.getElementById("emaRetry").addEventListener("click", reload);
    }
}

// ---------------------------------------------------------------- list
function drawGroups() {
    const groups = document.getElementById("emaGroups");
    const contacts = Array.isArray(data?.contacts) ? data.contacts : [];
    groups.innerHTML = (data?.categories || []).map((category) => {
        const rows = contacts.filter((row) => row.category === category.code);
        const hidden = rows.filter((row) => !row.active).length;
        const count = rows.length
            ? `${rows.length} số${hidden ? ` · ${hidden} đang ẩn` : ""}`
            : "Chưa có số";
        return `<section class="admin-panel ema-group" aria-labelledby="ema-g-${esc(category.code)}">
            <div class="ema-group-head">
                <h3 id="ema-g-${esc(category.code)}">${esc(category.label)} <span class="note ema-count">${esc(count)}</span></h3>
                <button type="button" class="btn sm" data-add="${esc(category.code)}">${ic("add")}Thêm vào nhóm này</button>
            </div>
            ${rows.length
                ? `<ol class="ema-list">${rows.map((row, i) => rowHtml(row, i, rows.length)).join("")}</ol>`
                : `<p class="note">Nhóm này chưa có số nào; nhóm trống không hiện trên trang Khẩn cấp.</p>`}
        </section>`;
    }).join("");
    restoreFocus();
}

function rowHtml(row, index, total) {
    const source = webAddress(row.sourceUrl);
    const days = ageInDays(row.verifiedOn, data?.today);
    const facts = [
        ["translate", "Ngôn ngữ", row.languages],
        ["schedule", "Giờ", row.hours],
        ["location_on", "Khu vực", row.regionNote]
    ].filter(([, , value]) => value)
        .map(([icon, label, value]) => `<li>${ic(icon)}<span><span class="sr-only">${esc(label)}: </span>${esc(value)}</span></li>`)
        .join("");
    const updated = updatedLabel(row.updatedAt);
    const name = esc(row.name);
    return `<li class="ema-row${row.active ? "" : " off"}" data-id="${esc(row.id)}" data-x="${esc(JSON.stringify(row))}" tabindex="-1">
        <div class="ema-main">
            <div class="ema-title">
                <b>${name}</b>
                ${row.active ? "" : `<span class="badge">${ic("visibility_off")}Đang ẩn</span>`}
                ${days !== null && days > STALE_DAYS ? `<span class="badge warn">${ic("history")}Hơn 1 năm chưa kiểm tra</span>` : ""}
            </div>
            <div class="ema-phone"><span class="ema-num">${esc(row.phone)}</span>
                <span class="note">Bấm gọi: <span class="ema-dial">${esc(row.dial)}</span></span></div>
            ${row.description ? `<p class="ema-desc">${esc(row.description)}</p>` : ""}
            ${facts ? `<ul class="ema-facts">${facts}</ul>` : ""}
            <p class="note ema-src">Nguồn: ${source
                ? `<a href="${esc(source)}" target="_blank" rel="noopener">${esc(sourceLabel(source))}</a>`
                : esc(row.sourceUrl)} · Kiểm tra ngày ${esc(dayLabel(row.verifiedOn))}${updated
                ? ` · Sửa lần cuối ${esc(updated)} (giờ Nhật)${row.updatedByName ? ` bởi ${esc(row.updatedByName)}` : ""}`
                : ""}</p>
        </div>
        <div class="ema-actions">
            <button type="button" class="btn sm ema-move" data-act="up" ${index === 0 ? "disabled" : ""}
                aria-label="Đưa “${name}” lên trên" title="Đưa lên trên">${ic("arrow_upward")}</button>
            <button type="button" class="btn sm ema-move" data-act="down" ${index === total - 1 ? "disabled" : ""}
                aria-label="Đưa “${name}” xuống dưới" title="Đưa xuống dưới">${ic("arrow_downward")}</button>
            <button type="button" class="btn sm" data-act="edit" aria-label="Sửa “${name}”">${ic("edit")}Sửa</button>
            <button type="button" class="btn sm" data-act="toggle" aria-label="${row.active ? "Ẩn" : "Hiện"} “${name}”">${row.active
                ? `${ic("visibility_off")}Ẩn` : `${ic("visibility")}Hiện`}</button>
            <button type="button" class="btn sm dan" data-act="delete" aria-label="Xóa “${name}”">${ic("delete")}Xóa</button>
        </div>
    </li>`;
}

/** Whole days from the check to today (both "yyyy-mm-dd"), or null. */
function ageInDays(checked, today) {
    const from = Date.parse(`${checked}T00:00:00Z`);
    const to = Date.parse(`${today}T00:00:00Z`);
    return Number.isNaN(from) || Number.isNaN(to) ? null : Math.round((to - from) / DAY_MS);
}

function restoreFocus() {
    if (!focusAfter) return;
    const { id, act } = focusAfter;
    focusAfter = null;
    const row = document.querySelector(`.ema-row[data-id="${CSS.escape(String(id))}"]`);
    if (!row) return;
    // a number moved to the top or the bottom keeps the focus on the other arrow
    const other = { up: "down", down: "up" }[act];
    const button = [act, other].filter(Boolean).map((name) => row.querySelector(`[data-act="${name}"]`))
        .find((candidate) => candidate && !candidate.disabled);
    if (button) button.focus();
    else row.focus();
}

function onGroupsClick(event) {
    const add = event.target.closest("[data-add]");
    if (add) {
        openForm(null, add.dataset.add);
        return;
    }
    const button = event.target.closest("[data-act]");
    if (!button) return;
    const item = button.closest(".ema-row");
    let row;
    try {
        row = JSON.parse(item.dataset.x);
    } catch {
        return;
    }
    const act = button.dataset.act;
    if (act === "edit") openForm(row, null);
    else if (act === "toggle") toggle(row);
    else if (act === "delete") confirmDelete(row);
    else if (act === "up" || act === "down") move(row, act === "up" ? -1 : 1);
}

// ---------------------------------------------------------------- row actions
async function toggle(row) {
    if (busy) return;
    busy = true;
    try {
        await adminClient.setEmergencyContactActive(row.id, !row.active);
        toast(row.active ? `Đã ẩn “${row.name}” khỏi trang Khẩn cấp.` : `“${row.name}” đã hiện trên trang Khẩn cấp.`,
            "success");
        focusAfter = { id: row.id, act: "toggle" };
    } catch (err) {
        toast(err.message || "Không đổi được trạng thái của số này.", "error");
    } finally {
        busy = false;
    }
    await reload();
}

function confirmDelete(row) {
    showModal({
        title: "Xóa số khẩn cấp?",
        bodyHtml: `<p>Xóa hẳn “<b>${esc(row.name)}</b>” (${esc(row.phone)}) khỏi danh sách? Số này sẽ không còn trên trang
            Khẩn cấp và không lấy lại được. Muốn tạm ngừng hiện thì chọn “Ẩn”.</p>`,
        confirmText: "Xóa",
        confirmClass: "dan solid",
        onConfirm: async () => {
            try {
                await adminClient.deleteEmergencyContact(row.id);
                toast(`Đã xóa “${row.name}”.`, "success");
                if (form?.row?.id === row.id) closeForm();
            } catch (err) {
                toast(err.message || "Không xóa được số này.", "error");
            }
            await reload();
            return false;
        }
    });
}

/** Moves a number one place up or down inside its group (hidden numbers count: the order is the whole group's). */
async function move(row, step) {
    if (busy) return;
    const ids = (data?.contacts || []).filter((item) => item.category === row.category).map((item) => item.id);
    const from = ids.indexOf(row.id);
    const to = from + step;
    if (from < 0 || to < 0 || to >= ids.length) return;
    [ids[from], ids[to]] = [ids[to], ids[from]];
    busy = true;
    try {
        await adminClient.reorderEmergencyContacts(row.category, ids);
        focusAfter = { id: row.id, act: step < 0 ? "up" : "down" };
    } catch (err) {
        // 409: another Admin changed the group meanwhile; the list below is read again
        toast(err.message || "Không lưu được thứ tự.", "error");
    } finally {
        busy = false;
    }
    await reload();
}

// ---------------------------------------------------------------- add / edit form
function openForm(row, category) {
    if (form && dirty) {
        showModal({
            title: "Bỏ nội dung đang nhập?",
            bodyHtml: `<p>Biểu mẫu đang mở có thay đổi chưa lưu. Bỏ các thay đổi đó để mở biểu mẫu khác?</p>`,
            confirmText: "Bỏ thay đổi",
            confirmClass: "dan solid",
            onConfirm: () => {
                dirty = false;
                openForm(row, category);
                return false;
            }
        });
        return;
    }
    form = { row, category };
    dirty = false;
    drawForm();
}

function closeForm() {
    const returnTo = form?.row ? { id: form.row.id, act: "edit" } : null;
    form = null;
    dirty = false;
    document.getElementById("emaFormSlot").innerHTML = "";
    if (returnTo) {
        focusAfter = returnTo;
        restoreFocus();
    } else {
        document.getElementById("emaAdd")?.focus();
    }
}

function drawForm() {
    const slot = document.getElementById("emaFormSlot");
    const row = form.row;
    const limits = data?.limits || {};
    const value = (key) => (row ? row[key] ?? "" : "");
    const chosen = row ? row.category : (form.category || "");
    const options = (data?.categories || []).map((category) =>
        `<option value="${esc(category.code)}" ${category.code === chosen ? "selected" : ""}>${esc(category.label)}</option>`)
        .join("");
    const text = (key, label, help, attrs = "") => field(key, label,
        `<input id="ema-${key}" name="${key}" class="admin-input" maxlength="${esc(limits[key] || 200)}"
            value="${esc(value(key))}" ${attrs} aria-describedby="ema-${key}-help ema-${key}-err">`, help);
    slot.innerHTML = `
        <section class="admin-panel ema-form" aria-labelledby="emaFormTitle">
            <h3 id="emaFormTitle">${ic(row ? "edit" : "add_call")}${row ? `Sửa “${esc(row.name)}”` : "Thêm số khẩn cấp"}</h3>
            <form id="emaFormEl" novalidate>
                <div class="ema-fields">
                    ${field("category", "Nhóm", `<select id="ema-category" name="category" class="admin-input"
                        aria-describedby="ema-category-help ema-category-err">
                        ${chosen ? "" : `<option value="" selected>Chọn nhóm…</option>`}${options}</select>`,
                        row ? "Đổi nhóm thì số này xếp cuối nhóm mới." : "")}
                    ${text("name", "Tên", "", `placeholder="Ví dụ: Tổng Lãnh sự quán Việt Nam tại Osaka" autocomplete="off"`)}
                    ${text("phone", "Số hiển thị", "Số người dùng nhìn thấy, viết như trên trang nguồn.",
                        `placeholder="Ví dụ: 072-221-6666" autocomplete="off" inputmode="tel"`)}
                    ${text("dial", "Số để bấm gọi (không bắt buộc)",
                        "Để trống: lấy từ số hiển thị. Chỉ chữ số và #, *, + (ví dụ #7119 hoặc 0722216666).",
                        `placeholder="Lấy từ số hiển thị" autocomplete="off" inputmode="tel"`)}
                    ${field("description", "Mô tả", `<textarea id="ema-description" name="description" class="admin-input"
                        rows="3" maxlength="${esc(limits.description || 500)}"
                        aria-describedby="ema-description-help ema-description-err">${esc(value("description"))}</textarea>`,
                        "Số này dùng khi nào, đúng như trang nguồn viết.", "wide")}
                    ${text("languages", "Ngôn ngữ", "", `placeholder="Ví dụ: Tiếng Việt, tiếng Nhật" autocomplete="off"`)}
                    ${text("hours", "Giờ hoạt động", "", `placeholder="Ví dụ: 24 giờ" autocomplete="off"`)}
                    ${text("regionNote", "Ghi chú khu vực", "", `placeholder="Ví dụ: Các tỉnh vùng Kansai" autocomplete="off"`)}
                    ${text("sourceUrl", "Trang nguồn chính thức",
                        "Trang của cơ quan có số này, nơi bạn đã thấy số (https://…).",
                        `type="url" placeholder="https://" autocomplete="off" inputmode="url"`)}
                    ${field("verifiedOn", "Ngày kiểm tra", `<input id="ema-verifiedOn" name="verifiedOn" class="admin-input"
                        type="date" max="${esc(data?.today || "")}" value="${esc(row ? row.verifiedOn : (data?.today || ""))}"
                        aria-describedby="ema-verifiedOn-help ema-verifiedOn-err">`,
                        "Ngày bạn mở trang nguồn và thấy đúng số này.")}
                    ${row ? "" : `<label class="ema-check"><input type="checkbox" id="ema-active" checked>
                        Hiện ngay trên trang Khẩn cấp</label>`}
                </div>
                <p class="alert error" id="emaFormError" role="alert" tabindex="-1" hidden></p>
                <div class="admin-savebar">
                    <button type="submit" class="btn pri" id="emaSave">${ic("save")}${row ? "Lưu" : "Thêm số"}</button>
                    <button type="button" class="btn" id="emaCancel">Hủy</button>
                </div>
            </form>
        </section>`;
    const formEl = document.getElementById("emaFormEl");
    formEl.addEventListener("input", (event) => {
        dirty = true;
        clearFieldError(event.target.name);
    });
    formEl.addEventListener("change", (event) => {
        dirty = true;
        clearFieldError(event.target.name);
    });
    formEl.addEventListener("submit", (event) => {
        event.preventDefault();
        save();
    });
    document.getElementById("emaCancel").addEventListener("click", closeForm);
    slot.scrollIntoView({ block: "start", behavior: "smooth" });
    document.getElementById(row ? "ema-name" : (chosen ? "ema-name" : "ema-category")).focus({ preventScroll: true });
}

function field(key, label, control, help = "", extra = "") {
    return `<div class="field ema-f${extra ? ` ${extra}` : ""}">
        <label for="ema-${key}">${esc(label)}</label>
        ${control}
        ${help ? `<p class="note ema-help" id="ema-${key}-help">${esc(help)}</p>` : ""}
        <p class="field-error" id="ema-${key}-err" hidden></p>
    </div>`;
}

const FIELD_KEYS = ["category", "name", "phone", "dial", "description", "languages", "hours", "regionNote", "sourceUrl",
    "verifiedOn"];

function readForm() {
    const body = {};
    for (const key of FIELD_KEYS) {
        body[key] = document.getElementById(`ema-${key}`).value;
    }
    const active = document.getElementById("ema-active");
    if (active) body.active = active.checked;
    return body;
}

function clearFieldError(key) {
    if (!FIELD_KEYS.includes(key)) return;
    const input = document.getElementById(`ema-${key}`);
    const error = document.getElementById(`ema-${key}-err`);
    input?.removeAttribute("aria-invalid");
    if (error) {
        error.hidden = true;
        error.textContent = "";
    }
}

function showErrors(message, fields) {
    let first = null;
    for (const key of FIELD_KEYS) {
        const text = fields?.[key];
        const input = document.getElementById(`ema-${key}`);
        const error = document.getElementById(`ema-${key}-err`);
        if (!input || !error) continue;
        if (typeof text === "string" && text) {
            input.setAttribute("aria-invalid", "true");
            error.textContent = text;
            error.hidden = false;
            first = first || input;
        } else {
            input.removeAttribute("aria-invalid");
            error.hidden = true;
        }
    }
    const box = document.getElementById("emaFormError");
    box.textContent = message;
    box.hidden = false;
    (first || box).focus?.();
}

async function save() {
    const button = document.getElementById("emaSave");
    if (!form || button.disabled) return;
    const row = form.row;
    const body = readForm();
    document.getElementById("emaFormError").hidden = true;
    button.disabled = true;
    try {
        if (row) {
            const saved = await adminClient.updateEmergencyContact(row.id, body);
            toast(saved?.changed ? "Đã lưu số khẩn cấp." : "Không có thay đổi nào để lưu.",
                saved?.changed ? "success" : "info");
            closeForm();
            focusAfter = { id: row.id, act: "edit" };
        } else {
            const created = await adminClient.createEmergencyContact(body);
            toast("Đã thêm số khẩn cấp.", "success");
            closeForm();
            if (created?.id) focusAfter = { id: created.id, act: "edit" };
        }
        await reload();
    } catch (err) {
        if (err.status === 404) {
            // deleted by another Admin meanwhile
            toast(err.message, "error");
            closeForm();
            await reload();
            return;
        }
        const fields = err.status === 400 && err.fields && typeof err.fields === "object" ? err.fields : {};
        showErrors(err.message || "Không lưu được số này.", fields);
    } finally {
        if (document.body.contains(button)) button.disabled = false;
    }
}
