package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Under-warning hunt (QA): random schedules (fixed seed) saved through the API, recounted here without the module's
 * code. For every 7 consecutive dates the minutes are summed twice, split at midnight (break shared in proportion,
 * largest remainder, ties to the earlier date, contract §5) and all on the start date, counting term dates only; for a
 * long-vacation date its own minutes. The server must never report a lower level than this recount.
 */
class QaUnderWarningFlowTest extends QaSupport {

    private record Planned(LocalDateTime start, LocalDateTime end, int breakMinutes) {
    }

    private static final int[] BREAKS = {0, 0, 0, 15, 30, 45, 60, 7, 13, 59};

    @Test
    void randomSchedulesNeverWarnLessThanAPlainRecount() throws Exception {
        Random random = new Random(20261215L);
        List<String> lower = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        int[] seen = new int[SEVERITIES.size()];
        int nightsWithBreak = 0;
        for (int round = 0; round < 12; round++) {
            double idle = 0.2 + 0.05 * round;                 // later rounds are lighter: WARNING and REACHED zones
            setJapanTime(TODAY, LocalTime.NOON);
            long me = member();
            long place = place(me, "Quán " + round);
            int warn = overview(me, null).get("warnMinutes").asInt();
            LocalDate first = LocalDate.of(2026, 12, 21);
            LocalDate last = first.plusDays(20);

            Set<LocalDate> vacation = new HashSet<>();
            if (round % 2 == 1) {
                LocalDate start = first.plusDays(random.nextInt(14));
                LocalDate end = start.plusDays(1 + random.nextInt(8));
                vacation(me, "Nghỉ " + round, start, end);
                for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                    vacation.add(d);
                }
            }

            List<Planned> shifts = new ArrayList<>();
            LocalDateTime lastEnd = null;
            for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                double roll = random.nextDouble();
                int count = roll < idle ? 0 : roll < 0.85 ? 1 : 2;
                for (int k = 0; k < count; k++) {
                    LocalDateTime start = d.atTime(5 + random.nextInt(18), random.nextInt(4) * 15);
                    if (lastEnd != null && start.isBefore(lastEnd)) {
                        start = lastEnd.plusMinutes(random.nextInt(3) * 30);
                    }
                    if (start.toLocalDate().isAfter(last)) {
                        continue;
                    }
                    int duration = 60 + random.nextInt(37) * 15;
                    int brk = BREAKS[random.nextInt(BREAKS.length)];
                    if (brk >= duration) {
                        brk = 0;
                    }
                    LocalDateTime end = start.plusMinutes(duration);
                    saveShift(me, place, start, end, brk);
                    shifts.add(new Planned(start, end, brk));
                    if (brk > 0 && end.toLocalDate().isAfter(start.toLocalDate())
                            && end.toLocalTime().isAfter(LocalTime.MIDNIGHT)) {
                        nightsWithBreak++;
                    }
                    lastEnd = end;
                }
            }

            TreeMap<LocalDate, Integer> split = new TreeMap<>();
            TreeMap<LocalDate, Integer> onStart = new TreeMap<>();
            for (Planned s : shifts) {
                split(s, split);
                int worked = (int) Duration.between(s.start(), s.end()).toMinutes() - s.breakMinutes();
                onStart.merge(s.start().toLocalDate(), worked, Integer::sum);
            }

