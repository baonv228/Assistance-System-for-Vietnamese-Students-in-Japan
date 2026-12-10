package com.sep490.vsa.feature.assistant.eval;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RetrievalMetricsTest {

    @Test
    void firstRelevantRankIsOneBasedAndZeroWhenMissing() {
        List<String> ranked = List.of("GUIDE:21", "FAQ:8", "GUIDE:22", "FAQ:8");
        assertThat(RetrievalMetrics.firstRelevantRank(ranked, Set.of("FAQ:8"))).isEqualTo(2);
        assertThat(RetrievalMetrics.firstRelevantRank(ranked, Set.of("GUIDE:22", "GUIDE:21"))).isEqualTo(1);
        assertThat(RetrievalMetrics.firstRelevantRank(ranked, Set.of("FAQ:1"))).isZero();
        assertThat(RetrievalMetrics.firstRelevantRank(List.of(), Set.of("FAQ:1"))).isZero();
    }

    @Test
    void hitRateCountsRanksWithinK() {
        List<Integer> ranks = Arrays.asList(1, 2, 3, 0, 6, null);
        assertThat(RetrievalMetrics.hitRate(ranks, 1)).isCloseTo(1 / 6.0, within(1e-9));
        assertThat(RetrievalMetrics.hitRate(ranks, 3)).isCloseTo(3 / 6.0, within(1e-9));
        assertThat(RetrievalMetrics.hitRate(ranks, 5)).isCloseTo(3 / 6.0, within(1e-9));
        assertThat(RetrievalMetrics.hitRate(ranks, 20)).isCloseTo(4 / 6.0, within(1e-9));
        assertThat(RetrievalMetrics.hitRate(List.of(), 5)).isZero();
    }

    @Test
    void meanReciprocalRankCountsMissesAsZero() {
        assertThat(RetrievalMetrics.meanReciprocalRank(List.of(1, 2, 4, 0)))
                .isCloseTo((1 + 0.5 + 0.25 + 0) / 4, within(1e-9));
        assertThat(RetrievalMetrics.meanReciprocalRank(List.of())).isZero();
    }

    @Test
    void percentileIsNearestRank() {
        List<Long> values = List.of(50L, 10L, 40L, 20L, 30L);
        assertThat(RetrievalMetrics.percentile(values, 50)).isEqualTo(30L);
        assertThat(RetrievalMetrics.percentile(values, 95)).isEqualTo(50L);
        assertThat(RetrievalMetrics.percentile(values, 0)).isEqualTo(10L);
        assertThat(RetrievalMetrics.percentile(List.of(), 50)).isZero();
    }

    @Test
    void thresholdsAreRoundedSteps() {
        assertThat(RetrievalMetrics.thresholds(0.50, 0.85, 0.05))
                .containsExactly(0.5, 0.55, 0.6, 0.65, 0.7, 0.75, 0.8, 0.85);
        assertThat(OfflineEvaluation.thresholdsFor("gemini-embedding-001@768")).first().isEqualTo(0.5);
        assertThat(OfflineEvaluation.thresholdsFor("dev-hash@768")).containsExactly(0.2, 0.25, 0.3, 0.35, 0.4, 0.45,
                0.5, 0.55, 0.6);
    }

    @Test
    void sweepAppliesTheConfidentRule() {
        List<RetrievalMetrics.SweepInput> inputs = List.of(
                new RetrievalMetrics.SweepInput(true, true, 0.80, 0.1, true),
                new RetrievalMetrics.SweepInput(true, true, 0.62, 0.1, true),
                new RetrievalMetrics.SweepInput(true, true, 0.75, 0.1, false),
                // sure by keywords whatever the threshold
                new RetrievalMetrics.SweepInput(true, true, 0.30, 0.7, true),
                new RetrievalMetrics.SweepInput(false, true, 0.66, 0.2, false),
                new RetrievalMetrics.SweepInput(false, true, 0.58, 0.0, false),
                // no vector search: the cosine does not count
                new RetrievalMetrics.SweepInput(false, false, 0.99, 0.0, false));
        List<RetrievalMetrics.SweepRow> rows = RetrievalMetrics.sweep(inputs, 0.6, List.of(0.55, 0.60, 0.65, 0.70));
        RetrievalMetrics.SweepRow at055 = rows.get(0);
        assertThat(at055.inKb()).isEqualTo(4);
        assertThat(at055.inKbConfident()).isEqualTo(4);
        assertThat(at055.inKbUseful()).isEqualTo(3);
        assertThat(at055.outKb()).isEqualTo(3);
        assertThat(at055.outKbConfident()).isEqualTo(2);
        RetrievalMetrics.SweepRow at070 = rows.get(3);
        assertThat(at070.inKbConfident()).isEqualTo(3);
        assertThat(at070.inKbUseful()).isEqualTo(2);
        assertThat(at070.outKbConfident()).isZero();
        assertThat(at070.recall()).isCloseTo(0.75, within(1e-9));
        assertThat(at070.usefulRecall()).isCloseTo(0.5, within(1e-9));
        assertThat(at070.falseConfidentRate()).isZero();
        // 0.55: 0.75 - 0.667; 0.60: 0.75 - 0.333; 0.65: 0.5 - 0.333; 0.70: 0.5 - 0
        assertThat(RetrievalMetrics.recommend(rows).threshold()).isEqualTo(0.70);
    }

    @Test
    void recommendTakesTheHigherThresholdOnATie() {
        List<RetrievalMetrics.SweepRow> rows = List.of(new RetrievalMetrics.SweepRow(0.6, 10, 9, 8, 10, 2),
                new RetrievalMetrics.SweepRow(0.65, 10, 8, 7, 10, 1),
                new RetrievalMetrics.SweepRow(0.7, 10, 6, 5, 10, 0));
        // J = 0.6, 0.6, 0.5
        assertThat(RetrievalMetrics.recommend(rows).threshold()).isEqualTo(0.65);
        assertThat(RetrievalMetrics.recommend(List.of())).isNull();
    }
}
