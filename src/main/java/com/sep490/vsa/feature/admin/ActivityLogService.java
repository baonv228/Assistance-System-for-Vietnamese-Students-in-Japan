package com.sep490.vsa.feature.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.admin.AdminDtos.ActivityLogItem;
import com.sep490.vsa.feature.admin.AdminDtos.PageResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dịch vụ ghi nhận và tra cứu nhật ký kiểm toán hệ thống.
 * Mọi thao tác quan trọng của quản trị viên (đổi vai trò, khóa tài khoản, sửa cấu hình, đổi từ khóa cấm)
 * đều được ghi lại để phục vụ việc kiểm tra và bảo mật.
 * Mỗi sự kiện của một địa điểm (thành viên cắm ghim hay thêm địa điểm OpenStreetMap, Moderator duyệt, sửa, gỡ, gộp,
 * đánh dấu không trùng…) cũng là một dòng ở đây với target PLACE; dòng có {@code history_detail} là một dòng của tab
 * "Lịch sử" của địa điểm (block K5, thay cho ba bảng lịch sử địa điểm, gộp địa điểm và cặp không trùng trước đây).
 * Nhật ký cũ hơn log_keep_days ngày được xóa tự động lúc 3:30 mỗi ngày (giờ Nhật), trừ các dòng PLACE: lịch sử của
 * địa điểm được giữ mãi như bảng lịch sử địa điểm trước đây.
 */
@Service
public class ActivityLogService {

    private static final Logger log = LoggerFactory.getLogger(ActivityLogService.class);

    /**
     * Một lần đăng nhập của Admin, Moderator hoặc Biên tập viên (SessionSignIn). Trang nhật ký hiện đủ; hai danh sách
     * "hoạt động gần đây" bỏ qua, để vài lần đăng nhập không đẩy hết việc đã làm ra khỏi 10 dòng.
     */
    public static final String SIGN_IN = "SIGN_IN";

    /** Cột description là VARCHAR(1000). */
    static final int DESCRIPTION_MAX = 1000;
    /** Trang lớn nhất được đọc: số trang quá lớn không làm OFFSET bị tràn số. */
    static final int MAX_PAGE = 100_000;
    /** Mặc định của log_keep_days khi thiếu cấu hình (bằng giá trị khởi tạo trong V1). */
    static final int LOG_KEEP_DEFAULT_DAYS = 90;
    /** Số dòng xóa trong mỗi giao dịch ngắn của việc dọn nhật ký. */
    static final int PURGE_BATCH = 1000;
    /** Vai trò lọc đúng tên ở trang nhật ký (ngoài STAFF). */
    private static final Set<String> ROLE_FILTERS = Set.of("ADMIN", "MODERATOR", "ACADEMIC_MANAGER", "USER");

