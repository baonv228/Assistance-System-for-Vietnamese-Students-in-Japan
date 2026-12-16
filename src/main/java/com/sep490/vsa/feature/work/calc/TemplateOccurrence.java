package com.sep490.vsa.feature.work.calc;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** One shift a template makes on one date. {@code key} = "{templateId}:{yyyy-MM-dd}". FINAL. */
public record TemplateOccurrence(String key, long templateId, long placeId, LocalDate date, LocalDateTime start,
                                 LocalDateTime end, int breakMinutes, Integer nightBreakMinutes) {

    public static String key(long templateId, LocalDate date) {
        return templateId + ":" + date;
    }
}
