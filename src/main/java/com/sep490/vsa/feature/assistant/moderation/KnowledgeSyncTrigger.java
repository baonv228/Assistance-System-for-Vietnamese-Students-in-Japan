package com.sep490.vsa.feature.assistant.moderation;

import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndex;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Starts a knowledge-base synchronisation ({@link KnowledgeIndex#syncNow()}) after a Moderator's change has committed,
 * on a thread of its own: the Moderator's answer never waits for it (cutting and embedding may take a while with
 * Gemini). Changes made while a run waits to start are read by that run, so they share it; a change made while a run
 * is already reading queues one more run. A rolled-back change starts nothing.
 */
@Component
public class KnowledgeSyncTrigger {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSyncTrigger.class);

    private final KnowledgeIndex index;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "kb-sync-after-change");
        thread.setDaemon(true);
        return thread;
    });
    /** A run is queued and has not started reading yet: a new change needs no run of its own. */
    private final AtomicBoolean queued = new AtomicBoolean();
    /** Runs queued or running. */
    private final AtomicInteger pending = new AtomicInteger();

    public KnowledgeSyncTrigger(KnowledgeIndex index) {
        this.index = index;
    }

    /** After the current transaction commits (right away outside one). */
    public void afterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit();
                }
            });
        } else {
            submit();
        }
    }

    /** True while a run this trigger started waits or runs. */
    public boolean busy() {
        return pending.get() > 0;
    }

    /** Waits (at most {@code millis}) until the runs this trigger started are done; true when they are. For tests. */
    boolean awaitIdle(long millis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (busy()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(20);
        }
        return true;
    }

    private void submit() {
        if (!queued.compareAndSet(false, true)) {
            return;
        }
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                queued.set(false);
                try {
                    index.syncNow();
                } catch (RuntimeException e) {
                    // syncNow never throws; this is the last guard so the thread keeps serving
                    log.warn("Knowledge base synchronisation after a Moderator's change failed: {}", e.toString());
                } finally {
                    pending.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            // shutting down
            queued.set(false);
            pending.decrementAndGet();
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
