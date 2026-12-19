package com.sep490.vsa.feature.quest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.quest.QuestDtos.PhraseRef;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Plain SQL of "Nhiệm vụ hằng ngày": the day's quests ({@code user_daily_quests}), the entries counted for them
 * (the JSON list {@code user_daily_quests.counted_phrase_ids}, V36: phrase ids as JSON integers, each once), the days
 * done ({@code user_quest_days}) and the time of the Member's last flash card answer of each entry
 * ({@code answered_at} of the CARD rows of {@code interactions}, V42; written here, its {@code value} by "Nhật ngữ").
 * The library of "Nhật ngữ" ({@code phrases}, their learning topics: {@code content_links} to LEARNING_TOPIC rows of
 * {@code catalog_items}, the Member's marks: {@code value} of the CARD rows) is only read:
 * an entry counts while {@code deleted_at IS NULL}, of both kinds (Mẫu câu and Từ vựng), as the "Luyện tập" dialog.
 */
@Repository
class QuestRepository {

    private static final TypeReference<LinkedHashMap<String, Object>> PARAMS = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> PHRASE_IDS = new TypeReference<>() {
    };

    /** The Member's flash card answer of an entry ({@code m}): "Đã thuộc", "Chưa thuộc", or none ("Chưa luyện"). */
    private static final String MARK_JOIN =
            "LEFT JOIN interactions m ON m.phrase_id = ph.id AND m.user_id = ? AND m.kind = 'CARD'";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    QuestRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** One quest of one day. {@code completedAt} null while not completed; {@code points} = rank points received. */
    record QuestRow(long id, String code, int sortOrder, Map<String, Object> params, String title, int target,
                    int progress, int points, Instant completedAt) {

        boolean completed() {
            return completedAt != null;
        }
    }

    /** A learning topic holding entries: how many, and how many the Member does not keep as "Đã thuộc". */
    record TopicStat(String id, String name, int entries, int notLearned) {
    }

    /**
     * A "Luyện tập" group (learning topic or place category) holding entries, counted for one Member: {@code entries}
     * of the library, {@code learning} kept as "Chưa thuộc", {@code freshNotCounted} without any answer and
     * {@code learningNotCounted} "Chưa thuộc", both never counted for LEARN_NEW on any day.
     */
    record GroupStat(QuestGroup group, String name, int entries, int learning, int freshNotCounted,
                     int learningNotCounted) {

        /** Entries LEARN_NEW could still count: not "Đã thuộc" and never counted for it. */
        int learnNewEligible() {
            return freshNotCounted + learningNotCounted;
        }
    }

    /** A day on which every quest was completed, with the streak kept for it. */
    record DoneDay(long id, LocalDate date, int streak) {
    }

    // ---------------------------------------------------------------- quests of a day

    List<QuestRow> quests(long userId, LocalDate day) {
        return jdbc.query("""
                SELECT id, code, sort_order, params, title, target, progress, points, completed_at
                FROM user_daily_quests WHERE user_id = ? AND quest_date = ? ORDER BY sort_order, id""",
                (rs, i) -> new QuestRow(rs.getLong(1), rs.getString(2), rs.getInt(3), params(rs.getString(4)),
                        rs.getString(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), instant(rs, 9)),
                userId, Date.valueOf(day));
    }

    Set<String> codesOn(long userId, LocalDate day) {
        return new HashSet<>(jdbc.queryForList(
                "SELECT code FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", String.class,
                userId, Date.valueOf(day)));
    }

    long insertQuest(long userId, LocalDate day, String code, int sortOrder, Map<String, Object> params, String title,
                     int target, Instant now) {
        KeyHolder keys = new GeneratedKeyHolder();
        String paramsJson = toJson(params);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO user_daily_quests (user_id, quest_date, code, sort_order, params, title, target, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setDate(2, Date.valueOf(day));
            ps.setString(3, code);
            ps.setInt(4, sortOrder);
            ps.setString(5, paramsJson);
            ps.setString(6, title);
            ps.setInt(7, target);
            ps.setTimestamp(8, Timestamp.from(now));
            return ps;
        }, keys);
        Number id = keys.getKey();
        if (id == null) {
            throw new IllegalStateException("No id for the new quest");
        }
        return id.longValue();
    }

    // ---------------------------------------------------------------- what the library allows (generation)

    /** The Member's stage (PRE, ARR, LEAVE, HOME), null when not chosen. */
    String stage(long userId) {
        List<String> stage = jdbc.queryForList("SELECT stage FROM users WHERE id = ?", String.class, userId);
        return stage.isEmpty() ? null : stage.get(0);
    }

    /** Entries of the library (not deleted, both kinds). */
    int libraryCount() {
        return count("SELECT COUNT(*) FROM phrases WHERE deleted_at IS NULL");
    }

    /** Entries the Member does not keep as "Đã thuộc" and that never counted for {@code code} on any day. */
    int notLearnedNeverCounted(long userId, String code) {
        return count("""
                SELECT COUNT(*) FROM phrases ph
                %s
                WHERE ph.deleted_at IS NULL AND NOT COALESCE((m.value = 1), FALSE)
                  AND NOT EXISTS (SELECT 1 FROM user_daily_quests q
                                  WHERE q.user_id = ? AND q.code = ? AND ph.id MEMBER OF (q.counted_phrase_ids))"""
                .formatted(MARK_JOIN), userId, userId, code);
    }

    /** Reads the phrase row FOR SHARE (nothing when it does not exist), before the users row is locked. */
    void sharePhrase(long phraseId) {
        jdbc.queryForList("SELECT id FROM phrases WHERE id = ? FOR SHARE", Long.class, phraseId);
    }

    /**
     * Entries not "Đã thuộc" and never counted for this quest code, of one "Luyện tập" status: {@code learning} true =
     * "Chưa thuộc", false = no mark ("new").
     */
    int notCountedFor(long userId, String code, boolean learning) {
        return notCountedFor(userId, code, learning, null);
    }

    /** {@link #notCountedFor(long, String, boolean)} within one group ({@code null} = the whole library). */
    int notCountedFor(long userId, String code, boolean learning, QuestGroup group) {
        List<Object> args = new java.util.ArrayList<>(List.of(userId, learning, userId, code));
        String inGroup = "";
        if (group != null) {
            inGroup = group.isTopic()
                    ? " AND EXISTS (SELECT 1 FROM content_links l"
                            + " JOIN catalog_items t ON t.id = l.topic_id AND t.scope = 'LEARNING_TOPIC'"
                            + " WHERE l.phrase_id = ph.id AND t.code = ?)"
                    : " AND ph.category_id = ?";
            args.add(group.id());
        }
        return count("""
                SELECT COUNT(*) FROM phrases ph
                %s
                WHERE ph.deleted_at IS NULL AND NOT COALESCE((m.value = 1), FALSE)
                  AND COALESCE((m.value = 0), FALSE) = ?
                  AND NOT EXISTS (SELECT 1 FROM user_daily_quests q
                                  WHERE q.user_id = ? AND q.code = ? AND ph.id MEMBER OF (q.counted_phrase_ids))%s"""
                .formatted(MARK_JOIN, inGroup), args.toArray());
    }

    /**
     * Every "Luyện tập" group holding at least one entry (learning topics, then place categories), with the Member's
     * counts ({@link GroupStat}). Two grouped reads of the library, made when a day's quests are made and for the
     * interests shown with them.
     */
    Map<QuestGroup, GroupStat> groupStats(long userId) {
        String counts = """
                COUNT(*),
                SUM(CASE WHEN COALESCE((m.value = 0), FALSE) THEN 1 ELSE 0 END),
                SUM(CASE WHEN NOT COALESCE((m.value = 0), FALSE) AND NOT COALESCE((m.value = 1), FALSE)
                          AND ln.phrase_id IS NULL THEN 1 ELSE 0 END),
                SUM(CASE WHEN COALESCE((m.value = 0), FALSE) AND NOT COALESCE((m.value = 1), FALSE)
                          AND ln.phrase_id IS NULL THEN 1 ELSE 0 END)""";
        String marks = MARK_JOIN + """

                LEFT JOIN (SELECT DISTINCT j.phrase_id FROM user_daily_quests q
                           JOIN JSON_TABLE(q.counted_phrase_ids, '$[*]' COLUMNS (phrase_id BIGINT PATH '$')) j
                           WHERE q.user_id = ? AND q.code = 'LEARN_NEW') ln ON ln.phrase_id = ph.id""";
        Map<QuestGroup, GroupStat> stats = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.code, t.name, %s
                FROM catalog_items t
                JOIN content_links l ON l.topic_id = t.id
                JOIN phrases ph ON ph.id = l.phrase_id AND ph.deleted_at IS NULL
                %s
                WHERE t.scope = 'LEARNING_TOPIC'
                GROUP BY t.id, t.code, t.name
                ORDER BY t.code""".formatted(counts, marks),
                (ResultSet rs) -> {
                    QuestGroup group = new QuestGroup(QuestGroup.TOPIC, rs.getString(1));
                    stats.put(group, groupStat(group, rs));
                }, userId, userId);
        jdbc.query("""
                SELECT c.id, c.name_vi, %s
                FROM place_categories c
                JOIN phrases ph ON ph.category_id = c.id AND ph.deleted_at IS NULL
                %s
                GROUP BY c.id, c.name_vi
                ORDER BY c.id""".formatted(counts, marks),
                (ResultSet rs) -> {
                    QuestGroup group = new QuestGroup(QuestGroup.CATEGORY, rs.getString(1));
                    stats.put(group, groupStat(group, rs));
                }, userId, userId);
        return stats;
    }

    /**
     * The entries of every "Luyện tập" group holding at least one (learning topics and place categories), the same for
     * every Member: what the interests shown with GET today need, without the Member's marks.
     */
    Map<QuestGroup, Integer> groupEntries() {
        Map<QuestGroup, Integer> entries = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.code, COUNT(*) FROM content_links l
                JOIN catalog_items t ON t.id = l.topic_id AND t.scope = 'LEARNING_TOPIC'
                JOIN phrases ph ON ph.id = l.phrase_id AND ph.deleted_at IS NULL
                GROUP BY t.id, t.code
                ORDER BY t.code""",
                (ResultSet rs) -> {
                    entries.put(new QuestGroup(QuestGroup.TOPIC, rs.getString(1)), rs.getInt(2));
                });
        jdbc.query("""
                SELECT ph.category_id, COUNT(*) FROM phrases ph WHERE ph.deleted_at IS NULL
                GROUP BY ph.category_id""",
                (ResultSet rs) -> {
                    entries.put(new QuestGroup(QuestGroup.CATEGORY, rs.getString(1)), rs.getInt(2));
                });
        return entries;
    }

    private static GroupStat groupStat(QuestGroup group, ResultSet rs) throws SQLException {
        return new GroupStat(group, rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6));
    }

    /** Entries the Member keeps as "Chưa thuộc" (status "learning" of "Luyện tập"). */
    int learningCount(long userId) {
        return count("SELECT COUNT(*) FROM phrases ph " + MARK_JOIN
                + " WHERE ph.deleted_at IS NULL AND COALESCE((m.value = 0), FALSE)", userId);
    }

    /** Entries without any answer: no CARD row or its value NULL (status "new", "Chưa luyện", of "Luyện tập"). */
    int unansweredCount(long userId) {
        return count("SELECT COUNT(*) FROM phrases ph " + MARK_JOIN
                + " WHERE ph.deleted_at IS NULL AND NOT COALESCE((m.value = 0), FALSE)"
                + " AND NOT COALESCE((m.value = 1), FALSE)", userId);
    }

    /**
     * Every entry of the library (not deleted, both kinds) with its "Luyện tập" groups (place category, learning
     * topics) and the Member's mark, in id order: what the day's deck and phrases to listen to are chosen from
     * ({@link QuestDeck}). Two reads of the whole library, once when a day is made (100–200 Members, a library of a few
     * hundred entries).
     */
    List<QuestDeck.Entry> libraryEntries(long userId) {
        Map<Long, Set<QuestGroup>> topics = new HashMap<>();
        jdbc.query("""
                SELECT l.phrase_id, t.code FROM content_links l
                JOIN catalog_items t ON t.id = l.topic_id AND t.scope = 'LEARNING_TOPIC'
                JOIN phrases ph ON ph.id = l.phrase_id AND ph.deleted_at IS NULL""",
                (ResultSet rs) -> {
                    topics.computeIfAbsent(rs.getLong(1), k -> new LinkedHashSet<>())
                            .add(new QuestGroup(QuestGroup.TOPIC, rs.getString(2)));
                });
        return jdbc.query("""
                SELECT ph.id, ph.kind, ph.category_id, COALESCE((m.value = 1), FALSE), COALESCE((m.value = 0), FALSE)
                FROM phrases ph
                %s
                WHERE ph.deleted_at IS NULL
                ORDER BY ph.id""".formatted(MARK_JOIN),
                (rs, i) -> {
                    long id = rs.getLong(1);
                    Set<QuestGroup> groups = new LinkedHashSet<>();
                    String category = rs.getString(3);
                    if (category != null) {
                        groups.add(new QuestGroup(QuestGroup.CATEGORY, category));
                    }
                    groups.addAll(topics.getOrDefault(id, Set.of()));
                    QuestDeck.Mark mark = rs.getBoolean(4) ? QuestDeck.Mark.LEARNED
                            : rs.getBoolean(5) ? QuestDeck.Mark.LEARNING : QuestDeck.Mark.NEW;
                    return new QuestDeck.Entry(id, "PHRASE".equals(rs.getString(2)), Set.copyOf(groups), mark);
                }, userId);
    }

    /** Learning topics holding at least one entry, with their counts for this Member. */
    List<TopicStat> topicStats(long userId) {
        return jdbc.query("""
                SELECT t.code, t.name, COUNT(ph.id), SUM(CASE WHEN COALESCE((m.value = 1), FALSE) THEN 0 ELSE 1 END)
                FROM catalog_items t
                JOIN content_links l ON l.topic_id = t.id
                JOIN phrases ph ON ph.id = l.phrase_id AND ph.deleted_at IS NULL
                %s
                WHERE t.scope = 'LEARNING_TOPIC'
                GROUP BY t.id, t.code, t.name
                ORDER BY t.code""".formatted(MARK_JOIN),
                (rs, i) -> new TopicStat(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4)), userId);
    }

    // ---------------------------------------------------------------- counting

    /** When the Member's previous flash card answer was given (null for none): the latest of every entry. */
    Instant lastAnswerAt(long userId) {
        Timestamp at = jdbc.queryForObject(
                "SELECT MAX(answered_at) FROM interactions WHERE user_id = ? AND kind = 'CARD'", Timestamp.class, userId);
        return at == null ? null : at.toInstant();
    }

    /**
     * Keeps the time of this answer on the entry's CARD row (made without a mark when missing; the mark itself is
     * written by "Nhật ngữ" right after). Only the latest time of each entry is kept: an earlier time never replaces
     * a later one.
     */
    void logAnswer(long userId, long phraseId, Instant at) {
        Timestamp ts = Timestamp.from(at);
        jdbc.update("""
                INSERT INTO interactions (user_id, phrase_id, kind, answered_at) VALUES (?, ?, 'CARD', ?)
                ON DUPLICATE KEY UPDATE answered_at = GREATEST(COALESCE(answered_at, ?), ?)""",
                userId, phraseId, ts, ts, ts);
    }

    /** Whether this entry ever counted for a quest of this code of the Member, on any day. */
    boolean everCounted(long userId, String code, long phraseId) {
        return count("""
                SELECT COUNT(*) FROM user_daily_quests q
                WHERE q.user_id = ? AND q.code = ? AND ? MEMBER OF (q.counted_phrase_ids)""", userId, code, phraseId) > 0;
    }

    boolean inTopic(long phraseId, String topicId) {
        return count("""
                SELECT COUNT(*) FROM content_links l
                JOIN catalog_items t ON t.id = l.topic_id AND t.scope = 'LEARNING_TOPIC'
                WHERE l.phrase_id = ? AND t.code = ?""", phraseId, topicId) > 0;
    }

    /** Whether the entry belongs to the group: linked to the learning topic, or of the place category. */
    boolean inGroup(long phraseId, QuestGroup group) {
        return group.isTopic() ? inTopic(phraseId, group.id())
                : count("SELECT COUNT(*) FROM phrases WHERE id = ? AND category_id = ?", phraseId, group.id()) > 0;
    }

    /** Whether the entry is in the library now: it exists and is not deleted. */
    boolean inLibrary(long phraseId) {
        return count("SELECT COUNT(*) FROM phrases WHERE id = ? AND deleted_at IS NULL", phraseId) > 0;
    }

    /** The entries counted for a quest so far (each once): its {@code counted_phrase_ids}, empty while NULL. */
    Set<Long> countedItems(long questId) {
        List<String> lists = jdbc.queryForList(
                "SELECT counted_phrase_ids FROM user_daily_quests WHERE id = ?", String.class, questId);
        String list = lists.isEmpty() ? null : lists.get(0);
        if (list == null || list.isBlank()) {
            return new HashSet<>();
        }
        try {
            return new HashSet<>(json.readValue(list, PHRASE_IDS));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable counted_phrase_ids of quest " + questId, e);
        }
    }

    /**
     * Counts the entry for the quest: appends its id to {@code counted_phrase_ids} unless it is there already; false
     * when it was counted already (each entry once per quest). The id is bound as a number, so the list keeps JSON
     * integers ({@code ck_udq_counted_ids} refuses anything else). Callers hold the Member's users row lock, so two
     * appends to one quest never race.
     */
    boolean countItem(long questId, long phraseId) {
        return jdbc.update("""
                UPDATE user_daily_quests
                SET counted_phrase_ids = JSON_ARRAY_APPEND(COALESCE(counted_phrase_ids, JSON_ARRAY()), '$', ?)
                WHERE id = ? AND NOT (? MEMBER OF (COALESCE(counted_phrase_ids, JSON_ARRAY())))""",
                phraseId, questId, phraseId) == 1;
    }

    /** One more step, never above the target; the progress after it. */
    int addProgress(long questId) {
        jdbc.update("UPDATE user_daily_quests SET progress = progress + 1 WHERE id = ? AND progress < target", questId);
        Integer progress = jdbc.queryForObject("SELECT progress FROM user_daily_quests WHERE id = ?", Integer.class,
                questId);
        return progress == null ? 0 : progress;
    }

    /** Completes the quest with the rank points it paid (0 when the monthly cap left nothing). */
    void complete(long questId, int points, Instant at) {
        jdbc.update("UPDATE user_daily_quests SET points = ?, completed_at = ? WHERE id = ? AND completed_at IS NULL",
                points, Timestamp.from(at), questId);
    }

    // ---------------------------------------------------------------- days done, streak, bonus

    /** The days done between two Japan dates (both included). */
    List<DoneDay> doneDays(long userId, LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT id, quest_date, COALESCE(streak, 1) FROM user_quest_days
                WHERE user_id = ? AND quest_date BETWEEN ? AND ? AND all_done_at IS NOT NULL""",
                (rs, i) -> new DoneDay(rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getInt(3)),
                userId, Date.valueOf(from), Date.valueOf(to));
    }

    int bestStreak(long userId) {
        return count("SELECT COALESCE(MAX(streak), 0) FROM user_quest_days WHERE user_id = ? AND all_done_at IS NOT NULL",
                userId);
    }

    /** Marks the day done with its streak (a row already there keeps what it holds); the row as kept. */
    DoneDay markDayDone(long userId, LocalDate day, int streak, Instant at) {
        jdbc.update("""
                INSERT INTO user_quest_days (user_id, quest_date, all_done_at, streak, created_at) VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE all_done_at = COALESCE(all_done_at, VALUES(all_done_at)),
                                        streak = COALESCE(streak, VALUES(streak))""",
                userId, Date.valueOf(day), Timestamp.from(at), streak, Timestamp.from(at));
        return jdbc.queryForObject("""
                SELECT id, quest_date, COALESCE(streak, 1) FROM user_quest_days WHERE user_id = ? AND quest_date = ?""",
                (rs, i) -> new DoneDay(rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getInt(3)),
                userId, Date.valueOf(day));
    }

    /** A phrase as the quest shows it, even when it was deleted later that day. */
    Optional<PhraseRef> phrase(long phraseId) {
        return jdbc.query("SELECT id, japanese, romaji, meaning_vi FROM phrases WHERE id = ?",
                (rs, i) -> new PhraseRef(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                phraseId).stream().findFirst();
    }

    /**
     * The entries among these ids that are still in the library (deleted ones left out: they cannot be counted any
     * more), as a quest's list of entries shows them, by id.
     */
    Map<Long, PhraseRef> libraryPhrases(Collection<Long> ids) {
        Map<Long, PhraseRef> found = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        String sql = "SELECT id, japanese, romaji, meaning_vi FROM phrases WHERE deleted_at IS NULL AND id IN ("
                + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")";
        jdbc.query(sql, (ResultSet rs) -> {
            found.put(rs.getLong(1), new PhraseRef(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
        }, ids.toArray());
        return found;
    }

    // ---------------------------------------------------------------- helpers

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private Map<String, Object> params(String text) {
        if (text == null || text.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(text, PARAMS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable quest params: " + text, e);
        }
    }

    private String toJson(Map<String, Object> params) {
        try {
            return json.writeValueAsString(params == null ? Map.of() : params);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Quest params cannot be written", e);
        }
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
