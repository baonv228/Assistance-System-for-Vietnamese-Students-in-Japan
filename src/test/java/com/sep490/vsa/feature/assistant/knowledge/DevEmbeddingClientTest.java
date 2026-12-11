package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient.EmbeddingInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** The offline embeddings (lives here, beside the search that uses them; only the public API is used). */
class DevEmbeddingClientTest {

    private final DevEmbeddingClient dev = new DevEmbeddingClient();

    @Test
    void describesItselfAsTheOfflineModel() {
        assertThat(dev.aiEnabled()).isFalse();
        assertThat(dev.model()).isEqualTo("dev-hash@768");
        assertThat(dev.dimensions()).isEqualTo(768);
        assertThat(new DevEmbeddingClient(16).model()).isEqualTo("dev-hash@16");
        assertThatThrownBy(() -> new DevEmbeddingClient(4)).isInstanceOf(IllegalArgumentException.class);
        // The same setting as Gemini's, so the same limit: Lucene's vector index takes at most 1024
        assertThat(new DevEmbeddingClient(1024).embedQuery("thẻ cư trú")).hasSize(1024);
        assertThatThrownBy(() -> new DevEmbeddingClient(1025)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("8–1024");
        assertThatThrownBy(() -> new DevEmbeddingClient(1536)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void vectorsAreUnitLengthAndTheSameEveryTime() {
        for (String text : List.of("Làm mất thẻ cư trú thì phải làm gì?", "在留カード", "a", "")) {
            float[] vector = dev.embedQuery(text);
            assertThat(vector).hasSize(768);
            assertThat(norm(vector)).as(text).isCloseTo(1.0, within(1e-5));
            assertThat(dev.embedQuery(text)).isEqualTo(vector);
            assertThat(new DevEmbeddingClient().embedQuery(text)).isEqualTo(vector);
        }
    }

    @Test
    void accentsAndCapitalsDoNotChangeTheVector() {
        assertThat(dev.embedQuery("THẺ CƯ TRÚ")).isEqualTo(dev.embedQuery("the cu tru"));
        assertThat(dev.embedQuery("thẻ cư trú")).isEqualTo(dev.embedQuery("the cu tru"));
    }

    @Test
    void similarWordingIsCloserThanAnotherSubject() {
        float[] question = dev.embedQuery("làm mất thẻ cư trú");
        float[] passage = dev.embedDocuments(List.of(new EmbeddingInput("Thẻ cư trú",
                "Nếu làm mất thẻ cư trú, hãy báo cảnh sát và xin cấp lại tại Cục Xuất nhập cảnh."))).get(0);
        float[] other = dev.embedDocuments(List.of(new EmbeddingInput("Phân loại rác",
                "Rác cháy được đổ vào ngày quy định của khu phố."))).get(0);
        double near = KnowledgeSearchEngine.cosine(question, passage);
        double far = KnowledgeSearchEngine.cosine(question, other);
        assertThat(near).isGreaterThan(KnowledgeSearchEngine.DEV_MIN_VECTOR_SCORE);
        assertThat(far).isLessThan(0.1);
        assertThat(near).isGreaterThan(far);
        // Japanese: pairs of characters, so the term inside a sentence is close to the term
        assertThat(KnowledgeSearchEngine.cosine(dev.embedQuery("在留カード"), dev.embedQuery("在留カードをなくしました")))
                .isGreaterThan(KnowledgeSearchEngine.DEV_MIN_VECTOR_SCORE);
    }

    @Test
    void textWithoutContentWordsGetsTheConstantVector() {
        float[] none = dev.embedQuery("");
        float expected = (float) (1 / Math.sqrt(768));
        for (float v : none) {
            assertThat(v).isEqualTo(expected);
        }
        // Question words only ("là gì", "thì sao") are no content either
        assertThat(dev.embedQuery("là gì")).isEqualTo(none);
        assertThat(dev.embedQuery("   ")).isEqualTo(none);
    }

    @Test
    void documentsKeepTheirOrderAndTheTitleCounts() {
        List<EmbeddingInput> inputs = List.of(new EmbeddingInput("Ngân hàng", "Mở tài khoản"),
                new EmbeddingInput(null, "Mở tài khoản"), new EmbeddingInput("Rác", null));
        List<float[]> vectors = dev.embedDocuments(inputs);
        assertThat(vectors).hasSize(3);
        assertThat(vectors.get(1)).isEqualTo(dev.embedQuery("Mở tài khoản"));
        assertThat(vectors.get(0)).isNotEqualTo(vectors.get(1));
        assertThat(vectors.get(0)).isEqualTo(dev.embedQuery("Ngân hàng\nMở tài khoản"));
        assertThat(vectors.get(2)).isEqualTo(dev.embedQuery("Rác"));
        assertThat(dev.embedDocuments(List.of())).isEmpty();
    }

    private static double norm(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        return Math.sqrt(sum);
    }
}
