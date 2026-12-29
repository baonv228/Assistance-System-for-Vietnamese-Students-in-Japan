// Tests of what members read about their own content that waits for approval (assets/js/lib/held-view.js): the notes
// name the word, say that a person may read it, that a notification comes and that it can be edited; without a word
// the page keeps its own text about photos and videos. Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import {
    commentHold, editNote, hasHeldComment, heldLabel, heldNote, heldPinReview, heldToast, heldWordIn, noticeTime
} from "../../main/resources/static/assets/js/lib/held-view.js";

test("the note of a held item: the word, who may read it, the notification, and that it can be edited", () => {
    for (const [kind, name] of [["POST", "Bài"], ["QA", "Câu hỏi"], ["REVIEW", "Review"]]) {
        const note = heldNote(kind, "nhà cái");
        assert.ok(note.startsWith(`${name} có từ “nhà cái” nên cần được duyệt trước khi mọi người thấy.`), note);
        assert.match(note, /Kiểm duyệt viên sẽ đọc/);
        assert.match(note, /chỉ bạn thấy/);
        assert.match(note, /vẫn sửa được/);
        assert.match(note, /nhận thông báo khi có kết quả/);
    }
});

test("the notice after sending uses the words of the server's own message", () => {
    assert.equal(heldToast("POST", "cờ bạc"),
        "Đã gửi. Bài có từ “cờ bạc” nên cần được duyệt trước khi mọi người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
    assert.equal(heldToast("REVIEW", "cờ bạc", { edited: true }),
        "Đã lưu. Review có từ “cờ bạc” nên cần được duyệt trước khi mọi người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
    assert.equal(heldToast("ANSWER", null),
        "Đã gửi. Câu trả lời cần được duyệt trước khi mọi người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
    assert.match(heldPinReview("cá độ"), /^Review kèm theo có từ “cá độ” nên cần được duyệt/);
});

test("a comment: published ones have no note, a waiting and a refused one say that only the writer sees them", () => {
    assert.equal(commentHold({ status: "PUBLISHED" }), null);
    assert.equal(commentHold({ status: null }), null);
    assert.equal(commentHold({}), null);                        // a server without the field
    const waiting = commentHold({ status: "PROCESSING" }, "ANSWER", "vay nóng");
    assert.equal(waiting.label, "Chờ duyệt, chỉ bạn thấy");
    assert.match(waiting.note, /^Câu trả lời có từ “vay nóng” nên cần được duyệt/);
    assert.match(commentHold({ status: "PROCESSING" }).note, /^Bình luận cần được duyệt/);     // reloaded: word unknown
    const refused = commentHold({ status: "REJECTED" }, "COMMENT", "vay nóng");
    assert.equal(refused.label, "Không được duyệt, chỉ bạn thấy");
    assert.match(refused.note, /sửa rồi gửi lại, hoặc xóa bình luận này/);
});

test("the word is read out of the server's message", () => {
    assert.equal(heldWordIn("Đã gửi. Bình luận có từ “việc nhẹ lương cao” nên cần được duyệt trước khi mọi người thấy."),
        "việc nhẹ lương cao");
    assert.equal(heldWordIn("Đã đăng bình luận."), null);
    assert.equal(heldWordIn(undefined), null);
});

test("a held comment of the viewer is found at any depth; refused ones and other people's do not count", () => {
    const tree = (inner) => [{ mine: false, status: "PUBLISHED", replies: [{ mine: false, status: "PUBLISHED", replies: [inner] }] }];
    assert.equal(hasHeldComment(tree({ mine: true, status: "PROCESSING", replies: [] })), true);
    assert.equal(hasHeldComment(tree({ mine: true, status: "REJECTED", replies: [] })), false);
    assert.equal(hasHeldComment(tree({ mine: false, status: "PROCESSING", replies: [] })), false);
    assert.equal(hasHeldComment(undefined), false);
});

test("the edit form: why the content is not public, the word when it is known", () => {
    assert.match(editNote("POST", "PROCESSING", "nhà cái"), /^Bài có từ “nhà cái” nên cần được duyệt.*xét lại từ đầu\.$/);
    assert.match(editNote("QA", "PROCESSING"), /^Câu hỏi đang được kiểm duyệt, trong lúc này chỉ bạn thấy\./);
    assert.match(editNote("REVIEW", "REJECTED"), /^Review chưa được đăng.*Lý do có trong thông báo/);
    assert.equal(editNote("POST", "PUBLISHED"), "");
});

test("a long notice stays long enough to be read", () => {
    assert.equal(noticeTime("Đã đăng bình luận."), 3500);
    assert.equal(noticeTime(heldToast("COMMENT", "vay nóng")), 7000);
});

test("the label of a post, question or review: only while it waits for approval, not while its photos are scanned", () => {
    assert.equal(heldLabel({ status: "PROCESSING", held: "casino" }), "Chờ duyệt");
    for (const item of [{ status: "PROCESSING", held: null }, { status: "PUBLISHED", held: "casino" }, { status: "REJECTED" }, null]) {
        assert.equal(heldLabel(item), "");
    }
});
