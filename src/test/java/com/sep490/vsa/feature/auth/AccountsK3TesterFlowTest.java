package com.sep490.vsa.feature.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.user.ProfileService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K3 (independent tester), against MySQL ({@code asvsj_test}, the properties of SocialSignInFlowTest so the
 * Spring context is shared):
 * <ul>
 *   <li>"Xóa tài khoản" takes the users row before it waits for {@code push_subscriptions} (the order the push
 *       subscribe now uses: {@code NotifyRepository.lockSettings} locks the users row first). Checked without timing:
 *       while another transaction holds the member's push subscription, the users row must already be locked by the
 *       deletion ({@code FOR UPDATE NOWAIT} refused). With the order before K3 the deletion would wait on
 *       {@code push_subscriptions} holding nothing on users, and the probe would always get the row.</li>
 *   <li>A Google / Facebook id another account holds meets {@code uq_users_google} / {@code uq_users_facebook} inside
 *       {@code SocialLoginService.completeSignup}: {@code /api/auth/social/complete} answers 409 (it was a 500 before
 *       K3) and no account is left behind.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AccountsK3TesterFlowTest {

    private static final String CSRF = "test-csrf-token";
    /** MySQL ER_LOCK_NOWAIT: "Statement aborted because lock(s) could not be acquired immediately and NOWAIT is set." */
    private static final int LOCK_NOWAIT = 3572;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ProfileService profiles;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;

    private final String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    private final List<Long> users = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);   // push subscriptions and tokens cascade
        }
        // A failed sign-up of a test would have left an account under one of these emails
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "k3clash-%-" + tag + "@gmail.test");
    }

    @Test
    void deleteAccountHoldsTheUsersRowBeforeItWaitsForPushSubscriptions() throws Exception {
        long member = user("order");
        jdbc.update("""
                INSERT INTO push_subscriptions (user_id, endpoint, endpoint_hash, p256dh, auth)
                VALUES (?, ?, SHA2(?, 256), 'p256dh', 'auth')""",
                member, "https://fcm.googleapis.com/fcm/send/k3-" + tag, "k3-" + tag);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Another transaction (a browser subscribing or unsubscribing) holds the member's push subscription
            Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(t -> {
                jdbc.queryForList("SELECT id FROM push_subscriptions WHERE user_id = ? FOR UPDATE", Long.class, member);
                held.countDown();
                try {
                    assertThat(release.await(60, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> deleting = pool.submit(() -> profiles.deleteAccount(member));

            // The deletion cannot finish (it needs the push subscription); it must hold the users row meanwhile
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            boolean usersRowLocked = false;
            while (!usersRowLocked && System.nanoTime() < deadline) {
                assertThat(deleting.isDone()).as("the deletion waits for the push subscription").isFalse();
                usersRowLocked = usersRowLockedByAnother(member);
                if (!usersRowLocked) {
                    Thread.sleep(50);
                }
            }
            assertThat(usersRowLocked)
                    .as("users row locked by the deletion while it waits for push_subscriptions").isTrue();
            assertThat(deleting.isDone()).isFalse();
            assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, member))
                    .as("not committed yet").isEqualTo("ACTIVE");

            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            deleting.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        Map<String, Object> row = jdbc.queryForMap("SELECT status, google_id, facebook_id FROM users WHERE id = ?", member);
        assertThat(row).containsEntry("status", "DELETED").containsEntry("google_id", null).containsEntry("facebook_id", null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE user_id = ?", Long.class, member))
                .isZero();
    }

    @Test
    void aSocialSignUpWithAnIdAnotherAccountHoldsAnswers409AndLeavesNoAccount() throws Exception {
        for (String provider : List.of("GOOGLE", "FACEBOOK")) {
            long holder = user("holder" + provider.toLowerCase());
            String providerId = "k3-" + provider.toLowerCase() + "-" + tag;
            String column = "GOOGLE".equals(provider) ? "google_id" : "facebook_id";
            jdbc.update("UPDATE users SET " + column + " = ? WHERE id = ?", providerId, holder);
            // Another email: the email check passes, the id meets the unique key of its column
            String email = "k3clash-" + provider.toLowerCase() + "-" + tag + "@gmail.test";
            MockHttpSession session = new MockHttpSession();
            session.setAttribute(PendingSocialSignup.SESSION_KEY,
                    new PendingSocialSignup(provider, providerId, email, "Clash Test", null));

            mvc.perform(post("/api/auth/social/complete").session(session)
                            .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("displayName", "Clash Test",
                                    "adultConfirmed", true, "acceptTerms", true))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.message").value("Email này đã được đăng ký. Hãy đăng nhập."));

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email))
                    .as(provider + ": no account left behind").isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE " + column + " = ?", Long.class, providerId))
                    .as(provider + ": the id stays with its account").isOne();
            assertThat(jdbc.queryForObject("SELECT id FROM users WHERE " + column + " = ?", Long.class, providerId))
                    .isEqualTo(holder);
            // The same text in the other provider's column is another id: a sign-up holding it goes through
            String other = "GOOGLE".equals(provider) ? "FACEBOOK" : "GOOGLE";
            String otherEmail = "k3clash-other" + provider.toLowerCase() + "-" + tag + "@gmail.test";
            MockHttpSession otherSession = new MockHttpSession();
            otherSession.setAttribute(PendingSocialSignup.SESSION_KEY,
                    new PendingSocialSignup(other, providerId, otherEmail, "Other Test", null));
            mvc.perform(post("/api/auth/social/complete").session(otherSession)
                            .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("displayName", "Other Test",
                                    "adultConfirmed", true, "acceptTerms", true))))
                    .andExpect(status().isOk());
            String otherColumn = "GOOGLE".equals(other) ? "google_id" : "facebook_id";
            assertThat(jdbc.queryForObject("SELECT " + otherColumn + " FROM users WHERE email = ?", String.class,
                    otherEmail)).isEqualTo(providerId);
            assertThat(jdbc.queryForObject("SELECT JSON_LENGTH(consents) FROM users WHERE email = ?", Integer.class,
                    otherEmail)).isEqualTo(3);
        }
    }

    // ---------------------------------------------------------------- helpers

    /** {@code FOR UPDATE NOWAIT} on the users row from another connection (autocommit): refused while it is locked. */
    private boolean usersRowLockedByAnother(long userId) {
        try {
            jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE NOWAIT", Long.class, userId);
            return false;
        } catch (DataAccessException e) {
            Throwable cause = e.getMostSpecificCause();
            if (cause instanceof SQLException sql && sql.getErrorCode() == LOCK_NOWAIT) {
                return true;
            }
            throw e;
        }
    }

    private long user(String name) {
        String email = "k3t-" + name + "-" + tag + "@gmail.test";
        jdbc.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, is_adult_confirmed)
                VALUES (?, NULL, 'K3 Tester', 'USER', 'ACTIVE', TRUE)""", email);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }
}
