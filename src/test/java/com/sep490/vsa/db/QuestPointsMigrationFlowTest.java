package com.sep490.vsa.db;

import com.sep490.vsa.feature.user.Ranks;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Block K2 of the database refactor (docs/database/rut-gon-50-bang), migration V36: quests pay rank points, the
 * entries a quest counted move from {@code user_quest_items} into the JSON list {@code user_daily_quests
 * .counted_phrase_ids}, and {@code point_transactions} gets the unique key {@code uq_points_quest_reward}. Expand only:
 * {@code users.coins}, {@code coin_transactions}, {@code user_quest_items}, {@code user_daily_quests.coins} and
 * {@code ranks} stay for the code deployed before K2 (dropped by contract/K2.sql).
 * <p>
 * Runs Flyway on a fresh random schema of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as K1MigrationFlowTest): up to V34 with rows in the old tables, then up to V36 (an
 * explicit target, so a later block's V37+ never runs here; K1's V35 runs in between and is not checked). The schema
 * is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class QuestPointsMigrationFlowTest {

    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;
    /** MySQL "Duplicate entry ... for key ...". */
    private static final int DUPLICATE_KEY = 1062;

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v36CopiesTheCountedEntriesAddsThePointColumnsAndKeepsTheOldObjects() {
        String s = "asvsj_k2_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            // (a) At V34: two members with xu, four entries, quests with items counted out of id order, a quest
            // without items, another member's LEARN_NEW quest, a done day, xu lines and point lines
            flyway(s, "34").migrate();
            seed(s);
            Map<Long, List<Long>> items = itemsByQuest(s);
            assertThat(items).containsOnlyKeys(7001L, 7002L, 7004L);
            long coinRows = count("SELECT COUNT(*) FROM `" + s + "`.coin_transactions");
            String coins = jdbc.queryForObject("SELECT GROUP_CONCAT(id, ':', coins ORDER BY id) FROM `" + s + "`.users",
                    String.class);
            long pointRows = count("SELECT COUNT(*) FROM `" + s + "`.point_transactions");

            // (b) V36 (with V35 of K1 before it)
            MigrateResult result = flyway(s, "36").migrate();
            assertThat(result.migrationsExecuted).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT success FROM `" + s + "`.flyway_schema_history WHERE version = '36'",
                    Boolean.class)).isTrue();

            // (c) Every item is in its quest's list, each once; a quest without items keeps NULL; points 0 everywhere
            for (Map.Entry<Long, List<Long>> quest : items.entrySet()) {
                assertThat(count("SELECT JSON_LENGTH(counted_phrase_ids) FROM `" + s + "`.user_daily_quests WHERE id = "
                        + quest.getKey())).as("quest %d", quest.getKey()).isEqualTo(quest.getValue().size());
                for (long phrase : quest.getValue()) {
                    assertThat(count("SELECT " + phrase + " MEMBER OF (counted_phrase_ids) FROM `" + s
                            + "`.user_daily_quests WHERE id = " + quest.getKey())).as("phrase %d of quest %d", phrase,
                            quest.getKey()).isEqualTo(1);
                }
            }
            assertThat(jdbc.queryForList("SELECT j.phrase_id FROM `" + s + "`.user_daily_quests q, JSON_TABLE("
                    + "q.counted_phrase_ids, '$[*]' COLUMNS (phrase_id BIGINT PATH '$')) j WHERE q.id = 7001 "
                    + "ORDER BY j.phrase_id", Long.class)).containsExactly(8001L, 8002L, 8003L);
            assertThat(jdbc.queryForObject("SELECT counted_phrase_ids IS NULL FROM `" + s
                    + "`.user_daily_quests WHERE id = 7003", Boolean.class)).isTrue();
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.user_daily_quests WHERE points <> 0")).isZero();

            // (d) The old objects are untouched: xu balances, the book of xu, the items, the ranks, the quests' coins
            assertThat(jdbc.queryForObject("SELECT GROUP_CONCAT(id, ':', coins ORDER BY id) FROM `" + s + "`.users",
                    String.class)).isEqualTo(coins);
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.coin_transactions")).isEqualTo(coinRows);
            assertThat(itemsByQuest(s)).isEqualTo(items);
            assertThat(count("SELECT coins FROM `" + s + "`.user_daily_quests WHERE id = 7001")).isEqualTo(10);
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.ranks")).isEqualTo(3);
            assertThat(count("SELECT COUNT(*) FROM information_schema.check_constraints WHERE constraint_schema = '"
                    + s + "' AND constraint_name = 'ck_users_coins'")).isEqualTo(1);
            // ... and the old point lines get no quest reference
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.point_transactions")).isEqualTo(pointRows);
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.point_transactions WHERE quest_reward_ref IS NOT NULL"))
                    .isZero();

            // (e) The ranks table equals the code constant, and the featured bonus SQL gives what MAX gave
            assertThat(jdbc.query("SELECT name, min_points, featured_bonus FROM `" + s + "`.ranks ORDER BY min_points",
                    (rs, i) -> new Ranks.Rank(rs.getString(1), rs.getInt(2), rs.getInt(3)))).isEqualTo(Ranks.ALL);
            for (int points : List.of(-1, 0, 1, 99, 100, 101, 299, 300, 301, 10_000)) {
                long byTable = count("SELECT COALESCE((SELECT MAX(r.featured_bonus) FROM `" + s
                        + "`.ranks r WHERE r.min_points <= " + points + "), 0)");
                Long byCode = jdbc.queryForObject("SELECT " + Ranks.featuredBonusSql("CAST(? AS SIGNED)"), Long.class,
                        points, points, points);
                assertThat(byCode).as("%d points", points).isEqualTo(byTable);
            }

            checksOfTheNewColumns(s);
            uniqueKeyOfTheQuestRewards(s);
            statementsOfTheCodeBeforeK2StillRun(s);

            // (f) Nothing left to apply up to V36
            assertThat(flyway(s, "36").migrate().migrationsExecuted).isZero();
            assertThat(flyway(s, "36").info().current().getVersion().getVersion()).isEqualTo("36");
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    /** ck_udq_counted_ids keeps the list to distinct whole numbers >= 1; ck_udq_points keeps the points >= 0. */
    private void checksOfTheNewColumns(String s) {
        String update = "UPDATE `" + s + "`.user_daily_quests SET counted_phrase_ids = ? WHERE id = 7002";
        for (String refused : List.of("[8001,8001]", "[\"8001\"]", "[0]", "[-5]", "[1.5]", "[null]", "{\"a\":1}",
                "8001")) {
            assertThat(errorCode(() -> jdbc.update(update, refused))).as(refused).isEqualTo(CHECK_VIOLATED);
        }
        assertThat(errorCode(() -> jdbc.update("UPDATE `" + s + "`.user_daily_quests SET counted_phrase_ids = "
                + "JSON_ARRAY_APPEND(counted_phrase_ids, '$', '8009') WHERE id = 7002"))).as("a string appended")
                .isEqualTo(CHECK_VIOLATED);
        assertThat(count("SELECT JSON_LENGTH(counted_phrase_ids) FROM `" + s + "`.user_daily_quests WHERE id = 7002"))
                .as("nothing refused was written").isEqualTo(1);
        for (String accepted : List.of("[]", "[8004]", "[8004,8001]")) {
            assertThat(jdbc.update(update, accepted)).as(accepted).isEqualTo(1);
        }
        assertThat(jdbc.update("UPDATE `" + s + "`.user_daily_quests SET counted_phrase_ids = NULL WHERE id = 7002"))
                .isEqualTo(1);
        // The append the code uses: once per entry, a second one changes nothing
        String append = "UPDATE `" + s + "`.user_daily_quests SET counted_phrase_ids = JSON_ARRAY_APPEND("
                + "COALESCE(counted_phrase_ids, JSON_ARRAY()), '$', ?) WHERE id = 7002 AND NOT (? MEMBER OF ("
                + "COALESCE(counted_phrase_ids, JSON_ARRAY())))";
        assertThat(jdbc.update(append, 8004L, 8004L)).isEqualTo(1);
        assertThat(jdbc.update(append, 8004L, 8004L)).isZero();
        assertThat(jdbc.update(append, 8003L, 8003L)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT CAST(counted_phrase_ids AS CHAR) FROM `" + s
                + "`.user_daily_quests WHERE id = 7002", String.class)).isEqualTo("[8004, 8003]");

        assertThat(errorCode(() -> jdbc.update("UPDATE `" + s + "`.user_daily_quests SET points = -1 WHERE id = 7001")))
                .isEqualTo(CHECK_VIOLATED);
        assertThat(jdbc.update("UPDATE `" + s + "`.user_daily_quests SET points = 1 WHERE id = 7001")).isEqualTo(1);
    }

    /** One QUEST_DONE line per quest, one QUEST_DAY_DONE and one QUEST_STREAK line per done day; nothing else limited. */
    private void uniqueKeyOfTheQuestRewards(String s) {
        String insert = "INSERT INTO `" + s + "`.point_transactions (user_id, delta, reason, ref_type, ref_id) "
                + "VALUES (?, ?, ?, ?, ?)";
        assertThat(jdbc.update(insert, 9001, 1, "QUEST_DONE", "QUEST", 7001)).isEqualTo(1);
        assertThat(errorCode(() -> jdbc.update(insert, 9001, 1, "QUEST_DONE", "QUEST", 7001)))
                .as("a second line of the same quest").isEqualTo(DUPLICATE_KEY);
        assertThat(jdbc.update(insert, 9001, 3, "QUEST_STREAK", "QUEST_DAY", 6001)).isEqualTo(1);
        assertThat(errorCode(() -> jdbc.update(insert, 9001, 3, "QUEST_STREAK", "QUEST_DAY", 6001)))
                .as("a second milestone of the same day").isEqualTo(DUPLICATE_KEY);
        // Same reference, another reason or another member: accepted
        assertThat(jdbc.update(insert, 9001, 1, "QUEST_DAY_DONE", "QUEST_DAY", 6001)).isEqualTo(1);
        assertThat(jdbc.update(insert, 9002, 1, "QUEST_DONE", "QUEST", 7001)).isEqualTo(1);
        // Other reasons are never limited: two removals without a reference, two lines of the same post
        assertThat(jdbc.update(insert, 9002, -20, "CONTENT_REMOVED", null, null)).isEqualTo(1);
        assertThat(jdbc.update(insert, 9002, -20, "CONTENT_REMOVED", null, null)).isEqualTo(1);
        assertThat(jdbc.update(insert, 9002, 10, "BLOG_CREATED", "BLOG", 1)).isEqualTo(1);
        assertThat(jdbc.update(insert, 9002, 10, "BLOG_CREATED", "BLOG", 1)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM `" + s + "`.point_transactions WHERE reason IN ('QUEST_DONE', "
                + "'QUEST_DAY_DONE', 'QUEST_STREAK') AND quest_reward_ref = ref_id")).isEqualTo(4);
    }

    /** Expand only: the statements of the code deployed before K2 still run on a V36 database. */
    private void statementsOfTheCodeBeforeK2StillRun(String s) {
        // A quest made without the new columns gets points 0 and no list
        jdbc.update("INSERT INTO `" + s + "`.user_daily_quests (id, user_id, quest_date, code, sort_order, params, title,"
                + " target, progress, coins) VALUES (7005, 9002, '2026-12-12', 'FLASH_REVIEW', 1, NULL, 'Ôn 10 thẻ ghi nhớ',"
                + " 10, 0, 0)");
        assertThat(count("SELECT points FROM `" + s + "`.user_daily_quests WHERE id = 7005")).isZero();
        assertThat(jdbc.queryForObject("SELECT counted_phrase_ids IS NULL FROM `" + s
                + "`.user_daily_quests WHERE id = 7005", Boolean.class)).isTrue();
        assertThat(jdbc.update("INSERT IGNORE INTO `" + s + "`.user_quest_items (user_daily_quest_id, phrase_id, "
                + "counted_at) VALUES (7005, 8001, NOW())")).isEqualTo(1);
        assertThat(jdbc.update("INSERT IGNORE INTO `" + s + "`.user_quest_items (user_daily_quest_id, phrase_id, "
                + "counted_at) VALUES (7005, 8001, NOW())")).isZero();
        assertThat(jdbc.update("UPDATE `" + s + "`.user_daily_quests SET progress = 1, coins = 10 WHERE id = 7005"))
                .isEqualTo(1);
        assertThat(jdbc.update("UPDATE `" + s + "`.users SET coins = coins + 10 WHERE id = 9002")).isEqualTo(1);
        assertThat(jdbc.update("INSERT INTO `" + s + "`.coin_transactions (user_id, delta, reason, title, ref_type, "
                + "ref_id, quest_date) VALUES (9002, 10, 'DAILY_QUEST', 'Ôn 10 thẻ ghi nhớ', 'QUEST', 7005, "
                + "'2026-12-12')")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT name FROM `" + s + "`.ranks ORDER BY min_points DESC", String.class))
                .containsExactly("Senpai tin cậy", "Người chỉ đường", "Người mới");
        assertThat(errorCode(() -> jdbc.update("UPDATE `" + s + "`.users SET coins = -1 WHERE id = 9002")))
                .as("ck_users_coins is still there").isEqualTo(CHECK_VIOLATED);
    }

    // ---------------------------------------------------------------- helpers

    private void seed(String s) {
        jdbc.update("INSERT INTO `" + s + "`.users (id, email, display_name, is_adult_confirmed, points, coins) VALUES"
                + " (9001, 'k2a@test.local', 'K2 A', TRUE, 120, 75), (9002, 'k2b@test.local', 'K2 B', TRUE, 0, 0),"
                + " (9003, 'k2c@test.local', 'K2 C', TRUE, 305, 500)");
        jdbc.update("INSERT INTO `" + s + "`.phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by)"
                + " VALUES (8001, 'bank', 'PHRASE', 'いらっしゃいませ', 'irasshaimase', 'Xin mời', 9001),"
                + " (8002, 'bank', 'VOCAB', '口座', 'kouza', 'Tài khoản', 9001),"
                + " (8003, 'food', 'PHRASE', 'お会計', 'okaikei', 'Tính tiền', 9001),"
                + " (8004, 'food', 'VOCAB', '箸', 'hashi', 'Đũa', 9001)");
        jdbc.update("INSERT INTO `" + s + "`.user_daily_quests (id, user_id, quest_date, code, sort_order, params, title,"
                + " target, progress, coins, completed_at, created_at) VALUES"
                + " (7001, 9001, '2026-12-10', 'FLASH_REVIEW', 1, JSON_OBJECT('phraseIds', JSON_ARRAY(8001, 8002, 8003)),"
                + "  'Ôn 3 thẻ ghi nhớ', 3, 3, 10, '2026-12-10 02:00:00', '2026-12-10 01:00:00'),"
                + " (7002, 9001, '2026-12-10', 'LISTEN_PHRASES', 2, NULL, 'Nghe 3 câu tiếng Nhật', 3, 1, 0, NULL,"
                + "  '2026-12-10 01:00:00'),"
                + " (7003, 9002, '2026-12-11', 'FLASH_REVIEW', 1, NULL, 'Ôn 10 thẻ ghi nhớ', 10, 0, 0, NULL,"
                + "  '2026-12-11 01:00:00'),"
                + " (7004, 9003, '2026-11-20', 'LEARN_NEW', 2, NULL, 'Thuộc 3 mục mới', 3, 2, 0, NULL,"
                + "  '2026-11-20 01:00:00')");
        jdbc.update("INSERT INTO `" + s + "`.user_quest_items (user_daily_quest_id, phrase_id, counted_at) VALUES"
                + " (7001, 8003, '2026-12-10 01:10:00'), (7001, 8001, '2026-12-10 01:20:00'),"
                + " (7001, 8002, '2026-12-10 01:20:00'), (7002, 8004, '2026-12-10 01:30:00'),"
                + " (7004, 8002, '2026-11-20 01:00:00'), (7004, 8001, '2026-11-20 01:05:00')");
        jdbc.update("INSERT INTO `" + s + "`.user_quest_days (id, user_id, quest_date, all_done_at, streak) VALUES"
                + " (6001, 9001, '2026-12-09', '2026-12-09 03:00:00', 7)");
        jdbc.update("INSERT INTO `" + s + "`.coin_transactions (user_id, delta, reason, title, ref_type, ref_id,"
                + " quest_date, created_at) VALUES"
                + " (9001, 10, 'DAILY_QUEST', 'Ôn 3 thẻ ghi nhớ', 'QUEST', 7001, '2026-12-10', '2026-12-10 02:00:00'),"
                + " (9001, 20, 'DAILY_QUEST_ALL', 'Nhiệm vụ ngày 09/12', 'QUEST_DAY', 6001, '2026-12-09',"
                + "  '2026-12-09 03:00:00'),"
                + " (9001, 50, 'QUEST_STREAK', 'Học 7 ngày liên tiếp', 'QUEST_DAY', 6001, '2026-12-09',"
                + "  '2026-12-09 03:00:00'),"
                + " (9003, -150, 'EXCHANGE', 'Đổi 150 xu', 'COIN', NULL, NULL, '2026-12-01 00:00:00')");
        jdbc.update("INSERT INTO `" + s + "`.point_transactions (user_id, delta, reason, ref_type, ref_id, created_at)"
                + " VALUES (9003, 3, 'COIN_EXCHANGE', 'COIN', 1, '2026-12-01 00:00:00'),"
                + " (9001, 10, 'BLOG_CREATED', 'BLOG', 1, '2026-12-01 00:00:00')");
    }

    /** The counted entries of every quest, read from user_quest_items. */
    private Map<Long, List<Long>> itemsByQuest(String s) {
        Map<Long, List<Long>> items = new TreeMap<>();
        jdbc.query("SELECT user_daily_quest_id, phrase_id FROM `" + s + "`.user_quest_items "
                        + "ORDER BY user_daily_quest_id, phrase_id",
                rs -> {
                    items.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                });
        return items;
    }

    /** The MySQL error code of the statement's failure, -1 when it did not fail with an SQLException. */
    private static int errorCode(Runnable statement) {
        Throwable failure = catchThrowable(statement::run);
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e.getErrorCode();
            }
        }
        return -1;
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}
