package com.sep490.vsa.feature.blog;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Author;
import com.sep490.vsa.feature.blog.BlogDetailDtos.BlogDetail;
import com.sep490.vsa.feature.blog.BlogDetailDtos.CommentNode;
import com.sep490.vsa.feature.blog.BlogDtos.Rating;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The order of the comments of a post and the answers of a question ({@link CommentOrder}, decision of 11/12/2026,
 * {@code docs/contribution/xep-hang-binh-luan.md} sections 4, 7.1, 10 and 12) through the real API and a real MySQL:
 * the best answer first, then more "helpful" ratings (4–5 stars of ACTIVE accounts, counted only from
 * {@code rating_min_count} ratings), then oldest first, then lowest id; replies always oldest first; rank, points and
 * likes never count, and every viewer gets the same order.
 * <p>
 * Ratings are given with {@code PUT /api/comments/{id}/rating} by distinct ACTIVE members, so the rules of
 * {@link Ratings} and the SQL of {@link BlogDetailRepository#commentRatings} (COUNT, SUM of the stars and
 * {@code SUM(r.value >= 4)} over ACTIVE raters) run as they do on the server. Comments are inserted with SQL one second
 * apart, oldest first, so their time order is fixed. Runs on its own database; every row carries a word only that test
 * uses, and the posts, comments, accounts and the setting a test changes are removed or restored afterwards.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_comment_order_test_20261211?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestMethodOrder(MethodOrderer.DisplayName.class)
@DisplayName("CommentOrderFlow – Thứ tự bình luận và câu trả lời qua API và MySQL thật (TC-CR-16 → TC-CR-20 và các kịch bản trên kho)")
class CommentOrderFlowTest {

