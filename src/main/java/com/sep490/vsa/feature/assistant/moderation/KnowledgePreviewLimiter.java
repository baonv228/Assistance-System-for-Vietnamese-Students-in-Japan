package com.sep490.vsa.feature.assistant.moderation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Sinh câu trả lời" of "Thử hỏi" calls the model like a Member's question: at most
 * {@code app.assistant.moderation.previews-per-day} (30) a Moderator a Japan day, kept in memory (one server; a restart
 * starts the day's count again, which the free tier's own limit and the server-wide pacing of the model cover).
 */
@Component
public class KnowledgePreviewLimiter {

    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    private record Day(LocalDate date, int used) {
    }

    private final Clock clock;
    private final int perDay;
    private final Map<Long, Day> days = new ConcurrentHashMap<>();

    public KnowledgePreviewLimiter(Clock clock,
                                   @Value("${app.assistant.moderation.previews-per-day:30}") int perDay) {
        this.clock = clock;
        this.perDay = Math.max(0, perDay);
    }

    public int perDay() {
        return perDay;
    }

    /** Previews this Moderator used today. */
    public int used(long moderatorId) {
        Day day = days.get(moderatorId);
        return day != null && day.date().equals(today()) ? day.used() : 0;
    }

    /** Takes one preview of today's limit; false (nothing taken) when it is used up. */
    public boolean tryTake(long moderatorId) {
        LocalDate today = today();
        boolean[] taken = {false};
        days.compute(moderatorId, (id, day) -> {
            int used = day != null && day.date().equals(today) ? day.used() : 0;
            if (used >= perDay) {
                return new Day(today, used);
            }
            taken[0] = true;
            return new Day(today, used + 1);
        });
        if (days.size() > 50) {
            days.entrySet().removeIf(e -> !e.getValue().date().equals(today));
        }
        return taken[0];
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), JAPAN);
    }
}
