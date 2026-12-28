package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The nightly clean-up: what still means something stays, whatever its age. */
class HoldCleanupFlowTest extends HeldMarkerSupport {

    @Autowired
    private HoldCleanup cleanup;
    @Autowired
    private PlatformTransactionManager transactions;

    private void older(long hold, int days) {
        jdbc.update("UPDATE moderation_scans SET created_at = created_at - INTERVAL ? DAY WHERE id = ?", days, hold);
    }

    private List<Long> holdRows(long blog) {
        return jdbc.queryForList("""
                SELECT id FROM moderation_scans
                WHERE target_type = 'BLOG' AND target_id = ? AND hold_state IS NOT NULL ORDER BY id""", Long.class, blog);
    }

    private long held(String title) {
        long id = sendBlog(author, "POST", title + " " + word, "Nội dung").id();
        awaitHold("BLOG", id, "WAIT_MOD");
        return id;
    }

    @Test
    void waitingAndApprovedContentIsKeptAndOldClosedHoldsAreDeleted() {
        long waiting = held("Đang chờ");
        older(holdId("BLOG", waiting), 45);
        // An approved version is never held twice, however old the approval is
        long approved = held("Đã duyệt");
        approve(moderator, "BLOG", approved).ok();
        older(holdRows(approved).get(0), 45);
        // Two versions replaced by an edit, the first 45 days ago
        long edited = held("Bản một");
        long first = holdRows(edited).get(0);
        editBlog(author, edited, "Bản hai " + word, "Nội dung").ok();
        awaitHold("BLOG", edited, "WAIT_MOD");
        older(first, 45);
        // Deleted by its author
        long gone = held("Đã xóa");
        long goneHold = holdRows(gone).get(0);
        delete("/api/blogs/" + gone, author).ok();
        older(goneHold, 45);

        cleanup.tidy();

        assertThat(holdState("BLOG", waiting)).isEqualTo("WAIT_MOD");
        assertThat(holdRows(edited)).hasSize(1).doesNotContain(first);
        assertThat(holdRows(gone)).isEmpty();
        assertThat(holdRows(approved)).hasSize(1);
        assertThat(editBlog(author, approved, "Đã duyệt " + word, "Nội dung").ok().text("status")).isEqualTo("PUBLISHED");
    }

    @Test
    void aHoldWhoseContentLeftAnotherWayIsClosedAndOldNotesOfTheAiAreForgotten() {
        aiSays(Decision.MODERATOR, "Không chắc.");
        long removed = held("Bị gỡ");
        long old = held("Đã lâu");
        long fresh = held("Mới đây");
        jdbc.update("UPDATE blogs SET status = 'REMOVED' WHERE id = ?", removed);
        older(holdRows(removed).get(0), 1);
        for (long id : List.of(old, fresh)) {
            refuse(moderator, "BLOG", id, "").ok();
        }
        older(holdRows(old).get(0), 45);

        cleanup.tidy();

        assertThat(holdState("BLOG", removed)).isEqualTo("CLOSED");
        String note = "SELECT detail->>'$.ai.note' FROM moderation_scans WHERE id = ?";
        assertThat(jdbc.queryForObject(note, String.class, holdRows(old).get(0))).isNull();
        assertThat(jdbc.queryForObject(note, String.class, holdRows(fresh).get(0))).isEqualTo("Không chắc.");
        assertThat(holdState("BLOG", old)).as("the last hold of existing content stays").isEqualTo("REFUSED");
    }

    /**
     * A comment sent while the clean-up runs: the clean-up reads the new hold but not yet the comment it belongs to,
     * so a hold of the last hour is left alone.
     */
    @Test
    void aHoldOpenedDuringTheCleanUpStaysOpen() throws Exception {
        long blog = publishedBlog(member(), "POST");
        long writer = member();
        sendComment(writer, blog, null, "Hỏi về " + word).ok();
        long stale = lastCommentOf(writer);
        awaitHold("COMMENT", stale, "WAIT_MOD");
        long staleHold = holdId("COMMENT", stale);
        jdbc.update("UPDATE comments SET status = 'REMOVED' WHERE id = ?", stale);
        older(staleHold, 1);

        Thread tidying = new Thread(cleanup::tidy);
        new TransactionTemplate(transactions).executeWithoutResult(s -> {
            jdbc.queryForList("SELECT id FROM moderation_scans WHERE id = ? FOR UPDATE", staleHold);
            tidying.start();
            try {
                Thread.sleep(700);   // the clean-up waits for the row above
                Thread sending = new Thread(() -> sendComment(author, blog, null, "Cũng hỏi về " + word));
                sending.start();
                sending.join(6000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        tidying.join(20_000);
        long sent = lastCommentOf(author);
        assertThat(holdState("COMMENT", stale)).isEqualTo("CLOSED");
        awaitHold("COMMENT", sent, "WAIT_MOD");
        assertThat(status("comments", sent)).isEqualTo("PROCESSING");
    }
}
