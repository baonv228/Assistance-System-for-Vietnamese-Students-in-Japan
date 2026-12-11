// Tests of "Che thông tin" before a letter is read (assets/js/lib/redact.js): boxes drawn on the preview, kept in the
// photo's own pixels and burnt into the copy that is sent. Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    addRect, burnRects, clampRect, edit, isTooSmall, MAX_RECTS, MIN_SIDE, outputSize, rectFromPoints, startBox, stepBox,
    toDisplay, toNatural, undo, UNDO_MAX
} from "../../main/resources/static/assets/js/lib/redact.js";

test("a drag gives the same box whichever way it went", () => {
    const box = { x: 10, y: 20, w: 30, h: 40 };
    assert.deepEqual(rectFromPoints({ x: 10, y: 20 }, { x: 40, y: 60 }), box);
    assert.deepEqual(rectFromPoints({ x: 40, y: 60 }, { x: 10, y: 20 }), box);
    assert.deepEqual(rectFromPoints({ x: 40, y: 20 }, { x: 10, y: 60 }), box);
    assert.deepEqual(rectFromPoints(null, { x: NaN, y: 5 }), { x: 0, y: 0, w: 0, h: 5 });
});

test("a box is kept inside the picture", () => {
    assert.deepEqual(clampRect({ x: -10, y: -5, w: 30, h: 20 }, 100, 50), { x: 0, y: 0, w: 20, h: 15 });
    assert.deepEqual(clampRect({ x: 90, y: 40, w: 30, h: 30 }, 100, 50), { x: 90, y: 40, w: 10, h: 10 });
    assert.deepEqual(clampRect({ x: 200, y: 200, w: 10, h: 10 }, 100, 50), { x: 100, y: 50, w: 0, h: 0 });
});

test("preview pixels ↔ photo pixels", () => {
    const display = { width: 400, height: 300 };
    const natural = { width: 4000, height: 3000 };
    assert.deepEqual(toNatural({ x: 100, y: 30 }, display, natural), { x: 1000, y: 300 });
    assert.deepEqual(toDisplay({ x: 1000, y: 300, w: 400, h: 100 }, display, natural), { x: 100, y: 30, w: 40, h: 10 });
    assert.deepEqual(toNatural({ x: 7, y: 9 }, { width: 0, height: 0 }, natural), { x: 7, y: 9 });
});

test("a tap is not a box", () => {
    assert.equal(isTooSmall({ x: 0, y: 0, w: 3, h: 40 }), true);
    assert.equal(isTooSmall({ x: 0, y: 0, w: 40, h: 7.9 }), true);
    assert.equal(isTooSmall({ x: 0, y: 0, w: 8, h: 8 }), false);
    assert.equal(isTooSmall(null), true);
    assert.equal(isTooSmall({ w: NaN, h: 20 }), true);
});

test("adding boxes: inside an existing one changes nothing, boxes inside a new one are dropped", () => {
    const big = { x: 0, y: 0, w: 100, h: 100 };
    const small = { x: 10, y: 10, w: 20, h: 20 };
    const other = { x: 150, y: 0, w: 20, h: 20 };
    let rects = addRect([], small);
    rects = addRect(rects, other);
    assert.equal(rects.length, 2);
    rects = addRect(rects, big);
    assert.deepEqual(rects, [other, big]);
    const same = addRect(rects, { x: 5, y: 5, w: 10, h: 10 });
    assert.equal(same, rects);
    assert.equal(addRect(rects, { x: 1, y: 1, w: 0, h: 5 }), rects);
    assert.deepEqual(addRect(null, small), [small]);
});

test("at most MAX_RECTS boxes", () => {
    let rects = [];
    for (let i = 0; i < MAX_RECTS + 5; i += 1) rects = addRect(rects, { x: i * 20, y: 0, w: 10, h: 10 });
    assert.equal(rects.length, MAX_RECTS);
});

test("Hoàn tác goes back to the boxes exactly as they were: a small box a big one replaced comes back", () => {
    const big = { x: 0, y: 0, w: 100, h: 100 };
    const small = { x: 10, y: 10, w: 20, h: 20 };
    const other = { x: 150, y: 0, w: 20, h: 20 };
    let page = { rects: [], past: [] };
    page = edit(page, addRect(page.rects, small));
    page = edit(page, addRect(page.rects, other));
    page = edit(page, addRect(page.rects, big));
    assert.deepEqual(page.rects, [other, big]);
    page = undo(page);
    assert.deepEqual(page.rects, [small, other]);       // the small box is covered again, not uncovered
    page = undo(page);
    assert.deepEqual(page.rects, [small]);
    page = undo(page);
    assert.deepEqual(page.rects, []);
    assert.deepEqual(page.past, []);
    assert.deepEqual(undo(page), { rects: [], past: [] });
    assert.deepEqual(undo(undefined), { rects: [], past: [] });
});

