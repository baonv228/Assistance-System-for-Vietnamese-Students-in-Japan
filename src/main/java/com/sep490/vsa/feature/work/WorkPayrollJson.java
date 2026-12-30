package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.payroll.Deduction;
import com.sep490.vsa.feature.work.payroll.DeductionMode;
import com.sep490.vsa.feature.work.payroll.MemberTax;
import com.sep490.vsa.feature.work.payroll.PayPeriod;
import com.sep490.vsa.feature.work.payroll.PlacePayroll;
import com.sep490.vsa.feature.work.payroll.RecordedDeductions;
import com.sep490.vsa.feature.work.payroll.ResidentTaxStatus;
import com.sep490.vsa.feature.work.payroll.SeparateCost;
import com.sep490.vsa.feature.work.payroll.SeparateStatus;
import com.sep490.vsa.feature.work.payroll.TaxResidency;
import com.sep490.vsa.feature.work.payroll.WithholdingColumn;

/**
 * The three JSON columns of the payroll settings (contract §4) to and from the payroll records, plus the strict readers of the new
 * request fields (contract §6, §11.22: a number is a JSON integer only; {@code 4.5}, {@code "4"} and {@code true} are
 * refused with the field's message).
 * <p>
 * Stored values are read leniently (§4, §11.10): unknown keys are ignored, and a value out of range, of the wrong type
 * or an unknown enum name reads as "not declared"; a column that is not a JSON object reads as never saved. Values are
 * written normalised: a place or member item that is not declared is left out (§11.14), a pay record's deductions keep
 * their seven keys (§4.3) and are stored NULL when every field is null.
 */
final class WorkPayrollJson {

    static final long MONTHLY_MAX = 1_000_000;
    static final long SEPARATE_TAX_MAX = 1_000_000;
    static final long INSURANCE_MAX = 200_000;
    static final long DEDUCTION_MAX = 2_000_000;
    static final int OFFSET_MAX = 2;
    static final int DEPENDENTS_MAX = 7;

    /** The five items of a place, in the order of §4.1. */
    static final String[] PLACE_ITEMS = {"residentTax", "healthInsurance", "pensionInsurance", "employmentInsurance",
            "otherDeduction"};

    /** The seven fields of a pay record's deductions, in the order of §4.3. */
    static final String[] DEDUCTION_FIELDS = {"incomeTaxYen", "residentTaxYen", "healthInsuranceYen", "pensionYen",
            "employmentInsuranceYen", "otherYen", "nontaxableOtherYen"};

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private WorkPayrollJson() {
    }

    // ---------------------------------------------------------------- reading stored JSON

    /** A stored {@code payroll_settings}; EMPTY for NULL or anything that is not an object. */
    static PlacePayroll place(String json) {
        JsonNode node = object(json);
        if (node == null) {
            return PlacePayroll.EMPTY;
        }
        Long source = storedWhole(node.get("paySourcePlaceId"), 1, Long.MAX_VALUE);
        Long offset = storedWhole(node.get("payMonthOffset"), 0, OFFSET_MAX);
        Long dependents = storedWhole(node.get("dependents"), 0, DEPENDENTS_MAX);
        JsonNode student = node.get("workingStudent");
        return new PlacePayroll(source, storedEnum(node.get("payPeriod"), PayPeriod.class),
                offset == null ? null : offset.intValue(),
                storedEnum(node.get("withholdingColumn"), WithholdingColumn.class),
                dependents == null ? null : dependents.intValue(),
                student != null && student.isBoolean() ? student.booleanValue() : null,
                storedDeduction(node.get("residentTax")), storedDeduction(node.get("healthInsurance")),
                storedDeduction(node.get("pensionInsurance")), storedDeduction(node.get("employmentInsurance")),
                storedDeduction(node.get("otherDeduction")));
    }

