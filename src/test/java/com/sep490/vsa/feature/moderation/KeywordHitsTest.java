package com.sep490.vsa.feature.moderation;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sep490.vsa.feature.moderation.KeywordHits.Hits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The counting in memory, without a database: {@link Table} stands in for {@code usage_counters} and can be made to
 * fail. The real statements are in {@code KeywordHitsFlowTest}.
 */
class KeywordHitsTest {

    private static final Clock NOON = Clock.fixed(Instant.parse("2026-12-27T03:00:00Z"), ZoneOffset.UTC);

    /** Adds up the rows of the upsert; {@code down} makes every statement fail. */
    private static final class Table extends JdbcTemplate {

        final Map<String, Long> rows = new TreeMap<>();
        volatile boolean down;
        /** Fails this many statements from now on after letting {@code pass} through. */
        volatile int pass = Integer.MAX_VALUE;
        int statements;

        @Override
        public synchronized int update(String sql, Object... args) {
            check();
            for (int i = 0; i < args.length; i += 3) {
                rows.merge(args[i] + " " + args[i + 1], ((Number) args[i + 2]).longValue(), Long::sum);
            }
            return args.length / 3;
        }

        @Override
        @SuppressWarnings("unchecked")
        public synchronized <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            check();
            Map<String, Long> totals = new TreeMap<>();
            rows.forEach((key, amount) -> {
                String[] parts = key.split(" ");
                if (!Date.valueOf(parts[0]).before((Date) args[0])) {
                    totals.merge(parts[1], amount, Long::sum);
                }
            });
            return (List<T>) new ArrayList<>(totals.entrySet());
        }

        private void check() {
            statements++;
            if (down || pass-- <= 0) {
                throw new DataAccessResourceFailureException("Table 'usage_counters' doesn't exist");
            }
        }
    }

    private final Table table = new Table();
    private final KeywordHits hits = new KeywordHits(table, NOON);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @BeforeEach
    void listen() {
        logged.start();
        logger().addAppender(logged);
    }

    @AfterEach
    void stopListening() {
        logger().detachAppender(logged);
    }

    private static ch.qos.logback.classic.Logger logger() {
        return (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(KeywordHits.class);
    }

    @Test
    void hitsAreCountedInMemoryAndWrittenTogether() {
        hits.blocked(7);
        hits.blocked(7);
        hits.held(7);
        hits.held(12);
        assertThat(table.statements).as("a post never waits for the table").isZero();
        assertThat(hits.last30Days()).isEqualTo(Map.of(7L, new Hits(2, 1), 12L, new Hits(0, 1)));

        table.statements = 0;
        hits.flush();
        assertThat(table.statements).isEqualTo(1);
        assertThat(table.rows).isEqualTo(Map.of("2026-12-27 KW_BLOCK_7", 2L, "2026-12-27 KW_HOLD_7", 1L,
                "2026-12-27 KW_HOLD_12", 1L));
        assertThat(hits.last30Days()).as("written once, seen once")
                .isEqualTo(Map.of(7L, new Hits(2, 1), 12L, new Hits(0, 1)));
        hits.flush();
        assertThat(table.rows).containsEntry("2026-12-27 KW_BLOCK_7", 2L);
    }

    @Test
    void aFailedWriteKeepsTheHitsAndIsSaidOnce() {
        table.down = true;
        hits.blocked(7);
        hits.flush();
        hits.blocked(7);
        hits.flush();
        assertThat(hits.last30Days()).as("what memory holds").isEqualTo(Map.of(7L, new Hits(2, 0)));
        hits.deleteOld();
        assertThat(logged.list).hasSize(1);

        table.down = false;
        hits.flush();
        assertThat(table.rows).isEqualTo(Map.of("2026-12-27 KW_BLOCK_7", 2L));
        hits.flush();
        assertThat(table.rows).as("never written twice").isEqualTo(Map.of("2026-12-27 KW_BLOCK_7", 2L));

        table.down = true;                                            // a new outage is said again
        hits.blocked(7);
        hits.flush();
        assertThat(logged.list).hasSize(2);
    }

    @Test
    void aWriteThatFailsHalfwayLosesAndRepeatsNothing() {
        for (int id = 1; id <= 1_200; id++) {
            hits.blocked(id);
        }
        table.pass = 1;                                               // the first 500 rows go in, the next batch fails
        hits.flush();
        assertThat(table.rows).hasSize(500);
        table.pass = Integer.MAX_VALUE;
        assertThat(hits.last30Days()).hasSize(1_200).allSatisfy((id, h) -> assertThat(h).isEqualTo(new Hits(1, 0)));
        hits.flush();
        assertThat(table.rows).hasSize(1_200).allSatisfy((row, amount) -> assertThat(amount).isEqualTo(1));
    }

    @Test
    void memoryIsBoundedWhileTheTableIsMissing() {
        table.down = true;
        for (int id = 1; id <= KeywordHits.MAX_WAITING + 500; id++) {
            hits.held(id);
        }
        hits.held(1);                                                 // a row that is there still counts
        hits.flush();
        Map<Long, Hits> all = hits.last30Days();
        assertThat(all).hasSize(KeywordHits.MAX_WAITING);
        assertThat(all.get(1L)).isEqualTo(new Hits(0, 2));
    }

    @Test
    void manyPostsAtOnceWhileTheTableIsWrittenLoseNothing() throws Exception {
        int threads = 8;
        int each = 5_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads + 1);
        CountDownLatch done = new CountDownLatch(threads);
        try {
            List<Future<?>> work = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                work.add(pool.submit(() -> {
                    for (int i = 0; i < each; i++) {
                        hits.blocked(1 + i % 5);
                        hits.held(1);
                    }
                    done.countDown();
                }));
            }
            Future<?> writer = pool.submit(() -> {
                while (done.getCount() > 0) {
                    table.pass = 3;                                   // now and then a statement fails
                    hits.flush();
                    hits.last30Days();
                    table.pass = 0;
                    hits.flush();
                }
            });
            for (Future<?> w : work) {
                w.get(60, TimeUnit.SECONDS);
            }
            writer.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        table.pass = Integer.MAX_VALUE;
        hits.flush();
        Map<Long, Hits> all = hits.last30Days();
        assertThat(all.values().stream().mapToLong(Hits::blocked).sum()).isEqualTo((long) threads * each);
        assertThat(all.get(1L).held()).isEqualTo((long) threads * each);
    }

    @Test
    void theLastHitsAreWrittenWhenTheServerStops() {
        hits.held(3);
        hits.close();
        assertThat(table.rows).isEqualTo(Map.of("2026-12-27 KW_HOLD_3", 1L));
    }

    @Test
    void anUnknownKeywordIsNotCounted() {
        hits.blocked(0);
        hits.held(-1);
        assertThat(hits.last30Days()).isEmpty();
    }

    @Test
    void withoutADatabaseItCountsInMemoryOnly() {
        KeywordHits memory = new KeywordHits();
        memory.blocked(5);
        memory.flush();
        memory.deleteOld();
        memory.close();
        assertThat(memory.last30Days()).isEqualTo(Map.of(5L, new Hits(1, 0)));
        assertThat(logged.list).isEmpty();
    }
}
