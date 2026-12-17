// The "…" menu at the top right of a post, as on Facebook: "Lưu bài viết" / "Bỏ lưu bài viết" and "Báo cáo bài viết"
// ("… câu hỏi" for a question). Used by the cards of the lists (lib/feed-card.js: Blog, Hỏi-Đáp, the Home's "Dành cho
// bạn", /for-you) and by the post page (pages/blog-detail.js), which each run the chosen action themselves.
// The open menu is one element added to <body> (a card clips what overflows it), placed under its button and kept
// inside the screen; it opens upwards when there is no room below (the phone tab bar counted). Keyboard as a menu
// button: the first item takes the focus, ↑ ↓ Home End move, Escape and Tab close it and give the focus back to "…".
// The opening, placing and keys are shared with the menu "Phù hợp nhất / Mới nhất" of the comments (`openMenu`,
// lib/comment-order.js). Also the report dialog of the cards (the post page keeps its own, shared with the comments).
// Styles: blog.css.
import { esc, ic, loginUrl } from "./ui.js";

const NO_RIGHT = "Tài khoản của bạn không thực hiện được thao tác này.";

/**
 * The "…" button; `word` = "bài viết" or "câu hỏi". `data` = more data-* attributes ({act: "post-menu"} →
 * data-act="post-menu"), values escaped here.
 */
export function postMenuButton(word, data = {}) {
    const attrs = Object.entries(data).map(([key, value]) => ` data-${esc(key)}="${esc(value)}"`).join("");
    return `<button class="pmenu-btn" type="button" data-post-menu${attrs} aria-haspopup="menu" aria-expanded="false"
        aria-label="Tùy chọn cho ${esc(word)} này" title="Tùy chọn khác">${ic("more_horiz")}</button>`;
}

/**
 * What the menu offers on a published post or question; nothing while it is not published (only its author sees it
 * then, and the server saves or reports published content only). A guest gets links to sign in that come back here; a
 * signed-in account that may not act (staff) gets the items disabled. Nobody reports their own content.
 * @param {{ word: string, signedIn: boolean, own: boolean, saved: boolean, published: boolean, canInteract: boolean }} o
 * @returns {{ act: string, icon: string, label: string, href?: string, disabled?: boolean }[]}
 */
export function postMenuItems({ word, signedIn, own, saved, published, canInteract }) {
    if (!published) return [];
    const items = [];
    if (!signedIn) {
        items.push({ act: "save", icon: "bookmark", label: `Lưu ${word}`, href: loginUrl() });
        if (!own) items.push({ act: "report", icon: "flag", label: `Báo cáo ${word}`, href: loginUrl() });
        return items;
    }
    items.push({ act: "save", icon: saved ? "bookmark_remove" : "bookmark", label: saved ? `Bỏ lưu ${word}` : `Lưu ${word}`,
        disabled: !canInteract });
    if (!own) items.push({ act: "report", icon: "flag", label: `Báo cáo ${word}`, disabled: !canInteract });
    return items;
}

/** The menu's HTML (exported for the tests). */
export function postMenuHtml(items, word) {
    return `<div class="pmenu" id="pmenu" role="menu" aria-label="Tùy chọn cho ${esc(word)} này">${items.map((it) => {
        const inner = `${ic(it.icon)}<span>${esc(it.label)}</span>`;
        if (it.href) return `<a class="pmenu-item" role="menuitem" href="${esc(it.href)}" data-pmenu="${esc(it.act)}">${inner}</a>`;
        return `<button class="pmenu-item" type="button" role="menuitem" data-pmenu="${esc(it.act)}"${it.disabled
            ? ` aria-disabled="true" title="${NO_RIGHT}"` : ""}>${inner}</button>`;
    }).join("")}</div>`;
}

let open = null;            // { menu, button, cleanup }

/** Closes the open menu; `focus` gives the focus back to its "…" button. */
export function closePostMenu({ focus = false } = {}) {
    if (!open) return;
    const { menu, button, cleanup } = open;
    open = null;
    cleanup();
    menu.remove();
    button.setAttribute("aria-expanded", "false");
    button.removeAttribute("aria-controls");
    if (focus && button.isConnected) button.focus();
}

