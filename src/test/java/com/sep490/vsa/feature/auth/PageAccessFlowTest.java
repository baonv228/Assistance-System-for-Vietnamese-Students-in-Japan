package com.sep490.vsa.feature.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Every role keeps to its own screens (user decision 27/11/2026, {@link PageAccess}), against MySQL
 * ({@code asvsj_test}) with sessions from the real login API:
 * <ul>
 *   <li>Guests: the member site and the shared pages; a Member page sends them to sign in and back (?next=), a staff
 *       page to the plain sign-in page.</li>
 *   <li>Members (USER): the member site and their own pages; a staff page sends them home ("/").</li>
 *   <li>Admin, Moderator, Biên tập viên: only their own pages (and "Tài khoản"); the member site, the Member pages and
 *       another role's pages send them to their own home page. The shared pages and static files stay open.</li>
 *   <li>APIs of Member features answer MSG18 (an ApiResponse, so the page shows it and never sends it twice) to
 *       staff, staff APIs answer MSG18 to the other roles; a CSRF rejection keeps Spring's own body.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PageAccessFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final String PASSWORD = "matkhau123";
    private static final String HASH = new BCryptPasswordEncoder().encode(PASSWORD);
    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";
    private static final String ALLOWED = "200";

    /** The member site: guests and Members. */
    private static final List<String> SITE = List.of(
            "/", "/map", "/map?place=1", "/blog", "/blog/1", "/qa", "/qa/1", "/qa?tab=faq", "/events", "/events/1",
            "/guides", "/guides/1", "/phrases", "/search?q=ga", "/reviews", "/users/1", "/coming-soon?f=map",
            "/scholarships");
    /** Members only. */
    private static final List<String> MEMBER_ONLY = List.of(
            "/profile", "/saved", "/for-you", "/for-you?scope=NEAR", "/notifications", "/messages", "/messages/5",
            "/messages?to=7", "/tag-request", "/blog/new", "/blog/1/edit", "/qa/ask", "/qa/1/edit", "/events/1/review",
            "/assistant", "/assistant?q=the", "/work");
    /** Each staff role's own pages. */
    private static final Map<String, List<String>> STAFF = new LinkedHashMap<>();
    /** Everyone, signed in or not. */
    private static final List<String> SHARED = List.of(
            "/login", "/login?next=%2Fsaved", "/register", "/complete-signup", "/forgot-password",
            "/reset-password", "/terms", "/terms?doc=privacy", "/data-deletion", "/emergency",
            "/assets/css/site.css", "/assets/js/components/staff-desk.js", "/assets/js/pages/staff-account.js",
            "/manifest.webmanifest", "/sw.js", "/emergency-sw.js", "/apple-touch-icon.png");
    private static final Map<String, String> HOME = Map.of(
            "USER", "/", "MODERATOR", "/moderator", "ACADEMIC_MANAGER", "/academic", "ADMIN", "/admin");
    private static final List<String> STAFF_ROLES = List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN");

    static {
        STAFF.put("ADMIN", List.of("/admin", "/admin/users", "/admin/users/1", "/admin/system-config",
                "/admin/activity-log", "/admin/emergency", "/admin/work-rules", "/admin/account"));
        STAFF.put("MODERATOR", List.of("/moderator", "/moderator/tags", "/moderator/reports", "/moderator/closed",
                "/moderator/pins", "/moderator/events", "/moderator/guides", "/moderator/faq-suggestions",
                "/moderator/faqs", "/moderator/places", "/moderator/places?id=1", "/moderator/merge",
                "/moderator/topics", "/moderator/knowledge", "/moderator/account"));
        STAFF.put("ACADEMIC_MANAGER", List.of("/academic", "/academic/phrases", "/academic/topics",
                "/academic/phrase-reports", "/academic/account"));
    }

    /** GET APIs of Member features (read only). */
    private static final List<String> MEMBER_API_READS = List.of(
            "/api/me/home", "/api/me/for-you", "/api/me/saved", "/api/me/points", "/api/me/interests",
            "/api/me/guides/progress", "/api/me/tag-requests/compose", "/api/me/chats",
            "/api/me/chats/counts", "/api/me/assistant/overview", "/api/me/assistant/conversations",
            "/api/me/work/places", "/api/me/work/rules");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final List<Long> users = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM activity_logs WHERE actor_id = ? OR (target_type = 'USER' AND target_id = ?)", id, id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    // ---------------------------------------------------------------- pages

    @Test
    void guestsSeeTheSiteAndSignInForTheRest() throws Exception {
        for (String page : SITE) {
            expectPage(null, page, ALLOWED);
        }
        for (String page : SHARED) {
            expectPage(null, page, ALLOWED);
        }
        // A Member page: sign in, then back to this page
        for (String page : MEMBER_ONLY) {
            expectPage(null, page, "/login?next=" + URLEncoder.encode(page, StandardCharsets.UTF_8));
        }
        // A staff page: the plain sign-in page
        for (List<String> pages : STAFF.values()) {
            for (String page : pages) {
                expectPage(null, page, "http://localhost/login");
            }
        }
    }

    @Test
    void membersSeeTheSiteAndTheirOwnPagesButNoStaffPage() throws Exception {
        MockHttpSession member = signIn(user("USER", "ACTIVE"));
        for (String page : SITE) {
            expectPage(member, page, ALLOWED);
        }
        for (String page : MEMBER_ONLY) {
            expectPage(member, page, ALLOWED);
        }
        for (String page : SHARED) {
            expectPage(member, page, ALLOWED);
        }
        for (List<String> pages : STAFF.values()) {
            for (String page : pages) {
                expectPage(member, page, "/");
            }
        }
    }

    @Test
    void eachStaffRoleOpensOnlyItsOwnPages() throws Exception {
        for (String role : STAFF_ROLES) {
            MockHttpSession staff = signIn(user(role, "ACTIVE"));
            String home = HOME.get(role);
            for (Map.Entry<String, List<String>> area : STAFF.entrySet()) {
                for (String page : area.getValue()) {
                    expectPage(staff, page, area.getKey().equals(role) ? ALLOWED : home);
                }
            }
            // The member site and the Member pages: back to their own home page
            for (String page : SITE) {
                expectPage(staff, page, home);
            }
            for (String page : MEMBER_ONLY) {
                expectPage(staff, page, home);
            }
            // Sign-in, password and legal pages, static files: open (login.js sends a signed-in account home)
            for (String page : SHARED) {
                expectPage(staff, page, ALLOWED);
            }
        }
    }

    @Test
    void staffAccountPagesHaveCleanAddresses() throws Exception {
        Map<String, String> pages = Map.of(
                "ADMIN", "/pages/admin/account.html",
                "MODERATOR", "/pages/moderator/account.html",
                "ACADEMIC_MANAGER", "/pages/academic/account.html");
        for (String role : STAFF_ROLES) {
            MockHttpSession staff = signIn(user(role, "ACTIVE"));
            String clean = HOME.get(role) + "/account";
            MockHttpServletResponse page = mvc.perform(get(clean).session(staff)).andReturn().getResponse();
            assertThat(page.getStatus()).as(clean).isEqualTo(200);
            assertThat(page.getForwardedUrl()).as(clean).isEqualTo(pages.get(role));
            // The old .html address answers 301 to the clean one
            MockHttpServletResponse old = mvc.perform(get(pages.get(role)).session(staff)).andReturn().getResponse();
            assertThat(old.getStatus()).as(pages.get(role)).isEqualTo(301);
            assertThat(old.getHeader("Location")).isEqualTo(clean);
        }
    }

    @Test
    void oldHtmlAddressesFollowTheSameRules() throws Exception {
        MockHttpSession member = signIn(user("USER", "ACTIVE"));
        MockHttpSession moderator = signIn(user("MODERATOR", "ACTIVE"));
        MockHttpSession admin = signIn(user("ADMIN", "ACTIVE"));

        // Allowed: 301 to the clean address
        expectPage(member, "/pages/blog.html", "/blog");
        expectPage(member, "/pages/profile.html", "/profile");
        expectPage(null, "/pages/blog.html", "/blog");
        expectPage(moderator, "/pages/moderator/reports.html", "/moderator/reports");
        expectPage(admin, "/pages/admin/users.html", "/admin/users");
        expectPage(admin, "/pages/login.html", "/login");
        // Not allowed: the same answer as the clean address
        expectPage(moderator, "/pages/blog.html", "/moderator");
        expectPage(moderator, "/index.html", "/moderator");
        expectPage(admin, "/pages/profile.html", "/admin");
        expectPage(admin, "/pages/blog-detail.html?id=1", "/admin");
        expectPage(moderator, "/pages/admin/users.html", "/moderator");
        expectPage(admin, "/pages/academic/phrases.html", "/admin");
        expectPage(member, "/pages/moderator/index.html", "/");
        expectPage(null, "/pages/saved.html", "/login?next=%2Fpages%2Fsaved.html");
        expectPage(null, "/pages/work.html", "/login?next=%2Fpages%2Fwork.html");
        expectPage(admin, "/pages/work.html", "/admin");
        expectPage(null, "/pages/admin/index.html", "http://localhost/login");
    }

    @Test
    void mediaFilesAreCheckedPerFileNotByRole() throws Exception {
        // A missing file is 404 for everyone: staff are never sent away from /media (Moderators see reported files)
        String missing = "/media/blog/2026/01/" + UUID.randomUUID() + ".jpg";
        assertThat(mvc.perform(get(missing)).andReturn().getResponse().getStatus()).isEqualTo(404);
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            MockHttpSession session = signIn(user(role, "ACTIVE"));
            assertThat(mvc.perform(get(missing).session(session)).andReturn().getResponse().getStatus())
                    .as(role).isEqualTo(404);
        }
    }

    @Test
    void aRoleChangedInTheDatabaseMovesTheOpenSessionToItsNewPages() throws Exception {
        long id = user("USER", "ACTIVE");
        MockHttpSession session = signIn(id);
        expectPage(session, "/profile", ALLOWED);
        expectPage(session, "/moderator", "/");

        jdbc.update("UPDATE users SET role = 'MODERATOR' WHERE id = ?", id);
        expectPage(session, "/profile", "/moderator");
        expectPage(session, "/blog", "/moderator");
        expectPage(session, "/moderator", ALLOWED);
        expectApi(session, get("/api/me/saved"), 403);

        jdbc.update("UPDATE users SET role = 'USER' WHERE id = ?", id);
        expectPage(session, "/blog", ALLOWED);
        expectPage(session, "/moderator", "/");
    }

    // ---------------------------------------------------------------- APIs

    @Test
    void memberApisAnswerMsg18ToStaffAndSignInToGuests() throws Exception {
        MockHttpSession member = signIn(user("USER", "ACTIVE"));
        for (String api : MEMBER_API_READS) {
            expectApi(null, get(api), 401);
            assertThat(mvc.perform(get(api).session(member)).andReturn().getResponse().getStatus())
                    .as("USER " + api).isEqualTo(200);
        }
        for (String role : STAFF_ROLES) {
            MockHttpSession staff = signIn(user(role, "ACTIVE"));
            for (String api : MEMBER_API_READS) {
                expectMsg18(role, staff, get(api));
            }
            expectMsg18(role, staff, withCsrf(put("/api/me/profile"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"areaId\":null,\"stage\":\"ARR\"}"));
            expectMsg18(role, staff, withCsrf(put("/api/me/feed-preferences"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"areaId\":null,\"stage\":\"ARR\"}"));
            expectMsg18(role, staff, withCsrf(put("/api/me/interests"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"topicIds\":[]}"));
            expectMsg18(role, staff, withCsrf(post("/api/me/quests/events"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"LISTEN\",\"phraseId\":1}"));
            expectMsg18(role, staff, get("/api/me/quests/today"));
        }
    }

    @Test
    void theRemovedXuApisAnswer404ToEverySignedInRoleAndSignInToGuests() throws Exception {
        // "Ví xu" and "Đổi" left with the xu (block K2): no handler any more, for every role
        expectApi(null, get("/api/me/coins"), 401);
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            MockHttpSession session = signIn(user(role, "ACTIVE"));
            expectApi(session, get("/api/me/coins"), 404);
            expectApi(session, get("/api/me/coins?page=1"), 404);
            expectApi(session, withCsrf(post("/api/me/coins/exchange"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"points\":1}"), 404);
        }
    }

    @Test
    void everySignedInRoleKeepsItsAccountApis() throws Exception {
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long id = user(role, "ACTIVE");
            MockHttpSession session = signIn(id);
            expectApi(session, get("/api/auth/me"), 200);
            String profile = mvc.perform(get("/api/me/profile").session(session)).andReturn().getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            assertThat(json.readTree(profile).at("/data/role").asText()).as(role).isEqualTo(role);
            assertThat(json.readTree(profile).at("/data/email").asText()).as(role).endsWith("@test.local");
            // "Đổi mật khẩu" is reached (an empty form is refused by its own checks, not by the role)
            expectApi(session, withCsrf(put("/api/me/password")).contentType(MediaType.APPLICATION_JSON)
                    .content("{}"), 400);
            expectApi(session, get("/api/me/notifications"), 200);
        }
    }

    @Test
    void staffApisAnswerMsg18ToTheOtherRoles() throws Exception {
        Map<String, String> apis = Map.of(
                "ADMIN", "/api/admin/users",
                "MODERATOR", "/api/moderator/reports",
                "ACADEMIC_MANAGER", "/api/academic/overview");
        Map<String, MockHttpSession> sessions = new LinkedHashMap<>();
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            sessions.put(role, signIn(user(role, "ACTIVE")));
        }
        for (Map.Entry<String, String> api : apis.entrySet()) {
            expectApi(null, get(api.getValue()), 401);
            for (Map.Entry<String, MockHttpSession> session : sessions.entrySet()) {
                if (session.getKey().equals(api.getKey())) {
                    expectApi(session.getValue(), get(api.getValue()), 200);
                } else {
                    expectMsg18(session.getKey(), session.getValue(), get(api.getValue()));
                }
            }
        }
        // A change refused for the role is final too (the page never sends it twice)
        expectMsg18("USER", sessions.get("USER"), withCsrf(put("/api/admin/users/1/status"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"LOCKED\",\"reason\":\"thử\"}"));
        expectMsg18("MODERATOR", sessions.get("MODERATOR"), withCsrf(delete("/api/academic/phrases/1")));
    }

    @Test
    void aCsrfRejectionKeepsSpringsOwnAnswerSoThePageFetchesANewToken() throws Exception {
        MockHttpSession member = signIn(user("USER", "ACTIVE"));
        MockHttpSession moderator = signIn(user("MODERATOR", "ACTIVE"));
        for (MockHttpSession session : List.of(member, moderator)) {
            MockHttpServletResponse response = mvc.perform(post("/api/me/notifications/read").session(session))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("\"success\"");
        }
        // Without a token the role is not even looked at: still Spring's answer, never MSG18
        MockHttpServletResponse staff = mvc.perform(put("/api/me/profile").session(moderator)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        assertThat(staff.getStatus()).isEqualTo(403);
        assertThat(staff.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("\"success\"");
    }

    @Test
    void staffShellsLinkOnlyToTheirOwnPages() throws Exception {
        for (String script : List.of("/assets/js/components/staff-desk.js", "/assets/js/components/admin-layout.js",
                "/assets/js/pages/staff-account.js", "/assets/js/pages/mod-map.js", "/assets/js/pages/mod-reports.js",
                "/assets/js/pages/moderator-events.js", "/assets/js/pages/mod-faq.js")) {
            String source = mvc.perform(get(script)).andReturn().getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            assertThat(source).as(script)
                    .doesNotContain("href=\"/\"")
                    .doesNotContain("href=\"/profile\"")
                    .doesNotContain("Trang người dùng")
                    .doesNotContain("href=\"/map?")
                    .doesNotContain("href=\"/users/")
                    .doesNotContain("href=\"/events/")
                    .doesNotContain("\"/qa/\"+");
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * A page request: {@link #ALLOWED} = 200 (the page or the file), otherwise the address it is redirected to
     * (302 for a refusal, 301 for an old .html address).
     */
    private void expectPage(MockHttpSession session, String page, String expected) throws Exception {
        MockHttpServletRequestBuilder request = get(page);
        if (session != null) {
            request.session(session);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        String who = (session == null ? "guest" : signedInRole(session)) + " " + page;
        if (ALLOWED.equals(expected)) {
            assertThat(response.getStatus()).as(who + " → " + response.getRedirectedUrl()).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as(who).isIn(301, 302);
            assertThat(response.getRedirectedUrl()).as(who).isEqualTo(expected);
        }
    }

    private void expectApi(MockHttpSession session, MockHttpServletRequestBuilder request, int status) throws Exception {
        if (session != null) {
            request.session(session);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);
    }

    private void expectMsg18(String role, MockHttpSession session, MockHttpServletRequestBuilder request)
            throws Exception {
        MockHttpServletResponse response = mvc.perform(request.session(session)).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(role + " " + body).isEqualTo(403);
        assertThat(json.readTree(body).path("success").asBoolean(true)).as(role + " " + body).isFalse();
        assertThat(json.readTree(body).path("message").asText()).as(role).isEqualTo(MSG18);
    }

    private String signedInRole(MockHttpSession session) {
        Object context = session.getAttribute("SPRING_SECURITY_CONTEXT");
        if (context instanceof org.springframework.security.core.context.SecurityContext c
                && c.getAuthentication() != null && c.getAuthentication().getPrincipal() instanceof AppUserPrincipal me) {
            return me.role();
        }
        return "?";
    }

    private long user(String role, String status) {
        String email = "pageaccess-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, password_hash, email_verified_at, display_name, role, status, is_adult_confirmed,
                                   created_at)
                VALUES (?, ?, ?, ?, ?, ?, TRUE, ?)""",
                email, HASH, Timestamp.from(Instant.now()), "Page Access " + role, role, status,
                Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    /** Signs in through the real login API and returns the session it created. */
    private MockHttpSession signIn(long id) throws Exception {
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, id);
        var result = mvc.perform(post("/api/auth/login").cookie(new Cookie("XSRF-TOKEN", CSRF))
                        .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        return request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }
}
