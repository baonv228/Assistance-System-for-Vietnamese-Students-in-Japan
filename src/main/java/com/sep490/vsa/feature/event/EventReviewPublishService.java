package com.sep490.vsa.feature.event;

import com.sep490.vsa.feature.event.EventRepository.MediaState;
import com.sep490.vsa.feature.event.EventRepository.ReviewState;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.moderation.MediaScanService;
import com.sep490.vsa.feature.moderation.hold.HeldRecheck;
import com.sep490.vsa.feature.moderation.hold.HoldAiStep;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Ruling;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Verdict;
import com.sep490.vsa.feature.moderation.hold.Turnstile;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.user.PointService;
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
 * Second half of writing an event review with photos or a video, like {@code BlogPublishService} for posts. The review
 * waits in PROCESSING (only its author sees it) while each file is scanned ({@link MediaScanService}). Then:
 * <ul>
 *   <li>every file passed → PUBLISHED, the author earns the review's points now and is notified;</li>
 *   <li>a file failed → REJECTED, the failed files are deleted and the author is notified;</li>
 *   <li>the scanner could not answer → it stays PROCESSING and the retry job tries again.</li>
 * </ul>
 * The text is checked against the banned keywords as they are now before the files are scanned and again right before
 * publishing; a review holding one becomes REJECTED without scanning. A review that holds a suspicious word waits here
 * too, until the AI or a Moderator decides ({@link HoldGate}).
 */
@Service
public class EventReviewPublishService {

    private static final Logger log = LoggerFactory.getLogger(EventReviewPublishService.class);
    private static final int RETRY_BATCH = 20;
    /** {@code point_transactions.reason} of a review's points. */
    static final String AWARD_REASON = "REVIEW_CREATED";

    private final EventRepository repository;
    private final MediaScanService scanner;
    private final MediaService media;
    private final HoldGate gate;
    private final HoldAiStep ai;
    private final HeldEventReviews held;
    private final HeldRecheck recheck;
    private final PointService points;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Turnstile oneAtATime = new Turnstile();
    /** The retry job's place among the waiting reviews: the last id of its previous page, 0 from the oldest. */
    private volatile long retryAfter;

    public EventReviewPublishService(EventRepository repository, MediaScanService scanner, MediaService media,
                                     HoldGate gate, HoldAiStep ai, HeldEventReviews held, PointService points,
                                     NotificationService notifications, PlatformTransactionManager transactionManager,
                                     Clock clock) {
        this.repository = repository;
        this.scanner = scanner;
        this.media = media;
        this.gate = gate;
        this.ai = ai;
        this.held = held;
        this.recheck = new HeldRecheck(gate, held);
        this.points = points;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactionManager);
        // What is read after waiting for the review's lock is what the others saved (a hold, a scan result)
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    /** Called after a review that must wait (media, a suspicious word) is committed; runs on a background thread. */
    @Async
    public void scanSoon(long reviewId) {
        process(reviewId);
    }

    /**
     * Every 2 minutes: the next waiting reviews sent more than a minute ago (same paging as the blog job); those that
     * only wait for a Moderator in pages of their own ({@link HeldRecheck}).
     */
    @Scheduled(fixedDelayString = "${app.moderation.retry-delay-ms:120000}",
            initialDelayString = "${app.moderation.retry-initial-delay-ms:30000}")
    public void retryPending() {
        Instant before = clock.instant().minus(Duration.ofMinutes(1));
        recheck.run((after, limit) -> repository.processingReviewIds(before, after, limit, true), this::process);
        List<Long> ids = gate.ready() ? repository.processingReviewIds(before, retryAfter, RETRY_BATCH, false)
                : repository.processingReviewIds(before, retryAfter, RETRY_BATCH);
        retryAfter = ids.size() < RETRY_BATCH ? 0 : ids.get(ids.size() - 1);
        for (Long id : ids) {
            try {
                process(id);
            } catch (RuntimeException e) {
                log.warn("Scan of event review {} failed: {}", id, e.getMessage());
            }
        }
    }

