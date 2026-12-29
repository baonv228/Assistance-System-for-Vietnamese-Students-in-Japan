package com.sep490.vsa.feature.event;

import com.sep490.vsa.feature.event.EventRepository.EventRow;
import com.sep490.vsa.feature.event.EventRepository.ReviewState;
import com.sep490.vsa.feature.moderation.hold.HeldContent;
import com.sep490.vsa.feature.moderation.hold.HeldItem;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.user.PointService;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Event reviews waiting for approval ({@link HoldGate}): how they are read, published and refused. */
@Component
class HeldEventReviews implements HeldContent {

    private final EventRepository repository;
    private final PointService points;
    private final NotificationService notifications;

    HeldEventReviews(EventRepository repository, PointService points, NotificationService notifications) {
        this.repository = repository;
        this.points = points;
        this.notifications = notifications;
    }

    @Override
    public String type() {
        return HoldGate.REVIEW;
    }

    /** Nobody sees a review of a deleted event, approved or not. */
    @Override
    public Optional<HeldItem> find(long id, boolean lock) {
        // The review of a place is not locked here: HeldPlaceReviews locks its place first
        ReviewState review = repository.review(id, false).flatMap(r -> lock ? repository.review(id, true)
                : Optional.of(r)).orElse(null);
        if (review == null) {
            return Optional.empty();
        }
        Optional<EventRow> event = repository.event(review.eventId());
        return Optional.of(new HeldItem(HoldGate.REVIEW, id, "EVENT_REVIEW", review.authorId(),
                repository.authorName(id), review.status(), null, review.content(),
                event.map(EventRow::title).orElse("sự kiện"), event.isPresent() && repository.authorActive(id),
                repository.mediaStates(id).stream().map(m -> new HeldItem.File(m.id(), m.scanStatus())).toList()));
    }

    /** The points are paid the first time the review is published, never again. */
    @Override
    public void publish(HeldItem review, boolean announced) {
        if (!repository.setStatus(review.id(), "PROCESSING", "PUBLISHED")) {
            return;
        }
        boolean paid = EventReviewPublishService.awardOnce(repository, points, review.authorId(), review.id());
        notifications.send(review.authorId(), NotificationService.CONTENT_PUBLISHED, "Review “" + review.about()
                + "” đã được duyệt và đã được đăng." + (paid ? " +" + PointService.REVIEW + " điểm." : ""), "REVIEW",
                review.id());
    }

    @Override
    public void refuse(HeldItem review, String why) {
        repository.setStatus(review.id(), "PROCESSING", "REJECTED");
        notifications.send(review.authorId(), NotificationService.CONTENT_REJECTED, "Review “" + review.about()
                + "” chưa được đăng" + why + " Bạn có thể sửa rồi gửi lại.", "REVIEW", review.id());
    }
}
