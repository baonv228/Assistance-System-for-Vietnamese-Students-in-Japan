package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmRequest;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Part;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.ai.LlmRequestException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Trợ lý Senpai reading photos of a Japanese letter: rules, limits, masking, refusals, nothing of the photos kept. */
class AssistantDocumentFlowTest extends AssistantTestSupport {

    private static final String PATH = "/api/me/assistant/documents";

    private static byte[] image(String format, int width, int height) throws Exception {
        BufferedImage picture = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = picture.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.BLACK);
        g.drawString("住民税 納税通知書", 10, 20);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(picture, format, out);
        return out.toByteArray();
    }

    private static MockMultipartFile photo(String format) throws Exception {
        return new MockMultipartFile("photos", "letter." + format, "image/" + (format.equals("jpg") ? "jpeg" : format),
                image(format, 320, 240));
    }

    private MvcResult send(Member member, Long conversationId, MockMultipartFile... files) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(PATH);
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        if (conversationId != null) {
            request.file(new MockMultipartFile("request", "", "application/json",
                    ("{\"conversationId\":" + conversationId + "}").getBytes(StandardCharsets.UTF_8)));
        }
        return mvc.perform(csrf(request, member.session())).andReturn();
    }

    private JsonNode sendOk(Member member, Long conversationId, MockMultipartFile... files) throws Exception {
        MvcResult result = send(member, conversationId, files);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return data(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static void expect(MvcResult result, int status, String message) throws Exception {
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("message").asText()).isEqualTo(message);
    }

    /** What the model calls each photo: {@code {"photos": [{"what", "kind"}, …]}}, the start of every reading. */
    private ObjectNode sorted(String... kinds) {
        ObjectNode node = json.createObjectNode();
        var photos = node.putArray("photos");
        for (String kind : kinds) {
            photos.addObject().put("what", "Ảnh " + kind.toLowerCase()).put("kind", kind);
        }
        return node;
    }

    /**
     * What the model reads from a tax notice of two pages, with personal numbers it should have masked but did not
     * (also used for one photo: an entry more than photos is fine).
     */
    private String reading() throws Exception {
        ObjectNode node = sorted("LETTER", "LETTER");
        node.put("docType", "Thông báo nộp thuế cư trú (住民税 納税通知書)")
                .put("sender", "Phòng thuế quận Arakawa (荒川区役所 税務課)")
                .put("summary", "Bạn cần nộp thuế cư trú năm 2026 trước 31/12/2026. Mã số cá nhân 1234 5678 9012.");
        node.putArray("deadlines").addObject().put("date", "31/12/2026").put("what", "Hạn nộp kỳ 3");
        node.putArray("amounts").addObject().put("amount", "12.000 yên").put("what", "Số tiền kỳ 3");
        var actions = node.putArray("actions");
        actions.add("Mang giấy này ra konbini để nộp");
        actions.add("Chuyển khoản vào số tài khoản: 1234567");
        node.put("translation", "Kính gửi ông/bà... Số thẻ cư trú AB12345678CD.\nHạn nộp 31/12/2026.")
                .put("originalText", "住民税 納税通知書\n口座番号 7654321\n在留カード AB12345678CD")
                .put("urgency", "MEDIUM");
        return json.writeValueAsString(node);
    }

    // ---------------------------------------------------------------- rules before anything is counted

    @Test
    void readingNeedsTheModelAndTheSettingAndChecksThePhotos() throws Exception {
        Member member = member();
        // No key: refused before counting or reading the photos
        expect(send(member, null, photo("png")), 400, "Chức năng đọc giấy tờ cần kết nối AI, hiện chưa bật.");
        when(llm.aiEnabled()).thenReturn(true);
        withSetting("assistant_documents_per_day", "0", () -> {
            expect(send(member, null, photo("png")), 403, "Chức năng đọc giấy tờ đang tắt.");
            JsonNode overview = data(mvc.perform(get("/api/me/assistant/overview").session(member.session()))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(overview.path("documentsEnabled").asBoolean()).isFalse();
        });

        expect(send(member, null), 400, "Hãy chọn từ 1 đến 3 ảnh giấy tờ.");
        MvcResult four = send(member, null, photo("png"), photo("png"), photo("jpg"), photo("png"));
        expect(four, 400, "Hãy chọn từ 1 đến 3 ảnh giấy tờ.");
        assertThat(data(four.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("photos").asText())
                .isEqualTo("Hãy chọn từ 1 đến 3 ảnh giấy tờ.");
        expect(send(member, null, new MockMultipartFile("photos", "a.txt", "text/plain", "hello".getBytes())), 400,
                "Mỗi ảnh là JPG hoặc PNG, không quá 15 MB.");
        expect(send(member, null, new MockMultipartFile("photos", "big.jpg", "image/jpeg",
                new byte[15 * 1024 * 1024 + 1])), 400, "Mỗi ảnh là JPG hoặc PNG, không quá 15 MB.");
        expect(send(member, null, new MockMultipartFile("photos", "broken.jpg", "image/jpeg",
                "not really a photo".getBytes())), 400, "Mỗi ảnh là JPG hoặc PNG, không quá 15 MB.");
        assertThat(documentsUsed(member.id())).isZero();
        verify(llm, never()).generate(any());
    }

    @Test
    void staffAndGuestsCannotSendLetters() throws Exception {
        when(llm.aiEnabled()).thenReturn(true);
        Member moderator = account("MODERATOR");
        assertThat(send(moderator, null, photo("png")).getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(csrf(multipart(PATH).file(photo("png")), null)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        verify(llm, never()).generate(any());
    }

    // ---------------------------------------------------------------- the reading

    @Test
    void aLetterIsReadMaskedAndLinkedToGuidesWhileThePhotosAreNeverStored() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(reading()));
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(
                passage(601, 70, "Thuế cư trú", "Cách nộp", "Nộp ở konbini hoặc ngân hàng."),
                passage(602, 70, "Thuế cư trú", "Cách nộp", "Phần tiếp của cùng mục."),
                passage(603, 71, "Ngân hàng", "Chuyển khoản", "Chuyển khoản ở ATM.")));
        int mediaRows = jdbc.queryForObject("SELECT COUNT(*) FROM media", Integer.class);
        clearInvocations(storage);

        JsonNode result = sendOk(member, null, photo("png"), photo("jpg"));

        verifyNoInteractions(storage);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM media", Integer.class)).isEqualTo(mediaRows);
        assertThat(result.path("title").asText()).isEqualTo("Thông báo nộp thuế cư trú (住民税 納税通知書)");
        assertThat(result.at("/question/kind").asText()).isEqualTo("DOCUMENT");
        assertThat(result.at("/question/text").asText()).isEqualTo("Ảnh giấy tờ (2 trang)");
        JsonNode answer = result.path("answer");
        assertThat(answer.path("kind").asText()).isEqualTo("DOCUMENT");
        assertThat(answer.path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answer.path("text").asText())
                .isEqualTo("Bạn cần nộp thuế cư trú năm 2026 trước 31/12/2026. Mã số cá nhân [số].");
        assertThat(answer.path("citations")).isEmpty();
        JsonNode document = answer.path("document");
        assertThat(document.path("docType").asText()).isEqualTo("Thông báo nộp thuế cư trú (住民税 納税通知書)");
        assertThat(document.path("sender").asText()).isEqualTo("Phòng thuế quận Arakawa (荒川区役所 税務課)");
        assertThat(document.at("/deadlines/0/date").asText()).isEqualTo("31/12/2026");
        assertThat(document.at("/deadlines/0/what").asText()).isEqualTo("Hạn nộp kỳ 3");
        assertThat(document.at("/amounts/0/amount").asText()).isEqualTo("12.000 yên");
        assertThat(document.path("actions")).extracting(JsonNode::asText).containsExactly(
                "Mang giấy này ra konbini để nộp", "Chuyển khoản vào số tài khoản: [số]");
        assertThat(document.path("translation").asText())
                .isEqualTo("Kính gửi ông/bà... Số thẻ cư trú [số].\nHạn nộp 31/12/2026.");
        assertThat(document.path("originalText").asText()).isEqualTo("住民税 納税通知書\n口座番号 [số]\n在留カード [số]");
        assertThat(document.path("urgency").asText()).isEqualTo("MEDIUM");
        // Sources: one per guide section
        assertThat(document.path("related")).hasSize(2);
        assertThat(document.at("/related/0/n").asInt()).isEqualTo(1);
        assertThat(document.at("/related/0/title").asText()).isEqualTo("Thuế cư trú");
        assertThat(document.at("/related/1/title").asText()).isEqualTo("Ngân hàng");
        assertThat(result.at("/limits/documentsLeft").asInt()).isEqualTo(4);
        assertThat(result.at("/limits/questionsLeft").asInt()).isEqualTo(30);
        assertThat(documentsUsed(member.id())).isEqualTo(1);

        // What the model got: the rules, the two photos re-encoded as JPEG, today's Japan date
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(sent.capture());
        LlmRequest request = sent.getValue();
        assertThat(request.usageService()).isEqualTo("GEMINI_ASSISTANT_DOCUMENT");
        assertThat(request.systemInstruction()).contains("RESIDENCE_CARD").contains("外国人入国記録").contains("[số]");
        assertThat(request.responseSchema().at("/properties/urgency/enum")).hasSize(3);
        // Each photo is sorted first: "photos" is the schema's first key, so the model writes it before the reading
        assertThat(request.responseSchema().path("properties").fieldNames().next()).isEqualTo("photos");
        assertThat(request.responseSchema().at("/properties/photos/items/properties/kind/enum"))
                .extracting(JsonNode::asText).containsExactlyElementsOf(AssistantPrompts.PHOTO_KINDS);
        assertThat(request.turns()).hasSize(1);
        List<Part> parts = request.turns().get(0).parts();
        assertThat(parts).hasSize(3);
        for (Part part : parts.subList(0, 2)) {
            assertThat(part.mimeType()).isEqualTo("image/jpeg");
            assertThat(part.data()[0]).isEqualTo((byte) 0xFF);
            assertThat(part.data()[1]).isEqualTo((byte) 0xD8);
        }
        assertThat(parts.get(2).text()).contains(japanToday().toString()).contains("2 ảnh");
        verify(retriever).retrieve("Thông báo nộp thuế cư trú (住民税 納税通知書) Bạn cần nộp thuế cư trú năm 2026 trước"
                + " 31/12/2026. Mã số cá nhân [số].", 3);

        // Stored: the masked reading only; read back the same
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM assistant_messages WHERE id = ?",
                answer.path("id").asLong());
        String content = (String) row.get("content");
        assertThat(content).doesNotContain("1234 5678 9012").doesNotContain("AB12345678CD").doesNotContain("7654321")
                .doesNotContain("1234567");
        assertThat(row.get("kind")).isEqualTo("DOCUMENT");
        assertThat(json.readTree((String) row.get("citations"))).hasSize(2);
        JsonNode read = data(mvc.perform(get("/api/me/assistant/conversations/" + result.path("conversationId").asLong())
                .session(member.session())).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(read.path("messages")).hasSize(2);
        assertThat(read.at("/messages/0/text").asText()).isEqualTo("Ảnh giấy tờ (2 trang)");
        assertThat(read.at("/messages/1/document/docType").asText()).isEqualTo(document.path("docType").asText());
        assertThat(read.at("/messages/1/document/related/1/heading").asText()).isEqualTo("Chuyển khoản");
        assertThat(read.at("/messages/1/document/actions/1").asText()).isEqualTo("Chuyển khoản vào số tài khoản: [số]");
        assertThat(read.at("/messages/1/text").asText()).isEqualTo(answer.path("text").asText());
    }

    @Test
    void identityCardsAndPhotosThatAreNoDocumentAreRefusedButCounted() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(sorted("RESIDENCE_CARD"))));
        JsonNode card = sendOk(member, null, photo("jpg"));
        assertThat(card.at("/answer/answerType").asText()).isEqualTo("REFUSED");
        assertThat(card.at("/answer/text").asText()).isEqualTo("Vì an toàn, Trợ lý không đọc ảnh thẻ cư trú, thẻ My"
                + " Number hay hộ chiếu. Bạn hãy che thông tin cá nhân hoặc chụp giấy tờ khác nhé.");
        assertThat(nothing(card.at("/answer/document"))).isTrue();
        assertThat(card.path("title").asText()).isEqualTo("Đọc giấy tờ");

        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(sorted("OTHER"))));
        JsonNode cat = sendOk(member, card.path("conversationId").asLong(), photo("png"));
        assertThat(cat.path("conversationId").asLong()).isEqualTo(card.path("conversationId").asLong());
        assertThat(cat.at("/answer/text").asText()).isEqualTo("Ảnh này không giống giấy tờ, thư hay hóa đơn. Bạn chụp"
                + " lại rõ hơn nhé.");
        assertThat(documentsUsed(member.id())).isEqualTo(2);
        verify(retriever, never()).retrieve(anyString(), anyInt());

        JsonNode read = data(mvc.perform(get("/api/me/assistant/conversations/" + card.path("conversationId").asLong())
                .session(member.session())).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(read.path("messages")).hasSize(4);
        assertThat(read.at("/messages/3/answerType").asText()).isEqualTo("REFUSED");
        assertThat(nothing(read.at("/messages/3/document"))).isTrue();
    }

    @Test
    void formsAreReadButOneIdentityCardAmongThePhotosRefusesTheWholeReading() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());

        // A filled-in disembarkation card is a form ("card" in its name, personal data in it): read
        ObjectNode form = sorted("FORM");
        form.put("docType", "Tờ khai nhập cảnh (外国人入国記録)").put("sender", "")
                .put("summary", "Tờ khai nộp cho nhân viên xuất nhập cảnh khi đến Nhật.")
                .put("translation", "Họ: NGUYEN\nĐiện thoại: [số]").put("originalText", "外国人入国記録")
                .put("urgency", "LOW");
        form.putArray("deadlines");
        form.putArray("amounts");
        form.putArray("actions").add("Kiểm tra lại các ô đã điền");
        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(form)));
        JsonNode read = sendOk(member, null, photo("jpg"));
        assertThat(read.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(read.at("/answer/document/docType").asText()).isEqualTo("Tờ khai nhập cảnh (外国人入国記録)");
        assertThat(read.path("title").asText()).isEqualTo("Tờ khai nhập cảnh (外国人入国記録)");
        long conversation = read.path("conversationId").asLong();

        // A letter with a residence card on the second photo: refused, nothing of the letter kept
        ObjectNode mixed = (ObjectNode) json.readTree(reading());
        mixed.set("photos", sorted("LETTER", "RESIDENCE_CARD").path("photos"));
        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(mixed)));
        JsonNode refused = sendOk(member, conversation, photo("png"), photo("jpg"));
        assertThat(refused.at("/answer/answerType").asText()).isEqualTo("REFUSED");
        assertThat(refused.at("/answer/text").asText()).isEqualTo(AssistantService.ID_CARD_TEXT);
        assertThat(nothing(refused.at("/answer/document"))).isTrue();
        Map<String, Object> row = jdbc.queryForMap("SELECT content, kind FROM assistant_messages WHERE id = ?",
                refused.at("/answer/id").asLong());
        assertThat((String) row.get("content")).doesNotContain("thuế").doesNotContain("住民税");

        // Two photos, one sorted: a photo may have been missed, so nothing is kept (an error; the request went out)
        ObjectNode oneSorted = (ObjectNode) json.readTree(reading());
        oneSorted.set("photos", sorted("LETTER").path("photos"));
        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(oneSorted)));
        JsonNode unsorted = sendOk(member, conversation, photo("png"), photo("jpg"));
        assertThat(unsorted.at("/answer/answerType").asText()).isEqualTo("ERROR");
        assertThat(unsorted.at("/answer/text").asText()).isEqualTo(AssistantService.ERROR_TEXT);
        // An answer in the shape of before (no "photos"): the same
        when(llm.generate(any())).thenReturn(modelSays("{\"isDocument\":true,\"isIdentityCard\":false,"
                + "\"summary\":\"Thông báo thuế\"}"));
        assertThat(sendOk(member, conversation, photo("png")).at("/answer/answerType").asText()).isEqualTo("ERROR");

        // Sorted as a form, then nothing read: an error that says so, never an empty card
        ObjectNode empty = sorted("FORM");
        empty.put("docType", "Tờ khai nhập cảnh").put("summary", " ").put("translation", "").put("originalText", "");
        when(llm.generate(any())).thenReturn(modelSays(json.writeValueAsString(empty)));
        JsonNode unread = sendOk(member, conversation, photo("png"));
        assertThat(unread.at("/answer/answerType").asText()).isEqualTo("ERROR");
        assertThat(unread.at("/answer/text").asText()).isEqualTo("Trợ lý chưa đọc được nội dung giấy tờ này. Bạn thử"
                + " chụp lại rõ hơn hoặc thử lại sau ít phút nhé.");
        assertThat(nothing(unread.at("/answer/document"))).isTrue();

        assertThat(documentsUsed(member.id())).isEqualTo(5);
    }

    @Test
    void aLetterIsGivenBackOnlyWhenNoRequestWentOut() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test");
        // Nothing sent (no free request, the pause after a failure): given back
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "no slot", false, false)).when(llm).generate(any());
        JsonNode busy = sendOk(member, null, photo("png"));
        assertThat(busy.at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(busy.at("/limits/documentsLeft").asInt()).isEqualTo(5);
        doThrow(new LlmException(LlmException.Kind.BUSY, "plain busy")).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(documentsUsed(member.id())).isZero();

        // Sent and failed (Google's 429 or 5xx, an error, an answer that is not JSON): counted
        doThrow(new LlmRequestException(LlmException.Kind.BUSY, "429", true, false)).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("BUSY");
        doThrow(new LlmException(LlmException.Kind.ERROR, "500")).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("ERROR");
        doReturn(modelSays("không phải JSON")).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("ERROR");
        assertThat(documentsUsed(member.id())).isEqualTo(3);
        // A refusal of Google is counted
        doThrow(new LlmException(LlmException.Kind.BLOCKED, "SAFETY")).when(llm).generate(any());
        JsonNode blocked = sendOk(member, null, photo("png"));
        assertThat(blocked.at("/answer/answerType").asText()).isEqualTo("REFUSED");
        assertThat(blocked.at("/answer/text").asText()).isEqualTo("Trợ lý không đọc được ảnh này. Bạn thử chụp lại"
                + " hoặc chọn ảnh khác nhé.");
        assertThat(documentsUsed(member.id())).isEqualTo(4);
    }

    @Test
    void aReadingCutByItsLengthIsAskedOnceMoreWithoutTheOriginalText() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        LlmException cut = new LlmRequestException(LlmException.Kind.ERROR, "finishReason MAX_TOKENS", true, true);
        when(llm.generate(any())).thenThrow(cut).thenReturn(modelSays(reading()));

        JsonNode result = sendOk(member, null, photo("png"));

        assertThat(result.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(result.at("/answer/document/docType").asText()).isEqualTo("Thông báo nộp thuế cư trú (住民税 納税通知書)");
        assertThat(documentsUsed(member.id())).isEqualTo(1);
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm, times(2)).generate(sent.capture());
        LlmRequest first = sent.getAllValues().get(0);
        LlmRequest second = sent.getAllValues().get(1);
        assertThat(first.maxOutputTokens()).isEqualTo(16_384);
        assertThat(lastText(first)).doesNotContain("too long");
        assertThat(lastText(second)).contains("too long").contains("originalText to \"\"").contains("1500");
        assertThat(second.turns().get(0).parts()).hasSize(2);
        assertThat(second.turns().get(0).parts().get(0).mimeType()).isEqualTo("image/jpeg");
        // The rules and the schema cap the two long fields
        assertThat(first.systemInstruction()).contains("at most 3,000 characters").contains("(đã rút gọn)")
                .contains("お問い合わせ番号");
        assertThat(first.responseSchema().at("/properties/originalText/description").asText()).contains("3000");
        assertThat(first.responseSchema().at("/properties/translation/description").asText()).contains("3000");

        // Cut twice: an error, counted (both requests went out), never a third request
        clearInvocations(llm);
        doThrow(cut).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("ERROR");
        verify(llm, times(2)).generate(any());
        assertThat(documentsUsed(member.id())).isEqualTo(2);

        // Cut, then nothing could be sent the second time: still counted, the first request went out
        clearInvocations(llm);
        doThrow(cut).doThrow(new LlmRequestException(LlmException.Kind.BUSY, "no slot", false, false))
                .when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(documentsUsed(member.id())).isEqualTo(3);
    }

    /** A New Year card of one photo (c=177), its translation and Japanese text as given. */
    private String card(String translation, String originalText) throws Exception {
        ObjectNode node = sorted("LETTER");
        node.put("docType", "Thiệp chúc mừng năm mới (年賀状)").put("sender", "")
                .put("summary", "Thiệp chúc mừng năm mới gửi bạn.").put("translation", translation)
                .put("originalText", originalText).put("urgency", "LOW");
        node.putArray("deadlines");
        node.putArray("amounts");
        node.putArray("actions");
        return json.writeValueAsString(node);
    }

    @Test
    void aShortTextShortenedForNoReasonIsReadOnceMoreInFull() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        // c=177: a card of two lines read as one line and "... (đã rút gọn)"
        String shortened = card("Thành tâm chúc mừng năm mới... (đã rút gọn)", "謹んで初春のお慶びを申し上げます (đã rút gọn)");
        String whole = card("Kính chúc mừng năm mới.\nChúc mừng năm mới.",
                "謹んで初春のお慶びを申し上げます\n明けましておめでとうございます");
        doReturn(modelSays(shortened)).doReturn(modelSays(whole)).when(llm).generate(any());

        JsonNode result = sendOk(member, null, photo("png"));

        assertThat(result.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(result.at("/answer/document/translation").asText())
                .isEqualTo("Kính chúc mừng năm mới.\nChúc mừng năm mới.");
        assertThat(result.at("/answer/document/originalText").asText()).endsWith("明けましておめでとうございます");
        assertThat(documentsUsed(member.id())).isEqualTo(1);
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm, times(2)).generate(sent.capture());
        assertThat(lastText(sent.getAllValues().get(0))).doesNotContain("in full");
        LlmRequest second = sent.getAllValues().get(1);
        assertThat(lastText(second)).contains("write both in full").contains("(không đọc rõ)").contains("3000");
        assertThat(second.turns().get(0).parts()).hasSize(2);
        // The rules: shortened only past 3,000 characters, unreadable parts marked, no Hán-Nôm, nothing added
        assertThat(second.systemInstruction()).contains("Write both in full whenever they fit in 3,000 characters")
                .contains("(không đọc rõ)").contains("never call it \"chữ Hán-Nôm\"")
                .contains("never add wishes, words or sentences");
        String stored = jdbc.queryForObject("SELECT content FROM assistant_messages WHERE id = ?", String.class,
                result.at("/answer/id").asLong());
        assertThat(stored).contains("明けましておめでとうございます").doesNotContain("rút gọn");

        // The second request failing, or not answering a reading, keeps the first
        clearInvocations(llm);
        doReturn(modelSays(shortened)).doThrow(new LlmRequestException(LlmException.Kind.BUSY, "no slot", false, false))
                .when(llm).generate(any());
        JsonNode kept = sendOk(member, null, photo("png"));
        assertThat(kept.at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        assertThat(kept.at("/answer/document/translation").asText()).endsWith("(đã rút gọn)");
        clearInvocations(llm);
        doReturn(modelSays(shortened)).doReturn(modelSays("not json")).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/document/originalText").asText())
                .isEqualTo("謹んで初春のお慶びを申し上げます (đã rút gọn)");
        assertThat(documentsUsed(member.id())).isEqualTo(3);

        // A long text that was really shortened is not asked again
        clearInvocations(llm);
        doReturn(modelSays(card("Dài. ".repeat(400) + "(đã rút gọn)", ""))).when(llm).generate(any());
        assertThat(sendOk(member, null, photo("png")).at("/answer/answerType").asText()).isEqualTo("ANSWERED");
        verify(llm, times(1)).generate(any());
    }

    private JsonNode askOk(Member member, long conversationId, String question) throws Exception {
        MvcResult result = mvc.perform(csrf(post("/api/me/assistant/ask"), member.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("conversationId", conversationId, "question", question))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        return data(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void aQuestionAfterALetterIsAnsweredFromItsReading() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test");
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        when(llm.generate(any())).thenReturn(modelSays(reading()));
        long conversation = sendOk(member, null, photo("png")).path("conversationId").asLong();

        // c=177: "Đầy đủ ra" right after the reading is about the letter, which the knowledge base cannot answer
        clearInvocations(llm, retriever);
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "Bản dịch đầy đủ:\nKính gửi ông/bà... Số thẻ cư trú [số].\nHạn nộp 31/12/2026. [1]", false, "Nộp ở đâu?")));
        JsonNode full = askOk(member, conversation, "Đầy đủ ra");

        JsonNode answer = full.path("answer");
        assertThat(answer.path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(answer.path("text").asText()).startsWith("Bản dịch đầy đủ:\nKính gửi").endsWith("[1]");
        assertThat(answer.path("citations")).hasSize(1);
        assertThat(answer.at("/citations/0/sourceType").asText()).isEqualTo("LETTER");
        assertThat(answer.at("/citations/0/title").asText()).isEqualTo("Giấy tờ bạn đã gửi");
        assertThat(answer.at("/citations/0/heading").asText()).isEqualTo("Thông báo nộp thuế cư trú (住民税 納税通知書)");
        assertThat(nothing(answer.at("/citations/0/link"))).isTrue();
        assertThat(answer.path("followUps")).extracting(JsonNode::asText).containsExactly("Nộp ở đâu?");
        assertThat(questionsUsed(member.id())).isEqualTo(1);
        // Searched alone, then with what the letter is about (the reading came after any text question)
        verify(retriever).retrieve("Đầy đủ ra", 5);
        verify(retriever).retrieve(org.mockito.ArgumentMatchers.startsWith(
                "Thông báo nộp thuế cư trú (住民税 納税通知書) Bạn cần nộp thuế cư trú năm 2026"), org.mockito.ArgumentMatchers.eq(5));
        // What the model got: the letter's rules, the reading (masked) as passage [1], room for the whole text
        ArgumentCaptor<LlmRequest> sent = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).generate(sent.capture());
        LlmRequest request = sent.getValue();
        assertThat(request.usageService()).isEqualTo("GEMINI_ASSISTANT_CHAT");
        assertThat(request.systemInstruction()).isEqualTo(AssistantPrompts.LETTER_RULES)
                .contains("passage [1] under \"PASSAGES\" is your reading");
        assertThat(request.maxOutputTokens()).isEqualTo(8_192);
        assertThat(request.turns()).hasSize(1);
        assertThat(lastText(request))
                .startsWith("PASSAGES\n[1] Giấy tờ bạn đã gửi › Thông báo nộp thuế cư trú (住民税 納税通知書)\n")
                .contains("Nơi gửi: Phòng thuế quận Arakawa").contains("Hạn: 31/12/2026 – Hạn nộp kỳ 3")
                .contains("Số tiền: 12.000 yên – Số tiền kỳ 3").contains("Việc cần làm:\n- Mang giấy này ra konbini")
                .contains("Bản dịch tiếng Việt:\nKính gửi ông/bà... Số thẻ cư trú [số].")
                .contains("Văn bản tiếng Nhật đã đọc:\n住民税 納税通知書\n口座番号 [số]")
                .doesNotContain("AB12345678CD").doesNotContain("1234 5678 9012").doesNotContain("[2]")
                .endsWith("QUESTION\nĐầy đủ ra");
        // Stored: the letter as source without ids of the knowledge base
        long answerId = answer.path("id").asLong();
        JsonNode citations = json.readTree(jdbc.queryForObject("SELECT citations FROM assistant_messages WHERE id = ?",
                String.class, answerId));
        assertThat(citations.at("/0/sourceType").asText()).isEqualTo("LETTER");
        assertThat(nothing(citations.at("/0/chunkId"))).isTrue();
        assertThat(nothing(citations.at("/0/documentId"))).isTrue();
        JsonNode read = data(mvc.perform(get("/api/me/assistant/conversations/" + conversation)
                .session(member.session())).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(read.at("/messages/3/citations/0/sourceType").asText()).isEqualTo("LETTER");

        // A question the guides answer: passages the search is sure of follow the letter
        var konbini = passage(601, 80, "Thuế cư trú", "Nộp ở konbini", "Giấy báo có mã vạch thì nộp được ở konbini.");
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(confident(konbini));
        when(llm.generate(any())).thenReturn(modelSays(chatJson(true,
                "Hạn nộp kỳ 3 là 31/12/2026 [1]. Bạn nộp ở konbini được [2].", false)));
        JsonNode both = askOk(member, conversation, "Nộp thuế này ở konbini được không?");
        assertThat(both.at("/answer/citations")).extracting(c -> c.path("sourceType").asText())
                .containsExactly("LETTER", "GUIDE");
        assertThat(both.at("/answer/citations/1/link").asText()).isEqualTo("/guides/80");
        verify(llm, times(2)).generate(sent.capture());
        LlmRequest second = sent.getAllValues().get(sent.getAllValues().size() - 1);
        assertThat(second.turns()).hasSize(3);
        assertThat(second.turns().get(1).parts().get(0).text()).doesNotContain("[1]").startsWith("Bản dịch đầy đủ:");
        assertThat(lastText(second)).contains("\n\n[2] Thuế cư trú › Nộp ở konbini\n");

        // Nothing in the reading or the guides: told the photos are not kept, the model's call counted
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        when(llm.generate(any())).thenReturn(modelSays(chatJson(false, "", false)));
        JsonNode none = askOk(member, conversation, "Người gửi có số điện thoại không?");
        assertThat(none.at("/answer/answerType").asText()).isEqualTo("NOT_FOUND");
        assertThat(none.at("/answer/text").asText()).isEqualTo(AssistantService.LETTER_NOT_FOUND_TEXT);
        assertThat(questionsUsed(member.id())).isEqualTo(3);

        // Busy: never a quote of the letter; nothing went out, so the question is given back
        when(llm.generate(any())).thenThrow(new LlmRequestException(LlmException.Kind.BUSY, "no slot", false, false));
        JsonNode busy = askOk(member, conversation, "Dịch hết ra");
        assertThat(busy.at("/answer/answerType").asText()).isEqualTo("BUSY");
        assertThat(busy.at("/answer/text").asText()).doesNotContain("Kính gửi");
        assertThat(questionsUsed(member.id())).isEqualTo(3);
    }

    @Test
    void readingsOfLettersTakeNoFeedback() throws Exception {
        Member member = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(reading()));
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        long answerId = sendOk(member, null, photo("png")).at("/answer/id").asLong();
        MvcResult result = mvc.perform(csrf(post("/api/me/assistant/messages/" + answerId + "/feedback"),
                member.session()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":-1}")).andReturn();
        expect(result, 400, "Chỉ đánh giá được câu trả lời cho câu hỏi.");
        assertThat(jdbc.queryForMap("SELECT feedback, feedback_at FROM assistant_messages WHERE id = ?", answerId))
                .containsEntry("feedback", null).containsEntry("feedback_at", null);
    }

    private static String lastText(LlmRequest request) {
        List<Part> parts = request.turns().get(request.turns().size() - 1).parts();
        return parts.get(parts.size() - 1).text();
    }

    @Test
    void theDailyLimitOfLettersAndForeignConversations() throws Exception {
        Member member = member();
        Member stranger = member();
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.generate(any())).thenReturn(modelSays(reading()));
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(unsure());
        long conversation = sendOk(member, null, photo("png")).path("conversationId").asLong();
        expect(send(stranger, conversation, photo("png")), 404, "Không tìm thấy cuộc trò chuyện.");
        assertThat(documentsUsed(stranger.id())).isZero();

        setUsage(member.id(), 0, 5);
        expect(send(member, null, photo("png")), 429, "Bạn đã nhờ đọc đủ 5 giấy tờ hôm nay. Hẹn bạn ngày mai nhé.");
        verify(llm, org.mockito.Mockito.times(1)).generate(any());
        // Questions and letters have their own counters
        assertThat(questionsUsed(member.id())).isZero();
        withSetting("assistant_documents_per_day", "6", () ->
                assertThat(sendOk(member, conversation, photo("png")).at("/limits/documentsLeft").asInt()).isZero());
    }
}
