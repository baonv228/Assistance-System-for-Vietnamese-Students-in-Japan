package com.sep490.vsa.common.usage;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The daily counters of {@code usage_counters} (V40, block K6 of the database slimming), the only class with SQL on
 * that table. One row = one counter of one owner on one Japan day ({@code Asia/Tokyo}; callers pass the date):
 * <ul>
 *   <li><b>server rows</b> ({@code user_id} NULL, {@code owner_key} {@value #SERVER}): requests sent to an outside
 *       service, counter = the service name ({@code GEMINI_GENERATE}, {@code OSM_PHOTON_SEARCH}…), one upsert per
 *       request outside any transaction ({@link #countServer}); and how often each banned keyword refused or held a
 *       text ({@code KW_BLOCK_<id>}, {@code KW_HOLD_<id>}, many at once, {@link #addServer});</li>
 *   <li><b>member rows</b> ({@code owner_key} = {@code user_id}): {@value #POSTS}, {@value #PINS}, {@value #VIDEOS}
 *       (posts and reviews, pins, videos counted for the new-account limits), {@value #ASSISTANT_QUESTIONS},
 *       {@value #ASSISTANT_DOCUMENTS} (Trợ lý Senpai) and {@value #DAY}, the member's lock row of the day (amount
 *       always 0).</li>
 * </ul>
 * A missing counter reads as 0.
 *
 * <p><b>Lock rule.</b> Every member flow that limits a day (Write Post and its edits, place and event reviews, pins,
 * comments / answers / replies, chat messages, chat files, new chat keys) first locks the member's {@value #DAY} row
 * ({@link #lockDay}, or {@link #lockDayAndCounters}), at the point of its transaction where it locked its one daily
 * usage row before K6, and only then reads or changes its own counter rows. One member's flows therefore run one after
 * another; other members never wait (the locking statements are exact primary-key upserts and reads of rows that
 * exist, which take record locks only). The foreign key to {@code users} is checked on {@code idx_ucnt_user}, after
 * the primary key: a transaction that waits for a member's row holds no lock on the {@code users} row meanwhile, so
 * the holder can still add points to that row (the table before K6 checked the foreign key first, and two posts or
 * pins of one member sent together could deadlock).
 * <ul>
 *   <li>Trợ lý Senpai never takes {@value #DAY}: it locks the {@code users} row first, then only its own counters
 *       ({@link #lockOwnCounters}), then the conversation. A post holds {@value #DAY} and then needs the
 *       {@code users} row (foreign keys, points), so the assistant waiting for {@value #DAY} would deadlock.</li>
 *   <li>"Xóa tài khoản" (holding the {@code users} row) deletes only the assistant's counters
 *       ({@link #deleteMember} with those names, a range of {@code idx_ucnt_user}), never {@value #DAY} /
 *       {@value #POSTS} / {@value #PINS} / {@value #VIDEOS}, for the same reason.</li>
 * </ul>
 * Static methods on the caller's {@link JdbcTemplate}, so the repositories keep their constructors. Reads go through
 * {@code jdbc.query(sql, RowMapper, args)} (a list), never a result-set extractor, a map or a single object.
 */
public final class UsageCounters {

    /** The member's lock row of the day (amount always 0). */
    public static final String DAY = "DAY";
    /** New posts, questions and reviews (place and event) of the day. */
    public static final String POSTS = "POSTS";
    /** New pins of the day. */
    public static final String PINS = "PINS";
    /** Videos added to posts and reviews of the day. */
    public static final String VIDEOS = "VIDEOS";
    /** Questions asked to Trợ lý Senpai. */
    public static final String ASSISTANT_QUESTIONS = "ASSISTANT_QUESTIONS";
    /** Letters read by Trợ lý Senpai. */
    public static final String ASSISTANT_DOCUMENTS = "ASSISTANT_DOCUMENTS";
    /** owner_key of the server's rows (user_id NULL). */
    public static final long SERVER = 0;

    /** The counters that belong to a member (ck_ucnt_member_counter); every other name is a server counter. */
    private static final Set<String> MEMBER_COUNTERS =
            Set.of(DAY, POSTS, PINS, VIDEOS, ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS);

    private UsageCounters() {
    }

    /**
     * The member's {@value #DAY} row of {@code day} (made when missing), locked until the transaction ends. The
     * upsert takes the row lock directly (no shared lock to upgrade).
     */
    public static void lockDay(JdbcTemplate jdbc, long userId, LocalDate day) {
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter) VALUES (?, ?, ?, 'DAY')
                ON DUPLICATE KEY UPDATE amount = amount""", Date.valueOf(day), userId, userId);
    }

    /**
     * {@link #lockDay}, then the member's counters of the day made at 0 when missing (one upsert, in name order) and
     * read FOR UPDATE: a current read (the snapshot of a REPEATABLE READ transaction may be older) of rows that exist,
     * so record locks only.
     *
     * @return every counter asked for, 0 when it was missing
     */
    public static Map<String, Integer> lockDayAndCounters(JdbcTemplate jdbc, long userId, LocalDate day,
                                                          String... counters) {
        lockDay(jdbc, userId, day);
        return lockOwnCounters(jdbc, userId, day, counters);
    }

    /**
     * The member's counters of the day made at 0 when missing and read FOR UPDATE, without the {@value #DAY} row:
     * Trợ lý Senpai, whose member lock is the {@code users} row (see the class comment).
     */
    public static Map<String, Integer> lockOwnCounters(JdbcTemplate jdbc, long userId, LocalDate day,
                                                       String... counters) {
        List<String> names = memberCounters(counters);
        List<Object> args = new ArrayList<>();
        for (String name : names) {
            args.addAll(List.of(Date.valueOf(day), userId, userId, name));
        }
        jdbc.update("INSERT INTO usage_counters (usage_date, owner_key, user_id, counter) VALUES "
                + String.join(", ", Collections.nCopies(names.size(), "(?, ?, ?, ?)"))
                + " ON DUPLICATE KEY UPDATE amount = amount", args.toArray());
        return select(jdbc, userId, day, names, " FOR UPDATE");
    }

    /** The member's counters of the day without locking (compose forms, Tôi, the assistant's limits). */
    public static Map<String, Integer> read(JdbcTemplate jdbc, long userId, LocalDate day, String... counters) {
        return select(jdbc, userId, day, memberCounters(counters), "");
    }

    /**
     * Adds {@code delta} to a member counter of the day, made when missing; never below 0; a delta of 0 does nothing.
     * Called after {@link #lockDayAndCounters} in the same transaction.
     */
    public static void add(JdbcTemplate jdbc, long userId, LocalDate day, String counter, int delta) {
        memberCounters(counter);
        if (delta == 0) {
            return;
        }
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
                VALUES (?, ?, ?, ?, GREATEST(?, 0))
                ON DUPLICATE KEY UPDATE amount = GREATEST(amount + ?, 0)""",
                Date.valueOf(day), userId, userId, counter, delta, delta);
    }

    /**
     * Changes a member counter of the day that exists (the assistant's +1 after {@link #lockOwnCounters}, and its
     * give-back); never below 0; a missing row stays missing.
     */
    public static void adjust(JdbcTemplate jdbc, long userId, LocalDate day, String counter, int delta) {
        memberCounters(counter);
        jdbc.update("""
                UPDATE usage_counters SET amount = GREATEST(amount + ?, 0)
                WHERE usage_date = ? AND owner_key = ? AND counter = ?""", delta, Date.valueOf(day), userId, counter);
    }

    /** +1 to a server counter of the day (one upsert). */
    public static void countServer(JdbcTemplate jdbc, LocalDate day, String counter) {
        serverCounter(counter);
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES (?, 0, NULL, ?, 1)
                ON DUPLICATE KEY UPDATE amount = amount + 1""", Date.valueOf(day), counter);
    }

    /** What {@link #addServer} adds to one server counter of one day. */
    public record ServerAmount(LocalDate day, String counter, long amount) {
    }

    /**
     * Adds to many server counters with one upsert (rows made when missing): all of them or, when it fails, none. An
     * amount stops at the largest INT. Give the rows in key order (day, counter), so that two servers writing the same
     * ones wait for each other instead of deadlocking.
     */
    public static void addServer(JdbcTemplate jdbc, List<ServerAmount> amounts) {
        if (amounts.isEmpty()) {
            return;
        }
        List<Object> args = new ArrayList<>();
        for (ServerAmount row : amounts) {
            serverCounter(row.counter());
            args.addAll(List.of(Date.valueOf(row.day()), row.counter(), Math.min(row.amount(), Integer.MAX_VALUE)));
        }
        jdbc.update("INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES "
                + String.join(", ", Collections.nCopies(amounts.size(), "(?, 0, NULL, ?, ?)"))
                + " ON DUPLICATE KEY UPDATE amount = LEAST(amount + VALUES(amount), " + Integer.MAX_VALUE + ")",
                args.toArray());
    }

    /** The server counters whose name begins with {@code prefix}, each summed from {@code from} on, by name. */
    public static Map<String, Long> serverTotalsSince(JdbcTemplate jdbc, LocalDate from, String prefix) {
        Map<String, Long> totals = new TreeMap<>();
        jdbc.query("""
                SELECT counter, SUM(amount) FROM usage_counters
                WHERE usage_date >= ? AND owner_key = 0 AND counter LIKE ? GROUP BY counter""",
                (rs, i) -> Map.entry(rs.getString(1), rs.getLong(2)), Date.valueOf(from), startingWith(prefix))
                .forEach(row -> totals.put(row.getKey(), row.getValue()));
        return totals;
    }

    /** Deletes the server counters whose name begins with {@code prefix} older than {@code before}. */
    public static int deleteServerBefore(JdbcTemplate jdbc, LocalDate before, String prefix) {
        return jdbc.update("DELETE FROM usage_counters WHERE usage_date < ? AND owner_key = 0 AND counter LIKE ?",
                Date.valueOf(before), startingWith(prefix));
    }

    /** A server counter of the day, 0 when missing (the Admin's quota bars). */
    public static double serverAmount(JdbcTemplate jdbc, LocalDate day, String counter) {
        serverCounter(counter);
        List<Double> rows = jdbc.query(
                "SELECT amount FROM usage_counters WHERE usage_date = ? AND owner_key = 0 AND counter = ?",
                (rs, i) -> rs.getDouble(1), Date.valueOf(day), counter);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    /** Every server counter summed over all days, by name (the assistant's evaluation runs). */
    public static Map<String, Long> serverTotals(JdbcTemplate jdbc) {
        Map<String, Long> totals = new TreeMap<>();
        jdbc.query("SELECT counter, SUM(amount) FROM usage_counters WHERE owner_key = 0 GROUP BY counter",
                (rs, i) -> {
                    BigDecimal sum = rs.getBigDecimal(2);
                    return Map.entry(rs.getString(1), sum == null ? 0L : sum.longValue());
                }).forEach(row -> totals.put(row.getKey(), row.getValue()));
        return totals;
    }

    /**
     * Deletes the member counters of these names older than {@code before}, of every member (AssistantCleanup, in a
     * READ COMMITTED transaction).
     */
    public static int deleteBefore(JdbcTemplate jdbc, LocalDate before, String... counters) {
        List<String> names = memberCounters(counters);
        List<Object> args = new ArrayList<>();
        args.add(Date.valueOf(before));
        args.addAll(names);
        return jdbc.update("DELETE FROM usage_counters WHERE usage_date < ? AND counter IN ("
                + placeholders(names.size()) + ")", args.toArray());
    }

    /** Deletes one member's counters of these names, every day ("Xóa tài khoản"; a range of idx_ucnt_user). */
    public static int deleteMember(JdbcTemplate jdbc, long userId, String... counters) {
        List<String> names = memberCounters(counters);
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.addAll(names);
        return jdbc.update("DELETE FROM usage_counters WHERE user_id = ? AND counter IN ("
                + placeholders(names.size()) + ")", args.toArray());
    }

    /** Whether this database has run V40 (code that must still work on an older one asks first). */
    public static boolean tableExists(JdbcTemplate jdbc) {
        return !jdbc.queryForList("""
                SELECT 1 FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'usage_counters'""", Integer.class).isEmpty();
    }

    // ---------------------------------------------------------------- internals

    private static Map<String, Integer> select(JdbcTemplate jdbc, long userId, LocalDate day, List<String> names,
                                               String forUpdate) {
        List<Object> args = new ArrayList<>();
        args.add(Date.valueOf(day));
        args.add(userId);
        args.addAll(names);
        Map<String, Integer> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        jdbc.query("SELECT counter, amount FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter IN ("
                        + placeholders(names.size()) + ")" + forUpdate,
                (rs, i) -> Map.entry(rs.getString(1), rs.getInt(2)), args.toArray())
                .forEach(row -> found.put(row.getKey(), row.getValue()));
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String name : names) {
            result.put(name, found.getOrDefault(name, 0));
        }
        return result;
    }

    /**
     * The names sorted (every multi-row statement then takes its locks in index order), each a member counter, none
     * twice, at least one.
     */
    private static List<String> memberCounters(String... counters) {
        if (counters.length == 0) {
            throw new IllegalArgumentException("No counter named");
        }
        Set<String> names = new TreeSet<>();
        for (String counter : counters) {
            if (!MEMBER_COUNTERS.contains(counter)) {
                throw new IllegalArgumentException("Not a member counter: " + counter);
            }
            if (!names.add(counter)) {
                throw new IllegalArgumentException("Counter named twice: " + counter);
            }
        }
        return List.copyOf(names);
    }

    private static void serverCounter(String counter) {
        if (counter == null || counter.isEmpty() || counter.length() > 40
                || MEMBER_COUNTERS.stream().anyMatch(counter::equalsIgnoreCase)) {
            throw new IllegalArgumentException("Not a server counter: " + counter);
        }
    }

    /** The LIKE pattern of the server counters beginning with this text ("_" and "%" stand for themselves). */
    private static String startingWith(String prefix) {
        serverCounter(prefix);
        return prefix.replace("\\", "\\\\").replace("_", "\\_").replace("%", "\\%") + "%";
    }

    private static String placeholders(int n) {
        return String.join(", ", Collections.nCopies(n, "?"));
    }
}
