package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.ByteBuffersDirectory;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The knowledge base's search, in memory and without Spring (the evaluation builds it from a snapshot):
 * <ul>
 *   <li>keyword search: Lucene BM25 over the folded words of {@link KnowledgeText#tokens} in two fields, title +
 *       heading ({@code kwt}, weighed 1.5) and content ({@code kwc}); the query = every content word of the question
 *       (question words of {@link KnowledgeText#COMMON} and one-letter words left out) as SHOULD terms, plus every pair
 *       of neighbouring words holding one of them as a SHOULD phrase (weighed 2 in content, 3 in titles), because a
 *       Vietnamese word is two or three syllables ("thẻ cư trú");</li>
 *   <li>vector search: Lucene HNSW over the passages' embeddings ({@link KnnFloatVectorField}, cosine);</li>
 *   <li>both lists ({@link Settings#candidates()} hits each) fused by Reciprocal Rank Fusion: score = Σ 1 / (k + rank),
 *       ties to the better keyword rank.</li>
 * </ul>
 * {@code confident} (= worth answering from) when the best cosine similarity of the hits returned reaches
 * {@link Settings#minVectorScore()} or the best keyword coverage reaches {@link Settings#minKeywordCoverage()}: the
 * share of the question's content words a passage holds (title, heading and content), each word weighed by its rarity
 * in the knowledge base (BM25's idf), so "thẻ cư trú" counts more than "Nhật". A word typed with Vietnamese accents
 * counts only with the same accents ({@link KnowledgeText#terms}: "mưa" is not "mua", "lạnh" not "lãnh"; "đau", "thẻ",
 * "nhà" typed with accents are words of the subject, not "đâu", "thế", "nha"). A question of one such word ("rác",
 * "visa") counts only for passages whose title or heading holds it: a word that only turns up in the text ("biển" of
 * "biển hiệu", "trời" of "trời tối") says nothing about what the passage is about. {@code plausible} (= worth asking
 * the model, which may still find no answer) when confident, or when the best cosine is at most
 * {@value #PLAUSIBLE_MARGIN} under the threshold and a passage holds at least {@value #PLAUSIBLE_COVERAGE} of the
 * question's content words ("mất visa thì cần làm gì": the passages about a lost passport and a lost residence card).
 * Words of {@link QueryAliases} the knowledge base does not hold are searched as its own word ("baito" → "làm thêm").
 * <p>
 * Passages with the same normalised content are indexed once (the lowest document id, then chunk id, wins): guides
 * 34/44 of the live site repeat each other. A passage without a vector (or with one of another length) is found by
 * its words only. An engine never changes: {@code KnowledgeIndexService} builds a new one and swaps the reference,
 * searches in flight finish on the old one ({@link IndexSearcher} is thread-safe).
 */
public final class KnowledgeSearchEngine {

    /** Defaults of the confidence thresholds (see {@link Settings#defaultsFor}). */
    public static final double GEMINI_MIN_VECTOR_SCORE = 0.70;
    /** 0.30: best trade-off of the offline evaluation (docs/assistant/evaluation.md, 08/12/2026). */
    public static final double DEV_MIN_VECTOR_SCORE = 0.30;
    public static final double MIN_KEYWORD_COVERAGE = 0.60;
    /** How far under {@code minVectorScore} the best cosine may be for a {@code plausible} search. */
    public static final double PLAUSIBLE_MARGIN = 0.06;
    /** Share of the question's content words a passage must hold for a {@code plausible} search. */
    public static final double PLAUSIBLE_COVERAGE = 0.4;
    public static final int CANDIDATES = 20;
    public static final int RRF_K = 60;
    /** Words of a question read at most (a question is ≤ 500 characters). */
    static final int MAX_QUERY_TOKENS = 64;
    /** Passages embedded per request, as Gemini's batchEmbedContents allows. */
    public static final int EMBED_BATCH = 50;

    private static final String FIELD_TITLE = "kwt";
    private static final String FIELD_CONTENT = "kwc";
    /** Title, heading and content with their Vietnamese accents ({@link KnowledgeText#accentedTokens}). */
    private static final String FIELD_ACCENTED = "kwa";
    private static final String FIELD_VECTOR = "vec";
    private static final String FIELD_ID = "pid";
    /** Indexed between the title and the content so no phrase spans both (no query word is ever "|"). */
    private static final String SEPARATOR = "|";

    /**
     * @param candidates         hits of each search (keyword, vector) before fusion
     * @param rrfK               the k of Reciprocal Rank Fusion
     * @param minVectorScore     cosine similarity from which the best hit counts as an answer
     * @param minKeywordCoverage weighted share of the question's words from which the best hit counts as an answer
     */
    public record Settings(int candidates, int rrfK, double minVectorScore, double minKeywordCoverage) {

        public Settings {
            candidates = Math.max(1, Math.min(candidates, 200));
            rrfK = Math.max(1, rrfK);
        }

        /**
         * The defaults for an embedding model: the offline hash vectors ("dev-hash@…") are far less similar than
         * Gemini's, which put any two Vietnamese texts about life in Japan above 0.5.
         */
        public static Settings defaultsFor(String embeddingModel) {
            boolean dev = embeddingModel == null || embeddingModel.startsWith("dev-hash");
            return new Settings(CANDIDATES, RRF_K, dev ? DEV_MIN_VECTOR_SCORE : GEMINI_MIN_VECTOR_SCORE,
                    MIN_KEYWORD_COVERAGE);
        }
    }

    /**
     * One passage found. {@code score} = its fused score; ranks from 1, null when that search did not find it;
     * {@code cosine} null when the vector search did not run or the passage has no vector; {@code coverage} = the
     * weighted share of the question's content words it holds; {@code phrase} = it holds one of the question's pairs
     * of neighbouring content words that the knowledge base knows (some passage holds it), or, when the knowledge base
     * knows none of them, every content word (true when the question has no such pair): without that, its coverage
     * does not count towards {@code confident}.
     */
    public record Hit(Passage passage, double score, Integer vectorRank, Integer keywordRank, Double cosine,
                      double coverage, boolean phrase) {
    }

    /**
     * mode = HYBRID (both searches ran), KEYWORD (words only) or EMPTY (nothing indexed); {@code plausible}: see the
     * class comment (always true when {@code confident}).
     */
    public record Outcome(List<Hit> hits, boolean confident, boolean plausible, String mode, double bestCosine,
                          double bestCoverage) {
    }

    /**
     * What the coverage reads of a passage: folded words and pairs of title, heading and content ({@code words}),
     * {@link KnowledgeText#accentKeys} of the same text ({@code accents}), and both for the title and heading alone.
     */
    private record Words(Set<String> words, Set<String> accents, Set<String> topic, Set<String> topicAccents) {
        static final Words NONE = new Words(Set.of(), Set.of(), Set.of(), Set.of());
    }

    private final List<Passage> passages;
    private final List<Words> words;
    private final Map<String, Integer> documentFrequency;
    private final Map<String, Integer> accentFrequency;
    private final IndexSearcher searcher;
    private final String vectorModel;
    private final int dimensions;
    private final int vectorCount;
    private final int duplicates;

    private KnowledgeSearchEngine(List<Passage> passages, List<Words> words, Map<String, Integer> documentFrequency,
                                  Map<String, Integer> accentFrequency, IndexSearcher searcher, String vectorModel,
                                  int dimensions, int vectorCount, int duplicates) {
        this.passages = passages;
        this.words = words;
        this.documentFrequency = documentFrequency;
        this.accentFrequency = accentFrequency;
        this.searcher = searcher;
        this.vectorModel = vectorModel;
        this.dimensions = dimensions;
        this.vectorCount = vectorCount;
        this.duplicates = duplicates;
    }

    /** An engine holding nothing (mode EMPTY). */
    public static KnowledgeSearchEngine empty() {
        return new KnowledgeSearchEngine(List.of(), List.of(), Map.of(), Map.of(), null, null, 0, 0, 0);
    }

    /**
     * Indexes the passages. {@code vectorModel} names the model of their vectors (all of the same model; the caller
     * leaves out vectors of another one), null when none has a vector.
     */
    public static KnowledgeSearchEngine build(List<Passage> input, String vectorModel) {
        List<Passage> sorted = new ArrayList<>(input);
        sorted.sort(Comparator.comparingLong(Passage::documentId).thenComparingLong(Passage::chunkId));
        List<Passage> kept = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int dims = 0;
        for (Passage passage : sorted) {
            if (passage.content() == null || passage.content().isBlank()
                    || !seen.add(KnowledgeText.dedupeKey(passage.content()))) {
                continue;
            }
            float[] vector = passage.vector();
            if (usable(vector, dims)) {
                dims = vector.length;
            } else if (vector != null) {
                passage = passage.withVector(null);
            }
            kept.add(passage);
        }
        if (kept.isEmpty()) {
            return empty();
        }
        int duplicates = input.size() - kept.size();
        List<Words> words = new ArrayList<>(kept.size());
        Map<String, Integer> df = new HashMap<>();
        Map<String, Integer> accentDf = new HashMap<>();
        int vectors = 0;
        ByteBuffersDirectory directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(new SpaceAnalyzer()))) {
            for (int i = 0; i < kept.size(); i++) {
                Passage passage = kept.get(i);
                List<String> titleWords = KnowledgeText.tokens(passage.title());
                List<String> headingWords = KnowledgeText.tokens(passage.heading());
                List<String> contentWords = KnowledgeText.tokens(passage.content());
                Set<String> all = new HashSet<>(titleWords);
                all.addAll(headingWords);
                all.addAll(contentWords);
                addPairs(titleWords, all);
                addPairs(headingWords, all);
                addPairs(contentWords, all);
                // Title field = the passage's own heading (the document title when it has none); the document title
                // goes with the content: shared by every passage of a guide, in the short title field it made all of
                // them outrank the one passage that answers ("về nước" of one title beat "Nenkin" of another)
                List<String> headField = headingWords.isEmpty() ? titleWords : headingWords;
                List<String> bodyField = new ArrayList<>(titleWords);
                bodyField.add(SEPARATOR);
                bodyField.addAll(contentWords);
                Set<String> topic = new HashSet<>(titleWords);
                topic.addAll(headingWords);
                Set<String> topicAccents = KnowledgeText.accentKeys(passage.title());
                topicAccents.addAll(KnowledgeText.accentKeys(passage.heading()));
                Set<String> accents = new HashSet<>(topicAccents);
                accents.addAll(KnowledgeText.accentKeys(passage.content()));
                words.add(new Words(all, accents, topic, topicAccents));
                all.forEach(word -> df.merge(word, 1, Integer::sum));
                accents.forEach(word -> accentDf.merge(word, 1, Integer::sum));

                org.apache.lucene.document.Document doc = new org.apache.lucene.document.Document();
                doc.add(new StoredField(FIELD_ID, i));
                doc.add(new TextField(FIELD_TITLE, String.join(" ", headField), Field.Store.NO));
                doc.add(new TextField(FIELD_CONTENT, String.join(" ", bodyField), Field.Store.NO));
                List<String> accented = KnowledgeText.accentedTokens(passage.title());
                accented.add(SEPARATOR);
                accented.addAll(KnowledgeText.accentedTokens(passage.heading()));
                accented.add(SEPARATOR);
                accented.addAll(KnowledgeText.accentedTokens(passage.content()));
                doc.add(new TextField(FIELD_ACCENTED, String.join(" ", accented), Field.Store.NO));
                if (passage.vector() != null) {
                    doc.add(new KnnFloatVectorField(FIELD_VECTOR, passage.vector(), VectorSimilarityFunction.COSINE));
                    vectors++;
                }
                writer.addDocument(doc);
            }
            writer.commit();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the knowledge index", e);
        }
        try {
            IndexSearcher searcher = new IndexSearcher(DirectoryReader.open(directory));
            return new KnowledgeSearchEngine(List.copyOf(kept), List.copyOf(words), Map.copyOf(df),
                    Map.copyOf(accentDf), searcher, vectors > 0 ? vectorModel : null, vectors > 0 ? dims : 0, vectors,
                    duplicates);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not open the knowledge index", e);
        }
    }

    /**
     * For the evaluation: the documents' passages (document ids 1, 2, … in list order, chunk ids in order) embedded in
     * batches of {@link #EMBED_BATCH} and indexed. Without {@code embeddings}, or when it fails, the passages are
     * indexed without vectors.
     */
    public static KnowledgeSearchEngine index(List<Chunker.Document> documents, EmbeddingClient embeddings) {
        List<Passage> passages = new ArrayList<>();
        long documentId = 0;
        long chunkId = 0;
        for (Chunker.Document document : documents) {
            documentId++;
            for (Chunker.Chunk chunk : document.chunks()) {
                passages.add(new Passage(++chunkId, documentId, document.sourceType(), document.sourceId(),
                        document.title(), chunk.heading(), chunk.content(), document.link(), document.sourceUrl(),
                        null));
            }
        }
        if (embeddings == null) {
            return build(passages, null);
        }
        try {
            List<Passage> embedded = new ArrayList<>(passages.size());
            for (int from = 0; from < passages.size(); from += EMBED_BATCH) {
                List<Passage> batch = passages.subList(from, Math.min(passages.size(), from + EMBED_BATCH));
                List<EmbeddingClient.EmbeddingInput> inputs = batch.stream()
                        .map(p -> new EmbeddingClient.EmbeddingInput(p.embeddingTitle(), p.content())).toList();
                List<float[]> vectors = embeddings.embedDocuments(inputs);
                for (int i = 0; i < batch.size(); i++) {
                    embedded.add(batch.get(i).withVector(i < vectors.size() ? vectors.get(i) : null));
                }
            }
            return build(embedded, embeddings.model());
        } catch (LlmException e) {
            return build(passages, null);
        }
    }

    /**
     * Searches with the question's own embedding: asked from {@code embeddings} only when this engine holds vectors of
     * its model; a failure (busy, no key) falls back to the keyword search.
     */
    public Outcome search(String query, EmbeddingClient embeddings, int topK, Settings settings) {
        String text = withAliases(query);
        float[] vector = null;
        if (embeddings != null && acceptsQueryVectorsOf(embeddings.model()) && text != null && !text.isBlank()) {
            try {
                vector = embeddings.embedQuery(text);
            } catch (LlmException e) {
                vector = null;
            }
        }
        return search(text, vector, topK, settings);
    }

    /** The question with the {@link QueryAliases} this knowledge base does not hold replaced by its own words. */
    public String withAliases(String query) {
        return passages.isEmpty() ? query : QueryAliases.rewrite(query, this::holds);
    }

    /** True when some passage holds every word of the text and, for two words or more, each pair of neighbours. */
    private boolean holds(String text) {
        List<String> tokens = KnowledgeText.tokens(text);
        if (tokens.isEmpty() || !tokens.stream().allMatch(documentFrequency::containsKey)) {
            return false;
        }
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (!documentFrequency.containsKey(tokens.get(i) + ' ' + tokens.get(i + 1))) {
                return false;
            }
        }
        return true;
    }

    /** True when a question embedded by this model can be compared with the passages' vectors. */
    public boolean acceptsQueryVectorsOf(String model) {
        return vectorCount > 0 && vectorModel != null && vectorModel.equals(model);
    }

    /** The search itself; {@code queryVector} null (or of another length) = keyword search only. */
    public Outcome search(String query, float[] queryVector, int topK, Settings settings) {
        if (passages.isEmpty()) {
            return new Outcome(List.of(), false, false, "EMPTY", 0, 0);
        }
        int limit = Math.max(1, topK);
        query = withAliases(query);
        List<KnowledgeText.Term> typed = KnowledgeText.terms(query);
        if (typed.size() > MAX_QUERY_TOKENS) {
            typed = typed.subList(0, MAX_QUERY_TOKENS);
        }
        List<String> tokens = typed.stream().map(KnowledgeText.Term::folded).toList();
        // The question's words of the subject, once each by their letters, as first typed ("kết quả … tối qua"
        // weighs "qua" once): typed with accents, a passage holds the word only with them ("mưa" is not "mua")
        Set<KnowledgeText.Term> contentTerms = new LinkedHashSet<>();
        Set<String> terms = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        for (KnowledgeText.Term term : typed) {
            if (term.content() && seen.add(term.folded())) {
                contentTerms.add(new KnowledgeText.Term(term.folded(), term.accent(), true));
                if (KnowledgeText.meaningful(term.folded())) {
                    terms.add(term.folded());
                }
            }
        }
        boolean vectorSearch = queryVector != null && vectorCount > 0 && queryVector.length == dimensions
                && usable(queryVector, dimensions);

        Map<Integer, int[]> ranks = new LinkedHashMap<>(); // pid → {keywordRank, vectorRank}, 0 = not found
        Map<Integer, Double> cosines = new HashMap<>();
        try {
            Query keyword = keywordQuery(tokens, terms, query);
            if (keyword != null) {
                ScoreDoc[] docs = searcher.search(keyword, settings.candidates()).scoreDocs;
                for (int r = 0; r < docs.length; r++) {
                    ranks.computeIfAbsent(pid(docs[r].doc), k -> new int[2])[0] = r + 1;
                }
            }
            if (vectorSearch) {
                TopDocs top = searcher.search(new KnnFloatVectorQuery(FIELD_VECTOR, queryVector, settings.candidates()),
                        settings.candidates());
                for (int r = 0; r < top.scoreDocs.length; r++) {
                    int pid = pid(top.scoreDocs[r].doc);
                    ranks.computeIfAbsent(pid, k -> new int[2])[1] = r + 1;
                    cosines.put(pid, cosine(queryVector, passages.get(pid).vector()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Knowledge search failed", e);
        }

        // Weights of the coverage. "Soft" words are words of the subject only through their accents ("thẻ", "nhà",
        // "bán", "mượn": without accents "the", "nha", "ban", "muon" are question words): a passage holding one covers
        // more, one without it does not cover less, unless the question has no other word of its subject
        double totalWeight = 0;
        double softWeight = 0;
        Map<KnowledgeText.Term, Double> weights = new LinkedHashMap<>();
        Set<KnowledgeText.Term> soft = new HashSet<>();
        for (KnowledgeText.Term term : contentTerms) {
            double w = idf(term);
            weights.put(term, w);
            if (KnowledgeText.meaningful(term.folded())) {
                totalWeight += w;
            } else {
                soft.add(term);
                softWeight += w;
            }
        }
        // Neighbouring content words of the question ("tong thong", "gia han", "在留 留カ"): a passage holding the
        // syllables of a question but none of its words ("cư" and "trú" apart) does not count as covering it. Only
        // pairs some passage holds are asked for: a pair across two words of the question ("rác ngày" in "đổ rác ngày
        // nào") is in no passage; when no pair of the question is, the passage must hold every content word instead
        Set<List<KnowledgeText.Term>> contentPairs = new LinkedHashSet<>();
        for (int i = 0; i + 1 < typed.size(); i++) {
            KnowledgeText.Term a = typed.get(i);
            KnowledgeText.Term b = typed.get(i + 1);
            if (a.content() && b.content() && KnowledgeText.sameScript(a.folded(), b.folded())) {
                contentPairs.add(List.of(a, b));
            }
        }
        List<List<KnowledgeText.Term>> knownPairs = contentPairs.stream()
                .filter(pair -> words.stream().anyMatch(w -> holdsPair(w, pair))).toList();
        // One Vietnamese word ("rác", "nhà", "biển", "khu"): the passage must be about it (title or heading); in a
        // text it is often part of another word ("biển hiệu", "yêu cầu", "khu phố"). A term of its own ("nenkin",
        // "konbini") or a Japanese word counts wherever a passage holds it
        KnowledgeText.Term onlyWord = contentTerms.size() == 1 ? contentTerms.iterator().next() : null;
        if (onlyWord != null && (KnowledgeText.isJapanese(onlyWord.folded().codePointAt(0))
                || onlyWord.accent() == null && !KnowledgeText.vietnameseSyllable(onlyWord.folded()))) {
            onlyWord = null;
        }
        List<Hit> hits = new ArrayList<>();
        for (Map.Entry<Integer, int[]> entry : ranks.entrySet()) {
            int pid = entry.getKey();
            int keywordRank = entry.getValue()[0];
            int vectorRank = entry.getValue()[1];
            // A passage still waiting for its vector (the embedding quota ran out at a start, 16/12/2026: the
            // train guide, first by its words, fell out of the top 5 behind passages found both ways) cannot be
            // ranked by meaning: its keyword rank stands in for the vector rank
            int meaningRank = vectorRank > 0 ? vectorRank
                    : vectorSearch && passages.get(pid).vector() == null ? keywordRank : 0;
            double score = (keywordRank > 0 ? 1.0 / (settings.rrfK() + keywordRank) : 0)
                    + (meaningRank > 0 ? 1.0 / (settings.rrfK() + meaningRank) : 0);
            Double cosine = cosines.get(pid);
            if (cosine == null && vectorSearch && passages.get(pid).vector() != null) {
                cosine = cosine(queryVector, passages.get(pid).vector());
            }
            double coverage = 0;
            Words passageWords = words.get(pid);
            if (totalWeight + softWeight > 0) {
                double found = 0;
                double foundSoft = 0;
                for (Map.Entry<KnowledgeText.Term, Double> w : weights.entrySet()) {
                    if (w.getKey().in(passageWords.words(), passageWords.accents())) {
                        if (soft.contains(w.getKey())) {
                            foundSoft += w.getValue();
                        } else {
                            found += w.getValue();
                        }
                    }
                }
                coverage = totalWeight > 0 ? (found + foundSoft) / (totalWeight + foundSoft) : foundSoft / softWeight;
            }
            boolean phrase;
            if (onlyWord != null) {
                phrase = onlyWord.in(passageWords.topic(), passageWords.topicAccents());
            } else {
                phrase = contentPairs.isEmpty() || knownPairs.stream().anyMatch(pair -> holdsPair(passageWords, pair))
                        || knownPairs.isEmpty() && coverage > 0.999;
            }
            hits.add(new Hit(passages.get(pid), score, vectorRank > 0 ? vectorRank : null,
                    keywordRank > 0 ? keywordRank : null, cosine, coverage, phrase));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed()
                .thenComparingInt(h -> h.keywordRank() == null ? Integer.MAX_VALUE : h.keywordRank())
                .thenComparingInt(h -> h.vectorRank() == null ? Integer.MAX_VALUE : h.vectorRank())
                .thenComparingLong(h -> h.passage().chunkId()));
        return outcome(hits, limit, vectorSearch, settings);
    }

    /**
     * The outcome with only the hits {@code keep} accepts, in the same order, cut to {@code topK}, with its best cosine,
     * best coverage and {@code confident} worked out again over what is left, as {@link #search} does: narrowing a
     * search made without a limit gives what a search for {@code topK} would have given without the hits left out.
     */
    public static Outcome narrow(Outcome outcome, Predicate<Hit> keep, int topK, Settings settings) {
        if ("EMPTY".equals(outcome.mode())) {
            return outcome;
        }
        List<Hit> kept = outcome.hits().stream().filter(keep).toList();
        return outcome(kept, Math.max(1, topK), "HYBRID".equals(outcome.mode()), settings);
    }

    /** The first {@code limit} of the sorted hits and the measures of {@code confident} over them. */
    private static Outcome outcome(List<Hit> sorted, int limit, boolean vectorSearch, Settings settings) {
        List<Hit> hits = sorted.size() > limit ? sorted.subList(0, limit) : sorted;
        double bestCosine = 0;
        double bestCoverage = 0;
        for (Hit hit : hits) {
            if (hit.cosine() != null) {
                bestCosine = Math.max(bestCosine, hit.cosine());
            }
            if (hit.phrase()) {
                bestCoverage = Math.max(bestCoverage, hit.coverage());
            }
        }
        boolean confident = !hits.isEmpty()
                && (vectorSearch && bestCosine >= settings.minVectorScore()
                || bestCoverage >= settings.minKeywordCoverage());
        boolean plausible = confident || vectorSearch && bestCosine >= settings.minVectorScore() - PLAUSIBLE_MARGIN
                && hits.stream().anyMatch(hit -> hit.coverage() >= PLAUSIBLE_COVERAGE);
        return new Outcome(List.copyOf(hits), confident, plausible, vectorSearch ? "HYBRID" : "KEYWORD", bestCosine,
                bestCoverage);
    }

    // ---------------------------------------------------------------- facts

    /** Passages indexed (after duplicates were dropped). */
    public int size() {
        return passages.size();
    }

    /** Passages left out because another one had the same content. */
    public int duplicates() {
        return duplicates;
    }

    /** Passages holding a vector. */
    public int vectorCount() {
        return vectorCount;
    }

    /** The model of the vectors, null when none. */
    public String vectorModel() {
        return vectorModel;
    }

    public int dimensions() {
        return dimensions;
    }

    public List<Passage> passages() {
        return passages;
    }

    // ---------------------------------------------------------------- internals

    private Query keywordQuery(List<String> tokens, Set<String> terms, String text) {
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        int clauses = 0;
        for (String term : terms) {
            query.add(new BoostQuery(new TermQuery(new Term(FIELD_CONTENT, term)), 1f), BooleanClause.Occur.SHOULD);
            query.add(new BoostQuery(new TermQuery(new Term(FIELD_TITLE, term)), 1.5f), BooleanClause.Occur.SHOULD);
            clauses += 2;
        }
        Set<String> pairs = new HashSet<>();
        for (int i = 0; i + 1 < tokens.size(); i++) {
            String a = tokens.get(i);
            String b = tokens.get(i + 1);
            if (!KnowledgeText.sameScript(a, b) || !(KnowledgeText.meaningful(a) || KnowledgeText.meaningful(b))
                    || !pairs.add(a + ' ' + b)) {
                continue;
            }
            // A pair with a question word ("về nước", "thẻ cư") weighs half: two content words make the stronger phrase
            float weight = KnowledgeText.meaningful(a) && KnowledgeText.meaningful(b) ? 1f : 0.5f;
            query.add(new BoostQuery(new PhraseQuery(FIELD_CONTENT, a, b), 2f * weight), BooleanClause.Occur.SHOULD);
            query.add(new BoostQuery(new PhraseQuery(FIELD_TITLE, a, b), 3f * weight), BooleanClause.Occur.SHOULD);
            clauses += 2;
        }
        // Typed with accents: the same words and pairs again in the accented field, a bonus for the passages that
        // hold them as typed ("động đất", not "đồng đặt", which folds to the same "dong dat"); a word that is a word
        // of the subject only with its accents ("thẻ", "đau", "nhà") is searched there only, with the weight of a word
        if (VietnameseText.hasDiacritics(text)) {
            List<String> accented = KnowledgeText.accentedTokens(text);
            if (accented.size() > MAX_QUERY_TOKENS) {
                accented = accented.subList(0, MAX_QUERY_TOKENS);
            }
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < accented.size(); i++) {
                String a = accented.get(i);
                boolean meaningfulA = KnowledgeText.meaningfulAccented(a);
                if (meaningfulA && seen.add(a)) {
                    boolean onlyHere = !KnowledgeText.meaningful(VietnameseText.foldKeepingKanaMarks(a));
                    query.add(new BoostQuery(new TermQuery(new Term(FIELD_ACCENTED, a)), onlyHere ? 1.5f : 0.5f),
                            BooleanClause.Occur.SHOULD);
                    clauses++;
                }
                if (i + 1 < accented.size()) {
                    String b = accented.get(i + 1);
                    boolean meaningfulB = KnowledgeText.meaningfulAccented(b);
                    if (KnowledgeText.sameScript(a, b) && (meaningfulA || meaningfulB) && seen.add(a + ' ' + b)) {
                        float weight = meaningfulA && meaningfulB ? 1f : 0.5f;
                        query.add(new BoostQuery(new PhraseQuery(FIELD_ACCENTED, a, b), weight), BooleanClause.Occur.SHOULD);
                        clauses++;
                    }
                }
            }
        }
        return clauses == 0 ? null : query.build();
    }

    /** Neighbouring words as "a b" (a word never holds a space, so pairs and words share one set). */
    private static void addPairs(List<String> tokens, Set<String> into) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            into.add(tokens.get(i) + ' ' + tokens.get(i + 1));
        }
    }

    /**
     * BM25's idf: rare words weigh more; a word no passage holds weighs most. A word typed with accents is counted
     * with them ("mưa" by the passages holding "mưa", not "mua").
     */
    private double idf(KnowledgeText.Term term) {
        int n = passages.size();
        int df = term.accent() == null ? documentFrequency.getOrDefault(term.folded(), 0)
                : Math.min(documentFrequency.getOrDefault(term.folded(), 0),
                accentFrequency.getOrDefault(term.accent(), 0));
        return Math.log(1 + (n - df + 0.5) / (df + 0.5));
    }

    /** The passage holds both words next to each other, each with its accents when typed with them. */
    private static boolean holdsPair(Words passage, List<KnowledgeText.Term> pair) {
        KnowledgeText.Term a = pair.get(0);
        KnowledgeText.Term b = pair.get(1);
        return passage.words().contains(a.folded() + ' ' + b.folded())
                && (a.accent() == null || passage.accents().contains(a.accent()))
                && (b.accent() == null || passage.accents().contains(b.accent()));
    }

    private int pid(int doc) throws IOException {
        return searcher.storedFields().document(doc).getField(FIELD_ID).numericValue().intValue();
    }

    /** Non-null, of the expected length (any when 0), finite and not all zero. */
    static boolean usable(float[] vector, int dims) {
        if (vector == null || vector.length == 0 || dims > 0 && vector.length != dims) {
            return false;
        }
        boolean nonZero = false;
        for (float v : vector) {
            if (!Float.isFinite(v)) {
                return false;
            }
            nonZero |= v != 0f;
        }
        return nonZero;
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
    }

    /** Splits the pre-tokenised text of a field at spaces (the words are already folded by {@link KnowledgeText}). */
    static final class SpaceAnalyzer extends Analyzer {
        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            return new TokenStreamComponents(new SpaceTokenizer());
        }
    }

    static final class SpaceTokenizer extends Tokenizer {
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
        private final OffsetAttribute offset = addAttribute(OffsetAttribute.class);
        private String text;
        private int position;

        @Override
        public boolean incrementToken() throws IOException {
            clearAttributes();
            if (text == null) {
                text = readAll(input);
            }
            while (position < text.length() && text.charAt(position) == ' ') {
                position++;
            }
            if (position >= text.length()) {
                return false;
            }
            int start = position;
            while (position < text.length() && text.charAt(position) != ' ') {
                position++;
            }
            term.setEmpty().append(text, start, position);
            offset.setOffset(correctOffset(start), correctOffset(position));
            return true;
        }

        @Override
        public void end() throws IOException {
            super.end();
            int end = correctOffset(text == null ? 0 : text.length());
            offset.setOffset(end, end);
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            text = null;
            position = 0;
        }

        private static String readAll(Reader reader) throws IOException {
            StringBuilder out = new StringBuilder();
            char[] buffer = new char[4096];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                out.append(buffer, 0, n);
            }
            return out.toString();
        }
    }
}
