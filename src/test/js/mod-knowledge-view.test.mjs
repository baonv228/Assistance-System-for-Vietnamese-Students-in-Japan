// Tests of what the Moderators' "Kho tri thức Trợ lý" draws (assets/js/lib/mod-knowledge-view.js): the field rules of
// a MANUAL document (worded as the server words them), the link to "Quản lý FAQ" with the question filled in, the
// document, passage, search hit, preview and gap cards (everything from the server escaped, only http(s) sources and
// /moderator/ pages become links, never a member-site link on a staff page). Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    answerTypeBadge, checkDocument, count, decimal, documentHtml, FAQ_QUESTION_MAX, faqPrefillHref, gapHtml, hitHtml,
    isWebAddress, LIMITS, oneLine, pagerHtml, passageHtml, passagesText, percent, previewHtml, ranksText, sourceBadge,
    staffCitations, textLength, verdictHtml
} from "../../main/resources/static/assets/js/lib/mod-knowledge-view.js";

const EVIL = `<img src=x onerror="alert(1)">'&`;
const okDoc = { title: "Thủ tục chuyển nhà", sourceUrl: "https://www.city.example.jp/a", body: "x".repeat(50) };

test("numbers are written the Vietnamese way, a missing one as a dash", () => {
    assert.equal(percent(0.7312), "73%");
    assert.equal(percent(1), "100%");
    assert.equal(percent(null), "—");
    assert.equal(percent("abc"), "—");
    assert.equal(decimal(0.8149), "0,81");
    assert.equal(decimal(0.01639, 4), "0,0164");
    assert.equal(decimal(undefined), "—");
    assert.equal(count(12345), "12.345");
    assert.equal(count(null), "0");
});

test("lengths are counted as the server counts them", () => {
    assert.equal(textLength("  ệ😀a \n"), 3);          // code points, spaces at both ends dropped
    assert.equal(textLength(null), 0);
    assert.equal(oneLine("  a \n\t b  "), "a b");
});

test("only absolute http(s) addresses with a host are sources", () => {
    for (const ok of ["https://www.moj.go.jp/isa/", "http://example.jp", "HTTPS://EXAMPLE.JP/a?b=1#c"]) {
        assert.equal(isWebAddress(ok), true, ok);
    }
    for (const bad of ["", "www.moj.go.jp", "ftp://example.jp/a", "javascript:alert(1)", "https://exa mple.jp",
        "/guides/1", "https://", "mailto:a@b.jp", "https://a.jp/\u0007"]) {
        assert.equal(isWebAddress(bad), false, bad);
    }
});

test("every field of a MANUAL document is checked at once, with the server's wording", () => {
    assert.deepEqual(checkDocument(okDoc), {});
    assert.deepEqual(checkDocument({}), {
        title: "Hãy nhập tiêu đề tài liệu.",
        sourceUrl: "Hãy nhập trang nguồn chính thức của tài liệu.",
        body: "Hãy nhập nội dung tài liệu."
    });
    const wrong = checkDocument({ title: "T".repeat(301), sourceUrl: "ftp://a.jp/x", body: "  " + "y".repeat(49) + "\n " });
    assert.equal(wrong.title, "Tiêu đề tối đa 300 ký tự.");
    assert.equal(wrong.sourceUrl,
        "Đường dẫn không hợp lệ. Hãy dán nguyên địa chỉ của trang, bắt đầu bằng https:// hoặc http://.");
    assert.equal(wrong.body, "Nội dung cần ít nhất 50 ký tự.");
    const long = checkDocument({ title: "Đ".repeat(300), sourceUrl: "https://a.jp/" + "a".repeat(1990), body: "z".repeat(50001) });
    assert.equal(long.title, undefined);                // exactly 300 is fine
    assert.equal(long.sourceUrl, "Đường dẫn tối đa 2.000 ký tự.");
    assert.equal(long.body, "Nội dung tối đa 50.000 ký tự.");
    assert.deepEqual(checkDocument({ ...okDoc, body: "ệ".repeat(50) }), {});      // 50 code points
    // the server's own limits win
    assert.equal(checkDocument({ ...okDoc, title: "abcd" }, { ...LIMITS, titleMax: 3 }).title, "Tiêu đề tối đa 3 ký tự.");
});

