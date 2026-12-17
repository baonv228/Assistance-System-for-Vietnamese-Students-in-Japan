package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkSettingsDtos.CalendarState;
import com.sep490.vsa.feature.work.WorkSettingsDtos.Settings;
import com.sep490.vsa.feature.work.WorkSettingsRepository.SettingsRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;

/**
 * "Cài đặt" of "Sổ làm thêm" (contract §8): reminders on the notification bell (BR-W23, D-24, on by default) and whether
 * a private calendar link exists (D-25). Reads lock nothing; a write locks the users row first, then the settings row
 * (the order of WorkAlertJob too).
 */
@Service
public class WorkSettingsService {

    static final String ALERTS_INVALID = "Hãy chọn bật hoặc tắt nhắc nhở.";

    private final MemberGuard guard;
    private final WorkSettingsRepository settings;

    public WorkSettingsService(MemberGuard guard, WorkSettingsRepository settings) {
        this.guard = guard;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Settings get(AppUserPrincipal me) {
        long userId = guard.member(me);
        return view(settings.findOrDefaults(userId));
    }

    /** {@code {alertsEnabled: true|false}} (a JSON boolean); upserts the row. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Settings update(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        JsonNode value = body == null ? null : body.get("alertsEnabled");
        if (value == null || !value.isBoolean()) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("alertsEnabled", ALERTS_INVALID));
        }
        SettingsRow current = settings.lock(userId).orElse(null);
        if (current == null || current.alertsEnabled() != value.asBoolean()) {
            settings.saveAlertsEnabled(userId, value.asBoolean());
        }
        return view(settings.findOrDefaults(userId));
    }

    static Settings view(SettingsRow row) {
        return new Settings(row.alertsEnabled(), new CalendarState(row.calendarEnabled(),
                row.calendarEnabled() ? japan(row.calendarCreatedAt()) : null,
                row.calendarEnabled() ? japan(row.calendarUsedAt()) : null));
    }

    /** "yyyy-MM-ddTHH:mm", Japan time; null for null. */
    static String japan(Instant instant) {
        return instant == null ? null : WorkTime.format(WorkTime.japan(instant));
    }
}
