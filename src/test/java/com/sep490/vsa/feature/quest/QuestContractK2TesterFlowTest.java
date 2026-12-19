package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.quest.QuestDtos.QuestPointsSummary;
import com.sep490.vsa.feature.quest.QuestDtos.Wallet;
import com.sep490.vsa.feature.quest.QuestRepository.DoneDay;
import com.sep490.vsa.feature.quest.QuestRepository.QuestRow;
import com.sep490.vsa.feature.user.PointHistoryService;
import com.sep490.vsa.feature.user.PointHistoryService.PointLine;
import com.sep490.vsa.feature.user.PointService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * K2 tester: the contract step {@code docs/database/rut-gon-50-bang/contract/K2.sql} and the K2 code after it, against
 * real MySQL on a fresh random schema of the local test server (same context properties as
 * {@code db.QuestPointsMigrationFlowTest}, so no new Spring context):
 * <ol>
 *   <li>at V36, the code before K2 keeps counting entries into {@code user_quest_items} (the gap between V36 and the
 *       K2 deploy); until step 0 runs, the K2 code does not see those entries;</li>
 *   <li>step 0 copies them into {@code counted_phrase_ids} (also into a NULL list), keeps the ids already listed once,
 *       and changes nothing the second time;</li>
 *   <li>the drops remove exactly {@code user_quest_items}, {@code coin_transactions}, {@code ranks}, {@code users.coins}
 *       (with {@code ck_users_coins}) and {@code user_daily_quests.coins}; {@code uq_points_quest_reward} and the V36
 *       checks survive;</li>
 *   <li>the K2 code then still counts, completes, pays (once, inside the monthly cap), names the lines in "Lịch sử
 *       điểm" and answers the compatibility wallet on the contracted schema.</li>
 * </ol>
 * The K2 classes are built by hand on a JdbcTemplate bound to the schema (they only need it, the settings and a clock).
 * The schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class QuestContractK2TesterFlowTest {

    private static final Path CONTRACT = Path.of("docs", "database", "rut-gon-50-bang", "contract", "K2.sql");
    /** MySQL "Table ... doesn't exist". */
    private static final int NO_TABLE = 1146;
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private QuestSettings settings;

    @Test
    void theContractCatchesUpTheGapDropsTheOldObjectsAndTheK2CodeStillWorksAfterIt() throws Exception {
        String s = "asvsj_k2t_con_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        LocalDate today = LocalDate.now(clock.withZone(settings.zoneId()));
        List<String> statements = contractStatements();
        try {
            assertThat(flyway(s).migrate().migrationsExecuted).isGreaterThanOrEqualTo(36);
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate on = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    QuestRepository repo = new QuestRepository(on, new ObjectMapper());

                    // ---- rows: a Member with xu, an editor, three entries, three quests made by the K2 code
                    long member = user(on, "k2t-con-m@test.local", 75);
                    long editor = user(on, "k2t-con-e@test.local", 0);
                    long p1 = phrase(on, editor, "口座");
                    long p2 = phrase(on, editor, "お会計");
                    long p3 = phrase(on, editor, "箸");
                    long q1 = quest(on, member, today, "FLASH_REVIEW", 1, 3);
                    long q2 = quest(on, member, today, "LISTEN_PHRASES", 2, 3);
                    long q3 = quest(on, member, today.minusDays(1), "LEARN_NEW", 2, 3);
                    assertThat(repo.countItem(q1, p1)).isTrue();

                    // ---- the gap: the code before K2 (on V36) counts into user_quest_items and pays xu
                    on.update("INSERT IGNORE INTO user_quest_items (user_daily_quest_id, phrase_id, counted_at) VALUES "
                            + "(?, ?, NOW()), (?, ?, NOW()), (?, ?, NOW()), (?, ?, NOW())",
                            q1, p2, q2, p1, q3, p3, q1, p1);
                    on.update("UPDATE users SET coins = coins + 10 WHERE id = ?", member);
                    on.update("INSERT INTO coin_transactions (user_id, delta, reason, title, ref_type, ref_id, quest_date) "
                            + "VALUES (?, 10, 'DAILY_QUEST', 'Ôn 3 thẻ ghi nhớ', 'QUEST', ?, ?)", member, q1,
                            Date.valueOf(today));
                    // Until step 0 runs the K2 code reads only its own list: the gap entries are not seen
                    assertThat(repo.countedItems(q1)).containsExactly(p1);
                    assertThat(repo.countedItems(q2)).isEmpty();
                    assertThat(repo.everCounted(member, "LEARN_NEW", p3)).isFalse();

                    // ---- step 0 (catch-up), twice
                    assertThat(statements.get(0)).startsWith("UPDATE user_daily_quests q");
                    assertThat(on.update(statements.get(0))).isEqualTo(3);
                    assertThat(on.update(statements.get(0))).as("idempotent").isZero();
                    assertThat(repo.countedItems(q1)).containsExactlyInAnyOrder(p1, p2);
                    assertThat(on.queryForObject("SELECT JSON_LENGTH(counted_phrase_ids) FROM user_daily_quests "
                            + "WHERE id = ?", Integer.class, q1)).as("p1 listed once").isEqualTo(2);
                    assertThat(repo.countedItems(q2)).containsExactly(p1);
                    assertThat(repo.countedItems(q3)).containsExactly(p3);
                    assertThat(repo.everCounted(member, "LEARN_NEW", p3)).isTrue();
                    assertThat(repo.countItem(q1, p2)).as("a gap entry is not counted a second time").isFalse();

                    // ---- the drops
                    for (String statement : statements.subList(1, statements.size())) {
                        on.execute(statement);
                    }
                    assertThat(count(on, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                            + "AND table_name IN ('user_quest_items', 'coin_transactions', 'ranks')")).isZero();
                    assertThat(count(on, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                            + "AND column_name = 'coins'")).isZero();
                    assertThat(on.queryForList("SELECT constraint_name FROM information_schema.check_constraints WHERE "
                            + "constraint_schema = DATABASE() AND constraint_name IN ('ck_users_coins', 'ck_udq_points', "
                            + "'ck_udq_counted_ids') ORDER BY constraint_name", String.class))
                            .containsExactly("ck_udq_counted_ids", "ck_udq_points");
                    assertThat(count(on, "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() "
                            + "AND table_name = 'point_transactions' AND index_name = 'uq_points_quest_reward'"))
                            .isEqualTo(3);
                    // The file as a whole is meant to run once (copied into a Flyway migration): step 0 names a
                    // dropped table the second time
                    assertThat(errorCode(() -> on.update(statements.get(0)))).isEqualTo(NO_TABLE);

                    // ---- the K2 code on the contracted schema
                    PointService pointService = new PointService(on, clock);
                    QuestPoints points = new QuestPoints(on, pointService, settings, clock);
                    List<QuestRow> rows = repo.quests(member, today);
                    assertThat(rows).extracting(QuestRow::id).containsExactly(q1, q2);
                    assertThat(rows).allSatisfy(row -> assertThat(row.points()).isZero());
                    assertThat(repo.countItem(q1, p3)).isTrue();
                    assertThat(repo.countItem(q1, p3)).isFalse();
                    assertThat(repo.countedItems(q1)).containsExactlyInAnyOrder(p1, p2, p3);

                    int cap = settings.getPointsMonthCap();
                    assertThat(points.roomThisMonth(member)).isEqualTo(cap);
                    int questReward = settings.getPointsPerQuest();
                    int paid = points.pay(member, questReward, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, q1, cap);
                    assertThat(paid).isEqualTo(Math.min(questReward, cap));
                    repo.complete(q1, paid, now);
                    assertThat(points.pay(member, questReward, QuestPoints.QUEST_DONE, QuestPoints.REF_QUEST, q1, cap))
                            .as("paid once").isZero();
                    DoneDay day = repo.markDayDone(member, today, 1, now);
                    int bonus = points.pay(member, settings.getBonusPoints(), QuestPoints.QUEST_DAY_DONE,
                            QuestPoints.REF_QUEST_DAY, day.id(), cap - paid);
                    assertThat(bonus).isEqualTo(Math.max(0, Math.min(settings.getBonusPoints(), cap - paid)));
                    assertThat(points.bonusPaidOn(member, today)).isEqualTo(bonus);
                    assertThat(repo.quests(member, today).get(0).points()).isEqualTo(paid);

                    QuestPointsSummary summary = points.summary(member);
                    assertThat(summary.thisMonth()).isEqualTo(paid + bonus);
                    assertThat(summary.monthLeft()).isEqualTo(Math.max(0, cap - paid - bonus));
                    Wallet wallet = points.compatWallet(member);
                    assertThat(wallet.coins()).isZero();
                    assertThat(wallet.points()).isEqualTo(paid + bonus);
                    assertThat(wallet.rankName()).isEqualTo("Người mới");

                    // The safety net survives the contract: a second line of the same quest is refused
                    assertThatThrownBy(() -> on.update("INSERT INTO point_transactions (user_id, delta, reason, ref_type, "
                            + "ref_id) VALUES (?, 1, 'QUEST_DONE', 'QUEST', ?)", member, q1))
                            .isInstanceOf(DuplicateKeyException.class);
                    // ... and so does the check of the list
                    assertThat(errorCode(() -> on.update("UPDATE user_daily_quests SET counted_phrase_ids = ? WHERE id = ?",
                            "[" + p1 + "," + p1 + "]", q2))).isEqualTo(CHECK_VIOLATED);

                    // "Lịch sử điểm" names the quest and the day without the dropped tables
                    List<PointLine> lines = new PointHistoryService(on).history(member, 0).items();
                    assertThat(lines).filteredOn(l -> l.reason().equals(QuestPoints.QUEST_DONE)).singleElement()
                            .satisfies(l -> {
                                assertThat(l.title()).isEqualTo("Ôn 3 thẻ ghi nhớ");
                                assertThat(l.link()).isEqualTo("/quests");
                            });
                    if (bonus > 0) {
                        assertThat(lines).filteredOn(l -> l.reason().equals(QuestPoints.QUEST_DAY_DONE)).singleElement()
                                .satisfies(l -> assertThat(l.title())
                                        .isEqualTo("Nhiệm vụ ngày " + DateTimeFormatter.ofPattern("dd/MM").format(today)));
                    }
                    assertThat(Set.copyOf(lines.stream().map(PointLine::reason).toList()))
                            .isSubsetOf(QuestPoints.QUEST_DONE, QuestPoints.QUEST_DAY_DONE);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The statements of the contract file: comment lines dropped, split at ";". */
    private static List<String> contractStatements() throws Exception {
        String sql = Files.readAllLines(CONTRACT, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.strip().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        List<String> statements = Arrays.stream(sql.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
        assertThat(statements).hasSize(7);
        assertThat(statements.subList(1, 7)).containsExactly(
                "DROP TABLE IF EXISTS user_quest_items",
                "DROP TABLE IF EXISTS coin_transactions",
                "ALTER TABLE users DROP CHECK ck_users_coins",
                "ALTER TABLE users DROP COLUMN coins",
                "ALTER TABLE user_daily_quests DROP COLUMN coins",
                "DROP TABLE IF EXISTS ranks");
        return statements;
    }

    private static long user(JdbcTemplate on, String email, int coins) {
        on.update("INSERT INTO users (email, display_name, role, status, is_adult_confirmed, coins) "
                + "VALUES (?, 'K2T', 'USER', 'ACTIVE', TRUE, ?)", email, coins);
        return on.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static long phrase(JdbcTemplate on, long editor, String japanese) {
        on.update("INSERT INTO phrases (category_id, kind, japanese, romaji, meaning_vi, created_by) "
                + "VALUES ('bank', 'VOCAB', ?, 'r', 'nghĩa', ?)", japanese, editor);
        return on.queryForObject("SELECT MAX(id) FROM phrases", Long.class);
    }

    /** A quest as the K2 code makes it: points 0, no list yet. */
    private static long quest(JdbcTemplate on, long user, LocalDate day, String code, int sort, int target) {
        on.update("INSERT INTO user_daily_quests (user_id, quest_date, code, sort_order, params, title, target, progress, "
                + "points, created_at) VALUES (?, ?, ?, ?, NULL, 'Ôn 3 thẻ ghi nhớ', ?, 0, 0, ?)",
                user, Date.valueOf(day), code, sort, target, Timestamp.from(Instant.now()));
        return on.queryForObject("SELECT id FROM user_daily_quests WHERE user_id = ? AND quest_date = ? AND code = ?",
                Long.class, user, Date.valueOf(day), code);
    }

    private static long count(JdbcTemplate on, String sql) {
        return on.queryForObject(sql, Long.class);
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

    private Flyway flyway(String schema) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target("36").load();
    }
}