test("'Tạo FAQ từ câu này' opens Quản lý FAQ with the question, cut to what an FAQ holds", () => {
    const href = faqPrefillHref("  Gia hạn visa ở đâu?\n& 100% <b>  ");
    assert.ok(href.startsWith("/moderator/faqs?"));
    const params = new URL(href, "https://senpaioi.com").searchParams;
    assert.equal(params.get("new"), "1");
    assert.equal(params.get("question"), "Gia hạn visa ở đâu? & 100% <b>");
    const long = new URL(faqPrefillHref("ệ".repeat(400) + "😀"), "https://senpaioi.com").searchParams.get("question");
    assert.equal([...long].length, FAQ_QUESTION_MAX);
});

test("a document card escapes the server's text and links only /moderator/ pages and http(s) sources", () => {
    const html = documentHtml({
        id: 7, sourceType: "MANUAL", title: EVIL, status: "ACTIVE", editable: true, chunks: 3, indexed: 3, embedded: 2,
        bodyLength: 1234, updatedBy: EVIL, sourceUrl: "javascript:alert(1)", updatedAt: "2026-12-08T01:00:00Z"
    });
    assert.ok(!html.includes("<img"));
    assert.ok(html.includes("&lt;img src=x onerror=&quot;alert(1)&quot;&gt;&#39;&amp;") || html.includes("&lt;img"));
    assert.ok(!html.includes("javascript:"));
    assert.ok(html.includes('data-act="edit" data-id="7"'));
    assert.ok(html.includes('data-act="hide"'));
    assert.ok(html.includes('data-act="delete"'));
    assert.ok(html.includes("1.234 ký tự"));
    assert.ok(html.includes("3 đoạn · 3 trong chỉ mục · 2 có vector"));

    const hidden = documentHtml({ id: 8, sourceType: "MANUAL", title: "A", status: "HIDDEN", editable: true });
    assert.ok(hidden.includes('data-act="show"'));
    assert.ok(hidden.includes("Đang ẩn"));

    const mirror = documentHtml({ id: 9, sourceType: "FAQ", title: "B", status: "ACTIVE", editable: false,
        manageHref: "/moderator/faqs", sourceUrl: "https://www.moj.go.jp/x" });
    assert.ok(!mirror.includes('data-act="edit"'));
    assert.ok(!mirror.includes('data-act="delete"'));
    assert.ok(mirror.includes('href="/moderator/faqs"'));
    assert.ok(mirror.includes("Sửa ở trang Câu hỏi thường gặp"));
    assert.ok(mirror.includes('href="https://www.moj.go.jp/x"'));
    assert.ok(mirror.includes('rel="noopener noreferrer"'));
    for (const manageHref of ["https://evil.example/", "//evil.example", "/moderator/faqs?x=1", "/admin"]) {
        const odd = documentHtml({ id: 10, sourceType: "GUIDE", title: "C", editable: false, manageHref });
        assert.ok(!odd.includes(`href="${manageHref}"`), manageHref);
    }
});

test("passages and their index state", () => {
    assert.equal(passagesText({ chunks: 4, indexed: 4, embedded: 0, status: "ACTIVE" }), "4 đoạn · 4 trong chỉ mục · 0 có vector");
    assert.equal(passagesText({ chunks: 4, status: "HIDDEN" }), "4 đoạn");
    const p = passageHtml({ chunkNo: 0, heading: EVIL, content: EVIL, length: 1200, indexed: true, embedded: false });
    assert.ok(!p.includes("<img"));
    assert.ok(p.includes("Trong chỉ mục"));
    assert.ok(p.includes("Chưa có vector"));
    assert.ok(p.includes("1.200 ký tự"));
    assert.ok(passageHtml({ chunkNo: 2, indexed: false }).includes("Chưa vào chỉ mục"));
    assert.ok(passageHtml({ chunkNo: 2, indexed: true }, true).includes("Tài liệu đang ẩn"));
    assert.ok(passageHtml({ chunkNo: 2 }).includes("Không có tiêu đề"));
});

