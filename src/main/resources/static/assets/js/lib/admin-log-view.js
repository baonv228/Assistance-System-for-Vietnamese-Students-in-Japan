/**
 * What the Admin's activity log says in words: every action code the server writes (label, badge, group of the "loại
 * hành động" filter), the kinds of target and the roles. Used by "Nhật ký hoạt động" (adminLogs.js) and, through
 * admin-ui.js, by the account page. A new action code gets its row in ACTION_GROUPS: src/test/js/admin-log-view.test.mjs
 * reads the codes from the Java files and fails while one is missing.
 */
import { esc } from "./ui.js";

// [code, label in the table, badge, label in the filter when it says more]
// Badges: ok = added or approved, lan = changed, warn = hidden or set aside, crit = removed or refused, br = a role
const ACTION_GROUPS = [
    ["Tài khoản và hệ thống", [
        ["SIGN_IN", "Đăng nhập", "", "Đăng nhập của ban quản trị"],
        ["USER_ROLE_CHANGE", "Đổi vai trò", "br", "Đổi vai trò người dùng"],
        ["USER_STATUS_CHANGE", "Đổi trạng thái", "warn", "Đổi trạng thái tài khoản"],
        ["TAG_APPROVED", "Duyệt tag", "ok", "Duyệt tag định danh"],
        ["TAG_REJECTED", "Từ chối tag", "crit", "Từ chối tag định danh"],
        ["SETTING_UPDATE", "Sửa cấu hình", "lan", "Cập nhật tham số cấu hình"],
        ["KEYWORD_ADD", "Thêm từ cấm", "ok", "Thêm từ khóa cấm"],
        ["KEYWORD_UPDATE", "Sửa từ cấm", "lan", "Sửa từ khóa cấm"],
        ["KEYWORD_DELETE", "Xóa từ cấm", "crit", "Xóa từ khóa cấm"],
        ["EMERGENCY_CONTACT_CREATED", "Thêm số khẩn cấp", "ok"],
        ["EMERGENCY_CONTACT_UPDATED", "Sửa số khẩn cấp", "lan"],
        ["EMERGENCY_CONTACT_SHOWN", "Hiện số khẩn cấp", "lan"],
        ["EMERGENCY_CONTACT_HIDDEN", "Ẩn số khẩn cấp", "warn"],
        ["EMERGENCY_CONTACT_REORDERED", "Sắp xếp số khẩn cấp", "lan"],
        ["EMERGENCY_CONTACT_DELETED", "Xóa số khẩn cấp", "crit"],
        ["WORK_RULE_CREATED", "Thêm phiên bản quy định", "ok", "Thêm phiên bản quy định làm thêm"],
        ["WORK_RULE_UPDATED", "Sửa phiên bản quy định", "lan", "Sửa phiên bản quy định làm thêm"],
        ["WORK_RULE_DELETED", "Xóa phiên bản quy định", "crit", "Xóa phiên bản quy định làm thêm"],
        ["WORK_MIN_WAGE_CREATED", "Thêm lương tối thiểu", "ok"],
        ["WORK_MIN_WAGE_UPDATED", "Sửa lương tối thiểu", "lan"],
        ["WORK_MIN_WAGE_DELETED", "Xóa lương tối thiểu", "crit"],
        ["WORK_THRESHOLD_CREATED", "Thêm mốc thu nhập", "ok"],
        ["WORK_THRESHOLD_UPDATED", "Sửa mốc thu nhập", "lan"],
        ["WORK_THRESHOLD_DELETED", "Xóa mốc thu nhập", "crit"]
    ]],
    ["Báo cáo nội dung", [
        ["REPORT_REMOVED", "Gỡ nội dung", "crit", "Gỡ nội dung bị báo cáo"],
        ["REPORT_DISMISSED", "Bỏ qua báo cáo sai", "warn", "Bỏ qua báo cáo sai về nội dung"],
        ["REPORT_RESTORED", "Khôi phục nội dung", "ok", "Khôi phục nội dung đã gỡ"],
        ["HELD_APPROVED", "Duyệt nội dung nghi ngờ", "ok"],
        ["HELD_REFUSED", "Từ chối nội dung nghi ngờ", "crit"]
    ]],
    ["Địa điểm", [
        ["PIN_CREATED", "Cắm ghim", "ok", "Thành viên cắm ghim địa điểm"],
        ["PLACE_CREATED", "Thêm địa điểm", "ok"],
        ["PIN_APPROVED", "Duyệt ghim", "ok", "Duyệt ghim địa điểm"],
        ["PIN_REJECTED", "Từ chối ghim", "crit", "Từ chối ghim địa điểm"],
        ["PIN_MERGED", "Gộp ghim", "lan", "Gộp ghim vào địa điểm có sẵn"],
        ["PLACE_UPDATED", "Sửa địa điểm", "lan", "Sửa thông tin địa điểm"],
        ["PLACE_REMOVED", "Gỡ địa điểm", "crit", "Gỡ địa điểm khỏi bản đồ"],
        ["PLACE_RESTORED", "Khôi phục địa điểm", "ok"],
        ["PLACE_CLOSED", "Gắn nhãn đóng cửa", "warn", "Gắn nhãn đã đóng cửa"],
        ["PLACE_REOPENED", "Gỡ nhãn đóng cửa", "ok", "Gỡ nhãn đã đóng cửa"],
        ["CLOSED_REPORTS_DISMISSED", "Bỏ báo đóng cửa", "warn", "Bỏ các báo cáo đã đóng cửa"],
        ["PLACE_REPORTS_RESOLVED", "Xử lý báo sai thông tin", "ok", "Xử lý báo cáo sai thông tin"],
        ["PLACE_REPORTS_DISMISSED", "Bỏ báo sai thông tin", "warn", "Bỏ báo cáo sai thông tin"],
        ["PLACE_MERGED", "Gộp địa điểm trùng", "lan", "Gộp địa điểm trùng lặp"],
        ["PLACE_DUPLICATE_DISMISSED", "Đánh dấu không trùng", "lan", "Đánh dấu hai địa điểm không trùng"]
    ]],
    ["Cẩm nang, FAQ và Trợ lý", [
        ["GUIDE_CREATED", "Thêm cẩm nang", "ok"],
        ["GUIDE_UPDATED", "Sửa cẩm nang", "lan"],
        ["GUIDE_DELETED", "Xóa cẩm nang", "crit"],
        ["FAQ_CREATED", "Thêm FAQ", "ok"],
        ["FAQ_UPDATED", "Sửa FAQ", "lan"],
        ["FAQ_SHOWN", "Hiện FAQ", "lan"],
        ["FAQ_HIDDEN", "Ẩn FAQ", "warn"],
        ["FAQ_SUGGESTION_SKIPPED", "Bỏ qua đề xuất FAQ", "warn"],
        ["KB_DOCUMENT_CREATED", "Thêm tài liệu Trợ lý", "ok"],
        ["KB_DOCUMENT_UPDATED", "Sửa tài liệu Trợ lý", "lan"],
        ["KB_DOCUMENT_HIDDEN", "Ẩn tài liệu Trợ lý", "warn"],
        ["KB_DOCUMENT_SHOWN", "Hiện tài liệu Trợ lý", "lan"],
        ["KB_DOCUMENT_DELETED", "Xóa tài liệu Trợ lý", "crit"],
        ["KB_SYNCED", "Đồng bộ kho tri thức", "lan", "Đồng bộ kho tri thức Trợ lý"]
    ]],
    ["Blog và sự kiện", [
        ["BLOG_TOPIC_CREATED", "Thêm chủ đề blog", "ok"],
        ["BLOG_TOPIC_RENAMED", "Đổi tên chủ đề blog", "lan"],
        ["BLOG_TOPIC_HIDDEN", "Ẩn chủ đề blog", "warn"],
        ["BLOG_TOPIC_SHOWN", "Hiện chủ đề blog", "lan"],
        ["BLOG_TOPIC_REORDERED", "Sắp xếp chủ đề blog", "lan"],
        ["BLOG_TOPIC_DELETED", "Xóa chủ đề blog", "crit"],
        ["EVENT_CREATED", "Đăng sự kiện", "ok"],
        ["EVENT_UPDATED", "Sửa sự kiện", "lan"],
        ["EVENT_DELETED", "Xóa sự kiện", "crit"]
    ]],
    ["Nhật ngữ", [
        ["LEARNING_TOPIC_CREATED", "Thêm chủ đề học", "ok"],
        ["LEARNING_TOPIC_UPDATED", "Sửa chủ đề học", "lan"],
        ["LEARNING_TOPIC_DELETED", "Xóa chủ đề học", "crit"],
        ["PHRASE_CREATED", "Thêm mẫu câu", "ok", "Thêm mẫu câu, từ vựng"],
        ["PHRASE_UPDATED", "Sửa mẫu câu", "lan", "Sửa mẫu câu, từ vựng"],
        ["PHRASE_DELETED", "Xóa mẫu câu", "crit", "Xóa mẫu câu, từ vựng"],
        ["PHRASE_REPORT_DISMISSED", "Bỏ báo lỗi mẫu câu", "warn", "Bỏ qua báo lỗi mẫu câu"]
    ]]
];

