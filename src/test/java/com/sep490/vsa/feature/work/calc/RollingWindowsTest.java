package com.sep490.vsa.feature.work.calc;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Prefix sums and window sums (BR-W04), including the first partial windows and an empty array. */
class RollingWindowsTest {

    @Test
    void prefixSums() {
        assertThat(RollingWindows.prefix(new int[] {3, 0, 5, 2})).containsExactly(0, 3, 3, 8, 10);
        assertThat(RollingWindows.prefix(new int[0])).containsExactly(0);
    }

    @Test
    void theFirstSixWindowsArePartial() {
        int[] values = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        assertThat(RollingWindows.windowSums(values, RollingWindows.WEEK))
                .containsExactly(1, 3, 6, 10, 15, 21, 28, 35, 42, 49);
    }

    @Test
    void edgeLengths() {
        assertThat(RollingWindows.windowSums(new int[0], 7)).isEmpty();
        assertThat(RollingWindows.windowSums(new int[] {4, 5, 6}, 1)).containsExactly(4, 5, 6);
        assertThat(RollingWindows.windowSums(new int[] {4, 5, 6}, 10)).containsExactly(4, 9, 15);
        assertThatThrownBy(() -> RollingWindows.windowSums(new int[] {1}, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void windowSumsEqualANaiveLoop() {
        Random random = new Random(7);
        for (int round = 0; round < 200; round++) {
            int[] values = new int[random.nextInt(60)];
            for (int i = 0; i < values.length; i++) {
                values[i] = random.nextInt(1441);
            }
            int length = 1 + random.nextInt(10);
            int[] sums = RollingWindows.windowSums(values, length);
            for (int i = 0; i < values.length; i++) {
                int naive = 0;
                for (int j = Math.max(0, i - length + 1); j <= i; j++) {
                    naive += values[j];
                }
                assertThat(sums[i]).isEqualTo(naive);
            }
        }
    }
}
