// Run with Node 20+ and Chrome/Edge installed. Uses the real pages with a local, read-only API fixture.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createServer } from "node:http";
import { mkdir, mkdtemp, readFile, rm } from "node:fs/promises";
import { existsSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../main/resources/static");
const target = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target");
const browser = process.env.BROWSER_PATH || [
    "C:/Program Files/Google/Chrome/Application/chrome.exe",
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
    "/usr/bin/google-chrome", "/usr/bin/chromium"
].find(existsSync);
assert(browser, "Set BROWSER_PATH to a Chromium browser");

const events = [
    { id: 1, title: "Chợ phiên", locationName: "Tokyo", costNote: "Miễn phí", canReview: false },
    { id: 2, title: "Lễ hội rất dài với nhiều thông tin và tên tiếng Nhật được hiển thị đầy đủ trong trang chi tiết", locationName: "Địa điểm tổ chức rất dài tại thành phố Tokyo gần nhà ga trung tâm", costNote: "Miễn phí vào cửa", canReview: true },
    { id: 3, title: "Sự kiện thứ ba", locationName: "Osaka", costNote: "Miễn phí", canReview: false }
].map((event) => ({
    ...event, state: "UPCOMING", daysUntil: 7, startDate: "2026-12-10", endDate: "2026-12-10", reviewCount: 0
}));
const overview = {
    period: { from: "2026-11-27", to: "2026-12-03" },
    accounts: { totalAccounts: 32, newAccounts: 6, newAccountDays: 7, totalUsers: 27, totalModerators: 3,
        totalAcademicManagers: 1, totalAdmins: 1, totalLocked: 0 },
    reviewTrend: { days: [], dismissedReports: 0, totalReviews: 0 },
    quotas: [], configuration: [], staff: { moderators: { active: 3, max: 3 }, academicManagers: 1, admins: 1 }
};
const tagRequest = { id: 1, userName: "Lan", tagName: "Du học sinh", tagColor: "#C2456E",
    proofType: "Thẻ sinh viên", submittedAt: "2026-12-01T12:00:00Z", expiresAt: "2026-12-15T12:00:00Z",
    daysLeft: 12, photoUrl: "/assets/img/icon.svg", rejectReasons: ["Ảnh không rõ"] };

let slowSearches = 0;
let logRequests = 0;
const server = createServer(async (request, response) => {
    const url = new URL(request.url, "http://localhost");
    const reply = (data) => {
        response.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
        response.end(JSON.stringify({ success: true, data }));
    };
    if (url.pathname === "/api/auth/me") {
        const referer = request.headers.referer || "";
        return reply(referer.includes("/admin")
            ? { id: 1, role: "ADMIN", displayName: "Quản trị viên", homePath: "/admin" }
            : referer.includes("/moderator")
                ? { id: 2, role: "MODERATOR", roleLabel: "Moderator", displayName: "Moderator", homePath: "/moderator" } : null);
    }
    if (url.pathname === "/api/events") {
        if (url.searchParams.get("q") === "slow") {
            slowSearches++;
            return setTimeout(() => reply([{ ...events[0], title: "STALE_SEARCH" }]), 140);
        }
        return reply(url.searchParams.get("q") ? [] : events);
    }
    if (url.pathname === "/api/admin/dashboard/overview") {
        const period = url.searchParams.get("period");
        if (period === "today") return setTimeout(() => reply({ ...overview, accounts: { ...overview.accounts, totalAccounts: 111 } }), 350);
        if (period === "last30days") return setTimeout(() => reply({ ...overview, accounts: { ...overview.accounts, totalAccounts: 222 } }), 20);
        return reply(overview);
    }
    if (url.pathname === "/api/admin/logs") {
        logRequests++;
        if (logRequests === 1) {
            response.writeHead(500, { "Content-Type": "application/json; charset=utf-8" });
            return response.end(JSON.stringify({ success: false, message: "Không tải được nhật ký" }));
        }
        return reply({ page: 1, total: 1, totalPages: 1, items: [{ id: 4, actorName: "Quản trị viên",
            actorEmail: "admin@example.test", actorRole: "ADMIN", action: "SETTING_UPDATE", targetType: "SETTING",
            description: "Cập nhật cấu hình", createdAt: "2026-12-01T12:00:00Z", oldValue: null, newValue: null }] });
    }
    if (url.pathname === "/api/moderator/tag-requests") return reply({ items: [tagRequest], page: 0, size: 10, total: 1, tags: [] });
    if (url.pathname === "/api/moderator/tag-requests/1") return reply(tagRequest);
    const resource = url.pathname === "/events" ? "pages/events.html"
        : url.pathname === "/admin" ? "pages/admin/index.html"
        : url.pathname === "/admin/activity-log" ? "pages/admin/activity-log.html"
        : url.pathname === "/moderator/tags" ? "pages/moderator/tags.html" : url.pathname.slice(1);
    const file = path.resolve(root, resource);
    if (!file.startsWith(root + path.sep)) { response.writeHead(404).end(); return; }
    try {
        const content = await readFile(file);
        const type = { ".html": "text/html", ".css": "text/css", ".js": "text/javascript", ".svg": "image/svg+xml" }[path.extname(file)] || "application/octet-stream";
        response.writeHead(200, { "Content-Type": `${type}; charset=utf-8` }).end(content);
    } catch {
        response.writeHead(404).end();
    }
});

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
async function until(operation, message) {
    for (let i = 0; i < 100; i++) {
        try { const result = await operation(); if (result) return result; } catch { /* wait for the browser */ }
        await pause(100);
    }
    throw new Error(`Timed out: ${message}`);
}

await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
const port = server.address().port;
await mkdir(target, { recursive: true });
const profile = await mkdtemp(path.join(target, "card-layout-browser-"));
const sandboxFlags = process.env.BROWSER_TEST_NO_SANDBOX === "1" ? ["--in-process-gpu", "--no-sandbox"] : [];
const processBrowser = spawn(browser, ["--headless=new", "--disable-gpu", ...sandboxFlags, "--no-first-run", "--no-default-browser-check",
    "--remote-debugging-port=0", `--user-data-dir=${profile}`, "about:blank"], { stdio: ["ignore", "ignore", "pipe"] });
let browserError = "";
processBrowser.stderr.on("data", (chunk) => { browserError += chunk; });
let socket;
try {
    const debugPort = await until(async () => (await readFile(path.join(profile, "DevToolsActivePort"), "utf8")).split("\n")[0], "browser startup");
    const targetPage = await until(async () => (await (await fetch(`http://127.0.0.1:${debugPort}/json/list`)).json()).find((item) => item.type === "page"), "browser page");
    socket = new WebSocket(targetPage.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => { socket.addEventListener("open", resolve, { once: true }); socket.addEventListener("error", reject, { once: true }); });
    let id = 0;
    const pending = new Map();
    socket.addEventListener("close", () => {
        for (const task of pending.values()) task.reject(new Error(`Browser closed: ${browserError.slice(-1000)}`));
        pending.clear();
    });
    socket.addEventListener("message", ({ data }) => {
        const message = JSON.parse(data);
        if (!message.id) return;
        const task = pending.get(message.id);
        pending.delete(message.id);
        if (message.error) task.reject(new Error(message.error.message)); else task.resolve(message.result);
    });
    const call = (method, params = {}) => new Promise((resolve, reject) => {
        const requestId = ++id;
        pending.set(requestId, { resolve, reject });
        socket.send(JSON.stringify({ id: requestId, method, params }));
    });
    const evaluate = async (expression) => {
        const result = await call("Runtime.evaluate", { expression, returnByValue: true, awaitPromise: true });
        if (result.exceptionDetails) throw new Error(result.exceptionDetails.text);
        return result.result.value;
    };
    const visit = async (url, selector, width) => {
        await call("Emulation.setDeviceMetricsOverride", { width, height: 900, deviceScaleFactor: 1, mobile: false });
        await call("Page.navigate", { url: `http://127.0.0.1:${port}${url}` });
        await until(() => evaluate(`location.pathname === ${JSON.stringify(url)} && !!document.querySelector(${JSON.stringify(selector)})`), url);
        // When external font loading is blocked, use the same space as an icon glyph.
        await evaluate(`(() => { const style = document.createElement('style'); style.textContent = '.ic { font-size: 0 !important; width: 20px; height: 20px; }'; document.head.append(style); })()`);
    };
    await call("Page.enable");
    await call("Runtime.enable");
    await call("Network.enable");
    await call("Network.setBlockedURLs", { urls: ["https://fonts.googleapis.com/*", "https://fonts.gstatic.com/*"] });

    const failures = [];
    await visit("/events", ".festcard:nth-child(3)", 1400);
    const cards = await evaluate(`Array.from(document.querySelectorAll('.festcard'), card => ({
        button: card.querySelector('.actions-row').getBoundingClientRect().bottom,
        rating: card.querySelector('.actions-row').previousElementSibling.getBoundingClientRect().top,
        title: card.querySelector('h3 a').textContent,
        detail: card.querySelector('.actions-row a').getAttribute('href')
    }))`);
    if (Math.max(...cards.map((card) => card.button)) - Math.min(...cards.map((card) => card.button)) > 1)
        failures.push(`event buttons do not align: ${cards.map((card) => card.button).join(", ")}`);
    if (Math.max(...cards.map((card) => card.rating)) - Math.min(...cards.map((card) => card.rating)) > 1)
        failures.push(`event ratings do not align: ${cards.map((card) => card.rating).join(", ")}`);
    assert.equal(cards[1].title, events[1].title);
    assert.equal(cards[1].detail, "/events/2");
    assert.equal(await evaluate(`document.querySelectorAll('.festcard')[1].querySelectorAll('.actions-row a').length`), 2);
    assert.equal(await evaluate(`document.querySelectorAll('.festcard')[1].querySelectorAll('.actions-row a')[1].getAttribute('href')`), "/login?next=%2Fevents%2F2%2Freview");
    assert.equal(await evaluate(`document.querySelectorAll('.festcard')[1].querySelector('h3 a').title`), events[1].title);
    assert(await evaluate(`document.querySelectorAll('.festcard')[1].querySelector('.fest-meta').title.includes('Địa điểm tổ chức rất dài')`));
    assert(await evaluate(`(() => { const title = document.querySelectorAll('.festcard')[1].querySelector('h3 a'); return title.scrollHeight > title.clientHeight; })()`));
    assert(await evaluate(`(() => { const location = document.querySelectorAll('.festcard')[1].querySelector('.fest-meta > span:last-child > span:not(.ic)'); return location.scrollWidth > location.clientWidth && getComputedStyle(location).textOverflow === 'ellipsis'; })()`));

    await evaluate(`(() => { const input = document.querySelector('#q'); input.value = 'slow'; document.querySelector('#search').requestSubmit(); })()`);
    await until(() => slowSearches, "slow search started");
    await evaluate(`(() => { const input = document.querySelector('#q'); input.value = 'new'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await pause(190);
    if (await evaluate(`document.querySelector('#list').textContent.includes('STALE_SEARCH') || new URLSearchParams(location.search).get('q') === 'slow'`))
        failures.push("outdated event search overwrites the current input");
    await until(() => evaluate(`new URLSearchParams(location.search).get('q') === 'new'`), "new event search");
    assert(await evaluate(`document.querySelector('#list').textContent.includes('Không có sự kiện nào khớp')`));

    await visit("/admin", ".admin-stat-card:nth-child(6)", 1860);
    const numbers = await evaluate(`Array.from(document.querySelectorAll('.admin-stat-card .num'), item => item.getBoundingClientRect().top)`);
    if (Math.max(...numbers) - Math.min(...numbers) > 1) failures.push(`admin values do not align: ${numbers.join(", ")}`);
    await evaluate(`document.querySelector('[data-preset="today"]').click()`);
    await evaluate(`document.querySelector('[data-preset="last30days"]').click()`);
    await pause(450);
    if (await evaluate(`document.querySelector('.admin-stat-card .num').textContent`) !== "222")
        failures.push("outdated overview response overwrites the selected period");
    await evaluate(`document.querySelector('[data-preset="today"]').click()`);
    await evaluate(`document.querySelector('[data-preset="custom"]').click()`);
    await evaluate(`document.querySelector('#rangeFrom').value = '2026-11-25'`);
    await pause(450);
    if (!await evaluate(`!document.querySelector('#customRange').hidden && document.querySelector('[data-preset="custom"]').getAttribute('aria-pressed') === 'true' && document.querySelector('#rangeFrom').value === '2026-11-25'`))
        failures.push("custom period input does not remain intact while a previous request finishes");

    await visit("/admin/activity-log", "#logsTableContainer .alert.error", 1400);
    await evaluate(`document.querySelector('#refreshLogsBtn').click()`);
    await until(() => evaluate(`!!document.querySelector('[data-view-diff]')`), "activity log retry");
    await evaluate(`document.querySelector('[data-view-diff]').click()`);
    assert(await evaluate(`document.querySelector('#activeAdminModal').textContent.includes('Cập nhật cấu hình')`));
    await evaluate(`document.querySelector('#logActionFilter').value = 'SETTING_UPDATE'; document.querySelector('#logActionFilter').dispatchEvent(new Event('change', { bubbles: true }));`);
    await until(() => logRequests >= 3, "activity log filter");

    for (const width of [240, 320, 375, 768]) {
        await visit("/events", ".festcard:nth-child(3)", width);
        if (await evaluate(`document.documentElement.scrollWidth > document.documentElement.clientWidth`)) failures.push(`events page overflows at ${width}px`);
        await visit("/admin", ".admin-stat-card:nth-child(6)", width);
        if (await evaluate(`document.documentElement.scrollWidth > document.documentElement.clientWidth`)) failures.push(`admin overview overflows at ${width}px`);
    }
    for (const width of [240, 320]) {
        await visit("/moderator/tags", "#list [data-id]", width);
        await evaluate(`document.querySelector('#list [data-id]').click()`);
        await until(() => evaluate(`!!document.querySelector('.mod-actions')`), "moderator tag actions");
        const overflowing = await evaluate(`Array.from(document.querySelectorAll('body *')).filter(el => el.scrollWidth > el.clientWidth + 1 && getComputedStyle(el).overflowX === 'visible').slice(-12).map(el => [el.tagName, el.className, el.scrollWidth, el.clientWidth])`);
        if (await evaluate(`document.documentElement.scrollWidth > document.documentElement.clientWidth`)) failures.push(`moderator actions overflow at ${width}px: ${JSON.stringify(overflowing)}`);
        assert(await evaluate(`!!document.querySelector('[data-act="approve"]') && !!document.querySelector('[data-act="reject"]')`));
        await evaluate(`document.querySelector('[data-act="reject"]').click()`);
        assert(await evaluate(`!document.querySelector('#act-error').hidden && document.querySelector('#act-error').textContent.includes('Hãy chọn lý do')`));
    }
    if (failures.length) throw new Error(failures.join("\n"));
    console.log("Layout and interactions: alignment, truncation, responsive pages, search, periods, log retry and moderator validation pass.");
} finally {
    socket?.close();
    processBrowser.kill();
    server.close();
    await pause(500);
    await rm(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}
