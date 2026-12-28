package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract §7.5: no payroll text says the member is within the law, safe or tax-free, and "thực nhận" appears only
 * inside {@link WorkWarnings#PAYROLL_ALLOWED_PHRASES}. Every text of {@link PayrollTexts} and every text the calculator
 * puts into a result (over many generated requests) is scanned.
 */
class PayrollWordingTest {

    /** {@link WorkWarnings#FORBIDDEN_PHRASES} plus the tax phrases of contract §7.5. */
    static final List<String> FORBIDDEN;

    static {
        List<String> all = new ArrayList<>(WorkWarnings.FORBIDDEN_PHRASES);
        all.addAll(List.of("miễn thuế", "không phải nộp thuế", "không cần nộp thuế", "không bị đánh thuế",
                "thực nhận"));
        FORBIDDEN = List.copyOf(all);
    }

    /** Not blank; once the allowed phrases are taken out, none of {@link #FORBIDDEN} (case ignored). */
    static void assertClean(String text) {
        assertThat(text).isNotBlank();
        String rest = text;
        for (String allowed : WorkWarnings.PAYROLL_ALLOWED_PHRASES) {
            rest = rest.replace(allowed, " ");
        }
        String lower = rest.toLowerCase(Locale.ROOT);
        for (String phrase : FORBIDDEN) {
            assertThat(lower).as(text).doesNotContain(phrase.toLowerCase(Locale.ROOT));
        }
    }

    @Test
    void theAllowedPhrasesAreTheOnlyOnesWithThucNhan() {
        assertThat(WorkWarnings.PAYROLL_ALLOWED_PHRASES).allSatisfy(p -> assertThat(p).contains("thực nhận"));
        assertClean(WorkWarnings.PAYROLL_DISCLAIMER);
        assertClean(PayrollTexts.NET_ESTIMATE_LABEL);
        assertThat(PayrollTexts.NET_ESTIMATE_LABEL).isEqualTo("Lương thực nhận dự kiến");
        // the check itself catches the word outside them
        assertThatThrownBy(() -> assertClean("Bạn thực nhận 100.000 yên")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertClean("Thu nhập này được miễn thuế")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertClean("Lương thực nhận dự kiến là chắc chắn"))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void everyTextOfPayrollTextsIsClean() throws IllegalAccessException {
        List<String> texts = new ArrayList<>();
        for (Field field : PayrollTexts.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            collect(field.get(null), texts);
        }
        for (String code : PayrollTexts.REASON_CODES) {
            for (int year = 2020; year <= 2030; year++) {
                Payroll.Message reason = PayrollTexts.reason(code, year);
                assertThat(reason.code()).isEqualTo(code);
                assertThat(reason.message()).doesNotContain("{").doesNotContain("}");
                assertFix(reason.fix());
                texts.add(reason.message());
            }
        }
        for (String code : PayrollTexts.WARNING_CODES) {
            Payroll.Message warning = PayrollTexts.warning(code);
            assertThat(warning.code()).isEqualTo(code);
            assertFix(warning.fix());
            texts.add(warning.message());
        }
        for (String code : PayrollTexts.LINE_CODES) {
            texts.add(PayrollTexts.lineLabel(code, null));
            texts.add(PayrollTexts.lineLabel(code, PayrollFixtures.LABEL_2026));
            texts.add(PayrollTexts.lineLabel(code, PayrollFixtures.LABEL_2027));
        }
        for (String code : PayrollTexts.SEPARATE_CODES) {
            texts.add(PayrollTexts.separateLabel(code));
        }
        assertThat(texts).hasSizeGreaterThan(250);
        texts.forEach(PayrollWordingTest::assertClean);
        // every reason and warning has its text
        assertThat(PayrollTexts.REASON_CODES).hasSize(15);
        assertThat(PayrollTexts.WARNING_CODES).containsExactly("PAY_MONTH_ASSUMED", "MULTIPLE_KOU", "NO_WAGE",
                "BASE_CLAMPED", "NEGATIVE_NET");
        assertThat(PayrollTexts.NOTES).hasSize(4);
    }

    @Test
    void unknownCodesAreRefused() {
        assertThatThrownBy(() -> PayrollTexts.reason("NOPE", 2026)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayrollTexts.warning("NOPE")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayrollTexts.lineLabel("NOPE", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayrollTexts.separateLabel("NOPE")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theNoTableReasonNamesThePayYear() {
        assertThat(PayrollTexts.reason(PayrollTexts.NO_TABLE, 2025).message())
                .isEqualTo("Chưa có bảng thuế cho lương trả trong năm 2025, nên chưa ước tính được thuế của tháng"
                        + " này.");
        assertThat(PayrollTexts.reason(PayrollTexts.NO_TABLE, 2028).message()).contains("năm 2028");
    }

    /** Every text the calculator writes into a result, over generated requests, is clean. */
    @Test
    void everyTextTheCalculatorWritesIsClean() {
        Random random = new Random(20261222);
        Set<String> texts = new LinkedHashSet<>();
        Set<String> reasonCodes = new LinkedHashSet<>();
        Set<String> warningCodes = new LinkedHashSet<>();
        for (int i = 0; i < 400; i++) {
            int year = 2025 + random.nextInt(4);
            Map<Long, PlacePayroll> places = new HashMap<>();
            Map<Long, String> names = new HashMap<>();
            List<IncomeLine> lines = new ArrayList<>();
            List<RecordedPay> records = new ArrayList<>();
            int placeCount = 1 + random.nextInt(4);
            for (long id = 1; id <= placeCount; id++) {
                names.put(id, "Nơi làm " + id);
                places.put(id, randomPlace(random, placeCount));
                for (int m = 0; m < 4; m++) {
                    YearMonth month = YearMonth.of(year, 1 + random.nextInt(12));
                    long base = random.nextInt(10) == 0 ? 0 : random.nextInt(900_000);
                    lines.add(new IncomeLine(month, id, 1, 60, 0, 0, 1, random.nextInt(3) == 0 ? 60 : 0, false,
                            base, 0, 0, random.nextInt(4) == 0 ? random.nextInt(200_000) : 0));
                    if (random.nextInt(5) == 0) {
                        records.add(new RecordedPay(records.size() + 1, month, id, random.nextInt(800_000),
                                maybe(random, 30_000), maybe(random, 700_000), random.nextBoolean() ? null
                                : new RecordedDeductions(maybe(random, 50_000), maybe(random, 20_000),
                                maybe(random, 20_000), maybe(random, 30_000), maybe(random, 5_000),
                                maybe(random, 40_000), maybe(random, 20_000))));
                    }
                }
            }
            Payroll.Year result = PayrollCalculator.compute(new PayrollRequest(year, lines, records, places, names,
                    randomMember(random), PayrollFixtures.TABLES, PayrollFixtures.RULES));
            for (Payroll.Message note : result.notes()) {
                texts.add(note.message());
            }
            for (Payroll.SeparateItem item : result.separatelyPaid()) {
                texts.add(item.label());
            }
            for (Payroll.Month month : result.months()) {
                if (month.dataset() != null) {
                    texts.add(month.dataset().labelVi());
                }
                for (Payroll.Slip slip : month.slips()) {
                    for (Payroll.Message m : slip.reasons()) {
                        texts.add(m.message());
                        reasonCodes.add(m.code());
                        assertFix(m.fix());
                    }
                    for (Payroll.Message m : slip.warnings()) {
                        texts.add(m.message());
                        warningCodes.add(m.code());
                        assertFix(m.fix());
                    }
                    texts.add(slip.withholding().label());
                    for (Payroll.Line line : slip.lines()) {
                        texts.add(line.label());
                    }
                }
            }
        }
        texts.forEach(PayrollWordingTest::assertClean);
        // the generated requests reached every reason and every warning
        assertThat(reasonCodes).containsExactlyInAnyOrderElementsOf(PayrollTexts.REASON_CODES);
        assertThat(warningCodes).containsExactlyInAnyOrderElementsOf(PayrollTexts.WARNING_CODES);
    }

    private static Long maybe(Random random, int bound) {
        return random.nextInt(3) == 0 ? null : (long) random.nextInt(bound);
    }

    private static <T> T pick(Random random, T[] values) {
        int i = random.nextInt(values.length + 1);
        return i == values.length ? null : values[i];
    }

    private static Deduction randomDeduction(Random random) {
        return switch (random.nextInt(5)) {
            case 0 -> Deduction.UNKNOWN;
            case 1 -> new Deduction(DeductionMode.NOT_APPLICABLE, null);
            case 2 -> new Deduction(DeductionMode.DEDUCTED, null);
            default -> new Deduction(DeductionMode.DEDUCTED, (long) random.nextInt(40_000));
        };
    }

    private static PlacePayroll randomPlace(Random random, int placeCount) {
        Long source = random.nextInt(3) == 0 ? (long) (1 + random.nextInt(placeCount)) : null;
        Integer offset = random.nextInt(4) == 0 ? null : random.nextInt(4);
        Integer dependents = random.nextInt(6) == 0 ? null : random.nextInt(9);
        Boolean student = random.nextInt(6) == 0 ? null : random.nextBoolean();
        return new PlacePayroll(source, pick(random, PayPeriod.values()), offset,
                pick(random, WithholdingColumn.values()), dependents, student, randomDeduction(random),
                randomDeduction(random), randomDeduction(random), randomDeduction(random), randomDeduction(random));
    }

    private static MemberTax randomMember(Random random) {
        return new MemberTax(pick(random, TaxResidency.values()), pick(random, ResidentTaxStatus.values()),
                maybe(random, 20_000), new SeparateCost(pick(random, SeparateStatus.values()), maybe(random, 20_000)),
                new SeparateCost(pick(random, SeparateStatus.values()), maybe(random, 20_000)));
    }

    private static void assertFix(String fix) {
        assertThat(fix).isIn(null, "MEMBER_SETTINGS", "PLACE_PAYROLL", "PAY_RECORD");
    }

    private static void collect(Object value, List<String> texts) {
        if (value instanceof String s) {
            texts.add(s);
        } else if (value instanceof Payroll.Message m) {
            texts.add(m.message());
            assertFix(m.fix());
        } else if (value instanceof Iterable<?> list) {
            for (Object item : list) {
                collect(item, texts);
            }
        } else if (value instanceof Map<?, ?> map) {
            map.values().forEach(v -> collect(v, texts));
        }
    }
}
