package com.sep490.vsa.feature.moderation.hold;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The pages of {@link HeldRecheck}: which contents a run looks at and which it hands on. */
class HeldRecheckTest {

    private final HoldGate gate = mock(HoldGate.class);
    private final HeldContent content = mock(HeldContent.class);
    private final HeldRecheck recheck = new HeldRecheck(gate, content);
    private final List<Long> asked = new ArrayList<>();
    private final List<Long> processed = new ArrayList<>();

    private static HeldItem item(long id) {
        return new HeldItem("BLOG", id, "POST", 1, "An", "PROCESSING", "Tựa", "Nội dung", "Tựa", true, List.of());
    }

    @BeforeEach
    void everythingIsReadAndNothingChanged() {
        when(gate.ready()).thenReturn(true);
        when(content.find(anyLong(), anyBoolean())).thenAnswer(call -> Optional.of(item(call.getArgument(0))));
    }

    /** {@code total} contents wait, with the ids 1, 2, 3… */
    private void run(int total) {
        recheck.run((after, limit) -> {
            asked.add(after);
            return LongStream.rangeClosed(after + 1, Math.min(total, after + limit)).boxed().toList();
        }, processed::add);
    }

    @Test
    void aFullPageIsFollowedByTheNextAndAShortOneByTheOldest() {
        for (int i = 0; i < 4; i++) {
            run(450);
        }
        assertThat(asked).containsExactly(0L, 200L, 400L, 0L);
        assertThat(processed).isEmpty();
    }

    @Test
    void onlyWhatTheKeywordsChangedIsProcessedAndNothingIsLockedToKnow() {
        when(gate.outdated(any())).thenAnswer(call -> call.<HeldItem>getArgument(0).id() % 2 == 0);
        run(5);
        assertThat(processed).containsExactly(2L, 4L);
        verify(content, never()).find(anyLong(), eq(true));
    }

    @Test
    void oneThatFailsOrIsGoneKeepsNobodyWaiting() {
        when(gate.outdated(any())).thenReturn(true);
        when(content.find(1, false)).thenThrow(new IllegalStateException("DB down"));
        when(content.find(2, false)).thenReturn(Optional.empty());
        run(3);
        assertThat(processed).containsExactly(3L);
    }

    @Test
    void withoutV46NothingIsAskedOfTheDatabase() {
        when(gate.ready()).thenReturn(false);
        run(3);
        assertThat(asked).isEmpty();
        verify(content, never()).find(anyLong(), anyBoolean());
    }
}
