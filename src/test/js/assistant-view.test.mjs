// Tests of what "Trợ lý Senpai" draws from the server (assets/js/lib/assistant-view.js): answer text with [n] links,
// sources, follow-ups, the reading of a letter, the emergency numbers, limits, links. Everything from the server is
// escaped and only same-site paths or http(s) addresses become links. Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    answerHtml, askQaHref, callNumbers, callsHtml, citationsHtml, cut, documentHtml, documentsLeftText,
    emergencyCardHtml, FALLBACK_URGENT, faqSearchHref, feedbackHtml, followUpsHtml, messageHtml, otherHeading,
    letterBefore, ownAnswer, questionBefore, questionFits, questionLength, questionsLeftText, safeHref, telHref,
    urgentContacts
} from "../../main/resources/static/assets/js/lib/assistant-view.js";

const XSS = `<img src=x onerror="alert(1)">`;
const CITES = [
    { n: 1, title: "Đăng ký địa chỉ", heading: "Giấy tờ cần mang", sourceType: "GUIDE", link: "/guides/12", sourceUrl: null },
    { n: 2, title: "Bảo hiểm y tế", heading: null, sourceType: "FAQ", link: "/qa?tab=faq&id=9",
        sourceUrl: "https://www.city.example.lg.jp/kokuho" }
];

