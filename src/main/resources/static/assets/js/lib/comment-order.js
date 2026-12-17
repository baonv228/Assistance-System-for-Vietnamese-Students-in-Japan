// The order of the comments (answers) on the post page, chosen by the reader as on Facebook (user request 11/12/2026):
// "Phù hợp nhất" (the default) draws the tree exactly as the server sorted it (CommentOrder.java: the best answer,
// then more 4–5★ ratings, then oldest); "Mới nhất" puts the newest top-level comments first. Sorted here, in the
// browser, as docs/contribution/xep-hang-binh-luan.md (7.5) planned: the tree is already on the page, every action
// that answers with the whole post (send, edit, delete, report, best answer) keeps the choice without an API parameter,
// and the "helpful" rule stays on the server only. Rules of "Mới nhất": the best answer of a question stays first
// (BR-CR-11), then the time the comment was written, newest first (an unreadable time last), then the higher id;
// replies keep the server's order (oldest first, under their parent, BR-CR-07). The choice lasts while the page is
// open: a new visit starts with "Phù hợp nhất". Used by pages/blog-detail.js (Blog and Hỏi-Đáp); styles in blog.css.
import { esc, ic } from "./ui.js";
import { openMenu } from "./post-menu.js";

export const RELEVANT = "relevant";
export const NEWEST = "newest";

/** The choices of the menu, the default first; `question` = Hỏi-Đáp (answers and the best answer). */
export function commentOrderOptions(question) {
    return [
        {
            value: RELEVANT,
            label: "Phù hợp nhất",
            description: question
                ? "Câu trả lời hay nhất, rồi câu trả lời được nhiều thành viên chấm 4–5 sao. Còn lại theo thứ tự đăng."
                : "Bình luận được nhiều thành viên chấm 4–5 sao ở trên. Còn lại theo thứ tự đăng."
        },
        {
            value: NEWEST,
            label: "Mới nhất",
            description: question
                ? "Câu trả lời hay nhất vẫn ở trên cùng, sau đó là câu trả lời mới nhất."
                : "Tất cả bình luận, bình luận mới nhất ở trên cùng."
        }
    ];
}

/** A known choice, else the default (an unknown value never empties the list). */
export function normalOrder(order) {
    return order === NEWEST ? NEWEST : RELEVANT;
}

/** Milliseconds of an ISO time, or null when there is none or it cannot be read. */
function timeOf(comment) {
    const time = Date.parse(comment?.createdAt ?? "");
    return Number.isFinite(time) ? time : null;
}

/** "Mới nhất" of two top-level comments: the best answer, then newest, then the higher id. */
function newestFirst(a, b) {
    if (Boolean(a.best) !== Boolean(b.best)) return a.best ? -1 : 1;
    const ta = timeOf(a);
    const tb = timeOf(b);
    if (ta !== tb) {
        if (ta === null) return 1;
        if (tb === null) return -1;
        return tb - ta;
    }
    return (Number(b.id) || 0) - (Number(a.id) || 0);
}

/**
 * The top-level comments in the chosen order, as a new array (the tree of the post is never changed, so going back to
 * "Phù hợp nhất" finds the server's order again). Only the top level moves; each keeps its replies as they are.
 */
export function sortComments(comments, order) {
    if (!Array.isArray(comments)) return [];
    if (normalOrder(order) !== NEWEST) return [...comments];
    return [...comments].sort(newestFirst);
}

/** The button above the list ("Phù hợp nhất ▾"); it opens the menu. */
export function commentOrderButton(order, question) {
    const chosen = commentOrderOptions(question).find((o) => o.value === normalOrder(order));
    return `<button class="corder-btn" type="button" data-act="comment-order" aria-haspopup="menu" aria-expanded="false"
        title="Chọn thứ tự ${question ? "câu trả lời" : "bình luận"}"><span class="sr-only">Thứ tự ${question
        ? "câu trả lời" : "bình luận"}: </span>${esc(chosen.label)}${ic("arrow_drop_down")}</button>`;
}

/** The menu: one radio item per choice, its line of explanation under it, a check on the chosen one. */
export function commentOrderMenuHtml(order, question) {
    const current = normalOrder(order);
    return `<div class="pmenu corder-menu" id="pmenu" role="menu" aria-label="Thứ tự ${question ? "câu trả lời" : "bình luận"}">${
        commentOrderOptions(question).map((o) => {
            const on = o.value === current;
            return `<button class="pmenu-item corder-item" type="button" role="menuitemradio" aria-checked="${on}"
                data-pmenu="${esc(o.value)}"><span class="corder-text"><b>${esc(o.label)}</b><span>${esc(o.description)}</span></span>${
                on ? ic("check", "corder-check") : ""}</button>`;
        }).join("")}</div>`;
}

/**
 * Opens (or, pressed again, closes) the menu under `button`; `onPick(order)` runs with the choice once the menu is
 * closed and the focus is back on the button, also when the choice did not change (the caller skips the redraw then).
 */
export function openCommentOrderMenu(button, order, question, onPick) {
    openMenu(button, commentOrderMenuHtml(order, question), (value) => onPick(normalOrder(value)), { align: "start" });
}
