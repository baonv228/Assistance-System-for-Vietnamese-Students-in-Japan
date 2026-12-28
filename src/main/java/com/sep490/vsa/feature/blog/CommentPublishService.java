package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.moderation.hold.HeldItem;
import com.sep490.vsa.feature.moderation.hold.HeldRecheck;
import com.sep490.vsa.feature.moderation.hold.HoldAiStep;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Ruling;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Verdict;
import com.sep490.vsa.feature.moderation.hold.Turnstile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Comments, answers and replies that hold a suspicious word wait in PROCESSING (only their writer sees them) until the
 * AI or a Moderator decides ({@link HoldGate}); all others are published when they are sent. {@link #judgeSoon} starts
 * right after the comment is saved, {@link #retryPending} picks up what is left: a server restarted in the middle, a
 * post that is shown again, a word that left the list (published now) or became a BLOCK word (refused now).
 */
@Service
public class CommentPublishService {

    private static final Logger log = LoggerFactory.getLogger(CommentPublishService.class);
    /** Comments have no files to scan, so the page is larger than for posts. */
    private static final int RETRY_BATCH = 50;

    private final BlogDetailRepository repository;
    private final HeldComments held;
    private final HeldRecheck recheck;
    private final HoldGate gate;
    private final HoldAiStep ai;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Turnstile oneAtATime = new Turnstile();
    /** The job's place in the waiting comments: the last id of its previous page, 0 to start from the oldest. */
    private volatile long retryAfter;

    public CommentPublishService(BlogDetailRepository repository, HeldComments held, HoldGate gate, HoldAiStep ai,
                                 PlatformTransactionManager transactionManager, Clock clock) {
        this.repository = repository;
        this.held = held;
        this.recheck = new HeldRecheck(gate, held);
        this.gate = gate;
        this.ai = ai;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    /** Called after a held comment is committed; runs on a background thread. */
    @Async
    public void judgeSoon(long commentId) {
        process(commentId);
    }

    /**
     * Every 2 minutes: the next {@value #RETRY_BATCH} comments still PROCESSING one minute after they were sent, page
     * by page like the other jobs. By status and not by open hold, so one that lost its hold is published or held
     * again instead of waiting for ever. Those that only wait for a Moderator have pages of their own ({@link
     * HeldRecheck}).
     */
    @Scheduled(fixedDelayString = "${app.moderation.retry-delay-ms:120000}",
            initialDelayString = "${app.moderation.retry-initial-delay-ms:30000}")
    public void retryPending() {
        Instant before = clock.instant().minus(Duration.ofMinutes(1));
        recheck.run((after, limit) -> repository.processingCommentIds(before, after, limit, true), this::process);
        List<Long> ids = gate.ready() ? repository.processingCommentIds(before, retryAfter, RETRY_BATCH, false)
                : repository.processingCommentIds(before, retryAfter, RETRY_BATCH);
        retryAfter = ids.size() < RETRY_BATCH ? 0 : ids.get(ids.size() - 1);
        for (Long id : ids) {
            try {
                process(id);
            } catch (RuntimeException e) {
                log.warn("Held comment {} could not be looked at: {}", id, e.getMessage());
            }
        }
    }

    public void process(long commentId) {
        oneAtATime.run(commentId, () -> {
            if (Boolean.TRUE.equals(tx.execute(s -> decide(commentId)))) {
                ai.ask(held, commentId);
            }
        });
    }

    /** @return true when the AI is to be asked, after this transaction */
    private boolean decide(long commentId) {
        HeldItem comment = held.find(commentId, true).orElse(null);
        // A comment nobody could see now (its post hidden, its writer locked) waits until it can be shown again
        if (comment == null || !"PROCESSING".equals(comment.status()) || !comment.live()) {
            return false;
        }
        Optional<String> refusal = gate.refusal(List.of(), comment.text());
        if (refusal.isPresent()) {
            gate.close(HoldGate.COMMENT, commentId);
            held.refuse(comment, " vì " + refusal.get() + ".");
            return false;
        }
        Ruling ruling = gate.rule(HoldGate.COMMENT, commentId, comment.authorId(), List.of(), comment.text());
        if (ruling.verdict() == Verdict.PUBLISH) {
            held.publish(comment, ruling.hold() != null ? ruling.hold().announced()
                    : gate.announced(HoldGate.COMMENT, commentId));
        }
        return ruling.verdict() == Verdict.ASK_AI;
    }
}
