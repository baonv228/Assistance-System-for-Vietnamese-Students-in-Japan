package com.sep490.vsa.feature.work;

/**
 * JSON of the settings and the calendar link of "Sổ làm thêm" (contract §8). Times are Japan local strings
 * "yyyy-MM-ddTHH:mm" like the rest of the module.
 */
public final class WorkSettingsDtos {

    private WorkSettingsDtos() {
    }

    /** {@code GET|PUT /api/me/work/settings}. */
    public record Settings(boolean alertsEnabled, CalendarState calendar) {
    }

    /** Whether a private calendar link exists; the link itself is never shown again after it was made. */
    public record CalendarState(boolean enabled, String createdAt, String lastUsedAt) {
    }

    /** {@code POST /api/me/work/calendar-feed} (201): the new link, shown only in this answer. */
    public record FeedCreated(String url, String webcalUrl, String createdAt) {
    }

    /** {@code DELETE /api/me/work/calendar-feed}. */
    public record FeedOff(boolean enabled) {
    }
}
