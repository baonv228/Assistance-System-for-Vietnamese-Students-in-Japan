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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Where the server's VAPID key pair comes from ({@link WebPushKeyStore}): the configuration
 * ({@code app.push.vapid.public-key} / {@code private-key}, env VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY), else the old
 * web_push_keys row during the transition (read only), else the start is refused. A pair is never generated and nothing
 * is ever written. The database is a Mockito {@link JdbcTemplate}; the keys come from {@link P256#generate()}.
 */
@DisplayName("WebPushKeyStore – cặp khóa VAPID từ cấu hình")
class WebPushKeyStoreTest {

    private static final String ROW_SQL = "SELECT public_key, private_key FROM web_push_keys WHERE id = 1";

    private JdbcTemplate jdbc;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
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
    @DisplayName("Có cả hai khóa trong cấu hình: dùng cặp đó; bảng cũ chỉ được đọc để so, không ghi gì")
    void theConfiguredPairIsUsedAndNothingIsWritten() {
        String[] pair = newPair();
        row(pair);

        VapidKeys keys = WebPushKeyStore.load(jdbc, pair[0], pair[1]);

        assertThat(keys.publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(P256.scalar(keys.privateKey())).isEqualTo(P256.decode(pair[1]));
        assertThat(keys.publicRaw()).hasSize(65).startsWith(0x04);
        verify(jdbc).query(anyString(), any(RowMapper.class));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoMoreInteractions(jdbc);
        assertThat(logged(Level.ERROR)).isEmpty();
        assertThat(logged(Level.INFO)).anyMatch(m -> m.contains("from the configuration"));
    }

    @Test
    @DisplayName("Cấu hình khác dòng web_push_keys: vẫn dùng cấu hình, ghi ERROR, không dừng khởi động")
    void aConfiguredPairOtherThanTheRowLogsAnErrorAndIsStillUsed() {
        String[] configured = newPair();
        row(newPair());

        VapidKeys keys = WebPushKeyStore.load(jdbc, configured[0], configured[1]);

        assertThat(keys.publicKeyBase64Url()).isEqualTo(configured[0]);
        assertThat(logged(Level.ERROR)).singleElement().asString()
                .contains("VAPID_PUBLIC_KEY differs from the web_push_keys row")
                .doesNotContain(configured[1]);
    }

    @Test
    @DisplayName("Cấu hình có mà bảng cũ đã bị xóa (1146): dùng cấu hình, không lỗi")
    void aConfiguredPairWorksWhenTheTableIsGone() {
        String[] pair = newPair();
        when(jdbc.query(anyString(), any(RowMapper.class))).thenThrow(noSuchTable());

        assertThat(WebPushKeyStore.load(jdbc, pair[0], pair[1]).publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(logged(Level.ERROR)).isEmpty();
    }

    @Test
    @DisplayName("Cấu hình có mà không đọc được bảng cũ để so (lỗi khác): chỉ cảnh báo, vẫn dùng cấu hình")
    void aConfiguredPairIsUsedWhenTheComparisonCannotRead() {
        String[] pair = newPair();
        when(jdbc.query(anyString(), any(RowMapper.class)))
                .thenThrow(new DataAccessResourceFailureException("connection lost"));

        assertThat(WebPushKeyStore.load(jdbc, pair[0], pair[1]).publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(logged(Level.WARN)).anyMatch(m -> m.contains("could not compare"));
    }

    @Test
    @DisplayName("Chỉ có một trong hai khóa: từ chối khởi động, nêu tên cả hai biến")
    void onlyOneKeyIsRefused() {
        String[] pair = newPair();
        for (String[] half : List.of(new String[]{pair[0], ""}, new String[]{"  ", pair[1]},
                new String[]{null, pair[1]}, new String[]{pair[0], null})) {
            assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, half[0], half[1]))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("VAPID_PUBLIC_KEY")
                    .hasMessageContaining("VAPID_PRIVATE_KEY");
        }
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("Khóa công khai của cặp này, khóa riêng của cặp khác: \"are not one pair\"")
    void keysOfTwoPairsAreRefused() {
        String[] one = newPair();
        String[] other = newPair();

        assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, one[0], other[1]))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("are not one pair")
                .hasMessageNotContaining(other[1]);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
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
            assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, bad[0], bad[1]))
                    .as(bad[0] + " / " + bad[1])
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("of the configuration")
                    .hasMessageNotContaining(bad[1]);
        }
    }

    @Test
    @DisplayName("Cấu hình trống, còn dòng web_push_keys: dùng cặp của dòng (chuyển tiếp), ghi WARN")
    void withoutConfigurationTheRowIsRead() {
        String[] stored = newPair();
        row(stored);

        VapidKeys keys = WebPushKeyStore.load(jdbc, "", " ");

        assertThat(keys.publicKeyBase64Url()).isEqualTo(stored[0]);
        assertThat(P256.scalar(keys.privateKey())).isEqualTo(P256.decode(stored[1]));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        assertThat(logged(Level.WARN)).anyMatch(m -> m.contains("read from the web_push_keys table"));
    }

    @Test
    @DisplayName("Cấu hình trống, dòng web_push_keys hỏng: từ chối khởi động")
    void aBrokenRowIsRefused() {
        String[] one = newPair();
        String[] other = newPair();
        row(new String[]{one[0], other[1]});

        assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("of the web_push_keys row");
    }

    @Test
    @DisplayName("Cấu hình trống và không có dòng: từ chối khởi động, nêu VAPID_PUBLIC_KEY")
    void withoutConfigurationAndWithoutRowTheStartIsRefused() {
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of());

        assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, null, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("VAPID_PUBLIC_KEY")
                .hasMessageContaining("VAPID_PRIVATE_KEY");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(jdbc, never()).update(anyString());
    }

    @Test
    @DisplayName("Cấu hình trống và bảng đã bị xóa (1146): cùng thông báo từ chối")
    void withoutConfigurationAndWithoutTableTheStartIsRefused() {
        when(jdbc.query(anyString(), any(RowMapper.class))).thenThrow(noSuchTable());

        assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, "", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Web Push needs the server's VAPID key pair")
                .hasMessageContaining("VAPID_PUBLIC_KEY");
    }

    @Test
    @DisplayName("Cấu hình trống và lỗi SQL khác: ném lại nguyên lỗi")
    void anotherSqlErrorIsRethrown() {
        DataAccessResourceFailureException down = new DataAccessResourceFailureException("connection lost",
                new SQLException("Communications link failure", "08S01", 0));
        when(jdbc.query(anyString(), any(RowMapper.class))).thenThrow(down);

        assertThatThrownBy(() -> WebPushKeyStore.load(jdbc, "", "")).isSameAs(down);
    }

    @Test
    @DisplayName("Bean đọc cặp một lần lúc tạo, bỏ khoảng trắng hai đầu")
    void theBeanLoadsThePairOnceAtStart() {
        String[] pair = newPair();
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of());

        WebPushKeyStore store = new WebPushKeyStore(jdbc, " " + pair[0] + "\n", pair[1] + " ");

        assertThat(store.keys().publicKeyBase64Url()).isEqualTo(pair[0]);
        assertThat(store.keys()).isSameAs(store.keys());
        verify(jdbc).query(anyString(), any(RowMapper.class));
        verifyNoMoreInteractions(jdbc);
    }

    // ---------------------------------------------------------------- helpers

    /** {public base64url (65-byte point), private base64url (32-byte scalar)} of a new P-256 pair. */
    private static String[] newPair() {
        KeyPair pair = P256.generate();
        return new String[]{P256.encode(P256.raw((ECPublicKey) pair.getPublic())),
                P256.encode(P256.scalar((ECPrivateKey) pair.getPrivate()))};
    }

    @SuppressWarnings("unchecked")
    private void row(String[] pair) {
        when(jdbc.query(org.mockito.ArgumentMatchers.eq(ROW_SQL), any(RowMapper.class)))
                .thenReturn(List.<String[]>of(pair));
    }

    private static BadSqlGrammarException noSuchTable() {
        return new BadSqlGrammarException("read web_push_keys", ROW_SQL,
                new SQLException("Table 'asvsj.web_push_keys' doesn't exist", "42S02", 1146));
    }

    private List<String> logged(Level level) {
        return logs.list.stream().filter(e -> e.getLevel() == level).map(ILoggingEvent::getFormattedMessage).toList();
    }
}
