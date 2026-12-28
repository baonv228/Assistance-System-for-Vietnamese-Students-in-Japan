package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.moderation.hold.Hold.Ai;
import com.sep490.vsa.feature.moderation.judge.TextJudge;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Opinion;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Question;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

/**
 * The AI reads content whose hold is WAIT_AI. It is asked outside any transaction (it can take seconds) and its answer
 * is used only while the hold is still open and the content still reads the same. PUBLISH and REFUSE settle the hold
 * when the Admin setting {@link SystemSettings#KEYWORD_AI_DECIDE} is 1; otherwise, or when the AI is not sure, a Moderator decides with its
 * opinion as a hint. No answer (no key, no quota, an error) is a Moderator's too. So each version is asked about once:
 * the hold leaves WAIT_AI whatever the answer is.
 */
@Component
public class HoldAiStep {

    private static final Logger log = LoggerFactory.getLogger(HoldAiStep.class);

    /** What the author reads when the AI refused; never the AI's own words. */
    static final String AI_REASON = "nội dung giống quảng cáo hoặc mời gọi";

    private final TextJudge judge;
    private final HoldRepository holds;
    private final HoldGate gate;
    private final HeldLog heldLog;
    private final SystemSettings settings;
    private final TransactionTemplate tx;
    private final Clock clock;

    public HoldAiStep(TextJudge judge, HoldRepository holds, HoldGate gate, HeldLog heldLog, SystemSettings settings,
                      PlatformTransactionManager transactionManager, Clock clock) {
        this.judge = judge;
        this.holds = holds;
        this.gate = gate;
        this.heldLog = heldLog;
        this.settings = settings;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    /** Asks about this content if its hold waits for the AI, and settles or hands over the hold. */
    public void ask(HeldContent content, long id) {
        Hold hold = holds.open(content.type(), id).filter(Hold::waitsForAi).orElse(null);
        HeldItem item = hold == null ? null : content.find(id, false).orElse(null);
        if (item == null || !item.waiting() || !HoldGate.unchanged(hold, item.texts())) {
            return;   // edited, deleted or settled meanwhile: the next run of the job looks again
        }
        // Nothing to publish now (author locked, post hidden): kept for a Moderator without spending a request
        Opinion opinion = item.live() ? opinion(item, hold) : Opinion.UNAVAILABLE;
        boolean decides = settings.getInt(SystemSettings.KEYWORD_AI_DECIDE, 0) == 1;
        tx.executeWithoutResult(s -> apply(content, id, hold, opinion, decides));
    }

    private Opinion opinion(HeldItem item, Hold hold) {
        try {
            Opinion opinion = judge.judge(new Question(item.kind(), item.title(), item.text(),
                    item.title() == null ? item.about() : null, hold.keyword()));
            return opinion == null || opinion.decision() == null ? Opinion.UNAVAILABLE : opinion;
        } catch (RuntimeException e) {
            log.warn("The AI could not read held {} {}: {}", hold.type(), hold.targetId(), e.getClass().getSimpleName());
            return Opinion.UNAVAILABLE;
        }
    }

    private void apply(HeldContent content, long id, Hold asked, Opinion opinion, boolean decides) {
        HeldItem item = content.find(id, true).orElse(null);
        Hold hold = holds.lock(asked.id()).orElse(null);
        if (item == null || hold == null || !hold.waitsForAi() || !item.waiting()
                || !HoldGate.unchanged(hold, item.texts())) {
            return;   // the answer is about a version that no longer waits
        }
        Ai ai = opinion.decision() == Decision.UNAVAILABLE ? null
                : new Ai(opinion.decision().name(), opinion.note(), opinion.model());
        // A word that became BLOCK meanwhile goes to the Moderators' list too: the job refuses it at its next run
        boolean settles = decides && item.live() && item.filesPassed()
                && (opinion.decision() == Decision.PUBLISH || opinion.decision() == Decision.REFUSE)
                && gate.refusal(item.fileIds(), item.texts()).isEmpty()
                && "ACTIVE".equals(holds.lockAuthor(item.authorId(), !HoldGate.COMMENT.equals(hold.type())).orElse(null));
        if (!settles) {
            holds.toModerator(hold, ai);
            return;
        }
        boolean approved = opinion.decision() == Decision.PUBLISH;
        holds.decide(hold, null, ai, approved ? null : AI_REASON, clock.instant());
        if (approved) {
            content.publish(item, hold.announced());
        } else {
            content.refuse(item, RefusalText.why(hold, AI_REASON, ""));
        }
        heldLog.record(null, item, hold, approved ? null : AI_REASON);
    }
}
