package com.sep490.vsa.feature.quest;

import com.sep490.vsa.feature.quest.QuestDtos.QuestPointsSummary;
import com.sep490.vsa.feature.quest.QuestDtos.Wallet;
import com.sep490.vsa.feature.user.PointService;
import com.sep490.vsa.feature.user.Ranks;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

/**
 * The rank points of "Nhiệm vụ hằng ngày" (block K2, V36: the quests pay rank points, the "xu" are gone). Every payment
 * is a {@code point_transactions} line written through {@link PointService} (so {@code users.points} and "Lịch sử điểm"
 * follow), with one of three reasons:
 * <ul>
 *   <li>{@link #QUEST_DONE}, ref {@link #REF_QUEST} = the quest row ({@code user_daily_quests.id});</li>
 *   <li>{@link #QUEST_DAY_DONE} (every quest of the day done) and {@link #QUEST_STREAK} (every {@code streak-every}th
 *       day in a row), ref {@link #REF_QUEST_DAY} = the done day ({@code user_quest_days.id}).</li>
 * </ul>
 * Each reward pays once: checked here under the Member's users row lock (held by every caller), with the unique key
 * {@code uq_points_quest_reward (user_id, reason, quest_reward_ref)} as the safety net. All three together, with the
 * points bought with xu in the same Japan month before K2 ({@code COIN_EXCHANGE}, so nobody gets more in the month of
 * the deploy), are at most {@code points-month-cap} a Japan month: what passes the cap is not paid, and a 0 writes no
 * line (the quest is still completed with 0).
 */
@Component
public class QuestPoints {

    /** Reasons of the quest point lines. */
    public static final String QUEST_DONE = "QUEST_DONE";
    public static final String QUEST_DAY_DONE = "QUEST_DAY_DONE";
    public static final String QUEST_STREAK = "QUEST_STREAK";
    /** ref_type of a QUEST_DONE line (ref_id = user_daily_quests.id). */
    public static final String REF_QUEST = "QUEST";
    /** ref_type of QUEST_DAY_DONE and QUEST_STREAK lines (ref_id = user_quest_days.id). */
    public static final String REF_QUEST_DAY = "QUEST_DAY";
    /** The three reasons, in the order above. */
    public static final List<String> REASONS = List.of(QUEST_DONE, QUEST_DAY_DONE, QUEST_STREAK);
    /** Points bought with xu before K2: no new line is written, but those of this month count toward the cap. */
    static final String COIN_EXCHANGE = "COIN_EXCHANGE";

    private final JdbcTemplate jdbc;
    private final PointService points;
    private final QuestSettings settings;
    private final Clock clock;

    public QuestPoints(JdbcTemplate jdbc, PointService points, QuestSettings settings, Clock clock) {
        this.jdbc = jdbc;
        this.points = points;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Quest points received in the current Japan month (QUEST_DONE, QUEST_DAY_DONE, QUEST_STREAK and COIN_EXCHANGE
     * lines). {@code created_at} is cut to the second by {@link PointService}, so 23:59:59.6 of the last day stays in
     * the month.
     */
    @Transactional(readOnly = true)
    public int thisMonth(long userId) {
        ZoneId zone = settings.zoneId();
        YearMonth month = YearMonth.now(clock.withZone(zone));
        Instant from = month.atDay(1).atStartOfDay(zone).toInstant();
        Instant to = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
        Integer sum = jdbc.queryForObject("""
                SELECT COALESCE(SUM(delta), 0) FROM point_transactions
                WHERE user_id = ? AND reason IN (?, ?, ?, ?) AND created_at >= ? AND created_at < ?""",
                Integer.class, userId, QUEST_DONE, QUEST_DAY_DONE, QUEST_STREAK, COIN_EXCHANGE,
                Timestamp.from(from), Timestamp.from(to));
        return sum == null ? 0 : sum;
    }

    /** 0:00 Japan time on the 1st of next month, when the monthly cap starts again. */
    public Instant monthResetAt() {
        ZoneId zone = settings.zoneId();
        return YearMonth.now(clock.withZone(zone)).plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
    }

    /** Points still allowed this Japan month under the cap (never below 0). */
    @Transactional(readOnly = true)
    public int roomThisMonth(long userId) {
        return Math.max(0, settings.getPointsMonthCap() - thisMonth(userId));
    }

    /**
     * Pays one reward once: 0 when a line of this (user, reason, ref) exists already; else {@code min(reward, room)}
     * points through {@link PointService} (nothing written for 0). The caller holds the Member's users row lock and
     * passes the room it has left this month ({@link #roomThisMonth}). Returns the points paid.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int pay(long userId, int reward, String reason, String refType, long refId, int roomLeft) {
        if (paidBefore(userId, reason, refId)) {
            return 0;
        }
        int paid = Math.max(0, Math.min(reward, Math.max(0, roomLeft)));
        if (paid > 0) {
            points.add(userId, paid, reason, refType, refId);
        }
        return paid;
    }

    /** Whether a line of this reward was written already (the index of {@code uq_points_quest_reward}). */
    private boolean paidBefore(long userId, String reason, long refId) {
        Integer lines = jdbc.queryForObject("""
                SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = ? AND quest_reward_ref = ?""",
                Integer.class, userId, reason, refId);
        return lines != null && lines > 0;
    }

    /** Points of the day bonus (QUEST_DAY_DONE) paid for this Japan day (0 when capped or not done). */
    @Transactional(readOnly = true)
    public int bonusPaidOn(long userId, LocalDate day) {
        Integer sum = jdbc.queryForObject("""
                SELECT COALESCE(SUM(t.delta), 0) FROM user_quest_days d
                JOIN point_transactions t ON t.user_id = d.user_id AND t.reason = ? AND t.quest_reward_ref = d.id
                WHERE d.user_id = ? AND d.quest_date = ?""", Integer.class, QUEST_DAY_DONE, userId, Date.valueOf(day));
        return sum == null ? 0 : sum;
    }

    /** The month's quest points as the API shows them ({@code questPoints}). */
    @Transactional(readOnly = true)
    public QuestPointsSummary summary(long userId) {
        int cap = Math.max(0, settings.getPointsMonthCap());
        int received = thisMonth(userId);
        return new QuestPointsSummary(received, cap, Math.max(0, cap - received), monthResetAt());
    }

    /**
     * The old "Ví xu" with the xu at 0, for the mobile app builds that still read {@code wallet}: the real points and
     * rank, and when the month starts again.
     */
    @Transactional(readOnly = true)
    public Wallet compatWallet(long userId) {
        int held = jdbc.query("SELECT points FROM users WHERE id = ?", (rs, i) -> rs.getInt(1), userId)
                .stream().findFirst().orElse(0);
        return new Wallet(0, 0, 0, 0, 0, monthResetAt(), held, Ranks.nameOrDefault(held));
    }
}
