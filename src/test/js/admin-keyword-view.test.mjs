// Tests of the Admin's "Từ khóa cấm" card (assets/js/lib/admin-keyword-view.js): the two levels are told apart without
// colour, the 30-day numbers, the filter and the counts, everything escaped. Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    countLevels, filterKeywords, keywordEditHtml, keywordHtml, levelOf, levelOptions, usageText
} from "../../main/resources/static/assets/js/lib/admin-keyword-view.js";

const LIST = [
    { id: 1, keyword: "vay nóng", level: "REVIEW", blocked30: 2, held30: 3 },
    { id: 2, keyword: "kèo nhà cái", level: "BLOCK", blocked30: 12, held30: 0 },
    { id: 3, keyword: "nhà cái", level: "REVIEW", blocked30: 0, held30: 0 },
    { id: 4, keyword: "fb88" }                                      // a server without levels
];

test("the level of a keyword; none from the server means it is refused at once", () => {
    assert.deepEqual(LIST.map(levelOf), ["REVIEW", "BLOCK", "REVIEW", "BLOCK"]);
    assert.equal(levelOf(undefined), "BLOCK");
});

test("the numbers of 30 days, only those that are not zero", () => {
    assert.equal(usageText(LIST[0]), "30 ngày: chặn 2 · giữ 3");
    assert.equal(usageText(LIST[1]), "30 ngày: chặn 12");
    assert.equal(usageText({ held30: 1234 }), "30 ngày: giữ 1.234");
    assert.equal(usageText(LIST[2]), "");
    assert.equal(usageText(LIST[3]), "");
});

test("filter by level and by text (accents ignored), and the counts follow the text", () => {
    const ids = (filter) => filterKeywords(LIST, filter).map((kw) => kw.id);
    assert.deepEqual(ids(), [1, 2, 3, 4]);
    assert.deepEqual(ids({ level: "REVIEW" }), [1, 3]);
    assert.deepEqual(ids({ q: "NHA CAI" }), [2, 3]);
    assert.deepEqual(ids({ level: "BLOCK", q: "nhà cái" }), [2]);
    assert.deepEqual(countLevels(LIST), { ALL: 4, BLOCK: 2, REVIEW: 2 });
    assert.deepEqual(countLevels(LIST, "nha cai"), { ALL: 2, BLOCK: 1, REVIEW: 1 });
});

test("a keyword says its level in words, with its own icon and class", () => {
    const review = keywordHtml(LIST[0]);
    assert.match(review, /class="admin-kw review"/);
    assert.match(review, /<span class="sr-only">Chờ duyệt: <\/span>/);
    assert.match(review, /<small>30 ngày: chặn 2 · giữ 3<\/small>/);
    const block = keywordHtml(LIST[3]);
    assert.match(block, /class="admin-kw"/);
    assert.match(block, /<span class="sr-only">Chặn ngay: <\/span>/);
    assert.doesNotMatch(block, /<small>/);
});

test("the edit form opens on the keyword's own level", () => {
    assert.match(keywordEditHtml(LIST[0]), /<option value="REVIEW" selected>Chờ duyệt<\/option>/);
    assert.match(keywordEditHtml(LIST[1]), /<option value="BLOCK" selected>Chặn ngay<\/option>/);
    assert.equal(levelOptions("BLOCK"), `<option value="BLOCK" selected>Chặn ngay</option><option value="REVIEW">Chờ duyệt</option>`);
});

test("a keyword is escaped in every place", () => {
    const evil = { id: 9, keyword: `"><img src=x onerror=alert(1)>`, level: "REVIEW" };
    assert.doesNotMatch(keywordHtml(evil) + keywordEditHtml(evil), /<img/);
});
