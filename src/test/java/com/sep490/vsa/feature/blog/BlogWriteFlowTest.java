package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.media.MediaStorage;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.ImageModerator.Verdict;
import com.sep490.vsa.feature.moderation.MediaScanService;
import com.sep490.vsa.feature.moderation.hold.HoldAiStep;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.user.PointService;
import com.sep490.vsa.feature.tag.TagTestSupport;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UC-11 end to end against MySQL. Uses its own database {@code asvsj_test} (created and migrated by Flyway on
 * the first run), the local credentials from application-local.properties, and fresh accounts per test.
 * The photo scanner is replaced by a mock so each test chooses PASS, FLAG or ERROR.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"              // ASVSJ places only: no calls to OpenStreetMap from the tests
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class BlogWriteFlowTest {

    private static final String CSRF = "test-csrf-token";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BlogPublishService publisher;
    @Autowired
    private BlogWriteRepository writeRepository;
    @Autowired
    private MediaScanService scanner;
    @Autowired
    private MediaService mediaService;
    @Autowired
    private MediaStorage storage;
    @Autowired
    private ContentFilter contentFilter;
    @Autowired
    private HoldGate holdGate;
    @Autowired
    private HoldAiStep holdAiStep;
    @Autowired
    private HeldPosts heldPosts;
    @Autowired
    private PointService pointService;
    @Autowired
    private NotificationService notifications;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockBean
    private ImageModerator moderator;
    @Value("${app.media.local-dir}")
    private String mediaDir;

    private long newbie;       // 2 days old, no tag: new-account limits apply
    private long veteran;      // 30 days old, no tag
    private long tagged;       // 30 days old, Mentor tag: may post links
    private long staff;        // Moderator
    private long experience;   // topic "Kinh nghiệm"
    private long scam;         // topic "Cảnh báo lừa đảo"
    private long place;

    @BeforeEach
    void setUp() {
        when(moderator.engine()).thenReturn("OPENAI");
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{\"flagged\":false}"));
        newbie = user("USER", 2);
        veteran = user("USER", 30);
        tagged = user("USER", 30);
        staff = user("MODERATOR", 30);
        long mentorTag = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = 'Mentor'", Long.class);
        TagTestSupport.grant(jdbc, tagged, mentorTag, staff);
        experience = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Kinh nghiệm'", Long.class);
        scam = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Cảnh báo lừa đảo'", Long.class);
        place = jdbc.queryForObject("SELECT MIN(id) FROM places WHERE status = 'ACTIVE'", Long.class);
    }

    // ---------------------------------------------------------------- happy paths

    @Test
    void textPostIsPublishedAtOnceWithPointsAndDailyUsage() throws Exception {
        long id = created(send(newbie, post("POST", "Năm điều mình ước biết trước", "Mua thẻ IC ngay ở ga đầu tiên.",
                List.of(experience), List.of(place)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Bài viết của bạn đã được đăng."))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED")));

        assertThat(blogStatus(id)).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForList("SELECT topic_id FROM content_links WHERE blog_id = ? AND topic_id IS NOT NULL", Long.class, id))
                .containsExactly(experience);
        assertThat(jdbc.queryForList("SELECT place_id FROM content_links WHERE blog_id = ? AND place_id IS NOT NULL", Long.class, id))
                .containsExactly(place);
        assertThat(points(newbie)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT reason FROM point_transactions WHERE ref_type = 'BLOG' AND ref_id = ?",
                String.class, id)).isEqualTo("BLOG_CREATED");
        assertThat(usage(newbie)).containsEntry("posts", 1).containsEntry("videos", 0);
        // Shown in the feed at once
        mvc.perform(get("/api/blogs/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PUBLISHED"));
    }

    @Test
    void questionDoesNotNeedADescription() throws Exception {
        long id = created(send(veteran, post("QA", "Gia hạn visa cần mang gì?", "", List.of(experience), List.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Câu hỏi của bạn đã được đăng.")));
        assertThat(jdbc.queryForObject("SELECT blog_type FROM blogs WHERE id = ?", String.class, id)).isEqualTo("QA");
        assertThat(jdbc.queryForObject("SELECT content FROM blogs WHERE id = ?", String.class, id)).isEmpty();
        // A question opens in Hỏi-Đáp, never as a blog post
        mvc.perform(get("/api/questions/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.data.type").value("QA"));
        mvc.perform(get("/api/blogs/" + id)).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- step 1: required fields and lengths

    @Test
    void missingFieldsComeBackOnePerFieldWithMsg37() throws Exception {
        send(veteran, post("POST", " ", "", List.of(), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(BlogWriteRules.MSG37))
                .andExpect(jsonPath("$.data.title").value("Hãy nhập tiêu đề."))
                .andExpect(jsonPath("$.data.topicIds").exists())
                .andExpect(jsonPath("$.data.content").value("Hãy nhập nội dung bài viết."));
        send(veteran, post("POST", "x".repeat(151), "ok", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.title").value("Tiêu đề tối đa 150 ký tự."));
        send(veteran, post("POST", "t", "ok", List.of(experience, 999_999L), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.topicIds").value(containsString("chọn lại")));
        // A topic of another list in catalog_items (an FAQ topic) is no blog topic
        long faqTopic = jdbc.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope = 'FAQ_TOPIC'", Long.class);
        send(veteran, post("POST", "t", "ok", List.of(experience, faqTopic), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.topicIds").value(BlogWriteService.TOPICS_GONE));
        assertThat(postsBy(veteran)).isZero();
    }

    @Test
    void videoLongerThanThirtySecondsIsRefused() throws Exception {
        send(veteran, post("POST", "Video dài", "nội dung", List.of(experience), List.of()), video(31))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.video").value("Video dài 31 giây. Video tối đa 30 giây."));
        assertThat(postsBy(veteran)).isZero();
    }

    // ---------------------------------------------------------------- step 2: links (BR-22)

    @Test
    void onlyTaggedAccountsPostLinksAndNobodyPostsShortLinks() throws Exception {
        send(veteran, post("POST", "Link", "Xem https://www.city.arakawa.tokyo.jp nhé", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Chỉ tài khoản đã có tag định danh mới được chèn link."));
        send(tagged, post("POST", "Link", "Xem https://bit.ly/abc nhé", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("link rút gọn")));
        send(tagged, post("POST", "Link", "Xem https://www.city.arakawa.tokyo.jp nhé", List.of(experience), List.of()))
                .andExpect(status().isOk());
    }

    @Test
    void onlyTaggedAccountsPostPhoneNumbersOrChatIds() throws Exception {
        send(veteran, post("POST", "Tuyển gấp", "ib zalo 0901 234 567", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Chỉ tài khoản đã có tag định danh mới được ghi số điện thoại hoặc tài khoản Zalo, LINE, Telegram."));
        send(veteran, post("QA", "Hỏi LINE ID: scam123", "", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("số điện thoại")));
        assertThat(postsBy(veteran)).isZero();
        assertThat(usage(veteran)).containsEntry("posts", 0);

        long id = created(send(tagged, post("POST", "Liên hệ", "ib zalo 0901 234 567", List.of(experience), List.of()))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED")));
        assertThat(jdbc.queryForObject("SELECT content FROM blogs WHERE id = ?", String.class, id))
                .isEqualTo("ib zalo 0901 234 567");
    }

    @Test
    void ordinaryTextIsNotMistakenForKeywordsOrContactDetails() throws Exception {
        long id = created(send(veteran, post("POST", "Mua cá đông lạnh",
                "Mua cá đông lạnh ở Gyomu rẻ lắm. Hôm nay ăn cá, đồ uống thì mua ở konbini. "
                        + "Văn phòng quận: 03-3802-3111, giá 1.200.000 đồng, đi tuyến Yamanote line.",
                List.of(experience), List.of())));
        assertThat(blogStatus(id)).isEqualTo("PUBLISHED");
    }

    // ---------------------------------------------------------------- step 3: new-account limit (MSG44)

    @Test
    void newAccountPostsAtMostThreeTimesADayOlderAccountsFiveTimes() throws Exception {
        for (int i = 1; i <= 3; i++) {
            send(newbie, post("POST", "Bài " + i, "nội dung", List.of(experience), List.of())).andExpect(status().isOk());
        }
        send(newbie, post("POST", "Bài 4", "nội dung", List.of(experience), List.of()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value(containsString("giới hạn đăng bài trong ngày của tài khoản mới")));
        assertThat(postsBy(newbie)).isEqualTo(3);

        // Every post earns points, so an older account has a limit too: posts and questions together
        mvc.perform(get("/api/blogs/compose").session(session(veteran, "USER")))
                .andExpect(jsonPath("$.data.dailyPosts.used").value(0))
                .andExpect(jsonPath("$.data.dailyPosts.limit").value(5));
        long last = 0;
        for (int i = 1; i <= 5; i++) {
            last = created(send(veteran, post(i % 2 == 0 ? "QA" : "POST", "Bài " + i, "nội dung", List.of(experience),
                    List.of())));
        }
        send(veteran, post("POST", "Bài 6", "nội dung", List.of(experience), List.of()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value(containsString("đăng đủ 5 bài viết và câu hỏi")));
        assertThat(postsBy(veteran)).isEqualTo(5);
        assertThat(points(veteran)).isEqualTo(5 * PointService.BLOG_POST);
        mvc.perform(get("/api/blogs/compose").session(session(veteran, "USER")))
                .andExpect(jsonPath("$.data.dailyPosts.used").value(5));

        // Posts of an earlier day do not count
        jdbc.update("UPDATE blogs SET created_at = created_at - INTERVAL 1 DAY WHERE id = ?", last);
        send(veteran, post("POST", "Bài 6", "nội dung", List.of(experience), List.of())).andExpect(status().isOk());
    }

    @Test
    void theSamePostIsNotPublishedTwice() throws Exception {
        String text = "Tuần đầu ở Tokyo mình cần làm thẻ cư trú, mở ngân hàng và mua SIM.";
        long first = created(send(veteran, post("POST", "Tuần đầu ở Tokyo", text, List.of(experience), List.of())));
        send(veteran, post("POST", "Tuần đầu ở Tokyo", text, List.of(experience), List.of()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("ở bài viết “Tuần đầu ở Tokyo”")));
        // Another title or the other section does not make it another post
        send(veteran, post("QA", "Tuần đầu của mình", text + "!", List.of(experience), List.of()))
                .andExpect(status().isConflict());
        assertThat(postsBy(veteran)).isEqualTo(1);
        assertThat(points(veteran)).isEqualTo(PointService.BLOG_POST);

        // Someone else may write the same; its author may save the post again, and send a refused one again
        send(tagged, post("POST", "Tuần đầu ở Tokyo", text, List.of(experience), List.of())).andExpect(status().isOk());
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/blogs/" + first)
                        .file(json(post("POST", "Tuần đầu ở Tokyo", text, List.of(scam), List.of())))
                        .session(session(veteran, "USER")).cookie(new Cookie("XSRF-TOKEN", CSRF))
                        .header("X-XSRF-TOKEN", CSRF))
                .andExpect(status().isOk());
        jdbc.update("UPDATE blogs SET status = 'REJECTED' WHERE id = ?", first);
        send(veteran, post("POST", "Tuần đầu ở Tokyo", text, List.of(experience), List.of())).andExpect(status().isOk());
    }

    @Test
    void theSamePostSentTwiceAtOnceIsPublishedOnce() throws Exception {
        String text = "Mình kể lại chuyến đi Nikko cuối tuần rồi, đường đi và chi phí ở dưới nhé.";
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = new AutoClosingPool(4)) {
            List<java.util.concurrent.Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                answers.add(pool.executor().submit(() -> {
                    start.await();
                    return send(veteran, post("POST", "Đi Nikko", text, List.of(experience), List.of()))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var answer : answers) {
                statuses.add(answer.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409, 409);
        }
        assertThat(postsBy(veteran)).isEqualTo(1);
        assertThat(points(veteran)).isEqualTo(PointService.BLOG_POST);
    }

    private record AutoClosingPool(java.util.concurrent.ExecutorService executor) implements AutoCloseable {
        AutoClosingPool(int threads) {
            this(java.util.concurrent.Executors.newFixedThreadPool(threads));
        }

        @Override
        public void close() {
            executor.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- the account the page was opened with

    @Test
    void aPageOpenedByAnotherAccountDoesNotPostUnderThisOne() throws Exception {
        for (String kind : List.of("POST", "QA")) {
            sendFromPageOf(tagged, veteran, post(kind, "Viết dở ở thẻ kia", "nội dung", List.of(experience), List.of()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.message").value(containsString("vừa đăng nhập tài khoản “UC11 Test”")));
        }
        assertThat(postsBy(veteran) + postsBy(tagged)).isZero();
        assertThat(points(veteran)).isZero();

        // The same account, and a client that does not say (the mobile app)
        sendFromPageOf(veteran, veteran, post("POST", "Đúng tài khoản", "nội dung", List.of(experience), List.of()))
                .andExpect(status().isOk());
        send(veteran, post("QA", "Không gửi tài khoản", "", List.of(experience), List.of())).andExpect(status().isOk());
        assertThat(postsBy(veteran)).isEqualTo(2);
    }

    /** Sent by the page {@code openedBy} opened, while {@code signedIn} is the account of the session. */
    private ResultActions sendFromPageOf(long openedBy, long signedIn, Body body) throws Exception {
        return mvc.perform(multipart("QA".equals(body.kind()) ? "/api/questions" : "/api/blogs").file(json(body))
                .session(session(signedIn, "USER")).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .header("X-Page-Account", openedBy));
    }

    @Test
    void invisibleCharactersAreNotAPost() throws Exception {
        send(veteran, post("POST", "\u200B\u3164", "\u2060\u200B", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(BlogWriteRules.MSG37))
                .andExpect(jsonPath("$.data.title").value("Hãy nhập tiêu đề."))
                .andExpect(jsonPath("$.data.content").value("Hãy nhập nội dung bài viết."));
        assertThat(postsBy(veteran)).isZero();
        assertThat(points(veteran)).isZero();
    }

    @Test
    void newAccountAddsOneVideoADay() throws Exception {
        send(newbie, post("POST", "Video 1", "nội dung", List.of(experience), List.of()), video(10))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));
        assertThat(usage(newbie)).containsEntry("posts", 1).containsEntry("videos", 1);
        send(newbie, post("POST", "Video 2", "nội dung", List.of(experience), List.of()), video(10))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value(containsString("giới hạn video")));
        // Without the video the second post goes through
        send(newbie, post("POST", "Không video", "nội dung", List.of(experience), List.of())).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- step 4: banned keywords (MSG36), and the order

    @Test
    void bannedKeywordIsRefusedAndNothingIsSaved() throws Exception {
        send(veteran, post("POST", "Tuyển gấp", "Gái gọi, giá-rẻ cho du học sinh", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("“gái gọi giá rẻ”")));
        assertThat(postsBy(veteran)).isZero();
        assertThat(usage(veteran)).containsEntry("posts", 0);
    }

    @Test
    void aKeywordTheAdminAddsBlocksTheVeryNextPost() throws Exception {
        long admin = user("ADMIN", 30);
        // A keyword no other test writes: "từ khóa thử" and 12 random letters
        String keyword = "từ khóa thử " + UUID.randomUUID().toString().replace("-", "").chars()
                .map(c -> Character.isDigit(c) ? 'g' + (c - '0') : c)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).substring(0, 12);
        Body text = post("POST", "Thử từ khóa", "Bài có " + keyword + " nhé", List.of(experience), List.of());
        try {
            // Posted before the keyword exists: the filter has just read (and cached) the list without it
            created(send(veteran, text));

            long keywordId = created(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post("/api/admin/keywords").session(session(admin, "ADMIN"))
                    .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content("{\"keyword\":\"" + keyword + "\"}")));
            send(veteran, text)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(containsString("“" + keyword + "”")));

            // Deleted again: the next post goes through at once
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .delete("/api/admin/keywords/" + keywordId).session(session(admin, "ADMIN"))
                            .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                    .andExpect(status().isOk());
            created(send(veteran, post("POST", "Thử lại từ khóa", "Bài có " + keyword + " nhé", List.of(experience),
                    List.of())));
            assertThat(postsBy(veteran)).isEqualTo(2);
        } finally {
            jdbc.update("DELETE FROM banned_keywords WHERE keyword = ?", keyword);
        }
    }

    @Test
    void prostitutionAndGamblingPhrasesAreRefusedButWarningsAndQuestionsPass() throws Exception {
        // The list seeded by V5
        send(veteran, post("POST", "Link mới", "Link vào FB88 mới nhất, nạp lần đầu tặng 100%", List.of(experience),
                List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("“fb88”")));
        send(veteran, post("QA", "Ai biết chỗ gái gọi giá rẻ ở Tokyo không?", "", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("“gái gọi giá rẻ”")));
        send(veteran, post("POST", "Dịch vụ kích dục", "Liên hệ mình", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("“kích dục”")));
        assertThat(postsBy(veteran)).isZero();
    }

    @Test
    void generalProstitutionAndGamblingWordsWaitForApprovalButEverydayPhrasesPass() throws Exception {
        // The post that went through before V6: title and text "mại dâm"
        send(veteran, post("POST", "mại dâm", "mại dâm", List.of(experience), List.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.held").value("mại dâm"));
        send(veteran, post("QA", "Pachinko có phải là cờ bạc không?", "", List.of(experience), List.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));
        send(veteran, post("POST", "Kinh nghiệm", "Tối nay rủ nhau chơi co bac online", List.of(experience), List.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.held").value("cờ bạc"));
        send(veteran, post("POST", "Làm thêm", "Du học sinh làm ở quán 風俗 được không", List.of(experience), List.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.held").value("風俗"));
        assertThat(postsBy(veteran)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE author_id = ? AND status = 'PUBLISHED'",
                Integer.class, veteran)).isZero();

        // Everyday phrases that look like those words are published at once
        long id = created(send(veteran, post("QA", "Co bac nao biet cho doi bang lai khong?",
                "Bạn gái gọi điện bảo con gái bao nhiêu tuổi thì được đi du học. Mình đi khách sạn ở Osaka.",
                List.of(experience), List.of())));
        assertThat(blogStatus(id)).isEqualTo("PUBLISHED");

        // An answer holding a solicitation is refused; one edited into a general word waits
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/questions/" + id + "/answers").session(session(tagged, "USER"))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Vào soi kèo mà hỏi\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("“soi kèo”")));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/questions/" + id + "/answers").session(session(tagged, "USER"))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ra trung tâm sát hạch nhé\"}"))
                .andExpect(status().isOk());
        long answer = jdbc.queryForObject("SELECT id FROM comments WHERE blog_id = ?", Long.class, id);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/comments/" + answer).session(session(tagged, "USER"))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ra trung tâm hoặc đi mua dâm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(containsString("“mua dâm”")));
        assertThat(jdbc.queryForMap("SELECT content, status FROM comments WHERE id = ?", answer))
                .containsEntry("content", "Ra trung tâm hoặc đi mua dâm").containsEntry("status", "PROCESSING");
    }

    @Test
    void aWaitingPostIsCheckedForKeywordsAgainBeforeItIsPublished() throws Exception {
        // The scanner is down: the post waits in PROCESSING
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("ERROR", "{\"error\":\"down\"}"));
        String keyword = "từ khóa chờ " + UUID.randomUUID().toString().replace("-", "").chars()
                .map(c -> Character.isDigit(c) ? 'g' + (c - '0') : c)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).substring(0, 12);
        long id = created(send(veteran, post("POST", "Ảnh và chữ", "Bài có " + keyword + " nhé", List.of(experience),
                List.of()), photo()));
        try {
            await().atMost(Duration.ofSeconds(15)).until(() -> jdbc.queryForObject("""
                    SELECT COUNT(*) FROM moderation_scans WHERE target_type = 'MEDIA'
                    AND target_id = (SELECT id FROM media WHERE blog_id = ?)""", Integer.class, id) > 0);

            // Meanwhile the keyword is banned, and the scanner works again
            jdbc.update("INSERT INTO banned_keywords (keyword) VALUES (?)", keyword);
            contentFilter.keywordsChanged();
            when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{}"));
            jdbc.update("""
                    UPDATE moderation_scans SET created_at = created_at - INTERVAL 2 MINUTE
                    WHERE target_type = 'MEDIA' AND target_id = (SELECT id FROM media WHERE blog_id = ?)""", id);
            await().atMost(Duration.ofSeconds(10)).until(() -> {
                publisher.process(id);
                return "REJECTED".equals(blogStatus(id));
            });

            // Rejected without scanning the photo again, no points, and the author is told which keyword
            assertThat(jdbc.queryForObject("""
                    SELECT m.scan_status FROM media m WHERE m.blog_id = ?""",
                    String.class, id)).isEqualTo("PROCESSING");
            assertThat(points(veteran)).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT content FROM notifications WHERE user_id = ? AND type = 'CONTENT_REJECTED' AND ref_id = ?""",
                    String.class, veteran, id))
                    .isEqualTo("Bài viết “Ảnh và chữ” chưa được đăng vì có từ khóa không được phép “" + keyword
                            + "”. Bạn có thể sửa bài rồi gửi lại.");
        } finally {
            jdbc.update("DELETE FROM banned_keywords WHERE keyword = ?", keyword);
            contentFilter.keywordsChanged();
        }
    }

    @Test
    void checksRunInTheAgreedOrder() throws Exception {
        // Link (step 2) is reported before the keyword (step 4)
        send(veteran, post("POST", "soi kèo", "https://www.example.com", List.of(experience), List.of()))
                .andExpect(jsonPath("$.message").value(containsString("tag định danh")));
        // Daily limit (step 3) is reported before the keyword (step 4)
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
                VALUES (?, ?, ?, 'POSTS', 3)""", java.sql.Date.valueOf(today()), newbie, newbie);
        send(newbie, post("POST", "soi kèo", "nội dung", List.of(experience), List.of()))
                .andExpect(status().isTooManyRequests());
        // Missing fields (step 1) come before everything else
        send(newbie, post("POST", "soi kèo", "", List.of(experience), List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.content").exists());
    }

    // ---------------------------------------------------------------- media: PROCESSING → PUBLISHED / REJECTED

    @Test
    void postWithPhotoWaitsForTheScanThenIsPublishedWithPoints() throws Exception {
        long id = created(send(veteran, post("POST", "Ảnh hanami", "Hoa nở rồi", List.of(experience), List.of()), photo())
                .andExpect(jsonPath("$.data.status").value("PROCESSING")));
        await().atMost(Duration.ofSeconds(15)).until(() -> "PUBLISHED".equals(blogStatus(id)));

        assertThat(points(veteran)).isEqualTo(10);
        Map<String, Object> media = jdbc.queryForMap("""
                SELECT m.scan_status, m.mime_type, m.width, m.storage_key FROM media m
                WHERE m.blog_id = ?""", id);
        assertThat(media).containsEntry("scan_status", "PASSED").containsEntry("mime_type", "image/jpeg");
        assertThat(Files.exists(Path.of(mediaDir).resolve((String) media.get("storage_key")))).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT result FROM moderation_scans WHERE target_type = 'MEDIA'
                AND target_id = (SELECT id FROM media WHERE blog_id = ?)""", String.class, id)).isEqualTo("PASS");
        mvc.perform(get("/api/blogs/" + id)).andExpect(jsonPath("$.data.media[0].url").value(containsString("/media/blog/")));
        // The file is served at its public URL
        mvc.perform(get("/media/" + media.get("storage_key")))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().contentType("image/jpeg"));
    }

    @Test
    void whileScanningOnlyTheAuthorSeesThePost() throws Exception {
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("ERROR", "{\"error\":\"down\"}"));
        long id = created(send(veteran, post("POST", "Đang quét", "nội dung", List.of(experience), List.of()), photo()));
        Thread.sleep(500);
        assertThat(blogStatus(id)).isEqualTo("PROCESSING");
        mvc.perform(get("/api/blogs/" + id).session(session(veteran, "USER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PROCESSING"));
        mvc.perform(get("/api/blogs/" + id).session(session(tagged, "USER"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/blogs/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/blogs").session(session(veteran, "USER")))
                .andExpect(jsonPath("$.data.items[*].id", hasItem((int) id)));

        // Right after an error the file waits (1 minute) instead of calling the scanner again
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{}"));
        publisher.process(id);
        assertThat(blogStatus(id)).isEqualTo("PROCESSING");

        // The pause is over and the scanner works again: the retry publishes the post
        jdbc.update("""
                UPDATE moderation_scans SET created_at = created_at - INTERVAL 2 MINUTE
                WHERE target_type = 'MEDIA' AND target_id = (SELECT id FROM media WHERE blog_id = ?)""", id);
        publisher.process(id);
        assertThat(blogStatus(id)).isEqualTo("PUBLISHED");
        assertThat(points(veteran)).isEqualTo(10);
        publisher.process(id);                                  // running again never pays twice
        assertThat(points(veteran)).isEqualTo(10);
    }

    @Test
    void flaggedPhotoRejectsThePostDeletesTheFileAndTellsTheAuthor() throws Exception {
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("FLAG", "{\"flagged\":true}"));
        long id = created(send(veteran, post("QA", "Câu hỏi có ảnh", "", List.of(experience), List.of()), photo()));
        await().atMost(Duration.ofSeconds(15)).until(() -> "REJECTED".equals(blogStatus(id)));

        assertThat(points(veteran)).isZero();
        Map<String, Object> media = jdbc.queryForMap("""
                SELECT m.scan_status, m.deleted_at, m.storage_key FROM media m
                WHERE m.blog_id = ?""", id);
        assertThat(media.get("scan_status")).isEqualTo("REJECTED");
        assertThat(media.get("deleted_at")).isNotNull();
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !Files.exists(Path.of(mediaDir).resolve((String) media.get("storage_key"))));
        assertThat(jdbc.queryForObject("SELECT content FROM notifications WHERE user_id = ? AND type = 'CONTENT_REJECTED'",
                String.class, veteran)).startsWith("Câu hỏi “Câu hỏi có ảnh” chưa được đăng");
        assertThat(jdbc.queryForObject("SELECT ref_type FROM notifications WHERE user_id = ? AND type = 'CONTENT_REJECTED'",
                String.class, veteran)).isEqualTo("QUESTION");
    }

    @Test
    void theRetryJobReachesANewerPostAlthoughOlderOnesStayStuck() throws Exception {
        // A job of its own, which starts at the oldest waiting post like the application's after a restart
        BlogPublishService job = new BlogPublishService(writeRepository, scanner, mediaService, holdGate, holdAiStep,
                heldPosts, pointService, notifications, transactionManager, Clock.systemUTC());
        Instant sent = Instant.now().minus(Duration.ofMinutes(30));
        List<Long> posts = new ArrayList<>();
        try {
            // 21 posts whose photo file is missing: every scan fails and they stay PROCESSING
            for (int i = 0; i < 21; i++) {
                posts.add(waitingPost(sent.plusSeconds(i), false));
            }
            // A newer post whose first scan failed five minutes ago (scanner down); the scanner works again now
            long newer = waitingPost(sent.plus(Duration.ofMinutes(10)), true);
            posts.add(newer);
            jdbc.update("""
                    INSERT INTO moderation_scans (target_type, target_id, engine, result, detail, created_at)
                    SELECT 'MEDIA', id, 'OPENAI', 'ERROR', '{}', ? FROM media WHERE blog_id = ?""",
                    Timestamp.from(Instant.now().minus(Duration.ofMinutes(5))), newer);
            // Waiting posts before it in the job's order (21 here, unless other runs left some; the ones a Moderator has
            // to decide on are not in this list): one page of 20 each
            long before = writeRepository.processingBlogIds(Instant.now().minus(Duration.ofMinutes(1)), 0, 100_000, false)
                    .stream().filter(id -> id < newer).count();
            int runsNeeded = (int) (before / 20) + 1;

            int runs = 0;
            while (!"PUBLISHED".equals(blogStatus(newer)) && runs < runsNeeded) {
                job.retryPending();
                runs++;
            }
            assertThat(before).isGreaterThanOrEqualTo(21);
            assertThat(blogStatus(newer)).isEqualTo("PUBLISHED");
            assertThat(runs).isEqualTo(runsNeeded);                     // 2 when only these 21 were waiting
            assertThat(posts.subList(0, 21)).allSatisfy(id -> assertThat(blogStatus(id)).isEqualTo("PROCESSING"));
            // The stuck ones were tried too (one failed scan each), and the next run starts again from the oldest
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT bm.blog_id) FROM moderation_scans s JOIN media bm ON bm.id = s.target_id
                    WHERE s.target_type = 'MEDIA' AND s.result = 'ERROR' AND bm.blog_id IN (%s)"""
                    .formatted(String.join(",", posts.subList(0, 21).stream().map(String::valueOf).toList())),
                    Integer.class)).isEqualTo(21);
        } finally {
            for (long id : posts) {
                List<String> keys = jdbc.queryForList("""
                        SELECT m.storage_key FROM media m WHERE m.blog_id = ?""",
                        String.class, id);
                jdbc.update("""
                        DELETE FROM moderation_scans WHERE target_type = 'MEDIA'
                          AND target_id IN (SELECT id FROM media WHERE blog_id = ?)""", id);
                jdbc.update("DELETE FROM point_transactions WHERE ref_type = 'BLOG' AND ref_id = ?", id);
                jdbc.update("DELETE FROM blogs WHERE id = ?", id);
                for (String key : keys) {
                    jdbc.update("DELETE FROM media WHERE storage_key = ?", key);
                    storage.delete(key);
                }
            }
        }
    }

    /** A post of {@code veteran} waiting for the scan of one photo, sent at {@code sentAt}; the file only if asked. */
    private long waitingPost(Instant sentAt, boolean withFile) {
        String key = "blog/2026/10/" + UUID.randomUUID() + ".jpg";
        if (withFile) {
            storage.put(key, new byte[]{1, 2, 3});
        }
        String title = "Chờ quét " + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at)
                VALUES (?, 'POST', ?, 'Ảnh', 'PROCESSING', ?, ?)""",
                veteran, title, Timestamp.from(sentAt), Timestamp.from(sentAt));
        long id = jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
        jdbc.update("""
                INSERT INTO media (owner_id, media_type, storage_key, mime_type, size_bytes, scan_status)
                VALUES (?, 'IMAGE', ?, 'image/jpeg', 3, 'PROCESSING')""", veteran, key);
        jdbc.update("UPDATE media SET blog_id = ? WHERE storage_key = ?", id, key);
        return id;
    }

    @Test
    void deletingAPostRemovesItsFiles() throws Exception {
        long id = created(send(veteran, post("POST", "Sẽ xóa", "nội dung", List.of(experience), List.of()), photo()));
        await().atMost(Duration.ofSeconds(15)).until(() -> "PUBLISHED".equals(blogStatus(id)));
        String key = jdbc.queryForObject("SELECT m.storage_key FROM media m "
                + "WHERE m.blog_id = ?", String.class, id);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/blogs/" + id)
                        .session(session(veteran, "USER")).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(status().isOk());
        assertThat(Files.exists(Path.of(mediaDir).resolve(key))).isFalse();
        assertThat(points(veteran)).isZero();
    }

    // ---------------------------------------------------------------- who may post, screen data

    @Test
    void guestsAndStaffCannotPost() throws Exception {
        mvc.perform(multipart("/api/blogs").file(json(post("POST", "t", "c", List.of(experience), List.of())))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(status().isUnauthorized());
        send(staff, "MODERATOR", post("POST", "t", "c", List.of(experience), List.of()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(BlogWriteService.NO_PERMISSION));
    }

    @Test
    void composeShowsTopicsLimitsAndTheNewAccountNote() throws Exception {
        mvc.perform(get("/api/blogs/compose").session(session(newbie, "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.topics[?(@.name == 'Khác')].other").value(true))
                .andExpect(jsonPath("$.data.topics[?(@.name == 'Cảnh báo lừa đảo')].scamWarning").value(true))
                .andExpect(jsonPath("$.data.limits.titleMax").value(150))
                .andExpect(jsonPath("$.data.limits.contentMax").value(5000))
                .andExpect(jsonPath("$.data.quota.newAccount").value(true))
                .andExpect(jsonPath("$.data.quota.postsLimit").value(3))
                .andExpect(jsonPath("$.data.canPostLinks").value(false));
        mvc.perform(get("/api/blogs/compose").session(session(tagged, "USER")))
                .andExpect(jsonPath("$.data.quota.newAccount").value(false))
                .andExpect(jsonPath("$.data.canPostLinks").value(true));
        mvc.perform(get("/api/blogs/compose")).andExpect(status().isUnauthorized());
    }

    @Test
    void placeSearchIgnoresAccentsAndScamPostsMarkTheirPlaces() throws Exception {
        String name = jdbc.queryForObject("SELECT name_vi FROM places WHERE id = ?", String.class, place);
        String plain = com.sep490.vsa.common.text.VietnameseText.fold(name).toUpperCase();
        mvc.perform(get("/api/places/search").param("q", plain).session(session(veteran, "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", hasItem((int) place)));
        mvc.perform(get("/api/places/search").param("q", "  ").session(session(veteran, "USER")))
                .andExpect(jsonPath("$.data.items").isEmpty());

        long id = created(send(veteran, post("POST", "Cẩn thận môi giới giả", "Có người giả làm nhân viên",
                List.of(scam), List.of(place))));
        mvc.perform(get("/api/blogs/scam-warnings").param("placeId", String.valueOf(place)))
                .andExpect(jsonPath("$.data[*].blogId", hasItem((int) id)));
    }

    // ---------------------------------------------------------------- helpers

    private long user(String role, int daysOld) {
        String email = "uc11-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'UC11 Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(daysOld))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "UC11 Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    /** A new post (kind POST, sent to /api/blogs) or question (kind QA, sent to /api/questions). */
    private record Body(String kind, String json) {
    }

    private static Body post(String kind, String title, String content, List<Long> topics, List<Long> places) {
        return new Body(kind, "{\"title\":\"" + title + "\",\"content\":\"" + content
                + "\",\"topicIds\":" + topics + ",\"placeIds\":" + places + "}");
    }

    private static MockMultipartFile json(Body body) {
        return new MockMultipartFile("QA".equals(body.kind()) ? "question" : "post", "", "application/json",
                body.json().getBytes(StandardCharsets.UTF_8));
    }

    private ResultActions send(long userId, Body body, MockMultipartFile... files) throws Exception {
        return send(userId, "USER", body, files);
    }

    private ResultActions send(long userId, String role, Body body, MockMultipartFile... files) throws Exception {
        String url = "QA".equals(body.kind()) ? "/api/questions" : "/api/blogs";
        MockMultipartHttpServletRequestBuilder request = multipart(url).file(json(body));
        for (MockMultipartFile f : files) {
            request.file(f);
        }
        return mvc.perform(request.session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF));
    }

    private static long created(ResultActions result) throws Exception {
        String body = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"data\":\\{\"id\":(\\d+).*", "$1"));
    }

    private static MockMultipartFile photo() throws Exception {
        BufferedImage img = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new MockMultipartFile("images", "anh.png", "image/png", out.toByteArray());
    }

    /** A minimal MP4: ftyp + moov/mvhd with the given length. */
    private static MockMultipartFile video(int seconds) {
        ByteBuffer ftyp = ByteBuffer.allocate(16).putInt(16).put("ftypisom".getBytes(StandardCharsets.ISO_8859_1)).putInt(0x200);
        ByteBuffer mvhd = ByteBuffer.allocate(108).putInt(108).put("mvhd".getBytes(StandardCharsets.ISO_8859_1))
                .putInt(0).putInt(0).putInt(0).putInt(1000).putInt(seconds * 1000);
        ByteBuffer moov = ByteBuffer.allocate(8 + 108).putInt(116).put("moov".getBytes(StandardCharsets.ISO_8859_1)).put(mvhd.array());
        ByteBuffer file = ByteBuffer.allocate(16 + 116).put(ftyp.array()).put(moov.array());
        return new MockMultipartFile("video", "clip.mp4", "video/mp4", file.array());
    }

    private String blogStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM blogs WHERE id = ?", String.class, id);
    }

    private int points(long userId) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
    }

    private long postsBy(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE author_id = ?", Long.class, userId);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Tokyo"));
    }

    /** Today's POSTS and VIDEOS counters of usage_counters (block K6); a missing counter is 0. */
    private Map<String, Object> usage(long userId) {
        Map<String, Object> usage = new java.util.HashMap<>(Map.of("posts", 0, "videos", 0));
        jdbc.query("""
                SELECT counter, amount FROM usage_counters
                WHERE owner_key = ? AND usage_date = ? AND counter IN ('POSTS', 'VIDEOS')""",
                (java.sql.ResultSet rs) -> {
                    usage.put(rs.getString(1).toLowerCase(java.util.Locale.ROOT), rs.getInt(2));
                }, userId, java.sql.Date.valueOf(today()));
        return usage;
    }
}
