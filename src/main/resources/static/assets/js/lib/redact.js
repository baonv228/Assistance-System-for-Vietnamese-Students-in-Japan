// "Che thông tin" before Trợ lý Senpai reads a photographed letter (pages/assistant.js): the member draws black boxes
// over the name, address, My Number, account numbers… and the boxes are burnt into the pixels of the copy that is sent
// (the original photo never leaves the phone). Boxes are kept in the photo's own pixels, so they stay in place whatever
// size the preview has on screen. No DOM here, so node --test checks it (src/test/js/redact.test.mjs).
import { MAX_SIDE } from "./media-files.js";

/** A box narrower or lower than this (in pixels of the preview) is a tap, not a drag, and is not added. */
export const MIN_SIDE = 8;
/** Boxes per photo. */
export const MAX_RECTS = 40;

const finite = (n) => (Number.isFinite(n) ? n : 0);

/** The box between two points of a drag, whichever way it went: {x, y, w, h} with w, h ≥ 0. */
export function rectFromPoints(a, b) {
    const x1 = finite(a?.x), y1 = finite(a?.y), x2 = finite(b?.x), y2 = finite(b?.y);
    return { x: Math.min(x1, x2), y: Math.min(y1, y2), w: Math.abs(x2 - x1), h: Math.abs(y2 - y1) };
}

/** The part of a box inside a width × height picture (a box wholly outside becomes 0 × 0). */
export function clampRect(rect, width, height) {
    const left = Math.min(Math.max(finite(rect?.x), 0), width);
    const top = Math.min(Math.max(finite(rect?.y), 0), height);
    const right = Math.min(Math.max(finite(rect?.x) + finite(rect?.w), 0), width);
    const bottom = Math.min(Math.max(finite(rect?.y) + finite(rect?.h), 0), height);
    return { x: left, y: top, w: Math.max(0, right - left), h: Math.max(0, bottom - top) };
}

/** A point of the preview (display pixels) in the photo's own pixels. */
export function toNatural(point, display, natural) {
    const sx = display?.width > 0 ? natural.width / display.width : 1;
    const sy = display?.height > 0 ? natural.height / display.height : 1;
    return { x: finite(point?.x) * sx, y: finite(point?.y) * sy };
}

/** A box in the photo's own pixels as drawn on the preview (display pixels). */
export function toDisplay(rect, display, natural) {
    const sx = natural?.width > 0 ? display.width / natural.width : 1;
    const sy = natural?.height > 0 ? display.height / natural.height : 1;
    return { x: rect.x * sx, y: rect.y * sy, w: rect.w * sx, h: rect.h * sy };
}

/** True when the box (display pixels) is too small to be meant. */
export const isTooSmall = (rect, min = MIN_SIDE) => !(rect?.w >= min && rect?.h >= min);

const contains = (outer, inner) => inner.x >= outer.x && inner.y >= outer.y
    && inner.x + inner.w <= outer.x + outer.w && inner.y + inner.h <= outer.y + outer.h;

/**
 * The boxes after adding `rect`: a box wholly inside one already drawn changes nothing (same array back), boxes wholly
 * inside the new one are dropped (they cover nothing more and would only use up MAX_RECTS), at most MAX_RECTS boxes.
 * "Hoàn tác" does not take the last box away but goes back to the list before (`edit` / `undo`), so a small box a big
 * one replaced comes back with it.
 */
export function addRect(rects, rect) {
    const list = Array.isArray(rects) ? rects : [];
    if (!(rect?.w > 0 && rect?.h > 0) || list.some((r) => contains(r, rect))) return list;
    const kept = list.filter((r) => !contains(rect, r));
    return kept.length >= MAX_RECTS ? list : [...kept, { x: rect.x, y: rect.y, w: rect.w, h: rect.h }];
}

/** How many changes of one page "Hoàn tác" can take back. */
export const UNDO_MAX = 50;

const boxes = (value) => (Array.isArray(value) ? value : []);

