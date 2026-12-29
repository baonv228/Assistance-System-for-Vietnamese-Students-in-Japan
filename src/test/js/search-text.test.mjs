// Tests of the search marks (assets/js/lib/search-text.js) used by "Tìm kiếm" (/search) and "Dành cho bạn" (/for-you),
// and of the suspicious word marked for the Moderators ("Chờ duyệt").
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import { markHits, markKeyword } from "../../main/resources/static/assets/js/lib/search-text.js";

test("marks every hit, accents and case ignored, keeping the text as written", () => {
    assert.equal(markHits("Phở ngon ở Ueno, PHO bò", "pho"), "<mark>Phở</mark> ngon ở Ueno, <mark>PHO</mark> bò");
    assert.equal(markHits("Đăng ký ở phường", "dang ky"), "<mark>Đăng ký</mark> ở phường");
    assert.equal(markHits("thủ tục VISA", "Visa"), "thủ tục <mark>VISA</mark>");
});

test("a hit may span a run of white space, and text typed in decomposed form", () => {
    assert.equal(markHits("nhà\n  ở gần ga", "nha o"), "<mark>nhà\n  ở</mark> gần ga");
    assert.equal(markHits("Đà Nẵng".normalize("NFD"), "da nang"), `<mark>${"Đà Nẵng".normalize("NFD")}</mark>`);
});

test("escapes the text and the hit, so markup typed in a post stays text", () => {
    assert.equal(markHits("<b>visa</b> & thẻ", "visa"), "&lt;b&gt;<mark>visa</mark>&lt;/b&gt; &amp; thẻ");
    assert.equal(markHits("a < b", "<"), "a <mark>&lt;</mark> b");
});

test("no query, a blank one or no hit: the text escaped as it is", () => {
    assert.equal(markHits("Ga <Ueno>", ""), "Ga &lt;Ueno&gt;");
    assert.equal(markHits("Ga Ueno", "   "), "Ga Ueno");
    assert.equal(markHits("Ga Ueno", "Shibuya"), "Ga Ueno");
    assert.equal(markHits(null, "a"), "");
});

test("Japanese text is marked as typed; overlapping hits are marked once", () => {
    assert.equal(markHits("日暮里駅の近く", "駅"), "日暮里<mark>駅</mark>の近く");
    assert.equal(markHits("aaaa", "aa"), "<mark>aa</mark><mark>aa</mark>");
    assert.equal(markHits("aaa", "aa"), "<mark>aa</mark>a");
});

// ---------------------------------------------------------------- markKeyword (the Moderator's "Chờ duyệt")

test("a banned keyword is marked whatever stands between its words", () => {
    assert.equal(markKeyword("Bị mời vào NHÀ CÁI đó", "nhà cái"), "Bị mời vào <mark>NHÀ CÁI</mark> đó");
    assert.equal(markKeyword("Có nhiều nhà. Cái nào cũng đắt", "nhà cái"), "Có nhiều <mark>nhà. Cái</mark> nào cũng đắt");
    assert.equal(markKeyword("nhà\ncái nào", "nhà cái"), "<mark>nhà\ncái</mark> nào");
    assert.equal(markKeyword("v.a.y - nóng!", "vay nóng"), "<mark>v.a.y - nóng</mark>!");
});

test("whole words only, in Vietnamese; Japanese has no spaces, so the word is marked anywhere", () => {
    assert.equal(markKeyword("cá độc", "cá độ"), "cá độc");
    assert.equal(markKeyword("fb880", "fb88"), "fb880");
    assert.equal(markKeyword("これは賭博です", "賭博"), "これは<mark>賭博</mark>です");
    assert.equal(markKeyword("カチャとガチャ", "ガチャ"), "カチャと<mark>ガチャ</mark>");
});

test("without accents counts; a word with other accents only when nothing else explains the keyword", () => {
    assert.equal(markKeyword("nha cai uy tin", "nhà cái"), "<mark>nha cai</mark> uy tin");
    assert.equal(markKeyword("nhà cải tạo gần nhà cái", "nhà cái"), "nhà cải tạo gần <mark>nhà cái</mark>");
    assert.equal(markKeyword("nhà cải tạo", "nhà cái"), "<mark>nhà cải</mark> tạo");
    assert.equal(markKeyword("ma tuý, ma túy", "ma túy"), "<mark>ma tuý</mark>, <mark>ma túy</mark>");   // where the tone stands
});

test("decomposed text, markup, emoji and empty values are safe", () => {
    const nfd = "đánh bạc".normalize("NFD");
    assert.equal(markKeyword(`😀 ${nfd}!`, "đánh bạc"), `😀 <mark>${nfd}</mark>!`);
    assert.equal(markKeyword("<b>nhà</b> cái & <i>", "nhà cái"), "&lt;b&gt;nhà&lt;/b&gt; cái &amp; &lt;i&gt;");
    assert.equal(markKeyword("<nhà cái>", "nhà cái"), "&lt;<mark>nhà cái</mark>&gt;");
    assert.equal(markKeyword("Ga <Ueno>", ""), "Ga &lt;Ueno&gt;");
    assert.equal(markKeyword("Ga <Ueno>", "…"), "Ga &lt;Ueno&gt;");
    assert.equal(markKeyword(null, "nhà cái"), "");
});
