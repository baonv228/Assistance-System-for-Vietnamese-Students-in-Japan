// Marks what a search found in a title or an excerpt ("Tìm kiếm" /search, "Dành cho bạn" /for-you). The server finds
// the items (accents and case ignored); this only shows where the text occurs, with the same folding as the chat search
// (lib/chat-text.js). Tested in Node: node --test src/test/js/ (search-text.test.mjs).
import { fold, foldWithMap } from "./chat-text.js";
import { esc } from "./ui.js";

/**
 * `text` escaped for innerHTML, every place `query` occurs in it wrapped in <mark> (Vietnamese accents, case and runs
 * of white space ignored: "pho" marks "Phở", "nha o" marks "nhà  ở"). No query or no hit: the text escaped as it is.
 */
export function markHits(text, query) {
    const source = String(text ?? "");
    const q = fold(query);
    if (!q) return esc(source);
    const { folded, map } = foldWithMap(source);
    let html = "";
    let last = 0;
    for (let at = folded.indexOf(q); at >= 0; at = folded.indexOf(q, at + q.length)) {
        const start = map[at];
        const end = map[at + q.length] ?? source.length;
        if (start < last || end <= start) continue;
        html += `${esc(source.slice(last, start))}<mark>${esc(source.slice(start, end))}</mark>`;
        last = end;
    }
    return html + esc(source.slice(last));
}

const LETTER = /[\p{L}\p{N}]/u;
const ACCENT = /[\u0300-\u036f]/;
/** Scripts written without spaces between words: a word may start or end anywhere in them. */
const NO_SPACES = /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}ー]/u;

/**
 * The letters and digits of a text, signs and white space left out: `base` without accents, lower case; `marks` its
 * accents ("ộ" → "o" + 2 marks, "đ" → "d" + "đ"); `start` / `end` its place in the text.
 */
function lettersOf(text) {
    const letters = [];
    let index = 0;
    for (const ch of text) {
        const end = index + ch.length;
        for (const part of ch === "đ" || ch === "Đ" ? ["d", "đ"] : ch.normalize("NFKD")) {
            const last = letters[letters.length - 1];
            const joins = last && (last.end === index || last.end === end);     // typed on its own, or part of the letter
            if (part === "đ" || ACCENT.test(part)) {
                if (joins) {
                    last.marks += part;
                    last.end = end;
                }
            } else if (LETTER.test(part)) {
                letters.push({ base: part.toLowerCase(), marks: "", start: index, end });
            } else if (joins && /\p{M}/u.test(part)) {   // Japanese voicing marks: "が" ≠ "か"
                last.base += part;
                last.end = end;
            }
        }
        index = end;
    }
    return letters;
}

/** The accents of a run of letters, whatever letter carries them: "tuý" and "túy" are the same word. */
const accentsOf = (letters) => [...letters.map((l) => l.marks).join("")].sort().join("");

/** True when no other letter touches the run (Japanese and Chinese have no spaces, so there every place will do). */
function standsAlone(letters, from, to) {
    const free = (left, right) => !left || !right || left.end !== right.start
        || NO_SPACES.test(left.base) || NO_SPACES.test(right.base);
    return free(letters[from - 1], letters[from]) && free(letters[to - 1], letters[to]);
}

/**
 * `text` escaped for innerHTML with every place the banned `keyword` stands in it wrapped in <mark>, for the person
 * who has to judge it ("Chờ duyệt", pages/mod-held.js). Read as the filter reads it: case ignored, words may be split
 * by signs or a line break ("nhà. Cái", "v.a.y nóng"), a word typed without accents counts, one with other accents
 * does not ("nhà cải") unless nothing else in the text explains the keyword.
 */
export function markKeyword(text, keyword) {
    const source = String(text ?? "");
    const words = String(keyword ?? "").split(/\s+/).map(lettersOf).filter((w) => w.length);
    if (!words.length) return esc(source);
    const wanted = words.flat();
    const letters = lettersOf(source);
    const hits = [];
    for (let at = 0; at + wanted.length <= letters.length; at++) {
        if (!wanted.every((l, i) => letters[at + i].base === l.base) || !standsAlone(letters, at, at + wanted.length)) continue;
        let from = at;
        const asMeant = words.every((word) => {
            const typed = accentsOf(letters.slice(from, from += word.length));
            return !typed || typed === accentsOf(word);
        });
        hits.push({ start: letters[at].start, end: letters[at + wanted.length - 1].end, asMeant });
    }
    const sure = hits.filter((h) => h.asMeant);
    let html = "";
    let last = 0;
    for (const { start, end } of sure.length ? sure : hits) {
        if (start < last) continue;
        html += `${esc(source.slice(last, start))}<mark>${esc(source.slice(start, end))}</mark>`;
        last = end;
    }
    return html + esc(source.slice(last));
}
