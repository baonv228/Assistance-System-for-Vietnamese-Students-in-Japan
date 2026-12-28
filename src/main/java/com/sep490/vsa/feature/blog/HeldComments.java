package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.blog.BlogDetailRepository.BlogRow;
import com.sep490.vsa.feature.blog.BlogDetailRepository.CommentRow;
import com.sep490.vsa.feature.moderation.hold.HeldContent;
import com.sep490.vsa.feature.moderation.hold.HeldItem;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.notification.NotificationService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Comments, answers and replies waiting for approval ({@link HoldGate}): how they are read, published and refused. */
@Component
class HeldComments implements HeldContent {

    private final BlogDetailRepository repository;
    private final NotificationService notifications;

    HeldComments(BlogDetailRepository repository, NotificationService notifications) {
        this.repository = repository;
        this.notifications = notifications;
    }

    @Override
    public String type() {
        return HoldGate.COMMENT;
    }

    /** With {@code lock} the post row and then the comment row are locked, as every action on a comment does. */
    @Override
    public Optional<HeldItem> find(long id, boolean lock) {
        CommentRow comment = repository.findComment(id).orElse(null);
        if (comment == null) {
            return Optional.empty();
        }
        BlogRow blog = (lock ? repository.lockBlog(comment.blogId()) : repository.findBlog(comment.blogId()))
                .orElse(null);
        if (lock) {
            comment = repository.lockComment(id).orElse(null);
        }
        if (blog == null || comment == null) {
            return Optional.empty();
        }
        return Optional.of(new HeldItem(HoldGate.COMMENT, id,
                "QA".equals(blog.type()) && comment.parentId() == null ? "ANSWER" : "COMMENT", comment.authorId(),
                comment.authorName(), comment.status(), null, comment.content(), blog.title(),
                comment.authorActive() && "PUBLISHED".equals(blog.status()), List.of()));
    }

    /** The comment counts from now on; the post's author and the comment it answers hear of it once. */
    @Override
    public void publish(HeldItem item, boolean announced) {
        CommentRow comment = repository.findComment(item.id()).orElse(null);
        BlogRow blog = comment == null ? null : repository.findBlog(comment.blogId()).orElse(null);
        if (blog == null || !repository.setCommentStatus(item.id(), "PROCESSING", "PUBLISHED")) {
            return;
        }
        repository.recountComments(blog.id());
        notifications.send(item.authorId(), NotificationService.CONTENT_PUBLISHED,
                named(item) + " đã được duyệt và đã được đăng.", BlogActionService.refType(blog), blog.id());
        if (!announced) {
            CommentRow parent = comment.parentId() == null ? null
                    : repository.findComment(comment.parentId()).orElse(null);
            announce(notifications, blog, item.authorId(), item.authorName(), comment.parentId() != null, parent);
        }
    }

    @Override
    public void refuse(HeldItem item, String why) {
        repository.setCommentStatus(item.id(), "PROCESSING", "REJECTED");
        CommentRow comment = repository.findComment(item.id()).orElseThrow();
        BlogRow blog = repository.findBlog(comment.blogId()).orElseThrow();
        notifications.send(item.authorId(), NotificationService.CONTENT_REJECTED,
                named(item) + " chưa được đăng" + why + " Bạn có thể sửa rồi gửi lại.",
                BlogActionService.refType(blog), blog.id());
    }

    private static String named(HeldItem item) {
        return ("ANSWER".equals(item.kind()) ? "Câu trả lời" : "Bình luận") + " của bạn ở “" + item.about() + "”";
    }

    /**
     * NEW_COMMENT notifications of a comment, answer or reply shown for the first time: to the post's author, and to
     * the author of the comment it answers while that one is shown. Nobody is told about their own.
     *
     * @param reply  it answers another comment
     * @param parent that comment; null when there is none (any more)
     */
    static void announce(NotificationService notifications, BlogRow blog, long writerId, String writer, boolean reply,
                         CommentRow parent) {
        String word = "QA".equals(blog.type()) && !reply ? "trả lời câu hỏi" : "bình luận bài";
        if (blog.authorId() != writerId) {
            notifications.send(blog.authorId(), NotificationService.NEW_COMMENT,
                    writer + " đã " + word + " “" + blog.title() + "” của bạn.", BlogActionService.refType(blog),
                    blog.id());
        }
        if (parent != null && BlogActionService.shown(parent) && parent.authorId() != writerId
                && !parent.authorId().equals(blog.authorId())) {
            notifications.send(parent.authorId(), NotificationService.NEW_COMMENT,
                    writer + " đã trả lời bình luận của bạn trong “" + blog.title() + "”.",
                    BlogActionService.refType(blog), blog.id());
        }
    }
}
