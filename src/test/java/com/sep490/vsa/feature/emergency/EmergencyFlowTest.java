package com.sep490.vsa.feature.emergency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Saved;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Write;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Khẩn cấp": the public list, the page for every role, the Admin's management and its activity log (V29). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_emergency_test_20261207?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.places.osm.enabled=false", "app.moderation.retry-initial-delay-ms=3600000",
        "app.media.local-dir=target/emergency-test-uploads"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class EmergencyFlowTest {

    private static final String SEED_DATE = "2026-12-08";
    private static final List<String> GROUP_ORDER = List.of("URGENT", "MEDICAL", "EMBASSY", "SUPPORT", "DISASTER");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired EmergencyService service;
    @Autowired PlatformTransactionManager transactions;

    private MockHttpSession session(String role) {
        String tag = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO users(email, display_name, role, status, is_adult_confirmed) VALUES (?, ?, ?, 'ACTIVE', TRUE)",
                tag + "@test.local", "Emergency " + role, role);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, tag + "@test.local");
        String home = switch (role) {
            case "ADMIN" -> "/admin";
            case "MODERATOR" -> "/moderator";
            case "ACADEMIC_MANAGER" -> "/academic";
            default -> "/";
        };
        var auth = new UsernamePasswordAuthenticationToken(new AppUserPrincipal(id, tag + "@test.local",
                "Emergency " + role, role, home), null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        var session = new MockHttpSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new SecurityContextImpl(auth));
        return session;
    }

    private static long idOf(MockHttpSession session) {
        var context = (SecurityContextImpl) session.getAttribute("SPRING_SECURITY_CONTEXT");
        return ((AppUserPrincipal) context.getAuthentication().getPrincipal()).id();
    }

    private static MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder request, MockHttpSession session) {
        return request.session(session).cookie(new Cookie("XSRF-TOKEN", "token")).header("X-XSRF-TOKEN", "token");
    }

    private static String today() {
        return LocalDate.now(ZoneId.of("Asia/Tokyo")).toString();
    }

    /** A valid new number; {@code changes} overrides fields (null values are sent as null). */
    private Map<String, Object> contact(String name, Object... changes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("category", "DISASTER");
        body.put("name", name);
        body.put("phone", "03-1234-5678");
        body.put("dial", "");
        body.put("description", "Mô tả thử");
        body.put("languages", "Tiếng Việt");
        body.put("hours", "24 giờ");
        body.put("regionNote", "Toàn quốc");
        body.put("sourceUrl", "https://www.example.go.jp/emergency");
        body.put("verifiedOn", today());
        for (int i = 0; i + 1 < changes.length; i += 2) {
            body.put((String) changes[i], changes[i + 1]);
        }
        return body;
    }

    private long create(MockHttpSession admin, Map<String, Object> body) throws Exception {
        MvcResult result = mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.success").value(true)).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data").path("id").asLong();
    }

    private JsonNode publicList() throws Exception {
        MvcResult result = mvc.perform(get("/api/emergency-contacts")).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    private static List<Long> idsOf(JsonNode data, String category) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode group : data.path("groups")) {
            if (group.path("category").asText().equals(category)) {
                group.path("contacts").forEach(contact -> ids.add(contact.path("id").asLong()));
            }
        }
        return ids;
    }

    private List<Map<String, Object>> logs(long targetId) {
        return jdbc.queryForList("SELECT action, actor_id, actor_role, old_value, new_value, description FROM activity_logs"
                + " WHERE target_type = 'EMERGENCY_CONTACT' AND target_id = ? ORDER BY id", targetId);
    }

    @Test
    void seedNumbersComeInTheFixedGroupOrderEachWithItsOfficialSourceAndDate() throws Exception {
        mvc.perform(get("/api/emergency-contacts"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("max-age=300")))
                .andExpect(header().string("Cache-Control", containsString("public")))
                .andExpect(jsonPath("$.data.groups[0].category").value("URGENT"))
                .andExpect(jsonPath("$.data.groups[0].label").value("Gọi ngay"))
                .andExpect(jsonPath("$.data.groups[0].contacts[0].name").value("Cảnh sát"))
                .andExpect(jsonPath("$.data.groups[0].contacts[0].dial").value("110"))
                .andExpect(jsonPath("$.data.groups[0].contacts[1].dial").value("119"))
                .andExpect(jsonPath("$.data.groups[0].contacts[0].verifiedOn").value(SEED_DATE))
                .andExpect(jsonPath("$.data.groups[0].contacts[0].sourceUrl", startsWith("https://")))
                .andExpect(jsonPath("$.data.groups[1].label").value("Y tế"))
                .andExpect(jsonPath("$.data.groups[2].label").value("Đại sứ quán và Lãnh sự quán"))
                .andExpect(jsonPath("$.data.groups[3].label").value("Hỗ trợ người nước ngoài"))
                .andExpect(jsonPath("$.data.groups[4].label").value("Thiên tai"))
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());

        JsonNode data = publicList();
        List<String> categories = new ArrayList<>();
        data.path("groups").forEach(group -> categories.add(group.path("category").asText()));
        assertThat(categories).isEqualTo(GROUP_ORDER);

        // Every seed row names an official https page and the day it was read; dial strings are dialable
        List<Map<String, Object>> seed = jdbc.queryForList("SELECT name, dial, source_url, verified_on FROM emergency_contacts"
                + " WHERE updated_by IS NULL");
        assertThat(seed).hasSizeGreaterThanOrEqualTo(20);
        for (Map<String, Object> row : seed) {
            assertThat((String) row.get("source_url")).startsWith("https://");
            assertThat(row.get("verified_on").toString()).isEqualTo(SEED_DATE);
            assertThat((String) row.get("dial")).matches("\\+?[0-9#*]{2,19}");
        }
        // (every row: a seed row an Admin reordered or edited by hand in this database carries updated_by)
        assertThat(jdbc.queryForList("SELECT dial FROM emergency_contacts", String.class))
                .contains("110", "119", "#7119", "#9110", "171", "0334663311");
    }

    @Test
    void everyoneReadsTheListAndOpensThePageGuestsMembersAndStaffAlike() throws Exception {
        mvc.perform(get("/api/emergency-contacts")).andExpect(status().isOk());
        mvc.perform(get("/emergency")).andExpect(status().isOk()).andExpect(forwardedUrl("/pages/emergency.html"));
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            MockHttpSession session = session(role);
            mvc.perform(get("/api/emergency-contacts").session(session))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.groups[0].category").value("URGENT"));
            mvc.perform(get("/emergency").session(session))
                    .andExpect(status().isOk()).andExpect(forwardedUrl("/pages/emergency.html"));
        }
    }

    @Test
    void onlyTheAdminUsesTheAdminApiAndPage() throws Exception {
        String body = json.writeValueAsString(contact("Không được thêm"));
        mvc.perform(get("/api/admin/emergency-contacts")).andExpect(status().isUnauthorized());
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), new MockHttpSession())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        for (String role : List.of("USER", "MODERATOR", "ACADEMIC_MANAGER")) {
            MockHttpSession session = session(role);
            mvc.perform(get("/api/admin/emergency-contacts").session(session))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(csrf(post("/api/admin/emergency-contacts"), session)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
            mvc.perform(csrf(put("/api/admin/emergency-contacts/1/active"), session)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isForbidden());
            mvc.perform(csrf(delete("/api/admin/emergency-contacts/1"), session)).andExpect(status().isForbidden());
            mvc.perform(get("/admin/emergency").session(session)).andExpect(status().is3xxRedirection());
        }
        MockHttpSession admin = session("ADMIN");
        // Without the CSRF token even the Admin is refused
        mvc.perform(post("/api/admin/emergency-contacts").session(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM emergency_contacts WHERE name = 'Không được thêm'",
                Integer.class)).isZero();
        mvc.perform(get("/admin/emergency").session(admin))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/pages/admin/emergency.html"));
        mvc.perform(get("/admin/emergency")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void adminAddsEditsHidesShowsAndDeletesWithEveryChangeInTheActivityLog() throws Exception {
        MockHttpSession admin = session("ADMIN");
        String name = "Số thử " + UUID.randomUUID().toString().substring(0, 8);
        long id = create(admin, contact(name, "phone", " ０３－１２３４－５６７８ ", "description", "  Mô   tả\u200B thử  "));

        // Stored tidied, dial taken from the shown number, at the end of its group, shown
        mvc.perform(get("/api/admin/emergency-contacts").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.categories[4].code").value("DISASTER"))
                .andExpect(jsonPath("$.data.limits.name").value(120))
                .andExpect(jsonPath("$.data.today").value(today()))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].dial").value("0312345678"))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].phone").value("０３－１２３４－５６７８"))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].description").value("Mô tả thử"))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].active").value(true))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].updatedByName").value("Emergency ADMIN"));
        List<Long> disaster = idsOf(publicList(), "DISASTER");
        assertThat(disaster).last().isEqualTo(id);

        List<Map<String, Object>> log = logs(id);
        assertThat(log).hasSize(1);
        assertThat(log.get(0).get("action")).isEqualTo("EMERGENCY_CONTACT_CREATED");
        assertThat(log.get(0).get("actor_role")).isEqualTo("ADMIN");
        assertThat((String) log.get(0).get("new_value")).contains(name).contains("0312345678");
        assertThat((String) log.get(0).get("description")).contains(name).contains("Thiên tai");

        // The same values again: nothing written
        Map<String, Object> same = contact(name, "phone", "０３－１２３４－５６７８", "description", "Mô tả thử");
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id), admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(same)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(false))
                .andExpect(jsonPath("$.message").value("Không có thay đổi nào để lưu."));
        assertThat(logs(id)).hasSize(1);

        // A real change logs only the fields that changed; a new group puts it at the end of that group
        Map<String, Object> changed = contact(name, "category", "MEDICAL", "phone", "#8000", "hours", null,
                "verifiedOn", "2026-01-15");
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id), admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(changed)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.contact.category").value("MEDICAL"))
                .andExpect(jsonPath("$.data.contact.dial").value("#8000"))
                .andExpect(jsonPath("$.data.contact.hours").doesNotExist())
                .andExpect(jsonPath("$.data.contact.verifiedOn").value("2026-01-15"));
        assertThat(idsOf(publicList(), "MEDICAL")).last().isEqualTo(id);
        assertThat(idsOf(publicList(), "DISASTER")).doesNotContain(id);
        log = logs(id);
        assertThat(log).hasSize(2);
        assertThat(log.get(1).get("action")).isEqualTo("EMERGENCY_CONTACT_UPDATED");
        JsonNode oldValue = json.readTree((String) log.get(1).get("old_value"));
        JsonNode newValue = json.readTree((String) log.get(1).get("new_value"));
        assertThat(newValue.path("category").asText()).isEqualTo("MEDICAL");
        assertThat(newValue.path("dial").asText()).isEqualTo("#8000");
        assertThat(newValue.has("hours")).isTrue();
        assertThat(newValue.path("hours").isNull()).isTrue();
        assertThat(oldValue.path("hours").asText()).isEqualTo("24 giờ");
        assertThat(newValue.has("name")).isFalse();
        assertThat(newValue.has("sourceUrl")).isFalse();

        // Hidden: gone from the public list, still on the Admin's; hiding twice changes nothing
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id + "/active"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.contact.active").value(false));
        assertThat(idsOf(publicList(), "MEDICAL")).doesNotContain(id);
        mvc.perform(get("/api/admin/emergency-contacts").session(admin))
                .andExpect(jsonPath("$.data.contacts[?(@.id==" + id + ")].active").value(false));
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id + "/active"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(false));
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id + "/active"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id + "/active"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.contact.active").value(true));
        assertThat(idsOf(publicList(), "MEDICAL")).contains(id);
        assertThat(logs(id)).extracting(row -> row.get("action")).containsExactly("EMERGENCY_CONTACT_CREATED",
                "EMERGENCY_CONTACT_UPDATED", "EMERGENCY_CONTACT_HIDDEN", "EMERGENCY_CONTACT_SHOWN");

        // Deleted for good; a second delete or an edit of the deleted row answers 404
        mvc.perform(csrf(delete("/api/admin/emergency-contacts/" + id), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Đã xóa số khẩn cấp."));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM emergency_contacts WHERE id = ?", Integer.class, id)).isZero();
        log = logs(id);
        assertThat(log.get(log.size() - 1).get("action")).isEqualTo("EMERGENCY_CONTACT_DELETED");
        assertThat((String) log.get(log.size() - 1).get("old_value")).contains(name);
        mvc.perform(csrf(delete("/api/admin/emergency-contacts/" + id), admin)).andExpect(status().isNotFound());
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id), admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(same)))
                .andExpect(status().isNotFound());
        mvc.perform(csrf(put("/api/admin/emergency-contacts/" + id + "/active"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aNumberAddedHiddenStaysOffThePublicPage() throws Exception {
        MockHttpSession admin = session("ADMIN");
        long hidden = create(admin, contact("Ẩn từ đầu", "active", false));
        assertThat(idsOf(publicList(), "DISASTER")).doesNotContain(hidden);
        assertThat(jdbc.queryForObject("SELECT active FROM emergency_contacts WHERE id = ?", Boolean.class, hidden)).isFalse();
        assertThat((String) logs(hidden).get(0).get("description")).contains("đang ẩn");
    }

    @Test
    void everyWrongFieldIsReportedAtOnceAndNothingIsStored() throws Exception {
        MockHttpSession admin = session("ADMIN");
        Map<String, Object> wrong = contact("   ", "category", "POLICE", "phone", "gọi ngay", "dial", "12a",
                "description", "x".repeat(501), "languages", "y".repeat(121), "hours", "z".repeat(121),
                "regionNote", "r".repeat(201), "sourceUrl", "javascript:alert(1)", "verifiedOn", "2099-01-01");
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(wrong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.category").value("Hãy chọn nhóm."))
                .andExpect(jsonPath("$.data.name").value("Hãy nhập tên."))
                .andExpect(jsonPath("$.data.phone").value("Số điện thoại hiển thị phải có chữ số."))
                .andExpect(jsonPath("$.data.dial").exists())
                .andExpect(jsonPath("$.data.description").value("Mô tả tối đa 500 ký tự."))
                .andExpect(jsonPath("$.data.languages").exists())
                .andExpect(jsonPath("$.data.hours").exists())
                .andExpect(jsonPath("$.data.regionNote").exists())
                .andExpect(jsonPath("$.data.sourceUrl").value("Đường dẫn không hợp lệ. Hãy dán nguyên địa chỉ của trang, bắt đầu bằng https:// hoặc http://."))
                .andExpect(jsonPath("$.data.verifiedOn").value("Ngày kiểm tra không được sau hôm nay."));

        // Missing source and date, an impossible date, a shown text holding two numbers without a dial string
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(contact("Hai số", "phone", "0120-339-266 (03-6233-9266)",
                                "sourceUrl", " ", "verifiedOn", null))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.dial").exists())
                .andExpect(jsonPath("$.data.sourceUrl").value("Hãy nhập trang nguồn chính thức của số này."))
                .andExpect(jsonPath("$.data.verifiedOn").value("Hãy nhập ngày kiểm tra số này trên trang nguồn."));
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(contact("Ngày sai", "verifiedOn", "2026-02-30",
                                "sourceUrl", "ftp://example.jp/a"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.verifiedOn").value("Ngày kiểm tra không hợp lệ."))
                .andExpect(jsonPath("$.data.sourceUrl").exists());
        // Too long a name counts characters, not bytes: 120 Vietnamese letters are fine, 121 are not
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(contact("ệ".repeat(121)))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.name").value("Tên tối đa 120 ký tự."));
        long ok = create(admin, contact("ệ".repeat(120), "phone", "+81-3-1234-5678"));
        assertThat(jdbc.queryForObject("SELECT dial FROM emergency_contacts WHERE id = ?", String.class, ok))
                .isEqualTo("+81312345678");
        // No body at all
        mvc.perform(csrf(post("/api/admin/emergency-contacts"), admin).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.category").exists());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM emergency_contacts WHERE name IN ('Hai số', 'Ngày sai')",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'EMERGENCY_CONTACT'"
                + " AND actor_id = ?", Integer.class, idOf(admin))).isEqualTo(1);
    }

    @Test
    void theAdminReordersAGroupAndAStaleOrWrongListIsRefused() throws Exception {
        MockHttpSession admin = session("ADMIN");
        long first = create(admin, contact("Thứ tự A"));
        long second = create(admin, contact("Thứ tự B", "active", false));
        List<Long> group = jdbc.queryForList("SELECT id FROM emergency_contacts WHERE category = 'DISASTER'"
                + " ORDER BY sort_order, id", Long.class);
        assertThat(group).endsWith(first, second);

        // Hidden ones are part of the order; reversed order is saved and logged
        List<Long> reversed = new ArrayList<>(group);
        java.util.Collections.reverse(reversed);
        mvc.perform(csrf(put("/api/admin/emergency-contacts/order"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("category", "DISASTER", "ids", reversed))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.message").value("Đã lưu thứ tự."));
        assertThat(jdbc.queryForList("SELECT id FROM emergency_contacts WHERE category = 'DISASTER'"
                + " ORDER BY sort_order, id", Long.class)).isEqualTo(reversed);
        List<Long> visible = new ArrayList<>(reversed);
        visible.remove(second);
        assertThat(idsOf(publicList(), "DISASTER")).isEqualTo(visible);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'EMERGENCY_CONTACT'"
                + " AND action = 'EMERGENCY_CONTACT_REORDERED' AND new_value LIKE ?", Integer.class,
                "%" + reversed.get(0) + "%")).isEqualTo(1);

        // The same order again changes nothing
        mvc.perform(csrf(put("/api/admin/emergency-contacts/order"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("category", "DISASTER", "ids", reversed))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(false));

        // A list missing a number, holding one twice or one of another group: the page is out of date
        List<Long> missing = reversed.subList(0, reversed.size() - 1);
        List<Long> twice = new ArrayList<>(missing);
        twice.add(missing.get(0));
        List<Long> foreign = new ArrayList<>(missing);
        foreign.add(jdbc.queryForObject("SELECT id FROM emergency_contacts WHERE category = 'URGENT' LIMIT 1", Long.class));
        for (List<Long> ids : List.of(missing, twice, foreign)) {
            mvc.perform(csrf(put("/api/admin/emergency-contacts/order"), admin).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("category", "DISASTER", "ids", ids))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Danh sách số trong nhóm này vừa thay đổi. Hãy tải lại trang."));
        }
        mvc.perform(csrf(put("/api/admin/emergency-contacts/order"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("category", "POLICE", "ids", reversed))))
                .andExpect(status().isBadRequest());
        mvc.perform(csrf(put("/api/admin/emergency-contacts/order"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"DISASTER\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theTableItselfRefusesAnUnknownGroupAndADialNumberWithOtherCharacters() {
        String insert = "INSERT INTO emergency_contacts (category, name, phone, dial, source_url, verified_on)"
                + " VALUES (?, 'Kiểm tra ràng buộc', '03-1234-5678', ?, 'https://example.jp/', '2026-12-08')";
        for (String dial : List.of("03-1234-5678", "03 1234 5678", "javascript:x", "1", "", "１１０")) {
            // MySQL error 3819 (check constraint violated); Spring may file it under any DataAccessException
            assertThatThrownBy(() -> jdbc.update(insert, "URGENT", dial)).as(dial)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_emergency_dial");
        }
        assertThatThrownBy(() -> jdbc.update(insert, "POLICE", "110"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_emergency_category");
        assertThat(jdbc.update(insert, "URGENT", "+81312345678")).isEqualTo(1);
        assertThat(jdbc.update(insert, "MEDICAL", "#7119")).isEqualTo(1);
    }

    /**
     * Two Admins move two numbers between the same two groups in opposite directions at the same moment, and both
     * saves go through. Locking the row first and its new group after made MySQL find a deadlock here (a 500 for one
     * Admin). Runs outside the test transaction, so its rows are committed and deleted at the end.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoAdminsMovingNumbersAcrossTwoGroupsInOppositeDirectionsBothSucceed() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        List<Long> users = new ArrayList<>();
        List<Long> rows = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AppUserPrincipal first = committedAdmin(tag + "-1", users);
            AppUserPrincipal second = committedAdmin(tag + "-2", users);
            long medical = service.create(write("MEDICAL", "Khóa thử Y tế " + tag), first).id();
            rows.add(medical);
            long urgent = service.create(write("URGENT", "Khóa thử Gọi ngay " + tag), first).id();
            rows.add(urgent);

            // A third transaction holds both rows until both saves wait for a lock, so they run at the same moment
            TransactionTemplate holder = new TransactionTemplate(transactions);
            holder.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            List<Future<Saved>> saves = new ArrayList<>();
            CountDownLatch started = new CountDownLatch(2);
            holder.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM emergency_contacts WHERE id IN (?, ?) FOR UPDATE", Long.class,
                        medical, urgent);
                saves.add(pool.submit(() -> {
                    started.countDown();
                    return service.update(medical, write("URGENT", "Khóa thử Y tế " + tag), first);
                }));
                saves.add(pool.submit(() -> {
                    started.countDown();
                    return service.update(urgent, write("MEDICAL", "Khóa thử Gọi ngay " + tag), second);
                }));
                waitUntilBothWait(started);
            });
            for (Future<Saved> save : saves) {
                assertThat(save.get(30, TimeUnit.SECONDS).changed()).isTrue();
            }
            assertThat(jdbc.queryForObject("SELECT category FROM emergency_contacts WHERE id = ?", String.class,
                    medical)).isEqualTo("URGENT");
            assertThat(jdbc.queryForObject("SELECT category FROM emergency_contacts WHERE id = ?", String.class,
                    urgent)).isEqualTo("MEDICAL");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'EMERGENCY_CONTACT'"
                    + " AND action = 'EMERGENCY_CONTACT_UPDATED' AND target_id IN (?, ?)", Integer.class,
                    medical, urgent)).isEqualTo(2);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(30, TimeUnit.SECONDS);
            for (long row : rows) {
                jdbc.update("DELETE FROM activity_logs WHERE target_type = 'EMERGENCY_CONTACT' AND target_id = ?", row);
                jdbc.update("DELETE FROM emergency_contacts WHERE id = ?", row);
            }
            for (long user : users) {
                jdbc.update("DELETE FROM activity_logs WHERE actor_id = ?", user);
                jdbc.update("DELETE FROM users WHERE id = ?", user);
            }
        }
    }

    private AppUserPrincipal committedAdmin(String tag, List<Long> users) {
        String email = "emergency-lock-" + tag + "@test.local";
        jdbc.update("INSERT INTO users(email, display_name, role, status, is_adult_confirmed)"
                + " VALUES (?, 'Emergency lock', 'ADMIN', 'ACTIVE', TRUE)", email);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return new AppUserPrincipal(id, email, "Emergency lock", "ADMIN", "/admin");
    }

    private static Write write(String category, String name) {
        return new Write(category, name, "03-1234-5678", "", "Mô tả thử", "Tiếng Việt", "24 giờ", "Toàn quốc",
                "https://www.example.go.jp/emergency", today(), null);
    }

    /**
     * Until both saves wait for a lock: read in MySQL's list of transactions, or, where this account may not read it
     * (PROCESS privilege), one second after both threads started (their first statement takes milliseconds).
     */
    private void waitUntilBothWait(CountDownLatch started) {
        try {
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < end) {
                Integer waiting;
                try {
                    waiting = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.INNODB_TRX"
                            + " WHERE trx_state = 'LOCK WAIT' AND trx_query LIKE '%FROM emergency_contacts%'",
                            Integer.class);
                } catch (DataAccessException unreadable) {
                    Thread.sleep(1000);
                    return;
                }
                if (waiting != null && waiting >= 2) {
                    return;
                }
                Thread.sleep(20);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
