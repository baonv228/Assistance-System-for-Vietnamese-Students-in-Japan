package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Board;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Deleted;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.OtherPostPage;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Saved;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.TopicRow;
import com.sep490.vsa.feature.blog.ModeratorTopicRepository.Counts;
import com.sep490.vsa.feature.blog.ModeratorTopicRepository.Topic;
import com.sep490.vsa.feature.home.HomeService;
import com.sep490.vsa.feature.quest.QuestSettings;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * UC-M09 "Quản lý chủ đề blog": the Moderator lists the topics Members choose from when they write a post or ask a
 * question (1–3 each, BlogWriteRules.TOPICS_MAX) and filter the Blog and Hỏi-Đáp by, with the number of posts of each;
 * adds one (name not empty, not there yet: "Chủ đề này đã có."), renames, hides / shows, reorders and deletes one
 * (AF1: its posts and questions move to "Khác"). "Khác" always exists, stays last and cannot be changed; "Cảnh báo lừa
 * đảo" is found by its name for the Map's "!" (BlogWriteRepository.SCAM_WARNING_TOPIC), so it cannot be renamed,
 * hidden or deleted either. Every change goes to the activity log (target BLOG_TOPIC); a request that changes nothing
 * writes and logs nothing.
 * <p>
 * Hidden topics ({@code is_active = false}) are left out wherever Members choose, filter or read topics (every query
 * of the site reads {@code t.is_active}); the links stay, so showing the topic again brings its posts back to it.
 * <p>
 * Every change locks all topic rows first (READ COMMITTED), see {@link ModeratorTopicRepository}.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ModeratorTopicService {

    /** A blog topic's name is limited to 60 characters ({@code catalog_items}, CHECK ck_catalog_name_length). */
    static final int NAME_MAX = 60;
    static final int OTHER_PAGE_SIZE = 10;
    /** Pages of "Bài trong “Khác”" are kept within 0–199, as the other lists of the site. */
    static final int MAX_PAGE = 199;
    static final int EXCERPT = 200;

    static final String TARGET = "BLOG_TOPIC";
    static final String NOT_FOUND = "Không tìm thấy chủ đề này. Hãy tải lại trang.";
    static final String DUPLICATE = "Chủ đề này đã có.";
    static final String DUPLICATE_HIDDEN = "Chủ đề này đã có nhưng đang ẩn. Hãy bấm “Hiện” ở chủ đề đó.";
    static final String EMPTY = "Hãy nhập tên chủ đề.";
    static final String NO_LETTER = "Tên chủ đề cần có chữ hoặc số.";
    static final String TOO_LONG = "Tên chủ đề tối đa " + NAME_MAX + " ký tự.";
    static final String LIST_CHANGED = "Danh sách chủ đề vừa thay đổi. Hãy tải lại trang.";
    static final String NO_OTHER = "Chưa có chủ đề “Khác” để chuyển bài sang.";
    static final String LOCKED_OTHER = "“Khác” luôn có và luôn đứng cuối danh sách.";
    static final String LOCKED_SCAM = "Dùng cho dấu “!” cảnh báo lừa đảo trên Bản đồ.";
    static final String USED_STAGE = "Gợi ý “Dành cho bạn” theo giai đoạn";
    static final String USED_QUEST = "Nhiệm vụ hằng ngày theo chủ đề quan tâm";

    /** Line breaks, tabs and Unicode spaces become one space; invisible format characters go. */
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\p{Cc}]+");
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");

    private final ModeratorTopicRepository repository;
    private final ActivityLogService activityLog;
    private final QuestSettings quests;

    public ModeratorTopicService(ModeratorTopicRepository repository, ActivityLogService activityLog,
                                 QuestSettings quests) {
        this.repository = repository;
        this.activityLog = activityLog;
        this.quests = quests;
    }

    // ---------------------------------------------------------------- list (UC-M09 steps 1–2)

    @Transactional(readOnly = true)
    public Board board() {
        Map<Long, Counts> counts = repository.counts();
        Map<Long, Long> members = repository.members();
        List<TopicRow> rows = repository.topics().stream().map(t -> {
            Counts c = counts.getOrDefault(t.id(), Counts.NONE);
            return new TopicRow(t.id(), t.name(), t.other(), t.active(), t.sortOrder(), locked(t), c.posts(),
                    c.questions(), c.linked(), members.getOrDefault(t.id(), 0L), usedBy(t));
        }).toList();
        return new Board(rows, NAME_MAX, BlogWriteRules.TOPICS_MAX);
    }

    /** Why the topic cannot be renamed, hidden or deleted; null when it can. */
    static String locked(Topic topic) {
        if (topic.other()) {
            return LOCKED_OTHER;
        }
        return isScamWarning(topic.name()) ? LOCKED_SCAM : null;
    }

    private static boolean isScamWarning(String name) {
        return BlogWriteRepository.SCAM_WARNING_TOPIC.equals(name);
    }

    /** The features that find this topic by its name (other than the locked ones, which say so in {@link #locked}). */
    private List<String> usedBy(Topic topic) {
        if (topic.other()) {
            return List.of();
        }
        List<String> used = new ArrayList<>();
        // HomeService reads "t.name IN (…)" under the table's collation: case and accents are ignored there too
        String folded = VietnameseText.fold(topic.name());
        if (HomeService.stageTopicNames().stream().anyMatch(n -> VietnameseText.fold(n).equals(folded))) {
            used.add(USED_STAGE);
        }
        if (!quests.getInterest().groupsOfBlogTopic(topic.name()).isEmpty()) {
            used.add(USED_QUEST);
        }
        return used;
    }

    // ---------------------------------------------------------------- add (steps 3–4, AF2)

    /** "Thêm": the new topic goes last before "Khác" and is offered to Members at once. */
    public Saved create(long moderatorId, String rawName) {
        String name = cleanName(rawName);
        List<Topic> all = repository.lockAll();
        checkFree(name, all, null);
        int sortOrder = all.stream().filter(t -> !t.other()).mapToInt(Topic::sortOrder).max().orElse(0) + 1;
        long id;
        try {
            id = repository.insert(name, sortOrder);
        } catch (DuplicateKeyException e) {
            // The UNIQUE key compares under the table's collation; checkFree already covers it, this is the last guard
            throw invalid(DUPLICATE);
        }
        activityLog.recordLog(moderatorId, "BLOG_TOPIC_CREATED", TARGET, id, null,
                Map.of("name", name, "sortOrder", sortOrder), "Thêm chủ đề blog “" + name + "”");
        return new Saved(id, name, true, true);
    }

    // ---------------------------------------------------------------- rename

    /** "Đổi tên"; the posts keep the topic. The same name (exactly as stored) changes nothing. */
    public Saved rename(long moderatorId, long id, String rawName) {
        String name = cleanName(rawName);
        List<Topic> all = repository.lockAll();
        Topic topic = find(all, id);
        refuseLocked(topic, "đổi tên");
        if (topic.name().equals(name)) {
            return new Saved(id, name, topic.active(), false);
        }
        checkFree(name, all, id);
        try {
            repository.rename(id, name);
        } catch (DuplicateKeyException e) {
            throw invalid(DUPLICATE);
        }
        activityLog.recordLog(moderatorId, "BLOG_TOPIC_RENAMED", TARGET, id, Map.of("name", topic.name()),
                Map.of("name", name), "Đổi tên chủ đề blog “" + topic.name() + "” thành “" + name + "”");
        return new Saved(id, name, topic.active(), true);
    }

    // ---------------------------------------------------------------- hide / show

    /**
     * "Ẩn" / "Hiện". A hidden topic is no longer offered when writing, filtering or choosing "Chủ đề quan tâm", and
     * cards do not show it; its links are kept, so "Hiện" brings everything back.
     */
    public Saved setActive(long moderatorId, long id, Boolean active) {
        if (active == null) {
            throw ApiException.badRequest("Hãy chọn ẩn hoặc hiện chủ đề.");
        }
        List<Topic> all = repository.lockAll();
        Topic topic = find(all, id);
        if (!active) {
            refuseLocked(topic, "ẩn");
        }
        if (topic.active() == active) {
            return new Saved(id, topic.name(), active, false);
        }
        repository.setActive(id, active);
        activityLog.recordLog(moderatorId, active ? "BLOG_TOPIC_SHOWN" : "BLOG_TOPIC_HIDDEN", TARGET, id,
                Map.of("name", topic.name(), "active", topic.active()), Map.of("name", topic.name(), "active", active),
                (active ? "Hiện lại chủ đề blog “" : "Ẩn chủ đề blog “") + topic.name() + "”");
        return new Saved(id, topic.name(), active, true);
    }

    // ---------------------------------------------------------------- order

    /**
     * The new order of every topic but "Khác" (hidden ones included), first to last; "Khác" stays last. A list that is
     * not exactly the topics there are now (one added, deleted or repeated meanwhile) answers 409.
     *
     * @return whether the order changed
     */
    public boolean reorder(long moderatorId, List<Long> topicIds) {
        if (topicIds == null || topicIds.stream().anyMatch(Objects::isNull)) {
            throw ApiException.badRequest("Danh sách chủ đề không hợp lệ.");
        }
        List<Topic> movable = repository.lockAll().stream().filter(t -> !t.other()).toList();
        List<Long> now = movable.stream().map(Topic::id).toList();
        if (topicIds.size() != now.size() || !new HashSet<>(topicIds).equals(new HashSet<>(now))) {
            throw new ApiException(HttpStatus.CONFLICT, LIST_CHANGED);
        }
        if (topicIds.equals(now)) {
            return false;
        }
        repository.setOrder(topicIds);
        Map<Long, String> names = new LinkedHashMap<>();
        movable.forEach(t -> names.put(t.id(), t.name()));
        activityLog.recordLog(moderatorId, "BLOG_TOPIC_REORDERED", TARGET, null,
                Map.of("order", movable.stream().map(Topic::name).toList()),
                Map.of("order", topicIds.stream().map(names::get).toList()), "Sắp xếp lại thứ tự chủ đề blog");
        return true;
    }

    // ---------------------------------------------------------------- delete (AF1)

    /**
     * "Xóa": every post and question carrying the topic (any status) carries "Khác" instead (only once when it
     * already did), the Members who chose it in "Chủ đề quan tâm" lose it, then the topic goes.
     */
    public Deleted delete(long moderatorId, long id) {
        List<Topic> all = repository.lockAll();
        Topic topic = find(all, id);
        refuseLocked(topic, "xóa");
        Topic other = all.stream().filter(Topic::other).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, NO_OTHER));
        Map<String, Long> linked = repository.linkedByKind(id);
        long members = repository.interestedMembers(id);
        repository.moveLinks(id, other.id());
        repository.delete(id);
        long posts = linked.getOrDefault("POST", 0L);
        long questions = linked.getOrDefault("QA", 0L);
        Map<String, Object> old = new LinkedHashMap<>();
        old.put("name", topic.name());
        old.put("active", topic.active());
        old.put("posts", posts);
        old.put("questions", questions);
        old.put("members", members);
        activityLog.recordLog(moderatorId, "BLOG_TOPIC_DELETED", TARGET, id, old, null,
                "Xóa chủ đề blog “" + topic.name() + "”: " + posts + " bài viết và " + questions
                        + " câu hỏi chuyển sang “" + other.name() + "”");
        return new Deleted(id, topic.name(), posts, questions, members);
    }

    // ---------------------------------------------------------------- posts filed under "Khác"

    /** Published posts and questions of active accounts carrying "Khác", newest first, 10 a page. */
    @Transactional(readOnly = true)
    public OtherPostPage otherPosts(int page) {
        int p = Math.max(0, Math.min(MAX_PAGE, page));
        Topic other = repository.topics().stream().filter(Topic::other).findFirst().orElse(null);
        if (other == null) {
            return new OtherPostPage(List.of(), p, OTHER_PAGE_SIZE, 0);
        }
        return new OtherPostPage(repository.otherPosts(other.id(), EXCERPT, OTHER_PAGE_SIZE, p * OTHER_PAGE_SIZE), p,
                OTHER_PAGE_SIZE, repository.countOtherPosts(other.id()));
    }

    // ---------------------------------------------------------------- rules

    /** The name as stored: spaces tidied, not empty, with a letter or digit, at most 60 characters. */
    static String cleanName(String raw) {
        String name = raw == null ? "" : INVISIBLE.matcher(SPACES.matcher(raw).replaceAll(" ")).replaceAll("").strip();
        if (name.isEmpty()) {
            throw invalid(EMPTY);
        }
        if (VietnameseText.squash(name).isEmpty()) {
            throw invalid(NO_LETTER);
        }
        if (name.codePointCount(0, name.length()) > NAME_MAX) {
            throw invalid(TOO_LONG);
        }
        return name;
    }

    /**
     * Duplicate = same letters and digits once accents, case, spaces and signs are ignored ("nha o" = "Nhà ở"), as the
     * Academic Manager's topics; MySQL's UNIQUE key (accents and case ignored) could not store such a name anyway.
     */
    private static void checkFree(String name, List<Topic> all, Long exceptId) {
        String key = VietnameseText.squash(name);
        for (Topic t : all) {
            if (!Objects.equals(t.id(), exceptId) && VietnameseText.squash(t.name()).equals(key)) {
                throw invalid(t.active() ? DUPLICATE : DUPLICATE_HIDDEN);
            }
        }
    }

    private static Topic find(List<Topic> all, long id) {
        return all.stream().filter(t -> t.id() == id).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
    }

    private static void refuseLocked(Topic topic, String action) {
        String why = locked(topic);
        if (why != null) {
            throw ApiException.badRequest("Không thể " + action + " chủ đề “" + topic.name() + "”. " + why);
        }
    }

    /** A 400 with the message under the name field too. */
    private static ApiException invalid(String message) {
        return ApiException.invalid(message, Map.of("name", message));
    }
}
