package com.sep490.vsa.feature.assistant;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SmallTalkTest {

    @Test
    void greetingsThanksAndCallsForHelpAreSmallTalk() {
        for (String text : List.of("chào", "Chào bạn", "xin chào Senpai", "chaof", "hello", "Hi!", "alo",
                "chào buổi sáng ạ", "こんにちは", "konnichiwa")) {
            assertThat(SmallTalk.detect(text)).as(text).isEqualTo(SmallTalk.Kind.GREETING);
        }
        for (String text : List.of("cảm ơn", "cảm ơn bạn nhiều nha", "cam on", "thanks", "thank you so much",
                "ありがとう", "tks")) {
            assertThat(SmallTalk.detect(text)).as(text).isEqualTo(SmallTalk.Kind.THANKS);
        }
        for (String text : List.of("help", "giúp mình với", "tôi cần giúp đỡ", "cần hỗ trợ", "chào, giúp mình với")) {
            assertThat(SmallTalk.detect(text)).as(text).isEqualTo(SmallTalk.Kind.HELP);
        }
        for (String text : List.of("bạn là ai", "bạn là ai vậy", "bạn làm được gì", "who are you")) {
            assertThat(SmallTalk.detect(text)).as(text).isEqualTo(SmallTalk.Kind.WHO);
        }
        assertThat(SmallTalk.detect("tạm biệt nhé")).isEqualTo(SmallTalk.Kind.BYE);
        assertThat(SmallTalk.detect("ok")).isEqualTo(SmallTalk.Kind.ACK);
        assertThat(SmallTalk.detect("ok, cảm ơn")).isEqualTo(SmallTalk.Kind.THANKS);
    }

    @Test
    void questionsAreNotSmallTalk() {
        for (String text : List.of("chào bạn, mất thẻ cư trú thì sao?", "giúp mình gia hạn visa", "rác", "visa",
                "cảm ơn, còn thuế thì sao?", "đi", "ai", "", "   ", "bạn bè ở Nhật", "làm thêm được bao nhiêu giờ")) {
            assertThat(SmallTalk.detect(text)).as(text).isNull();
        }
        assertThat(SmallTalk.detect(null)).isNull();
        // A long text is never small talk
        assertThat(SmallTalk.detect("chào ".repeat(13))).isNull();
    }

    @Test
    void aQuestionIsSearchedWithoutItsGreetingAndThanks() {
        assertThat(SmallTalk.withoutCourtesy("Chào bạn, cho mình hỏi gia hạn visa cần gì? Cảm ơn nhiều"))
                .isEqualTo("cho mình hỏi gia hạn visa cần gì?");
        assertThat(SmallTalk.withoutCourtesy("Senpai ơi, đổ rác ngày nào?")).isEqualTo("đổ rác ngày nào?");
        assertThat(SmallTalk.withoutCourtesy("hello, thẻ cư trú bị mất thì sao")).isEqualTo("thẻ cư trú bị mất thì sao");
        assertThat(SmallTalk.withoutCourtesy("chào, vay tiền ở đâu")).isEqualTo("vay tiền ở đâu");
        assertThat(SmallTalk.withoutCourtesy("Trợ lý ơi mở tài khoản ngân hàng cần gì ạ, thanks"))
                .isEqualTo("mở tài khoản ngân hàng cần gì");
        // Words of the question at its end stay ("bao nhiêu", "trời tối")
        assertThat(SmallTalk.withoutCourtesy("chào, tiền thuê nhà bao nhiêu")).isEqualTo("tiền thuê nhà bao nhiêu");
        // Nothing to leave out, or nothing else: as typed
        assertThat(SmallTalk.withoutCourtesy("bạn bè ở Nhật")).isEqualTo("bạn bè ở Nhật");
        assertThat(SmallTalk.withoutCourtesy("gia hạn visa")).isEqualTo("gia hạn visa");
        assertThat(SmallTalk.withoutCourtesy("chào bạn")).isEqualTo("chào bạn");
        assertThat(SmallTalk.withoutCourtesy(null)).isNull();
    }

    @Test
    void repliesSayWhatTheAssistantDoesAndOfferQuestionsWhenUseful() {
        assertThat(SmallTalk.reply(SmallTalk.Kind.GREETING, true)).contains("Trợ lý Senpai", "Cẩm nang");
        assertThat(SmallTalk.reply(SmallTalk.Kind.HELP, true)).contains("110", "119");
        assertThat(SmallTalk.reply(SmallTalk.Kind.WHO, true)).contains("Đọc giấy tờ");
        assertThat(SmallTalk.reply(SmallTalk.Kind.WHO, false)).doesNotContain("Đọc giấy tờ");
        assertThat(SmallTalk.offersQuestions(SmallTalk.Kind.GREETING)).isTrue();
        assertThat(SmallTalk.offersQuestions(SmallTalk.Kind.THANKS)).isFalse();
        assertThat(AssistantService.suggestions("chào")).hasSize(3).doesNotHaveDuplicates()
                .isSubsetOf(AssistantService.SUGGESTIONS);
        // Never small talk when the message is about an emergency
        assertThat(SmallTalk.detect("cứu với")).isEqualTo(SmallTalk.Kind.HELP);
        assertThat(AssistantService.smallTalk("cứu với")).isNull();
        assertThat(AssistantService.smallTalk("giúp với")).isEqualTo(SmallTalk.Kind.HELP);
    }
}
