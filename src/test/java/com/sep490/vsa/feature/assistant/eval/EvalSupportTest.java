package com.sep490.vsa.feature.assistant.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;
import com.sep490.vsa.feature.assistant.knowledge.Passage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The runner's helpers: report markers, database guard, judge parsing, request counting, the follow-up rule. */
class EvalSupportTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void generatedPartReplacesOnlyTheTextBetweenTheMarkers() {
        String document = "# Đánh giá\n\nViết tay.\n\n" + EvalReport.BEGIN + "\ncũ\n" + EvalReport.END + "\n\nCuối.\n";
        String updated = EvalReport.replaceGenerated(document, "mới\n");
        assertThat(updated).isEqualTo("# Đánh giá\n\nViết tay.\n\n" + EvalReport.BEGIN + "\nmới\n" + EvalReport.END
                + "\n\nCuối.\n");
        assertThat(EvalReport.replaceGenerated(updated, "mới\n")).isEqualTo(updated);
        assertThat(EvalReport.replaceGenerated("# Đánh giá\n", "số liệu"))
                .isEqualTo("# Đánh giá\n\n" + EvalReport.BEGIN + "\nsố liệu\n" + EvalReport.END + "\n");
        assertThat(EvalReport.replaceGenerated(null, "x")).isEqualTo(EvalReport.BEGIN + "\nx\n" + EvalReport.END + "\n");
    }

    @Test
    void numbersAreWrittenTheVietnameseWay() {
        assertThat(EvalReport.pct(0.8125)).isEqualTo("81,3%");
        assertThat(EvalReport.dec(0.5)).isEqualTo("0,500");
        assertThat(EvalReport.dec2(0.7)).isEqualTo("0,70");
    }

    @Test
    void onlyALocalHostIsAccepted() {
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://localhost:3306/asvsj_eval_20261208?x=1"))
                .isEqualTo("localhost");
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://127.0.0.1/asvsj_eval")).isEqualTo("127.0.0.1");
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://[::1]:3306/asvsj_eval")).isEqualTo("[::1]");
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://103.140.249.78:3306/asvsj")).isEqualTo("103.140.249.78");
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://localhost,db.example:3306/asvsj_eval")).isNull();
        assertThat(AssistantEvalRunner.hostOf("jdbc:mysql://user@localhost/asvsj_eval")).isNull();
        assertThat(AssistantEvalRunner.hostOf("jdbc:postgresql://localhost/asvsj_eval")).isNull();
        assertThat(AssistantEvalRunner.hostOf(null)).isNull();
    }

    @Test
    void requestsAreTheGrowthOfApiUsage() {
        assertThat(AssistantEvalRunner.delta(Map.of("GEMINI_EMBED", 10L, "OSM_PHOTON_SEARCH", 3L),
                Map.of("GEMINI_EMBED", 14L, "OSM_PHOTON_SEARCH", 3L, "GEMINI_ASSISTANT_CHAT", 2L)))
                .containsExactly(Map.entry("GEMINI_ASSISTANT_CHAT", 2L), Map.entry("GEMINI_EMBED", 4L));
    }

    @Test
    void judgeVerdictIsReadAndClamped() {
        EvalJudge judge = new EvalJudge(new FakeLlm("{}"), json);
        EvalRun.Verdict v = judge.parse("""
                {"score": 7, "answersQuestion": true, "unsupported": ["a", " ", "b", "c", "d", "e", "f"],
                 "reason": " ok "}""");
        assertThat(v.score()).isEqualTo(5);
        assertThat(v.answersQuestion()).isTrue();
        assertThat(v.unsupported()).containsExactly("a", "b", "c", "d", "e");
        assertThat(v.reason()).isEqualTo("ok");
        assertThat(judge.parse("{\"score\": 0}").score()).isEqualTo(1);
        assertThatThrownBy(() -> judge.parse("not json")).isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThatThrownBy(() -> judge.parse("{\"reason\": \"no score\"}")).isInstanceOf(LlmException.class);
    }

    @Test
    void judgeSendsPassagesQuestionAndAnswerUnderItsOwnUsage() {
        FakeLlm llm = new FakeLlm("{\"score\": 4, \"answersQuestion\": true, \"unsupported\": [], \"reason\": \"x\"}");
        EvalJudge judge = new EvalJudge(llm, json);
        Passage p = new Passage(1, 1, "FAQ", 8L, "Mất thẻ cư trú", "Mất thẻ cư trú", "Báo cảnh sát trong 14 ngày.",
                "/qa?tab=faq&id=8", null, null);
        EvalRun.Verdict v = judge.judge(List.of(p), "Mất thẻ thì sao?", "Báo cảnh sát [1].");
        assertThat(v.score()).isEqualTo(4);
        AssistantLlm.LlmRequest request = llm.requests.get(0);
        assertThat(request.usageService()).isEqualTo(EvalJudge.USAGE);
        assertThat(request.temperature()).isZero();
        String turn = request.turns().get(0).parts().get(0).text();
        assertThat(turn).contains("[1] Mất thẻ cư trú\nBáo cảnh sát trong 14 ngày.", "QUESTION\nMất thẻ thì sao?",
                "ANSWER\nBáo cảnh sát [1].");
        JsonNode schema = request.responseSchema();
        assertThat(schema.path("type").asText()).isEqualTo("object");
        assertThat(schema.path("required")).hasSize(4);
        assertThat(schema.path("properties").path("score").path("type").asText()).isEqualTo("integer");
    }

    @Test
    void questionVectorsAreAskedOnceAndCounted() {
        AtomicInteger calls = new AtomicInteger();
        EmbeddingClient fake = new EmbeddingClient() {
            @Override
            public boolean aiEnabled() {
                return true;
            }

            @Override
            public String model() {
                return "fake@3";
            }

            @Override
            public int dimensions() {
                return 3;
            }

            @Override
            public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
                return inputs.stream().map(i -> new float[]{1, 0, 0}).toList();
            }

            @Override
            public float[] embedQuery(String text) {
                if (text.contains("bận")) {
                    throw new LlmException(LlmException.Kind.BUSY, "busy");
                }
                calls.incrementAndGet();
                return new float[]{0, 1, 0};
            }
        };
        EvalClients.CountingEmbeddings counting = new EvalClients.CountingEmbeddings(fake, 0);
        float[] first = counting.embedQuery("thẻ cư trú");
        first[1] = 42;
        assertThat(counting.embedQuery("thẻ cư trú")).containsExactly(0, 1, 0);
        assertThat(calls).hasValue(1);
        assertThat(counting.knows("thẻ cư trú")).isTrue();
        List<EmbeddingClient.EmbeddingInput> passages = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            passages.add(new EmbeddingClient.EmbeddingInput("t", "p" + i));
        }
        counting.embedDocuments(passages);
        assertThat(counting.requests()).as("1 question + 2 batches of 50").isEqualTo(3);
        assertThatThrownBy(() -> counting.embedQuery("đang bận")).isInstanceOf(LlmException.class);
        assertThat(counting.failures()).isEqualTo(1);
        assertThat(counting.lastFailure()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(counting.knows("đang bận")).isFalse();
    }

    @Test
    void modelRequestsAreCountedByUsage() {
        EvalClients.CountingLlm counting = new EvalClients.CountingLlm(new FakeLlm("{}"), 0);
        counting.generate(new AssistantLlm.LlmRequest("GEMINI_ASSISTANT_CHAT", "", List.of(), null, 0, 10));
        counting.generate(new AssistantLlm.LlmRequest(EvalJudge.USAGE, "", List.of(), null, 0, 10));
        counting.generate(new AssistantLlm.LlmRequest(EvalJudge.USAGE, "", List.of(), null, 0, 10));
        assertThat(counting.requests()).isEqualTo(3);
        assertThat(counting.requestsByService()).containsExactly(Map.entry("GEMINI_ASSISTANT_CHAT", 1L),
                Map.entry(EvalJudge.USAGE, 2L));
        assertThat(EvalClients.gapMillis(8, 500)).isEqualTo(8_000);
        assertThat(EvalClients.gapMillis(20, 250)).isEqualTo(3_250);
    }

    @Test
    void theAssistantsOwnFollowUpRuleIsUsed() {
        FollowUpRule rule = FollowUpRule.assistants();
        assertThat(rule.exact()).isTrue();
        assertThat(rule.followUp("Còn ở ga?")).isTrue();
        assertThat(rule.followUp("Thủ tục đó cần những giấy tờ gì vậy bạn ơi")).isTrue();
        // "vậy" at the end is a question particle (FollowUpSearch, 08/12/2026), not a word pointing back
        assertThat(rule.followUp("Thủ tục gia hạn thời gian lưu trú cần những giấy tờ gì vậy bạn ơi")).isFalse();
        assertThat(rule.followUp("Thủ tục gia hạn thời gian lưu trú cần những giấy tờ gì")).isFalse();
    }

    /**
     * The follow-ups searched over the snapshot as the assistant searches them (offline hash vectors): F01 joined with
     * the question before it, F09 alone, and "Còn gia hạn visa thì sao?" after the garbage question on the visa guide.
     */
    @Test
    void followUpsAreSearchedAsTheAssistantSearchesThem() {
        EvalSnapshot snapshot = EvalDatasetTest.snapshot();
        DevEmbeddingClient embeddings = new DevEmbeddingClient();
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.index(snapshot.documents(), embeddings);
        RetrievalEvaluation.Probe probe = OfflineEvaluation.probe(engine, embeddings,
                KnowledgeSearchEngine.Settings.defaultsFor(embeddings.model()));
        FollowUpRule rule = FollowUpRule.assistants();
        Map<String, EvalDataset.Question> byId = new java.util.HashMap<>();
        EvalDatasetTest.dataset().questions().forEach(q -> byId.put(q.id(), q));

        EvalDataset.Question f01 = byId.get("F01");
        assertThat(rule.query(f01, probe)).isEqualTo("Làm mất thẻ cư trú thì phải làm gì?\nThế có mất phí không?");
        assertThat(RetrievalEvaluation.evaluate(f01, probe, rule).result().hybridRank()).isEqualTo(1);

        EvalDataset.Question f09 = byId.get("F09");
        assertThat(rule.query(f09, probe)).isEqualTo("Gia hạn visa cần chuẩn bị gì?");
        assertThat(RetrievalEvaluation.evaluate(f09, probe, rule).result().hybridRank()).isEqualTo(1);

        EvalDataset.Question visa = new EvalDataset.Question("V1", EvalDataset.Category.FOLLOW_UP,
                "Còn gia hạn visa thì sao?", "Cách phân loại rác ở Nhật?", List.of("GUIDE:34", "GUIDE:44"), List.of(),
                List.of(), "ANSWERED", false);
        assertThat(rule.query(visa, probe)).isEqualTo("gia hạn visa thì sao?");
        RetrievalEvaluation.QuestionResult visaResult = RetrievalEvaluation.evaluate(visa, probe, rule).result();
        assertThat(visaResult.hybridRank()).isEqualTo(1);
        assertThat(visaResult.top5()).allMatch(List.of("GUIDE:34", "GUIDE:44")::contains);
    }

    /** A model answering the same text to every request. */
    static final class FakeLlm implements AssistantLlm {
        final String text;
        final List<LlmRequest> requests = new ArrayList<>();

        FakeLlm(String text) {
            this.text = text;
        }

        @Override
        public boolean aiEnabled() {
            return true;
        }

        @Override
        public String model() {
            return "fake";
        }

        @Override
        public LlmAnswer generate(LlmRequest request) {
            requests.add(request);
            return new LlmAnswer(text, "fake", null, null, 1);
        }
    }
}
