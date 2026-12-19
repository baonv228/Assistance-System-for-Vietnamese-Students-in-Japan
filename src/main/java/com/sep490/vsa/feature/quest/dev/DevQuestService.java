package com.sep490.vsa.feature.quest.dev;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.live.LiveEvents;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.quest.QuestDtos.Today;
import com.sep490.vsa.feature.quest.QuestDtos.Wallet;
import com.sep490.vsa.feature.quest.QuestPoints;
import com.sep490.vsa.feature.quest.QuestService;
import com.sep490.vsa.feature.quest.QuestSettings;
import com.sep490.vsa.feature.quest.dev.DevQuestDtos.History;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The test-only API of "Nhiệm vụ hằng ngày" (contract 5.9), so the mobile team and the end-to-end tests can play a
 * scenario again and again: clear today's quests (and, on request, the month's quest points), make the days done
 * before today, force today's quests. Since block K2 the quests pay rank points: {@code PUT /api/dev/coins} is gone.
 * Registered only when {@link DevApiGuard} allows it (the flag AND a database on this machine), never on the shared
 * database.
 * <p>
 * Every call acts on the signed-in Member (role USER, ACTIVE; guests 401, staff MSG18 through {@link MemberGuard}) and
 * on today's Japan date of the application clock, in one READ COMMITTED transaction that locks the Member's users row
 * first, like every write of quests and quest points: a flash card answer of the same Member waits for it. A call
 * refused with 400 changes nothing (the whole transaction is rolled back).
 */
@Service
@Conditional(DevApiGuard.On.class)
public class DevQuestService {

    private static final Logger log = LoggerFactory.getLogger(DevQuestService.class);

    static final int MAX_DONE_DAYS = 365;
    static final String DONE_DAYS_INVALID = "Số ngày đã xong phải là số nguyên từ 0 đến 365.";
    /** Type of the notification of a streak milestone (written by QuestService). */
    static final String STREAK_NOTIFICATION = "QUEST_STREAK";

    private final JdbcTemplate jdbc;
    private final MemberGuard guard;
    private final QuestService quests;
    private final QuestSettings settings;
    private final QuestPoints questPoints;
    private final LiveEvents live;
    private final Clock clock;

    public DevQuestService(JdbcTemplate jdbc, MemberGuard guard, QuestService quests, QuestSettings settings,
                           QuestPoints questPoints, LiveEvents live, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.quests = quests;
        this.settings = settings;
        this.questPoints = questPoints;
        this.live = live;
        this.clock = clock;
        log.info("Test-only API /api/dev/quests/** is ON ({}=true, database on this machine).",
                DevApiGuard.FLAG);
    }

    // ---------------------------------------------------------------- DELETE /api/dev/quests/today

