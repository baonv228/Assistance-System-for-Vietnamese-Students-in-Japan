// "Đánh giá từ cộng đồng" (feature/blog Ratings, user decisions 09/12/2026): Members give 1–5 stars to a post, comment,
// answer or reply written by someone else, and pages show the average of the community. The stars say what members
// think of the content, never that the information was checked (RT-01): the post's block says so in one line.
// Questions are not rated (RT-05); the answers, comments and replies under them are. The server decides everything
// (`rating` of a card, post or comment: average | null until enough ratings, count, level HIGH | MEDIUM | LOW, needed,
// mine, distribution); these helpers only draw it. Used by lib/feed-card.js (the score in the top right corner of the
// post cards of Blog, Home, /for-you) and
// pages/blog-detail.js (post page, and the comments of posts and questions).
import { esc, ic } from "./ui.js";

/** What each star means for a post: the quality of its information. */
export const POST_STAR_LABELS = Object.freeze([
    "Kém: có dấu hiệu sai lệch hoặc gây hiểu lầm",
    "Chưa tốt: thiếu hoặc nhiều điểm chưa chính xác",
    "Trung bình: có giá trị nhưng cần kiểm chứng thêm",
    "Tốt: chất lượng tốt, còn vài điểm cần bổ sung",
    "Rất tốt: đầy đủ, rõ ràng, có cơ sở đáng tin"
]);

/** For an answer (a top-level comment under a question): how good the answer is. */
export const ANSWER_STAR_LABELS = Object.freeze([
    "Sai hoặc không trả lời đúng câu hỏi",
    "Thiếu, nhiều điểm chưa đúng",
    "Giúp được một phần, cần kiểm chứng",
    "Đúng và hữu ích",
    "Đúng, đầy đủ, có nguồn"
]);

/** For a comment under a post and for any reply: what the contribution adds. */
export const COMMENT_STAR_LABELS = Object.freeze([
    "Sai hoặc gây hiểu lầm",
    "Ít giá trị thông tin",
    "Có ích một phần",
    "Bổ sung hữu ích",
    "Bổ sung rất giá trị, có cơ sở"
]);

/** The labels of each `data-labels` value of a `.star-box` (read by bindStarHints). */
export const STAR_LABEL_SETS = Object.freeze({
    post: POST_STAR_LABELS,
    answer: ANSWER_STAR_LABELS,
    comment: COMMENT_STAR_LABELS
});

const LEVELS = {
    HIGH: { cls: "high", text: "Cộng đồng đánh giá cao" },
    MEDIUM: { cls: "mid", text: "Cộng đồng đánh giá trung bình" },
    LOW: { cls: "low", text: "Cộng đồng đánh giá thấp" }
};

export const RATING_TITLE = "Đánh giá từ cộng đồng";
export const RATING_DISCLAIMER = "Điểm phản ánh đánh giá của các thành viên, không phải kết quả xác minh thông tin.";
export const LOW_WARNING = "Nội dung này nhận được đánh giá thấp từ cộng đồng. "
    + "Bạn nên đối chiếu với các nguồn thông tin chính thức trước khi áp dụng.";
export const REPORT_HINT = "Thông tin sai nghiêm trọng? Báo cáo để Moderator xem xét.";
const POST_ASK = "Bạn đánh giá chất lượng thông tin của bài viết này thế nào?";

/**
 * What a comment is, for its stars: "answer" (top-level under a question), "comment" (top-level under a post) or
 * "reply" (any depth below). Answers have their own labels; comments and replies share theirs.
 */
const COMMENT_TARGETS = {
    answer: { labels: "answer", word: "câu trả lời", ask: "Bạn đánh giá chất lượng câu trả lời này thế nào?" },
    comment: { labels: "comment", word: "bình luận", ask: "Bạn đánh giá giá trị đóng góp của bình luận này thế nào?" },
    reply: { labels: "comment", word: "phản hồi", ask: "Bạn đánh giá giá trị đóng góp của phản hồi này thế nào?" }
};

/** The target of a comment at `depth` (0 = top level) under a question (`question` true) or a post. */
export const commentTarget = (question, depth) => (depth > 0 ? "reply" : question ? "answer" : "comment");

const targetOf = (target) => COMMENT_TARGETS[target] ?? COMMENT_TARGETS.comment;

/** Tooltip of a comment's "Đánh giá" button: "Đánh giá câu trả lời này" / "… bình luận này" / "… phản hồi này". */
export const rateTitle = (target) => `Đánh giá ${targetOf(target).word} này`;

