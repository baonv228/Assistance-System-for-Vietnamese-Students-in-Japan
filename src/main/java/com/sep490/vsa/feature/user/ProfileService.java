package com.sep490.vsa.feature.user;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.live.LiveEvents;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.blog.ActiveAuthors;
import com.sep490.vsa.feature.blog.AuthorStatusSync;
import com.sep490.vsa.feature.home.InterestService;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.quest.QuestSettings;
import com.sep490.vsa.feature.saved.SavedRepository;
import com.sep490.vsa.feature.tag.HeldTags;
import com.sep490.vsa.feature.user.ProfileDtos.DailyUsage;
import com.sep490.vsa.feature.user.ProfileDtos.FeedPreferencesResponse;
import com.sep490.vsa.feature.user.ProfileDtos.ProfileResponse;
import com.sep490.vsa.feature.user.ProfileDtos.QuestPointRule;
import com.sep490.vsa.feature.user.ProfileDtos.RankResponse;
import com.sep490.vsa.feature.user.ProfileDtos.TagResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * The "Tôi" page. Tags and daily usage belong to other features, so they are read with plain SQL here instead of
 * creating entities for them; the ranks are a code constant ({@link Ranks}, block K2).
 */
@Service
public class ProfileService {

    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    /** reject_reason of the tag requests still pending when their owner deletes the account. */
    static final String DELETED_ACCOUNT_REASON = "Tài khoản đã xóa";
    /**
     * "Sổ làm thêm" (V32, V33) tables emptied at "Xóa tài khoản", in this order (shifts, templates, pay records and
     * wages hold the place foreign key). A table this database does not have yet is skipped.
     */
    private static final List<String> WORK_TABLES = List.of("work_shifts", "work_shift_templates", "work_pay_records",
            "work_place_wages", "work_alert_marks", "work_member_settings", "work_vacations", "work_places");

    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SystemSettings settings;
    private final SavedRepository saved;
    private final ActiveAdminGuard adminGuard;
    private final AuthorStatusSync authorStatusSync;
    private final MediaService media;
    private final LiveEvents live;
    private final InterestService interests;
    private final QuestSettings quests;

    public ProfileService(UserRepository users, JdbcTemplate jdbc, Clock clock, SystemSettings settings,
                          SavedRepository saved, ActiveAdminGuard adminGuard, AuthorStatusSync authorStatusSync,
                          MediaService media, LiveEvents live, InterestService interests, QuestSettings quests) {
        this.users = users;
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
        this.saved = saved;
        this.adminGuard = adminGuard;
        this.authorStatusSync = authorStatusSync;
        this.media = media;
        this.live = live;
        this.interests = interests;
        this.quests = quests;
    }

