package com.sep490.vsa.feature.work.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.work.WorkException;
import com.sep490.vsa.feature.work.WorkTime;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.MinWageView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.MinWages;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.RuleCode;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.RuleVersionView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.RuleVersions;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.Saved;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.ThresholdView;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.Thresholds;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminRepository.RuleRow;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminRepository.Source;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminRepository.ThresholdRow;
import com.sep490.vsa.feature.work.admin.WorkRuleAdminRepository.WageRow;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.WorkRuleRows;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "Quy định làm thêm" of the Admin (Phase 3, contract §9, D-28): the versions of the regulatory rules, the minimum wages
 * by prefecture and the yearly income figures the module reads. Rule versions are append-only: a new one starts after
 * the latest (which then ends on that date), only the latest of a code that has an earlier one can be deleted (the
 * earlier one applies again), and an edit never moves dates. Every write runs READ COMMITTED and first locks the rows
 * of its rule code / prefecture / threshold code; every change goes to the activity log (WORK_RULE, WORK_MIN_WAGE,
 * WORK_THRESHOLD), an edit that changes nothing answers {@code changed:false} and logs nothing. No member data here.
 */
@Service
public class WorkRuleAdminService {

    public static final String INVALID = "Thông tin chưa hợp lệ.";
    public static final String NOT_FOUND = "Không tìm thấy dòng quy định này.";
    public static final String NO_CHANGE = "Không có thay đổi nào.";
    public static final String DELETE_REFUSED =
            "Không thể xóa phiên bản duy nhất hoặc không phải mới nhất của quy định này.";

    static final String TARGET_RULE = "WORK_RULE";
    static final String TARGET_MIN_WAGE = "WORK_MIN_WAGE";
    static final String TARGET_THRESHOLD = "WORK_THRESHOLD";

    static final String MINUTES = "MINUTES";
    static final String PERCENT = "PERCENT";
    static final String YEN = "YEN";
    static final String NONE = "NONE";

    static final int URL_MAX = 500;
    static final int NOTE_MAX = 500;
    static final int LABEL_MAX = 200;
    static final int MINUTES_MAX = 10_080;
    static final int PERCENT_MAX = 1_000;
    static final int RULE_YEN_MAX = 10_000_000;
    static final int HOURLY_MAX = 10_000;
    static final int THRESHOLD_YEN_MAX = 100_000_000;
    static final int YEAR_MIN = 2000;
    static final int YEAR_MAX = 2100;
    static final Set<String> VERIFICATIONS = Set.of("VERIFIED", "UNVERIFIED");
    static final Set<String> APPLIES_TO = Set.of("ALL", "STUDENT");
    static final Pattern THRESHOLD_CODE = Pattern.compile("[A-Z_]{3,40}");
    static final Pattern PREFECTURE_CODE = Pattern.compile("[0-9]{2}");
    /** BR-W15: never in a label or note a member may read (case ignored). */
    static final List<String> BANNED_WORDING;

    static {
        List<String> banned = new ArrayList<>(WorkWarnings.FORBIDDEN_PHRASES);
        banned.add("miễn thuế");
        banned.add("không phải nộp thuế");
        BANNED_WORDING = List.copyOf(banned);
    }

    /** Kind of value and label of every rule code (contract §9; RuleVersion's Javadoc). */
    static final Map<String, String[]> CODE_INFO = new LinkedHashMap<>();