/** No tag of the server's text survived as markup. */
const noInjectedMarkup = (html) => {
    assert.ok(!/<img/i.test(html), html);
    assert.ok(!/<script/i.test(html), html);
    assert.ok(!/<[^>]*\son\w+\s*=/i.test(html), html);
    assert.ok(!/href="\s*javascript:/i.test(html), html);
    assert.ok(!/href="\s*data:/i.test(html), html);
};

// ------------------------------------------------------------------ links

test("safeHref keeps paths of this site and http(s) addresses only", () => {
    assert.equal(safeHref("/guides/12"), "/guides/12");
    assert.equal(safeHref(" /qa?tab=faq&id=9 "), "/qa?tab=faq&id=9");
    assert.equal(safeHref("https://www.moj.go.jp/isa/"), "https://www.moj.go.jp/isa/");
    assert.equal(safeHref("HTTP://example.jp/a"), "http://example.jp/a");
    for (const bad of ["javascript:alert(1)", "JaVaScRiPt:alert(1)", " javascript:alert(1)", "java\tscript:alert(1)",
        "data:text/html,<b>x</b>", "vbscript:x", "//evil.example", "/\\evil.example", "\\\\evil", "/a b", "guides/12",
        "mailto:a@b.c", "", null, undefined, "https://", "https://exa mple.jp", "/a\u0000b"]) {
        assert.equal(safeHref(bad), null, String(bad));
    }
});

test("telHref dials numbers only; # is encoded", () => {
    assert.equal(telHref("110"), "tel:110");
    assert.equal(telHref("#7119"), "tel:%237119");
    assert.equal(telHref("+81-3"), null);
    assert.equal(telHref("03 1234"), null);
    assert.equal(telHref("javascript:alert(1)"), null);
    assert.equal(telHref(""), null);
});

test("askQaHref fills Đặt câu hỏi with the question, cut to the title's 150 characters", () => {
    assert.equal(askQaHref("Làm thẻ  ngân hàng\nở đâu?"),
        `/qa/ask?${new URLSearchParams({ title: "Làm thẻ ngân hàng ở đâu?" })}`);
    const long = "a".repeat(400);
    assert.equal(new URLSearchParams(askQaHref(long).split("?")[1]).get("title").length, 150);
    assert.equal(askQaHref("   "), "/qa/ask");
    assert.equal(askQaHref(XSS).startsWith("/qa/ask?title="), true);
});

test("faqSearchHref searches the FAQ tab with at most 100 characters", () => {
    assert.equal(faqSearchHref("bảo hiểm"), `/qa?${new URLSearchParams({ tab: "faq", q: "bảo hiểm" })}`);
    assert.equal(new URLSearchParams(faqSearchHref("b".repeat(300)).split("?")[1]).get("q").length, 100);
});

test("cut never splits a character outside the BMP", () => {
    assert.equal(cut("😀😀😀", 2), "😀😀");
    assert.equal(cut("abc", 5), "abc");
});

// ------------------------------------------------------------------ question length

test("question length as the server counts it: 2–500 after trimming", () => {
    assert.equal(questionLength("  ab  "), 2);
    assert.equal(questionFits(" a "), false);
    assert.equal(questionFits("ab"), true);
    assert.equal(questionFits("x".repeat(500)), true);
    assert.equal(questionFits("x".repeat(501)), false);
    assert.equal(questionFits(null), false);
});

// ------------------------------------------------------------------ answer text

test("answer text: paragraphs, line breaks, lists, bold", () => {
    const html = answerHtml("Bạn cần **3 thứ**:\n- Thẻ cư trú\n- Hộ chiếu\n\n1. Đến tòa thị chính\n2. Điền đơn\n\nXong.");
    assert.equal(html, "<p>Bạn cần <strong>3 thứ</strong>:</p><ul><li>Thẻ cư trú</li><li>Hộ chiếu</li></ul>"
        + "<ol><li>Đến tòa thị chính</li><li>Điền đơn</li></ol><p>Xong.</p>");
    assert.equal(answerHtml("dòng 1\r\ndòng 2"), "<p>dòng 1<br>dòng 2</p>");
    assert.equal(answerHtml(""), "");
    assert.equal(answerHtml(null), "");
});

test("[n] markers link to the sources of this message; unknown numbers are dropped", () => {
    const html = answerHtml("Mang thẻ cư trú [1]. Đóng bảo hiểm [2, 1]. Không có [7].", CITES, "m5");
    assert.match(html, /<sup class="as-cites"><a class="as-cite" href="#m5-1" data-cite="1"/);
    assert.match(html, /href="#m5-2"[^>]*>2<\/a><a class="as-cite" href="#m5-1"/);
    assert.ok(!html.includes("[7]"), html);
    assert.ok(!html.includes("#m5-7"), html);
    assert.match(html, /aria-label="Nguồn 1: Đăng ký địa chỉ"/);
});

test("answer text escapes markup and links only web addresses", () => {
    const html = answerHtml(`${XSS} xem https://www.moj.go.jp/isa/. và javascript:alert(1) **<b>x</b>**`);
    noInjectedMarkup(html);
    assert.match(html, /&lt;img src=x onerror=&quot;alert\(1\)&quot;&gt;/);
    assert.match(html, /<a href="https:\/\/www\.moj\.go\.jp\/isa\/" target="_blank" rel="nofollow noopener noreferrer">/);
    assert.ok(html.includes("javascript:alert(1)") && !/href="javascript/.test(html));
    assert.match(html, /<strong>&lt;b&gt;x&lt;\/b&gt;<\/strong>/);
});

test("a web address followed by a marker keeps the marker", () => {
    const html = answerHtml("Xem https://example.jp/a[1]", CITES, "m1");
    assert.match(html, /href="https:\/\/example\.jp\/a"/);
    assert.match(html, /href="#m1-1"/);
});

test("a citation title with quotes cannot break out of the aria-label", () => {
    const html = answerHtml("x [1]", [{ n: 1, title: `" onmouseover="alert(1)`, sourceType: "GUIDE", link: "/guides/1" }], "m");
    assert.ok(!html.includes(`" onmouseover="`), html);
    assert.match(html, /&quot; onmouseover=&quot;alert\(1\)/);
});

// ------------------------------------------------------------------ sources

test("sources list: numbered ids, type badge, same-site links, origin in a new tab", () => {
    const html = citationsHtml(CITES, "m5");
    assert.match(html, /<li id="m5-1" tabindex="-1">/);
    assert.match(html, /<a class="as-src-title" href="\/guides\/12">Đăng ký địa chỉ<\/a>/);
    assert.match(html, / › Giấy tờ cần mang/);
    assert.match(html, /Cẩm nang/);
    assert.match(html, /Câu hỏi thường gặp/);
    assert.match(html, /href="https:\/\/www\.city\.example\.lg\.jp\/kokuho" target="_blank" rel="noopener noreferrer">Nguồn gốc/);
    assert.equal(citationsHtml([]), "");
    assert.equal(citationsHtml(null), "");
});

test("sources: bad links are drawn as plain text, titles escaped", () => {
    const html = citationsHtml([
        { n: 1, title: XSS, sourceType: "MANUAL", link: "javascript:alert(1)", sourceUrl: "data:text/html,x" },
        { n: 2, title: "Nơi khác", sourceType: "WHATEVER", link: "//evil.example", sourceUrl: "javascript:x" }
    ], "m");
    noInjectedMarkup(html);
    assert.match(html, /<span class="as-src-title">&lt;img/);
    assert.ok(!html.includes("evil.example"), html);
    assert.ok(!html.includes("Nguồn gốc"), html);
    assert.match(html, /Tài liệu/);
});

test("follow-ups: up to 3 buttons that ask them, quotes escaped, too short ones left out", () => {
    const html = followUpsHtml([`Hỏi "tiếp" <b>`, "x", "Câu 2", "Câu 3", "Câu 4"]);
    assert.equal((html.match(/data-ask=/g) || []).length, 3);
    assert.match(html, /data-ask="Hỏi &quot;tiếp&quot; &lt;b&gt;"/);
    assert.ok(!html.includes("Câu 4"));
    assert.equal(followUpsHtml([]), "");
    assert.equal(followUpsHtml(undefined), "");
});

test("feedback buttons show the pressed one", () => {
    assert.match(feedbackHtml(1), /data-feedback="1"\s+aria-pressed="true"/);
    assert.match(feedbackHtml(1), /data-feedback="-1"\s+aria-pressed="false"/);
    assert.match(feedbackHtml(-1), /data-feedback="-1"\s+aria-pressed="true"/);
    assert.doesNotMatch(feedbackHtml(null), /aria-pressed="true"/);
});

// ------------------------------------------------------------------ a letter

test("document card: type, sender, urgency, deadlines, amounts, actions, translation, original, related", () => {
    const html = documentHtml({
        docType: "Thông báo đóng thuế cư trú", sender: "Arakawa-ku", summary: "Bạn cần đóng thuế.",
        deadlines: [{ date: "2026-06-30", what: "Kỳ 1" }], amounts: [{ amount: "12.300 yên", what: "Kỳ 1" }],
        actions: ["Đóng ở konbini"], translation: "Kính gửi…", originalText: "住民税の納税通知書",
        urgency: "HIGH", related: [CITES[0]]
    }, "m9");
    assert.match(html, /Thông báo đóng thuế cư trú/);
    assert.match(html, /Nơi gửi: Arakawa-ku/);
    assert.match(html, /badge crit/);
    assert.match(html, /<b>2026-06-30<\/b> · Kỳ 1/);
    assert.match(html, /<b>12\.300 yên<\/b> · Kỳ 1/);
    assert.match(html, /<ol><li>Đóng ở konbini<\/li><\/ol>/);
    assert.match(html, /<details class="as-doc-orig">/);
    assert.match(html, /lang="ja">住民税の納税通知書/);
    assert.match(html, /Cẩm nang liên quan/);
    assert.match(html, /id="m9-1"/);
    assert.match(html, /Bản dịch máy/);
});

test("document card escapes every field and survives missing parts", () => {
    const html = documentHtml({
        docType: XSS, sender: XSS, summary: XSS, deadlines: [{ date: XSS, what: XSS }, null],
        amounts: [XSS], actions: [XSS], translation: XSS, originalText: XSS, urgency: XSS,
        related: [{ n: 1, title: XSS, link: "javascript:alert(1)" }]
    });
    noInjectedMarkup(html);
    assert.equal(documentHtml(null), "");
    const bare = documentHtml({});
    assert.match(bare, /Giấy tờ/);
    assert.doesNotMatch(bare, /<details/);
});

// ------------------------------------------------------------------ emergency

test("urgent contacts come from the URGENT group, else 110 and 119", () => {
    const payload = { groups: [
        { category: "MEDICAL", contacts: [{ name: "#7119", phone: "#7119", dial: "#7119" }] },
        { category: "URGENT", contacts: [{ name: "Cảnh sát", phone: "110", dial: "110" },
            { name: "Lạ", phone: "x", dial: "javascript:alert(1)" }, { name: "Cứu hỏa", phone: "119", dial: "119" }] }
    ] };
    assert.deepEqual(urgentContacts(payload).map((c) => c.dial), ["110", "119"]);
    assert.deepEqual(urgentContacts(null).map((c) => c.dial), ["110", "119"]);
    assert.deepEqual(urgentContacts({ groups: [{ category: "URGENT", contacts: [] }] }), FALLBACK_URGENT);
    assert.deepEqual(urgentContacts({ groups: "x" }), FALLBACK_URGENT);
});

test("emergency card: big call buttons with tel: links and the Khẩn cấp page", () => {
    const html = emergencyCardHtml([{ name: XSS, phone: "110", dial: "110" }, { name: "Y tế", phone: "#7119", dial: "#7119" }]);
    noInjectedMarkup(html);
    assert.match(html, /<a class="as-call" href="tel:110">/);
    assert.match(html, /href="tel:%237119"/);
    assert.match(html, /href="\/emergency"/);
    assert.match(emergencyCardHtml([]), /tel:119/);
    assert.match(emergencyCardHtml(null), /tel:110/);
});

test("call buttons alone, and their numbers, to tell whether a card drawn with 110 / 119 needs other numbers", () => {
    const urgent = [{ name: "Cảnh sát", phone: "110", dial: "110" }, { name: "Cứu hỏa", phone: "119", dial: "119" }];
    assert.deepEqual(callNumbers(urgent), ["tel:110", "tel:119"]);
    assert.deepEqual(callNumbers(null), callNumbers(FALLBACK_URGENT));
    assert.deepEqual(callNumbers([{ name: "x", dial: "javascript:1" }]), callNumbers(FALLBACK_URGENT));
    const calls = callsHtml([{ name: XSS, phone: "#7119", dial: "#7119" }]);
    noInjectedMarkup(calls);
    assert.match(calls, /^<a class="as-call" href="tel:%237119">/);
    assert.doesNotMatch(calls, /as-sos-head|\/emergency/);
});

test("an emergency answer draws the numbers already read and says so; otherwise 110 / 119 to be filled in", () => {
    const urgent = [{ name: "Cảnh sát", phone: "110", dial: "110" }, { name: "Y tế", phone: "#7119", dial: "#7119" }];
    const filled = messageHtml(answer({ emergency: true }), { urgent });
    assert.match(filled, /data-emergency data-filled>/);
    assert.match(filled, /tel:%237119/);
    const first = messageHtml(answer({ emergency: true }));
    assert.match(first, /data-emergency>/);
    assert.match(first, /tel:110[\s\S]*tel:119/);
    assert.doesNotMatch(messageHtml(answer()), /data-emergency/);
});

// ------------------------------------------------------------------ messages

const answer = (extra) => ({ id: 42, role: "ASSISTANT", kind: "TEXT", text: "Trả lời [1]", answerType: "ANSWERED",
    emergency: false, citations: CITES, followUps: ["Hỏi tiếp nhé"], document: null, feedback: null, ...extra });

test("a question of the member is escaped plain text", () => {
    const html = messageHtml({ id: 3, role: "USER", kind: "TEXT", text: `${XSS}\nhai` });
    noInjectedMarkup(html);
    assert.match(html, /class="as-msg me"/);
    assert.match(html, /<br>hai/);
    assert.match(messageHtml({ role: "USER", text: "x" }, { pending: true }), /Đang gửi…/);
});

test("an answer: text with links, sources, follow-ups, disclaimer, feedback", () => {
    const html = messageHtml(answer());
    assert.match(html, /as-answered/);
    assert.match(html, /href="#m42-1"/);
    assert.match(html, /id="m42-1"/);
    assert.match(html, /data-ask="Hỏi tiếp nhé"/);
    assert.match(html, /Thông tin để tham khảo/);
    assert.match(html, /data-feedback="1"/);
    assert.doesNotMatch(html, /data-emergency/);
    assert.match(messageHtml(answer({ emergency: true })), /data-emergency/);
});

test("NOT_FOUND offers Hỏi-Đáp and the FAQ with the question", () => {
    const html = messageHtml(answer({ answerType: "NOT_FOUND", text: "Chưa tìm thấy.", citations: [] }),
        { question: "Gửi tiền về VN thế nào?" });
    assert.match(html, /href="\/qa\/ask\?title=G%E1%BB%ADi\+ti%E1%BB%81n/);
    assert.match(html, /href="\/qa\?tab=faq&amp;q=/);
    assert.match(html, /data-feedback/);
});

test("REFUSED, BUSY and ERROR: no feedback; BUSY/ERROR offer Hỏi lại for a text question", () => {
    const refused = messageHtml(answer({ answerType: "REFUSED", text: XSS }));
    noInjectedMarkup(refused);
    assert.doesNotMatch(refused, /data-feedback/);
    const busy = messageHtml(answer({ answerType: "BUSY", text: "Đang bận" }), { question: "Hỏi lại câu này" });
    assert.match(busy, /data-ask="Hỏi lại câu này"/);
    assert.doesNotMatch(busy, /data-feedback/);
    const docError = messageHtml(answer({ answerType: "ERROR", kind: "DOCUMENT", text: "Lỗi" }), { question: "" });
    assert.doesNotMatch(docError, /data-ask/);
    assert.match(docError, /chọn ảnh lần nữa/);
});

test("the assistant's own replies (greeting, asking to say more): no disclaimer, no 👍/👎, question chips kept", () => {
    const hello = answer({ text: "Chào bạn! Mình là Trợ lý Senpai.", citations: [],
        followUps: ["Làm mất thẻ cư trú thì phải làm gì?"] });
    assert.equal(ownAnswer(hello), true);
    const html = messageHtml(hello);
    assert.match(html, /as-answered/);
    assert.match(html, /data-ask="Làm mất thẻ cư trú thì phải làm gì\?"/);
    assert.doesNotMatch(html, /Thông tin để tham khảo|as-disclaimer/);
    assert.doesNotMatch(html, /data-feedback/);
    // An answer with sources, NOT_FOUND and a letter are not the assistant's own
    assert.equal(ownAnswer(answer()), false);
    assert.equal(ownAnswer(answer({ answerType: "NOT_FOUND", citations: [] })), false);
    assert.equal(ownAnswer(answer({ kind: "DOCUMENT", citations: [] })), false);
    assert.equal(ownAnswer(answer({ citations: null })), true);
});

test("an answer about a letter shows the document card", () => {
    const html = messageHtml(answer({ kind: "DOCUMENT", text: "Đây là thư về thuế.", citations: [],
        document: { docType: "Thuế", urgency: "LOW" } }));
    assert.match(html, /class="as-doc"/);
    assert.match(html, /badge ok/);
});

test("👍/👎 under answers to questions only, never under the reading of a letter", () => {
    const reading = { kind: "DOCUMENT", text: "Tóm tắt", citations: [], document: { docType: "Thuế", summary: "Tóm tắt" } };
    assert.doesNotMatch(messageHtml(answer(reading)), /data-feedback|as-feedback/);
    assert.doesNotMatch(messageHtml(answer({ ...reading, feedback: 1 })), /data-feedback/);      // a reloaded one
    assert.doesNotMatch(messageHtml(answer({ ...reading, answerType: "NOT_FOUND", document: null })), /data-feedback/);
    assert.match(messageHtml(answer()), /data-feedback="1"[\s\S]*data-feedback="-1"/);
    assert.match(messageHtml(answer({ feedback: -1 })), /data-feedback="-1"\s+aria-pressed="true"/);
    assert.match(messageHtml(answer({ answerType: "NOT_FOUND" })), /data-feedback/);
    assert.match(messageHtml(answer({ kind: undefined })), /data-feedback/);                 // kind left out: a question
});

test("the summary of a letter is shown once: the server's text is the summary the card already has", () => {
    const summary = "Bạn cần đóng thuế cư trú kỳ 1 trước ngày 30/6.";
    const html = messageHtml(answer({ kind: "DOCUMENT", text: summary, citations: [],
        document: { docType: "Thuế", summary, urgency: "HIGH" } }));
    assert.equal(html.split("Bạn cần đóng thuế cư trú").length - 1, 1, html);
    assert.doesNotMatch(html, /class="as-answer"/);
    // a card without a summary keeps the text in its place
    const bare = messageHtml(answer({ kind: "DOCUMENT", text: "Thư về bảo hiểm.", citations: [],
        document: { docType: "Bảo hiểm" } }));
    assert.equal(bare.split("Thư về bảo hiểm.").length - 1, 1, bare);
    assert.match(bare, /class="as-answer"/);
});

test("questionBefore finds the member's question an answer replies to", () => {
    const messages = [
        { role: "USER", kind: "TEXT", text: "Câu 1" }, { role: "ASSISTANT" },
        { role: "USER", kind: "DOCUMENT", text: "2 ảnh" }, { role: "ASSISTANT" }
    ];
    assert.equal(questionBefore(messages, 1), "Câu 1");
    assert.equal(questionBefore(messages, 3), "");
    assert.equal(questionBefore(messages, 0), "");
});

test("limits lines", () => {
    assert.equal(questionsLeftText({ questionsLeft: 12, questionsPerDay: 30 }), "Còn 12 câu hỏi hôm nay");
    assert.match(questionsLeftText({ questionsLeft: 0, questionsPerDay: 30 }), /hết 30 câu hỏi/);
    assert.equal(questionsLeftText({}), null);
    assert.equal(questionsLeftText(null), null);
    assert.equal(documentsLeftText({ documentsLeft: 2 }), "Còn 2 lần đọc giấy tờ hôm nay");
    assert.match(documentsLeftText({ documentsLeft: 0 }), /hết lượt/);
});

test("a FAQ source shows its question once: a heading equal to the title is left out", () => {
    assert.equal(otherHeading("Cần mang gì?", " cần mang gì? "), false);
    assert.equal(otherHeading("Đăng ký địa chỉ", "Cần mang gì"), true);
    assert.equal(otherHeading("Đăng ký địa chỉ", null), false);
    const faq = citationsHtml([{ n: 1, title: "Sau khi đến bao lâu phải đăng ký?", heading: "Sau khi đến bao lâu phải đăng ký?",
        sourceType: "FAQ", link: "/qa?tab=faq&id=3" }]);
    assert.ok(!faq.includes("as-src-heading"));
    const guide = citationsHtml([{ n: 1, title: "Thẻ cư trú", heading: "4. Đăng ký địa chỉ", sourceType: "GUIDE",
        link: "/guides/2" }]);
    assert.ok(guide.includes("› 4. Đăng ký địa chỉ"));
});

// ------------------------------------------------------------------ questions about a letter (c=177, 17/12/2026)

test("the reading's translation is headed Bản dịch, not a summary", () => {
    const html = documentHtml({ docType: "Thiệp chúc Tết", translation: "Chúc mừng năm mới." }, "m3");
    assert.match(html, /translate<\/span>Bản dịch<\/h4>/);
    assert.ok(!html.includes("Bản dịch tóm tắt"));
});

test("an answer citing the letter: its source without a link, the machine-translation disclaimer", () => {
    const letter = { n: 1, title: "Giấy tờ bạn đã gửi", heading: "Thiệp chúc Tết (年賀状)", sourceType: "LETTER",
        link: null, sourceUrl: null };
    const html = messageHtml(answer({ text: "Bản dịch đầy đủ: Chúc mừng năm mới. [1]", citations: [letter] }));
    assert.match(html, /<span class="as-src-title">Giấy tờ bạn đã gửi<\/span>/);
    assert.match(html, /› Thiệp chúc Tết \(年賀状\)/);
    assert.match(html, /mail<\/span>Giấy tờ bạn gửi/);
    assert.match(html, /Bản dịch máy, chỉ để tham khảo/);
    assert.ok(!html.includes("thủ tục có thể khác tùy địa phương"));
    assert.match(html, /data-feedback/);
    // with a guide as well, both disclaimers
    const both = messageHtml(answer({ text: "Nộp ở konbini [1][2]", citations: [letter, { ...CITES[0], n: 2 }] }));
    assert.match(both, /Bản dịch máy/);
    assert.match(both, /thủ tục có thể khác tùy địa phương/);
});

test("a number of the Khẩn cấp list as source: the list's page and the official page it was read on", () => {
    const embassy = { n: 1, title: "Đại sứ quán Việt Nam tại Nhật Bản (Tokyo)", heading: null, sourceType: "CONTACT",
        link: "/emergency", sourceUrl: "https://vnembassy-jp.org/vi" };
    const html = messageHtml(answer({ text: "Số liên hệ:\n- Đại sứ quán: 03-3466-3311. [1]", citations: [embassy] }));
    assert.match(html, /<a class="as-src-title" href="\/emergency">Đại sứ quán Việt Nam tại Nhật Bản \(Tokyo\)<\/a>/);
    assert.match(html, /contact_phone<\/span>Danh bạ Khẩn cấp/);
    assert.match(html, /href="https:\/\/vnembassy-jp\.org\/vi" target="_blank"/);
    assert.match(html, /03-3466-3311/);
    assert.match(html, /data-feedback/);
});

test("NOT_FOUND after a letter offers neither the community nor the FAQ", () => {
    const html = messageHtml(answer({ answerType: "NOT_FOUND", text: "Ảnh giấy tờ không được lưu lại…", citations: [] }),
        { question: "Đầy đủ ra", afterLetter: true });
    assert.ok(!html.includes("/qa/ask"));
    assert.ok(!html.includes("tab=faq"));
    assert.match(html, /Ảnh giấy tờ không được lưu lại/);
    assert.match(html, /data-feedback/);
});

test("letterBefore: only an ANSWERED reading earlier in the conversation counts", () => {
    const messages = [
        { role: "USER", kind: "TEXT", text: "Câu 1" }, { role: "ASSISTANT", kind: "TEXT", answerType: "ANSWERED" },
        { role: "USER", kind: "DOCUMENT", text: "1 ảnh" }, { role: "ASSISTANT", kind: "DOCUMENT", answerType: "BUSY" },
        { role: "USER", kind: "DOCUMENT", text: "1 ảnh" }, { role: "ASSISTANT", kind: "DOCUMENT", answerType: "ANSWERED" },
        { role: "USER", kind: "TEXT", text: "Đầy đủ ra" }, { role: "ASSISTANT", kind: "TEXT", answerType: "NOT_FOUND" }
    ];
    assert.equal(letterBefore(messages, 1), false);
    assert.equal(letterBefore(messages, 4), false);
    assert.equal(letterBefore(messages, 5), false);
    assert.equal(letterBefore(messages, 7), true);
    assert.equal(letterBefore(messages, 99), true);
    assert.equal(letterBefore([], 0), false);
});
