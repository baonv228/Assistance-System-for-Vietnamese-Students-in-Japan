// =========================================================
// ASVSJ - Admin Activity Log Controller
// =========================================================
import { initAdminPage, formatDateTime, showModal } from "../components/admin-layout.js";
import { adminClient } from "../api/admin-client.js";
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
                <p>Theo dõi các thao tác của quản trị viên, kiểm duyệt viên và hệ thống, cùng việc thành viên cắm ghim và thêm địa điểm (Ai làm gì, lúc nào).</p>
            </div>
        </div>

        <div class="admin-filter-bar">
            <select id="logRoleFilter" class="admin-filter-select" aria-label="Lọc theo người làm">
                <option value="">Mọi người làm</option>
                <option value="STAFF">Quản trị và kiểm duyệt (không gồm thành viên)</option>
                <option value="ADMIN">Quản trị viên</option>
                <option value="MODERATOR">Kiểm duyệt viên</option>
                <option value="ACADEMIC_MANAGER">Biên tập viên nội dung</option>
                <option value="USER">Thành viên</option>
            </select>

            <select id="logActionFilter" class="admin-filter-select" style="min-width: min(260px, 100%);" aria-label="Lọc theo loại hành động">
                <option value="">Tất cả loại hành động</option>
                <option value="USER_ROLE_CHANGE">Đổi vai trò người dùng (USER_ROLE_CHANGE)</option>
                <option value="USER_STATUS_CHANGE">Đổi trạng thái tài khoản (USER_STATUS_CHANGE)</option>
                <option value="SETTING_UPDATE">Cập nhật tham số cấu hình (SETTING_UPDATE)</option>
                <option value="KEYWORD_ADD">Thêm từ khóa cấm (KEYWORD_ADD)</option>
                <option value="KEYWORD_UPDATE">Sửa từ khóa cấm (KEYWORD_UPDATE)</option>
                <option value="KEYWORD_DELETE">Xóa từ khóa cấm (KEYWORD_DELETE)</option>
                <option value="EMERGENCY_CONTACT_CREATED">Thêm số khẩn cấp (EMERGENCY_CONTACT_CREATED)</option>
                <option value="EMERGENCY_CONTACT_UPDATED">Sửa số khẩn cấp (EMERGENCY_CONTACT_UPDATED)</option>
                <option value="EMERGENCY_CONTACT_SHOWN">Hiện số khẩn cấp (EMERGENCY_CONTACT_SHOWN)</option>
                <option value="EMERGENCY_CONTACT_HIDDEN">Ẩn số khẩn cấp (EMERGENCY_CONTACT_HIDDEN)</option>
                <option value="EMERGENCY_CONTACT_REORDERED">Sắp xếp số khẩn cấp (EMERGENCY_CONTACT_REORDERED)</option>
                <option value="EMERGENCY_CONTACT_DELETED">Xóa số khẩn cấp (EMERGENCY_CONTACT_DELETED)</option>
                <option value="KB_DOCUMENT_CREATED">Thêm tài liệu Trợ lý (KB_DOCUMENT_CREATED)</option>
                <option value="KB_DOCUMENT_UPDATED">Sửa tài liệu Trợ lý (KB_DOCUMENT_UPDATED)</option>
                <option value="KB_DOCUMENT_HIDDEN">Ẩn tài liệu Trợ lý (KB_DOCUMENT_HIDDEN)</option>
                <option value="KB_DOCUMENT_SHOWN">Hiện tài liệu Trợ lý (KB_DOCUMENT_SHOWN)</option>
                <option value="KB_DOCUMENT_DELETED">Xóa tài liệu Trợ lý (KB_DOCUMENT_DELETED)</option>
                <option value="KB_SYNCED">Đồng bộ kho tri thức Trợ lý (KB_SYNCED)</option>
                <option value="WORK_RULE_CREATED">Thêm phiên bản quy định làm thêm (WORK_RULE_CREATED)</option>
                <option value="WORK_RULE_UPDATED">Sửa phiên bản quy định làm thêm (WORK_RULE_UPDATED)</option>
                <option value="WORK_RULE_DELETED">Xóa phiên bản quy định làm thêm (WORK_RULE_DELETED)</option>
                <option value="WORK_MIN_WAGE_CREATED">Thêm lương tối thiểu (WORK_MIN_WAGE_CREATED)</option>
                <option value="WORK_MIN_WAGE_UPDATED">Sửa lương tối thiểu (WORK_MIN_WAGE_UPDATED)</option>
                <option value="WORK_MIN_WAGE_DELETED">Xóa lương tối thiểu (WORK_MIN_WAGE_DELETED)</option>
                <option value="WORK_THRESHOLD_CREATED">Thêm mốc thu nhập (WORK_THRESHOLD_CREATED)</option>
                <option value="WORK_THRESHOLD_UPDATED">Sửa mốc thu nhập (WORK_THRESHOLD_UPDATED)</option>
                <option value="WORK_THRESHOLD_DELETED">Xóa mốc thu nhập (WORK_THRESHOLD_DELETED)</option>
                <option value="PIN_CREATED">Thành viên cắm ghim địa điểm (PIN_CREATED)</option>
                <option value="PLACE_CREATED">Thêm địa điểm (PLACE_CREATED)</option>
                <option value="PIN_APPROVED">Duyệt ghim địa điểm (PIN_APPROVED)</option>
                <option value="PIN_REJECTED">Từ chối ghim địa điểm (PIN_REJECTED)</option>
                <option value="PIN_MERGED">Gộp ghim vào địa điểm có sẵn (PIN_MERGED)</option>
                <option value="PLACE_UPDATED">Sửa thông tin địa điểm (PLACE_UPDATED)</option>
                <option value="PLACE_REMOVED">Gỡ địa điểm khỏi bản đồ (PLACE_REMOVED)</option>
                <option value="PLACE_RESTORED">Khôi phục địa điểm (PLACE_RESTORED)</option>
                <option value="PLACE_CLOSED">Gắn nhãn đã đóng cửa (PLACE_CLOSED)</option>
                <option value="PLACE_REOPENED">Gỡ nhãn đã đóng cửa (PLACE_REOPENED)</option>
                <option value="CLOSED_REPORTS_DISMISSED">Bỏ các báo cáo đã đóng cửa (CLOSED_REPORTS_DISMISSED)</option>
                <option value="PLACE_REPORTS_RESOLVED">Xử lý báo cáo sai thông tin (PLACE_REPORTS_RESOLVED)</option>
                <option value="PLACE_REPORTS_DISMISSED">Bỏ báo cáo sai thông tin (PLACE_REPORTS_DISMISSED)</option>
                <option value="PLACE_MERGED">Gộp địa điểm trùng lặp (PLACE_MERGED)</option>
                <option value="PLACE_DUPLICATE_DISMISSED">Đánh dấu hai địa điểm không trùng (PLACE_DUPLICATE_DISMISSED)</option>
            </select>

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

