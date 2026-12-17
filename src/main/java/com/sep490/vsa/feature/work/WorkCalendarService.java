package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.auth.SocialRedirectUri;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkCalendarRepository.CalendarShift;
import com.sep490.vsa.feature.work.WorkSettingsDtos.FeedCreated;
import com.sep490.vsa.feature.work.WorkSettingsDtos.FeedOff;
import com.sep490.vsa.feature.work.calc.IcsEvent;
import com.sep490.vsa.feature.work.calc.IcsWriter;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8, D-25): the member's shifts as an iCalendar file, downloaded
 * once or read by a calendar application through a private link. A shift becomes an event with its place's name and
 * its break, never its note, wage or warnings. The link holds a random token; only its SHA-256 is stored
 * ({@code work_member_settings.calendar_token_hash}), a new link replaces the old one and "Tắt đường dẫn" ends it. The
 * token is never logged.
 */
@Service
public class WorkCalendarService {

    static final String CALENDAR_NAME = "Sổ làm thêm";
    static final String FILE_NAME = "so-lam-them.ics";
    /** Download without dates: today − 30 … today + 90; at most 400 dates (contract §8). */
    static final int DOWNLOAD_BACK_DAYS = 30;
    static final int DOWNLOAD_AHEAD_DAYS = 90;
    static final int DOWNLOAD_MAX_DAYS = 400;
    /** The private link always shows today − 60 … today + 180. */
    static final int FEED_BACK_DAYS = 60;
    static final int FEED_AHEAD_DAYS = 180;
    /** 32 random bytes, base64url without padding = 43 characters. */
    static final int TOKEN_BYTES = 32;
    static final String FEED_PATH = "/api/work-calendar/";
    /** The file name of the link: the token + ".ics". */
    static final Pattern FEED_FILE = Pattern.compile("([A-Za-z0-9_-]{43})\\.ics");
    /** Requests a minute per link (in memory, one server); more → 429. */
    static final int FEED_PER_MINUTE = 30;
    /** {@code calendar_used_at} is written at most once an hour. */
    static final Duration USED_EVERY = Duration.ofHours(1);
    /** WMSG-17: unknown, revoked or malformed link, an account that is not an active Member, the module off. */
    public static final String LINK_GONE = "Liên kết lịch không còn dùng được.";
    public static final String TOO_MANY = "Có quá nhiều yêu cầu tới liên kết lịch này. Hãy thử lại sau một phút.";
    /** Above this many links in the limiter's memory, windows of past minutes are dropped. */
    private static final int LIMITER_SWEEP_AT = 10_000;

    private final MemberGuard guard;
    private final WorkCalendarRepository shifts;
    private final WorkSettingsRepository settings;
    private final Clock clock;
    private final TransactionTemplate feedTx;
    private final String publicUrl;
    private final SecureRandom random = new SecureRandom();
    private final FeedLimiter limiter = new FeedLimiter(FEED_PER_MINUTE);