    /** A stored {@code tax_settings}; EMPTY for NULL or anything that is not an object. */
    static MemberTax member(String json) {
        JsonNode node = object(json);
        if (node == null) {
            return MemberTax.EMPTY;
        }
        ResidentTaxStatus residentTax = null;
        Long separateYen = null;
        JsonNode resident = node.get("residentTax");
        if (resident != null && resident.isObject()) {
            residentTax = storedEnum(resident.get("status"), ResidentTaxStatus.class);
            if (residentTax == ResidentTaxStatus.SEPARATE) {
                separateYen = storedWhole(resident.get("separateYen"), 0, SEPARATE_TAX_MAX);
            }
        }
        return new MemberTax(storedEnum(node.get("residency"), TaxResidency.class), residentTax, separateYen,
                storedCost(node.get("nationalHealthInsurance")), storedCost(node.get("nationalPension")));
    }

    /** A stored {@code deductions}; null for NULL, anything that is not an object, or no field set. */
    static RecordedDeductions deductions(String json) {
        JsonNode node = object(json);
        if (node == null) {
            return null;
        }
        Long[] v = new Long[DEDUCTION_FIELDS.length];
        for (int i = 0; i < v.length; i++) {
            v[i] = storedWhole(node.get(DEDUCTION_FIELDS[i]), 0, DEDUCTION_MAX);
        }
        RecordedDeductions d = deductions(v);
        return d.isEmpty() ? null : d;
    }

    static RecordedDeductions deductions(Long[] v) {
        return new RecordedDeductions(v[0], v[1], v[2], v[3], v[4], v[5], v[6]);
    }

    private static JsonNode object(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static Long storedWhole(JsonNode node, long min, long max) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        long value = node.longValue();
        return value < min || value > max ? null : value;
    }

