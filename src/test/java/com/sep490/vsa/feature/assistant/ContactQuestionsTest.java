package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.ContactQuestions.Asked;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Contact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Group;
import com.sep490.vsa.feature.emergency.EmergencyDtos.PublicList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Questions for a number of the "Khẩn cấp" list (retest TC096, TC097), on rows as V29 has them. */
class ContactQuestionsTest {

    private static final LocalDate CHECKED = LocalDate.of(2026, 12, 8);
    private static final Contact TOKYO = contact("Đại sứ quán Việt Nam tại Nhật Bản (Tokyo)", "03-3466-3311",
            "Tổng đài. Địa chỉ: 50-11 Motoyoyogi-cho, Shibuya-ku, Tokyo.", "Tiếng Việt", null);
    private static final Contact OSAKA = contact("Tổng Lãnh sự quán Việt Nam tại Osaka – tổng đài", "072-221-6666",
            "Địa chỉ: 4-2-15 Ichinocho Higashi, Sakai-ku, Sakai-shi, Osaka.", "Tiếng Việt", null);
    private static final Contact WEEKEND = contact("Tổng Lãnh sự quán Fukuoka – khẩn cấp ngày nghỉ", "080-3984-6668",
            "Số khẩn cấp vào cuối tuần và ngày lễ.", "Tiếng Việt", "Cuối tuần và ngày lễ");
    private static final Contact ENGLISH = contact("Cảnh sát Tokyo – đường dây tiếng Anh", "03-3501-0110",
            "Đường dây hỗ trợ bằng tiếng Anh của Sở Cảnh sát Tokyo.", "Tiếng Anh", "24/7, quanh năm");
    private static final Contact STAY = contact("Thông tin lưu trú (Cục Xuất nhập cảnh)", "0570-013904",
            "Hỏi về thủ tục nhập cảnh và lưu trú của người nước ngoài.", "Có tiếng Việt (và tiếng Nhật, Anh…)",
            "Thứ Hai–Thứ Sáu 8:30–17:15");
    private static final Contact LABOUR = contact("Tư vấn cho lao động nước ngoài (tiếng Việt)", "0570-001-706",
            "Tư vấn bằng tiếng Việt về điều kiện lao động.", "Tiếng Việt", "Thứ Hai–Thứ Sáu 10:00–15:00");
    private static final PublicList LIST = new PublicList(List.of(
            new Group("EMBASSY", "Đại sứ quán và Lãnh sự quán", List.of(TOKYO, OSAKA, WEEKEND)),
            new Group("SUPPORT", "Hỗ trợ người nước ngoài", List.of(ENGLISH, STAY, LABOUR))), Instant.EPOCH);

    private static Contact contact(String name, String phone, String description, String languages, String hours) {
        return new Contact(1L, name, phone, phone.replace("-", ""), description, languages, hours, null,
                "https://example.go.jp/", CHECKED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Em cần liên hệ Đại sứ quán Việt Nam tại Nhật.",
            "Số điện thoại đại sứ quán Việt Nam?",
            "sđt đsq vn ở nhật",
            "Đại sứ quán ở đâu vậy?",
            "dai su quan viet nam tai nhat so may",
            "Địa chỉ Lãnh sự quán Việt Nam",
            "ベトナム大使館の電話番号",
    })
    void theEmbassyIsAnsweredFromTheList(String question) {
        Asked asked = ContactQuestions.ask(question, LIST);
        assertThat(asked).as(question).isNotNull();
        assertThat(asked.group()).isEqualTo(ContactQuestions.EMBASSY);
        assertThat(asked.only()).as(question).isTrue();
        assertThat(asked.rows()).containsExactly(TOKYO, OSAKA, WEEKEND);
    }

