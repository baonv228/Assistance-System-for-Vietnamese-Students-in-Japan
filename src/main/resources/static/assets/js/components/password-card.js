// "Mật khẩu" card: UC-U06 "Đổi mật khẩu", AF3 "Tạo mật khẩu" for an account made with Google/Facebook. Used by "Tôi"
// (/profile, Members) and the staff "Tài khoản" pages (/admin/account, /moderator/account, /academic/account).
import { apiClient } from "../api/client.js";
import { ic } from "../lib/ui.js";

/** The card for profile `p` (`hasPassword`); bind it with {@link bindPasswordCard} once it is in the page. */
export function passwordCardHtml(p) {
    return `<div class="card" id="password-card">
            <div class="row"><h3>${ic("password")} Mật khẩu</h3><span class="grow"></span>
                <button class="btn sm" type="button" id="pw-open">${p.hasPassword ? "Đổi mật khẩu" : "Tạo mật khẩu"}</button></div>
            <p class="note">${p.hasPassword ? "Đổi mật khẩu sẽ đăng xuất bạn khỏi các thiết bị khác."
                : "Tài khoản này đăng nhập bằng Google/Facebook. Tạo mật khẩu để đăng nhập được cả bằng email."}</p>
            <form id="pw-form" method="post" novalidate hidden>
                <div class="alert error" id="pw-error" role="alert" hidden></div>
                ${p.hasPassword ? `<div class="field"><label for="pw-current">Mật khẩu hiện tại</label>
                    <input class="select" id="pw-current" name="currentPassword" type="password" autocomplete="current-password" maxlength="72"></div>` : ""}
                <div class="field"><label for="pw-new">Mật khẩu mới</label>
                    <input class="select" id="pw-new" name="password" type="password" autocomplete="new-password" maxlength="72">
                    <span class="note">8–72 ký tự, có cả chữ và số.</span></div>
                <div class="field"><label for="pw-confirm">Nhập lại mật khẩu mới</label>
                    <input class="select" id="pw-confirm" name="confirmPassword" type="password" autocomplete="new-password" maxlength="72"></div>
                <div class="row"><button class="btn sm pri" type="submit">Lưu mật khẩu</button>
                    <button class="btn sm" type="button" id="pw-cancel">Hủy</button></div>
            </form>
            <p class="note" id="pw-done" role="status"></p>
        </div>`;
}

/**
 * Opens, checks and sends the form of {@link passwordCardHtml}. `onCreated(message)` runs after "Tạo mật khẩu" (the
 * page draws itself again, so the card then says "Đổi mật khẩu"); otherwise the card shows the server's message.
 */
export function bindPasswordCard(p, onCreated) {
    const form = document.querySelector("#pw-form");
    const open = document.querySelector("#pw-open");
    const errorBox = document.querySelector("#pw-error");
    const done = document.querySelector("#pw-done");
    const close = () => {
        form.reset();
        form.hidden = true;
        open.hidden = false;
        errorBox.hidden = true;
        form.querySelectorAll("[aria-invalid]").forEach((el) => el.removeAttribute("aria-invalid"));
    };
    open.addEventListener("click", () => {
        done.textContent = "";
        form.hidden = false;
        open.hidden = true;
        form.querySelector("input").focus();
    });
    document.querySelector("#pw-cancel").addEventListener("click", close);
    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        const button = form.querySelector("[type=submit]");
        button.disabled = true;
        try {
            const message = await apiClient.changePassword({ currentPassword: form.currentPassword?.value ?? null,
                password: form.password.value, confirmPassword: form.confirmPassword.value });
            close();
            done.textContent = message;
            if (!p.hasPassword && onCreated) await onCreated(message);
        } catch (error) {
            const fields = error.fields || {};
            form.querySelectorAll("input").forEach((el) => {
                if (fields[el.name]) el.setAttribute("aria-invalid", "true");
                else el.removeAttribute("aria-invalid");
            });
            errorBox.textContent = [...new Set(Object.values(fields))].join(" ") || error.message;
            errorBox.hidden = false;
        } finally {
            button.disabled = false;
        }
    });
}
