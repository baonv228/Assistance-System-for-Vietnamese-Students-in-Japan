package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Author;
import com.sep490.vsa.feature.blog.BlogDetailDtos.BlogDetail;
import com.sep490.vsa.feature.blog.BlogDetailDtos.CommentNode;
import com.sep490.vsa.feature.blog.BlogDetailRepository.BlogRow;
import com.sep490.vsa.feature.blog.BlogDetailRepository.CommentRow;
import com.sep490.vsa.feature.blog.BlogDetailRepository.RankRow;
import com.sep490.vsa.feature.report.ContentReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestClassOrder;
import org.junit.jupiter.api.TestMethodOrder;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The order of comments and answers ({@link CommentOrder}, {@code docs/contribution/xep-hang-binh-luan.md} section 12,
 * TC-CR-01 → TC-CR-15): best answer, then ratings of 4–5 stars counted once the comment has {@code rating_min_count}
 * ratings, then oldest first, then lowest id; replies oldest first. Rank, points and likes never count.
 * <p>
 * No database: TC-CR-01 → TC-CR-12 call {@link CommentTree#build} with the helpful function built as
 * {@link BlogDetailService} builds it ({@link Ratings#helpfulForOrder} over a map of {@link Ratings.Sum}, minimum 3);
 * TC-CR-13 → TC-CR-15 go through {@link BlogDetailService} with mocked repositories.
 * Rank table: "Senpai tin cậy" from 300 points, "Người chỉ đường" from 100, "Người mới" from 0.
 */
@TestClassOrder(ClassOrderer.DisplayName.class)
@DisplayName("CommentOrder – Thứ tự bình luận và câu trả lời (TC-CR-01 → TC-CR-15)")
class CommentOrderTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");
    private static final int MIN = 3;
    private static final List<RankRow> RANKS = List.of(new RankRow("Senpai tin cậy", 300),
            new RankRow("Người chỉ đường", 100), new RankRow("Người mới", 0));

    // ---------------------------------------------------------------- helpers

    /** A top-level comment or reply, {@code minute} minutes after T0, by an active account, without likes. */
    private static CommentRow row(long id, Long parent, long author, int points, String status, int minute) {
        return row(id, parent, author, points, status, T0.plus(Duration.ofMinutes(minute)), "ACTIVE", 0);
    }

    private static CommentRow row(long id, Long parent, long author, int points, String status, Instant at,
                                  String authorStatus, int likes) {
        return new CommentRow(id, 1L, parent, author, "User " + author, null, points, authorStatus, "Bình luận " + id,
                status, false, likes, at);
    }

    /** {@code helpful} ratings of 5★, then {@code others} of 1★: {@code helpful + others} ratings in all. */
    private static Ratings.Sum rated(int helpful, int others) {
        return new Ratings.Sum(helpful + others, 5L * helpful + others, helpful);
    }

    /** The tree as the post page builds it: stars and order from the same sums, minimum {@link #MIN}. */
    private static List<CommentNode> build(List<CommentRow> rows, Long viewer, Long best,
                                           Map<Long, Ratings.Sum> ratings) {
        return build(rows, viewer, best, ratings, MIN);
    }

    private static List<CommentNode> build(List<CommentRow> rows, Long viewer, Long best,
                                           Map<Long, Ratings.Sum> ratings, int minCount) {
        return CommentTree.build(rows, viewer, best, Set.of(),
                r -> new Author(r.authorId(), r.authorName(), null, List.of(),
                        BlogDetailService.rankName(RANKS, r.authorPoints())),
                r -> Ratings.fromSum(ratings.get(r.id()), minCount, null),
                r -> Ratings.helpfulForOrder(ratings.get(r.id()), minCount));
    }

    private static List<Long> ids(List<CommentNode> nodes) {
        return nodes.stream().map(CommentNode::id).toList();
    }

    private static CommentNode node(List<CommentNode> nodes, long id) {
        return nodes.stream().filter(n -> n.id() == id).findFirst().orElseThrow();
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("1. CommentTree – các kịch bản S01 → S10 (TC-CR-01 → TC-CR-12)")
    class Scenarios {

        @Test
        @DisplayName("TC-CR-01 S01: người mới 10 lượt hữu ích đứng trước Senpai 5 lượt, trên Hỏi-Đáp và Blog")
        void tcCr01_moreHelpfulRatingsComeFirst() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 5000, "PUBLISHED", 1),      // Senpai, posted first
                    row(2, null, 12, 0, "PUBLISHED", 2),         // newcomer
                    row(3, null, 13, 0, "PUBLISHED", 3));        // the best answer on the question
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(5, 0), 2L, rated(10, 0));

            List<CommentNode> question = build(rows, null, 3L, ratings);
            assertThat(ids(question)).containsExactly(3L, 2L, 1L);
            assertThat(question.get(2).author().rankName()).isEqualTo("Senpai tin cậy");

            List<CommentNode> post = build(rows, null, null, ratings);
            assertThat(ids(post)).containsExactly(2L, 1L, 3L);
        }

        @Test
        @DisplayName("TC-CR-02 S02: cùng 0 lượt, người mới đăng trước Senpai (Hỏi-Đáp): người mới đứng trước")
        void tcCr02_noRatingsNewcomerPostedFirst() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 350, "PUBLISHED", 2),       // Senpai, posted later
                    row(2, null, 12, 0, "PUBLISHED", 1));        // newcomer, posted first

            assertThat(ids(build(rows, null, null, Map.of()))).containsExactly(2L, 1L);
        }

        @Test
        @DisplayName("TC-CR-03 S03: cùng 5 lượt hữu ích, người mới đăng trước: người mới đứng trước (cấp bậc không xét)")
        void tcCr03_equalHelpfulNewcomerPostedFirst() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 400, "PUBLISHED", 2),       // Senpai, posted later
                    row(2, null, 12, 0, "PUBLISHED", 1));        // newcomer, posted first
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(5, 0), 2L, rated(5, 0));

            assertThat(ids(build(rows, null, null, ratings))).containsExactly(2L, 1L);
        }

        @Test
        @DisplayName("TC-CR-04 S04: 500 điểm và 5.000 điểm, cùng 5 lượt hữu ích, A (500) đăng trước: A đứng trước")
        void tcCr04_equalHelpfulOlderFirstWhateverThePoints() {
            List<CommentRow> rows = List.of(
                    row(2, null, 12, 5000, "PUBLISHED", 2),      // B
                    row(1, null, 11, 500, "PUBLISHED", 1));      // A
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(5, 0), 2L, rated(5, 0));

            assertThat(ids(build(rows, null, null, ratings))).containsExactly(1L, 2L);
        }

        @Test
        @DisplayName("TC-CR-05 S05: câu hay nhất 0 lượt đứng trước câu 100 lượt hữu ích")
        void tcCr05_bestAnswerBeforeAnyHelpfulCount() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 5000, "PUBLISHED", 1),
                    row(2, null, 12, 0, "PUBLISHED", 9));        // the best answer, posted last, never rated
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(100, 0));

            List<CommentNode> tree = build(rows, null, 2L, ratings);
            assertThat(ids(tree)).containsExactly(2L, 1L);
            assertThat(tree.get(0).best()).isTrue();
            assertThat(tree.get(1).best()).isFalse();
        }

        @Test
        @DisplayName("TC-CR-06 S06: Blog, cùng 5 lượt hữu ích, A đăng sau: B (đăng trước) đứng trước")
        void tcCr06_blogEqualHelpfulOlderFirst() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 5),         // A, posted later
                    row(2, null, 12, 0, "PUBLISHED", 1));        // B
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(5, 0), 2L, rated(5, 0));

            assertThat(ids(build(rows, null, null, ratings))).containsExactly(2L, 1L);
        }

        @Test
        @DisplayName("TC-CR-07 S07: cùng giây, khác id, đầu vào xáo trộn 20 lần: luôn id tăng dần, kết quả như nhau")
        void tcCr07_sameSecondIsOrderedById() {
            List<CommentRow> rows = new ArrayList<>(List.of(
                    row(9, null, 19, 0, "PUBLISHED", 1),
                    row(4, null, 14, 300, "PUBLISHED", 1),
                    row(7, null, 17, 0, "PUBLISHED", 1),
                    row(2, null, 12, 5000, "PUBLISHED", 1),
                    row(5, null, 15, 0, "PUBLISHED", 1),
                    row(30, 7L, 20, 0, "PUBLISHED", 2),
                    row(10, 7L, 21, 0, "PUBLISHED", 2)));
            Map<Long, Ratings.Sum> ratings = Map.of(9L, rated(3, 0), 4L, rated(3, 0));

            List<List<Long>> seen = new ArrayList<>();
            for (int seed = 0; seed < 20; seed++) {
                Collections.shuffle(rows, new Random(seed));
                List<CommentNode> tree = build(rows, null, null, ratings);
                assertThat(ids(tree)).as("seed %d", seed).containsExactly(4L, 9L, 2L, 5L, 7L);
                assertThat(ids(node(tree, 7).replies())).as("seed %d", seed).containsExactly(10L, 30L);
                seen.add(ids(tree));
            }
            assertThat(seen).allSatisfy(order -> assertThat(order).isEqualTo(seen.get(0)));
        }

        @Test
        @DisplayName("TC-CR-08 S08: mọi câu 0 lượt, nhiều cấp bậc: đúng thứ tự thời gian đăng")
        void tcCr08_noRatingsTimeOrderWhateverTheRanks() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 5000, "PUBLISHED", 4),
                    row(2, null, 12, 0, "PUBLISHED", 1),
                    row(3, null, 13, 300, "PUBLISHED", 5),
                    row(4, null, 14, 120, "PUBLISHED", 2),
                    row(5, null, 15, 299, "PUBLISHED", 3));

            assertThat(ids(build(rows, null, null, Map.of()))).containsExactly(2L, 4L, 5L, 1L, 3L);
        }

        @Test
        @DisplayName("TC-CR-09 S09: bình luận bị ẩn còn phản hồi và còn 3 lượt 5★: ô trống giữ chỗ theo thời gian; bị ẩn không phản hồi thì biến mất")
        void tcCr09_hiddenCommentWithRepliesKeepsItsPlaceByTime() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 0, "HIDDEN", 2),            // old ratings still in the table
                    row(3, 2L, 13, 0, "PUBLISHED", 3),
                    row(4, null, 14, 0, "PUBLISHED", 4),
                    row(5, null, 15, 0, "HIDDEN", 5));           // no reply: left out
            Map<Long, Ratings.Sum> ratings = Map.of(2L, new Ratings.Sum(3, 15, 3), 5L, rated(5, 0));

            List<CommentNode> tree = build(rows, null, null, ratings);
            assertThat(ids(tree)).containsExactly(1L, 2L, 4L);
            CommentNode placeholder = tree.get(1);
            assertThat(placeholder.removed()).isTrue();
            assertThat(placeholder.author()).isNull();
            assertThat(placeholder.content()).isEmpty();
            assertThat(placeholder.rating()).isNull();
            assertThat(ids(placeholder.replies())).containsExactly(3L);
        }

        @Test
        @DisplayName("TC-CR-10 S10: tác giả lên từ 299 tới 300 điểm (Senpai tin cậy): thứ tự không đổi")
        void tcCr10_crossingTheSenpaiThresholdChangesNothing() {
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(2, 1), 3L, rated(4, 0));
            List<CommentNode> before = build(List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 299, "PUBLISHED", 2),
                    row(3, null, 13, 0, "PUBLISHED", 3)), null, null, ratings);
            List<CommentNode> after = build(List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 300, "PUBLISHED", 2),
                    row(3, null, 13, 0, "PUBLISHED", 3)), null, null, ratings);

            assertThat(ids(before)).containsExactly(3L, 1L, 2L);
            assertThat(ids(after)).isEqualTo(ids(before));
            assertThat(node(before, 2).author().rankName()).isEqualTo("Người chỉ đường");
            assertThat(node(after, 2).author().rankName()).isEqualTo("Senpai tin cậy");
        }

        @Test
        @DisplayName("TC-CR-11 Ngưỡng 3 lượt: câu 2 lượt (5★, 5★) đứng sau câu 3 lượt (4★, 4★, 1★): 0 so với 2 lượt hữu ích")
        void tcCr11_helpfulCountsOnlyFromTheMinimum() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),         // 5★, 5★: under the minimum
                    row(2, null, 12, 0, "PUBLISHED", 2));        // 4★, 4★, 1★
            Map<Long, Ratings.Sum> ratings = Map.of(1L, new Ratings.Sum(2, 10, 2), 2L, new Ratings.Sum(3, 9, 2));

            List<CommentNode> tree = build(rows, null, null, ratings);
            assertThat(ids(tree)).containsExactly(2L, 1L);
            // The order agrees with what the page shows: no average yet for the first, 3,0 for the other
            assertThat(node(tree, 1).rating().average()).isNull();
            assertThat(node(tree, 1).rating().needed()).isEqualTo(1);
            assertThat(node(tree, 2).rating().average()).isEqualTo(3.0);
        }

        @Test
        @DisplayName("TC-CR-12 Phản hồi nhiều lượt hữu ích vẫn xếp cũ trước dưới bình luận cha; cha đổi chỗ thì kéo theo cả cây con")
        void tcCr12_repliesStayOldestFirstAndMoveWithTheirParent() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(11, 1L, 12, 0, "PUBLISHED", 2),
                    row(12, 1L, 13, 0, "PUBLISHED", 3),          // 10 helpful ratings: still after 11
                    row(111, 11L, 14, 0, "PUBLISHED", 7),
                    row(112, 11L, 15, 0, "PUBLISHED", 8),        // 6 helpful ratings: still after 111
                    row(2, null, 16, 0, "PUBLISHED", 4),         // 3 helpful ratings: moves above 1
                    row(21, 2L, 17, 0, "PUBLISHED", 5),
                    row(22, 2L, 18, 0, "PUBLISHED", 6));         // 8 helpful ratings: still after 21
            Map<Long, Ratings.Sum> ratings = Map.of(12L, rated(10, 0), 112L, rated(6, 0), 2L, rated(3, 0),
                    22L, rated(8, 0));

            List<CommentNode> tree = build(rows, null, null, ratings);
            assertThat(ids(tree)).containsExactly(2L, 1L);
            assertThat(ids(tree.get(0).replies())).containsExactly(21L, 22L);
            assertThat(ids(tree.get(1).replies())).containsExactly(11L, 12L);
            assertThat(ids(tree.get(1).replies().get(0).replies())).containsExactly(111L, 112L);
            // The stars still show on the replies; only the order ignores them
            assertThat(node(tree.get(1).replies(), 12).rating().average()).isEqualTo(5.0);
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("2. BlogDetailService – câu hay nhất, bảng hạng, số lượt hữu ích từ kho (TC-CR-13 → TC-CR-15)")
    class Service {

        private static final long POST_ID = 100L;
        private static final long QUESTION_ID = 200L;
        private static final long ASKER_ID = 50L;
        private static final long MEMBER_ID = 10L;

        private BlogDetailRepository repository;
        private BlogFeedRepository feed;
        private BlogDetailService service;

        @BeforeEach
        void setUp() {
            repository = mock(BlogDetailRepository.class);
            feed = mock(BlogFeedRepository.class);
            ContentReportService reports = mock(ContentReportService.class);
            service = new BlogDetailService(repository, feed, reports, "/media/");
            when(repository.ranks()).thenReturn(RANKS);
            when(reports.reasons()).thenReturn(List.of());
            when(feed.ratingMinCount()).thenReturn(MIN);
        }

        private static AppUserPrincipal member(long id) {
            return new AppUserPrincipal(id, "user" + id + "@example.org", "User " + id, "USER", "/");
        }

        private static BlogRow blog(long id, String type, Long best) {
            return new BlogRow(id, ASKER_ID, "Lan", null, 0, "ACTIVE", type, "Tiêu đề", "Nội dung", "PUBLISHED",
                    false, false, best, 0, 0, T0);
        }

        private static CommentRow comment(long id, long blogId, Long parent, long author, int points, int minute,
                                          String status, String authorStatus) {
            return new CommentRow(id, blogId, parent, author, "User " + author, null, points, authorStatus,
                    "Bình luận " + id, status, false, 0, T0.plus(Duration.ofMinutes(minute)));
        }

        private static CommentRow comment(long id, long blogId, long author, int points, int minute) {
            return comment(id, blogId, null, author, points, minute, "PUBLISHED", "ACTIVE");
        }

        @Test
        @DisplayName("TC-CR-13 Câu hay nhất không còn hiện (tác giả bị khóa, còn phản hồi): không ghim, thành ô trống xếp theo thời gian")
        void tcCr13_bestAnswerNoLongerShownIsNotPinned() {
            when(repository.findBlog(QUESTION_ID)).thenReturn(Optional.of(blog(QUESTION_ID, "QA", 302L)));
            when(repository.comments(QUESTION_ID)).thenReturn(List.of(
                    comment(301, QUESTION_ID, 11, 0, 1),
                    comment(302, QUESTION_ID, null, 12, 400, 2, "PUBLISHED", "LOCKED"),
                    comment(303, QUESTION_ID, 13, 0, 3),
                    comment(304, QUESTION_ID, 14, 0, 4),
                    comment(305, QUESTION_ID, 302L, 15, 0, 5, "PUBLISHED", "ACTIVE")));
            when(repository.commentRatings(QUESTION_ID)).thenReturn(Map.of(
                    302L, rated(9, 0), 303L, rated(3, 0)));

            BlogDetail q = service.detail(QUESTION_ID, null, "QA");

            assertThat(q.bestCommentId()).isNull();
            assertThat(ids(q.comments())).containsExactly(303L, 301L, 302L, 304L);
            CommentNode placeholder = node(q.comments(), 302);
            assertThat(placeholder.removed()).isTrue();
            assertThat(placeholder.best()).isFalse();
            assertThat(ids(placeholder.replies())).containsExactly(305L);
        }

        @Test
        @DisplayName("TC-CR-14 Bảng hạng trống: thứ tự y như khi có bảng hạng")
        void tcCr14_emptyRankTableChangesNothing() {
            when(repository.findBlog(QUESTION_ID)).thenReturn(Optional.of(blog(QUESTION_ID, "QA", 304L)));
            when(repository.comments(QUESTION_ID)).thenReturn(List.of(
                    comment(301, QUESTION_ID, 11, 5000, 1),
                    comment(302, QUESTION_ID, 12, 0, 2),
                    comment(303, QUESTION_ID, 13, 300, 3),
                    comment(304, QUESTION_ID, 14, 0, 4)));
            when(repository.commentRatings(QUESTION_ID)).thenReturn(Map.of(302L, rated(3, 1)));

            List<Long> withRanks = ids(service.detail(QUESTION_ID, null, "QA").comments());
            when(repository.ranks()).thenReturn(List.of());
            BlogDetail withoutRanks = service.detail(QUESTION_ID, null, "QA");

            assertThat(withRanks).containsExactly(304L, 302L, 301L, 303L);
            assertThat(ids(withoutRanks.comments())).isEqualTo(withRanks);
            assertThat(withoutRanks.comments()).allSatisfy(c -> assertThat(c.author().rankName()).isEqualTo("Người mới"));
        }

        @Test
        @DisplayName("TC-CR-15 Số lượt hữu ích lấy từ commentRatings và ratingMinCount; khách, thành viên, chính tác giả thấy cùng thứ tự; ngưỡng 4 thay 3 thì đổi thứ tự")
        void tcCr15_helpfulComesFromTheRepositoryAndIsTheSameForEveryViewer() {
            when(repository.findBlog(POST_ID)).thenReturn(Optional.of(blog(POST_ID, "POST", null)));
            when(repository.comments(POST_ID)).thenReturn(List.of(
                    comment(301, POST_ID, 11, 5000, 1),
                    comment(302, POST_ID, 12, 0, 2),
                    comment(303, POST_ID, MEMBER_ID, 0, 3)));
            when(repository.commentRatings(POST_ID)).thenReturn(Map.of(
                    302L, new Ratings.Sum(3, 15, 3),             // three 5★
                    303L, new Ratings.Sum(4, 11, 1)));           // 5★, 2★, 2★, 2★
            when(repository.myCommentStars(anyLong(), anyLong())).thenReturn(Map.of(302L, 5));

            Map<String, List<Long>> orders = new HashMap<>();
            orders.put("khách", ids(service.detail(POST_ID, null, "POST").comments()));
            orders.put("thành viên đã chấm", ids(service.detail(POST_ID, member(20L), "POST").comments()));
            orders.put("tác giả bình luận 303", ids(service.detail(POST_ID, member(MEMBER_ID), "POST").comments()));
            orders.put("tác giả bình luận 302", ids(service.detail(POST_ID, member(12L), "POST").comments()));

            assertThat(orders).allSatisfy((viewer, order) ->
                    assertThat(order).as(viewer).containsExactly(302L, 303L, 301L));
            verify(repository, atLeastOnce()).commentRatings(POST_ID);
            verify(feed, atLeastOnce()).ratingMinCount();

            // rating_min_count 4: 302 (3 ratings) no longer counts, 303 (4 ratings) brings its one 5★
            when(feed.ratingMinCount()).thenReturn(4);
            assertThat(ids(service.detail(POST_ID, null, "POST").comments())).containsExactly(303L, 301L, 302L);
            assertThat(ids(service.detail(POST_ID, member(MEMBER_ID), "POST").comments()))
                    .containsExactly(303L, 301L, 302L);
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("3. Trường hợp biên")
    class EdgeCases {

        @Test
        @DisplayName("Bình luận được chấm của tài khoản bị khóa, còn phản hồi: ô trống, không được tính lượt hữu ích")
        void ratedCommentOfALockedAuthorIsAPlaceholderWithoutHelpful() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 0, "PUBLISHED", T0.plus(Duration.ofMinutes(2)), "LOCKED", 0),
                    row(3, 2L, 13, 0, "PUBLISHED", 3),
                    row(4, null, 14, 0, "PUBLISHED", 4));
            Map<Long, Ratings.Sum> ratings = Map.of(2L, rated(20, 0), 4L, rated(3, 0));

            List<CommentNode> tree = build(rows, null, null, ratings);
            assertThat(ids(tree)).containsExactly(4L, 1L, 2L);
            assertThat(node(tree, 2).removed()).isTrue();
            assertThat(node(tree, 2).rating()).isNull();
        }

        @Test
        @DisplayName("Cùng số lượt hữu ích lớn hơn 0: câu đăng trước đứng trước")
        void equalPositiveHelpfulOlderFirst() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 0, "PUBLISHED", 3),
                    row(3, null, 13, 0, "PUBLISHED", 2),
                    row(4, null, 14, 0, "PUBLISHED", 4));
            Map<Long, Ratings.Sum> ratings = Map.of(2L, rated(4, 0), 3L, rated(4, 0), 4L, rated(6, 0));

            assertThat(ids(build(rows, null, null, ratings))).containsExactly(4L, 3L, 2L, 1L);
        }

        @Test
        @DisplayName("Cùng số lượt hữu ích nhưng khác tổng số lượt chấm: vẫn theo thời gian đăng")
        void equalHelpfulDifferentRatingCountsGoByTime() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),         // 3 ratings, all 5★
                    row(2, null, 12, 0, "PUBLISHED", 2));        // 10 ratings, three 5★
            Map<Long, Ratings.Sum> ratings = Map.of(1L, rated(3, 0), 2L, rated(3, 7));

            assertThat(ids(build(rows, null, null, ratings))).containsExactly(1L, 2L);
        }

        @Test
        @DisplayName("Lượt thích không tham gia thứ tự: 999 lượt thích không đưa bình luận lên")
        void likesNeverCount() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 12, 0, "PUBLISHED", T0.plus(Duration.ofMinutes(2)), "ACTIVE", 999));

            List<CommentNode> tree = build(rows, null, null, Map.of());
            assertThat(ids(tree)).containsExactly(1L, 2L);
            assertThat(tree.get(1).likeCount()).isEqualTo(999);
        }

        @Test
        @DisplayName("Thiếu thời gian đăng (null): xếp cuối, theo id; số lượt hữu ích vẫn xét trước thời gian")
        void missingTimeSortsLast() {
            List<CommentRow> rows = List.of(
                    row(4, null, 14, 0, "PUBLISHED", null, "ACTIVE", 0),
                    row(1, null, 11, 0, "PUBLISHED", null, "ACTIVE", 0),
                    row(2, null, 12, 0, "PUBLISHED", 1),
                    row(3, null, 13, 0, "PUBLISHED", 2),
                    row(5, null, 15, 0, "PUBLISHED", null, "ACTIVE", 0),
                    row(31, 3L, 16, 0, "PUBLISHED", null, "ACTIVE", 0),
                    row(30, 3L, 17, 0, "PUBLISHED", 5));
            Map<Long, Ratings.Sum> ratings = Map.of(5L, rated(3, 0));

            List<CommentNode> tree = build(rows, null, null, ratings);
            assertThat(ids(tree)).containsExactly(5L, 2L, 3L, 1L, 4L);
            assertThat(ids(node(tree, 3).replies())).containsExactly(30L, 31L);
        }

        @Test
        @DisplayName("Bình luận đang xử lý của người xem: người đó thấy nhưng không được tính lượt hữu ích (thứ tự không phụ thuộc người xem)")
        void viewersOwnProcessingCommentCountsNoHelpful() {
            List<CommentRow> rows = List.of(
                    row(1, null, 11, 0, "PUBLISHED", 1),
                    row(2, null, 10, 0, "PROCESSING", 2),
                    row(3, 2L, 12, 0, "PUBLISHED", 3),
                    row(4, null, 13, 0, "PUBLISHED", 4));
            Map<Long, Ratings.Sum> ratings = Map.of(2L, rated(5, 0));

            List<CommentNode> own = build(rows, 10L, null, ratings);
            List<CommentNode> guest = build(rows, null, null, ratings);

            assertThat(ids(own)).containsExactly(1L, 2L, 4L);
            assertThat(node(own, 2).removed()).isFalse();
            assertThat(node(own, 2).mine()).isTrue();
            assertThat(ids(guest)).isEqualTo(ids(own));
            assertThat(node(guest, 2).removed()).isTrue();
        }

        @Test
        @DisplayName("Không có hàm hữu ích (build không chấm sao): câu hay nhất rồi cũ trước, không có sao")
        void buildWithoutRatingsIsBestThenOldest() {
            List<CommentNode> tree = CommentTree.build(List.of(
                            row(1, null, 11, 5000, "PUBLISHED", 1),
                            row(2, null, 12, 0, "PUBLISHED", 2),
                            row(3, null, 13, 0, "PUBLISHED", 3)), null, 3L, Set.of(),
                    r -> new Author(r.authorId(), r.authorName(), null, List.of(), "Người mới"));

            assertThat(ids(tree)).containsExactly(3L, 1L, 2L);
            assertThat(tree).allSatisfy(n -> assertThat(n.rating()).isNull());
        }
    }
}
