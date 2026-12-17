package com.sep490.vsa.feature.work.qa;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** "Xóa tài khoản" (QA, design §12): every work row of the member goes, in every state; nobody else's row moves. */
class QaAccountDeletionFlowTest extends QaSupport {

    private List<Map<String, Object>> everything(long user) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        rows.addAll(jdbc.queryForList("SELECT * FROM work_places WHERE user_id = ? ORDER BY id", user));
        rows.addAll(jdbc.queryForList("SELECT * FROM work_shifts WHERE user_id = ? ORDER BY id", user));
        rows.addAll(jdbc.queryForList("SELECT * FROM work_vacations WHERE user_id = ? ORDER BY id", user));
        return rows;
    }

    @Test
    void deletingTheAccountRemovesEveryWorkRowAndOnlyThose() throws Exception {
        long me = member();
        long other = member();
        long active = place(me, "Lawson");
        long archived = place(me, "Cũ");
        long copySource = saveShiftId(me, active, LocalDateTime.of(2026, 12, 8, 8, 0), LocalDateTime.of(2026, 12, 8, 12, 0), 0);
        saveShift(me, active, LocalDateTime.of(2026, 12, 14, 22, 0), LocalDateTime.of(2026, 12, 15, 6, 0), 60, true,
                "ghi chú");
        long cancelled = saveShiftId(me, archived, LocalDateTime.of(2026, 12, 17, 8, 0),
                LocalDateTime.of(2026, 12, 17, 9, 0), 0);
        assertThat(status(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"))).isEqualTo(200);
        // a copied shift (copied_from_id points at a row of the same member)
        String token = tree(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}"))
                .at("/data/previewToken").asText();
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-14\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[" + copySource + "],\"previewToken\":\"" + token + "\"}"))).isEqualTo(200);
        assertThat(status(putAs(me, BASE + "/places/" + archived + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        vacation(me, "Nghỉ đông", LocalDate.of(2026, 12, 24), LocalDate.of(2027, 1, 7));

        long otherPlace = place(other, "Lawson");
        saveShift(other, otherPlace, LocalDateTime.of(2026, 12, 14, 22, 0), LocalDateTime.of(2026, 12, 15, 6, 0), 60);
        vacation(other, "Nghỉ đông", LocalDate.of(2026, 12, 24), LocalDate.of(2027, 1, 7));
        List<Map<String, Object>> othersBefore = everything(other);

        assertThat(count("work_shifts", me)).isEqualTo(4);
        assertThat(status(deleteAs(me, "/api/me"))).isEqualTo(200);
        assertThat(count("work_shifts", me)).isZero();
        assertThat(count("work_places", me)).isZero();
        assertThat(count("work_vacations", me)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, me)).isEqualTo("DELETED");
        assertThat(everything(other)).isEqualTo(othersBefore);
        // the session is over: the module answers as to a guest
        assertThat(status(getAs(me, BASE + "/overview"))).isEqualTo(401);
    }
}