    public void process(long reviewId) {
        oneAtATime.run(reviewId, () -> round(reviewId));
    }

    private void round(long reviewId) {
        ReviewState review = repository.review(reviewId, false).orElse(null);
        if (review == null || !"PROCESSING".equals(review.status())) {
            return;
        }
        if (gate.refusal(List.of(), review.content()).isEmpty()) {
            for (MediaState m : repository.mediaStates(reviewId)) {
                if ("PROCESSING".equals(m.scanStatus())) {
                    scanner.scan(m.id());
                }
            }
        }
        if (Boolean.TRUE.equals(tx.execute(s -> decide(reviewId)))) {
            ai.ask(held, reviewId);
        }
    }

    /** @return true when the AI is to be asked about a suspicious word, after this transaction */
    private boolean decide(long reviewId) {
        ReviewState review = repository.review(reviewId, true).orElse(null);
        if (review == null || !"PROCESSING".equals(review.status())) {
            return false;
        }
        List<MediaState> files = repository.mediaStates(reviewId);
        List<Long> rejected = files.stream().filter(m -> "REJECTED".equals(m.scanStatus())).map(MediaState::id).toList();
        List<Long> attached = files.stream().map(MediaState::id).toList();
        Optional<String> refusal = gate.refusal(attached, review.content());
        if (refusal.isEmpty() && !rejected.isEmpty()) {
            refusal = scanner.rejectionReason(rejected).or(() -> Optional.of("ảnh hoặc video vi phạm Quy tắc cộng đồng"));
            media.discard(rejected);
        }
        if (refusal.isPresent()) {
            repository.setStatus(reviewId, "PROCESSING", "REJECTED");
            gate.close(HoldGate.REVIEW, reviewId);
            tellRejected(review, refusal.get());
            return false;
        }
        if (!files.stream().allMatch(m -> "PASSED".equals(m.scanStatus()))) {
            return false;
        }
        Ruling ruling = gate.rule(HoldGate.REVIEW, reviewId, review.authorId(), attached, review.content());
        if (ruling.verdict() == Verdict.PUBLISH) {
            if (ruling.hold() != null) {
                held.find(reviewId, true).ifPresent(r -> held.publish(r, false));
            } else if (repository.setStatus(reviewId, "PROCESSING", "PUBLISHED")) {
                tellPublished(review, awardOnce(review.authorId(), reviewId));
            }
        }
        return ruling.verdict() == Verdict.ASK_AI;
    }

    private void tellRejected(ReviewState review, String reason) {
        notifications.send(review.authorId(), NotificationService.CONTENT_REJECTED,
                "Review “" + eventTitle(review) + "” chưa được đăng vì " + reason + ". Bạn có thể sửa review rồi gửi lại.",
                "REVIEW", review.id());
    }

    /** {@code paid}: first publication; otherwise an edit of a review that was published before went through. */
    private void tellPublished(ReviewState review, boolean paid) {
        String text = paid
                ? "Review “" + eventTitle(review) + "” đã qua kiểm duyệt ảnh/video và đã được đăng. +"
                        + PointService.REVIEW + " điểm."
                : "Bản sửa review “" + eventTitle(review) + "” đã qua kiểm duyệt ảnh/video và đã được đăng.";
        notifications.send(review.authorId(), NotificationService.CONTENT_PUBLISHED, text, "REVIEW", review.id());
    }

    private String eventTitle(ReviewState review) {
        return repository.event(review.eventId()).map(EventRepository.EventRow::title).orElse("sự kiện");
    }

    /**
     * The review's points ({@link PointService#REVIEW}), paid the first time it is published and never again.
     *
     * @return true when the points were paid now
     */
    boolean awardOnce(long authorId, long reviewId) {
        return awardOnce(repository, points, authorId, reviewId);
    }

    static boolean awardOnce(EventRepository repository, PointService points, long authorId, long reviewId) {
        if (repository.reviewAwarded(reviewId)) {
            return false;
        }
        points.add(authorId, PointService.REVIEW, AWARD_REASON, "REVIEW", reviewId);
        return true;
    }
}
