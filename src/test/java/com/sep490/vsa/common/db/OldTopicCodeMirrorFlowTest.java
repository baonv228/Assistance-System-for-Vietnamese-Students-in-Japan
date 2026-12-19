package com.sep490.vsa.common.db;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.faq.FaqDtos;
import com.sep490.vsa.feature.faq.FaqService;
import com.sep490.vsa.feature.guide.GuideRequest;
import com.sep490.vsa.feature.guide.GuideResponse;
import com.sep490.vsa.feature.guide.GuideService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Block K7 transition (review F1, report K7-fix-1): FaqService and GuideService copy the topic's code into the old
 * column {@code topic_code} while it exists, so the pages of the code of before still find the topic, and a guide whose
 * topic is cleared has both columns empty (the contract's catch-up then leaves it without a topic), and the copy keeps
 * {@code updated_at} (report K7-fix-2). Delete this test with {@link OldTopicCodeMirror} when the contract becomes a
 * migration: from then on it fails on purpose, so the class cannot outlive the column. The SQL naming the old column is
 * a fixture under {@code migration-trials/K7} (DECISIONS G8). Same context as K7MigrationFlowTest (asvsj_test); the
 * rows it makes are drafts and unpublished, and it deletes them again.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OldTopicCodeMirrorFlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K7", "topic-code-of-row.sql");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private FaqService faqs;
    @Autowired
    private GuideService guides;

    @Test
    void faqAndGuideSavesCopyTheTopicCodeIntoTheOldColumn() {
        requireOldColumns();
        List<String> codeOf = statements();
        AppUserPrincipal moderator = moderator();
        String token = UUID.randomUUID().toString().substring(0, 8);
        Long faqId = null;
        Long guideId = null;
        try {
            // FAQ: a new entry and an edit to another topic, the old column follows
            faqId = faqs.save(null, faq("Câu hỏi K7 mirror " + token + "?", "LIVING"), moderator).id();
            assertThat(jdbc.queryForObject(codeOf.get(0), String.class, faqId)).isEqualTo("LIVING");
            FaqDtos.Entry moved = faqs.save(faqId, faq("Câu hỏi K7 mirror " + token + "?", "PROCEDURES"), moderator);
            assertThat(moved.topicCode()).isEqualTo("PROCEDURES");
            assertThat(jdbc.queryForObject(codeOf.get(0), String.class, faqId)).isEqualTo("PROCEDURES");

            // Guide: created on a topic, then saved as a draft without one: both columns empty
            GuideResponse created = guides.create(guide("Cẩm nang K7 mirror " + token, "STUDY"), moderator);
            guideId = created.id();
            assertThat(created.topicCode()).isEqualTo("STUDY");
            assertThat(jdbc.queryForObject(codeOf.get(1), String.class, guideId)).isEqualTo("STUDY");
            GuideResponse cleared = guides.updateWithImages(guideId, guide("Cẩm nang K7 mirror " + token, null),
                    moderator, List.of());
            assertThat(cleared.topicCode()).isNull();
            assertThat(jdbc.queryForObject("SELECT topic_id FROM guide_items WHERE id = ?", Long.class, guideId)).isNull();
            assertThat(jdbc.queryForObject(codeOf.get(1), String.class, guideId)).isNull();
        } finally {
            if (guideId != null) {
                jdbc.update("DELETE FROM guide_sections WHERE guide_id = ?", guideId);
                jdbc.update("DELETE FROM guide_items WHERE id = ?", guideId);
            }
            if (faqId != null) {
                jdbc.update("DELETE FROM faq_entries WHERE id = ?", faqId);
            }
        }
    }

    @Test
    void theCopyKeepsUpdatedAt() {
        requireOldColumns();
        List<String> codeOf = statements();
        AppUserPrincipal moderator = moderator();
        String token = UUID.randomUUID().toString().substring(0, 8);
        String fixed = "2025-01-02 03:04:05";
        // a format string: %% is MySQL's own %
        String updatedAt = "SELECT DATE_FORMAT(updated_at, '%%Y-%%m-%%d %%H:%%i:%%s') FROM %s WHERE id = ?";
        Long faqId = null;
        Long guideId = null;
        try {
            // FAQ: the K7 code moved the entry to another topic at a known time; the copy changes the old column only
            faqId = faqs.save(null, faq("Câu hỏi K7 mirror time " + token + "?", "LIVING"), moderator).id();
            jdbc.update("UPDATE faq_entries SET topic_id = (SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC' "
                    + "AND code = 'PROCEDURES'), updated_at = ? WHERE id = ?", fixed, faqId);
            OldTopicCodeMirror.write(jdbc, OldTopicCodeMirror.Table.FAQ_ENTRIES, faqId);
            assertThat(jdbc.queryForObject(codeOf.get(0), String.class, faqId)).isEqualTo("PROCEDURES");
            assertThat(jdbc.queryForObject(updatedAt.formatted("faq_entries"), String.class, faqId)).isEqualTo(fixed);

            // Guide: a topic the old foreign key refuses (a stage code is no guide topic) takes the second statement,
            // which empties the old column, and keeps updated_at too
            guideId = guides.create(guide("Cẩm nang K7 mirror time " + token, "STUDY"), moderator).id();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'GUIDE_TOPIC' "
                    + "AND code = 'PRE'", Integer.class)).isZero();
            jdbc.update("UPDATE guide_items SET topic_id = (SELECT id FROM catalog_items WHERE scope = 'GUIDE_STAGE' "
                    + "AND code = 'PRE'), updated_at = ? WHERE id = ?", fixed, guideId);
            OldTopicCodeMirror.write(jdbc, OldTopicCodeMirror.Table.GUIDE_ITEMS, guideId);
            assertThat(jdbc.queryForObject(codeOf.get(1), String.class, guideId)).isNull();
            assertThat(jdbc.queryForObject(updatedAt.formatted("guide_items"), String.class, guideId)).isEqualTo(fixed);
        } finally {
            if (guideId != null) {
                jdbc.update("DELETE FROM guide_sections WHERE guide_id = ?", guideId);
                jdbc.update("DELETE FROM guide_items WHERE id = ?", guideId);
            }
            if (faqId != null) {
                jdbc.update("DELETE FROM faq_entries WHERE id = ?", faqId);
            }
        }
    }

    /** Fails once a migration dropped the old column: the class and this test go with it (contract header item 3). */
    private void requireOldColumns() {
        assertThat(oldColumns()).as("a migration dropped the old topic column of faq_entries and guide_items: delete "
                + "OldTopicCodeMirror, its calls in FaqService and GuideService, this test with its fixture "
                + "topic-code-of-row.sql and the calls of OldTopicCodeMirror.write in K7MigrationFlowTest, in that same "
                + "change (docs/database/rut-gon-50-bang/contract/K7.sql, header item 3)").isEqualTo(2);
    }

    private static FaqDtos.Write faq(String question, String topic) {
        return new FaqDtos.Write(question, "Trả lời K7.", topic, false, List.of(), null, null);
    }

    private static GuideRequest guide(String title, String topic) {
        return new GuideRequest(title, "Tóm tắt K7.", "ARR",
                List.of(new GuideRequest.Section("Mục K7", "Nội dung K7.", null, null)), topic, null, "DRAFT", null, false);
    }

    private AppUserPrincipal moderator() {
        Long id = jdbc.queryForObject("""
                SELECT MIN(id) FROM users WHERE role = 'MODERATOR' AND status = 'ACTIVE'""", Long.class);
        assertThat(id).as("an active Moderator in asvsj_test (DevDataSeeder)").isNotNull();
        return new AppUserPrincipal(id, "k7-mirror@test", "K7", "MODERATOR", "/moderator");
    }

    private int oldColumns() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name IN ('faq_entries', 'guide_items') AND column_name = 'topic_code'""", Integer.class);
    }

    private static List<String> statements() {
        try {
            String sql = String.join("\n", Files.readAllLines(FIXTURE, StandardCharsets.UTF_8).stream()
                    .filter(line -> !line.strip().startsWith("--")).toList());
            List<String> list = Arrays.stream(sql.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
            assertThat(list).hasSize(2);
            return list;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
