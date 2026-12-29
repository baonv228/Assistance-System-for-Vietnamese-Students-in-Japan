// Shell of the staff pages (Moderator, Academic Manager, Admin sample dashboards): top bar plus the side menu of the
// role's modules. A module with an `href` is built and links to its page; the others are marked "Đang phát triển".
// Usage: const user = await mountStaffDesk("MODERATOR", "events");  → fills <body>, returns the user and the main box.
import { currentUser } from "../api/client.js";
import { addSkipLink, logout } from "./site-header.js";
import { esc, ic, LOGO_SVG } from "../lib/ui.js";

/** Modules from the use case specification: [key, icon, name, use cases, href of the built page]. */
export const DESKS = {
    MODERATOR: {
        title: "Trang Moderator",
        home: "/moderator",
        intro: "Kiểm duyệt nội dung cộng đồng, địa điểm, sự kiện và cẩm nang.",
        modules: [
            ["tags", "verified", "Duyệt tag định danh", "UC-M01, UC-M02", "/moderator/tags"],
            ["held", "pending_actions", "Chờ duyệt", "Nội dung có từ nghi ngờ", "/moderator/held"],
            ["reports", "flag", "Báo cáo nội dung", "UC-M03, UC-M04", "/moderator/reports"],
            ["closed", "flag", "Báo cáo địa điểm", "UC-M04", "/moderator/closed"],
            ["pins", "add_location_alt", "Duyệt ghim mới", "UC-M06", "/moderator/pins"],
            ["events", "celebration", "Sự kiện", "UC-M07", "/moderator/events"],
            ["guide", "menu_book", "Cẩm nang", "UC-M08", "/moderator/guides"],
            ["faq-suggestions", "tips_and_updates", "Đề xuất FAQ", "Câu trả lời tiêu biểu", "/moderator/faq-suggestions"],
            ["faq", "quiz", "Quản lý FAQ", "Tạo, chỉnh sửa, ẩn/hiện", "/moderator/faqs"],
            ["knowledge", "smart_toy", "Kho tri thức Trợ lý", "Tài liệu, thử hỏi, câu chưa trả lời được", "/moderator/knowledge"],
            ["topics", "sell", "Chủ đề blog", "UC-M09", "/moderator/topics"],
            ["places", "location_on", "Địa điểm", "UC-M10 – UC-M13", "/moderator/places"],
            ["merge", "merge", "Gộp trùng lặp", "UC-M14", "/moderator/merge"]
        ]
    },
    ACADEMIC_MANAGER: {
        title: "Trang Biên tập viên nội dung tiếng Nhật",
        home: "/academic",
        intro: "Quản lý mẫu câu, từ vựng tiếng Nhật và xử lý báo lỗi của người dùng.",
        modules: [
            ["phrases", "translate", "Thư viện mẫu câu", "UC 12 – 14", "/academic/phrases"],
            ["learn-topics", "category", "Chủ đề học", "UC 9 – 11", "/academic/topics"],
            ["phrase-reports", "report", "Báo cáo mẫu câu", "UC 13 AF1, AF2", "/academic/phrase-reports"]
        ]
    },
    ADMIN: {
        title: "Trang Quản trị viên",
        home: "/admin",
        intro: "Quản lý tài khoản, vai trò, cấu hình hệ thống và theo dõi hoạt động.",
        modules: [
            ["users", "group", "Người dùng và vai trò", "Tối đa 3 Moderator"],
            ["config", "tune", "Cấu hình hệ thống", "Ngưỡng báo cáo, giới hạn tài khoản mới"],
            ["keywords", "block", "Từ khóa cấm", "Bộ lọc nội dung tự động"],
            ["logs", "history", "Nhật ký hệ thống", "Ai làm gì, lúc nào"],
            ["quota", "speed", "Hạn mức dịch vụ", "Bản đồ OpenStreetMap, kiểm duyệt ảnh, lưu trữ"]
        ]
    }
};

/**
 * Checks the role (the server already did; this sends a wrong role to its own home), draws the shell and returns
 * { user, main } where main is the element for the page's content; null when the page is being left.
 * Staff keep to their own pages (common/security/PageAccess): no link to the member site, and the account button opens
 * the role's own "Tài khoản" ({home}/account), not the Member page "Tôi".
 *
 * @param active the module key of this page, "overview" or "account"
 */
export async function mountStaffDesk(role, active = "overview") {
    const desk = DESKS[role];
    const user = await currentUser();
    if (!user) {
        window.location.replace("/login");
        return null;
    }
    if (user.role !== role) {
        window.location.replace(user.homePath);
        return null;
    }
    const link = ([key, icon, name, , href]) => href
        ? `<a href="${href}" ${key === active ? 'aria-current="page"' : ""}>${ic(icon)}${esc(name)}</a>`
        : `<a href="#" data-soon title="Đang phát triển">${ic(icon)}${esc(name)}</a>`;
    document.body.innerHTML = `
        <header class="site-top staff-top">
            <a class="logo" href="${desk.home}" aria-label="Senpai ơi – ${esc(desk.title)}">${LOGO_SVG}<span class="logo-txt">Senpai ơi</span></a>
            <span class="badge br">${esc(user.roleLabel)}</span>
            <span class="grow"></span>
            <div class="site-account">
                <a class="btn sm ${active === "account" ? "on" : ""}" href="${desk.home}/account" title="Tài khoản"
                    ${active === "account" ? 'aria-current="page"' : ""}>${ic("account_circle")}<span class="who">${esc(user.displayName)}</span></a>
                <button class="btn sm" type="button" data-logout title="Đăng xuất">${ic("logout")}<span class="sr-only">Đăng xuất</span></button>
            </div>
        </header>
        <div class="desk">
            <nav class="desk-side" aria-label="Chức năng">
                <span class="side-title">Chức năng</span>
                <a href="${desk.home}" ${active === "overview" ? 'aria-current="page"' : ""}>${ic("space_dashboard")}Tổng quan</a>
                ${desk.modules.map(link).join("")}
            </nav>
            <main class="desk-main" id="desk-main"></main>
        </div>
        <div class="toast" id="toast" role="status" aria-live="polite" hidden></div>`;
    document.querySelector("[data-logout]").addEventListener("click", logout);
    document.querySelectorAll("[data-soon]").forEach((a) => a.addEventListener("click", (e) => e.preventDefault()));
    showCurrentModule(document.querySelector(".desk-side"));
    addSkipLink();
    return { user, main: document.querySelector("#desk-main") };
}

/**
 * On a phone the side menu is one row that scrolls sideways: it starts with this page's module in view. Only the row
 * scrolls, never the page.
 */
export function showCurrentModule(side) {
    const current = side?.querySelector('[aria-current="page"]');
    if (!current || side.scrollWidth <= side.clientWidth) return;
    side.scrollLeft = current.offsetLeft - side.offsetLeft - (side.clientWidth - current.offsetWidth) / 2;
}
