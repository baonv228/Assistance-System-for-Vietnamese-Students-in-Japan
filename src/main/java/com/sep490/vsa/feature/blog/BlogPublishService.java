package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.blog.BlogWriteRepository.MediaState;
import com.sep490.vsa.feature.blog.BlogWriteRepository.PendingBlog;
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
import java.util.Locale;
import java.util.Optional;

/**
 * Second half of UC-11 for posts with photos or a video, and for posts that hold a suspicious word. The post waits in
 * PROCESSING (only its author sees it) while each file is scanned ({@link MediaScanService}). Then:
 * <ul>
 *   <li>every file passed → the post becomes PUBLISHED, the author earns the post's points now and is notified
 *       ({@code CONTENT_PUBLISHED});</li>
 *   <li>a file failed → the post becomes REJECTED, the failed files are deleted and the author is notified
 *       ({@code CONTENT_REJECTED}, with the reason);</li>
 *   <li>the scanner could not answer → the post stays PROCESSING and the retry job tries again.</li>
 * </ul>
 * Before the files are scanned and again right before the post is published, its title and text are checked against
 * the banned keywords as they are now (prostitution, gambling…: an Admin may have added one, or a new release a whole
 * list, since the post was sent). A post holding one becomes REJECTED without scanning its files, and the author is
 * told which keyword.
 * <p>
 * A post whose files all passed but that holds a suspicious word, in its text or in the text read from a file, stays
 * PROCESSING until the AI or a Moderator decides ({@link HoldGate}). The AI is asked after the transaction. The retry
 * job looks at these posts too ({@link HeldRecheck} at those a Moderator decides): a word that left the list lets them
 * through, one that became a BLOCK word refuses them.
 * The scan starts right after the post is saved ({@link #scanSoon}); {@link #retryPending} picks up anything
 * left over (scanner down, server restarted in the middle).
 */
@Service
public class BlogPublishService {

    private static final Logger log = LoggerFactory.getLogger(BlogPublishService.class);
    private static final int RETRY_BATCH = 20;

    private final BlogWriteRepository repository;
    private final MediaScanService scanner;
    private final MediaService media;
    private final HoldGate gate;
    private final HoldAiStep ai;
    private final HeldPosts held;
    private final HeldRecheck recheck;
    private final PointService points;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;
    /** The job and the after-commit scan do not work on the same post at once. */
    private final Turnstile oneAtATime = new Turnstile();
    /** The retry job's place in the waiting posts: the last id of its previous page, 0 to start from the oldest. */
    private volatile long retryAfter;

