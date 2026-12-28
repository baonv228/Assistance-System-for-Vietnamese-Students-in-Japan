// =========================================================
// ASVSJ - Admin Activity Log Controller
// =========================================================
import { initAdminPage, formatDateTime, showModal } from "../components/admin-layout.js";
import { adminClient } from "../api/admin-client.js";
import {
    actionBadgeClass, actionFilterOptions, actionLabel, logRoleLabel, newestOnly, roleFilterOptions, targetText
} from "../lib/admin-log-view.js";
import { esc, ic } from "../lib/ui.js";

let state = {
    page: 1,
    size: 20,
    action: "",
    role: ""
};

async function main() {
    const user = await initAdminPage("logs");
    if (!user) return;

    const mainEl = document.getElementById("adminMainContent");
    mainEl.innerHTML = `
        <div class="admin-page-header">
            <div>
                <h2>Nhật ký hoạt động quản trị</h2>
                <p>Theo dõi các lần đăng nhập và thao tác của ban quản trị, việc hệ thống tự làm, cùng việc thành viên cắm ghim và thêm địa điểm (Ai làm gì, lúc nào).</p>
            </div>
        </div>

        <div class="admin-filter-bar">
            <select id="logRoleFilter" class="admin-filter-select" aria-label="Lọc theo người làm">${roleFilterOptions()}</select>

            <select id="logActionFilter" class="admin-filter-select" style="min-width: min(260px, 100%);" aria-label="Lọc theo loại hành động">${actionFilterOptions()}</select>

            <button type="button" class="btn sm" id="refreshLogsBtn">
                ${ic("refresh")} Làm mới
            </button>
        </div>

        <div class="admin-card-table" id="logsTableContainer">
            <p class="note" style="padding: 24px;">Đang tải nhật ký hoạt động…</p>
        </div>
    `;

    document.getElementById("logRoleFilter")?.addEventListener("change", (e) => {
        state.role = e.target.value;
        state.page = 1;
        loadLogs();
    });

    document.getElementById("logActionFilter")?.addEventListener("change", (e) => {
        state.action = e.target.value;
        state.page = 1;
        loadLogs();
    });

    document.getElementById("refreshLogsBtn")?.addEventListener("click", loadLogs);

    await loadLogs();
}

const tableBox = () => document.getElementById("logsTableContainer");

const loadLogs = newestOnly(() => adminClient.getLogs(state), {
    // the rows of the choice before stay, dimmed, until the new ones are here
    busy: (on) => tableBox().setAttribute("aria-busy", String(on)),
    draw: (result) => renderLogsTable(tableBox(), result),
    fail: (err) => {
        tableBox().innerHTML = `
            <div class="alert error" style="margin: 16px;">
                ${ic("error")} Lỗi khi tải nhật ký: ${esc(err.message)}
            </div>
        `;
    }
});

