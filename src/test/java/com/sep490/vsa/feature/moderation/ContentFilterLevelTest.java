package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.moderation.ContentFilter.Finding;
import com.sep490.vsa.feature.moderation.ContentFilter.Keyword;
import com.sep490.vsa.feature.moderation.ContentFilter.KeywordRow;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ContentFilter.Why;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The two levels of a banned keyword and the way a match is found (docs/moderation/thiet-ke-tu-nghi-ngo.md, section 3),
 * against the keywords and levels the migrations give a database (V1, V5, V6, V46). Written "LEVEL WHY keyword"; "-" =
 * nothing found.
 */
class ContentFilterLevelTest {

    private static final List<KeywordRow> ROWS = migratedKeywords();
    private static final List<Keyword> KEYWORDS = ROWS.stream()
            .map(row -> Keyword.of(row.id(), row.level(), row.keyword()).orElseThrow()).toList();

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ModerationSchema schema = mock(ModerationSchema.class);
    private final KeywordHits hits = mock(KeywordHits.class);
    private ContentFilter filter;

    @BeforeEach
    void aDatabaseWithLevels() {
        when(schema.ready()).thenReturn(true);
        doReturn(ROWS).when(jdbc).query(anyString(), any(RowMapper.class));
        filter = new ContentFilter(jdbc, Clock.systemUTC(), schema, hits);
    }

    /** V1's four words, V5 and V6 in file order; REVIEW for those V46 names. */
    private static List<KeywordRow> migratedKeywords() {
        List<String> keywords = new ArrayList<>(List.of("vay nóng", "cá độ", "visa nhanh", "việc nhẹ lương cao"));
        for (String file : List.of("V5__prostitution_gambling_keywords.sql",
                "V6__general_prostitution_gambling_keywords.sql")) {
            String sql = migration(file);
            Matcher m = Pattern.compile("\\('([^']+)'\\)").matcher(sql.substring(sql.indexOf("VALUES")));
            while (m.find()) {
                keywords.add(m.group(1));
            }
        }
        String levels = migration("V46__suspicious_keywords_and_held_content.sql");
        String update = levels.substring(levels.indexOf("UPDATE banned_keywords"),
                levels.indexOf("ALTER TABLE moderation_scans"));
        List<KeywordRow> rows = new ArrayList<>();
        for (String keyword : keywords) {
            rows.add(new KeywordRow(rows.size() + 1, keyword,
                    update.contains("'" + keyword + "'") ? Level.REVIEW : Level.BLOCK));
        }
        return rows;
    }

