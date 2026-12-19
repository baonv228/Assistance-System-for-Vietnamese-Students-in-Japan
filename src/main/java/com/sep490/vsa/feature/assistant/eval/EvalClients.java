package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Profile "rag-eval" only: the assistant's embedding client and model are wrapped so that the evaluation
 * <ul>
 *   <li>counts every request it lets go out (its own check of the {@code usage_counters} figures and of its
 *       budget);</li>
 *   <li>spaces requests a little wider than the configured requests per minute, so the clients' own pacing never
 *       answers BUSY;</li>
 *   <li>embeds each question once: the retrieval measures and {@code AssistantService.preview} ask for the same
 *       question's vector several times, the cache answers all but the first.</li>
 * </ul>
 * Every other bean (HybridRetriever, KnowledgeIndexService, AssistantService) receives the wrapper, so the assistant
 * runs exactly as in production, only paced and counted.
 */
@Configuration
@Profile("rag-eval")
public class EvalClients {

    @Bean
    static BeanPostProcessor evalClientWrapper(Environment environment) {
        long embedGap = gapMillis(environment.getProperty("app.assistant.gemini.embed-requests-per-minute",
                Integer.class, 20), 250);
        long llmGap = gapMillis(environment.getProperty("app.assistant.gemini.requests-per-minute", Integer.class, 8),
                500);
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof EmbeddingClient client && !(bean instanceof CountingEmbeddings)) {
                    return new CountingEmbeddings(client, embedGap);
                }
                if (bean instanceof AssistantLlm llm && !(bean instanceof CountingLlm)) {
                    return new CountingLlm(llm, llmGap);
                }
                return bean;
            }
        };
    }

    /** Milliseconds between two requests: a minute shared by {@code perMinute} requests, plus a margin. */
    static long gapMillis(int perMinute, long margin) {
        return 60_000L / Math.max(1, perMinute) + margin;
    }

    /** Waits so that two calls are at least {@code gapMillis} apart. */
    static final class Pacer {
        private final long gapMillis;
        private long last;

        Pacer(long gapMillis) {
            this.gapMillis = gapMillis;
        }

        synchronized void await() {
            long wait = last + gapMillis - System.currentTimeMillis();
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LlmException(LlmException.Kind.BUSY, "Interrupted while pacing");
                }
            }
            last = System.currentTimeMillis();
        }
    }

    /** The embedding client, counted, paced, with the question vectors kept. */
    public static final class CountingEmbeddings implements EmbeddingClient {

        private final EmbeddingClient delegate;
        private final Pacer pacer;
        private final Map<String, float[]> queries = new ConcurrentHashMap<>();
        private final AtomicLong requests = new AtomicLong();
        private final AtomicLong failures = new AtomicLong();
        private volatile LlmException.Kind lastFailure;

        CountingEmbeddings(EmbeddingClient delegate, long gapMillis) {
            this.delegate = delegate;
            this.pacer = new Pacer(gapMillis);
        }

        public static CountingEmbeddings of(EmbeddingClient client) {
            if (client instanceof CountingEmbeddings counting) {
                return counting;
            }
            throw new IllegalStateException("The embedding client is not wrapped: is profile rag-eval active?");
        }

        @Override
        public boolean aiEnabled() {
            return delegate.aiEnabled();
        }

        @Override
        public String model() {
            return delegate.model();
        }

        @Override
        public int dimensions() {
            return delegate.dimensions();
        }

        @Override
        public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
            if (!delegate.aiEnabled()) {
                return delegate.embedDocuments(inputs);
            }
            int batch = com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine.EMBED_BATCH;
            requests.addAndGet((inputs.size() + batch - 1) / batch);
            pacer.await();
            try {
                return delegate.embedDocuments(inputs);
            } catch (LlmException e) {
                failed(e);
                throw e;
            }
        }

        @Override
        public float[] embedQuery(String text) {
            String key = text == null ? "" : text;
            float[] known = queries.get(key);
            if (known != null) {
                return known.clone();
            }
            if (!delegate.aiEnabled()) {
                return delegate.embedQuery(text);
            }
            pacer.await();
            requests.incrementAndGet();
            float[] vector;
            try {
                vector = delegate.embedQuery(text);
            } catch (LlmException e) {
                failed(e);
                throw e;
            }
            queries.put(key, vector.clone());
            return vector;
        }

        private void failed(LlmException e) {
            failures.incrementAndGet();
            lastFailure = e.kind();
        }

        /** Requests let go out (a batch of {@link com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine#EMBED_BATCH} passages = 1). */
        public long requests() {
            return requests.get();
        }

        public long failures() {
            return failures.get();
        }

        public LlmException.Kind lastFailure() {
            return lastFailure;
        }

        public boolean knows(String query) {
            return queries.containsKey(query == null ? "" : query);
        }
    }

    /** The model, counted by {@code usageService} and paced. */
    public static final class CountingLlm implements AssistantLlm {

        private final AssistantLlm delegate;
        private final Pacer pacer;
        private final Map<String, AtomicLong> requests = new ConcurrentHashMap<>();
        private final AtomicLong failures = new AtomicLong();
        private volatile LlmException.Kind lastFailure;

        CountingLlm(AssistantLlm delegate, long gapMillis) {
            this.delegate = delegate;
            this.pacer = new Pacer(gapMillis);
        }

        public static CountingLlm of(AssistantLlm llm) {
            if (llm instanceof CountingLlm counting) {
                return counting;
            }
            throw new IllegalStateException("The assistant model is not wrapped: is profile rag-eval active?");
        }

        @Override
        public boolean aiEnabled() {
            return delegate.aiEnabled();
        }

        @Override
        public String model() {
            return delegate.model();
        }

        @Override
        public LlmAnswer generate(LlmRequest request) {
            if (!delegate.aiEnabled()) {
                return delegate.generate(request);
            }
            pacer.await();
            requests.computeIfAbsent(request.usageService() == null ? "?" : request.usageService(),
                    k -> new AtomicLong()).incrementAndGet();
            try {
                return delegate.generate(request);
            } catch (LlmException e) {
                failures.incrementAndGet();
                lastFailure = e.kind();
                throw e;
            }
        }

        public long requests() {
            return requests.values().stream().mapToLong(AtomicLong::get).sum();
        }

        public Map<String, Long> requestsByService() {
            Map<String, Long> copy = new TreeMap<>();
            requests.forEach((service, count) -> copy.put(service, count.get()));
            return copy;
        }

        public long failures() {
            return failures.get();
        }

        public LlmException.Kind lastFailure() {
            return lastFailure;
        }
    }
}
