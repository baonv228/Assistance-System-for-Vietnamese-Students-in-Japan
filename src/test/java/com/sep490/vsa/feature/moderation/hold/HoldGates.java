package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ContentFilter.Finding;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ContentFilter.Why;
import com.sep490.vsa.feature.moderation.KeywordHits;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import com.sep490.vsa.feature.moderation.judge.TextJudge;

import java.time.Clock;
import java.util.Optional;

import static org.mockito.Mockito.mock;

/** For unit tests of services that ask {@link HoldGate}: the real gate without a database. */
public final class HoldGates {

    private HoldGates() {
    }

    /** The gate as on a database without V46: the (mocked) filter refuses texts through it, nothing is ever held. */
    public static HoldGate off(ContentFilter filter) {
        return new HoldGate(filter, mock(ModerationSchema.class), mock(HoldRepository.class), mock(KeywordHits.class),
                mock(TextJudge.class), Clock.systemUTC());
    }

    /** What {@link ContentFilter#inspect} answers about a text holding this BLOCK word. */
    public static Optional<Finding> blocked(String keyword) {
        return Optional.of(new Finding(Level.BLOCK, 1, keyword, Why.WORD));
    }
}
