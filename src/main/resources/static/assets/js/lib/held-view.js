// What members read about their own content that waits for approval because it holds a suspicious word
// (docs/moderation/thiet-ke-tu-nghi-ngo.md): `held` in the answers of the API = that word, null when nothing waits for
// it (a post that is PROCESSING without `held` waits for its photos and videos, as before). One wording for every
// page: post, question, comment, answer, place and event review, pin. Pure parts, plain text (the pages escape it);
// tests in src/test/js/held-view.test.mjs.

/** The words of each kind: `name` opens a sentence, `it` is used inside one. */
const KINDS = {
    POST: { name: "Bài", it: "bài" },
    QA: { name: "Câu hỏi", it: "câu hỏi" },
    REVIEW: { name: "Review", it: "review" },
    COMMENT: { name: "Bình luận", it: "bình luận" },
    ANSWER: { name: "Câu trả lời", it: "câu trả lời" }
};

const kindOf = (kind) => KINDS[kind] || KINDS.POST;

/** “Bài có từ “X” nên cần được duyệt trước khi mọi người thấy.”; without the word, that it needs approval. */
function reason(kind, word) {
    return `${kindOf(kind).name} ${word ? `có từ “${word}” nên ` : ""}cần được duyệt trước khi mọi người thấy.`;
}

/**
 * The note on the page of a held item: which word, that a person may read it, that only the author sees it meanwhile,
 * that a notification will come and that it can still be edited.
 */
export function heldNote(kind, word) {
    const { it } = kindOf(kind);
    return `${reason(kind, word)} Có thể Kiểm duyệt viên sẽ đọc ${it} của bạn. Trong lúc chờ, chỉ bạn thấy ${it} và bạn vẫn sửa được. `
        + "Bạn sẽ nhận thông báo khi có kết quả.";
}

/** The label of a post, question or review that waits for approval (a comment has its own, {@link commentHold}); "" when it does not. */
export const heldLabel = (item) => (item?.held && item.status === "PROCESSING" ? "Chờ duyệt" : "");

/** The note above the edit form of one's own content that is not public: `held` may be unknown there (null). */
export function editNote(kind, status, word = null) {
    const { name } = kindOf(kind);
    if (status === "PROCESSING") {
        return `${word ? reason(kind, word) : `${name} đang được kiểm duyệt, trong lúc này chỉ bạn thấy.`} Nếu bạn lưu thay đổi, bản mới sẽ được xét lại từ đầu.`;
    }
    if (status === "REJECTED") {
        return `${name} chưa được đăng vì chưa hợp với Quy tắc cộng đồng. Lý do có trong thông báo gửi cho bạn; ảnh, video vi phạm (nếu có) đã được gỡ. Sửa xong bấm “Lưu thay đổi” để gửi lại.`;
    }
    return "";
}

/** After "Cắm ghim": the first review sent with the pin is held (the pin itself has its own answer in front). */
export const heldPinReview = (word) =>
    `Review kèm theo có từ “${word}” nên cần được duyệt trước khi mọi người thấy. Bạn sẽ nhận thông báo khi có kết quả.`;

/** How long a notice stays (ms): a held one is two sentences long. */
export const noticeTime = (message) => (message.length > 90 ? 7000 : 3500);

/** The short notice right after sending (the words of the server's own answer) or after saving an edit. */
export function heldToast(kind, word, { edited = false } = {}) {
    return `${edited ? "Đã lưu." : "Đã gửi."} ${reason(kind, word)} Bạn sẽ nhận thông báo khi có kết quả.`;
}

/**
 * How a comment, answer or reply that is not published is shown to its writer (nobody else gets it): null for a
 * published one. `c.status` comes with every comment; the word is known right after sending (heldWordIn).
 */
export function commentHold(c, kind = "COMMENT", word = null) {
    if (c?.status === "PROCESSING") {
        return { icon: "hourglass_top", tone: "warn", label: "Chờ duyệt, chỉ bạn thấy",
            note: `${reason(kind, word)} Có thể Kiểm duyệt viên sẽ đọc. Bạn vẫn sửa được, và sẽ nhận thông báo khi có kết quả.` };
    }
    if (c?.status === "REJECTED") {
        return { icon: "block", tone: "crit", label: "Không được duyệt, chỉ bạn thấy",
            note: `Lý do có trong thông báo gửi cho bạn. Bạn có thể sửa rồi gửi lại, hoặc xóa ${kindOf(kind).it} này.` };
    }
    return null;
}

/** The word named by the server's message (“Đã gửi. Bình luận có từ “X” nên cần được duyệt…”), or null. */
export function heldWordIn(message) {
    return /có từ “(.+)” nên cần được duyệt/.exec(message || "")?.[1] || null;
}

/** True when one of the viewer's own comments, at any depth, still waits for approval. */
export function hasHeldComment(comments) {
    return (comments || []).some((c) => (c.mine && c.status === "PROCESSING") || hasHeldComment(c.replies));
}
