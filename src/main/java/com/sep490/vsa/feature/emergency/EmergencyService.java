package com.sep490.vsa.feature.emergency;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.emergency.EmergencyDtos.AdminContact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.AdminList;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Category;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Contact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Group;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Limits;
import com.sep490.vsa.feature.emergency.EmergencyDtos.OrderRequest;
import com.sep490.vsa.feature.emergency.EmergencyDtos.OrderResult;
import com.sep490.vsa.feature.emergency.EmergencyDtos.PublicList;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Saved;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Write;
import com.sep490.vsa.feature.emergency.EmergencyRepository.Row;
import com.sep490.vsa.feature.emergency.EmergencyRepository.Values;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * "Khẩn cấp": the public list of emergency and help numbers and the Admin's management of it
 * ({@code /admin/emergency}). Every number keeps the official page it was read on and the date it was checked.
 * <p>
 * Writes run READ COMMITTED and first lock the whole list in id order ({@link #lockList()}), so two Admins saving at
 * once run one after the other, whatever groups they touch. Every change is written to the activity log (target
 * {@value #LOG_TARGET}); a request that changes nothing writes nothing.
 */
@Service
public class EmergencyService {

    static final String LOG_TARGET = "EMERGENCY_CONTACT";
    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    /** The groups of the page, in the order they are shown. */
    public static final Map<String, String> CATEGORIES = new LinkedHashMap<>();

    static {
        CATEGORIES.put("URGENT", "Gọi ngay");
        CATEGORIES.put("MEDICAL", "Y tế");
        CATEGORIES.put("EMBASSY", "Đại sứ quán và Lãnh sự quán");
        CATEGORIES.put("SUPPORT", "Hỗ trợ người nước ngoài");
        CATEGORIES.put("DISASTER", "Thiên tai");
    }

    static final int NAME_MAX = 120;
    static final int PHONE_MAX = 40;
    static final int DIAL_MAX = 20;
    static final int DESCRIPTION_MAX = 500;
    static final int LANGUAGES_MAX = 120;
    static final int HOURS_MAX = 120;
    static final int REGION_MAX = 200;
    static final int URL_MAX = 2000;
    /** A number derived from the shown one longer than this holds two numbers (E.164 allows 15 digits). */
    static final int DERIVED_DIAL_MAX = 15;
    static final LocalDate OLDEST_CHECK = LocalDate.of(2000, 1, 1);

    static final String INVALID = "Thông tin chưa hợp lệ. Hãy sửa các ô được đánh dấu.";
    static final String NOT_FOUND = "Không tìm thấy số liên hệ này. Có thể nó vừa bị xóa.";
    static final String ORDER_CHANGED = "Danh sách số trong nhóm này vừa thay đổi. Hãy tải lại trang.";
    static final String NO_CHANGE = "Không có thay đổi nào để lưu.";
    static final String DIAL_INVALID = "Hãy nhập số để bấm gọi: chỉ chữ số và #, *, + (ví dụ 0334663311).";
    /** Not an http(s) address with a host, or one holding spaces, quotes or other signs an address never has raw. */
    static final String SOURCE_URL_INVALID = "Đường dẫn không hợp lệ. Hãy dán nguyên địa chỉ của trang, bắt đầu"
            + " bằng https:// hoặc http://.";

    /** Digits, # and *, with an optional + in front. */
    private static final Pattern DIAL = Pattern.compile("\\+?[0-9#*]{2,20}");
    /** What people put between the digits of a phone number (after NFKC: fullwidth signs are ASCII). */
    private static final Pattern DIAL_SEPARATORS = Pattern.compile("[\\s\\-‐‑‒–—―ー.()]+");
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");
    private static final Pattern SPACES = Pattern.compile("[\\p{Cc}\\p{Z}\\s]+");

    /** Labels of the stored fields, for the activity log's description. */
    private static final Map<String, String> FIELD_LABELS = new LinkedHashMap<>();

    static {
        FIELD_LABELS.put("category", "Nhóm");
        FIELD_LABELS.put("name", "Tên");
        FIELD_LABELS.put("phone", "Số hiển thị");
        FIELD_LABELS.put("dial", "Số bấm gọi");
        FIELD_LABELS.put("description", "Mô tả");
        FIELD_LABELS.put("languages", "Ngôn ngữ");
        FIELD_LABELS.put("hours", "Giờ");
        FIELD_LABELS.put("regionNote", "Khu vực");
        FIELD_LABELS.put("sourceUrl", "Trang nguồn");
        FIELD_LABELS.put("verifiedOn", "Ngày kiểm tra");
    }

    private final EmergencyRepository repository;
    private final ActivityLogService logService;
    private final Clock clock;

    public EmergencyService(EmergencyRepository repository, ActivityLogService logService, Clock clock) {
        this.repository = repository;
        this.logService = logService;
        this.clock = clock;
    }

    /** The numbers everyone sees: shown rows only, groups in the page order, empty groups left out. */
    @Transactional(readOnly = true)
    public PublicList publicList() {
        Map<String, List<Contact>> byCategory = new LinkedHashMap<>();
        CATEGORIES.keySet().forEach(code -> byCategory.put(code, new ArrayList<>()));
        for (Row row : repository.findActive()) {
            List<Contact> contacts = byCategory.get(row.category());
            if (contacts != null) {
                contacts.add(new Contact(row.id(), row.name(), row.phone(), row.dial(), row.description(),
                        row.languages(), row.hours(), row.regionNote(), row.sourceUrl(), row.verifiedOn()));
            }
        }
        List<Group> groups = new ArrayList<>();
        byCategory.forEach((code, contacts) -> {
            if (!contacts.isEmpty()) {
                groups.add(new Group(code, CATEGORIES.get(code), List.copyOf(contacts)));
            }
        });
        return new PublicList(groups, repository.lastUpdate());
    }

    /** Every number, shown or hidden, for the Admin page. */
    @Transactional(readOnly = true)
    public AdminList adminList() {
        List<Category> categories = CATEGORIES.entrySet().stream()
                .map(entry -> new Category(entry.getKey(), entry.getValue())).toList();
        return new AdminList(categories, adminContacts(),
                new Limits(NAME_MAX, PHONE_MAX, DIAL_MAX, DESCRIPTION_MAX, LANGUAGES_MAX, HOURS_MAX, REGION_MAX,
                        URL_MAX),
                today());
    }

    /** Adds a number at the end of its group. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminContact create(Write input, AppUserPrincipal me) {
        Values values = validate(input);
        boolean active = input.active() == null || input.active();
        lockList();
        long id = repository.insert(values, repository.nextSortOrder(values.category()), active, actorId(me), now());
        Map<String, Object> state = describe(values);
        state.put("active", active);
        logService.recordLog(actorId(me), "EMERGENCY_CONTACT_CREATED", LOG_TARGET, id, null, state,
                "Thêm số khẩn cấp " + title(values.name(), values.phone()) + " vào nhóm “"
                        + CATEGORIES.get(values.category()) + "”" + (active ? "" : " (đang ẩn)"));
        return adminContact(id);
    }

    /** Changes a number; a new group puts it at the end of that group. Nothing changed = nothing written. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Saved update(long id, Write input, AppUserPrincipal me) {
        Values values = validate(input);
        lockList();
        Row current = existingRow(id);
        Map<String, Object> before = describe(valuesOf(current));
        Map<String, Object> after = describe(values);
        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();
        after.forEach((field, value) -> {
            if (!Objects.equals(before.get(field), value)) {
                oldValues.put(field, before.get(field));
                newValues.put(field, value);
            }
        });
        if (newValues.isEmpty()) {
            return new Saved(false, adminContact(id));
        }
        Integer sortOrder = null;
        if (!current.category().equals(values.category())) {
            sortOrder = repository.nextSortOrder(values.category());
        }
        repository.update(id, values, sortOrder, actorId(me), now());
        List<String> labels = newValues.keySet().stream().map(FIELD_LABELS::get).toList();
        logService.recordLog(actorId(me), "EMERGENCY_CONTACT_UPDATED", LOG_TARGET, id, oldValues, newValues,
                "Sửa số khẩn cấp " + title(values.name(), values.phone()) + ": " + String.join(", ", labels));
        return new Saved(true, adminContact(id));
    }

    /** Shows ({@code true}) or hides a number on the public page. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Saved setActive(long id, Boolean active, AppUserPrincipal me) {
        if (active == null) {
            throw ApiException.badRequest("Hãy cho biết hiện hay ẩn số này.");
        }
        lockList();
        Row current = existingRow(id);
        if (current.active() == active) {
            return new Saved(false, adminContact(id));
        }
        repository.setActive(id, active, actorId(me), now());
        logService.recordLog(actorId(me), active ? "EMERGENCY_CONTACT_SHOWN" : "EMERGENCY_CONTACT_HIDDEN",
                LOG_TARGET, id, Map.of("active", current.active()), Map.of("active", active),
                (active ? "Hiện" : "Ẩn") + " số khẩn cấp " + title(current.name(), current.phone()));
        return new Saved(true, adminContact(id));
    }

    /** Deletes a number for good (hiding keeps it). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(long id, AppUserPrincipal me) {
        lockList();
        Row current = existingRow(id);
        repository.delete(id);
        Map<String, Object> state = describe(valuesOf(current));
        state.put("active", current.active());
        logService.recordLog(actorId(me), "EMERGENCY_CONTACT_DELETED", LOG_TARGET, id, state, null,
                "Xóa số khẩn cấp " + title(current.name(), current.phone()) + " khỏi nhóm “"
                        + CATEGORIES.get(current.category()) + "”");
    }

    /**
     * Puts the numbers of one group in a new order. {@code ids} must hold every number of the group (hidden ones
     * too) exactly once; otherwise the list changed meanwhile (409).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderResult reorder(OrderRequest request, AppUserPrincipal me) {
        String category = request == null ? null : request.category();
        if (category == null || !CATEGORIES.containsKey(category)) {
            throw ApiException.badRequest("Nhóm không hợp lệ.");
        }
        List<Long> wanted = request.ids();
        if (wanted == null || wanted.stream().anyMatch(Objects::isNull)) {
            throw ApiException.badRequest("Danh sách số không hợp lệ.");
        }
        lockList();
        List<Long> current = repository.groupIds(category);
        if (wanted.size() != current.size() || new HashSet<>(wanted).size() != wanted.size()
                || !new HashSet<>(wanted).equals(new HashSet<>(current))) {
            throw ApiException.conflict(ORDER_CHANGED);
        }
        if (wanted.equals(current)) {
            return new OrderResult(false, adminContacts());
        }
        Instant now = now();
        for (int i = 0; i < wanted.size(); i++) {
            repository.setSortOrder(wanted.get(i), (i + 1) * 10, actorId(me), now);
        }
        logService.recordLog(actorId(me), "EMERGENCY_CONTACT_REORDERED", LOG_TARGET, null,
                Map.of("category", category, "ids", current), Map.of("category", category, "ids", wanted),
                "Sắp xếp lại các số trong nhóm “" + CATEGORIES.get(category) + "”");
        return new OrderResult(true, adminContacts());
    }

    /**
     * Checks and tidies what the Admin sent. Every problem is reported at once in {@code fields} (400); nothing is
     * stored then.
     */
    Values validate(Write input) {
        Write in = input == null ? new Write(null, null, null, null, null, null, null, null, null, null, null)
                : input;
        Map<String, String> errors = new LinkedHashMap<>();

        String category = tidy(in.category());
        if (category == null || !CATEGORIES.containsKey(category)) {
            errors.put("category", "Hãy chọn nhóm.");
        }
        String name = required(in.name(), NAME_MAX, "name", "Hãy nhập tên.", "Tên", errors);
        String phone = required(in.phone(), PHONE_MAX, "phone", "Hãy nhập số điện thoại hiển thị.",
                "Số hiển thị", errors);
        if (phone != null && phone.chars().noneMatch(Character::isDigit)) {
            errors.put("phone", "Số điện thoại hiển thị phải có chữ số.");
        }
        String dial = dialOf(in.dial(), phone);
        if (dial == null) {
            if (!errors.containsKey("phone") || tidy(in.dial()) != null) {
                errors.put("dial", DIAL_INVALID);
            }
        }
        String description = optional(in.description(), DESCRIPTION_MAX, "description", "Mô tả", errors);
        String languages = optional(in.languages(), LANGUAGES_MAX, "languages", "Ngôn ngữ", errors);
        String hours = optional(in.hours(), HOURS_MAX, "hours", "Giờ hoạt động", errors);
        String regionNote = optional(in.regionNote(), REGION_MAX, "regionNote", "Ghi chú khu vực", errors);

        String sourceUrl = tidy(in.sourceUrl());
        if (sourceUrl == null) {
            errors.put("sourceUrl", "Hãy nhập trang nguồn chính thức của số này.");
        } else if (sourceUrl.length() > URL_MAX) {
            errors.put("sourceUrl", "Đường dẫn tối đa 2.000 ký tự.");
        } else if (!isWebAddress(sourceUrl)) {
            errors.put("sourceUrl", SOURCE_URL_INVALID);
        }

        LocalDate verifiedOn = null;
        String verifiedText = tidy(in.verifiedOn());
        if (verifiedText == null) {
            errors.put("verifiedOn", "Hãy nhập ngày kiểm tra số này trên trang nguồn.");
        } else {
            try {
                verifiedOn = LocalDate.parse(verifiedText);
                if (verifiedOn.isAfter(today())) {
                    errors.put("verifiedOn", "Ngày kiểm tra không được sau hôm nay.");
                } else if (verifiedOn.isBefore(OLDEST_CHECK)) {
                    errors.put("verifiedOn", "Ngày kiểm tra không hợp lệ.");
                }
            } catch (DateTimeParseException e) {
                errors.put("verifiedOn", "Ngày kiểm tra không hợp lệ.");
            }
        }

        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        return new Values(category, name, phone, dial, description, languages, hours, regionNote, sourceUrl,
                verifiedOn);
    }

    /**
     * The number the phone dials. Typed: the separators people put between digits are dropped (spaces, hyphens,
     * dots, brackets, fullwidth forms). Left empty: taken from the shown number the same way, as long as that holds
     * one number only. Null when the result is not 2–20 digits, # or * with an optional leading +.
     */
    static String dialOf(String typed, String phone) {
        String own = tidy(typed);
        String source = own != null ? own : phone;
        if (source == null) {
            return null;
        }
        String dial = DIAL_SEPARATORS.matcher(Normalizer.normalize(source, Normalizer.Form.NFKC)).replaceAll("");
        if (!DIAL.matcher(dial).matches() || dial.length() > DIAL_MAX) {
            return null;
        }
        if (own == null && dial.length() > DERIVED_DIAL_MAX) {
            return null;
        }
        return dial;
    }

    /** An absolute http(s) address with a host. */
    static boolean isWebAddress(String url) {
        if (url.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return (scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null
                    && !uri.getHost().isBlank();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /** Text as stored: NFC, invisible characters dropped, runs of spaces and control characters made one space. */
    static String tidy(String raw) {
        if (raw == null) {
            return null;
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC);
        text = INVISIBLE.matcher(text).replaceAll("");
        text = SPACES.matcher(text).replaceAll(" ").strip();
        return text.isEmpty() ? null : text;
    }

    private static String required(String raw, int max, String field, String missing, String label,
                                   Map<String, String> errors) {
        String text = tidy(raw);
        if (text == null) {
            errors.put(field, missing);
            return null;
        }
        return withinLimit(text, max, field, label, errors);
    }

    private static String optional(String raw, int max, String field, String label, Map<String, String> errors) {
        String text = tidy(raw);
        return text == null ? null : withinLimit(text, max, field, label, errors);
    }

    private static String withinLimit(String text, int max, String field, String label, Map<String, String> errors) {
        if (text.codePointCount(0, text.length()) > max) {
            errors.put(field, label + " tối đa " + max + " ký tự.");
            return null;
        }
        return text;
    }

    /**
     * The first step of every write. Locking only the row and then the group it moves to let two Admins wait on each
     * other in a circle (one row moved MEDICAL → URGENT while another moved URGENT → MEDICAL: a MySQL deadlock, a 500
     * for one of them). One lock over every row, taken in one order by every write, cannot form a circle.
     */
    private void lockList() {
        repository.lockAll();
    }

    /** The row as it is now (call after {@link #lockList()}); 404 when it was deleted meanwhile. */
    private Row existingRow(long id) {
        return repository.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
    }

    private AdminContact adminContact(long id) {
        return repository.find(id).map(EmergencyService::toAdmin)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
    }

    private List<AdminContact> adminContacts() {
        return repository.findAll().stream().map(EmergencyService::toAdmin).toList();
    }

    private static AdminContact toAdmin(Row row) {
        return new AdminContact(row.id(), row.category(), CATEGORIES.get(row.category()), row.name(), row.phone(),
                row.dial(), row.description(), row.languages(), row.hours(), row.regionNote(), row.sourceUrl(),
                row.verifiedOn(), row.sortOrder(), row.active(), row.updatedAt(), row.updatedByName());
    }

    private static Values valuesOf(Row row) {
        return new Values(row.category(), row.name(), row.phone(), row.dial(), row.description(), row.languages(),
                row.hours(), row.regionNote(), row.sourceUrl(), row.verifiedOn());
    }

    /** The stored fields by name (dates as "yyyy-MM-dd"), for comparing and for the activity log. */
    private static Map<String, Object> describe(Values v) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("category", v.category());
        map.put("name", v.name());
        map.put("phone", v.phone());
        map.put("dial", v.dial());
        map.put("description", v.description());
        map.put("languages", v.languages());
        map.put("hours", v.hours());
        map.put("regionNote", v.regionNote());
        map.put("sourceUrl", v.sourceUrl());
        map.put("verifiedOn", v.verifiedOn() == null ? null : v.verifiedOn().toString());
        return map;
    }

    private static String title(String name, String phone) {
        return "“" + name + "” (" + phone + ")";
    }

    private static Long actorId(AppUserPrincipal me) {
        return me == null ? null : me.id();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), JAPAN);
    }
}
