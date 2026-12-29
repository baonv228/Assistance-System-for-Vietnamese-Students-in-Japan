package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.moderation.ModerationSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Every day: tidies the hold rows nothing will read again. */
@Component
public class HoldCleanup {

    private static final Logger log = LoggerFactory.getLogger(HoldCleanup.class);
    /** Decided and closed holds are kept this long ("Đã xử lý" shows as many days). */
    static final Duration KEEP = HeldDecisionService.DONE_DAYS;
    /** A hold this young is left alone: its content may be committed at this very moment. */
    static final Duration SETTLED = Duration.ofHours(1);

    private final ModerationSchema schema;
    private final HoldRepository holds;
    private final TransactionTemplate tx;
    private final Clock clock;

    public HoldCleanup(ModerationSchema schema, HoldRepository holds, PlatformTransactionManager transactionManager,
                       Clock clock) {
        this.schema = schema;
        this.holds = holds;
        this.tx = new TransactionTemplate(transactionManager);
        // The checks on the content read without locking its rows, so the lock order content → hold is kept
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Scheduled(cron = "0 55 3 * * *", zone = "Asia/Tokyo")
    public void tidy() {
        if (!schema.ready()) {
            return;
        }
        Instant now = clock.instant();
        Instant before = now.minus(KEEP);
        Integer closed = tx.execute(s -> holds.closeStale(now.minus(SETTLED)));
        Integer notes = tx.execute(s -> holds.forgetNotes(before));
        Integer deleted = tx.execute(s -> holds.deleteOld(before));
        log.info("Held content clean-up: {} holds closed, {} notes of the AI forgotten, {} old rows deleted",
                closed, notes, deleted);
    }
}
