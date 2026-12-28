package com.sep490.vsa.feature.work;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Whether this database has run {@code V45__work_payroll_settings.sql} (contract §6.6): the three JSON columns
 * {@code work_places.payroll_settings}, {@code work_member_settings.tax_settings}, {@code work_pay_records.deductions}.
 * The shared server database keeps Flyway off, so the code may run before V45 is applied there: then only the payroll
 * features answer 503 WMSG-11, pay-record reads never select {@code deductions}, and everything else works as before.
 * <p>
 * Read from {@code information_schema.COLUMNS} of the current schema. "Ready" is kept for good once seen; while a column
 * is missing the answer is kept for {@link #RECHECK} and asked again after it (the application's clock). One WARN line
 * per start names the missing columns (never anything of a member).
 */
@Component
public class WorkPayrollSchema {

    /** How long a "missing" answer is kept before the next look. */
    static final Duration RECHECK = Duration.ofMinutes(1);

    /** The columns V45 adds, as "table.column". */
    static final List<String> COLUMNS = List.of("work_places.payroll_settings",
            "work_member_settings.tax_settings", "work_pay_records.deductions");

    private static final Logger log = LoggerFactory.getLogger(WorkPayrollSchema.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AtomicBoolean warned = new AtomicBoolean();

    private volatile boolean ready;
    /** When the columns were last found missing; null = never looked (or {@link #forget()}). */
    private volatile Instant missingSince;

    public WorkPayrollSchema(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** True when the three columns exist. */
    public boolean ready() {
        if (ready) {
            return true;
        }
        Instant now = clock.instant();
        Instant last = missingSince;
        if (last != null && !now.isBefore(last) && now.isBefore(last.plus(RECHECK))) {
            return false;
        }
        Set<String> found = new HashSet<>(jdbc.queryForList("""
                SELECT CONCAT(TABLE_NAME, '.', COLUMN_NAME) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME IN ('work_places', 'work_member_settings', 'work_pay_records')
                  AND COLUMN_NAME IN ('payroll_settings', 'tax_settings', 'deductions')""", String.class));
        if (found.containsAll(COLUMNS)) {
            ready = true;
            missingSince = null;
            return true;
        }
        missingSince = now;
        if (warned.compareAndSet(false, true)) {
            List<String> missing = COLUMNS.stream().filter(c -> !found.contains(c)).toList();
            log.warn("Part-time work payroll (/api/me/work/payroll, /tax-settings, pay-record deductions): {} missing "
                    + "in this database; apply V45__work_payroll_settings.sql with Flyway", missing);
        }
        return false;
    }

    /** 503 WMSG-11 unless {@link #ready()}. */
    public void requireReady() {
        if (!ready()) {
            throw WorkException.notMigrated();
        }
    }

    /** Forgets every answer and the WARN already written, as after a new start (tests that change the columns). */
    void forget() {
        ready = false;
        missingSince = null;
        warned.set(false);
    }
}
