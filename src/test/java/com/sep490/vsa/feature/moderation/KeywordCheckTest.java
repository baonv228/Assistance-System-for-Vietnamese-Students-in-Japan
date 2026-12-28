package com.sep490.vsa.feature.moderation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** What a keyword is asked before it is saved, and what counts as a contact in a text the AI wants to publish. */
class KeywordCheckTest {

    @ParameterizedTest
    @ValueSource(strings = {"nhà thờ", "Nhà  Thờ", "có bác nào", "bạn gái gọi", "", "  ", "!!!"})
    void aKeywordTheFilterNeverFindsIsTold(String keyword) {
        assertThat(KeywordCheck.findsItself(keyword)).as(keyword).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"vay nóng", "cá độ", "visa nhanh", "việc nhẹ lương cao", "vay nong", "vay-nóng", "nhà thổ", "súng", "fb88", "abc", "詐欺", "パパ活", "casino",
            "bán bằng lái", "v.a.y n0ng", "888"})
    void anOrdinaryKeywordFindsItself(String keyword) {
        assertThat(KeywordCheck.findsItself(keyword)).as(keyword).isTrue();
    }

    /** Every keyword the migrations bring could be typed in again by an Admin. */
    @Test
    void everySeededKeywordFindsItself() throws IOException {
        for (String file : List.of("V5__prostitution_gambling_keywords.sql",
                "V6__general_prostitution_gambling_keywords.sql")) {
            int found = 0;
            try (InputStream in = getClass().getResourceAsStream("/db/migration/" + file)) {
                String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)--.*$", "");
                Matcher keywords = Pattern.compile("\\('([^']+)'\\)").matcher(sql);
                while (keywords.find()) {
                    assertThat(KeywordCheck.findsItself(keywords.group(1))).as(keywords.group(1)).isTrue();
                    found++;
                }
            }
            assertThat(found).as(file).isGreaterThan(20);
        }
    }

    @Test
    void contacts() {
        for (String contact : List.of("xem tại abc.com", "gọi 0901234567", "gọi 03 1234 5678", "+84 901 234 567",
                "０９０－１２３４－５６７８", "zalo: abc123", "@abc_123", "a.b@mail.jp", "ig = ba.nguyen", "STK 1903123456")) {
            assertThat(ContactCheck.holdsContact(contact)).as(contact).isTrue();
        }
        for (String none : List.of("", "mất 1.000.000.000 đồng", "2024 - 2025", "10.000 yên", "27/12/2026 lúc 08:00",
                "đọc xong @ nhà", "line tàu Yamanote", "chơi facebook cả ngày", "tầng 1.5, phòng 0302")) {
            assertThat(ContactCheck.holdsContact(none)).as(none).isFalse();
        }
        assertThat(ContactCheck.holdsContact(null)).isFalse();
    }
}
