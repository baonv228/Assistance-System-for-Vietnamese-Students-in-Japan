package com.sep490.vsa.feature.quest;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.phrase.PhraseOfDayService;
import com.sep490.vsa.feature.phrase.PhraseOfDayService.PhraseOfDay;
import com.sep490.vsa.feature.quest.QuestDtos.QuestPointsSummary;
import com.sep490.vsa.feature.quest.QuestDtos.Wallet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The shared pieces of "Nhiệm vụ hằng ngày": settings as written in application.properties, the quest points of the
 * month (QuestPoints, block K2), the phrase of the day (PhraseOfDayService) and who counts as a Member (MemberGuard).
 */
class QuestFoundationFlowTest extends QuestTestSupport {

    @Autowired
    private QuestSettings settings;
    @Autowired
    private QuestPoints questPoints;
    @Autowired
    private PhraseOfDayService phraseOfDay;
    @Autowired
    private MemberGuard guard;

    @Test
    void settingsAreReadAsWrittenInApplicationProperties() {
        assertThat(settings.zoneId().getId()).isEqualTo("Asia/Tokyo");
        assertThat(settings.getFixed()).isEqualTo("FLASH_REVIEW");
        // Two quests a day since 30/11/2026 (QUEST_DAILY_DECK.md), in the file and in the class's own default
        assertThat(settings.getRotating()).containsExactly("LISTEN_PHRASES");
        assertThat(settings.getRotatingPerDay()).isEqualTo(1);
        assertThat(settings.questsPerDay()).isEqualTo(2);
        QuestSettings defaults = new QuestSettings();
        assertThat(defaults.getFixed()).isEqualTo("FLASH_REVIEW");
        assertThat(defaults.getRotating()).containsExactly("LISTEN_PHRASES");
        assertThat(defaults.questsPerDay()).isEqualTo(2);
        assertThat(defaults.getTarget()).as("the codes no longer offered keep their targets")
                .isEqualTo(Map.of("FLASH_REVIEW", 10, "LISTEN_PHRASES", 3, "LEARN_NEW", 3, "REVIEW_LEARNING", 5,
                        "TOPIC", 5, "PHRASE_OF_DAY", 1));
        assertThat(settings.targetOf("FLASH_REVIEW")).isEqualTo(10);
        assertThat(settings.targetOf("LISTEN_PHRASES")).isEqualTo(3);
        assertThat(settings.targetOf("LEARN_NEW")).isEqualTo(3);
        assertThat(settings.targetOf("REVIEW_LEARNING")).isEqualTo(5);
        assertThat(settings.targetOf("TOPIC")).isEqualTo(5);
        assertThat(settings.targetOf("PHRASE_OF_DAY")).isEqualTo(1);
        assertThat(settings.getPointsPerQuest()).isEqualTo(1);
        assertThat(settings.getBonusPoints()).isEqualTo(1);
        assertThat(settings.getStreakEvery()).isEqualTo(7);
        assertThat(settings.getStreakPoints()).isEqualTo(3);
        assertThat(settings.getPointsMonthCap()).isEqualTo(10);
        assertThat(defaults.getPointsPerQuest()).isEqualTo(1);
        assertThat(defaults.getBonusPoints()).isEqualTo(1);
        assertThat(defaults.getStreakPoints()).isEqualTo(3);
        assertThat(defaults.getPointsMonthCap()).isEqualTo(10);
        assertThat(settings.getMinAnswerIntervalMs()).isEqualTo(1500);
        assertThat(settings.getEventsPerMinute()).isEqualTo(30);
        assertThat(settings.topicsFor("ARR")).containsExactly("pay", "train", "paper", "health");
        assertThat(settings.topicsFor("PRE")).containsExactly("paper", "ask", "train");
        assertThat(settings.topicsFor(null)).isEmpty();
        assertThat(settings.getDevApi().isEnabled()).isFalse();
    }

