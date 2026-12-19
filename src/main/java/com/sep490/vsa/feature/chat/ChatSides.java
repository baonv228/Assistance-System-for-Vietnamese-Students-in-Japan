package com.sep490.vsa.feature.chat;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/**
 * Each member's side of a conversation (V44): the {@code low_*} columns of {@code chat_conversations} belong to
 * {@code user_low_id}, the {@code high_*} columns to {@code user_high_id} (state REQUEST / ACCEPTED / DECLINED, last
 * read, cleared, the notification spacing, updated). A conversation always has exactly these two members
 * ({@code ck_chat_pair}: low &lt; high), so a member is on exactly one side.
 * <p>
 * Templates write {@code {s}} for the member's side and {@code {o}} for the other one; they are replaced only with the
 * constants "low" / "high", never with input, and every value stays a {@code ?}. "The conversations of member X" are
 * one UNION ALL branch per side, so each branch can use its own index ({@code idx_chat_low_state},
 * {@code idx_chat_high_state}).
 */
public final class ChatSides {

    /** The two sides, low first. */
    public static final List<String> SIDES = List.of("low", "high");

    /** Every member's side of every conversation, without a condition (the e-mail digest, tests). */
    public static final String ALL = members(null);

    private ChatSides() {
    }

    /**
     * Derived table {@code me}, one row per member and conversation: {@code conversation_id}, {@code user_id},
     * {@code peer_id}, {@code state}, {@code last_read_id}, {@code cleared_id}, {@code notified_up_to_id},
     * {@code emailed_at}, {@code pushed_at}, {@code updated_at}. {@code where} is a condition on {@code c} (the
     * conversation row) with {@code {s}} / {@code {o}} and its {@code ?} marks, or null; its arguments are passed once
     * per side ({@link #twice}).
     */
    public static String members(String where) {
        return "(" + branch("low", "high", where) + " UNION ALL " + branch("high", "low", where) + ") me";
    }

    private static String branch(String s, String o, String where) {
        return ("SELECT c.id AS conversation_id, c.user_{s}_id AS user_id, c.user_{o}_id AS peer_id,"
                + " c.{s}_state AS state, c.{s}_last_read_id AS last_read_id, c.{s}_cleared_id AS cleared_id,"
                + " c.{s}_notified_up_to_id AS notified_up_to_id, c.{s}_emailed_at AS emailed_at,"
                + " c.{s}_pushed_at AS pushed_at, c.{s}_updated_at AS updated_at FROM chat_conversations c"
                + (where == null ? "" : " WHERE " + where))
                .replace("{s}", s).replace("{o}", o);
    }

    /** The arguments of a {@link #members} condition: the same list for the low branch, then for the high one. */
    public static Object[] twice(Object... args) {
        Object[] both = new Object[args.length * 2];
        System.arraycopy(args, 0, both, 0, args.length);
        System.arraycopy(args, 0, both, args.length, args.length);
        return both;
    }

    /**
     * Runs the UPDATE {@code template} once per side (low, then high) with the same arguments. Its WHERE must hold
     * {@code c.user_{s}_id = ?}, so only the member's side changes; the counts are not used.
     */
    public static void update(JdbcTemplate jdbc, String template, Object... args) {
        for (String s : SIDES) {
            jdbc.update(template.replace("{s}", s), args);
        }
    }
}