/** "4,3": one decimal, Vietnamese comma. */
export const formatAverage = (average) =>
    Number(average).toLocaleString("vi-VN", { minimumFractionDigits: 1, maximumFractionDigits: 1 });

const number = (n) => Number(n).toLocaleString("vi-VN");

/** True when the server shows the average (enough ratings). */
export const ratingShown = (rating) => rating != null && rating.average != null;

/** "Cộng đồng đánh giá cao"; "" without a level. */
export const levelText = (rating) => LEVELS[rating?.level]?.text ?? "";

/** CSS class of the level: high, mid, low ("" without one). */
export const levelClass = (rating) => LEVELS[rating?.level]?.cls ?? "";

/**
 * Five stars filled up to the average (tenths shown as a partly filled star). Decorative: the text next to it says the
 * number for screen readers.
 */
export function starsMeter(average) {
    const pct = Math.max(0, Math.min(100, (Number(average) || 0) * 20));
    const five = ic("star").repeat(5);
    return `<span class="stars-meter" aria-hidden="true"><span class="sm-base">${five}</span><span class="sm-fill" style="width:${pct.toFixed(0)}%">${five}</span></span>`;
}

/** "Cộng đồng đánh giá 4,3/5 từ 12 lượt": what the chip and the card's score say to screen readers and in a tooltip. */
const ratingSentence = (rating) =>
    `Cộng đồng đánh giá ${formatAverage(rating.average)}/5 từ ${number(rating.count)} lượt`;

/** The "★ 4,3 (12)" of a comment; "" until the average shows. */
export function ratingChip(rating) {
    if (!ratingShown(rating)) return "";
    const avg = formatAverage(rating.average);
    const title = ratingSentence(rating);
    return `<span class="rating-chip ${levelClass(rating)}" title="${esc(title)}">${ic("star")}<b aria-hidden="true">${avg}</b><span class="rc-count" aria-hidden="true">(${number(rating.count)})</span><span class="sr-only">${esc(title)}</span></span>`;
}

/**
 * The score in the top right corner of a post card, beside its "…" (user request 10/12/2026: where the eye looks
 * first): "★ 4,3" in large type over "12 lượt", green for a high level, red for a low one. It opens `href`, the post
 * page's "Đánh giá từ cộng đồng" block, where the bars show and Members give their own stars. "" until the average
 * shows.
 */
export function ratingScore(rating, href) {
    if (!ratingShown(rating)) return "";
    const title = `${ratingSentence(rating)}. Bấm để xem chi tiết và đánh giá.`;
    return `<a class="fbp-score ${levelClass(rating)}" href="${esc(href)}" title="${esc(title)}">
        <span class="fs-avg" aria-hidden="true">${ic("star")}<b>${formatAverage(rating.average)}</b></span>
        <span class="fs-count" aria-hidden="true">${number(rating.count)} lượt</span>
        <span class="sr-only">${esc(ratingSentence(rating))}</span>
    </a>`;
}

/**
 * Five star buttons to give or change one's rating; the chosen one and those before it are lit. Each button says what it
 * means for screen readers ("4 sao: Tốt: …") and in a tooltip. `act` is the data-act of the buttons; the page reads
 * `data-stars` from the one pressed. `busy`: a rating request of this item is running, so every star is
 * aria-disabled (still focusable, so the pressed one keeps the focus; the page ignores them) and the group says it is
 * busy (RT-03).
 */
export function starInput(mine, { act, labels = POST_STAR_LABELS, label = "Chọn số sao", busy = false } = {}) {
    const buttons = labels.map((text, i) => {
        const n = i + 1;
        const on = mine != null && n <= mine;
        return `<button type="button" class="star-btn${on ? " on" : ""}" data-act="${esc(act)}" data-stars="${n}"
            aria-pressed="${mine === n}" title="${n} sao: ${esc(text)}"${busy ? ' aria-disabled="true"' : ""}>${ic("star")}<span class="sr-only">${n} sao: ${esc(text)}</span></button>`;
    }).join("");
    return `<span class="star-input" role="group" aria-label="${esc(label)}"${busy ? ' aria-busy="true"' : ""}>${buttons}</span>`;
}

/** The text under the stars: what the hovered / focused / chosen star means, else `fallback`. */
export function starHint(stars, labels = POST_STAR_LABELS, fallback = "") {
    return stars >= 1 && stars <= 5 ? `${stars} sao · ${labels[stars - 1]}` : fallback;
}

/**
 * While the pointer or the focus is on a star of `root`, its meaning shows in the nearest `.star-hint` (and the stars
 * up to it light up through CSS :has); leaving puts back the hint of the chosen star.
 */
