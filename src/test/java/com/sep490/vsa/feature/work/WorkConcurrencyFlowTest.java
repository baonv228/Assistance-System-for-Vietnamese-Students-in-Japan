package com.sep490.vsa.feature.work;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writes of one member run one at a time (BR-W22: the users row is locked first), so checks made before a write still
 * hold when it is written: two overlapping shifts sent together, a place deleted while shifts are being added, the
 * tenth place twice.
 */
class WorkConcurrencyFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    private List<Integer> together(List<Callable<Integer>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void twoOverlappingShiftsSentTogetherSaveOnlyOne() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long lawson = place(me, "Lawson");
            long family = place(me, "FamilyMart");
            List<Integer> statuses = together(List.of(
                    () -> status(postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-18T18:00",
                            "2026-12-18T22:00", 0, false, null))),
                    () -> status(postAs(me, BASE + "/shifts", shiftJson(family, "2026-12-18T20:00",
                            "2026-12-18T23:00", 0, false, null)))));
            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(201, 409);
            assertThat(count("work_shifts", me)).isEqualTo(1);
        }
    }

    @Test
    void aPlaceDeletedWhileShiftsAreAddedLeavesNoShiftBehind() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String day = "2026-12-%02d".formatted(17 + i);
            calls.add(() -> status(postAs(me, BASE + "/shifts", shiftJson(lawson, day + "T18:00", day + "T22:00", 0,
                    false, null))));
        }
        calls.add(() -> status(deleteAs(me, BASE + "/places/" + lawson + "?confirm=true")));
        List<Integer> statuses = together(calls);
        assertThat(statuses.subList(0, 4)).allSatisfy(s -> assertThat(s).isIn(201, 404));
        assertThat(statuses.get(4)).isEqualTo(200);
        assertThat(count("work_places", me)).isZero();
        assertThat(count("work_shifts", me)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_shifts s LEFT JOIN work_places p ON p.id = s.work_place_id
                WHERE p.id IS NULL""", Integer.class)).isZero();
    }

    @Test
    void theTenthPlaceSentTwiceIsSavedOnce() throws Exception {
        long me = member();
        for (int i = 1; i <= 9; i++) {
            place(me, "Nơi " + i);
        }
        List<Integer> statuses = together(List.of(
                () -> status(postAs(me, BASE + "/places", "{\"name\":\"Nơi 10a\"}")),
                () -> status(postAs(me, BASE + "/places", "{\"name\":\"Nơi 10b\"}"))));
        assertThat(statuses).containsExactlyInAnyOrder(201, 400);
        assertThat(count("work_places", me)).isEqualTo(10);
    }
}
