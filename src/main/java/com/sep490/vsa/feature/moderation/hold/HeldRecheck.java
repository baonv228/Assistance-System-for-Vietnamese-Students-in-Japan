package com.sep490.vsa.feature.moderation.hold;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.LongConsumer;

/**
 * The part of a background job that looks at content waiting for a Moderator. Nothing in it is left to scan and the AI
 * is not asked about it again: only a change of the banned keywords can move it on (a word that left the list lets it
 * through, one that is a BLOCK word now refuses it). It may wait for days and there may be much of it, so it goes by in
 * large pages of its own and never takes the places of what still needs a scan or the AI. Content no such change
 * concerns is only read: no lock, nothing written.
 * <p>
 * Each job has its own. Does nothing on a database without V46, where nothing is ever held.
 */
public final class HeldRecheck {

    /** "cần chốt": contents looked at in one run; more of them take turns, like the pages of the job itself. */
    static final int PAGE = 200;

    private static final Logger log = LoggerFactory.getLogger(HeldRecheck.class);

    /** Ids of content that only waits for a Moderator, in id order after {@code afterId}, at most {@code limit}. */
    @FunctionalInterface
    public interface Page {
        List<Long> read(long afterId, int limit);
    }

    private final HoldGate gate;
    private final HeldContent content;
    /** The last id of the previous run's page, 0 to start from the oldest. */
    private volatile long after;

    public HeldRecheck(HoldGate gate, HeldContent content) {
        this.gate = gate;
        this.content = content;
    }

    /** @param process what the job does with content to be settled: it decides again, under the locks */
    public void run(Page page, LongConsumer process) {
        if (!gate.ready()) {
            return;
        }
        List<Long> ids = page.read(after, PAGE);
        after = ids.size() < PAGE ? 0 : ids.get(ids.size() - 1);
        for (Long id : ids) {
            try {
                if (content.find(id, false).filter(gate::outdated).isPresent()) {
                    process.accept(id);
                }
            } catch (RuntimeException e) {
                log.warn("Held {} {} could not be looked at: {}", content.type(), id, e.getMessage());
            }
        }
    }
}
