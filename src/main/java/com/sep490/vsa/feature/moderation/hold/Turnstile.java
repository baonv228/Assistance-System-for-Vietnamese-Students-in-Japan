package com.sep490.vsa.feature.moderation.hold;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One run at a time per content: the retry job and the run started after a save never work on the same content at once.
 * A call that arrives during a run returns at once and makes that run go round once more, so an edit sent while its
 * earlier version is being scanned or read is not left to the next run of the job.
 */
public final class Turnstile {

    /** id → whether somebody asked again since the round began. */
    private final Map<Long, Boolean> running = new ConcurrentHashMap<>();

    public void run(long id, Runnable round) {
        if (running.merge(id, false, (was, now) -> true)) {
            return;
        }
        boolean again = true;
        try {
            while (again) {
                running.put(id, false);
                round.run();
                again = !running.remove(id, false);
            }
        } finally {
            if (again) {
                running.remove(id);   // the round failed
            }
        }
    }
}
