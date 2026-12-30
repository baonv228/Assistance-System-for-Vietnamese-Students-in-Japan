package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.tag.HeldTags;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Automatic text checks run before user content is stored (GBR-18, BR-22):
 * <ul>
 *   <li>Banned keywords (Admin list, MSG36), compared word by word ({@link #findKeyword}): accents may be left out
 *       ("vay nong" matches "vay nóng") but another accented word does not match ("vậy nóng", "cá đông"); in a text
 *       typed with accents, one word without accents that is a word as written is read as written ("cây sung" is
 *       not "cây súng", {@link Keyword#writtenAsMeant}); spaces and punctuation between the words do not matter
 *       ("Việc nhẹ, lương-cao"), and disguises are read through ("v.a.y n.ó.n.g", "v ay n óng", "vaynong", "v4y
 *       n0ng", Cyrillic letters). A keyword standing only inside an everyday phrase is not counted ("co bac nao biet"
 *       is "có bác nào biết", {@link #EVERYDAY_PHRASES}). Also checked: display names ({@link #checkDisplayName}).
 *       A keyword either refuses the text or only keeps it for approval ({@link Level}, {@link #inspect}).</li>
 *   <li>Links: only accounts with an identity tag may post links, and shortened links are never allowed. A QR code in
 *       a photo counts as a link ({@link #checkQrCodes}).</li>
 *   <li>Contact details, same rule as links: Vietnamese and Japanese mobile numbers and Zalo, LINE, Telegram… ids
 *       only from accounts with an identity tag. Landlines and toll-free numbers (a ward office) stay allowed.</li>
 * </ul>
 * The checks read a normalised copy of the text; the text that is stored never changes. A failed check throws a 400
 * with the message shown to the user; the input is kept on the page.
 */
@Service
public class ContentFilter {

    static final String SHORT_LINK = "Không dùng link rút gọn (bit.ly, tinyurl…). Hãy dán link đầy đủ.";
    static final String LINK_NEEDS_TAG = "Chỉ tài khoản đã có tag định danh mới được chèn link.";
    static final String CONTACT_NEEDS_TAG =
            "Chỉ tài khoản đã có tag định danh mới được ghi số điện thoại hoặc tài khoản Zalo, LINE, Telegram.";
    static final String QR_NEEDS_TAG = "Chỉ tài khoản đã có tag định danh mới được đăng ảnh có mã QR (mã QR được tính"
            + " như link). Hãy cắt hoặc che mã QR rồi chọn lại ảnh.";

    /** What the link and contact rule (BR-22) refuses in a text, with the message shown to the user. */
    public enum LinkProblem {
        /** A shortened link: nobody may post one. */
        SHORT_LINK(ContentFilter.SHORT_LINK),
        /** A link from an account without an identity tag. */
        LINK_NEEDS_TAG(ContentFilter.LINK_NEEDS_TAG),
        /** A mobile number or chat-app id (and no link) from an account without an identity tag. */
        CONTACT_NEEDS_TAG(ContentFilter.CONTACT_NEEDS_TAG);

        private final String message;

        LinkProblem(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    // ---------------------------------------------------------------- normalised copy

    /** Cyrillic and Greek letters that look like Latin ones ("vаy" with a Cyrillic а), read as that letter. Cần chốt. */
    private static final Map<Character, Character> LOOKALIKES = lookalikes(
            // Cyrillic capitals А В Е К М Н О Р С Т У Х Ѕ І Ј Ү Һ Ӏ Ԁ
            "\u0410\u0412\u0415\u041A\u041C\u041D\u041E\u0420\u0421\u0422\u0423\u0425\u0405\u0406\u0408\u04AE\u04BA\u04C0\u0500",
            "ABEKMHOPCTYXSIJYHID",
            // Cyrillic small а е к м о р с у х ѕ і ј ү һ ӏ ԁ ԛ ԝ
            "\u0430\u0435\u043A\u043C\u043E\u0440\u0441\u0443\u0445\u0455\u0456\u0458\u04AF\u04BB\u04CF\u0501\u051B\u051D",
            "aekmopcyxsijyhldqw",
            // Greek capitals Α Β Ε Ζ Η Ι Κ Μ Ν Ο Ρ Τ Υ Χ
            "\u0391\u0392\u0395\u0396\u0397\u0399\u039A\u039C\u039D\u039F\u03A1\u03A4\u03A5\u03A7",
            "ABEZHIKMNOPTYX",
            // Greek small α β γ ε η ι κ μ ν ο ρ τ υ χ ω, Latin dotless ı and script ɡ
            "\u03B1\u03B2\u03B3\u03B5\u03B7\u03B9\u03BA\u03BC\u03BD\u03BF\u03C1\u03C4\u03C5\u03C7\u03C9\u0131\u0261",
            "abyenikuvoptuxwig");

    // ---------------------------------------------------------------- banned keywords (MSG36)

    /** The keyword list is read again after this long; an Admin change clears it at once. Cần chốt. */
    static final Duration KEYWORD_CACHE_TTL = Duration.ofSeconds(60);
    /**
     * A keyword whose letters, run together, are at least this many is also found inside one longer word
     * ("tuyenviecnheluongcaongay"); a shorter one would turn up inside ordinary words. Cần chốt.
     */
    static final int CONTAINS_MIN_LETTERS = 8;
    /** Digits read as letters inside a word that mixes both ("v4y n0ng"); a plain number is never changed. Cần chốt. */
    private static final String LEET_DIGITS = "013457";
    private static final String LEET_LETTERS = "oieast";
    /** Scripts written without spaces between words: a keyword in them is found anywhere in the text. */
    private static final Set<Character.UnicodeScript> UNSPACED_SCRIPTS = EnumSet.of(Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI,
            Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR);
    /** Letters and digits with their marks. A mark on a sign is no word: "´" is a space with an acute accent. */
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*");
    /** The pistol emoji, read as the word "súng" as well as skipped like every other sign ({@link Words#readings}). */
    private static final String GUN = "\uD83D\uDD2B";
    private static final Pattern WORD_OR_GUN = Pattern.compile(WORD.pattern() + "|" + GUN);
    /** The frame of a keycap ("1️⃣") inside a number typed with them. */
    private static final Pattern FRAME_IN_NUMBER = Pattern.compile("\\u20E3(?=\\p{Nd})");
    /** Letters drawn as nothing (Hangul fillers; U+3164 and U+FFA0 decompose to U+1160): the reader sees a space. */
    private static final String BLANK_LETTERS = "\u115F\u1160";
    /** A word in Latin letters once its accents are removed ("sung", "nhật", "visa"); not "2026" nor "パン". */
    private static final Pattern LATIN_WORD = Pattern.compile("[a-z0-9]*[a-z][a-z0-9]*");
    /**
     * Letters that need a mark to be a Vietnamese word: an ending c, ch, p or t takes the sắc or nặng tone ("bac" is
     * "bác" or "bạc", never "bac"), and iê, yê, uô, ươ carry a hat or a horn ("diem", "cuoc", "nguoi").
     */
    private static final Pattern NEEDS_MARKS = Pattern.compile("(?:c|ch|p|t)$|ie|ye|uo");
    /**
     * A text is typed with accents when at least one of this many of its words carries them: Vietnamese typed with
     * accents leaves many words bare ("Hôm nay ra lo đề con gì": 3 of 7), one typed without has at most a stray "nhé".
     * Cần chốt.
     */
    static final int ACCENTED_ONE_IN = 3;
    /** Vietnamese tone marks (huyền, sắc, ngã, hỏi, nặng) and the vowels they can stand on, see {@link #placeTones}. */
    private static final String TONES = "\u0300\u0301\u0303\u0309\u0323";
    private static final String VOWELS = "aeiouy";
    /** Fullwidth and Japanese sentence signs: their own space is part of the sign ("đẹp！Cái này"). */
    private static final Pattern WIDE_END = Pattern.compile("[！？．。｡]");
    private static final String END_SIGNS = ".!?。";
    /** Signs between the items of a list: "vitamin C, A", "nhóm B/C". */
    private static final String LIST_SIGNS = ",;/&+、";
    /**
     * Letters a keyword needs to be read through a cut that proves little: one between whole syllables ("ca sino", only
     * for a keyword of one word without accents), a piece holding the end of one word and the start of the next, or a
     * list ("C, A, D, O"). Cần chốt.
     */
    static final int CUT_MIN_LETTERS = 6;
    /** Words that a single letter after them names ("vitamin d", "ca d o Ueno"), so it is no piece of a cut keyword. */
    private static final Set<String> LETTERED = Set.of("vitamin", "nhom", "hang", "loai", "lop", "khoi", "toa", "khu",
            "tang", "phong", "size", "cau", "diem", "bang", "line", "tuyen", "cua", "so", "lo", "ca");
    /** Chat shorthand: "c o bac" is "c(hị) ở Bắc", "vay no ng ta" is "vay nợ ng(ười) ta". Cần chốt. */
    private static final Set<String> SHORTHAND = Set.of("a", "b", "c", "đ", "e", "g", "h", "j", "k", "m", "o", "r",
            "t", "u", "ng", "nh", "th", "ch", "tr", "kg", "dc", "vs", "lm", "ck", "vk", "mk", "mn", "ms", "bn", "cx", "sdt");
    /**
     * What a word shows that chat spells differently from Vietnamese ({@link Keyword#spelled}): "gáj", "zâm", "kái", "bạk",
     * "pạc", "lươg", "nóq", "nhah", "vayy". No Vietnamese syllable has any of these.
     */
    private static final Pattern CHAT_SPELLING = Pattern.compile(
            "[jzw]|q(?!u)|^p(?!h)|^k[aou]|[cntg]k|k$|[^n]g$|[^cn]h$|([a-z])\\1");
    /**
     * A word without accents that is Japanese in Latin letters ("kai", "kao", "za", "wa") or English, so no "cái"; "zay"
     * is chat for "vậy".
     */
    private static final Pattern FOREIGN_WORD = Pattern.compile(
            "(?:(?:[kgsztdnhbpmr]y?|ch|sh|ts|[jfwy])?[aeiou]|n(?![aeiouy]))+|dj+|way|za[yj]+|pay");
    /** A longer word is not read against {@link #FOREIGN_WORD}, which recurses once a syllable. */
    private static final int FOREIGN_MAX_LETTERS = 30;
    /** Letters doubled in ordinary English words, inside a word and at its end. */
    private static final String DOUBLED_INSIDE = "bcdfglmnprstz";
    private static final String DOUBLED_AT_END = "lsfz";
    /** A sign that can stand for one letter: "n*ng", "b.c". At the edge of a word only "*": "c* bạc". */
    private static final String MASKS = "*._-#~+=!?•·●○◯☆★×";
    /** Letters left to read when one sign hides a letter ("cờ b.c"), and when the keyword is one word or hides more. */
    static final int MASKED_MIN_LETTERS = 4;
    static final int MASKED_MIN_LETTERS_ALONE = 5;
    /** Signs that join the two halves of a brand: "fb-88", "188.bet"; not "=" or "×" ("m=88"). */
    private static final String BRAND_SIGNS = "-._·•*";
    /**
     * Beginnings of the brands that are nothing else before a number, so "fb 88" with a space is the brand too. No rule
     * tells them from "hi 88", "go 88", "vn 88" or "1 m 88", so any other beginning is left alone. Cần chốt.
     */
    private static final Set<String> BRAND_NAMES = Set.of("fb", "w", "bong", "jun");
    /** What the number after a name counts or measures: "fb 88 bạn", "trận bong 88 phut", "W 88 cao 170". */
    private static final Set<String> COUNTED = compared("người", "nguoi", "bạn", "thành", "thanh", "lượt", "luot", "like",
            "follow", "followers", "cao", "dài", "dai", "sâu", "sau", "phút", "phut", "tuổi", "tuoi", "năm", "nam", "yên",
            "yen", "man", "sen", "đồng", "dong", "nghìn", "nghin", "ngàn", "ngan", "triệu", "trieu", "cái", "quả", "qua",
            "k", "tr", "m", "cm", "mm", "kg", "g", "inch", "watt", "w");
    /** The sides of a piece of furniture: "W-88 x D-60 x H-170". */
    private static final Pattern SIDE = Pattern.compile("[xdhl]\\d{0,3}");
    /** What says that "W88" right after it is a width, and what a number after it measures: "sâu 40", "cao 170". */
    private static final Set<String> WIDTH_WORDS = compared("rộng", "rong", "ngang", "thước", "size", "幅");
    /** Without "sau": "đăng ký w88 sau 30 phút" typed without accents. */
    private static final Set<String> SIDE_WORDS = compared("sâu", "cao", "dài", "dai", "rộng", "rong", "ngang", "dày");
    private static final Set<String> SIDES = Set.of("d", "h", "l");
    /**
     * "D45", "xH170cm", "d45xh170". Two digits at least: "w88 h5" is the web page for phones; and not "h24", day and
     * night: "w88 h24 uy tín".
     */
    private static final Pattern SIDE_SIZE = Pattern.compile("(?!x?h24$)x?[dhl]\\d{2,4}(?:cm|mm|x\\w*)?");
    private static final Pattern SIZE = Pattern.compile("\\d{2,4}(?:cm|mm)?|\\dm\\d{0,2}");
    /** What a letter and a number name together: "phòng W-88", "chuyến VN-88", "cao m.88", "kích thước W-88". */
    private static final Set<String> CODED = compared("phòng", "phong", "tòa", "toa", "số", "mã", "ghế", "ghe", "tuyến",
            "tuyen", "chuyến", "chuyen", "bay", "bus", "buýt", "buyt", "model", "size", "room", "flight",
            "cao", "thước", "thuoc", "đo", "rộng", "rong", "ngang", "tủ", "bàn", "kệ", "giường", "sofa", "x");
    /** One Vietnamese syllable without its accents ("bao", "nhanh"), not "visa" nor "poker". */
    private static final Pattern SYLLABLE = Pattern.compile(
            "(?:ngh?|nh|ch|gh|gi|kh|ph|qu|th|tr|[bcdghklmnpqrstvx])?[aeiouy]{1,3}(?:ch|ng|nh|[cmnpt])?");
    /** "d3", "d12": a room, a bus, a vitamin. */
    private static final Pattern D_CODE = Pattern.compile("d[1-9]\\d{0,2}");
    /** Letters of an English keyword found with its "s" too: "pokers", "casinos". */
    static final int PLURAL_MIN_LETTERS = 5;
    /** What English adds to a word: "casinos", "bookmakers" are the keyword, "quanpachinkoueno" hides it. */
    private static final Pattern ENGLISH_ENDING = Pattern.compile("e?s|e?rs?|e?d|ing|ists?");
    /**
     * Everyday phrases that hold a banned keyword, or are one once their accents are left out: a keyword found only
     * inside one of them is not counted ({@link Everyday}). "co bac nao biet" is "có bác nào biết", not "cờ bạc";
     * "bạn gái gọi điện" holds no "gái gọi"; "支援交流" no "援交". Compared like keywords (accents may be left out).
     * As long as needed and no longer: a longer keyword around the same words is still found ("chơi lô đề" in
     * "choi lo de", although "lo để" is an everyday phrase). Cần chốt.
     */
    static final List<String> EVERYDAY_PHRASES = Stream.of(List.of(
            // gambling words: cờ bạc, cá cược, đặt cược, lô đề, số đề, đánh đề, ghi đề, nổ hũ, đá gà, bầu cua, nhà cái
            "có bác nào", "có bác sĩ", "có bác ai", "các cô bác", "cả cuộc đời", "cả cuộc sống", "đặt cuộc hẹn",
            "đặt cuộc gọi", "lo để", "số để", "dành để", "ghi đè", "nó hư", "da gà", "bầu của", "nhà cái gì",
            "nhà cái nào cũng",
            // prostitution words: mại dâm, bán dâm, mua dâm, gái điếm, nhà thổ, bao nuôi, gái bao, trai bao, gái gọi,
            // đi khách, 援交, 風俗
            "mai đám cưới", "mai đám giỗ", "mai đám ma", "bàn đàm phán", "bận đám cưới", "bận đám giỗ", "mưa dầm",
            "gái điểm cao", "gái điểm thấp", "nhà thờ", "bảo nuôi", "gái bao nhiêu", "gái bao giờ", "trai bao nhiêu",
            "trai bao giờ", "gái bao nhiu", "gái bao h", "trai bao nhiu", "trai bao h",
            "bạn gái gọi", "con gái gọi", "cô gái gọi", "em gái gọi", "chị gái gọi", "gái gọi điện", "đi khách sạn",
            "đi khác h", "支援交", "応援交", "救援交", "風俗習慣",
            // m88: 1.88 m; w88: the width of a piece of furniture
            "cao m88", "w88 x", "x w88", "w88 cm",
            // the work permit on every working student's residence card: 「資格外活動許可…風俗営業等の従事を除く」
            "風俗営業等の従事"),
            // violence words (V47). súng: toys, tools and the water lily; "sung" is a fig
            gun("nước", "phun nước", "bắn nước", "đồ chơi", "bắn keo", "keo", "bắn bong bóng", "massage", "mát xa",
                    "bắn đinh", "bắn vít", "phun sơn", "xịt", "đo nhiệt độ", "bắn nhiệt độ"),
            then("cây súng", "trong chậu", "trong hồ", "cảnh", "thủy sinh", "nở", "ra hoa", "trắng", "tím"),
            List.of("trồng cây súng", "chậu cây súng", "súng ngắn đồ chơi"),
            then("mua sung", "muối", "tươi", "về ăn", "về làm", "về muối"),
            then("bán sung", "muối", "tươi"),
            // đánh thuê, đốt nhà mày, roi điện, bom xăng, đạn thật, mã tấu
            List.of("đánh thuế", "lính đánh thuê", "đợt nhà máy", "rồi điền", "rồi điện thoại", "bơm xăng",
                    "người dân thật", "dặn thật"),
            then("mà tàu", "trễ", "muộn", "hết", "đông", "đến", "tới", "chạy", "chưa", "không", "vẫn", "bị", "lại",
                    "dừng", "đi", "điện", "nhanh", "ngầm", "cao tốc"),
            // đánh chết: vermin, "not for the life of me", and somebody who was threatened
            then("đánh chết", "con gián", "con muỗi", "con ruồi", "con chuột", "con rắn", "con nhện", "con ong", "gián",
                    "muỗi", "ruồi", "chuột", "vi khuẩn", "vi trùng", "cũng"),
            // "mày" without its accent is "mấy" (how many) too: giết mày, chém mày, đâm / đánh / chém / giết chết mày
            then("đánh chết mấy", "con gián", "con muỗi", "con ruồi", "con chuột", "người"),
            then("giết mấy", "con gián", "con muỗi", "con ruồi", "con chuột", "người", "tiếng", "giờ"),
            then("chém mấy", "man", "sen", "yên", "nghìn", "ngàn", "trăm", "triệu", "người"),
            List.of("đâm chết mấy người", "chém chết mấy người", "giết chết mấy người"),
            List.of("dọa đánh chết", "đòi đánh chết mình", "đòi đánh chết em", "đòi đánh chết tôi", "bị đánh chết"),
            then("máy chết đi", "sống lại", "rồi"),
            List.of("死ねない", "死ねる"))
            .flatMap(List::stream).toList();
    private static final List<Keyword> EVERYDAY = prepare(EVERYDAY_PHRASES);
    /**
     * Everyday phrases that hold a banned keyword word for word ("một số đề thi", "ghi đề bài", "trà đá, gà rán"): they
     * count only when typed with exactly these accents ({@link Everyday}). Typed without accents such a text could as
     * well mean the keyword, so it stays refused, unlike those of {@link #EVERYDAY_PHRASES}. A phrase must not be
     * something a gambler or a procurer writes: not "số đề hôm nay", "số đề xuất hiện", "nhà cái này", "đá gà hấp
     * dẫn", "gái bao đêm". Cần chốt.
     */
    static final List<String> AS_TYPED_PHRASES = Stream.of(
            // số đề, lô đề, ghi đề, đánh đề: "đề" is an exam paper, a title, a proposal
            then("số đề", "thi", "tài", "nghị", "bài", "mục", "cương", "án", "cử", "kiểm tra", "ôn",
                    "luyện", "nghe hiểu", "đọc hiểu", "viết luận", "toán", "văn", "tiếng", "minh họa", "tham khảo", "mẫu",
                    "trắc nghiệm", "jlpt", "n1", "n2", "n3", "n4", "n5"),
            then("số đề xuất", "của", "này", "được", "trên", "đã", "cho", "trong"),
            then("một số đề", "xuất", "nghe", "đọc", "viết", "khó", "dễ", "hay", "cũ", "mới", "của", "trong", "về",
                    "từ", "năm", "có đáp án", "có lời giải", "để ôn", "để luyện"),
            List.of("đa số đề", "mã số đề", "số đề trong sách", "số đề khác nhau", "số đề còn lại",
                    "vượt con số đề ra", "đạt con số đề ra", "so với con số đề ra", "chỉ số đề ra"),
            then("lô đề", "thi", "nghị", "án", "ôn"),
            List.of("ba lô đề tên", "ba lô đề chữ", "chiếc ba lô đề", "cái ba lô đề"),
            then("ghi đề", "bài", "mục", "thi", "tài", "nghị", "xuất", "cương", "án", "kiểm tra", "toán", "văn",
                    "lên bảng", "trên bảng", "vào vở", "ra vở", "làm bài"),
            then("đánh đề", "bài", "mục", "thi", "cương"),
            // cá độ, vay nóng, visa nhanh, việc nhẹ lương cao, đặt cược, cờ bạc, bài bạc
            then("cá độ", "ẩm", "tươi", "sâu", "mặn", "ngọt", "tanh", "đạm", "béo", "dài", "cứng", "tuổi", "ph"),
            List.of("con cá độ", "visa nhanh hết hạn"),
            then("visa nhanh nhất", "bao lâu", "mất bao lâu", "là bao lâu", "là mất bao lâu"),
            then("việc nhẹ lương cao hơn", "chỗ cũ", "chỗ trước", "chỗ làm cũ", "chỗ làm trước", "quán cũ", "công ty cũ",
                    "việc cũ", "bên cũ", "trước", "một chút", "chút", "tí"),
            then("vay nóng", "ruột", "lòng"),
            then("đặt cược", "tương lai", "cả tương lai", "cuộc đời", "cả cuộc đời", "thanh xuân", "cả thanh xuân",
                    "niềm tin"),
            List.of("cờ bạc màu", "cờ bạc phếch", "lá cờ bạc", "bài bạc màu", "bài bạc đầu",
                    "bài bạc cả đầu", "bài bạc cả tóc"),
            // nhà cái: "nhà" ends one part of the sentence, "cái" counts a thing in the next
            then("nhà cái", "nồi", "bàn", "ghế", "giường", "tủ", "quạt", "bếp", "lò", "đèn", "kệ", "chăn", "gối", "nệm",
                    "đệm", "vali", "ô", "áo", "vòi", "ấm", "chảo", "sofa", "rèm", "thảm", "gương", "tivi",
                    "điều hòa", "máy giặt", "máy sưởi", "máy lạnh", "máy hút", "máy sấy", "máy tính", "máy lọc",
                    "máy in", "gần ga", "xa ga"),
            then("nhà cái nào", "rẻ", "đắt", "gần", "đẹp", "rộng", "sạch", "hợp lý", "hợp với", "vừa túi",
                    "vừa tiền", "cần"),
            List.of("căn nhà cái", "ngôi nhà cái", "dọn nhà cái", "thuê nhà cái", "sửa nhà cái", "về nhà cái là",
                    "về nhà cái rồi", "đến nhà cái là", "tới nhà cái là"),
            // nổ hũ, bầu cua, poker, baccarat (French glass, a perfume)
            then("nổ hũ", "dưa", "kim chi", "mắm", "cà"),
            List.of("bà bầu cua", "mẹ bầu cua", "mang bầu cua", "canh bầu cua", "bầu cua biển", "bầu cua đồng",
                    "bầu cua ghẹ", "poker face", "black jack", "book maker", "hit club"),
            List.of("đèn baccarat", "đèn chùm baccarat", "pha lê baccarat", "ly baccarat", "cốc baccarat",
                    "nước hoa baccarat", "baccarat rouge", "baccarat crystal"),
            // đá gà: ice, stones or football, then chicken
            List.of("trà đá gà", "nước đá gà", "cà phê đá gà", "sữa đá gà", "chanh đá gà", "bia đá gà", "tủ đá gà",
                    "ngăn đá gà"),
            then("đá gà", "rán", "nướng", "luộc", "chiên", "quay", "xào", "kho", "hầm", "tần", "đông lạnh",
                    "karaage"),
            // gái gọi, gái bao, trai bao: a girl who calls, a boyfriend or a brother who pays
            List.of("con gái bao năm", "con trai bao năm", "cháu gái gọi", "bé gái gọi", "bác gái gọi", "gái gọi mình là",
                    "trai gái gọi nhau"),
            then("gái bao", "lâu", "dung", "gồm", "bọc", "che", "tử"),
            then("trai bao", "lâu", "dung", "gồm", "bọc", "che", "tử"),
            then("bạn gái bao", "mình", "em", "ăn", "uống", "hết", "tiền"),
            then("bạn trai bao", "mình", "em", "tớ", "tôi", "ăn", "uống", "hết", "cả", "tiền", "đi", "luôn", "suốt",
                    "trả"),
            then("chị gái bao", "mình", "em", "ăn", "uống", "cả nhà", "hết", "tiền"),
            then("anh trai bao", "mình", "em", "ăn", "uống", "cả nhà", "hết", "tiền", "luôn"),
            then("em trai bao", "mình", "ăn", "uống", "cả nhà", "hết", "tiền"),
            then("con trai bao", "ăn", "hết", "tiền", "con gái", "bạn gái"),
            // đi khách, nhà thổ, lầu xanh, bao nuôi, mua dâm ("dâm bụt" is the hibiscus)
            then("đi khách", "sáo", "khí", "quan", "khứa"),
            List.of("nhận đi khách sạn"),
            then("nhà thổ", "cư", "nhĩ", "dân", "cẩm", "lộ", "nhưỡng"),
            then("lầu xanh", "lá", "dương", "lam", "ngọc", "biển", "nước biển", "mướt", "lè"),
            then("bao nuôi", "cả nhà", "cả gia đình", "bố mẹ", "cha mẹ", "vợ con", "con cái", "trồng", "cấy"),
            List.of("tòa lầu xanh", "mua dâm bụt", "bán dâm bụt"),
            // Japanese, also where two words meet at a sign the filter reads over: 販売、春 / デリ・ヘルシー
            List.of("販売春", "発売春", "特売春", "直売春", "完売春", "転売春", "専売春", "商売春", "売春夏", "売春休み",
                    "購買春", "爆買春", "買春夏", "買春休み", "後援交", "台風俗", "風俗史", "風俗博物館", "風俗画家",
                    "風俗画展", "パパ活躍", "ママ活躍", "デリヘルシー", "デリヘルプ", "ソープランドリー", "ヘアピンサロン",
                    "カジノキ"))
            .flatMap(List::stream).toList();
    private static final List<Keyword> AS_TYPED = prepare(AS_TYPED_PHRASES);

    /** Words as {@link Word#exact} writes them. */
    private static Set<String> compared(String... words) {
        return Arrays.stream(words).map(ContentFilter::placeTones).collect(Collectors.toUnmodifiableSet());
    }

    /** {@code start} followed by each of {@code ends}. */
    private static List<String> then(String start, String... ends) {
        return Arrays.stream(ends).map(end -> start + " " + end).toList();
    }

    /** The gun that is none: "cây súng nước", "mua súng massage"; {@code ends} say what it is. */
    private static List<String> gun(String... ends) {
        return Stream.of("cây súng", "khẩu súng", "mua súng", "bán súng").map(start -> then(start, ends))
                .flatMap(List::stream).toList();
    }

    // ---------------------------------------------------------------- links (BR-22)

    /** Endings that make "name.ending" a link. Not "ga": it is the Vietnamese word for a station. Cần chốt. */
    static final Set<String> TLDS = Set.of(
            "com", "net", "org", "info", "biz", "vn", "jp", "xyz", "icu", "io", "co", "me", "ly", "gl", "to", "gg",
            "cc", "id", "at", "so", "ee", "in", "tv", "ws", "pw", "cn", "ru", "kr", "th", "ph", "my", "sg", "tw",
            "hk", "us", "uk", "de", "fr", "eu", "site", "link", "click", "shop", "top", "vip", "online", "store",
            "app", "dev", "club", "live", "fun", "work", "asia", "pro", "mobi",
            // Cheap endings of betting and phishing sites, and youtu.be
            "win", "bet", "bid", "buzz", "cyou", "cfd", "sbs", "loan", "loans", "website", "space", "cloud", "digital",
            "tk", "be");
    /**
     * Endings that make a link only before a path and in lower case ("abc.ai/x", "abc.gd/x"): alone they are words or
     * abbreviations more often than addresses ("ở Tokyo.ai biết", "vui.la", "500.ml"). Left out: "tr", "ng", "ca",
     * "hn", "mm" ("20.tr/tháng", "2.ng/phòng", "8h.ca/tuần", "tp.hn/tp.hcm", "dd.mm/yyyy"). Cần chốt.
     */
    static final Set<String> PATH_TLDS = Set.of(
            "ac", "ae", "ag", "ai", "am", "ar", "au", "bg", "br", "bz", "cf", "ch", "cl", "cx", "cz", "dk", "es", "fi",
            "fm", "ga", "gd", "gq", "gr", "gs", "hu", "ie", "il", "im", "ir", "is", "it", "la", "li", "lt", "lu", "lv",
            "ml", "mn", "ms", "mu", "mx", "nl", "no", "nu", "nz", "pe", "pk", "pl", "pt", "ro", "rs", "sc", "se", "sh",
            "si", "sk", "st", "su", "tc", "ua", "vc", "za", "art", "blog", "book", "page", "life", "world", "today",
            "news", "media", "team", "group", "game", "games", "chat", "email", "zone", "run", "lol", "finance", "money",
            "cash", "credit", "trade", "best", "casino", "poker");
    /** Names with the shape of a domain that are no address when they stand alone. */
    static final Set<String> NAMES_WITH_A_DOT = Set.of("asp.net", "vb.net", "ado.net", "ml.net");
    /**
     * Endings that are never an ordinary word or abbreviation, so they make a link whatever their case ("ABC.COM").
     * The other endings make a link only in lower case or before a path ("abc.in", "abc.IN/x"), so a sentence that
     * misses a space ("ga Ueno.In vé…", "ngon.Top 1") or an abbreviation ("T7.CN", "hàng Nhật.VN") is not one. Cần chốt.
     */
    static final Set<String> ANY_CASE_TLDS = Set.of("com", "net", "org", "biz", "xyz", "icu", "bet", "cyou");
    /** Shortened links hide where they lead: nobody may post them. youtu.be is not one (it only opens YouTube). */
    static final Set<String> SHORTENERS = Set.of(
            "bit.ly", "tinyurl.com", "goo.gl", "t.co", "ow.ly", "is.gd", "cutt.ly", "rb.gy", "shorturl.at",
            "tiny.cc", "s.id", "buff.ly", "rebrand.ly", "t.ly", "v.gd",
            "bom.so", "bom.to", "shorten.asia", "lnkd.in", "linktr.ee", "shope.ee", "s.shopee.vn", "qrco.de",
            "tiny.one", "short.gy", "cutt.us", "link1s.com", "link4m.com", "link4m.co", "yeumoney.com", "megaurl.in");
    /**
     * Short links that only open their own service, like youtu.be, are allowed even under a shortener's domain:
     * Google Maps share links (maps.app.goo.gl) are how members point to a place. Cần chốt.
     */
    static final Set<String> NOT_SHORTENED = Set.of("maps.app.goo.gl");
    /** How many leading labels of a dotted run are tried as a shortener's host ("x.s.shopee.vn" has 4). */
    private static final int SHORTENER_SCAN_LABELS =
            SHORTENERS.stream().mapToInt(s -> s.split("\\.").length).max().orElse(2) + 2;
    /**
     * Endings that are also common Vietnamese (or Vietnamese-English) words, mostly typed without accents: "chấm so với",
     * "dấu chấm to", "chấm in bài", "gửi . link". After a dot written as a word or with spaces ({@link #WORDED_DOT})
     * they count only before a path ("zalo chấm me/0901"). Cần chốt.
     */
    static final Set<String> WORD_ENDINGS = Set.of(
            "so", "to", "in", "my", "me", "co", "ly", "ru", "de", "top", "shop", "live", "fun", "pro",
            "app", "link", "online", "tv", "vip", "club", "store", "click", "site", "work",
            "th", "ph", "cn", "id", "at", "us", "gg", "cc", "tk", "be", "space");
    /**
     * Endings that are Vietnamese words typed without accents ("có", "to", "in", "so", "mẹ", "Mỹ", "để", "bé") or
     * "tk" (tài khoản). After a Vietnamese syllable or a Japanese name and before another word they start the next
     * sentence: "Mình ở Tokyo.co ai biết", "hay lam.co ai di", but "nhanvisa.co", "abc.co nhé" are links
     * ({@link #missingSpace}). Cần chốt.
     */
    static final Set<String> SENTENCE_STARTS = Set.of("co", "to", "in", "so", "me", "my", "de", "be", "tk");
    /** A name in Japanese syllables, as "Tokyo", "Shinjuku", "Nippori" (compared in lower case). */
    private static final Pattern ROMAJI = Pattern.compile(
            "(?:(?:[kgnhbpmr]y|sh|ch|t?ts|tch|kk|pp|ss|tt|[kgsztdnhbpmrjfwy])?[aiueo]|n)+");
    /** Longest syllable or name compared with the patterns above (no recursion on a long run of letters). */
    private static final int NAME_MAX = 20;
    /**
     * A bare domain (no "http(s)://" or "www.") is a link only when its labels are ASCII letters, digits and hyphens
     * once {@link #unmask} has undone fullwidth and look-alike letters: "nhà.me", "chợ.to", "hỏi.in" are sentences
     * missing a space, while "ｓｃａｍ.com" and "ѕсаm.com" (Cyrillic) are still links. Cần chốt.
     */
    private static final Pattern BARE_HOST_LABEL = Pattern.compile("[A-Za-z0-9-]+");
    private static final String TLD_ALTERNATIVES = alternatives(TLDS);
    /** "abc[.]com", "abc(.)me", "abc(dot)com", "abc{.}vn": a dot in brackets, before any known ending. */
    private static final Pattern BRACKETED_DOT = Pattern.compile(
            "(?<=[\\p{L}\\p{N}])\\s{0,3}[\\[({]\\s{0,2}(?:\\.|dot|chấm|cham)\\s{0,2}[\\])}]\\s{0,3}"
                    + "(?=(?:" + TLD_ALTERNATIVES + ")(?![\\p{L}\\p{N}-]))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /**
     * "abc chấm vn", "abc . com", "abc dot com", "bit . ly/x": a dot written as a word or with spaces. These also occur
     * in ordinary sentences ("Thầy Nam chấm so với…", "Linh chấm to hơn"), so they count before an ending that is not
     * a common word ({@link #WORD_ENDINGS}), or before any ending followed by a path.
     */
    private static final Pattern WORDED_DOT = Pattern.compile(
            "(?<=[\\p{L}\\p{N}])(?:\\s{1,3}\\.\\s{0,3}|\\s{1,3}(?:chấm|cham|dot)\\s{1,3}|\\s{0,3}。\\s{0,3})"
                    + "(?=(?:" + alternatives(TLDS.stream().filter(t -> !WORD_ENDINGS.contains(t))
                    .collect(Collectors.toSet())) + ")(?![\\p{L}\\p{N}-])|(?:" + TLD_ALTERNATIVES + ")/)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /**
     * A full address, or a run of dotted words that may hold a domain. Possessive and bounded: no backtracking and no
     * recursion per ".label" on long input ("a.a.a…" overflowed the stack before). A longer run is matched in pieces of
     * at most 21 labels, so a domain at its end is still found.
     */
    private static final Pattern URL_OR_HOST = Pattern.compile(
            "(?<url>(?<![\\p{L}\\p{N}])(?:h(?:tt|xx)ps?://|www\\.)\\S+)"
                    + "|(?<host>(?<![\\p{L}\\p{N}-])[\\p{L}\\p{N}-]++(?:\\.[\\p{L}\\p{N}-]++){1,20}+)",
            Pattern.CASE_INSENSITIVE);

    private static final String OCTET = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    /**
     * An address in numbers: "192.168.1.5/login", "103.140.249.78:8080". The numbers of a full "https://…" are part of
     * that link. See {@link #numericHost} for what is a price or a chapter number instead.
     */
    private static final Pattern NUMERIC_HOST = Pattern.compile("(?<![\\p{L}\\p{N}./@:-])(?<ip>" + OCTET + "(?:\\."
            + OCTET + "){3})(?!\\p{L}|\\p{N}|\\.\\p{N})(?<rest>(?::\\d{2,5})?(?:/\\S*)?)");

    // ---------------------------------------------------------------- contact details (BR-22)

    /** Spaces, dots and dashes people put between the digits of a phone number. */
    private static final String SEP = "[ \\t.\\-\\u2010-\\u2015\\u2212\\u30FC]";
    private static final String HYPHEN = "[\\-\\u2010-\\u2015\\u2212\\u30FC]";
    /** Words people glue to a phone number ("sđt0901234567"). Cần chốt. */
    private static final String GLUED = "(?:sđt|sdt|đt|dt|tel|zalo|zl|ib|lh|line|call|phone|hotline)";
    /** Vietnamese mobile: 0, 84 or +84, then 3/5/7/8/9 and 8 more digits. No digit right before or after. Cần chốt. */
    private static final Pattern VN_MOBILE = Pattern.compile("(?<![\\p{L}\\p{N}])" + GLUED + "?(?<number>"
            + "(?:\\(?\\+?84\\)?" + SEP + "{0,3}0?|0)" + SEP + "{0,3}[35789](?:" + SEP + "{0,3}\\d){8})(?!\\d)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Japanese mobile: 070, 080 or 090 (or +81 70…), then 8 digits; 0800 is toll-free. Cần chốt. */
    private static final Pattern JP_MOBILE = Pattern.compile("(?<![\\p{L}\\p{N}])" + GLUED + "?(?<number>"
            + "(?:\\(?\\+?81\\)?" + SEP + "{0,3}0?|0)[789]" + SEP + "{0,3}0" + SEP + "{0,3}[1-9](?:" + SEP
            + "{0,3}\\d){7})(?!\\d)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /**
     * A Japanese landline as it is written, which can look like a Vietnamese mobile: area code, hyphen, exchange,
     * hyphen, 4 digits ("03-3802-3111", "092-711-4111"). An area code like 090 or 080 is a mobile, never a landline.
     */
    private static final Pattern JP_LANDLINE = Pattern.compile(
            "(?!0\\d0" + HYPHEN + ")0\\d{1,4}" + HYPHEN + "\\d{1,4}" + HYPHEN + "\\d{4}");
    /** Japanese service numbers that look like Vietnamese mobiles: navi-dial 0570 (immigration, Japan Post…). */
    private static final List<String> JP_SERVICE_PREFIXES = List.of("0570");
    /**
     * Words right before a number that say it is the code of a paper, a parcel or a taxpayer, not a telephone:
     * "Mã hồ sơ 0351234567", "MST: 0312345678", "受付番号 …" ("電話番号" is a telephone). Read on the folded text; the
     * digits must stand together, as a code is written. Cần chốt.
     */
    private static final Pattern CODE_LABEL = Pattern.compile("(?:(?<![\\p{L}\\p{N}])(?:ma (?:so )?(?:ho so|don(?: hang)?|van don"
            + "|buu kien|buu pham|tra cuu|tham chieu|dat cho|thue|sinh vien|hoc vien)|so (?:ho so|van don|don hang"
            + "|tham chieu|hoa don)|mst|tracking(?: number)?)|(?<!電話|携帯|連絡先)番号)(?: cua (?:minh|em|toi))?(?: la)?"
            + "[\\s:：#=]*$");
    /** How far before a number its label is looked for. */
    private static final int CODE_LABEL_WINDOW = 40;
    /** Chat apps people move a conversation to, to scam out of sight. Cần chốt. */
    private static final String MESSENGERS = "zalo|line|telegram|tele|tg|wechat|viber|kakao(?:talk)?|whatsapp";
    private static final String CHAT_SEP = "[\\s:=\\-\\u2013\\u2014]";
    /**
     * A chat app followed by an id: "LINE ID: scam123", "line: @abc_123", "telegram @scamvn", "zalo 0901…". The id is
     * an @handle, a name with a digit or underscore (a plain word is not: "Zalo để gọi", "Yamanote line"), or a number
     * of at least 8 digits. Every repeated group is bounded: Java matches an unbounded one by recursing once per
     * repetition, and a long input would overflow the stack (StackOverflowError, a 500).
     */
    private static final Pattern CHAT_ID = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:" + MESSENGERS + ")(?![\\p{L}\\p{N}])"
                    + "(?:" + CHAT_SEP + "{0,4}id(?![\\p{L}\\p{N}]))?" + CHAT_SEP + "{0,4}"
                    + "(?:@[\\p{L}\\p{N}._]{3,}"
                    + "|[a-z](?=[a-z0-9._-]{0,31}[0-9_])[a-z0-9._-]{3,31}(?![\\p{L}\\p{N}._-])"
                    + "|[+(]{0,2}\\d(?:[\\s.\\-()]{0,3}\\d){7,14})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    /** Null in a plain unit test: the list then has no levels, every keyword refuses at once. */
    private final ModerationSchema schema;
    /** Null in a plain unit test: nothing is counted. */
    private final KeywordHits hits;
    /** Bumped when the Admin changes the keyword list; a cached list of an older version is read again. */
    private final AtomicLong keywordVersion = new AtomicLong();
    private volatile KeywordList keywordList;

    @Autowired
    public ContentFilter(JdbcTemplate jdbc, Clock clock, ModerationSchema schema, KeywordHits hits) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.schema = schema;
        this.hits = hits;
    }

    /** Without levels and without counting, as on a database before V46. */
    public ContentFilter(JdbcTemplate jdbc, Clock clock) {
        this(jdbc, clock, null, null);
    }

    /** Runs every check on {@code text} written by {@code authorId}: keywords first, then links and contacts. */
    public void check(String text, long authorId) {
        checkKeywords(text);
        checkLinks(text, authorId);
    }

    /**
     * Banned keywords of either level (MSG36), for texts that cannot wait for approval. Throws 400 naming the keyword;
     * the page keeps what was typed.
     */
    public void checkKeywords(String text) {
        inspect(text).ifPresent(finding -> {
            throw refused(finding);
        });
    }

    /** The 400 of a refused text (MSG36), counted for the Admin. */
    private ApiException refused(Finding finding) {
        countRefusal(finding);
        return ApiException.badRequest("Chưa đăng được: nội dung chứa từ khóa không được phép “" + finding.keyword()
                + "”. Hãy sửa rồi gửi lại.");
    }

    private void countRefusal(Finding finding) {
        if (hits != null) {
            hits.blocked(finding.keywordId());
        }
    }

    /**
     * A display name is shown on every post and comment, so a banned keyword is refused there too ("Gái gọi Shinjuku").
     * Throws 400 with the message under the name field.
     */
    public void checkDisplayName(String displayName) {
        inspect(displayName).ifPresent(finding -> {
            countRefusal(finding);
            String message = "Tên hiển thị chứa từ khóa không được phép “" + finding.keyword()
                    + "”. Hãy chọn tên khác.";
            throw ApiException.invalid(message, Map.of("displayName", message));
        });
    }

    /**
     * Link and contact rule (BR-22): no shortened links for anyone; links, mobile numbers and chat-app ids only from
     * accounts with an identity tag. Throws 400 with {@link LinkProblem#message()}.
     */
    public void checkLinks(String text, long authorId) {
        linkProblem(text, authorId).ifPresent(problem -> {
            throw ApiException.badRequest(problem.message());
        });
    }

    /**
     * Link rule (BR-22) for the QR codes read in the photos being uploaded ({@code qrCodes}: the codes of each photo, in
     * the order the photos were chosen, see {@code MediaService.qrCodesOfPhotos}). A QR code counts as a link, wherever
     * it stands in the photo: an account without an identity tag may not post a photo holding one, and nobody may post
     * one that leads to a shortened link. Throws 400 under "images" naming the photo; the identity tag is looked up only
     * when a photo holds a code.
     */
    public void checkQrCodes(List<List<String>> qrCodes, long authorId) {
        Boolean tagged = null;
        for (int i = 0; i < qrCodes.size(); i++) {
            List<String> codes = qrCodes.get(i);
            if (codes.isEmpty()) {
                continue;
            }
            String photo = "Ảnh thứ " + (i + 1) + " bạn vừa chọn có mã QR";
            if (codes.stream().flatMap(code -> links(code).stream()).anyMatch(ContentFilter::isShortened)) {
                throw photoError(photo + " dẫn tới link rút gọn. Không dùng link rút gọn (bit.ly, tinyurl…).");
            }
            if (tagged == null) {
                tagged = hasIdentityTag(authorId);
            }
            if (!tagged) {
                throw photoError(photo + ". " + QR_NEEDS_TAG);
            }
        }
    }

    /** Banned keywords (MSG36) in what the QR codes of the photos hold (same order as {@link #checkQrCodes}). */
    public void checkQrKeywords(List<List<String>> qrCodes) {
        for (int i = 0; i < qrCodes.size(); i++) {
            for (String code : qrCodes.get(i)) {
                Optional<Finding> finding = inspect(code);
                if (finding.isPresent()) {
                    countRefusal(finding.get());
                    throw photoError("Chưa đăng được: mã QR trong ảnh thứ " + (i + 1) + " bạn vừa chọn chứa từ khóa"
                            + " không được phép “" + finding.get().keyword() + "”. Hãy dùng ảnh khác.");
                }
            }
        }
    }

    private static ApiException photoError(String message) {
        return ApiException.invalid(message, Map.of("images", message));
    }

    /**
     * {@link #checkLinks} without throwing, for text that is not typed by the user (the text read from a photo or
     * video). The identity tag is looked up only when a link or contact detail was found.
     */
    public Optional<LinkProblem> linkProblem(String text, long authorId) {
        List<String> links = links(text);
        if (links.stream().anyMatch(ContentFilter::isShortened)) {
            return Optional.of(LinkProblem.SHORT_LINK);
        }
        if ((!links.isEmpty() || !contacts(text).isEmpty()) && !hasIdentityTag(authorId)) {
            return Optional.of(links.isEmpty() ? LinkProblem.CONTACT_NEEDS_TAG : LinkProblem.LINK_NEEDS_TAG);
        }
        return Optional.empty();
    }

    /** The keyword of {@link #inspect}, whatever its level: for texts that cannot wait for approval. Counts nothing. */
    public Optional<String> bannedKeyword(String text) {
        return inspect(text).map(Finding::keyword);
    }

    /** {@link #bannedKeyword} for a caller that refuses the text with its own words (chat): counted for the Admin. */
    public Optional<String> refusedKeyword(String text) {
        Optional<Finding> finding = inspect(text);
        finding.ifPresent(this::countRefusal);
        return finding.map(Finding::keyword);
    }

    // ---------------------------------------------------------------- levels
    // Design: docs/moderation/thiet-ke-tu-nghi-ngo.md

    /** What a banned keyword does to a text that holds it: REVIEW keeps it for approval, BLOCK refuses it at once. */
    public enum Level { REVIEW, BLOCK }

    /** How the keyword stands in the text: as a word, hidden behind signs or digits, or only across a sentence end. */
    public enum Why { WORD, DISGUISED, ACROSS_SENTENCES }

    /** @param keyword as the Admin wrote it */
    public record Finding(Level level, long keywordId, String keyword, Why why) {
    }

    /**
     * The strongest finding in the texts, each read on its own: a BLOCK before a REVIEW, then the first text, then the
     * first keyword. Nothing is counted and nothing is thrown.
     */
    public Optional<Finding> inspect(String... texts) {
        Finding first = null;
        for (String text : texts == null ? new String[0] : texts) {
            if (text == null || text.isBlank()) {
                continue;
            }
            KeywordList list = keywords();
            Finding finding = strongest(text, list.keywords(), list.levels()).orElse(null);
            if (finding != null && finding.level() == Level.BLOCK) {
                return Optional.of(finding);
            }
            first = first == null ? finding : first;
        }
        return Optional.ofNullable(first);
    }

    /**
     * Banned keywords (MSG36) for content that can wait for approval: a BLOCK throws the 400 of {@link #checkKeywords}
     * (and is counted), a REVIEW is returned for the caller to hold the content (the caller counts it once it is held).
     */
    public Optional<Finding> screen(String... texts) {
        Optional<Finding> finding = inspect(texts);
        if (finding.isPresent() && finding.get().level() == Level.BLOCK) {
            throw refused(finding.get());
        }
        return finding;
    }

    /**
     * The first BLOCK among {@code keywords}, else the first REVIEW.
     *
     * @param levels false on a database without V46: every match refuses the text, as before the levels
     */
    static Optional<Finding> strongest(String text, List<Keyword> keywords, boolean levels) {
        Finding first = null;
        for (Words words : Words.readings(text)) {
            Finding finding = strongest(words, keywords, levels).orElse(null);
            if (finding != null && finding.level() == Level.BLOCK) {
                return Optional.of(finding);
            }
            first = first == null ? finding : first;
        }
        return Optional.ofNullable(first);
    }

    private static Optional<Finding> strongest(Words words, List<Keyword> keywords, boolean levels) {
        Everyday everyday = Everyday.in(words, EVERYDAY);
        Finding first = null;
        for (Keyword keyword : keywords) {
            Why why = keyword.foundIn(words, everyday).orElse(null);
            Level level = why == null ? null : levels ? levelOf(keyword.level(), why) : Level.BLOCK;
            if (level == null) {
                continue;
            }
            Finding finding = new Finding(level, keyword.id(), keyword.text(), why);
            if (level == Level.BLOCK) {
                return Optional.of(finding);
            }
            first = first == null ? finding : first;
        }
        return Optional.ofNullable(first);
    }

    /**
     * What a match does; null = it does not count. Whoever hides a word knows what it means, so a disguise refuses at
     * once. Two words that only meet across the end of a sentence ("…nhiều nhà. Cái nào…") are most likely two words:
     * a clear advertisement is looked at by a person, a word that only names the subject is not one.
     */
    private static Level levelOf(Level keyword, Why why) {
        return switch (why) {
            case WORD -> keyword;
            case DISGUISED -> Level.BLOCK;
            case ACROSS_SENTENCES -> keyword == Level.BLOCK ? Level.REVIEW : null;
        };
    }

    /**
     * Called when the Admin adds or deletes a keyword: the next check reads the list again. Inside a transaction the
     * list is dropped once more after it ends, so a check that read the old list meanwhile does not keep it.
     */
    public void keywordsChanged() {
        keywordVersion.incrementAndGet();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    keywordVersion.incrementAndGet();
                }
            });
        }
    }

    /**
     * The prepared keyword list, read from the database at most once a minute (no lock held while reading). The column
     * {@code level} is named only when the database has it ({@link ModerationSchema}).
     */
    private KeywordList keywords() {
        long version = keywordVersion.get();
        Instant now = clock.instant();
        KeywordList cached = keywordList;
        if (cached != null && cached.version() == version && !now.isBefore(cached.loadedAt())
                && now.isBefore(cached.loadedAt().plus(KEYWORD_CACHE_TTL))) {
            return cached;
        }
        boolean levels = schema != null && schema.ready();
        List<KeywordRow> rows = jdbc.query("SELECT id, keyword" + (levels ? ", level" : "")
                + " FROM banned_keywords ORDER BY id", (rs, i) -> new KeywordRow(rs.getLong("id"),
                rs.getString("keyword"), levels && "REVIEW".equals(rs.getString("level")) ? Level.REVIEW : Level.BLOCK));
        KeywordList fresh = new KeywordList(rows.stream()
                .map(row -> Keyword.of(row.id(), row.level(), row.keyword())).flatMap(Optional::stream).toList(),
                levels, now, version);
        if (keywordVersion.get() == version) {
            keywordList = fresh;
        }
        return fresh;
    }

    /** One row of {@code banned_keywords}. */
    record KeywordRow(long id, String keyword, Level level) {
    }

    /** @param levels whether the database had the column {@code level} when the list was read */
    private record KeywordList(List<Keyword> keywords, boolean levels, Instant loadedAt, long version) {
    }

    /** True when the user holds at least one identity tag ({@link HeldTags}) of an active type (may post links). */
    public boolean hasIdentityTag(long userId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM " + HeldTags.FROM + " WHERE tr.user_id = ? AND t.is_active",
                Long.class, userId);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- keyword matching

    /**
     * The first of {@code keywords} found in {@code text}, as the Admin wrote it, whatever its level and however it is
     * found. Pure (no database), so the rules can be tested on their own:
     * <ul>
     *   <li>Both sides are split into words (runs of letters and digits); a keyword of several words must appear as
     *       consecutive words, whatever spaces or punctuation stand between them ({@link Why#WORD}). When the end of
     *       a sentence or a line (not a wrapped one) stands between them the match is {@link Why#ACROSS_SENTENCES}
     *       ({@link Words}).</li>
     *   <li>Two words are the same when their letters without accents are equal and the accents do not tell them
     *       apart: the text word has none ("vay nong"), the keyword has none at all ("visa nhanh" was typed without
     *       accents), or both carry the same ones. So "vay nóng" does not match "vậy nóng", nor "cá độ" "cá, đồ".
     *       Where the tone mark stands does not matter: "ma tuý" is "ma túy".</li>
     *   <li>Except in a text typed with accents, where a single word without accents that is a word as written is
     *       read as written: "Cây sung nhà mình" and "bổ sung" hold no "súng" ({@link Keyword#writtenAsMeant}).</li>
     *   <li>Disguises ({@link Why#DISGUISED}): letters replaced by digits, signs or look-alikes ("v4y", "m@i", a Cyrillic
     *       а) or hiding an invisible character; the keyword run together as one word ("vaynong") or, when it has at
     *       least {@link #CONTAINS_MIN_LETTERS} letters, inside a longer one ("tuyenviecnheluongcaongay"); its letters
     *       cut apart, evenly or not ("v.a.y n.ó.n.g", "v ay n óng", {@link Keyword#cutUp}), also with an "@" or "$"
     *       standing alone for a letter ("c  @  c ư ợ c", {@link Words#readings}); a sign for one letter
     *       ("vay n*ng", {@link Keyword#masked}); a brand of letters and digits with a sign in the middle, or a space
     *       where that is nothing else ("fb-88", "fb 88", {@link Keyword#brandApart}).</li>
     *   <li>Chat spelling and letters drawn out ("gáj gọj", "nhà kái", "vayy nóng", {@link Keyword#spelled}): a
     *       disguise too, but only a {@link Why#WORD} where it may be ordinary chat ({@link Keyword#hidden}).</li>
     *   <li>The emoji 🔫 stands for the word "súng": "bán cây 🔫 ngắn" holds "cây súng" ({@link Why#WORD}: a picture is
     *       no disguise, people use it for toys and for fun too).</li>
     *   <li>A keyword in Japanese or Chinese (no spaces between words) is found anywhere in the text.</li>
     *   <li>A keyword standing only inside an everyday phrase ({@link #EVERYDAY_PHRASES}: "có bác", "bạn gái gọi";
     *       {@link #AS_TYPED_PHRASES}: "một số đề thi") is not counted ({@link Everyday}).</li>
     * </ul>
     */
    static Optional<String> findKeyword(String text, List<Keyword> keywords) {
        return findKeyword(text, keywords, EVERYDAY);
    }

    /**
     * {@link #findKeyword(String, List)} with {@code everydayPhrases} (made by {@link #prepare}) in place of
     * {@link #EVERYDAY_PHRASES}; {@link #AS_TYPED_PHRASES} always count. Used by the keyword collision report in the
     * tests, which tries what adding a phrase to the list would change; the server always uses the list above.
     */
    static Optional<String> findKeyword(String text, List<Keyword> keywords, List<Keyword> everydayPhrases) {
        if (text == null || text.isBlank() || keywords.isEmpty()) {
            return Optional.empty();
        }
        return Words.readings(text).stream().flatMap(words -> {
            Everyday everyday = Everyday.in(words, everydayPhrases);
            return keywords.stream().filter(keyword -> keyword.foundIn(words, everyday).isPresent()).map(Keyword::text);
        }).findFirst();
    }

    /**
     * Where the everyday phrases ({@link #EVERYDAY_PHRASES}, {@link #AS_TYPED_PHRASES}) stand in a text: ranges of
     * words, and of characters in the words run together (for Japanese and Chinese). A phrase written as it is ("bạn
     * gái gọi") always counts; one of the first list found only because accents were left out ("co bac" for "có bác",
     * "bầu cua" for "bầu của") counts only when the whole text is typed without accents: someone who writes with
     * accents and leaves them out of just "co bac" is hiding "cờ bạc". Nobody disguises an everyday phrase, so "co b4c
     * nao" is none.
     */
    record Everyday(int[] wordReach, int[] joinedReach) {

        static Everyday in(Words text, List<Keyword> phrases) {
            List<int[]> words = new ArrayList<>();
            List<int[]> joined = new ArrayList<>();
            add(text, phrases, !text.anyMarked(), words, joined);
            add(text, AS_TYPED, false, words, joined);
            return new Everyday(reach(words, text.words().size()), reach(joined, text.joined().length()));
        }

        /** For each place the end of the longest range that begins there or before. */
        private static int[] reach(List<int[]> ranges, int length) {
            int[] reach = new int[ranges.isEmpty() ? 0 : length];
            for (int[] range : ranges) {
                reach[range[0]] = Math.max(reach[range[0]], range[1]);
            }
            for (int i = 1; i < reach.length; i++) {
                reach[i] = Math.max(reach[i], reach[i - 1]);
            }
            return reach;
        }

        private static void add(Words text, List<Keyword> phrases, boolean accentsLeftOut, List<int[]> wordRanges,
                                List<int[]> joinedRanges) {
            for (Keyword phrase : phrases) {
                if (phrase.unspaced()) {
                    for (int at = text.joined().indexOf(phrase.joined()); at >= 0;
                         at = text.joined().indexOf(phrase.joined(), at + 1)) {
                        joinedRanges.add(new int[]{at, at + phrase.joined().length()});
                    }
                    continue;
                }
                int n = phrase.words().size();
                for (int start : phrase.starts(text)) {
                    boolean counts = true;
                    for (int j = 0; j < n && counts; j++) {
                        Word word = text.words().get(start + j);
                        Word own = phrase.words().get(j);
                        // "bạn gáj gọj đt" is chat for "bạn gái gọi", no disguise
                        String exact = word.folded().equals(own.folded()) ? word.exact()
                                : Keyword.spelled(own, word).map(Spelling::exact).orElse("");
                        counts = !word.disguises(own) && (accentsLeftOut || exact.equals(own.exact()));
                    }
                    if (counts) {
                        wordRanges.add(new int[]{start, start + n});
                    }
                }
            }
        }

        /** True when the words {@code [from, to)} lie inside one everyday phrase. */
        boolean coversWords(int from, int to) {
            return from < wordReach.length && wordReach[from] >= to;
        }

        /** True when the characters {@code [from, to)} of the joined words lie inside one everyday phrase. */
        boolean coversJoined(int from, int to) {
            return from < joinedReach.length && joinedReach[from] >= to;
        }
    }

    /**
     * Where the words of one text stand, so that a keyword is tried only where it can begin, and each different word is
     * read once however often it is repeated. Belongs to one check: not for several threads.
     */
    static final class Places {

        /** The different words. */
        private final List<Word> forms = new ArrayList<>();
        /** Which of {@link #forms} stands at each place of the text. */
        private final int[] form;
        /** The first place of each form, and after each place the next of the same form; -1 = none. */
        private final int[] first;
        private final int[] next;
        /** The same for the words that begin with the same letter. */
        private final Map<Character, Integer> firstOf = new HashMap<>();
        private final int[] nextOf;
        /** Forms by their letters without accents, and those that may be chat spelling by the letter they begin with. */
        private final Map<String, List<Integer>> byLetters = new HashMap<>();
        private final Map<Character, List<Integer>> chat = new HashMap<>();
        /** What {@link #reading} found for a keyword word. */
        private final Map<String, List<Integer>> read = new HashMap<>();

        private Places(List<Word> words) {
            int n = words.size();
            Map<Word, Integer> ids = new IdentityHashMap<>();                   // equal words are the same object
            form = new int[n];
            next = new int[n];
            nextOf = new int[n];
            first = new int[n];
            for (int k = n - 1; k >= 0; k--) {
                Word word = words.get(k);
                Integer known = ids.get(word);
                int id = known == null ? forms.size() : known;
                if (known == null) {
                    ids.put(word, id);
                    forms.add(word);
                    byLetters.computeIfAbsent(word.folded(), x -> new ArrayList<>(1)).add(id);
                    if (word.chat()) {
                        chat.computeIfAbsent(word.folded().charAt(0), x -> new ArrayList<>()).add(id);
                    }
                }
                form[k] = id;
                next[k] = known == null ? -1 : first[id];
                first[id] = k;
                if (!word.folded().isEmpty()) {                                 // empty: an accent on its own
                    Integer same = firstOf.put(word.folded().charAt(0), k);
                    nextOf[k] = same == null ? -1 : same;
                }
            }
        }

        /** The forms with the letters of {@code own}, accents aside, and those that spell it as chat does. */
        private List<Integer> reading(Word own) {
            return read.computeIfAbsent(own.exact(), x -> {
                List<Integer> found = new ArrayList<>(byLetters.getOrDefault(own.folded(), List.of()));
                if (own.folded().isEmpty()) {
                    return found;
                }
                char begins = own.folded().charAt(0);
                String letters = begins + switch (begins) {                     // as in Keyword.spelled
                    case 'i', 'y' -> "j";
                    case 'g' -> "qj";
                    case 'd', 'v' -> "z";
                    case 'b' -> "p";
                    case 'c' -> "k";
                    case 'q' -> "w";
                    default -> "";
                };
                for (int i = 0; i < letters.length(); i++) {
                    for (int id : chat.getOrDefault(letters.charAt(i), List.of())) {
                        if (Keyword.spelled(own, forms.get(id)).isPresent()) {
                            found.add(id);
                        }
                    }
                }
                return found;
            });
        }

        /** The first word that begins with {@code letter} (accents aside), then {@link #nextOf}; -1 = none. */
        private int firstOf(char letter) {
            return firstOf.getOrDefault(letter, -1);
        }
    }

    /**
     * A word of the text read as a keyword word although its letters differ ({@link Keyword#spelled}).
     *
     * @param exact     the keyword word with the accents of the text: "cái" for "kái", "cai" for "kai"
     * @param respelled other letters stand in it ("gáj"), not only repeated ones ("gọiii")
     */
    private record Spelling(String exact, boolean respelled) {
    }

    /** Keywords as {@link #findKeyword} needs them; one without any letter or digit is left out. Every level BLOCK. */
    static List<Keyword> prepare(Collection<String> keywords) {
        return keywords.stream().map(keyword -> Keyword.of(0, Level.BLOCK, keyword)).flatMap(Optional::stream).toList();
    }

    /**
     * One word as the keyword filter compares it, in lower case.
     *
     * @param typed    as typed ("m@i", "g0i"); ends in a zero-width space when it hides an invisible character
     * @param raw      with look-alike letters, "@" and "$" read as letters, digits kept ("mai", "g0i")
     * @param exact    with digits read as letters too ("goi") and the tone mark in one place ({@link #placeTones})
     * @param folded   {@code exact} without accents
     * @param marked   whether it carries accents
     * @param replaced whether anything in it was typed as something else
     * @param chat     whether it may be a word in chat spelling ({@link #CHAT_SPELLING})
     */
    record Word(String typed, String raw, String exact, String folded, boolean marked, boolean replaced, boolean chat) {

        static Word of(String token, boolean hiding) {
            return of(hiding ? token + "\u200B" : token, token);
        }

        static Word of(String typed, String raw) {
            String word = leet(raw);
            boolean replaced = !typed.equals(word);
            if (word.chars().allMatch(c -> c < 0x80)) {
                return new Word(typed, raw, word, word, false, replaced, CHAT_SPELLING.matcher(word).find());
            }
            String folded = VietnameseText.foldKeepingKanaMarks(word);         // "バイト" is not "ハイト"
            return new Word(typed, raw, placeTones(word), folded, VietnameseText.hasDiacritics(word), replaced,
                    CHAT_SPELLING.matcher(folded).find());
        }

        /** True when this word reads as {@code keyword} only because its letters were replaced ("g0i"; "188bet" is not). */
        boolean disguises(Word keyword) {
            return replaced && !typed.equals(keyword.typed);
        }

        /** One letter or digit, with its accents ("ộ" counts as one). */
        boolean single() {
            return raw.codePoints().filter(cp -> !isMark(cp)).count() == 1;
        }

        /** Whether it could be a Japanese or English word ({@link #FOREIGN_WORD}). */
        boolean foreign() {
            return !marked && folded.length() <= FOREIGN_MAX_LETTERS && FOREIGN_WORD.matcher(folded).matches();
        }

        /** Letters that cannot be a word or syllable: "ng", "nh", "k". */
        boolean noVowel() {
            return folded.chars().allMatch(c -> c >= 'a' && c <= 'z' && VOWELS.indexOf(c) < 0);
        }
    }

    /**
     * The words of a text, split by spaces and punctuation, and what stands between them. Every bit set is indexed by
     * word: {@code k} speaks of the signs between word {@code k} and the next.
     *
     * @param joined    all words run together, for keywords in Japanese or Chinese
     * @param joinedAt  where each word starts in {@code joined}
     * @param ends      a sentence ends there: a line break, except in a wrapped line ({@link #lineEnds}, {@link #endItems});
     *                  ".", "!", "?" or "…", a space and then a capital letter or a digit; "。", "！" or "？" next to
     *                  Japanese. So not the dots of "v.a.y", nor "vay... nóng"
     * @param spaces    there is a space
     * @param gaps      nothing stands there but space: "fb 88"
     * @param lists     there is a sign of a list ({@link #LIST_SIGNS})
     * @param masks     nothing stands there but this sign, which can hide a letter: "n*ng", "b.c" ({@link #MASKS}); else 0
     * @param stars     word {@code k} itself begins or ends with one "*": "c* bạc"
     * @param anyMask   whether there is any of both
     * @param capitals  word {@code k} itself is written in capital letters
     * @param anyMarked whether any word carries accents, a picture read as a word left out
     * @param places    where each word stands
     * @param accented  whether the text is typed with accents: at least one word in {@link #ACCENTED_ONE_IN} of its words
     *                  in Latin letters carries them ("Hôm nay ra chợ" is, "ban sung gia re nhé" is not); a picture read
     *                  as a word says nothing about it ("ban cay 🔫")
     */
    record Words(List<Word> words, String joined, int[] joinedAt, BitSet ends, BitSet spaces, BitSet gaps,
                 BitSet lists, char[] masks, BitSet stars, boolean anyMask, BitSet capitals, boolean anyMarked,
                 boolean accented, Places places) {

        private static final Word GUN_WORD = Word.of("súng", false);
        private static final Set<String> GUN_WORDS = Set.of("súng", "sung");

        /**
         * How {@code text} can be read: as it is, and once more with the "@" and "$" that stand alone beside a single
         * letter read as letters ("c  @  c ư ợ c", "V.@.Y"), and once more with the pictures read as words ("cây 🔫
         * ngắn"). Each time both, since such a sign may also only divide the letters ("v a y @ n ó n g") and a picture
         * the words ("giết 🔫 mày").
         */
        static List<Words> readings(String text) {
            Copy copy = Copy.of(text);
            List<Words> readings = new ArrayList<>(3);
            readings.add(of(copy, false));
            copy.withLoneSigns().ifPresent(second -> readings.add(of(second, false)));
            if (copy.read().contains(GUN)) {
                readings.add(of(copy, true));
            }
            return readings;
        }

        static Words of(String text) {
            return of(Copy.of(text), false);
        }

        /**
         * Where the words of {@code text} stand: start, end, and 1 for a picture read as one. A picture beside its own
         * word, or beside another one, only repeats it: "súng 🔫 nước", "🔫🔫🔫" and "cây sung 🔫" hold one "súng" each.
         */
        private static List<int[]> tokens(String text, boolean pictures) {
            List<int[]> tokens = new ArrayList<>();
            Matcher m = (pictures ? WORD_OR_GUN : WORD).matcher(text);
            while (m.find()) {
                int[] token = {m.start(), m.end(), text.startsWith(GUN, m.start()) ? 1 : 0};
                int[] before = tokens.isEmpty() ? null : tokens.get(tokens.size() - 1);
                if (before != null && token[2] == 1 && (before[2] == 1 || gun(text, before))) {
                    before[2] = 1;
                } else if (before != null && before[2] == 1 && gun(text, token)) {
                    before[0] = token[0];
                    before[1] = token[1];
                } else {
                    tokens.add(token);
                }
            }
            return tokens;
        }

        /** Whether the word is "súng", or "sung" with its accent left out. */
        private static boolean gun(String text, int[] token) {
            return token[1] - token[0] <= 5 && GUN_WORDS.contains(Copy.lower(text, token[0], token[1]));
        }

        /** @param pictures whether the pictures are read as words too */
        private static Words of(Copy copy, boolean pictures) {
            List<int[]> tokens = tokens(copy.read(), pictures);
            int n = tokens.size();
            List<Word> words = new ArrayList<>(n);
            StringBuilder joined = new StringBuilder();
            int[] joinedAt = new int[n];
            BitSet ends = new BitSet(n);
            BitSet spaces = new BitSet(n);
            BitSet gaps = new BitSet(n);
            BitSet breaks = new BitSet(n);
            BitSet lists = new BitSet(n);
            char[] masks = new char[n];
            BitSet stars = new BitSet(n);
            boolean anyMask = false;
            BitSet capitals = new BitSet(n);
            Map<String, Word> read = new HashMap<>();
            boolean anyMarked = false;
            int latin = 0;
            int marked = 0;
            for (int k = 0; k < n; k++) {
                int from = tokens.get(k)[0];
                int to = tokens.get(k)[1];
                boolean picture = tokens.get(k)[2] == 1;
                Word word = picture ? GUN_WORD : copy.word(from, to, read);
                words.add(word);
                joinedAt[k] = joined.length();
                joined.append(word.exact());
                capitals.set(k, capital(copy.read(), from, to));
                stars.set(k, star(copy.read(), from - 1, -1) != star(copy.read(), to, 1));
                anyMarked |= word.marked() && !picture;
                if (!picture && LATIN_WORD.matcher(word.folded()).matches()) {
                    latin++;
                    marked += word.marked() ? 1 : 0;
                }
                if (k + 1 < n) {
                    int next = tokens.get(k + 1)[0];
                    ends.set(k, sentenceEnds(copy.read(), to, next));
                    boolean blank = true;
                    if (next == to + 1 && MASKS.indexOf(copy.read().charAt(to)) >= 0) {
                        masks[k] = copy.read().charAt(to);
                        anyMask = true;
                    }
                    for (int i = to; i < next; i++) {
                        char c = copy.read().charAt(i);
                        if (Character.isWhitespace(c)) {
                            spaces.set(k);
                            if (lineBreak(c)) {
                                breaks.set(k);
                            }
                        } else {
                            blank = false;
                            if (LIST_SIGNS.indexOf(c) >= 0) {
                                lists.set(k);
                            }
                        }
                    }
                    gaps.set(k, blank);
                }
            }
            endItems(words, breaks, ends);
            return new Words(words, joined.toString(), joinedAt, ends, spaces, gaps, lists, masks, stars,
                    anyMask || !stars.isEmpty(), capitals,
                    anyMarked, marked > 0 && ACCENTED_ONE_IN * marked >= latin,
                    new Places(words));
        }

        /** Lines that begin with the same word are the items of a list, not one wrapped line: "cái cặp⏎cái ô". */
        private static void endItems(List<Word> words, BitSet breaks, BitSet ends) {
            Map<String, Integer> lines = new HashMap<>();
            breaks.stream().forEach(k -> lines.merge(words.get(k + 1).exact(), 1, Integer::sum));
            breaks.stream().filter(k -> lines.get(words.get(k + 1).exact()) > 1).forEach(ends::set);
        }

        /**
         * True when the words {@code [from, to)} only meet across the end of a sentence. Not when they are whole
         * sentences or lines of their own: "VAY" above "NÓNG" is a headline, not two sentences.
         */
        boolean acrossSentences(int from, int to) {
            int end = ends.nextSetBit(from);
            return end >= 0 && end < to - 1 && !(startsSentence(from) && (to == words.size() || ends.get(to - 1)));
        }

        /** The word that holds character {@code at} of {@link #joined}. */
        int wordAt(int at) {
            int k = Arrays.binarySearch(joinedAt, at);
            return k >= 0 ? k : -k - 2;
        }

        boolean startsSentence(int k) {
            return k == 0 || ends.get(k - 1);
        }

        /** One "*" at {@code at}, the edge of a word, with no letter or other "*" on its far side. */
        private static boolean star(String text, int at, int outwards) {
            if (at < 0 || at >= text.length() || text.charAt(at) != '*') {
                return false;
            }
            int far = at + outwards;
            return far < 0 || far >= text.length()
                    || text.charAt(far) != '*' && !Character.isLetterOrDigit(text.charAt(far));
        }

        private static boolean capital(String text, int from, int to) {
            boolean upper = false;
            for (int i = from; i < to; i++) {
                if (Character.isLowerCase(text.charAt(i))) {
                    return false;
                }
                upper |= Character.isUpperCase(text.charAt(i));
            }
            return upper;
        }

        /** Whether a sentence ends in the signs {@code [from, to)} between two words of {@code text}. */
        private static boolean sentenceEnds(String text, int from, int to) {
            boolean sign = false;
            boolean spaced = false;
            boolean dotOnly = true;
            for (int i = from; i < to; i++) {
                char c = text.charAt(i);
                if (lineBreak(c)) {
                    return lineEnds(text, from, i, to);
                }
                if (END_SIGNS.indexOf(c) >= 0) {
                    sign = true;
                    dotOnly &= c == '.';
                } else {
                    spaced |= sign && Character.isWhitespace(c);
                }
            }
            if (!sign) {
                return false;
            }
            int next = text.codePointAt(to);
            if (spaced && (Character.isUpperCase(next) || Character.isDigit(next))) {
                return true;
            }
            int last = from;
            while (last > 0 && isMark(text.codePointBefore(last))) {
                last -= Character.charCount(text.codePointBefore(last));
            }
            return !dotOnly && (unspacedScript(next) || last > 0 && unspacedScript(text.codePointBefore(last)));
        }

        /**
         * Whether the line break at {@code at} ends a sentence. Not when the line is only wrapped ("vay⏎nóng"): one break,
         * no {@code . ! ? … :} before it and a small letter right after it. A capital letter, a digit, a bullet or an empty
         * line starts something new.
         */
        private static boolean lineEnds(String text, int from, int at, int to) {
            for (int i = from; i < at; i++) {
                if (END_SIGNS.indexOf(text.charAt(i)) >= 0 || text.charAt(i) == ':') {
                    return true;
                }
            }
            int start = text.startsWith("\r\n", at) ? at + 2 : at + 1;
            for (int i = start; i < to; i++) {
                if (lineBreak(text.charAt(i)) || !Character.isWhitespace(text.charAt(i))) {
                    return true;
                }
            }
            return !Character.isLowerCase(text.codePointAt(to));
        }

        private static boolean lineBreak(char c) {
            return c >= '\n' && c <= '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
        }
    }

    /**
     * A text as the keyword rules read it, decomposed (letters and their marks apart): {@code read} with look-alike
     * letters, "@" and "$" read as letters, {@code typed} without that, character for character. Compatibility forms are
     * undone in both (fullwidth "ｖａｙ" is no disguise on a Japanese keyboard) and invisible characters removed
     * ({@link #invisible}); {@code hiding} tells before which characters one stood inside a word.
     */
    private record Copy(String typed, String read, BitSet hiding) {

        static Copy of(String text) {
            String decomposed = decomposed(WIDE_END.matcher(text).replaceAll("$0 "));
            StringBuilder typed = new StringBuilder(decomposed.length());
            StringBuilder read = new StringBuilder(decomposed.length());
            BitSet hiding = new BitSet();
            for (int i = 0; i < decomposed.length(); ) {
                int cp = decomposed.codePointAt(i);
                i += Character.charCount(cp);
                if (invisible(cp)) {
                    if (cp != 0x00AD && !drawn(cp, read)) {            // a soft hyphen comes with text copied from a page
                        hiding.set(read.length());
                    }
                    continue;
                }
                cp = BLANK_LETTERS.indexOf(cp) >= 0 ? ' ' : cp;
                typed.appendCodePoint(cp);
                Character latin = cp <= Character.MAX_VALUE ? LOOKALIKES.get((char) cp) : null;
                read.appendCodePoint(latin == null ? cp : latin);
            }
            for (int i = 0; i < read.length(); i++) {
                char c = read.charAt(i);
                if ((c == '@' || c == '$') && (i > 0 && letter(read.charAt(i - 1))
                        || i + 1 < read.length() && letter(read.charAt(i + 1)))) {
                    read.setCharAt(i, c == '@' ? 'a' : 's');           // "v@y"
                }
            }
            return new Copy(typed.toString(), read.toString(), hiding);
        }

        /** Whether a variation selector only says how to draw what stands before it: a keycap "8️⃣" or a kanji. */
        private static boolean drawn(int cp, StringBuilder read) {
            return variationSelector(cp) && !read.isEmpty()
                    && (Character.isDigit(read.charAt(read.length() - 1)) || unspacedScript(read.codePointBefore(read.length())));
        }

        /** This copy with the "@" and "$" that stand alone next to a single letter read as "a" and "s"; empty when none do. */
        Optional<Copy> withLoneSigns() {
            StringBuilder second = null;
            for (int i = 0; i < read.length(); i++) {
                char c = read.charAt(i);
                if ((c == '@' || c == '$') && (singleLetter(i, -1) || singleLetter(i, 1))) {
                    second = second == null ? new StringBuilder(read) : second;
                    second.setCharAt(i, c == '@' ? 'a' : 's');
                }
            }
            return Optional.ofNullable(second).map(s -> new Copy(typed, s.toString(), hiding));
        }

        /** Whether the nearest word before (-1) or after (1) character {@code at} is one letter, or another such sign. */
        private boolean singleLetter(int at, int step) {
            int i = at + step;
            while (inside(i) && !Character.isLetterOrDigit(read.charAt(i)) && !isMark(read.charAt(i))) {
                if (read.charAt(i) == '@' || read.charAt(i) == '$') {
                    return true;
                }
                i += step;
            }
            int letters = 0;
            for (; inside(i) && (Character.isLetterOrDigit(read.charAt(i)) || isMark(read.charAt(i))); i += step) {
                letters += isMark(read.charAt(i)) ? 0 : 1;
                if (letters > 1) {
                    return false;
                }
            }
            return letters == 1;
        }

        private boolean inside(int i) {
            return i >= 0 && i < read.length();
        }

        private static boolean letter(char c) {
            return Character.isLetter(c) || isMark(c);
        }

        /** @param known the words of this text read before, by how they are typed */
        Word word(int from, int to, Map<String, Word> known) {
            int hidden = hiding.nextSetBit(from + 1);
            boolean hides = hidden > 0 && hidden < to;
            String token = typed.substring(from, to);
            String key = token + (hides ? "\u200B" : "") + (read.startsWith(token, from) ? "" : read.substring(from, to));
            Word word = known.get(key);
            if (word == null) {
                String asRead = lower(read, from, to);
                String asTyped = read.startsWith(token, from) ? asRead : lower(typed, from, to);
                word = Word.of(hides ? asTyped + "\u200B" : asTyped, asRead);
                known.put(key, word);
            }
            return word;
        }

        private static String lower(String text, int from, int to) {
            return Normalizer.normalize(text.substring(from, to), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        }
    }

    /**
     * A banned keyword ready for {@link #findKeyword}.
     *
     * @param text       as the Admin wrote it
     * @param run        its words run together as one
     * @param plainRun   {@code run} without accents, digits kept as digits ("188bet")
     * @param wordStarts where its words start in {@code run}, the first left out
     * @param joined     its words as the filter reads them, run together (Japanese and Chinese)
     * @param letters    how many letters it has
     * @param marked     whether it carries accents
     * @param unspaced   whether it is written in a script without spaces
     */
    record Keyword(long id, Level level, String text, List<Word> words, Word run, String plainRun, BitSet wordStarts,
                   String joined, int letters, boolean marked, boolean unspaced) {

        static Optional<Keyword> of(long id, Level level, String keyword) {
            if (keyword == null) {
                return Optional.empty();
            }
            Words read = Words.of(Copy.of(keyword), true);
            List<Word> words = read.words();
            if (words.isEmpty()) {
                return Optional.empty();
            }
            String raw = words.stream().map(Word::raw).collect(Collectors.joining());
            Word run = Word.of(raw, raw);
            BitSet wordStarts = new BitSet();
            int at = 0;
            for (Word word : words) {
                at += word.folded().length();
                wordStarts.set(at);
            }
            wordStarts.clear(at);
            return Optional.of(new Keyword(id, level, keyword, words, run, VietnameseText.foldKeepingKanaMarks(raw),
                    wordStarts, read.joined(), (int) run.folded().codePoints().filter(Character::isLetter).count(),
                    words.stream().anyMatch(Word::marked),
                    read.joined().codePoints().anyMatch(ContentFilter::unspacedScript)));
        }

        /**
         * How the keyword stands in the text, empty when it does not: the way that weighs most for its level (a disguise
         * for a REVIEW keyword, any whole match for a BLOCK one), a match across sentences last.
         */
        Optional<Why> foundIn(Words in, Everyday everyday) {
            EnumSet<Why> ways = EnumSet.noneOf(Why.class);
            if (unspaced) {
                for (int at = in.joined().indexOf(joined); at >= 0; at = in.joined().indexOf(joined, at + 1)) {
                    if (!everyday.coversJoined(at, at + joined.length())) {
                        ways.add(unspacedAt(in, at, at + joined.length()));
                        if (ways.contains(Why.DISGUISED)) {
                            break;
                        }
                    }
                }
            } else {
                for (int start : starts(in)) {
                    if (!everyday.coversWords(start, start + words.size()) && !width(in, start, start + words.size())) {
                        wordsAt(in, start).ifPresent(ways::add);
                        if (ways.contains(Why.DISGUISED)) {
                            break;
                        }
                    }
                }
                if (!ways.contains(Why.DISGUISED) && (level == Level.REVIEW || !ways.contains(Why.WORD))) {
                    for (Word word : in.places().forms) {
                        insideOneWord(word).ifPresent(ways::add);
                    }
                    if (cutUp(in, everyday) || masked(in)) {
                        ways.add(Why.DISGUISED);
                    }
                }
            }
            return Stream.of(Why.DISGUISED, Why.WORD, Why.ACROSS_SENTENCES).filter(ways::contains).findFirst();
        }

        /** The keyword's words found one after another at {@code start}; empty when they mean something else. */
        private Optional<Why> wordsAt(Words in, int start) {
            boolean disguised = false;
            boolean chat = false;
            for (int j = 0; j < words.size(); j++) {
                disguised |= in.words().get(start + j).disguises(words.get(j));
                chat |= !in.words().get(start + j).folded().equals(words.get(j).folded());
            }
            if (disguised) {
                return code(in, start) ? Optional.empty() : Optional.of(Why.DISGUISED);
            }
            if (writtenAsMeant(in, start) || otherAccents(in, start) || chat && foreign(in, start)) {
                return Optional.empty();
            }
            if (in.acrossSentences(start, start + words.size())) {
                return Optional.of(Why.ACROSS_SENTENCES);
            }
            return Optional.of(chat && hidden(in, start) ? Why.DISGUISED : Why.WORD);
        }

        /**
         * Whether a match in chat spelling hides the keyword. Not across a comma ("Nhớ nhàaa, cái giường…"), nor without
         * any accent: "nha caj dat" is chat for "nhà cài đặt" as well, so a person looks at it.
         */
        private boolean hidden(Words in, int start) {
            int last = start + words.size() - 1;
            int comma = in.lists().nextSetBit(start);
            return (comma < 0 || comma >= last)
                    && (!marked || words.size() == 1
                    || in.words().subList(start, last + 1).stream().anyMatch(Word::marked));
        }

        /**
         * True when a word that chat would spell another way is a foreign word instead: "DJ khách mời" is no "đi khách",
         * "nha Kai" no "nhà cái". Only where the keyword word has no accents to show it and another word of the match
         * carries its own does such a word count: "lương kao", "way hũ".
         */
        private boolean foreign(Words in, int start) {
            boolean foreign = false;
            boolean accents = false;
            for (int j = 0; j < words.size(); j++) {
                Word word = in.words().get(start + j);
                accents |= word.marked();
                if (!word.folded().equals(words.get(j).folded()) && word.foreign()
                        && spelled(words.get(j), word).filter(Spelling::respelled).isPresent()) {
                    if (words.get(j).marked()) {
                        return true;
                    }
                    foreign = true;
                }
            }
            return foreign && !accents;
        }

        /**
         * True when a keyword that has no accents meets a text typed with them where only some of its words carry one:
         * "em trai bảo" is no "trai bao". When all do, the Admin may have left them out ("lua dao" for "lừa đảo"), and a
         * word that is no Vietnamese syllable has none to tell apart ("sugar babý").
         */
        private boolean otherAccents(Words in, int start) {
            if (marked || !in.accented()) {
                return false;
            }
            boolean with = false;
            boolean without = false;
            for (int j = 0; j < words.size(); j++) {
                if (SYLLABLE.matcher(words.get(j).folded()).matches()) {
                    with |= in.words().get(start + j).marked();
                    without |= !in.words().get(start + j).marked();
                }
            }
            return with && without;
        }

        /**
         * True when all that is disguised at {@code start} is a code such as "D3" for "đề": "phòng số D3", "lô D3",
         * "phong so d3". Someone hiding a word in a text typed with accents still types "đ" ("số đ3"), and a longer
         * keyword ("chơi lô d3") leaves no doubt.
         */
        private boolean code(Words in, int start) {
            if (words.size() > 2) {
                return false;
            }
            boolean code = false;
            for (int j = 0; j < words.size(); j++) {
                Word word = in.words().get(start + j);
                if (word.disguises(words.get(j))) {
                    if (!words.get(j).exact().startsWith("đ") || !D_CODE.matcher(word.typed()).matches()
                            || !in.accented() && !in.capitals().get(start + j)
                            && !(j > 0 && LETTERED.contains(words.get(j - 1).folded()))) {
                        return false;
                    }
                    code = true;
                }
            }
            return code;
        }

        /** A keyword in Japanese or Chinese found in the joined words {@code [from, to)}. */
        private Why unspacedAt(Words in, int from, int to) {
            int first = in.wordAt(from);
            int last = in.wordAt(to - 1);
            if (first == last) {
                return Why.WORD;
            }
            boolean singles = in.words().subList(first, last + 1).stream().allMatch(Word::single);
            if (!singles && in.acrossSentences(first, last + 1)) {
                return Why.ACROSS_SENTENCES;
            }
            return singles || last - first >= 2 ? Why.DISGUISED : Why.WORD;      // "パ チ ン コ", "カ☆ジ☆ノ"
        }

        /** The keyword written as one word ("vaynong") or, when long enough, inside a longer one. */
        private Optional<Why> insideOneWord(Word word) {
            String own = run.folded();
            if (word.chat() && words.size() > 1 && letters >= CUT_MIN_LETTERS
                    && spelled(run, word).isPresent() && !word.foreign()) {
                return Optional.of(Why.DISGUISED);                                                  // "gaigoj"
            }
            if (words.size() == 1 && !marked && letters >= PLURAL_MIN_LETTERS && word.folded().equals(own + "s")) {
                return Optional.of(word.replaced() ? Why.DISGUISED : Why.WORD);                    // "casinos"
            }
            boolean whole = word.folded().length() == own.length();
            if (word.folded().length() < own.length() || whole && words.size() == 1
                    || !whole && letters < CONTAINS_MIN_LETTERS) {
                return Optional.empty();
            }
            int at = word.folded().indexOf(own);
            if (at < 0 || word.exact().length() == word.folded().length()
                    && !sameAccents(word.exact().substring(at, at + own.length()))) {
                return Optional.empty();
            }
            // "prostitutes" and "pachinkoの" name it openly
            boolean open = words.size() == 1 && !word.replaced() && at == 0
                    && (ENGLISH_ENDING.matcher(word.folded().substring(own.length())).matches()
                    || unspacedScript(word.folded().codePointAt(own.length())));
            return Optional.of(open ? Why.WORD : Why.DISGUISED);
        }

        /**
         * True when the keyword stands in the text with its letters cut apart, evenly ("v.a.y n.ó.n.g", "n h à c á i") or
         * not ("v ay n óng", "va y nó ng"): words of the text that spell it when run together, but not word for word.
         * <p>
         * With its accents right that is no accident. Without them, or for a keyword that has none, the pieces must
         * show it, because ordinary texts hold single letters too ("vitamin C, A do thiếu chất", "nhà B, C", "c o bac
         * hay nam"): all of them single letters, or a cut in two places, or a piece that is neither a word nor chat
         * shorthand ({@link #SHORTHAND}: "vay n ong"); no letter that names something ("vitamin D").
         */
        boolean cutUp(Words in, Everyday everyday) {
            if (letters == 0) {
                return false;
            }
            for (char letter : beginnings()) {
                for (int from = in.places().firstOf(letter); from >= 0; from = in.places().nextOf[from]) {
                    int to = spelledUntil(in.words(), from);
                    if (to - from >= 2 && (signed(in, from, to)
                            || !everyday.coversWords(from, to) && cutUpAt(in, from, to))) {
                        return true;
                    }
                }
            }
            return false;
        }

        /** What the first piece of the keyword can begin with: its letter or digit, or a digit read as that letter. */
        private Set<Character> beginnings() {
            Set<Character> letters = new HashSet<>(List.of(run.folded().charAt(0)));
            letters.add(plainRun.charAt(0));
            for (int i = 0; i < LEET_DIGITS.length(); i++) {
                if (LEET_LETTERS.charAt(i) == run.folded().charAt(0)) {
                    letters.add(LEET_DIGITS.charAt(i));
                }
            }
            return letters;
        }

        /** The end of the words from {@code from} on that spell the keyword when run together; -1 when none do. */
        private int spelledUntil(List<Word> text, int from) {
            int at = 0;
            for (int k = from; k < text.size(); k++) {
                String piece = text.get(k).folded();
                if (at + piece.length() > plainRun.length() || !spells(piece, at)) {
                    return -1;
                }
                at += piece.length();
                if (at == plainRun.length()) {
                    return k + 1;
                }
            }
            return -1;
        }

        private boolean spells(String piece, int at) {
            for (int i = 0; i < piece.length(); i++) {
                char c = piece.charAt(i);
                if (c != run.folded().charAt(at + i) && c != plainRun.charAt(at + i)
                        && !(piece.length() == 1 && letterFor(c) == run.folded().charAt(at))) {
                    return false;
                }
            }
            return !piece.isEmpty();
        }

        /**
         * A keyword of one word without accents whose pieces are all joined by signs: "ca-si-no", "pa.chin.ko",
         * "black-jack". Nobody writes it so by accident, even where each piece is a syllable or a word of its own. With
         * spaces it is left to {@link #cutUpAt}: "ca si no" may be "ca sĩ nó", also in a text half typed with accents.
         */
        private boolean signed(Words in, int from, int to) {
            if (words.size() > 1 || marked || letters < PLURAL_MIN_LETTERS || letters < plainRun.length()) {
                return false;
            }
            int space = in.spaces().nextSetBit(from);
            int end = in.ends().nextSetBit(from);
            return (space < 0 || space >= to - 1) && (end < 0 || end >= to - 1);
        }

        private boolean cutUpAt(Words in, int from, int to) {
            List<Word> pieces = in.words().subList(from, to);
            if (pieces.size() == 2 && halves(pieces.get(0), pieces.get(1))) {
                return brandApart(in, from);
            }
            boolean singles = pieces.stream().allMatch(Word::single);
            boolean cut = false;                        // the pieces are not the keyword's own words
            int letterCuts = 0;                         // cuts between two letters: "f b 88" has one, "fb 88" none
            int lone = 0;                               // pieces that are no word of their own: "v", "ng"
            boolean odd = false;                        // one of them is no chat shorthand either
            boolean crossing = false;                   // a piece ends one word and starts the next: "nhat h o"
            boolean list = false;
            boolean named = false;                      // a capital that names something: "nhà C", "plan B and am"
            boolean capitals = true;
            int at = 0;
            for (int j = 0; j < pieces.size(); j++) {
                Word piece = pieces.get(j);
                int k = from + j;
                if (j > 0) {
                    if (in.ends().get(k - 1) && !(piece.single() && pieces.get(j - 1).single())) {
                        return false;
                    }
                    if (!wordStarts.get(at)) {
                        cut = true;
                        if (Character.isLetter(plainRun.charAt(at - 1)) && Character.isLetter(plainRun.charAt(at))) {
                            letterCuts++;
                        }
                    }
                    list |= in.lists().get(k - 1) && (in.spaces().get(k - 1) || pieces.size() == 1 + words.size());
                }
                int end = at + piece.folded().length();
                int nextWord = wordStarts.nextSetBit(at + 1);
                crossing |= nextWord >= 0 && nextWord < end;
                if (piece.single() && Character.isDigit(piece.folded().charAt(0)) && !singles
                        && Character.isLetter(plainRun.charAt(at))
                        && (j > 0 && in.spaces().get(k - 1) || j + 1 < pieces.size() && in.spaces().get(k))) {
                    return false;                       // "500 đ 1 khách": a number, not the "i" of "đi khách"
                }
                if (piece.noVowel() || piece.single() && Character.isLetter(piece.folded().charAt(0))) {
                    lone++;
                    // "no ng" may be "nợ ng(ười)", nobody shortens a word in "no.ng"
                    odd |= (!SHORTHAND.contains(piece.raw()) || j > 0 && joined(in, k - 1)
                            || j + 1 < pieces.size() && joined(in, k))
                            && !(k > 0 && LETTERED.contains(in.words().get(k - 1).folded()));
                    named |= piece.single() && in.capitals().get(k) && !(j == 0 && in.startsSentence(k));
                }
                capitals &= piece.single() || in.capitals().get(k);
                at = end;
            }
            if (!cut && !crossing) {
                return false;
            }
            String raw = pieces.stream().map(Word::raw).collect(Collectors.joining());
            Word word = Word.of(raw, raw);
            if (word.marked()) {
                if (!marked || !sameAccents(word.exact())) {
                    return false;
                }
                if (word.exact().equals(run.exact())) {
                    return true;
                }
                if (in.accented() && pieces.stream().anyMatch(this::meansItself)) {
                    return false;
                }
            }
            if (list && letters <= CUT_MIN_LETTERS) {
                return false;
            }
            if (singles) {
                return true;
            }
            if (letterCuts == 0 || crossing && letters <= CUT_MIN_LETTERS || named && !capitals && lone == 1) {
                return false;
            }
            if (lone == 0) {
                return words.size() == 1 && !marked && pieces.size() == 2 && letters >= CUT_MIN_LETTERS;    // "ca sino"
            }
            return odd || letterCuts >= 2 || lone >= 2 && letters < plainRun.length();       // "f b 88"
        }

        /** Whether the keyword is a brand of letters and digits cut into these two: "fb" "88", "188" "bet", "8x" "bet". */
        private boolean halves(Word first, Word second) {
            int cut = first.folded().length();
            String name = plainRun.substring(0, cut);
            String rest = plainRun.substring(cut);
            return words.size() == 1 && VietnameseText.foldKeepingKanaMarks(first.raw()).equals(name)
                    && VietnameseText.foldKeepingKanaMarks(second.raw()).equals(rest)
                    && (Character.isDigit(name.charAt(cut - 1)) != Character.isDigit(rest.charAt(0))
                    || hasDigit(name) && rest.length() >= 3 && !hasDigit(rest));
        }

        /**
         * Whether the two halves of the brand at {@code from} are the brand. Joined by a sign ("fb-88") they are, unless
         * they count or number something: "1 m.88", "phòng W-88", "W-88 cm", "SN-W-88-12". With only a space between them
         * just the halves that are nothing else in everyday text: a number of three digits or with a letter in it before a
         * word ("188 bet", "8x bet"; not "12 bet"), and {@link #BRAND_NAMES}.
         */
        private boolean brandApart(Words in, int from) {
            boolean sign = BRAND_SIGNS.indexOf(in.masks()[from]) >= 0 && in.masks()[from] != 0;
            if (!sign && !in.gaps().get(from) || in.ends().get(from)) {
                return false;
            }
            String name = in.words().get(from).folded();
            boolean numberFirst = hasDigit(plainRun.substring(0, name.length()));
            Word before = in.startsSentence(from) ? null : in.words().get(from - 1);
            int last = from + 1;
            Word after = last + 1 == in.words().size() || in.ends().get(last) ? null : in.words().get(last + 1);
            if (before != null && (digits(before) || in.masks()[from - 1] != 0 && hasDigit(before.raw())
                    || !numberFirst && name.length() <= 2 && CODED.contains(before.exact()))
                    || after != null && !numberFirst && (COUNTED.contains(after.exact())
                    || !in.spaces().get(last) && Character.isDigit(after.raw().charAt(0)))) {              // "88,5k"
                return false;
            }
            if (!numberFirst && name.length() == 1 && last + 1 < in.words().size()
                    && SIDE.matcher(in.words().get(last + 1).raw()).matches() || width(in, from, last + 1)) {
                return false;
            }
            if (sign) {
                return true;
            }
            if (numberFirst) {
                String number = plainRun.substring(0, name.length());
                String word = plainRun.substring(name.length());
                return (number.length() >= 3 || !number.chars().allMatch(Character::isDigit))
                        && word.length() >= 3 && !COUNTED.contains(word);
            }
            return BRAND_NAMES.contains(name) && !in.words().get(from).marked();
        }

        /**
         * Whether the brand "w88" found in the words {@code [from, to)} is the width of a thing for sale: right after a word
         * for it ("rộng w88", "Kích thước: W88"), or beside another side with its number ("W88 × D45", "w88 sâu 40",
         * "H170, W88"). Not beside a bare word: "w88 cao cấp".
         */
        private boolean width(Words in, int from, int to) {
            if (letters != 1 || plainRun.length() == 1 || plainRun.charAt(0) != 'w') {
                return false;
            }
            List<Word> text = in.words();
            boolean follows = !in.startsSentence(from);
            if (follows && (WIDTH_WORDS.contains(text.get(from - 1).exact()) || text.get(from - 1).exact().endsWith("幅")
                    || from > 1 && text.get(from - 1).folded().equals("thuoc")
                    && text.get(from - 2).folded().equals("kich"))) {
                return true;
            }
            int next = to < text.size() && text.get(to).raw().equals("x") ? to + 1 : to;
            boolean named = next < text.size() && !in.ends().get(to - 1) && SIDE_WORDS.contains(text.get(next).exact());
            if (side(text, next) || side(text, next + 1) && (named || text.get(next).folded().equals("sau"))
                    || named && size(text, next + 1)) {
                return true;
            }
            int last = from > 0 && text.get(from - 1).raw().equals("x") ? from - 2 : from - 1;
            return side(text, last) || side(text, last - 1) && size(text, last)
                    || follows && size(text, last) && last > 0 && SIDE_WORDS.contains(text.get(last - 1).exact());
        }

        /** Whether a side begins at {@code k}: "D45", or "D" and then "45". */
        private static boolean side(List<Word> text, int k) {
            return k >= 0 && k < text.size() && (SIDE_SIZE.matcher(text.get(k).raw()).matches()
                    || SIDES.contains(text.get(k).raw()) && size(text, k + 1));
        }

        private static boolean size(List<Word> text, int k) {
            return k >= 0 && k < text.size() && SIZE.matcher(text.get(k).raw()).matches();
        }

        private static boolean digits(Word word) {
            return word.raw().chars().allMatch(Character::isDigit);
        }

        private static boolean hasDigit(String text) {
            return text.chars().anyMatch(Character::isDigit);
        }

        /** Whether only a sign joins word {@code k} to the next: "no.ng", but not the initials "c.a". */
        private static boolean joined(Words in, int k) {
            return in.masks()[k] != 0 && !(in.words().get(k).single() && in.words().get(k + 1).single());
        }

        /** A whole keyword word left without its accents that is a word as written: "danh" in "danh bạ c" (đánh bạc). */
        private boolean meansItself(Word piece) {
            return !piece.marked() && !NEEDS_MARKS.matcher(piece.folded()).find()
                    && words.stream().anyMatch(w -> w.marked() && w.folded().equals(piece.folded()));
        }

        /**
         * True when {@code exact}, equal to the keyword run together once accents are removed, carries no other accents
         * than the keyword: each letter has the same or none. A keyword without accents takes any.
         */
        private boolean sameAccents(String exact) {
            return !marked || accentsFit(run, exact);
        }

        /** Whether each letter of {@code exact} has the accents it has in {@code own}, or none. */
        private static boolean accentsFit(Word own, String exact) {
            if (exact.equals(own.exact())) {
                return true;
            }
            if (exact.length() != own.exact().length() || exact.length() != own.folded().length()) {
                return !VietnameseText.hasDiacritics(exact);
            }
            for (int i = 0; i < exact.length(); i++) {
                if (exact.charAt(i) != own.exact().charAt(i) && exact.charAt(i) != own.folded().charAt(i)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * True when the keyword stands in the text with a sign for one of its letters: "vay n*ng", "g*i gọi", "c* bạc",
         * "cờ b.c". At most one sign a word, and enough letters left to tell which word it was.
         */
        private boolean masked(Words in) {
            if (!in.anyMask() || letters <= MASKED_MIN_LETTERS || words.get(0).folded().isEmpty()) {
                return false;
            }
            String first = words.get(0).folded();
            for (int from = in.places().firstOf(first.charAt(0)); from >= 0; from = in.places().nextOf[from]) {
                if (maskedAt(in, from)) {
                    return true;
                }
            }
            if (first.length() > 1 && first.charAt(1) != first.charAt(0)) {                              // "*ay nóng"
                for (int from = in.places().firstOf(first.charAt(1)); from >= 0; from = in.places().nextOf[from]) {
                    if (in.stars().get(from) && maskedAt(in, from)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean maskedAt(Words in, int from) {
            List<Word> text = in.words();
            int k = from;
            int masks = 0;
            boolean initials = false;                   // "B.C" could also be what it says
            boolean accents = false;
            for (Word own : words) {
                if (k >= text.size()) {
                    return false;
                }
                Word word = text.get(k);
                Word next = k + 1 < text.size() ? text.get(k + 1) : null;
                if (same(own, word)) {
                    accents |= word.marked();
                    k++;
                } else if (next != null && in.masks()[k] != 0 && hides(own, word, next)) {
                    initials |= word.single() && next.single() && ".-".indexOf(in.masks()[k]) >= 0;
                    masks++;
                    k += 2;
                } else if (in.stars().get(k) && (hides(own, word, null) || hides(own, null, word))) {
                    masks++;
                    k++;
                } else {
                    return false;
                }
            }
            int needed = masks == 1 && words.size() > 1 ? MASKED_MIN_LETTERS : MASKED_MIN_LETTERS_ALONE;
            return masks > 0 && letters - masks >= needed && (accents || !initials);
        }

        /** Whether {@code own} is {@code before}, one letter and {@code after}; null = nothing on that side. */
        private static boolean hides(Word own, Word before, Word after) {
            int n = own.raw().length();
            if ((before == null ? 0 : before.raw().length()) + 1 + (after == null ? 0 : after.raw().length()) != n
                    || own.folded().length() != n) {
                return false;
            }
            String left = before == null ? "" : leet(before.raw());
            String right = after == null ? "" : leet(after.raw());
            for (int i = 0; i < n; i++) {
                char c = i < left.length() ? left.charAt(i)
                        : i > left.length() ? right.charAt(i - left.length() - 1) : 0;                    // 0 = the sign
                if (c != 0 && c != own.raw().charAt(i) && c != own.folded().charAt(i)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Reads {@code text} as {@code own} the way chat spells Vietnamese, empty when it is another word or the same one:
         * "j" for i or y ("gáj", "vjệc"), "k" for c ("kái", "bạk") and for h after another consonant ("kháck"), "z" for d
         * or v ("zâm", "ziệc") and "dz" for d, "p" for b ("pạc"), "w" for qu ("way"), "q" for g ("qái"), a last "ng" or "nh"
         * without its n ("lươg", "nóq", "nhah"), "j" alone for "gì", and letters repeated beyond what a word can have
         * ("vayy", "gọiii"; not "soo", "cassino"). The accents must be those of {@code own} or left out.
         * <p>
         * Left out because they also spell another word: "k" for a last ch ("đi khák" is "đi khác" as well), "k" for kh, s
         * and x or i and y mixed up.
         */
        static Optional<Spelling> spelled(Word own, Word text) {
            String t = text.folded();
            String k = own.folded();
            if (!text.chat() || t.length() + 2 < k.length() || t.length() != text.exact().length()
                    || t.length() != text.raw().length() || k.length() != own.exact().length()) {
                return Optional.empty();
            }
            if (t.charAt(0) == 'j' && t.chars().allMatch(c -> c == 'j')) {
                return own.exact().equals("gì") ? Optional.of(new Spelling(own.exact(), true)) : Optional.empty();
            }
            StringBuilder read = new StringBuilder(k.length() + 4);
            boolean respelled = false;
            boolean repeated = false;
            int i = 0;
            for (int j = 0; j < k.length(); j++) {
                char want = k.charAt(j);
                char after = j + 1 < k.length() ? k.charAt(j + 1) : 0;
                if (i == t.length()) {
                    return Optional.empty();
                }
                char c = t.charAt(i);
                if (c == want) {
                    char typed = text.exact().charAt(i);
                    if (typed < 0x80) {
                        read.append(typed);
                    } else {
                        read.append(Normalizer.normalize(String.valueOf(typed), Normalizer.Form.NFD));
                    }
                } else {
                    respelled = true;
                    if (want == 'n' && j > 0 && j + 2 == k.length()
                            && (after == 'g' && (c == 'g' || c == 'q') || after == 'h' && c == 'h')) {
                        read.append(want);
                        continue;
                    }
                    if (want == 'q' && c == 'w' && after == 'u') {
                        j++;
                        read.append("qu");
                    } else if (c == 'j' && (want == 'i' || want == 'y') || c == 'q' && want == 'g'
                            || c == 'z' && (own.exact().charAt(j) == 'd' || want == 'v') || c == 'p' && want == 'b'
                            || c == 'k' && (want == 'c' ? after != 'h' : want == 'h' && j > 0
                            && "cntg".indexOf(k.charAt(j - 1)) >= 0)) {
                        read.append(want);
                        addMarks(read, text.exact().charAt(i));
                    } else {
                        return Optional.empty();
                    }
                }
                int first = i++;
                if (want == 'd' && c == 'd' && own.exact().charAt(j) == 'd' && i < t.length() && t.charAt(i) == 'z') {
                    respelled = true;
                    i++;
                }
                if (after != want && c >= 'a' && c <= 'z') {
                    while (i < t.length() && t.charAt(i) == c) {
                        addMarks(read, text.exact().charAt(i++));
                    }
                    int run = i - first + (j > 0 && k.charAt(j - 1) == want ? 1 : 0);                // "betttting"
                    if (i - first > 1) {
                        if (run == 2 && doubled(text, first)) {
                            return Optional.empty();
                        }
                        repeated = true;
                    }
                }
            }
            String exact = placeTones(read.toString());
            boolean fits = exact.equals(own.exact()) || !VietnameseText.hasDiacritics(exact)
                    || text.replaced() && accentsFit(own, exact);
            return i == t.length() && (respelled || repeated) && fits
                    ? Optional.of(new Spelling(exact, respelled)) : Optional.empty();
        }

        /** The accents of {@code letter}, added to the last letter of {@code read} unless it has them. */
        private static void addMarks(StringBuilder read, char letter) {
            String apart = letter < 0x80 ? "" : Normalizer.normalize(String.valueOf(letter), Normalizer.Form.NFD);
            for (int i = 1; i < apart.length(); i++) {
                int last = read.length() - 1;
                while (last > 0 && isMark(read.charAt(last)) && read.charAt(last) != apart.charAt(i)) {
                    last--;
                }
                if (read.charAt(last) != apart.charAt(i)) {
                    read.append(apart.charAt(i));
                }
            }
        }

        /** Whether two equal letters at {@code at} are ordinary spelling: "boong", "soo", and in English "cassino". */
        private static boolean doubled(Word text, int at) {
            char c = text.folded().charAt(at);
            if (c == 'o' || c == 'e') {
                return text.raw().charAt(at) == c;                     // the tone of "lèè" stands on both
            }
            return !text.marked() && (at + 2 < text.folded().length() ? DOUBLED_INSIDE : DOUBLED_AT_END).indexOf(c) >= 0;
        }

        /** Every place in the text where the keyword's words stand one after another, by its first word. */
        List<Integer> starts(Words text) {
            Places places = text.places();
            int n = words.size();
            BitSet[] fits = new BitSet[n];                                      // the forms each word is found in
            for (int j = 0; j < n; j++) {
                fits[j] = new BitSet();
                for (int id : places.reading(words.get(j))) {
                    Word form = places.forms.get(id);
                    if (!form.folded().equals(words.get(j).folded()) || same(words.get(j), form)) {
                        fits[j].set(id);
                    }
                }
                if (fits[j].isEmpty()) {
                    return List.of();
                }
            }
            List<Integer> starts = new ArrayList<>();
            for (int id = fits[0].nextSetBit(0); id >= 0; id = fits[0].nextSetBit(id + 1)) {
                for (int i = places.first[id]; i >= 0 && i + n <= places.form.length; i = places.next[i]) {
                    int j = 1;
                    while (j < n && fits[j].get(places.form[i + j])) {
                        j++;
                    }
                    if (j == n) {
                        starts.add(i);
                    }
                }
            }
            return starts;
        }

        /**
         * True when the keyword's words found at {@code start} of the text are another word written as meant, not
         * the keyword with its accents left out: the text is typed with accents ({@link Words#accented}), exactly one
         * of the words found carries no accents, it stands for an accented keyword word ("sung" for "súng"), and it is a
         * word as written (no ending c, ch, p, t, no iê, yê, uô, ươ: {@link #NEEDS_MARKS}).
         * So "Cây sung nhà mình", "bổ sung", "sung sướng" hold no "súng" or "cây súng". Still found: two or more words
         * without accents in a row ("Nhận vay nong", "chơi co bac"), a word that cannot go without a mark ("cờ bac",
         * "gái điem"), a text typed without accents ("ban cay sung gia re", also with one stray "nhé"), and every
         * disguise ("gái g0i"). The price: a text typed with accents that leaves them out of just one keyword word
         * which is also a word without them ("Bán cây sung", "ra lo đề") passes; reports and Moderators remain. Cần chốt.
         */
        boolean writtenAsMeant(Words in, int start) {
            if (!in.accented()) {
                return false;
            }
            int unaccented = 0;
            boolean readThrough = false;
            for (int j = 0; j < words.size(); j++) {
                Word textWord = in.words().get(start + j);
                if (textWord.marked()) {
                    continue;
                }
                if (++unaccented > 1) {
                    return false;
                }
                if (words.get(j).marked()) {
                    String letters = words.get(j).folded();                 // also those of "looo" and "kaj"
                    if (!LATIN_WORD.matcher(letters).matches() || NEEDS_MARKS.matcher(letters).find()) {
                        return false;
                    }
                    readThrough = true;
                }
            }
            return readThrough;
        }

        /**
         * Same letters once accents are removed, and the accents do not tell them apart: the text word has none, the
         * keyword has none at all, or both carry the same ones. A digit or sign carries no accent, so "đ3" is "đề" and
         * "đ@nh" is "đánh".
         */
        private boolean same(Word keywordWord, Word textWord) {
            return keywordWord.folded().equals(textWord.folded())
                    && (!marked || !textWord.marked() || keywordWord.exact().equals(textWord.exact())
                    || textWord.disguises(keywordWord) && accentsFit(keywordWord, textWord.exact()));
        }
    }

    /** Whether the character belongs to a script written without spaces ({@link #UNSPACED_SCRIPTS}). */
    private static boolean unspacedScript(int cp) {
        return cp >= 0x80 && UNSPACED_SCRIPTS.contains(Character.UnicodeScript.of(cp));
    }

    /**
     * Letters and their marks apart, compatibility forms undone. Keycaps read as what they show: "fb8️⃣8️⃣" is "fb88" and
     * "1️⃣Vay nóng" is "1 Vay nóng", not a word "1Vay".
     */
    private static String decomposed(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD);
        return FRAME_IN_NUMBER.matcher(decomposed).replaceAll("").replace('\u20E3', ' ');
    }

    /**
     * Characters nobody sees: format characters (zero-width space, soft hyphen), the combining grapheme joiner and the
     * variation selectors, which a phone's keyboard puts after many emojis ("❤️" is U+2764 U+FE0F). Java calls the last
     * two marks, so read as text each of them would be a word of its own and part "vay ❤️ nóng".
     */
    private static boolean invisible(int cp) {
        return Character.getType(cp) == Character.FORMAT || cp == 0x034F || variationSelector(cp);
    }

    private static boolean variationSelector(int cp) {
        return cp >= 0xFE00 && cp <= 0xFE0F || cp >= 0xE0100 && cp <= 0xE01EF;
    }

    private static boolean isMark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }

    /**
     * The word with each tone mark at the end of its run of vowels, whichever vowel it was typed on: "túy" and "tuý",
     * "hóa" and "hoá", "khỏe" and "khoẻ" become the same. Only for comparing, never shown.
     */
    static String placeTones(String word) {
        String decomposed = Normalizer.normalize(word, Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(decomposed.length());
        int tone = -1;
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            boolean isTone = TONES.indexOf(c) >= 0;
            if (isTone && c == tone) {
                continue;                                              // "đềề"
            }
            if (tone >= 0 && (isTone || !isMark(c) && VOWELS.indexOf(c) < 0)) {
                b.append((char) tone);
                tone = -1;
            }
            if (isTone) {
                tone = c;
            } else {
                b.append(c);
            }
        }
        if (tone >= 0) {
            b.append((char) tone);
        }
        return Normalizer.normalize(b, Normalizer.Form.NFC);
    }

    /** "v4y" → "vay", "n0ng" → "nong"; a word without letters ("1.000", "2026") or without digits is kept. */
    static String leet(String word) {
        boolean letter = false;
        boolean digit = false;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c >= '0' && c <= '9') {
                digit = true;
            } else if (Character.isLetter(c)) {
                letter = true;
            }
        }
        if (!letter || !digit) {
            return word;
        }
        StringBuilder b = new StringBuilder(word.length());
        for (int i = 0; i < word.length(); i++) {
            b.append(letterFor(word.charAt(i)));
        }
        return b.toString();
    }

    /** The letter a digit stands for in "v4y", any other character as it is. */
    private static char letterFor(char c) {
        int k = LEET_DIGITS.indexOf(c);
        return k >= 0 ? LEET_LETTERS.charAt(k) : c;
    }

    /**
     * The copy of a text that the link and contact checks read: compatibility forms undone (fullwidth "ｖａｙ" → "vay",
     * "①" → "1"), invisible characters removed ({@link #invisible}), and Cyrillic or Greek look-alikes read as Latin
     * letters. Case and Vietnamese accents are kept. The keyword rules read {@link Copy}.
     */
    static String unmask(String text) {
        String decomposed = decomposed(text);
        StringBuilder b = new StringBuilder(decomposed.length());
        decomposed.codePoints().forEach(cp -> {
            if (invisible(cp)) {
                return;
            }
            if (BLANK_LETTERS.indexOf(cp) >= 0) {
                b.append(' ');
                return;
            }
            Character latin = cp <= Character.MAX_VALUE ? LOOKALIKES.get((char) cp) : null;
            if (latin != null) {
                b.append(latin.charValue());
            } else {
                b.appendCodePoint(cp);
            }
        });
        return Normalizer.normalize(b, Normalizer.Form.NFC);
    }

    // ---------------------------------------------------------------- link and contact detection

    /**
     * Links in the text: full addresses ("https://…", "www.…", whatever their letters) and bare "name.ending" with a
     * known ending ({@link #TLDS}, {@link #ANY_CASE_TLDS}) or a shortener's domain, made of plain ASCII labels
     * ({@link #BARE_HOST_LABEL}). Disguised dots before a known ending are read as dots ("abc[.]com", "abc chấm vn",
     * "bit . ly/x"; see {@link #WORD_ENDINGS}). Returns the links as read, so {@link #isShortened} can check them.
     */
    static List<String> links(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String copy = WORDED_DOT.matcher(BRACKETED_DOT.matcher(unmask(text)).replaceAll(".")).replaceAll(".");
        Matcher m = URL_OR_HOST.matcher(copy);
        List<String> found = new ArrayList<>();
        while (m.find()) {
            if (m.group("url") != null) {
                found.add(m.group("url"));
            } else {
                bareHosts(copy, m.start("host"), m.end("host"), found);
            }
        }
        m = NUMERIC_HOST.matcher(copy);
        while (m.find()) {
            if (numericHost(m.group("ip"), m.group("rest"))) {
                found.add(m.group());
            }
        }
        return found;
    }

    /**
     * Whether four numbers with dots are an address: with a port or a path when the first has two digits or more
     * ("10.0.0.1/admin", not chapter "1.2.3.4/5"); alone when the first two have two digits or more and one has three
     * ("192.168.1.5"), and not grouped like a price ("1.250.100.200").
     */
    private static boolean numericHost(String ip, String rest) {
        String[] parts = ip.split("\\.");
        if (!rest.isEmpty()) {
            return parts[0].length() >= 2;
        }
        boolean price = parts[1].length() == 3 && parts[2].length() == 3 && parts[3].length() == 3;
        return !price && parts[0].length() >= 2 && parts[1].length() >= 2
                && Arrays.stream(parts).anyMatch(p -> p.length() == 3);
    }

    /**
     * The bare domains in a run of dotted words. A label with other letters (Vietnamese "nhà", "hỏi") cannot be part of
     * one, so the run is split there: "hỏi.in" has none, "nhà.abc.com" has "abc.com".
     */
    private static void bareHosts(String copy, int start, int end, List<String> found) {
        String[] labels = copy.substring(start, end).split("\\.");
        int from = 0;
        for (int i = 0; i <= labels.length; i++) {
            if (i == labels.length || !BARE_HOST_LABEL.matcher(labels[i]).matches()) {
                boolean runEnd = i == labels.length;
                host(Arrays.copyOfRange(labels, from, i), copy, runEnd ? end : -1).ifPresent(found::add);
                from = i + 1;
            }
        }
    }

    /**
     * The link in dotted ASCII labels ("mercari.jp", "abc.com.Sau" → "abc.com"), with its path when the labels end
     * where {@code end} says (-1: not at the end of the run, so no path).
     */
    private static Optional<String> host(String[] labels, String copy, int end) {
        boolean pathFollows = end >= 0 && end < copy.length() && copy.charAt(end) == '/';
        int last = -1;
        for (int i = 1; i < labels.length; i++) {
            boolean beforePath = pathFollows && i == labels.length - 1;
            if (endsLink(labels[i], beforePath) || beforePath && PATH_TLDS.contains(labels[i])
                    && labels[i - 1].chars().anyMatch(Character::isLetter)) {
                last = i;
            }
        }
        for (int i = 1; i < Math.min(labels.length, SHORTENER_SCAN_LABELS); i++) {
            if (isShortened(String.join(".", Arrays.copyOf(labels, i + 1)))) {
                last = Math.max(last, i);
            }
        }
        if (last < 0) {
            return Optional.empty();
        }
        String link = String.join(".", Arrays.copyOf(labels, last + 1));
        if (!pathFollows && (NAMES_WITH_A_DOT.contains(link.toLowerCase(Locale.ROOT))
                || last == 1 && last == labels.length - 1 && end >= 0 && missingSpace(labels[0], labels[1], copy, end))) {
            return Optional.empty();
        }
        if (last == labels.length - 1 && pathFollows) {
            int stop = end;
            while (stop < copy.length() && !Character.isWhitespace(copy.charAt(stop))) {
                stop++;
            }
            link += copy.substring(end, stop);
        }
        return Optional.of(link);
    }

    /**
     * "Tokyo.co ai biết": a sentence that misses the space after its full stop, not the domain "tokyo.co". The word
     * after the dot is one that starts a sentence ({@link #SENTENCE_STARTS}), another word follows, and before the dot
     * stands a Vietnamese syllable ("lam") or a name in Japanese syllables with its capital ("Tokyo").
     */
    private static boolean missingSpace(String before, String after, String copy, int end) {
        if (!SENTENCE_STARTS.contains(after) || before.length() > NAME_MAX || end + 1 >= copy.length()
                || !Character.isWhitespace(copy.charAt(end)) || !Character.isLetter(copy.charAt(end + 1))) {
            return false;
        }
        String word = before.toLowerCase(Locale.ROOT);
        return SYLLABLE.matcher(word).matches()
                || Character.isUpperCase(before.charAt(0)) && ROMAJI.matcher(word).matches();
    }

    private static boolean endsLink(String label, boolean beforePath) {
        String lower = label.toLowerCase(Locale.ROOT);
        return TLDS.contains(lower) && (ANY_CASE_TLDS.contains(lower) || label.equals(lower) || beforePath);
    }

    /**
     * True when the link leads to a shortener or to a subdomain of one ("www.bit.ly"). The host is read the way a
     * browser reads it, so "https://user@bit.ly:443/x", "https://bit.ly./x" and "BIT.LY/x" are all bit.ly.
     */
    static boolean isShortened(String link) {
        String host = link.toLowerCase(Locale.ROOT).replaceFirst("^[a-z][a-z0-9+.-]*://", "");
        host = host.split("[/?#\\\\]", 2)[0];                      // up to the path, query or fragment
        host = host.substring(host.lastIndexOf('@') + 1);          // without the user info
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);                       // without the port
        }
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);           // "bit.ly." is bit.ly
        }
        for (String domain = host; !domain.isEmpty(); domain = domain.substring(domain.indexOf('.') + 1)) {
            if (NOT_SHORTENED.contains(domain)) {
                return false;
            }
            if (SHORTENERS.contains(domain)) {
                return true;
            }
            if (domain.indexOf('.') < 0) {
                break;
            }
        }
        return false;
    }

    /**
     * Contact details in the text: Vietnamese and Japanese mobile numbers (spaces, dots and dashes between the
     * digits are allowed, "+84 901 234 567", "090-1234-5678") and chat-app ids ({@link #CHAT_ID}). Japanese landlines
     * written with hyphens ("03-3802-3111"), navi-dial and toll-free numbers are not contact details.
     */
    static List<String> contacts(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String copy = unmask(text);
        List<String> found = new ArrayList<>();
        Matcher m = VN_MOBILE.matcher(copy);
        while (m.find()) {
            if (!landlineOrService(m.group("number")) && !codeNumber(copy, m)) {
                found.add(m.group());
            }
        }
        m = JP_MOBILE.matcher(copy);
        while (m.find()) {
            if (!codeNumber(copy, m)) {
                found.add(m.group());
            }
        }
        m = CHAT_ID.matcher(copy);
        while (m.find()) {
            found.add(m.group());
        }
        return found;
    }

    /** The digits stand together right after the label of a code ({@link #CODE_LABEL}). */
    private static boolean codeNumber(String copy, Matcher number) {
        String text = number.group();
        if (!text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return false;
        }
        int from = Math.max(0, number.start() - CODE_LABEL_WINDOW);
        return CODE_LABEL.matcher(VietnameseText.fold(copy.substring(from, number.start()))).find();
    }

    /** A number shaped like a Vietnamese mobile that is a Japanese landline or service number instead. */
    private static boolean landlineOrService(String number) {
        String digits = number.replaceAll("\\D", "");
        if (!digits.startsWith("0")) {
            return false;                       // +84 / 84: a Vietnamese mobile for sure
        }
        return JP_SERVICE_PREFIXES.stream().anyMatch(digits::startsWith) || JP_LANDLINE.matcher(number).matches();
    }

    // ---------------------------------------------------------------- helpers

    private static Map<Character, Character> lookalikes(String... fromAndTo) {
        Map<Character, Character> map = new HashMap<>();
        for (int i = 0; i < fromAndTo.length; i += 2) {
            String from = fromAndTo[i];
            String to = fromAndTo[i + 1];
            if (from.length() != to.length()) {
                throw new IllegalStateException("Look-alike lists differ in length: " + to);
            }
            for (int k = 0; k < from.length(); k++) {
                map.put(from.charAt(k), to.charAt(k));
            }
        }
        return Map.copyOf(map);
    }

    /** "com|net|…", longest first. */
    private static String alternatives(Set<String> endings) {
        return endings.stream().sorted(Comparator.comparingInt(String::length).reversed()
                .thenComparing(Comparator.naturalOrder()))
                .collect(Collectors.joining("|"));
    }
}
