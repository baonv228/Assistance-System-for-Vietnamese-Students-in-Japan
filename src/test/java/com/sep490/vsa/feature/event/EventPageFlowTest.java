package com.sep490.vsa.feature.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The list page of "Lễ hội và sự kiện" split into pages ({@code GET /api/events/page}), against MySQL
 * ({@code asvsj_test}). Every event of a test holds a word made for it and the list is searched with that word, so the
 * shared database's other events never count; every test runs in a transaction that is rolled back. Calls are made as
 * a guest: the list is public.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class EventPageFlowTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    /** In every event of this test and nowhere else. */
    private String tag;
    private LocalDate today;
    private long moderator;

    @BeforeEach
    void setUp() {
        tag = "evp" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        today = LocalDate.ofInstant(clock.instant(), EventService.JAPAN);
        moderator = user("ACTIVE");
    }

    // ---------------------------------------------------------------- groups and order

    @Test
    void upcomingGroupComesFirstSoonestFirstTwelveAPage() throws Exception {
        long now = event("Đang " + tag, today.minusDays(2), today.plusDays(2));
        List<Long> coming = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            // Inserted in a shuffled order: the list orders them, not the ids
            coming.add(event("Sắp " + i + " " + tag, today.plusDays(3 + (i * 7) % 13 * 4L), today.plusDays(60)));
        }
        event("Qua 1 " + tag, today.minusDays(40), today.minusDays(39));
        event("Qua 2 " + tag, today.minusDays(20), today.minusDays(20));
        event("Qua 3 " + tag, today.minusDays(9), today.minusDays(5));

        String first = page(tag, null, null);
        assertThat((String) JsonPath.read(first, "$.data.tab")).isEqualTo("UPCOMING");
        assertThat(tabs(first)).containsExactly(Map.entry("UPCOMING", 14L), Map.entry("PAST", 3L));
        assertThat(number(first, "$.data.page")).isZero();
        assertThat(number(first, "$.data.size")).isEqualTo(12);
        assertThat(number(first, "$.data.totalItems")).isEqualTo(14);
        assertThat(number(first, "$.data.totalPages")).isEqualTo(2);
        List<Long> firstIds = ids(first);
        assertThat(firstIds).hasSize(12).startsWith(now);
        assertThat((String) JsonPath.read(first, "$.data.items[0].state")).isEqualTo("NOW");
        assertThat(JsonPath.<List<String>>read(first, "$.data.items[1:].state")).containsOnly("UPCOMING");

        String second = page(tag, null, 1);
        assertThat(number(second, "$.data.page")).isEqualTo(1);
        List<Long> secondIds = ids(second);
        assertThat(secondIds).hasSize(2).doesNotContainAnyElementsOf(firstIds);

        // Soonest start first over both pages, the event happening now before every coming one
        List<Long> all = new ArrayList<>(firstIds);
        all.addAll(secondIds);
        List<Long> expected = new ArrayList<>(List.of(now));
        expected.addAll(coming.stream().sorted(Comparator.comparing(this::startOf).thenComparing(Comparator.naturalOrder())).toList());
        assertThat(all).isEqualTo(expected);
        List<String> starts = new ArrayList<>(JsonPath.<List<String>>read(first, "$.data.items[*].startDate"));
        starts.addAll(JsonPath.read(second, "$.data.items[*].startDate"));
        assertThat(starts).isSorted();
    }

    @Test
    void pastGroupShowsTheLatestEndFirst() throws Exception {
        event("Sắp " + tag, today.plusDays(5), today.plusDays(5));
        long longAgo = event("Lâu rồi " + tag, today.minusDays(300), today.minusDays(299));
        // Started long ago but ended yesterday: it is the one people want to review now
        long longRun = event("Dài ngày " + tag, today.minusDays(90), today.minusDays(1));
        long lastWeek = event("Tuần trước " + tag, today.minusDays(8), today.minusDays(7));
        long sameEndA = event("Cùng ngày A " + tag, today.minusDays(30), today.minusDays(30));
        long sameEndB = event("Cùng ngày B " + tag, today.minusDays(31), today.minusDays(30));

        String body = page(tag, "PAST", null);
        assertThat((String) JsonPath.read(body, "$.data.tab")).isEqualTo("PAST");
        assertThat(tabs(body)).containsExactly(Map.entry("UPCOMING", 1L), Map.entry("PAST", 5L));
        // Same end date: the newer event first
        assertThat(ids(body)).containsExactly(longRun, lastWeek, sameEndB, sameEndA, longAgo);
        assertThat(JsonPath.<List<String>>read(body, "$.data.items[*].state")).containsOnly("PAST");
        // Whoever went may still review a past event
        assertThat(JsonPath.<List<Boolean>>read(body, "$.data.items[*].canReview")).containsOnly(true);
        assertThat(number(body, "$.data.totalPages")).isEqualTo(1);
    }

    @Test
    void anEventEndingTodayIsStillUpcomingAndOneThatEndedYesterdayIsPast() throws Exception {
        long endsToday = event("Hôm nay " + tag, today.minusDays(3), today);
        long startsToday = event("Bắt đầu " + tag, today, today.plusDays(1));
        long tomorrow = event("Ngày mai " + tag, today.plusDays(1), today.plusDays(1));
        long yesterday = event("Hôm qua " + tag, today.minusDays(1), today.minusDays(1));

        String upcoming = page(tag, "UPCOMING", null);
        String past = page(tag, "PAST", null);
        // A Japan day turning over between the two answers would move the line: try again tomorrow
        assumeTrue(today.equals(LocalDate.ofInstant(clock.instant(), EventService.JAPAN)));

        assertThat(ids(upcoming)).containsExactly(endsToday, startsToday, tomorrow);
        assertThat(JsonPath.<List<String>>read(upcoming, "$.data.items[*].state"))
                .containsExactly("NOW", "NOW", "UPCOMING");
        assertThat(JsonPath.<List<Integer>>read(upcoming, "$.data.items[*].daysUntil")).containsExactly(0, 0, 1);
        assertThat(ids(past)).containsExactly(yesterday);
    }

    // ---------------------------------------------------------------- which group without a choice

    @Test
    void withoutAChoiceThePastGroupOpensWhenNothingUpcomingMatches() throws Exception {
        long past = event("Qua " + tag, today.minusDays(10), today.minusDays(10));

        String auto = page(tag, null, null);
        assertThat((String) JsonPath.read(auto, "$.data.tab")).isEqualTo("PAST");
        assertThat(ids(auto)).containsExactly(past);

        // The member's own choice is kept even when that group is empty: the page offers the other one
        String chosen = page(tag, "UPCOMING", null);
        assertThat((String) JsonPath.read(chosen, "$.data.tab")).isEqualTo("UPCOMING");
        assertThat(ids(chosen)).isEmpty();
        assertThat(number(chosen, "$.data.totalItems")).isZero();
        assertThat(number(chosen, "$.data.totalPages")).isEqualTo(1);
        assertThat(tabs(chosen)).containsExactly(Map.entry("UPCOMING", 0L), Map.entry("PAST", 1L));
    }

    @Test
    void theGroupIsReadInAnyCaseAndAnUnknownOneLetsTheServerPick() throws Exception {
        long coming = event("Sắp " + tag, today.plusDays(2), today.plusDays(2));
        long past = event("Qua " + tag, today.minusDays(2), today.minusDays(2));

        assertThat(ids(page(tag, "past", null))).containsExactly(past);
        assertThat(ids(page(tag, "Upcoming", null))).containsExactly(coming);
        for (String unknown : List.of("ALL", "now", "", " ")) {
            String body = page(tag, unknown, null);
            assertThat((String) JsonPath.read(body, "$.data.tab")).as(unknown).isEqualTo("UPCOMING");
            assertThat(ids(body)).as(unknown).containsExactly(coming);
        }
    }

    @Test
    void nothingMatching() throws Exception {
        String body = page(tag, null, 3);
        assertThat((String) JsonPath.read(body, "$.data.tab")).isEqualTo("UPCOMING");
        assertThat(tabs(body)).containsExactly(Map.entry("UPCOMING", 0L), Map.entry("PAST", 0L));
        assertThat(ids(body)).isEmpty();
        assertThat(number(body, "$.data.page")).isZero();
        assertThat(number(body, "$.data.totalItems")).isZero();
        assertThat(number(body, "$.data.totalPages")).isEqualTo(1);
        assertThat((String) JsonPath.read(body, "$.data.q")).isEqualTo(tag);
    }

    // ---------------------------------------------------------------- pages

    @Test
    void aPageOutOfRangeAnswersTheNearestOne() throws Exception {
        for (int i = 0; i < 25; i++) {
            event("Qua " + i + " " + tag, today.minusDays(100 - i), today.minusDays(100 - i));
        }
        String last = page(tag, "PAST", 2);
        assertThat(number(last, "$.data.totalPages")).isEqualTo(3);
        assertThat(ids(last)).hasSize(1);

        String beyond = page(tag, "PAST", 99);
        assertThat(number(beyond, "$.data.page")).isEqualTo(2);
        assertThat(ids(beyond)).isEqualTo(ids(last));

        String negative = page(tag, "PAST", -4);
        assertThat(number(negative, "$.data.page")).isZero();
        assertThat(ids(negative)).isEqualTo(ids(page(tag, "PAST", 0))).hasSize(12);

        mvc.perform(get("/api/events/page").param("q", tag).param("page", "abc")).andExpect(status().isBadRequest());
    }

    @Test
    void exactlyTwelveEventsFitOnOnePage() throws Exception {
        for (int i = 0; i < 12; i++) {
            event("Sắp " + i + " " + tag, today.plusDays(i + 1), today.plusDays(i + 1));
        }
        String body = page(tag, null, null);
        assertThat(ids(body)).hasSize(12);
        assertThat(number(body, "$.data.totalPages")).isEqualTo(1);

        event("Sắp 12 " + tag, today.plusDays(20), today.plusDays(20));
        assertThat(number(page(tag, null, null), "$.data.totalPages")).isEqualTo(2);
    }

    // ---------------------------------------------------------------- search

    @Test
    void searchIgnoresAccentsCaseAndLikeSignsAndLeavesDeletedEventsOut() throws Exception {
        long title = event("Lễ hội Tanabata " + tag, today.plusDays(4), today.plusDays(5));
        long place = eventAt("Bắn pháo hoa", "Sông Sumida " + tag, null, today.minusDays(4), today.minusDays(4));
        long cost = eventAt("Chợ đêm", "Ueno", "Vé 500 yên " + tag, today.minusDays(3), today.minusDays(3));
        long deleted = event("Đã xóa " + tag, today.plusDays(6), today.plusDays(6));
        jdbc.update("UPDATE events SET deleted_at = ? WHERE id = ?", Timestamp.from(Instant.now()), deleted);

        String byTag = page(tag, null, null);
        assertThat(tabs(byTag)).containsExactly(Map.entry("UPCOMING", 1L), Map.entry("PAST", 2L));
        assertThat(ids(byTag)).containsExactly(title);
        assertThat(ids(page(tag, "PAST", null))).containsExactly(cost, place);

        assertThat(ids(page("  LE HOI tanabata " + tag.toUpperCase() + "  ", null, null))).containsExactly(title);
        assertThat((String) JsonPath.read(page("  " + tag + "  ", null, null), "$.data.q")).isEqualTo(tag);
        assertThat(ids(page("song sumida " + tag, null, null))).containsExactly(place);
        // "_" and "%" are plain letters, not LIKE wildcards ("_" in place of the tag's 6th letter would match it)
        String underscore = page(tag.substring(0, 5) + "_" + tag.substring(6), null, null);
        assertThat(tabs(underscore)).containsExactly(Map.entry("UPCOMING", 0L), Map.entry("PAST", 0L));
        assertThat(ids(page("Lễ hội%" + tag, null, null))).isEmpty();
    }

    @Test
    void aSearchTextLongerThan100CharactersIsCut() throws Exception {
        String longText = tag + "x".repeat(150);
        String body = page(longText, null, null);
        assertThat((String) JsonPath.read(body, "$.data.q")).isEqualTo(longText.substring(0, 100));
    }

    @Test
    void withoutASearchEveryEventCounts() throws Exception {
        event("Sắp " + tag, today.plusDays(2), today.plusDays(2));
        event("Qua " + tag, today.minusDays(2), today.minusDays(2));
        Map<String, Object> inDb = jdbc.queryForMap("""
                SELECT COALESCE(SUM(end_date >= ?), 0) AS up, COALESCE(SUM(end_date < ?), 0) AS past
                FROM events WHERE deleted_at IS NULL""", Date.valueOf(today), Date.valueOf(today));

        String body = page(null, null, null);
        assertThat((Object) JsonPath.read(body, "$.data.q")).isNull();
        long up = ((Number) inDb.get("up")).longValue();
        long past = ((Number) inDb.get("past")).longValue();
        assertThat(tabs(body)).containsExactly(Map.entry("UPCOMING", up), Map.entry("PAST", past));
        assertThat(number(body, "$.data.totalItems")).isEqualTo(up);
        assertThat(ids(body)).hasSize((int) Math.min(12, up));
        assertThat(number(page(null, "PAST", null), "$.data.totalPages")).isEqualTo(Math.max(1, (past + 11) / 12));
    }

    // ---------------------------------------------------------------- what a card shows

    @Test
    void cardsCarryTheRatingOfPublishedReviewsByActiveAccounts() throws Exception {
        long rated = event("Có review " + tag, today.minusDays(20), today.minusDays(18));
        long empty = event("Chưa review " + tag, today.minusDays(10), today.minusDays(10));
        int year = today.minusDays(20).getYear();
        review(user("ACTIVE"), rated, year, 4, "PUBLISHED");
        review(user("ACTIVE"), rated, year, 5, "PUBLISHED");
        review(user("ACTIVE"), rated, year, 1, "PROCESSING");
        review(user("LOCKED"), rated, year, 1, "PUBLISHED");

        String body = page(tag, "PAST", null);
        assertThat(ids(body)).containsExactly(empty, rated);
        Map<String, Object> withReviews = JsonPath.read(body, "$.data.items[1]");
        assertThat(withReviews).containsEntry("reviewCount", 2).containsEntry("avgRating", 4.5)
                .containsEntry("title", "Có review " + tag).containsEntry("locationName", "Ueno")
                .containsEntry("reviewYear", year).containsEntry("coverUrl", null);
        Map<String, Object> without = JsonPath.read(body, "$.data.items[0]");
        assertThat(without).containsEntry("reviewCount", 0).containsEntry("avgRating", null);
    }

    @Test
    void theFullListStaysForOtherCallers() throws Exception {
        long coming = event("Sắp " + tag, today.plusDays(2), today.plusDays(2));
        long past = event("Qua " + tag, today.minusDays(2), today.minusDays(2));
        String body = mvc.perform(get("/api/events").param("q", tag))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // Soonest first, past ones included, no paging
        assertThat(JsonPath.<List<Number>>read(body, "$.data[*].id").stream().map(Number::longValue).toList())
                .containsExactly(past, coming);
    }

    // ---------------------------------------------------------------- helpers

    private String page(String q, String tab, Integer page) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/events/page");
        if (q != null) request.param("q", q);
        if (tab != null) request.param("tab", tab);
        if (page != null) request.param("page", String.valueOf(page));
        return mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(String body) {
        return JsonPath.<List<Number>>read(body, "$.data.items[*].id").stream().map(Number::longValue).toList();
    }

    private static List<Map.Entry<String, Long>> tabs(String body) {
        List<Map<String, Object>> tabs = JsonPath.read(body, "$.data.tabs");
        return tabs.stream().map(t -> Map.entry((String) t.get("code"), ((Number) t.get("count")).longValue())).toList();
    }

    private static long number(String body, String path) {
        return ((Number) JsonPath.read(body, path)).longValue();
    }

    private LocalDate startOf(long eventId) {
        return jdbc.queryForObject("SELECT start_date FROM events WHERE id = ?", Date.class, eventId).toLocalDate();
    }

    private long event(String title, LocalDate start, LocalDate end) {
        return eventAt(title, "Ueno", null, start, end);
    }

    private long eventAt(String title, String location, String cost, LocalDate start, LocalDate end) {
        jdbc.update("""
                INSERT INTO events (title, start_date, end_date, location_name, cost_note, created_by)
                VALUES (?, ?, ?, ?, ?, ?)""", title, Date.valueOf(start), Date.valueOf(end), location, cost, moderator);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long user(String status) {
        String email = "evp-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Event Page Test', 'USER', ?, TRUE, ?)""",
                email, status, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private void review(long author, long eventId, int year, int rating, String status) {
        jdbc.update("""
                INSERT INTO reviews (author_id, event_id, event_year, rating, content, status)
                VALUES (?, ?, ?, ?, 'Đi vui, đông người nhưng đáng đi.', ?)""", author, eventId, year, rating, status);
    }
}
