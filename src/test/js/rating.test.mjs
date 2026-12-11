// Tests of "Đánh giá từ cộng đồng" as the pages draw it (assets/js/lib/rating.js) and of the cards' corner score
// (assets/js/lib/feed-card.js). The server decides when the average shows; these check what each state looks like,
// that nothing reads as a verification (RT-01), the three sets of star labels (RT-11), that questions are not rated
// (RT-05) and the one-request-per-item gate of the post page (RT-03).
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

// ??=: "node --test src/test/js/" may run the files in one process, and other files set their own page
globalThis.location ??= { pathname: "/blog/7", search: "", origin: "https://senpaioi.test" };

const rating = await import("../../main/resources/static/assets/js/lib/rating.js");
const {
    ANSWER_STAR_LABELS, COMMENT_STAR_LABELS, POST_STAR_LABELS, STAR_LABEL_SETS, commentRatingPicker, commentRatingStat,
    commentTarget, createLatestGate, formatAverage, levelText, rateTitle, ratingChip, ratingPanel, ratingScore, starHint, starInput,
    starsMeter
} = rating;
const { feedCard } = await import("../../main/resources/static/assets/js/lib/feed-card.js");

const shown = (extra = {}) => ({ average: 4.3, count: 12, level: "HIGH", needed: 0, mine: null,
    distribution: [0, 1, 1, 4, 6], ...extra });
const waiting = (extra = {}) => ({ average: null, count: 2, level: null, needed: 1, mine: null, distribution: null, ...extra });
const none = { average: null, count: 0, level: null, needed: 3, mine: null, distribution: null };

const count = (html, pattern) => (html.match(pattern) || []).length;

const DISCLAIMER = "Điểm phản ánh đánh giá của các thành viên, không phải kết quả xác minh thông tin.";
const LOW_TEXT = "Nội dung này nhận được đánh giá thấp từ cộng đồng. Bạn nên đối chiếu với các nguồn thông tin chính thức trước khi áp dụng.";
const REPORT = "Thông tin sai nghiêm trọng? Báo cáo để Moderator xem xét.";

test("averages use one decimal with a Vietnamese comma", () => {
    assert.equal(formatAverage(4.3), "4,3");
    assert.equal(formatAverage(4), "4,0");
    assert.equal(formatAverage(2.25), "2,3");
});

test("the meter fills to the average and hides from screen readers", () => {
    assert.match(starsMeter(4.3), /width:86%/);
    assert.match(starsMeter(0), /width:0%/);
    assert.match(starsMeter(7), /width:100%/);
    assert.match(starsMeter(4.3), /aria-hidden="true"/);
});

test("a comment shows the chip only once the average shows, worded as the community's rating", () => {
    assert.equal(ratingChip(waiting()), "");
    assert.equal(ratingChip(none), "");
    assert.equal(ratingChip(null), "");
    const chip = ratingChip(shown());
    assert.match(chip, /<b aria-hidden="true">4,3<\/b>/);         // read once, as the sentence below
    assert.match(chip, /\(12\)/);
    assert.match(chip, /title="Cộng đồng đánh giá 4,3\/5 từ 12 lượt"/);
    assert.match(chip, /<span class="sr-only">Cộng đồng đánh giá 4,3\/5 từ 12 lượt<\/span>/);
    assert.match(chip, /rating-chip high/);
    assert.equal(ratingChip.length, 1, "no second (question) parameter any more");
});

test("levels say what the community thinks, the same for every kind of content", () => {
    assert.equal(levelText(shown()), "Cộng đồng đánh giá cao");
    assert.equal(levelText(shown({ level: "MEDIUM" })), "Cộng đồng đánh giá trung bình");
    assert.equal(levelText(shown({ level: "LOW" })), "Cộng đồng đánh giá thấp");
    assert.equal(levelText(waiting()), "");
    assert.equal(levelText(null), "");
});

