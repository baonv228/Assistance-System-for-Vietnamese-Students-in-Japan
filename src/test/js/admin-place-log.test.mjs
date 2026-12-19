// Block K5 (independent tester): the Admin log shows the place events members and Moderators now write to
// activity_logs, and filters them by the role of who did it.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { actionLabel, actionBadgeClass } from "../../main/resources/static/assets/js/lib/admin-ui.js";
import { adminClient } from "../../main/resources/static/assets/js/api/admin-client.js";

// PlaceModerationRepository.HISTORY_WORDS keys + the "Vẫn mở cửa" row, which has no history line
const PLACE_CODES = ["PIN_CREATED", "PLACE_CREATED", "PIN_APPROVED", "PIN_REJECTED", "PIN_MERGED", "PLACE_MERGED",
    "PLACE_UPDATED", "PLACE_REMOVED", "PLACE_RESTORED", "PLACE_CLOSED", "PLACE_REOPENED", "PLACE_REPORTS_RESOLVED",
    "PLACE_REPORTS_DISMISSED", "PLACE_DUPLICATE_DISMISSED", "CLOSED_REPORTS_DISMISSED"];

// ActivityLogService.getLogs: "" = everyone, STAFF, then ROLE_FILTERS
const SERVER_ROLES = ["", "STAFF", "ADMIN", "MODERATOR", "ACADEMIC_MANAGER", "USER"];

const pageText = readFileSync(new URL("../../main/resources/static/assets/js/pages/adminLogs.js", import.meta.url), "utf8");

test("every place event code has a Vietnamese label and a badge", () => {
    for (const code of PLACE_CODES) {
        assert.notEqual(actionLabel(code), code, code);
        assert.ok(actionLabel(code).trim().length > 0, code);
        assert.ok(actionBadgeClass(code).length > 0, code);
    }
    assert.equal(new Set(PLACE_CODES.map(actionLabel)).size, PLACE_CODES.length, "labels tell the codes apart");
});

test("getLogs sends the role only when one is chosen", async () => {
    const asked = [];
    const realFetch = globalThis.fetch;
    globalThis.fetch = async (url) => {
        asked.push(String(url));
        return new Response(JSON.stringify({ success: true, data: { items: [], total: 0 } }),
            { status: 200, headers: { "Content-Type": "application/json" } });
    };
    try {
        await adminClient.getLogs({ page: 2, size: 50, action: "PIN_CREATED", role: "STAFF" });
        await adminClient.getLogs({ action: "PLACE_UPDATED" });
        await adminClient.getLogs({ role: "USER" });
    } finally {
        globalThis.fetch = realFetch;
    }
    const params = asked.map((u) => Object.fromEntries(new URL(u, "http://x").searchParams));
    assert.deepEqual(params[0], { page: "2", size: "50", action: "PIN_CREATED", role: "STAFF" });
    assert.deepEqual(params[1], { page: "1", size: "20", action: "PLACE_UPDATED" });
    assert.deepEqual(params[2], { page: "1", size: "20", role: "USER" });
    assert.ok(asked.every((u) => u.startsWith("/api/admin/logs?")));
});

test("the role filter offers exactly the roles the server filters by", () => {
    const select = pageText.match(/<select id="logRoleFilter"[\s\S]*?<\/select>/);
    assert.ok(select, "the page has the role filter");
    const values = [...select[0].matchAll(/<option value="([^"]*)"/g)].map((m) => m[1]);
    assert.deepEqual(values, SERVER_ROLES);
});

test("the action filter lists every place event code", () => {
    const select = pageText.match(/<select id="logActionFilter"[\s\S]*?<\/select>/);
    assert.ok(select, "the page has the action filter");
    const values = new Set([...select[0].matchAll(/<option value="([^"]*)"/g)].map((m) => m[1]));
    for (const code of PLACE_CODES) {
        assert.ok(values.has(code), code);
    }
});
