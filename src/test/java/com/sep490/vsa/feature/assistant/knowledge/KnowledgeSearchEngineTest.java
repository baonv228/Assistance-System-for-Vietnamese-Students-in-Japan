package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class KnowledgeSearchEngineTest {

    private static final KnowledgeSearchEngine.Settings SETTINGS = new KnowledgeSearchEngine.Settings(20, 60, 0.7, 0.6);

    private static final String LOST_CARD = "Nếu làm mất thẻ cư trú (在留カード), hãy báo cảnh sát và xin cấp lại tại Cục"
            + " Xuất nhập cảnh trong vòng 14 ngày.";
    private static final String GARBAGE = "Rác cháy được và rác không cháy được đổ vào ngày quy định của khu phố.";

    private static Passage passage(long id, long doc, String type, String title, String heading, String content,
                                   float[] vector) {
        return new Passage(id, doc, type, doc + 100, title, heading, content,
                "GUIDE".equals(type) ? "/guides/" + (doc + 100) : "/qa?tab=faq&id=" + (doc + 100), null, vector);
    }

    /** Six passages, the last one repeating the second; vectors as given (null = none). */
    private static List<Passage> knowledge(float[]... vectors) {
        List<Passage> list = new ArrayList<>(List.of(
                passage(1, 1, "GUIDE", "Thẻ cư trú", "Khi bị mất thẻ", LOST_CARD, null),
                passage(2, 2, "GUIDE", "Phân loại rác", "Ngày đổ", GARBAGE, null),
                passage(3, 3, "GUIDE", "Ngân hàng", "Mở tài khoản",
                        "Mang thẻ cư trú và con dấu đến ngân hàng để mở tài khoản tiết kiệm.", null),
                passage(4, 4, "FAQ", "Gọi số khẩn cấp nào?", "Gọi số khẩn cấp nào?",
                        "Gọi số khẩn cấp nào? Gọi 110 cho cảnh sát, 119 cho cứu hỏa và xe cấp cứu.", null),
                passage(5, 5, "GUIDE", "Thời hạn lưu trú", "Gia hạn",
                        "Người cư ngụ lâu dài nộp đơn gia hạn lưu trú trước ngày hết hạn.", null),
                passage(6, 6, "GUIDE", "Rác (bản sao)", "Ngày đổ", GARBAGE, null)));
        for (int i = 0; i < vectors.length && i < list.size(); i++) {
            list.set(i, list.get(i).withVector(vectors[i]));
        }
        return list;
    }

    private static long top(KnowledgeSearchEngine.Outcome outcome) {
        return outcome.hits().get(0).passage().chunkId();
    }

    private static List<Long> ids(KnowledgeSearchEngine.Outcome outcome) {
        return outcome.hits().stream().map(h -> h.passage().chunkId()).toList();
    }

    @Test
    void questionsWithAndWithoutAccentsFindTheSamePassage() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        for (String query : List.of("Làm mất thẻ cư trú thì sao?", "lam mat the cu tru", "MẤT THẺ CƯ TRÚ")) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(query, (float[]) null, 5, SETTINGS);
            assertThat(top(outcome)).as(query).isEqualTo(1);
            assertThat(outcome.mode()).isEqualTo("KEYWORD");
            assertThat(outcome.confident()).isTrue();
            assertThat(outcome.hits().get(0).cosine()).isNull();
        }
    }

    @Test
    void japaneseTermIsFoundInsideASentence() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        KnowledgeSearchEngine.Outcome outcome = engine.search("在留カードをなくしました", (float[]) null, 5, SETTINGS);
        assertThat(top(outcome)).isEqualTo(1);
        assertThat(engine.search("在留カード", (float[]) null, 5, SETTINGS).confident()).isTrue();
    }

    @Test
    void neighbouringWordsRankAboveTheSameSyllablesApart() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        KnowledgeSearchEngine.Outcome outcome = engine.search("cư trú", (float[]) null, 5, SETTINGS);
        List<Long> order = ids(outcome);
        // 1 and 3 hold "cư trú", 5 holds "cư" and "trú" apart ("cư ngụ", "lưu trú")
        assertThat(order).contains(1L, 3L, 5L);
        assertThat(order.indexOf(5L)).isGreaterThan(order.indexOf(1L)).isGreaterThan(order.indexOf(3L));
        KnowledgeSearchEngine.Hit apart = outcome.hits().get(order.indexOf(5L));
        assertThat(apart.phrase()).isFalse();
        assertThat(apart.coverage()).isEqualTo(1.0);
        assertThat(outcome.hits().get(0).phrase()).isTrue();
    }

    @Test
    void syllablesOfAKnownWordScatteredInAPassageAreNotConfident() {
        // "cư trú" is a word of passage 1 (known); passage 5 holds only "cư ngụ … lưu trú"
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(List.of(knowledge().get(4), knowledge().get(0)),
                null);
        KnowledgeSearchEngine.Outcome outcome = engine.search("cư trú lâu dài", (float[]) null, 5, SETTINGS);
        KnowledgeSearchEngine.Hit apart = outcome.hits().stream().filter(h -> h.passage().chunkId() == 5)
                .findFirst().orElseThrow();
        assertThat(apart.coverage()).isEqualTo(1.0);
        assertThat(apart.phrase()).isFalse();
        // Passage 1 holds the word but not "lâu dài": 2 of 3 words, under its weight
        assertThat(outcome.bestCoverage()).isLessThan(1.0);
    }

    @Test
    void aWordPairNoPassageHoldsAsksForEveryWordOfTheQuestion() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        // "rác ngày" spans two words: no passage holds it, so passage 2 holding "rác" and "ngày" is enough
        KnowledgeSearchEngine.Outcome garbage = engine.search("đổ rác ngày nào", (float[]) null, 5, SETTINGS);
        assertThat(top(garbage)).isEqualTo(2);
        assertThat(garbage.hits().get(0).phrase()).isTrue();
        assertThat(garbage.confident()).isTrue();
        // "giá vàng ngày mai": no passage holds a pair of it nor every word ("ngày" and "gia" of "gia hạn" only)
        KnowledgeSearchEngine.Outcome gold = engine.search("giá vàng ngày mai", (float[]) null, 5, SETTINGS);
        assertThat(gold.hits()).isNotEmpty();
        assertThat(gold.hits()).noneMatch(KnowledgeSearchEngine.Hit::phrase);
        assertThat(gold.bestCoverage()).isZero();
        assertThat(gold.confident()).isFalse();
    }

    @Test
    void identicalPassagesAreIndexedOnceTheLowestDocumentWins() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        assertThat(engine.size()).isEqualTo(5);
        assertThat(engine.duplicates()).isEqualTo(1);
        KnowledgeSearchEngine.Outcome outcome = engine.search("đổ rác", (float[]) null, 5, SETTINGS);
        assertThat(ids(outcome)).containsExactly(2L);
    }

    @Test
    void reciprocalRankFusionAddsBothRanksAndBreaksTiesByKeywordRank() {
        float[] garbage = {1, 0, 0, 0};
        float[] emergency = {0, 0, 0, 1};
        // Only the FAQ entry has a vector: "đổ rác" finds passage 2 by its words and passage 4 by the vector.
        // Passage 2 has no vector, so its keyword rank stands in for the vector rank
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(null, null, null, emergency), "m@4");
        KnowledgeSearchEngine.Outcome outcome = engine.search("đổ rác", emergency, 5, SETTINGS);
        assertThat(outcome.mode()).isEqualTo("HYBRID");
        assertThat(ids(outcome)).containsExactly(2L, 4L);
        KnowledgeSearchEngine.Hit words = outcome.hits().get(0);
        KnowledgeSearchEngine.Hit vector = outcome.hits().get(1);
        assertThat(words.keywordRank()).isEqualTo(1);
        assertThat(words.vectorRank()).isNull();
        assertThat(vector.vectorRank()).isEqualTo(1);
        assertThat(vector.keywordRank()).isNull();
        assertThat(words.score()).isCloseTo(2.0 / 61, within(1e-12));
        assertThat(vector.score()).isCloseTo(1.0 / 61, within(1e-12));
        assertThat(vector.cosine()).isCloseTo(1.0, within(1e-6));
        // The vector alone (cosine 1 ≥ 0.7) makes the answer confident
        assertThat(outcome.confident()).isTrue();

        // Found by both: 1/61 + 1/61, first
        KnowledgeSearchEngine both = KnowledgeSearchEngine.build(knowledge(null, garbage, null, emergency), "m@4");
        KnowledgeSearchEngine.Outcome fused = both.search("đổ rác", garbage, 5, SETTINGS);
        assertThat(fused.hits().get(0).passage().chunkId()).isEqualTo(2);
        assertThat(fused.hits().get(0).score()).isCloseTo(2.0 / 61, within(1e-12));
        assertThat(fused.hits().get(1).score()).isCloseTo(1.0 / 62, within(1e-12));
        assertThat(fused.hits().get(1).cosine()).isCloseTo(0.0, within(1e-6));

        // Without a query vector nothing stands in: keyword ranks only
        KnowledgeSearchEngine.Outcome words2 = engine.search("đổ rác", (float[]) null, 5, SETTINGS);
        assertThat(words2.mode()).isEqualTo("KEYWORD");
        assertThat(words2.hits().get(0).score()).isCloseTo(1.0 / 61, within(1e-12));
    }

    @Test
    void aPassageWaitingForItsVectorIsNotPushedDownByPassagesFoundBothWays() {
        // Passage 1 (the lost card) has no vector yet; the bank passage mentions the card too and has a vector
        // close to the question: before, its two ranks beat the lost card's single keyword rank
        float[] question = {0, 1, 0, 0};
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(
                knowledge(null, new float[]{1, 0, 0, 0}, new float[]{0, 1, 0, 0}, new float[]{0, 0, 0, 1}), "m@4");
        KnowledgeSearchEngine.Outcome outcome = engine.search("mất thẻ cư trú", question, 5, SETTINGS);
        assertThat(outcome.mode()).isEqualTo("HYBRID");
        assertThat(top(outcome)).isEqualTo(1);
        assertThat(outcome.hits().get(0).vectorRank()).isNull();
        assertThat(outcome.confident()).isTrue();
    }

    @Test
    void passagesWithoutVectorsAreStillFoundByTheirWords() {
        float[] garbage = {1, 0, 0, 0};
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(null, garbage), "m@4");
        assertThat(engine.vectorCount()).isEqualTo(1);
        KnowledgeSearchEngine.Outcome outcome = engine.search("mất thẻ cư trú", garbage, 5, SETTINGS);
        assertThat(outcome.mode()).isEqualTo("HYBRID");
        assertThat(top(outcome)).isEqualTo(1);
        assertThat(outcome.hits().get(0).vectorRank()).isNull();
        assertThat(outcome.hits().get(0).cosine()).isNull();
    }

    @Test
    void keywordModeWithoutAQueryVectorOrWithOneOfAnotherLength() {
        float[] garbage = {1, 0, 0, 0};
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(null, garbage), "m@4");
        assertThat(engine.search("đổ rác", (float[]) null, 5, SETTINGS).mode()).isEqualTo("KEYWORD");
        assertThat(engine.search("đổ rác", new float[]{1, 0}, 5, SETTINGS).mode()).isEqualTo("KEYWORD");
        assertThat(engine.search("đổ rác", new float[]{0, 0, 0, 0}, 5, SETTINGS).mode()).isEqualTo("KEYWORD");
    }

    @Test
    void anEmbeddingFailureFallsBackToKeywordsAndAnotherModelIsNotAsked() {
        float[] garbage = {1, 0, 0, 0};
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(null, garbage), "m@4");
        AtomicInteger asked = new AtomicInteger();
        EmbeddingClient busy = new StubEmbeddings("m@4", asked, true);
        KnowledgeSearchEngine.Outcome outcome = engine.search("đổ rác", busy, 5, SETTINGS);
        assertThat(asked).hasValue(1);
        assertThat(outcome.mode()).isEqualTo("KEYWORD");
        assertThat(top(outcome)).isEqualTo(2);

        AtomicInteger other = new AtomicInteger();
        KnowledgeSearchEngine.Outcome otherModel = engine.search("đổ rác", new StubEmbeddings("other@4", other, false),
                5, SETTINGS);
        assertThat(other).hasValue(0);
        assertThat(otherModel.mode()).isEqualTo("KEYWORD");

        AtomicInteger same = new AtomicInteger();
        assertThat(engine.search("đổ rác", new StubEmbeddings("m@4", same, false), 5, SETTINGS).mode())
                .isEqualTo("HYBRID");
        assertThat(same).hasValue(1);
    }

    @Test
    void anEmptyIndexAnswersEmpty() {
        KnowledgeSearchEngine.Outcome outcome = KnowledgeSearchEngine.empty().search("thẻ cư trú", (float[]) null, 5,
                SETTINGS);
        assertThat(outcome.mode()).isEqualTo("EMPTY");
        assertThat(outcome.hits()).isEmpty();
        assertThat(outcome.confident()).isFalse();
        assertThat(KnowledgeSearchEngine.build(List.of(), null).size()).isZero();
    }

    @Test
    void questionsOutsideTheKnowledgeBaseAreNotConfident() {
        List<Chunker.Document> documents = List.of(
                Chunker.guide(new Chunker.Guide(1, "Thẻ cư trú", null, "Khi mới đến", "Thủ tục", null,
                        List.of(new Chunker.Section("Khi bị mất thẻ", LOST_CARD)), List.of())),
                Chunker.guide(new Chunker.Guide(2, "Phân loại rác", null, "Khi mới đến", "Sinh hoạt", null,
                        List.of(new Chunker.Section("Ngày đổ", GARBAGE)), List.of())),
                Chunker.faq(new Chunker.Faq(9, "Gọi số khẩn cấp nào?", "Gọi 110 cho cảnh sát, 119 cho cấp cứu.",
                        List.of())));
        DevEmbeddingClient dev = new DevEmbeddingClient();
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.index(documents, dev);
        KnowledgeSearchEngine.Settings settings = KnowledgeSearchEngine.Settings.defaultsFor(dev.model());
        for (String query : List.of("cách nấu phở", "viết code Java", "giá vàng hôm nay")) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(query, dev, 5, settings);
            assertThat(outcome.mode()).isEqualTo("HYBRID");
            assertThat(outcome.confident()).as(query).isFalse();
        }
        for (String query : List.of("mất thẻ cư trú", "gọi cấp cứu số mấy", "đổ rác ngày nào")) {
            assertThat(engine.search(query, dev, 5, settings).confident()).as(query).isTrue();
        }
    }

    @Test
    void aWordTypedWithAccentsIsNotTheSameLettersWithOtherAccents() {
        List<Passage> list = new ArrayList<>(knowledge());
        list.add(passage(7, 7, "FAQ", "Mua SIM ở đâu?", "Mua SIM ở đâu?",
                "Mua SIM ở cửa hàng điện thoại hoặc qua mạng.", null));
        list.add(passage(8, 8, "GUIDE", "Lãnh sự quán", "Liên hệ", "Lãnh sự quán Việt Nam tại Osaka.", null));
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(list, null);
        // "mưa" (rain) is not "mua" (buy), "lạnh" (cold) not "Lãnh sự quán", "đau" not "đâu"
        for (String query : List.of("mưa", "trời lạnh quá", "đau bụng")) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(query, (float[]) null, 5, SETTINGS);
            assertThat(outcome.confident()).as(query).isFalse();
            assertThat(outcome.bestCoverage()).as(query).isLessThan(0.6);
        }
        // Typed with the right accents, or without any (any accents match then)
        for (String query : List.of("mua SIM", "mua sim o dau", "Mua SIM ở đâu?", "lãnh sự quán")) {
            KnowledgeSearchEngine.Outcome outcome = engine.search(query, (float[]) null, 5, SETTINGS);
            assertThat(outcome.confident()).as(query).isTrue();
        }
        assertThat(top(engine.search("mua", (float[]) null, 5, SETTINGS))).isEqualTo(7);
        // hóa = hoá: the tone mark's place does not count
        assertThat(KnowledgeText.accentKey("hóa")).isEqualTo(KnowledgeText.accentKey("hoá"));
    }

    @Test
    void aOneWordQuestionIsConfidentOnlyWhenAPassageIsAboutIt() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        // "rác" is the subject of passage 2 (title); "khu" is only a word of its text ("khu phố")
        assertThat(engine.search("rác", (float[]) null, 5, SETTINGS).confident()).isTrue();
        assertThat(engine.search("Rác", (float[]) null, 5, SETTINGS).confident()).isTrue();
        KnowledgeSearchEngine.Outcome inText = engine.search("khu", (float[]) null, 5, SETTINGS);
        assertThat(inText.hits()).isNotEmpty();
        assertThat(inText.confident()).isFalse();
        // "thẻ" is a word of a subject through its accents ("the" without them is a question word: "thế")
        assertThat(engine.search("thẻ", (float[]) null, 5, SETTINGS).confident()).isTrue();
        assertThat(engine.search("the", (float[]) null, 5, SETTINGS).confident()).isFalse();
    }

    @Test
    void aCloseQuestionIsPlausibleButNotConfident() {
        float[] passport = {1, 0, 0, 0};
        float[] other = {0, 0, 1, 0};
        List<Passage> list = new ArrayList<>(knowledge(other, other, other, other, other, other));
        list.add(passage(7, 7, "GUIDE", "Hộ chiếu", "Khi bị mất",
                "Khi mất hộ chiếu hãy báo cảnh sát rồi đến Đại sứ quán.", passport));
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(list, "m@4");
        // Half the question's words ("visa" and "ga" are in no passage): coverage between 0.4 and 0.6
        String question = "mất hộ chiếu visa ở ga";
        KnowledgeSearchEngine.Outcome close = engine.search(question, unit(0.67), 5, SETTINGS);
        assertThat(top(close)).isEqualTo(7);
        assertThat(close.bestCoverage()).isBetween(0.4, 0.6);
        assertThat(close.confident()).isFalse();
        assertThat(close.plausible()).isTrue();
        // Too far: neither
        KnowledgeSearchEngine.Outcome far = engine.search(question, unit(0.5), 5, SETTINGS);
        assertThat(far.confident()).isFalse();
        assertThat(far.plausible()).isFalse();
        // Near enough: confident, so plausible too
        KnowledgeSearchEngine.Outcome near = engine.search(question, unit(0.75), 5, SETTINGS);
        assertThat(near.confident()).isTrue();
        assertThat(near.plausible()).isTrue();
        // Without the vector search there is no plausible band
        assertThat(engine.search(question, (float[]) null, 5, SETTINGS).plausible()).isFalse();
    }

    /** A unit vector whose cosine with {1, 0, 0, 0} is {@code cos} and with {0, 0, 1, 0} is 0. */
    private static float[] unit(double cos) {
        return new float[]{(float) cos, (float) Math.sqrt(1 - cos * cos), 0, 0};
    }

    @Test
    void slangAndEnglishWordsAreSearchedWithTheKnowledgeBaseWords() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        assertThat(engine.withAliases("garbage day")).isEqualTo("rác day");
        KnowledgeSearchEngine.Outcome garbage = engine.search("garbage", (float[]) null, 5, SETTINGS);
        assertThat(top(garbage)).isEqualTo(2);
        assertThat(garbage.confident()).isTrue();
        assertThat(top(engine.search("zairyu card", (float[]) null, 5, SETTINGS))).isEqualTo(1);
        assertThat(engine.search("bank", (float[]) null, 5, SETTINGS).confident()).isTrue();
        // A word the knowledge base holds itself is searched as typed
        List<Passage> list = new ArrayList<>(knowledge());
        list.add(passage(7, 7, "GUIDE", "Làm baito", "Tìm việc", "Tìm baito ở konbini gần nhà.", null));
        assertThat(KnowledgeSearchEngine.build(list, null).withAliases("baito ở đâu")).isEqualTo("baito ở đâu");
        assertThat(engine.withAliases("baito ở đâu")).isEqualTo("làm thêm ở đâu");
    }

    @Test
    void thresholdsDependOnTheEmbeddingModel() {
        assertThat(KnowledgeSearchEngine.Settings.defaultsFor("dev-hash@768").minVectorScore())
                .isEqualTo(KnowledgeSearchEngine.DEV_MIN_VECTOR_SCORE);
        assertThat(KnowledgeSearchEngine.Settings.defaultsFor(null).minVectorScore())
                .isEqualTo(KnowledgeSearchEngine.DEV_MIN_VECTOR_SCORE);
        assertThat(KnowledgeSearchEngine.Settings.defaultsFor("gemini-embedding-001@768").minVectorScore())
                .isEqualTo(KnowledgeSearchEngine.GEMINI_MIN_VECTOR_SCORE);
        assertThat(KnowledgeSearchEngine.Settings.defaultsFor("gemini-embedding-001@768").minKeywordCoverage())
                .isEqualTo(0.6);
    }

    @Test
    void topKLimitsTheHits() {
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(), null);
        assertThat(engine.search("thẻ cư trú ngân hàng rác", (float[]) null, 2, SETTINGS).hits()).hasSize(2);
        assertThat(engine.search("thẻ cư trú ngân hàng rác", (float[]) null, 0, SETTINGS).hits()).hasSize(1);
    }

    /** What HybridRetriever does with passages whose source is no longer shown: search without a limit, then narrow. */
    @Test
    void narrowingKeepsTheOrderTakesTheTopKOfWhatIsLeftAndWorksOutConfidentAgain() {
        float[] garbage = {1, 0, 0, 0};
        float[] emergency = {0, 0, 0, 1};
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(knowledge(null, garbage, null, emergency), "m@4");
        for (String query : List.of("thẻ cư trú ngân hàng rác", "mất thẻ cư trú", "đổ rác")) {
            for (int k : List.of(1, 2, 5)) {
                // Keeping everything = the search for k itself
                KnowledgeSearchEngine.Outcome limited = engine.search(query, garbage, k, SETTINGS);
                KnowledgeSearchEngine.Outcome narrowed = KnowledgeSearchEngine.narrow(
                        engine.search(query, garbage, Integer.MAX_VALUE, SETTINGS), hit -> true, k, SETTINGS);
                assertThat(narrowed).as(query + " " + k).isEqualTo(limited);
            }
        }

        // "mất thẻ cư trú": passage 1 answers; without it the next ones move up and nothing covers the question
        KnowledgeSearchEngine.Outcome all = engine.search("mất thẻ cư trú", (float[]) null, Integer.MAX_VALUE,
                SETTINGS);
        assertThat(all.confident()).isTrue();
        assertThat(ids(all)).startsWith(1L).contains(3L);
        KnowledgeSearchEngine.Outcome without = KnowledgeSearchEngine.narrow(all,
                hit -> hit.passage().chunkId() != 1, 2, SETTINGS);
        assertThat(ids(without)).hasSize(2).doesNotContain(1L)
                .containsExactlyElementsOf(ids(all).stream().filter(id -> id != 1).limit(2).toList());
        assertThat(without.mode()).isEqualTo("KEYWORD");
        assertThat(without.confident()).isFalse();
        assertThat(without.bestCoverage()).isLessThan(all.bestCoverage());

        // A vector hit left out: its cosine no longer makes the answer confident; the mode stays HYBRID
        KnowledgeSearchEngine.Outcome byVector = engine.search("đổ rác", emergency, Integer.MAX_VALUE, SETTINGS);
        assertThat(byVector.confident()).isTrue();
        KnowledgeSearchEngine.Outcome noVectorHit = KnowledgeSearchEngine.narrow(byVector,
                hit -> hit.passage().chunkId() != 4, 5, SETTINGS);
        assertThat(noVectorHit.mode()).isEqualTo("HYBRID");
        assertThat(noVectorHit.bestCosine()).isLessThan(0.7);
        assertThat(ids(noVectorHit)).doesNotContain(4L);

        // Nothing left: no hits, not confident
        KnowledgeSearchEngine.Outcome none = KnowledgeSearchEngine.narrow(all, hit -> false, 5, SETTINGS);
        assertThat(none.hits()).isEmpty();
        assertThat(none.confident()).isFalse();
        assertThat(none.bestCoverage()).isZero();
        // An empty index stays EMPTY
        KnowledgeSearchEngine.Outcome empty = KnowledgeSearchEngine.empty().search("x", (float[]) null, 5, SETTINGS);
        assertThat(KnowledgeSearchEngine.narrow(empty, hit -> false, 5, SETTINGS).mode()).isEqualTo("EMPTY");
    }

    private record StubEmbeddings(String model, AtomicInteger asked, boolean busy) implements EmbeddingClient {

        @Override
        public boolean aiEnabled() {
            return true;
        }

        @Override
        public int dimensions() {
            return 4;
        }

        @Override
        public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public float[] embedQuery(String text) {
            asked.incrementAndGet();
            if (busy) {
                throw new LlmException(LlmException.Kind.BUSY, "busy");
            }
            return new float[]{1, 0, 0, 0};
        }
    }
}
