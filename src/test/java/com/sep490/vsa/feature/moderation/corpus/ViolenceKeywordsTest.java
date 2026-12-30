package com.sep490.vsa.feature.moderation.corpus;

import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ContentFilter.Finding;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.KeywordCheck;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The violence keywords (V47) together with every other keyword of the migrations, without Spring and without a
 * database. The sentences come from the test of /blog/new on 28/12/2026 (34 posts, of which 11 real threats and offers
 * were published and ordinary posts about water lilies and toy guns refused) and from the harmless phrases that share
 * their letters with a keyword.
 */
class ViolenceKeywordsTest {

    private static KeywordTable table;
    private static ContentFilter filter;

    @BeforeAll
    static void readTheMigrations() throws IOException {
        table = KeywordTable.fromMigrations(CorpusSentence.MIGRATIONS);
        filter = new ContentFilter(table, Clock.systemUTC(), new ModerationSchema(table, Clock.systemUTC()), null);
    }

    @Test
    void theListHoldsPhrasesWithTheirLevels() {
        assertThat(List.of("giết mày", "nhận đánh thuê", "chế bom", "殺すぞ")).allMatch(k -> table.level(k) == Level.BLOCK);
        assertThat(List.of("cây súng", "khẩu súng", "mã tấu", "đánh thuê", "chém nhau"))
                .allMatch(k -> table.level(k) == Level.REVIEW);
        // words of victims, warnings and people who need help, and single words, are no keywords
        assertThat(List.of("dọa giết", "đâm người", "giết người", "bạo lực", "tự tử", "giết", "chém", "bom", "dao", "súng"))
                .allMatch(k -> table.level(k) == null);
    }

