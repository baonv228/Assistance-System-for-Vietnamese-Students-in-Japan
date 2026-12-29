package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.feature.moderation.KeywordHits.Hits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The counters of the banned keywords in the real {@code usage_counters}: Japan dates, the 30 days read, the 90 days
 * kept, two servers writing at once, a missing table. Same properties as {@code AdminConfigFlowTest}, so both share one
 * Spring context and the database {@code asvsj_admin_config_test}; the days are in 2031, far from what others count.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_admin_config_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class KeywordHitsFlowTest {

    private static final LocalDate DAY = LocalDate.of(2031, 5, 10);

    /** A clock the test moves. */
    private static final class Hand extends Clock {

        private volatile Instant now;

        Hand(String instant) {
            now = Instant.parse(instant);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KeywordHits bean;

    /** 10/5/2031 12:00 in Japan. */
    private final Hand clock = new Hand("2031-05-10T03:00:00Z");
    private KeywordHits hits;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM usage_counters WHERE usage_date >= '2031-01-01'");
        hits = new KeywordHits(jdbc, clock);
    }

    private void row(LocalDate day, long ownerKey, String counter, int amount) {
        jdbc.update("INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES (?, ?, NULL, ?, ?)",
                Date.valueOf(day), ownerKey, counter, amount);
    }

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT CAST(usage_date AS CHAR) AS day, owner_key, user_id, counter, amount"
                + " FROM usage_counters WHERE usage_date >= '2031-01-01' ORDER BY usage_date, counter");
    }

    @Test
    void theHitsOfAJapanDayAreOneServerRowEach() {
        hits.blocked(41);
        hits.held(41);
        clock.now = Instant.parse("2031-05-10T14:59:59Z");             // 23:59:59 in Japan
        hits.blocked(41);
        clock.now = Instant.parse("2031-05-10T15:00:00Z");             // 11/5, 00:00
        hits.blocked(41);
        hits.flush();
        hits.held(41);
        hits.flush();                                                  // adds to rows that are there

        assertThat(rows()).extracting(r -> r.get("day") + " " + r.get("owner_key") + " " + r.get("user_id") + " "
                + r.get("counter") + " " + r.get("amount")).containsExactly(
                "2031-05-10 0 null KW_BLOCK_41 2",
                "2031-05-10 0 null KW_HOLD_41 1",
                "2031-05-11 0 null KW_BLOCK_41 1",
                "2031-05-11 0 null KW_HOLD_41 1");
        assertThat(hits.last30Days()).isEqualTo(Map.of(41L, new Hits(3, 2)));
    }

    @Test
    void thirtyDaysAreReadWithWhatIsNotWrittenYet() {
        row(DAY.minusDays(29), 0, "KW_BLOCK_41", 5);
        row(DAY.minusDays(30), 0, "KW_BLOCK_41", 100);                 // the day before the window
        row(DAY, 0, "KWXBLOCK_41", 7);                                 // "_" of the prefix is no wildcard
        row(DAY, 0, "KW_BLOCK_", 7);                                   // no keyword
        row(DAY, 0, "KW_OTHER_41", 7);
        hits.blocked(41);
        hits.held(42);
        assertThat(hits.last30Days()).isEqualTo(Map.of(41L, new Hits(6, 0), 42L, new Hits(0, 1)));
    }

    @Test
    void rowsOlderThanNinetyDaysAreDeletedAndNoOthers() {
        row(DAY.minusDays(91), 0, "KW_BLOCK_41", 1);
        row(DAY.minusDays(90), 0, "KW_HOLD_41", 1);
        row(DAY.minusDays(91), 0, "GEMINI_TEXT_JUDGE", 1);
        hits.deleteOld();
        assertThat(rows()).extracting(r -> r.get("counter")).containsExactlyInAnyOrder("KW_HOLD_41",
                "GEMINI_TEXT_JUDGE");
    }

    @Test
    void twoServersWritingTheSameRowsAddUp() throws Exception {
        KeywordHits other = new KeywordHits(jdbc, clock);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> servers = List.of(pool.submit(() -> count(hits)), pool.submit(() -> count(other)));
            for (Future<?> server : servers) {
                server.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows()).hasSize(20).allSatisfy(r -> assertThat(((Number) r.get("amount")).intValue()).isEqualTo(60));
    }

    private static void count(KeywordHits server) {
        for (int round = 0; round < 30; round++) {
            for (int id = 41; id <= 60; id++) {
                server.blocked(id);
            }
            server.flush();
        }
    }

    @Test
    void aMissingTableBreaksNothingAndTheHitsComeLater() {
        hits.blocked(41);
        jdbc.execute("RENAME TABLE usage_counters TO usage_counters_away");
        try {
            hits.flush();
            hits.held(41);
            assertThat(hits.last30Days()).isEqualTo(Map.of(41L, new Hits(1, 1)));
            hits.deleteOld();
        } finally {
            jdbc.execute("RENAME TABLE usage_counters_away TO usage_counters");
        }
        hits.flush();
        assertThat(rows()).hasSize(2);
        assertThat(hits.last30Days()).isEqualTo(Map.of(41L, new Hits(1, 1)));
    }

    @Test
    void theApplicationHasOneWithTheRealClock() {
        assertThat(bean.last30Days()).isNotNull();
    }
}
