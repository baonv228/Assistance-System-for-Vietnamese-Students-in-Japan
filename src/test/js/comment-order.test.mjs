// Tests of the order of the comments on the post page (assets/js/lib/comment-order.js): "Phù hợp nhất" keeps the
// server's order, "Mới nhất" puts the newest top-level comments first with the best answer still on top (BR-CR-11) and
// the replies as they were, and the HTML of the button and of the menu. The menu's behaviour in a page (placing,
// keyboard, the list drawn again) is checked in a browser.
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

globalThis.location ??= { pathname: "/blog/7", search: "", origin: "https://senpaioi.test" };

const { commentOrderButton, commentOrderMenuHtml, commentOrderOptions, NEWEST, normalOrder, RELEVANT, sortComments }
    = await import("../../main/resources/static/assets/js/lib/comment-order.js");

/** A comment node as GET /api/blogs/{id} sends it (only what the order reads). */
const node = (id, createdAt, extra = {}) => ({ id, createdAt, best: false, removed: false, replies: [], ...extra });
const ids = (nodes) => nodes.map((n) => n.id);

// As the server sends a question: best answer, then the helpful ones, then oldest first
const serverOrder = () => [
    node(4, "2026-12-10T08:00:00Z", { best: true }),
    node(6, "2026-12-11T02:00:00Z"),                       // more 4–5★ ratings: before older ones
    node(1, "2026-12-09T01:00:00Z", {
        replies: [node(7, "2026-12-09T02:00:00Z"), node(9, "2026-12-11T05:00:00Z")]
    }),
    node(2, "2026-12-09T03:00:00Z"),
    node(5, "2026-12-10T09:30:00Z")
];

test("“Phù hợp nhất” (and no choice at all) keeps the server's order", () => {
    assert.deepEqual(ids(sortComments(serverOrder(), RELEVANT)), [4, 6, 1, 2, 5]);
    assert.deepEqual(ids(sortComments(serverOrder())), [4, 6, 1, 2, 5]);
    assert.deepEqual(ids(sortComments(serverOrder(), null)), [4, 6, 1, 2, 5]);
});

test("an unknown choice reads as the default, never empties or reorders the list", () => {
    assert.equal(normalOrder("oldest"), RELEVANT);
    assert.equal(normalOrder(undefined), RELEVANT);
    assert.equal(normalOrder(NEWEST), NEWEST);
    assert.deepEqual(ids(sortComments(serverOrder(), "NEWEST")), [4, 6, 1, 2, 5]);
});

test("“Mới nhất”: the best answer stays first, then newest first", () => {
    assert.deepEqual(ids(sortComments(serverOrder(), NEWEST)), [4, 6, 5, 2, 1]);
});

test("“Mới nhất” on a post (no best answer): newest first only", () => {
    const post = [node(1, "2026-12-01T00:00:00Z"), node(3, "2026-12-03T00:00:00Z"), node(2, "2026-12-02T00:00:00Z")];
    assert.deepEqual(ids(sortComments(post, NEWEST)), [3, 2, 1]);
});

test("the same second: the higher id (written later) first", () => {
    const same = [node(10, "2026-12-11T01:00:00Z"), node(12, "2026-12-11T01:00:00Z"), node(11, "2026-12-11T01:00:00Z")];
    assert.deepEqual(ids(sortComments(same, NEWEST)), [12, 11, 10]);
});

test("times with fractions of a second or an offset are compared as instants", () => {
    const list = [
        node(1, "2026-12-11T01:00:00.900Z"),
        node(2, "2026-12-11T01:00:00.123456Z"),            // Java sends up to nanoseconds
        node(3, "2026-12-11T09:59:00+09:00")               // = 00:59 UTC, the oldest
    ];
    assert.deepEqual(ids(sortComments(list, NEWEST)), [1, 2, 3]);
});

test("a comment without a readable time goes last", () => {
    const list = [node(1, null), node(2, "2026-12-01T00:00:00Z"), node(3, "not a date"), node(4, "2026-12-02T00:00:00Z")];
    assert.deepEqual(ids(sortComments(list, NEWEST)), [4, 2, 3, 1]);
});

