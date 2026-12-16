package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The regulatory rules in force, read from {@code work_rule_versions} (BR-W24). A window ending on date d uses the
 * version that applies on d; a rule without a version on d is not checked for that window. Spring-free. FINAL (not a
 * stub): {@link #defaults()} holds exactly the rows the migration seeds.
 */
public final class RuleBook {

    /** 28 hours in 7 consecutive dates during term (施行規則 第19条第5項第1号; rolling window = conservative reading). */
    public static final String TERM_WEEK = "TERM_WEEK";
    /** 8 hours a date during a long vacation set by the school's 学則. */
    public static final String VACATION_DAY = "VACATION_DAY";
    /** A 7-date window holding both term and vacation dates: no official rule (UNVERIFIED, information only). */
    public static final String MIXED_WINDOW = "MIXED_WINDOW";
    /** Labour Standards Act art. 32/38: 8 hours a day, hours of every employer added up (reminder). */
    public static final String LABOR_DAY = "LABOR_DAY";
    /** Labour Standards Act art. 34: 45 minutes' break over 6 hours, 60 over 8 (reminder, per shift). */
    public static final String LABOR_BREAK = "LABOR_BREAK";
    /** Venues of 風営法 art. 2 where a student may not work at all. */
    public static final String PROHIBITED_WORKPLACE = "PROHIBITED_WORKPLACE";
    /** Phase 2. Labour Standards Act art. 32/38: 40 hours a week (Mon–Sun here), every employer added up (reminder). */
    public static final String LABOR_WEEK = "LABOR_WEEK";
    /** Phase 2. Art. 37 (4): night work 22:00–5:00 paid at least 25 % more ({@link RuleVersion#ratePct()}). */
    public static final String NIGHT_PREMIUM = "NIGHT_PREMIUM";
    /** Phase 2. Art. 37 (1): overtime (beyond 8 h a day / 40 h a week) paid at least 25 % more ({@code ratePct}). */
    public static final String OVERTIME_PREMIUM = "OVERTIME_PREMIUM";
    /** Phase 2/3. NTA No.2582: commuting allowance by public transport untaxed up to this many yen a month ({@code amountYen}). */
    public static final String COMMUTE_NONTAX = "COMMUTE_NONTAX";

    /** Every rule code the application knows (the Admin page offers these). */
    public static final List<String> CODES = List.of(TERM_WEEK, VACATION_DAY, MIXED_WINDOW, LABOR_DAY, LABOR_BREAK,
            PROHIBITED_WORKPLACE, LABOR_WEEK, NIGHT_PREMIUM, OVERTIME_PREMIUM, COMMUTE_NONTAX);

    public static final String ISA_PERMISSION_URL =
            "https://www.moj.go.jp/isa/applications/procedures/nyuukokukanri07_00003.html";
    public static final String ISA_CONDITIONS_URL = "https://www.moj.go.jp/isa/applications/procedures/16-8.html";
    public static final String LABOR_ACT_URL = "https://laws.e-gov.go.jp/law/322AC0000000049";
    public static final String NTA_COMMUTE_URL = "https://www.nta.go.jp/taxes/shiraberu/taxanswer/gensen/2582.htm";

    private static final LocalDate SEED_FROM = LocalDate.of(2000, 1, 1);
    private static final LocalDate CHECKED_ON = LocalDate.of(2026, 12, 15);

    private final List<RuleVersion> versions;

    public RuleBook(List<RuleVersion> versions) {
        this.versions = versions.stream()
                .sorted(Comparator.comparing(RuleVersion::ruleCode).thenComparing(RuleVersion::effectiveFrom))
                .toList();
    }

    public List<RuleVersion> versions() {
        return versions;
    }

    /** The version of the rule that applies on the date, if any. */
    public Optional<RuleVersion> at(String ruleCode, LocalDate day) {
        return versions.stream().filter(v -> v.ruleCode().equals(ruleCode) && v.appliesOn(day)).findFirst();
    }

    /** The limit of the rule on the date, if the rule applies and has one. */
    public Optional<Integer> limitAt(String ruleCode, LocalDate day) {
        return at(ruleCode, day).map(RuleVersion::limitMinutes);
    }

    /** The percentage of the rule on the date (NIGHT_PREMIUM, OVERTIME_PREMIUM), if the rule applies and has one. */
    public Optional<Integer> rateAt(String ruleCode, LocalDate day) {
        return at(ruleCode, day).map(RuleVersion::ratePct);
    }

    /** The amount of yen of the rule on the date (COMMUTE_NONTAX), if the rule applies and has one. */
    public Optional<Integer> amountAt(String ruleCode, LocalDate day) {
        return at(ruleCode, day).map(RuleVersion::amountYen);
    }

    /**
     * The rows seeded by V32__part_time_work.sql and V33__part_time_work_income.sql (keep them in step;
     * WorkMigrationFlowTest compares).
     */
    public static RuleBook defaults() {
        return new RuleBook(List.of(
                new RuleVersion(TERM_WEEK, SEED_FROM, null, 1680, ISA_PERMISSION_URL, CHECKED_ON, "VERIFIED",
                        "施行規則 第19条第5項第1号: 28 giờ trong 1 tuần. Xét mọi 7 ngày liên tiếp là cách tính thận trọng"
                                + " (chưa thấy văn bản chính thức nói tuần bắt đầu từ ngày nào)."),
                new RuleVersion(VACATION_DAY, SEED_FROM, null, 480, ISA_PERMISSION_URL, CHECKED_ON, "VERIFIED",
                        "施行規則 第19条第5項第1号: 8 giờ một ngày trong kỳ nghỉ dài do học quy (学則) của trường quy định."),
                new RuleVersion(MIXED_WINDOW, SEED_FROM, null, null, ISA_PERMISSION_URL, CHECKED_ON, "UNVERIFIED",
                        "Không có quy định cho 7 ngày có cả ngày học và ngày nghỉ dài."),
                new RuleVersion(LABOR_DAY, SEED_FROM, null, 480, LABOR_ACT_URL, CHECKED_ON, "VERIFIED",
                        "労働基準法 第32条, 第38条: 8 giờ một ngày, giờ ở mọi nơi làm được cộng lại."),
                new RuleVersion(LABOR_BREAK, SEED_FROM, null, null, LABOR_ACT_URL, CHECKED_ON, "VERIFIED",
                        "労働基準法 第34条: nghỉ ít nhất 45 phút khi làm quá 6 giờ, 60 phút khi làm quá 8 giờ."),
                new RuleVersion(PROHIBITED_WORKPLACE, SEED_FROM, null, null, ISA_CONDITIONS_URL, CHECKED_ON,
                        "VERIFIED", "施行規則 第19条第5項, 風営法 第2条: không được làm ở các cơ sở này, kể cả rửa bát, dọn dẹp."),
                new RuleVersion(LABOR_WEEK, SEED_FROM, null, 2400, LABOR_ACT_URL, CHECKED_ON, "VERIFIED",
                        "労働基準法 第32条, 第38条: 40 giờ một tuần, giờ ở mọi nơi làm được cộng lại. Sổ tính tuần từ thứ Hai"
                                + " đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ ngày khác."),
                new RuleVersion(NIGHT_PREMIUM, SEED_FROM, null, null, LABOR_ACT_URL, CHECKED_ON, "VERIFIED",
                        "労働基準法 第37条第4項: làm từ 22:00 đến 5:00 được trả thêm ít nhất 25%.", 25, null),
                new RuleVersion(OVERTIME_PREMIUM, SEED_FROM, null, null, LABOR_ACT_URL, CHECKED_ON, "VERIFIED",
                        "労働基準法 第37条第1項: giờ làm vượt giờ chuẩn được trả thêm ít nhất 25% (quá 60 giờ một tháng: 50%,"
                                + " sổ không tính phần này).", 25, null),
                new RuleVersion(COMMUTE_NONTAX, SEED_FROM, null, null, NTA_COMMUTE_URL, CHECKED_ON, "VERIFIED",
                        "Tiền đi lại bằng phương tiện công cộng không tính vào thu nhập chịu thuế đến 150.000 yên một tháng"
                                + " (国税庁 タックスアンサー No.2582).", null, 150000)));
    }
}
