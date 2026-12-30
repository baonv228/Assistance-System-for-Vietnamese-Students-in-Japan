package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The long vacations of a member: the list {@code work_books.vacations} (V48; the table {@code work_vacations} before).
 * Dates are kept as "yyyy-MM-dd", so no time zone takes part. Writers hold the member's users row lock.
 */
@Repository
class WorkVacationRepository {

    /** One declared long vacation, dates inclusive. */
    record VacationRow(long id, String name, LocalDate startDate, LocalDate endDate, String note) {

        VacationCalendar.Period period() {
            return new VacationCalendar.Period(id, name, startDate, endDate);
        }

        /** True when it holds at least one date of [from, to]. */
        boolean meets(LocalDate from, LocalDate to) {
            return !startDate.isAfter(to) && !endDate.isBefore(from);
        }
    }

    private static final Comparator<VacationRow> BY_START =
            Comparator.comparing(VacationRow::startDate).thenComparingLong(VacationRow::id);

    private final JdbcTemplate jdbc;
    private final WorkBookRepository books;

    WorkVacationRepository(JdbcTemplate jdbc, WorkBookRepository books) {
        this.jdbc = jdbc;
        this.books = books;
    }

    List<VacationRow> list(long userId) {
        List<VacationRow> rows = new ArrayList<>();
        for (String json : jdbc.queryForList("SELECT vacations FROM work_books WHERE user_id = ?", String.class,
                userId)) {
            for (JsonNode item : WorkBookRepository.items(json)) {
                rows.add(new VacationRow(item.get("id").longValue(), item.get("name").textValue(),
                        LocalDate.parse(item.get("startDate").textValue()),
                        LocalDate.parse(item.get("endDate").textValue()),
                        WorkBookRepository.textOrNull(item, "note")));
            }
        }
        rows.sort(BY_START);
        return rows;
    }

    Optional<VacationRow> find(long userId, long id) {
        return list(userId).stream().filter(v -> v.id() == id).findFirst();
    }

    /** Vacations holding at least one date of [from, to]. */
    List<VacationRow> overlapping(long userId, LocalDate from, LocalDate to) {
        return list(userId).stream().filter(v -> v.meets(from, to)).toList();
    }

    /** The first vacation other than {@code excludeId} sharing a date with [from, to]. */
    Optional<VacationRow> firstOverlap(long userId, LocalDate from, LocalDate to, long excludeId) {
        return list(userId).stream().filter(v -> v.id() != excludeId && v.meets(from, to)).findFirst();
    }

    long insert(long userId, String name, LocalDate start, LocalDate end, String note) {
        long id = books.nextItemId(userId);
        List<VacationRow> rows = list(userId);
        rows.add(new VacationRow(id, name, start, end, note));
        save(userId, rows);
        return id;
    }

    void update(long userId, long id, String name, LocalDate start, LocalDate end, String note) {
        List<VacationRow> rows = list(userId);
        rows.replaceAll(v -> v.id() == id ? new VacationRow(id, name, start, end, note) : v);
        save(userId, rows);
    }

    void delete(long userId, long id) {
        List<VacationRow> rows = list(userId);
        rows.removeIf(v -> v.id() == id);
        save(userId, rows);
    }

    private void save(long userId, List<VacationRow> rows) {
        ArrayNode items = WorkBookRepository.newItems();
        rows.stream().sorted(BY_START).forEach(v -> items.addObject().put("id", v.id()).put("name", v.name())
                .put("startDate", v.startDate().toString()).put("endDate", v.endDate().toString())
                .put("note", v.note()));
        jdbc.update("UPDATE work_books SET vacations = ? WHERE user_id = ?", WorkBookRepository.stored(items), userId);
    }
}