    public BlogPublishService(BlogWriteRepository repository, MediaScanService scanner, MediaService media,
                              HoldGate gate, HoldAiStep ai, HeldPosts held, PointService points,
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
        // What is read after waiting for the post's lock is what the others saved (a hold, a scan result)
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    /** Called after a post that must wait (media, a suspicious word) is committed; runs on a background thread. */
    @Async
    public void scanSoon(long blogId) {
        process(blogId);
    }

    /**
     * Every 2 minutes: the next {@value #RETRY_BATCH} posts still PROCESSING one minute after they were sent. Each run
     * goes on after the last post of the previous one and starts again from the oldest after a short page, so every
     * waiting post is tried within a few runs however many others stay stuck. Posts that only wait for a Moderator are
     * not among them: they are looked at first, which is quick, in pages of their own.
     */
    @Scheduled(fixedDelayString = "${app.moderation.retry-delay-ms:120000}",
            initialDelayString = "${app.moderation.retry-initial-delay-ms:30000}")
    public void retryPending() {
        Instant before = clock.instant().minus(Duration.ofMinutes(1));
        recheck.run((after, limit) -> repository.processingBlogIds(before, after, limit, true), this::process);
        List<Long> ids = gate.ready() ? repository.processingBlogIds(before, retryAfter, RETRY_BATCH, false)
                : repository.processingBlogIds(before, retryAfter, RETRY_BATCH);
        retryAfter = ids.size() < RETRY_BATCH ? 0 : ids.get(ids.size() - 1);
        for (Long id : ids) {
            try {
                process(id);
            } catch (RuntimeException e) {
                log.warn("Scan of post {} failed: {}", id, e.getMessage());
            }
        }
    }

    /**
     * Scans the post's files that still wait, then publishes, holds or rejects the post when all have an answer. A post
     * holding a banned keyword is rejected without scanning its files.
     */
    public void process(long blogId) {
        oneAtATime.run(blogId, () -> round(blogId));
    }

    private void round(long blogId) {
        PendingBlog blog = repository.pendingBlog(blogId).orElse(null);
        if (blog == null || !"PROCESSING".equals(blog.status())) {
            return;
        }
        if (gate.refusal(List.of(), blog.title(), blog.content()).isEmpty()) {
            for (MediaState m : repository.mediaStates(blogId)) {
                if ("PROCESSING".equals(m.scanStatus())) {
                    scanner.scan(m.id());
                }
            }
        }
        if (Boolean.TRUE.equals(tx.execute(s -> decide(blogId)))) {
            ai.ask(held, blogId);
        }
    }

    /** @return true when the AI is to be asked about a suspicious word, after this transaction */
    private boolean decide(long blogId) {
        PendingBlog blog = repository.lockBlog(blogId).orElse(null);
        if (blog == null || !"PROCESSING".equals(blog.status())) {
            return false;
        }
        List<MediaState> files = repository.mediaStates(blogId);
        List<Long> rejected = files.stream().filter(m -> "REJECTED".equals(m.scanStatus())).map(MediaState::id).toList();
        List<Long> attached = files.stream().map(MediaState::id).toList();
        // The text once more under the lock: a keyword the Admin added during the scan still keeps the post back
        Optional<String> refusal = gate.refusal(attached, blog.title(), blog.content());
        if (refusal.isEmpty() && !rejected.isEmpty()) {
            refusal = scanner.rejectionReason(rejected).or(() -> Optional.of("ảnh hoặc video vi phạm Quy tắc cộng đồng"));
            media.discard(rejected);
        }
        if (refusal.isPresent()) {
            repository.setStatus(blogId, "PROCESSING", "REJECTED");
            gate.close(HoldGate.BLOG, blogId);
            tellRejected(blog, refusal.get());
            return false;
        }
        if (!files.stream().allMatch(m -> "PASSED".equals(m.scanStatus()))) {
            return false;
        }
        Ruling ruling = gate.rule(HoldGate.BLOG, blogId, blog.authorId(), attached, blog.title(), blog.content());
        if (ruling.verdict() == Verdict.PUBLISH) {
            if (ruling.hold() != null) {
                held.find(blogId, true).ifPresent(post -> held.publish(post, false));
            } else if (repository.setStatus(blogId, "PROCESSING", "PUBLISHED")) {
                tellPublished(blog, awardOnce(blog.authorId(), blogId));
            }
        }
        return ruling.verdict() == Verdict.ASK_AI;
    }

    private void tellRejected(PendingBlog blog, String reason) {
        notifications.send(blog.authorId(), NotificationService.CONTENT_REJECTED,
                what(blog) + " “" + blog.title() + "” chưa được đăng vì " + reason + ". Bạn có thể sửa bài rồi gửi lại.",
                refType(blog), blog.id());
    }

    /**
     * The scan passed: the post is public now. {@code paid}: it earned its points now, so this is its first
     * publication; otherwise an edit of a post that was published before (with new photos or a video) went through.
     */
    private void tellPublished(PendingBlog blog, boolean paid) {
        String text = paid
                ? what(blog) + " “" + blog.title() + "” đã qua kiểm duyệt ảnh/video và đã được đăng. +"
                        + PointService.BLOG_POST + " điểm."
                : "Bản sửa " + what(blog).toLowerCase(Locale.ROOT) + " “" + blog.title()
                        + "” đã qua kiểm duyệt ảnh/video và đã được đăng.";
        notifications.send(blog.authorId(), NotificationService.CONTENT_PUBLISHED, text, refType(blog), blog.id());
    }

    private static String what(PendingBlog blog) {
        return "QA".equals(blog.type()) ? "Câu hỏi" : "Bài viết";
    }

    private static String refType(PendingBlog blog) {
        return "QA".equals(blog.type()) ? "QUESTION" : "BLOG";
    }

    /**
     * The post's points ({@link PointService#BLOG_POST}), paid the first time it is published and never again:
     * an edited post that is scanned and published a second time, or a rejected post fixed later, earns nothing more.
     *
     * @return true when the points were paid now
     */
    boolean awardOnce(long authorId, long blogId) {
        return awardOnce(repository, points, authorId, blogId);
    }

    static boolean awardOnce(BlogWriteRepository repository, PointService points, long authorId, long blogId) {
        if (repository.postAwarded(blogId)) {
            return false;
        }
        points.add(authorId, PointService.BLOG_POST, "BLOG_CREATED", "BLOG", blogId);
        return true;
    }
}
