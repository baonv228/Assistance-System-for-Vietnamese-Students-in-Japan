package com.sep490.vsa.feature.assistant;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Which questions get the emergency card, and everyday questions that must not. */
class EmergencyDetectorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Bạn mình bị ngất xỉu ở ga, phải làm sao?",
            "Cần gọi cấp cứu thì gọi số nào?",
            "Có tai nạn giao thông trước nhà",
            "Mình bị chảy máu nhiều quá",
            "Bố mình khó thở và đau ngực",
            "Ăn nấm xong bị ngộ độc",
            "Nhà hàng xóm đang cháy",
            "Có hỏa hoạn ở tầng dưới",
            "Hoả hoạn thì chạy đi đâu?",
            "Động đất mạnh quá, mình nên làm gì?",
            "Có cảnh báo sóng thần",
            "Mình vừa bị cướp túi",
            "Mình bị đánh ở công viên",
            "Mình bị đe dọa qua điện thoại",
            "Mình muốn chết",
            "Em nghĩ đến chuyện tự tử",
            "Cứu với!",
            "cháy",
            "Cháy!!",
            "Cháy rồi",
            "cháy cháy kìa",
            "Làm sao gọi xe cứu thương?",
            "Số khẩn cấp ở Nhật là gì?",
            "Gọi 110 khi nào?",
            "119 là số gì",
            "Ở Nhật gọi 110.",
            "Số 110, 119 khác nhau thế nào?",
            "#7119 là gì?",
            "救急車を呼んでください",
            "火事です",
            "地震が来たら",
            "助けて",
            "CẤP CỨU",
            "cap cuu goi so nao",
            "dong dat thi lam gi",
            "ban minh bi tan cong",
            "minh muon chet",
            // Found missing in the review
            "nhà hàng xóm bốc cháy rồi",
            "bạn mình ngất rồi",
            "Ngất trên tàu thì sao?",
            "bạn mình bị thương nặng",
            "gọi １１９ thế nào",
            "１１９番に電話したい",
            "＃７１１９ là gì?",
            "Bạn mình bị gãy xương khi trượt tuyết",
            "Bạn cùng phòng lên cơn co giật",
            "Ông mình có dấu hiệu đột quỵ",
            "Có người chết đuối ở biển",
            "Em bé bị đuối nước",
            "Bố mình ngừng thở",
            "Bố mình đang không thở được",
            "Ngửi thấy rò rỉ gas trong bếp",
            "Mình bị xe tông khi đi xe đạp",
            "Bạn mình uống thuốc quá liều",
            "火災報知器が鳴っている",
            "nha hang xom boc chay roi",
            "ban minh bi gay xuong",
            "bo minh ngung tho",
            "co nguoi chet duoi",
    })
    void emergenciesAndQuestionsAboutEmergencyNumbersGetTheCard(String question) {
        assertThat(EmergencyDetector.detect(question)).as(question).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Thủ tục đổi thẻ cư trú thế nào?",
            "Lễ hội pháo hoa Nagaoka năm nay",
            "Máy giặt đang chạy thì có mở được không?",
            "Từ từ rồi tính",
            "tu tu roi tinh",
            "Bí danh trên thẻ ngân hàng",
            "bi danh tren the",
            "Chạy bộ ở công viên Ueno",
            "Phí là 1100 yên",
            "Căn hộ 1119 ở Shinjuku",
            "Tiền điện tháng này 11900円",
            "Vé tàu 110円 thôi",
            "Giá 1.110 yên",
            "Bánh mì 110 yên",
            "Gia hạn visa cần chuẩn bị gì?",
            "Mở tài khoản ngân hàng",
            "Cách phân loại rác ở Nhật",
            "chay nha hang ngon",
            "Cuộc thi chạy tiếp sức",
            // "cháy" alone, "ngất" in everyday words, and unaccented forms that are everyday words
            "Rác cháy được bỏ ngày nào?",
            "Rác không cháy được thì sao?",
            "rac chay duoc bo ngay nao",
            "Phòng cháy chữa cháy ở ký túc xá",
            "cháy được",
            "chay",
            "Cháy hàng chưa?",
            "Tiền vé １１０円",
            "Giá １１９０ yên",
            "Say ngất ngây với hoa anh đào",
            "Ngây ngất trước cảnh Kyoto",
            "Tháp Tokyo cao ngất trời",
            "Hoa thơm ngát",
            "Ngắt điện khi chuyển nhà",
            "ngat dien khi chuyen nha",
            "Bài hát bi thương",
            "bai hat bi thuong",
            "Bơi dưới nước ở hồ bơi",
            "boi duoi nuoc",
            "Lễ hội treo cờ",
            "treo co ngay le",
            "ao bi mat mau khi giat",
            "yeu ban hon me",
    })
    void everydayQuestionsDoNot(String question) {
        assertThat(EmergencyDetector.detect(question)).as(question).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void nothingIsNoEmergency(String question) {
        assertThat(EmergencyDetector.detect(question)).isFalse();
    }
}
