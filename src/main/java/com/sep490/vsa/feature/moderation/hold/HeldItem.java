package com.sep490.vsa.feature.moderation.hold;

import java.util.List;
import java.util.Locale;

/**
 * Content that may be held, as it is now.
 *
 * @param type   BLOG, COMMENT or REVIEW ({@link HoldGate})
 * @param kind   POST, QA, ANSWER, COMMENT, REVIEW (of a place) or EVENT_REVIEW
 * @param status PROCESSING while it waits
 * @param title  the content's own title (posts and questions); null for the others
 * @param text   what the member wrote
 * @param about  what a person calls it by: the title of the post or question (also of the one a comment stands
 *               under), or the name of the place or event
 * @param live   it can be shown once approved: its author's account is active, the post of a comment is published, the
 *               event of a review is not deleted, its place is on the map or a pin waiting for approval
 */
public record HeldItem(String type, long id, String kind, long authorId, String authorName, String status,
                       String title, String text, String about, boolean live, List<File> files) {

    /** @param scanStatus PROCESSING, PASSED or REJECTED */
    public record File(long id, String scanStatus) {
    }

    boolean waiting() {
        return "PROCESSING".equals(status);
    }

    boolean filesPassed() {
        return files.stream().allMatch(f -> "PASSED".equals(f.scanStatus()));
    }

    List<Long> fileIds() {
        return files.stream().map(File::id).toList();
    }

    /** The texts its version is made of, in the order the write services check them. */
    String[] texts() {
        return title == null ? new String[]{text} : new String[]{title, text};
    }

    /** "bài viết", "câu hỏi", "câu trả lời", "bình luận", "review địa điểm", "review sự kiện". */
    static String name(String kind) {
        return switch (kind) {
            case "POST" -> "bài viết";
            case "QA" -> "câu hỏi";
            case "ANSWER" -> "câu trả lời";
            case "COMMENT" -> "bình luận";
            case "REVIEW" -> "review địa điểm";
            default -> "review sự kiện";
        };
    }

    /** {@link #name} at the start of a sentence. */
    static String startName(String kind) {
        String name = name(kind);
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
