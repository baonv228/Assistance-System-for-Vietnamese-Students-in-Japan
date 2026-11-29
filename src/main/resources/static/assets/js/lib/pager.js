// Page numbers under a list split into pages ("Lễ hội và sự kiện"): ‹ 1 … 4 5 [6] 7 8 … 20 ›, and on phones only
// ‹ Trang 6/20 › (styles .pager in blog.css). The buttons carry data-page (1-based); the page listens for clicks.
import { ic } from "./ui.js";

/** {@code current} as a page that exists: a whole number within 1…last (1 when it is not a number). */
const within = (current, last) => Math.min(Math.max(Number.isInteger(current) ? current : 1, 1), last);

/**
 * The page numbers to draw out of {@code last} pages: the first, the last and two on each side of {@code current}
 * (1-based, kept within 1…last); null stands for a gap ("…"). A gap that would hide a single number shows that number,
 * so "1 … 3" never appears.
 */
export function pageNumbers(current, last) {
    if (!Number.isInteger(last) || last < 2) return [];
    const c = within(current, last);
    const wanted = new Set([1, last]);
    for (let n = c - 2; n <= c + 2; n++) {
        if (n >= 1 && n <= last) wanted.add(n);
    }
    const sorted = [...wanted].sort((a, b) => a - b);
    const out = [];
    sorted.forEach((n, i) => {
        const before = sorted[i - 1];
        if (i > 0 && n - before === 2) out.push(before + 1);
        else if (i > 0 && n - before > 2) out.push(null);
        out.push(n);
    });
    return out;
}

/** The pager's buttons for page {@code current} of {@code last}; "" when everything fits on one page. */
export function pagerHtml(current, last) {
    const numbers = pageNumbers(current, last);
    if (!numbers.length) return "";
    const c = within(current, last);
    const parts = numbers.map((n) => {
        if (n === null) return `<span class="gap" aria-hidden="true">…</span>`;
        return n === c
            ? `<span class="btn sm on" aria-current="page">${n}</span>`
            : `<button class="btn sm" type="button" data-page="${n}" aria-label="Trang ${n}">${n}</button>`;
    });
    return `<button class="btn sm" type="button" data-page="${c - 1}"${c === 1 ? " disabled" : ""} aria-label="Trang trước">${ic("chevron_left")}</button>
        <span class="pager-nums">${parts.join("")}</span>
        <span class="pager-now">Trang ${c}/${last}</span>
        <button class="btn sm" type="button" data-page="${c + 1}"${c === last ? " disabled" : ""} aria-label="Trang sau">${ic("chevron_right")}</button>`;
}