function renderLogsTable(container, pageResult) {
    const { items, page, total, totalPages } = pageResult;

    let rowsHtml = "";
    if (items.length === 0) {
        rowsHtml = `
            <tr>
                <td colspan="6" style="text-align:center; padding: 40px;" class="note">
                    Không tìm thấy bản ghi nhật ký hoạt động nào.
                </td>
            </tr>
        `;
    } else {
        rowsHtml = items.map(log => `
                <tr>
                    <td><span class="note">${esc(formatDateTime(log.createdAt))}</span></td>
                    <td>
                        <b>${esc(log.actorName)}</b>
                        <div class="note" style="font-size:12px;">${esc(log.actorEmail)}</div>
                        <div class="note" style="font-size:12px;">Vai trò: ${esc(logRoleLabel(log.actorRole))}</div>
                    </td>
                    <td><span class="badge ${actionBadgeClass(log.action)}">${esc(actionLabel(log.action))}</span></td>
                    <td>${esc(targetText(log))}</td>
                    <td>${esc(log.description || "-")}</td>
                    <td>
                        <button type="button" class="btn sm" style="white-space: nowrap;" data-view-diff="${log.id}" data-log="${esc(JSON.stringify(log))}">
                            ${ic("visibility")} Chi tiết
                        </button>
                    </td>
                </tr>
            `).join("");
    }

    container.innerHTML = `
        <div class="admin-table-responsive">
            <table class="admin-table">
                <thead>
                    <tr>
                        <th style="width: 160px;">Thời gian</th>
                        <th style="width: 180px;">Người thực hiện</th>
                        <th style="width: 150px;">Hành động</th>
                        <th style="width: 130px;">Đối tượng</th>
                        <th>Nội dung mô tả</th>
                        <th style="width: 110px;">Dữ liệu</th>
                    </tr>
                </thead>
                <tbody>
                    ${rowsHtml}
                </tbody>
            </table>
        </div>

        <div class="admin-pagination">
            <span>Hiển thị <b>${items.length}</b> / tổng số <b>${total}</b> bản ghi nhật ký (Trang ${page}/${totalPages || 1})</span>
            <div class="pagination-controls">
                <button type="button" class="btn sm pagination-btn" id="prevPageBtn" ${page <= 1 ? 'disabled' : ''}>
                    ${ic("chevron_left")} Trước
                </button>
                <button type="button" class="btn sm pagination-btn" id="nextPageBtn" ${page >= totalPages ? 'disabled' : ''}>
                    Sau ${ic("chevron_right")}
                </button>
            </div>
        </div>
    `;

    document.getElementById("prevPageBtn")?.addEventListener("click", () => {
        if (state.page > 1) {
            state.page--;
            loadLogs();
        }
    });

    document.getElementById("nextPageBtn")?.addEventListener("click", () => {
        if (state.page < totalPages) {
            state.page++;
            loadLogs();
        }
    });

    container.querySelectorAll("[data-view-diff]").forEach(btn => {
        btn.addEventListener("click", () => {
            const log = JSON.parse(btn.getAttribute("data-log"));
            openDiffModal(log);
        });
    });
}

function openDiffModal(log) {
    const bodyHtml = `
        <div class="field">
            <label>Thời gian:</label>
            <div>${esc(formatDateTime(log.createdAt))}</div>
        </div>
        <div class="field">
            <label>Người thực hiện:</label>
            <div><b>${esc(log.actorName || "Hệ thống")}</b> (${esc(log.actorEmail || "-")})</div>
            <div class="note">Vai trò tại thời điểm ghi: ${esc(logRoleLabel(log.actorRole))}</div>
        </div>
        <div class="field">
            <label>Hành động:</label>
            <div>${esc(actionLabel(log.action))} <span class="note">(${esc(log.action || "-")})</span></div>
        </div>
        <div class="field">
            <label>Đối tượng:</label>
            <div>${esc(targetText(log))}${log.targetType ? ` <span class="note">(${esc(log.targetType)})</span>` : ""}</div>
        </div>
        <div class="field">
            <label>Mô tả:</label>
            <div style="overflow-wrap:anywhere;">${esc(log.description || "-")}</div>
        </div>
        ${hasStoredValue(log.oldValue) ? `
            <div class="field">
                <label>Dữ liệu trước thay đổi (Old Value):</label>
                <pre style="background:var(--surface-2); padding:10px; border-radius:8px; overflow:auto; font-size:12.5px;"><code>${esc(formatJson(log.oldValue))}</code></pre>
            </div>
        ` : ''}
        ${hasStoredValue(log.newValue) ? `
            <div class="field">
                <label>Dữ liệu sau thay đổi (New Value):</label>
                <pre style="background:var(--brand-soft); color:var(--brand-text); padding:10px; border-radius:8px; overflow:auto; font-size:12.5px;"><code>${esc(formatJson(log.newValue))}</code></pre>
            </div>
        ` : ''}
    `;

    showModal({
        title: `Chi tiết nhật ký kiểm toán #${log.id}`,
        bodyHtml,
        confirmText: "Đóng",
        confirmClass: "pri",
        onConfirm: () => false
    });
}

function hasStoredValue(value) {
    return value !== null && value !== undefined && value !== "" && value !== "null";
}

function formatJson(str) {
    try {
        const obj = JSON.parse(str);
        return JSON.stringify(obj, null, 2);
    } catch {
        return str;
    }
}

main();
