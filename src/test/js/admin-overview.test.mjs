import { test } from "node:test";
import assert from "node:assert/strict";
import * as adminUi from "../../main/resources/static/assets/js/lib/admin-ui.js";

const DATE_ERROR =
    "Khoảng ngày không hợp lệ. Ngày bắt đầu phải trước ngày kết thúc và cả 2 đều không được ở tương lai.";

function validateCustomRange(...args) {
    return typeof adminUi.validateCustomRange === "function"
        ? adminUi.validateCustomRange(...args)
        : "validator missing";
}

test("custom date range accepts one day and an inclusive leap-year span of 366 days", () => {
    assert.equal(validateCustomRange("2024-02-29", "2024-02-29", "2024-02-29"), null);
    assert.equal(validateCustomRange("2024-02-29", "2025-02-28", "2025-02-28"), null);
});

test("custom date range rejects missing or malformed ISO dates", () => {
    assert.equal(validateCustomRange("", "2025-01-01", "2025-01-01"), DATE_ERROR);
    assert.equal(validateCustomRange("2025-02-29", "2025-03-01", "2025-03-01"), DATE_ERROR);
    assert.equal(validateCustomRange("29/02/2024", "2024-03-01", "2024-03-01"), DATE_ERROR);
});

test("custom date range rejects a start date after the end date", () => {
    assert.equal(validateCustomRange("2025-01-02", "2025-01-01", "2025-01-03"), DATE_ERROR);
});

test("custom date range rejects either date in the future", () => {
    assert.equal(validateCustomRange("2025-06-01", "2025-06-02", "2025-05-31"), DATE_ERROR);
    assert.equal(validateCustomRange("2025-05-30", "2025-06-01", "2025-05-31"), DATE_ERROR);
});

test("custom date range rejects more than 366 inclusive days", () => {
    assert.equal(validateCustomRange("2024-02-28", "2025-02-28", "2025-03-01"), DATE_ERROR);
});