    static {
        CODE_INFO.put(RuleBook.TERM_WEEK, new String[]{MINUTES, "Giờ làm tối đa trong 7 ngày liên tiếp (kỳ học)"});
        CODE_INFO.put(RuleBook.VACATION_DAY, new String[]{MINUTES, "Giờ làm tối đa một ngày (kỳ nghỉ dài)"});
        CODE_INFO.put(RuleBook.MIXED_WINDOW, new String[]{NONE, "7 ngày có cả ngày học và ngày nghỉ dài"});
        CODE_INFO.put(RuleBook.LABOR_DAY, new String[]{MINUTES, "Giờ làm chuẩn một ngày (Luật Tiêu chuẩn lao động)"});
        CODE_INFO.put(RuleBook.LABOR_BREAK, new String[]{NONE, "Giờ nghỉ giữa ca (Luật Tiêu chuẩn lao động)"});
        CODE_INFO.put(RuleBook.PROHIBITED_WORKPLACE, new String[]{NONE, "Cơ sở không được làm thêm"});
        CODE_INFO.put(RuleBook.LABOR_WEEK, new String[]{MINUTES, "Giờ làm chuẩn một tuần (Luật Tiêu chuẩn lao động)"});
        CODE_INFO.put(RuleBook.NIGHT_PREMIUM, new String[]{PERCENT, "Phụ cấp làm đêm 22:00–5:00"});
        CODE_INFO.put(RuleBook.OVERTIME_PREMIUM, new String[]{PERCENT, "Phụ cấp làm quá giờ chuẩn"});
        CODE_INFO.put(RuleBook.COMMUTE_NONTAX, new String[]{YEN, "Mức phụ cấp đi lại 非課税 mỗi tháng"});
    }

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");
    private static final Pattern SPACES = Pattern.compile("[\\p{Cc}\\p{Z}\\s]+");

    private final WorkRuleAdminRepository repository;
    private final ActivityLogService activityLog;
    private final Clock clock;

    public WorkRuleAdminService(WorkRuleAdminRepository repository, ActivityLogService activityLog, Clock clock) {
        this.repository = repository;
        this.activityLog = activityLog;
        this.clock = clock;
    }

    // ================================================================ rule versions

    @Transactional(readOnly = true)
    public RuleVersions ruleVersions() {
        LocalDate today = today();
        List<RuleCode> codes = new ArrayList<>();
        for (String code : RuleBook.CODES) {
            codes.add(new RuleCode(code, valueKind(code), label(code)));
        }
        List<RuleVersionView> versions = repository.ruleVersions().stream().map(r -> view(r, today)).toList();
        return new RuleVersions(codes, versions);
    }

