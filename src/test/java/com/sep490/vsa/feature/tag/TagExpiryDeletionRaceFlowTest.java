package com.sep490.vsa.feature.tag;

import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.user.ProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K4 (independent tester, round 2): the hourly expiry of a waiting tag request ({@code TagService.expireOld}) meeting
 * "Xóa tài khoản" of its member. Since the fix of round 1 the expiry locks the member's users row before the request
 * row, as the Moderator's decisions and the deletion do, so the two queue up on the users row and never deadlock.
 * {@code expireOld} swallows an error of one request (it only logs "Could not expire tag request"), so each test also
 * checks the log: a deadlock there would otherwise go unseen.
 * <p>
 * Same set-up as {@code TagAccountDeletionRaceFlowTest} (database {@code asvsj_test}, own rows only): a third
 * connection holds a row so the two sides run in a known order, or holds the users row so InnoDB picks the order.
 * The request expired long ago ({@code 1971}) so {@code expireOld} takes it first.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000"
})
@ActiveProfiles("local")
@ExtendWith(OutputCaptureExtension.class)
class TagExpiryDeletionRaceFlowTest {

    private static final String NAME = "K4T1 Expiry Race";
    private static final String ACCOUNT_DELETED = "Tài khoản đã xóa";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private TagService tags;
    @Autowired
    private ProfileService profiles;
    @MockBean
    private ImageModerator moderator;