export function bindStarHints(root, labelsFor = (box) => STAR_LABEL_SETS[box.dataset.labels] ?? POST_STAR_LABELS) {
    const show = (event) => {
        const button = event.target.closest?.(".star-btn");
        const box = button?.closest(".star-box");
        const hint = box?.querySelector(".star-hint");
        if (!hint) return;
        hint.textContent = starHint(Number(button.dataset.stars), labelsFor(box), hint.dataset.idle ?? "");
    };
    const reset = (event) => {
        const box = event.target.closest?.(".star-box");
        const hint = box?.querySelector(".star-hint");
        if (hint && !box.contains(event.relatedTarget)) hint.textContent = hint.dataset.idle ?? "";
    };
    root.addEventListener("pointerover", show);
    root.addEventListener("focusin", show);
    root.addEventListener("pointerout", reset);
    root.addEventListener("focusout", reset);
}

/**
 * RT-03: one rating request per item at a time, and only the newest answer of an item is drawn. Keys are the page's
 * names of its items ("post", "comment:12"); keys never wait on each other.
 * - begin(key) hands out a new token, larger than any before, which becomes the key's newest; the key is busy.
 * - isLatest(key, token): no begin(key) came after this token.
 * - end(key, token), once that request answered or failed: false for an older token (drop its answer; the key stays
 *   busy while the newest runs), else true and the key is no longer busy.
 * - busy(key): the key's newest request has not ended (the page draws that item's stars unavailable meanwhile).
 * No DOM, so node --test checks it (src/test/js/rating.test.mjs).
 */
export function createLatestGate() {
    const newest = new Map();       // key → token of its newest request
    const running = new Set();      // keys whose newest request has not ended
    let last = 0;
    const isLatest = (key, token) => newest.get(key) === token;
    return {
        begin(key) {
            last += 1;
            newest.set(key, last);
            running.add(key);
            return last;
        },
        isLatest,
        end(key, token) {
            if (!isLatest(key, token)) return false;
            running.delete(key);
            return true;
        },
        busy: (key) => running.has(key)
    };
}

/**
 * After 1 or 2 stars: a serious mistake belongs in a report, which Moderators read (stars alone reach nobody). The
 * button carries `act`, the data-act of the page's own report action of that item; nothing without one.
 */
function reportHint(mine, act, word) {
    if (!act || !(mine === 1 || mine === 2)) return "";
    return `<p class="rating-report"><span>${REPORT_HINT}</span>
        <button class="btn sm" type="button" data-act="${esc(act)}">${ic("flag")}Báo cáo<span class="sr-only"> ${esc(word)} này</span></button></p>`;
}

/**
 * The block on the post page ("Đánh giá từ cộng đồng"): the average with its stars, count and level, the bars of each
 * star, then what the viewer can do. Posts only: questions are not rated. `viewer`: "member" (can rate), "own" (their
 * own post), "guest", "staff" or "closed" (the post is not published). `loginHref` is the sign-in link for a guest.
 * `busy`: the member's rating request is running. `reportAct`: data-act of the post's report action, offered to a
 * member who gave 1 or 2 stars.
 */
export function ratingPanel(rating, { viewer = "guest", loginHref = "/login", busy = false, reportAct = "" } = {}) {
    const r = rating ?? { average: null, count: 0, level: null, needed: 0, mine: null, distribution: null };
    let score;
    if (ratingShown(r)) {
        score = `<div class="rating-score">
                <b class="rating-avg">${formatAverage(r.average)}</b>
                <div class="rating-meta">
                    ${starsMeter(r.average)}
                    <span>${number(r.count)} lượt đánh giá<span class="sr-only">, trung bình ${formatAverage(r.average)} trên 5 sao</span></span>
                    <span class="rating-level ${levelClass(r)}">${esc(levelText(r))}</span>
                </div>
            </div>
            ${bars(r)}`;
    } else if (r.count > 0) {
        score = `<p class="rating-wait">${ic("hourglass_empty")}<span>Đã có ${number(r.count)} lượt đánh giá. Cần thêm ${number(r.needed)} lượt nữa để hiện điểm trung bình.</span></p>`;
    } else {
        score = `<p class="rating-wait">${ic("star_outline")}<span>Chưa có ai đánh giá bài viết này.</span></p>`;
    }
    const warn = r.level === "LOW" ? `<p class="alert warnbox rating-warn">${ic("info")} ${LOW_WARNING}</p>` : "";
    return `<section class="rating-box" id="rating" aria-labelledby="rating-title">
        <h2 id="rating-title">${ic("groups")}${RATING_TITLE}</h2>
        <p class="note rating-disclaimer">${RATING_DISCLAIMER}</p>
        ${warn}
        <div class="rating-grid">
            <div class="rating-summary">${score}</div>
            ${mineHtml(r, { viewer, loginHref, busy, reportAct })}
        </div>
    </section>`;
}