    /** A new version of a rule, starting after its latest one (409 WMSG-19 otherwise), which ends on that date. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RuleVersionView createRuleVersion(JsonNode body, AppUserPrincipal me) {
        JsonNode in = body == null ? EMPTY : body;
        LocalDate today = today();
        Map<String, String> errors = new LinkedHashMap<>();
        String code = text(in, "ruleCode", errors, "Hãy chọn một quy định trong danh sách.");
        if (errors.get("ruleCode") == null && (code == null || !CODE_INFO.containsKey(code))) {
            errors.put("ruleCode", "Hãy chọn một quy định trong danh sách.");
        }
        LocalDate from = date(in, "effectiveFrom", true, errors, "Hãy nhập ngày bắt đầu áp dụng.");
        Value value = errors.containsKey("ruleCode") ? null : value(in, valueKind(code), errors);
        Source source = source(in, today, errors);
        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        repository.lockRuleCode(code);
        List<RuleRow> versions = repository.ruleVersionsOf(code);
        if (!versions.isEmpty()) {
            RuleRow latest = versions.get(versions.size() - 1);
            if (!from.isAfter(latest.effectiveFrom())) {
                throw conflict("WMSG-19", "Phiên bản mới phải bắt đầu sau phiên bản mới nhất ("
                        + DMY.format(latest.effectiveFrom()) + ").");
            }
        }
        repository.closeRuleVersions(code, from);
        long id;
        try {
            id = repository.insertRuleVersion(code, from, value.minutes(), value.percent(), value.yen(), source);
        } catch (DuplicateKeyException e) {
            throw conflict("WMSG-19", "Phiên bản mới phải bắt đầu sau phiên bản mới nhất (" + DMY.format(from) + ").");
        }
        RuleRow saved = repository.ruleVersion(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_RULE_CREATED", TARGET_RULE, id, null, describe(saved),
                "Thêm phiên bản quy định " + code + " từ " + DMY.format(from) + ".");
        return view(saved, today);
    }

    /** Value, source, check date, verification and note of a version (never its dates). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Saved<RuleVersionView> updateRuleVersion(long id, JsonNode body, AppUserPrincipal me) {
        RuleRow found = repository.ruleVersion(id).orElseThrow(WorkRuleAdminService::notFound);
        JsonNode in = body == null ? EMPTY : body;
        LocalDate today = today();
        Map<String, String> errors = new LinkedHashMap<>();
        Value value = value(in, valueKind(found.ruleCode()), errors);
        Source source = source(in, today, errors);
        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        repository.lockRuleCode(found.ruleCode());
        RuleRow old = repository.ruleVersion(id).orElseThrow(WorkRuleAdminService::notFound);
        if (Objects.equals(old.limitMinutes(), value.minutes()) && Objects.equals(old.ratePct(), value.percent())
                && Objects.equals(old.amountYen(), value.yen()) && sameSource(old.sourceUrl(), old.verifiedOn(),
                old.verification(), old.note(), source)) {
            return new Saved<>(false, view(old, today));
        }
        repository.updateRuleVersion(id, value.minutes(), value.percent(), value.yen(), source);
        RuleRow saved = repository.ruleVersion(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_RULE_UPDATED", TARGET_RULE, id, describe(old), describe(saved),
                "Sửa phiên bản quy định " + saved.ruleCode() + " từ " + DMY.format(saved.effectiveFrom()) + ".");
        return new Saved<>(true, view(saved, today));
    }

    /** Only the latest version of a code that has an earlier one (409 WMSG-20); the earlier one applies again. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteRuleVersion(long id, AppUserPrincipal me) {
        RuleRow found = repository.ruleVersion(id).orElseThrow(WorkRuleAdminService::notFound);
        repository.lockRuleCode(found.ruleCode());
        List<RuleRow> versions = repository.ruleVersionsOf(found.ruleCode());
        if (versions.stream().noneMatch(v -> v.id() == id)) {
            throw notFound();
        }
        if (versions.size() < 2 || versions.get(versions.size() - 1).id() != id) {
            throw conflict("WMSG-20", DELETE_REFUSED);
        }
        RuleRow old = versions.get(versions.size() - 1);
        RuleRow previous = versions.get(versions.size() - 2);
        repository.deleteRuleVersion(id);
        repository.reopenRuleVersion(previous.id());
        activityLog.recordLog(actor(me), "WORK_RULE_DELETED", TARGET_RULE, id, describe(old), null,
                "Xóa phiên bản quy định " + old.ruleCode() + " từ " + DMY.format(old.effectiveFrom())
                        + "; phiên bản từ " + DMY.format(previous.effectiveFrom()) + " áp dụng lại.");
    }

    // ================================================================ minimum wages

    @Transactional(readOnly = true)
    public MinWages minWages(String prefecture) {
        String filter = prefecture == null || prefecture.isBlank() ? null : prefecture.strip();
        if (filter != null && (!PREFECTURE_CODE.matcher(filter).matches() || !repository.prefectureExists(filter))) {
            throw ApiException.invalid(INVALID, Map.of("prefecture", "Hãy chọn tỉnh trong danh sách."));
        }
        LocalDate today = today();
        List<WageRow> rows = repository.minWages(filter);
        List<MinWageView> views = new ArrayList<>(rows.size());
        String prefectureOfNewer = null;
        LocalDate newerFrom = null;
        Map<String, Boolean> currentFound = new HashMap<>();
        for (WageRow row : rows) {
            if (!row.prefectureCode().equals(prefectureOfNewer)) {
                prefectureOfNewer = row.prefectureCode();
                newerFrom = null;
            }
            LocalDate endDate = newerFrom == null ? null : newerFrom.minusDays(1);
            boolean current = !row.effectiveFrom().isAfter(today)
                    && currentFound.putIfAbsent(row.prefectureCode(), Boolean.TRUE) == null;
            views.add(view(row, endDate, current));
            newerFrom = row.effectiveFrom();
        }
        return new MinWages(repository.prefectures(), views);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MinWageView createMinWage(JsonNode body, AppUserPrincipal me) {
        WageInput input = wageInput(body == null ? EMPTY : body, today());
        repository.lockPrefectureWages(input.prefectureCode());
        if (repository.wageExists(input.prefectureCode(), input.from(), null)) {
            throw wageTaken(input.from());
        }
        long id;
        try {
            id = repository.insertMinWage(input.prefectureCode(), input.from(), input.hourlyYen(),
                    input.fiscalYear(), input.source());
        } catch (DuplicateKeyException e) {
            throw wageTaken(input.from());
        }
        WageRow saved = repository.minWage(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_MIN_WAGE_CREATED", TARGET_MIN_WAGE, id, null, describe(saved),
                "Thêm lương tối thiểu " + saved.prefectureName() + " từ " + DMY.format(saved.effectiveFrom()) + ".");
        return single(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Saved<MinWageView> updateMinWage(long id, JsonNode body, AppUserPrincipal me) {
        WageRow found = repository.minWage(id).orElseThrow(WorkRuleAdminService::notFound);
        WageInput input = wageInput(body == null ? EMPTY : body, today());
        lockInOrder(found.prefectureCode(), input.prefectureCode(), repository::lockPrefectureWages);
        WageRow old = repository.minWage(id).orElseThrow(WorkRuleAdminService::notFound);
        if (old.prefectureCode().equals(input.prefectureCode()) && old.effectiveFrom().equals(input.from())
                && old.hourlyYen() == input.hourlyYen() && Objects.equals(old.fiscalYear(), input.fiscalYear())
                && sameSource(old.sourceUrl(), old.verifiedOn(), old.verification(), old.note(), input.source())) {
            return new Saved<>(false, single(old));
        }
        if (repository.wageExists(input.prefectureCode(), input.from(), id)) {
            throw wageTaken(input.from());
        }
        try {
            repository.updateMinWage(id, input.prefectureCode(), input.from(), input.hourlyYen(), input.fiscalYear(),
                    input.source());
        } catch (DuplicateKeyException e) {
            throw wageTaken(input.from());
        }
        WageRow saved = repository.minWage(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_MIN_WAGE_UPDATED", TARGET_MIN_WAGE, id, describe(old), describe(saved),
                "Sửa lương tối thiểu " + saved.prefectureName() + " từ " + DMY.format(saved.effectiveFrom()) + ".");
        return new Saved<>(true, single(saved));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteMinWage(long id, AppUserPrincipal me) {
        WageRow found = repository.minWage(id).orElseThrow(WorkRuleAdminService::notFound);
        repository.lockPrefectureWages(found.prefectureCode());
        WageRow old = repository.minWage(id).orElseThrow(WorkRuleAdminService::notFound);
        repository.deleteMinWage(id);
        activityLog.recordLog(actor(me), "WORK_MIN_WAGE_DELETED", TARGET_MIN_WAGE, id, describe(old), null,
                "Xóa lương tối thiểu " + old.prefectureName() + " từ " + DMY.format(old.effectiveFrom()) + ".");
    }

    // ================================================================ income thresholds

    @Transactional(readOnly = true)
    public Thresholds thresholds() {
        int year = today().getYear();
        List<ThresholdRow> rows = repository.thresholds();
        Map<String, Integer> currentYear = new HashMap<>();
        for (ThresholdRow row : rows) {
            if (row.taxYear() <= year) {
                currentYear.merge(row.code(), row.taxYear(), Math::max);
            }
        }
        return new Thresholds(rows.stream()
                .map(r -> view(r, Objects.equals(currentYear.get(r.code()), r.taxYear()))).toList());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ThresholdView createThreshold(JsonNode body, AppUserPrincipal me) {
        ThresholdInput input = thresholdInput(body == null ? EMPTY : body, today());
        repository.lockThresholdCode(input.code());
        if (repository.thresholdExists(input.code(), input.taxYear(), null)) {
            throw thresholdTaken(input.taxYear());
        }
        long id;
        try {
            id = repository.insertThreshold(input.code(), input.taxYear(), input.amountYen(), input.appliesTo(),
                    input.label(), input.source());
        } catch (DuplicateKeyException e) {
            throw thresholdTaken(input.taxYear());
        }
        ThresholdRow saved = repository.threshold(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_THRESHOLD_CREATED", TARGET_THRESHOLD, id, null, describe(saved),
                "Thêm mốc thu nhập " + saved.code() + " năm " + saved.taxYear() + ".");
        return thresholdView(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Saved<ThresholdView> updateThreshold(long id, JsonNode body, AppUserPrincipal me) {
        ThresholdRow found = repository.threshold(id).orElseThrow(WorkRuleAdminService::notFound);
        ThresholdInput input = thresholdInput(body == null ? EMPTY : body, today());
        lockInOrder(found.code(), input.code(), repository::lockThresholdCode);
        ThresholdRow old = repository.threshold(id).orElseThrow(WorkRuleAdminService::notFound);
        if (old.code().equals(input.code()) && old.taxYear() == input.taxYear()
                && old.amountYen() == input.amountYen() && old.appliesTo().equals(input.appliesTo())
                && old.label().equals(input.label())
                && sameSource(old.sourceUrl(), old.verifiedOn(), old.verification(), old.note(), input.source())) {
            return new Saved<>(false, thresholdView(old));
        }
        if (repository.thresholdExists(input.code(), input.taxYear(), id)) {
            throw thresholdTaken(input.taxYear());
        }
        try {
            repository.updateThreshold(id, input.code(), input.taxYear(), input.amountYen(), input.appliesTo(),
                    input.label(), input.source());
        } catch (DuplicateKeyException e) {
            throw thresholdTaken(input.taxYear());
        }
        ThresholdRow saved = repository.threshold(id).orElseThrow();
        activityLog.recordLog(actor(me), "WORK_THRESHOLD_UPDATED", TARGET_THRESHOLD, id, describe(old),
                describe(saved), "Sửa mốc thu nhập " + saved.code() + " năm " + saved.taxYear() + ".");
        return new Saved<>(true, thresholdView(saved));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteThreshold(long id, AppUserPrincipal me) {
        ThresholdRow found = repository.threshold(id).orElseThrow(WorkRuleAdminService::notFound);
        repository.lockThresholdCode(found.code());
        ThresholdRow old = repository.threshold(id).orElseThrow(WorkRuleAdminService::notFound);
        repository.deleteThreshold(id);
        activityLog.recordLog(actor(me), "WORK_THRESHOLD_DELETED", TARGET_THRESHOLD, id, describe(old), null,
                "Xóa mốc thu nhập " + old.code() + " năm " + old.taxYear() + ".");
    }

    // ================================================================ input

    private static final JsonNode EMPTY = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();

    /** The number of a rule version, in the column of its kind. */
    record Value(Integer minutes, Integer percent, Integer yen) {
    }

