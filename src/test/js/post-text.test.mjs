import { test } from "node:test";
import assert from "node:assert/strict";
import { cleanContent, cleanTitle, hasVisibleText } from "../../main/resources/static/assets/js/lib/post-text.js";

test("a text of invisible characters only counts as empty", () => {
    for (const text of ["", null, undefined, "  \n\t", "\u200B\u200B", "\u2060", "\uFEFF", "\u3164", "\u3164 \u3164",
        "\u2800\u2800", "\u115F\u1160", "\uFFA0", "\u00A0\u3000", "\u0301", "\uFE0F", "\u{E0041}"]) {
        assert.equal(hasVisibleText(text), false, JSON.stringify(text));
        assert.equal(cleanTitle(text), "");
        assert.equal(cleanContent(text), "");
    }
});

test("letters, digits, signs and emojis are seen", () => {
    for (const text of ["a", "ế", "日本", "한국", "7", "!!!", "🎉", "👨‍👩‍👧", "❤️", "\u200Bxin chào", "🇯🇵"]) {
        assert.equal(hasVisibleText(text), true, text);
    }
});

test("what is typed is kept, only the space around it goes", () => {
    assert.equal(cleanTitle("  Năm điều \n mình   ước biết "), "Năm điều mình ước biết");
    assert.equal(cleanContent("\n Dòng 1\n\n  Dòng 2 👨‍👩‍👧 \n"), "Dòng 1\n\n  Dòng 2 👨‍👩‍👧");
});
