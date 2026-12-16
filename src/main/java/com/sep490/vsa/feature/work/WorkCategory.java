package com.sep490.vsa.feature.work;

import java.util.Arrays;
import java.util.Optional;

/**
 * Kind of work place (contract §6, BR-W14). The codes are those of {@code ck_wp_category} (V32). The last five form
 * the group "Có thể là cơ sở bị cấm": venues of 風営法 第2条 where a student may not work at all, not even washing up
 * (REG-IMM-08); choosing one needs the member's confirmation and every shift there is flagged.
 */
public enum WorkCategory {
    KONBINI("Cửa hàng tiện lợi (konbini)", false),
    RESTAURANT("Nhà hàng, quán ăn", false),
    RETAIL("Siêu thị, cửa hàng bán lẻ", false),
    FACTORY("Nhà máy, chế biến thực phẩm", false),
    WAREHOUSE("Kho, phân loại hàng", false),
    HOTEL("Khách sạn", false),
    CLEANING("Vệ sinh, dọn dẹp", false),
    DELIVERY("Giao hàng", false),
    OFFICE("Văn phòng", false),
    TEACHING("Dạy học, gia sư", false),
    INTERPRETING("Phiên dịch, biên dịch", false),
    OTHER("Khác", false),
    HOST_BAR("Quán có tiếp viên, host/hostess, bar tiếp khách", true),
    PACHINKO_MAHJONG("Pachinko, slot, mạt chược", true),
    GAME_ARCADE("Trung tâm trò chơi điện tử (game center)", true),
    NIGHTCLUB("Câu lạc bộ đêm phục vụ rượu sau 0 giờ", true),
    ADULT("Dịch vụ người lớn (風俗)", true);

    /** Name of the prohibited group on the page. */
    public static final String PROHIBITED_GROUP = "Có thể là cơ sở bị cấm";

    private final String label;
    private final boolean prohibited;

    WorkCategory(String label, boolean prohibited) {
        this.label = label;
        this.prohibited = prohibited;
    }

    public String code() {
        return name();
    }

    public String label() {
        return label;
    }

    public boolean prohibited() {
        return prohibited;
    }

    /** The category of a code (exact, upper case), empty for anything else. */
    public static Optional<WorkCategory> of(String code) {
        return Arrays.stream(values()).filter(c -> c.name().equals(code)).findFirst();
    }

    /** The category stored in a row; OTHER for a code this build does not know. */
    public static WorkCategory stored(String code) {
        return of(code).orElse(OTHER);
    }
}
