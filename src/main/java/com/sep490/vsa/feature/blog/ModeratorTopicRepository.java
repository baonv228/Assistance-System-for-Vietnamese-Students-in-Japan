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
 * Plain SQL of the Moderator's "Chủ đề blog" (UC-M09): the {@code blog_topics} rows, their counts, moving the posts of
 * a deleted topic to "Khác" and the posts filed under "Khác".
 * <p>
 * Every change first locks every topic row ({@link #lockAll}, primary key order), so the Moderators' changes run one at
 * a time and a name is checked against the others while they cannot change. A Member's post (BlogWriteService) and
 * "Chủ đề quan tâm" (InterestService) read their topics FOR SHARE in the same order before writing links, so they wait
 * for a delete instead of failing on the foreign key.
 */
@Repository
public class ModeratorTopicRepository {

    /** One {@code blog_topics} row. */
    public record Topic(long id, String name, boolean other, boolean active, int sortOrder) {
    }

    /** Numbers shown in a topic's row. */
    public record Counts(long posts, long questions, long linked) {
        static final Counts NONE = new Counts(0, 0, 0);
    }

    private static final String COLUMNS = "SELECT id, name, is_other, is_active, sort_order FROM blog_topics ";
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

    /** Every topic, locked until the transaction ends (primary key order), returned in the order Members see them. */
    public List<Topic> lockAll() {
        List<Topic> rows = new ArrayList<>(jdbc.query(COLUMNS + "ORDER BY id FOR UPDATE", ModeratorTopicRepository::topic));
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
                FROM blog_topic_links btl JOIN blogs b ON b.id = btl.blog_id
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
                SELECT uit.topic_id, COUNT(*) FROM user_interest_topics uit
                JOIN users u ON u.id = uit.user_id AND u.status = 'ACTIVE'
                GROUP BY uit.topic_id""", (ResultSet rs) -> {
            result.put(rs.getLong(1), rs.getLong(2));
        });
        return result;
    }

    /** A new topic, shown at once; returns its id. A name the UNIQUE key refuses throws DuplicateKeyException. */
    public long insert(String name, int sortOrder) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO blog_topics (name, is_other, sort_order, is_active) VALUES (?, FALSE, ?, TRUE)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setInt(2, sortOrder);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public void rename(long id, String name) {
        jdbc.update("UPDATE blog_topics SET name = ? WHERE id = ?", name, id);
    }

    public void setActive(long id, boolean active) {
        jdbc.update("UPDATE blog_topics SET is_active = ? WHERE id = ?", active, id);
    }

    /** sort_order 1, 2, 3… in the order given. */
    public void setOrder(List<Long> ids) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            rows.add(new Object[] {i + 1, ids.get(i)});
        }
        jdbc.batchUpdate("UPDATE blog_topics SET sort_order = ? WHERE id = ?", rows);
    }

    /** Posts ({@code POST}) and questions ({@code QA}) of any status carrying the topic. */
    public Map<String, Long> linkedByKind(long topicId) {
        Map<String, Long> result = new HashMap<>(Map.of("POST", 0L, "QA", 0L));
        jdbc.query("""
                SELECT b.blog_type, COUNT(*) FROM blog_topic_links btl JOIN blogs b ON b.id = btl.blog_id
                WHERE btl.topic_id = ? GROUP BY b.blog_type""",
                (ResultSet rs) -> {
                    result.put(rs.getString(1), rs.getLong(2));
                }, topicId);
        return result;
    }

    /** Active Members who chose the topic in "Chủ đề quan tâm". */
    public long interestedMembers(long topicId) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM user_interest_topics uit JOIN users u ON u.id = uit.user_id AND u.status = 'ACTIVE'
                WHERE uit.topic_id = ?""", Long.class, topicId);
        return n == null ? 0 : n;
    }

    /**
     * Every post or question carrying the topic carries "Khác" instead: the link is moved, or dropped when the post
     * already carries "Khác" (UPDATE IGNORE leaves those rows, whose new key would repeat, for the DELETE).
     */
    public void moveLinks(long topicId, long otherId) {
        jdbc.update("UPDATE IGNORE blog_topic_links SET topic_id = ? WHERE topic_id = ?", otherId, topicId);
        jdbc.update("DELETE FROM blog_topic_links WHERE topic_id = ?", topicId);
    }

    /** The topic goes; the Members' "Chủ đề quan tâm" rows go with it (ON DELETE CASCADE). Call {@link #moveLinks} first. */
    public void delete(long id) {
        jdbc.update("DELETE FROM blog_topics WHERE id = ?", id);
    }

    // ---------------------------------------------------------------- posts filed under "Khác"

    private static final String OTHER_POSTS = """
            FROM blog_topic_links btl JOIN blogs b ON b.id = btl.blog_id JOIN users u ON u.id = b.author_id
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
                SELECT btl.blog_id, t.name FROM blog_topic_links btl JOIN blog_topics t ON t.id = btl.topic_id
                WHERE btl.blog_id IN (:ids) AND t.is_active AND NOT t.is_other ORDER BY t.sort_order, t.name""",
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