    record WageInput(String prefectureCode, LocalDate from, int hourlyYen, Integer fiscalYear, Source source) {
    }

    record ThresholdInput(String code, int taxYear, long amountYen, String appliesTo, String label, Source source) {
    }

    private Value value(JsonNode in, String kind, Map<String, String> errors) {
        JsonNode node = in.get("value");
        boolean missing = node == null || node.isNull();
        if (NONE.equals(kind)) {
            if (!missing) {
                errors.put("value", "Quy định này không có giá trị số, hãy để trống.");
            }
            return new Value(null, null, null);
        }
        int min = MINUTES.equals(kind) ? 1 : 0;
        int max = switch (kind) {
            case MINUTES -> MINUTES_MAX;
            case PERCENT -> PERCENT_MAX;
            default -> RULE_YEN_MAX;
        };
        String range = switch (kind) {
            case MINUTES -> "Số phút phải từ 1 đến 10.080.";
            case PERCENT -> "Tỷ lệ phải từ 0 đến 1.000 (%).";
            default -> "Số tiền phải từ 0 đến 10.000.000 yên.";
        };
        if (missing) {
            errors.put("value", "Hãy nhập giá trị của quy định.");
            return new Value(null, null, null);
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < min || node.intValue() > max) {
            errors.put("value", range);
            return new Value(null, null, null);
        }
        int v = node.intValue();
        return switch (kind) {
            case MINUTES -> new Value(v, null, null);
            case PERCENT -> new Value(null, v, null);
            default -> new Value(null, null, v);
        };
    }

