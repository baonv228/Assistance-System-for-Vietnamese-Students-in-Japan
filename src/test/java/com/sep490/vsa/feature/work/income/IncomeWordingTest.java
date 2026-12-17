package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.sep490.vsa.feature.work.income.IncomeFixtures.d;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.tokyo;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.wage;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * BR-W15 / REG-TAX-03 (contract §0.8): no income message says the member is within the law, safe, tax-free or how
 * much they take home. Every message the income package can build is generated and scanned.
 */
class IncomeWordingTest {

    /** {@link WorkWarnings#FORBIDDEN_PHRASES} plus the tax phrases of contract §0.8. */
    static final List<String> FORBIDDEN;

    static {
        List<String> all = new ArrayList<>(WorkWarnings.FORBIDDEN_PHRASES);
        all.addAll(List.of("miễn thuế", "không phải nộp thuế", "thực nhận", "không cần nộp thuế", "không bị đánh thuế"));
        FORBIDDEN = List.copyOf(all);
    }

    static void assertClean(String text) {
        assertThat(text).isNotBlank();
        String lower = text.toLowerCase(Locale.ROOT);
        for (String phrase : FORBIDDEN) {
            assertThat(lower).as(text).doesNotContain(phrase.toLowerCase(Locale.ROOT));
        }
    }

    @Test
    void everyIncomeMessageIsClean() {
        List<String> messages = new ArrayList<>();
        Random random = new Random(42);
        for (int i = 0; i < 300; i++) {
            int hourly = 800 + random.nextInt(700);
            int pct = random.nextInt(40);
            List<WageVersion> wages = List.of(wage(1, 3, null, hourly, pct, 0),
                    wage(2, 3, "2026-0" + (1 + random.nextInt(9)) + "-15", hourly + random.nextInt(200) - 100,
                            random.nextInt(40), 300));
            for (IncomeNotice n : IncomeNotices.minimumWage(3, "Nơi " + i, "13", "Tokyo", wages, tokyo(),
                    d("2023-01-01"), d("2026-12-31"))) {
                messages.add(n.message());
            }
            for (IncomeNotice n : IncomeNotices.nightPremium(3, "Nơi " + i, wages, RuleBook.defaults(),
                    LocalDate.of(2026, 12, 16))) {
                messages.add(n.message());
            }
            messages.add(IncomeNotices.noWage(1 + random.nextInt(5000)).message());
            messages.add(IncomeNotices.overtimeEstimated(1 + random.nextInt(5000)).message());
            for (String verification : List.of("VERIFIED", "UNVERIFIED")) {
                IncomeThreshold t = new IncomeThreshold(i, "NO_TAX_SALARY", 2026, 1_000_000L + random.nextInt(900_000),
                        "ALL", "Mốc tham khảo " + i, "https://www.nta.go.jp/", LocalDate.of(2026, 12, 16),
                        verification, null);
                for (ThresholdStatus s : ThresholdCheck.compare(random.nextInt(2_500_000), List.of(t))) {
                    messages.add(s.message());
                }
            }
        }
        messages.addAll(IncomeNotices.minimumWage(3, "Nơi", null, null, List.of(wage(1, 3, null, 900, 25, 0)), tokyo(),
                d("2026-01-01"), d("2026-12-31")).stream().map(IncomeNotice::message).toList());
        messages.add(IncomeNotices.nightEstimated().message());
        assertThat(messages).hasSizeGreaterThan(1_500);
        // every kind of message was reached
        assertThat(messages).anyMatch(m -> m.startsWith("Lương giờ "));
        assertThat(messages).anyMatch(m -> m.startsWith("Phụ cấp làm đêm "));
        assertThat(messages).anyMatch(m -> m.contains("sắp đạt mốc tham khảo"));
        assertThat(messages).anyMatch(m -> m.contains("cao hơn mốc tham khảo"));
        assertThat(messages).anyMatch(m -> m.contains("thấp hơn mốc tham khảo"));
        assertThat(messages).anyMatch(m -> m.startsWith("Chọn tỉnh của "));
        messages.forEach(IncomeWordingTest::assertClean);
    }
}