test("a search hit shows its measures and ranks, escaped", () => {
    assert.equal(ranksText({ vectorRank: 1, keywordRank: 3 }), "Vector #1 · Từ khóa #3");
    assert.equal(ranksText({ vectorRank: null, keywordRank: 2 }), "Vector — · Từ khóa #2");
    assert.equal(ranksText(null), "Vector — · Từ khóa —");
    const html = hitHtml({ rank: 1, documentId: 42, sourceType: "GUIDE", title: EVIL, heading: EVIL, excerpt: EVIL,
        sourceUrl: "https://www.moj.go.jp/a", score: 0.032787, cosine: 0.4567, coverage: 0.8, vectorRank: 1,
        keywordRank: 1, phrase: true });
    assert.ok(!html.includes("<img"));
    assert.ok(html.includes('data-doc="42"'));
    assert.ok(html.includes("Điểm 0,0328"));
    assert.ok(html.includes("Cosine 0,46"));
    assert.ok(html.includes("Từ khóa 80% · có cụm từ"));
    assert.ok(html.includes('href="https://www.moj.go.jp/a"'));
    const noVector = hitHtml({ rank: 2, documentId: "1 onmouseover=x", cosine: null, sourceUrl: "/guides/3" });
    assert.ok(noVector.includes("Cosine —"));
    assert.ok(noVector.includes('data-doc="NaN"'));     // never the raw value inside the attribute
    assert.ok(!noVector.includes('href="/guides/3"'));   // member pages are not linked from a staff page
});

test("the verdict says whether the assistant would answer, and why", () => {
    const result = { confident: true, mode: "HYBRID", bestCosine: 0.52, bestCoverage: 0.9, latencyMs: 1234,
        thresholds: { minVectorScore: 0.4, minKeywordCoverage: 0.6 } };
    const yes = verdictHtml(result);
    assert.ok(yes.includes("Trợ lý sẽ trả lời từ các đoạn này."));
    assert.ok(yes.includes("Cosine cao nhất 0,52 (cần 0,40)"));
    assert.ok(yes.includes("90% (cần 60%)"));
    assert.ok(yes.includes("Vector + từ khóa"));
    assert.ok(yes.includes("1.234 ms"));
    const no = verdictHtml({ ...result, confident: false, mode: EVIL });
    assert.ok(no.includes("Trợ lý sẽ nói chưa tìm thấy thông tin."));
    assert.ok(!no.includes("<img"));
});

test("the preview answer keeps official sources and drops member-site links", () => {
    const citations = [
        { n: 1, title: "Đăng ký địa chỉ", heading: "Nộp hồ sơ", sourceType: "GUIDE", link: "/guides/3", sourceUrl: "https://www.city.example.jp/a" },
        { n: 2, title: "Visa", sourceType: "MANUAL", link: "https://www.moj.go.jp/b", sourceUrl: null }
    ];
    assert.deepEqual(staffCitations(citations).map((c) => c.link), [null, "https://www.moj.go.jp/b"]);
    assert.deepEqual(staffCitations(null), []);
    const html = previewHtml({ answerType: "ANSWERED", text: "Nộp tại văn phòng quận [1]. Xem thêm [2].", citations,
        followUps: ["Cần giấy tờ gì?", EVIL, "", 42], emergency: true });
    assert.ok(!html.includes('href="/guides/3"'));
    assert.ok(html.includes('href="https://www.city.example.jp/a"'));
    assert.ok(html.includes('href="https://www.moj.go.jp/b"'));
    assert.ok(html.includes('id="pv-1"'));
    assert.ok(html.includes("Kèm số khẩn cấp"));
    assert.ok(html.includes('data-try="Cần giấy tờ gì?"'));
    assert.ok(!html.includes("<img"));
    assert.equal((html.match(/data-try=/g) || []).length, 2);
    assert.ok(previewHtml({ answerType: "ANSWERED", text: "a [1]", citations }, { aiAnswers: false })
        .includes("Chưa có khóa AI"));
    const notFound = previewHtml({ answerType: "NOT_FOUND", text: "Mình chưa tìm thấy.", citations });
    assert.ok(notFound.includes("Không tìm thấy"));
    assert.ok(!notFound.includes("as-sources"));
    assert.equal(previewHtml(null), "");
});