    @Transactional(readOnly = true)
    public ProfileResponse get(Long userId) {
        User user = load(userId);
        Instant now = clock.instant();
        long ageDays = user.getCreatedAt() == null ? 0 : Duration.between(user.getCreatedAt(), now).toDays();

        List<RankResponse> ranks = Ranks.ALL.stream()   // lowest first, as ORDER BY min_points read the table
                .map(r -> new RankResponse(r.name(), r.minPoints(), r.featuredBonus())).toList();
        // the member's own held tags (HeldTags), switched-off tag types included, as before
        List<TagResponse> tags = jdbc.query("SELECT t.name, t.color FROM " + HeldTags.FROM
                        + " WHERE tr.user_id = ? ORDER BY " + HeldTags.ORDER,
                (rs, i) -> new TagResponse(rs.getString(1), rs.getString(2)), userId);
        String pendingTag = jdbc.query("""
                SELECT t.name FROM tag_requests r JOIN tag_types t ON t.id = r.tag_type_id
                WHERE r.user_id = ? AND r.status = 'PENDING' ORDER BY r.submitted_at DESC LIMIT 1""",
                (rs, i) -> rs.getString(1), userId).stream().findFirst().orElse(null);
        String areaName = areaName(user.getAreaId());
        int postsPerDay = settings.getInt(SystemSettings.POSTS_PER_DAY, 3);
        int pinsPerDay = settings.getInt(SystemSettings.PINS_PER_DAY, 2);
        int videosPerDay = settings.getInt(SystemSettings.VIDEOS_PER_DAY, 1);
        int newAccountDays = settings.getInt(SystemSettings.NEW_ACCOUNT_DAYS, 7);
        // Today's counters of new accounts (usage_counters; a missing counter is 0)
        Map<String, Integer> counted = UsageCounters.read(jdbc, userId, LocalDate.now(clock.withZone(JAPAN)),
                UsageCounters.PINS, UsageCounters.POSTS, UsageCounters.VIDEOS);
        DailyUsage today = new DailyUsage(counted.get(UsageCounters.POSTS), postsPerDay,
                counted.get(UsageCounters.PINS), pinsPerDay, counted.get(UsageCounters.VIDEOS), videosPerDay);
        // users.google_id / facebook_id: "GOOGLE" before "FACEBOOK" (block K3; the side table had no order)
        List<String> linked = user.linkedProviders();
        Instant muted = user.getReportMutedUntil() != null && user.getReportMutedUntil().isAfter(now)
                ? user.getReportMutedUntil() : null;
        // what the daily quests pay (app.quests.*), shown in the point rules of "Tôi"
        QuestPointRule questPointRule = new QuestPointRule(quests.getPointsPerQuest(), quests.getBonusPoints(),
                quests.getStreakEvery(), quests.getStreakPoints(), quests.getPointsMonthCap());
        // coins: the "xu" are gone (block K2); the key stays at 0 for the mobile app (mobile-quest-changes.md)
        return new ProfileResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getAvatarUrl(),
                user.getRole().name(), user.getRole().label(), user.getPoints(), 0,
                ranks, tags, pendingTag,
                user.getAreaId(), areaName, user.getStage(), user.getCreatedAt(), ageDays,
                ageDays < newAccountDays, newAccountDays, today, muted,
                user.getPasswordHash() != null, linked, saved.count(userId), questPointRule);
    }

    @Transactional
    public ProfileResponse update(Long userId, Long areaId, String stage) {
        User user = load(userId);
        assertArea(areaId);
        user.updateProfile(areaId, stage == null || stage.isBlank() ? null : stage);
        users.flush();
        return get(userId);
    }

    /**
     * "Điều chỉnh" in "Dành cho bạn" on the member Home: area, stage and, unless {@code topicIds} is null, the "Chủ đề
     * quan tâm" ({@link InterestService#update}: Members only, MSG18 for staff) in one transaction, so they are saved
     * together or not at all. Before, the Home sent the topics and then {@code PUT /api/me/profile}: when the second call
     * failed the topics were saved and the area and stage were not.
     * <p>
     * The answer reads only the users row, the area's name and the chosen topics, unlike {@link #update}, whose answer
     * is the whole "Tôi" page (saved items, tags, ranks…): a table of another feature that cannot be read (on 11/13 the
     * shared database still lacked V22, the table of the phrases saved with "Lưu") no longer undoes the save.
     * <p>
     * The users row is locked first, in the order of {@link InterestService#update} and {@link #deleteAccount}, so a save
     * that meets a deletion waits for it and then answers 401 instead of writing an area on the deleted account.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FeedPreferencesResponse updateFeedPreferences(Long userId, Long areaId, String stage, List<Long> topicIds) {
        jdbc.query("SELECT id FROM users WHERE id = ? FOR UPDATE", (rs, i) -> rs.getLong(1), userId);
        User user = load(userId);
        assertArea(areaId);
        if (topicIds != null) {
            interests.update(userId, topicIds);
        }
        user.updateProfile(areaId, stage == null || stage.isBlank() ? null : stage);
        users.flush();
        return new FeedPreferencesResponse(user.getAreaId(), areaName(user.getAreaId()), user.getStage(),
                interests.chosenTopicIds(userId));
    }

    private void assertArea(Long areaId) {
        if (areaId != null && jdbc.queryForObject("SELECT COUNT(*) FROM areas WHERE id = ? AND is_active",
                Integer.class, areaId) == 0) {
            throw ApiException.badRequest("Khu vực không hợp lệ");
        }
    }

    private String areaName(Long areaId) {
        return areaId == null ? null : jdbc.query(
                "SELECT display_name FROM areas WHERE id = ?", (rs, i) -> rs.getString(1), areaId)
                .stream().findFirst().orElse(null);
    }

    /**
     * Staff may delete their own account too, except the last active Admin ({@link ActiveAdminGuard}). The account's
     * posts, questions, comments and answers are kept but hidden from everyone ({@link ActiveAuthors}); the comment
     * counts of the posts it commented on are recounted in the same transaction ({@link AuthorStatusSync}); "Bài nổi
     * bật" leaves them out as soon as it is read ({@link ActiveAuthors}).
     * <p>
     * As the "Xóa tài khoản" box says: the profile is anonymized (area, stage and chosen interest topics included),
     * the points go to 0, the identity tags are revoked (their APPROVED request rows become REVOKED),
     * pending tag requests are closed (REJECTED, "Tài khoản đã xóa") and every tag proof photo is discarded (file
     * removed after commit). The daily quests, their done days and the log of flash card answers are deleted, so are the
     * conversations with Trợ lý Senpai and its daily counters and the stars the account gave to posts, comments and
     * answers. Point
     * and tag history rows stay (quest point lines included). The chat encryption key is revoked and the Web Push
     * subscriptions are deleted; its live update streams close after the commit.
     * <p>
     * READ COMMITTED like an Admin's lock ({@code AdminUserService.updateUserStatus}): the comment recount then locks
     * only the posts it changes, not every post row it reads, so a member commenting at the same time waits for no
     * other post and the two cannot deadlock. Lock order: the posts it commented on, then its users row, then the
     * account's other rows (chat keys, tag proof photos, tag requests, …).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteAccount(Long userId) {
        User user = load(userId);
        authorStatusSync.beforeStatusChange(userId);
        if (user.getRole() == Role.ADMIN) {
            adminGuard.assertAnotherActiveAdmin(userId);
        }
        // The users row next (after the posts above), before the proof photos and the tag requests below: a Moderator's
        // decision on a tag request locks the member's users row before the request too (TagService), so it either
        // waits for this deletion or makes it wait, and the two never deadlock
        jdbc.query("SELECT id FROM users WHERE id = ? FOR UPDATE", (rs, i) -> rs.getLong(1), userId);
        Instant now = clock.instant();
        // "Tin nhắn": nobody can encrypt to the account any more (its push subscriptions go after the users row lock)
        jdbc.update("UPDATE chat_keys SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), userId);
        media.discard(jdbc.queryForList("""
                SELECT proof_media_id FROM tag_requests WHERE user_id = ? AND proof_media_id IS NOT NULL""",
                Long.class, userId));
        // One statement for the tags: held tags (APPROVED) are revoked, waiting requests closed. status is assigned
        // last, so the CASEs before it still read the old status. A Moderator's approval that got the users row first
        // has committed by now, so the tag it gave is revoked here; one that comes later finds the request closed
        jdbc.update("""
                UPDATE tag_requests
                SET reject_reason = CASE WHEN status = 'PENDING' THEN ? ELSE reject_reason END,
                    reviewed_at   = CASE WHEN status = 'PENDING' THEN ? ELSE reviewed_at END,
                    revoked_at    = CASE WHEN status = 'APPROVED' THEN ? ELSE revoked_at END,
                    status        = CASE status WHEN 'PENDING' THEN 'REJECTED' WHEN 'APPROVED' THEN 'REVOKED' END
                WHERE user_id = ? AND status IN ('PENDING', 'APPROVED')""",
                DELETED_ACCOUNT_REASON, Timestamp.from(now), Timestamp.from(now), userId);
        // points is read-only in User (kept in step with point_transactions by PointService): it goes to 0 in this
        // one statement. Area and stage are cleared here too: the entity was read before this statement locked the
        // row, so an area saved meanwhile ("Điều chỉnh" on the Home, Tôi) is not in it, and User.anonymize alone
        // (@DynamicUpdate: only what changed from that read is written) would leave it on the deleted account. The
        // Google/Facebook links go the same way (a link written meanwhile included), so the person can sign up again
        // with the same account
        jdbc.update("""
                UPDATE users SET points = 0, area_id = NULL, stage = NULL, google_id = NULL, facebook_id = NULL
                WHERE id = ?""", userId);
        // No browser gets the account's chat notifications any more. After the users row is locked: a browser that
        // subscribes locks this users row before push_subscriptions (NotifyRepository.lockSettings), so the two wait
        // for each other instead of deadlocking
        jdbc.update("DELETE FROM push_subscriptions WHERE user_id = ?", userId);
        // "Chủ đề quan tâm" go with the area and stage (User.anonymize). After the users row is locked, the order of
        // InterestService.update, so a save of the topics at the same moment waits instead of deadlocking
        jdbc.update("DELETE FROM interactions WHERE user_id = ? AND kind = 'INTEREST'", userId);
        // "Nhiệm vụ hằng ngày": the quests (their counted entries are a list on the quest row), the done days of the
        // streak and the times of the flash card answers (answered_at of the CARD rows; a CARD row that held nothing
        // else goes, the "Chưa thuộc" / "Đã thuộc" marks stay as before). The account is never deleted for good, so
        // ON DELETE CASCADE never runs; after the users row is locked, the order of every quest and quest point write
        // (MemberGuard). The quest point lines stay, as the rest of the point history does
        jdbc.update("DELETE FROM user_daily_quests WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM user_quest_days WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM interactions WHERE user_id = ? AND kind = 'CARD' AND value IS NULL", userId);
        jdbc.update("""
                UPDATE interactions SET answered_at = NULL
                WHERE user_id = ? AND kind = 'CARD' AND answered_at IS NOT NULL""", userId);
        // "Trợ lý Senpai": the conversations (their messages go by cascade) and the daily counters; after the users row
        // is locked, the order of every assistant write (AssistantService)
        jdbc.update("DELETE FROM assistant_conversations WHERE user_id = ?", userId);
        // the assistant's daily counters only; never DAY / POSTS / PINS / VIDEOS (a post in flight holds DAY and waits
        // for this users row; those numbers are kept, as before). Skipped on a database without V40
        if (UsageCounters.tableExists(jdbc)) {
            UsageCounters.deleteMember(jdbc, userId, UsageCounters.ASSISTANT_DOCUMENTS,
                    UsageCounters.ASSISTANT_QUESTIONS);
        }
        // "Đánh giá từ cộng đồng" (RT-10): the stars the account gave. They no longer count (deleted is not active)
        // and can never count again, so nothing is kept. After the users row is locked: a rating locks the post (and
        // comment) row, then this users row FOR SHARE before it writes (BlogActionService.lockRater), so a rating sent
        // at this moment is either written before the lock above is granted (and deleted here) or waits for this
        // commit and is then refused, holding no rating row these statements need (no deadlock)
        jdbc.update("DELETE FROM interactions WHERE user_id = ? AND kind = 'RATING'", userId);
        // "Sổ làm thêm": shifts, templates, pay records, wages, alert marks, settings, long vacations and work places
        // (private to the member, nothing is kept). After the users row is locked, the order of every work write
        // (MemberGuard.lockMember), so a shift saved at this moment waits and is then refused. The tables holding the
        // (user_id, work_place_id) foreign key go before work_places. A database that has not run V32/V33 yet (the
        // shared one keeps Flyway off) lacks some of them and has nothing there to delete: the account is deleted all
        // the same
        List<String> workTables = jdbc.queryForList("""
                SELECT LOWER(table_name) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND LOWER(table_name) IN (%s)""".formatted(
                        String.join(", ", WORK_TABLES.stream().map(table -> "'" + table + "'").toList())),
                String.class);
        for (String table : WORK_TABLES) {
            if (workTables.contains(table)) {
                jdbc.update("DELETE FROM " + table + " WHERE user_id = ?", userId);
            }
        }
        user.anonymize(now);
        // Write the DELETED status now, so the recount (plain SQL in this transaction) sees it
        users.flush();
        authorStatusSync.afterStatusChange(userId);
        live.close(userId);
    }

    private User load(Long userId) {
        return users.findById(userId)
                .filter(u -> u.getStatus() != UserStatus.DELETED)
                .orElseThrow(() -> ApiException.unauthorized("Bạn chưa đăng nhập."));
    }
}
