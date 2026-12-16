package com.sep490.vsa.feature.user;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.live.LiveEvents;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.ActiveAuthors;
import com.sep490.vsa.feature.blog.AuthorStatusSync;
import com.sep490.vsa.feature.home.InterestService;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.saved.SavedRepository;
import com.sep490.vsa.feature.user.ProfileDtos.DailyUsage;
import com.sep490.vsa.feature.user.ProfileDtos.FeedPreferencesResponse;
import com.sep490.vsa.feature.user.ProfileDtos.ProfileResponse;
import com.sep490.vsa.feature.user.ProfileDtos.RankResponse;
import com.sep490.vsa.feature.user.ProfileDtos.TagResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * The "Tôi" page. Tags, ranks and daily usage belong to other features, so they are read with plain SQL
 * here instead of creating entities for them.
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
    private final UserAuthProviderRepository providers;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SystemSettings settings;
    private final SavedRepository saved;
    private final ActiveAdminGuard adminGuard;
    private final AuthorStatusSync authorStatusSync;
    private final MediaService media;
    private final LiveEvents live;
    private final InterestService interests;

    public ProfileService(UserRepository users, UserAuthProviderRepository providers, JdbcTemplate jdbc, Clock clock,
                          SystemSettings settings, SavedRepository saved, ActiveAdminGuard adminGuard,
                          AuthorStatusSync authorStatusSync, MediaService media, LiveEvents live,
                          InterestService interests) {
        this.users = users;
        this.providers = providers;
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
        this.saved = saved;
        this.adminGuard = adminGuard;
        this.authorStatusSync = authorStatusSync;
        this.media = media;
        this.live = live;
        this.interests = interests;
    }

    @Transactional(readOnly = true)
    public ProfileResponse get(Long userId) {
        User user = load(userId);
        Instant now = clock.instant();
        long ageDays = user.getCreatedAt() == null ? 0 : Duration.between(user.getCreatedAt(), now).toDays();

        List<RankResponse> ranks = jdbc.query(
                "SELECT name, min_points, featured_bonus FROM ranks ORDER BY min_points",
                (rs, i) -> new RankResponse(rs.getString(1), rs.getInt(2), rs.getInt(3)));
        List<TagResponse> tags = jdbc.query("""
                SELECT t.name, t.color FROM user_tags ut JOIN tag_types t ON t.id = ut.tag_type_id
                WHERE ut.user_id = ? AND ut.revoked_at IS NULL ORDER BY ut.granted_at""",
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
        DailyUsage today = jdbc.query(
                "SELECT posts, pins, videos FROM user_daily_usage WHERE user_id = ? AND usage_date = ?",
                (rs, i) -> new DailyUsage(rs.getInt(1), postsPerDay, rs.getInt(2), pinsPerDay,
                        rs.getInt(3), videosPerDay),
                userId, Date.valueOf(LocalDate.now(clock.withZone(JAPAN))))
                .stream().findFirst()
                .orElse(new DailyUsage(0, postsPerDay, 0, pinsPerDay, 0, videosPerDay));
        List<String> linked = jdbc.query("SELECT provider FROM user_auth_providers WHERE user_id = ?",
                (rs, i) -> rs.getString(1), userId);
        Instant muted = user.getReportMutedUntil() != null && user.getReportMutedUntil().isAfter(now)
                ? user.getReportMutedUntil() : null;
        // "xu" of the daily quests (V25): not mapped in User, which only feature/coin keeps in step with its book
        Integer coins = jdbc.queryForObject("SELECT coins FROM users WHERE id = ?", Integer.class, userId);

        return new ProfileResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getAvatarUrl(),
                user.getRole().name(), user.getRole().label(), user.getPoints(), coins == null ? 0 : coins,
                ranks, tags, pendingTag,
                user.getAreaId(), areaName, user.getStage(), user.getCreatedAt(), ageDays,
                ageDays < newAccountDays, newAccountDays, today, muted,
                user.getPasswordHash() != null, linked, saved.count(userId));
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
     * shared database still lacked V22 {@code saved_phrases}) no longer undoes the save.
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
     * counts of the posts it commented on are recounted in the same transaction, and "Bài nổi bật" after it
     * ({@link AuthorStatusSync}).
     * <p>
     * As the "Xóa tài khoản" box says: the profile is anonymized (area, stage and chosen interest topics included),
     * the points and the "xu" go to 0, the identity tags are revoked,
     * pending tag requests are closed (REJECTED, "Tài khoản đã xóa") and every tag proof photo is discarded (file
     * removed after commit). The daily quests, their done days and the log of flash card answers are deleted, so are the
     * conversations with Trợ lý Senpai and its daily counters and the stars the account gave to posts, comments and
     * answers. Point,
     * xu and tag history rows stay. The chat encryption key is revoked and the Web Push
     * subscriptions are deleted; its live update streams close after the commit.
     * <p>
     * READ COMMITTED like an Admin's lock ({@code AdminUserService.updateUserStatus}): the comment recount then locks
     * only the posts it changes, not every post row it reads, so a member commenting at the same time waits for no
     * other post and the two cannot deadlock.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteAccount(Long userId) {
        User user = load(userId);
        authorStatusSync.beforeStatusChange(userId);
        if (user.getRole() == Role.ADMIN) {
            adminGuard.assertAnotherActiveAdmin(userId);
        }
        Instant now = clock.instant();
        providers.deleteByUserId(userId);
        jdbc.update("UPDATE user_tags SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), userId);
        // "Tin nhắn": nobody can encrypt to the account any more, and no browser gets its notifications
        jdbc.update("UPDATE chat_keys SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), userId);
        jdbc.update("DELETE FROM push_subscriptions WHERE user_id = ?", userId);
        media.discard(jdbc.queryForList("""
                SELECT proof_media_id FROM tag_requests WHERE user_id = ? AND proof_media_id IS NOT NULL""",
                Long.class, userId));
        jdbc.update("""
                UPDATE tag_requests SET status = 'REJECTED', reject_reason = ?, reviewed_at = ?
                WHERE user_id = ? AND status = 'PENDING'""", DELETED_ACCOUNT_REASON, Timestamp.from(now), userId);
        // points is read-only in User (kept in step with point_transactions by PointService), and the "xu" of the
        // daily quests (coins, kept with coin_transactions by CoinLedger) are not mapped at all; both go to 0 in this
        // one statement. Area and stage are cleared here too: the entity was read before this statement locked the
        // row, so an area saved meanwhile ("Điều chỉnh" on the Home, Tôi) is not in it, and User.anonymize alone
        // (@DynamicUpdate: only what changed from that read is written) would leave it on the deleted account
        jdbc.update("UPDATE users SET points = 0, coins = 0, area_id = NULL, stage = NULL WHERE id = ?", userId);
        // "Chủ đề quan tâm" go with the area and stage (User.anonymize). After the users row is locked, the order of
        // InterestService.update, so a save of the topics at the same moment waits instead of deadlocking
        jdbc.update("DELETE FROM user_interest_topics WHERE user_id = ?", userId);
        // "Nhiệm vụ hằng ngày": the quests (their counted entries go by cascade), the done days of the streak and the
        // log of flash card answers. The account is never deleted for good, so ON DELETE CASCADE never runs; after the
        // users row is locked, the order of every quest and xu write (MemberGuard). The book of xu stays, as the
        // point history does
        jdbc.update("DELETE FROM user_daily_quests WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM user_quest_days WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM phrase_answer_log WHERE user_id = ?", userId);
        // "Trợ lý Senpai": the conversations (their messages go by cascade) and the daily counters; after the users row
        // is locked, the order of every assistant write (AssistantService)
        jdbc.update("DELETE FROM assistant_conversations WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM assistant_daily_usage WHERE user_id = ?", userId);
        // "Đánh giá từ cộng đồng" (RT-10): the stars the account gave. They no longer count (deleted is not active)
        // and can never count again, so nothing is kept. After the users row is locked: a rating locks the post (and
        // comment) row, then this users row FOR SHARE before it writes (BlogActionService.lockRater), so a rating sent
        // at this moment is either written before the lock above is granted (and deleted here) or waits for this
        // commit and is then refused, holding no rating row these statements need (no deadlock)
        jdbc.update("DELETE FROM blog_ratings WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM comment_ratings WHERE user_id = ?", userId);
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