    public WorkCalendarService(MemberGuard guard, WorkCalendarRepository shifts, WorkSettingsRepository settings,
                               Clock clock, PlatformTransactionManager transactionManager,
                               @Value("${app.public-url:}") String publicUrl) {
        this.guard = guard;
        this.shifts = shifts;
        this.settings = settings;
        this.clock = clock;
        this.feedTx = new TransactionTemplate(transactionManager);
        this.feedTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.publicUrl = publicUrl;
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

    // ---------------------------------------------------------------- private link

    /**
     * {@code POST /api/me/work/calendar-feed}: a new link (any older one stops working). The address is shown only in
     * this answer; {@code requestBase} ("https://host[:port]") builds it when {@code app.public-url} is not a real
     * address (development).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FeedCreated createFeed(AppUserPrincipal me, String requestBase) {
        long userId = guard.lockMember(me);
        settings.lock(userId);
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        settings.saveCalendarToken(userId, WorkWarnings.sha256(token), now);
        String url = feedUrl(SocialRedirectUri.publicBase(publicUrl), requestBase, token);
        return new FeedCreated(url, webcal(url), WorkSettingsService.japan(now));
    }

    /** {@code DELETE /api/me/work/calendar-feed}: the link stops working (nothing to do without one). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FeedOff revokeFeed(AppUserPrincipal me) {
        long userId = guard.lockMember(me);
        if (settings.lock(userId).map(WorkSettingsRepository.SettingsRow::calendarEnabled).orElse(false)) {
            settings.clearCalendarToken(userId);
        }
        return new FeedOff(false);
    }

    /**
     * {@code GET /api/work-calendar/{file}} (public, no session): the calendar of the link's owner over today − 60 …
     * today + 180. Checks in order: the form of the file name, at most {@value #FEED_PER_MINUTE} requests a minute for
     * the link, the hash of a link that exists, an owner who is an active Member. The module switch is the
     * controller's.
     */
    public FeedAnswer feed(String file) {
        Matcher form = file == null ? null : FEED_FILE.matcher(file);
        if (form == null || !form.matches()) {
            return FeedAnswer.gone();
        }
        String hash = WorkWarnings.sha256(form.group(1));
        Instant now = clock.instant();
        if (!limiter.allow(hash, now)) {
            return FeedAnswer.busy();
        }
        byte[] body = feedTx.execute(status -> {
            Optional<Long> owner = settings.ownerOfToken(hash);
            if (owner.isEmpty()) {
                return null;
            }
            Instant stamp = now.truncatedTo(ChronoUnit.SECONDS);
            settings.touchCalendar(owner.get(), hash, stamp, stamp.minus(USED_EVERY));
            LocalDate today = WorkTime.today(clock);
            return calendar(owner.get(), today.minusDays(FEED_BACK_DAYS), today.plusDays(FEED_AHEAD_DAYS));
        });
        return body == null ? FeedAnswer.gone() : FeedAnswer.ok(body);
    }

    /** What the public link answers: the file, 404 {@link #LINK_GONE} or 429 {@link #TOO_MANY}. */
    public record FeedAnswer(Kind kind, byte[] body) {

        public enum Kind { OK, GONE, BUSY }

        static FeedAnswer ok(byte[] body) {
            return new FeedAnswer(Kind.OK, body);
        }

        static FeedAnswer gone() {
            return new FeedAnswer(Kind.GONE, null);
        }

        static FeedAnswer busy() {
            return new FeedAnswer(Kind.BUSY, null);
        }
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

    /**
     * The address of a link: {@code app.public-url} + {@value #FEED_PATH} + token + ".ics" when that is a real address
     * (as SocialRedirectUri), else the address the request came to (development, a phone on the LAN).
     */
    static String feedUrl(Optional<String> publicBase, String requestBase, String token) {
        String base = publicBase.orElse(requestBase == null ? "" : requestBase);
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + FEED_PATH + token + ".ics";
    }

    /** The same address for calendar applications: {@code webcal://…} instead of {@code https://…} / {@code http://…}. */
    static String webcal(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) {
            return "webcal://" + url.substring("https://".length());
        }
        if (lower.startsWith("http://")) {
            return "webcal://" + url.substring("http://".length());
        }
        return url;
    }

    // ---------------------------------------------------------------- rate limit

    /**
     * At most {@code perMinute} requests per link in each clock minute, in memory (one server, "cần chốt" for several);
     * keyed by the token's hash, so no token stays in memory.
     */
    static final class FeedLimiter {

        private record Window(long minute, int count) {
        }

        private final int perMinute;
        private final Map<String, Window> windows = new ConcurrentHashMap<>();

        FeedLimiter(int perMinute) {
            this.perMinute = perMinute;
        }

        boolean allow(String key, Instant now) {
            long minute = Math.floorDiv(now.toEpochMilli(), 60_000L);
            if (windows.size() > LIMITER_SWEEP_AT) {
                windows.values().removeIf(w -> w.minute() < minute);
            }
            Window window = windows.compute(key, (k, w) -> w == null || w.minute() != minute
                    ? new Window(minute, 1) : new Window(minute, w.count() + 1));
            return window.count() <= perMinute;
        }
    }
}