    @Test
    void theQuestPointsOfTheMonthCountTheQuestReasonsAndTheExchangesOfThisJapanMonthOnly() {
        LocalDate day = LocalDate.of(2150, 5, 31);
        setJapanTime(day, LocalTime.of(23, 59, 59));
        long user = member();
        jdbc.update("UPDATE users SET points = 98 WHERE id = ?", user);
        java.time.Instant may = YearMonth.of(2150, 5).atDay(1).atStartOfDay(JAPAN).toInstant();
        java.time.Instant april = YearMonth.of(2150, 4).atEndOfMonth().atTime(23, 59, 59).atZone(JAPAN).toInstant();
        // This month: 2 bought with xu, 1 + 1 + 3 of quests; other reasons never count
        pointLine(user, 2, "COIN_EXCHANGE", "COIN", null, may);
        pointLine(user, 1, "QUEST_DONE", "QUEST", 900_000_001L, may);
        pointLine(user, 1, "QUEST_DAY_DONE", "QUEST_DAY", 900_000_002L, may);
        pointLine(user, 3, "QUEST_STREAK", "QUEST_DAY", 900_000_002L, may);
        pointLine(user, 10, "BLOG_CREATED", "BLOG", 900_000_003L, may);
        // Last month: 4 of quests
        pointLine(user, 4, "QUEST_DONE", "QUEST", 900_000_004L, april);

        assertThat(questPoints.thisMonth(user)).isEqualTo(7);
        assertThat(questPoints.roomThisMonth(user)).isEqualTo(3);
        QuestPointsSummary summary = questPoints.summary(user);
        assertThat(summary.thisMonth()).isEqualTo(7);
        assertThat(summary.monthCap()).isEqualTo(10);
        assertThat(summary.monthLeft()).isEqualTo(3);
        assertThat(summary.monthResetAt()).isEqualTo(LocalDate.of(2150, 6, 1).atStartOfDay(JAPAN).toInstant());

        // The old "Ví xu": xu keys 0, the rank real
        Wallet wallet = questPoints.compatWallet(user);
        assertThat(wallet.coins()).isZero();
        assertThat(wallet.rate()).isZero();
        assertThat(wallet.monthCap()).isZero();
        assertThat(wallet.exchangedThisMonth()).isZero();
        assertThat(wallet.exchangeableNow()).isZero();
        assertThat(wallet.monthResetAt()).isEqualTo(LocalDate.of(2150, 6, 1).atStartOfDay(JAPAN).toInstant());
        assertThat(wallet.points()).isEqualTo(98);
        assertThat(wallet.rankName()).isEqualTo("Người mới");

        // One second later it is June in Japan: the month's cap starts again
        clock.advance(java.time.Duration.ofSeconds(1));
        assertThat(questPoints.thisMonth(user)).isZero();
        assertThat(questPoints.summary(user).monthLeft()).isEqualTo(10);
        // More than the cap (points bought before K2 plus quests) never gives a negative room
        pointLine(user, 12, "COIN_EXCHANGE", "COIN", null, clock.instant());
        assertThat(questPoints.roomThisMonth(user)).isZero();
        assertThat(questPoints.summary(user).monthLeft()).isZero();
    }

    @Test
    void aQuestPointInTheLastSecondOfAJapanMonthCountsForThatMonth() {
        // 23:59:59.600 JST on the last day: MySQL would round a DATETIME up to 00:00:00 of the next month
        setJapanTime(LocalDate.of(2160, 1, 31), LocalTime.of(23, 59, 59, 600_000_000));
        long user = member();
        int paid = inTransaction(() -> questPoints.pay(user, 1, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST,
                900_000_005L, 10));
        assertThat(paid).isEqualTo(1);
        assertThat(questPoints.thisMonth(user)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT created_at FROM point_transactions WHERE user_id = ?", Timestamp.class,
                user).toInstant()).isEqualTo(LocalDate.of(2160, 1, 31).atTime(23, 59, 59).atZone(JAPAN).toInstant());
        clock.advance(java.time.Duration.ofMillis(400));             // 00:00:00 on the 1st: a new month
        assertThat(questPoints.thisMonth(user)).isZero();
    }

    @Test
    void thePhraseOfTheDayStaysTheSameAllDayEvenWhenTheLibraryChanges() {
        LocalDate day = freshDay();
        phrases(3);
        PhraseOfDay first = phraseOfDay.phraseOfToday().orElseThrow();
        // The Academic Manager adds and deletes phrases during the day (test clock): the day's phrase does not move
        addedNow(phrases(2));
        long other = jdbc.queryForObject("SELECT MIN(id) FROM phrases WHERE kind = 'PHRASE' AND deleted_at IS NULL AND id <> ?",
                Long.class, first.id());
        deletedNow(other);
        try {
            assertThat(phraseOfDay.phraseOfToday().orElseThrow().id()).isEqualTo(first.id());
            assertThat(phraseOfDay.phraseOf(day).orElseThrow().id()).isEqualTo(first.id());
            // Deleted later that day: still the day's phrase, and still answered in full
            deletedNow(first.id());
            assertThat(phraseOfDay.phraseOfToday().orElseThrow()).isEqualTo(first);
        } finally {
            jdbc.update("UPDATE phrases SET deleted_at = NULL WHERE id IN (?, ?)", other, first.id());
        }
    }

    @Test
    void anEmptyLibraryHasNoPhraseOfTheDay() {
        freshDay();
        isolateLibrary();
        assertThat(phraseOfDay.phraseOfToday()).isEmpty();
        phrase("konbini", "VOCAB");                          // words never become the phrase of the day
        assertThat(phraseOfDay.phraseOfToday()).isEmpty();
        long only = phrase("konbini", "PHRASE");
        assertThat(phraseOfDay.phraseOfToday().orElseThrow().id()).isEqualTo(only);
    }

    @Test
    void onlyActiveMembersPassTheGuard() {
        long user = member();
        long moderator = user("MODERATOR", "ACTIVE");
        assertThat(guard.member(principal(user, "USER"))).isEqualTo(user);
        assertThat(guard.isMember(user)).isTrue();
        assertThat(guard.isMember(moderator)).isFalse();
        assertThatThrownBy(() -> guard.member(null))
                .isInstanceOf(ApiException.class).extracting("status").hasToString("401 UNAUTHORIZED");
        assertThatThrownBy(() -> guard.member(principal(moderator, "MODERATOR")))
                .isInstanceOf(ApiException.class).hasMessage(MemberGuard.NO_PERMISSION);
    }

    private void pointLine(long user, int delta, String reason, String refType, Long refId, java.time.Instant at) {
        jdbc.update("""
                INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""", user, delta, reason, refType, refId,
                Timestamp.from(at.truncatedTo(java.time.temporal.ChronoUnit.SECONDS)));
    }

    private static AppUserPrincipal principal(long id, String role) {
        return new AppUserPrincipal(id, "u" + id + "@test.local", "Quest Test", role, "/");
    }
}
