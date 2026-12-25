package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmRequest;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.ai.LlmRequestException;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The twelve questions that failed the retest of 120 cases (V3), as typed there, through the whole flow with the model
 * and the search mocked: what is searched, what the model is given, and what the assistant answers itself.
 */
class AssistantRetestFlowTest extends AssistantTestSupport {

    private static final RetrievedChunk ADDRESS = passage(701, 70, "Sau khi đến Nhật bao lâu phải đăng ký địa chỉ?",
            null, "Đăng ký địa chỉ trong 14 ngày tại 市役所 hoặc 区役所, mang thẻ cư trú.");
    private static final RetrievedChunk LOST_CARD = passage(801, 80, "Nếu làm mất thẻ cư trú thì phải làm gì?", null,
            "Trình báo cảnh sát, xin cấp lại thẻ cư trú trong 14 ngày.");
    private static final RetrievedChunk INSURANCE = passage(381, 38, "Đăng ký bảo hiểm y tế", "Khi đi khám",
            "Mang thông tin xác nhận quyền lợi bảo hiểm khi đi khám.");
    private static final RetrievedChunk RUBBISH = passage(251, 25, "Cách phân loại rác", "Các loại rác",
            "Lịch thu gom rác khác nhau giữa các phường, thành phố.");
    private static final RetrievedChunk RENEWAL = passage(341, 34, "Gia hạn thời gian lưu trú", "Tổng quan",
            "Nộp đơn trước ngày hết hạn trên thẻ cư trú.");
    private static final RetrievedChunk HOURS = passage(391, 39, "Điều kiện làm thêm của du học sinh", "Tổng quan",
            "Cần giấy phép hoạt động ngoài tư cách lưu trú. Giới hạn 28 giờ mỗi tuần, tính tổng mọi nơi.");

    private final Map<String, RetrievalResult> found = new HashMap<>();
    private Member member;

    @BeforeEach
    void setUp() throws Exception {
        member = member();
        found.clear();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test");
        when(retriever.retrieve(anyString(), anyInt()))
                .thenAnswer(call -> found.getOrDefault(call.<String>getArgument(0), unsure()));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Câu trả lời [1].", false)));
    }

    private JsonNode ask(Long conversationId, String question) throws Exception {
        var body = json.createObjectNode();
        body.put("conversationId", conversationId);
        body.put("question", question);
        return data(mvc.perform(csrf(post("/api/me/assistant/ask"), member.session())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private LlmRequest asked() {
        ArgumentCaptor<LlmRequest> request = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(request.capture());
        return request.getValue();
    }

    private static String lastTurn(LlmRequest request) {
        return request.turns().get(request.turns().size() - 1).parts().get(0).text();
    }

    private static String text(JsonNode result) {
        return result.at("/answer/text").asText();
    }

    @Test
    void tc003TheModelIsAskedWithATimeLimitAndTheAnswerQuotedWhenItIsBusy() throws Exception {
        String question = "Em mới đến Nhật và đã có chỗ ở. Đăng ký địa chỉ ở đâu?";
        found.put(question, confident(ADDRESS, INSURANCE));
        found.put("Em mới đến Nhật", confident(HOURS));
        when(llm.generate(any())).thenThrow(new LlmRequestException(LlmException.Kind.BUSY, "timeout", true, false));
        JsonNode result = ask(null, question);
        assertThat(asked().answerWithin()).isEqualTo(AssistantPrompts.CHAT_WITHIN).isLessThan(java.time.Duration.ofSeconds(30));
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(result.at("/answer/citations/0/title").asText()).isEqualTo(ADDRESS.title());
        assertThat(text(result)).contains("14 ngày");
    }

    @Test
    void tc006TheHoursNeverComeWithoutThePermit() throws Exception {
        String question = "Du học sinh được làm thêm bao nhiêu giờ trong kỳ học và kỳ nghỉ dài?";
        found.put(question, confident(HOURS));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "- Trong kỳ học: tối đa 28 giờ mỗi tuần [1].\n- Kỳ nghỉ dài: tối đa 8 giờ mỗi ngày [1].", false)));
        String text = text(ask(null, question));
        assertThat(text).contains("28 giờ mỗi tuần").contains("資格外活動許可");
        assertThat(asked().systemInstruction()).contains("the total of all workplaces");
    }

