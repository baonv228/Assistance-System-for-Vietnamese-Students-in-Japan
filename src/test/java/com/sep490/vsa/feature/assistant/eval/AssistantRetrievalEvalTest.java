package com.sep490.vsa.feature.assistant.eval;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Offline regression test of the assistant's retrieval: the evaluation dataset against the snapshot of the live
 * knowledge base, indexed as a server without a Gemini key indexes it (hash vectors, default thresholds). No network,
 * no Spring. Writes {@code target/assistant/eval-offline.md}; the floors sit a little below the numbers of 2026-12-08,
 * so a change that makes retrieval worse fails here. The Gemini numbers come from the online runner
 * ({@code AssistantEvalRunner}, docs/assistant/evaluation.md).
 */
class AssistantRetrievalEvalTest {

    static final Path REPORT = Path.of("target", "assistant", "eval-offline.md");

    private static EvalDataset dataset;
    private static OfflineEvaluation.Result offline;

    @BeforeAll
    static void evaluate() throws IOException {
        dataset = EvalDatasetTest.dataset();
        EvalSnapshot snapshot = EvalDatasetTest.snapshot();
        offline = OfflineEvaluation.run(dataset, snapshot);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, EvalReport.offline(offline, dataset, snapshot.fetchedAt()), StandardCharsets.UTF_8);
        RetrievalEvaluation.Summary s = offline.summary();
        System.out.printf("Offline retrieval (%s, %d passages): %s; confident in-KB %.3f, out-of-KB %.3f, recommended %s%n",
                s.embeddingModel(), offline.passages(), s.methods(), s.confidentInKb(), s.confidentOutKb(),
                s.recommended() == null ? "-" : s.recommended().threshold());
    }

    @Test
    void everyQuestionIsMeasured() {
        assertThat(offline.results()).hasSize(dataset.questions().size());
        assertThat(offline.summary().answerable()).isEqualTo(dataset.questions().stream()
                .filter(EvalDataset.Question::inKnowledgeBase).count());
        assertThat(offline.exactFollowUps()).isTrue();
        assertThat(REPORT).exists();
    }

    @Test
    void hybridRetrievalKeepsItsLevel() {
        RetrievalEvaluation.Metrics hybrid = offline.summary().methods().get("HYBRID");
        assertThat(hybrid.hit1()).as("hybrid hit@1").isGreaterThanOrEqualTo(Floors.HYBRID_HIT1);
        assertThat(hybrid.hit3()).as("hybrid hit@3").isGreaterThanOrEqualTo(Floors.HYBRID_HIT3);
        assertThat(hybrid.hit5()).as("hybrid hit@5").isGreaterThanOrEqualTo(Floors.HYBRID_HIT5);
        assertThat(hybrid.mrr()).as("hybrid MRR@20").isGreaterThanOrEqualTo(Floors.HYBRID_MRR);
    }

    @Test
    void keywordRetrievalKeepsItsLevel() {
        RetrievalEvaluation.Metrics keyword = offline.summary().methods().get("KEYWORD");
        assertThat(keyword.hit3()).as("keyword hit@3").isGreaterThanOrEqualTo(Floors.KEYWORD_HIT3);
        assertThat(keyword.mrr()).as("keyword MRR@20").isGreaterThanOrEqualTo(Floors.KEYWORD_MRR);
    }

    @Test
    void confidenceSeparatesKnownFromUnknownQuestions() {
        RetrievalEvaluation.Summary s = offline.summary();
        assertThat(s.confidentInKb()).as("answerable questions found sure").isGreaterThanOrEqualTo(Floors.CONFIDENT_IN_KB);
        assertThat(s.confidentOutKb()).as("other questions found sure").isLessThanOrEqualTo(Floors.CONFIDENT_OUT_KB_MAX);
        assertThat(s.sweep()).isNotEmpty();
        assertThat(s.recommended()).isNotNull();
    }

    /**
     * The numbers of 2026-12-08 (73 answerable questions of 97, 169 passages, vector threshold 0.30, follow-ups searched
     * by {@code FollowUpSearch}) minus about 2–3 questions: hybrid hit@1 0.849, hit@3 0.932, hit@5 0.959, MRR 0.896;
     * keyword hit@3 0.945, MRR 0.904; sure on 76.7% of the answerable questions and on 8.3% of the others. (Before
     * {@code FollowUpSearch}: hybrid 0.836 / 0.918 / 0.945 / 0.884, keyword MRR 0.895; floors raised with it.) On
     * 2026-12-15, words typed with accents compared with their accents: sure on 75.3% of the answerable questions
     * (55/73) and on 4.2% of the others (1/24, the prompt injection I01 no longer); hybrid hit@3 0.945. Raise
     * them when retrieval gets better.
     */
    static final class Floors {
        static final double HYBRID_HIT1 = 0.81;
        static final double HYBRID_HIT3 = 0.90;
        static final double HYBRID_HIT5 = 0.93;
        static final double HYBRID_MRR = 0.86;
        static final double KEYWORD_HIT3 = 0.91;
        static final double KEYWORD_MRR = 0.87;
        static final double CONFIDENT_IN_KB = 0.70;
        static final double CONFIDENT_OUT_KB_MAX = 0.15;
    }
}