    private static String migration(String file) {
        try (var in = ContentFilterLevelTest.class.getResourceAsStream("/db/migration/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.strip().startsWith("--")).reduce("", (a, b) -> a + b + "\n");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String found(String text) {
        return ContentFilter.strongest(text, KEYWORDS, true).map(ContentFilterLevelTest::written).orElse("-");
    }

    private static String written(Finding f) {
        return f.level() + " " + f.why() + " " + f.keyword();
    }

    private static void assertClean(String... texts) {
        for (String text : texts) {
            assertThat(found(text)).as(text).isEqualTo("-");
        }
    }

    private static void assertFound(String expected, String... texts) {
        for (String text : texts) {
            assertThat(found(text)).as(text).isEqualTo(expected);
        }
    }

    @Test
    void theMigrationsGiveBothLevels() {
        assertThat(ROWS).filteredOn(row -> row.level() == Level.REVIEW).extracting(KeywordRow::keyword)
                .contains("vay nóng", "nhà cái", "chơi lô đề", "パパ活");
        assertThat(ROWS).filteredOn(row -> row.level() == Level.BLOCK).extracting(KeywordRow::keyword)
                .contains("fb88", "kèo nhà cái", "nhận bao nuôi", "massage happy ending");
    }

    // ---------------------------------------------------------------- the level rules

    @Test
    void aClearAdvertisementIsRefusedHoweverItIsWritten() {
        assertFound("BLOCK WORD fb88", "Vào fb88 đi mọi người", "ｆｂ８８ khuyến mãi");
        assertFound("BLOCK DISGUISED fb88", "Vào f b 8 8 đi", "f.b.8.8", "f b 88 uy tín");
        assertFound("BLOCK WORD đá gà trực tiếp", "Đá gà trực tiếp mỗi tối", "Vao xem da ga truc tiep nhé");
        assertFound("BLOCK WORD 風俗求人", "風俗求人あります");
        // "nhà cái" alone would only be held: the clearer keyword decides, wherever it stands in the list
        assertFound("BLOCK WORD nhà cái uy tín", "Nhà cái lừa đảo nhiều, đây là nhà cái uy tín");
    }

    @Test
    void aWordThatOnlyNamesTheSubjectIsHeld() {
        assertFound("REVIEW WORD nhà cái", "Mọi người cẩn thận với nhà cái lừa đảo", "NHÀ CÁI", "nhà - cái",
                "Nha cai lua dao", "nhà cái");
        assertFound("REVIEW WORD vay nóng", "Đừng vay nóng nhé", "vay nong lai thap", "vay_nóng", "vay...nóng",
                "vay🔥nóng", "ｖａｙ ｎóng", "𝐯𝐚𝐲 𝐧𝐨𝐧𝐠", "va\u00ADy nóng");
        assertFound("REVIEW WORD cờ bạc", "Bạn mình nghiện cờ bạc, làm sao giúp?", "Tối rủ nhau chơi co bac");
        assertFound("REVIEW WORD casino", "Casino ở Osaka mở chưa", "Casinos in Las Vegas");
        assertFound("REVIEW WORD パチンコ", "昨日パチンコに行った", "ﾊﾟﾁﾝｺ", "パチ☆ンコ");
        assertFound("REVIEW WORD 風俗", "風俗店で働くのは禁止です");
        assertFound("REVIEW WORD chơi lô đề", "Tối nay chơi lô đề không", "Vao day choi lo de nhé");
        assertFound("REVIEW WORD オンラインカジノ", "オンラインカジノは違法です");
    }

    @Test
    void whoeverHidesTheWordIsRefusedAtOnce() {
        assertFound("BLOCK DISGUISED vay nóng", "v.a.y n0ng", "vaynong", "#vaynong uy tín", "v4y nóng", "v@y nóng",
                "va\u200By nóng", "v\u0430y nóng", "v.a.y n.ó.n.g lãi thấp", "v a y n o n g");
        assertFound("BLOCK DISGUISED nhà cái", "n h à c á i", "N-H-À C-Á-I", "nhacai", "chơi nhàcái", "nh4 cai");
        assertFound("BLOCK DISGUISED casino", "c a s i n o", "c@sino", "ca$ino", "cas1no", "c.a.s.i.n.o");
        assertFound("BLOCK DISGUISED pachinko", "quanpachinkoueno");
        assertFound("BLOCK DISGUISED パチンコ", "パ チ ン コ", "パ・チ・ン・コ");
        assertFound("BLOCK DISGUISED カジノ", "カ☆ジ☆ノ", "カ。ジ。ノ");
        // Hidden once is enough, also when the text names the word openly too
        assertFound("BLOCK DISGUISED nhà cái", "Nhà cái nào uy tín? Vào nhacai này");
    }

    /** "@" and "$" between letters cut apart are letters too, however far away; the sign may also only divide them. */
    @Test
    void aSignStandingAloneBesideASingleLetterIsReadAsTheLetter() {
        assertFound("BLOCK DISGUISED cá cược bóng đá",
                "Nhận c              @  c         ư      ợ            c bóng đá", "nhan c   @   c   u   o   c bong da",
                "Nhận c.@.c.ư.ợ.c bóng đá", "Nhận c\n@\nc\nư\nợ\nc bóng đá", "Nhận c\u00a0@\u00a0c\u00a0ư\u00a0ợ\u00a0c bóng đá");
        assertFound("BLOCK DISGUISED cá độ", "Nhận c @ đ ộ");
        assertFound("BLOCK DISGUISED vay nóng", "V.@.Y N.Ó.N.G", "v @ y nóng", "v a y @ n ó n g");
        assertFound("BLOCK DISGUISED casino", "c a $ i n o", "c @ $ i n o");
        assertFound("BLOCK DISGUISED nhà cái uy tín", "n h @ c á i uy tín");
        assertFound("REVIEW WORD vay nóng", "vay @ nóng");
        assertClean("Hẹn gặp @ công viên, được đá bóng cùng nhau", "Nhóm c @ sân 2, đội a @ sân 1, bóng đá lúc 9h",
                "Lớp C @ độ cao 300m", "Loại c @ đồ cũ", "Tòa nhà B @ Shinjuku, phòng c", "Nhóm v @ yoyogi, nóng quá",
                "Size S @ 1000 yên, size M @ 1200 yên", "giá 5 $ c 3 $", "Mail cho mình: a @ b . com");
        assertThat(ContentFilter.findKeyword("Nhận c   @   c ư ợ c", KEYWORDS)).contains("cá cược");
    }

    @Test
    void theEndOfASentenceSeparatesTwoWords() {
        // A word that only names the subject is not there at all
        assertClean("Thành phố này có nhiều nhà. Cái nào cũng đắt.", "Mình vừa chuyển nhà. Cái máy giặt cũ bỏ ở đâu?",
                "Mình đang tìm nhà. Cái này giá bao nhiêu?",
                "Tiền nhà! Cái đó tính sau", "Nhà ở đâu? Có 2 phòng nhà… Cái nào rẻ?",
                "Hôm qua mới vay\nNóng quá trời",
                "- Tiền nhà\n- Cái máy giặt", "1. Nhà ở\r\n2. Cái bàn", "台風。俗に言う異常気象", "明日発売！春の新作");
        // A clear advertisement cut that way is looked at by a person
        assertFound("REVIEW ACROSS_SENTENCES soi kèo", "Tối nay soi. Kèo nào cũng được");
        assertFound("REVIEW ACROSS_SENTENCES nhận đi khách", "Có thư thì nhận đi! Khách của em gửi đấy");
    }

    @Test
    void otherSignsAndAHeadlineDoNotEndASentence() {
        // No capital after the dot, a comma, a dash, dots between single letters: read as before
        assertFound("REVIEW WORD nhà cái", "nhiều nhà. cái này được", "Nhà, cái này lừa");
        assertFound("BLOCK DISGUISED vay nóng", "V. A. Y N. Ó. N. G", "v\na\ny\nn\nó\nn\ng");
        // One word a line, or a sentence: nothing else stands beside them
        assertFound("REVIEW WORD vay nóng", "VAY\nNÓNG\nLãi thấp", "vay\nnóng", "Vay. Nóng.", "Vay... nóng");
    }

    // ---------------------------------------------------------------- NHD-09: letters replaced by digits or signs

    @Test
    void aReplacedLetterIsNeverReadAsWritten() {
        assertFound("BLOCK DISGUISED gái gọi", "Tuyển gái g0i lương cao", "Tuyển g@i gọi", "gái gọ1");
        assertFound("BLOCK DISGUISED mại dâm", "Dịch vụ m@i dâm giá rẻ", "Dịch vụ mại d@m");
        assertFound("BLOCK DISGUISED cờ bạc", "Hội cờ b@c cuối tuần");
        assertFound("BLOCK DISGUISED cá độ", "Rủ nhau cá d0 bóng đá", "Rủ nhau c@ độ");
        assertFound("BLOCK DISGUISED lô đề", "Hội l0 đề uy tín", "Ghi lô đ3");
        // A digit or sign carries no accent, so the other letters decide
        assertFound("BLOCK DISGUISED đánh bạc", "Hội đ@nh bạc", "Hội đánh b4c");
        // A code is a code, and a keyword that has digits is not hidden by them
        assertClean("Phòng số D3 còn trống", "Lô D3 tòa nhà B", "phong so d3 con trong khong", "Uống vitamin D3 K2");
        assertFound("BLOCK DISGUISED chơi lô đề", "Tối nay chơi lô d3");
        assertFound("BLOCK WORD 188bet", "Vào 188bet");
    }

    @Test
    void anEverydayPhraseIsNeverDisguised() {
        assertFound("BLOCK DISGUISED cờ bạc", "co b4c nao biet khong");
        assertClean("co bac nao biet khong");
    }

    // ---------------------------------------------------------------- NHD-10: letters cut apart unevenly

    @Test
    void aWordCutApartUnevenlyIsFound() {
        assertFound("BLOCK DISGUISED vay nóng", "Cho v ay n óng lãi thấp", "Cho va y nó ng lãi thấp", "v ay nong",
                "va y no ng", "vay n ong", "vay n.ó.ng");
        assertFound("BLOCK DISGUISED cá độ", "c á đ ộ", "c á độ bóng đá", "cá đ ộ bóng đá");
        assertFound("BLOCK DISGUISED nhà cái", "nh à c ái", "nhà c ái", "nh à cái", "n.h.à c.á.i");
        assertFound("BLOCK DISGUISED casino", "ca sino", "cas ino", "c as ino");
        assertFound("BLOCK DISGUISED gái gọi", "g á i g ọ i", "g ái g ọi");
    }

    @Test
    void singleLettersAndShorthandOfAnOrdinaryTextAreNotAWordCutApart() {
        assertClean("Bổ sung vitamin C, A do thiếu chất", "vitamin C, A", "Mình ở nhà B, C", "nhà C, Ai ở?", "ga Ueno",
                "K 9", "tầng 2 b", "a b c d", "Nhóm C, A, D, O", "Tên viết tắt N. V. A.", "Phòng 88, tiền nhà 58.000 yên",
                "5k/1 gà", "500 đ 1 khách", "500đ/1 khách", "Trình độ N5 - N1", "Đáp án 1.C 2.A 3.D 4.O",
                "Báo C.A do mất ví", "báo c.a do mất ví", "nhà c ai ở vậy", "đi khác h được không",
                "I chose plan B and am happy with it");
        // Typed without accents: "chị ở Bắc", "vay nợ người ta", "ở Nhật giờ ở đâu", "số người Bắc", "danh bạ chị gửi"
        assertClean("c o bac hay nam vay", "dung vay no ng ta nhieu qua", "o nhat h o dau cung dat",
                "so ng bac o day dong lam", "danh ba c gui e voi", "lam ca d o ueno", "ca si no hat hay lam");
    }

    // ---------------------------------------------------------------- chat spelling, stretched and masked letters

    @Test
    void aWordInChatSpellingIsStillTheWord() {
        assertFound("BLOCK DISGUISED gái gọi", "gáj gọj khu Umeda", "gaigoj Saitama", "g4j gọi", "qái qọi");
        assertFound("BLOCK DISGUISED cờ bạc", "kờ bạc cả đêm", "cờ bạk", "kờ bạk");
        assertFound("BLOCK DISGUISED đánh bạc", "đánh bạk online", "đáh bạc");
        assertFound("BLOCK DISGUISED việc nhẹ lương cao", "vjệc nhẹ lươg kao", "ziệc nhẹ lương cao");
        assertFound("BLOCK DISGUISED vay nóng", "vay nóg lãi thấp", "vay nóq", "vaj nóng", "zay nóng");
        assertFound("BLOCK DISGUISED mại dâm", "mại zâm", "mại dzâm giá rẻ");
        assertFound("BLOCK DISGUISED bài bạc", "pài bạc", "bài pạc");
        assertFound("BLOCK DISGUISED nhận bao nuôi", "nhận pao nuôi");
        assertFound("BLOCK DISGUISED cá độ", "ká độ bóng đá tối nay");
        assertFound("BLOCK DISGUISED đặt cược", "đặt kược nhanh tay");
        assertFound("BLOCK DISGUISED đi khách", "đi kháck cuối tuần");
        assertFound("BLOCK DISGUISED quay hũ", "way hũ trúng lớn");
        assertFound("BLOCK DISGUISED kèo nhà cái", "kèo nhà kái thơm lắm", "kèo nhà káj");
        // Without any accent it may be ordinary chat ("nhà cài đặt"), so a person looks at it
        assertFound("REVIEW WORD gái gọi", "gaj goj Osaka");
        assertFound("REVIEW WORD vay nóng", "vay nog lai thap", "vayyy nong lai thap");
        assertFound("REVIEW WORD mại dâm", "mai zam gia re");
        assertFound("REVIEW WORD nhà cái", "nha caj dat wifi mat bao lau");
    }

    @Test
    void chatThatSpellsNoKeywordIsLeftAlone() {
        assertClean("ko biết, k ai rep mình cả", "dc k ạ, j v mn", "bít zậy r thì thui", "đẹp wá đi à, iu ghê",
                "mk hok pít j lun", "vậy nóg quá", "nhà kải tạo lại", "đổi ka độ này nhiều người xin", "book phòng gần ga",
                "bank chuyển khoản rồi back lại", "big bag, blog, zoom, jacket", "sao zay nong qua", "zậy nóng quá",
                "mk pít rùi, pé iu", "zô đây ăn nè, đi zới mình hông", "pay qua PayPay", "FAQ của trường");
        // An everyday phrase in chat spelling
        assertClean("bạn gáj gọj đt cho mình", "đj khákh sạn", "đi kháck sạn", "ở nhà káj j cũng có", "ở nhà cái j cũng có",
                "em gáj bao nhiu tuổi r", "bạn trai bao h về nước", "đi khák", "pạn trai pao mình đi ăn", "pé gái qọi mẹ");
        // Foreign words: a DJ, somebody called Kai
        assertClean("DJ khách mời tối nay là ai", "dj khach moi", "Nhà Kai ở Saitama", "nha Kai o Saitama");
    }

    @Test
    void aWordDrawnOutIsStillTheWord() {
        assertFound("BLOCK DISGUISED vay nóng", "vayy nóng", "vaaay nóng", "vay nóngg lãi thấp", "vayynong");
        assertFound("BLOCK DISGUISED gái gọi", "gái gọiii", "gáiii gọiii");
        assertFound("BLOCK DISGUISED casino", "caaasino", "casinooo");
        assertFound("BLOCK DISGUISED lô đề", "lô đềề");
        assertFound("BLOCK DISGUISED poker", "pokerrr");
        assertFound("BLOCK DISGUISED betting", "bettting");
        // Two letters may be how the word is written, in English and in Vietnamese
        assertClean("soo de is tired", "Monte Cassino ở Ý", "boong tàu", "cải xoong");
        assertClean("trời nóngggg quá trời", "vậyyy nóng quá", "bạn gái gọiii điện hoài", "visa nhanhhh hết hạn quá",
                "Nhà mìnhhh có cái bàn cũ");
        // A sentence end or a comma: nothing is hidden there
        assertClean("Mình nhớ nhàaa. Cái này ai cũng vậy", "về nhàaa! Cái giường của mình");
        assertFound("REVIEW WORD nhà cái", "Nhàaa, cái này đắt");
    }

    @Test
    void aSignForOneLetterHidesTheWord() {
        assertFound("BLOCK DISGUISED vay nóng", "vay n*ng lãi thấp", "vay n.ng", "vay n★ng", "v*y n*ng", "vay nón* nhé",
                "vay n＊ng");
        assertFound("BLOCK DISGUISED gái gọi", "g*i gọi Tokyo", "g*i goi Osaka");
        assertFound("BLOCK DISGUISED cờ bạc", "c* bạc online", "cờ b.c online", "co b*c");
        assertFound("BLOCK DISGUISED casino", "c*sino");
        assertFound("BLOCK DISGUISED việc nhẹ lương cao", "việc nhẹ lương c*o");
        // Swearing, initials, stars, Markdown, sums
        assertClean("đ*o hiểu sao", "bạn đ.m mình", "có B.C không", "co b.c khong", "khách sạn 4* gần ga", "2*3=6",
                "*Lưu ý* nhà mình có cái bàn", "**Nhà** ở Tokyo", "a*b*c*d", "x-y-z", "g*i g*i", "c* đ*");
    }

    @Test
    void aBrandCutBetweenItsLettersAndDigitsIsStillTheBrand() {
        assertFound("BLOCK DISGUISED fb88", "fb-88", "FB.88 uy tín", "fb_88", "www.fb.88.com", "nhóm fb-88 nhận thưởng");
        assertFound("BLOCK DISGUISED hi88", "vào hi-88 nạp tiền");
        assertFound("BLOCK DISGUISED go88", "go.88 tặng code");
        assertFound("BLOCK DISGUISED sv388", "sv-388 đá gà");
        assertFound("BLOCK DISGUISED 12bet", "12-bet");
        // Only a space: the halves that are nothing else in everyday text
        assertFound("BLOCK DISGUISED fb88", "fb 88", "link fb 88 mới nhất");
        assertFound("BLOCK DISGUISED w88", "w 88");
        assertFound("BLOCK DISGUISED bong88", "bong 88");
        assertFound("BLOCK DISGUISED jun88", "jun 88");
        assertFound("BLOCK DISGUISED 188bet", "188 bet");
        assertFound("BLOCK DISGUISED 789bet", "789 bet");
        assertFound("BLOCK DISGUISED 8xbet", "8x bet");
        assertFound("BLOCK DISGUISED f8bet", "f8 bet");
    }

    @Test
    void aWordAndANumberAreNotABrand() {
        assertClean("vn 88", "ae 888", "sv 388", "new 88 inch", "hi 88", "five 88", "go 88", "fun 88", "I made 12 bet");
        assertClean("cao 1 m 88", "cao 1m88 nặng 70 kg", "cao 1 m.88", "cao m88", "cao m.88", "cao m 88", "m=88");
        assertClean("phòng W-88", "phòng w 88 tầng 8", "xe buýt W-88", "chuyến bay VN-88", "mã SV-388", "số W-88",
                "SN-W-88-12", "đèn W-88 cm", "12 Jun 88");
        assertClean("fb 88 bạn bè", "fb 88 người theo dõi", "Mua ở shop W 88 man", "xem bong 88 phut",
                "trận bóng 88 phút", "188 yen");
        assertClean("tủ lạnh W-88 x D-60 x H-170", "bàn W 88 D60", "tủ W.88 cao 170", "Kích thước:\nW-88\nD-60\nH-170",
                "số đo w 88", "W88 x D60 x H170", "bàn D60 x W88", "fb 88,5k người", "fb 88 followers");
        assertClean("fb, 88", "fb (88)", "fb\n88 người", "hi! 88 người", "go bb nhe");
    }

    @Test
    void aWrappedLineIsReadOverButANewLineIsNot() {
        assertFound("REVIEW WORD vay nóng", "Mình đang cần vay\nnóng gấp", "cần vay\r\nnóng gấp",
                "cần vay  \n  nóng gấp");
        assertFound("BLOCK WORD kèo nhà cái", "bên mình là kèo nhà\ncái thơm");
        assertFound("REVIEW WORD đánh bạc", "có ai biết chỗ đánh\nbạc không");
        assertClean("cần vay\nNóng quá trời", "cần vay.\nnóng quá trời", "cần vay!\r\nnóng", "đi vay:\nnóng quá trời",
                "cần vay…\nnóng quá trời", "cần vay\n\nnóng quá trời", "cần vay\n- nóng quá trời",
                "cần vay\n• nóng quá trời", "cần vay\n1. nóng quá trời");
    }

    @Test
    void aKeywordOfOneWordCutBySignsIsADisguiseEvenInSyllables() {
        assertFound("BLOCK DISGUISED casino", "ca-si-no", "ca.si.no", "ca_si_no", "Ca-Si-No uy tín", "ca/si/no", "ca-si-nô",
                "cas-ino", "c-a-s-i-n-o");
        assertFound("BLOCK DISGUISED pachinko", "pa-chin-ko", "chơi pa.chin.ko ở Ueno");
        assertFound("BLOCK DISGUISED baccarat", "bac-ca-rat");
        assertFound("BLOCK DISGUISED poker", "po-ker", "po.ker");
        assertFound("BLOCK DISGUISED blackjack", "black-jack");
        assertFound("BLOCK DISGUISED hitclub", "hit-club");
        // with a space they may be other words: "ca sĩ nó hát", "làm ba ca ra về"
        assertClean("ca si no", "ca si no hát hay lắm", "Hôm nay ca si no hát hay quá trời", "ca-si no hat", "ca - si - no",
                "cho pa chin ko", "black jack", "hit club");
        // the list has "baccarat" only; the Vietnamese spelling needs a keyword of its own
        List<Keyword> bacara = List.of(Keyword.of(1L, Level.REVIEW, "bacara").orElseThrow());
        assertThat(ContentFilter.strongest("ba-ca-ra", bacara, true)).map(Finding::why).contains(Why.DISGUISED);
        assertThat(ContentFilter.strongest("Đi làm ba ca ra về mệt", bacara, true)).isEmpty();
    }

    @Test
    void ordinaryWordsWithHyphensAreNoCutUpKeywords() {
        assertClean("Đồng hồ Ca-si-o còn mới", "Ca-si-o no box", "sushi-ya, ramen-ya", "Wi-Fi, e-mail, check-in, T-shirt",
                "ga Kami-Kitazawa, Shin-Okubo, Higashi-Nakano", "090-1234-5678, 03-1234-5678", "2026-12-27, 27-12-2026",
                "Uni-qlo, Seven-Eleven, Coca-Cola, 7-Eleven", "cà-phê, ô-tô, ca-cao", "ba-na-na, Poke-mon");
    }

    @Test
    void theWidthOfFurnitureIsNoBrand() {
        assertClean("Tủ rộng w88 sâu d40", "Kích thước: W88 × D45", "W88xD45xH170", "w88*d45", "D45×W88×H170",
                "W88/D45/H170", "W88 x D 45 x H 170", "H 170, D 45, W88", "Kích thước:\nW88\nD45\nH170", "D45 W-88 H170",
                "W88 cao 170", "w88 sâu 40", "w88 cao 1m7", "cao 170 w88", "Size W88", "chiều rộng: w88", "Bề ngang w88",
                "kich thuoc w88", "tu lanh rong w88 sau 40", "幅 W88", "本棚の幅 W88 奥行 45", "W88 D45 H24", "W88 H24cm");
        assertFound("BLOCK WORD w88", "w88 uy tín", "link w88", "vào w88 đi", "W88 H5", "w88 cao cấp", "thuoc w88",
                "W88 H24 nạp rút 1 phút", "w88 h24 uy tín",
                "dang ky w88 sau 30 phut", "Phòng rộng. W88 uy tín nhất", "Tủ rộng w88 sâu d40. Vào link w88 nhé");
        assertFound("BLOCK WORD fb88", "fb88 cao 170");
    }

    @Test
    void anAccentOnItsOwnIsNoWord() {
        assertClean("\u0301", "a \u0301 b", "\u0301 bạn khỏe không", "\u0301 88", "\u0301* \u0301.\u0301");
        assertFound("BLOCK DISGUISED fb88", "\u0301 fb 88", "\u0301.fb-88");
        assertFound("BLOCK WORD fb88", "\u0301 fb88");
        assertThat(ContentFilter.prepare(List.of("\u0301", "\u0301 vay")).stream()
                .map(keyword -> ContentFilter.findKeyword("có vay \u0301 không", List.of(keyword))).toList()).isNotNull();
    }

    @Test
    void theItemsOfAListInSmallLettersAreApart() {
        assertClean("cần bán đồ trong nhà\ncái cặp\ncái áo mưa\ncái ô", "do trong nha\ncai cap\ncai o",
                "đồ trong nhà\ncái nồi 500 yên", "dọn nhà\ncái bàn học 1000 yên", "- thuê nhà\n- cái giường",
                "đọc số\nđề bài ở trang 3", "mình đi\nkhách sạn gần ga", "em trai\nbao nhiêu tuổi");
    }

    @Test
    void shorthandIsNeverJoinedToAWordByASign() {
        assertFound("BLOCK DISGUISED vay nóng", "vay no.ng", "vay n-ong");
        assertFound("BLOCK DISGUISED cờ bạc", "co ba.c");
        assertFound("BLOCK DISGUISED đánh bạc", "danh b.ac");
        assertClean("bao c.a do mat vi", "a.Ba c.Tư", "nha c.minh o xa", "nhà mình ở q.1");
    }

    @Test
    void anotherAccentIsAnotherWordForAKeywordWithoutAnyToo() {
        assertClean("Em trai bảo tháng sau sang chơi", "Bạn trai báo tin vui", "trải bao khó khăn", "Em traj bảo thế",
                "ga lâuu xanh lắm", "Hôm nay ra looo đề gì vậy");
        assertFound("REVIEW WORD trai bao", "Tìm trai bao", "tim trai bao");
        // An Admin may type a keyword without its accents, and "poker" has none to tell apart
        assertThat(ContentFilter.findKeyword("Cẩn thận lừa đảo nhé", ContentFilter.prepare(List.of("lua dao"))))
                .contains("lua dao");
        assertFound("REVIEW WORD poker", "Mình chơi pôker");
        assertFound("REVIEW WORD sugar baby", "Tìm sugar babý");
    }

    // ---------------------------------------------------------------- KBN-12, 13, 15, 16: everyday phrases

    @Test
    void everydayPhrasesCountWhenTypedWithTheirAccents() {
        assertClean("Cho mình xin một số đề thi N3", "Mình có một số đề tài cần góp ý", "4 số đề nghị của nhóm",
                "Số đề xuất của nhóm đã được duyệt", "Trang này có một số đề hay",
                "Thầy ghi đề bài lên bảng", "Giấy này ghi đề nghị hoàn tiền", "Nhớ ghi đề mục rõ ràng",
                "Em làm hết số đề trong sách rồi", "Nhà trường ghi đề trên bảng", "Con trai bao năm rồi chưa về",
                "Bạn trai bao mình đi ăn ramen", "Bạn gái bao mình ăn trưa", "Cháu gái gọi mình là chú",
                "Quán có trà đá, gà rán rất ngon", "Mua nước đá, gà và rau", "Mua đá, gà đông lạnh ở Gyomu",
                "Bà bầu, cua biển ăn được không?", "Ở nhà, cái nồi cơm điện bị hỏng", "Nhà, cái nào gần ga hơn?",
                "Về nhà cái là ngủ luôn", "Lễ tân nhận đi khách sạn đón khách", "Con cá độ 3 ký", "Cá, độ mặn vừa phải",
                "Đặt cược cả tương lai vào kỳ thi này", "Mẹ trồng cây mua dâm bụt ở chợ", "Lá cờ bạc màu vì nắng",
                "Anh ấy có poker face", "Mình mê truyện Black Jack");
        assertClean("Chỗ mới việc nhẹ, lương cao hơn chỗ cũ có 50 yên", "Xin visa nhanh nhất mất bao lâu vậy mọi người?",
                "Đèn chùm Baccarat ở Ebisu đẹp lắm", "Con gái bao nhiu tuổi rồi?");
        assertClean("駅前で販売、春の新作", "風俗習慣の違い", "デリ・ヘルシー弁当", "ソープ・ランドリー");
    }

    @Test
    void anEverydayPhraseOpensNoHole() {
        assertFound("REVIEW WORD số đề", "Đánh số đề", "Ghi số đề ở quán", "Số đề xuất hiện nhiều nhất tuần này",
                "Chơi số đề thử vận may", "Một số đề");
        assertFound("REVIEW WORD visa nhanh", "Làm visa nhanh nhất Tokyo");
        assertFound("REVIEW WORD việc nhẹ lương cao", "Việc nhẹ lương cao hơn làm xưởng, ib");
        assertFound("REVIEW WORD ghi đề", "Nhận ghi đề cho khách");
        assertFound("REVIEW WORD đá gà", "Đá gà hấp dẫn mỗi ngày", "Xem đá gà");
        assertFound("REVIEW WORD nhà cái", "Nhà cái này trả thưởng nhanh", "Nhà cái dù mới nhưng uy tín");
        assertFound("REVIEW WORD gái bao", "Gái bao đêm", "Con gái bao đêm");
        assertFound("REVIEW WORD trai bao", "Tìm bạn trai bao");
        assertFound("REVIEW WORD bầu cua", "Tết có bầu cua, lô tô vui lắm");
        assertFound("BLOCK WORD nhận đi khách", "Nhận đi khách tận nơi");
        assertFound("BLOCK WORD nhận bao nuôi", "Nhận bao nuôi bố mẹ em");
        // Left without accents such a phrase may be the keyword, and hidden it is
        assertFound("REVIEW WORD đặt cược", "dat cuoc tuong lai");
        assertFound("BLOCK DISGUISED số đề", "một s0 đề thi");
    }

    // ---------------------------------------------------------------- where the tone mark stands

    @ParameterizedTest
    @CsvSource({"ma túy, Bán ma tuý đá", "ma tuý, Bán ma túy đá", "khỏa thân, Ảnh khoả thân", "hoá đơn, Bán hóa đơn",
            "hủy hoại, huỷ hoại", "ủy thác, UỶ THÁC", "thuở, thủơ"})
    void theToneMarkMayStandOnEitherVowel(String keyword, String text) {
        assertThat(ContentFilter.findKeyword(text, ContentFilter.prepare(List.of(keyword)))).contains(keyword);
        assertThat(ContentFilter.findKeyword(Normalizer.normalize(text, Normalizer.Form.NFD),
                ContentFilter.prepare(List.of(keyword)))).as("typed on a Mac").contains(keyword);
    }

    @Test
    void anotherToneIsStillAnotherWord() {
        List<Keyword> list = ContentFilter.prepare(List.of("ma túy", "vay nóng", "hòa"));
        for (String text : List.of("mà tụy", "vậy nóng", "vảy nòng", "hoa quả", "Hoà".replace("à", "ả"))) {
            assertThat(ContentFilter.findKeyword("Đây là " + text + " nhé", list)).as(text).isEmpty();
        }
    }

    // ---------------------------------------------------------------- inspect, screen and the older calls

    @Test
    void theStrongestFindingComesFirstThenTheFirstText() {
        assertThat(filter.inspect("Hỏi về nhà cái", "Vào fb88 nhé").map(ContentFilterLevelTest::written))
                .contains("BLOCK WORD fb88");
        assertThat(filter.inspect("Hỏi về nhà cái", "Đừng vay nóng").map(ContentFilterLevelTest::written))
                .contains("REVIEW WORD nhà cái");
        // In one text the list's order decides, as before
        assertThat(filter.inspect("nhà cái cho vay nóng").map(ContentFilterLevelTest::written))
                .contains("REVIEW WORD vay nóng");
        assertThat(filter.inspect(null, "  ", "Đừng vay nóng").map(Finding::keywordId)).contains(1L);
        // Two texts are not one: the title's last word and the first of the content do not meet
        assertThat(filter.inspect("Tìm nhà", "cái nào rẻ")).isEmpty();
        assertThat(filter.inspect()).isEmpty();
        assertThat(filter.inspect((String[]) null)).isEmpty();
        assertThat(filter.inspect((String) null)).isEmpty();
        verifyNoInteractions(hits);
    }

    @Test
    void screenRefusesABlockAndHandsAReviewBack() {
        assertThatThrownBy(() -> filter.screen("Đừng vay nóng", "Vào fb88 nhé")).isInstanceOf(ApiException.class)
                .hasMessage("Chưa đăng được: nội dung chứa từ khóa không được phép “fb88”. Hãy sửa rồi gửi lại.");
        long fb88 = ROWS.stream().filter(row -> row.keyword().equals("fb88")).findFirst().orElseThrow().id();
        verify(hits).blocked(fb88);
        assertThat(filter.screen("Tiêu đề", "Đừng vay nóng")).contains(new Finding(Level.REVIEW, 1, "vay nóng", Why.WORD));
        assertThat(filter.screen("Tiêu đề", "Nội dung")).isEmpty();
        verifyNoMoreInteractions(hits);                        // the caller counts what it holds
    }

    @Test
    void whereNothingCanWaitBothLevelsRefuseAndAreCounted() {
        assertThatThrownBy(() -> filter.checkKeywords("Đừng vay nóng")).isInstanceOf(ApiException.class)
                .hasMessage("Chưa đăng được: nội dung chứa từ khóa không được phép “vay nóng”. Hãy sửa rồi gửi lại.");
        verify(hits).blocked(1);
        assertThatThrownBy(() -> filter.checkDisplayName("Hội cá độ")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getFields()).containsKey("displayName"));
        verify(hits).blocked(2);
        assertThatThrownBy(() -> filter.checkQrKeywords(List.of(List.of("visa nhanh")))).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getFields()).containsKey("images"));
        verify(hits).blocked(3);
        assertThat(filter.bannedKeyword("Đừng vay nóng")).contains("vay nóng");
        assertThat(filter.bannedKeyword("Tối nay soi. Kèo nào cũng được")).contains("soi kèo");
        assertThat(filter.bannedKeyword("Đang tìm nhà. Cái này giá bao nhiêu?")).isEmpty();
        assertThat(filter.refusedKeyword("Nhắn mình vay nóng nhé")).contains("vay nóng");
        verify(hits, times(2)).blocked(1);
        assertThat(filter.refusedKeyword("Chào bạn")).isEmpty();
        filter.checkKeywords("Chào mọi người");
        verifyNoMoreInteractions(hits);
    }

    // ---------------------------------------------------------------- a database before V46

    @Test
    void withoutTheLevelColumnEveryMatchRefusesAndNoQueryNamesIt() {
        when(schema.ready()).thenReturn(false);
        assertThat(filter.inspect("Đừng vay nóng").map(ContentFilterLevelTest::written)).contains("BLOCK WORD vay nóng");
        assertThat(filter.inspect("Đang tìm nhà. Cái này giá bao nhiêu?").map(ContentFilterLevelTest::written))
                .contains("BLOCK ACROSS_SENTENCES nhà cái");
        assertThatThrownBy(() -> filter.screen("Đừng vay nóng")).isInstanceOf(ApiException.class);
        assertThat(keywordQuery()).doesNotContain("level");
        // The constructor without a schema reads the same
        assertThat(new ContentFilter(jdbc, Clock.systemUTC()).inspect("Đừng vay nóng").map(Finding::level))
                .contains(Level.BLOCK);
    }

    /**
     * "❤️" is a heart and an invisible character that Java calls a mark: until 29/12/2026 it was read as a word between
     * the two others, and "vay ❤️ nóng" was published.
     */
    @Test
    void anEmojiWithItsInvisibleCharacterPartsNoKeyword() {
        assertFound("REVIEW WORD vay nóng", "Cho vay " + HEART + " nóng", "Cho vay" + HEART + "nóng",
                "Cho vay " + HEART + "nóng", "Cho vay " + HEART.repeat(3) + " nóng", "cho vay " + HEART + " nong",
                HEART + "Vay nóng online", "✔\uFE0FVay nóng", "Vay nóng" + HEART, "vay \u2764\uFE0E nóng",
                "vay \uD83D\uDC69\u200D" + HEART + "\u200D\uD83D\uDC68 nóng", "vay " + HEART + "\nnóng");
        assertFound("BLOCK WORD đá gà trực tiếp", "Đá gà " + HEART + " trực tiếp");
        assertFound("BLOCK DISGUISED vay nóng", "v" + HEART + "a" + HEART + "y n" + HEART + "ó" + HEART + "ng");
        assertFound("BLOCK DISGUISED カジノ", "カ" + HEART + "ジ" + HEART + "ノ");
    }

    /** Every keyword of the list, whatever its script: a heart between its words changes nothing against "😀". */
    @Test
    void aHeartIsReadLikeAnyOtherEmoji() {
        for (KeywordRow row : ROWS) {
            for (String around : List.of(" %s ", "%s", "%s ")) {
                String smile = "Hỏi về " + row.keyword().replace(" ", around.formatted("\uD83D\uDE00")) + " ạ";
                assertThat(found(smile.replace("\uD83D\uDE00", HEART))).as(smile).isEqualTo(found(smile));
            }
        }
    }

    @Test
    void anInvisibleCharacterInsideAWordIsADisguise() {
        assertFound("BLOCK DISGUISED vay nóng", "v\uFE0Fay nóng", "va\u034Fy nóng", "v\u3164a\u3164y nóng");
        assertFound("REVIEW WORD vay nóng", "vay \u034F nóng", "vay\u3164nóng", "vay \u3164 nóng", "vay \uFFA0 nóng");
        assertFound("REVIEW WORD パチンコ", "\u6628\u65E5\uDB40\uDD00パチンコに行った");
        assertFound("REVIEW WORD 風俗", "風\uDB40\uDD00俗店");                      // a Japanese keyboard's variant of the kanji
    }

    /** "´" on its own is a space with an accent, so it is no word either. */
    @Test
    void anAccentWithoutALetterPartsNoKeyword() {
        assertFound("REVIEW WORD vay nóng", "vay ´ nóng", "vay ¨ nóng", "vay ´nóng", "vay ˜ nóng", "vay \u0301 nóng",
                "vay (´▽\u0060) nóng");
    }

    /** "1️⃣" is a digit, an invisible character and a frame. */
    @Test
    void aKeycapReadsAsWhatItShows() {
        assertFound("REVIEW WORD vay nóng", keycaps("1") + "Vay nóng online", keycaps("1") + " Vay nóng online",
                keycaps("#") + "Vay nóng online");
        assertFound("BLOCK WORD fb88", "Vào fb" + keycaps("88") + " đi");
        assertFound("BLOCK DISGUISED fb88", "Vào fb " + keycaps("88") + " đi", "Vào " + keycaps("fb88") + " đi");
        assertFound("BLOCK DISGUISED 188bet", keycaps("188") + "bet", keycaps("188") + " bet");
        assertFound("BLOCK DISGUISED vay nóng", keycaps("vay") + " nóng");
    }

    @Test
    void ordinaryTextsWithTheseEmojisStayClean() {
        assertClean("Cảm ơn mọi người " + HEART + " nhiều nhé", "Bạn gái " + HEART + " gọi điện cho mình",
                "Mình bổ sung " + HEART + " thêm ảnh", "Mình đi vay " + HEART + "\nNóng quá trời luôn",
                "Mình đi vay" + HEART + ". Nóng quá trời luôn", "Co bac " + HEART + " nao biet khong",
                keycaps("1") + " Ra quận " + keycaps("2") + " Nhận thẻ " + keycaps("3") + " Mở tài khoản",
                "Phòng " + keycaps("10") + " chiếu, ga gần ☎\uFE0F liên hệ chủ nhà", "\u2139\uFE0FThông tin ©\uFE0F ™\uFE0F",
                "ヽ(´▽\u0060)ノ vui quá");
    }

    private static final String HEART = "\u2764\uFE0F";

    /** "12" → "1️⃣2️⃣". */
    private static String keycaps(String characters) {
        return characters.replaceAll(".", "$0\uFE0F\u20E3");
    }

    @Test
    void theListIsReadWithItsIdsAndLevels() throws Exception {
        filter.inspect("abc");
        assertThat(keywordQuery()).contains("id, keyword, level").contains("ORDER BY id");
        ArgumentCaptor<RowMapper<KeywordRow>> mapper = ArgumentCaptor.captor();
        verify(jdbc).query(anyString(), mapper.capture());
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(7L);
        when(rs.getString("keyword")).thenReturn("nhà cái");
        when(rs.getString("level")).thenReturn("REVIEW", "BLOCK");
        assertThat(mapper.getValue().mapRow(rs, 0)).isEqualTo(new KeywordRow(7, "nhà cái", Level.REVIEW));
        assertThat(mapper.getValue().mapRow(rs, 1)).isEqualTo(new KeywordRow(7, "nhà cái", Level.BLOCK));
    }

    private String keywordQuery() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class));
        return sql.getValue();
    }

    // ---------------------------------------------------------------- long texts

    @ParameterizedTest
    @ValueSource(strings = {"c @ ", "@   ", "v a y n o n ", "nhà. Cái ", "số đề thi, ", "n h ", "vay\n", "c á đ ", "パチン。", "売 ",
            "đá gà rán ", "vayy n*ng", "gáj gọ ", "n*", "nhàaaa ", "kái ", "c* b.c ", "a", "g",
            "nhakaiq", "no.ng ", "z", "j ",
            "fb 88 ", "w.", "188 bet-", "vay\r\nnóng ", "cái\n", "nhà\ncái ",
            "ca-si-", "ca-si-no ", "w88 d", "w88 sâu ", "d45 ", "vay \u2764\uFE0F ", "\u2764\uFE0F", "1\uFE0F\u20E3", "vay\u3164",
            "´ "})
    void aLongTextIsReadInBoundedTime(String piece) {
        String text = piece.repeat(20_000 / piece.length());
        var timer = ManagementFactory.getThreadMXBean();
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            LongSupplier now = timer.isCurrentThreadCpuTimeSupported() ? timer::getCurrentThreadCpuTime : System::nanoTime;
            Optional<Finding> ignored = Optional.empty();
            for (int i = 0; i < 3; i++) {
                ignored = ContentFilter.strongest(text, KEYWORDS, true);                   // warm up first (JIT)
            }
            long start = now.getAsLong();
            assertThat(ContentFilter.strongest(text, KEYWORDS, true)).isEqualTo(ignored);
            assertThat(Duration.ofNanos(now.getAsLong() - start)).isLessThan(Duration.ofMillis(300));
        });
    }

    /** An Admin's keyword "cây 🔫" means "cây súng", not every "cây". */
    @Test
    void aPictureInAKeywordIsReadToo() {
        List<Keyword> list = ContentFilter.prepare(List.of("cây 🔫"));
        assertThat(ContentFilter.findKeyword("Bán cây 🔫 ngắn", list)).contains("cây 🔫");
        assertThat(ContentFilter.findKeyword("Bán cây súng ngắn", list)).contains("cây 🔫");
        assertThat(ContentFilter.findKeyword("Bán cây cảnh", list)).isEmpty();
    }
}
