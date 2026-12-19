package com.sep490.vsa.feature.place;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.admin.AdminDtos.ActivityLogItem;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.place.PlaceModerationDtos.DismissRequest;
import com.sep490.vsa.feature.place.PlaceModerationRepository.HistoryRow;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K5: a place event is one row of {@code activity_logs} (target PLACE); the rows with {@code history_detail} are
 * the place's "Lịch sử" tab. Moderator actions, "Không trùng" pairs, merges, the Admin log's role filter, the
 * dashboard's staff-only list, the new CHECKs and the OSM tags read from {@code place_categories.osm_tags}, against
 * MySQL ({@code asvsj_test}).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PlaceEventLogFlowTest {

    private static final String CSRF = "test-csrf-token";
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlaceMergeService merges;
    @Autowired
    private PlaceAdminService admin;
    @Autowired
    private PlaceRepository places;
    @Autowired
    private ActivityLogService logs;
    @MockBean
    private ImageModerator moderator;

    private String word;
    private long mod;
    private double lat;
    private double lng;

    @BeforeEach
    void setUp() {
        word = "ev" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        mod = user("MODERATOR");
        lat = 33 + ThreadLocalRandom.current().nextDouble(3);
        lng = 131 + ThreadLocalRandom.current().nextDouble(8);
    }

    @Test
    void eachModeratorActionOnAPlaceIsOneLogRowAndOneHistoryLine() throws Exception {
        long id = saved(act(post("/api/moderator/places"), form("Quán Sen " + word, false)));
        act(put("/api/moderator/places/" + id), form("Quán Mới " + word, true)).andExpect(status().isOk());
        long reason = jdbc.queryForObject("SELECT id FROM reason_options WHERE scope = 'PLACE_REMOVE' AND sort_order = 1",
                Long.class);
        act(post("/api/moderator/places/" + id + "/remove"), "{\"reasonId\":" + reason + ",\"note\":\"Đã thành bãi xe\"}")
                .andExpect(status().isOk());
        act(post("/api/moderator/places/" + id + "/restore"), "").andExpect(status().isOk());

        assertThat(jdbc.queryForList("""
                SELECT CONCAT(action, '|', actor_role, '|', actor_id = ?, '|', history_detail IS NOT NULL, '|', description)
                FROM activity_logs WHERE target_type = 'PLACE' AND target_id = ? ORDER BY id""", String.class, mod, id))
                .containsExactly(
                        "PLACE_CREATED|MODERATOR|1|1|Thêm địa điểm “Quán Sen " + word + "”",
                        "PLACE_UPDATED|MODERATOR|1|1|Sửa địa điểm “Quán Mới " + word + "”",
                        "PLACE_REMOVED|MODERATOR|1|1|Gỡ địa điểm “Quán Mới " + word + "”: Không còn tồn tại",
                        "PLACE_RESTORED|MODERATOR|1|1|Khôi phục địa điểm “Quán Mới " + word + "”");
        assertThat(jdbc.queryForObject("""
                SELECT history_detail = JSON_OBJECT('source', 'MODERATOR', 'via', 'MODERATOR') FROM activity_logs
                WHERE target_type = 'PLACE' AND target_id = ? AND action = 'PLACE_CREATED'""", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(new_value->>'$.status', '/', history_detail->>'$.reason', '/', history_detail->>'$.note')
                FROM activity_logs WHERE target_type = 'PLACE' AND target_id = ? AND action = 'PLACE_REMOVED'""",
                String.class, id)).isEqualTo("REMOVED/Không còn tồn tại/Đã thành bãi xe");

        // The tab reads the same rows, newest first, with the words and texts of before K5
        mvc.perform(get("/api/moderator/places/" + id).session(session(mod, "MODERATOR"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.history[*].action", contains("RESTORED", "REMOVED", "EDITED", "CREATED")))
                .andExpect(jsonPath("$.data.history[0].text").value("Khôi phục lên bản đồ"))
                .andExpect(jsonPath("$.data.history[1].text").value("Gỡ khỏi bản đồ: Không còn tồn tại (Đã thành bãi xe)"))
                .andExpect(jsonPath("$.data.history[2].text").value("Sửa thông tin · Tên tiếng Việt: Quán Sen " + word
                        + " → Quán Mới " + word))
                .andExpect(jsonPath("$.data.history[3].text").value("Moderator cắm ghim tay"))
                .andExpect(jsonPath("$.data.history[3].actorName").value("Event Log Test"));
    }

    @Test
    void notTheSameIsARowOnEachPlaceAndASecondMarkAnswersConflict() throws Exception {
        long a = place("Lawson " + word);
        long b = place("Lawson " + word + " Nippori");
        assertThat(pairListed(a, b)).isTrue();

        act(post("/api/moderator/merges/dismiss"), "{\"aId\":" + b + ",\"bId\":" + a + "}").andExpect(status().isOk());
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(target_id, '>', history_detail->>'$.otherPlaceId') FROM activity_logs
                WHERE action = 'PLACE_DUPLICATE_DISMISSED' AND target_type = 'PLACE' AND target_id IN (?, ?)
                ORDER BY id""", String.class, a, b))
                .containsExactly(Math.min(a, b) + ">" + Math.max(a, b), Math.max(a, b) + ">" + Math.min(a, b));
        assertThat(pairListed(a, b)).isFalse();
        act(post("/api/moderator/merges/dismiss"), "{\"aId\":" + a + ",\"bId\":" + b + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Cặp này đã được đánh dấu không trùng."));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED' "
                + "AND target_id IN (?, ?)", Integer.class, a, b)).isEqualTo(2);
        // Each place's history says so
        mvc.perform(get("/api/moderator/places/" + a).session(session(mod, "MODERATOR")))
                .andExpect(jsonPath("$.data.history[0].action").value("NOT_DUPLICATE"))
                .andExpect(jsonPath("$.data.history[0].text").value("Đánh dấu không trùng với địa điểm #" + b));
        // A row without otherPlaceId (only hand SQL writes one) does not break the queue
        jdbc.update("""
                INSERT INTO activity_logs (actor_id, action, target_type, target_id, history_detail, description)
                VALUES (?, 'PLACE_DUPLICATE_DISMISSED', 'PLACE', ?, JSON_OBJECT(), 'hand-made')""", mod, a);
        try {
            assertThat(pairListed(a, b)).isFalse();
            assertThat(merges.pairs()).isNotNull();
        } finally {
            jdbc.update("DELETE FROM activity_logs WHERE description = 'hand-made' AND target_id = ?", a);
        }
    }

    @Test
    void twoModeratorsMarkingOnePairAtOnceWriteItOnce() throws Exception {
        long mod2 = user("MODERATOR");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                long a = place("Family Mart " + word + " " + round);
                long b = place("FamilyMart " + word + " " + round);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Object>> results = new ArrayList<>();
                for (long[] who : new long[][] {{mod, a, b}, {mod2, b, a}}) {
                    Callable<Object> task = () -> {
                        start.await();
                        try {
                            return merges.dismiss(who[0], new DismissRequest(who[1], who[2]));
                        } catch (ApiException e) {
                            return e;
                        }
                    };
                    results.add(pool.submit(task));
                }
                start.countDown();
                int done = 0;
                int conflicts = 0;
                for (Future<Object> result : results) {
                    Object outcome = result.get(30, TimeUnit.SECONDS);
                    if (outcome instanceof ApiException e) {
                        assertThat(e.getMessage()).as("round %d", round).isEqualTo("Cặp này đã được đánh dấu không trùng.");
                        conflicts++;
                    } else {
                        done++;
                    }
                }
                assertThat(done).as("round %d", round).isEqualTo(1);
                assertThat(conflicts).as("round %d", round).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED' "
                        + "AND target_id IN (?, ?)", Integer.class, a, b)).as("round %d", round).isEqualTo(2);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aMergeWritesOneRowOnEachPlaceAndKeepsTheChosenSides() throws Exception {
        long kept = place("Phở Hà Nội " + word);
        long other = place("Pho Hanoi " + word);
        act(post("/api/moderator/merges"), "{\"keptId\":" + kept + ",\"mergedId\":" + other
                + ",\"fields\":{\"nameEn\":\"MERGED\"},\"confirmed\":true}").andExpect(status().isOk());

        assertThat(jdbc.queryForObject("""
                SELECT JSON_OBJECT('nameVi', 'KEPT', 'nameJa', 'KEPT', 'nameEn', 'MERGED', 'address', 'KEPT',
                                   'categoryId', 'KEPT', 'areaId', 'KEPT', 'position', 'KEPT') = JSON_EXTRACT(new_value, '$.fields')
                       AND old_value = JSON_OBJECT('merged', ?) AND history_detail->>'$.from' = ?
                FROM activity_logs WHERE action = 'PLACE_MERGED' AND target_type = 'PLACE' AND target_id = ?""",
                Boolean.class, other, String.valueOf(other), kept)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(new_value->>'$.status', '/', new_value->>'$.into', '/', history_detail = JSON_OBJECT('into', ?))
                FROM activity_logs WHERE action = 'PLACE_MERGED' AND target_type = 'PLACE' AND target_id = ?""",
                String.class, kept, other)).isEqualTo("MERGED/" + kept + "/1");
        mvc.perform(get("/api/moderator/places/" + other).session(session(mod, "MODERATOR")))
                .andExpect(jsonPath("$.data.history[0].text").value("Gộp vào địa điểm #" + kept));
    }

    @Test
    void theAdminLogFiltersByRoleAndTheDashboardListsStaffOnly() throws Exception {
        long member = user("USER");
        long adminId = user("ADMIN");
        long placeId = place("Ghim " + word);
        Timestamp later = Timestamp.from(Instant.parse("2099-01-01T00:00:00Z"));
        jdbc.update("""
                INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, history_detail, description, created_at)
                VALUES (?, 'USER', 'PIN_CREATED', 'PLACE', ?, JSON_OBJECT('source', 'USER', 'via', 'PIN'), ?, ?),
                       (?, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', ?, JSON_OBJECT('changes', JSON_ARRAY()), ?, ?)""",
                member, placeId, "member pin " + word, later, mod, placeId, "moderator edit " + word, later);
        try {
            logsOf(adminId, "PIN_CREATED", "USER")
                    .andExpect(jsonPath("$.data.items[*].description", hasItem("member pin " + word)))
                    .andExpect(jsonPath("$.data.items[*].actorRole", everyItem(org.hamcrest.Matchers.is("USER"))))
                    .andExpect(jsonPath("$.data.total").value(count("""
                            SELECT COUNT(*) FROM activity_logs WHERE action = 'PIN_CREATED' AND actor_role = 'USER'""")));
            logsOf(adminId, "PIN_CREATED", "STAFF")
                    .andExpect(jsonPath("$.data.items[*].description", not(hasItem("member pin " + word))))
                    .andExpect(jsonPath("$.data.total").value(count("""
                            SELECT COUNT(*) FROM activity_logs WHERE action = 'PIN_CREATED'
                              AND (actor_role IS NULL OR actor_role <> 'USER')""")));
            logsOf(adminId, "PLACE_UPDATED", "moderator")
                    .andExpect(jsonPath("$.data.items[*].description", hasItem("moderator edit " + word)))
                    .andExpect(jsonPath("$.data.items[*].actorRole", everyItem(org.hamcrest.Matchers.is("MODERATOR"))));
            // an unknown role filters nothing
            logsOf(adminId, "PIN_CREATED", "SOMEONE")
                    .andExpect(jsonPath("$.data.items[*].description", hasItem("member pin " + word)));

            List<ActivityLogItem> recent = logs.getRecentLogs(10);
            assertThat(recent).extracting(ActivityLogItem::actorRole).doesNotContain("USER");
            assertThat(recent).extracting(ActivityLogItem::description).contains("moderator edit " + word)
                    .doesNotContain("member pin " + word);
        } finally {
            jdbc.update("DELETE FROM activity_logs WHERE description IN (?, ?)", "member pin " + word,
                    "moderator edit " + word);
        }
    }

    @Test
    void theNewChecksRefuseWhatTheCodeNeverWrites() {
        String log = "INSERT INTO activity_logs (action, target_type, target_id, history_detail, description) "
                + "VALUES ('K5_CHECK', ?, ?, ?, ?)";
        assertCheck("ck_log_history", log, "USER", 1, "{}", word);
        assertCheck("ck_log_history", log, null, 1, "{}", word);
        assertCheck("ck_log_history", log, "PLACE", null, "{}", word);
        assertCheck("ck_log_history", log, "PLACE", 1, "[]", word);
        jdbc.update(log, "PLACE", 1, "{\"reports\": 2}", word);
        jdbc.update(log, "SETTING", null, null, word);
        assertThat(count("SELECT COUNT(*) FROM activity_logs WHERE action = 'K5_CHECK' AND description = '" + word + "'"))
                .isEqualTo(2);
        jdbc.update("DELETE FROM activity_logs WHERE action = 'K5_CHECK' AND description = ?", word);

        String tags = "UPDATE place_categories SET osm_tags = ? WHERE id = 'other'";
        try {
            assertCheck("ck_pcat_osm_tags", tags, "[\"Shop=Bakery\"]");
            assertCheck("ck_pcat_osm_tags", tags, "[\"shop=bakery\", \"shop=bakery\"]");
            assertCheck("ck_pcat_osm_tags", tags, "\"shop=bakery\"");
            assertCheck("ck_pcat_osm_tags", tags, "[\"shop\"]");
            jdbc.update(tags, "[]");
            jdbc.update(tags, "[\"shop=k5_" + word + "\"]");
        } finally {
            jdbc.update(tags, (Object) null);
        }
    }

    @Test
    void osmTagsAreReadFromTheCategoriesIgnoringCaseAndTheFirstCategoryWins() {
        assertThat(places.categoriesOfTags(List.of("SHOP=Bakery", "unknown=" + word)))
                .containsOnlyKeys("shop=bakery")
                .hasEntrySatisfying("shop=bakery", c -> assertThat(c.id()).isEqualTo("food"));

        List<String> order = jdbc.queryForList("SELECT id FROM place_categories ORDER BY sort_order, id", String.class);
        String first = order.get(0);
        String last = order.get(order.size() - 1);
        Map<String, Object> before = new java.util.HashMap<>();
        for (String id : List.of(first, last)) {
            before.put(id, jdbc.queryForObject("SELECT CAST(osm_tags AS CHAR) FROM place_categories WHERE id = ?",
                    String.class, id));
        }
        String tag = "k5test=" + word;
        try {
            for (String id : List.of(last, first)) {
                jdbc.update("UPDATE place_categories SET osm_tags = JSON_ARRAY_APPEND(COALESCE(osm_tags, JSON_ARRAY()), "
                        + "'$', ?) WHERE id = ?", tag, id);
            }
            assertThat(places.categoriesOfTags(List.of(tag.toUpperCase()))).hasEntrySatisfying(tag,
                    c -> assertThat(c.id()).isEqualTo(first));
        } finally {
            for (String id : List.of(first, last)) {
                jdbc.update("UPDATE place_categories SET osm_tags = ? WHERE id = ?", before.get(id), id);
            }
        }
    }

    @Test
    void everyPlaceEventCodeHasAWordAndEveryWordAText() {
        assertThat(PlaceModerationRepository.HISTORY_WORDS).containsOnlyKeys("PIN_CREATED", "PLACE_CREATED",
                "PIN_APPROVED", "PIN_REJECTED", "PIN_MERGED", "PLACE_MERGED", "PLACE_UPDATED", "PLACE_REMOVED",
                "PLACE_RESTORED", "PLACE_CLOSED", "PLACE_REOPENED", "PLACE_REPORTS_RESOLVED", "PLACE_REPORTS_DISMISSED",
                "PLACE_DUPLICATE_DISMISSED");
        PlaceAdminService target = AopTestUtils.getUltimateTargetObject(admin);
        for (String w : Set.copyOf(PlaceModerationRepository.HISTORY_WORDS.values())) {
            String text = target.historyItem(new HistoryRow(w, "Mod", Instant.now(),
                    "{\"via\":\"PIN\",\"reason\":\"x\",\"reports\":1,\"kind\":\"WRONG_INFO\",\"outcome\":\"FIXED\","
                            + "\"otherPlaceId\":7,\"into\":8}")).text();
            assertThat(text).as(w).isNotBlank().isNotEqualTo(w);
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean pairListed(long a, long b) {
        return merges.pairs().stream().anyMatch(p -> (p.a().id() == a && p.b().id() == b)
                || (p.a().id() == b && p.b().id() == a));
    }

    private ResultActions logsOf(long adminId, String action, String role) throws Exception {
        return mvc.perform(get("/api/admin/logs").param("action", action).param("role", role).param("size", "100")
                .session(session(adminId, "ADMIN"))).andExpect(status().isOk());
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    private void assertCheck(String check, String sql, Object... args) {
        Throwable failure = catchThrowable(() -> jdbc.update(sql, args));
        int code = -1;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                code = e.getErrorCode();
                break;
            }
        }
        assertThat(code).as("%s %s", sql, java.util.Arrays.toString(args)).isEqualTo(CHECK_VIOLATED);
        assertThat(failure).hasMessageContaining(check);
    }

    private String form(String nameVi, boolean confirm) {
        return "{\"nameVi\":\"" + nameVi + "\",\"categoryId\":\"food\",\"lat\":" + lat + ",\"lng\":" + lng
                + ",\"confirmDuplicate\":" + confirm + "}";
    }

    private static long saved(ResultActions result) throws Exception {
        String body = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"placeId\":(\\d+).*", "$1"));
    }

    private long place(String nameVi) {
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'konbini', ?, ?, 'TEAM', 'ACTIVE', ?)""", nameVi, lat, lng, mod);
        return jdbc.queryForObject("SELECT MAX(id) FROM places WHERE name_vi = ?", Long.class, nameVi);
    }

    private ResultActions act(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mvc.perform(request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .session(session(mod, "MODERATOR")).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long user(String role) {
        String email = "eventlog-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Event Log Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Event Log Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
