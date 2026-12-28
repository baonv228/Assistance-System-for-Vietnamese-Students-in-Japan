package com.sep490.vsa.feature.event;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.event.EventDtos.AlbumPhoto;
import com.sep490.vsa.feature.event.EventDtos.Author;
import com.sep490.vsa.feature.event.EventDtos.EventCard;
import com.sep490.vsa.feature.event.EventDtos.EventDetail;
import com.sep490.vsa.feature.event.EventDtos.EventPage;
import com.sep490.vsa.feature.event.EventDtos.EventRequest;
import com.sep490.vsa.feature.event.EventDtos.Media;
import com.sep490.vsa.feature.event.EventDtos.ModEvent;
import com.sep490.vsa.feature.event.EventDtos.ModSaved;
import com.sep490.vsa.feature.event.EventDtos.PlacePick;
import com.sep490.vsa.feature.event.EventDtos.Reason;
import com.sep490.vsa.feature.event.EventDtos.ReviewItem;
import com.sep490.vsa.feature.event.EventDtos.Tag;
import com.sep490.vsa.feature.event.EventDtos.TabCount;
import com.sep490.vsa.feature.event.EventDtos.Viewer;
import com.sep490.vsa.feature.event.EventRepository.EventRow;
import com.sep490.vsa.feature.event.EventRepository.OwnRow;
import com.sep490.vsa.feature.event.EventRepository.ReviewRow;
import com.sep490.vsa.feature.event.EventRules.CleanEvent;
import com.sep490.vsa.feature.media.InvalidMediaException;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.media.MediaService.Prepared;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.report.ContentReportService;
import com.sep490.vsa.feature.user.Ranks;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Lễ hội và sự kiện": the list and detail for everyone, and UC-M07 for Moderators (post, edit and delete events).
 * <p>
 * Events are posted by Moderators only. An event with a position shows as a pin on the Map while it is happening or
 * when it starts within the window the user picks (15 or 30 days, {@link #pins}); one without a position shows in the
 * list only. Whoever went may review it once it has started: one review per user per year it is held
 * ({@link EventReviewService}). Days are Japan days.
 */
@Service
public class EventService {

    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    /** MSG19-like answer for an event that does not exist or was deleted. */
    static final String NOT_FOUND = "Không tìm thấy sự kiện. Sự kiện có thể đã bị xóa.";
    /** Photos sent with the detail page; the count tells how many there are in all. */
    static final int ALBUM_MAX = 12;
    /** The widest map window a user can pick ("30 ngày tới"). */
    static final int MAP_WINDOW_MAX = 30;
    /** Cards a page of the list page (fills rows of 1, 2, 3 or 4 columns). */
    static final int PAGE_SIZE = 12;
    static final String TAB_UPCOMING = "UPCOMING";
    static final String TAB_PAST = "PAST";
    private static final int PLACE_PICKS = 8;

    private final EventRepository repository;
    private final ContentReportService reports;
    private final MediaService media;
    private final ActivityLogService activityLog;
    private final HoldGate gate;
    private final TransactionTemplate tx;
    private final Clock clock;

    public EventService(EventRepository repository, ContentReportService reports, MediaService media,
                        ActivityLogService activityLog, HoldGate gate, PlatformTransactionManager transactionManager,
                        Clock clock) {
        this.repository = repository;
        this.reports = reports;
        this.media = media;
        this.activityLog = activityLog;
        this.gate = gate;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), JAPAN);
    }

    // ---------------------------------------------------------------- list, map pins, detail

    /** Every event, soonest first; the page groups them (đang diễn ra, 30 ngày tới, sau này, đã diễn ra). */
    @Transactional(readOnly = true)
    public List<EventCard> list(String q) {
        String keyword = keyword(q);
        Map<Long, double[]> stats = repository.reviewStats();
        LocalDate today = today();
        return repository.events(keyword).stream().map(e -> card(e, stats.get(e.id()), today)).toList();
    }

    /**
     * One page of the list page: the events still on or coming (tab UPCOMING, soonest first) or those over (PAST,
     * latest end first), {@link #PAGE_SIZE} a page. {@code tab} is UPCOMING or PAST in any case; anything else picks
     * UPCOMING when an event there matches {@code q}, else PAST. A page out of range answers the nearest one.
     */
    @Transactional(readOnly = true)
    public EventPage page(String q, String tab, int page) {
        String keyword = keyword(q);
        LocalDate today = today();
        long[] counts = repository.countByTab(keyword, today);
        String shown = TAB_PAST.equalsIgnoreCase(tab) ? TAB_PAST
                : TAB_UPCOMING.equalsIgnoreCase(tab) ? TAB_UPCOMING
                : counts[0] > 0 || counts[1] == 0 ? TAB_UPCOMING : TAB_PAST;
        boolean past = TAB_PAST.equals(shown);
        long total = past ? counts[1] : counts[0];
        int totalPages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.max(0, Math.min(page, totalPages - 1));
        List<EventRow> rows = total == 0 ? List.of()
                : repository.eventPage(keyword, today, past, current * PAGE_SIZE, PAGE_SIZE);
        Map<Long, double[]> stats = repository.reviewStats(rows.stream().map(EventRow::id).toList());
        List<EventCard> items = rows.stream().map(e -> card(e, stats.get(e.id()), today)).toList();
        return new EventPage(shown, keyword,
                List.of(new TabCount(TAB_UPCOMING, counts[0]), new TabCount(TAB_PAST, counts[1])),
                items, current, PAGE_SIZE, total, totalPages);
    }

    /** The search text of the list: stripped, null when blank, at most 100 characters. */
    private static String keyword(String q) {
        String keyword = EventRules.strip(q);
        return keyword != null && keyword.length() > 100 ? keyword.substring(0, 100) : keyword;
    }

    /**
     * Pins for the Map: events with a position that are happening now or start within {@code days} (15 or 30, the
     * user's choice; 0 turns event pins off).
     */
    @Transactional(readOnly = true)
    public List<EventCard> pins(int days) {
        if (days <= 0) {
            return List.of();
        }
        int window = Math.min(days, MAP_WINDOW_MAX);
        return list(null).stream()
                .filter(e -> e.lat() != null && !"PAST".equals(e.state()) && e.daysUntil() <= window)
                .toList();
    }

    @Transactional(readOnly = true)
    public EventDetail detail(long eventId, AppUserPrincipal me) {
        EventRow event = repository.event(eventId).orElseThrow(EventService::notFound);
        LocalDate today = today();
        EventCard card = card(event, repository.reviewStats().get(eventId), today);
        Long viewerId = me == null ? null : me.id();
        boolean member = me != null && "USER".equals(me.role());

        List<ReviewRow> rows = repository.reviews(eventId, viewerId);
        Map<Long, List<Media>> mediaByReview = repository.mediaOf(rows.stream().map(ReviewRow::id).toList(), viewerId);
        Map<Long, List<Tag>> tags = repository.tagsOf(rows.stream().map(ReviewRow::authorId).distinct().toList());
        Set<Long> liked = viewerId == null ? Set.of() : repository.likedReviews(eventId, viewerId);
        Map<Long, String> held = gate.keywords(HoldGate.REVIEW, rows.stream()
                .filter(r -> "PROCESSING".equals(r.status())).map(ReviewRow::id).toList());
        List<ReviewItem> reviews = rows.stream().map(r -> new ReviewItem(r.id(),
                new Author(r.authorId(), r.authorName(), r.avatarUrl(), tags.getOrDefault(r.authorId(), List.of()),
                        rankName(r.authorPoints())),
                r.rating(), r.content(), r.year(), r.status(), r.edited(), r.createdAt(), r.likeCount(),
                mediaByReview.getOrDefault(r.id(), List.of()), viewerId != null && viewerId.equals(r.authorId()),
                liked.contains(r.id()), held.get(r.id()))).toList();

        OwnRow own = viewerId == null ? null : repository.ownReviewId(eventId, card.reviewYear(), viewerId)
                .flatMap(repository::ownReview).orElse(null);
        boolean removed = own != null && "REMOVED".equals(own.status());
        Long myReviewId = own == null || removed ? null : own.id();
        List<AlbumPhoto> album = repository.album(eventId);
        List<Reason> reasons = reports.reasons().stream().map(r -> new Reason(r.id(), r.label())).toList();
        return new EventDetail(card, event.tip(), album.subList(0, Math.min(album.size(), ALBUM_MAX)), album.size(),
                reviews, new Viewer(me != null, member, myReviewId, removed), reasons);
    }

    // ---------------------------------------------------------------- Moderator (UC-M07)

    @Transactional(readOnly = true)
    public List<ModEvent> moderatorList() {
        Map<Long, double[]> stats = repository.reviewStats();
        LocalDate today = today();
        return repository.events(null).stream()
                .map(e -> new ModEvent(card(e, stats.get(e.id()), today), e.tip(), e.createdByName()))
                .toList();
    }

    /** "Đăng sự kiện". The cover photo is optional; it is checked and re-encoded like any photo before saving. */
    public ModSaved create(long moderatorId, EventRequest body, MultipartFile cover) {
        CleanEvent e = EventRules.cleanEvent(body);
        Prepared coverFile = prepareCover(cover);
        long id = tx.execute(s -> {
            Instant now = clock.instant();
            long eventId = repository.insertEvent(e, moderatorId, now);
            if (coverFile != null) {
                repository.setCover(eventId, saveCover(moderatorId, coverFile));
            }
            activityLog.recordLog(moderatorId, "EVENT_CREATED", "EVENT", eventId, null, values(e),
                    "Đăng sự kiện \"" + e.title() + "\"");
            return eventId;
        });
        return saved(id, "Đã đăng.");
    }

    /** "Sửa sự kiện". A new cover replaces the old one; {@code removeCover} drops it. Reviews are kept. */
    public ModSaved update(long moderatorId, long eventId, EventRequest body, MultipartFile cover) {
        CleanEvent e = EventRules.cleanEvent(body);
        Prepared coverFile = prepareCover(cover);
        boolean removeCover = body != null && Boolean.TRUE.equals(body.removeCover());
        tx.executeWithoutResult(s -> {
            EventRow old = repository.lockEvent(eventId).orElseThrow(EventService::notFound);
            repository.updateEvent(eventId, e, clock.instant());
            if (coverFile != null || removeCover) {
                repository.setCover(eventId, coverFile == null ? null : saveCover(moderatorId, coverFile));
                if (old.coverMediaId() != null) {
                    media.discard(List.of(old.coverMediaId()));
                }
            }
            activityLog.recordLog(moderatorId, "EVENT_UPDATED", "EVENT", eventId, values(old), values(e),
                    "Sửa sự kiện \"" + e.title() + "\"");
        });
        return saved(eventId, "Đã lưu thay đổi.");
    }

    /**
     * "Xóa sự kiện". Soft delete: the event and its reviews are shown nowhere any more (detail answers 404, review
     * photos are no longer served), but no row is removed. Open report cases about its reviews are closed: no points
     * taken, no false report counted, nobody notified.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(long moderatorId, long eventId) {
        EventRow event = repository.lockEvent(eventId).orElseThrow(EventService::notFound);
        repository.softDelete(eventId, clock.instant());
        List<Long> reviewIds = repository.reviewIds(eventId);
        reports.closeCasesOf("REVIEW", reviewIds, "Sự kiện đã bị xóa.");
        gate.close(HoldGate.REVIEW, reviewIds);
        activityLog.recordLog(moderatorId, "EVENT_DELETED", "EVENT", eventId, values(event), null,
                "Xóa sự kiện \"" + event.title() + "\"");
    }

    /** Approved ASVSJ places with a position, so the Moderator can reuse a place's name and position. */
    @Transactional(readOnly = true)
    public List<PlacePick> places(String q) {
        String keyword = EventRules.strip(q);
        if (keyword == null || keyword.length() < 2) {
            return List.of();
        }
        return repository.placesWithPosition(keyword.length() > 100 ? keyword.substring(0, 100) : keyword, PLACE_PICKS);
    }

    private ModSaved saved(long eventId, String prefix) {
        EventRow row = repository.event(eventId).orElseThrow(EventService::notFound);
        EventCard card = card(row, repository.reviewStats().get(eventId), today());
        return new ModSaved(card, publishMessage(card, prefix));
    }

    /** Whether the pin is on the map yet, worded as in the prototype. */
    static String publishMessage(EventCard e, String prefix) {
        if (e.lat() == null) {
            return prefix + " Sự kiện chỉ hiện trong danh sách vì chưa gắn vị trí.";
        }
        if ("PAST".equals(e.state())) {
            return prefix + " Sự kiện đã qua nên ghim không hiện trên bản đồ.";
        }
        if ("NOW".equals(e.state()) || e.daysUntil() <= MAP_WINDOW_MAX) {
            return prefix + " Ghim sự kiện đã hiện trên bản đồ.";
        }
        return prefix + " Ghim sẽ hiện trên bản đồ khi còn " + MAP_WINDOW_MAX + " ngày (bắt đầu sau "
                + e.daysUntil() + " ngày).";
    }

    private Prepared prepareCover(MultipartFile cover) {
        if (cover == null || cover.isEmpty()) {
            return null;
        }
        try {
            return media.prepareImage(cover);
        } catch (InvalidMediaException ex) {
            throw ApiException.invalid(ex.getMessage(), Map.of("cover", ex.getMessage()));
        }
    }

    private long saveCover(long moderatorId, Prepared file) {
        long mediaId = media.save(moderatorId, "event", file);
        repository.markCoverPassed(mediaId);
        return mediaId;
    }

    private static Map<String, Object> values(CleanEvent e) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("title", e.title());
        v.put("startDate", e.startDate().toString());
        v.put("endDate", e.endDate().toString());
        v.put("locationName", e.locationName());
        v.put("lat", e.lat());
        v.put("lng", e.lng());
        v.put("costNote", e.costNote());
        v.put("tip", e.tip());
        return v;
    }

    private static Map<String, Object> values(EventRow e) {
        return values(new CleanEvent(e.title(), e.startDate(), e.endDate(), e.locationName(), e.lat(), e.lng(),
                e.costNote(), e.tip()));
    }

    // ---------------------------------------------------------------- helpers

    EventCard card(EventRow e, double[] stat, LocalDate today) {
        String state = e.endDate().isBefore(today) ? "PAST" : e.startDate().isAfter(today) ? "UPCOMING" : "NOW";
        long daysUntil = "UPCOMING".equals(state) ? ChronoUnit.DAYS.between(today, e.startDate()) : 0;
        Double avg = stat == null ? null : Math.round(stat[0] * 10) / 10.0;
        long count = stat == null ? 0 : (long) stat[1];
        return new EventCard(e.id(), e.title(), e.startDate(), e.endDate(), e.locationName(), e.lat(), e.lng(),
                e.costNote(), repository.coverUrl(e), state, daysUntil, e.startDate().getYear(),
                !"UPCOMING".equals(state), avg, count);
    }

    /** The rank name next to a reviewer ({@link Ranks}); null below every rank, as with the table before. */
    static String rankName(int points) {
        return Ranks.nameOf(points);
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND);
    }
}
