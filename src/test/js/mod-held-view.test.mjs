// Tests of what the Moderator's "Chờ duyệt" page draws (assets/js/lib/mod-held-view.js): everything from the server is
// escaped, the suspicious word is marked, the AI's opinion is only a suggestion, an item already decided has no
// buttons, the address keeps tab, kind, page and item. Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    aiOpinion, decidedByText, detailHtml, itemHtml, itemToOpen, kindName, neighbour, NOTE_MAX, readState, stateSearch,
    waitingTime, whyText
} from "../../main/resources/static/assets/js/lib/mod-held-view.js";

const NOW = Date.parse("2026-12-27T10:00:00Z");
const EVIL = `<img src=x onerror="alert(1)">'&`;
const item = (more = {}) => ({
    id: 5, kind: "POST", title: "Cảnh giác nhà cái", excerpt: "Mình vừa bị mời vào nhà cái", keyword: "nhà cái", why: "WORD",
    authorName: "Lan", heldAt: "2026-12-27T07:00:00Z", files: 2, edited: false, ai: { decision: "MODERATOR", note: "Có thể là lời cảnh báo." },
    result: null, decidedBy: null, decidedAt: null, reason: null, ...more
});
const full = (more = {}) => item({
    text: "Mình vừa bị mời vào NHÀ CÁI này.\nMọi người cẩn thận.", context: null,
    media: [{ id: 1, type: "IMAGE", url: "/media/a.jpg" }, { id: 2, type: "VIDEO", url: "/media/b.mp4" }],
    author: { id: 3, name: "Lan", joinedAt: "2026-12-01T00:00:00Z", refusedBefore: 0 },
    refuseReasons: ["Quảng cáo hoặc mời gọi", "Có dấu hiệu lừa đảo"], version: "abc", ...more
});

test("a card: kind, word, title, marked excerpt, waiting time, files and the AI's hint", () => {
    const html = itemHtml(item(), true, NOW);
    assert.match(html, /data-id="5" aria-current="true"/);
    assert.match(html, /Bài viết/);
    assert.match(html, /<mark>nhà cái<\/mark>/);
    assert.match(html, /Lan · Chờ 3 giờ · 2 ảnh\/video/);
    assert.match(html, /AI: chưa chắc/);
    assert.doesNotMatch(itemHtml(item({ ai: null }), false, NOW), /AI:|aria-current/);
});

test("a card of “Đã xử lý”: the result and who decided, no AI hint", () => {
    const html = itemHtml(item({ result: "REFUSED", decidedBy: "AI", decidedAt: "2026-12-27T08:00:00Z" }), false, NOW);
    assert.match(html, /Đã từ chối/);
    assert.match(html, /AI quyết định/);
    assert.doesNotMatch(html, /AI: chưa chắc|Chờ 3 giờ/);
    assert.equal(decidedByText({ decidedBy: "Hà" }), "Hà quyết định");
    assert.equal(decidedByText({ decidedBy: null }), "");
});

