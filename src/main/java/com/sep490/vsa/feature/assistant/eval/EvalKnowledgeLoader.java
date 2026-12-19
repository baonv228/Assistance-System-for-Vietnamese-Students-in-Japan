package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.knowledge.Chunker;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Puts the snapshot's guides and FAQ into the evaluation database in place of whatever it held (the V19 sample rows,
 * a previous run), with the snapshot's ids, so that {@code KnowledgeRepository} reads back exactly the documents the
 * snapshot describes and the citations point at the ids of the dataset. Only for the evaluation database: the runner
 * checks the database before calling it.
 */
public final class EvalKnowledgeLoader {

    /** The code of the FAQ topic every entry is filed under (the passages do not use the topic). */
    static final String FAQ_TOPIC = "OTHER";

    private EvalKnowledgeLoader() {
    }

    /** What was written, and what could not be matched (a stage or topic name the database does not have). */
    public record Loaded(int guides, int sections, int tasks, int faqs, int answers, List<String> warnings) {
    }

    public static Loaded load(JdbcTemplate jdbc, PlatformTransactionManager transactions, EvalSnapshot snapshot) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> write(jdbc, snapshot));
    }

    private static Loaded write(JdbcTemplate jdbc, EvalSnapshot snapshot) {
        Long author = jdbc.queryForObject("SELECT MIN(id) FROM users", Long.class);
        if (author == null) {
            throw new IllegalStateException("The evaluation database has no user to write the guides as");
        }
        Map<String, String> stages = titles(jdbc, "SELECT code, name FROM catalog_items WHERE scope = 'GUIDE_STAGE'");
        Map<String, String> topics = titles(jdbc, "SELECT id, name FROM catalog_items WHERE scope = 'GUIDE_TOPIC'");
        Long faqTopic = jdbc.query("SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code = ?",
                (rs, i) -> rs.getLong(1), FAQ_TOPIC).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("The evaluation database has no FAQ topic " + FAQ_TOPIC));
        List<String> warnings = new ArrayList<>();

        jdbc.update("DELETE FROM faq_sources");
        jdbc.update("DELETE FROM faq_entries");
        jdbc.update("DELETE FROM guide_items");

        int sections = 0;
        int tasks = 0;
        int order = 0;
        for (EvalSnapshot.GuideRow g : snapshot.guides()) {
            String stage = g.stageName() == null ? null : stages.get(g.stageName());
            if (g.stageName() != null && stage == null) {
                warnings.add("GUIDE:" + g.id() + ": giai đoạn “" + g.stageName()
                        + "” không có trong danh sách giai đoạn Cẩm nang");
            }
            String topic = g.topicName() == null ? null : topics.get(g.topicName());
            if (topic == null && g.topicName() != null && !g.topicName().equals(g.stageName())) {
                warnings.add("GUIDE:" + g.id() + ": chủ đề “" + g.topicName()
                        + "” không có trong danh sách chủ đề Cẩm nang");
            }
            jdbc.update("""
                    INSERT INTO guide_items(id, stage_code, title, summary, published, topic_id, source_url,
                                            preparation_enabled, sort_order, created_by, updated_by)
                    VALUES (?, ?, ?, ?, TRUE, ?, ?, ?, ?, ?, ?)
                    """, g.id(), stage, g.title(), g.summary(), topic == null ? null : Long.valueOf(topic),
                    g.sourceUrl(), g.preparationEnabled(), ++order,
                    author, author);
            int n = 0;
            for (Chunker.Section s : g.sections()) {
                jdbc.update("INSERT INTO guide_sections(guide_id, sort_order, heading, content) VALUES (?, ?, ?, ?)",
                        g.id(), ++n, nonNull(s.heading()), nonNull(s.content()));
                sections++;
            }
            int t = 0;
            for (Chunker.Task task : g.tasks()) {
                jdbc.update("""
                        INSERT INTO guide_preparation_tasks(guide_id, title, notes, sort_order) VALUES (?, ?, ?, ?)
                        """, g.id(), nonNull(task.title()), task.notes(), ++t);
                tasks++;
            }
        }

        int answers = 0;
        for (EvalSnapshot.FaqRow f : snapshot.faqs()) {
            jdbc.update("""
                    INSERT INTO faq_entries(id, question, answer, topic_id, published, created_by, updated_by)
                    VALUES (?, ?, ?, ?, TRUE, ?, ?)
                    """, f.id(), nonNull(f.question()), nonNull(f.answer()), faqTopic, author, author);
            int n = 0;
            for (String content : f.answers()) {
                n++;
                // question_id / answer_id name the community question and answer the entry kept; none exists here,
                // so negative numbers that no blog or comment can have keep the key apart (faq_sources has no
                // foreign key to blogs or comments since V38).
                jdbc.update("""
                        INSERT INTO faq_sources(question_id, answer_id, status, faq_id, content, processed_by)
                        VALUES (?, ?, 'USED', ?, ?, ?)""", -f.id(), (long) -n, f.id(), content, author);
                answers++;
            }
        }
        return new Loaded(snapshot.guides().size(), sections, tasks, snapshot.faqs().size(), answers,
                List.copyOf(warnings));
    }

    /** name → code (stages) or id (guide topics). */
    private static Map<String, String> titles(JdbcTemplate jdbc, String sql) {
        Map<String, String> byTitle = new HashMap<>();
        jdbc.query(sql, rs -> {
            byTitle.putIfAbsent(rs.getString(2), rs.getString(1));
        });
        return byTitle;
    }

    private static String nonNull(String text) {
        return text == null ? "" : text;
    }
}