    private static final String CSRF = "test-csrf-token";
    /** The keys of one comment node, as the pages and the mobile app read them (AC-10; status and held came with V46). */
    private static final List<String> NODE_KEYS = List.of("id", "parentId", "author", "content", "edited", "removed",
            "best", "mine", "liked", "likeCount", "createdAt", "replies", "rating", "status", "held");
    private static final String MIN_COUNT_KEY = "rating_min_count";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private Instant base;
    private int tick;
    private String minCountBefore;
    private final Map<Long, String> blogs = new HashMap<>();
    private final List<Long> blogOrder = new ArrayList<>();
    private final List<Long> users = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // letters only, so it never reads as a number or a link
        word = "order" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        base = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1));
        minCountBefore = jdbc.query("SELECT setting_value FROM system_settings WHERE setting_key = ?",
                (rs, i) -> rs.getString(1), MIN_COUNT_KEY).stream().findFirst().orElse(null);
        setMinCount(String.valueOf(Ratings.DEFAULT_MIN_COUNT));   // the rule's default, whatever a run left before
    }

    @AfterEach
    void cleanUp() {
        // The setting first, so the next test never starts with another threshold
        if (minCountBefore == null) {
            jdbc.update("DELETE FROM system_settings WHERE setting_key = ?", MIN_COUNT_KEY);
        } else {
            jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = ?", minCountBefore,
                    MIN_COUNT_KEY);
        }
        // Comments newest first (their ratings and likes go with them), then the posts, then the accounts with their
        // notifications, points and daily usage (ON DELETE CASCADE)
        blogOrder.forEach(id -> {
            jdbc.update("DELETE FROM comments WHERE blog_id = ? ORDER BY id DESC", id);
            jdbc.update("DELETE FROM blogs WHERE id = ?", id);
        });
        users.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
    }

    // ---------------------------------------------------------------- TC-CR-16 → TC-CR-20 (section 12.1)

    @Test
    @DisplayName("TC-CR-16 Hỏi-Đáp: chưa ai chấm thì cũ trước; 3 thành viên chấm 4★, 5★, 4★ câu mới nhất thì nó lên đầu; chọn câu hay nhất thì câu đó đứng đầu; khóa 1 người chấm thì còn 2 lượt, dưới ngưỡng, về chỗ theo thời gian; mở khóa thì trở lại")
    void ratingsMoveAnAnswerUpUntilARaterIsLocked() throws Exception {
        long asker = member();
        long question = blog(asker, "QA");
        long a1 = comment(question, member(), null);
        long a2 = comment(question, member(), null);
        long a3 = comment(question, member(), null);
        assertThat(order(question)).containsExactly(a1, a2, a3);

        List<Long> raters = rateBy(a3, 4, 5, 4);
        assertThat(order(question)).containsExactly(a3, a1, a2);

        // The answer to choosing the best answer already carries the new order
        String chosen = send(put(pathOf(question) + "/best-answer").content("{\"answerId\":" + a2 + "}"), asker,
                status().isOk());
        assertThat(ids(comments(chosen))).containsExactly(a2, a3, a1);
        assertThat(node(comments(chosen), a2)).containsEntry("best", true);
        assertThat(order(question)).containsExactly(a2, a3, a1);

        lock(raters.get(0));
        String locked = view(question);
        assertThat(ids(comments(locked))).containsExactly(a2, a1, a3);
        assertThat(rating(node(comments(locked), a3))).containsEntry("count", 2).containsEntry("average", null)
                .containsEntry("needed", 1);

        unlock(raters.get(0));
        assertThat(order(question)).containsExactly(a2, a3, a1);
    }

    @Test
    @DisplayName("TC-CR-17 Bỏ một lượt chấm (DELETE) thì câu trả lời còn 2 lượt, dưới ngưỡng, thứ tự thời gian trở lại; chấm lại thì lên đầu lại")
    void removingARatingBringsTheTimeOrderBack() throws Exception {
        long question = blog(member(), "QA");
        long a1 = comment(question, member(), null);
        long a2 = comment(question, member(), null);
        long a3 = comment(question, member(), null);
        List<Long> raters = rateBy(a3, 4, 5, 4);
        assertThat(order(question)).containsExactly(a3, a1, a2);

        String removed = send(delete("/api/comments/" + a3 + "/rating"), raters.get(1), status().isOk());
        assertThat(cast(JsonPath.read(removed, "$.data"))).containsEntry("count", 2).containsEntry("average", null);
        assertThat(order(question)).containsExactly(a1, a2, a3);

        rate(a3, raters.get(1), 5);
        assertThat(order(question)).containsExactly(a3, a1, a2);
    }

    @Test
    @DisplayName("TC-CR-18 Một người chấm xóa tài khoản: lượt chấm của họ bị xóa, bình luận còn 2 lượt và về chỗ theo thời gian")
    void aRaterWhoDeletesTheAccountTakesTheirStarsAway() throws Exception {
        long post = blog(member(), "POST");
        long c1 = comment(post, member(), null);
        long c2 = comment(post, member(), null);
        List<Long> raters = rateBy(c2, 5, 5, 5);
        assertThat(order(post)).containsExactly(c2, c1);

        send(delete("/api/me"), raters.get(0), status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND comment_id IS NOT NULL", Integer.class,
                raters.get(0))).isZero();
        String page = view(post);
        assertThat(ids(comments(page))).containsExactly(c1, c2);
        assertThat(rating(node(comments(page), c2))).containsEntry("count", 2).containsEntry("average", null);
    }

    @Test
    @DisplayName("TC-CR-19 Gửi câu trả lời, bình luận hay phản hồi: phản hồi của API có thứ tự mới; JSON giữ đúng 13 trường của bình luận và các trường của trang chi tiết (Hỏi-Đáp và Blog)")
    void theAnswerOfACommentCarriesTheNewOrderAndTheSameJson() throws Exception {
        for (String kind : List.of("QA", "POST")) {
            long id = blog(member(), kind);
            long older = comment(id, member(), null);
            long rated = comment(id, member(), null);
            rateBy(rated, 5, 5, 5);
            String path = pathOf(id) + ("QA".equals(kind) ? "/answers" : "/comments");

            long writer = member();
            String sent = send(post(path).content("{\"content\":\"Cảm ơn bạn, mình thêm một ý nhỏ.\",\"parentId\":null}"),
                    writer, status().isOk());
            long added = newestCommentOf(id, writer);
            assertThat(ids(comments(sent))).as(kind).containsExactly(rated, older, added);
            assertJsonShape(sent, kind);

            // A reply stays under its parent, oldest first; the top level keeps its order
            long replier = member();
            String replied = send(post(path).content("{\"content\":\"Đồng ý với bạn.\",\"parentId\":" + older + "}"),
                    replier, status().isOk());
            long reply = newestCommentOf(id, replier);
            List<Map<String, Object>> nodes = comments(replied);
            assertThat(ids(nodes)).as(kind).containsExactly(rated, older, added);
            Map<String, Object> replyNode = replies(node(nodes, older)).get(0);
            assertThat(ids(replies(node(nodes, older)))).as(kind).containsExactly(reply);
            assertThat(((Number) replyNode.get("parentId")).longValue()).isEqualTo(older);
            assertJsonShape(replied, kind);
        }
    }

    @Test
    @DisplayName("TC-CR-20 Nhiều lượt thích (và 2 lượt chấm, dưới ngưỡng) trên bình luận mới nhất không đổi thứ tự (Hỏi-Đáp và Blog)")
    void likesNeverMoveAComment() throws Exception {
        for (String kind : List.of("QA", "POST")) {
            long id = blog(member(), kind);
            long first = comment(id, member(), null);
            long liked = comment(id, member(), null);
            for (int i = 0; i < 6; i++) {
                send(post("/api/comments/" + liked + "/like"), member(), status().isOk());
            }
            rateBy(liked, 5, 5);

            List<Map<String, Object>> nodes = comments(view(id));
            assertThat(ids(nodes)).as(kind).containsExactly(first, liked);
            assertThat(node(nodes, liked)).containsEntry("likeCount", 6);
        }
    }

    // ---------------------------------------------------------------- the unit cases again, on the real tables

    @Test
    @DisplayName("BR-CR-01 (DB) Đếm lượt hữu ích bằng SQL thật: (5★, 5★, 4★) = 3 đứng trước (5★, 4★, 1★) = 2 dù đăng sau; (3★, 3★, 3★) = 0 giữ chỗ theo thời gian; đổi 5★ thành 3★ thì bớt 1; người chấm bị khóa không còn được đếm")
    void helpfulRatingsAreCountedByTheDatabase() throws Exception {
        long question = blog(member(), "QA");
        long c0 = comment(question, member(), null);           // no ratings
        long cA = comment(question, member(), null);           // 5, 4, 1 → 2 helpful
        long cC = comment(question, member(), null);           // 3, 3, 3 → 3 ratings, none helpful
        long cB = comment(question, member(), null);           // 5, 5, 4 → 3 helpful
        long cD = comment(question, member(), null);           // no ratings
        rateBy(cA, 5, 4, 1);
        rateBy(cC, 3, 3, 3);
        List<Long> bRaters = rateBy(cB, 5, 5, 4);

        String page = view(question);
        assertThat(ids(comments(page))).containsExactly(cB, cA, c0, cC, cD);
        assertThat(rating(node(comments(page), cC))).containsEntry("count", 3).containsEntry("level", "MEDIUM");

        // One 5★ changed to 3★: cB has 2 helpful like cA, and cA is older
        rate(cB, bRaters.get(0), 3);
        assertThat(order(question)).containsExactly(cA, cB, c0, cC, cD);

        // A locked rater's stars leave the helpful count too, not only the number of ratings: 4 helpful → 3
        long post = blog(member(), "POST");
        long older = comment(post, member(), null);
        long newer = comment(post, member(), null);
        rateBy(older, 4, 4, 4);
        List<Long> newRaters = rateBy(newer, 5, 5, 5, 5);
        assertThat(order(post)).containsExactly(newer, older);
        lock(newRaters.get(3));
        assertThat(order(post)).containsExactly(older, newer);
        unlock(newRaters.get(3));
        assertThat(order(post)).containsExactly(newer, older);
    }

    @Test
    @DisplayName("BR-CR-09 (DB) Mọi người xem thấy cùng một thứ tự: khách, người chấm, tác giả bình luận (bình luận của mình không được đưa lên), người hỏi, Moderator")
    void everyViewerGetsTheSameOrder() throws Exception {
        long asker = member();
        long question = blog(asker, "QA");
        long w0 = member();
        long w3 = member();
        long a0 = comment(question, w0, null);
        long a1 = comment(question, member(), null);
        long a2 = comment(question, member(), null);
        long a3 = comment(question, w3, null);                 // the newest, no ratings
        List<Long> raters = rateBy(a1, 5, 5, 4);
        send(put(pathOf(question) + "/best-answer").content("{\"answerId\":" + a2 + "}"), asker, status().isOk());
        long moderator = user("MODERATOR");
        List<Long> expected = List.of(a2, a1, a0, a3);

        assertThat(ids(comments(view(question)))).as("guest").containsExactlyElementsOf(expected);
        Map<Long, String> viewers = Map.of(raters.get(0), "USER", w0, "USER", w3, "USER", asker, "USER",
                moderator, "MODERATOR");
        for (Map.Entry<Long, String> viewer : viewers.entrySet()) {
            String page = view(question, viewer.getKey(), viewer.getValue());
            assertThat(ids(comments(page))).as("viewer %d", viewer.getKey()).containsExactlyElementsOf(expected);
        }
        // What differs per viewer is only their own flags
        assertThat(node(comments(view(question, w3, "USER")), a3)).containsEntry("mine", true);
        assertThat(rating(node(comments(view(question, raters.get(0), "USER")), a1))).containsEntry("mine", 5);
    }

    @Test
    @DisplayName("TC-CR-06 (DB) Blog: hai bình luận cùng 3 lượt hữu ích (4★ ×3 và 5★ ×3) thì bình luận cũ hơn đứng trước, điểm trung bình không xét; cả hai trước bình luận chưa ai chấm")
    void aTieOnABlogPostGoesToTheOlderComment() throws Exception {
        long post = blog(member(), "POST");
        long c0 = comment(post, member(), null);
        long c1 = comment(post, member(), null);
        long c2 = comment(post, member(), null);
        rateBy(c1, 4, 4, 4);
        rateBy(c2, 5, 5, 5);

        String page = view(post);
        assertThat(ids(comments(page))).containsExactly(c1, c2, c0);
        assertThat((Object) JsonPath.read(page, "$.data.bestCommentId")).isNull();
        assertThat(comments(page)).allSatisfy(n -> assertThat(n).containsEntry("best", false));
    }

    @Test
    @DisplayName("TC-CR-09 (DB) Ô trống: bình luận 3×5★ bị ẩn nhưng còn phản hồi, hoặc câu trả lời 3×5★ có tác giả bị khóa, nằm theo thời gian (removed, không sao), không đứng đầu; bị ẩn không phản hồi thì biến mất; mở khóa thì trở lại")
    void placeholdersKeepTheirPlaceByTime() throws Exception {
        long post = blog(member(), "POST");
        long c0 = comment(post, member(), null);
        long hidden = comment(post, member(), null);
        long reply = comment(post, member(), hidden);
        long gone = comment(post, member(), null);
        rateBy(hidden, 5, 5, 5);
        rateBy(gone, 5, 5, 5);
        assertThat(order(post)).containsExactly(hidden, gone, c0);

        jdbc.update("UPDATE comments SET status = 'HIDDEN' WHERE id IN (?, ?)", hidden, gone);
        List<Map<String, Object>> nodes = comments(view(post));
        assertThat(ids(nodes)).containsExactly(c0, hidden);
        assertPlaceholder(node(nodes, hidden));
        assertThat(ids(replies(node(nodes, hidden)))).containsExactly(reply);
        // the stars are still stored, they only stop counting
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'RATING'", Integer.class,
                hidden)).isEqualTo(3);

        long question = blog(member(), "QA");
        long a0 = comment(question, member(), null);
        long writer = member();
        long aLocked = comment(question, writer, null);
        long answerReply = comment(question, member(), aLocked);
        rateBy(aLocked, 5, 5, 5);
        assertThat(order(question)).containsExactly(aLocked, a0);

        lock(writer);
        nodes = comments(view(question));
        assertThat(ids(nodes)).containsExactly(a0, aLocked);
        assertPlaceholder(node(nodes, aLocked));
        assertThat(ids(replies(node(nodes, aLocked)))).containsExactly(answerReply);

        unlock(writer);
        assertThat(order(question)).containsExactly(aLocked, a0);
    }

    @Test
    @DisplayName("TC-CR-10 (DB) Cấp bậc không xét: câu trả lời của thành viên 450 điểm rồi 5.000 điểm (\"Senpai tin cậy\"), chưa ai chấm, giữ chỗ theo thời gian; câu mới có 3 lượt hữu ích của người mới đứng trên nó")
    void rankNeverMovesAnAnswer() throws Exception {
        long question = blog(member(), "QA");
        long a1 = comment(question, member(), null);
        long senpai = member();
        jdbc.update("UPDATE users SET points = 450 WHERE id = ?", senpai);
        long aSenpai = comment(question, senpai, null);
        long a2 = comment(question, member(), null);

        List<Map<String, Object>> nodes = comments(view(question));
        assertThat(ids(nodes)).containsExactly(a1, aSenpai, a2);
        assertThat(rankName(node(nodes, aSenpai))).isEqualTo("Senpai tin cậy");
        assertThat(rankName(node(nodes, a1))).isEqualTo("Người mới");

        jdbc.update("UPDATE users SET points = 5000 WHERE id = ?", senpai);
        nodes = comments(view(question));
        assertThat(ids(nodes)).containsExactly(a1, aSenpai, a2);
        assertThat(rankName(node(nodes, aSenpai))).isEqualTo("Senpai tin cậy");

        long a3 = comment(question, member(), null);
        rateBy(a3, 4, 4, 4);
        assertThat(order(question)).containsExactly(a3, a1, aSenpai, a2);
    }

    @Test
    @DisplayName("TC-CR-11 (DB) Ngưỡng 3 lượt: bình luận cũ 2 lượt (5★, 5★) đứng sau bình luận mới 3 lượt (4★, 4★, 1★): 0 so với 2 lượt hữu ích")
    void belowTheMinimumNothingCounts() throws Exception {
        long post = blog(member(), "POST");
        long c1 = comment(post, member(), null);
        long c2 = comment(post, member(), null);
        rateBy(c1, 5, 5);
        rateBy(c2, 4, 4, 1);

        List<Map<String, Object>> nodes = comments(view(post));
        assertThat(ids(nodes)).containsExactly(c2, c1);
        assertThat(rating(node(nodes, c1))).containsEntry("count", 2).containsEntry("average", null)
                .containsEntry("needed", 1);
        assertThat(rating(node(nodes, c2))).containsEntry("count", 3).containsEntry("average", 3.0)
                .containsEntry("level", "MEDIUM");
    }

    @Test
    @DisplayName("TC-CR-12 (DB) Phản hồi luôn cũ trước dưới bình luận cha, ở mọi tầng, dù phản hồi mới hơn có 3×5★; cha có lượt hữu ích lên đầu thì kéo theo cả cây con")
    void repliesStayOldestFirstUnderTheirParent() throws Exception {
        long post = blog(member(), "POST");
        long first = comment(post, member(), null);
        long parent = comment(post, member(), null);
        long r1 = comment(post, member(), parent);
        long r2 = comment(post, member(), parent);
        long n1 = comment(post, member(), r2);
        long n2 = comment(post, member(), r2);
        rateBy(r2, 5, 5, 5);
        rateBy(n2, 5, 5, 5);

        // The ratings of a reply never lift its parent
        assertThat(order(post)).containsExactly(first, parent);

        rateBy(parent, 4, 4, 4);
        List<Map<String, Object>> nodes = comments(view(post));
        assertThat(ids(nodes)).containsExactly(parent, first);
        assertThat(ids(replies(node(nodes, parent)))).containsExactly(r1, r2);
        assertThat(ids(replies(node(nodes, r2)))).containsExactly(n1, n2);
        assertThat(rating(node(nodes, r2))).containsEntry("count", 3).containsEntry("average", 5.0);
    }

    @Test
    @DisplayName("TC-CR-15 (DB) rating_min_count đọc ở mỗi request: lên 4 thì bình luận 3 lượt không còn được đẩy lên (và không hiện điểm); lưu 1 thì vẫn đọc là 3")
    void theMinimumIsReadOnEveryRequest() throws Exception {
        long post = blog(member(), "POST");
        long c0 = comment(post, member(), null);
        long c3 = comment(post, member(), null);
        long c4 = comment(post, member(), null);
        long c2 = comment(post, member(), null);
        rateBy(c3, 5, 5, 5);
        rateBy(c4, 4, 4, 4, 4);
        rateBy(c2, 5, 5);
        assertThat(order(post)).containsExactly(c4, c3, c0, c2);       // the default 3 (set in setUp)

        setMinCount("4");
        List<Map<String, Object>> nodes = comments(view(post));
        assertThat(ids(nodes)).containsExactly(c4, c0, c3, c2);
        assertThat(rating(node(nodes, c3))).containsEntry("average", null).containsEntry("needed", 1);
        assertThat(rating(node(nodes, c4))).containsEntry("average", 4.0);

        // A stored 1 is read as 3 (RT-04): 2 ratings still count for nothing
        setMinCount("1");
        nodes = comments(view(post));
        assertThat(ids(nodes)).containsExactly(c4, c3, c0, c2);
        assertThat(rating(node(nodes, c2))).containsEntry("average", null).containsEntry("needed", 1);
    }

    // ---------------------------------------------------------------- helpers

    private long member() {
        return user("USER");
    }

    private long user(String role) {
        String email = "order-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Order Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private void lock(long userId) {
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId);
    }

    private void unlock(long userId) {
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", userId);
    }

    private void setMinCount(String value) {
        int changed = jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = ?", value,
                MIN_COUNT_KEY);
        if (changed == 0) {
            jdbc.update("INSERT INTO system_settings (setting_key, setting_value) VALUES (?, ?)", MIN_COUNT_KEY, value);
        }
    }

    private long blog(long authorId, String type) {
        Instant created = base.minus(Duration.ofMinutes(10));
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'PUBLISHED', ?, ?)",
                authorId, type, "Thứ tự " + word + " " + blogOrder.size(), "Nội dung " + word,
                Timestamp.from(created), Timestamp.from(created));
        long id = jdbc.queryForObject("SELECT MAX(id) FROM blogs WHERE author_id = ?", Long.class, authorId);
        blogs.put(id, type);
        blogOrder.add(id);
        return id;
    }

    /** A published comment one second after the previous one of this test, so the time order is fixed. */
    private long comment(long blogId, long writer, Long parentId) {
        Instant at = base.plusSeconds(++tick);
        jdbc.update("INSERT INTO comments (blog_id, author_id, parent_id, content, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'PUBLISHED', ?, ?)",
                blogId, writer, parentId, "Bình luận " + word + " " + tick, Timestamp.from(at), Timestamp.from(at));
        return jdbc.queryForObject("SELECT MAX(id) FROM comments WHERE blog_id = ?", Long.class, blogId);
    }

    private long newestCommentOf(long blogId, long writer) {
        return jdbc.queryForObject("SELECT MAX(id) FROM comments WHERE blog_id = ? AND author_id = ?", Long.class,
                blogId, writer);
    }

    /** New members give the comment these stars, one each, through the API; returns the raters in that order. */
    private List<Long> rateBy(long commentId, int... stars) throws Exception {
        List<Long> raters = new ArrayList<>();
        for (int s : stars) {
            long rater = member();
            rate(commentId, rater, s);
            raters.add(rater);
        }
        return raters;
    }

    private void rate(long commentId, long rater, int stars) throws Exception {
        send(put("/api/comments/" + commentId + "/rating").content("{\"stars\":" + stars + "}"), rater,
                status().isOk());
    }

    private String pathOf(long blogId) {
        return ("QA".equals(blogs.get(blogId)) ? "/api/questions/" : "/api/blogs/") + blogId;
    }

    /** The top-level ids of the post or question page, as a guest. */
    private List<Long> order(long blogId) throws Exception {
        return ids(comments(view(blogId)));
    }

    private String view(long blogId) throws Exception {
        return body(get(pathOf(blogId)));
    }

    private String view(long blogId, long viewerId, String role) throws Exception {
        return body(get(pathOf(blogId)).session(session(viewerId, role)));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private String send(MockHttpServletRequestBuilder request, long userId, ResultMatcher expected) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).session(session(userId, "USER"))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(expected).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /**
     * The JSON of the page is the one the pages and the mobile app already read (AC-10): the top-level keys are those
     * of {@link BlogDetail}, every comment node (replies too) has exactly the 13 keys of {@link CommentNode}, its
     * author those of {@link Author} and its rating those of {@link Rating}.
     */
    private void assertJsonShape(String json, String kind) {
        Map<String, Object> data = cast(JsonPath.read(json, "$.data"));
        assertThat(data.keySet()).as(kind).containsExactlyInAnyOrderElementsOf(componentNames(BlogDetail.class));
        assertThat(componentNames(CommentNode.class)).containsExactlyElementsOf(NODE_KEYS);
        List<Map<String, Object>> all = new ArrayList<>();
        flatten(comments(json), all);
        assertThat(all).isNotEmpty();
        for (Map<String, Object> n : all) {
            assertThat(n.keySet()).as("%s comment %s", kind, n.get("id")).containsExactlyInAnyOrderElementsOf(NODE_KEYS);
            assertThat(cast(n.get("author")).keySet()).containsExactlyInAnyOrderElementsOf(componentNames(Author.class));
            assertThat(rating(n).keySet()).containsExactlyInAnyOrderElementsOf(componentNames(Rating.class));
        }
    }

    private static void assertPlaceholder(Map<String, Object> n) {
        assertThat(n).containsEntry("removed", true).containsEntry("author", null).containsEntry("content", "")
                .containsEntry("rating", null).containsEntry("best", false).containsEntry("likeCount", 0);
    }

    private static List<String> componentNames(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private static List<Map<String, Object>> comments(String json) {
        return JsonPath.read(json, "$.data.comments");
    }

    private static List<Long> ids(List<Map<String, Object>> nodes) {
        return nodes.stream().map(n -> ((Number) n.get("id")).longValue()).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> replies(Map<String, Object> node) {
        return (List<Map<String, Object>>) node.get("replies");
    }

    /** The node with this id anywhere in the tree. */
    private static Map<String, Object> node(List<Map<String, Object>> nodes, long id) {
        List<Map<String, Object>> all = new ArrayList<>();
        flatten(nodes, all);
        return all.stream().filter(n -> ((Number) n.get("id")).longValue() == id).findFirst()
                .orElseThrow(() -> new AssertionError("comment " + id + " is not on the page"));
    }

    private static void flatten(List<Map<String, Object>> nodes, List<Map<String, Object>> into) {
        for (Map<String, Object> n : nodes) {
            into.add(n);
            flatten(replies(n), into);
        }
    }

    /** The rating of a comment node. */
    private static Map<String, Object> rating(Map<String, Object> node) {
        return cast(node.get("rating"));
    }

    private static String rankName(Map<String, Object> node) {
        return (String) cast(node.get("author")).get("rankName");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Order Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
