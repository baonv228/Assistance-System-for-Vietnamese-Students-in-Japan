package com.sep490.vsa.feature.chat.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

/**
 * The server's VAPID key pair (RFC 8292), from the configuration: {@code app.push.vapid.public-key} /
 * {@code app.push.vapid.private-key} (env {@code VAPID_PUBLIC_KEY} / {@code VAPID_PRIVATE_KEY}, base64url: the 65-byte
 * uncompressed P-256 point and the 32-byte scalar). Loaded and checked once at start, kept in memory, never generated:
 * browsers subscribed with this public key, so a new pair would silently stop every subscription (the push services
 * answer 401/403).
 * <p>
 * Without a pair the application refuses to start with a clear message. (Until V49 dropped it, the old
 * {@code web_push_keys} table was read when both properties were blank.)
 */
@Component
public class WebPushKeyStore {

    private static final Logger log = LoggerFactory.getLogger(WebPushKeyStore.class);

    /** @param publicRaw the raw uncompressed point, as the browser and the VAPID header want it */
    public record VapidKeys(ECPublicKey publicKey, ECPrivateKey privateKey, byte[] publicRaw) {

        public String publicKeyBase64Url() {
            return P256.encode(publicRaw);
        }
    }

    private final VapidKeys keys;

    public WebPushKeyStore(@Value("${app.push.vapid.public-key:}") String publicKey,
                           @Value("${app.push.vapid.private-key:}") String privateKey) {
        this.keys = load(publicKey, privateKey);       // eager: a missing or broken pair stops the start
    }

    public VapidKeys keys() {
        return keys;
    }

    static VapidKeys load(String publicKey, String privateKey) {
        boolean hasPublic = publicKey != null && !publicKey.isBlank();
        boolean hasPrivate = privateKey != null && !privateKey.isBlank();
        if (hasPublic != hasPrivate) {
            throw new IllegalStateException("Set both VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY (app.push.vapid.public-key / "
                    + "app.push.vapid.private-key).");
        }
        if (!hasPublic) {
            throw new IllegalStateException(
                    "Web Push needs the server's VAPID key pair: set VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY "
                            + "(app.push.vapid.public-key / app.push.vapid.private-key) to the pair the browsers "
                            + "subscribed with (see application-local.properties.example).");
        }
        VapidKeys configured = pair(publicKey.strip(), privateKey.strip());
        log.info("Web Push VAPID keys: from the configuration (public key {}…)",
                configured.publicKeyBase64Url().substring(0, 12));
        return configured;
    }

    /** Decodes and checks the pair: a P-256 point, a valid scalar, and the two belong together (sign, then verify). */
    static VapidKeys pair(String publicKey, String privateKey) {
        VapidKeys keys;
        try {
            byte[] raw = P256.decode(publicKey);
            keys = new VapidKeys(P256.publicKey(raw), P256.privateKey(P256.decode(privateKey)), raw);
        } catch (IllegalArgumentException e) {
            // Never the key itself in the message
            throw new IllegalStateException("The VAPID key pair of the configuration is not a valid P-256 pair "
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
                throw new IllegalStateException("The VAPID public and private key of the configuration are not one pair.");
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The VAPID key pair of the configuration could not be checked.", e);
        }
        return keys;
    }
}