    private WageInput wageInput(JsonNode in, LocalDate today) {
        Map<String, String> errors = new LinkedHashMap<>();
        String prefecture = text(in, "prefectureCode", errors, "Hãy chọn tỉnh trong danh sách.");
        if (errors.get("prefectureCode") == null && (prefecture == null
                || !PREFECTURE_CODE.matcher(prefecture).matches() || !repository.prefectureExists(prefecture))) {
            errors.put("prefectureCode", "Hãy chọn tỉnh trong danh sách.");
        }
        LocalDate from = date(in, "effectiveFrom", true, errors, "Hãy nhập ngày bắt đầu áp dụng.");
        Integer hourly = integer(in, "hourlyYen", true, 1, HOURLY_MAX, errors,
                "Lương tối thiểu phải từ 1 đến 10.000 yên một giờ.");
        Integer fiscalYear = integer(in, "fiscalYear", false, YEAR_MIN, YEAR_MAX, errors,
                "Năm tài khóa phải từ 2000 đến 2100.");
        Source source = source(in, today, errors);
        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        if (fiscalYear == null) {
            fiscalYear = from.getMonthValue() >= 4 ? from.getYear() : from.getYear() - 1;
        }
        return new WageInput(prefecture, from, hourly, fiscalYear, source);
    }