/**
 * A page's boxes after a change: `page` = { rects, past }, `rects` = the new list (from addRect, or [] for "Bỏ hết phần
 * che"). The list before goes on `past` for "Hoàn tác" (at most UNDO_MAX); a change that changes nothing (the same
 * array, or empty to empty) adds no step.
 */
export function edit(page, rects) {
    const now = boxes(page?.rects);
    const past = boxes(page?.past);
    const next = boxes(rects);
    if (next === now || (!next.length && !now.length)) return { rects: now, past };
    return { rects: next, past: [...past, now].slice(-UNDO_MAX) };
}

/** "Hoàn tác": the page's boxes exactly as they were before its last change (nothing to take back: unchanged). */
export function undo(page) {
    const past = boxes(page?.past);
    if (!past.length) return { rects: boxes(page?.rects), past };
    return { rects: past[past.length - 1], past: past.slice(0, -1) };
}

// ------------------------------------------------------------------ the keyboard box (no mouse or finger)

/** Arrow keys move the keyboard box by this share of the photo's longer side. */
export const KEY_STEP = 0.02;

/** The box the keyboard starts with, in the photo's own pixels: a line of text across the middle. */
export function startBox(size) {
    const width = Math.max(1, finite(size?.width));
    const height = Math.max(1, finite(size?.height));
    const w = Math.min(width, Math.max(MIN_SIDE, Math.round(width / 3)));
    const h = Math.min(height, Math.max(MIN_SIDE, Math.round(height / 12)));
    return { x: Math.round((width - w) / 2), y: Math.round((height - h) / 2), w, h };
}

/**
 * The keyboard box after an arrow key (null for any other key): it moves by `step` pixels, or with `resize` (Shift) its
 * right and bottom edges move instead, never below MIN_SIDE; it always stays inside the photo (`size`).
 */
export function stepBox(box, key, { resize = false, step = 1, size } = {}) {
    const dx = key === "ArrowLeft" ? -step : key === "ArrowRight" ? step : 0;
    const dy = key === "ArrowUp" ? -step : key === "ArrowDown" ? step : 0;
    if (!dx && !dy) return null;
    const width = Math.max(1, finite(size?.width));
    const height = Math.max(1, finite(size?.height));
    let { x, y, w, h } = { x: finite(box?.x), y: finite(box?.y), w: finite(box?.w), h: finite(box?.h) };
    if (resize) {
        w = Math.min(width - x, Math.max(MIN_SIDE, w + dx));
        h = Math.min(height - y, Math.max(MIN_SIDE, h + dy));
    } else {
        x = Math.min(Math.max(0, x + dx), Math.max(0, width - w));
        y = Math.min(Math.max(0, y + dy), Math.max(0, height - h));
    }
    return { x, y, w, h };
}

/** Size of the copy that is sent: the photo shrunk so its longer side is at most `maxSide`, never enlarged. */
export function outputSize(natural, maxSide = MAX_SIDE) {
    const width = Math.max(1, Math.round(finite(natural?.width)));
    const height = Math.max(1, Math.round(finite(natural?.height)));
    const scale = Math.min(1, maxSide / Math.max(width, height));
    return { width: Math.max(1, Math.round(width * scale)), height: Math.max(1, Math.round(height * scale)), scale };
}

/**
 * The boxes in pixels of the copy that is sent (photo pixels × scale), widened to whole pixels (left/top down,
 * right/bottom up) and kept inside the copy, so no half-covered pixel at an edge shows a stroke of a letter.
 */
export function burnRects(rects, scale, size) {
    return (Array.isArray(rects) ? rects : []).map((r) => {
        const left = Math.floor(r.x * scale);
        const top = Math.floor(r.y * scale);
        const right = Math.ceil((r.x + r.w) * scale);
        const bottom = Math.ceil((r.y + r.h) * scale);
        return clampRect({ x: left, y: top, w: right - left, h: bottom - top }, size.width, size.height);
    }).filter((r) => r.w > 0 && r.h > 0);
}
