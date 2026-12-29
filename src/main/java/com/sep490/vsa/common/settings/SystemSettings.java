package com.sep490.vsa.common.settings;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Reads the Admin's safety settings from {@code system_settings} (report_hide_threshold, mute_days…).
 * Values are read on every call, so a change in Safety Configuration applies to the next action at once.
 */
@Component
public class SystemSettings {

    public static final String REPORT_HIDE_THRESHOLD = "report_hide_threshold";
    public static final String FALSE_REPORT_MAX = "false_report_max";
    public static final String MUTE_DAYS = "mute_days";
    public static final String REMOVED_KEEP_DAYS = "removed_keep_days";
    /**
     * Suspicious banned keywords (feature/moderation/hold): 1 = the AI may publish or refuse a held text by itself when
     * it is sure, 0 = a Moderator decides every one. The row comes with V46 (value 1); without it, read as 0. It only
     * counts while app.moderation.judge.enabled is true; the AI is off since 27/12/2026, so the Admin pages hide it.
     */
    public static final String KEYWORD_AI_DECIDE = "keyword_ai_decide";
    /** New-account limits (BR-07): an account younger than new_account_days gets the daily limits below. */
    public static final String NEW_ACCOUNT_DAYS = "new_account_days";
    public static final String POSTS_PER_DAY = "posts_per_day";
    public static final String PINS_PER_DAY = "pins_per_day";
    /**
     * New pins that skip the Moderator (feature/review PinService): on (1) / off (0), the points a member needs, and
     * how many of one member's pins a Japan day go on the map at once (the next ones wait). Set by the Moderators
     * (/moderator, "Duyệt ghim tự động"), since they answer for the pins; the Admin sees them too.
     */
    public static final String PIN_AUTO_APPROVE = "pin_auto_approve";
    public static final String PIN_AUTO_MIN_POINTS = "pin_auto_min_points";
    public static final String PIN_AUTO_PER_DAY = "pin_auto_per_day";
    public static final String VIDEOS_PER_DAY = "videos_per_day";
    /** "Bài nổi bật": how many posts are featured and the minimum score (feature/blog FeaturedPostService). */
    public static final String FEATURED_TOP_N = "featured_top_n";
    public static final String FEATURED_MIN_SCORE = "featured_min_score";
    /** "Đánh giá từ cộng đồng" (feature/blog Ratings): ratings an item needs before its average shows (3–20). */
    public static final String RATING_MIN_COUNT = "rating_min_count";
    /** Login lock-out (feature/auth AuthService): wrong passwords in a row, then minutes locked. */
    public static final String LOCK_ATTEMPTS = "lock_attempts";
    public static final String LOCK_MINUTES = "lock_minutes";
    /** Email sign-up (feature/auth RegistrationService). */
    public static final String PASSWORD_MIN_LENGTH = "password_min_length";
    public static final String EMAIL_CODE_MINUTES = "email_code_minutes";
    public static final String EMAIL_CODE_ATTEMPTS = "email_code_attempts";
    public static final String EMAIL_CODE_RESEND_SECONDS = "email_code_resend_seconds";
    public static final String REGISTER_TICKET_MINUTES = "register_ticket_minutes";
    /** Admin (feature/admin): active Moderators at most, and days the activity log is kept. */
    public static final String MAX_MODERATORS = "max_moderators";
    public static final String LOG_KEEP_DAYS = "log_keep_days";

    private final JdbcTemplate jdbc;

    public SystemSettings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The setting as a number, or {@code fallback} when it is missing or not a number. */
    public int getInt(String key, int fallback) {
        List<String> values = jdbc.query("SELECT setting_value FROM system_settings WHERE setting_key = ?",
                (rs, i) -> rs.getString(1), key);
        if (values.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(values.get(0).strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