    private final ActivityLogRepository logRepository;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final SystemSettings settings;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ActivityLogService(ActivityLogRepository logRepository, JdbcTemplate jdbc, ObjectMapper objectMapper,
                              SystemSettings settings, PlatformTransactionManager transactionManager, Clock clock) {
        this.logRepository = logRepository;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.settings = settings;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Ghi nhận một thao tác vào nhật ký kiểm toán. Giá trị cũ/mới được Jackson chuyển thành JSON, nên dấu ", \ hay
     * thẻ HTML trong giá trị được lưu và đọc lại nguyên vẹn; mô tả dài quá 1000 ký tự được cắt bớt.
     *
     * @param actorId     ID của người dùng thực hiện
     * @param action      Mã hành động
     * @param targetType  Loại đối tượng chịu tác động (USER, SETTING, BANNED_KEYWORD)
     * @param targetId    ID đối tượng chịu tác động (nếu có)
     * @param oldValue    Giá trị trước khi thay đổi (null nếu không có)
     * @param newValue    Giá trị sau khi thay đổi (null nếu không có)
     * @param description Mô tả tóm tắt hành động
     */
    @Transactional
    public void recordLog(Long actorId, String action, String targetType, Long targetId,
                          Map<String, ?> oldValue, Map<String, ?> newValue, String description) {
        ActivityLog log = new ActivityLog(actorId, authenticatedActorRole(actorId), action, targetType, targetId,
                jsonValue(oldValue, objectMapper), jsonValue(newValue, objectMapper), cut(description, DESCRIPTION_MAX));
        logRepository.save(log);
    }

    /**
     * Ghi một sự kiện của địa điểm {@code placeId} (target PLACE). {@code history} không null đưa dòng này vào tab
     * "Lịch sử" của địa điểm (cột history_detail, CHECK {@code ck_log_history}: chỉ dòng PLACE, một đối tượng JSON);
     * null cho sự kiện chỉ Admin xem (ví dụ "Vẫn mở cửa, xóa các báo cáo"). Thời điểm được cắt về giây như các dòng
     * của bảng lịch sử địa điểm trước đây, nên thứ tự trong tab giống trước (created_at rồi id).
     *
     * @param actorId     người làm (thành viên cắm ghim, Moderator); vai trò lấy từ phiên đang đăng nhập như
     *                    {@link #recordLog}
     * @param action      mã sự kiện (PIN_CREATED, PLACE_CREATED, PIN_APPROVED, PLACE_MERGED…)
     * @param placeId     địa điểm
     * @param oldValue    giá trị trước (null nếu không có)
     * @param newValue    giá trị sau (null nếu không có)
     * @param history     chi tiết cho tab "Lịch sử" (null: không hiện ở đó)
     * @param description mô tả cho trang nhật ký của Admin, cắt còn 1000 ký tự
     * @param at          thời điểm của sự kiện
     */
    @Transactional
    public void recordPlaceEvent(long actorId, String action, long placeId, Map<String, ?> oldValue,
                                 Map<String, ?> newValue, Map<String, ?> history, String description, Instant at) {
        jdbc.update("""
                INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value,
                                           history_detail, description, created_at)
                VALUES (?, ?, ?, 'PLACE', ?, ?, ?, ?, ?, ?)""",
                actorId, authenticatedActorRole(actorId), action, placeId, jsonValue(oldValue, objectMapper),
                jsonValue(newValue, objectMapper), jsonValue(history, objectMapper), cut(description, DESCRIPTION_MAX),
                Timestamp.from(at.truncatedTo(ChronoUnit.SECONDS)));
    }

    /**
     * Lấy danh sách 10 bản ghi nhật ký hoạt động mới nhất kèm thông tin người thực hiện: chỉ của quản trị, kiểm duyệt
     * và hệ thống (vai trò khác USER hoặc chưa lưu), không gồm việc thành viên cắm ghim hay thêm địa điểm, cũng không
     * gồm các lần đăng nhập.
     */
    @Transactional(readOnly = true)
    public List<ActivityLogItem> getRecentLogs(int limit) {
        String sql = """
            SELECT l.id, l.actor_id, l.actor_role, u.display_name, u.email, l.action, l.target_type,
                   l.target_id, l.old_value, l.new_value, l.description, l.created_at
            FROM activity_logs l
            LEFT JOIN users u ON u.id = l.actor_id
            WHERE (l.actor_role IS NULL OR l.actor_role <> 'USER') AND l.action <> ?
            ORDER BY l.created_at DESC, l.id DESC
            LIMIT ?
        """;
        return jdbc.query(sql, ActivityLogService::mapRow, SIGN_IN, limit);
    }

    /**
     * Nhật ký liên quan tới một người dùng: người đó là người thực hiện hoặc là đối tượng (target_type USER), mới nhất
     * trước. Dùng cho phần "hoạt động gần đây" ở chi tiết tài khoản, nơi đã có dòng "Đăng nhập gần nhất" nên các lần
     * đăng nhập không lặp lại ở đây.
     */
    @Transactional(readOnly = true)
    public List<ActivityLogItem> getRecentLogsForUser(long userId, int limit) {
        String sql = """
            SELECT l.id, l.actor_id, l.actor_role, u.display_name, u.email, l.action, l.target_type,
                   l.target_id, l.old_value, l.new_value, l.description, l.created_at
            FROM activity_logs l
            LEFT JOIN users u ON u.id = l.actor_id
            WHERE (l.actor_id = ? OR (l.target_type = 'USER' AND l.target_id = ?)) AND l.action <> ?
            ORDER BY l.created_at DESC, l.id DESC
            LIMIT ?
        """;
        return jdbc.query(sql, ActivityLogService::mapRow, userId, userId, SIGN_IN, limit);
    }

    /** Một dòng của truy vấn nhật ký (đã nối với người thực hiện) thành bản ghi trả về. */
    private static ActivityLogItem mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ActivityLogItem(
                rs.getLong("id"),
                rs.getObject("actor_id") != null ? rs.getLong("actor_id") : null,
                rs.getString("display_name") != null ? rs.getString("display_name") : "Hệ thống",
                rs.getString("email") != null ? rs.getString("email") : "-",
                rs.getString("actor_role"),
                rs.getString("action"),
                rs.getString("target_type"),
                rs.getObject("target_id") != null ? rs.getLong("target_id") : null,
                rs.getString("old_value"),
                rs.getString("new_value"),
                rs.getString("description"),
                toInstant(rs.getTimestamp("created_at")));
    }