/**
 * Opens the menu of `items` under `button` (pressing "…" again closes it). `onPick(act)` runs once the menu is closed
 * and the focus is back on "…", so a dialog opened by it gives the focus back there too. Links (a guest's) just go.
 */
export function openPostMenu(button, items, word, onPick) {
    if (!items.length) {
        closePostMenu();
        return;
    }
    openMenu(button, postMenuHtml(items, word), onPick);
}

/**
 * Opens a menu under `button`, or closes it when it is the one open (pressing its button again). `html` = one `.pmenu`
 * element (id "pmenu") whose choices are `.pmenu-item`, each naming itself in `data-pmenu`; `onPick(value)` as in
 * {@link openPostMenu}. Shared by the "…" menu and the order of the comments (lib/comment-order.js); one menu is open at
 * a time and {@link closePostMenu} closes either. `align` "end": right edges lined up (the "…" at the right of a post),
 * "start": left edges lined up. The focus goes to the checked choice (`aria-checked="true"`), else to the first one.
 */
export function openMenu(button, html, onPick, { align = "end" } = {}) {
    const again = open?.button === button;
    closePostMenu();
    if (again) return;
    const holder = document.createElement("div");
    holder.innerHTML = html;
    const menu = holder.firstElementChild;
    document.body.append(menu);
    place(menu, button, align);
    button.setAttribute("aria-expanded", "true");
    button.setAttribute("aria-controls", menu.id);

    const entries = () => [...menu.querySelectorAll(".pmenu-item")];
    const move = (step) => {
        const list = entries();
        const at = list.indexOf(document.activeElement);
        list[(at + step + list.length) % list.length]?.focus();
    };
    const onKey = (event) => {
        const list = entries();
        switch (event.key) {
            case "ArrowDown": event.preventDefault(); move(1); break;
            case "ArrowUp": event.preventDefault(); move(-1); break;
            case "Home": event.preventDefault(); list[0]?.focus(); break;
            case "End": event.preventDefault(); list.at(-1)?.focus(); break;
            case "Escape": case "Tab": event.preventDefault(); closePostMenu({ focus: true }); break;
            default: break;
        }
    };
    const onClick = (event) => {
        const item = event.target.closest(".pmenu-item");
        if (!item) return;
        if (item.getAttribute("aria-disabled") === "true") {
            event.preventDefault();
            return;
        }
        if (item.tagName === "A") {
            closePostMenu();
            return;                                       // a guest's link: sign in and come back
        }
        closePostMenu({ focus: true });
        onPick(item.dataset.pmenu);
    };
    // A press anywhere else closes it (the "…" button itself toggles it through its own click)
    const onOutside = (event) => {
        if (!menu.contains(event.target) && !button.contains(event.target)) closePostMenu();
    };
    const onResize = () => closePostMenu();
    menu.addEventListener("keydown", onKey);
    menu.addEventListener("click", onClick);
    document.addEventListener("pointerdown", onOutside, true);
    window.addEventListener("resize", onResize);
    open = {
        menu, button, cleanup: () => {
            document.removeEventListener("pointerdown", onOutside, true);
            window.removeEventListener("resize", onResize);
        }
    };
    (menu.querySelector('.pmenu-item[aria-checked="true"]') || entries()[0])?.focus({ preventScroll: true });
}

/**
 * Under the button, right edges lined up ("end") or left edges ("start"), inside the screen; above it when the room
 * below is too small.
 */
function place(menu, button, align) {
    const gap = 6;
    const edge = 8;
    const r = button.getBoundingClientRect();
    const width = menu.offsetWidth;
    const height = menu.offsetHeight;
    const screenWidth = document.documentElement.clientWidth;
    const tabbar = document.querySelector(".tabbar");
    const tabbarTop = tabbar && tabbar.offsetParent !== null ? tabbar.getBoundingClientRect().top : window.innerHeight;
    const bottom = Math.min(window.innerHeight, tabbarTop);
    const left = Math.max(edge, Math.min(align === "start" ? r.left : r.right - width, screenWidth - width - edge));
    const up = r.bottom + gap + height > bottom - edge && r.top - gap - height >= edge;
    const top = up ? r.top - gap - height : r.bottom + gap;
    menu.classList.toggle("up", up);
    menu.style.left = `${Math.round(left + window.scrollX)}px`;
    menu.style.top = `${Math.round(top + window.scrollY)}px`;
    // The little arrow points at the middle of "…"
    menu.style.setProperty("--pmenu-arrow", `${Math.round(Math.min(width - 18, Math.max(18, r.left + r.width / 2 - left)))}px`);
}

