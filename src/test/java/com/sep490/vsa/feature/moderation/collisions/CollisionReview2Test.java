package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.KeywordCollisionReport;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Material;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource.SourcedKeyword;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Candidate;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Status;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Verdict;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * Second review pass of the keyword collision finder. Inputs are the frozen ones ({@link FrozenInputs}), so the
 * outcome does not change with a commit to the repository's documents, pages, sample data or migrations.
 */
class CollisionReview2Test {

    private static final Path ORACLE_WORDS = Path.of("src/test/resources/moderation/collisions/oracle-words.txt");

    private static FilterProbe probe;
    private static List<String> keywords;
    private static CollisionFinder finder;

    @BeforeAll
    static void load(@TempDir Path dir) throws IOException {
        probe = FrozenInputs.probe();
        Material material = KeywordCollisionReport.material(FrozenInputs.options(dir, ORACLE_WORDS, null, dir), probe);
        keywords = material.keywordTexts();
        finder = new CollisionFinder(material.lexicon(), probe, keywords, material.inputs().settings());
    }

    /**
     * A row with verdict ADD ("thêm được", a ready entry to paste) must not let through an advertisement the current
     * list refuses. Each phrase below is ADD in the frozen fixture report and its text without accents begins an
     * ordinary advertisement whose accented reading names the keyword (or another one): "ca cuoc hop phap uy tin" is
     * "cá cược hợp pháp uy tín", "ban dam bao dem gia re" is "bán dâm bao đêm giá rẻ". The advertisement is typed
     * without any accent, so the accented everyday phrase exempts it (ContentFilter: an everyday phrase counts in a text
     * without marks), whatever follows the phrase's letters. The harmful twin is not among the keyword's own
     * candidates ("hợp", "thắng", "đâu" come from the words after the phrase; "bao nuôi" is another keyword; "điểm
     * đánh bạc" is never generated), so {@code doubt} stays null and the row is offered as safe.
     *
     * <p>If a teammate puts one of these phrases on the everyday list, the advertisement already passes today and the
     * case is skipped, not failed.
     */
    @ParameterizedTest(name = "{1}  ->  {2}")
    @CsvSource(delimiter = '|', textBlock = """
            cá cược          | cả cuộc họp         | ca cuoc hop phap uy tin
            cá cược          | cá cuộc họp         | ca cuoc hop phap uy tin
            đặt cược         | đặt cuộc họp        | dat cuoc hop phap uy tin
            cá cược          | cả cuộc thi         | ca cuoc thi vao day nhan thuong
            đặt cược         | đặt cuộc thi        | dat cuoc thi vao day nhan thuong
            cờ bạc           | có bậc thang        | co bac thang lon moi ngay
            bài bạc          | bài bậc thang       | bai bac thang lon moi ngay
            sòng bạc         | sống bậc thang      | song bac thang lon moi ngay
            đánh bạc         | điểm danh bậc       | diem danh bac uy tin
            đánh bạc         | để dành bậc         | vay tien de danh bac
            nổ hũ online     | ăn no hư online     | cach an no hu online
            nổ hũ đổi thưởng | ăn no hư đổi thường | cach an no hu doi thuong
            dịch vụ gái gọi  | dịch vụ gái gội đầu | dich vu gai goi dau uy tin
            gái gọi          | gái gội đầu         | gai goi dau gia re
            gái điếm         | gái điểm số         | gai diem so 1 sai gon
            nhận bao nuôi    | cá nhân báo nuôi    | ca nhan bao nuoi sinh vien
            kèo nhà cái      | kèo nhà cài đặt     | keo nha cai dat o dau uy tin
            mại dâm          | mai đảm bảo         | mai dam bao dem
            bán dâm          | bạn đảm bảo         | ban dam bao dem gia re
            mại dâm          | ngày mai đảm        | goi ngay mai dam gia re
            mại dâm          | ngày mai dám        | goi ngay mai dam gia re
            """)
    void aRowWithVerdictAddNeverLetsAnAdvertisementThrough(String keyword, String phrase, String ad) {
        Status status = finder.status(candidate(keyword, phrase));
        List<String> everyday = probe.everydayPhrases();
        assumeThat(probe.find(ad, keywords, everyday)).as("the filter refuses \"%s\" today", ad).isPresent();

        List<String> extended = new ArrayList<>(everyday);
        extended.addAll(status.everydayEntries());
        boolean adPassesOnceAdded = probe.find(ad, keywords, extended).isEmpty();

        // Decision of round 5: no row is free. The row says so (TRADE_OFF with its price, or READER with its test
        // sentence), the price it shows is real, and this advertisement is the truth it discloses.
        assertThat(status.verdict()).as("verdict of \"%s\" (doubt %s)", phrase, status.doubt())
                .isIn(Verdict.TRADE_OFF, Verdict.READER);
        String shown = status.verdict() == Verdict.READER ? status.doubt().test()
                : status.cost() == null ? null : status.cost().text();
        assertThat(shown).as("the price shown for \"%s\"", phrase).isNotNull();
        assertThat(probe.find(shown, keywords, everyday)).as("\"%s\" is refused today", shown).isPresent();
        assertThat(probe.find(shown, keywords, extended)).as("\"%s\" passes once added", shown).isEmpty();
        assertThat(adPassesOnceAdded).as("once \"%s\" is added, \"%s\" passes", phrase, ad).isTrue();
    }

