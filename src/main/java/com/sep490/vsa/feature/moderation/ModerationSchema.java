package com.sep490.vsa.feature.moderation;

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
 * Whether this database has run {@code V46__suspicious_keywords_and_held_content.sql}: the level of a banned keyword and
 * the hold columns of {@code moderation_scans}. The shared server database keeps Flyway off, so the code may run before
 * V46 is applied there: then every keyword refuses the text at once, as before, nothing is ever held, and no query names
 * the new columns.
 * <p>
 * "Ready" is kept for good once seen; while a column is missing the answer is kept for {@link #RECHECK} and asked again
 * after it. One WARN line per start names the missing columns.
 */
@Component
public class ModerationSchema {

    /** How long a "missing" answer is kept before the next look. */
    static final Duration RECHECK = Duration.ofMinutes(1);

    /** The columns the code reads, as "table.column". */
    static final List<String> COLUMNS = List.of("banned_keywords.level", "moderation_scans.hold_state",
            "moderation_scans.text_hash", "moderation_scans.decided_by", "moderation_scans.decided_at");

    private static final Logger log = LoggerFactory.getLogger(ModerationSchema.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AtomicBoolean warned = new AtomicBoolean();

    private volatile boolean ready;
    /** When the columns were last found missing; null = never looked (or {@link #forget()}). */
    private volatile Instant missingSince;

    public ModerationSchema(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** True when the columns of V46 exist. */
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
                  AND TABLE_NAME IN ('banned_keywords', 'moderation_scans')
                  AND COLUMN_NAME IN ('level', 'hold_state', 'text_hash', 'decided_by', 'decided_at')""", String.class));
        if (found.containsAll(COLUMNS)) {
            ready = true;
            missingSince = null;
            return true;
        }
        missingSince = now;
        if (warned.compareAndSet(false, true)) {
            log.warn("Held content (suspicious keywords): {} missing in this database, so every banned keyword refuses "
                            + "the text at once; apply V46__suspicious_keywords_and_held_content.sql with Flyway",
                    COLUMNS.stream().filter(c -> !found.contains(c)).toList());
        }
        return false;
    }

    /** Forgets every answer and the WARN already written, as after a new start (tests that change the columns). */
    void forget() {
        ready = false;
        missingSince = null;
        warned.set(false);
    }
}
