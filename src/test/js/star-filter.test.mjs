// Tests of "Lọc theo số sao" (assets/js/lib/star-filter.js, user request 17/12/2026): the rounding rule shared with
// feature/blog Ratings.roundedStars (the shown one-decimal average, half up: 4,5 → 5 sao, 4,4 → 4 sao), the ranges each
// choice holds, the comment tree kept for a choice (matching comments, the comments above a matching reply as context),
// the counts, the menu and summary HTML of the post page, and the places of the Map. The pages' behaviour (dropdowns,
// focus, the list drawn again) is checked in a browser.
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

globalThis.location ??= { pathname: "/blog/7", search: "", origin: "https://senpaioi.test" };

const {
    commentStars, commentStarsButton, commentStarsMenuHtml, commentStarsSummary, countCommentStars, countMatches,
    countOf, countStars, filterCommentTree, normalStars, placeMatches, placeStars, ratingStars, ROUNDING_NOTE,
    roundedStars, STAR_CHOICES, starLabel, starRange, starsFromMenu
} = await import("../../main/resources/static/assets/js/lib/star-filter.js");

// ---------------------------------------------------------------- the rounding rule

test("the example of the request: 4,5 and more counts as 5 stars, under 4,5 as 4", () => {
    assert.equal(roundedStars(4.5), 5);
    assert.equal(roundedStars(4.6), 5);
    assert.equal(roundedStars(4.9), 5);
    assert.equal(roundedStars(5), 5);
    assert.equal(roundedStars(4.4), 4);
    assert.equal(roundedStars(4.0), 4);
    assert.equal(roundedStars(3.5), 4);
});

test("every boundary from 1,0 to 5,0: one star = averages from n − 0,5 to n + 0,4", () => {
    const expected = new Map([[1, [1.0, 1.4]], [2, [1.5, 2.4]], [3, [2.5, 3.4]], [4, [3.5, 4.4]], [5, [4.5, 5.0]]]);
    for (let tenths = 10; tenths <= 50; tenths += 1) {
        const average = tenths / 10;
        const stars = roundedStars(average);
        const [low, high] = expected.get(stars);
        assert.ok(average >= low - 1e-9 && average <= high + 1e-9, `${average} → ${stars}`);
    }
    // every tenth lands in exactly the star whose range holds it
    assert.deepEqual([1.4, 1.5, 2.4, 2.5, 3.4, 3.5, 4.4, 4.5].map(roundedStars), [1, 2, 2, 3, 3, 4, 4, 5]);
});

test("a value a hair off its tenth (sums in binary floating point) is read as the tenth it shows", () => {
    assert.equal(roundedStars(4.3), 4);
    assert.equal(roundedStars(4.499999999999999), 5);         // shows as 4,5
    assert.equal(roundedStars(4.500000000000001), 5);
    assert.equal(roundedStars(3.4999999999999996), 4);        // shows as 3,5
    assert.equal(roundedStars(4.449999999), 4);               // rounds to the tenth 4,4 first
    assert.equal(roundedStars(4.45), 5);                       // rounds to the tenth 4,5 (as the page shows it)
});

test("no average, or a value that is not an average of 1–5 stars, counts as no star", () => {
    for (const value of [null, undefined, "", NaN, Infinity, -Infinity, 0, 0.9, 5.01, 6, -3, true, false, "abc", {}, []]) {
        assert.equal(roundedStars(value), null, String(value));
    }
    assert.equal(roundedStars("4.5"), 5);                     // a numeric text is read as its number
    assert.equal(roundedStars(" 3.4 "), 3);
});

test("ratingStars reads the server's rating: null until the average shows", () => {
    assert.equal(ratingStars({ average: 4.5, count: 3 }), 5);
    assert.equal(ratingStars({ average: null, count: 2, needed: 1 }), null);
    assert.equal(ratingStars(null), null);
    assert.equal(ratingStars(undefined), null);
});

test("choices of an address or a menu are read safely", () => {
    assert.equal(normalStars("4"), 4);
    assert.equal(normalStars(" 5 "), 5);
    assert.equal(normalStars(1), 1);
    for (const value of [null, undefined, "", "0", "6", "4.5", "04", "abc", "1,2", 7]) {
        assert.equal(normalStars(value), null, String(value));
    }
    assert.equal(starsFromMenu("all"), null);
    assert.equal(starsFromMenu("3"), 3);
    assert.equal(starsFromMenu("9"), null);
});

