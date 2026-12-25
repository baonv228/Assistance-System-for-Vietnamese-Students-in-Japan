package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.assistant.AssistantDtos.Message;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmRequest;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Turn;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.ai.LlmRequestException;
import com.sep490.vsa.feature.assistant.knowledge.Retriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import com.sep490.vsa.feature.user.ProfileService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trợ lý Senpai's questions: access, rules, limits, answers from the passages only, conversations, feedback. */
class AssistantFlowTest extends AssistantTestSupport {

    @Autowired
    ProfileService profiles;
    @Autowired
    AssistantCleanup cleanup;

    private static final RetrievedChunk CARD = passage(501, 41, "Mất thẻ cư trú", "Báo cảnh sát",
            "Khi mất thẻ cư trú, hãy báo ngay cho đồn cảnh sát gần nhất (交番) để lấy giấy xác nhận.");
    private static final RetrievedChunk OFFICE = passage(502, 41, "Mất thẻ cư trú", "Xin cấp lại",
            "Trong vòng 14 ngày, mang giấy xác nhận và ảnh đến Cục Quản lý Xuất nhập cảnh để xin cấp lại.");
    private static final RetrievedChunk WORK = passage(503, 52, "Làm thêm", "Số giờ",
            "Du học sinh được làm thêm tối đa 28 giờ một tuần khi có giấy phép hoạt động ngoài tư cách.");
    /** Every member's assistant counters in usage_counters (block K6). */
    private static final String ASSISTANT_COUNTER_ROWS =
            "SELECT COUNT(*) FROM usage_counters WHERE counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')";

    private MvcResult ask(Member member, Long conversationId, String question) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("conversationId", conversationId);
        body.put("question", question);
        return mvc.perform(csrf(post("/api/me/assistant/ask"), member.session())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andReturn();
    }

