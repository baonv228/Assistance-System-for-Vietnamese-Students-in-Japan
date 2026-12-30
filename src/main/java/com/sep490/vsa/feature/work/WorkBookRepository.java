package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * What the lists kept as JSON share (V48): the member's row of {@code work_books} (vacations, reminder marks) and the
 * numbers given to vacations and templates. A list is read and written whole, always under the member's users row lock
 * (MemberGuard.lockMember, WorkAlertJob), so two writers never lose each other's change; the database checks its shape
 * (JSON_SCHEMA_VALID).
 */
@Repository
class WorkBookRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    WorkBookRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The next number for a vacation or a template of the member, counted in {@code last_item_id}: one that was deleted
     * never gives its number to another. The row is made with the defaults when missing.
     */
    long nextItemId(long userId) {
        jdbc.update("""
                INSERT INTO work_books (user_id, last_item_id) VALUES (?, 1)
                ON DUPLICATE KEY UPDATE last_item_id = last_item_id + 1""", userId);
        return jdbc.queryForObject("SELECT last_item_id FROM work_books WHERE user_id = ?", Long.class, userId);
    }

    /** A stored list; empty for NULL. */
    static JsonNode items(String json) {
        if (json == null) {
            return MAPPER.createArrayNode();
        }
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A stored list of the part-time work book is not JSON", e);
        }
    }

    static ArrayNode newItems() {
        return MAPPER.createArrayNode();
    }

    /** What is stored: the list as text, or null when it holds nothing. */
    static String stored(ArrayNode items) {
        return items.isEmpty() ? null : items.toString();
    }

    /** A text of an item, null when the JSON says null. */
    static String textOrNull(JsonNode item, String field) {
        return item.path(field).isTextual() ? item.get(field).textValue() : null;
    }
}