            int worst = 0;
            for (LocalDate e = first; !e.isAfter(last.plusDays(7)); e = e.plusDays(1)) {
                String expected;
                int naive;
                boolean onVacation = vacation.contains(e);
                if (onVacation) {
                    naive = Math.max(split.getOrDefault(e, 0), onStart.getOrDefault(e, 0));
                    expected = vacationLevel(naive);
                } else {
                    int splitTotal = 0;
                    int startTotal = 0;
                    for (LocalDate d = e.minusDays(6); !d.isAfter(e); d = d.plusDays(1)) {
                        if (!vacation.contains(d)) {
                            splitTotal += split.getOrDefault(d, 0);
                            startTotal += onStart.getOrDefault(d, 0);
                        }
                    }
                    naive = Math.max(splitTotal, startTotal);
                    expected = termLevel(naive, warn);
                }
                worst = Math.max(worst, rank(expected));
                seen[rank(expected)]++;
                setJapanTime(e, LocalTime.NOON);
                JsonNode current = overview(me, null).get("current");
                String where = "round " + round + " " + (onVacation ? "vacation date " : "window ending ") + e;
                assertThat(current.get("rule").asText()).as(where).isEqualTo(onVacation ? "VACATION_DAY" : "TERM_WEEK");
                if (rank(current.get("severity").asText()) < rank(expected)) {
                    lower.add(where + ": server " + current.get("severity").asText() + " "
                            + current.get("forecastMinutes").asInt() + " min, recount " + expected + " " + naive);
                }
                if (current.get("forecastMinutes").asInt() != naive) {
                    numbers.add(where + ": server " + current.get("forecastMinutes").asInt() + ", recount " + naive);
                }
            }
            // TERM windows ending on vacation dates are not shown as "current": the page status covers them
            for (LocalDate e : vacation) {
                int splitTotal = 0;
                int startTotal = 0;
                int termDates = 0;
                for (LocalDate d = e.minusDays(6); !d.isAfter(e); d = d.plusDays(1)) {
                    if (!vacation.contains(d)) {
                        termDates++;
                        splitTotal += split.getOrDefault(d, 0);
                        startTotal += onStart.getOrDefault(d, 0);
                    }
                }
                if (termDates > 0) {
                    worst = Math.max(worst, rank(termLevel(Math.max(splitTotal, startTotal), warn)));
                }
            }
            setJapanTime(TODAY, LocalTime.NOON);
            String status = overview(me, LocalDate.of(2026, 12, 21)).get("status").asText();
            if (rank(status) < worst) {
                lower.add("round " + round + ": page status " + status + ", recount " + SEVERITIES.get(worst));
            }
        }
        // the schedules reached every level and split breaks over midnight, so the comparison is not empty
        assertThat(seen[rank("WARNING")]).isPositive();
        assertThat(seen[rank("LIMIT_EXCEEDED")]).isPositive();
        assertThat(nightsWithBreak).isPositive();
        assertThat(lower).as("the server reported a lower level than the recount").isEmpty();
        assertThat(numbers).as("forecast minutes differ from the recount").isEmpty();
    }

    /** Minutes per Japan date of one shift, break shared in proportion (largest remainder, ties → earlier date). */
    private static void split(Planned s, TreeMap<LocalDate, Integer> into) {
        List<LocalDate> dates = new ArrayList<>();
        List<Integer> parts = new ArrayList<>();
        for (LocalDate d = s.start().toLocalDate(); d.atStartOfDay().isBefore(s.end()); d = d.plusDays(1)) {
            LocalDateTime from = s.start().isAfter(d.atStartOfDay()) ? s.start() : d.atStartOfDay();
            LocalDateTime to = s.end().isBefore(d.plusDays(1).atStartOfDay()) ? s.end() : d.plusDays(1).atStartOfDay();
            int part = (int) Duration.between(from, to).toMinutes();
            if (part > 0) {
                dates.add(d);
                parts.add(part);
            }
        }
        int gross = parts.stream().mapToInt(Integer::intValue).sum();
        int[] share = new int[parts.size()];
        long[] rest = new long[parts.size()];
        int given = 0;
        for (int i = 0; i < parts.size(); i++) {
            long exact = (long) s.breakMinutes() * parts.get(i);
            share[i] = (int) (exact / gross);
            rest[i] = exact % gross;
            given += share[i];
        }
        for (int left = s.breakMinutes() - given; left > 0; left--) {
            int best = 0;
            for (int i = 1; i < parts.size(); i++) {
                if (rest[i] > rest[best]) {
                    best = i;
                }
            }
            share[best]++;
            rest[best] = -1;
        }
        for (int i = 0; i < parts.size(); i++) {
            into.merge(dates.get(i), parts.get(i) - share[i], Integer::sum);
        }
    }
}
