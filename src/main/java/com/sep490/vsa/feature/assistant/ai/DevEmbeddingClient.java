package com.sep490.vsa.feature.assistant.ai;

import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The offline stand-in for the embedding model (no API key: development, tests, the browser-check instance): the
 * folded content words of {@link KnowledgeText#tokens} and their neighbouring pairs (weighed 1.5, the same pairs the
 * keyword search asks as phrases) hashed into {@link #dimensions()} buckets with a sign (feature hashing), each
 * 1 + ln(count), then L2-normalised. Similar wording → similar vectors; no meaning beyond the words. A text without
 * content words gets the same constant vector (equal in every dimension), which is close to no passage.
 * Deterministic, thread-safe, never fails.
 */
public final class DevEmbeddingClient implements EmbeddingClient {

    public static final int DEFAULT_DIMENSIONS = 768;
    static final double PAIR_WEIGHT = 1.5;

    private final int dimensions;

    public DevEmbeddingClient() {
        this(DEFAULT_DIMENSIONS);
    }

    /** @param dimensions within {@link EmbeddingConfig#MIN_DIMENSIONS}–{@link EmbeddingConfig#MAX_DIMENSIONS} */
    public DevEmbeddingClient(int dimensions) {
        this.dimensions = EmbeddingConfig.checkDimensions(dimensions);
    }

    @Override
    public boolean aiEnabled() {
        return false;
    }

    @Override
    public String model() {
        return "dev-hash@" + dimensions;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    /** The title's words count as the passage's own (a heading names what the passage is about). */
    @Override
    public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
        List<float[]> vectors = new ArrayList<>(inputs.size());
        for (EmbeddingInput input : inputs) {
            String title = input.title() == null ? "" : input.title();
            String text = input.text() == null ? "" : input.text();
            vectors.add(embed(title + "\n" + text));
        }
        return vectors;
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(text);
    }

    float[] embed(String text) {
        List<String> tokens = KnowledgeText.tokens(text);
        Map<String, Double> features = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (KnowledgeText.meaningful(token)) {
                counts.merge("w:" + token, 1, Integer::sum);
                features.putIfAbsent("w:" + token, 1.0);
            }
            if (i + 1 < tokens.size()) {
                String next = tokens.get(i + 1);
                if (KnowledgeText.sameScript(token, next)
                        && (KnowledgeText.meaningful(token) || KnowledgeText.meaningful(next))) {
                    String pair = "p:" + token + ' ' + next;
                    counts.merge(pair, 1, Integer::sum);
                    features.putIfAbsent(pair, PAIR_WEIGHT);
                }
            }
        }
        double[] sums = new double[dimensions];
        for (Map.Entry<String, Integer> count : counts.entrySet()) {
            long hash = fnv1a64(count.getKey());
            int bucket = (int) Math.floorMod(hash, (long) dimensions);
            double sign = (hash >>> 63) == 0 ? 1 : -1;
            sums[bucket] += sign * features.get(count.getKey()) * (1 + Math.log(count.getValue()));
        }
        double norm = 0;
        for (double v : sums) {
            norm += v * v;
        }
        float[] vector = new float[dimensions];
        if (norm == 0) {
            float same = (float) (1 / Math.sqrt(dimensions));
            java.util.Arrays.fill(vector, same);
            return vector;
        }
        double scale = 1 / Math.sqrt(norm);
        for (int i = 0; i < dimensions; i++) {
            vector[i] = (float) (sums[i] * scale);
        }
        return vector;
    }

    /** 64-bit FNV-1a of the UTF-8 bytes, mixed (SplitMix64's finaliser) so low and high bits are both spread. */
    static long fnv1a64(String text) {
        long hash = 0xcbf29ce484222325L;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xff;
            hash *= 0x100000001b3L;
        }
        hash ^= hash >>> 30;
        hash *= 0xbf58476d1ce4e5b9L;
        hash ^= hash >>> 27;
        hash *= 0x94d049bb133111ebL;
        hash ^= hash >>> 31;
        return hash;
    }
}
