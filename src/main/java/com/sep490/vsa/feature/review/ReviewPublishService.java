package com.sep490.vsa.feature.review;

import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.moderation.MediaScanService;
import com.sep490.vsa.feature.moderation.hold.HeldRecheck;
import com.sep490.vsa.feature.moderation.hold.HoldAiStep;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Ruling;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Verdict;
import com.sep490.vsa.feature.moderation.hold.Turnstile;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.review.ReviewRepository.AttachedMedia;
import com.sep490.vsa.feature.review.ReviewRepository.PlaceRef;
import com.sep490.vsa.feature.review.ReviewRepository.ReviewRow;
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
 * Second half of UC-U16 / UC-U17 for reviews with photos or a video, like posts (BlogPublishService). The review waits
 * in PROCESSING (only its author sees it) while each file is scanned. Then every file passed → PUBLISHED, the author
 * earns the review's points (once) and is notified; a file failed → REJECTED, the failed files are deleted and the
 * author is notified to edit the review; the scanner could not answer → it stays PROCESSING and the retry job tries
 * again. The text is checked against the banned keywords as they are now before the files are scanned and again right
 * before publishing (a keyword may be added while the review waits), like posts and event reviews; a hit → REJECTED
 * without scanning. A review that holds a suspicious word waits here too, until the AI or a Moderator decides ({@link
 * HoldGate}). Only place reviews: event reviews share the table and have their own job (EventReviewPublishService).
 */
@Service
public class ReviewPublishService {

    private static final Logger log = LoggerFactory.getLogger(ReviewPublishService.class);
    private static final int RETRY_BATCH = 20;

    private final ReviewRepository repository;
    private final MediaScanService scanner;
    private final MediaService media;
    private final HoldGate gate;
    private final HoldAiStep ai;
    private final HeldPlaceReviews held;
    private final HeldRecheck recheck;
    private final PointService points;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Turnstile oneAtATime = new Turnstile();
    /** The retry job's place among the waiting reviews: the last id of its previous page, 0 from the oldest. */
    private volatile long retryAfter;

    public ReviewPublishService(ReviewRepository repository, MediaScanService scanner, MediaService media,
                                HoldGate gate, HoldAiStep ai, HeldPlaceReviews held, PointService points,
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
     * Every 2 minutes: the next place reviews still PROCESSING one minute after they were sent (not event reviews),
     * page by page like the blog job; those that only wait for a Moderator in pages of their own ({@link HeldRecheck}).
     */
    @Scheduled(fixedDelayString = "${app.moderation.retry-delay-ms:120000}",
            initialDelayString = "${app.moderation.retry-initial-delay-ms:30000}")
    public void retryPending() {
        Instant before = clock.instant().minus(Duration.ofMinutes(1));
        recheck.run((after, limit) -> repository.processingIds(before, after, limit, true), this::process);
        List<Long> ids = gate.ready() ? repository.processingIds(before, retryAfter, RETRY_BATCH, false)
                : repository.processingIds(before, retryAfter, RETRY_BATCH);
        retryAfter = ids.size() < RETRY_BATCH ? 0 : ids.get(ids.size() - 1);
        for (Long id : ids) {
            try {
                process(id);
            } catch (RuntimeException e) {
                log.warn("Scan of review {} failed: {}", id, e.getMessage());
            }
        }
    }

    public void process(long reviewId) {
        oneAtATime.run(reviewId, () -> round(reviewId));
    }

    private void round(long reviewId) {
        ReviewRow review = repository.review(reviewId, false).orElse(null);
        if (review == null || review.placeId() == null || !"PROCESSING".equals(review.status())) {
            return;
        }
        if (gate.refusal(List.of(), review.content()).isEmpty()) {
            for (AttachedMedia m : repository.media(reviewId)) {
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
        ReviewRow review = repository.review(reviewId, true).orElse(null);
        if (review == null || review.placeId() == null || !"PROCESSING".equals(review.status())) {
            return false;
        }
        List<AttachedMedia> files = repository.media(reviewId);
        List<Long> rejected = files.stream().filter(m -> "REJECTED".equals(m.scanStatus()))
                .map(AttachedMedia::id).toList();
        List<Long> attached = files.stream().map(AttachedMedia::id).toList();
        Optional<String> refusal = gate.refusal(attached, review.content());
        if (refusal.isEmpty() && !rejected.isEmpty()) {
            refusal = scanner.rejectionReason(rejected).or(() -> Optional.of("ảnh hoặc video vi phạm Quy tắc cộng đồng"));
            repository.unlinkMedia(reviewId, rejected);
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
                Optional<PlaceRef> place = repository.place(review.placeId());
                notifications.send(review.authorId(), NotificationService.CONTENT_PUBLISHED,
                        publishedText(place.map(p -> " về “" + p.name() + "”").orElse(""),
                                awardOnce(review.authorId(), reviewId),
                                place.map(p -> "PENDING".equals(p.status())).orElse(false)), "REVIEW", reviewId);
            }
        }
        return ruling.verdict() == Verdict.ASK_AI;
    }

    private void tellRejected(ReviewRow review, String reason) {
        String place = repository.place(review.placeId()).map(p -> " về “" + p.name() + "”").orElse("");
        notifications.send(review.authorId(), NotificationService.CONTENT_REJECTED,
                "Review" + place + " chưa được đăng vì " + reason + ". Bạn có thể sửa review rồi gửi lại.",
                "REVIEW", review.id());
    }

    /**
     * "Review về “X” đã qua kiểm duyệt ảnh/video và đã được đăng. +10 điểm." Not paid now: an edit of a review that was
     * published before. A review of the author's own pin waiting for a Moderator is shown to others only once the pin
     * is approved.
     */
    static String publishedText(String about, boolean paid, boolean pendingPin) {
        String review = (paid ? "Review" : "Bản sửa review") + (pendingPin ? " đầu tiên" : "") + about;
        String shown = pendingPin
                ? " đã qua kiểm duyệt ảnh/video. Review sẽ hiển thị cho mọi người khi ghim được Moderator duyệt."
                : " đã qua kiểm duyệt ảnh/video và đã được đăng.";
        return review + shown + (paid ? " +" + PointService.REVIEW + " điểm." : "");
    }

    /**
     * +10 the first time the review is published, never again (an edited or re-sent review earns nothing more).
     *
     * @return true when the points were paid now
     */
    boolean awardOnce(long authorId, long reviewId) {
        return awardOnce(repository, points, authorId, reviewId);
    }

    static boolean awardOnce(ReviewRepository repository, PointService points, long authorId, long reviewId) {
        if (repository.awarded(reviewId)) {
            return false;
        }
        points.add(authorId, PointService.REVIEW, "REVIEW_CREATED", "REVIEW", reviewId);
        return true;
    }
}
