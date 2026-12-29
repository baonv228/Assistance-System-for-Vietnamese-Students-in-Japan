package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.common.usage.UsageCounters.ServerAmount;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * How often each banned keyword refused a text and how often it held one, a day (server rows of
 * {@code usage_counters}); never the text nor who wrote it.
 * <p>
 * The hits are added up in memory and written every {@link #FLUSH_MS} and when the server stops, so a post never waits
 * for this table and never fails because of it: a missing table or a database that does not answer keeps the hits in
 * memory (at most {@link #MAX_WAITING} day-and-keyword rows, then new rows are not counted) for the next try, with one
 * WARN line until it works again. A server that is killed loses the hits of the last {@link #FLUSH_MS}. Days are Japan
 * dates; rows older than {@link #KEEP_DAYS} days are deleted every night.
 */
@Component
public class KeywordHits {

    private static final Logger log = LoggerFactory.getLogger(KeywordHits.class);

    /** {@code usage_counters.counter} = prefix + keyword id. */
    static final String BLOCKED = "KW_BLOCK_";
    static final String HELD = "KW_HOLD_";
    /** What both begin with (and no other server counter). */
    private static final String ALL = "KW_";

    static final long FLUSH_MS = 30_000;
    /** The days {@link #last30Days} adds up, today included. */
    static final int WINDOW_DAYS = 30;
    /** Cần chốt. */
    static final int KEEP_DAYS = 90;
    static final int MAX_WAITING = 10_000;
    /** Rows written by one statement. */
    private static final int BATCH = 500;
    /** How long a reader waits for a write that is under way, so that its hits are seen exactly once. */
    private static final long READER_WAIT_MS = 2_000;
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    /** What one keyword did in the last 30 days (Japan dates). */
    public record Hits(long blocked, long held) {
    }

    private record Row(LocalDate day, String counter) {
    }

    /** Null: counted in memory only. */
    private final JdbcTemplate jdbc;
    private final Clock clock;
    /** Hits not written yet; guarded by {@code this}, which is never held during a statement. */
    private Map<Row, Long> waiting = new HashMap<>();
    /** Held while hits are on their way from {@link #waiting} to the table. */
    private final ReentrantLock writing = new ReentrantLock();
    /** True after a failed statement until one works again: one WARN per outage. */
    private volatile boolean failing;

    @Autowired
    public KeywordHits(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Counts in memory only, for tests and tools that build a {@link ContentFilter} without a database. */
    public KeywordHits() {
        this(null, Clock.systemUTC());
    }

    /** A text was refused because of this keyword. Never throws, never waits for the database. */
    public void blocked(long keywordId) {
        hit(BLOCKED, keywordId);
    }

    /** A text was held for approval because of this keyword. Never throws, never waits for the database. */
    public void held(long keywordId) {
        hit(HELD, keywordId);
    }

    /** Keyword id → its numbers of the last 30 days; a keyword without a hit is not in the map. */
    public Map<Long, Hits> last30Days() {
        LocalDate from = today().minusDays(WINDOW_DAYS - 1);
        Map<String, Long> totals;
        boolean exact = waitForWriter();
        try {
            totals = written(from);
            synchronized (this) {
                waiting.forEach((row, hits) -> {
                    if (!row.day().isBefore(from)) {
                        totals.merge(row.counter(), hits, Long::sum);
                    }
                });
            }
        } finally {
            if (exact) {
                writing.unlock();
            }
        }
        Map<Long, Hits> result = new HashMap<>();
        totals.forEach((counter, hits) -> {
            boolean held = counter.startsWith(HELD);
            Long id = hits > 0 ? keywordId(counter) : null;
            if (id != null) {
                result.merge(id, held ? new Hits(0, hits) : new Hits(hits, 0),
                        (a, b) -> new Hits(a.blocked() + b.blocked(), a.held() + b.held()));
            }
        });
        return result;
    }

    /** Writes the hits collected so far. Runs outside any transaction; what cannot be written waits for the next run. */
    @Scheduled(fixedDelay = FLUSH_MS, initialDelay = FLUSH_MS)
    public void flush() {
        if (jdbc == null) {
            return;
        }
        writing.lock();
        try {
            List<ServerAmount> rows = take();
            for (int from = 0; from < rows.size(); from += BATCH) {
                try {
                    UsageCounters.addServer(jdbc, rows.subList(from, Math.min(from + BATCH, rows.size())));
                    failing = false;
                } catch (RuntimeException e) {
                    // One statement writes all of its rows or none, so everything from here on is still to be written
                    rows.subList(from, rows.size()).forEach(row -> add(new Row(row.day(), row.counter()), row.amount()));
                    failed("written", e);
                    return;
                }
            }
        } finally {
            writing.unlock();
        }
    }

    /** The last hits are written when the server stops (this bean is closed before the database connections). */
    @PreDestroy
    void close() {
        flush();
    }

    /** Every night 3:35 Japan time: rows older than {@link #KEEP_DAYS} days. */
    @Scheduled(cron = "0 35 3 * * *", zone = "Asia/Tokyo")
    public void deleteOld() {
        if (jdbc == null) {
            return;
        }
        try {
            int deleted = UsageCounters.deleteServerBefore(jdbc, today().minusDays(KEEP_DAYS), ALL);
            if (deleted > 0) {
                log.info("Banned keyword counts: {} rows older than {} days deleted", deleted, KEEP_DAYS);
            }
        } catch (RuntimeException e) {
            failed("cleaned up", e);
        }
    }

    // ---------------------------------------------------------------- internals

    private void hit(String kind, long keywordId) {
        if (keywordId > 0) {
            add(new Row(today(), kind + keywordId), 1);
        }
    }

    private synchronized void add(Row row, long hits) {
        if (waiting.size() < MAX_WAITING || waiting.containsKey(row)) {
            waiting.merge(row, hits, Long::sum);
        }
    }

    /** Everything that waits, in the order of the table's key; {@link #waiting} starts empty again. */
    private List<ServerAmount> take() {
        Map<Row, Long> taken;
        synchronized (this) {
            taken = waiting;
            waiting = new HashMap<>();
        }
        return taken.entrySet().stream()
                .map(e -> new ServerAmount(e.getKey().day(), e.getKey().counter(), e.getValue()))
                .sorted(Comparator.comparing(ServerAmount::day).thenComparing(ServerAmount::counter)).toList();
    }

    /** What the table holds since {@code from}; nothing when it cannot be read (a changeable map). */
    private Map<String, Long> written(LocalDate from) {
        if (jdbc != null) {
            try {
                Map<String, Long> totals = UsageCounters.serverTotalsSince(jdbc, from, ALL);
                failing = false;
                return totals;
            } catch (RuntimeException e) {
                failed("read", e);
            }
        }
        return new HashMap<>();
    }

    /** True when the lock is held now; false after {@link #READER_WAIT_MS}: the numbers may then miss a few hits. */
    private boolean waitForWriter() {
        try {
            return writing.tryLock(READER_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void failed(String what, RuntimeException e) {
        if (!failing) {
            failing = true;
            log.warn("Banned keyword counts could not be {} (kept in memory and tried again; said once): {}", what,
                    e.getMessage());
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(JAPAN));
    }

    /** The keyword of a counter name; null for a name this class did not write. */
    private static Long keywordId(String counter) {
        for (String kind : List.of(BLOCKED, HELD)) {
            if (counter.startsWith(kind)) {
                try {
                    return Long.valueOf(counter.substring(kind.length()));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }
}
