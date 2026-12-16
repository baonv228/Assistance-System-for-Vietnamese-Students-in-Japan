package com.sep490.vsa.feature.work.calc;

import java.time.Instant;

/**
 * One VEVENT of an iCalendar file (Phase 3, "Lịch cá nhân"). FINAL.
 *
 * @param uid         stable id, e.g. "work-shift-501@senpaioi.com"
 * @param summary     one line, e.g. "Làm thêm · Lawson"
 * @param description may hold line breaks, or null
 * @param cancelled   STATUS:CANCELLED instead of CONFIRMED (calendars drop it)
 * @param sequence    SEQUENCE, grows when the shift changes (e.g. seconds of updated_at / 60)
 */
public record IcsEvent(String uid, Instant start, Instant end, String summary, String description, boolean cancelled,
                       long sequence) {
}