    /**
     * Forgets today's quests of the Member ({@link #clearDay}); the next {@code GET /api/me/quests/today} makes a new
     * set. With {@code clearMonth} the quest points of this Japan month go too ({@link #clearMonthPoints}), so an
     * end-to-end run never meets the monthly cap. Returns the old wallet shape (xu 0, the points after it).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Wallet clearToday(AppUserPrincipal me) {
        return clearToday(me, false);
    }

    /** {@link #clearToday(AppUserPrincipal)}; {@code clearMonth}: also this Japan month's quest points. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Wallet clearToday(AppUserPrincipal me, boolean clearMonth) {
        long userId = guard.lockMember(me);
        clearDay(userId, today());
        if (clearMonth) {
            clearMonthPoints(userId);
        }
        changed(userId);
        return questPoints.compatWallet(userId);
    }

    // ---------------------------------------------------------------- POST /api/dev/quests/history

    /**
     * Replaces the Member's days before today by {@code doneDays} days done right before today (today−N … today−1,
     * all done at noon Japan time, streak 1 … N, oldest 1), without quests and without points: with 6, finishing
     * today's quests reaches the 7-day milestone. 0 only removes the days before today. Today's row is kept as it is: the call is
     * meant before today's quests are done (a day already done keeps the streak it was given).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public History history(AppUserPrincipal me, JsonNode doneDaysValue) {
        long userId = guard.lockMember(me);
        Map<String, String> errors = new LinkedHashMap<>();
        Integer doneDays = wholeNumber(doneDaysValue, MAX_DONE_DAYS, "doneDays", DONE_DAYS_INVALID, errors);
        refuse(errors);
        LocalDate day = today();
        jdbc.update("DELETE FROM user_quest_days WHERE user_id = ? AND quest_date < ?", userId, Date.valueOf(day));
        Timestamp now = Timestamp.from(clock.instant());
        List<Object[]> rows = new ArrayList<>();
        for (int streak = 1; streak <= doneDays; streak++) {
            LocalDate date = day.minusDays(doneDays - streak + 1L);
            Instant noon = date.atTime(LocalTime.NOON).atZone(settings.zoneId()).toInstant();
            rows.add(new Object[] {userId, Date.valueOf(date), Timestamp.from(noon), streak, now});
        }
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO user_quest_days (user_id, quest_date, all_done_at, streak, created_at)
                    VALUES (?, ?, ?, ?, ?)""", rows);
        }
        changed(userId);
        return new History(doneDays, currentStreak(userId, day));
    }

    // ---------------------------------------------------------------- PUT /api/dev/quests/today

    /**
     * Today's quests made from exactly these codes, the fixed quest first when listed (contract 5.9): today is cleared
     * as by {@link #clearToday}, then {@link QuestService#forceToday} makes the set (targets lowered to the library as
     * usual). An unknown code, or one the Member cannot do now, answers 400 on {@code codes} naming it, and nothing
     * changes (the clearing is rolled back too). Returns the same as {@code GET /api/me/quests/today}.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Today forceToday(AppUserPrincipal me, JsonNode codesValue) {
        return forceToday(me, codesValue, false);
    }

    /** {@link #forceToday(AppUserPrincipal, JsonNode)}; {@code followInterests}: the strongest interests first. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Today forceToday(AppUserPrincipal me, JsonNode codesValue, boolean followInterests) {
        long userId = guard.lockMember(me);
        clearDay(userId, today());
        // forceToday joins this transaction and answers the day as GET /api/me/quests/today does (QuestService.today)
        return quests.forceToday(me, codes(codesValue), followInterests);
    }

    // ---------------------------------------------------------------- the work

    /**
     * Everything today's quests left, as if the Member had not studied today: the quests (their counted entries are a
     * list on the quest row), the day done, the rank points they paid (QUEST_DONE lines of those quests, QUEST_DAY_DONE
     * and QUEST_STREAK lines of that day, taken off users.points, never below 0, which also frees the monthly cap by
     * as much) and the streak milestone's notification. Flash card marks, the answer log, the phrase of the day, other
     * point lines and other days are kept.
     */
    private void clearDay(long userId, LocalDate day) {
        Date date = Date.valueOf(day);
        List<Long> questIds = jdbc.queryForList("SELECT id FROM user_daily_quests WHERE user_id = ? AND quest_date = ?",
                Long.class, userId, date);
        List<Long> dayRow = jdbc.queryForList("SELECT id FROM user_quest_days WHERE user_id = ? AND quest_date = ?",
                Long.class, userId, date);
        int paid = 0;
        for (long questId : questIds) {
            paid += deleteLines(userId, QuestPoints.QUEST_DONE, questId);
        }
        for (long id : dayRow) {
            paid += deleteLines(userId, QuestPoints.QUEST_DAY_DONE, id);
            paid += deleteLines(userId, QuestPoints.QUEST_STREAK, id);
            jdbc.update("DELETE FROM notifications WHERE user_id = ? AND type = ? AND ref_type = ? AND ref_id = ?",
                    userId, STREAK_NOTIFICATION, QuestPoints.REF_QUEST, id);
        }
        takeOff(userId, paid);
        jdbc.update("DELETE FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", userId, date);
        jdbc.update("DELETE FROM user_quest_days WHERE user_id = ? AND quest_date = ?", userId, date);
    }

