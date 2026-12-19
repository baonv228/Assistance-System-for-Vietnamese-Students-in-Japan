package com.sep490.vsa.feature.tag;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ImageModerator;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Identity tags (UC-U09, UC-M01, UC-M02) against MySQL ({@code asvsj_test}). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class TagFlowTest {

    private static final String CSRF = "test-csrf-token";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TagService tags;
    @MockBean
    private ImageModerator moderator;

    private long user;
    private long mod;
    private long kouhai;
    private long studentCard;
    private long japanese;

    @BeforeEach
    void setUp() {
        user = user("USER");
        mod = user("MODERATOR");
        kouhai = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = 'Kouhai'", Long.class);
        studentCard = TagTestSupport.firstProofTypeId(jdbc, kouhai);
        japanese = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = 'Người Nhật'", Long.class);
    }

    @Test
    void aRequestNeedsATagAProofTypeAPhotoAndConsent() throws Exception {
        mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                .andExpect(jsonPath("$.data.tags[?(@.name == 'Kouhai')].proofTypes[0].name").value("Thẻ sinh viên (学生証)"))
                .andExpect(jsonPath("$.data.tags[?(@.name == 'Người Nhật')].selfieOnly").value(true))
                .andExpect(jsonPath("$.data.pending").doesNotExist());
        send(user, "{}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.tagId").value("Hãy chọn một tag."))
                .andExpect(jsonPath("$.data.photo").value("Hãy chọn ảnh minh chứng."))
                .andExpect(jsonPath("$.data.consent").value("Bạn cần đồng ý cho Kiểm duyệt viên xem ảnh."));
        send(user, "{\"tagId\":" + kouhai + ",\"consent\":true}", photo())
                .andExpect(jsonPath("$.data.proofTypeId").value("Hãy chọn loại minh chứng."));
        send(user, "{\"tagId\":" + japanese + ",\"consent\":true}", null)
                .andExpect(jsonPath("$.data.photo").value("Hãy chọn ảnh chân dung."));
        send(mod, "{\"tagId\":" + kouhai + ",\"proofTypeId\":" + studentCard + ",\"consent\":true}", photo())
                .andExpect(status().isForbidden());
    }

    @Test
    void anApprovedRequestGrantsTheTagAndDeletesThePhoto() throws Exception {
        long id = submitKouhai();
        // One waiting request at a time
        send(user, "{\"tagId\":" + japanese + ",\"consent\":true}", photo()).andExpect(status().isConflict());
        mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                .andExpect(jsonPath("$.data.pending.tagName").value("Kouhai"));

        // The photo is never scanned, never public, and only the Moderator API shows it
        verify(moderator, never()).check(any(byte[].class));
        String key = jdbc.queryForObject("""
                SELECT m.storage_key FROM tag_requests r JOIN media m ON m.id = r.proof_media_id WHERE r.id = ?""",
                String.class, id);
        assertThat(key).startsWith("tagproof/");
        mvc.perform(get("/media/" + key)).andExpect(status().isNotFound());
        mvc.perform(get("/media/" + key).session(session(mod, "MODERATOR"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/moderator/tag-requests/" + id + "/photo").session(session(user, "USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/moderator/tag-requests/" + id + "/photo").session(session(mod, "MODERATOR")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", "no-store, private"));
        // The queue is oldest first and the shared test database keeps requests of earlier runs: ask for this user
        String name = "Tag " + UUID.randomUUID();
        jdbc.update("UPDATE users SET display_name = ? WHERE id = ?", name, user);
        mvc.perform(get("/api/moderator/tag-requests").param("q", name).session(session(mod, "MODERATOR")))
                .andExpect(jsonPath("$.data.items[?(@.id == " + id + ")].daysLeft").value(14));

        act(post("/api/moderator/tag-requests/" + id + "/approve"), "").andExpect(status().isOk());
        // the request itself is the held tag (V38): APPROVED, with who granted it
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM tag_requests
                WHERE id = ? AND user_id = ? AND tag_type_id = ? AND status = 'APPROVED' AND granted_by = ?
                  AND reviewed_by = ? AND reviewed_at IS NOT NULL AND revoked_at IS NULL""",
                Integer.class, id, user, kouhai, mod, mod)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM media WHERE storage_key = ?", Boolean.class, key))
                .isTrue();
        assertThat(lastNotification()).isEqualTo("Bạn đã được cấp tag Kouhai.");
        mvc.perform(get("/api/moderator/tag-requests/" + id + "/photo").session(session(mod, "MODERATOR")))
                .andExpect(status().isConflict());
        act(post("/api/moderator/tag-requests/" + id + "/approve"), "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Yêu cầu này đã được xử lý."));
        mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                .andExpect(jsonPath("$.data.tags[?(@.name == 'Kouhai')].owned").value(true));
        // the held tag shows next to the member's name
        mvc.perform(get("/api/users/" + user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tags[*].name").value(contains("Kouhai")));
    }

    @Test
    void aTagGivenAgainAfterARevokeIsANewRow() throws Exception {
        long first = submitKouhai();
        act(post("/api/moderator/tag-requests/" + first + "/approve"), "").andExpect(status().isOk());
        // revoked (as "Xóa tài khoản" does): no longer held, so the member may ask again
        jdbc.update("UPDATE tag_requests SET status = 'REVOKED', revoked_at = NOW() WHERE id = ?", first);
        mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                .andExpect(jsonPath("$.data.tags[?(@.name == 'Kouhai')].owned").value(false));
        long second = submitKouhai();
        assertThat(second).isNotEqualTo(first);
        act(post("/api/moderator/tag-requests/" + second + "/approve"), "").andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT CONCAT(id, ':', status) FROM tag_requests WHERE user_id = ? ORDER BY id",
                String.class, user)).containsExactly(first + ":REVOKED", second + ":APPROVED");
        mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                .andExpect(jsonPath("$.data.tags[?(@.name == 'Kouhai')].owned").value(true));
    }

    @Test
    void approvingWhileTheTagIsAlreadyHeldReplacesTheOldGrant() throws Exception {
        long id = submitKouhai();
        // a grant written after the request was sent (not reachable through the API, which refuses a held tag)
        TagTestSupport.grant(jdbc, user, kouhai, mod);
        long direct = jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, user);
        act(post("/api/moderator/tag-requests/" + id + "/approve"), "").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '/', revoked_at IS NOT NULL) FROM tag_requests WHERE id = ?",
                String.class, direct)).isEqualTo("REVOKED/1");
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '/', granted_by) FROM tag_requests WHERE id = ?",
                String.class, id)).isEqualTo("APPROVED/" + mod);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tag_requests WHERE user_id = ? AND status = 'APPROVED'",
                Integer.class, user)).isEqualTo(1);
    }

    @Test
    void aProofTypeOfAnotherTagIsRefused() throws Exception {
        // the old proof-type foreign key never checked the tag; the tag's own list does now
        long mentorProof = TagTestSupport.firstProofTypeId(jdbc,
                jdbc.queryForObject("SELECT id FROM tag_types WHERE name = 'Mentor'", Long.class));
        send(user, "{\"tagId\":" + kouhai + ",\"proofTypeId\":" + mentorProof + ",\"consent\":true}", photo())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.proofTypeId").value("Hãy chọn loại minh chứng."));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tag_requests WHERE user_id = ?", Integer.class, user))
                .isZero();
    }

    @Test
    void proofTypesFollowTheOrderOfTheTagsList() throws Exception {
        // A tag type of this test only. Its list names two real proof types in reverse id order and a made-up one
        // last; the made-up id is never sent (until the contract step the request still has its foreign key to the
        // old proof-type table)
        List<Long> real = jdbc.queryForList("""
                SELECT CAST(JSON_EXTRACT(proof_types, '$[0].id') AS UNSIGNED) FROM tag_types
                WHERE JSON_LENGTH(proof_types) > 0 ORDER BY id LIMIT 2""", Long.class);
        long low = Math.min(real.get(0), real.get(1));
        long high = Math.max(real.get(0), real.get(1));
        String name = "K4 order " + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO tag_types (name, description, color, proof_types)
                VALUES (?, 'test', 'gray', JSON_ARRAY(JSON_OBJECT('id', ?, 'name', 'Thứ nhất'),
                        JSON_OBJECT('id', ?, 'name', 'Thứ hai'), JSON_OBJECT('id', 999999999, 'name', 'Chưa có')))""",
                name, high, low);
        long tag = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = ?", Long.class, name);
        try {
            mvc.perform(get("/api/me/tag-requests/compose").session(session(user, "USER")))
                    .andExpect(jsonPath("$.data.tags[?(@.id == " + tag + ")].proofTypes[*].name")
                            .value(contains("Thứ nhất", "Thứ hai", "Chưa có")))
                    .andExpect(jsonPath("$.data.tags[?(@.id == " + tag + ")].proofTypes[*].id")
                            .value(contains((int) high, (int) low, 999999999)));
            send(user, "{\"tagId\":" + tag + ",\"proofTypeId\":" + low + ",\"consent\":true}", photo())
                    .andExpect(status().isOk());
            long id = jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, user);
            // the Moderator reads the proof's name from the tag's list
            mvc.perform(get("/api/moderator/tag-requests/" + id).session(session(mod, "MODERATOR")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.proofType").value("Thứ hai"));
        } finally {
            jdbc.update("DELETE FROM tag_requests WHERE tag_type_id = ?", tag);
            jdbc.update("DELETE FROM tag_types WHERE id = ?", tag);
        }
    }

    @Test
    void aRejectedRequestNeedsAReasonAndCanBeSentAgain() throws Exception {
        long id = submitKouhai();
        act(post("/api/moderator/tag-requests/" + id + "/reject"), "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Hãy chọn lý do từ chối."));
        act(post("/api/moderator/tag-requests/" + id + "/reject"), "{\"reason\":\"Ảnh mờ\"}").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '/', reject_reason) FROM tag_requests WHERE id = ?",
                String.class, id)).isEqualTo("REJECTED/Ảnh mờ");
        assertThat(lastNotification()).isEqualTo("Yêu cầu tag Kouhai bị từ chối: Ảnh mờ. Bạn có thể gửi lại.");
        submitKouhai();
    }

    @Test
    void aRequestWaitingFourteenDaysExpires() throws Exception {
        long id = submitKouhai();
        jdbc.update("UPDATE tag_requests SET expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(60)), id);
        tags.expireOld();
        assertThat(jdbc.queryForObject("SELECT status FROM tag_requests WHERE id = ?", String.class, id)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("""
                SELECT m.deleted_at IS NOT NULL FROM tag_requests r JOIN media m ON m.id = r.proof_media_id WHERE r.id = ?""",
                Boolean.class, id)).isTrue();
        assertThat(lastNotification()).startsWith("Yêu cầu tag Kouhai đã quá 14 ngày chưa được duyệt");
    }

    // ---------------------------------------------------------------- helpers

    private long submitKouhai() throws Exception {
        send(user, "{\"tagId\":" + kouhai + ",\"proofTypeId\":" + studentCard + ",\"consent\":true}", photo())
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Đã gửi yêu cầu tag."));
        return jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, user);
    }

    private ResultActions send(long userId, String json, MockMultipartFile photo) throws Exception {
        var request = multipart("/api/me/tag-requests")
                .file(new MockMultipartFile("request", "", "application/json", json.getBytes(StandardCharsets.UTF_8)));
        if (photo != null) {
            request.file(photo);
        }
        return mvc.perform(request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .session(session(userId, userId == mod ? "MODERATOR" : "USER")));
    }

    private ResultActions act(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mvc.perform(request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .session(session(mod, "MODERATOR")).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String lastNotification() {
        return jdbc.queryForObject("SELECT content FROM notifications WHERE user_id = ? ORDER BY id DESC LIMIT 1",
                String.class, user);
    }

    private static MockMultipartFile photo() throws Exception {
        BufferedImage img = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new MockMultipartFile("photo", "the.png", "image/png", out.toByteArray());
    }

    private long user(String role) {
        String email = "tag-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Tag Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Tag Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