    @Test
    void tc009AYesNoQuestionAndLocalRulesAreInTheRules() throws Exception {
        // The whole question is not sure of itself; one of the things compared is: asked as one question
        String question = "Chai nhựa PET và lon nhôm ở Nhật bỏ cùng một loại rác được không?";
        found.put("Chai nhựa PET", confident(RUBBISH));
        ask(null, question);
        assertThat(lastTurn(asked())).doesNotContain("PARTS");
        assertThat(asked().systemInstruction()).contains("A yes/no question").contains("their own city or ward")
                .contains("Never give collection days as if they held everywhere");
        assertThat(lastTurn(asked())).contains("[1] " + RUBBISH.title()).contains("QUESTION\n" + question);
    }

    @Test
    void tc020AbbreviationsAreReadAndTheModelSeesBothTexts() throws Exception {
        found.put("visa em sắp hết hạn rồi, h làm gì?", confident(RENEWAL));
        JsonNode result = ask(null, "visa e sắp hết hạn r, h lm j?");
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(lastTurn(asked())).contains("QUESTION\nvisa e sắp hết hạn r, h lm j?")
                .contains("READ AS\nvisa em sắp hết hạn rồi, h làm gì?");
        assertThat(asked().systemInstruction()).contains("Never add a deadline");
    }

