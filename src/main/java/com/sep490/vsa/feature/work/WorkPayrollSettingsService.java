package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.DeductionSetting;
import com.sep490.vsa.feature.work.WorkDtos.PlaceChoice;
import com.sep490.vsa.feature.work.WorkDtos.PlacePayrollSettings;
import com.sep490.vsa.feature.work.WorkDtos.PlacePayrollUpdated;
import com.sep490.vsa.feature.work.WorkDtos.PlacePayrollView;
import com.sep490.vsa.feature.work.WorkDtos.ResidentTaxSetting;
import com.sep490.vsa.feature.work.WorkDtos.SeparateSetting;
import com.sep490.vsa.feature.work.WorkDtos.TaxSettings;
import com.sep490.vsa.feature.work.WorkDtos.TaxSettingsUpdated;
import com.sep490.vsa.feature.work.WorkDtos.TaxSettingsView;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.payroll.Deduction;
import com.sep490.vsa.feature.work.payroll.DeductionMode;
import com.sep490.vsa.feature.work.payroll.MemberTax;
import com.sep490.vsa.feature.work.payroll.PayPeriod;
import com.sep490.vsa.feature.work.payroll.PlacePayroll;
import com.sep490.vsa.feature.work.payroll.ResidentTaxStatus;
import com.sep490.vsa.feature.work.payroll.SeparateCost;
import com.sep490.vsa.feature.work.payroll.SeparateStatus;
import com.sep490.vsa.feature.work.payroll.TaxResidency;
import com.sep490.vsa.feature.work.payroll.WithholdingColumn;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Thuế và khấu trừ" of a place and "Thông tin thuế chung" of the member (after-tax contract §6.2, §6.3, §11.14,
 * §11.25–33). Members only; reads and writes need V45 (503 WMSG-11 before it). Writes run under the member's users row
 * lock (READ COMMITTED), as every other write of the module. Nothing of a member is logged.
 */
@Service
public class WorkPayrollSettingsService {

    static final String BAD_BODY = "Dữ liệu gửi lên không hợp lệ.";
    static final String BAD_VALUE = "Giá trị không hợp lệ.";
    // §6.2
    static final String BAD_PAY_PERIOD = "Hãy chọn cách trả lương.";
    static final String BAD_OFFSET = "Tháng trả lương phải là 0, 1 hoặc 2 tháng sau tháng làm.";
    static final String BAD_COLUMN = "Cột thuế phải là 甲 hoặc 乙.";
    static final String BAD_DEPENDENTS = "Số người phụ thuộc phải từ 0 đến 7.";
    static final String BAD_MODE = "Hãy chọn “Trừ qua lương” hoặc “Không áp dụng”.";
    static final String MISSING_MONTHLY = "Hãy nhập số tiền trừ mỗi tháng.";
    static final String BAD_MONTHLY = "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên.";
    static final String SOURCE_UNKNOWN = "Nơi làm này không có trong sổ của bạn.";
    static final String SOURCE_ITSELF = "Không thể chọn chính nơi làm này.";
    static final String SOURCE_SHARED = "Nơi làm được chọn cũng đang trả chung với nơi khác; hãy chọn nơi trả lương chính.";
    static final String SOURCE_OF_OTHERS = "Nơi làm này đang là nguồn trả lương chung của nơi khác.";
    // §6.3
    static final String BAD_RESIDENCY = "Hãy chọn tình trạng cư trú.";
    static final String BAD_RESIDENT_TAX = "Hãy chọn tình trạng thuế cư trú.";
    static final String BAD_SEPARATE_YEN = "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên.";
    static final String BAD_INSURANCE = "Hãy chọn tình trạng đóng bảo hiểm.";
    static final String BAD_INSURANCE_YEN = "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên.";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MemberGuard guard;
    private final WorkPlaceRepository places;
    private final WorkSettingsRepository settings;
    private final WorkPayrollSchema schema;
    private final Clock clock;