const ACTIONS = new Map(ACTION_GROUPS.flatMap(([, actions]) =>
    actions.map(([code, label, badge, filter]) => [code, { label, badge, filter: filter || label }])));

const TARGETS = {
    USER: "Tài khoản",
    SETTING: "Cấu hình",
    BANNED_KEYWORD: "Từ khóa cấm",
    EMERGENCY_CONTACT: "Số khẩn cấp",
    WORK_RULE: "Quy định làm thêm",
    WORK_MIN_WAGE: "Lương tối thiểu",
    WORK_THRESHOLD: "Mốc thu nhập",
    PLACE: "Địa điểm",
    BLOG: "Bài viết, câu hỏi",    // report cases keep one kind for both; the description says which
    QUESTION: "Câu hỏi",
    COMMENT: "Bình luận",
    REVIEW: "Review",
    MESSAGE: "Tin nhắn",
    GUIDE: "Cẩm nang",
    FAQ: "FAQ",
    KB_DOCUMENT: "Tài liệu Trợ lý",
    BLOG_TOPIC: "Chủ đề blog",
    EVENT: "Sự kiện",
    LEARNING_TOPIC: "Chủ đề học",
    PHRASE: "Mẫu câu"
};

/** The filter "người làm": the values are ActivityLogService.getLogs' (STAFF = everyone but members). */
const ROLES = {
    ADMIN: "Quản trị viên",
    MODERATOR: "Kiểm duyệt viên",
    ACADEMIC_MANAGER: "Biên tập viên nội dung",
    USER: "Thành viên"
};
const ROLE_FILTERS = [["", "Mọi người làm"], ["STAFF", "Quản trị và kiểm duyệt (không gồm thành viên)"],
    ...Object.entries(ROLES)];

