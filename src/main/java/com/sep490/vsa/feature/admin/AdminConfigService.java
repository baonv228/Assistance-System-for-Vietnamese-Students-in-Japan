package com.sep490.vsa.feature.admin;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.admin.AdminDtos.BannedKeywordItem;
import com.sep490.vsa.feature.admin.AdminDtos.SystemSettingItem;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.KeywordCheck;
import com.sep490.vsa.feature.moderation.KeywordHits;
import com.sep490.vsa.feature.moderation.KeywordHits.Hits;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Dịch vụ cấu hình hệ thống và quản lý danh mục từ khóa cấm.
 * Hỗ trợ quản trị viên điều chỉnh các tham số vận hành (ngưỡng báo cáo, giới hạn đăng tin, thời gian khóa)
 * và quản lý danh sách từ khóa đen để bộ lọc tự động kiểm duyệt nội dung.
 * <p>
 * Cấu hình đang được hệ thống đọc có thể sửa bởi Admin hoặc chỉ xem tùy quyền sở hữu; cấu hình chưa áp dụng chỉ hiện
 * nhãn "Chưa áp dụng". Giá trị được kiểm tra theo khoảng của từng cấu hình (bảng {@link #SETTING_METADATA}).
 */
@Service
public class AdminConfigService {

    static final String NOT_APPLIED = "Cài đặt này chưa được áp dụng trong hệ thống.";
    /** Từ khóa cấm phải có ít nhất chừng này chữ cái/chữ số (sau khi bỏ dấu, khoảng trắng, ký hiệu). Cần chốt. */
    static final int KEYWORD_MIN_LETTERS = 3;
    /** Từ khóa có chữ Hán, Hiragana hoặc Katakana: 2 chữ đã là một từ (詐欺 "lừa đảo"). Cần chốt. */
    static final int KEYWORD_MIN_CJK = 2;
    /** Các chữ viết liền không cách giữa các từ (như UNSPACED_SCRIPTS của ContentFilter, phần tiếng Nhật/Trung). */
    private static final Set<Character.UnicodeScript> CJK_SCRIPTS = EnumSet.of(Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA);
    static final int KEYWORD_MAX_LENGTH = 100;
    static final String INVALID_LEVEL = "Mức xử lý không hợp lệ.";
    static final String LEVEL_NOT_READY =
            "Chưa đổi được mức xử lý vì cơ sở dữ liệu của máy chủ chưa được cập nhật.";
    /** Chỉ chữ số ASCII; 9 chữ số luôn nằm trong kiểu int. */
    private static final Pattern WHOLE_NUMBER = Pattern.compile("[0-9]{1,9}");

    private final SystemSettingRepository settingRepository;
    private final BannedKeywordRepository keywordRepository;
    private final ActivityLogService logService;
    private final JdbcTemplate jdbc;
    /** Bộ lọc nội dung giữ danh sách từ khóa cấm trong bộ nhớ: báo cho nó khi danh sách đổi. */
    private final ContentFilter contentFilter;
    /** Cột mức xử lý có từ V46: khi chưa có, không câu SQL nào được nhắc tới nó và mọi từ khóa đều là BLOCK. */
    private final ModerationSchema schema;
    /** Số lần mỗi từ khóa đã chặn và giữ nội dung. */
    private final KeywordHits keywordHits;

    /**
     * Dòng có trong cơ sở dữ liệu nhưng không hiện cho Admin và không sửa được: bộ lọc từ khóa không dùng AI
     * (app.moderation.judge.enabled=false), mọi nội dung chờ duyệt do Moderator quyết định.
     */
    private static final Set<String> HIDDEN_SETTINGS = Set.of(SystemSettings.KEYWORD_AI_DECIDE);

    /** Bảng mô tả thông tin tham số cấu hình hiển thị tiếng Việt */
    private static final Map<String, SettingMeta> SETTING_METADATA = new LinkedHashMap<>();

    /**
     * Mô tả một tham số cấu hình. {@code wired}: hệ thống đang đọc tham số này; {@code editable}: Admin được phép sửa.
     * Tham số đang dùng có khoảng giá trị, kể cả khi chỉ xem; tham số chưa áp dụng không có khoảng.
     */
    private record SettingMeta(String label, String group, String description, boolean wired, boolean editable,
                               int min, int max) {

        static SettingMeta applied(String label, String group, String description, int min, int max) {
            return new SettingMeta(label, group, description, true, true, min, max);
        }

        static SettingMeta appliedReadOnly(String label, String group, String description, int min, int max) {
            return new SettingMeta(label, group, description, true, false, min, max);
        }

        static SettingMeta notApplied(String label, String group, String description) {
            return new SettingMeta(label, group, description, false, false, 0, 0);
        }
    }

    // Khoảng giá trị cho phép của các tham số đã áp dụng: cần chốt.
    static {
        // Nhóm: Báo cáo & Kiểm duyệt
        SETTING_METADATA.put("report_hide_threshold", SettingMeta.applied(
                "Ngưỡng ẩn nội dung", "Báo cáo & Kiểm duyệt",
                "Khi số báo cáo vượt quá ngưỡng này, bài viết/bình luận bị tự động ẩn và chuyển mức Khẩn chờ kiểm duyệt",
                1, 100));
        SETTING_METADATA.put("false_report_max", SettingMeta.applied(
                "Số lần báo cáo sai tối đa", "Báo cáo & Kiểm duyệt",
                "Số lần báo cáo sai sự thật tối đa trước khi người dùng bị tạm khóa quyền gửi báo cáo",
                1, 100));
        SETTING_METADATA.put("mute_days", SettingMeta.applied(
                "Số ngày tạm cấm báo cáo", "Báo cáo & Kiểm duyệt",
                "Thời gian tài khoản bị cấm gửi báo cáo sau khi vượt quá số lần báo cáo sai quy định",
                1, 365));
        SETTING_METADATA.put("closed_report_threshold", SettingMeta.applied(
                "Ngưỡng xác nhận đóng cửa", "Báo cáo & Kiểm duyệt",
                "Số lượng người dùng báo cáo một địa điểm đã đóng cửa để địa điểm đó chuyển cho Moderator xem xét",
                1, 100));

        // Nhóm: Giới hạn hoạt động người dùng
        SETTING_METADATA.put("new_account_days", SettingMeta.applied(
                "Thời gian tài khoản mới (ngày)", "Giới hạn hoạt động",
                "Khoảng thời gian kể từ khi đăng ký mà tài khoản chịu các giới hạn đăng tin nghiêm ngặt hơn"
                        + " (0 = không áp giới hạn tài khoản mới)",
                0, 365));
        SETTING_METADATA.put("posts_per_day", SettingMeta.applied(
                "Số bài viết tối đa/ngày", "Giới hạn hoạt động",
                "Giới hạn số bài viết và câu hỏi một tài khoản mới có thể đăng trong một ngày",
                1, 50));
        SETTING_METADATA.put("pins_per_day", SettingMeta.applied(
                "Số ghim địa điểm tối đa/ngày", "Giới hạn hoạt động",
                "Giới hạn số lượng yêu cầu tạo địa điểm mới một tài khoản mới có thể gửi trong một ngày",
                1, 50));
        // Set by the Moderators on their overview ("Duyệt ghim tự động"); same ranges as PinSettingsService
        SETTING_METADATA.put("pin_auto_approve", SettingMeta.appliedReadOnly(
                "Tự động duyệt ghim mới", "Ghim địa điểm (Moderator)",
                "1 = ghim của thành viên đủ điểm lên bản đồ ngay, 0 = mọi ghim chờ Moderator duyệt",
                0, 1));
        SETTING_METADATA.put("pin_auto_min_points", SettingMeta.appliedReadOnly(
                "Điểm tối thiểu để ghim được tự duyệt", "Ghim địa điểm (Moderator)",
                "Thành viên có từ số điểm này trở lên thì ghim mới lên bản đồ ngay, không chờ duyệt",
                0, 100000));
        SETTING_METADATA.put("pin_auto_per_day", SettingMeta.appliedReadOnly(
                "Số ghim tự duyệt tối đa/ngày", "Ghim địa điểm (Moderator)",
                "Mỗi thành viên được tự duyệt tối đa bấy nhiêu ghim một ngày; ghim sau đó chờ Moderator duyệt",
                1, 50));
        SETTING_METADATA.put("videos_per_day", SettingMeta.applied(
                "Số video tải lên tối đa/ngày", "Giới hạn hoạt động",
                "Giới hạn số video một tài khoản mới có thể đăng trong một ngày (0 = không cho đăng video)",
                0, 10));

        // Nhóm: Trợ lý Senpai (feature/assistant): read on every question
        SETTING_METADATA.put("assistant_questions_per_day", SettingMeta.applied(
                "Số câu hỏi Trợ lý tối đa/ngày", "Trợ lý Senpai",
                "Mỗi thành viên được hỏi Trợ lý Senpai tối đa bấy nhiêu câu một ngày (giờ Nhật)",
                1, 200));
        SETTING_METADATA.put("assistant_documents_per_day", SettingMeta.applied(
                "Số lần đọc giấy tờ tối đa/ngày", "Trợ lý Senpai",
                "Mỗi thành viên được nhờ Trợ lý đọc ảnh giấy tờ tiếng Nhật tối đa bấy nhiêu lần một ngày"
                        + " (0 = tắt chức năng đọc giấy tờ)",
                0, 50));
        SETTING_METADATA.put("assistant_keep_days", SettingMeta.applied(
                "Số ngày lưu cuộc trò chuyện với Trợ lý", "Trợ lý Senpai",
                "Cuộc trò chuyện không có tin mới quá số ngày này thì bị xóa hẳn",
                1, 365));

        // Nhóm: Sổ làm thêm (feature/work): read on every request
        SETTING_METADATA.put("work_warn_minutes", SettingMeta.applied(
                "Mức nhắc sắp đạt giới hạn 7 ngày (phút)", "Sổ làm thêm",
                "Sổ làm thêm nhắc thành viên sắp đạt giới hạn 28 giờ khi tổng giờ của 7 ngày đạt từ số phút này trở"
                        + " lên (1440 = 24 giờ)",
                60, 1679));

        // Nhóm: Quản trị & Bảo mật
        SETTING_METADATA.put("max_moderators", SettingMeta.applied(
                "Số lượng Moderator tối đa", "Quản trị & Bảo mật",
                "Giới hạn số lượng tài khoản Moderator hoạt động cùng một thời điểm trong hệ thống",
                1, 3));
        SETTING_METADATA.put("password_min_length", SettingMeta.applied(
                "Độ dài mật khẩu tối thiểu", "Quản trị & Bảo mật",
                "Số ký tự tối thiểu của mật khẩu khi người dùng đăng ký bằng email",
                8, 72));
        SETTING_METADATA.put("lock_attempts", SettingMeta.applied(
                "Số lần đăng nhập sai tối đa", "Quản trị & Bảo mật",
                "Số lần nhập sai mật khẩu liên tiếp trước khi tài khoản bị tạm khóa bảo vệ",
                3, 20));
        SETTING_METADATA.put("lock_minutes", SettingMeta.applied(
                "Thời gian tạm khóa (phút)", "Quản trị & Bảo mật",
                "Thời gian tài khoản bị tạm khóa sau khi vượt quá số lần đăng nhập sai",
                1, 1440));
        SETTING_METADATA.put("email_code_minutes", SettingMeta.applied(
                "Thời hạn mã xác thực email (phút)", "Quản trị & Bảo mật",
                "Thời gian mã 6 số gửi qua email khi đăng ký còn dùng được",
                1, 60));
        SETTING_METADATA.put("email_code_attempts", SettingMeta.applied(
                "Số lần nhập sai mã xác thực", "Quản trị & Bảo mật",
                "Số lần nhập sai mã xác thực email trước khi người dùng phải bấm Gửi lại mã",
                3, 20));
        SETTING_METADATA.put("email_code_resend_seconds", SettingMeta.applied(
                "Thời gian chờ gửi lại mã (giây)", "Quản trị & Bảo mật",
                "Khoảng chờ tối thiểu giữa hai lần gửi mã xác thực đến cùng một hộp thư",
                0, 600));
        SETTING_METADATA.put("register_ticket_minutes", SettingMeta.applied(
                "Thời hạn hoàn tất đăng ký (phút)", "Quản trị & Bảo mật",
                "Thời gian người dùng có để đặt tên và mật khẩu sau khi đã xác thực email",
                5, 1440));
        SETTING_METADATA.put("verify_token_hours", SettingMeta.notApplied(
                "Thời hạn link xác thực email (giờ)", "Quản trị & Bảo mật",
                "Thời gian hết hạn của liên kết xác thực tài khoản qua email"));
        SETTING_METADATA.put("reset_token_minutes", SettingMeta.appliedReadOnly(
                "Thời hạn link đổi mật khẩu (phút)", "Quản trị & Bảo mật",
                "Thời gian hết hạn của liên kết đặt lại mật khẩu gửi qua email", 5, 1440));
        SETTING_METADATA.put("log_keep_days", SettingMeta.applied(
                "Lưu trữ nhật ký (ngày)", "Quản trị & Bảo mật",
                "Nhật ký hoạt động cũ hơn số ngày này được tự động xóa lúc 3:30 mỗi ngày (giờ Nhật)",
                30, 3650));
        SETTING_METADATA.put("proof_keep_days", SettingMeta.applied(
                "Lưu minh chứng tag (ngày)", "Quản trị & Bảo mật",
                "Số ngày một yêu cầu tag chưa được duyệt thì hết hạn và ảnh minh chứng bị xóa",
                1, 60));
        SETTING_METADATA.put("removed_keep_days", SettingMeta.applied(
                "Lưu dữ liệu đã xóa (ngày)", "Quản trị & Bảo mật",
                "Thời gian lưu giữ dữ liệu bị xóa mềm trước khi loại bỏ vĩnh viễn",
                1, 365));

        // Nhóm: Đề xuất & Bản đồ
        SETTING_METADATA.put("featured_top_n", SettingMeta.applied(
                "Số bài viết nổi bật", "Đề xuất & Bản đồ",
                "Số bài nổi bật của tuần và của tháng hiển thị ở Blog và trang chủ",
                1, 3));
        SETTING_METADATA.put("featured_min_score", SettingMeta.applied(
                "Điểm tối thiểu bài nổi bật", "Đề xuất & Bản đồ",
                "Điểm tương tác tối thiểu để bài viết đủ điều kiện xét nổi bật",
                0, 1000));
        // "Đánh giá từ cộng đồng" (feature/blog Ratings): from 3, so one or two ratings never show (RT-04); a 1 or 2
        // stored before is read as 3 (Ratings.minCount)
        SETTING_METADATA.put("rating_min_count", SettingMeta.applied(
                "Số lượt đánh giá tối thiểu để hiện điểm sao", "Đề xuất & Bản đồ",
                "Bài viết, bình luận và câu trả lời chỉ hiện điểm trung bình của cộng đồng khi có từ số lượt đánh giá"
                        + " này trở lên",
                3, 20));
        SETTING_METADATA.put("duplicate_warn_radius_m", SettingMeta.notApplied(
                "Bán kính cảnh báo trùng (mét)", "Đề xuất & Bản đồ",
                "Khoảng cách tối thiểu giữa 2 địa điểm để phát hiện trùng lặp tiềm năng"));
        SETTING_METADATA.put("merge_suggest_radius_m", SettingMeta.notApplied(
                "Bán kính đề xuất gộp (mét)", "Đề xuất & Bản đồ",
                "Khoảng cách gợi ý moderator gộp hai địa điểm giống nhau"));
    }

    public AdminConfigService(SystemSettingRepository settingRepository,
                              BannedKeywordRepository keywordRepository,
                              ActivityLogService logService,
                              JdbcTemplate jdbc,
                              ContentFilter contentFilter,
                              ModerationSchema schema,
                              KeywordHits keywordHits) {
        this.settingRepository = settingRepository;
        this.keywordRepository = keywordRepository;
        this.logService = logService;
        this.jdbc = jdbc;
        this.contentFilter = contentFilter;
        this.schema = schema;
        this.keywordHits = keywordHits;
    }

    /**
     * Giá trị một tham số đã áp dụng, giữ trong khoảng cho phép của nó (cho nơi đọc tham số trong feature admin, phòng
     * khi giá trị trong cơ sở dữ liệu bị sửa ngoài trang quản trị). Tham số không có trong bảng: giữ nguyên.
     */
    static int clampToRange(String settingKey, int value) {
        SettingMeta meta = SETTING_METADATA.get(settingKey);
        if (meta == null || !meta.wired()) {
            return value;
        }
        return Math.max(meta.min(), Math.min(meta.max(), value));
    }

    /**
     * Lấy danh sách cấu hình hệ thống (trừ {@link #HIDDEN_SETTINGS}) kèm nhóm, mô tả chi tiết và trạng thái áp dụng.
     */
    @Transactional(readOnly = true)
    public List<SystemSettingItem> getAllSettings() {
        List<SystemSetting> list = settingRepository.findAll();
        List<SystemSettingItem> results = new ArrayList<>();

        for (SystemSetting setting : list) {
            String key = setting.getSettingKey();
            if (HIDDEN_SETTINGS.contains(key)) {
                continue;
            }
            SettingMeta meta = SETTING_METADATA.get(key);
            String label = meta != null ? meta.label() : key;
            String group = meta != null ? meta.group() : "Khác";
            String description = meta != null ? meta.description() : "";
            boolean wired = meta != null && meta.wired();
            boolean editable = meta != null && meta.editable();

            results.add(new SystemSettingItem(
                    key,
                    setting.getSettingValue(),
                    label,
                    group,
                    description,
                    setting.getUpdatedAt(),
                    wired,
                    editable,
                    wired ? meta.min() : null,
                    wired ? meta.max() : null
            ));
        }
        return results;
    }

    /**
     * Cập nhật một tham số cấu hình hệ thống và ghi nhận kiểm toán.
     * Dòng cấu hình được khóa trước mọi thao tác khác (cùng thứ tự khóa với {@link AdminUserService}: system_settings
     * trước users), nên hai lần sửa cùng lúc chạy lần lượt.
     */
    @Transactional
    public void updateSetting(String settingKey, String newValue, AppUserPrincipal me) {
        if (settingKey == null || settingKey.isBlank()) {
            throw ApiException.badRequest("Mã cấu hình không được để trống.");
        }

        List<String> current = jdbc.query(
                "SELECT setting_value FROM system_settings WHERE setting_key = ? FOR UPDATE",
                (rs, rowNum) -> rs.getString(1), settingKey);
        if (current.isEmpty()) {
            throw ApiException.badRequest("Không tìm thấy cấu hình với mã: " + settingKey);
        }
        String value = checkedValue(settingKey, newValue);

        String oldValue = current.get(0);
        if (oldValue.equals(value)) {
            return; // Không đổi
        }

        Long actorId = me != null ? me.id() : null;
        jdbc.update("UPDATE system_settings SET setting_value = ?, updated_by = ?, updated_at = ? WHERE setting_key = ?",
                value, actorId, Timestamp.from(Instant.now()), settingKey);

        // Ghi nhận nhật ký kiểm toán
        logService.recordLog(
                actorId,
                "SETTING_UPDATE",
                "SETTING",
                null,
                Map.of(settingKey, oldValue),
                Map.of(settingKey, value),
                "Cập nhật cấu hình [" + labelOf(settingKey) + "] từ \"" + oldValue + "\" thành \"" + value + "\""
        );
    }

    /**
     * Giá trị mới đã kiểm tra, ở dạng chuẩn ("007" → "7"): bỏ khoảng trắng hai đầu, chỉ chữ số ASCII (không "+", không
     * chữ số toàn chiều rộng), trong khoảng cho phép; sai thì 400 nêu khoảng đó.
     */
    static String checkedValue(String settingKey, String raw) {
        SettingMeta meta = SETTING_METADATA.get(settingKey);
        if (meta == null || !meta.wired()) {
            throw ApiException.badRequest(NOT_APPLIED);
        }
        if (!meta.editable()) {
            throw ApiException.badRequest("Cài đặt này đang được quản lý ở chức năng khác; Admin chỉ được xem.");
        }
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            throw ApiException.badRequest("Giá trị cấu hình không được để trống.");
        }
        String range = "Giá trị của “" + meta.label() + "” phải là số nguyên từ " + meta.min() + " đến "
                + meta.max() + ".";
        if (!WHOLE_NUMBER.matcher(text).matches()) {
            throw ApiException.badRequest(range);
        }
        int value = Integer.parseInt(text);
        if (value < meta.min() || value > meta.max()) {
            throw ApiException.badRequest(range);
        }
        return Integer.toString(value);
    }

    /**
     * Lấy danh sách từ khóa cấm, có hỗ trợ tìm kiếm theo chuỗi con.
     */
    @Transactional(readOnly = true)
    public List<BannedKeywordItem> getBannedKeywords(String search) {
        if (search == null || search.isBlank()) {
            return keywordItems("");
        }
        return keywordItems(" WHERE bk.keyword LIKE ?",
                "%" + AdminUserService.escapeLike(search.trim().toLowerCase(Locale.ROOT)) + "%");
    }

    /** Các từ khóa thỏa điều kiện (mới nhất trước) cùng mức xử lý và số lần chặn, giữ trong 30 ngày qua. */
    private List<BannedKeywordItem> keywordItems(String where, Object... args) {
        Map<Long, Hits> hits = keywordHits.last30Days();
        return jdbc.query("SELECT bk.id, bk.keyword, u.display_name AS creator_name, bk.created_at, "
                + levelColumn(schema.ready(), "bk.") + " AS level FROM banned_keywords bk"
                + " LEFT JOIN users u ON u.id = bk.created_by" + where
                + " ORDER BY bk.created_at DESC, bk.id DESC", (rs, rowNum) -> {
            Hits counted = hits.getOrDefault(rs.getLong("id"), new Hits(0, 0));
            return new BannedKeywordItem(
                    rs.getLong("id"),
                    rs.getString("keyword"),
                    rs.getString("creator_name") != null ? rs.getString("creator_name") : "Hệ thống",
                    toInstant(rs.getTimestamp("created_at")),
                    rs.getString("level"),
                    counted.blocked(),
                    counted.held());
        }, args);
    }

    /** Cột mức xử lý trong câu SELECT; cơ sở dữ liệu chưa có V46 thì mọi từ khóa đều là BLOCK. */
    private static String levelColumn(boolean ready, String alias) {
        return ready ? alias + "level" : "'" + Level.BLOCK + "'";
    }

    /**
     * Thêm một từ khóa cấm mới vào danh mục kiểm duyệt.
     * Từ khóa phải có ít nhất {@value #KEYWORD_MIN_LETTERS} chữ cái/chữ số, hoặc {@value #KEYWORD_MIN_CJK} chữ khi có
     * chữ Hán/Hiragana/Katakana (một chữ "a" sẽ chặn gần hết bài viết, còn "!!!" không bao giờ khớp). Từ khóa không
     * được trùng một từ khóa đã có khi viết thường và bỏ khoảng trắng, ký hiệu nhưng giữ dấu ("vay-nóng" trùng
     * "vay nóng"; "vậy nóng" và "vay nong" là từ khác), như bộ lọc phân biệt chúng.
     * Cột keyword là UNIQUE theo utf8mb4_0900_as_ci (không phân biệt hoa/thường, có phân biệt dấu); kiểm tra trong Java
     * bổ sung quy tắc bỏ khoảng trắng/ký hiệu trước khi lưu.
     *
     * @param rawLevel BLOCK hoặc REVIEW; null = BLOCK
     */
    @Transactional
    public BannedKeywordItem addBannedKeyword(String rawKeyword, String rawLevel, AppUserPrincipal me) {
        Level level = rawLevel == null ? Level.BLOCK : checkedLevel(rawLevel);
        String cleanKeyword = checkedKeyword(rawKeyword);
        assertKeywordNotDuplicate(cleanKeyword, null);
        assertKeywordCanBeFound(cleanKeyword);
        boolean ready = schema.ready();
        if (!ready && level != Level.BLOCK) {
            throw levelNotReady();
        }

        Long creatorId = me != null ? me.id() : null;
        BannedKeyword saved;
        try {
            saved = keywordRepository.saveAndFlush(new BannedKeyword(cleanKeyword, creatorId));
        } catch (DataIntegrityViolationException e) {
            // Một Admin khác vừa thêm đúng từ này
            throw duplicateKeyword(cleanKeyword);
        }
        if (level != Level.BLOCK) {        // cột có mặc định BLOCK; entity không khai báo cột này vì có thể chưa có
            jdbc.update("UPDATE banned_keywords SET level = ? WHERE id = ?", level.name(), saved.getId());
        }
        contentFilter.keywordsChanged();   // bộ lọc đọc lại danh sách ngay ở bài đăng sau

        logService.recordLog(
                creatorId,
                "KEYWORD_ADD",
                "BANNED_KEYWORD",
                saved.getId(),
                null,
                logValue(cleanKeyword, level, ready),
                "Thêm từ khóa cấm mới: \"" + cleanKeyword + "\"" + (ready ? ", mức " + levelName(level) : "")
        );

        String creatorName = me != null ? me.displayName() : "Hệ thống";
        return new BannedKeywordItem(saved.getId(), saved.getKeyword(), creatorName, saved.getCreatedAt(),
                level.name(), 0, 0);
    }

    /**
     * Xóa một từ khóa cấm khỏi danh mục kiểm duyệt.
     */
    @Transactional
    public void deleteBannedKeyword(Long id, AppUserPrincipal me) {
        if (id == null) {
            throw ApiException.badRequest("ID từ khóa không hợp lệ.");
        }

        BannedKeyword kw = keywordRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "Không tìm thấy từ khóa cấm với ID: " + id));

        // Một Admin khác (hoặc tab khác) có thể vừa xóa đúng từ này: khi đó không còn gì để xóa, báo như từ không có
        if (jdbc.update("DELETE FROM banned_keywords WHERE id = ?", id) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy từ khóa cấm với ID: " + id);
        }
        contentFilter.keywordsChanged();

        logService.recordLog(
                me != null ? me.id() : null,
                "KEYWORD_DELETE",
                "BANNED_KEYWORD",
                id,
                Map.of("keyword", kw.getKeyword()),
                null,
                "Xóa từ khóa cấm khỏi danh mục: \"" + kw.getKeyword() + "\""
        );
    }

    /**
     * Sửa chữ, mức xử lý của một từ khóa cấm. Chữ mới dùng đúng các kiểm tra của việc thêm (độ dài, số chữ tối thiểu,
     * không trùng từ khóa khác, bộ lọc tìm được); từ khóa được sửa không tính là trùng với chính nó. Chữ như cũ thì
     * không kiểm tra lại, để đổi được mức của cả từ có từ trước các kiểm tra này. Dòng bị khóa trước khi đọc, nên hai
     * Admin sửa cùng một từ khóa chạy lần lượt.
     *
     * @param rawLevel BLOCK hoặc REVIEW; null = giữ mức cũ
     * @return từ khóa sau khi sửa, hoặc null nếu chữ và mức đều như cũ (không ghi gì)
     */
    @Transactional
    public BannedKeywordItem updateBannedKeyword(Long id, String rawKeyword, String rawLevel, AppUserPrincipal me) {
        if (id == null) {
            throw ApiException.badRequest("ID từ khóa không hợp lệ.");
        }
        Level wanted = rawLevel == null ? null : checkedLevel(rawLevel);
        boolean ready = schema.ready();
        List<StoredKeyword> current = jdbc.query("SELECT keyword, " + levelColumn(ready, "")
                        + " FROM banned_keywords WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new StoredKeyword(rs.getString(1), Level.valueOf(rs.getString(2))), id);
        if (current.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND,
                    "Không tìm thấy từ khóa cấm với ID: " + id);
        }
        String oldKeyword = current.get(0).keyword();
        Level oldLevel = current.get(0).level();
        boolean sameKeyword = rawKeyword != null && (rawKeyword.trim().equals(oldKeyword)
                || rawKeyword.trim().toLowerCase(Locale.ROOT).equals(oldKeyword));
        String newKeyword = sameKeyword ? oldKeyword : checkedKeyword(rawKeyword);
        Level newLevel = wanted == null ? oldLevel : wanted;
        if (sameKeyword && newLevel == oldLevel) {
            return null;
        }
        if (!sameKeyword) {
            assertKeywordNotDuplicate(newKeyword, id);
            assertKeywordCanBeFound(newKeyword);
        }
        if (newLevel != oldLevel && !ready) {
            throw levelNotReady();
        }

        if (!sameKeyword) {
            jdbc.update("UPDATE banned_keywords SET keyword = ? WHERE id = ?", newKeyword, id);
        }
        if (newLevel != oldLevel) {
            jdbc.update("UPDATE banned_keywords SET level = ? WHERE id = ?", newLevel.name(), id);
        }
        contentFilter.keywordsChanged();

        String levelChange = "từ " + levelName(oldLevel) + " thành " + levelName(newLevel);
        String description = sameKeyword
                ? "Đổi mức xử lý của từ khóa cấm \"" + oldKeyword + "\" " + levelChange
                : "Sửa từ khóa cấm từ \"" + oldKeyword + "\" thành \"" + newKeyword + "\""
                        + (newLevel == oldLevel ? "" : ", đổi mức xử lý " + levelChange);
        logService.recordLog(me != null ? me.id() : null, "KEYWORD_UPDATE", "BANNED_KEYWORD", id,
                logValue(oldKeyword, oldLevel, ready), logValue(newKeyword, newLevel, ready), description);

        return keywordItems(" WHERE bk.id = ?", id).get(0);
    }

    /** Một dòng của banned_keywords trước khi sửa. */
    private record StoredKeyword(String keyword, Level level) {
    }

    /** Mức xử lý trong yêu cầu: đúng BLOCK hoặc REVIEW, khác thì 400. */
    private static Level checkedLevel(String rawLevel) {
        for (Level level : Level.values()) {
            if (level.name().equals(rawLevel)) {
                return level;
            }
        }
        throw ApiException.badRequest(INVALID_LEVEL);
    }

    private static ApiException levelNotReady() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, LEVEL_NOT_READY);
    }

    /** Tên mức như trên trang quản trị. */
    private static String levelName(Level level) {
        return level == Level.BLOCK ? "Chặn" : "Chờ duyệt";
    }

    /** Giá trị cũ/mới của nhật ký; cơ sở dữ liệu chưa có mức xử lý thì không ghi mức. */
    private static Map<String, String> logValue(String keyword, Level level, boolean ready) {
        Map<String, String> value = new LinkedHashMap<>();
        value.put("keyword", keyword);
        if (ready) {
            value.put("level", level.name());
        }
        return value;
    }

    /**
     * 400 khi chính bộ lọc không tìm thấy từ khóa này trong câu chỉ gồm từ khóa: nó là, hoặc nằm trong, một cụm từ
     * thông thường mà bộ lọc luôn bỏ qua ("nhà thờ"), nên lưu vào danh sách cũng không bao giờ có tác dụng.
     */
    private static void assertKeywordCanBeFound(String cleanKeyword) {
        if (!KeywordCheck.findsItself(cleanKeyword)) {
            throw ApiException.badRequest("Từ khóa “" + cleanKeyword + "” sẽ không bao giờ có tác dụng vì bộ lọc coi đó"
                    + " là cụm từ thông thường và luôn bỏ qua. Hãy nhập cụm từ cụ thể hơn.");
        }
    }

    /**
     * Từ khóa đã kiểm tra, ở dạng lưu (cắt khoảng trắng đầu cuối, chữ thường): không rỗng, không quá
     * {@value #KEYWORD_MAX_LENGTH} ký tự, có đủ chữ cái/chữ số để không chặn nhầm. Sai thì 400.
     */
    static String checkedKeyword(String rawKeyword) {
        if (rawKeyword == null || rawKeyword.isBlank()) {
            throw ApiException.badRequest("Từ khóa không được để trống.");
        }
        String cleanKeyword = rawKeyword.trim().toLowerCase(Locale.ROOT);
        if (cleanKeyword.length() > KEYWORD_MAX_LENGTH) {
            throw ApiException.badRequest("Từ khóa không được vượt quá " + KEYWORD_MAX_LENGTH + " ký tự.");
        }
        String squashed = VietnameseText.squash(cleanKeyword);
        if (squashed.isEmpty()) {
            throw ApiException.badRequest("Từ khóa phải có chữ hoặc số.");
        }
        int letters = squashed.codePointCount(0, squashed.length());
        if (squashed.codePoints().anyMatch(cp -> CJK_SCRIPTS.contains(Character.UnicodeScript.of(cp)))) {
            if (letters < KEYWORD_MIN_CJK) {
                throw ApiException.badRequest(
                        "Từ khóa tiếng Nhật hoặc tiếng Trung phải có ít nhất " + KEYWORD_MIN_CJK + " chữ.");
            }
        } else if (letters < KEYWORD_MIN_LETTERS) {
            throw ApiException.badRequest("Từ khóa phải có ít nhất " + KEYWORD_MIN_LETTERS + " chữ cái hoặc chữ số.");
        }
        return cleanKeyword;
    }

    /**
     * 400 khi từ khóa trùng một từ khóa khác (trừ dòng {@code ignoreId} đang được sửa): trùng khi bỏ khoảng trắng và
     * ký hiệu nhưng giữ dấu, hoặc trùng theo collation của cột (không phân biệt hoa/thường, có phân biệt dấu). Báo trước,
     * nêu đúng từ khóa đã có, thay vì để câu INSERT/UPDATE bị cơ sở dữ liệu từ chối.
     */
    private void assertKeywordNotDuplicate(String cleanKeyword, Long ignoreId) {
        long skip = ignoreId == null ? -1 : ignoreId;
        String sameWords = VietnameseText.squashKeepingMarks(cleanKeyword);
        for (String existing : jdbc.queryForList(
                "SELECT keyword FROM banned_keywords WHERE id <> ? ORDER BY id", String.class, skip)) {
            if (VietnameseText.squashKeepingMarks(existing).equals(sameWords)) {
                throw duplicateKeyword(existing);
            }
        }
        List<String> sameInDatabase = jdbc.queryForList(
                "SELECT keyword FROM banned_keywords WHERE keyword = ? AND id <> ? LIMIT 1", String.class,
                cleanKeyword, skip);
        if (!sameInDatabase.isEmpty()) {
            throw duplicateKeyword(sameInDatabase.get(0));
        }
    }

    /** Khoảng giá trị {min, max} của một tham số đã áp dụng; null nếu tham số chưa áp dụng hoặc không có. */
    static int[] rangeOf(String settingKey) {
        SettingMeta meta = SETTING_METADATA.get(settingKey);
        return meta == null || !meta.wired() ? null : new int[]{meta.min(), meta.max()};
    }

    /** Nhãn tiếng Việt của một tham số (khóa nếu không có mô tả). */
    public static String labelOf(String settingKey) {
        SettingMeta meta = SETTING_METADATA.get(settingKey);
        return meta == null ? settingKey : meta.label();
    }

    /** Mô tả của một tham số (rỗng nếu không có). */
    static String descriptionOf(String settingKey) {
        SettingMeta meta = SETTING_METADATA.get(settingKey);
        return meta == null ? "" : meta.description();
    }

    private static ApiException duplicateKeyword(String existing) {
        return ApiException.badRequest("Từ khóa này trùng với “" + existing + "” đã có.");
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
