package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.blog.ModeratorTopicDtos.OtherPost;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Plain SQL of the Moderator's "Chủ đề blog" (UC-M09): the blog topics (rows of {@code catalog_items} of scope
 * BLOG_TOPIC; posts are linked to them in {@code content_links}), their counts, moving the posts of a deleted topic to
 * "Khác" and the posts filed under "Khác". Every statement names the scope: the catalogue also holds the learning, FAQ
 * and guide lists, which no statement here may touch.
 * <p>
 * Every change first locks every blog topic row ({@link #lockAll}, id order), so the Moderators' changes run one at a
 * time and a name is checked against the others while they cannot change. A Member's post (BlogWriteService) and
 * "Chủ đề quan tâm" (InterestService) read their topics FOR SHARE in the same order before writing links, so they wait
 * for a delete instead of failing on the foreign key.
 */
@Repository
public class ModeratorTopicRepository {

    /** One blog topic ({@code catalog_items} row of scope BLOG_TOPIC). */
    public record Topic(long id, String name, boolean other, boolean active, int sortOrder) {
    }

    /** Numbers shown in a topic's row. */
    public record Counts(long posts, long questions, long linked) {
        static final Counts NONE = new Counts(0, 0, 0);
    }

    private static final String COLUMNS =
            "SELECT id, name, is_other, is_active, sort_order FROM catalog_items WHERE scope = 'BLOG_TOPIC' ";

    /**
     * The lock of {@link #lockAll}. It goes through {@code uq_catalog_scope_code} (forced: without statistics MySQL
     * scans the primary key and would lock the rows of every list), so it locks the blog topics only and never waits
     * for the Academic Manager's lock on the learning topics. A blog topic has no code, so that index holds the blog
     * topics in id order: the lock order stays the id order.
     */
    static final String LOCK_ALL = "SELECT id, name, is_other, is_active, sort_order FROM catalog_items "
            + "FORCE INDEX (uq_catalog_scope_code) WHERE scope = 'BLOG_TOPIC' ORDER BY id FOR UPDATE";
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** "Khác" last, then sort order, name and id: the ORDER BY of every topic list of the site. */
    static final Comparator<Topic> ORDER = Comparator.comparing(Topic::other)
            .thenComparingInt(Topic::sortOrder).thenComparing(Topic::name).thenComparingLong(Topic::id);

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public ModeratorTopicRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    private static Topic topic(ResultSet rs, int i) throws SQLException {
        return new Topic(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getInt(5));
    }

    /** Every topic in the order Members see them: by sort order, "Khác" last. */
    public List<Topic> topics() {
        return jdbc.query(COLUMNS + "ORDER BY is_other, sort_order, name, id", ModeratorTopicRepository::topic);
    }

    /** Every topic, locked until the transaction ends (id order), returned in the order Members see them. */
    public List<Topic> lockAll() {
        List<Topic> rows = new ArrayList<>(jdbc.query(LOCK_ALL, ModeratorTopicRepository::topic));
        rows.sort(ORDER);
        return rows;
    }

    /** Published posts / questions of active accounts and every linked post or question, per topic id. */
    public Map<Long, Counts> counts() {
        Map<Long, Counts> result = new HashMap<>();
        jdbc.query("""
                SELECT btl.topic_id,
                       SUM(b.blog_type = 'POST' AND b.status = 'PUBLISHED' AND %1$s),
                       SUM(b.blog_type = 'QA' AND b.status = 'PUBLISHED' AND %1$s),
                       COUNT(*)
                FROM content_links btl JOIN blogs b ON b.id = btl.blog_id
                WHERE btl.topic_id IS NOT NULL
                GROUP BY btl.topic_id""".formatted(ActiveAuthors.of("b")),
                (ResultSet rs) -> {
                    result.put(rs.getLong(1), new Counts(rs.getLong(2), rs.getLong(3), rs.getLong(4)));
                });
        return result;
    }

    /** Active Members who chose each topic in "Chủ đề quan tâm", per topic id. */
    public Map<Long, Long> members() {
        Map<Long, Long> result = new HashMap<>();
        jdbc.query("""
                SELECT uit.topic_id, COUNT(*) FROM interactions uit
                JOIN users u ON u.id = uit.user_id AND u.status = 'ACTIVE'
                WHERE uit.kind = 'INTEREST' AND uit.topic_id IS NOT NULL
                GROUP BY uit.topic_id""", (ResultSet rs) -> {
            result.put(rs.getLong(1), rs.getLong(2));
        });
        return result;
    }

    /**
     * A new topic, shown at once; returns its id. A name another blog topic has (uq_catalog_blog_topic_name, accents and
     * case ignored) throws DuplicateKeyException; a learning, FAQ or guide topic may have the same name.
     */
    public long insert(String name, int sortOrder) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO catalog_items (scope, name, is_other, sort_order, is_active) "
                            + "VALUES ('BLOG_TOPIC', ?, FALSE, ?, TRUE)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setInt(2, sortOrder);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public void rename(long id, String name) {
        jdbc.update("UPDATE catalog_items SET name = ? WHERE id = ? AND scope = 'BLOG_TOPIC'", name, id);
    }

    public void setActive(long id, boolean active) {
        jdbc.update("UPDATE catalog_items SET is_active = ? WHERE id = ? AND scope = 'BLOG_TOPIC'", active, id);
    }

    /** sort_order 1, 2, 3… in the order given. */
    public void setOrder(List<Long> ids) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            rows.add(new Object[] {i + 1, ids.get(i)});
        }
        jdbc.batchUpdate("UPDATE catalog_items SET sort_order = ? WHERE id = ? AND scope = 'BLOG_TOPIC'", rows);
    }

    /** Posts ({@code POST}) and questions ({@code QA}) of any status carrying the topic. */
    public Map<String, Long> linkedByKind(long topicId) {
        Map<String, Long> result = new HashMap<>(Map.of("POST", 0L, "QA", 0L));
        jdbc.query("""
                SELECT b.blog_type, COUNT(*) FROM content_links btl JOIN blogs b ON b.id = btl.blog_id
                WHERE btl.topic_id = ? GROUP BY b.blog_type""",
                (ResultSet rs) -> {
                    result.put(rs.getString(1), rs.getLong(2));
                }, topicId);
        return result;
    }

    /** Active Members who chose the topic in "Chủ đề quan tâm". */
    public long interestedMembers(long topicId) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM interactions uit JOIN users u ON u.id = uit.user_id AND u.status = 'ACTIVE'
                WHERE uit.topic_id = ? AND uit.kind = 'INTEREST'""", Long.class, topicId);
        return n == null ? 0 : n;
    }

    /**
     * Every post or question carrying the topic carries "Khác" instead: the link is moved, or dropped when the post
     * already carries "Khác" (UPDATE IGNORE leaves those rows, whose new key would repeat, for the DELETE).
     */
    public void moveLinks(long topicId, long otherId) {
        jdbc.update("UPDATE IGNORE content_links SET topic_id = ? WHERE topic_id = ?", otherId, topicId);
        jdbc.update("DELETE FROM content_links WHERE topic_id = ?", topicId);
    }

    /**
     * The topic goes, and the Members' "Chủ đề quan tâm" rows with it (INTEREST rows of {@code interactions}, V42).
     * Their foreign key would delete them by its cascade; they are deleted here first, at the place the old cascade
     * did it (after {@link #lockAll}, before the commit), so the delete never depends on it. Call {@link #moveLinks}
     * first.
     */
    public void delete(long id) {
        jdbc.update("DELETE FROM interactions WHERE topic_id = ? AND kind = 'INTEREST'", id);
        jdbc.update("DELETE FROM catalog_items WHERE id = ? AND scope = 'BLOG_TOPIC'", id);
    }

    // ---------------------------------------------------------------- posts filed under "Khác"

    private static final String OTHER_POSTS = """
            FROM content_links btl JOIN blogs b ON b.id = btl.blog_id JOIN users u ON u.id = b.author_id
            WHERE btl.topic_id = :other AND b.status = 'PUBLISHED' AND u.status = 'ACTIVE'""";

    /**
     * Published posts and questions of active accounts carrying "Khác", newest first, each with the start of its text
     * on one line ({@link #excerpt}, at most {@code excerpt} characters).
     */
    public List<OtherPost> otherPosts(long otherId, int excerpt, int limit, int offset) {
        // Read more than the excerpt: line breaks and repeated spaces become one space before it is cut
        int read = excerpt * 5;
        MapSqlParameterSource params = new MapSqlParameterSource("other", otherId)
                .addValue("read", read).addValue("limit", limit).addValue("offset", offset);
        List<OtherPost> rows = named.query("""
                SELECT b.id, b.blog_type, b.title, LEFT(b.content, :read), CHAR_LENGTH(b.content) > :read,
                       u.display_name, b.created_at
                """ + OTHER_POSTS + " ORDER BY b.created_at DESC, b.id DESC LIMIT :limit OFFSET :offset", params,
                (rs, i) -> new OtherPost(rs.getLong(1), rs.getString(2), rs.getString(3),
                        excerpt(rs.getString(4), rs.getBoolean(5), excerpt), rs.getString(6),
                        rs.getTimestamp(7).toInstant(), List.of()));
        if (rows.isEmpty()) {
            return rows;
        }
        Map<Long, List<String>> topics = new LinkedHashMap<>();
        named.query("""
                SELECT btl.blog_id, t.name FROM content_links btl JOIN catalog_items t ON t.id = btl.topic_id
                WHERE btl.blog_id IN (:ids) AND t.scope = 'BLOG_TOPIC' AND t.is_active AND NOT t.is_other
                ORDER BY t.sort_order, t.name""",
                Map.of("ids", rows.stream().map(OtherPost::id).toList()), (ResultSet rs) -> {
                    topics.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2));
                });
        return rows.stream().map(p -> new OtherPost(p.id(), p.kind(), p.title(), p.excerpt(), p.authorName(),
                p.createdAt(), topics.getOrDefault(p.id(), List.of()))).toList();
    }

    /**
     * The text on one line (line breaks and repeated spaces become one space), cut to {@code max} characters with "…";
     * "…" also when {@code more} says the text went on after what was read.
     */
    static String excerpt(String text, boolean more, int max) {
        String line = SPACES.matcher(text == null ? "" : text).replaceAll(" ").strip();
        if (line.codePointCount(0, line.length()) > max) {
            return line.substring(0, line.offsetByCodePoints(0, max)).stripTrailing() + "…";
        }
        return more && !line.isEmpty() ? line + "…" : line;
    }

    public long countOtherPosts(long otherId) {
        Long n = named.queryForObject("SELECT COUNT(*) " + OTHER_POSTS, Map.of("other", otherId), Long.class);
        return n == null ? 0 : n;
    }
}
