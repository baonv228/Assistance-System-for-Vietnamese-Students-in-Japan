package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.work.calc.ShiftTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * "Ca mẫu định kỳ": the list {@code work_places.templates} of the place each template belongs to (V48; the table
 * {@code work_shift_templates} before). A template keeps its id for good ({@code work_shifts.template_id} points at
 * it). Times of day are kept as "HH:mm". Writers hold the member's users row lock.
 */
@Repository
class WorkTemplateRepository {

    /** One template with what the page shows of its place. */
    record TemplateRow(long id, long placeId, String placeName, int colorIndex, boolean placeArchived, String name,
                       int weekdays, LocalTime start, LocalTime end, int breakMinutes, Integer nightBreakMinutes,
                       boolean active) {

        ShiftTemplate template() {
            return new ShiftTemplate(id, placeId, weekdays, start, end, breakMinutes, nightBreakMinutes, active);
        }
    }

    /** What the member sets on a template. */
    record TemplateFields(long placeId, String name, int weekdays, LocalTime start, LocalTime end, int breakMinutes,
                          Integer nightBreakMinutes, boolean active) {
    }

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcTemplate jdbc;
    private final WorkBookRepository books;

    WorkTemplateRepository(JdbcTemplate jdbc, WorkBookRepository books) {
        this.jdbc = jdbc;
        this.books = books;
    }

    /** The member's templates, newest first. */
    List<TemplateRow> list(long userId) {
        List<TemplateRow> rows = new ArrayList<>();
        RowCallbackHandler place = rs -> {
            for (JsonNode item : WorkBookRepository.items(rs.getString("templates"))) {
                JsonNode night = item.path("nightBreakMinutes");
                rows.add(new TemplateRow(item.get("id").longValue(), rs.getLong("id"), rs.getString("name"),
                        rs.getInt("color_index"), rs.getTimestamp("archived_at") != null,
                        WorkBookRepository.textOrNull(item, "name"), item.get("weekdays").intValue(),
                        LocalTime.parse(item.get("startTime").textValue()),
                        LocalTime.parse(item.get("endTime").textValue()), item.get("breakMinutes").intValue(),
                        night.isNumber() ? Integer.valueOf(night.intValue()) : null,
                        item.get("active").booleanValue()));
            }
        };
        jdbc.query("""
                SELECT id, name, color_index, archived_at, templates FROM work_places
                WHERE user_id = ? AND templates IS NOT NULL""", place, userId);
        rows.sort(Comparator.comparingLong(TemplateRow::id).reversed());
        return rows;
    }

    Optional<TemplateRow> find(long userId, long id) {
        return list(userId).stream().filter(t -> t.id() == id).findFirst();
    }

    int count(long userId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(JSON_LENGTH(templates)), 0) FROM work_places WHERE user_id = ?""", Integer.class,
                userId);
    }

    long insert(long userId, TemplateFields f, Instant now) {
        long id = books.nextItemId(userId);
        put(userId, id, f, now);
        return id;
    }

    /** Writes the template again, in the list of its new place when the place changed. */
    void update(long userId, long id, TemplateFields f, Instant now) {
        find(userId, id).filter(old -> old.placeId() != f.placeId())
                .ifPresent(old -> remove(userId, old.placeId(), id, now));
        put(userId, id, f, now);
    }

    /** Deletes the template; shifts made from it keep their {@code template_id}. */
    void delete(long userId, long id, Instant now) {
        find(userId, id).ifPresent(old -> remove(userId, old.placeId(), id, now));
    }

    /** Adds the template to the list of its place, or writes over the one with this id there (id order). */
    private void put(long userId, long id, TemplateFields f, Instant now) {
        List<JsonNode> items = itemsAt(userId, f.placeId());
        items.removeIf(item -> item.get("id").longValue() == id);
        ObjectNode added = WorkBookRepository.newItems().addObject().put("id", id).put("name", f.name())
                .put("weekdays", f.weekdays()).put("startTime", CLOCK.format(f.start()))
                .put("endTime", CLOCK.format(f.end())).put("breakMinutes", f.breakMinutes())
                .put("nightBreakMinutes", f.nightBreakMinutes()).put("active", f.active());
        items.add(added);
        save(userId, f.placeId(), items, now);
    }

    private void remove(long userId, long placeId, long id, Instant now) {
        List<JsonNode> items = itemsAt(userId, placeId);
        items.removeIf(item -> item.get("id").longValue() == id);
        save(userId, placeId, items, now);
    }

    private List<JsonNode> itemsAt(long userId, long placeId) {
        List<JsonNode> items = new ArrayList<>();
        for (String json : jdbc.queryForList("SELECT templates FROM work_places WHERE id = ? AND user_id = ?",
                String.class, placeId, userId)) {
            WorkBookRepository.items(json).forEach(items::add);
        }
        return items;
    }

    private void save(long userId, long placeId, List<JsonNode> items, Instant now) {
        ArrayNode all = WorkBookRepository.newItems();
        items.stream().sorted(Comparator.comparingLong(item -> item.get("id").longValue())).forEach(all::add);
        jdbc.update("UPDATE work_places SET templates = ?, updated_at = ? WHERE id = ? AND user_id = ?",
                WorkBookRepository.stored(all), Timestamp.from(now), placeId, userId);
    }
}