/** Bars "5 ★ ▓▓▓▓░ 8" from five stars down to one. */
function bars(r) {
    if (!Array.isArray(r.distribution) || r.distribution.length !== 5) return "";
    const total = r.distribution.reduce((a, b) => a + b, 0) || 1;
    const rows = [5, 4, 3, 2, 1].map((n) => {
        const c = r.distribution[n - 1] || 0;
        return `<li><span class="rb-star">${n}${ic("star")}</span><span class="rb-bar"><span style="width:${Math.round((c / total) * 100)}%"></span></span><span class="rb-n">${number(c)}</span><span class="sr-only"> lượt ${n} sao</span></li>`;
    }).join("");
    return `<ol class="rating-bars" aria-label="Số lượt theo số sao">${rows}</ol>`;
}

function mineHtml(r, { viewer, loginHref, busy, reportAct }) {
    if (viewer === "own") {
        return `<p class="note rating-own">Bạn không tự đánh giá bài viết của mình. Điểm do các thành viên khác chấm.</p>`;
    }
    if (viewer === "closed" || viewer === "staff") return "";
    if (viewer === "guest") {
        return `<div class="rating-mine"><p class="rating-ask">${POST_ASK}</p>
            <a class="btn sm" href="${esc(loginHref)}">${ic("login")}Đăng nhập để đánh giá</a></div>`;
    }
    const idle = r.mine ? `Bạn đã chấm ${starHint(r.mine, POST_STAR_LABELS)}` : "Chọn từ 1 đến 5 sao";
    return `<div class="rating-mine star-box${busy ? " busy" : ""}" data-labels="post">
        <p class="rating-ask">${r.mine ? "Đánh giá của bạn" : POST_ASK}</p>
        ${starInput(r.mine, { act: "rate-post", labels: POST_STAR_LABELS, label: "Chấm điểm bài viết này", busy })}
        <p class="star-hint note" aria-live="polite" data-idle="${esc(idle)}">${esc(idle)}</p>
        ${r.mine ? `<button class="btn sm ghost" type="button" data-act="unrate-post"${busy ? ' aria-disabled="true"' : ""}>${ic("close")}Bỏ đánh giá</button>` : ""}
        ${reportHint(r.mine, reportAct, "bài viết")}
    </div>`;
}

/**
 * The comment's own rating next to "Thích · Trả lời": "★ 4,5 (6)" once shown, "★ 2 lượt" before. `""` with none.
 */
export function commentRatingStat(rating) {
    if (!rating || !rating.count) return "";
    if (ratingShown(rating)) return ratingChip(rating);
    return `<span class="rating-chip pending" title="Cần thêm ${number(rating.needed)} lượt đánh giá để hiện điểm">${ic("star")}<span class="rc-count">${number(rating.count)} lượt</span></span>`;
}

/**
 * The row of stars under a comment, opened by its "Đánh giá" button (only for a member, on someone else's comment).
 * `target`: "answer", "comment" or "reply" (commentTarget). `busy`: this comment's rating request is running.
 * `reportAct`: data-act of the comment's report action, offered after 1 or 2 stars.
 */
export function commentRatingPicker(rating, { target = "comment", busy = false, reportAct = "" } = {}) {
    const t = targetOf(target);
    const labels = STAR_LABEL_SETS[t.labels];
    const mine = rating?.mine ?? null;
    const idle = mine ? `Bạn đã chấm ${starHint(mine, labels)}` : "Chọn từ 1 đến 5 sao";
    return `<div class="comment-rate star-box${busy ? " busy" : ""}" data-labels="${t.labels}">
        <span class="rating-ask">${t.ask}</span>
        ${starInput(mine, { act: "rate-comment", labels, label: `Chấm điểm ${t.word} này`, busy })}
        <span class="star-hint note" aria-live="polite" data-idle="${esc(idle)}">${esc(idle)}</span>
        <span class="grow"></span>
        ${mine ? `<button class="btn sm ghost" type="button" data-act="unrate-comment"${busy ? ' aria-disabled="true"' : ""}>Bỏ đánh giá</button>` : ""}
        <button class="btn sm ghost" type="button" data-act="close-rate">Đóng</button>
        ${reportHint(mine, reportAct, t.word)}
    </div>`;
}