    public WorkPayrollSettingsService(MemberGuard guard, WorkPlaceRepository places, WorkSettingsRepository settings,
                                      WorkPayrollSchema schema, Clock clock) {
        this.guard = guard;
        this.places = places;
        this.settings = settings;
        this.schema = schema;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- place (§6.2)

    @Transactional(readOnly = true)
    public PlacePayrollView place(AppUserPrincipal me, long id) {
        long userId = guard.member(me);
        schema.requireReady();
        PlaceRow place = places.find(userId, id).orElseThrow(WorkException::placeNotFound);
        Map<Long, String> stored = places.payrollSettings(userId);
        return view(place, stored, places.list(userId, null));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlacePayrollUpdated savePlace(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        schema.requireReady();
        PlaceRow place = places.find(userId, id).orElseThrow(WorkException::placeNotFound);
        requireObject(body);
        List<PlaceRow> rows = places.list(userId, null);
        Map<Long, String> stored = places.payrollSettings(userId);
        PlacePayroll next = readPlace(body, id, stored);
        boolean soleKou = body.path("soleKou").asBoolean(false);
        String json = WorkPayrollJson.placeJson(next);
        boolean changed = !sameJson(stored.get(id), json);
        if (changed) {
            places.savePayrollSettings(userId, id, json, clock.instant());
            stored.put(id, json);
        }
        changed |= soleKou && next.withholdingColumn() == WithholdingColumn.KOU && next.paySourcePlaceId() == null
                && moveOthersToOtsu(userId, place, rows, stored);
        PlacePayrollView view = view(place, stored, rows);
        return new PlacePayrollUpdated(view.placeId(), view.placeName(), view.archived(), view.settings(),
                view.sharedBy(), view.sourceOptions(), view.otherKouSources(), view.activeKouSources(),
                changed);
    }

    /**
     * {@code soleKou}: the 扶養控除等申告書 is handed in at this place only, so the member's other active places move from
     * 甲 to 乙 in the same transaction; the rest of their settings stays. Archived places keep what applied back then.
     */
    private boolean moveOthersToOtsu(long userId, PlaceRow place, List<PlaceRow> rows, Map<Long, String> stored) {
        boolean moved = false;
        for (PlaceRow row : rows) {
            PlacePayroll other = WorkPayrollJson.place(stored.get(row.id()));
            if (!activeKou(place, row, other)) {
                continue;
            }
            String json = WorkPayrollJson.placeJson(other.withColumn(WithholdingColumn.OTSU));
            places.savePayrollSettings(userId, row.id(), json, clock.instant());
            stored.put(row.id(), json);
            moved = true;
        }
        return moved;
    }

    /** {@code row} is another place in use, paid on its own payslip by 甲; never for an archived {@code place}. */
    private static boolean activeKou(PlaceRow place, PlaceRow row, PlacePayroll other) {
        return row.id() != place.id() && !place.archived() && !row.archived() && other.paySourcePlaceId() == null
                && other.withholdingColumn() == WithholdingColumn.KOU;
    }

    /** Every rule of §6.2; every problem at once, one message per key (§11.29). */
    private static PlacePayroll readPlace(JsonNode body, long id, Map<Long, String> stored) {
        Problems problems = new Problems();
        Long source = paySource(body, id, stored, problems);
        PayPeriod period = WorkPayrollJson.choice(body, "payPeriod", PayPeriod.class, problems, "payPeriod",
                BAD_PAY_PERIOD);
        Long offset = WorkPayrollJson.whole(body, "payMonthOffset", 0, WorkPayrollJson.OFFSET_MAX, problems,
                "payMonthOffset", BAD_OFFSET);
        WithholdingColumn column = WorkPayrollJson.choice(body, "withholdingColumn", WithholdingColumn.class,
                problems, "withholdingColumn", BAD_COLUMN);
        Long dependents = WorkPayrollJson.whole(body, "dependents", 0, WorkPayrollJson.DEPENDENTS_MAX, problems,
                "dependents", BAD_DEPENDENTS);
        Boolean student = WorkPayrollJson.bool(body, "workingStudent", problems, "workingStudent", BAD_VALUE);
        Deduction[] items = new Deduction[WorkPayrollJson.PLACE_ITEMS.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = deduction(body, WorkPayrollJson.PLACE_ITEMS[i], problems);
        }
        problems.throwIfAny();
        return new PlacePayroll(source, period, offset == null ? null : offset.intValue(), column,
                dependents == null ? null : dependents.intValue(), student, items[0], items[1], items[2], items[3],
                items[4]);
    }

    /** {@code paySourcePlaceId}: the first rule of the §6.2 table that applies wins (§11.29); a fraction or text = rule 1. */
    private static Long paySource(JsonNode body, long id, Map<Long, String> stored, Problems problems) {
        if (!WorkPayrollJson.given(body, "paySourcePlaceId")) {
            return null;
        }
        JsonNode node = body.get("paySourcePlaceId");
        Long source = node.isIntegralNumber() && node.canConvertToLong() ? node.longValue() : null;
        String problem;
        if (source == null || !stored.containsKey(source)) {
            problem = SOURCE_UNKNOWN;
        } else if (source == id) {
            problem = SOURCE_ITSELF;
        } else if (WorkPayrollJson.place(stored.get(source)).paySourcePlaceId() != null) {
            problem = SOURCE_SHARED;
        } else if (!sharedBy(id, stored).isEmpty()) {
            problem = SOURCE_OF_OTHERS;
        } else {
            return source;
        }
        problems.add("paySourcePlaceId", problem);
        return null;
    }

    /** One item: an object or null; {@code mode} null / DEDUCTED / NOT_APPLICABLE; an amount with DEDUCTED only. */
    private static Deduction deduction(JsonNode body, String field, Problems problems) {
        JsonNode item = WorkPayrollJson.item(body, field, problems, BAD_VALUE);
        if (item == null) {
            return Deduction.UNKNOWN;
        }
        DeductionMode mode = WorkPayrollJson.choice(item, "mode", DeductionMode.class, problems, field + ".mode",
                BAD_MODE);
        if (mode == null) {
            return Deduction.UNKNOWN;
        }
        if (mode != DeductionMode.DEDUCTED) {
            return new Deduction(mode, null);
        }
        String key = field + ".monthlyYen";
        if (!WorkPayrollJson.given(item, "monthlyYen")) {
            problems.add(key, MISSING_MONTHLY);
            return Deduction.UNKNOWN;
        }
        Long yen = WorkPayrollJson.whole(item, "monthlyYen", 0, WorkPayrollJson.MONTHLY_MAX, problems, key,
                BAD_MONTHLY);
        return yen == null ? Deduction.UNKNOWN : new Deduction(mode, yen);
    }

    /** The GET shape; the option lists follow the order of the place list (active first, oldest first). */
    private static PlacePayrollView view(PlaceRow place, Map<Long, String> stored, List<PlaceRow> rows) {
        long id = place.id();
        PlacePayroll mine = WorkPayrollJson.place(stored.get(id));
        List<PlaceChoice> sharedBy = new ArrayList<>();
        List<PlaceChoice> sourceOptions = new ArrayList<>();
        List<PlaceChoice> otherKou = new ArrayList<>();
        List<PlaceChoice> activeKou = new ArrayList<>();
        for (PlaceRow row : rows) {
            if (row.id() == id) {
                continue;
            }
            PlacePayroll other = WorkPayrollJson.place(stored.get(row.id()));
            PlaceChoice choice = new PlaceChoice(row.id(), row.name());
            if (other.paySourcePlaceId() != null && other.paySourcePlaceId() == id) {
                sharedBy.add(choice);
            }
            if (other.paySourcePlaceId() == null) {
                sourceOptions.add(choice);
                if (other.withholdingColumn() == WithholdingColumn.KOU) {
                    otherKou.add(choice);
                }
            }
            if (activeKou(place, row, other)) {
                activeKou.add(choice);
            }
        }
        return new PlacePayrollView(id, place.name(), place.archived(), settings(mine), sharedBy, sourceOptions,
                otherKou, activeKou);
    }

    private static List<Long> sharedBy(long id, Map<Long, String> stored) {
        List<Long> out = new ArrayList<>();
        stored.forEach((otherId, json) -> {
            Long source = WorkPayrollJson.place(json).paySourcePlaceId();
            if (otherId != id && source != null && source == id) {
                out.add(otherId);
            }
        });
        return out;
    }

    static PlacePayrollSettings settings(PlacePayroll p) {
        return new PlacePayrollSettings(p.paySourcePlaceId(), name(p.payPeriod()), p.payMonthOffset(),
                name(p.withholdingColumn()), p.dependents(), p.workingStudent(), setting(p.residentTax()),
                setting(p.healthInsurance()), setting(p.pensionInsurance()), setting(p.employmentInsurance()),
                setting(p.otherDeduction()));
    }

    private static DeductionSetting setting(Deduction d) {
        return d == null ? new DeductionSetting(null, null) : new DeductionSetting(name(d.mode()), d.monthlyYen());
    }

    // ---------------------------------------------------------------- member (§6.3)

    @Transactional(readOnly = true)
    public TaxSettingsView tax(AppUserPrincipal me) {
        long userId = guard.member(me);
        schema.requireReady();
        String stored = settings.taxSettings(userId, false);
        return new TaxSettingsView(taxSettings(WorkPayrollJson.member(stored)), stored != null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaxSettingsUpdated saveTax(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        schema.requireReady();
        requireObject(body);
        MemberTax next = readTax(body);
        String json = WorkPayrollJson.memberJson(next);
        String stored = settings.taxSettings(userId, true);
        boolean changed = !sameJson(stored, json);
        if (changed) {
            settings.saveTaxSettings(userId, json);
        }
        return new TaxSettingsUpdated(taxSettings(next), true, changed);
    }

    /** Every rule of §6.3; every problem at once. */
    private static MemberTax readTax(JsonNode body) {
        Problems problems = new Problems();
        TaxResidency residency = WorkPayrollJson.choice(body, "residency", TaxResidency.class, problems, "residency",
                BAD_RESIDENCY);
        ResidentTaxStatus residentTax = null;
        Long separateYen = null;
        JsonNode resident = WorkPayrollJson.item(body, "residentTax", problems, BAD_VALUE);
        if (resident != null) {
            residentTax = WorkPayrollJson.choice(resident, "status", ResidentTaxStatus.class, problems,
                    "residentTax.status", BAD_RESIDENT_TAX);
            if (residentTax == ResidentTaxStatus.SEPARATE) {
                separateYen = WorkPayrollJson.whole(resident, "separateYen", 0, WorkPayrollJson.SEPARATE_TAX_MAX,
                        problems, "residentTax.separateYen", BAD_SEPARATE_YEN);
            }
        }
        SeparateCost health = cost(body, "nationalHealthInsurance", problems);
        SeparateCost pension = cost(body, "nationalPension", problems);
        problems.throwIfAny();
        return new MemberTax(residency, residentTax, separateYen, health, pension);
    }

    private static SeparateCost cost(JsonNode body, String field, Problems problems) {
        JsonNode item = WorkPayrollJson.item(body, field, problems, BAD_VALUE);
        if (item == null) {
            return SeparateCost.UNKNOWN;
        }
        SeparateStatus status = WorkPayrollJson.choice(item, "status", SeparateStatus.class, problems,
                field + ".status", BAD_INSURANCE);
        if (status == null) {
            return SeparateCost.UNKNOWN;
        }
        Long yen = status == SeparateStatus.PAID_SEPARATELY
                ? WorkPayrollJson.whole(item, "monthlyYen", 0, WorkPayrollJson.INSURANCE_MAX, problems,
                field + ".monthlyYen", BAD_INSURANCE_YEN)
                : null;
        return new SeparateCost(status, yen);
    }

    static TaxSettings taxSettings(MemberTax m) {
        return new TaxSettings(name(m.residency()),
                new ResidentTaxSetting(name(m.residentTax()), m.residentTaxSeparateYen()),
                separate(m.nationalHealthInsurance()), separate(m.nationalPension()));
    }

    private static SeparateSetting separate(SeparateCost cost) {
        return cost == null ? new SeparateSetting(null, null) : new SeparateSetting(name(cost.status()),
                cost.monthlyYen());
    }

    // ---------------------------------------------------------------- helpers

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("body", BAD_BODY));
        }
    }

    /** The stored JSON (MySQL's own formatting) equals the normalised new one; a stored NULL never does (§11.25). */
    private static boolean sameJson(String stored, String json) {
        if (stored == null) {
            return false;
        }
        try {
            return MAPPER.readTree(stored).equals(MAPPER.readTree(json));
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