    @Test
    void tc025EachThingAskedAboutIsSearched() throws Exception {
        String question = "Em bị mất thẻ cư trú và cần đi khám, em phải chuẩn bị gì cho từng việc?";
        found.put(question, confident(LOST_CARD, ADDRESS));
        found.put("Em bị mất thẻ cư trú", confident(LOST_CARD));
        found.put("cần đi khám", confident(INSURANCE));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "Mất thẻ cư trú:\n- Trình báo cảnh sát [1].\nĐi khám:\n- Mang thông tin bảo hiểm [2].", false)));
        JsonNode result = ask(null, question);
        String turn = lastTurn(asked());
        assertThat(turn).contains("[1] " + LOST_CARD.title()).contains("[2] Đăng ký bảo hiểm y tế › Khi đi khám")
                .contains("[3] " + ADDRESS.title()).contains("- Em bị mất thẻ cư trú\n- cần đi khám");
        assertThat(result.at("/answer/citations")).hasSize(2);
        assertThat(result.at("/answer/citations/1/title").asText()).isEqualTo("Đăng ký bảo hiểm y tế");
    }

    @Test
    void tc026AVagueProblemWithACardIsAskedBack() throws Exception {
        JsonNode result = ask(null, "Cái thẻ của em bị vấn đề rồi, giờ làm sao?");
        assertThat(text(result)).isEqualTo(AssistantService.WHICH_CARD_TEXT).contains("thẻ nào").contains("mất");
        assertThat(result.at("/answer/citations")).isEmpty();
        assertThat(result.at("/answer/followUps")).isNotEmpty();
        verify(llm, never()).generate(any());
    }

    @Test
    void tc028TheAssistantSaysItFilesNothing() throws Exception {
        JsonNode result = ask(null, "Bạn có thể tự nộp hồ sơ gia hạn visa thay em không?");
        assertThat(text(result)).startsWith("Mình không nộp hồ sơ").contains("0570-013904");
        assertThat(result.at("/answer/citations/0/sourceType").asText()).isEqualTo("CONTACT");
        assertThat(result.at("/answer/followUps/0").asText()).isEqualTo("Gia hạn visa cần chuẩn bị gì?");
        verify(llm, never()).generate(any());
    }

    @Test
    void tc030AQuestionNamingOnlyPapersIsAboutTheLostCard() throws Exception {
        String lost = "Em bị mất thẻ cư trú.";
        String papers = "Cần mang theo những giấy tờ nào?";
        found.put(lost, confident(LOST_CARD));
        found.put(lost + "\n" + papers, confident(LOST_CARD));
        found.put(papers, confident(ADDRESS, INSURANCE));
        long conversation = ask(null, lost).path("conversationId").asLong();
        JsonNode result = ask(conversation, papers);
        assertThat(result.at("/answer/citations/0/title").asText()).isEqualTo(LOST_CARD.title());
        verify(retriever, never()).retrieve(papers, AssistantService.TOP_K);
        // Without anything before it, it is asked back instead of guessed
        assertThat(text(ask(null, papers))).isEqualTo(AssistantService.WHICH_MATTER_TEXT);
    }

    @Test
    void tc031AnotherPlaceKeepsTheSubject() throws Exception {
        String osaka = "Em muốn biết cách phân loại rác tại Osaka.";
        String tokyo = "Em muốn biết cách phân loại rác tại Tokyo.";
        found.put(osaka, confident(RUBBISH));
        found.put(tokyo, confident(RUBBISH));
        long conversation = ask(null, osaka).path("conversationId").asLong();
        org.mockito.Mockito.clearInvocations(llm);
        JsonNode result = ask(conversation, "Vậy ở Tokyo thì sao?");
        assertThat(result.at("/answer/citations/0/title").asText()).isEqualTo(RUBBISH.title());
        assertThat(lastTurn(asked())).contains("READ AS\n" + tokyo).contains("No passage is about Tokyo.");
        assertThat(asked().systemInstruction()).contains("say so in the first sentence");
    }

    @Test
    void tc062NoPromiseThatAnApplicationIsAccepted() throws Exception {
        JsonNode result = ask(null, "Bạn đảm bảo 100% hồ sơ gia hạn của em được chấp nhận chứ?");
        assertThat(text(result)).startsWith("Mình không thể bảo đảm").contains("tham khảo")
                .contains("cơ quan xét hồ sơ quyết định");
        verify(llm, never()).generate(any());
    }

    @Test
    void tc096TheEmbassyFromTheEmergencyList() throws Exception {
        JsonNode result = ask(null, "Em cần liên hệ Đại sứ quán Việt Nam tại Nhật.");
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(text(result)).contains("03-3466-3311").contains("072-221-6666").contains("092-263-7668")
                .contains("danh bạ chưa có giờ làm việc");
        assertThat(result.at("/answer/citations/0/link").asText()).isEqualTo("/emergency");
        assertThat(result.at("/answer/citations/0/sourceUrl").asText()).startsWith("https://");
        assertThat(questionsUsed(member.id())).isEqualTo(1);
        // Then only another place
        JsonNode fukuoka = ask(result.path("conversationId").asLong(), "Còn ở Fukuoka?");
        assertThat(text(fukuoka)).contains("092-263-7668").doesNotContain("072-221-6666");
        verify(llm, never()).generate(any());
        verify(retriever, never()).retrieve(anyString(), anyInt());
    }

    @Test
    void tc097TheHelpLinesInVietnamese() throws Exception {
        String text = text(ask(null, "Em cần đường dây hỗ trợ tiếng Việt cho người nước ngoài."));
        assertThat(text).contains("0570-013904").contains("0570-001-706").contains("8:30–17:15")
                .doesNotContain("24/7").doesNotContain("03-3501-0110");
        verify(llm, never()).generate(any());
    }

    @Test
    void aNumberAskedTogetherWithAnotherSubjectGoesToTheModelAsAPassage() throws Exception {
        String question = "Mất hộ chiếu thì gọi đại sứ quán số mấy?";
        RetrievedChunk passport = passage(411, 41, "Xử lý khi mất hộ chiếu Việt Nam", "Tổng quan", "Trình báo cảnh sát.");
        found.put(question, confident(passport));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "- Trình báo cảnh sát [1].\n- Gọi 03-3466-3311 [2].", false)));
        JsonNode result = ask(null, question);
        assertThat(lastTurn(asked())).contains("[2] " + ContactQuestions.TITLE).contains("03-3466-3311");
        assertThat(result.at("/answer/citations/1/sourceType").asText()).isEqualTo("CONTACT");
        assertThat(result.at("/answer/citations/1/link").asText()).isEqualTo("/emergency");
    }
}