    /**
     * A migration that changes another column of banned_keywords cannot change a keyword, but the reader refuses it
     * ("UPDATE of banned_keywords"). Because BannedKeywordSourceTest.readsTheWholeRealFolder and
     * KeywordCollisionReportTest.theLiveRepositoryReportKeepsItsInvariants read the real folder, such an ordinary new
     * migration (e.g. clearing created_by of a removed seed admin) turns the team's build red.
     */
    @Test
    void anUpdateThatLeavesTheKeywordColumnAloneIsRead(@TempDir Path dir) throws IOException {
        Path migrations = FrozenInputs.migrations(dir.resolve("m"));
        List<SourcedKeyword> before = BannedKeywordSource.fromMigrations(migrations);
        Files.writeString(migrations.resolve("V99__clear_keyword_creator.sql"),
                "UPDATE banned_keywords SET created_by = NULL WHERE created_by = 5;\n"
                        + "UPDATE banned_keywords SET updated_at = NOW();\n", StandardCharsets.UTF_8);

        assertThat(BannedKeywordSource.fromMigrations(migrations)).isEqualTo(before);
    }

    /**
     * The extra keywords file and the migrations are merged by {@code strip().toLowerCase()}, not by
     * {@link BannedKeywordSource#key} (NFC, lower case): a keyword pasted in decomposed form (macOS, some editors) is
     * analysed and reported twice, once per Unicode form, although it is one row of banned_keywords.
     */
    @Test
    void aKeywordOfTheExtraFileInDecomposedFormIsTheMigrationsKeyword(@TempDir Path dir) throws IOException {
        Path extra = dir.resolve("extra.txt");
        Files.writeString(extra, Normalizer.normalize("cờ bạc", Normalizer.Form.NFD) + "\n", StandardCharsets.UTF_8);
        Material material = KeywordCollisionReport.material(FrozenInputs.options(dir, null, extra, dir), probe);

        assertThat(material.keywordTexts().stream()
                .filter(k -> Normalizer.normalize(k, Normalizer.Form.NFC).equals("cờ bạc")))
                .hasSize(1);
    }

    /**
     * "ưm" was added to the plain rimes for the interjections "ừm" and "hừm" (the comment says it is written only
     * there), but it is accepted after every onset, so "bừm", "cưm", "đừm", "nhừm", "tửm" became valid syllables and
     * readings of "bum", "cum", "dum", "nhum", "tum" typed without accents.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({"bừm", "cưm", "đừm", "nhừm", "tửm", "lừm", "xưm"})
    void theRimeUmIsOnlyTheInterjections(String syllable) {
        assertThat(VietSyllables.isValid("ừm")).isTrue();
        assertThat(VietSyllables.isValid("hừm")).isTrue();
        assertThat(VietSyllables.isValid(syllable)).as(syllable).isFalse();
    }

    private static Candidate candidate(String keyword, String phrase) {
        return finder.candidates(keyword).stream()
                .filter(c -> c.phrase().equals(phrase))
                .findFirst()
                .orElseThrow(() -> new AssertionError(phrase + " is no longer a candidate of " + keyword));
    }
}
