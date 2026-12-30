package com.sep490.vsa.feature.chat.notify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sep490.vsa.feature.chat.notify.WebPushKeyStore.VapidKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;

/**
 * Where the server's VAPID key pair comes from ({@link WebPushKeyStore}): the configuration
 * ({@code app.push.vapid.public-key} / {@code private-key}, env VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY), else the old
 * web_push_keys row during the transition (read only), else the start is refused. A pair is never generated and nothing
 * is ever written. The database is a Mockito {@link JdbcTemplate}; the keys come from {@link P256#generate()}.
 */
@DisplayName("WebPushKeyStore – cặp khóa VAPID từ cấu hình")
class WebPushKeyStoreTest {

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(WebPushKeyStore.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        logger.setLevel(Level.INFO);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    @Test
    @DisplayName("Có cả hai khóa trong cấu hình: dùng cặp đó")
    void theConfiguredPairIsUsed() {
        String[] pair = newPair();

        VapidKeys keys = WebPushKeyStore.load(pair[0], pair[1]);

        assertThat(keys.publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(P256.scalar(keys.privateKey())).isEqualTo(P256.decode(pair[1]));
        assertThat(keys.publicRaw()).hasSize(65).startsWith(0x04);
        assertThat(logged(Level.ERROR)).isEmpty();
        assertThat(logged(Level.INFO)).anyMatch(m -> m.contains("from the configuration"));
    }

    @Test
    @DisplayName("Chỉ có một trong hai khóa: từ chối khởi động, nêu tên cả hai biến")
    void onlyOneKeyIsRefused() {
        String[] pair = newPair();
        for (String[] half : List.of(new String[]{pair[0], ""}, new String[]{"  ", pair[1]},
                new String[]{null, pair[1]}, new String[]{pair[0], null})) {
            assertThatThrownBy(() -> WebPushKeyStore.load(half[0], half[1]))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("VAPID_PUBLIC_KEY")
                    .hasMessageContaining("VAPID_PRIVATE_KEY");
        }
    }

    @Test
    @DisplayName("Khóa công khai của cặp này, khóa riêng của cặp khác: \"are not one pair\"")
    void keysOfTwoPairsAreRefused() {
        String[] one = newPair();
        String[] other = newPair();

        assertThatThrownBy(() -> WebPushKeyStore.load(one[0], other[1]))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("are not one pair")
                .hasMessageNotContaining(other[1]);
    }

    @Test
    @DisplayName("Không phải base64url hoặc không nằm trên đường cong P-256: từ chối, không in khóa")
    void brokenKeysAreRefused() {
        String[] pair = newPair();
        byte[] offCurve = P256.decode(pair[0]);
        offCurve[64] ^= 0x01;
        String zeroScalar = P256.encode(new byte[32]);
        for (String[] bad : List.of(
                new String[]{"không-phải-base64!", pair[1]},
                new String[]{P256.encode(offCurve), pair[1]},
                new String[]{P256.encode(new byte[64]), pair[1]},
                new String[]{pair[0], zeroScalar},
                new String[]{pair[0], P256.encode(new byte[31])})) {
            assertThatThrownBy(() -> WebPushKeyStore.load(bad[0], bad[1]))
                    .as(bad[0] + " / " + bad[1])
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("of the configuration")
                    .hasMessageNotContaining(bad[1]);
        }
    }

    @Test
    @DisplayName("Cấu hình trống: từ chối khởi động, nêu VAPID_PUBLIC_KEY")
    void withoutConfigurationTheStartIsRefused() {
        for (String[] blank : List.of(new String[]{null, ""}, new String[]{"", ""}, new String[]{" ", null})) {
            assertThatThrownBy(() -> new WebPushKeyStore(blank[0], blank[1]))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Web Push needs the server's VAPID key pair")
                    .hasMessageContaining("VAPID_PUBLIC_KEY")
                    .hasMessageContaining("VAPID_PRIVATE_KEY");
        }
    }

    @Test
    @DisplayName("Bean đọc cặp một lần lúc tạo, bỏ khoảng trắng hai đầu")
    void theBeanLoadsThePairOnceAtStart() {
        String[] pair = newPair();
        WebPushKeyStore store = new WebPushKeyStore(" " + pair[0] + "\n", pair[1] + " ");

        assertThat(store.keys().publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(store.keys()).isSameAs(store.keys());
    }

    // ---------------------------------------------------------------- helpers

    /** {public base64url (65-byte point), private base64url (32-byte scalar)} of a new P-256 pair. */
    private static String[] newPair() {
        KeyPair pair = P256.generate();
        return new String[]{P256.encode(P256.raw((ECPublicKey) pair.getPublic())),
                P256.encode(P256.scalar((ECPrivateKey) pair.getPrivate()))};
    }

    private List<String> logged(Level level) {
        return logs.list.stream().filter(e -> e.getLevel() == level).map(ILoggingEvent::getFormattedMessage).toList();
    }
}
