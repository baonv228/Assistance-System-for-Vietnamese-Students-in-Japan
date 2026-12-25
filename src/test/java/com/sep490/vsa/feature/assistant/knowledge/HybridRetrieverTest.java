package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The retrieval's check of its candidates' sources ({@link HybridRetriever}): passages of a guide, FAQ entry or
 * document no longer shown are left out at once, the top K is taken from the rest, {@code confident} follows what is
 * left, and the index is asked for one run per index built. The database is a mock (the flow against MySQL is in
 * {@code KnowledgeIndexFlowTest}).
 */
class HybridRetrieverTest {

    private static final String LOST = "Nếu làm mất thẻ cư trú, hãy báo cảnh sát và xin cấp lại trong 14 ngày.";

    private final KnowledgeIndexService index = mock(KnowledgeIndexService.class);
    private final KnowledgeRepository repository = mock(KnowledgeRepository.class);
    private final HybridRetriever retriever = new HybridRetriever(index, repository, new DevEmbeddingClient(16), 20,
            60, "", 0.6);

    private static Passage passage(long chunkId, long documentId, String type, Long sourceId, String title,
                                   String content) {
        return new Passage(chunkId, documentId, type, sourceId, title, null, content, null, null, null);
    }

    /** Guides 101, 102, 105, FAQ entry 103 and document 40; all but 105 hold "cư trú". */
    private static KnowledgeSearchEngine engine() {
        return KnowledgeSearchEngine.build(List.of(
                passage(1, 1, "GUIDE", 101L, "Thẻ cư trú", LOST),
                passage(2, 2, "GUIDE", 102L, "Ngân hàng", "Mang thẻ cư trú và con dấu đến ngân hàng để mở tài khoản."),
                passage(3, 3, "FAQ", 103L, "Làm mất thẻ cư trú?", "Làm mất thẻ cư trú thì báo cảnh sát trước tiên."),
                passage(4, 40, "MANUAL", null, "Ghi chú", "Thẻ cư trú bị mất: báo cho phường biết."),
                passage(5, 5, "GUIDE", 105L, "Rác", "Rác cháy được đổ vào thứ Hai và thứ Năm.")), null);
    }

    private static Set<String> allBut(String... gone) {
        Set<String> shown = new HashSet<>(Set.of("GUIDE:101", "GUIDE:102", "GUIDE:105", "FAQ:103", "MANUAL:40"));
        List.of(gone).forEach(shown::remove);
        return shown;
    }

    private static List<Long> ids(RetrievalResult result) {
        return result.chunks().stream().map(RetrievedChunk::chunkId).toList();
    }

    @Test
    @SuppressWarnings("unchecked")
    void passagesOfSourcesNoLongerShownAreLeftOutAndTheTopKIsTakenFromTheRest() {
        KnowledgeSearchEngine engine = engine();
        when(index.engine()).thenReturn(engine);
        List<Long> before = engine.search("mất thẻ cư trú", (float[]) null, 5, retriever.settings(engine)).hits()
                .stream().map(h -> h.passage().chunkId()).toList();
        assertThat(before).contains(1L, 2L, 3L, 4L);
        // One of the two left out is in the top 2: cutting first and filtering after would return fewer than 2
        assertThat(before.subList(0, 2)).containsAnyOf(1L, 4L);

        // Guide 101 unpublished and document 40 hidden since the index was built
        when(repository.stillShown(any(), any(), any())).thenReturn(allBut("GUIDE:101", "MANUAL:40"));
        RetrievalResult result = retriever.retrieve("mất thẻ cư trú", 2);
        assertThat(ids(result)).hasSize(2).doesNotContain(1L, 4L).contains(3L)
                .containsExactlyElementsOf(before.stream().filter(id -> id != 1 && id != 4).limit(2).toList());
        assertThat(result.confident()).isTrue();
        assertThat(result.mode()).isEqualTo("KEYWORD");

        // One query for every candidate: guides and FAQ entries by source id, documents by kb_documents id
        ArgumentCaptor<Collection<Long>> guides = ArgumentCaptor.forClass(Collection.class);
        ArgumentCaptor<Collection<Long>> faqs = ArgumentCaptor.forClass(Collection.class);
        ArgumentCaptor<Collection<Long>> manuals = ArgumentCaptor.forClass(Collection.class);
        verify(repository).stillShown(guides.capture(), faqs.capture(), manuals.capture());
        assertThat(guides.getValue()).containsExactlyInAnyOrder(101L, 102L);
        assertThat(faqs.getValue()).containsExactly(103L);
        assertThat(manuals.getValue()).containsExactly(40L);
        // ... and the index is asked for a run, once for this index
        verify(index, times(1)).requestSync();
        retriever.retrieve("mất thẻ cư trú", 5);
        retriever.search("làm mất thẻ cư trú", 5);
        verify(index, times(1)).requestSync();
        // A new index still holding it (the run read the sources first): asked once more
        when(index.engine()).thenReturn(engine());
        retriever.retrieve("mất thẻ cư trú", 5);
        verify(index, times(2)).requestSync();
    }