    /**
     * Deletes the Member's quest point lines (QUEST_DONE, QUEST_DAY_DONE, QUEST_STREAK) of this Japan month and takes
     * their points off users.points (never below 0), so the monthly cap is free again. Lines of earlier months, the
     * points bought with xu (COIN_EXCHANGE) and every other point line stay.
     */
    private void clearMonthPoints(long userId) {
        ZoneId zone = settings.zoneId();
        YearMonth month = YearMonth.now(clock.withZone(zone));
        Timestamp from = Timestamp.from(month.atDay(1).atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant());
        Object[] args = {userId, QuestPoints.QUEST_DONE, QuestPoints.QUEST_DAY_DONE, QuestPoints.QUEST_STREAK, from, to};
        Integer paid = jdbc.queryForObject("""
                SELECT COALESCE(SUM(delta), 0) FROM point_transactions
                WHERE user_id = ? AND reason IN (?, ?, ?) AND created_at >= ? AND created_at < ?""", Integer.class, args);
        jdbc.update("""
                DELETE FROM point_transactions
                WHERE user_id = ? AND reason IN (?, ?, ?) AND created_at >= ? AND created_at < ?""", args);
        takeOff(userId, paid == null ? 0 : paid);
    }

    /** Deletes the line(s) of one quest reward; the points they gave. */
    private int deleteLines(long userId, String reason, long refId) {
        Integer paid = jdbc.queryForObject("""
                SELECT COALESCE(SUM(delta), 0) FROM point_transactions
                WHERE user_id = ? AND reason = ? AND quest_reward_ref = ?""", Integer.class, userId, reason, refId);
        jdbc.update("DELETE FROM point_transactions WHERE user_id = ? AND reason = ? AND quest_reward_ref = ?",
                userId, reason, refId);
        return paid == null ? 0 : paid;
    }

    /** Takes points off the Member (never below 0, like PointService). */
    private void takeOff(long userId, int points) {
        if (points != 0) {
            jdbc.update("UPDATE users SET points = GREATEST(0, points - ?) WHERE id = ?", points, userId);
        }
    }

    /** The streak of contract 3.6: today's when today is done, else yesterday's when yesterday is done, else 0. */
    private int currentStreak(long userId, LocalDate day) {
        Map<LocalDate, Integer> done = new LinkedHashMap<>();
        jdbc.query("""
                SELECT quest_date, COALESCE(streak, 1) FROM user_quest_days
                WHERE user_id = ? AND quest_date BETWEEN ? AND ? AND all_done_at IS NOT NULL""",
                (rs, i) -> done.put(rs.getObject(1, LocalDate.class), rs.getInt(2)),
                userId, Date.valueOf(day.minusDays(1)), Date.valueOf(day));
        return done.getOrDefault(day, done.getOrDefault(day.minusDays(1), 0));
    }

    // ---------------------------------------------------------------- reading the request

    /**
     * A JSON whole number between 0 and {@code max}; anything else (missing, null, text, 2.5, true…) is put in
     * {@code errors} on {@code field}.
     */
    private static Integer wholeNumber(JsonNode value, int max, String field, String message,
                                       Map<String, String> errors) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < 0 || value.intValue() > max) {
            errors.put(field, message);
            return null;
        }
        return value.intValue();
    }

    /** The codes as given; a missing or non-list value is no code at all (QuestService answers on "codes"). */
    private static List<String> codes(JsonNode value) {
        List<String> codes = new ArrayList<>();
        if (value != null && value.isArray()) {
            value.forEach(code -> codes.add(code.isTextual() ? code.asText() : code.toString()));
        }
        return codes;
    }

    private static void refuse(Map<String, String> errors) {
        if (!errors.isEmpty()) {
            throw ApiException.invalid(errors.values().iterator().next(), errors);
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(settings.zoneId()));
    }

    /** The Member's other pages and devices read their quests and wallet again. */
    private void changed(long userId) {
        live.publish(userId, "quest", Map.of());
    }
}
