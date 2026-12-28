package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.blog.BlogDetailRepository.BlogRow;
import com.sep490.vsa.feature.moderation.hold.HeldContent;
import com.sep490.vsa.feature.moderation.hold.HeldItem;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.user.PointService;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Posts and questions waiting for approval ({@link HoldGate}): how they are read, published and refused. */
@Component
class HeldPosts implements HeldContent {

    private final BlogDetailRepository repository;
    private final BlogWriteRepository writes;
    private final PointService points;
    private final NotificationService notifications;

    HeldPosts(BlogDetailRepository repository, BlogWriteRepository writes, PointService points,
              NotificationService notifications) {
        this.repository = repository;
        this.writes = writes;
        this.points = points;
        this.notifications = notifications;
    }

    @Override
    public String type() {
        return HoldGate.BLOG;
    }

    @Override
    public Optional<HeldItem> find(long id, boolean lock) {
        return (lock ? repository.lockBlog(id) : repository.findBlog(id)).map(b -> new HeldItem(HoldGate.BLOG, id,
                b.type(), b.authorId(), b.authorName(), b.status(), b.title(), b.content(), b.title(),
                b.authorActive(), writes.mediaStates(id).stream()
                .map(m -> new HeldItem.File(m.id(), m.scanStatus())).toList()));
    }

    /** The post's points are paid the first time it is published, never again (as after a scan). */
    @Override
    public void publish(HeldItem post, boolean announced) {
        if (!writes.setStatus(post.id(), "PROCESSING", "PUBLISHED")) {
            return;
        }
        boolean paid = BlogPublishService.awardOnce(writes, points, post.authorId(), post.id());
        notifications.send(post.authorId(), NotificationService.CONTENT_PUBLISHED, named(post)
                + " đã được duyệt và đã được đăng." + (paid ? " +" + PointService.BLOG_POST + " điểm." : ""),
                refType(post), post.id());
    }

    @Override
    public void refuse(HeldItem post, String why) {
        writes.setStatus(post.id(), "PROCESSING", "REJECTED");
        notifications.send(post.authorId(), NotificationService.CONTENT_REJECTED,
                named(post) + " chưa được đăng" + why + " Bạn có thể sửa rồi gửi lại.", refType(post),
                post.id());
    }

    private static String named(HeldItem post) {
        return ("QA".equals(post.kind()) ? "Câu hỏi" : "Bài viết") + " “" + post.title() + "”";
    }

    /** As {@link BlogActionService#refType(BlogRow)}. */
    private static String refType(HeldItem post) {
        return "QA".equals(post.kind()) ? "QUESTION" : "BLOG";
    }
}
