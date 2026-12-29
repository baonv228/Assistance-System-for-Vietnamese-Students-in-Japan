package com.sep490.vsa.feature.review;

import com.sep490.vsa.feature.moderation.hold.HeldContent;
import com.sep490.vsa.feature.moderation.hold.HeldItem;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.notification.NotificationService;
import com.sep490.vsa.feature.review.ReviewRepository.Account;
import com.sep490.vsa.feature.review.ReviewRepository.PlaceRef;
import com.sep490.vsa.feature.review.ReviewRepository.ReviewRow;
import com.sep490.vsa.feature.user.PointService;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Place reviews waiting for approval ({@link HoldGate}): how they are read, published and refused. Event reviews share
 * the table and have their own ({@code HeldEventReviews}).
 */
@Component
class HeldPlaceReviews implements HeldContent {

    private final ReviewRepository repository;
    private final PointService points;
    private final NotificationService notifications;

    HeldPlaceReviews(ReviewRepository repository, PointService points, NotificationService notifications) {
        this.repository = repository;
        this.points = points;
        this.notifications = notifications;
    }

    @Override
    public String type() {
        return HoldGate.REVIEW;
    }

    @Override
    public Optional<HeldItem> find(long id, boolean lock) {
        ReviewRow review = repository.review(id, lock).filter(r -> r.placeId() != null).orElse(null);
        if (review == null) {
            return Optional.empty();
        }
        Optional<Account> author = repository.account(review.authorId());
        Optional<PlaceRef> place = repository.place(review.placeId());
        // Reviews of a removed place are shown nowhere until it is restored; that of a pin comes out with the pin
        boolean live = author.filter(a -> "ACTIVE".equals(a.status())).isPresent()
                && place.filter(p -> "ACTIVE".equals(p.status()) || "PENDING".equals(p.status())).isPresent();
        return Optional.of(new HeldItem(HoldGate.REVIEW, id, "REVIEW", review.authorId(),
                repository.displayName(review.authorId()), review.status(), null, review.content(),
                place.map(PlaceRef::name).orElse(""), live,
                repository.media(id).stream().map(m -> new HeldItem.File(m.id(), m.scanStatus())).toList()));
    }

    /**
     * The points are paid the first time the review is published, never again. The first review of a pin that still
     * waits for a Moderator is seen by others only once the pin is approved.
     */
    @Override
    public void publish(HeldItem review, boolean announced) {
        if (!repository.setStatus(review.id(), "PROCESSING", "PUBLISHED")) {
            return;
        }
        boolean paid = ReviewPublishService.awardOnce(repository, points, review.authorId(), review.id());
        boolean pendingPin = repository.review(review.id(), false).flatMap(r -> repository.place(r.placeId()))
                .filter(p -> "PENDING".equals(p.status())).isPresent();
        String text = pendingPin
                ? "Review đầu tiên về “" + review.about()
                + "” đã được duyệt. Review sẽ hiển thị cho mọi người khi ghim được Moderator duyệt."
                : "Review về “" + review.about() + "” đã được duyệt và đã được đăng.";
        notifications.send(review.authorId(), NotificationService.CONTENT_PUBLISHED,
                text + (paid ? " +" + PointService.REVIEW + " điểm." : ""), "REVIEW", review.id());
    }

    @Override
    public void refuse(HeldItem review, String why) {
        repository.setStatus(review.id(), "PROCESSING", "REJECTED");
        notifications.send(review.authorId(), NotificationService.CONTENT_REJECTED, "Review về “" + review.about()
                + "” chưa được đăng" + why + " Bạn có thể sửa rồi gửi lại.", "REVIEW", review.id());
    }
}