    private ThresholdInput thresholdInput(JsonNode in, LocalDate today) {
        Map<String, String> errors = new LinkedHashMap<>();
        String code = text(in, "code", errors, "Mã mốc gồm 3–40 chữ in hoa (A–Z) hoặc dấu gạch dưới.");
        if (errors.get("code") == null && (code == null || !THRESHOLD_CODE.matcher(code).matches())) {
            errors.put("code", "Mã mốc gồm 3–40 chữ in hoa (A–Z) hoặc dấu gạch dưới.");
        } else if (WorkRuleRows.MIN_WAGE_CODE.equals(code) || CODE_INFO.containsKey(code)) {
            // Rules, minimum wages and income figures share one table since V48
            errors.put("code", "Mã này đã dùng cho một quy định khác, hãy chọn mã khác.");
        }
        Integer taxYear = integer(in, "taxYear", true, YEAR_MIN, YEAR_MAX, errors, "Năm thuế phải từ 2000 đến 2100.");
        Integer amount = integer(in, "amountYen", true, 0, THRESHOLD_YEN_MAX, errors,
                "Số tiền phải từ 0 đến 100.000.000 yên.");
        String appliesTo = text(in, "appliesTo", errors, "Hãy chọn đối tượng áp dụng.");
        if (errors.get("appliesTo") == null) {
            if (appliesTo == null) {
                appliesTo = "ALL";
            } else if (!APPLIES_TO.contains(appliesTo)) {
                errors.put("appliesTo", "Hãy chọn đối tượng áp dụng.");
            }
        }
        String label = tidyText(in, "label", errors, "Hãy nhập nội dung mốc.");
        if (errors.get("label") == null) {
            if (label == null) {
                errors.put("label", "Hãy nhập nội dung mốc.");
            } else if (length(label) > LABEL_MAX) {
                errors.put("label", "Nội dung mốc tối đa 200 ký tự.");
            } else {
                String banned = bannedWording(label);
                if (banned != null) {
                    errors.put("label", "Nội dung mốc không được dùng cụm từ “" + banned + "”.");
                }
            }
        }
        Source source = source(in, today, errors);
        if (!errors.isEmpty()) {
            throw ApiException.invalid(INVALID, errors);
        }
        return new ThresholdInput(code, taxYear, amount, appliesTo, label, source);
    }

    /** sourceUrl, verification, verifiedOn, note: the fields of every table (contract §9). */
    private Source source(JsonNode in, LocalDate today, Map<String, String> errors) {
        String url = text(in, "sourceUrl", errors, "Hãy nhập đường dẫn nguồn chính thức.");
        if (errors.get("sourceUrl") == null && (url == null || length(url) > URL_MAX || !isWebAddress(url))) {
            errors.put("sourceUrl", "Hãy nhập đường dẫn nguồn chính thức.");
        }
        String verification = text(in, "verification", errors, "Hãy chọn trạng thái xác minh.");
        if (errors.get("verification") == null && (verification == null
                || !VERIFICATIONS.contains(verification))) {
            errors.put("verification", "Hãy chọn trạng thái xác minh.");
        }
        LocalDate verifiedOn = date(in, "verifiedOn", false, errors, "Ngày kiểm tra không hợp lệ.");
        if (errors.get("verifiedOn") == null && errors.get("verification") == null) {
            if ("VERIFIED".equals(verification) && (verifiedOn == null || verifiedOn.isAfter(today))) {
                errors.put("verifiedOn", "Số liệu đã xác minh cần ngày kiểm tra.");
            } else if (verifiedOn != null && verifiedOn.isAfter(today)) {
                errors.put("verifiedOn", "Ngày kiểm tra không được sau hôm nay.");
            }
        }
        String note = tidyText(in, "note", errors, "Ghi chú không hợp lệ.");
        if (note != null && errors.get("note") == null) {
            if (length(note) > NOTE_MAX) {
                errors.put("note", "Ghi chú tối đa 500 ký tự.");
            } else {
                String banned = bannedWording(note);
                if (banned != null) {
                    errors.put("note", "Ghi chú không được dùng cụm từ “" + banned + "”.");
                }
            }
        }
        return new Source(url, verifiedOn, verification, note);
    }

