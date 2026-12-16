package com.sep490.vsa.feature.work.calc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * "Ca mẫu định kỳ" (Phase 2): the shifts some templates make in a date range. Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests; signature fixed): for every active template and every date d in
 * [from, to] whose weekday is in its mask: start = d at template.start, end = start + durationMinutes (so an end ≤ start
 * lands on d + 1), same break and night break. Inactive templates make nothing. Sorted by start, then templateId.
 * from &gt; to → empty.
 */
public final class TemplateExpander {

    private static final Comparator<TemplateOccurrence> ORDER = Comparator.comparing(TemplateOccurrence::start)
            .thenComparingLong(TemplateOccurrence::templateId);

    private TemplateExpander() {
    }

    /** The occurrences of the active templates on the dates of [from, to], by start then template id. */
    public static List<TemplateOccurrence> expand(List<ShiftTemplate> templates, LocalDate from, LocalDate to) {
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        List<TemplateOccurrence> out = new ArrayList<>();
        if (from.isAfter(to)) {
            return out;
        }
        for (ShiftTemplate template : templates) {
            if (!template.active()) {
                continue;
            }
            int duration = template.durationMinutes();
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                if (!template.on(day.getDayOfWeek())) {
                    continue;
                }
                LocalDateTime start = day.atTime(template.start());
                out.add(new TemplateOccurrence(TemplateOccurrence.key(template.id(), day), template.id(),
                        template.placeId(), day, start, start.plusMinutes(duration), template.breakMinutes(),
                        template.nightBreakMinutes()));
            }
        }
        out.sort(ORDER);
        return out;
    }
}
