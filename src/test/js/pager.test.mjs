// Tests of the page numbers under a paged list (assets/js/lib/pager.js, used by "Lễ hội và sự kiện").
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

const { pageNumbers, pagerHtml } = await import("../../main/resources/static/assets/js/lib/pager.js");

test("one page or none draws no pager", () => {
    for (const last of [0, 1, -3, undefined, null, NaN, 1.5]) {
        assert.deepEqual(pageNumbers(1, last), [], String(last));
        assert.equal(pagerHtml(1, last), "", String(last));
    }
});

test("up to five pages are all listed, from any page", () => {
    assert.deepEqual(pageNumbers(1, 2), [1, 2]);
    assert.deepEqual(pageNumbers(2, 3), [1, 2, 3]);
    for (let current = 1; current <= 5; current++) {
        assert.deepEqual(pageNumbers(current, 5), [1, 2, 3, 4, 5], String(current));
    }
    // seven pages fit around the middle one; from an end the far pages fold
    assert.deepEqual(pageNumbers(4, 7), [1, 2, 3, 4, 5, 6, 7]);
    assert.deepEqual(pageNumbers(1, 7), [1, 2, 3, null, 7]);
    assert.deepEqual(pageNumbers(7, 7), [1, null, 5, 6, 7]);
});

test("first, last and two on each side of the current page, gaps as null", () => {
    assert.deepEqual(pageNumbers(1, 20), [1, 2, 3, null, 20]);
    assert.deepEqual(pageNumbers(6, 20), [1, null, 4, 5, 6, 7, 8, null, 20]);
    assert.deepEqual(pageNumbers(20, 20), [1, null, 18, 19, 20]);
    assert.deepEqual(pageNumbers(18, 20), [1, null, 16, 17, 18, 19, 20]);
});

test("a gap never hides a single page: that page is shown instead", () => {
    // 1 … 3 would hide only 2
    assert.deepEqual(pageNumbers(5, 20), [1, 2, 3, 4, 5, 6, 7, null, 20]);
    assert.deepEqual(pageNumbers(16, 20), [1, null, 14, 15, 16, 17, 18, 19, 20]);
    assert.deepEqual(pageNumbers(4, 8), [1, 2, 3, 4, 5, 6, 7, 8]);
    assert.deepEqual(pageNumbers(1, 8), [1, 2, 3, null, 8]);
});

test("numbers and gaps are in order, unique and within 1…last for every page", () => {
    for (let last = 2; last <= 40; last++) {
        for (let current = 1; current <= last; current++) {
            const numbers = pageNumbers(current, last);
            const pages = numbers.filter((n) => n !== null);
            assert.equal(pages[0], 1);
            assert.equal(pages.at(-1), last);
            assert.ok(pages.includes(current), `${current}/${last}`);
            pages.forEach((n, i) => i && assert.ok(n > pages[i - 1], `${current}/${last} sorted`));
            numbers.forEach((n, i) => {
                if (n === null) {
                    // a gap stands for at least two pages and is never doubled
                    assert.ok(numbers[i + 1] - numbers[i - 1] > 2, `${current}/${last} gap`);
                } else if (i && numbers[i - 1] !== null) {
                    assert.equal(n - numbers[i - 1], 1, `${current}/${last} neighbours`);
                }
            });
            assert.ok(numbers.length <= 9, `${current}/${last} at most 9 items`);
        }
    }
});

test("a page out of range is drawn as the nearest one", () => {
    assert.deepEqual(pageNumbers(0, 5), pageNumbers(1, 5));
    assert.deepEqual(pageNumbers(-2, 5), pageNumbers(1, 5));
    assert.deepEqual(pageNumbers(9, 5), pageNumbers(5, 5));
    assert.deepEqual(pageNumbers(undefined, 5), pageNumbers(1, 5));
});

test("the HTML: arrows, the current page as text, the others as buttons, the phone label", () => {
    const html = pagerHtml(6, 20);
    assert.match(html, /<span class="btn sm on" aria-current="page">6<\/span>/);
    assert.match(html, /data-page="5" aria-label="Trang trước"/);
    assert.match(html, /data-page="7" aria-label="Trang sau"/);
    for (const n of [1, 4, 5, 7, 8, 20]) {
        assert.match(html, new RegExp(`data-page="${n}" aria-label="Trang ${n}">${n}</button>`), String(n));
    }
    assert.doesNotMatch(html, /data-page="6"/);
    assert.doesNotMatch(html, /data-page="(2|3|9|19)"/);
    assert.equal((html.match(/class="gap"/g) || []).length, 2);
    assert.match(html, /<span class="pager-now">Trang 6\/20<\/span>/);
    assert.doesNotMatch(html, /disabled/);
});

test("the arrows are disabled on the first and the last page", () => {
    const first = pagerHtml(1, 3);
    assert.match(first, /data-page="0" disabled aria-label="Trang trước"/);
    assert.match(first, /data-page="2" aria-label="Trang sau"/);
    assert.match(first, /Trang 1\/3/);
    const last = pagerHtml(3, 3);
    assert.match(last, /data-page="2" aria-label="Trang trước"/);
    assert.match(last, /data-page="4" disabled aria-label="Trang sau"/);
    assert.match(pagerHtml(7, 3), /aria-current="page">3</);
});