async function loadLogs() {
    const container = document.getElementById("logsTableContainer");
    if (!container) return;

    try {
        const result = await adminClient.getLogs(state);
        renderLogsTable(container, result);
    } catch (err) {
        container.innerHTML = `
            <div class="alert error" style="margin: 16px;">
                ${ic("error")} Lỗi khi tải nhật ký: ${esc(err.message)}
            </div>
        `;
    }
}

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
                        <div class="note" style="font-size:12px;">Vai trò: ${esc(log.actorRole || "Chưa lưu")}</div>
                    </td>
                    <td><span class="badge ${getActionBadgeClass(log.action)}">${esc(formatAction(log.action))}</span></td>
                    <td><code>${esc(formatTarget(log.targetType))}${log.targetId ? ` #${log.targetId}` : ""}</code></td>
                    <td>${esc(log.description || "-")}</td>
                    <td>
                        <button type="button" class="btn sm" data-view-diff="${log.id}" data-log="${esc(JSON.stringify(log))}">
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
    const actorRole = log.actorRole || "Chưa lưu";
    const target = log.targetType
        ? `${formatTarget(log.targetType)}${log.targetId !== null && log.targetId !== undefined ? ` #${log.targetId}` : ""}`
        : "-";
    const bodyHtml = `
        <div class="field">
            <label>Thời gian:</label>
            <div>${esc(formatDateTime(log.createdAt))}</div>
        </div>
        <div class="field">
            <label>Người thực hiện:</label>
            <div><b>${esc(log.actorName || "Hệ thống")}</b> (${esc(log.actorEmail || "-")})</div>
            <div class="note">Vai trò tại thời điểm ghi: ${esc(actorRole)}</div>
        </div>
        <div class="field">
            <label>Hành động:</label>
            <div>${esc(formatAction(log.action))} <span class="note">(${esc(log.action || "-")})</span></div>
        </div>
        <div class="field">
            <label>Đối tượng:</label>
            <div>${esc(target)}</div>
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

function formatAction(action) {
    switch (action) {
        case "USER_ROLE_CHANGE": return "Đổi vai trò";
        case "USER_STATUS_CHANGE": return "Đổi trạng thái";
        case "SETTING_UPDATE": return "Sửa cấu hình";
        case "KEYWORD_ADD": return "Thêm từ cấm";
        case "KEYWORD_UPDATE": return "Sửa từ cấm";
        case "KEYWORD_DELETE": return "Xóa từ cấm";
        case "EMERGENCY_CONTACT_CREATED": return "Thêm số khẩn cấp";
        case "EMERGENCY_CONTACT_UPDATED": return "Sửa số khẩn cấp";
        case "EMERGENCY_CONTACT_SHOWN": return "Hiện số khẩn cấp";
        case "EMERGENCY_CONTACT_HIDDEN": return "Ẩn số khẩn cấp";
        case "EMERGENCY_CONTACT_REORDERED": return "Sắp xếp số khẩn cấp";
        case "EMERGENCY_CONTACT_DELETED": return "Xóa số khẩn cấp";
        case "KB_DOCUMENT_CREATED": return "Thêm tài liệu Trợ lý";
        case "KB_DOCUMENT_UPDATED": return "Sửa tài liệu Trợ lý";
        case "KB_DOCUMENT_HIDDEN": return "Ẩn tài liệu Trợ lý";
        case "KB_DOCUMENT_SHOWN": return "Hiện tài liệu Trợ lý";
        case "KB_DOCUMENT_DELETED": return "Xóa tài liệu Trợ lý";
        case "KB_SYNCED": return "Đồng bộ kho tri thức";
        case "WORK_RULE_CREATED": return "Thêm phiên bản quy định";
        case "WORK_RULE_UPDATED": return "Sửa phiên bản quy định";
        case "WORK_RULE_DELETED": return "Xóa phiên bản quy định";
        case "WORK_MIN_WAGE_CREATED": return "Thêm lương tối thiểu";
        case "WORK_MIN_WAGE_UPDATED": return "Sửa lương tối thiểu";
        case "WORK_MIN_WAGE_DELETED": return "Xóa lương tối thiểu";
        case "WORK_THRESHOLD_CREATED": return "Thêm mốc thu nhập";
        case "WORK_THRESHOLD_UPDATED": return "Sửa mốc thu nhập";
        case "WORK_THRESHOLD_DELETED": return "Xóa mốc thu nhập";
        case "PIN_CREATED": return "Cắm ghim";
        case "PLACE_CREATED": return "Thêm địa điểm";
        case "PIN_APPROVED": return "Duyệt ghim";
        case "PIN_REJECTED": return "Từ chối ghim";
        case "PIN_MERGED": return "Gộp ghim";
        case "PLACE_UPDATED": return "Sửa địa điểm";
        case "PLACE_REMOVED": return "Gỡ địa điểm";
        case "PLACE_RESTORED": return "Khôi phục địa điểm";
        case "PLACE_CLOSED": return "Gắn nhãn đóng cửa";
        case "PLACE_REOPENED": return "Gỡ nhãn đóng cửa";
        case "CLOSED_REPORTS_DISMISSED": return "Bỏ báo đóng cửa";
        case "PLACE_REPORTS_RESOLVED": return "Xử lý báo sai thông tin";
        case "PLACE_REPORTS_DISMISSED": return "Bỏ báo sai thông tin";
        case "PLACE_MERGED": return "Gộp địa điểm trùng";
        case "PLACE_DUPLICATE_DISMISSED": return "Đánh dấu không trùng";
        default: return action;
    }
}

/** Loại đối tượng của nhật ký: tên tiếng Việt cho các loại của "Quy định làm thêm" và địa điểm, các loại khác giữ nguyên mã. */
function formatTarget(targetType) {
    switch (targetType) {
        case "WORK_RULE": return "Quy định làm thêm (WORK_RULE)";
        case "WORK_MIN_WAGE": return "Lương tối thiểu (WORK_MIN_WAGE)";
        case "WORK_THRESHOLD": return "Mốc thu nhập (WORK_THRESHOLD)";
        case "PLACE": return "Địa điểm (PLACE)";
        default: return targetType || "-";
    }
}

function getActionBadgeClass(action) {
    switch (action) {
        case "USER_ROLE_CHANGE": return "br";
        case "USER_STATUS_CHANGE": return "warn";
        case "SETTING_UPDATE": return "lan";
        case "KEYWORD_ADD": return "ok";
        case "KEYWORD_UPDATE": return "lan";
        case "KEYWORD_DELETE": return "crit";
        case "EMERGENCY_CONTACT_CREATED": return "ok";
        case "EMERGENCY_CONTACT_UPDATED":
        case "EMERGENCY_CONTACT_SHOWN":
        case "EMERGENCY_CONTACT_REORDERED": return "lan";
        case "EMERGENCY_CONTACT_HIDDEN": return "warn";
        case "EMERGENCY_CONTACT_DELETED": return "crit";
        case "KB_DOCUMENT_CREATED": return "ok";
        case "KB_DOCUMENT_UPDATED":
        case "KB_DOCUMENT_SHOWN":
        case "KB_SYNCED": return "lan";
        case "KB_DOCUMENT_HIDDEN": return "warn";
        case "KB_DOCUMENT_DELETED": return "crit";
        case "WORK_RULE_CREATED":
        case "WORK_MIN_WAGE_CREATED":
        case "WORK_THRESHOLD_CREATED": return "ok";
        case "WORK_RULE_UPDATED":
        case "WORK_MIN_WAGE_UPDATED":
        case "WORK_THRESHOLD_UPDATED": return "lan";
        case "WORK_RULE_DELETED":
        case "WORK_MIN_WAGE_DELETED":
        case "WORK_THRESHOLD_DELETED": return "crit";
        case "PIN_CREATED":
        case "PLACE_CREATED":
        case "PIN_APPROVED":
        case "PLACE_RESTORED":
        case "PLACE_REOPENED":
        case "PLACE_REPORTS_RESOLVED": return "ok";
        case "PIN_REJECTED":
        case "PLACE_REMOVED": return "crit";
        case "PIN_MERGED":
        case "PLACE_UPDATED":
        case "PLACE_MERGED":
        case "PLACE_DUPLICATE_DISMISSED": return "lan";
        case "PLACE_CLOSED":
        case "CLOSED_REPORTS_DISMISSED":
        case "PLACE_REPORTS_DISMISSED": return "warn";
        default: return "";
    }
}

main();
