// Tests of the "…" menu of a post (assets/js/lib/post-menu.js): which items each viewer gets on the cards of the lists
// and on the post page, and the HTML of the button and of the menu. The menu's behaviour in a page (placing, keyboard,
// closing) is checked in a browser.
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

// loginUrl() of a guest's items reads the page address. `node --test src/test/js/` runs every file in one process, so
// an address another test file set is kept.
globalThis.location ??= { pathname: "/blog/7", search: "", origin: "https://senpaioi.test" };
const LOGIN = `/login?${new URLSearchParams({ next: location.pathname + location.search })}`;

const { postMenuButton, postMenuHtml, postMenuItems } = await import("../../main/resources/static/assets/js/lib/post-menu.js");

const base = { word: "bài viết", signedIn: true, own: false, saved: false, published: true, canInteract: true };
const items = (extra = {}) => postMenuItems({ ...base, ...extra });

test("a Member on someone else's post: “Lưu bài viết” then “Báo cáo bài viết”", () => {
    assert.deepEqual(items(), [
        { act: "save", icon: "bookmark", label: "Lưu bài viết", disabled: false },
        { act: "report", icon: "flag", label: "Báo cáo bài viết", disabled: false }
    ]);
});

test("a saved post offers “Bỏ lưu bài viết”", () => {
    assert.deepEqual(items({ saved: true })[0], { act: "save", icon: "bookmark_remove", label: "Bỏ lưu bài viết", disabled: false });
});

test("one's own post: saving only, never reporting", () => {
    assert.deepEqual(items({ own: true }).map((it) => it.act), ["save"]);
    assert.deepEqual(items({ own: true, saved: true }).map((it) => it.label), ["Bỏ lưu bài viết"]);
});

test("a guest: links to sign in that come back to this page, never buttons", () => {
    const guest = items({ signedIn: false, canInteract: false });
    assert.deepEqual(guest.map((it) => it.label), ["Lưu bài viết", "Báo cáo bài viết"]);
    for (const it of guest) {
        assert.equal(it.href, LOGIN);
        assert.equal(it.disabled, undefined);
    }
    // A saved flag means nothing for a guest
    assert.equal(items({ signedIn: false, saved: true })[0].label, "Lưu bài viết");
});

test("a signed-in account that may not act (staff): the items are there but disabled", () => {
    assert.deepEqual(items({ canInteract: false }).map((it) => it.disabled), [true, true]);
});

test("not published (scanned, hidden, rejected): no menu at all", () => {
    assert.deepEqual(items({ published: false }), []);
    assert.deepEqual(items({ published: false, signedIn: false }), []);
    assert.deepEqual(items({ published: false, own: true }), []);
});

test("questions: “Lưu câu hỏi”, “Bỏ lưu câu hỏi”, “Báo cáo câu hỏi”", () => {
    assert.deepEqual(items({ word: "câu hỏi" }).map((it) => it.label), ["Lưu câu hỏi", "Báo cáo câu hỏi"]);
    assert.equal(items({ word: "câu hỏi", saved: true })[0].label, "Bỏ lưu câu hỏi");
});

test("the button: a menu button named for screen readers, extra data escaped", () => {
    const html = postMenuButton("câu hỏi", { act: "post-menu", viewer: 'x"><script>' });
    assert.match(html, /^<button class="pmenu-btn" type="button" data-post-menu data-act="post-menu"/);
    assert.match(html, /aria-haspopup="menu" aria-expanded="false"/);
    assert.match(html, /aria-label="Tùy chọn cho câu hỏi này"/);
    assert.match(html, /data-viewer="x&quot;&gt;&lt;script&gt;"/);
    assert.doesNotMatch(html, /<script>/);
    assert.match(html, />more_horiz<\/span><\/button>$/);
});

test("the menu: menu items, a disabled one says why, a guest's are links", () => {
    const member = postMenuHtml(items({ canInteract: false }), "bài viết");
    assert.match(member, /^<div class="pmenu" id="pmenu" role="menu" aria-label="Tùy chọn cho bài viết này">/);
    assert.equal((member.match(/role="menuitem"/g) || []).length, 2);
    assert.match(member, /<button class="pmenu-item" type="button" role="menuitem" data-pmenu="save" aria-disabled="true" title="Tài khoản của bạn không thực hiện được thao tác này.">/);
    assert.doesNotMatch(member, /\sdisabled[\s>]/, "aria-disabled only, so the keyboard still reaches the item");

    const active = postMenuHtml(items(), "bài viết");
    assert.doesNotMatch(active, /aria-disabled/);
    assert.match(active, /data-pmenu="report">.*flag.*<span>Báo cáo bài viết<\/span><\/button>/s);

    const guest = postMenuHtml(items({ signedIn: false }), "bài viết");
    assert.ok(guest.includes(`<a class="pmenu-item" role="menuitem" href="${LOGIN}" data-pmenu="save">`), guest);
    assert.doesNotMatch(guest, /<button/);
});

test("labels are escaped", () => {
    const html = postMenuHtml([{ act: "save", icon: "bookmark", label: "<b>x</b>" }], "<i>");
    assert.match(html, /&lt;b&gt;x&lt;\/b&gt;/);
    assert.match(html, /aria-label="Tùy chọn cho &lt;i&gt; này"/);
});