test("labels and ranges as the pages write them", () => {
    assert.deepEqual(STAR_CHOICES, [5, 4, 3, 2, 1]);
    assert.equal(starLabel(4), "4 sao");
    assert.deepEqual(STAR_CHOICES.map(starRange), ["4,5–5,0", "3,5–4,4", "2,5–3,4", "1,5–2,4", "1,0–1,4"]);
    assert.equal(starRange(null), "");
    assert.equal(starRange("x"), "");
    assert.match(ROUNDING_NOTE, /4,5 là 5 sao, 4,4 là 4 sao/);
});

test("counts of each number of stars", () => {
    const counts = countStars([{ a: 4.5 }, { a: 4.4 }, { a: 3.5 }, { a: null }, { a: 1 }, { a: 5 }], (x) => roundedStars(x.a));
    assert.deepEqual(counts, [1, 0, 0, 2, 2]);
    assert.deepEqual(countStars(null, () => 3), [0, 0, 0, 0, 0]);
    assert.equal(countOf([1, 0, 0, 2, 2], 4), 2);
    assert.equal(countOf([1, 0, 0, 2, 2], 2), 0);
    assert.equal(countOf(null, 4), 0);
    assert.equal(countOf([1, 2, 3, 4, 5], null), 0);
    assert.equal(countOf([1, 2, "x", 4, 5], 3), 0);
});

// ---------------------------------------------------------------- comments and answers

/** A comment as GET /api/blogs/{id} sends it (only what the filter reads). */
const c = (id, average, replies = [], extra = {}) => ({
    id, rating: average === undefined ? null : { average, count: average === null ? 1 : 3 }, removed: false,
    replies, ...extra
});
const ids = (tree) => tree.map((n) => n.id);

const tree = () => [
    c(1, 4.5, [c(11, 4.4), c(12, null, [c(121, 4.0)])]),   // 5 sao; replies: 4 sao, then a reply of 4 sao one deeper
    c(2, 3.5),                                             // 4 sao
    c(3, null, [c(31, 4.6)]),                              // no average; its reply is 5 sao
    c(4, undefined, [], { removed: true, replies: [c(41, 2.4)] }), // a removed placeholder above a 2 sao reply
    c(5, 1.0)
];

test("“Tất cả” draws the tree exactly as it is", () => {
    const comments = tree();
    assert.equal(filterCommentTree(comments, null), comments);
    assert.deepEqual(filterCommentTree("not a list", 4), []);
});

test("4 sao keeps the matching comments and, as context, the comments above a matching reply", () => {
    const shown = filterCommentTree(tree(), 4);
    assert.deepEqual(ids(shown), [1, 2]);
    assert.equal(shown[0].starMatch, false);               // 4,5 is 5 sao: kept only for its replies
    assert.deepEqual(ids(shown[0].replies), [11, 12]);
    assert.equal(shown[0].replies[0].starMatch, true);     // 4,4
    assert.equal(shown[0].replies[1].starMatch, false);    // no average, above 121
    assert.deepEqual(ids(shown[0].replies[1].replies), [121]);
    assert.equal(shown[0].replies[1].replies[0].starMatch, true);
    assert.equal(shown[1].starMatch, true);                // 3,5 is 4 sao
    assert.equal(countMatches(shown), 3);
});

test("5 sao keeps 4,5 and 4,6, never 4,4; a reply that does not match is left out", () => {
    const shown = filterCommentTree(tree(), 5);
    assert.deepEqual(ids(shown), [1, 3]);
    assert.equal(shown[0].starMatch, true);
    assert.deepEqual(shown[0].replies, []);                 // 11 (4 sao) and 12 → 121 (4 sao) left out
    assert.equal(shown[1].starMatch, false);
    assert.deepEqual(ids(shown[1].replies), [31]);
    assert.equal(countMatches(shown), 2);
});

test("a removed placeholder never matches itself but stays above a matching reply", () => {
    const shown = filterCommentTree(tree(), 2);
    assert.deepEqual(ids(shown), [4]);
    assert.equal(shown[0].removed, true);
    assert.equal(shown[0].starMatch, false);
    assert.deepEqual(ids(shown[0].replies), [41]);
    assert.equal(commentStars({ removed: true, rating: { average: 5 } }), null);
});