// ---------------------------------------------------------------- report dialog of the cards

let dialog = null;

function reportDialogElement() {
    if (dialog) return dialog;
    dialog = document.createElement("dialog");
    dialog.className = "post-report-dlg";
    dialog.setAttribute("aria-labelledby", "prd-title");
    dialog.innerHTML = `<form method="dialog">
            <h3 id="prd-title">Báo cáo bài viết</h3>
            <p class="note">Moderator sẽ xem xét. Mỗi nội dung bạn chỉ báo cáo được một lần.</p>
            <fieldset class="prd-reasons"><legend class="sr-only">Lý do</legend></fieldset>
            <p class="field-error" id="prd-error" role="alert" hidden></p>
            <div class="field">
                <label for="prd-note">Ghi chú thêm (không bắt buộc)</label>
                <textarea id="prd-note" maxlength="500" rows="3" placeholder="Ví dụ: tài khoản này nhắn tin mời việc giả"></textarea>
            </div>
            <div class="row end">
                <button class="btn" type="button" data-prd-close>Hủy</button>
                <button class="btn pri" type="submit">Gửi báo cáo</button>
            </div>
        </form>`;
    document.body.append(dialog);
    return dialog;
}

/**
 * Asks why `word` is reported (one of `reasons` [{id, label}], a note) and sends it with `send(body)`; resolves true
 * once it was sent, false when the dialog was closed. Errors stay in the dialog (already reported, MSG39, …); a 401
 * offers to sign in and come back here.
 */
export function reportPostDialog({ word, reasons, send }) {
    const dlg = reportDialogElement();
    const form = dlg.querySelector("form");
    const error = dlg.querySelector("#prd-error");
    const submit = form.querySelector('[type="submit"]');
    dlg.querySelector("#prd-title").textContent = `Báo cáo ${word}`;
    dlg.querySelector(".prd-reasons").innerHTML = `<legend class="sr-only">Lý do</legend>`
        + reasons.map((r) => `<label class="check"><input type="radio" name="reason" value="${esc(r.id)}"><span>${esc(r.label)}</span></label>`).join("");
    dlg.querySelector("#prd-note").value = "";
    error.hidden = true;
    submit.disabled = false;
    return new Promise((resolve) => {
        let sent = false;
        const showError = (html) => {
            error.innerHTML = html;
            error.hidden = false;
        };
        const onSubmit = async (event) => {
            event.preventDefault();
            const reason = form.querySelector('input[name="reason"]:checked');
            if (!reason) {
                showError(esc("Hãy chọn lý do báo cáo."));              // MSG40
                return;
            }
            submit.disabled = true;
            try {
                await send({ reasonId: Number(reason.value), note: dlg.querySelector("#prd-note").value.trim() || null });
                sent = true;
                dlg.close();
            } catch (err) {
                showError(err.status === 401
                    ? `Phiên đăng nhập đã hết. <a class="link" href="${esc(loginUrl())}">Đăng nhập</a> lại rồi gửi báo cáo lần nữa.`
                    : esc(err.message || "Đã có lỗi xảy ra. Vui lòng thử lại sau."));
            } finally {
                submit.disabled = false;
            }
        };
        const onClick = (event) => {
            if (event.target === dlg || event.target.closest("[data-prd-close]")) dlg.close();   // backdrop or "Hủy"
        };
        const onClose = () => {
            form.removeEventListener("submit", onSubmit);
            dlg.removeEventListener("click", onClick);
            dlg.removeEventListener("close", onClose);
            resolve(sent);
        };
        form.addEventListener("submit", onSubmit);
        dlg.addEventListener("click", onClick);
        dlg.addEventListener("close", onClose);
        dlg.showModal();
    });
}
