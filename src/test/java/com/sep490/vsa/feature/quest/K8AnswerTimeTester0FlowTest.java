package com.sep490.vsa.feature.quest;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K8, independent tester (round 0): the time of a flash card answer now lives on the card's CARD row of
 * {@code interactions} ({@code answered_at} DATETIME(3), the latest answer only) instead of a log of every answer.
 * Exam correction 6: an answer stamped earlier than the stored one (the clock moved back) never lowers it. The quest's
 * 1.5 s spacing reads the latest answer of any card, also one whose mark was cleared with "Bỏ đánh dấu" (the row keeps
 * its answer time, as the log kept the answer before).
 */
class K8AnswerTimeTester0FlowTest extends QuestFlowSupport {

    @Test
    void anAnswerStampedEarlierNeverLowersTheStoredTime() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        List<Long> ids = phrases(3);
        force(user, "FLASH_REVIEW");
        Instant first = clock.instant().plusMillis(123);
        clock.set(first);

        answer(user, ids.get(0), true);
        assertThat(answeredAt(user, ids.get(0))).isEqualTo(Timestamp.from(first));

        clock.set(first.minus(Duration.ofHours(1)));
        answer(user, ids.get(0), false);
        assertThat(answeredAt(user, ids.get(0))).isEqualTo(Timestamp.from(first));
        // the mark is still the answer given last
        assertThat(value(user, ids.get(0))).isZero();

        Instant later = first.plusMillis(5_456);
        clock.set(later);
        answer(user, ids.get(0), true);
        assertThat(answeredAt(user, ids.get(0))).isEqualTo(Timestamp.from(later));
        assertThat(value(user, ids.get(0))).isEqualTo(1);
        assertThat(rows("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'CARD'", user)).isEqualTo(1);
    }

    @Test
    void theSpacingReadsTheLatestAnswerOfAnyCardAlsoAfterBoDanhDau() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        List<Long> ids = phrases(3);
        force(user, "FLASH_REVIEW");

        answer(user, ids.get(0), true);
        assertThat(progress(user)).isEqualTo(1);
        deleteAs(user, "/api/phrases/" + ids.get(0) + "/flash").andExpect(status().isOk());
        assertThat(value(user, ids.get(0))).isNull();
        assertThat(answeredAt(user, ids.get(0))).isNotNull();

        // 1.0 s after the answer to another card (its mark cleared since): too soon, kept as a mark only
        clock.advance(Duration.ofMillis(1_000));
        answer(user, ids.get(1), true);
        assertThat(progress(user)).isEqualTo(1);
        assertThat(value(user, ids.get(1))).isEqualTo(1);

        // 1.5 s after that answer: counted
        clock.advance(Duration.ofMillis(1_500));
        answer(user, ids.get(1), true);
        assertThat(progress(user)).isEqualTo(2);
    }

    private int progress(long user) throws Exception {
        return quest(today(user), "FLASH_REVIEW").path("progress").asInt();
    }

    private Timestamp answeredAt(long user, long phrase) {
        return jdbc.queryForObject("SELECT answered_at FROM interactions WHERE user_id = ? AND phrase_id = ? "
                + "AND kind = 'CARD'", Timestamp.class, user, phrase);
    }

    private Integer value(long user, long phrase) {
        return jdbc.queryForObject("SELECT value FROM interactions WHERE user_id = ? AND phrase_id = ? "
                + "AND kind = 'CARD'", Integer.class, user, phrase);
    }
}
