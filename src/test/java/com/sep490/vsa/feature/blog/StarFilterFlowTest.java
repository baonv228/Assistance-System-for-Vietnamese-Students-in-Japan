package com.sep490.vsa.feature.blog;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Lọc theo số sao" of the Blog (user request 17/12/2026): {@code GET /api/blogs?stars=1..5} keeps the posts whose
 * average, as the cards show it (one decimal), rounds half up to that many stars (4.5 → 5, 4.4 → 4), counting only
 * raters whose account is ACTIVE and only posts with {@code rating_min_count} ratings; {@code starCounts} says how many
 * posts of the search and topics each choice holds. The SQL ({@link Ratings#blogStarsSql}) is compared with
 * {@link Ratings#roundedStars(int, long, int)} for every count from 3 to 8 ratings and every sum, and for 10,009 ratings
 * whose tenths are 44.99995 (rounding decimals early would give 5 stars). Own database, migrated like the others;
 * every post is found through a word only this test uses.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_starfilter_test_20261217?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class StarFilterFlowTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private NamedParameterJdbcTemplate named;

    private String word;
    private long author;
    private final List<Long> raters = new ArrayList<>();
    private final List<Long> blogs = new ArrayList<>();
    private String minCountBefore;

    @BeforeEach
    void setUp() {
        // letters only, so the accent-folding search matches it exactly
        word = "starfilter" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user("ACTIVE");
        for (int i = 0; i < 8; i++) {
            raters.add(user("ACTIVE"));
        }
        List<String> stored = jdbc.queryForList(
                "SELECT setting_value FROM system_settings WHERE setting_key = 'rating_min_count'", String.class);
        minCountBefore = stored.isEmpty() ? null : stored.get(0);
        setMinCount("3");
    }

    @AfterEach
    void cleanUp() {
        // ratings and topic links go with the post (ON DELETE CASCADE)
        blogs.forEach(id -> jdbc.update("DELETE FROM blogs WHERE id = ?", id));
        if (minCountBefore == null) {
            jdbc.update("DELETE FROM system_settings WHERE setting_key = 'rating_min_count'");
        } else {
            setMinCount(minCountBefore);
        }
    }

    @Test
    void eachChoiceKeepsThePostsWhoseShownAverageRoundsToIt() throws Exception {
        long five = post(5, 5, 4, 4);             // 18 / 4 = 4.5 → 5 (the example of the request)
        long allFive = post(5, 5, 5);             // 5.0 → 5
        long fourFour = post(5, 5, 4, 4, 4);      // 22 / 5 = 4.4 → 4
        long fourThree = post(5, 4, 4);           // 13 / 3 = 4.33 → 4.3 → 4
        long threeFive = post(4, 4, 3, 3);        // 14 / 4 = 3.5 → 4
        long threeFour = post(4, 3, 3, 4, 3);     // 17 / 5 = 3.4 → 3
        long oneFive = post(2, 1, 2, 1);          // 6 / 4 = 1.5 → 2
        long one = post(1, 1, 1);                 // 1.0 → 1
        long two = post(5, 5);                    // two ratings: no average shown, in no choice
        long none = post();                       // no rating

        assertThat(ids(list("&stars=5"))).containsExactlyInAnyOrder(five, allFive);
        assertThat(ids(list("&stars=4"))).containsExactlyInAnyOrder(fourFour, fourThree, threeFive);
        assertThat(ids(list("&stars=3"))).containsExactly(threeFour);
        assertThat(ids(list("&stars=2"))).containsExactly(oneFive);
        assertThat(ids(list("&stars=1"))).containsExactly(one);

        // "Tất cả": every post, the ones without stars too, and the same counts
        String all = list("");
        assertThat(ids(all)).containsExactlyInAnyOrder(five, allFive, fourFour, fourThree, threeFive, threeFour, oneFive,
                one, two, none);
        assertThat(starCounts(all)).containsExactly(1L, 1L, 1L, 3L, 2L);
        assertThat((Boolean) JsonPath.read(all, "$.data.filtered")).isTrue();       // the search word

        // the card of a filtered list still shows the average the filter read
        String fours = list("&stars=4");
        List<Number> shown = JsonPath.read(fours, "$.data.items[?(@.id == " + threeFive + ")].rating.average");
        assertThat(shown).hasSize(1);
        assertThat(shown.get(0).doubleValue()).isEqualTo(3.5);
        assertThat((Integer) JsonPath.read(fours, "$.data.totalItems")).isEqualTo(3);
    }

    @Test
    void theCountsFollowTheSearchAndTopicsButNeverTheirOwnChoice() throws Exception {
        long topic = jdbc.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND NOT is_other", Long.class);
        long fiveInTopic = post(5, 5, 5);
        long fourInTopic = post(4, 4, 4);
        long fourOutside = post(4, 4, 4);
        long oneOutside = post(1, 1, 1);
        jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", fiveInTopic, topic);
        jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", fourInTopic, topic);

        // choosing 4 stars changes the list, not the counts of the menu
        String fours = list("&stars=4");
        assertThat(ids(fours)).containsExactlyInAnyOrder(fourInTopic, fourOutside);
        assertThat(starCounts(fours)).containsExactly(1L, 0L, 0L, 2L, 1L);
        // a topic narrows both
        String inTopic = list("&stars=4&topicIds=" + topic);
        assertThat(ids(inTopic)).containsExactly(fourInTopic);
        assertThat(starCounts(inTopic)).containsExactly(0L, 0L, 0L, 1L, 1L);
        // a choice nobody holds: an empty, filtered page with its counts
        String threes = list("&stars=3");
        assertThat(ids(threes)).isEmpty();
        assertThat((Boolean) JsonPath.read(threes, "$.data.filtered")).isTrue();
        assertThat((Integer) JsonPath.read(threes, "$.data.totalPages")).isEqualTo(1);
        assertThat(starCounts(threes)).containsExactly(1L, 0L, 0L, 2L, 1L);
        // without any search the star filter alone also marks the page as filtered
        String everywhere = body(get("/api/blogs?stars=1&size=1"));
        assertThat((Boolean) JsonPath.read(everywhere, "$.data.filtered")).isTrue();
        assertThat(oneOutside).isPositive();
    }

    @Test
    void lockedRatersDropOutAndHiddenContentNeverShows() throws Exception {
        long locked = user("LOCKED");
        // 5 + 5 + 5 + 1 = 4.0 with the locked rater's 1, 5.0 without it
        long withLockedRater = post(5, 5, 5);
        rate(withLockedRater, locked, 1);
        // 5 + 4 + the locked rater's 5: only two active ratings, no average
        long twoActive = post(5, 4);
        rate(twoActive, locked, 5);
        // never in the Blog: a question, a post of a locked author, a hidden post
        long question = blog(author, "QA", "PUBLISHED");
        rateAll(question, 5, 5, 5);
        long lockedAuthor = blog(user("LOCKED"), "POST", "PUBLISHED");
        rateAll(lockedAuthor, 5, 5, 5);
        long hidden = blog(author, "POST", "HIDDEN");
        rateAll(hidden, 5, 5, 5);

        assertThat(ids(list("&stars=5"))).containsExactly(withLockedRater);
        assertThat(ids(list("&stars=4"))).isEmpty();
        assertThat(starCounts(list(""))).containsExactly(0L, 0L, 0L, 0L, 1L);

        // unlocking the rater brings the 1★ back: 4.0 → 4 stars
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", locked);
        assertThat(ids(list("&stars=4"))).containsExactly(withLockedRater);
        // and gives the other post its third rating: (5 + 4 + 5) / 3 = 4.67 → 4.7 → 5
        assertThat(ids(list("&stars=5"))).containsExactly(twoActive);
    }

    @Test
    void anAuthorAlsoFindsTheirOwnPostBeingScannedOthersDoNot() throws Exception {
        // a published post edited with a new photo goes back to PROCESSING and keeps its ratings
        long scanning = blog(author, "POST", "PROCESSING");
        rateAll(scanning, 5, 5, 4);
        MockHttpServletRequestBuilder asAuthor = get("/api/blogs?size=30&stars=5&q=" + word).session(session(author));
        assertThat(ids(body(asAuthor))).containsExactly(scanning);
        assertThat(ids(list("&stars=5"))).isEmpty();
        assertThat(ids(body(get("/api/blogs?size=30&stars=5&q=" + word).session(session(raters.get(0)))))).isEmpty();
    }

    @Test
    void theMinimumNumberOfRatingsIsTheAdminSettingKeptWithinThreeToTwenty() throws Exception {
        long three = post(5, 5, 5);
        long four = post(5, 5, 5, 5);
        long five = post(5, 5, 5, 5, 4);          // 24 / 5 = 4.8 → 5
        long two = post(5, 5);

        setMinCount("5");
        assertThat(ids(list("&stars=5"))).containsExactly(five);
        assertThat(starCounts(list(""))).containsExactly(0L, 0L, 0L, 0L, 1L);
        setMinCount("4");
        assertThat(ids(list("&stars=5"))).containsExactlyInAnyOrder(four, five);
        // a 1 or 2 saved before RT-04 is read as 3: two ratings still show nothing
        setMinCount("1");
        assertThat(ids(list("&stars=5"))).containsExactlyInAnyOrder(three, four, five);
        assertThat(ids(list("&stars=5"))).doesNotContain(two);
        // more than 20 is read as 20
        setMinCount("99");
        assertThat(ids(list("&stars=5"))).isEmpty();
    }

    @Test
    void aStarsParameterThatIsNotOneToFiveIsRefused() throws Exception {
        for (String bad : List.of("0", "6", "4.5", "05", "abc", "-1", "4,5")) {
            String json = mvc.perform(get("/api/blogs").param("stars", bad)).andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat((String) JsonPath.read(json, "$.message")).as(bad).isEqualTo(BlogFeedQuery.BAD_STARS);
        }
        // empty = no filter
        mvc.perform(get("/api/blogs").param("stars", "")).andExpect(status().isOk());
        mvc.perform(get("/api/blogs").param("stars", " 4 ")).andExpect(status().isOk());
    }

    @Test
    void theFilterWorksWithEverySortAndWithPaging() throws Exception {
        long a = post(4, 4, 4);                   // 4.0
        long b = post(5, 4, 4, 4);                // 4.25 → 4.3
        long c = post(4, 4, 3, 4);                // 3.75 → 3.8
        post(5, 5, 5);                            // 5 stars, never listed below
        assertThat(ids(list("&stars=4&sort=RATING"))).containsExactly(b, a, c);
        assertThat(ids(list("&stars=4&sort=LIKES"))).containsExactlyInAnyOrder(a, b, c);
        assertThat(ids(list("&stars=4&sort=COMMENTS"))).containsExactlyInAnyOrder(a, b, c);

        String first = body(get("/api/blogs?size=2&page=0&stars=4&sort=RATING&q=" + word));
        assertThat(ids(first)).containsExactly(b, a);
        assertThat((Integer) JsonPath.read(first, "$.data.totalItems")).isEqualTo(3);
        assertThat((Integer) JsonPath.read(first, "$.data.totalPages")).isEqualTo(2);
        assertThat(ids(body(get("/api/blogs?size=2&page=1&stars=4&sort=RATING&q=" + word)))).containsExactly(c);
        // a page past the end of the filtered list falls back to its last page
        String past = body(get("/api/blogs?size=2&page=9&stars=4&sort=RATING&q=" + word));
        assertThat((Integer) JsonPath.read(past, "$.data.page")).isEqualTo(1);
        assertThat(ids(past)).containsExactly(c);
    }

    @Test
    void theSqlAgreesWithJavaForEveryCountFromThreeToEightAndEverySum() throws Exception {
        Map<Long, Integer> expected = new LinkedHashMap<>();
        long[] counts = new long[5];
        for (int count = 3; count <= 8; count++) {
            for (int sum = count; sum <= 5 * count; sum++) {
                long id = blog(author, "POST", "PUBLISHED");
                rateAll(id, spread(count, sum));
                int stars = Ratings.roundedStars(count, sum, 3);
                expected.put(id, stars);
                counts[stars - 1]++;
            }
        }
        // the expression itself, post by post
        Map<Long, Integer> fromSql = new HashMap<>();
        named.query("SELECT b.id, " + Ratings.blogStarsSql() + " FROM blogs b WHERE b.id IN (:ids)",
                Map.of("ids", expected.keySet(), "ratingMin", 3),
                rs -> {
                    fromSql.put(rs.getLong(1), rs.getInt(2));
                });
        assertThat(fromSql).isEqualTo(expected);
        // and through the API: the counts and each choice's total
        assertThat(starCounts(list(""))).containsExactly(counts[0], counts[1], counts[2], counts[3], counts[4]);
        for (int stars = 1; stars <= 5; stars++) {
            String json = list("&stars=" + stars);
            assertThat(((Number) JsonPath.read(json, "$.data.totalItems")).longValue()).as("%d sao", stars)
                    .isEqualTo(counts[stars - 1]);
        }
    }

    @Test
    void theSqlStaysExactJustBelowAHalf() {
        // 5,505 × 4★ + 4,504 × 5★ = 44,540 / 10,009 = 4.449995 → 4,4 → 4 stars. The tenths, (20 × 44,540 + 10,009) /
        // 20,018 = 44.99995…, would become 45 (5 stars) with any rounding of decimals before the integer division.
        assertThat(Ratings.of(10009, 44540, 3, null, null).average()).isEqualTo(4.4);
        assertThat(Ratings.roundedStars(10009, 44540, 3)).isEqualTo(4);
        String digits = "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
        String rows = "SELECT CASE WHEN n < 5505 THEN 4 ELSE 5 END AS value FROM (SELECT a.d + 10 * b.d + 100 * c.d "
                + "+ 1000 * e.d + 10000 * f.d AS n FROM " + digits + " a, " + digits + " b, " + digits + " c, " + digits
                + " e, (SELECT 0 d UNION ALL SELECT 1) f) seq WHERE n < 10009";
        String ratingsOfPost = "FROM interactions r WHERE r.blog_id = b.id AND r.kind = 'RATING' AND "
                + Ratings.ACTIVE_RATER;
        assertThat(Ratings.blogStarsSql()).contains(ratingsOfPost);
        String sql = Ratings.blogStarsSql().replace(ratingsOfPost, "FROM (" + rows + ") r");
        Integer stars = named.queryForObject("SELECT " + sql, Map.of("ratingMin", 3), Integer.class);
        assertThat(stars).isEqualTo(4);
    }

    // ---------------------------------------------------------------- helpers

    private String list(String filters) throws Exception {
        return body(get("/api/blogs?size=30&q=" + word + filters));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(String json) {
        List<Number> ids = JsonPath.read(json, "$.data.items[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private static List<Long> starCounts(String json) {
        List<Number> counts = JsonPath.read(json, "$.data.starCounts");
        return counts.stream().map(Number::longValue).toList();
    }

    /** A published post of the author with one rating of each of these stars, from different raters. */
    private long post(int... stars) {
        long id = blog(author, "POST", "PUBLISHED");
        rateAll(id, stars);
        return id;
    }

    private void rateAll(long blogId, int... stars) {
        for (int i = 0; i < stars.length; i++) {
            rate(blogId, raters.get(i), stars[i]);
        }
    }

    private void rate(long blogId, long userId, int stars) {
        jdbc.update("INSERT INTO interactions (blog_id, user_id, kind, value) VALUES (?, ?, 'RATING', ?)",
                blogId, userId, stars);
    }

    /** {@code count} ratings of 1–5 stars adding up to {@code sum}. */
    private static int[] spread(int count, int sum) {
        int[] stars = new int[count];
        int left = sum - count;                                  // every rating starts at 1
        for (int i = 0; i < count; i++) {
            int extra = Math.min(4, left);
            stars[i] = 1 + extra;
            left -= extra;
        }
        return stars;
    }

    private long user(String status) {
        String email = "starfilter-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Star Filter Test', 'USER', ?, TRUE, ?)""",
                email, status, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long blog(long authorId, String type, String status) {
        // one second apart, so "Mới nhất" has a fixed order
        Instant created = Instant.now().minus(Duration.ofHours(2)).plusSeconds(blogs.size());
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                authorId, type, "Lọc sao " + word + " " + blogs.size(), "Nội dung " + word, status,
                Timestamp.from(created), Timestamp.from(created));
        long id = jdbc.queryForObject("SELECT MAX(id) FROM blogs WHERE author_id = ?", Long.class, authorId);
        blogs.add(id);
        return id;
    }

    private void setMinCount(String value) {
        int updated = jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = 'rating_min_count'",
                value);
        if (updated == 0) {
            jdbc.update("INSERT INTO system_settings (setting_key, setting_value) VALUES ('rating_min_count', ?)", value);
        }
    }

    private static MockHttpSession session(long userId) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Star Filter Test", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return session;
    }
}
