package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.work.WorkAlertRepository.PendingStats;
import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.WorkSettingsRepository.SettingsRow;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WorkWarning;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reminders of "Sổ làm thêm" on the notification bell (Phase 1b, BR-W23, D-24, contract §8): every day at 9:00 Japan
 * time each Member with a place not archived and reminders on (the default) is told, in one notification without hours
 * or money,
 * <ul>
 *   <li>LIMIT: the schedule of the next 14 days passes a limit (forecast LIMIT_EXCEEDED of TERM_WEEK or VACATION_DAY on
 *       a window ending in [today, today + 13]); a week (Monday of the window's last date) is told once, again only at
 *       a higher severity;</li>
 *   <li>PENDING: shifts wait for confirmation, the first of them ended at least 24 hours ago; at most once a week.</li>
 * </ul>
 * What was told is kept in {@code work_books.alert_marks}; marks older than {@value #KEEP_DAYS} days are deleted by the same
 * run. Each member runs in its own READ COMMITTED transaction: the users row FOR UPDATE first (role and status read
 * again), then the settings row, like every write of the module. The only log line holds counts (and the id of a
 * member whose check failed).
 */
@Component
public class WorkAlertJob {

    private static final Logger log = LoggerFactory.getLogger(WorkAlertJob.class);

    static final String TYPE = "WORK_ALERT";
    static final String REF_TYPE = "WORK";
    static final String PREFIX = "Sổ làm thêm: ";
    /** Windows ending in [today, today + 13] (the next 14 days). */
    static final int HORIZON_DAYS = 13;
    static final Duration PENDING_AFTER = Duration.ofHours(24);
    static final int PENDING_EVERY_DAYS = 7;
    static final int KEEP_DAYS = 60;
    static final Set<String> LIMIT_RULES = Set.of(RuleBook.TERM_WEEK, RuleBook.VACATION_DAY);
    /** Stored on PENDING marks (the column needs a value; nothing reads it). */
    static final String PENDING_SEVERITY = "INFO";

    /** What one member's check did. */
    public enum Outcome {
        /** Not checked: not an active Member, reminders off, already told today or no place in use. */
        SKIPPED,
        /** Checked, nothing new to tell. */
        NOTHING,
        LIMIT,
        PENDING,
        /** LIMIT and PENDING in one notification. */
        BOTH;

        boolean sent() {
            return this == LIMIT || this == PENDING || this == BOTH;
        }
    }

    /** Counts of one run (the log line). */
    public record Result(int checked, int notified, int limit, int pending, int failed, int marksDeleted) {
    }

    private final AtomicBoolean notMigratedLogged = new AtomicBoolean();
    private final WorkAlertRepository alerts;
    private final WorkSettingsRepository settings;
    private final WorkEvaluator evaluator;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean moduleEnabled;
    private final boolean alertsEnabled;

    public WorkAlertJob(WorkAlertRepository alerts, WorkSettingsRepository settings, WorkEvaluator evaluator,
                        NotificationService notifications, PlatformTransactionManager transactionManager, Clock clock,
                        @Value("${app.work.enabled:true}") boolean moduleEnabled,
                        @Value("${app.work.alerts.enabled:true}") boolean alertsEnabled) {
        this.alerts = alerts;
        this.settings = settings;
        this.evaluator = evaluator;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.moduleEnabled = moduleEnabled;
        this.alertsEnabled = alertsEnabled;
    }

    /** 9:00 Japan time, only with {@code app.work.enabled} and {@code app.work.alerts.enabled} (both default true). */
    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Tokyo")
    public void daily() {
        if (!moduleEnabled || !alertsEnabled) {
            return;
        }
        try {
            runFor(WorkTime.today(clock));
        } catch (DataAccessException e) {
            String missing = WorkSqlErrors.missingPart(e);
            if (missing == null) {
                log.warn("Part-time work reminders failed: {}", e.getClass().getSimpleName());
            } else if (notMigratedLogged.compareAndSet(false, true)) {
                log.warn("Part-time work reminders: {} does not exist in this database; apply every "
                        + "migration up to V48 (work_books_and_work_rules) with Flyway", missing);
            }
        }
    }

    /** Every member to check on {@code today} (see {@link WorkAlertRepository#candidates}), then the old marks. */
    public Result runFor(LocalDate today) {
        List<Long> members = alerts.candidates(today);
        int checked = 0;
        int notified = 0;
        int limit = 0;
        int pending = 0;
        int failed = 0;
        for (long userId : members) {
            try {
                Outcome outcome = runForMember(userId, today);
                if (outcome != Outcome.SKIPPED) {
                    checked++;
                }
                if (outcome.sent()) {
                    notified++;
                }
                if (outcome == Outcome.LIMIT || outcome == Outcome.BOTH) {
                    limit++;
                }
                if (outcome == Outcome.PENDING || outcome == Outcome.BOTH) {
                    pending++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("Part-time work reminder of user {} failed: {}", userId, e.getClass().getSimpleName());
            }
        }
        Integer deleted = tx.execute(status -> alerts.deleteMarksBefore(today.minusDays(KEEP_DAYS)));
        Result result = new Result(checked, notified, limit, pending, failed, deleted == null ? 0 : deleted);
        log.info("Part-time work reminders: {} members checked, {} notified ({} limit, {} pending), {} failed, "
                + "{} old marks deleted", result.checked(), result.notified(), result.limit(), result.pending(),
                result.failed(), result.marksDeleted());
        return result;
    }

    /** One member's check on {@code today}, in its own transaction (tests call it directly). */
    public Outcome runForMember(long userId, LocalDate today) {
        Outcome outcome = tx.execute(status -> check(userId, today));
        return outcome == null ? Outcome.SKIPPED : outcome;
    }

    private Outcome check(long userId, LocalDate today) {
        if (!alerts.lockMember(userId)) {
            return Outcome.SKIPPED;
        }
        SettingsRow row = settings.lock(userId).orElse(null);
        if (row != null && (!row.alertsEnabled() || today.equals(row.lastAlertOn()))) {
            return Outcome.SKIPPED;
        }
        if (!alerts.hasActivePlace(userId)) {
            return Outcome.SKIPPED;
        }
        Instant now = clock.instant();
        List<WorkWarning> windows = newLimitWindows(userId, today, now);
        PendingStats stats = alerts.pending(userId, now);
        boolean pendingNew = stats.count() > 0 && stats.oldestEnd() != null
                && !stats.oldestEnd().isAfter(now.minus(PENDING_AFTER))
                && !alerts.pendingToldAfter(userId, today.minusDays(PENDING_EVERY_DAYS));
        if (windows.isEmpty() && !pendingNew) {
            return Outcome.NOTHING;
        }
        notifications.send(userId, TYPE, content(windows, pendingNew ? stats.count() : 0), REF_TYPE, null);
        Instant at = now.truncatedTo(ChronoUnit.SECONDS);
        Set<LocalDate> weeks = new LinkedHashSet<>();
        windows.forEach(w -> weeks.add(WorkTime.monday(w.to())));
        for (LocalDate monday : weeks) {
            alerts.saveMark(userId, WorkAlertRepository.LIMIT, monday, Severity.LIMIT_EXCEEDED.name(), at);
        }
        if (pendingNew) {
            alerts.saveMark(userId, WorkAlertRepository.PENDING, today, PENDING_SEVERITY, at);
        }
        settings.saveLastAlertOn(userId, today);
        if (!windows.isEmpty() && pendingNew) {
            return Outcome.BOTH;
        }
        return windows.isEmpty() ? Outcome.PENDING : Outcome.LIMIT;
    }

    /**
     * The windows of the next 14 days whose forecast passes TERM_WEEK or VACATION_DAY and whose week was not told yet
     * (or told at a lower severity), earliest first.
     */
    private List<WorkWarning> newLimitWindows(long userId, LocalDate today, Instant now) {
        LocalDate last = today.plusDays(HORIZON_DAYS);
        State state = evaluator.load(userId, today, last, now);
        Evaluation evaluation = evaluator.evaluate(state.context(), List.of(new DateRange(today, last)));
        List<WorkWarning> over = evaluation.warnings().stream()
                .filter(w -> w.severity() == Severity.LIMIT_EXCEEDED && LIMIT_RULES.contains(w.ruleCode()))
                .filter(w -> w.from() != null && w.to() != null && !w.to().isBefore(today) && !w.from().isAfter(last))
                .toList();
        if (over.isEmpty()) {
            return over;
        }
        Set<LocalDate> weeks = new LinkedHashSet<>();
        over.forEach(w -> weeks.add(WorkTime.monday(w.to())));
        Map<LocalDate, String> told = alerts.limitMarks(userId, weeks);
        List<WorkWarning> fresh = new ArrayList<>();
        for (WorkWarning w : over) {
            String stored = told.get(WorkTime.monday(w.to()));
            if (stored == null || severity(stored).compareTo(Severity.LIMIT_EXCEEDED) < 0) {
                fresh.add(w);
            }
        }
        fresh.sort(Comparator.comparing(WorkWarning::from).thenComparing(WorkWarning::to));
        return fresh;
    }

    /**
     * The notification (no hours, no money; contract §8): LIMIT "Sổ làm thêm: lịch dự kiến {range} [và {n} khoảng
     * khác] vượt giới hạn giờ làm, hãy xem lại.", PENDING "Sổ làm thêm: bạn có {n} ca đã qua chưa xác nhận giờ làm
     * thực tế.", both = the LIMIT sentence + " " + the PENDING sentence without its "Sổ làm thêm: ", starting "Bạn".
     */
    static String content(List<WorkWarning> windows, int pendingCount) {
        String limit = null;
        if (!windows.isEmpty()) {
            WorkWarning first = windows.get(0);
            int others = windows.size() - 1;
            limit = PREFIX + "lịch dự kiến " + WorkFormat.range(first.from(), first.to())
                    + (others > 0 ? " và " + others + " khoảng khác" : "") + " vượt giới hạn giờ làm, hãy xem lại.";
        }
        String pending = pendingCount > 0
                ? "bạn có " + pendingCount + " ca đã qua chưa xác nhận giờ làm thực tế." : null;
        if (limit != null && pending != null) {
            return limit + " B" + pending.substring(1);
        }
        return limit != null ? limit : PREFIX + pending;
    }

    private static Severity severity(String stored) {
        try {
            return Severity.valueOf(stored);
        } catch (IllegalArgumentException | NullPointerException e) {
            return Severity.NORMAL;
        }
    }
}
