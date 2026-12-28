package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkCalendarRepository.CalendarShift;
import com.sep490.vsa.feature.work.calc.IcsEvent;
import com.sep490.vsa.feature.work.calc.IcsWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8, D-25): the member's shifts as an iCalendar file to download. A
 * shift becomes an event with its place's name and its break, never its note, wage or warnings. The private link for
 * calendar applications was removed (user decision 22/12/2026); its columns {@code work_member_settings.calendar_*}
 * (V33) stay, unread.
 */
@Service
public class WorkCalendarService {

    static final String CALENDAR_NAME = "Sổ làm thêm";
    static final String FILE_NAME = "so-lam-them.ics";
    /** Download without dates: today − 30 … today + 90; at most 400 dates (contract §8). */
    static final int DOWNLOAD_BACK_DAYS = 30;
    static final int DOWNLOAD_AHEAD_DAYS = 90;
    static final int DOWNLOAD_MAX_DAYS = 400;

    private final MemberGuard guard;
    private final WorkCalendarRepository shifts;
    private final Clock clock;

    public WorkCalendarService(MemberGuard guard, WorkCalendarRepository shifts, Clock clock) {
        this.guard = guard;
        this.shifts = shifts;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- download

    /** {@code GET /api/me/work/calendar.ics?from=&to=}: the file of the member's shifts in the range. */
    @Transactional(readOnly = true)
    public byte[] download(AppUserPrincipal me, String fromText, String toText) {
        long userId = guard.member(me);
        LocalDate today = WorkTime.today(clock);
        WorkRange range = WorkRange.parse(fromText, toText, today.minusDays(DOWNLOAD_BACK_DAYS),
                today.plusDays(DOWNLOAD_AHEAD_DAYS), DOWNLOAD_MAX_DAYS, today);
        return calendar(userId, range.from(), range.to());
    }

    // ---------------------------------------------------------------- the file

    private byte[] calendar(long userId, LocalDate from, LocalDate to) {
        Instant now = clock.instant();
        List<CalendarShift> rows = shifts.shifts(userId, WorkTime.startOf(from), WorkTime.startOf(to.plusDays(1)));
        return IcsWriter.write(CALENDAR_NAME, events(rows, now), now.truncatedTo(ChronoUnit.SECONDS))
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * One event per shift: UID {@code work-shift-{id}@senpaioi}, SUMMARY "Làm thêm · {place}", DESCRIPTION "Nghỉ {n}
     * phút" (+ "Chờ xác nhận" or "Đã làm") + "Từ Sổ làm thêm, Senpai ơi", SEQUENCE = minutes of {@code updated_at}
     * since 1970 (grows with every change).
     */
    static List<IcsEvent> events(List<CalendarShift> rows, Instant now) {
        List<IcsEvent> events = new ArrayList<>(rows.size());
        for (CalendarShift row : rows) {
            StringBuilder description = new StringBuilder("Nghỉ ").append(row.breakMinutes()).append(" phút");
            if (row.completed()) {
                description.append("\nĐã làm");
            } else if (row.pending(now)) {
                description.append("\nChờ xác nhận");
            }
            description.append("\nTừ Sổ làm thêm, Senpai ơi");
            events.add(new IcsEvent("work-shift-" + row.id() + "@senpaioi", row.start(), row.end(),
                    "Làm thêm · " + row.placeName(), description.toString(), false,
                    row.updatedAt().getEpochSecond() / 60));
        }
        return events;
    }
}