    /**
     * Truy vấn nhật ký hoạt động có phân trang và lọc theo loại hành vi.
     * Thứ tự created_at rồi id (mới trước) cố định, nên các bản ghi cùng giây không nhảy giữa các trang.
     */
    @Transactional(readOnly = true)
    public PageResult<ActivityLogItem> getLogs(int page, int size, String action) {
        return getLogs(page, size, action, null);
    }

    /**
     * Như {@link #getLogs(int, int, String)}, lọc thêm theo vai trò của người làm lúc ghi ({@code actor_role}):
     * STAFF = quản trị, kiểm duyệt, biên tập viên và hệ thống (vai trò khác USER hoặc chưa lưu); ADMIN, MODERATOR,
     * ACADEMIC_MANAGER, USER = đúng vai trò đó; trống hoặc giá trị khác = không lọc.
     */
    @Transactional(readOnly = true)
    public PageResult<ActivityLogItem> getLogs(int page, int size, String action, String role) {
        int pageNumber = Math.max(1, Math.min(MAX_PAGE, page));
        int pageSize = Math.max(1, Math.min(100, size));
        long offset = (long) (pageNumber - 1) * pageSize;

        StringBuilder whereClause = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (action != null && !action.isBlank()) {
            whereClause.append(" AND l.action = ? ");
            params.add(action.trim());
        }
        String actorRole = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (actorRole.equals("STAFF")) {
            whereClause.append(" AND (l.actor_role IS NULL OR l.actor_role <> 'USER') ");
        } else if (ROLE_FILTERS.contains(actorRole)) {
            whereClause.append(" AND l.actor_role = ? ");
            params.add(actorRole);
        }

        String countSql = "SELECT COUNT(*) FROM activity_logs l " + whereClause;
        Long totalObj = jdbc.queryForObject(countSql, Long.class, params.toArray());
        long total = totalObj != null ? totalObj : 0;

        String selectSql = """
            SELECT l.id, l.actor_id, l.actor_role, u.display_name, u.email, l.action, l.target_type,
                   l.target_id, l.old_value, l.new_value, l.description, l.created_at
            FROM activity_logs l
            LEFT JOIN users u ON u.id = l.actor_id
        """ + whereClause + " ORDER BY l.created_at DESC, l.id DESC LIMIT ? OFFSET ? ";

        params.add(pageSize);
        params.add(offset);

        List<ActivityLogItem> items = jdbc.query(selectSql, ActivityLogService::mapRow, params.toArray());

        int totalPages = (int) Math.ceil((double) total / pageSize);
        return new PageResult<>(items, pageNumber, pageSize, total, totalPages);
    }

    /**
     * Dọn nhật ký: xóa các bản ghi cũ hơn log_keep_days ngày (không dưới 30 ngày, xem
     * {@link AdminConfigService#clampToRange}), trừ các dòng target PLACE (lịch sử địa điểm, các cặp "không trùng":
     * giữ mãi). Xóa từng đợt {@value #PURGE_BATCH} dòng, mỗi đợt một giao dịch ngắn, nên không giữ khóa bảng lâu.
     */
    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Tokyo")
    public void purgeOldLogs() {
        int keepDays = AdminConfigService.clampToRange(SystemSettings.LOG_KEEP_DAYS,
                settings.getInt(SystemSettings.LOG_KEEP_DAYS, LOG_KEEP_DEFAULT_DAYS));
        Timestamp before = Timestamp.from(clock.instant().minus(Duration.ofDays(keepDays)));
        int total = 0;
        int removed;
        do {
            removed = tx.execute(status -> jdbc.update(
                    "DELETE FROM activity_logs WHERE created_at < ? AND (target_type IS NULL OR target_type <> 'PLACE') "
                            + "ORDER BY id LIMIT " + PURGE_BATCH, before));
            total += removed;
        } while (removed == PURGE_BATCH);
        log.info("Activity log clean-up: {} rows older than {} days removed", total, keepDays);
    }

    /** {@code text} cắt còn tối đa {@code max} ký tự, không cắt đôi một ký tự ngoài BMP (emoji). */
    static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end);
    }

    static String jsonValue(Map<String, ?> value, ObjectMapper objectMapper) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Activity log value is not JSON-serialisable", e);
        }
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    /** The audit row keeps only the role in the current authenticated principal, never a later account role. */
    private static String authenticatedActorRole(Long actorId) {
        if (actorId == null) {
            return null;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal actor
                && actorId.equals(actor.id())) {
            return actor.role();
        }
        return null;
    }
}