    private static <E extends Enum<E>> E storedEnum(JsonNode node, Class<E> type) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        for (E value : type.getEnumConstants()) {
            if (value.name().equals(node.textValue())) {
                return value;
            }
        }
        return null;
    }

    /** A DEDUCTED item without a valid amount reads as not declared (§11.10). */
    private static Deduction storedDeduction(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Deduction.UNKNOWN;
        }
        DeductionMode mode = storedEnum(node.get("mode"), DeductionMode.class);
        if (mode == DeductionMode.DEDUCTED) {
            Long yen = storedWhole(node.get("monthlyYen"), 0, MONTHLY_MAX);
            return yen == null ? Deduction.UNKNOWN : new Deduction(mode, yen);
        }
        return mode == null ? Deduction.UNKNOWN : new Deduction(mode, null);
    }

    private static SeparateCost storedCost(JsonNode node) {
        if (node == null || !node.isObject()) {
            return SeparateCost.UNKNOWN;
        }
        SeparateStatus status = storedEnum(node.get("status"), SeparateStatus.class);
        if (status == null) {
            return SeparateCost.UNKNOWN;
        }
        Long yen = status == SeparateStatus.PAID_SEPARATELY ? storedWhole(node.get("monthlyYen"), 0, INSURANCE_MAX)
                : null;
        return new SeparateCost(status, yen);
    }

    // ---------------------------------------------------------------- writing

    /** The normalised §4.1 object: declared values only. */
    static String placeJson(PlacePayroll p) {
        ObjectNode node = NODES.objectNode();
        putIfSet(node, "paySourcePlaceId", p.paySourcePlaceId());
        if (p.payPeriod() != null) {
            node.put("payPeriod", p.payPeriod().name());
        }
        if (p.payMonthOffset() != null) {
            node.put("payMonthOffset", p.payMonthOffset());
        }
        if (p.withholdingColumn() != null) {
            node.put("withholdingColumn", p.withholdingColumn().name());
        }
        if (p.dependents() != null) {
            node.put("dependents", p.dependents());
        }
        if (p.workingStudent() != null) {
            node.put("workingStudent", p.workingStudent());
        }
        Deduction[] items = items(p);
        for (int i = 0; i < PLACE_ITEMS.length; i++) {
            Deduction d = items[i];
            if (d.mode() != null) {
                ObjectNode item = node.putObject(PLACE_ITEMS[i]);
                item.put("mode", d.mode().name());
                if (d.mode() == DeductionMode.DEDUCTED && d.monthlyYen() != null) {
                    item.put("monthlyYen", d.monthlyYen());
                }
            }
        }
        return node.toString();
    }

    /** The normalised §4.2 object: declared values only. */
    static String memberJson(MemberTax m) {
        ObjectNode node = NODES.objectNode();
        if (m.residency() != null) {
            node.put("residency", m.residency().name());
        }
        if (m.residentTax() != null) {
            ObjectNode item = node.putObject("residentTax");
            item.put("status", m.residentTax().name());
            if (m.residentTax() == ResidentTaxStatus.SEPARATE && m.residentTaxSeparateYen() != null) {
                item.put("separateYen", m.residentTaxSeparateYen());
            }
        }
        putCost(node, "nationalHealthInsurance", m.nationalHealthInsurance());
        putCost(node, "nationalPension", m.nationalPension());
        return node.toString();
    }

    /** The §4.3 object with its seven keys, or null (stored NULL) when no field is set. */
    static String deductionsJson(RecordedDeductions d) {
        if (d == null || d.isEmpty()) {
            return null;
        }
        Long[] v = values(d);
        ObjectNode node = NODES.objectNode();
        for (int i = 0; i < DEDUCTION_FIELDS.length; i++) {
            if (v[i] == null) {
                node.putNull(DEDUCTION_FIELDS[i]);
            } else {
                node.put(DEDUCTION_FIELDS[i], v[i]);
            }
        }
        return node.toString();
    }

    static Long[] values(RecordedDeductions d) {
        return new Long[]{d.incomeTaxYen(), d.residentTaxYen(), d.healthInsuranceYen(), d.pensionYen(),
                d.employmentInsuranceYen(), d.otherYen(), d.nontaxableOtherYen()};
    }

    static Deduction[] items(PlacePayroll p) {
        return new Deduction[]{p.residentTax(), p.healthInsurance(), p.pensionInsurance(), p.employmentInsurance(),
                p.otherDeduction()};
    }

    private static void putIfSet(ObjectNode node, String field, Long value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putCost(ObjectNode node, String field, SeparateCost cost) {
        if (cost == null || cost.status() == null) {
            return;
        }
        ObjectNode item = node.putObject(field);
        item.put("status", cost.status().name());
        if (cost.status() == SeparateStatus.PAID_SEPARATELY && cost.monthlyYen() != null) {
            item.put("monthlyYen", cost.monthlyYen());
        }
    }

    // ---------------------------------------------------------------- strict request readers

    /** True when the field is there with a value other than JSON null. */
    static boolean given(JsonNode parent, String field) {
        JsonNode node = parent == null ? null : parent.get(field);
        return node != null && !node.isNull();
    }

    /**
     * A JSON integer in [min, max]; null when absent or JSON null. Anything else (a fraction, text, a boolean, a number
     * out of range) adds {@code message} under {@code key} and answers null.
     */
    static Long whole(JsonNode parent, String field, long min, long max, Problems problems, String key,
                      String message) {
        if (!given(parent, field)) {
            return null;
        }
        Long value = storedWhole(parent.get(field), min, max);
        if (value == null) {
            problems.add(key, message);
        }
        return value;
    }

    /** One of the enum's names, exactly; null when absent or JSON null; anything else is a problem of {@code key}. */
    static <E extends Enum<E>> E choice(JsonNode parent, String field, Class<E> type, Problems problems, String key,
                                        String message) {
        if (!given(parent, field)) {
            return null;
        }
        E value = storedEnum(parent.get(field), type);
        if (value == null) {
            problems.add(key, message);
        }
        return value;
    }

    /** {@code true} / {@code false}; null when absent or JSON null; anything else is a problem of {@code key}. */
    static Boolean bool(JsonNode parent, String field, Problems problems, String key, String message) {
        if (!given(parent, field)) {
            return null;
        }
        JsonNode node = parent.get(field);
        if (!node.isBoolean()) {
            problems.add(key, message);
            return null;
        }
        return node.booleanValue();
    }

    /** The nested object of an item; null when absent or JSON null; not an object → a problem of {@code field}. */
    static JsonNode item(JsonNode parent, String field, Problems problems, String message) {
        if (!given(parent, field)) {
            return null;
        }
        JsonNode node = parent.get(field);
        if (!node.isObject()) {
            problems.add(field, message);
            return null;
        }
        return node;
    }
}