test("the item: text with the word marked, files, writer, the opinion as a suggestion, both decisions", () => {
    const html = detailHtml(full(), NOW);
    assert.match(html, /<h3 [^>]*id="held-title">Cảnh giác <mark>nhà cái<\/mark><\/h3>/);
    assert.match(html, /vào <mark>NHÀ CÁI<\/mark> này\.\nMọi người/);
    assert.match(html, /<img src="\/media\/a\.jpg" alt="Ảnh đính kèm 1/);
    assert.match(html, /<video src="\/media\/b\.mp4" controls/);
    assert.match(html, /Chưa có nội dung nào bị từ chối/);
    assert.match(html, /Gợi ý của AI: chưa chắc/);
    assert.match(html, /AI có thể sai\. Bạn là người quyết định\./);
    assert.match(html, /data-act="approve"/);
    assert.match(html, /<option value="Có dấu hiệu lừa đảo">/);
    assert.match(html, new RegExp(`id="refuse-note"[^>]*maxlength="${NOTE_MAX}"`));
    assert.equal(NOTE_MAX, 200);
});

test("a comment names the post it is in and the comment it answers", () => {
    const html = detailHtml(full({ kind: "COMMENT", title: "Hỏi về vay", context: "Bạn vay ở đâu?" }), NOW);
    assert.match(html, /<h3 [^>]*>Bình luận<\/h3>/);
    assert.match(html, /Bình luận trong “Hỏi về vay”/);
    assert.match(html, /Đang trả lời<\/p><p class="mod-text">Bạn vay ở đâu\?/);
    assert.match(detailHtml(full({ kind: "EVENT_REVIEW", title: "Lễ hội" }), NOW), /Review về sự kiện “Lễ hội”/);
});

test("why the word stopped it: across two sentences, or in a file (then nothing in the text is marked)", () => {
    assert.equal(whyText("WORD"), "");
    const across = detailHtml(full({ kind: "REVIEW", why: "ACROSS_SENTENCES", text: "Có nhiều nhà. Cái nào cũng đẹp." }), NOW);
    assert.match(across, /<mark>nhà\. Cái<\/mark>/);
    assert.match(across, /có thể là bắt nhầm/);
    const media = detailHtml(full({ kind: "REVIEW", why: "MEDIA", text: "Quán ngon <3" }), NOW);
    assert.match(media, /đọc trong ảnh hoặc video/);
    assert.doesNotMatch(media, /<mark>/);
    assert.match(media, /Quán ngon &lt;3/);
    // the word is nowhere to be marked (the text changed how it is written): never says that it is
    assert.doesNotMatch(detailHtml(full({ kind: "REVIEW", text: "Không có gì" }), NOW), /được tô vàng/);
    assert.match(detailHtml(full({ kind: "REVIEW", text: "" }), NOW), /không có phần chữ/);
});

test("an item already decided shows the decision and its reason, no buttons", () => {
    const html = detailHtml(full({ result: "REFUSED", decidedBy: "Hà", decidedAt: "2026-12-27T08:00:00Z", reason: "Quảng cáo" }), NOW);
    assert.match(html, /Hà quyết định/);
    assert.match(html, /Lý do: Quảng cáo/);
    assert.doesNotMatch(html, /data-act=|<form/);
});

test("decided, then rewritten by its author: no text and no files from the server, and the page says why", () => {
    const decided = { result: "REFUSED", decidedBy: "AI", text: "", media: [], why: "MEDIA" };
    const html = detailHtml(full({ kind: "REVIEW", ...decided }), NOW);
    assert.match(html, /Người viết đã sửa nội dung sau quyết định này/);
    assert.match(html, /đọc trong ảnh hoặc video đính kèm\./);
    assert.doesNotMatch(html, /bên dưới/);
    assert.match(detailHtml(full({ kind: "QA", ...decided }), NOW), /không có phần chữ, hoặc người viết đã sửa/);
});

test("everything from the server is escaped", () => {
    const evil = { title: EVIL, excerpt: EVIL, keyword: EVIL, authorName: EVIL, ai: { decision: EVIL, note: EVIL } };
    const shown = { text: EVIL, context: EVIL, author: { name: EVIL, refusedBefore: 2 }, refuseReasons: [EVIL],
        media: [{ type: "IMAGE", url: `"><script>` }] };
    for (const html of [itemHtml(item(evil), false, NOW), detailHtml(full({ ...evil, ...shown }), NOW),
        detailHtml(full({ ...evil, ...shown, kind: "ANSWER", result: "REFUSED", decidedBy: EVIL, reason: EVIL }), NOW)]) {
        assert.doesNotMatch(html, /<img src=x|<script/);
    }
});

test("the waiting time in whole minutes, hours and days", () => {
    const ago = (ms) => waitingTime(new Date(NOW - ms).toISOString(), NOW);
    assert.equal(ago(20_000), "Vừa gửi");
    assert.equal(ago(5 * 60_000), "Chờ 5 phút");
    assert.equal(ago(3 * 3_600_000 + 59 * 60_000), "Chờ 3 giờ");
    assert.equal(ago(50 * 3_600_000), "Chờ 2 ngày");
    assert.equal(ago(-60_000), "Vừa gửi");                      // the PC's clock is behind the server's
    assert.equal(waitingTime(null, NOW), "");
});

test("the AI's opinion; none while it has not read the item, an unknown one as it is", () => {
    assert.equal(aiOpinion(null), null);
    assert.equal(aiOpinion({ decision: "PUBLISH" }), "nên đăng");
    assert.equal(aiOpinion({ decision: "REFUSE" }), "nên từ chối");
    assert.equal(aiOpinion({ decision: "UNAVAILABLE" }), "chưa đọc được");
    assert.equal(kindName("SOMETHING"), "Nội dung");
});

test("the address keeps what is shown; a strange one falls back to the first page of everything waiting", () => {
    const first = { tab: "WAITING", kind: "", page: 0, id: null };
    assert.deepEqual(readState(""), first);
    assert.deepEqual(readState("?tab=x&kind=toString&page=-3&id=abc"), first);
    assert.deepEqual(readState("?id=42"), { ...first, id: 42 });
    const state = { tab: "DONE", kind: "ANSWER", page: 2, id: 9 };
    assert.equal(stateSearch(state), "?tab=done&kind=ANSWER&page=3&id=9");
    assert.deepEqual(readState(stateSearch(state)), state);
    assert.equal(stateSearch(first), "");
});

test("the item to open: the one asked for, the next one after a decision, else the oldest waiting", () => {
    const items = [{ id: 1 }, { id: 2 }, { id: 3 }];
    assert.equal(itemToOpen(items, "WAITING"), 1);
    assert.equal(itemToOpen(items, "WAITING", 77), 77);          // a link to an item of another page
    assert.equal(itemToOpen(items, "WAITING", null, 3), 3);
    assert.equal(itemToOpen(items, "WAITING", null, 9), 1);      // decided by somebody else meanwhile
    assert.equal(itemToOpen(items, "DONE"), null);
    assert.equal(itemToOpen([], "WAITING"), null);
    assert.equal(neighbour(items, 1), 2);
    assert.equal(neighbour(items, 3), 2);
    assert.equal(neighbour([{ id: 1 }], 1), null);
    assert.equal(neighbour(items, 9), null);
});
