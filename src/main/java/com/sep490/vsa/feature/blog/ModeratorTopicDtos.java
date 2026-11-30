package com.sep490.vsa.feature.blog;

import java.time.Instant;
import java.util.List;

/** What the Moderator's page "Chủ đề blog" (UC-M09, {@code /moderator/topics}) sends and receives. */
public final class ModeratorTopicDtos {

    private ModeratorTopicDtos() {
    }

    /**
     * The page: every topic in the order Members see them ("Khác" last), the longest name allowed and how many topics
     * a post or question may carry.
     */
    public record Board(List<TopicRow> topics, int nameMax, int topicsPerPost) {
    }

    /**
     * One topic.
     *
     * @param locked    why it cannot be renamed, hidden or deleted ("Khác", "Cảnh báo lừa đảo"); null when it can
     * @param posts     published posts of active accounts carrying it (what Members see on the Blog)
     * @param questions published questions of active accounts carrying it (Hỏi-Đáp)
     * @param linked    posts and questions of any status carrying it: they move to "Khác" when it is deleted
     * @param members   active Members who chose it in "Chủ đề quan tâm"
     * @param usedBy    other parts of the site that find this topic by its name (a rename or delete stops them)
     */
    public record TopicRow(long id, String name, boolean other, boolean active, int sortOrder, String locked,
                           long posts, long questions, long linked, long members, List<String> usedBy) {
    }

    /** "Thêm" and "Đổi tên". */
    public record NameRequest(String name) {
    }

    /** "Ẩn" (false) / "Hiện" (true). */
    public record VisibilityRequest(Boolean active) {
    }

    /** The new order of every topic but "Khác", first to last. */
    public record OrderRequest(List<Long> topicIds) {
    }

    /** @param changed false when the request asked for what was already there (nothing written or logged) */
    public record Saved(long id, String name, boolean active, boolean changed) {
    }

    /** @param posts / questions moved to "Khác"; members = Members whose "Chủ đề quan tâm" lost it */
    public record Deleted(long id, String name, long posts, long questions, long members) {
    }

    /** A published post or question filed under "Khác" (UC-M09: the Moderator reads them to decide on new topics). */
    public record OtherPost(long id, String kind, String title, String excerpt, String authorName, Instant createdAt,
                            List<String> topics) {
    }

    public record OtherPostPage(List<OtherPost> items, int page, int size, long total) {
    }
}