export const ACTION_CODES = [...ACTIONS.keys()];
export const actionLabel = (action) => ACTIONS.get(action)?.label || action;
export const actionBadgeClass = (action) => ACTIONS.get(action)?.badge || "";
export const hasTargetLabel = (type) => Object.hasOwn(TARGETS, type);

/** "Quản trị viên"…; rows written before V27 have no role. */
export const logRoleLabel = (role) => ROLES[role] || role || "Chưa lưu";

/** "Địa điểm #12"; "-" for a row without a target; a kind not named here keeps its code. */
export function targetText(log) {
    if (!log.targetType) return "-";
    const id = log.targetId === null || log.targetId === undefined ? "" : ` #${log.targetId}`;
    return (hasTargetLabel(log.targetType) ? TARGETS[log.targetType] : log.targetType) + id;
}

const option = (value, text) => `<option value="${esc(value)}">${esc(text)}</option>`;

export const roleFilterOptions = () => ROLE_FILTERS.map(([value, text]) => option(value, text)).join("");

export const actionFilterOptions = () => option("", "Tất cả loại hành động")
    + ACTION_GROUPS.map(([group, actions]) => `<optgroup label="${esc(group)}">${actions
        .map(([code]) => option(code, ACTIONS.get(code).filter)).join("")}</optgroup>`).join("");

/**
 * Loads a list that the reader may ask for again before the answer is back (two filters changed quickly, a slow
 * network): only the newest request is drawn, an older answer or failure coming in late is dropped.
 * `busy(true)` while the newest runs, `busy(false)` once it ended.
 */
export function newestOnly(ask, { busy, draw, fail }) {
    let newest = 0;
    return async () => {
        const turn = ++newest;
        busy(true);
        try {
            const result = await ask();
            if (turn !== newest) return;
            busy(false);
            draw(result);
        } catch (error) {
            if (turn !== newest) return;
            busy(false);
            fail(error);
        }
    };
}
