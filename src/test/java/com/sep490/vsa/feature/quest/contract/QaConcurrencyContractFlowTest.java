package com.sep490.vsa.feature.quest.contract;

import com.fasterxml.jackson.databind.JsonNode;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDate;
import java.util.List;

/**
 * 3.7 with the default 1500 ms rule: two devices, double taps, parallel finishes near the monthly cap of quest points
 * (K2). Every call of a run starts at the same moment of the application clock.
 */
@TestPropertySource(properties = QaContractSupport.QA_DB)
class QaConcurrencyContractFlowTest extends QaContractSupport {

    @Test
    void parallelFirstOpeningsMakeOneSet() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        payLibrary(6, m);

        List<Reply> replies = parallel(() -> getAs(m, "/api/me/quests/today"), () -> getAs(m, "/api/me/quests/today"),
                () -> getAs(m, "/api/me/quests/today"), () -> getAs(m, "/api/me/quests/today"));
        SoftAssertions s = new SoftAssertions();
        JsonNode first = null;
        for (Reply r : replies) {
            s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
            if (r.status() == 200) {
                if (first == null) {
                    first = r.data().path("quests");
                } else {
                    s.assertThat(r.data().path("quests")).as("same set for every opening").isEqualTo(first);
                }
            }
        }
        s.assertThat(count("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", m,
                day.toString())).isEqualTo(3);
        s.assertAll();
    }

    @Test
    void anOpeningAndAnAnswerAtOnceMakeOneSetAndCount() throws Exception {
        LocalDate day = freshDay();
        long m = member();
        List<Long> lib = payLibrary(6, m);

        List<Reply> replies = parallel(() -> getAs(m, "/api/me/quests/today"), () -> flash(m, lib.get(0), true));
        SoftAssertions s = new SoftAssertions();
        for (Reply r : replies) {
            s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
        }
        s.assertThat(count("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", m,
                day.toString())).isEqualTo(3);
        JsonNode t = today(m);
        s.assertThat(progress(t, "FLASH_REVIEW")).isEqualTo(1);
        s.assertThat(progress(t, "TOPIC")).isEqualTo(1);
        s.assertAll();
    }

    /** Two devices answer two different cards at the very same moment: 0 ms apart, so only one may count. */
    @Test
    void twoDevicesAnsweringAtTheSameMomentCountOnce() throws Exception {
        freshDay();
        SoftAssertions s = new SoftAssertions();
        long[] members = {member(), member(), member()};
        List<Long> lib = payLibrary(6, members);
        for (int round = 0; round < 3; round++) {
            long m = members[round];
            today(m);
            clock.advance(GAP);
            List<Reply> replies = parallel(() -> flash(m, lib.get(0), false), () -> flash(m, lib.get(1), false));
            int counted = 0;
            for (Reply r : replies) {
                s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
                if (r.data() != null && r.data().path("quests").path("changed").size() > 0) {
                    counted++;
                }
            }
            s.assertThat(counted).as("round " + round + ": answers counted").isEqualTo(1);
            JsonNode t = today(m);
            s.assertThat(progress(t, "FLASH_REVIEW")).as("round " + round + ": FLASH progress").isEqualTo(1);
            s.assertThat(count("SELECT COUNT(answered_at) FROM interactions WHERE user_id = ? AND kind = 'CARD'", m))
                    .as("both answers logged").isEqualTo(2);
            s.assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'CARD' AND value = 0", m))
                    .as("both marks saved").isEqualTo(2);
            clock.advance(GAP);
        }
        s.assertAll();
    }

    /** The last card of the day answered on two devices at once: the quest and the bonus are paid once. */
    @Test
    void twoDevicesFinishingTheDayAtOncePayOnce() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        JsonNode pod = requireQuest(today(m), "PHRASE_OF_DAY");
        listen(m, pod.path("phrase").path("id").asLong());
        for (int i = 0; i < 4; i++) {
            answer(m, lib.get(i), true);
        }
        clock.advance(GAP);
        long last = lib.get(4);
        List<Reply> replies = parallel(() -> flash(m, last, true), () -> flash(m, last, true));

        SoftAssertions s = new SoftAssertions();
        int bonus = 0;
        int awarded = 0;
        for (Reply r : replies) {
            s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
            JsonNode qc = r.data() == null ? null : r.data().path("quests");
            if (qc != null && qc.path("bonusJustCompleted").asBoolean()) {
                bonus++;
            }
            awarded += qc == null ? 0 : qc.path("pointsAwarded").asInt();
        }
        s.assertThat(bonus).as("bonus completed once").isEqualTo(1);
        s.assertThat(awarded).as("FLASH 1 + TOPIC 1 + bonus 1, once").isEqualTo(3);
        s.assertThat(pointsOf(m)).isEqualTo(4);
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_DONE'", m))
                .isEqualTo(3);
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_DAY_DONE'", m))
                .isEqualTo(1);
        s.assertThat(count("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", m)).isEqualTo(1);
        s.assertAll();
    }

    @Test
    void parallelListensPayOnce() throws Exception {
        freshDay();
        long m = member();
        payLibrary(5, m);
        long p = requireQuest(today(m), "PHRASE_OF_DAY").path("phrase").path("id").asLong();

        List<Reply> replies = parallel(() -> listenRaw(m, p), () -> listenRaw(m, p), () -> listenRaw(m, p),
                () -> listenRaw(m, p));
        SoftAssertions s = new SoftAssertions();
        int completed = 0;
        for (Reply r : replies) {
            s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
            if (r.data() != null && r.data().path("justCompleted").size() > 0) {
                completed++;
            }
        }
        s.assertThat(completed).as("PHRASE_OF_DAY completed once").isEqualTo(1);
        s.assertThat(pointsOf(m)).isEqualTo(1);
        s.assertThat(count("SELECT COUNT(*) FROM point_transactions WHERE user_id = ?", m)).isEqualTo(1);
        s.assertAll();
    }

    @Test
    void parallelFinishesNeverPassTheMonthCap() throws Exception {
        freshDay();
        long m = member();
        List<Long> lib = payLibrary(5, m);
        seedQuestPointsThisMonth(m, 8);
        JsonNode pod = requireQuest(today(m), "PHRASE_OF_DAY");
        listen(m, pod.path("phrase").path("id").asLong());          // +1: 9 of 10
        for (int i = 0; i < 4; i++) {
            answer(m, lib.get(i), true);
        }
        clock.advance(GAP);
        long last = lib.get(4);
        List<Reply> replies = parallel(() -> flash(m, last, true), () -> flash(m, last, true),
                () -> flash(m, last, true));
        SoftAssertions s = new SoftAssertions();
        int awarded = 0;
        for (Reply r : replies) {
            s.assertThat(r.status()).as("status; body " + r.body()).isEqualTo(200);
            awarded += r.data() == null ? 0 : r.data().path("quests").path("pointsAwarded").asInt();
        }
        s.assertThat(awarded).as("only the 1 point left under the cap").isEqualTo(1);
        s.assertThat(pointsOf(m)).isEqualTo(10);
        s.assertThat(count("SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?", m)).isEqualTo(10);
        s.assertThat(today(m).path("questPoints").path("monthLeft").asInt()).isZero();
        s.assertAll();
    }

    /**
     * Everything a Member can do at once (finishing the day, LISTEN again, opening the screens and "Lịch sử điểm"): no
     * deadlock, every call answers, users.points follows the point lines.
     */
    @Test
    void everythingAtOnceNeitherDeadlocksNorLosesPoints() throws Exception {
        freshDay();
        SoftAssertions s = new SoftAssertions();
        long[] members = {member(), member(), member()};
        List<Long> lib = payLibrary(5, members);
        for (long m : members) {
            long p = requireQuest(today(m), "PHRASE_OF_DAY").path("phrase").path("id").asLong();
            listen(m, p);
            for (int i = 0; i < 4; i++) {
                answer(m, lib.get(i), true);
            }
            clock.advance(GAP);
            List<Reply> replies = parallel(() -> flash(m, lib.get(4), true), () -> listenRaw(m, p),
                    () -> getAs(m, "/api/me/quests/today"), () -> getAs(m, "/api/me/points"),
                    () -> getAs(m, "/api/me/home"));
            for (Reply r : replies) {
                s.assertThat(r.status()).as("member " + m + " status; body " + r.body()).isEqualTo(200);
            }
            s.assertThat(pointsOf(m)).as("listen 1 + FLASH 1 + TOPIC 1 + bonus 1").isEqualTo(4);
            s.assertThat(count("SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?", m))
                    .as("users.points = lines").isEqualTo(pointsOf(m));
            s.assertThat(today(m).path("bonus").path("completed").asBoolean()).isTrue();
        }
        s.assertAll();
    }

    /**
     * "Xóa tài khoản" while the last answers of the day are on their way: a DELETED account must end with 0 points and
     * no quest data (section 4; only ACTIVE Members have quests, 1).
     */
    @Test
    void deletingTheAccountWhileFinishingTheDayLeavesNoPointsNorQuestData() throws Exception {
        freshDay();
        SoftAssertions s = new SoftAssertions();
        long[] members = new long[8];
        for (int i = 0; i < members.length; i++) {
            members[i] = member();
        }
        List<Long> lib = payLibrary(5, members);
        for (long m : members) {
            long p = requireQuest(today(m), "PHRASE_OF_DAY").path("phrase").path("id").asLong();
            for (int i = 0; i < 4; i++) {
                answer(m, lib.get(i), true);
            }
            clock.advance(GAP);
            List<Reply> replies = parallel(() -> flash(m, lib.get(4), true), () -> listenRaw(m, p),
                    () -> deleteAs(m, "/api/me"));
            for (Reply r : replies) {
                s.assertThat(r.status()).as("member " + m + " status; body " + r.body()).isIn(200, 401, 403, 404);
            }
            String status = jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, m);
            s.assertThat(status).isEqualTo("DELETED");
            s.assertThat(pointsOf(m)).as("member " + m + " points after deletion; replies " + replies).isZero();
            s.assertThat(count("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ?", m))
                    .as("member " + m + " quests after deletion").isZero();
            s.assertThat(count("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", m))
                    .as("member " + m + " done days after deletion").isZero();
            s.assertThat(count("SELECT COUNT(answered_at) FROM interactions WHERE user_id = ? AND kind = 'CARD'", m))
                    .as("member " + m + " answer log after deletion").isZero();
        }
        s.assertAll();
    }
}