test("three sets of star labels: post, answer, comment or reply", () => {
    assert.deepEqual([...POST_STAR_LABELS], [
        "Kém: có dấu hiệu sai lệch hoặc gây hiểu lầm",
        "Chưa tốt: thiếu hoặc nhiều điểm chưa chính xác",
        "Trung bình: có giá trị nhưng cần kiểm chứng thêm",
        "Tốt: chất lượng tốt, còn vài điểm cần bổ sung",
        "Rất tốt: đầy đủ, rõ ràng, có cơ sở đáng tin"
    ]);
    assert.deepEqual([...ANSWER_STAR_LABELS], [
        "Sai hoặc không trả lời đúng câu hỏi",
        "Thiếu, nhiều điểm chưa đúng",
        "Giúp được một phần, cần kiểm chứng",
        "Đúng và hữu ích",
        "Đúng, đầy đủ, có nguồn"
    ]);
    assert.deepEqual([...COMMENT_STAR_LABELS], [
        "Sai hoặc gây hiểu lầm",
        "Ít giá trị thông tin",
        "Có ích một phần",
        "Bổ sung hữu ích",
        "Bổ sung rất giá trị, có cơ sở"
    ]);
    assert.deepEqual(Object.keys(STAR_LABEL_SETS).sort(), ["answer", "comment", "post"]);
    assert.equal(STAR_LABEL_SETS.post, POST_STAR_LABELS);
    assert.equal(STAR_LABEL_SETS.answer, ANSWER_STAR_LABELS);
    assert.equal(STAR_LABEL_SETS.comment, COMMENT_STAR_LABELS);
});

test("no question variant is left in the library", () => {
    for (const name of ["QUESTION_STAR_LABELS", "STAR_LABELS"]) assert.equal(rating[name], undefined, name);
    const everything = [
        ratingPanel(shown({ level: "LOW", mine: 1 }), { viewer: "member", reportAct: "report-post" }),
        ratingPanel(none, { viewer: "guest" }),
        ratingPanel(waiting(), { viewer: "own" }),
        ...["answer", "comment", "reply"].map((target) => commentRatingPicker(shown({ mine: 2 }), { target, reportAct: "r" })),
        ratingChip(shown())
    ].join("\n");
    assert.doesNotMatch(everything, /câu hỏi này|Bị đánh giá thấp|data-labels="question"|tin cậy|verified_user/i);
});

test("which target and tooltip a comment gets", () => {
    assert.equal(commentTarget(true, 0), "answer");
    assert.equal(commentTarget(false, 0), "comment");
    assert.equal(commentTarget(true, 1), "reply");
    assert.equal(commentTarget(false, 4), "reply");
    assert.equal(rateTitle("answer"), "Đánh giá câu trả lời này");
    assert.equal(rateTitle("reply"), "Đánh giá phản hồi này");
    assert.equal(rateTitle("comment"), "Đánh giá bình luận này");
});

