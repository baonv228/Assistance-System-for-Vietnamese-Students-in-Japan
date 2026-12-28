package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.admin.ActivityLogService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The activity log rows of decisions about held content: HELD_APPROVED and HELD_REFUSED (target BLOG, COMMENT or
 * REVIEW). They name the kind, the title, the author and the keyword, never the text.
 */
@Component
public class HeldLog {

    static final String APPROVED = "HELD_APPROVED";
    static final String REFUSED = "HELD_REFUSED";

    private final ActivityLogService activityLog;

    public HeldLog(ActivityLogService activityLog) {
        this.activityLog = activityLog;
    }

    /**
     * @param moderatorId null = the AI decided
     * @param reason      null = approved
     */
    void record(Long moderatorId, HeldItem item, Hold hold, String reason) {
        boolean approved = reason == null;
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("kind", item.kind());
        value.put("title", item.about());
        value.put("author", item.authorName());
        value.put("keyword", hold.keyword());
        if (!approved) {
            value.put("reason", reason);
        }
        String what = HeldItem.name(item.kind()) + " “" + item.about() + "” của " + item.authorName()
                + " (từ khóa “" + hold.keyword() + "”)";
        String did = moderatorId == null ? (approved ? "AI cho đăng " : "AI từ chối ") : (approved ? "Duyệt " : "Từ chối ");
        String description = did + what + (approved ? "." : ": " + RefusalText.sentence(reason));
        // Codes and targets are written out in each call: admin-log-view.test.mjs reads them here
        switch (item.type()) {
            case HoldGate.BLOG -> activityLog.recordLog(moderatorId, approved ? APPROVED : REFUSED, "BLOG", item.id(),
                    null, value, description);
            case HoldGate.COMMENT -> activityLog.recordLog(moderatorId, approved ? APPROVED : REFUSED, "COMMENT",
                    item.id(), null, value, description);
            default -> activityLog.recordLog(moderatorId, approved ? APPROVED : REFUSED, "REVIEW", item.id(),
                    null, value, description);
        }
    }
}