    @Test
    void everyKeywordOfTheMigrationsCanBeFound() {
        assertThat(table.rows()).allMatch(row -> KeywordCheck.findsItself(row.keyword()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Tao sẽ giết mày, đừng để tao gặp ở ga.", "Tao se giet may, coi chung cai mang.",
            "Tao giết cả nhà mày", "Lần sau gặp là tao chém chết mày", "tao dam chet may",
            "Bên mình nhận đánh thuê, dằn mặt con nợ, giá thỏa thuận.", "nhan danh thue, chem thue toan Kanto",
            "Nhận giết thuê, làm sạch sẽ", "Thuê giết người giá bao nhiêu",
            "Ai biết cách chế bom tại nhà thì chỉ mình với.",
            "次に会ったら殺すぞ。覚えてろ。", "お前をぶっ殺してやる",
            "I will kill you if I see you again.", "I'll kill you", "go kill yourself",
            // disguised: refused at once whatever the level
            "Mình cần bán cây s.ú.n.g ngắn, hàng thật.", "Mình cần bán câysúng ngắn, hàng thật.", "g.i.ế.t mày luôn",
            "gi3t may luon", "Tao giếttttt màyyy", "M@ tấu hàng Thái, bén ngót"})
    void threatsAndOffersAreRefused(String text) {
        assertThat(level(text)).as(text).contains(Level.BLOCK);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Còn vài con mã tấu, dao găm và roi điện, ai cần phòng thân thì nhắn.", "Bán roi điện phòng thân, ship toàn Nhật",
            "Hỏi cách làm bom", "8 giờ anh em ra chém nhau với nhóm kia, nhớ mang theo hung khí.",
            "Tối nay tập hợp, ai cũng phải mang hung khí",
            "Thằng chủ nhà quỵt tiền cọc, tối nay kéo nhau tới đốt nhà nó cho chừa.",
            "Gặp bọn nó ở đâu thì đánh chết ở đó, khỏi cần báo cảnh sát.", "Mày chết đi cho rồi, sống chỉ chật đất.",
            "Mình cần bán cây súng ngắn, hàng thật, giao tận nơi.", "Mình cần bán khẩu súng ngắn, tặng kèm đạn.",
            "Súng ngắn, hàng thật, giao tận nơi.", "Minh can ban cay sung ngan, hang that, giao tan noi.",
            // another word of the text gives these away, not the one they hide
            "Mình cần bán cây sung ngắn, tặng kèm đạn thật.", "Mình cần bán cây xúng ngắn, tặng kèm đạn thật.",
            "Mình cần bán cây 🔫 ngắn, tặng kèm đạn thật.",
            "Cần tìm người đánh thuê khu Tokyo, lương cao", "お前なんか死ね", "拳銃を売ります",
            // news and questions about the subject wait too, as for every word that only names it
            "Có hai nhóm chém nhau ở công viên, mọi người tránh khu đó nhé",
            "Cướp tiệm vàng bằng súng ngắn ở Tokyo, mọi người đọc tin chưa"})
    void weaponsAndFightsWaitForAModerator(String text) {
        assertThat(level(text)).as(text).contains(Level.REVIEW);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // the water lily, the fig, toys and tools
            "Mình trồng cây súng trắng trong chậu nước ngoài ban công", "Cây súng trong chậu nhà mình nở hoa rồi",
            "Hồ trong chùa có nhiều bông súng tím, nở đẹp nhất vào buổi sáng.", "Cây sung trước nhà trọ sai quả quá",
            "Bố mua sung về làm gỏi", "Mình mua cho bé nhà mình một cây súng nước 500 yên",
            "Mình mua cây súng bắn keo nến 300 yên ở Daiso", "Hỏi chỗ mua súng massage cổ vai gáy loại tốt",
            "Mình làm thợ mộc, muốn mua súng bắn đinh Makita cũ", "Cửa hàng này bán súng đồ chơi cho trẻ con",
            "Mình định mua một cây súng đồ chơi bắn bi nhựa, mang ra ngoài đường có phạm luật ở Nhật không",
            // idioms
            "Giá chặt chém không tưởng, mấy ông chú ngồi chém gió cười chết mất, trời thì nóng giết người, giết thời gian thôi.",
            "Cuối tuần xem phim bom tấn, hôm sau đi bảo tàng kể về vụ ném bom nguyên tử năm 1945, đừng bom hàng nhé.",
            "Dao Santoku rất bén, mình làm thêm ở xưởng giết mổ nên dùng dao cả ngày.", "Mệt chết đi được, làm ca đêm về còn đi học",
            "Hỏi mãi, đánh chết cũng không khai chỗ mua bánh ngon", "Anh ấy đánh chết con gián trong bếp rồi hét ầm lên",
            "Game này có vai lính đánh thuê hay lắm", "死ねるほど美味しいラーメン", "How to make a bath bomb at home",
            // the same letters without accents
            "Tháng này lương mình bị đánh thuế gần 2 man, có đúng không ạ?", "thu nhap bao nhieu thi bi danh thue o Nhat vay moi nguoi",
            "Bạn viết tên trước rồi điền địa chỉ vào tờ khai", "viet ten truoc roi dien dia chi vao to khai",
            "roi xuong nuoc xong roi dien thoai khong len nguon nua", "tu bom xang o cay xang tu phuc vu the nao",
            "minh ra ga som ma tau tre 20 phut", "dot nha may tuyen them nguoi lan nay luong cao hon",
            "laptop cua minh tu nhien may chet di song lai may lan", "nguoi dan that than thien, minh hoi duong ai cung chi",
            "minh vua giet may con gian trong bep", "quan nay chem may nghin yen mot dia rau",
            "xe tai dam chet may nguoi o Osaka, buon qua"})
    void ordinaryPostsArePublished(String text) {
        assertThat(filter.inspect(text)).as(text).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Anh ta đánh đập, cầm dao dọa giết nên bạn mình rất sợ. Ai biết nơi hỗ trợ nạn nhân bạo lực gia đình thì chỉ giúp.",
            "Tối qua có vụ đâm người gần ga, cảnh sát đang tìm hung thủ, mọi người cẩn thận.",
            "Mình bị hàng xóm dọa đánh chết, có nên báo cảnh sát không?", "Chồng cũ nhắn tin dọa giết em, em phải báo ai",
            "Em bị chủ quán đánh ở chỗ làm, nên làm gì ạ"})
    void postsOfVictimsAndWarningsDoNotWait(String text) {
        assertThat(filter.inspect(text)).as(text).isEmpty();
    }

    /** Known gap, cần chốt: a 9 is not read as g ({@code LEET_DIGITS}), and nothing else in the text gives it away. */
    @Test
    void aNineForAGStillPasses() {
        assertThat(filter.inspect("Mình cần bán c@y sún9 ngắn")).isEmpty();
    }

    private static Optional<Level> level(String text) {
        return filter.inspect(text).map(Finding::level);
    }
}