    private ExecutorService pool;
    private long kouhai;
    private long proofType;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(2);
        kouhai = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = 'Kouhai'", Long.class);
        proofType = TagTestSupport.firstProofTypeId(jdbc, kouhai);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        pool.shutdown();
        pool.awaitTermination(90, TimeUnit.SECONDS);
        // a request a failed step left waiting must not stay in the shared Moderator queue of asvsj_test
        jdbc.update("""
                UPDATE tag_requests r JOIN users u ON u.id = r.user_id
                SET r.status = 'REJECTED', r.reject_reason = 'K4 test', r.reviewed_at = NOW()
                WHERE u.display_name = ? AND r.status = 'PENDING'""", NAME);
    }

    /** The expiry has the users row and waits for the request row; the deletion waits for the users row. */
    @Test
    void anExpiryThatGotTheUsersRowFirstClosesTheRequestAndTheDeletionThenEnds(CapturedOutput output) throws Exception {
        long member = member();
        long photo = proofPhoto(member);
        long request = expiredRequest(member, photo);

        Future<?> expiry;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection(); Connection probe = dataSource.getConnection()) {
            probe.setAutoCommit(true);
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "tag_requests", request);
            expiry = pool.submit(() -> tags.expireOld());
            await(() -> lockedByOther(probe, "users", member), "the expiry never took the users row");
            delete = pool.submit(() -> profiles.deleteAccount(member));
            awaitWaiting(usersRowLock(member), 1, "the deletion never waited for the users row");
            assertThat(expiry.isDone()).as("the expiry waits for the request row").isFalse();
            assertThat(delete.isDone()).as("the deletion waits for the users row").isFalse();
            hold.commit();
        }
        assertThat(failure(expiry)).as("expiry").isNull();
        assertThat(failure(delete)).as("deletion").isNull();
        assertThat(output.getAll()).doesNotContain("Could not expire tag request " + request);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS('/', status, COALESCE(reject_reason, '-'), granted_by IS NULL, revoked_at IS NULL)
                FROM tag_requests WHERE id = ?""", String.class, request))
                .as("status/reason/no granter/not revoked").isEqualTo("EXPIRED/-/1/1");
        assertThat(notifications(member, "TAG_EXPIRED")).as("the member was told of the expiry").isEqualTo(1);
        assertPhotoDiscarded(photo);
        assertDeletedWithNothingLeft(member);
    }

    /** The deletion has the users row and waits for the proof photo's row; the expiry waits for the users row. */
    @Test
    void anExpiryWaitingOnADeletionFindsTheRequestClosedAndDoesNothing(CapturedOutput output) throws Exception {
        long member = member();
        long photo = proofPhoto(member);
        long request = expiredRequest(member, photo);

        Future<?> expiry;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection(); Connection probe = dataSource.getConnection()) {
            probe.setAutoCommit(true);
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "media", photo);
            delete = pool.submit(() -> profiles.deleteAccount(member));
            await(() -> lockedByOther(probe, "users", member), "the deletion never took the users row");
            expiry = pool.submit(() -> tags.expireOld());
            awaitWaiting(usersRowLock(member), 1, "the expiry never waited for the users row");
            assertThat(delete.isDone()).as("the deletion waits for the photo row").isFalse();
            assertThat(expiry.isDone()).as("the expiry waits for the users row").isFalse();
            hold.commit();
        }
        assertThat(failure(delete)).as("deletion").isNull();
        assertThat(failure(expiry)).as("expiry").isNull();
        assertThat(output.getAll()).doesNotContain("Could not expire tag request " + request);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS('/', status, reject_reason) FROM tag_requests WHERE id = ?""", String.class, request))
                .isEqualTo("REJECTED/" + ACCOUNT_DELETED);
        assertThat(notifications(member, "TAG_EXPIRED")).as("no expiry notice for a closed request").isZero();
        assertPhotoDiscarded(photo);
        assertDeletedWithNothingLeft(member);
    }

    /** Both wait for the users row a third connection holds; InnoDB chooses. Either way no error and no deadlock. */
    @Test
    void whicheverGetsTheUsersRowFirstTheExpiryAndTheDeletionNeverDeadlock(CapturedOutput output) throws Exception {
        long member = member();
        long photo = proofPhoto(member);
        long request = expiredRequest(member, photo);

        Future<?> expiry;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection()) {
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "users", member);
            expiry = pool.submit(() -> tags.expireOld());
            awaitWaiting(usersRowLock(member), 1, "the expiry never waited for the users row");
            delete = pool.submit(() -> profiles.deleteAccount(member));
            awaitWaiting(usersRowLock(member), 2, "the deletion never waited for the users row");
            hold.commit();
        }
        assertThat(failure(expiry)).as("expiry").isNull();
        assertThat(failure(delete)).as("deletion").isNull();
        assertThat(output.getAll()).doesNotContain("Could not expire tag request " + request);
        String state = jdbc.queryForObject("SELECT CONCAT_WS('/', status, COALESCE(reject_reason, '-')) FROM tag_requests"
                + " WHERE id = ?", String.class, request);
        assertThat(state).isIn("EXPIRED/-", "REJECTED/" + ACCOUNT_DELETED);
        assertThat(notifications(member, "TAG_EXPIRED")).as("an expiry notice only when the expiry closed it")
                .isEqualTo(state.startsWith("EXPIRED") ? 1 : 0);
        assertPhotoDiscarded(photo);
        assertDeletedWithNothingLeft(member);
    }

    // ---------------------------------------------------------------- helpers

    private static String usersRowLock(long member) {
        return "FROM users WHERE id = " + member + " FOR UPDATE";
    }

    private static void lockRow(Connection hold, String table, long id) throws SQLException {
        try (PreparedStatement lock = hold.prepareStatement("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE")) {
            lock.setLong(1, id);
            lock.executeQuery().close();
        }
    }

    /** At least {@code n} other connections run a statement holding {@code fragment} (waiting for a row lock). */
    private void awaitWaiting(String fragment, int n, String failure) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            Integer waiting;
            try {
                waiting = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM information_schema.PROCESSLIST
                        WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query' AND INFO LIKE ?""", Integer.class,
                        "%" + fragment + "%");
            } catch (DataAccessException unreadable) {
                Thread.sleep(1500);
                return;
            }
            if (waiting != null && waiting >= n) {
                return;
            }
            if (System.nanoTime() > end) {
                throw new AssertionError(failure + "; running: " + jdbc.queryForList("""
                        SELECT ID, STATE, TIME, LEFT(INFO, 100) AS info FROM information_schema.PROCESSLIST
                        WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query'"""));
            }
            Thread.sleep(25);
        }
    }

    private interface Check {
        boolean holds() throws SQLException;
    }

    private static void await(Check check, String failure) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!check.holds()) {
            if (System.nanoTime() > end) {
                throw new AssertionError(failure);
            }
            Thread.sleep(25);
        }
    }

    /** True when another transaction holds the row (a NOWAIT locking read is refused; autocommit frees it at once). */
    private static boolean lockedByOther(Connection probe, String table, long id) throws SQLException {
        try (PreparedStatement s = probe.prepareStatement(
                "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE NOWAIT")) {
            s.setLong(1, id);
            s.executeQuery().close();
            return false;
        } catch (SQLException e) {
            if (e.getErrorCode() == 3572) { // ER_LOCK_NOWAIT
                return true;
            }
            throw e;
        }
    }

    private static String failure(Future<?> f) throws InterruptedException {
        try {
            f.get(60, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            return c.getClass().getSimpleName() + ": " + c.getMessage();
        } catch (java.util.concurrent.TimeoutException e) {
            return "timeout";
        }
    }

    private int notifications(long member, String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = ?", Integer.class,
                member, type);
    }

    private void assertPhotoDiscarded(long photo) {
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM media WHERE id = ?", Boolean.class, photo))
                .as("proof photo discarded").isTrue();
    }

    private void assertDeletedWithNothingLeft(long member) {
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, member))
                .isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM tag_requests WHERE user_id = ? AND status IN ('PENDING', 'APPROVED')""",
                Integer.class, member)).as("waiting or held rows of a deleted account").isZero();
    }

    private long member() {
        String email = "k4t1-expiry-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, ?, 'USER', 'ACTIVE', TRUE, ?)""",
                email, NAME, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long proofPhoto(long member) {
        jdbc.update("""
                INSERT INTO media (owner_id, media_type, storage_key, mime_type, size_bytes, scan_status)
                VALUES (?, 'IMAGE', ?, 'image/jpeg', 100, 'PROCESSING')""",
                member, "tagproof/2026/12/" + UUID.randomUUID() + ".jpg");
        return jdbc.queryForObject("SELECT MAX(id) FROM media WHERE owner_id = ?", Long.class, member);
    }

    private long expiredRequest(long member, long photo) {
        jdbc.update("""
                INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, submitted_at,
                                          expires_at)
                VALUES (?, ?, ?, ?, 'PENDING', '1970-12-18 00:00:00', '1971-01-01 00:00:00')""",
                member, kouhai, proofType, photo);
        return jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, member);
    }
}
