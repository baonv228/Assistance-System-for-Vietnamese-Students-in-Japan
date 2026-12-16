package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Vietnamese sentences (contract §5, BR-W15): "dự kiến" vs "đã ghi nhận", exact texts, the prohibited-workplace
 * warning, and no message ever holding a phrase of {@link WorkWarnings#FORBIDDEN_PHRASES}.
 */
class WorkMessagesTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    private String termMessage(WorkFixtures.Sheet sheet) {
        return warnings(engine.evaluate(sheet.ctx(), SUN, SUN), RuleBook.TERM_WEEK).get(0).message();
    }

    @Test
    void termWeekTexts() {
        assertThat(termMessage(sheet().spread(MON, 1500, Kind.PLANNED)))
                .isEqualTo("Tổng giờ dự kiến của 7 ngày 14–20/12 là 25 giờ, sắp đạt giới hạn 28 giờ.");
        assertThat(termMessage(sheet().spread(MON, 1500, Kind.ACTUAL)))
                .isEqualTo("Tổng giờ đã ghi nhận của 7 ngày 14–20/12 là 25 giờ, sắp đạt giới hạn 28 giờ.");
        assertThat(termMessage(sheet().spread(MON, 1680, Kind.PENDING)))
                .isEqualTo("Tổng giờ dự kiến của 7 ngày 14–20/12 đạt đúng giới hạn 28 giờ.");
        assertThat(termMessage(sheet().spread(MON, 1680, Kind.ACTUAL)))
                .isEqualTo("Tổng giờ đã ghi nhận của 7 ngày 14–20/12 đạt đúng giới hạn 28 giờ.");
        assertThat(termMessage(sheet().spread(MON, 1500, Kind.ACTUAL).on(SUN, 200, Kind.PLANNED)))
                .isEqualTo("Tổng giờ dự kiến của 7 ngày 14–20/12 là 28 giờ 20 phút, vượt 20 phút so với giới hạn 28 giờ.");
    }

    @Test
    void recordedWordingNamesTheRecordedFigure() {
        // 1,690 recorded (already over) + 100 planned: the sentence says what is recorded, the fields the forecast
        WorkWarning warning = warnings(engine.evaluate(sheet().spread(MON, 1690, Kind.ACTUAL)
                .on(SUN, 100, Kind.PLANNED).ctx(), SUN, SUN), RuleBook.TERM_WEEK).get(0);
        assertThat(warning.message()).isEqualTo("Tổng giờ đã ghi nhận của 7 ngày 14–20/12 là 28 giờ 10 phút, vượt 10"
                + " phút so với giới hạn 28 giờ.");
        assertThat(warning.actualSeverity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(warning.forecastMinutes()).isEqualTo(1790);
        assertThat(warning.exceededMinutes()).isEqualTo(110);
        assertThat(warning.basisNote()).isEqualTo("Cách tính thận trọng: xét mọi 7 ngày liên tiếp.");
        assertThat(warning.verification()).isEqualTo("VERIFIED");
        assertThat(warning.sourceUrl()).isEqualTo(RuleBook.ISA_PERMISSION_URL);
    }

    @Test
    void vacationDayRecordedReached() {
        WorkWarning warning = warnings(engine.evaluate(sheet().vacation("2026-12-20", "2026-12-31")
                .on(d("2026-12-24"), 480, Kind.ACTUAL).ctx(), d("2026-12-24"), d("2026-12-24")),
                RuleBook.VACATION_DAY).get(0);
        assertThat(warning.code()).isEqualTo("VACATION_DAY_REACHED");
        assertThat(warning.message()).isEqualTo("Ngày 24/12 (kỳ nghỉ dài): tổng giờ đã ghi nhận đạt đúng giới hạn 8"
                + " giờ/ngày.");
        assertThat(warning.remainingMinutes()).isZero();
        assertThat(warning.exceededMinutes()).isZero();
    }

    @Test
    void prohibitedWorkplace() {
        WorkWarning warning = WorkWarnings.prohibitedWorkplace("Quán A", "Pachinko, slot, mạt chược",
                RuleBook.defaults(), d("2026-12-15"));
        assertThat(warning.code()).isEqualTo(RuleBook.PROHIBITED_WORKPLACE);
        assertThat(warning.ruleCode()).isEqualTo(RuleBook.PROHIBITED_WORKPLACE);
        assertThat(warning.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(warning.message()).isEqualTo("“Quán A” thuộc loại “Pachinko, slot, mạt chược”. Du học sinh không"
                + " được làm thêm ở cơ sở thuộc loại này, kể cả việc rửa bát hay dọn dẹp. Hãy kiểm tra lại với nhà"
                + " trường.");
        assertThat(warning.sourceUrl()).isEqualTo(RuleBook.ISA_CONDITIONS_URL);
        assertThat(warning.verification()).isEqualTo("VERIFIED");
        assertThat(warning.basis()).isNull();
        assertThat(warning.basisNote()).isNull();
        assertThat(warning.windowCount()).isEqualTo(1);
        assertThat(warning.from()).isNull();
        assertThat(warning.to()).isNull();
        assertThat(warning.forecastMinutes()).isNull();
        assertThat(warning.shiftId()).isNull();

        // a version that ended: the latest one still names the source; no version at all: the official page, UNVERIFIED
        RuleBook ended = WorkFixtures.replacing(RuleBook.PROHIBITED_WORKPLACE,
                WorkFixtures.version(RuleBook.PROHIBITED_WORKPLACE, "2000-01-01", "2026-01-01", null));
        assertThat(WorkWarnings.prohibitedWorkplace("Quán A", "Pachinko", ended, d("2026-12-15")).sourceUrl())
                .isEqualTo("https://example.test/PROHIBITED_WORKPLACE");
        WorkWarning none = WorkWarnings.prohibitedWorkplace("Quán A", "Pachinko",
                without(RuleBook.PROHIBITED_WORKPLACE), d("2026-12-15"));
        assertThat(none.sourceUrl()).isEqualTo(RuleBook.ISA_CONDITIONS_URL);
        assertThat(none.verification()).isEqualTo("UNVERIFIED");
        assertThatThrownBy(() -> WorkWarnings.prohibitedWorkplace(null, "x", RuleBook.defaults(), d("2026-12-15")))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void noMessageClaimsTheMemberIsWithinTheLaw() {
        List<String> texts = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        // hand-made sheets reaching every level
        List<WorkContext> contexts = new ArrayList<>(List.of(
                sheet().spread(MON, 1500, Kind.PLANNED).ctx(),
                sheet().spread(MON, 1680, Kind.ACTUAL).ctx(),
                sheet().spread(MON, 1800, Kind.PENDING).on(SUN, 600, Kind.ACTUAL).ctx(),
                sheet().vacation("2026-12-18", "2026-12-31").spread(MON, 1440, Kind.PLANNED)
                        .on(d("2026-12-18"), 480, Kind.PLANNED).on(SUN, 500, Kind.PLANNED)
                        .shift("2026-12-19T22:00", "2026-12-20T07:00", 30, Kind.PLANNED).ctx()));
        Random random = new Random(42);
        for (int i = 0; i < 300; i++) {
            LocalDate from = d("2026-01-05").plusDays(random.nextInt(600));
            contexts.add(WorkFixtures.randomContext(random, from.minusDays(8), from.plusDays(38),
                    60 + random.nextInt(1620)));
        }
        for (WorkContext ctx : contexts) {
            LocalDate from = ctx.shifts().isEmpty() ? MON : ctx.shifts().get(0).start().toLocalDate();
            Evaluation e = engine.evaluate(ctx, from.minusDays(3), from.plusDays(30));
            for (WorkWarning w : e.warnings()) {
                texts.add(w.message());
                if (w.basisNote() != null) {
                    texts.add(w.basisNote());
                }
                codes.add(w.code());
            }
        }
        texts.add(WorkWarnings.prohibitedWorkplace("Quán B", "Câu lạc bộ đêm phục vụ rượu sau 0 giờ",
                RuleBook.defaults(), d("2026-12-15")).message());
        texts.add(WorkWarnings.DISCLAIMER);
        assertThat(codes).containsAll(List.of("TERM_WEEK_WARNING", "TERM_WEEK_REACHED", "TERM_WEEK_EXCEEDED",
                "VACATION_DAY_REACHED", "VACATION_DAY_EXCEEDED", "MIXED_WINDOW_INFO", "LABOR_DAY_INFO",
                "LABOR_BREAK_INFO"));
        assertThat(texts).hasSizeGreaterThan(1000);
        for (String text : texts) {
            String lower = text.toLowerCase(Locale.ROOT);
            for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
                assertThat(lower).as(text).doesNotContain(phrase.toLowerCase(Locale.ROOT));
            }
        }
    }
}
