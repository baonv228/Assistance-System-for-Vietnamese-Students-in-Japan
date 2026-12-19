package com.sep490.vsa.feature.phrase;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Optional;

/**
 * "Câu tiếng Nhật hôm nay": one phrase (kind PHRASE) for everyone on a Japan day, shown on the Home (guest and member)
 * and listened to by the quest PHRASE_OF_DAY. Computed when read, nothing stored: among the PHRASE entries that existed
 * at 00:00 of the day in Japan (created before it, not deleted before it), in id order, the one at the day number
 * modulo their count. Entries added during the day count from the next day; an entry deleted during the day stays the
 * day's phrase until the day ends (it is still answered), so the Home and the quest agree all day. When no PHRASE
 * existed at 00:00 (a library first filled that day), the entries not deleted now are used, the rule of before, which
 * may change during that day.
 * <p>
 * The 00:00 set is read with today's {@code kind}: a PHRASE ↔ VOCAB change of any entry that existed at 00:00 changes
 * the count or the order and can move the day's phrase (accepted, README of docs/database/rut-gon-50-bang, 5.3), and
 * so would a future "restore" of a soft-deleted entry (deleted_at set back to NULL). A PHRASE_OF_DAY quest keeps the
 * phrase it was made with ({@code params.phraseId}).
 * <p>
 * Plain reads, no lock and no write: it joins the caller's transaction (the read-only Home, quest generation under the
 * users row lock) or runs without one.
 */
@Service
public class PhraseOfDayService {

    public static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    /** The phrase of a day, with what the Home shows. {@code topicId}: one learning topic (null when none). */
    public record PhraseOfDay(long id, String japanese, String romaji, String meaningVi, String categoryId,
                              String categoryName, String categoryIcon, String topicId) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PhraseOfDayService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Today's Japan date by the application clock. */
    public LocalDate today() {
        return LocalDate.now(clock.withZone(JAPAN));
    }

    /** The phrase of today (Japan date); empty when the library holds no phrase. */
    public Optional<PhraseOfDay> phraseOfToday() {
        return find(today());
    }

    /** The phrase of a Japan day by the rule above; empty when the library holds no phrase. */
    public Optional<PhraseOfDay> phraseOf(LocalDate day) {
        return find(day);
    }

    private Optional<PhraseOfDay> find(LocalDate day) {
        Timestamp dayStart = Timestamp.from(day.atStartOfDay(JAPAN).toInstant());
        Long id = pick("ph.kind = 'PHRASE' AND ph.created_at < ? AND (ph.deleted_at IS NULL OR ph.deleted_at >= ?)",
                day, dayStart, dayStart);
        if (id == null) {
            id = pick("ph.kind = 'PHRASE' AND ph.deleted_at IS NULL", day);     // no PHRASE existed at 00:00
        }
        return id == null ? Optional.empty() : read(id);
    }

    /**
     * The entry at (day number modulo their count) of the phrases matching {@code where}, in id order, read in one
     * statement (MySQL 8 window functions), so the count and the order come from one snapshot. {@code toEpochDay()} is
     * positive for every date after 1970, so MySQL {@code MOD} equals {@code Math.floorMod}.
     */
    private Long pick(String where, LocalDate day, Object... args) {
        Object[] all = Arrays.copyOf(args, args.length + 1);
        all[args.length] = day.toEpochDay();
        return jdbc.query("""
                SELECT x.id FROM (
                  SELECT ph.id, ROW_NUMBER() OVER (ORDER BY ph.id) - 1 AS n, COUNT(*) OVER () AS total
                  FROM phrases ph WHERE %s) x
                WHERE x.n = MOD(?, x.total)""".formatted(where), (rs, i) -> rs.getLong(1), all)
                .stream().findFirst().orElse(null);
    }

    private Optional<PhraseOfDay> read(long phraseId) {
        return jdbc.query("""
                SELECT ph.id, ph.japanese, ph.romaji, ph.meaning_vi, c.id, c.name_vi, c.icon,
                       (SELECT MIN(t.code) FROM content_links l
                        JOIN catalog_items t ON t.id = l.topic_id AND t.scope = 'LEARNING_TOPIC'
                        WHERE l.phrase_id = ph.id)
                FROM phrases ph JOIN place_categories c ON c.id = ph.category_id
                WHERE ph.id = ?""",
                (rs, i) -> new PhraseOfDay(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)), phraseId)
                .stream().findFirst();
    }
}