test("a choice nobody matches gives an empty list; the post's tree is never changed", () => {
    const comments = tree();
    const before = JSON.stringify(comments);
    assert.deepEqual(filterCommentTree(comments, 3), []);
    filterCommentTree(comments, 4);
    filterCommentTree(comments, 5);
    assert.equal(JSON.stringify(comments), before);
    assert.equal(comments[0].starMatch, undefined);
});

test("counts cover every depth, never a placeholder or a comment without an average", () => {
    assert.deepEqual(countCommentStars(tree()), [1, 1, 0, 3, 2]);
    assert.deepEqual(countCommentStars([]), [0, 0, 0, 0, 0]);
    assert.deepEqual(countCommentStars(undefined), [0, 0, 0, 0, 0]);
});

test("the button names the choice, for comments and for answers", () => {
    const none = commentStarsButton(null, false);
    assert.match(none, /data-act="comment-stars"/);
    assert.match(none, /Lọc bình luận theo số sao/);
    assert.match(none, /Số sao/);
    assert.doesNotMatch(none, /class="[^"]*\bon\b/);
    const four = commentStarsButton(4, true);
    assert.match(four, /Lọc câu trả lời theo số sao/);
    assert.match(four, /4 sao/);
    assert.match(four, /cstars-btn on/);
});

test("the menu: “Tất cả” and 5..1 sao with ranges and counts; empty choices disabled unless chosen", () => {
    const html = commentStarsMenuHtml(null, [0, 1, 0, 3, 2], false);
    assert.match(html, /role="menu"/);
    const items = [...html.matchAll(/<button[^>]*data-pmenu="([^"]+)"([^>]*)>/g)].map((m) => [m[1], m[2]]);
    assert.deepEqual(items.map(([v]) => v), ["all", "5", "4", "3", "2", "1"]);
    const disabled = items.filter(([, rest]) => rest.includes('aria-disabled="true"')).map(([v]) => v);
    assert.deepEqual(disabled, ["3", "1"]);
    assert.match(html, /aria-checked="true"\s+data-pmenu="all"/);
    assert.match(html, /Trung bình 4,5–5,0 · 2 bình luận/);
    assert.match(html, /Trung bình 3,5–4,4 · 3 bình luận/);
    // only menu items inside the menu
    assert.doesNotMatch(html, /<p\b/);

    const chosenEmpty = commentStarsMenuHtml(3, [0, 0, 0, 0, 0], true);
    assert.match(chosenEmpty, /aria-checked="true"\s+data-pmenu="3"(?![^>]*aria-disabled)/);
    assert.match(chosenEmpty, /câu trả lời/);
});

test("the summary says how many match, or that none does, with “Bỏ lọc”", () => {
    assert.equal(commentStarsSummary(null, 3, false), "");
    const some = commentStarsSummary(4, 3, false);
    assert.match(some, /Đang hiện 3 bình luận được đánh giá 4 sao \(trung bình 3,5–4,4\)\./);
    assert.match(some, /data-act="comment-stars-clear"/);
    assert.match(some, /role="status"/);
    const none = commentStarsSummary(1, 0, true);
    assert.match(none, /Không có câu trả lời nào được đánh giá 1 sao \(trung bình 1,0–1,4\)\./);
});

// ---------------------------------------------------------------- places of the Map

test("places: the average of their reviews rounded the same way; no review = no star", () => {
    assert.equal(placeStars({ rating: 4.5, reviewCount: 2 }), 5);
    assert.equal(placeStars({ rating: 4.4, reviewCount: 9 }), 4);
    assert.equal(placeStars({ rating: null, reviewCount: 0 }), null);
    assert.equal(placeMatches({ rating: 4.5 }, 5), true);
    assert.equal(placeMatches({ rating: 4.5 }, 4), false);
    assert.equal(placeMatches({ rating: 3.5 }, 4), true);
    assert.equal(placeMatches({ rating: null }, 1), false);
    assert.equal(placeMatches({ rating: null }, null), true);   // "Tất cả số sao" keeps places without a review
    assert.equal(placeMatches({ rating: 2.2 }, "abc"), true);   // an unreadable choice filters nothing
});