test("a placeholder (removed comment kept for its replies) takes its place by its own time", () => {
    const list = [node(1, "2026-12-01T00:00:00Z", { removed: true, replies: [node(5, "2026-12-05T00:00:00Z")] }),
        node(2, "2026-12-02T00:00:00Z")];
    assert.deepEqual(ids(sortComments(list, NEWEST)), [2, 1]);
});

test("replies keep the server's order (oldest first) under their parent", () => {
    const sorted = sortComments(serverOrder(), NEWEST);
    assert.deepEqual(ids(sorted.find((n) => n.id === 1).replies), [7, 9]);
});

test("the tree of the post is never changed: back to “Phù hợp nhất” finds the server's order", () => {
    const comments = serverOrder();
    const before = JSON.stringify(comments);
    const newest = sortComments(comments, NEWEST);
    assert.notEqual(newest, comments);
    assert.equal(JSON.stringify(comments), before);
    assert.deepEqual(ids(sortComments(comments, RELEVANT)), [4, 6, 1, 2, 5]);
    assert.notEqual(sortComments(comments, RELEVANT), comments);   // a copy too: drawing it can never sort the post
    // The nodes themselves are shared, so a like stored on the post shows in either order
    assert.equal(newest.find((n) => n.id === 2), comments.find((n) => n.id === 2));
});

test("no comments, or no list at all", () => {
    assert.deepEqual(sortComments([], NEWEST), []);
    assert.deepEqual(sortComments(undefined, NEWEST), []);
});

test("the choices: “Phù hợp nhất” first, wording for posts and for questions", () => {
    const post = commentOrderOptions(false);
    const qa = commentOrderOptions(true);
    assert.deepEqual(post.map((o) => [o.value, o.label]), [[RELEVANT, "Phù hợp nhất"], [NEWEST, "Mới nhất"]]);
    assert.deepEqual(qa.map((o) => o.label), ["Phù hợp nhất", "Mới nhất"]);
    assert.match(post[1].description, /bình luận mới nhất ở trên cùng/);
    assert.match(qa[1].description, /Câu trả lời hay nhất vẫn ở trên cùng/);
    assert.match(qa[0].description, /^Câu trả lời hay nhất/);
    assert.doesNotMatch(post[0].description, /hay nhất/);   // posts have no best answer
});

test("the button shows the choice and names what it orders for screen readers", () => {
    const post = commentOrderButton(RELEVANT, false);
    assert.match(post, /data-act="comment-order"/);
    assert.match(post, /aria-haspopup="menu" aria-expanded="false"/);
    assert.match(post, /<span class="sr-only">Thứ tự bình luận: <\/span>Phù hợp nhất/);
    assert.match(commentOrderButton(NEWEST, true), /Thứ tự câu trả lời: <\/span>Mới nhất/);
    assert.match(commentOrderButton("??", false), /<\/span>Phù hợp nhất/);
});

test("the menu: radio items, the chosen one checked and marked", () => {
    const html = commentOrderMenuHtml(NEWEST, false);
    assert.match(html, /^<div class="pmenu corder-menu" id="pmenu" role="menu" aria-label="Thứ tự bình luận">/);
    const items = [...html.matchAll(/<button class="pmenu-item corder-item"[^>]*role="menuitemradio" aria-checked="(\w+)"\s*data-pmenu="(\w+)">/g)]
        .map((m) => [m[2], m[1]]);
    assert.deepEqual(items, [[RELEVANT, "false"], [NEWEST, "true"]]);
    assert.equal(html.match(/corder-check/g).length, 1);
    assert.ok(html.indexOf("corder-check") > html.indexOf(`data-pmenu="${NEWEST}"`));
    assert.match(commentOrderMenuHtml(RELEVANT, true), /aria-label="Thứ tự câu trả lời"/);
    assert.match(commentOrderMenuHtml(undefined, true), /aria-checked="true"\s*data-pmenu="relevant"/);
});
