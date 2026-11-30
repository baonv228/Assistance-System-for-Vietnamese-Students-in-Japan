// "Tài khoản" of a staff account (Admin, Moderator, Biên tập viên nội dung tiếng Nhật), inside its own shell:
// /admin/account, /moderator/account, /academic/account (<body data-role>). Staff keep to their own pages
// (common/security/PageAccess), so the Member page "Tôi" (/profile, with points, tags, area…) is not theirs.
// Shows name, email, role and sign-in methods; "Đổi mật khẩu" / "Tạo mật khẩu", "Đăng xuất" and "Xóa tài khoản"
// (the last active Admin cannot delete theirs: the server answers with ActiveAdminGuard's message).
import { apiClient } from "../api/client.js";
import { initAdminPage } from "../components/admin-layout.js";
import { bindPasswordCard, passwordCardHtml } from "../components/password-card.js";
import { logout } from "../components/site-header.js";
import { mountStaffDesk } from "../components/staff-desk.js";
import { esc, ic, LOGO_SVG } from "../lib/ui.js";

const PROVIDERS = { GOOGLE: "Google", FACEBOOK: "Facebook" };
const role = document.body.dataset.role;

const main = await mountShell();
if (main) {
    document.title = "Tài khoản – Senpai ơi";
    try {
        render(await apiClient.profile());
    } catch (error) {
        main.innerHTML = `<div class="alert error" role="alert">${esc(error.message)}</div>`;
    }
}

/** The role's own shell; null when the page is being left (not signed in, or another role). */
async function mountShell() {
    if (role === "ADMIN") {
        const user = await initAdminPage("account");
        return user ? document.querySelector("#adminMainContent") : null;
    }
    const shell = await mountStaffDesk(role, "account");
    return shell ? shell.main : null;
}

function render(p) {
    const methods = [p.hasPassword ? "Email và mật khẩu" : null, ...(p.linkedProviders || []).map((x) => PROVIDERS[x] || x)]
        .filter(Boolean).join(", ");
    main.innerHTML = `<div class="staff-account">
        <h2>Tài khoản</h2>
        <div class="card greet">${LOGO_SVG}<div>
            <h3>${esc(p.displayName)}</h3>
            <div class="row"><span class="badge br">${esc(p.roleLabel)}</span></div>
            <p class="note">${esc(p.email)} · Đăng nhập bằng: ${esc(methods || "Chưa có")}</p>
        </div></div>
        ${passwordCardHtml(p)}
        <div class="actions">
            <a class="btn" href="/terms?doc=tos">${ic("gavel")}Điều khoản và chính sách</a>
            <button class="btn" type="button" id="logout">${ic("logout")}Đăng xuất</button>
        </div>
        <div id="danger"><button class="btn dan" type="button" id="delete-ask">${ic("delete")}Xóa tài khoản</button></div>
    </div>`;
    main.querySelector("#logout").addEventListener("click", logout);
    main.querySelector("#delete-ask").addEventListener("click", askDelete);
    // "Tạo mật khẩu" (an account made with Google/Facebook) becomes "Đổi mật khẩu"
    bindPasswordCard(p, async (message) => {
        render(await apiClient.profile());
        main.querySelector("#pw-done").textContent = message;
    });
}

function askDelete() {
    const danger = main.querySelector("#danger");
    danger.innerHTML = `<div class="card warncard">
        <b>Xóa tài khoản?</b>
        <p class="note">Bạn sẽ bị đăng xuất và không thể đăng nhập lại bằng tài khoản này. Thao tác không thể hoàn tác.
            ${role === "ADMIN" ? "Hệ thống luôn cần ít nhất một quản trị viên đang hoạt động." : ""}</p>
        <p class="alert error" id="delete-error" role="alert" hidden></p>
        <div class="row"><button class="btn dan solid" type="button" id="delete-yes">Xóa tài khoản</button>
            <button class="btn" type="button" id="delete-no">Hủy</button></div>
    </div>`;
    danger.querySelector("#delete-no").addEventListener("click", () => {
        danger.innerHTML = `<button class="btn dan" type="button" id="delete-ask">${ic("delete")}Xóa tài khoản</button>`;
        danger.querySelector("#delete-ask").addEventListener("click", askDelete);
    });
    danger.querySelector("#delete-yes").addEventListener("click", async (event) => {
        event.target.disabled = true;
        try {
            await apiClient.deleteAccount();
            window.location.replace("/login?deleted=1");
        } catch (error) {
            event.target.disabled = false;
            const box = danger.querySelector("#delete-error");
            box.textContent = error.message;
            box.hidden = false;
        }
    });
}
