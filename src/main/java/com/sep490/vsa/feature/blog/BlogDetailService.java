package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Author;
import com.sep490.vsa.feature.blog.BlogDetailDtos.BlogDetail;
import com.sep490.vsa.feature.blog.BlogDetailDtos.CommentNode;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Viewer;
import com.sep490.vsa.feature.blog.BlogDetailRepository.BlogRow;
import com.sep490.vsa.feature.blog.BlogDetailRepository.CommentRow;
import com.sep490.vsa.feature.blog.BlogDtos.Rating;
import com.sep490.vsa.feature.blog.BlogDtos.Tag;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.report.ContentReportService;
import com.sep490.vsa.feature.user.Ranks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * UC-10 View Blog Details: the post, its author, media and comment tree, and what the viewer may do.
 * Posts and questions share this code; each page asks for its own kind (POST for Blog, QA for Hỏi-Đáp), so a
 * question never opens as a blog post and the reverse.
 */
@Service
@Transactional(readOnly = true)
public class BlogDetailService {

    /** MSG19, shown for a post that does not exist, was removed or was deleted. */
    static final String NOT_FOUND = "Không tìm thấy nội dung bạn yêu cầu. Bài viết có thể đã bị gỡ hoặc đã bị xóa.";

    private final BlogDetailRepository repository;
    private final BlogFeedRepository feedRepository;
    private final ContentReportService reports;
    private final HoldGate gate;
    private final String mediaBaseUrl;

    public BlogDetailService(BlogDetailRepository repository, BlogFeedRepository feedRepository,
                             ContentReportService reports, HoldGate gate,
                             @Value("${app.media.public-base-url:/media/}") String mediaBaseUrl) {
        this.repository = repository;
        this.feedRepository = feedRepository;
        this.reports = reports;
        this.gate = gate;
        this.mediaBaseUrl = mediaBaseUrl;
    }

    /**
     * @param kind POST or QA; null accepts either (used after comment actions, which are shared by both pages)
     */
    public BlogDetail detail(long blogId, AppUserPrincipal me, String kind) {
        Long viewerId = me == null ? null : me.id();
        BlogRow blog = repository.findBlog(blogId)
                .filter(b -> kind == null || kind.equals(b.type()))
                .filter(b -> canSee(b, viewerId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        boolean author = blog.authorId().equals(viewerId);

        List<CommentRow> rows = repository.comments(blogId);
        Set<Long> userIds = new HashSet<>();
        userIds.add(blog.authorId());
        rows.forEach(r -> userIds.add(r.authorId()));
        Map<Long, List<Tag>> tags = feedRepository.tagsOf(userIds);

        // The best answer only counts while everyone sees it (published, by an active account), for its writer too
        Long best = rows.stream().filter(r -> r.id().equals(blog.bestCommentId()) && CommentTree.visible(r, null))
                .findFirst().map(CommentRow::id).orElse(null);
        Set<Long> liked = viewerId == null ? Set.of() : repository.likedComments(blogId, viewerId);
        int ratingMin = feedRepository.ratingMinCount();
        Map<Long, Ratings.Sum> commentRatings = rows.isEmpty() ? Map.of() : repository.commentRatings(blogId);
        Map<Long, Integer> myCommentStars = viewerId == null || rows.isEmpty() ? Map.of()
                : repository.myCommentStars(blogId, viewerId);
        List<Long> waiting = rows.stream()
                .filter(r -> r.authorId().equals(viewerId) && "PROCESSING".equals(r.status())).map(CommentRow::id).toList();
        // Order (CommentOrder): best answer, then 4–5★ ratings once the average shows, then oldest; same for everyone
        List<CommentNode> comments = CommentTree.build(rows, viewerId, best, liked,
                r -> new Author(r.authorId(), r.authorName(), r.avatarUrl(),
                        tags.getOrDefault(r.authorId(), List.of()), rankName(r.authorPoints())),
                r -> Ratings.fromSum(commentRatings.get(r.id()), ratingMin, myCommentStars.get(r.id())),
                r -> Ratings.helpfulForOrder(commentRatings.get(r.id()), ratingMin),
                gate.keywords(HoldGate.COMMENT, waiting));

        boolean published = "PUBLISHED".equals(blog.status());
        boolean member = me != null && "USER".equals(me.role());
        Viewer viewer = new Viewer(me != null, author, member && published,
                viewerId != null && repository.likedBlog(blogId, viewerId),
                viewerId != null && repository.savedBlog(blogId, viewerId));

        return new BlogDetail(blog.id(), blog.type(), blog.status(), blog.pinned(), blog.edited(), blog.title(),
                blog.content(),
                new Author(blog.authorId(), blog.authorName(), blog.avatarUrl(),
                        tags.getOrDefault(blog.authorId(), List.of()), rankName(blog.authorPoints())),
                feedRepository.topicsOf(List.of(blogId)).getOrDefault(blogId, List.of()),
                feedRepository.placesOf(List.of(blogId)).getOrDefault(blogId, List.of()),
                repository.media(blogId, author, mediaBaseUrl),
                blog.likeCount(), blog.commentCount(), best, blog.createdAt(), viewer, comments,
                reports.reasons(), postRating(blog, viewerId, ratingMin),
                author && "PROCESSING".equals(blog.status()) ? gate.keyword(HoldGate.BLOG, blogId).orElse(null) : null);
    }

    /**
     * The keyword the viewer's comment waits for approval because of, read from the page just built for its answer;
     * null when the comment is published (the AI may have let it through already).
     */
    static String heldComment(BlogDetail detail, long commentId) {
        return held(detail.comments(), commentId);
    }

    private static String held(List<CommentNode> comments, long commentId) {
        for (CommentNode c : comments) {
            String keyword = c.id() == commentId ? c.held() : held(c.replies(), commentId);
            if (keyword != null) {
                return keyword;
            }
        }
        return null;
    }

    /**
     * The post's own stars with the bars ({@link Ratings}); null for a question, which is not rated (RT-05: its
     * answers, comments and replies keep theirs). Rating rows a question got before that decision stay, unread.
     */
    private Rating postRating(BlogRow blog, Long viewerId, int ratingMin) {
        if (!BlogActionService.RATED_KIND.equals(blog.type())) {
            return null;
        }
        return Ratings.fromStars(repository.blogStars(blog.id()), ratingMin,
                viewerId == null ? null : repository.myBlogStars(blog.id(), viewerId));
    }

    /**
     * Everyone sees a published post. The author also sees their own post while its media is scanned or it waits for
     * approval (PROCESSING), after it was hidden by reports (HIDDEN) or refused (REJECTED), with a note.
     * A post removed by a Moderator (REMOVED) is not shown here; its author is notified and can appeal.
     * The post of a locked or deleted account is shown to nobody ({@link ActiveAuthors}), whatever its status.
     */
    static boolean canSee(BlogRow blog, Long viewerId) {
        if (!blog.authorActive()) {
            return false;
        }
        return switch (blog.status()) {
            case "PUBLISHED" -> true;
            case "PROCESSING", "HIDDEN", "REJECTED" -> blog.authorId().equals(viewerId);
            default -> false;
        };
    }

    /** The rank name shown next to an author (names only: a rank never changes the order); "Người mới" below all. */
    static String rankName(int points) {
        return Ranks.nameOrDefault(points);
    }
}