    @Test
    void theWordsOfTheLeftOutPassageNoLongerMakeTheAnswerConfident() {
        KnowledgeSearchEngine engine = engine();
        when(index.engine()).thenReturn(engine);
        when(repository.stillShown(any(), any(), any())).thenReturn(allBut());
        assertThat(retriever.retrieve("ngân hàng con dấu", 5).confident()).isTrue();

        when(repository.stillShown(any(), any(), any())).thenReturn(allBut("GUIDE:102"));
        RetrievalResult result = retriever.retrieve("ngân hàng con dấu", 5);
        assertThat(ids(result)).doesNotContain(2L);
        assertThat(result.confident()).isFalse();
        KnowledgeSearchEngine.Outcome outcome = retriever.search("ngân hàng con dấu", 5);
        assertThat(outcome.bestCoverage()).isLessThan(0.6);

        // Nothing left at all: no passage, not confident
        when(repository.stillShown(any(), any(), any())).thenReturn(Set.of());
        RetrievalResult none = retriever.retrieve("thẻ cư trú", 5);
        assertThat(none.chunks()).isEmpty();
        assertThat(none.confident()).isFalse();
    }

    @Test
    void everySourceStillShownGivesTheSearchAsItWasAndAsksForNoRun() {
        KnowledgeSearchEngine engine = engine();
        when(index.engine()).thenReturn(engine);
        when(repository.stillShown(any(), any(), any())).thenReturn(allBut());
        for (String query : List.of("mất thẻ cư trú", "ngân hàng", "đổ rác thứ Hai", "giá vàng hôm nay")) {
            for (int k : List.of(1, 3, 5)) {
                KnowledgeSearchEngine.Outcome expected = engine.search(query, (float[]) null, k,
                        retriever.settings(engine));
                assertThat(retriever.search(query, k)).as(query + " " + k).isEqualTo(expected);
            }
        }
        verify(index, never()).requestSync();
    }

    @Test
    void whenTheCheckFailsTheHitsAreKept() {
        KnowledgeSearchEngine engine = engine();
        when(index.engine()).thenReturn(engine);
        when(repository.stillShown(any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("Communications link failure"));
        KnowledgeSearchEngine.Outcome expected = engine.search("mất thẻ cư trú", (float[]) null, 5,
                retriever.settings(engine));
        assertThat(retriever.search("mất thẻ cư trú", 5)).isEqualTo(expected);
        verify(index, never()).requestSync();
    }

    @Test
    void anEmptyIndexOrNoHitAsksTheDatabaseNothing() {
        when(index.engine()).thenReturn(KnowledgeSearchEngine.empty());
        RetrievalResult empty = retriever.retrieve("thẻ cư trú", 5);
        assertThat(empty.mode()).isEqualTo("EMPTY");
        assertThat(empty.chunks()).isEmpty();
        // Not filled since the start: nothing found says nothing yet
        when(index.starting()).thenReturn(true);
        assertThat(retriever.retrieve("thẻ cư trú", 5).mode()).isEqualTo(Retriever.STARTING);
        when(index.starting()).thenReturn(false);
        when(index.engine()).thenReturn(engine());
        assertThat(retriever.retrieve("zzzz qqqq", 5).chunks()).isEmpty();
        verifyNoInteractions(repository);
        verify(index, never()).requestSync();
    }

    @Test
    void theSourceKeyOfAPassage() {
        assertThat(HybridRetriever.sourceKey(passage(1, 7, "GUIDE", 12L, "t", "c"))).isEqualTo("GUIDE:12");
        assertThat(HybridRetriever.sourceKey(passage(1, 7, "FAQ", 3L, "t", "c"))).isEqualTo("FAQ:3");
        assertThat(HybridRetriever.sourceKey(passage(1, 40, "MANUAL", null, "t", "c"))).isEqualTo("MANUAL:40");
    }
}