    private JsonNode askOk(Member member, Long conversationId, String question) throws Exception {
        MvcResult result = ask(member, conversationId, question);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(UTF_8)).isEqualTo(200);
        return data(result.getResponse().getContentAsString(UTF_8));
    }

    private Map<String, Object> answerRow(long messageId) {
        return jdbc.queryForMap("SELECT * FROM assistant_messages WHERE id = ?", messageId);
    }

    // ---------------------------------------------------------------- access

    @Test
    void guestsAndStaffAreKeptOut() throws Exception {
        mvc.perform(get("/api/me/assistant/overview")).andExpect(status().isUnauthorized());
        mvc.perform(csrf(post("/api/me/assistant/ask"), null).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Xin chào\"}")).andExpect(status().isUnauthorized());
        for (String role : new String[]{"MODERATOR", "ADMIN", "ACADEMIC_MANAGER"}) {
            Member staff = account(role);
            mvc.perform(get("/api/me/assistant/overview").session(staff.session()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Bạn không có quyền thực hiện thao tác này."));
            mvc.perform(csrf(post("/api/me/assistant/ask"), staff.session()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"question\":\"Xin chào\"}")).andExpect(status().isForbidden());
        }
        // Without the CSRF token a Member's question is refused by Spring Security
        Member member = member();
        mvc.perform(post("/api/me/assistant/ask").session(member.session()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Xin chào\"}")).andExpect(status().isForbidden());
        verify(retriever, never()).retrieve(anyString(), anyInt());
    }

    @Test
    void aLockedMemberIsRefused() throws Exception {
        Member member = member();
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", member.id());
        mvc.perform(get("/api/me/assistant/overview").session(member.session()))
                .andExpect(status().is4xxClientError());
        assertThat(ask(member, null, "Gia hạn visa thế nào?").getResponse().getStatus()).isIn(401, 403);
        assertThat(questionsUsed(member.id())).isZero();
    }

    @Test
    void overviewShowsLimitsSuggestionsAndTheNewestConversations() throws Exception {
        Member member = member();
        JsonNode overview = data(mvc.perform(get("/api/me/assistant/overview").session(member.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(overview.path("aiEnabled").asBoolean()).isFalse();
        assertThat(overview.path("documentsEnabled").asBoolean()).isFalse();
        assertThat(overview.at("/limits/questionsPerDay").asInt()).isEqualTo(30);
        assertThat(overview.at("/limits/questionsLeft").asInt()).isEqualTo(30);
        assertThat(overview.at("/limits/documentsPerDay").asInt()).isEqualTo(5);
        assertThat(overview.at("/limits/documentsLeft").asInt()).isEqualTo(5);
        assertThat(overview.path("keepDays").asInt()).isEqualTo(30);
        assertThat(overview.path("suggestions")).hasSize(6);
        assertThat(overview.path("conversations")).isEmpty();

        when(llm.aiEnabled()).thenReturn(true);
        setUsage(member.id(), 4, 2);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        long first = askOk(member, null, "Câu hỏi thứ nhất về visa").path("conversationId").asLong();
        long second = askOk(member, null, "Câu hỏi thứ hai về visa").path("conversationId").asLong();
        overview = data(mvc.perform(get("/api/me/assistant/overview").session(member.session()))
                .andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(overview.path("aiEnabled").asBoolean()).isTrue();
        assertThat(overview.path("documentsEnabled").asBoolean()).isTrue();
        assertThat(overview.at("/limits/questionsLeft").asInt()).isEqualTo(24);
        assertThat(overview.at("/limits/documentsLeft").asInt()).isEqualTo(3);
        assertThat(ids(overview.path("conversations"), "id")).containsExactly(second, first);
        assertThat(overview.at("/conversations/0/title").asText()).isEqualTo("Câu hỏi thứ hai về visa");
        assertThat(overview.at("/conversations/0/updatedAt").asText()).isNotBlank();
    }

    // ---------------------------------------------------------------- the question

    @Test
    void questionsAreStrippedAndMustHoldTwoToFiveHundredCharacters() throws Exception {
        Member member = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        for (String bad : new String[]{"", "   ", "a", "\u3000a\u00A0", "\u200Bx\u200B", "x".repeat(501)}) {
            MvcResult result = ask(member, null, bad);
            assertThat(result.getResponse().getStatus()).as(bad).isEqualTo(400);
            JsonNode body = json.readTree(result.getResponse().getContentAsString(UTF_8));
            assertThat(body.path("message").asText()).isEqualTo("Câu hỏi cần từ 2 đến 500 ký tự.");
            assertThat(body.at("/data/question").asText()).isEqualTo("Câu hỏi cần từ 2 đến 500 ký tự.");
        }
        mvc.perform(csrf(post("/api/me/assistant/ask"), member.session()).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        assertThat(questionsUsed(member.id())).isZero();
        verify(retriever, never()).retrieve(anyString(), anyInt());

        JsonNode ok = askOk(member, null, "\u3000 Đổi\u00A0bằng   lái\u200B xe \n");
        assertThat(ok.at("/question/text").asText()).isEqualTo("Đổi bằng lái xe");
        assertThat(ok.path("title").asText()).isEqualTo("Đổi bằng lái xe");
        // 500 characters exactly are fine; a long question's title is cut to 80 characters
        JsonNode longest = askOk(member, null, "ô".repeat(500));
        assertThat(longest.at("/question/text").asText()).hasSize(500);
        assertThat(longest.path("title").asText().codePointCount(0, longest.path("title").asText().length()))
                .isLessThanOrEqualTo(80);
        assertThat(longest.path("title").asText()).endsWith("…");
    }

    @Test
    void anAnswerUsesOnlyThePassagesWithItsSourcesRenumbered() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test");
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE, WORK));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "Bạn làm theo các bước sau:\n* Báo đồn cảnh sát gần nhất [1, 2]\n- Trong 14 ngày lên Cục Xuất nhập"
                        + " cảnh [2]\n- Mang ảnh **3x4** [9]",
                false, "Cần mang gì khi xin cấp lại?", "Mất hộ chiếu thì sao? [3]", " ", "Câu 4", "Câu 5")));

        JsonNode result = askOk(member, null, "Mất thẻ cư trú thì làm gì?");

        assertThat(result.path("conversationId").asLong()).isPositive();
        assertThat(result.path("title").asText()).isEqualTo("Mất thẻ cư trú thì làm gì?");
        JsonNode question = result.path("question");
        assertThat(question.path("role").asText()).isEqualTo("USER");
        assertThat(question.path("kind").asText()).isEqualTo("TEXT");
        assertThat(question.path("text").asText()).isEqualTo("Mất thẻ cư trú thì làm gì?");
        JsonNode answer = result.path("answer");
        assertThat(answer.path("role").asText()).isEqualTo("ASSISTANT");
        assertThat(answer.path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answer.path("emergency").asBoolean()).isFalse();
        // "[1, 2]" is split; passages 1 and 2 are one guide but two headings, so two sources; the unknown [9] is
        // dropped with its space; Markdown becomes plain text
        assertThat(answer.path("text").asText()).isEqualTo("Bạn làm theo các bước sau:\n- Báo đồn cảnh sát gần nhất"
                + " [1][2]\n- Trong 14 ngày lên Cục Xuất nhập cảnh [2]\n- Mang ảnh 3x4");
        assertThat(answer.path("citations")).hasSize(2);
        assertThat(answer.at("/citations/0/n").asInt()).isEqualTo(1);
        assertThat(answer.at("/citations/0/title").asText()).isEqualTo("Mất thẻ cư trú");
        assertThat(answer.at("/citations/0/heading").asText()).isEqualTo("Báo cảnh sát");
        assertThat(answer.at("/citations/0/sourceType").asText()).isEqualTo("GUIDE");
        assertThat(answer.at("/citations/0/link").asText()).isEqualTo("/guides/41");
        assertThat(answer.at("/citations/0/sourceUrl").asText()).isEqualTo("https://www.moj.go.jp/isa/guidebook_all.html");
        assertThat(answer.at("/citations/1/heading").asText()).isEqualTo("Xin cấp lại");
        assertThat(answer.path("citations").get(0).has("chunkId")).isFalse();
        assertThat(answer.path("followUps")).extracting(JsonNode::asText)
                .containsExactly("Cần mang gì khi xin cấp lại?", "Mất hộ chiếu thì sao?", "Câu 4");
        assertThat(nothing(answer.path("document"))).isTrue();
        assertThat(nothing(answer.path("feedback"))).isTrue();
        assertThat(result.at("/limits/questionsLeft").asInt()).isEqualTo(29);
        assertThat(questionsUsed(member.id())).isEqualTo(1);

        // What was sent to the model: rules, numbered passages and the question, the schema, a low temperature
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(sent.capture());
        LlmRequest request = sent.getValue();
        assertThat(request.usageService()).isEqualTo("GEMINI_ASSISTANT_CHAT");
        assertThat(request.systemInstruction()).contains("ONLY from the numbered passages").contains("found=false")
                .contains("earlier turns of the conversation are context only")
                .contains("Never repeat a fact from an earlier answer");
        assertThat(request.temperature()).isLessThanOrEqualTo(0.3);
        assertThat(request.responseSchema().at("/properties/followUps/type").asText()).isEqualTo("array");
        assertThat(request.turns()).hasSize(1);
        String turn = request.turns().get(0).parts().get(0).text();
        assertThat(turn).startsWith("PASSAGES\n[1] Mất thẻ cư trú › Báo cảnh sát\nKhi mất thẻ cư trú")
                .contains("\n\n[2] Mất thẻ cư trú › Xin cấp lại\n").contains("\n\n[3] Làm thêm › Số giờ\n")
                .endsWith("QUESTION\nMất thẻ cư trú thì làm gì?");
        verify(retriever).retrieve("Mất thẻ cư trú thì làm gì?", 5);

        // What was stored: the sources with their passage ids, every passage retrieved, the model and the time
        Map<String, Object> row = answerRow(answer.path("id").asLong());
        assertThat(row.get("question_id")).isEqualTo(question.path("id").asLong());
        assertThat(row.get("answer_type")).isEqualTo("ANSWERED");
        assertThat(row.get("model")).isEqualTo("gemini-test-001");
        assertThat(((Number) row.get("latency_ms")).intValue()).isGreaterThanOrEqualTo(0);
        JsonNode citations = json.readTree((String) row.get("citations"));
        assertThat(citations).hasSize(2);
        assertThat(citations.at("/0/chunkId").asLong()).isEqualTo(501);
        assertThat(citations.at("/0/documentId").asLong()).isEqualTo(41);
        assertThat(citations.at("/1/chunkId").asLong()).isEqualTo(502);
        JsonNode retrieval = json.readTree((String) row.get("retrieval"));
        assertThat(ids(retrieval, "chunkId")).containsExactly(501L, 502L, 503L);
        assertThat(retrieval.at("/0/vectorRank").asInt()).isEqualTo(1);
        assertThat(retrieval.at("/0/keywordRank").asInt()).isEqualTo(2);
        assertThat(retrieval.at("/0/score").asDouble()).isEqualTo(0.0299, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void aFollowUpQuestionCarriesTheConversation() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE));
        // Alone (without its opening "Còn nếu"), the follow-up finds nothing sure
        when(retriever.retrieve(eq("mất ở ga thì sao?"), anyInt())).thenReturn(unsure(WORK));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo đồn cảnh sát [1].", false, "Tiếp?")));
        long conversation = askOk(member, null, "Mất thẻ cư trú thì làm gì?").path("conversationId").asLong();

        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Ở ga thì báo nhân viên ga trước [2].", false)));
        JsonNode second = askOk(member, conversation, "Còn nếu mất ở ga thì sao?");
        assertThat(second.path("conversationId").asLong()).isEqualTo(conversation);
        assertThat(second.path("title").asText()).isEqualTo("Mất thẻ cư trú thì làm gì?");
        assertThat(second.at("/answer/text").asText()).isEqualTo("Ở ga thì báo nhân viên ga trước [1].");
        assertThat(second.at("/answer/citations/0/heading").asText()).isEqualTo("Xin cấp lại");

        // The follow-up refers back by its first word: searched together with the previous question, then alone
        // without "Còn nếu"; the earlier pair goes as turns, the markers of its answer removed
        verify(retriever).retrieve("Mất thẻ cư trú thì làm gì?\nCòn nếu mất ở ga thì sao?", 5);
        verify(retriever).retrieve("mất ở ga thì sao?", 5);
        verify(retriever, never()).retrieve(eq("Còn nếu mất ở ga thì sao?"), anyInt());
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm, org.mockito.Mockito.times(2)).generate(sent.capture());
        LlmRequest request = sent.getAllValues().get(1);
        assertThat(request.turns()).extracting(Turn::role).containsExactly("user", "model", "user");
        assertThat(request.turns().get(0).parts().get(0).text()).isEqualTo("Mất thẻ cư trú thì làm gì?");
        assertThat(request.turns().get(1).parts().get(0).text()).isEqualTo("Báo đồn cảnh sát.");
        assertThat(request.turns().get(2).parts().get(0).text()).endsWith("QUESTION\nCòn nếu mất ở ga thì sao?");
        Map<String, Object> row = answerRow(second.at("/answer/id").asLong());
        assertThat(ids(json.readTree((String) row.get("retrieval")), "chunkId")).containsExactly(501L, 502L);

        // A long question is searched alone
        askOk(member, conversation, "Xin cấp lại thẻ cư trú cần mang những giấy tờ gì và mất bao lâu?");
        verify(retriever).retrieve("Xin cấp lại thẻ cư trú cần mang những giấy tờ gì và mất bao lâu?", 5);
        verify(retriever, never()).retrieve(org.mockito.ArgumentMatchers.endsWith(
                "\nXin cấp lại thẻ cư trú cần mang những giấy tờ gì và mất bao lâu?"), anyInt());

        // Reading the conversation back: every message in order; follow-up suggestions are not kept
        JsonNode read = data(mvc.perform(get("/api/me/assistant/conversations/" + conversation)
                .session(member.session())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(read.path("id").asLong()).isEqualTo(conversation);
        assertThat(read.path("messages")).hasSize(6);
        assertThat(read.path("messages")).extracting(m -> m.path("role").asText())
                .containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT");
        assertThat(read.at("/messages/1/text").asText()).isEqualTo("Báo đồn cảnh sát [1].");
        assertThat(read.at("/messages/1/citations/0/title").asText()).isEqualTo("Mất thẻ cư trú");
        assertThat(read.at("/messages/1/followUps")).isEmpty();
        assertThat(nothing(read.at("/messages/0/answerType"))).isTrue();
        assertThat(read.at("/messages/0/citations")).isEmpty();
    }

    @Test
    void anEarlierTopicNeverPushesOutASureAnswerToANewQuestion() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        RetrievedChunk garbage = passage(505, 60, "Rác", "Phân loại", "Rác cháy được bỏ vào thứ Hai và thứ Năm.");
        RetrievedChunk visa = passage(506, 61, "Gia hạn visa", "Giấy tờ", "Mang hộ chiếu, thẻ cư trú và đơn xin gia hạn.");
        // As in the review: the visa question alone is sure; joined with the garbage question it is not
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure(garbage));
        when(retriever.retrieve(eq("Cách phân loại rác ở Nhật?"), anyInt())).thenReturn(confident(garbage));
        when(retriever.retrieve(eq("Gia hạn visa cần chuẩn bị gì?"), anyInt())).thenReturn(confident(visa));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Rác cháy được bỏ thứ Hai [1].", false)));
        long conversation = askOk(member, null, "Cách phân loại rác ở Nhật?").path("conversationId").asLong();

        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Mang hộ chiếu và thẻ cư trú [1].", false)));
        JsonNode visaAnswer = askOk(member, conversation, "Gia hạn visa cần chuẩn bị gì?");
        assertThat(visaAnswer.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(visaAnswer.at("/answer/citations/0/title").asText()).isEqualTo("Gia hạn visa");
        verify(retriever, never()).retrieve(eq("Cách phân loại rác ở Nhật?\nGia hạn visa cần chuẩn bị gì?"), anyInt());

        // A new question of its own that finds nothing sure is not joined with the earlier one either
        JsonNode other = askOk(member, conversation, "Du học sinh được làm thêm bao nhiêu giờ?");
        assertThat(other.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        verify(retriever).retrieve("Du học sinh được làm thêm bao nhiêu giờ?", 5);
        verify(retriever, never()).retrieve(
                org.mockito.ArgumentMatchers.endsWith("\nDu học sinh được làm thêm bao nhiêu giờ?"), anyInt());

        // A follow-up naming no subject of its own, not sure together with the question before it: NOT_FOUND, the model
        // not asked, and never searched alone
        org.mockito.Mockito.clearInvocations(llm);
        JsonNode lost = askOk(member, conversation, "Còn phí thì sao?");
        assertThat(lost.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        verify(retriever).retrieve("Du học sinh được làm thêm bao nhiêu giờ?\nCòn phí thì sao?", 5);
        verify(retriever, never()).retrieve("phí thì sao?", 5);
        verify(llm, never()).generate(any());
    }

    @Test
    void aFollowUpReferringBackIsSearchedWithTheQuestionBeforeItUnlessItKeepsToASubjectOfItsOwn() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        RetrievedChunk garbage = passage(507, 62, "Rác", "Phân loại", "Rác cháy được bỏ vào thứ Hai và thứ Năm.");
        RetrievedChunk garbageDay = passage(508, 62, "Rác", "Ngày bỏ", "Rác tài nguyên bỏ vào thứ Tư.");
        RetrievedChunk visa = passage(509, 63, "Gia hạn visa", "Giấy tờ", "Mang hộ chiếu, thẻ cư trú và đơn xin.");
        RetrievedChunk visaWhen = passage(510, 63, "Gia hạn visa", "Thời hạn", "Nộp từ 3 tháng trước khi hết hạn.");
        RetrievedChunk visaWhere = passage(511, 63, "Gia hạn visa", "Nơi nộp", "Nộp ở Cục Xuất nhập cảnh.");
        RetrievedChunk bike = passage(512, 64, "Xe đạp", "Phí gửi xe", "Bãi gửi xe đạp mất phí 100 yên.");
        RetrievedChunk rent = passage(513, 65, "Thuê nhà", "Chi phí", "Phí môi giới bằng một tháng tiền nhà.");
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        when(retriever.retrieve(eq("Mất thẻ cư trú thì làm gì?"), anyInt())).thenReturn(confident(CARD, OFFICE));
        // F01 of the evaluation: alone, "phí" is found sure in passages of several other documents
        when(retriever.retrieve(eq("có mất phí không?"), anyInt())).thenReturn(confident(bike, rent, WORK));
        when(retriever.retrieve(eq("Mất thẻ cư trú thì làm gì?\nThế có mất phí không?"), anyInt()))
                .thenReturn(confident(OFFICE, CARD));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo cảnh sát [1].", false)));
        long card = askOk(member, null, "Mất thẻ cư trú thì làm gì?").path("conversationId").asLong();

        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Xin cấp lại ở Cục [1].", false)));
        JsonNode fee = askOk(member, card, "Thế có mất phí không?");
        assertThat(fee.at("/answer/citations/0/title").asText()).isEqualTo("Mất thẻ cư trú");
        assertThat(ids(json.readTree((String) answerRow(fee.at("/answer/id").asLong()).get("retrieval")), "chunkId"))
                .containsExactly(502L, 501L);
        verify(retriever).retrieve("Mất thẻ cư trú thì làm gì?\nThế có mất phí không?", 5);
        verify(retriever, never()).retrieve("có mất phí không?", 5);

        // "Còn gia hạn visa thì sao?" after the garbage question: joined, the garbage guide is sure; alone, three of
        // the passages are of the visa guide and none of the garbage one, so the visa guide answers
        when(retriever.retrieve(eq("Cách phân loại rác ở Nhật?"), anyInt())).thenReturn(confident(garbage));
        when(retriever.retrieve(eq("Cách phân loại rác ở Nhật?\nCòn gia hạn visa thì sao?"), anyInt()))
                .thenReturn(confident(garbage, garbageDay, bike));
        when(retriever.retrieve(eq("gia hạn visa thì sao?"), anyInt()))
                .thenReturn(confident(visa, visaWhen, visaWhere, bike));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Rác cháy được bỏ thứ Hai [1].", false)));
        long garbageTalk = askOk(member, null, "Cách phân loại rác ở Nhật?").path("conversationId").asLong();
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Mang hộ chiếu [1].", false)));
        JsonNode switched = askOk(member, garbageTalk, "Còn gia hạn visa thì sao?");
        assertThat(switched.at("/answer/citations/0/title").asText()).isEqualTo("Gia hạn visa");
        assertThat(ids(json.readTree((String) answerRow(switched.at("/answer/id").asLong()).get("retrieval")),
                "chunkId")).containsExactly(509L, 510L, 511L, 512L);

        // The same question when its own passages also hold the joined search's best document: joined
        when(retriever.retrieve(eq("gia hạn visa thì sao?"), anyInt()))
                .thenReturn(confident(visa, visaWhen, visaWhere, garbage));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Rác cháy được bỏ thứ Hai [1].", false)));
        long again = askOk(member, null, "Cách phân loại rác ở Nhật?").path("conversationId").asLong();
        JsonNode kept = askOk(member, again, "Còn gia hạn visa thì sao?");
        assertThat(ids(json.readTree((String) answerRow(kept.at("/answer/id").asLong()).get("retrieval")),
                "chunkId")).containsExactly(507L, 508L, 512L);
    }

    @Test
    void passagesTheSearchIsNotSureOfGiveNotFoundWithoutAskingTheModel() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure(WORK));
        JsonNode result = askOk(member, null, "Đi khám bệnh cần mang gì?");
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        assertThat(result.at("/answer/text").asText()).isEqualTo(AssistantService.NOT_FOUND_TEXT);
        assertThat(result.at("/answer/citations")).isEmpty();
        assertThat(result.at("/limits/questionsLeft").asInt()).isEqualTo(29);
        verify(llm, never()).generate(any());
        Map<String, Object> row = answerRow(result.at("/answer/id").asLong());
        assertThat(row.get("model")).isNull();
        assertThat(ids(json.readTree((String) row.get("retrieval")), "chunkId")).containsExactly(503L);

        // Nothing found at all, or the search failing, is the same answer
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(RetrievalResult.empty());
        assertThat(askOk(member, null, "Câu hỏi khác").at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        doThrow(new IllegalStateException("index not ready")).when(retriever).retrieve(anyString(), anyInt());
        assertThat(askOk(member, null, "Câu hỏi nữa").at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        doReturn(null).when(retriever).retrieve(anyString(), anyInt());
        assertThat(askOk(member, null, "Câu hỏi cuối").at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void smallTalkIsAnsweredWithoutSearchOrModelAndIsNotCounted() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        JsonNode hello = askOk(member, null, "Chào bạn");
        long conversation = hello.path("conversationId").asLong();
        assertThat(hello.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(hello.at("/answer/text").asText()).startsWith("Chào bạn! Mình là Trợ lý Senpai.");
        assertThat(hello.at("/answer/citations")).isEmpty();
        assertThat(hello.at("/answer/followUps")).hasSize(3);
        assertThat(hello.at("/limits/questionsLeft").asInt()).isEqualTo(30);
        assertThat(answerRow(hello.at("/answer/id").asLong()).get("model")).isEqualTo("none");
        JsonNode thanks = askOk(member, conversation, "cảm ơn nhiều nha");
        assertThat(thanks.at("/answer/text").asText()).startsWith("Không có gì");
        assertThat(thanks.at("/answer/followUps")).isEmpty();
        assertThat(questionsUsed(member.id())).isZero();
        verify(retriever, never()).retrieve(anyString(), anyInt());
        verify(llm, never()).generate(any());

        // The next question is searched without its greeting, alone (small talk is no earlier question), and
        // the model gets no earlier turn
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo đồn cảnh sát [1].", false)));
        askOk(member, conversation, "Chào Senpai, mất thẻ cư trú thì sao?");
        verify(retriever).retrieve("mất thẻ cư trú thì sao?", 5);
        verify(retriever, never()).retrieve(org.mockito.ArgumentMatchers.contains("\n"), anyInt());
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(sent.capture());
        assertThat(sent.getValue().turns()).hasSize(1);
        assertThat(sent.getValue().turns().get(0).parts().get(0).text())
                .endsWith("QUESTION\nChào Senpai, mất thẻ cư trú thì sao?");
        assertThat(questionsUsed(member.id())).isEqualTo(1);

        // With the day's questions used up, small talk is still answered
        setUsage(member.id(), 30, 0);
        assertThat(askOk(member, conversation, "hello").at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(ask(member, conversation, "Gia hạn visa cần gì?").getResponse().getStatus()).isEqualTo(429);
        assertThat(questionsUsed(member.id())).isEqualTo(30);
    }

    @Test
    void aQuestionWithoutASubjectIsAskedToSayMore() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure(WORK));
        for (String vague : java.util.List.of("đi", "người", "???")) {
            JsonNode result = askOk(member, null, vague);
            assertThat(result.at("/answer/answerType").asText()).as(vague).isEqualTo("ANSWERED");
            assertThat(result.at("/answer/text").asText()).isEqualTo(AssistantService.CLARIFY_TEXT);
            assertThat(result.at("/answer/citations")).isEmpty();
            assertThat(result.at("/answer/followUps")).hasSize(3);
        }
        verify(llm, never()).generate(any());
        // A question with a subject that found nothing is NOT_FOUND; about an emergency, it points to 110 / 119
        assertThat(askOk(member, null, "mưa").at("/answer/text").asText()).isEqualTo(AssistantService.NOT_FOUND_TEXT);
        JsonNode quake = askOk(member, null, "động đất mạnh quá phải làm sao");
        assertThat(quake.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        assertThat(quake.at("/answer/emergency").asBoolean()).isTrue();
        assertThat(quake.at("/answer/text").asText()).isEqualTo(AssistantService.EMERGENCY_NOT_FOUND_TEXT);
    }

    @Test
    void aRequestWithoutASubjectIsNeverSureOnItsOwn() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        // c=177: alone, "Đầy đủ ra" came near the introductions of unrelated guides by meaning only
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(WORK));
        JsonNode alone = askOk(member, null, "Đầy đủ ra");
        assertThat(alone.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(alone.at("/answer/text").asText()).isEqualTo(AssistantService.CLARIFY_TEXT);
        assertThat(alone.at("/answer/citations")).isEmpty();
        verify(llm, never()).generate(any());

        // After a question it is searched together with it, and the model answers from what that finds
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        when(retriever.retrieve(eq("Mất thẻ cư trú thì làm gì?"), anyInt())).thenReturn(confident(CARD, OFFICE));
        when(retriever.retrieve(eq("Mất thẻ cư trú thì làm gì?\nĐầy đủ ra"), anyInt()))
                .thenReturn(confident(CARD, OFFICE));
        when(retriever.retrieve(eq("Đầy đủ ra"), anyInt())).thenReturn(confident(WORK));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo cảnh sát [1].", false)));
        long conversation = askOk(member, null, "Mất thẻ cư trú thì làm gì?").path("conversationId").asLong();
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo cảnh sát rồi xin cấp lại [1][2].", false)));
        JsonNode more = askOk(member, conversation, "Đầy đủ ra");
        assertThat(more.at("/answer/citations/0/title").asText()).isEqualTo("Mất thẻ cư trú");
        verify(retriever).retrieve("Mất thẻ cư trú thì làm gì?\nĐầy đủ ra", 5);
        assertThat(ids(json.readTree((String) answerRow(more.at("/answer/id").asLong()).get("retrieval")), "chunkId"))
                .containsExactly(501L, 502L);
        // The model is told that such a request is no topic for an overview
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm, org.mockito.Mockito.times(2)).generate(sent.capture());
        assertThat(sent.getValue().systemInstruction()).contains("A request about the previous answer")
                .contains("never an overview of passages about something else");
    }

    @Test
    void theStoredRetrievalKeepsTheCosineAndTheCoverageOfEachPassage() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        RetrievedChunk measured = new RetrievedChunk(530, 72, "GUIDE", 72L, "Rác", "Phân loại",
                "Rác cháy được bỏ vào thứ Hai.", "/guides/72", null, 0.0312, 1, 3, 0.712349, 2 / 3.0);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(measured, WORK));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Rác cháy được bỏ thứ Hai [1].", false)));
        JsonNode result = askOk(member, null, "Cách phân loại rác ở Nhật?");
        JsonNode retrieval = json.readTree((String) answerRow(result.at("/answer/id").asLong()).get("retrieval"));
        assertThat(retrieval.at("/0/chunkId").asLong()).isEqualTo(530);
        assertThat(retrieval.at("/0/cosine").asDouble()).isEqualTo(0.712);
        assertThat(retrieval.at("/0/coverage").asDouble()).isEqualTo(0.667);
        assertThat(retrieval.at("/0/keywordRank").asInt()).isEqualTo(3);
        // A passage without its measures keeps them empty
        assertThat(nothing(retrieval.at("/1/cosine"))).isTrue();
        assertThat(nothing(retrieval.at("/1/coverage"))).isTrue();
    }

    @Test
    void passagesCloseToTheQuestionAreGivenToTheModelButNeverQuoted() throws Exception {
        Member member = member();
        RetrievalResult close = new RetrievalResult(java.util.List.of(CARD, OFFICE), false, true, "HYBRID", 12);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(close);
        // Without the model: NOT_FOUND, never a quote of passages the search is not sure of
        assertThat(askOk(member, null, "mất visa thì làm sao").at("/answer/answerType").asText())
                .isEqualTo("NOT_FOUND");
        // With it, the model decides; it answers the close case
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "Bạn mất thẻ cư trú (trên thẻ có tư cách lưu trú): báo cảnh sát trước [1].", false)));
        JsonNode answered = askOk(member, null, "mất visa thì làm sao");
        assertThat(answered.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answered.at("/answer/citations")).hasSize(1);
        when(llm.generate(any())).thenReturn(modelSays(chatJson(false, "", false)));
        assertThat(askOk(member, null, "mất visa thì làm sao").at("/answer/answerType").asText())
                .isEqualTo("NOT_FOUND");
    }

    @Test
    void withoutAKeyTheTopPassagesAreQuoted() throws Exception {
        Member member = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, CARD, OFFICE, WORK));
        JsonNode result = askOk(member, null, "Mất thẻ cư trú thì làm gì?");
        JsonNode answer = result.path("answer");
        assertThat(answer.path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answer.path("text").asText()).isEqualTo("Mình tìm thấy trong tài liệu của Senpai ơi:\n"
                + "- Mất thẻ cư trú › Báo cảnh sát: " + CARD.content() + " [1]\n"
                + "- Mất thẻ cư trú › Xin cấp lại: " + OFFICE.content() + " [2]");
        assertThat(answer.path("citations")).hasSize(2);
        assertThat(answerRow(answer.path("id").asLong()).get("model")).isEqualTo("none");
        verify(llm, never()).generate(any());

        // A long passage is cut to about 300 characters
        RetrievedChunk longPassage = passage(504, 60, "Rác", "Phân loại", "Rác cháy được bỏ vào túi. ".repeat(40));
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(longPassage));
        String text = askOk(member, null, "Phân loại rác").at("/answer/text").asText();
        String line = text.substring(text.indexOf(": ") + 2);
        assertThat(line).endsWith("… [1]");
        assertThat(line.length()).isLessThan(310);

        // An FAQ passage: heading = title = the question, which also starts the content; quoted once, as the label.
        // A heading equal to the title but for case and spaces is left out too
        String question = "Sau khi đến Nhật bao lâu phải đăng ký địa chỉ cư trú?";
        RetrievedChunk faq = new RetrievedChunk(520, 70, "FAQ", 7L, question, question,
                question + "\nNgười nước ngoài phải đăng ký trong vòng 14 ngày.", "/qa?tab=faq&id=7", null, 0.03, 1, 1);
        RetrievedChunk sameHeading = passage(521, 71, "Thẻ cư trú", "  THẺ   cư trú ", "Thẻ cư trú: mang theo khi ra ngoài.");
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(faq, sameHeading));
        assertThat(askOk(member, null, "Đăng ký địa chỉ").at("/answer/text").asText())
                .isEqualTo("Mình tìm thấy trong tài liệu của Senpai ơi:\n"
                        + "- " + question + ": Người nước ngoài phải đăng ký trong vòng 14 ngày. [1]\n"
                        + "- Thẻ cư trú: mang theo khi ra ngoài. [2]");

        // The same labels go to the model
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Trong 14 ngày [1].", false)));
        askOk(member, null, "Đăng ký địa chỉ trong bao lâu?");
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(sent.capture());
        String turn = sent.getValue().turns().get(sent.getValue().turns().size() - 1).parts().get(0).text();
        assertThat(turn).startsWith("PASSAGES\n[1] " + question + "\n" + question + "\nNgười nước ngoài")
                .contains("\n\n[2] Thẻ cư trú\nThẻ cư trú: mang theo");
    }

    @Test
    void aFailureIsStoredAndGivesTheQuestionBackOnlyWhenNothingWentOut() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test");
        // Passages close to the question only: they are never quoted, so a busy model answers BUSY
        when(retriever.retrieve(anyString(), anyInt()))
                .thenReturn(new RetrievalResult(java.util.List.of(CARD), false, true, "HYBRID", 12));

        // Nothing sent (no free request in the minute, the pause after a failure): given back
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "no slot", false, false)).when(llm).generate(any());
        JsonNode busy = askOk(member, null, "Mất thẻ cư trú thì làm gì?");
        assertThat(busy.at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(busy.at("/answer/text").asText()).isEqualTo("Trợ lý đang bận, bạn thử lại sau ít phút nhé.");
        assertThat(busy.at("/limits/questionsLeft").asInt()).isEqualTo(30);
        assertThat(questionsUsed(member.id())).isZero();
        assertThat(answerRow(busy.at("/answer/id").asLong()).get("model")).isEqualTo("gemini-test");
        doThrow(new LlmException(LlmException.Kind.BUSY, "plain busy")).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi bận").at("/answer/answerType").asText()).isEqualTo("BUSY");
        doThrow(new LlmRequestException(LlmException.Kind.ERROR, "unwritable", false, false)).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi lỗi trước khi gửi").at("/answer/answerType").asText())
                .isEqualTo("ERROR");
        assertThat(questionsUsed(member.id())).isZero();

        // Sent and failed: counted (Google's 429 or 5xx, an error, an answer cut by its length or not the JSON asked
        // for, an unexpected failure)
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "429", true, false)).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi 429").at("/answer/answerType").asText()).isEqualTo("BUSY");
        doThrow(new LlmException(LlmException.Kind.ERROR, "500")).when(llm).generate(any());
        JsonNode error = askOk(member, busy.path("conversationId").asLong(), "Mất thẻ cư trú thì làm gì?");
        assertThat(error.at("/answer/answerType").asText()).isEqualTo("ERROR");
        assertThat(error.at("/answer/text").asText()).isEqualTo("Trợ lý gặp lỗi khi soạn câu trả lời, bạn thử lại nhé.");
        org.mockito.Mockito.clearInvocations(llm);
        doThrow(new LlmRequestException(LlmException.Kind.ERROR, "finishReason MAX_TOKENS", true, true))
                .when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi quá dài").at("/answer/answerType").asText()).isEqualTo("ERROR");
        verify(llm).generate(any());
        doReturn(modelSays("Xin lỗi, mình không trả lời được.")).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi A").at("/answer/answerType").asText()).isEqualTo("ERROR");
        doReturn(modelSays("[1, 2]")).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi B").at("/answer/answerType").asText()).isEqualTo("ERROR");
        doThrow(new IllegalStateException("boom")).when(llm).generate(any());
        assertThat(askOk(member, null, "Câu hỏi C").at("/answer/answerType").asText()).isEqualTo("ERROR");
        assertThat(questionsUsed(member.id())).isEqualTo(6);

        // The disabled stand-in is quoted mode, counted
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        doThrow(new LlmException(LlmException.Kind.DISABLED, "no key")).when(llm).generate(any());
        JsonNode quoted = askOk(member, null, "Câu hỏi D");
        assertThat(quoted.at("/answer/text").asText()).startsWith("Mình tìm thấy trong tài liệu của Senpai ơi:");
        assertThat(questionsUsed(member.id())).isEqualTo(7);
    }

    @Test
    void whileEveryModelIsBusyPassagesTheSearchIsSureOfAreQuotedAndTheQuestionOfferedAgain() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE));
        // Nothing went out (the pause after Google failed): quoted and given back
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "paused", false, false)).when(llm).generate(any());
        JsonNode result = askOk(member, null, "à mất thẻ cư trú");
        JsonNode answer = result.path("answer");
        assertThat(answer.path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answer.path("text").asText()).isEqualTo(AssistantService.BUSY_QUOTED_INTRO + "\n"
                + "- Mất thẻ cư trú › Báo cảnh sát: " + CARD.content() + " [1]\n"
                + "- Mất thẻ cư trú › Xin cấp lại: " + OFFICE.content() + " [2]");
        assertThat(answer.path("citations")).hasSize(2);
        assertThat(answer.path("followUps")).extracting(JsonNode::asText).containsExactly("à mất thẻ cư trú");
        assertThat(answerRow(answer.path("id").asLong()).get("model")).isEqualTo("none");
        assertThat(questionsUsed(member.id())).isZero();
        // Sent and failed (503 twice): quoted, counted
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "HTTP 503", true, false)).when(llm).generate(any());
        assertThat(askOk(member, null, "à mất thẻ cư trú").at("/answer/text").asText())
                .startsWith(AssistantService.BUSY_QUOTED_INTRO);
        assertThat(questionsUsed(member.id())).isEqualTo(1);
    }

    @Test
    void aQuestionThatCouldNotBeStoredIsGivenBack() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        // The account is locked while the model writes: the second transaction refuses, nothing is stored
        when(llm.generate(any())).thenAnswer(invocation -> {
            jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", member.id());
            return modelSays(chatJson(true, "Trả lời [1].", false));
        });
        int messages = jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages", Integer.class);
        MvcResult result = ask(member, null, "Câu hỏi khi bị khóa");
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(questionsUsed(member.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages", Integer.class)).isEqualTo(messages);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE user_id = ?", Integer.class,
                member.id())).isZero();
    }

    @Test
    void aRefusalOfTheModelIsCountedAndPointsToTheEmergencyNumbers() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        doThrow(new LlmException(LlmException.Kind.BLOCKED, "SAFETY")).when(llm).generate(any());
        JsonNode result = askOk(member, null, "Một câu hỏi bị chặn");
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("REFUSED");
        assertThat(result.at("/answer/text").asText()).contains("110").contains("119");
        assertThat(questionsUsed(member.id())).isEqualTo(1);
    }

    @Test
    void notFoundWhenTheModelSaysSoOrCitesNothingItWasGiven() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(false, "Không có", false, "Gợi ý")));
        JsonNode notFound = askOk(member, null, "Thời tiết Tokyo hôm nay?");
        assertThat(notFound.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        assertThat(notFound.at("/answer/followUps")).isEmpty();
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Theo hiểu biết chung thì phải làm X.", false)));
        assertThat(askOk(member, null, "Câu hỏi không nguồn").at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Nguồn bịa [4] và [7].", false)));
        assertThat(askOk(member, null, "Câu hỏi nguồn bịa").at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        // A NOT_FOUND answer is a real answer: counted
        assertThat(questionsUsed(member.id())).isEqualTo(3);
    }

    @Test
    void emergenciesAreFlaggedByWordsOrByTheModel() throws Exception {
        Member member = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        JsonNode words = askOk(member, null, "Bạn mình bị ngất xỉu ở ga, làm sao?");
        assertThat(words.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        assertThat(words.at("/answer/emergency").asBoolean()).isTrue();
        assertThat((Boolean) answerRow(words.at("/answer/id").asLong()).get("emergency")).isTrue();
        assertThat(askOk(member, null, "Gia hạn visa thế nào?").at("/answer/emergency").asBoolean()).isFalse();

        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Gọi ngay theo hướng dẫn [1].", true)));
        assertThat(askOk(member, null, "Bố mình đang không thở được").at("/answer/emergency").asBoolean()).isTrue();
    }

    /** 23/12/2026: questions of the two minutes after a restart heard "chưa tìm thấy" and were counted. */
    @Test
    void whileTheKnowledgeBaseLoadsTheMemberIsAskedToComeBackAndNothingIsCounted() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt()))
                .thenReturn(new RetrievalResult(List.of(), false, Retriever.STARTING, 0));
        JsonNode result = askOk(member, null, "Mất thẻ cư trú thì làm gì?");
        assertThat(result.at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(result.at("/answer/text").asText()).isEqualTo("Trợ lý đang khởi động nên chưa tra được tài liệu."
                + " Bạn thử lại sau ít phút nhé, câu này không tính vào lượt hỏi hôm nay.");
        assertThat(result.at("/limits/questionsLeft").asInt()).isEqualTo(30);
        assertThat(questionsUsed(member.id())).isZero();
        verify(llm, never()).generate(any());

        // Someone in danger still reads the numbers
        JsonNode danger = askOk(member, null, "Bạn mình bị ngất xỉu ở ga, làm sao?");
        assertThat(danger.at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(danger.at("/answer/emergency").asBoolean()).isTrue();
        assertThat(danger.at("/answer/text").asText()).contains("110").contains("119");
        assertThat(questionsUsed(member.id())).isZero();

        // Loaded and still nothing: a real "not found", counted
        when(retriever.retrieve(anyString(), anyInt()))
                .thenReturn(new RetrievalResult(List.of(), false, "EMPTY", 0));
        assertThat(askOk(member, null, "Mất thẻ cư trú thì làm gì?").at("/answer/answerType").asText())
                .isEqualTo("NOT_FOUND");
        assertThat(questionsUsed(member.id())).isEqualTo(1);
    }

    @Test
    void theDailyLimitIsReadEachTimeAndCountsInJapanDays() throws Exception {
        Member member = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        setUsage(member.id(), 30, 0);
        mvc.perform(csrf(post("/api/me/assistant/ask"), member.session()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Gia hạn visa\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Bạn đã hỏi đủ 30 câu hôm nay. Hẹn bạn ngày mai nhé."));
        verify(retriever, never()).retrieve(anyString(), anyInt());
        assertThat(questionsUsed(member.id())).isEqualTo(30);

        withSetting("assistant_questions_per_day", "31", () -> {
            JsonNode ok = askOk(member, null, "Gia hạn visa");
            assertThat(ok.at("/limits/questionsPerDay").asInt()).isEqualTo(31);
            assertThat(ok.at("/limits/questionsLeft").asInt()).isZero();
        });
        // Yesterday's questions do not count today
        jdbc.update("""
                UPDATE usage_counters SET usage_date = ?
                WHERE user_id = ? AND counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')""",
                java.sql.Date.valueOf(japanToday().minusDays(1)), member.id());
        assertThat(askOk(member, null, "Gia hạn visa").at("/limits/questionsLeft").asInt()).isEqualTo(29);
    }

    @Test
    void oneQuestionAtATimePerMember() throws Exception {
        Member member = member();
        Member other = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        CountDownLatch inModel = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // Only the first question waits in the model; any other is answered at once
        when(llm.generate(any())).thenAnswer(invocation -> {
            LlmRequest request = invocation.getArgument(0);
            String turn = request.turns().get(request.turns().size() - 1).parts().get(0).text();
            if (turn.endsWith("Câu hỏi thứ nhất")) {
                inModel.countDown();
                if (!release.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("never released");
                }
            }
            return modelSays(chatJson(true, "Trả lời [1].", false));
        });
        CompletableFuture<MvcResult> first = CompletableFuture.supplyAsync(() -> {
            try {
                return ask(member, null, "Câu hỏi thứ nhất");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertThat(inModel.await(20, TimeUnit.SECONDS)).isTrue();
            MvcResult second = ask(member, null, "Câu hỏi thứ hai");
            assertThat(second.getResponse().getStatus()).isEqualTo(429);
            assertThat(json.readTree(second.getResponse().getContentAsString(UTF_8)).path("message").asText())
                    .isEqualTo("Bạn đợi câu trả lời trước xong đã nhé.");
            // Another Member is not held up by it
            assertThat(askOk(other, null, "Câu hỏi của người khác").at("/answer/answerType").asText())
                    .isEqualTo("ANSWERED");
        } finally {
            release.countDown();
        }
        MvcResult done = first.get(30, TimeUnit.SECONDS);
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        assertThat(questionsUsed(member.id())).isEqualTo(1);
        // Free again
        assertThat(ask(member, null, "Câu hỏi thứ ba").getResponse().getStatus()).isEqualTo(200);
    }

    // ---------------------------------------------------------------- conversations

    @Test
    void conversationsBelongToTheirMemberAndHoldAtMostAHundredMessages() throws Exception {
        Member owner = member();
        Member stranger = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        long conversation = askOk(owner, null, "Câu hỏi của chủ").path("conversationId").asLong();

        mvc.perform(get("/api/me/assistant/conversations/" + conversation).session(stranger.session()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Không tìm thấy cuộc trò chuyện."));
        assertThat(ask(stranger, conversation, "Chen vào").getResponse().getStatus()).isEqualTo(404);
        mvc.perform(csrf(delete("/api/me/assistant/conversations/" + conversation), stranger.session()))
                .andExpect(status().isNotFound());
        assertThat(ask(owner, 999_999_999L, "Không có").getResponse().getStatus()).isEqualTo(404);
        assertThat(questionsUsed(stranger.id())).isZero();

        // 98 messages: room for one more pair; 100: full
        for (int i = 0; i < 96; i++) {
            jdbc.update("INSERT INTO assistant_messages (conversation_id, role, kind, content) VALUES (?, 'USER', 'TEXT', 'x')",
                    conversation);
        }
        askOk(owner, conversation, "Câu hỏi thứ 50");
        MvcResult full = ask(owner, conversation, "Câu hỏi thứ 51");
        assertThat(full.getResponse().getStatus()).isEqualTo(409);
        assertThat(json.readTree(full.getResponse().getContentAsString(UTF_8)).path("message").asText())
                .isEqualTo("Cuộc trò chuyện đã dài, bạn hãy bắt đầu cuộc mới nhé.");
        assertThat(questionsUsed(owner.id())).isEqualTo(2);
    }

    @Test
    void conversationsArePagedNewestFirst() throws Exception {
        Member member = member();
        Instant base = Instant.now().minus(Duration.ofDays(2));
        for (int i = 0; i < 21; i++) {
            jdbc.update("INSERT INTO assistant_conversations (user_id, title, created_at, updated_at) VALUES (?, ?, ?, ?)",
                    member.id(), "Cuộc " + i, Timestamp.from(base), Timestamp.from(base.plusSeconds(i)));
        }
        JsonNode first = data(mvc.perform(get("/api/me/assistant/conversations").session(member.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(first.path("items")).hasSize(20);
        assertThat(first.at("/items/0/title").asText()).isEqualTo("Cuộc 20");
        assertThat(first.path("page").asInt()).isZero();
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        JsonNode second = data(mvc.perform(get("/api/me/assistant/conversations").param("page", "1")
                .session(member.session())).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(second.path("items")).hasSize(1);
        assertThat(second.at("/items/0/title").asText()).isEqualTo("Cuộc 0");
        assertThat(second.path("hasMore").asBoolean()).isFalse();
        JsonNode negative = data(mvc.perform(get("/api/me/assistant/conversations").param("page", "-3")
                .session(member.session())).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(negative.path("page").asInt()).isZero();
        JsonNode far = data(mvc.perform(get("/api/me/assistant/conversations").param("page", "5000")
                .session(member.session())).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(far.path("page").asInt()).isEqualTo(199);
        assertThat(far.path("items")).isEmpty();
    }

    @Test
    void deletingAConversationDeletesItsMessages() throws Exception {
        Member member = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        long conversation = askOk(member, null, "Câu hỏi sẽ xóa").path("conversationId").asLong();
        mvc.perform(csrf(delete("/api/me/assistant/conversations/" + conversation), member.session()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages WHERE conversation_id = ?",
                Integer.class, conversation)).isZero();
        mvc.perform(csrf(delete("/api/me/assistant/conversations/" + conversation), member.session()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/me/assistant/conversations/" + conversation).session(member.session()))
                .andExpect(status().isNotFound());
        // The question stays counted
        assertThat(questionsUsed(member.id())).isEqualTo(1);
    }

    @Test
    void aConversationDeletedWhileTheModelWritesGivesTheQuestionBack() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Trả lời [1].", false)));
        long conversation = askOk(member, null, "Câu hỏi đầu").path("conversationId").asLong();
        when(llm.generate(any())).thenAnswer(invocation -> {
            jdbc.update("DELETE FROM assistant_conversations WHERE id = ?", conversation);
            return modelSays(chatJson(true, "Trả lời [1].", false));
        });
        MvcResult result = ask(member, conversation, "Câu hỏi khi đang xóa");
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        assertThat(questionsUsed(member.id())).isEqualTo(1);
    }

    @Test
    void feedbackOnOwnAnswersOnly() throws Exception {
        Member member = member();
        Member stranger = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        JsonNode result = askOk(member, null, "Câu hỏi để đánh giá");
        long answerId = result.at("/answer/id").asLong();
        long questionId = result.at("/question/id").asLong();
        String path = "/api/me/assistant/messages/" + answerId + "/feedback";

        mvc.perform(csrf(post(path), member.session()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":-1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.feedback").value(-1));
        assertThat(answerRow(answerId).get("feedback")).isEqualTo(-1);
        assertThat(answerRow(answerId).get("feedback_at")).isNotNull();
        mvc.perform(csrf(post(path), member.session()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(jsonPath("$.data.feedback").value(1));
        JsonNode cleared = data(mvc.perform(csrf(post(path), member.session()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":0}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(nothing(cleared.path("feedback"))).isTrue();
        assertThat(answerRow(answerId).get("feedback")).isNull();
        assertThat(answerRow(answerId).get("feedback_at")).isNull();
        for (String bad : new String[]{"{\"value\":2}", "{\"value\":null}", "{}"}) {
            mvc.perform(csrf(post(path), member.session()).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Giá trị đánh giá không hợp lệ."));
        }
        mvc.perform(csrf(post(path), stranger.session()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(status().isNotFound());
        mvc.perform(csrf(post("/api/me/assistant/messages/" + questionId + "/feedback"), member.session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(status().isNotFound());

        mvc.perform(csrf(post(path), member.session()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"));
        JsonNode read = data(mvc.perform(get("/api/me/assistant/conversations/" + result.path("conversationId").asLong())
                .session(member.session())).andReturn().getResponse().getContentAsString(UTF_8));
        assertThat(read.at("/messages/1/feedback").asInt()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- preview, account deletion, clean-up

    @Test
    void thePreviewOfTheModeratorsStoresAndCountsNothing() throws Exception {
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(CARD, OFFICE));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true, "Báo cảnh sát [2].", false, "Gợi ý")));
        int messages = jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages", Integer.class);
        int usageRows = jdbc.queryForObject(ASSISTANT_COUNTER_ROWS, Integer.class);

        Message preview = service.preview("  Mất thẻ cư trú?  ");

        assertThat(preview.id()).isNull();
        assertThat(preview.role()).isEqualTo("ASSISTANT");
        assertThat(preview.answerType()).isEqualTo("ANSWERED");
        assertThat(preview.text()).isEqualTo("Báo cảnh sát [1].");
        assertThat(preview.citations()).hasSize(1);
        assertThat(preview.citations().get(0).heading()).isEqualTo("Xin cấp lại");
        assertThat(preview.followUps()).containsExactly("Gợi ý");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages", Integer.class)).isEqualTo(messages);
        assertThat(jdbc.queryForObject(ASSISTANT_COUNTER_ROWS, Integer.class)).isEqualTo(usageRows);
        verify(retriever).retrieve("Mất thẻ cư trú?", 5);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.preview("x"))
                .isInstanceOf(com.sep490.vsa.common.exception.ApiException.class);

        // A follow-up of the evaluation, searched as in a conversation: with the question before it, then alone
        // without "Còn"
        when(retriever.retrieve(eq("ở ga?"), anyInt())).thenReturn(unsure());
        Message followUp = service.preview("Còn ở ga?", "  Mất thẻ cư trú?  ");
        assertThat(followUp.answerType()).isEqualTo("ANSWERED");
        verify(retriever).retrieve("Mất thẻ cư trú?\nCòn ở ga?", 5);
        verify(retriever).retrieve("ở ga?", 5);
        assertThat(service.preview("Còn ở ga?", "  ").answerType()).isEqualTo("NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages", Integer.class)).isEqualTo(messages);
    }

    @Test
    void deletingTheAccountDeletesItsConversationsAndCounters() throws Exception {
        Member member = member();
        Member other = member();
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        askOk(member, null, "Câu hỏi trước khi xóa tài khoản");
        askOk(other, null, "Câu hỏi của người ở lại");
        // the member's DAY lock row and a post counted today: "Xóa tài khoản" keeps them (block K6)
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
                VALUES (?, ?, ?, 'DAY', 0), (?, ?, ?, 'POSTS', 1)""",
                java.sql.Date.valueOf(japanToday()), member.id(), member.id(),
                java.sql.Date.valueOf(japanToday()), member.id(), member.id());
        profiles.deleteAccount(member.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE user_id = ?",
                Integer.class, member.id())).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM usage_counters
                WHERE user_id = ? AND counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')""",
                Integer.class, member.id())).isZero();
        assertThat(jdbc.queryForList("SELECT counter FROM usage_counters WHERE user_id = ? ORDER BY counter",
                String.class, member.id())).containsExactly("DAY", "POSTS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE user_id = ?",
                Integer.class, other.id())).isEqualTo(1);
        assertThat(questionsUsed(other.id())).isEqualTo(1);
    }

    @Test
    void theCleanUpDeletesConversationsNotUpdatedForTheKeepDays() throws Exception {
        Member member = member();
        Instant now = Instant.now();
        long old = conversationUpdated(member.id(), now.minus(Duration.ofDays(31)));
        long recent = conversationUpdated(member.id(), now.minus(Duration.ofDays(29)));
        jdbc.update("INSERT INTO assistant_messages (conversation_id, role, kind, content) VALUES (?, 'USER', 'TEXT', 'x')", old);
        // the assistant's counters of 61 and 59 days ago, and the member's DAY / POSTS rows of 61 days ago (kept)
        String counter = "INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES (?, ?, ?, ?, ?)";
        java.sql.Date longAgo = java.sql.Date.valueOf(japanToday().minusDays(61));
        jdbc.update(counter, longAgo, member.id(), member.id(), "ASSISTANT_QUESTIONS", 3);
        jdbc.update(counter, java.sql.Date.valueOf(japanToday().minusDays(59)), member.id(), member.id(),
                "ASSISTANT_QUESTIONS", 4);
        jdbc.update(counter, longAgo, member.id(), member.id(), "DAY", 0);
        jdbc.update(counter, longAgo, member.id(), member.id(), "POSTS", 2);

        cleanup.run();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE id IN (?, ?)", Integer.class,
                old, recent)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE id = ?", Integer.class,
                recent)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages WHERE conversation_id = ?",
                Integer.class, old)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT amount FROM usage_counters WHERE user_id = ? AND counter = 'ASSISTANT_QUESTIONS'""",
                Integer.class, member.id())).containsExactly(4);
        assertThat(jdbc.queryForList("""
                SELECT counter FROM usage_counters WHERE user_id = ? AND usage_date = ? ORDER BY counter""",
                String.class, member.id(), longAgo)).containsExactly("DAY", "POSTS");

        // The keep days come from the Admin setting
        withSetting("assistant_keep_days", "7", () -> {
            cleanup.run();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_conversations WHERE id = ?", Integer.class,
                    recent)).isZero();
        });
    }

    private long conversationUpdated(long userId, Instant updatedAt) {
        jdbc.update("INSERT INTO assistant_conversations (user_id, title, created_at, updated_at) VALUES (?, 'Cũ', ?, ?)",
                userId, Timestamp.from(updatedAt), Timestamp.from(updatedAt));
        return jdbc.queryForObject("SELECT MAX(id) FROM assistant_conversations WHERE user_id = ?", Long.class, userId);
    }
}
