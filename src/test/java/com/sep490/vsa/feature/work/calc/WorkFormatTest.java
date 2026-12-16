package com.sep490.vsa.feature.work.calc;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Wording of durations and dates, exactly as the Javadoc of {@link WorkFormat} (and lib/work-view.js). */
class WorkFormatTest {

    @Test
    void minutes() {
        assertThat(WorkFormat.minutes(0)).isEqualTo("0 phút");
        assertThat(WorkFormat.minutes(45)).isEqualTo("45 phút");
        assertThat(WorkFormat.minutes(60)).isEqualTo("1 giờ");
        assertThat(WorkFormat.minutes(1680)).isEqualTo("28 giờ");
        assertThat(WorkFormat.minutes(435)).isEqualTo("7 giờ 15 phút");
        assertThat(WorkFormat.minutes(-45)).isEqualTo("-45 phút");
        assertThat(WorkFormat.minutes(-435)).isEqualTo("-7 giờ 15 phút");
        assertThat(WorkFormat.minutes(Integer.MIN_VALUE)).startsWith("-35791394 giờ");
    }

    @Test
    void clock() {
        assertThat(WorkFormat.clock(435)).isEqualTo("7:15");
        assertThat(WorkFormat.clock(1680)).isEqualTo("28:00");
        assertThat(WorkFormat.clock(0)).isEqualTo("0:00");
        assertThat(WorkFormat.clock(5)).isEqualTo("0:05");
        assertThat(WorkFormat.clock(-75)).isEqualTo("-1:15");
    }

    @Test
    void dates() {
        assertThat(WorkFormat.date(LocalDate.of(2026, 12, 5))).isEqualTo("05/12");
        assertThat(WorkFormat.time(LocalDateTime.of(2026, 12, 5, 8, 5))).isEqualTo("08:05");
    }

    @Test
    void ranges() {
        assertThat(WorkFormat.range(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 21))).isEqualTo("15–21/12");
        assertThat(WorkFormat.range(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 9))).isEqualTo("03–09/12");
        assertThat(WorkFormat.range(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 12, 4))).isEqualTo("28/11–04/12");
        assertThat(WorkFormat.range(LocalDate.of(2026, 12, 29), LocalDate.of(2027, 1, 4)))
                .isEqualTo("29/12/2026–04/01/2027");
        assertThat(WorkFormat.range(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 15))).isEqualTo("15/12");
        assertThat(WorkFormat.range(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 21))).contains("–");
    }
}
