package com.sep490.vsa.feature.assistant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The second layer of masking on what the assistant read from a letter. */
class PersonalNumbersTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Mã số cá nhân: 123456789012|Mã số cá nhân: [số]",
            "My Number 1234 5678 9012 trên thẻ|My Number [số] trên thẻ",
            "個人番号 1234-5678-9012|個人番号 [số]",
            "番号：１２３４５６７８９０１２|番号：[số]",
            "Thẻ cư trú AB12345678CD còn hạn|Thẻ cư trú [số] còn hạn",
            "在留カード番号 ＡＢ１２３４５６７８ＣＤ|在留カード番号 [số]",
            "Hộ chiếu C1234567 cấp năm 2020|Hộ chiếu [số] cấp năm 2020",
            "Passport: TK1234567.|Passport: [số].",
            "口座番号 1234567|口座番号 [số]",
            "口座番号：0012-3456789|口座番号：[số]",
            "Số tài khoản: 9876543210 tại ngân hàng|Số tài khoản: [số] tại ngân hàng",
            "Account number 12-345678|Account number [số]",
    })
    void personalNumbersAreMasked(String text, String masked) {
        assertThat(PersonalNumbers.mask(text)).isEqualTo(masked);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Số tiền 12,000円, hạn 2026年12月8日",
            "Tổng cộng ¥123,456,789,012",
            "Tổng 123456789012円",
            "Số tiền 123456789012 yên",
            "Hạn nộp 2026/12/08, 令和8年12月8日",
            "〒123-4567 東京都荒川区",
            "Gọi 03-1234-5678 (Phòng thuế)",
            "Điện thoại 0120-123-456",
            "Mã hóa đơn 2026-12-08",
            "Tiền điện 3.456 yên",
            "Số 1234567890123 (13 chữ số)",
    })
    void amountsDatesPostalCodesAndOfficePhonesStay(String text) {
        assertThat(PersonalNumbers.mask(text)).isEqualTo(text);
    }

    /** What the review found unmasked: Unicode spaces and dashes, an account number followed by another number. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "個人番号　１２３４　５６７８　９０１２|個人番号　[số]",
            "個人番号 1234 5678 9012|個人番号 [số]",
            "口座番号　1234567|口座番号　[số]",
            "口座番号：　１２３４５６７|口座番号：　[số]",
            "My Number 1234‐5678‐9012|My Number [số]",
            "マイナンバー 1234ー5678ー9012|マイナンバー [số]",
            "マイナンバー1234 5678 9012|マイナンバー[số]",
            "Số định danh: 1234 – 5678 – 9012.|Số định danh: [số].",
            "番号 1234−5678−9012|番号 [số]",
            "口座番号 1234567 2026|口座番号 [số] 2026",
            "口座番号 1234567、2026年12月まで|口座番号 [số]、2026年12月まで",
            "口座番号（普通）1234567|口座番号（普通）[số]",
            "口座：普通 1234567|口座：普通 [số]",
            "STK: 0123456789|STK: [số]",
            "Không nhãn 1234 5678 9012|Không nhãn [số]",
    })
    void unicodeSpacesAndDashesAndOneAccountNumberOnly(String text, String masked) {
        assertThat(PersonalNumbers.mask(text)).isEqualTo(masked);
    }

    @Test
    void aMyNumberOnTheLineBelowItsLabelIsMasked() {
        assertThat(PersonalNumbers.mask("個人番号\n１２３４　５６７８　９０１２\n氏名 [số]"))
                .isEqualTo("個人番号\n[số]\n氏名 [số]");
        // Three numbers on three lines are not one number
        assertThat(PersonalNumbers.mask("2024\n2025\n2026")).isEqualTo("2024\n2025\n2026");
    }

    /** Tracking, inquiry, payment and customer numbers the Member needs stay readable. */
    @ParameterizedTest
    @ValueSource(strings = {
            "お問い合わせ番号：1234-5678-9012",
            "お問い合わせ番号　１２３４　５６７８　９０１２",
            "追跡番号 1234 5678 9012",
            "伝票番号 123456789012",
            "払込番号　１２３４５６７８９０１２",
            "受付番号: 1234-5678-9012",
            "お客様番号 1234-5678-9012",
            "オンライン決済番号 123456789012",
            "Mã tra cứu bưu kiện: 1234 5678 9012",
            "Mã thanh toán tại konbini: 1234-5678-9012",
            "Số tiếp nhận 123456789012",
            "Tracking number 1234 5678 9012",
            "口座 2026年12月",
            "口座振替日 12月26日",
    })
    void numbersTheMemberNeedsStay(String text) {
        assertThat(PersonalNumbers.mask(text)).isEqualTo(text);
    }

    @Test
    void theNearestLabelDecides() {
        assertThat(PersonalNumbers.mask("ご不在連絡票\nお問い合わせ番号\n1234-5678-9012"))
                .isEqualTo("ご不在連絡票\nお問い合わせ番号\n1234-5678-9012");
        assertThat(PersonalNumbers.mask("お問い合わせ番号 1234-5678-9012、個人番号 2345-6789-0123"))
                .isEqualTo("お問い合わせ番号 1234-5678-9012、個人番号 [số]");
        assertThat(PersonalNumbers.mask("個人番号 2345 6789 0123 / 追跡番号 1234 5678 9012"))
                .isEqualTo("個人番号 [số] / 追跡番号 1234 5678 9012");
        // A label far back (over 40 characters) no longer counts: masked
        assertThat(PersonalNumbers.mask("追跡番号はハガキの裏面に書いてあります。" + "あ".repeat(30) + " 1234 5678 9012"))
                .endsWith(" [số]");
    }

    @Test
    void nothingStaysNothing() {
        assertThat(PersonalNumbers.mask(null)).isNull();
        assertThat(PersonalNumbers.mask("")).isEmpty();
    }

    @Test
    void severalNumbersInOneText() {
        assertThat(PersonalNumbers.mask("Thẻ AB12345678CD, My Number 1234 5678 9012, hộ chiếu B7654321."))
                .isEqualTo("Thẻ [số], My Number [số], hộ chiếu [số].");
    }
}
