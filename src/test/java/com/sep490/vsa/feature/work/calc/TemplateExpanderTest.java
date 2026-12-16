package com.sep490.vsa.feature.work.calc;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** "Ca mẫu định kỳ": the shifts templates make in a date range. */
class TemplateExpanderTest {

    /** Monday 14/12/2026. */
    private static final LocalDate MON = LocalDate.of(2026, 12, 14);

    private static ShiftTemplate template(long id, int mask, String start, String end, boolean active) {
        return new ShiftTemplate(id, 100 + id, mask, LocalTime.parse(start), LocalTime.parse(end), 30, null, active);
    }

    @Test
    void theMaskStartsWithMondayAtBitZero() {
        assertThat(ShiftTemplate.mask(Set.of(DayOfWeek.MONDAY))).isEqualTo(1);
        assertThat(ShiftTemplate.mask(Set.of(DayOfWeek.SUNDAY))).isEqualTo(64);
        assertThat(ShiftTemplate.mask(Set.of(DayOfWeek.values()))).isEqualTo(127);
        // Monday, Wednesday, Friday = bits 0, 2, 4
        int mwf = ShiftTemplate.mask(Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY));
        assertThat(mwf).isEqualTo(0b10101);
        List<TemplateOccurrence> week = TemplateExpander.expand(List.of(template(1, mwf, "18:00", "22:00", true)), MON,
                MON.plusDays(6));
        assertThat(week).extracting(TemplateOccurrence::date)
                .containsExactly(MON, MON.plusDays(2), MON.plusDays(4));
        assertThat(week.get(0)).isEqualTo(new TemplateOccurrence("1:2026-12-14", 1, 101, MON,
                LocalDateTime.of(2026, 12, 14, 18, 0), LocalDateTime.of(2026, 12, 14, 22, 0), 30, null));
        // only Sunday
        assertThat(TemplateExpander.expand(List.of(template(2, 64, "09:00", "12:00", true)), MON, MON.plusDays(13)))
                .extracting(TemplateOccurrence::date).containsExactly(MON.plusDays(6), MON.plusDays(13));
    }

    @Test
    void aNightTemplateEndsOnTheNextDate() {
        ShiftTemplate night = new ShiftTemplate(5, 9, 127, LocalTime.of(22, 0), LocalTime.of(6, 0), 60, 60, true);
        List<TemplateOccurrence> out = TemplateExpander.expand(List.of(night), LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 12, 31));
        assertThat(out).singleElement().satisfies(o -> {
            assertThat(o.key()).isEqualTo("5:2026-12-31");
            assertThat(o.date()).isEqualTo(LocalDate.of(2026, 12, 31));
            assertThat(o.start()).isEqualTo(LocalDateTime.of(2026, 12, 31, 22, 0));
            assertThat(o.end()).isEqualTo(LocalDateTime.of(2027, 1, 1, 6, 0));
            assertThat(o.breakMinutes()).isEqualTo(60);
            assertThat(o.nightBreakMinutes()).isEqualTo(60);
            assertThat(o.placeId()).isEqualTo(9);
        });
        // end == start: 24 hours
        ShiftTemplate day = template(6, 127, "09:00", "09:00", true);
        assertThat(TemplateExpander.expand(List.of(day), MON, MON)).singleElement()
                .satisfies(o -> assertThat(o.end()).isEqualTo(LocalDateTime.of(2026, 12, 15, 9, 0)));
        // ending at midnight
        assertThat(TemplateExpander.expand(List.of(template(7, 127, "18:00", "00:00", true)), MON, MON))
                .singleElement().satisfies(o -> assertThat(o.end()).isEqualTo(LocalDateTime.of(2026, 12, 15, 0, 0)));
    }

    @Test
    void inactiveTemplatesAndEmptyRanges() {
        ShiftTemplate off = template(1, 127, "09:00", "17:00", false);
        assertThat(TemplateExpander.expand(List.of(off), MON, MON.plusDays(30))).isEmpty();
        ShiftTemplate on = template(2, 127, "09:00", "17:00", true);
        assertThat(TemplateExpander.expand(List.of(on), MON.plusDays(1), MON)).as("from after to").isEmpty();
        assertThat(TemplateExpander.expand(List.of(), MON, MON.plusDays(30))).isEmpty();
        assertThat(TemplateExpander.expand(List.of(on), MON, MON)).hasSize(1);
        assertThatThrownBy(() -> TemplateExpander.expand(null, MON, MON)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ShiftTemplate(1, 1, 0, LocalTime.NOON, LocalTime.MIDNIGHT, 0, null, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sortedByStartThenTemplateId() {
        ShiftTemplate evening = template(1, 127, "18:00", "22:00", true);
        ShiftTemplate morningB = template(9, 127, "09:00", "12:00", true);
        ShiftTemplate morningA = template(3, 127, "09:00", "12:00", true);
        List<TemplateOccurrence> out = TemplateExpander.expand(List.of(evening, morningB, morningA), MON,
                MON.plusDays(1));
        assertThat(out).extracting(TemplateOccurrence::key).containsExactly(
                "3:2026-12-14", "9:2026-12-14", "1:2026-12-14", "3:2026-12-15", "9:2026-12-15", "1:2026-12-15");
    }

    @Test
    void acrossMonthsAndYears() {
        ShiftTemplate weekends = template(1, ShiftTemplate.mask(Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)),
                "10:00", "15:00", true);
        List<TemplateOccurrence> out = TemplateExpander.expand(List.of(weekends), LocalDate.of(2026, 12, 25),
                LocalDate.of(2027, 1, 10));
        assertThat(out).extracting(TemplateOccurrence::date).containsExactly(
                LocalDate.of(2026, 12, 26), LocalDate.of(2026, 12, 27), LocalDate.of(2027, 1, 2),
                LocalDate.of(2027, 1, 3), LocalDate.of(2027, 1, 9), LocalDate.of(2027, 1, 10));
        // a whole year of a daily template
        assertThat(TemplateExpander.expand(List.of(template(2, 127, "09:00", "10:00", true)),
                LocalDate.of(2028, 1, 1), LocalDate.of(2028, 12, 31))).hasSize(366);
    }
}