test("five star buttons light up to the chosen one and say what each means", () => {
    const html = starInput(4, { act: "rate-post" });
    assert.equal(count(html, /class="star-btn/g), 5);
    assert.equal(count(html, /class="star-btn on"/g), 4);
    assert.equal(count(html, /aria-pressed="true"/g), 1);
    assert.match(html, /data-stars="4"[\s\S]*aria-pressed="true"[\s\S]*4 sao: Tốt: chất lượng tốt, còn vài điểm cần bổ sung/);
    assert.equal(count(starInput(null, { act: "x" }), /class="star-btn on"/g), 0);
    assert.doesNotMatch(html, /disabled|aria-busy/);
    assert.equal(starHint(1), "1 sao · Kém: có dấu hiệu sai lệch hoặc gây hiểu lầm");
    assert.equal(starHint(5, ANSWER_STAR_LABELS), "5 sao · Đúng, đầy đủ, có nguồn");
    assert.equal(starHint(2, COMMENT_STAR_LABELS), "2 sao · Ít giá trị thông tin");
    assert.equal(starHint(0, POST_STAR_LABELS, "Chọn"), "Chọn");
});

test("while a request runs, every star is aria-disabled (still focusable) and the group is busy", () => {
    const html = starInput(3, { act: "rate-post", busy: true });
    assert.equal(count(html, / aria-disabled="true">/g), 5);
    assert.doesNotMatch(html, /\sdisabled[\s>]/, "never the disabled attribute: the pressed star keeps the focus");
    assert.match(html, /role="group"[^>]*aria-busy="true"/);
    const panel = ratingPanel(shown({ mine: 3 }), { viewer: "member", busy: true });
    assert.equal(count(panel, /class="star-btn[^"]*"[^>]* aria-disabled="true">/g), 5);
    assert.match(panel, /data-act="unrate-post" aria-disabled="true"/);
    assert.match(panel, /class="rating-mine star-box busy"/);
    assert.doesNotMatch(panel, /\sdisabled[\s>]/);
    const picker = commentRatingPicker(shown({ mine: 4 }), { busy: true });
    assert.equal(count(picker, / aria-disabled="true">/g), 6);        // five stars + "Bỏ đánh giá"
    assert.match(picker, /class="comment-rate star-box busy"/);
    assert.doesNotMatch(picker, /data-act="close-rate" aria-disabled/); // "Đóng" still closes the row
    assert.doesNotMatch(picker, /\sdisabled[\s>]/);
    assert.doesNotMatch(ratingPanel(shown({ mine: 3 }), { viewer: "member" }), /disabled|aria-busy|star-box busy/);
});

test("the post block: title, disclaimer, average, bars and the member's stars", () => {
    const html = ratingPanel(shown({ mine: 5 }), { viewer: "member" });
    assert.match(html, /<h2 id="rating-title"><span class="ic " aria-hidden="true">groups<\/span>Đánh giá từ cộng đồng<\/h2>/);
    assert.ok(html.includes(DISCLAIMER));
    assert.ok(html.indexOf(DISCLAIMER) > html.indexOf("rating-title"), "the disclaimer is under the title");
    assert.match(html, /class="rating-avg">4,3</);
    assert.match(html, /12 lượt đánh giá/);
    assert.match(html, /Cộng đồng đánh giá cao/);
    assert.equal(count(html, /<li>/g), 5);
    assert.match(html, /width:50%/);                                   // 6 of 12 gave five stars
    assert.match(html, /data-act="rate-post"/);
    assert.match(html, /data-labels="post"/);
    assert.match(html, /Bạn đã chấm 5 sao · Rất tốt: đầy đủ, rõ ràng, có cơ sở đáng tin/);
    assert.match(html, /data-act="unrate-post"/);
    assert.doesNotMatch(html, /rating-warn/);
    assert.doesNotMatch(html, /rating-report/);
});

test("the disclaimer is there in every state and for every viewer", () => {
    for (const r of [shown(), waiting(), none, null]) {
        for (const viewer of ["member", "own", "guest", "staff", "closed"]) {
            assert.ok(ratingPanel(r, { viewer }).includes(DISCLAIMER), `${viewer} ${JSON.stringify(r)}`);
        }
    }
});

test("a low average gets the neutral warning, other levels none", () => {
    const html = ratingPanel(shown({ average: 2.1, level: "LOW" }), { viewer: "guest" });
    assert.match(html, /rating-warn/);
    assert.ok(html.includes(LOW_TEXT));
    assert.match(html, /Cộng đồng đánh giá thấp/);
    assert.doesNotMatch(html, /chưa chính xác\. Hãy kiểm tra/);
    assert.doesNotMatch(ratingPanel(shown({ average: 3.4, level: "MEDIUM" }), { viewer: "guest" }), /rating-warn/);
    assert.doesNotMatch(ratingPanel(waiting(), { viewer: "guest" }), /rating-warn/);
    // comments never carry the warning
    assert.doesNotMatch(commentRatingPicker(shown({ average: 1.5, level: "LOW" })), /rating-warn/);
});

test("before enough ratings the block says how many are missing, with no average or bars", () => {
    const html = ratingPanel(waiting(), { viewer: "member" });
    assert.match(html, /Đã có 2 lượt đánh giá\. Cần thêm 1 lượt nữa/);
    assert.doesNotMatch(html, /rating-avg/);
    assert.doesNotMatch(html, /rating-bars/);
    assert.match(ratingPanel(none, { viewer: "member" }), /Chưa có ai đánh giá bài viết này/);
});

test("who sees which part of the block", () => {
    const guest = ratingPanel(shown(), { viewer: "guest", loginHref: "/login?next=%2Fblog%2F7" });
    assert.match(guest, /href="\/login\?next=%2Fblog%2F7"/);
    assert.match(guest, /Bạn đánh giá chất lượng thông tin của bài viết này thế nào\?/);
    assert.doesNotMatch(guest, /star-btn/);
    const own = ratingPanel(shown(), { viewer: "own" });
    assert.match(own, /Bạn không tự đánh giá bài viết của mình/);
    assert.doesNotMatch(own, /star-btn/);
    assert.doesNotMatch(ratingPanel(shown(), { viewer: "staff" }), /star-btn|Đăng nhập/);
    assert.match(ratingPanel(none, { viewer: "member" }), /<p class="rating-ask">Bạn đánh giá chất lượng thông tin của bài viết này thế nào\?<\/p>/);
    assert.match(ratingPanel(shown({ mine: 4 }), { viewer: "member" }), /<p class="rating-ask">Đánh giá của bạn<\/p>/);
    // the sign-in link is escaped
    assert.match(ratingPanel(none, { viewer: "guest", loginHref: '/login?next="x"' }), /href="\/login\?next=&quot;x&quot;"/);
});

test("after 1 or 2 stars a member is pointed to the report dialog, never the author, a guest or staff", () => {
    for (const mine of [1, 2]) {
        const html = ratingPanel(shown({ mine }), { viewer: "member", reportAct: "report-post" });
        assert.ok(html.includes(REPORT), `mine ${mine}`);
        assert.match(html, /<button class="btn sm" type="button" data-act="report-post">[\s\S]*Báo cáo<span class="sr-only"> bài viết này<\/span><\/button>/);
    }
    for (const mine of [null, 3, 4, 5]) {
        assert.doesNotMatch(ratingPanel(shown({ mine }), { viewer: "member", reportAct: "report-post" }), /rating-report/);
    }
    for (const viewer of ["own", "guest", "staff", "closed"]) {
        assert.doesNotMatch(ratingPanel(shown({ mine: 1 }), { viewer, reportAct: "report-post" }), /rating-report/, viewer);
    }
    // a page without a report action of its own gets no hint
    assert.doesNotMatch(ratingPanel(shown({ mine: 1 }), { viewer: "member" }), /rating-report/);
    // comments: the same hint opens the comment's report action
    const picker = commentRatingPicker(waiting({ mine: 2 }), { target: "reply", reportAct: "report-comment" });
    assert.ok(picker.includes(REPORT));
    assert.match(picker, /data-act="report-comment">[\s\S]*Báo cáo<span class="sr-only"> phản hồi này<\/span>/);
    assert.doesNotMatch(commentRatingPicker(waiting({ mine: 3 }), { reportAct: "report-comment" }), /rating-report/);
    assert.doesNotMatch(commentRatingPicker(waiting({ mine: 1 })), /rating-report/);
});

test("a comment shows its average, or how many rated before it shows", () => {
    assert.equal(commentRatingStat(none), "");
    assert.equal(commentRatingStat(null), "");
    assert.match(commentRatingStat(shown()), />4,3<\/b>/);
    assert.match(commentRatingStat(shown()), /Cộng đồng đánh giá 4,3\/5 từ 12 lượt/);
    const pending = commentRatingStat(waiting());
    assert.match(pending, /2 lượt/);
    assert.match(pending, /Cần thêm 1 lượt/);
});

test("the row of stars under an answer, a comment and a reply uses its own labels and words", () => {
    const answer = commentRatingPicker(waiting({ mine: 3 }), { target: "answer" });
    assert.match(answer, /data-labels="answer"/);
    assert.match(answer, /Bạn đánh giá chất lượng câu trả lời này thế nào\?/);
    assert.match(answer, /aria-label="Chấm điểm câu trả lời này"/);
    assert.match(answer, /Bạn đã chấm 3 sao · Giúp được một phần, cần kiểm chứng/);
    assert.match(answer, /3 sao: Giúp được một phần, cần kiểm chứng/);
    assert.match(answer, /data-act="rate-comment"/);
    assert.match(answer, /data-act="unrate-comment"/);

    const comment = commentRatingPicker(waiting({ mine: 4 }), { target: "comment" });
    assert.match(comment, /data-labels="comment"/);
    assert.match(comment, /Bạn đánh giá giá trị đóng góp của bình luận này thế nào\?/);
    assert.match(comment, /Bạn đã chấm 4 sao · Bổ sung hữu ích/);

    const reply = commentRatingPicker(none, { target: "reply" });
    assert.match(reply, /data-labels="comment"/);
    assert.match(reply, /Bạn đánh giá giá trị đóng góp của phản hồi này thế nào\?/);
    assert.match(reply, /aria-label="Chấm điểm phản hồi này"/);
    assert.match(reply, /1 sao: Sai hoặc gây hiểu lầm/);
    assert.doesNotMatch(reply, /unrate-comment/);

    // the default is a comment's
    assert.match(commentRatingPicker(none), /data-labels="comment"[\s\S]*bình luận này/);
});

test("the gate keeps only the newest request of each item", () => {
    const gate = createLatestGate();
    assert.equal(gate.busy("post"), false);
    const first = gate.begin("post");
    assert.equal(gate.busy("post"), true);
    assert.equal(gate.isLatest("post", first), true);
    const second = gate.begin("post");
    assert.ok(second > first, "tokens grow");
    assert.equal(gate.isLatest("post", first), false);
    assert.equal(gate.isLatest("post", second), true);
    // the older answer is dropped and the item stays busy while the newest runs
    assert.equal(gate.end("post", first), false);
    assert.equal(gate.busy("post"), true);
    assert.equal(gate.end("post", second), true);
    assert.equal(gate.busy("post"), false);
    // ending twice, or a token of another key, changes nothing
    assert.equal(gate.end("post", second), true);
    assert.equal(gate.busy("post"), false);
    assert.equal(gate.isLatest("post", 999), false);
    assert.equal(gate.isLatest("never", 1), false);
});

test("items of the gate never wait on each other", () => {
    const gate = createLatestGate();
    const post = gate.begin("post");
    const a = gate.begin("comment:1");
    const b = gate.begin("comment:2");
    assert.equal(gate.busy("post") && gate.busy("comment:1") && gate.busy("comment:2"), true);
    assert.equal(gate.isLatest("post", post), true);
    assert.equal(gate.isLatest("comment:2", a), false, "a token belongs to its own key");
    assert.equal(gate.end("comment:1", a), true);
    assert.equal(gate.busy("comment:1"), false);
    assert.equal(gate.busy("comment:2"), true);
    assert.equal(gate.busy("post"), true);
    const again = gate.begin("comment:1");
    assert.equal(gate.isLatest("comment:2", b), true, "a new request of one comment leaves the others alone");
    assert.equal(gate.end("post", post), true);
    assert.equal(gate.end("comment:2", b), true);
    assert.equal(gate.end("comment:1", again), true);
    assert.equal(["post", "comment:1", "comment:2"].some((key) => gate.busy(key)), false);
    // two gates share nothing
    const other = createLatestGate();
    assert.equal(other.busy("comment:1"), false);
});

test("post cards draw the score in the top right corner, before the menu; question cards never do", () => {
    const post = {
        id: 7, type: "POST", status: "PUBLISHED", pinned: false, title: "Mở tài khoản", excerpt: "Mình đi Yucho…",
        author: { id: 3, displayName: "Lan", avatarUrl: null, tags: [] }, topics: [], places: [],
        likeCount: 0, commentCount: 0, createdAt: new Date().toISOString(), media: [], liked: false
    };
    assert.doesNotMatch(feedCard(post, "POST", null), /fbp-score|fbp-flags/);
    const rated = feedCard({ ...post, rating: shown() }, "POST", null);
    const head = rated.slice(rated.indexOf('<header class="fbp-head'), rated.indexOf("</header>"));
    assert.match(head, /<a class="fbp-score high" href="\/blog\/7#rating"/, "in the header, opening the rating block");
    assert.match(head, /<b>4,3<\/b>/);
    assert.match(head, />12 lượt</);
    assert.match(head, /Cộng đồng đánh giá 4,3\/5 từ 12 lượt/);
    assert.ok(head.indexOf("fbp-score") < head.indexOf("data-post-menu"), "the score comes right before \"…\"");
    // not repeated in the counts line, which stays hidden while there is nothing else to count
    assert.match(rated, /class="fbp-counts" hidden/);
    assert.doesNotMatch(rated, /rating-chip/);
    // a pinned post keeps its flag beside the score, the score last (closest to "…")
    const pinned = feedCard({ ...post, pinned: true, rating: shown() }, "POST", null);
    assert.match(pinned, /<div class="fbp-flags"><span class="badge">.*Đã ghim<\/span><a class="fbp-score/s);
    assert.doesNotMatch(feedCard({ ...post, rating: waiting() }, "POST", null), /fbp-score/);
    // a question is not rated: no score even if a server still sent one
    const question = { ...post, type: "QA", answerCount: 0, rating: shown() };
    assert.doesNotMatch(feedCard(question, "QA", null), /fbp-score/);
    assert.match(feedCard(question, "QA", null), /class="fbp-counts" hidden/);
    // a server without ratings (no `rating` field) still draws the card
    assert.doesNotMatch(feedCard({ ...post, likeCount: 2 }, "POST", null), /fbp-score/);
});

test("ratingScore: the corner score of a post card", () => {
    assert.equal(ratingScore(waiting(), "/blog/1#rating"), "");
    assert.equal(ratingScore(null, "/blog/1#rating"), "");
    const score = ratingScore(shown(), "/blog/1#rating");
    assert.match(score, /class="fbp-score high"/);
    assert.match(score, /title="Cộng đồng đánh giá 4,3\/5 từ 12 lượt\. Bấm để xem chi tiết và đánh giá\."/);
    assert.match(score, /<span class="sr-only">Cộng đồng đánh giá 4,3\/5 từ 12 lượt<\/span>/);
    assert.match(ratingScore({ ...shown(), level: "LOW", average: 2.4 }, "/blog/1#rating"), /fbp-score low/);
    assert.match(ratingScore(shown(), 'x"><b>'), /href="x&quot;&gt;&lt;b&gt;"/, "the address is escaped");
});
