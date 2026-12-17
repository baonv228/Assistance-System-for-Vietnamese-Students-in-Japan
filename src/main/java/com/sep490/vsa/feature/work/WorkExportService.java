package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.WorkVacationRepository.VacationRow;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * "Xuất CSV" (FR-12): the member's shifts starting in [from, to] as a file the member keeps or shows to the school. Read only;
 * nothing about the export is stored or logged.
 */
@Service
public class WorkExportService {

    static final int MAX_DAYS = 400;
    static final String BAD_INCLUDE = "Lựa chọn không hợp lệ.";

    /** The file and its dates (for the file name). */
    public record Export(LocalDate from, LocalDate to, byte[] content) {

        public String fileName() {
            return "so-lam-them_" + WorkTime.format(from) + "_" + WorkTime.format(to) + ".csv";
        }
    }

    private final MemberGuard guard;
    private final WorkShiftRepository shifts;
    private final WorkVacationRepository vacations;
    private final Clock clock;

    public WorkExportService(MemberGuard guard, WorkShiftRepository shifts, WorkVacationRepository vacations,
                             Clock clock) {
        this.guard = guard;
        this.shifts = shifts;
        this.vacations = vacations;
        this.clock = clock;
    }

    /** {@code include}: COMPLETED (default) or ALL (PLANNED too, never CANCELLED); {@code note}: "true" adds notes. */
    @Transactional(readOnly = true)
    public Export export(AppUserPrincipal me, String fromText, String toText, String include, String note) {
        long userId = guard.member(me);
        LocalDate today = WorkTime.today(clock);
        String scope = include == null || include.isBlank() ? "COMPLETED" : include.strip().toUpperCase();
        Problems problems = new Problems();
        if (!scope.equals("COMPLETED") && !scope.equals("ALL")) {
            problems.add("include", BAD_INCLUDE);
        }
        problems.throwIfAny();
        WorkRange range = WorkRange.parse(fromText, toText, today.minusMonths(3), today, MAX_DAYS, today);
        boolean withNote = "true".equalsIgnoreCase(note == null ? null : note.strip());
        Instant now = clock.instant();

        VacationCalendar calendar = new VacationCalendar(vacations.overlapping(userId, range.from(), range.to())
                .stream().map(VacationRow::period).toList());
        List<WorkCsv.Row> rows = new ArrayList<>();
        for (ShiftRow row : shifts.startingIn(userId, WorkTime.startOf(range.from()),
                WorkTime.startOf(range.to().plusDays(1)), scope.equals("ALL"), false)) {
            String label = row.completed() ? WorkCsv.DONE : row.pending(now) ? WorkCsv.PENDING : WorkCsv.SCHEDULED;
            rows.add(new WorkCsv.Row(row.start(), row.end(), row.placeName(), row.countedBreak(),
                    ShiftMinutes.worked(row.start(), row.end(), row.countedBreak()), label,
                    calendar.contains(row.start().toLocalDate()), row.note()));
        }
        return new Export(range.from(), range.to(), WorkCsv.build(range.from(), range.to(), now, rows, withNote));
    }
}