test("a gap card: question, answer type, sources, buttons, never who asked", () => {
    const html = gapHtml({ messageId: 55, question: EVIL, answerType: "ANSWERED", feedback: -1, excerpt: EVIL,
        citedTitles: ["Thẻ cư trú", EVIL], createdAt: "2026-12-08T01:00:00Z", reviewed: false });
    assert.ok(!html.includes("<img"));
    assert.ok(html.includes("Thành viên chê"));
    assert.ok(html.includes('data-act="review" data-id="55"') || /data-act="review"\s+data-id="55"/.test(html));
    assert.ok(html.includes('data-act="try" data-id="55"'));
    assert.ok(html.includes("Tạo FAQ từ câu này"));
    assert.ok(html.includes('href="/moderator/faqs?new=1&amp;question='));
    assert.ok(html.includes("Nguồn đã dẫn: Thẻ cư trú; &lt;img"));
    const done = gapHtml({ messageId: 56, question: "Gia hạn visa", answerType: "NOT_FOUND", reviewed: true });
    assert.ok(done.includes("Đã xử lý"));
    assert.ok(/data-act="unreview"/.test(done));
    assert.ok(done.includes("Không tìm thấy"));
    const gone = gapHtml({ messageId: 57, question: null, answerType: "NOT_FOUND" });
    assert.ok(gone.includes("Câu hỏi không còn lưu."));
    assert.ok(!gone.includes("Tạo FAQ từ câu này"));
    assert.ok(!gone.includes('data-act="try"'));
});

test("badges fall back safely", () => {
    assert.ok(sourceBadge("FAQ").includes("Câu hỏi thường gặp"));
    assert.ok(sourceBadge(EVIL).includes("Tài liệu của Moderator"));
    assert.ok(answerTypeBadge("REFUSED").includes("Từ chối trả lời"));
    assert.ok(!answerTypeBadge(EVIL).includes("<img"));
});

test("the pager shows only when there is more than one page", () => {
    assert.equal(pagerHtml({ page: 0, size: 20, total: 20 }), "");
    const first = pagerHtml({ page: 0, size: 20, total: 45 });
    assert.ok(first.includes("Trang 1/3"));
    assert.ok(/data-page="-1"\s+disabled/.test(first));
    const last = pagerHtml({ page: 2, size: 20, total: 45 });
    assert.ok(/data-page="3"\s+disabled/.test(last));
    // a page past the end (kept by the server within 0–199) still offers the way back
    const past = pagerHtml({ page: 199, size: 20, total: 3 });
    assert.ok(past.includes("Trang 200/200"));
    assert.ok(!/data-page="198"\s+disabled/.test(past));
    assert.ok(pagerHtml({ page: 0, size: 20, total: 45 }, EVIL).includes('aria-label="&lt;img'));
});

test("a search hit of a FAQ entry shows its question once", () => {
    const same = hitHtml({ rank: 1, documentId: 3, sourceType: "FAQ", title: "Cần mang gì?", heading: "Cần mang gì?",
        excerpt: "…" });
    assert.ok(!same.includes(" › "));
    const other = hitHtml({ rank: 1, documentId: 2, sourceType: "GUIDE", title: "Thẻ cư trú", heading: "Đăng ký",
        excerpt: "…" });
    assert.ok(other.includes(" › Đăng ký"));
});
