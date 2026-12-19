package com.sep490.vsa.feature.chat.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Optional;

/**
 * The server's VAPID key pair (RFC 8292), from the configuration: {@code app.push.vapid.public-key} /
 * {@code app.push.vapid.private-key} (env {@code VAPID_PUBLIC_KEY} / {@code VAPID_PRIVATE_KEY}, base64url: the 65-byte
 * uncompressed P-256 point and the 32-byte scalar). Loaded and checked once at start, kept in memory, never generated:
 * browsers subscribed with this public key, so a new pair would silently stop every subscription (the push services
 * answer 401/403).
 * <p>
 * Transition (database slimming, block K1): while both properties are blank, the pair is read from the old
 * {@code web_push_keys} row (id 1, read only) and a WARN asks to copy it into the environment before the table is
 * dropped ({@code docs/database/rut-gon-50-bang/contract/K1.sql}). With neither, the application refuses to start
 * with a clear message. A configured pair that differs from a row still present is logged as an ERROR and used
 * anyway (test databases hold random rows of the old code; the tests use a fixed test pair).
 */
@Component
public class WebPushKeyStore {

    private static final Logger log = LoggerFactory.getLogger(WebPushKeyStore.class);

    /** MySQL: "Table … doesn't exist" (the row's table was dropped by the contract step). */
    private static final int NO_SUCH_TABLE = 1146;

    /** @param publicRaw the raw uncompressed point, as the browser and the VAPID header want it */
    public record VapidKeys(ECPublicKey publicKey, ECPrivateKey privateKey, byte[] publicRaw) {

        public String publicKeyBase64Url() {
            return P256.encode(publicRaw);
        }
    }

    private final VapidKeys keys;

    public WebPushKeyStore(JdbcTemplate jdbc,
                           @Value("${app.push.vapid.public-key:}") String publicKey,
                           @Value("${app.push.vapid.private-key:}") String privateKey) {
        this.keys = load(jdbc, publicKey, privateKey);       // eager: a missing or broken pair stops the start
    }

    public VapidKeys keys() {
        return keys;
    }

    static VapidKeys load(JdbcTemplate jdbc, String publicKey, String privateKey) {
        boolean hasPublic = publicKey != null && !publicKey.isBlank();
        boolean hasPrivate = privateKey != null && !privateKey.isBlank();
        if (hasPublic != hasPrivate) {
            throw new IllegalStateException("Set both VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY (app.push.vapid.public-key / "
                    + "app.push.vapid.private-key), or neither while the web_push_keys row still exists.");
        }
        if (hasPublic) {
            VapidKeys configured = pair(publicKey.strip(), privateKey.strip(), "the configuration");
            compareWithRow(jdbc, configured);
            log.info("Web Push VAPID keys: from the configuration (public key {}…)",
                    configured.publicKeyBase64Url().substring(0, 12));
            return configured;
        }
        String[] stored = storedRow(jdbc).orElseThrow(() -> new IllegalStateException(
                "Web Push needs the server's VAPID key pair: set VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY "
                        + "(app.push.vapid.public-key / app.push.vapid.private-key) to the pair the browsers subscribed "
                        + "with (see application-local.properties.example)."));
        VapidKeys fromRow = pair(stored[0], stored[1], "the web_push_keys row");
        log.warn("Web Push VAPID keys: read from the web_push_keys table (transition, public key {}…). Set "
                        + "VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY to that pair before the table is dropped "
                        + "(docs/database/rut-gon-50-bang/contract/K1.sql).",
                fromRow.publicKeyBase64Url().substring(0, 12));
        return fromRow;
    }

    /** Logs an ERROR when the old row holds another pair; never stops the start (a comparison only). */
    private static void compareWithRow(JdbcTemplate jdbc, VapidKeys configured) {
        Optional<String[]> row;
        try {
            row = storedRow(jdbc);
        } catch (DataAccessException e) {
            log.warn("Web Push: could not compare the configured VAPID key with the web_push_keys row: {}",
                    e.getMessage());
            return;
        }
        row.filter(r -> !samePublicKey(r[0], configured.publicRaw())).ifPresent(r -> log.error(
                "Web Push: VAPID_PUBLIC_KEY differs from the web_push_keys row; browsers that subscribed with the row's "
                        + "key will not receive pushes until they subscribe again. Copy the row's pair into the "
                        + "environment."));
    }

    private static boolean samePublicKey(String stored, byte[] configuredRaw) {
        try {
            return Arrays.equals(P256.decode(stored), configuredRaw);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Never generates and never writes: reads the one row; a database where the table is gone answers empty. */
    private static Optional<String[]> storedRow(JdbcTemplate jdbc) {
        try {
            return jdbc.query("SELECT public_key, private_key FROM web_push_keys WHERE id = 1",
                    (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}).stream().findFirst();
        } catch (DataAccessException e) {
            if (isNoSuchTable(e)) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private static boolean isNoSuchTable(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql
                    && (sql.getErrorCode() == NO_SUCH_TABLE || "42S02".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }

    /** Decodes and checks the pair: a P-256 point, a valid scalar, and the two belong together (sign, then verify). */
    static VapidKeys pair(String publicKey, String privateKey, String source) {
        VapidKeys keys;
        try {
            byte[] raw = P256.decode(publicKey);
            keys = new VapidKeys(P256.publicKey(raw), P256.privateKey(P256.decode(privateKey)), raw);
        } catch (IllegalArgumentException e) {
            // Never the key itself in the message
            throw new IllegalStateException("The VAPID key pair of " + source + " is not a valid P-256 pair "
                    + "(base64url: a 65-byte public point and a 32-byte private key).", e);
        }
        try {
            byte[] probe = "asvsj-vapid-check".getBytes(StandardCharsets.US_ASCII);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(keys.privateKey());
            signer.update(probe);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(keys.publicKey());
            verifier.update(probe);
            if (!verifier.verify(signature)) {
                throw new IllegalStateException("The VAPID public and private key of " + source + " are not one pair.");
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The VAPID key pair of " + source + " could not be checked.", e);
        }
        return keys;
    }
}