    @Test
    void aPlaceChoosesItsOfficeAndAnUnknownOneIsSaid() {
        Asked osaka = ContactQuestions.ask("Số điện thoại lãnh sự quán Việt Nam ở Osaka", LIST);
        assertThat(osaka.rows()).containsExactly(OSAKA);
        assertThat(ContactQuestions.text(osaka)).doesNotContain("phụ trách");
        Asked sapporo = ContactQuestions.ask("Em ở Sapporo thì gọi đại sứ quán Việt Nam số nào?", LIST);
        assertThat(sapporo.rows()).hasSize(3);
        assertThat(ContactQuestions.text(sapporo)).contains("chưa ghi cơ quan nào phụ trách Sapporo");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Em cần đường dây hỗ trợ tiếng Việt cho người nước ngoài.",
            "Hotline tiếng Việt",
            "Có tổng đài tư vấn tiếng Việt nào không?",
            "Tư vấn bằng tiếng Việt ở đâu?",
    })
    void theHelpLinesInVietnamese(String question) {
        Asked asked = ContactQuestions.ask(question, LIST);
        assertThat(asked).as(question).isNotNull();
        assertThat(asked.group()).isEqualTo(ContactQuestions.SUPPORT);
        assertThat(asked.only()).as(question).isTrue();
        assertThat(asked.rows()).containsExactly(STAY, LABOUR);
    }

    @Test
    void aSubjectOfTheListNarrowsIt() {
        assertThat(ContactQuestions.ask("Đường dây tư vấn lao động bằng tiếng Việt", LIST).rows())
                .containsExactly(LABOUR);
        assertThat(ContactQuestions.ask("Hotline tiếng Việt hỏi về visa", LIST).rows()).containsExactly(STAY);
    }

    @Test
    void aQuestionAboutSomethingElseTooIsNotAnsweredFromTheListAlone() {
        Asked asked = ContactQuestions.ask("Mất hộ chiếu thì gọi đại sứ quán số mấy?", LIST);
        assertThat(asked).isNotNull();
        assertThat(asked.only()).isFalse();
        assertThat(ContactQuestions.passage(asked).content()).contains("03-3466-3311").contains("072-221-6666");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Mất hộ chiếu Việt Nam thì làm gì?",
            "Xin visa ở Đại sứ quán Nhật Bản tại Việt Nam cần gì?",
            "Số điện thoại đại sứ quán Hàn Quốc",
            "Trường có hỗ trợ tìm nhà không?",
            "Làm sao đăng ký số điện thoại ở Nhật?",
            "Gia hạn hộ chiếu ở đại sứ quán cần giấy tờ gì?",
            "Học tiếng Nhật ở đâu?",
    })
    void otherQuestionsAreSearched(String question) {
        Asked asked = ContactQuestions.ask(question, LIST);
        assertThat(asked == null || !asked.only()).as(question).isTrue();
    }

    @Test
    void theAnswerCopiesTheListAndPromisesNothingMore() {
        Asked asked = ContactQuestions.ask("Em cần liên hệ Đại sứ quán Việt Nam tại Nhật.", LIST);
        String text = ContactQuestions.text(asked);
        assertThat(text).startsWith("Số liên hệ cơ quan đại diện Việt Nam tại Nhật")
                .contains("- Đại sứ quán Việt Nam tại Nhật Bản (Tokyo): 03-3466-3311. Tổng đài.")
                .contains("50-11 Motoyoyogi-cho").contains("[1]").contains("[3]")
                .contains("Giờ: Cuối tuần và ngày lễ")
                .contains("danh bạ chưa có giờ làm việc").contains("kiểm tra ngày 08/12/2026")
                .doesNotContain("24/7").doesNotContain("..");
        assertThat(ContactQuestions.citations(asked)).hasSize(3).allSatisfy(source -> {
            assertThat(source.sourceType()).isEqualTo(ContactQuestions.SOURCE);
            assertThat(source.link()).isEqualTo("/emergency");
            assertThat(source.sourceUrl()).isEqualTo("https://example.go.jp/");
            assertThat(source.chunkId()).isNull();
        });
        String lines = ContactQuestions.text(ContactQuestions.ask("Hotline tiếng Việt", LIST));
        assertThat(lines).contains("0570-013904").contains("8:30–17:15").doesNotContain("03-3501-0110")
                .doesNotContain("danh bạ chưa có giờ");
    }

    @Test
    void anEmptyListAnswersNothing() {
        assertThat(ContactQuestions.ask("Hotline tiếng Việt", new PublicList(List.of(), null))).isNull();
        assertThat(ContactQuestions.vietnameseLine(LIST, "Xuất nhập cảnh")).isEqualTo(STAY);
        assertThat(ContactQuestions.vietnameseLine(LIST, "Cảnh sát Tokyo")).isNull();
    }
}
