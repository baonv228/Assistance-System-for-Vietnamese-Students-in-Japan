// "Lọc theo số sao" (user request 17/12/2026): posts (Blog, filtered by the server: GET /api/blogs?stars=), comments
// and answers (post page, filtered here over the tree already loaded) and places (Map, filtered here over the pins).
// One rule everywhere, the same as feature/blog Ratings.roundedStars: the average as the page shows it (one decimal)
// counts as a whole number of stars rounded half up, so 4,5 counts as 5 stars and 4,4 as 4 (one star = averages from
// n − 0,5 to n + 0,4). An item without an average shown (fewer ratings than rating_min_count, a place without a review)
// counts as no star and is left out by every choice but "Tất cả". Pure functions: Node tests in
// src/test/js/star-filter.test.mjs.
import { esc, ic } from "./ui.js";

/** The choices of every star filter, most stars first. */
export const STAR_CHOICES = Object.freeze([5, 4, 3, 2, 1]);

/** The rounding rule in one line, shown under each filter. */
export const ROUNDING_NOTE = "Điểm trung bình được làm tròn: từ x,5 tính lên, dưới x,5 tính xuống (4,5 là 5 sao, 4,4 là 4 sao).";

/**
 * The whole stars an average counts as (half up on the one-decimal average), or null when there is none or it is not
 * one of 1–5. `average` may be a number or a numeric text.
 */
export function roundedStars(average) {
    if (average === null || average === undefined || average === "" || typeof average === "boolean") return null;
    const value = Number(average);
    if (!Number.isFinite(value) || value < 1 || value > 5) return null;
    const tenths = Math.round(value * 10);
    return Math.floor((tenths + 5) / 10);
}

/** The stars of a `rating` of the server (post card, post, comment): null until its average shows. */
export const ratingStars = (rating) => roundedStars(rating?.average);

/** A choice of the address or a menu read safely: 1–5, else null ("Tất cả"). */
export function normalStars(value) {
    if (value === null || value === undefined || value === "") return null;
    const text = String(value).trim();
    return /^[1-5]$/.test(text) ? Number(text) : null;
}

/** "4 sao". */
export const starLabel = (stars) => `${stars} sao`;

const decimal = (n) => n.toFixed(1).replace(".", ",");

/** The averages one choice holds, as the pages write them: 5 → "4,5–5,0", 4 → "3,5–4,4", 1 → "1,0–1,4". */
export function starRange(stars) {
    const n = normalStars(stars);
    if (n === null) return "";
    return `${decimal(Math.max(1, n - 0.5))}–${decimal(Math.min(5, n + 0.4))}`;
}

/** Five zeros, then one more for each item that counts as 1..5 stars (index 0 = 1 star). */
export function countStars(items, starsOf) {
    const counts = [0, 0, 0, 0, 0];
    (Array.isArray(items) ? items : []).forEach((item) => {
        const stars = starsOf(item);
        if (stars >= 1 && stars <= 5) counts[stars - 1] += 1;
    });
    return counts;
}

/** The count of one choice in a list of five counts (index 0 = 1 star); 0 when unknown. */
export function countOf(counts, stars) {
    const n = normalStars(stars);
    const value = Array.isArray(counts) && n !== null ? Number(counts[n - 1]) : 0;
    return Number.isFinite(value) && value > 0 ? value : 0;
}

// ---------------------------------------------------------------- comments and answers (post page)

/** Every comment of the tree, replies at every depth included, parents first. */
function flatten(comments, into = []) {
    (Array.isArray(comments) ? comments : []).forEach((c) => {
        if (!c) return;
        into.push(c);
        flatten(c.replies, into);
    });
    return into;
}

/** The stars of one comment; a removed placeholder has none. */
export const commentStars = (comment) => (comment?.removed ? null : ratingStars(comment?.rating));

/** How many comments, answers and replies (every depth) count as 1..5 stars. */
export const countCommentStars = (comments) => countStars(flatten(comments), commentStars);

