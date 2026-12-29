// The title and content of a post or question as they are sent, with the server's rules (BlogWriteRules.clean,
// VietnameseText.hasVisibleText), so the form says "Hãy nhập tiêu đề." before anything is uploaded.

// What leaves nothing on the screen: spaces, control and format characters (zero-width space, word joiner), accents
// without a letter, the letters drawn as nothing (Hangul fillers, the empty Braille cell)
const SHOWN = /[^\s\p{Z}\p{Cc}\p{Cf}\p{Co}\p{Cs}\p{M}\u115F\u1160\u2065\u2800\u3164\uFFA0\uFFF0-\uFFF8\u{E0000}-\u{E0FFF}]/u;

/** True when a reader sees something of the text: a letter, a digit, a sign or an emoji. */
export const hasVisibleText = (text) => SHOWN.test(text || "");

/** The title on one line; "" when nothing of it can be seen. */
export const cleanTitle = (text) => (hasVisibleText(text) ? text.replace(/\s+/g, " ").trim() : "");

/** The content without the blank space around it; "" when nothing of it can be seen. */
export const cleanContent = (text) => (hasVisibleText(text) ? text.trim() : "");