test("Bỏ hết phần che can be taken back; a change that changes nothing adds no step", () => {
    const a = { x: 0, y: 0, w: 10, h: 10 };
    const b = { x: 50, y: 50, w: 10, h: 10 };
    let page = edit(edit({ rects: [], past: [] }, [a]), addRect([a], b));
    assert.equal(page.past.length, 2);
    const inside = edit(page, addRect(page.rects, { x: 1, y: 1, w: 5, h: 5 }));     // inside a: same array back
    assert.equal(inside.past.length, 2);
    page = edit(page, []);
    assert.deepEqual(page.rects, []);
    assert.equal(edit(page, []).past.length, 3);        // clearing an empty page again
    assert.deepEqual(undo(page).rects, [a, b]);
});

test("Hoàn tác keeps the last UNDO_MAX changes", () => {
    let page = { rects: [], past: [] };
    for (let i = 0; i < UNDO_MAX + 10; i += 1) page = edit(page, [{ x: i, y: 0, w: 1, h: 1 }]);
    assert.equal(page.past.length, UNDO_MAX);
    for (let i = 0; i < UNDO_MAX; i += 1) page = undo(page);
    assert.deepEqual(page.rects, [{ x: 9, y: 0, w: 1, h: 1 }]);
    assert.equal(page.past.length, 0);
});

test("the keyboard box starts as a line across the middle and stays inside the photo", () => {
    const size = { width: 1200, height: 1600 };
    assert.deepEqual(startBox(size), { x: 400, y: 734, w: 400, h: 133 });
    const tiny = startBox({ width: 5, height: 5 });
    assert.ok(tiny.x >= 0 && tiny.y >= 0 && tiny.x + tiny.w <= 5 && tiny.y + tiny.h <= 5, JSON.stringify(tiny));
    assert.equal(stepBox({ x: 0, y: 0, w: 10, h: 10 }, "Enter", { size }), null);
    let box = { x: 10, y: 10, w: 100, h: 50 };
    box = stepBox(box, "ArrowRight", { step: 32, size });
    assert.deepEqual(box, { x: 42, y: 10, w: 100, h: 50 });
    box = stepBox(box, "ArrowLeft", { step: 100, size });
    assert.deepEqual(box, { x: 0, y: 10, w: 100, h: 50 });
    box = stepBox({ x: 1100, y: 1530, w: 100, h: 50 }, "ArrowDown", { step: 32, size });
    assert.deepEqual(box, { x: 1100, y: 1550, w: 100, h: 50 });
    box = stepBox({ x: 1150, y: 0, w: 100, h: 50 }, "ArrowUp", { step: 32, size });     // past the edge: pulled back in
    assert.deepEqual(box, { x: 1100, y: 0, w: 100, h: 50 });
});

test("Shift + arrows change the keyboard box's size, never under MIN_SIDE nor past the photo", () => {
    const size = { width: 400, height: 300 };
    let box = { x: 300, y: 200, w: 50, h: 40 };
    box = stepBox(box, "ArrowRight", { resize: true, step: 80, size });
    assert.deepEqual(box, { x: 300, y: 200, w: 100, h: 40 });
    box = stepBox(box, "ArrowUp", { resize: true, step: 80, size });
    assert.deepEqual(box, { x: 300, y: 200, w: 100, h: MIN_SIDE });
    box = stepBox(box, "ArrowDown", { resize: true, step: 500, size });
    assert.deepEqual(box, { x: 300, y: 200, w: 100, h: 100 });
});

test("the copy sent is at most 1600 px on its longer side and never enlarged", () => {
    assert.deepEqual(outputSize({ width: 4000, height: 3000 }), { width: 1600, height: 1200, scale: 0.4 });
    assert.deepEqual(outputSize({ width: 1200, height: 4800 }), { width: 400, height: 1600, scale: 1 / 3 });
    assert.deepEqual(outputSize({ width: 800, height: 600 }), { width: 800, height: 600, scale: 1 });
    assert.deepEqual(outputSize({ width: 0, height: 0 }), { width: 1, height: 1, scale: 1 });
});

test("burnt boxes cover whole pixels outward and stay inside the copy", () => {
    const size = { width: 1600, height: 1200 };
    assert.deepEqual(burnRects([{ x: 101, y: 52, w: 10, h: 3 }], 0.4, size), [{ x: 40, y: 20, w: 5, h: 2 }]);
    assert.deepEqual(burnRects([{ x: 3990, y: 2990, w: 100, h: 100 }], 0.4, size), [{ x: 1596, y: 1196, w: 4, h: 4 }]);
    assert.deepEqual(burnRects([{ x: 5000, y: 0, w: 10, h: 10 }], 0.4, size), []);
    assert.deepEqual(burnRects(null, 1, size), []);
});