    /** A JSON string, stripped; null when missing, null or blank; a problem when not a string. */
    private static String text(JsonNode in, String field, Map<String, String> errors, String invalid) {
        JsonNode node = in.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            errors.put(field, invalid);
            return null;
        }
        String text = node.textValue().strip();
        return text.isEmpty() ? null : text;
    }

    /** {@link #text} with NFC, invisible characters dropped and spaces merged (labels, notes). */
    private static String tidyText(JsonNode in, String field, Map<String, String> errors, String invalid) {
        String text = text(in, field, errors, invalid);
        if (text == null) {
            return null;
        }
        text = Normalizer.normalize(text, Normalizer.Form.NFC);
        text = INVISIBLE.matcher(text).replaceAll("");
        text = SPACES.matcher(text).replaceAll(" ").strip();
        return text.isEmpty() ? null : text;
    }

    /** A JSON whole number in [min, max]; null when missing (a problem when required). */
    private static Integer integer(JsonNode in, String field, boolean required, int min, int max,
                                   Map<String, String> errors, String message) {
        JsonNode node = in.get(field);
        if (node == null || node.isNull()) {
            if (required) {
                errors.put(field, message);
            }
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < min || node.intValue() > max) {
            errors.put(field, message);
            return null;
        }
        return node.intValue();
    }

    /** A date "yyyy-MM-dd" in the years 2000–2100. */
    private static LocalDate date(JsonNode in, String field, boolean required, Map<String, String> errors,
                                  String missing) {
        JsonNode node = in.get(field);
        if (node == null || node.isNull() || (node.isTextual() && node.textValue().isBlank())) {
            if (required) {
                errors.put(field, missing);
            }
            return null;
        }
        LocalDate day = node.isTextual() ? WorkTime.parseDate(node.textValue().strip()) : null;
        if (day == null || day.getYear() < YEAR_MIN || day.getYear() > YEAR_MAX) {
            errors.put(field, "Ngày không hợp lệ (yyyy-MM-dd, từ năm 2000 đến 2100).");
            return null;
        }
        return day;
    }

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

    /** The first BR-W15 phrase the text holds (case ignored), else null. */
    static String bannedWording(String text) {
        String lower = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        for (String phrase : BANNED_WORDING) {
            if (lower.contains(phrase)) {
                return phrase;
            }
        }
        return null;
    }

    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    private static boolean sameSource(String url, LocalDate verifiedOn, String verification, String note,
                                      Source source) {
        return Objects.equals(url, source.sourceUrl()) && Objects.equals(verifiedOn, source.verifiedOn())
                && Objects.equals(verification, source.verification()) && Objects.equals(note, source.note());
    }

    // ================================================================ output

    static String valueKind(String code) {
        String[] info = CODE_INFO.get(code);
        return info == null ? NONE : info[0];
    }

    static String label(String code) {
        String[] info = CODE_INFO.get(code);
        return info == null ? code : info[1];
    }

    private static RuleVersionView view(RuleRow r, LocalDate today) {
        boolean current = !today.isBefore(r.effectiveFrom())
                && (r.effectiveTo() == null || today.isBefore(r.effectiveTo()));
        return new RuleVersionView(r.id(), r.ruleCode(), day(r.effectiveFrom()), day(r.effectiveTo()),
                r.limitMinutes(), r.ratePct(), r.amountYen(), r.sourceUrl(), day(r.verifiedOn()), r.verification(),
                r.note(), current);
    }

    private static MinWageView view(WageRow r, LocalDate endDate, boolean current) {
        return new MinWageView(r.id(), r.prefectureCode(), r.prefectureName(), day(r.effectiveFrom()), day(endDate),
                r.hourlyYen(), r.fiscalYear(), r.sourceUrl(), day(r.verifiedOn()), r.verification(), r.note(),
                current);
    }

    /** One row as the list shows it (end date and "current" read with its prefecture's other rows). */
    private MinWageView single(WageRow row) {
        LocalDate today = today();
        List<WageRow> all = repository.minWages(row.prefectureCode());
        LocalDate newerFrom = null;
        boolean currentTaken = false;
        for (WageRow other : all) {
            boolean current = !currentTaken && !other.effectiveFrom().isAfter(today);
            currentTaken |= current;
            if (other.id() == row.id()) {
                return view(other, newerFrom == null ? null : newerFrom.minusDays(1), current);
            }
            newerFrom = other.effectiveFrom();
        }
        return view(row, null, false);
    }

    private static ThresholdView view(ThresholdRow r, boolean current) {
        return new ThresholdView(r.id(), r.code(), r.taxYear(), r.amountYen(), r.appliesTo(), r.label(),
                r.sourceUrl(), day(r.verifiedOn()), r.verification(), r.note(), current);
    }

    private ThresholdView thresholdView(ThresholdRow row) {
        return thresholds().rows().stream().filter(v -> v.id() == row.id()).findFirst()
                .orElseGet(() -> view(row, false));
    }

    private static Map<String, Object> describe(RuleRow r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ruleCode", r.ruleCode());
        map.put("effectiveFrom", day(r.effectiveFrom()));
        map.put("effectiveTo", day(r.effectiveTo()));
        map.put("limitMinutes", r.limitMinutes());
        map.put("ratePct", r.ratePct());
        map.put("amountYen", r.amountYen());
        putSource(map, r.sourceUrl(), r.verifiedOn(), r.verification(), r.note());
        return map;
    }

    private static Map<String, Object> describe(WageRow r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("prefectureCode", r.prefectureCode());
        map.put("effectiveFrom", day(r.effectiveFrom()));
        map.put("hourlyYen", r.hourlyYen());
        map.put("fiscalYear", r.fiscalYear());
        putSource(map, r.sourceUrl(), r.verifiedOn(), r.verification(), r.note());
        return map;
    }

    private static Map<String, Object> describe(ThresholdRow r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", r.code());
        map.put("taxYear", r.taxYear());
        map.put("amountYen", r.amountYen());
        map.put("appliesTo", r.appliesTo());
        map.put("label", r.label());
        putSource(map, r.sourceUrl(), r.verifiedOn(), r.verification(), r.note());
        return map;
    }

    private static void putSource(Map<String, Object> map, String url, LocalDate verifiedOn, String verification,
                                  String note) {
        map.put("sourceUrl", url);
        map.put("verifiedOn", day(verifiedOn));
        map.put("verification", verification);
        map.put("note", note);
    }

    // ================================================================ helpers

    private static <T extends Comparable<T>> void lockInOrder(T a, T b, java.util.function.Consumer<T> lock) {
        if (a.equals(b)) {
            lock.accept(a);
        } else if (a.compareTo(b) < 0) {
            lock.accept(a);
            lock.accept(b);
        } else {
            lock.accept(b);
            lock.accept(a);
        }
    }

    private LocalDate today() {
        return WorkTime.today(clock);
    }

    private static String day(LocalDate day) {
        return day == null ? null : day.toString();
    }

    private static Long actor(AppUserPrincipal me) {
        return me == null ? null : me.id();
    }

    static WorkException notFound() {
        return new WorkException(HttpStatus.NOT_FOUND, NOT_FOUND, null);
    }

    private static WorkException conflict(String code, String message) {
        return new WorkException(HttpStatus.CONFLICT, message, Map.of("code", code));
    }

    private static WorkException wageTaken(LocalDate from) {
        return conflict("WMSG-21", "Tỉnh này đã có mức lương tối thiểu từ " + DMY.format(from) + ".");
    }

    private static WorkException thresholdTaken(int year) {
        return conflict("WMSG-22", "Mốc này đã có cho năm " + year + ".");
    }
}