/**
 * The tree drawn for a choice: a comment shows when its own stars match, or (as context, `starMatch: false`) when a
 * reply under it, at any depth, matches; other replies are left out. Returns new objects ({...comment, replies,
 * starMatch}), so the post's tree is never changed and "Tất cả" finds it whole again. `stars` null → the tree as is.
 */
export function filterCommentTree(comments, stars) {
    if (!Array.isArray(comments)) return [];
    const n = normalStars(stars);
    if (n === null) return comments;
    const keep = (c) => {
        if (!c) return null;
        const replies = (Array.isArray(c.replies) ? c.replies : []).map(keep).filter(Boolean);
        const match = commentStars(c) === n;
        if (!match && !replies.length) return null;
        return { ...c, replies, starMatch: match };
    };
    return comments.map(keep).filter(Boolean);
}

/** How many comments of a filtered tree match the choice themselves (the context ones not counted). */
export const countMatches = (tree) => flatten(tree).filter((c) => c.starMatch === true).length;

/** The button above the comments ("Số sao ▾" or "4 sao ▾"); it opens the menu. */
export function commentStarsButton(stars, question) {
    const n = normalStars(stars);
    const word = question ? "câu trả lời" : "bình luận";
    return `<button class="corder-btn cstars-btn${n ? " on" : ""}" type="button" data-act="comment-stars" aria-haspopup="menu"
        aria-expanded="false" title="Lọc ${word} theo số sao"><span class="sr-only">Lọc ${word} theo số sao: </span>${
        ic("star")}${esc(n ? starLabel(n) : "Số sao")}${ic("arrow_drop_down")}</button>`;
}

/**
 * The menu: "Tất cả" then 5..1 sao, each with the averages it holds (which is the rounding rule, written out) and how
 * many comments it would show; a choice that would show none is disabled, except the one chosen (so it can still be
 * seen as chosen). Only menu items inside: the rounding rule is read from the ranges.
 */
export function commentStarsMenuHtml(stars, counts, question) {
    const current = normalStars(stars);
    const word = question ? "câu trả lời" : "bình luận";
    const item = (value, label, detail, disabled) => {
        const on = (value ?? null) === current;
        return `<button class="pmenu-item corder-item" type="button" role="menuitemradio" aria-checked="${on}"
            data-pmenu="${value ?? "all"}"${disabled && !on ? ` aria-disabled="true"` : ""}><span class="corder-text"><b>${
            esc(label)}</b><span>${esc(detail)}</span></span>${on ? ic("check", "corder-check") : ""}</button>`;
    };
    return `<div class="pmenu corder-menu cstars-menu" id="pmenu" role="menu" aria-label="Lọc ${word} theo số sao">${
        item(null, "Tất cả", `Mọi ${word}, cả những ${word} chưa đủ lượt đánh giá để hiện điểm.`, false)}${
        STAR_CHOICES.map((n) => item(n, starLabel(n), `Trung bình ${starRange(n)} · ${countOf(counts, n)} ${word}`,
            countOf(counts, n) === 0)).join("")}</div>`;
}

/** "4" from a menu item's `data-pmenu`, "all" → null. */
export const starsFromMenu = (value) => normalStars(value === "all" ? null : value);

/** The line under the button while a choice is on: how many match, or that none does. */
export function commentStarsSummary(stars, matches, question) {
    const n = normalStars(stars);
    if (n === null) return "";
    const word = question ? "câu trả lời" : "bình luận";
    const text = matches
        ? `Đang hiện ${matches} ${word} được đánh giá ${starLabel(n)} (trung bình ${starRange(n)}).`
        : `Không có ${word} nào được đánh giá ${starLabel(n)} (trung bình ${starRange(n)}).`;
    return `<p class="note cstars-summary" role="status">${esc(text)} <button class="link" type="button"
        data-act="comment-stars-clear">Bỏ lọc</button></p>`;
}

// ---------------------------------------------------------------- places (Map)

/** The stars of a pin of the Map (`rating` = average of its published reviews, one decimal, null without one). */
export const placeStars = (place) => roundedStars(place?.rating);

/** True when a place passes the choice (`stars` null = every place). */
export function placeMatches(place, stars) {
    const n = normalStars(stars);
    return n === null || placeStars(place) === n;
}
