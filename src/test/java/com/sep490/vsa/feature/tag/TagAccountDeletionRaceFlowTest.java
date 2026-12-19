package com.sep490.vsa.feature.tag;

import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.user.ProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K4: "Xóa tài khoản" meeting a Moderator's decision on the member's tag request (V38: the held tag is the APPROVED
 * {@code tag_requests} row). Both lock the member's users row before the request ({@code TagService.lockWaiting},
 * {@code ProfileService.deleteAccount}), so the one that gets it first goes through and the other waits: an approval
 * made first is revoked by the deletion, a decision that comes after the deletion finds the request closed (409). No
 * side may end in a deadlock, and a deleted account never holds a tag or keeps a waiting request.
 * <p>
 * Each test puts the two in one order with a third connection holding a row the first side needs after the users
 * row (the request row for the Moderator, the proof photo's media row for the deletion); the last test lets InnoDB
 * choose the order. Database {@code asvsj_test}, own rows only.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000"
})
@ActiveProfiles("local")
class TagAccountDeletionRaceFlowTest {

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

    private final List<Long> users = new ArrayList<>();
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
        // the member is DELETED (its waiting request closed) or, if a step failed, the request is closed here so the
        // shared Moderator queue of asvsj_test does not keep it (HANDBOOK §4: leftover PENDING rows)
        // (every account of this class, so a run killed half-way is cleaned by the next one)
        jdbc.update("""
                UPDATE tag_requests r JOIN users u ON u.id = r.user_id
                SET r.status = 'REJECTED', r.reject_reason = 'K4 test', r.reviewed_at = NOW()
                WHERE u.display_name = 'K4 Race' AND r.status = 'PENDING'""");
    }

    /** No proof photo on the row: only the users row and the request row are in play. */
    @Test
    void aDeletionWaitingOnAnApprovalRevokesTheTagItGave() throws Exception {
        long member = user("USER");
        long mod = user("MODERATOR");
        long request = pendingRequest(member, null);

        Outcome outcome = moderatorFirst(member, request, () -> tags.approve(mod, request));

        assertThat(outcome.moderator()).as("approval").isNull();
        assertThat(outcome.delete()).as("deletion").isNull();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS('/', status, granted_by = ?, reviewed_by = ?, revoked_at IS NOT NULL,
                                 COALESCE(active_flag, '-'))
                FROM tag_requests WHERE id = ?""", String.class, mod, mod, request))
                .as("status/granted by the Moderator/reviewed by the Moderator/revoked/active flag")
                .isEqualTo("REVOKED/1/1/1/-");
        assertDeletedAndConsistent(member);
    }

    /**
     * The real case: a waiting request always has its proof photo, which the approval discards ({@code media} row) and
     * the deletion discards too (the deletion's own UPDATE then changes nothing).
     */
    @Test
    void aDeletionMeetingAnApprovalOfARequestWithItsPhotoEndsWithoutAnError() throws Exception {
        long member = user("USER");
        long mod = user("MODERATOR");
        long photo = proofPhoto(member);
        long request = pendingRequest(member, photo);

        Outcome outcome = moderatorFirst(member, request, () -> tags.approve(mod, request));

        assertThat(outcome.moderator()).as("approval").isNull();
        assertThat(outcome.delete()).as("deletion").isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM tag_requests WHERE id = ?", String.class, request))
                .isEqualTo("REVOKED");
        assertPhotoDiscarded(photo);
        assertDeletedAndConsistent(member);
    }

    /** The other order: the deletion has the users row, the approval waits for it and then finds the request closed. */
    @Test
    void anApprovalWaitingOnADeletionIsAnsweredThatTheRequestWasHandled() throws Exception {
        long member = user("USER");
        long mod = user("MODERATOR");
        long photo = proofPhoto(member);
        long request = pendingRequest(member, photo);

        Outcome outcome = deletionFirst(member, photo, () -> tags.approve(mod, request));

        assertThat(outcome.delete()).as("deletion").isNull();
        assertThat(outcome.moderator()).as("approval").isEqualTo("ApiException: " + TagService.HANDLED);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS('/', status, reject_reason, granted_by IS NULL, revoked_at IS NULL)
                FROM tag_requests WHERE id = ?""", String.class, request))
                .as("status/reason/no granter/not revoked")
                .isEqualTo("REJECTED/" + ACCOUNT_DELETED + "/1/1");
        assertPhotoDiscarded(photo);
        assertDeletedAndConsistent(member);
    }

    /** "Từ chối" takes the same lock order as the approval. */
    @Test
    void aRejectionAndADeletionAtTheSameMomentEndWithoutAnError() throws Exception {
        long member = user("USER");
        long mod = user("MODERATOR");
        long photo = proofPhoto(member);
        long request = pendingRequest(member, photo);
        String reason = TagService.REJECT_REASONS.get(0);

        Outcome outcome = moderatorFirst(member, request, () -> tags.reject(mod, request, reason));

        assertThat(outcome.moderator()).as("rejection").isNull();
        assertThat(outcome.delete()).as("deletion").isNull();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS('/', status, reject_reason, reviewed_by = ?) FROM tag_requests WHERE id = ?""",
                String.class, mod, request)).isEqualTo("REJECTED/" + reason + "/1");
        assertPhotoDiscarded(photo);
        assertDeletedAndConsistent(member);
    }

    /**
     * The tester's set-up, which needs no knowledge of the lock order: a third connection holds the member's users
     * row, the approval and then the deletion start and both stop on a lock, and the users row is let go. Before the
     * fix the approval held the request row and waited for the users row while the deletion held the photo row and
     * waited for the request row: one of them died in a deadlock. Now both wait for the users row and InnoDB chooses who
     * gets it: either order ends without an error but the approval's 409 when the deletion went first.
     */
    @Test
    void whicheverGetsTheUsersRowFirstNeitherSideDeadlocks() throws Exception {
        long member = user("USER");
        long mod = user("MODERATOR");
        long photo = proofPhoto(member);
        long request = pendingRequest(member, photo);

        Future<?> approve;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection()) {
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "users", member);
            approve = pool.submit(() -> tags.approve(mod, request));
            awaitBlocked(1, "the approval never stopped on a lock", member, request);
            delete = pool.submit(() -> profiles.deleteAccount(member));
            awaitBlocked(2, "the deletion never stopped on a lock", member, request);
            assertThat(approve.isDone()).as("approval waits").isFalse();
            assertThat(delete.isDone()).as("deletion waits").isFalse();
            hold.commit();
        }
        String approval = failure(approve);
        assertThat(failure(delete)).as("deletion").isNull();
        if (approval == null) {
            assertThat(jdbc.queryForObject("SELECT status FROM tag_requests WHERE id = ?", String.class, request))
                    .as("approved first, then revoked by the deletion").isEqualTo("REVOKED");
        } else {
            assertThat(approval).as("approval after the deletion").isEqualTo("ApiException: " + TagService.HANDLED);
            assertThat(jdbc.queryForObject("SELECT CONCAT_WS('/', status, reject_reason) FROM tag_requests WHERE id = ?",
                    String.class, request)).isEqualTo("REJECTED/" + ACCOUNT_DELETED);
        }
        assertPhotoDiscarded(photo);
        assertDeletedAndConsistent(member);
    }

    // ---------------------------------------------------------------- helpers

    /** What each side threw (null = it went through); the data is read by the caller. */
    private record Outcome(String moderator, String delete) {
    }

    /**
     * The Moderator's action gets the users row first: a third connection holds the request row, so the action waits
     * there holding the member's users row; the deletion then waits for the users row; the request row is let go.
     */
    private Outcome moderatorFirst(long member, long request, Runnable action) throws Exception {
        Future<?> moderatorSide;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection(); Connection probe = dataSource.getConnection()) {
            probe.setAutoCommit(true);
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "tag_requests", request);
            moderatorSide = pool.submit(action);
            // the action locks the member's users row first, then waits for the request row this connection holds
            await(() -> lockedByOther(probe, "users", member), "the Moderator's action never took the users row");
            delete = pool.submit(() -> profiles.deleteAccount(member));
            awaitWaiting(usersRowLock(member), 1, "the deletion never waited for the users row");
            assertThat(moderatorSide.isDone()).as("the Moderator's action waits for the request row").isFalse();
            assertThat(delete.isDone()).as("deletion waits for the users row").isFalse();
            hold.commit();
        }
        return new Outcome(failure(moderatorSide), failure(delete));
    }

    /**
     * The deletion gets the users row first: a third connection holds the proof photo's media row, so the deletion
     * waits there holding the member's users row; the Moderator's action then waits for the users row; the photo row
     * is let go.
     */
    private Outcome deletionFirst(long member, long photo, Runnable action) throws Exception {
        Future<?> moderatorSide;
        Future<?> delete;
        try (Connection hold = dataSource.getConnection(); Connection probe = dataSource.getConnection()) {
            probe.setAutoCommit(true);
            hold.setAutoCommit(false);
            hold.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            lockRow(hold, "media", photo);
            delete = pool.submit(() -> profiles.deleteAccount(member));
            // the deletion locks the users row before it discards the proof photos
            await(() -> lockedByOther(probe, "users", member), "the deletion never took the users row");
            moderatorSide = pool.submit(action);
            awaitWaiting(usersRowLock(member), 1, "the Moderator's action never waited for the users row");
            assertThat(delete.isDone()).as("deletion waits for the photo row").isFalse();
            assertThat(moderatorSide.isDone()).as("the Moderator's action waits for the users row").isFalse();
            hold.commit();
        }
        return new Outcome(failure(moderatorSide), failure(delete));
    }

    private static void lockRow(Connection hold, String table, long id) throws SQLException {
        try (PreparedStatement lock = hold.prepareStatement("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE")) {
            lock.setLong(1, id);
            lock.executeQuery().close();
        }
    }

    /** The text both sides' users row lock holds ({@code SELECT … FROM users WHERE id = <id> FOR UPDATE}). */
    private static String usersRowLock(long member) {
        return "FROM users WHERE id = " + member + " FOR UPDATE";
    }

    /**
     * Waits until at least {@code n} other connections run a statement holding {@code fragment} (PROCESSLIST; the
     * driver sends the values inside the text, and a statement waiting for a row lock stays there). INNODB_TRX is not
     * enough: a transaction that has locked nothing yet is not listed there while it waits. Where PROCESSLIST cannot be
     * read, waits 1.5 s instead.
     */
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

    /**
     * Waits until at least {@code n} other connections have run one statement naming one of {@code ids} ("= id ") for
     * a second or more, i.e. they wait for a lock, whatever the statement. Where PROCESSLIST cannot be read, waits
     * 1.5 s instead.
     */
    private void awaitBlocked(int n, String failure, long... ids) throws Exception {
        StringBuilder names = new StringBuilder();
        List<Object> args = new ArrayList<>();
        for (long id : ids) {
            names.append(names.isEmpty() ? "" : " OR ").append("INFO LIKE ?");
            args.add("%= " + id + " %");
        }
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            Integer blocked;
            try {
                blocked = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM information_schema.PROCESSLIST
                        WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query' AND TIME >= 1 AND (%s)""".formatted(names),
                        Integer.class, args.toArray());
            } catch (DataAccessException unreadable) {
                Thread.sleep(1500);
                return;
            }
            if (blocked != null && blocked >= n) {
                return;
            }
            if (System.nanoTime() > end) {
                throw new AssertionError(failure + "; running: " + jdbc.queryForList("""
                        SELECT ID, STATE, TIME, LEFT(INFO, 100) AS info FROM information_schema.PROCESSLIST
                        WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query'"""));
            }
            Thread.sleep(50);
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

    private void assertDeletedAndConsistent(long member) {
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, member))
                .isEqualTo("DELETED");
        Map<String, Object> rows = jdbc.queryForMap("""
                SELECT COALESCE(SUM(status = 'APPROVED'), 0) AS approved, COALESCE(SUM(status = 'PENDING'), 0) AS pending
                FROM tag_requests WHERE user_id = ?""", member);
        assertThat(((Number) rows.get("approved")).intValue()).as("held tags of a deleted account").isZero();
        assertThat(((Number) rows.get("pending")).intValue()).as("waiting requests of a deleted account").isZero();
    }

    private void assertPhotoDiscarded(long photo) {
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM media WHERE id = ?", Boolean.class, photo))
                .as("proof photo discarded").isTrue();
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

    private long proofPhoto(long member) {
        jdbc.update("""
                INSERT INTO media (owner_id, media_type, storage_key, mime_type, size_bytes, scan_status)
                VALUES (?, 'IMAGE', ?, 'image/jpeg', 100, 'PROCESSING')""",
                member, "tagproof/2026/12/" + UUID.randomUUID() + ".jpg");
        return jdbc.queryForObject("SELECT MAX(id) FROM media WHERE owner_id = ?", Long.class, member);
    }

    private long pendingRequest(long member, Long photo) {
        jdbc.update("""
                INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, submitted_at,
                                          expires_at)
                VALUES (?, ?, ?, ?, 'PENDING', NOW(), NOW() + INTERVAL 14 DAY)""", member, kouhai, proofType, photo);
        return jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, member);
    }

    private long user(String role) {
        String email = "k4race-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K4 Race', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }
}
