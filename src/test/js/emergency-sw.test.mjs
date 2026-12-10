// Tests of the two service workers: static/emergency-sw.js keeps the "Khẩn cấp" page and its files for offline use
// (scope "/emergency", only that page), and static/sw.js (scope "/") only shows the chat push notifications. The
// workers run in a vm with fake caches, clients and fetch.
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const EMERGENCY_SW = readFileSync(new URL("../../main/resources/static/emergency-sw.js", import.meta.url), "utf8");
const SITE_SW = readFileSync(new URL("../../main/resources/static/sw.js", import.meta.url), "utf8");
const ORIGIN = "https://senpaioi.com";
const CACHE = "senpai-emergency-v2";
const LIST = `${ORIGIN}/api/emergency-contacts`;

function response(body, extra = {}) {
    return { body, ok: true, redirected: false, type: "basic", status: 200, clone() { return this; }, ...extra };
}

/** An absolute address, as the Cache API keeps it (a path is read against the worker's own address). */
const absolute = (address) => new URL(address, ORIGIN).href;

/** A worker with fake browser parts; `network` answers fetch(url) (a response, or a thrown error = offline). */
function worker({ source = EMERGENCY_SW, network = (url) => response(`net:${url}`) } = {}) {
    const listeners = {};
    const stores = new Map();
    const fetched = [];
    const shown = [];
    const urlOf = (request) => (typeof request === "string" ? request : request.url);
    const caches = {
        async open(name) {
            if (!stores.has(name)) stores.set(name, new Map());
            const store = stores.get(name);
            return {
                // as the Cache API: a new answer for an address replaces the old one and goes to the end
                async put(request, value) {
                    store.delete(absolute(urlOf(request)));
                    store.set(absolute(urlOf(request)), value);
                },
                async match(request) { return store.get(absolute(urlOf(request))); },
                async keys() { return [...store.keys()].map((url) => ({ url })); },
                async delete(request) { return store.delete(absolute(urlOf(request))); }
            };
        },
        async keys() { return [...stores.keys()]; },
        async delete(name) { return stores.delete(name); }
    };
    class Request {
        constructor(url, init = {}) {
            this.url = url;
            this.mode = init.mode;
            this.credentials = init.credentials;
        }
    }
    const self = {
        location: { origin: ORIGIN },
        addEventListener(type, fn) { listeners[type] = fn; },
        skipWaiting() {},
        clients: {
            async claim() {},
            async matchAll() { return []; },
            async openWindow() {}
        },
        registration: { async showNotification(title, options) { shown.push({ title, options }); } }
    };
    const context = vm.createContext({
        self,
        caches,
        Request,
        URL,
        Promise,
        Set,
        console,
        // the worker waits NETWORK_WAIT_MS (4 s) for a slow network; here 40 ms
        setTimeout: (fn, ms) => setTimeout(fn, ms >= 1000 ? 40 : ms),
        fetch: async (request, options) => {
            const url = urlOf(request);
            const asked = options || { mode: request.mode, credentials: request.credentials };
            fetched.push({ url, options: asked });
            return network(url, asked);
        }
    });
    vm.runInContext(source, context);
    const kept = (address) => stores.get(CACHE)?.get(absolute(address));
    return { listeners, stores, fetched, shown, caches, kept };
}

/** Sends a fetch event; resolves to the response given to respondWith, or undefined when the worker left it alone. */
async function dispatchFetch(sw, { url, method = "GET", mode = "cors", clientId = "", resultingClientId = "" }) {
    let answer;
    let answered = false;
    sw.listeners.fetch({
        request: { url, method, mode },
        clientId,
        resultingClientId,
        respondWith(promise) {
            answered = true;
            answer = promise;
        }
    });
    return answered ? { response: await answer } : undefined;
}

const open = (sw, extra = {}) => dispatchFetch(sw, { url: `${ORIGIN}/emergency`, mode: "navigate", ...extra });

async function settle(listener, event = {}) {
    let done;
    listener({ ...event, waitUntil(promise) { done = promise; } });
    await done;
}

/** The page's message: keep every file and these fonts (sent by the page of client id `client`, if given). */
async function askToKeep(sw, data, client) {
    let reply;
    await settle(sw.listeners.message, {
        data, source: client ? { id: client } : null, ports: [{ postMessage(message) { reply = message; } }]
    });
    // the reply object comes from the worker's realm: compare its content
    return reply && { ...reply };
}

// ---------------------------------------------------------------- the site's worker: push only

test("the site's worker only shows chat notifications: no fetch or message handler any more", () => {
    const sw = worker({ source: SITE_SW });
    for (const type of ["install", "activate", "push", "notificationclick"]) {
        assert.equal(typeof sw.listeners[type], "function", type);
    }
    assert.equal(sw.listeners.fetch, undefined);
    assert.equal(sw.listeners.message, undefined);
});

test("a chat push still shows its notification", async () => {
    const sw = worker({ source: SITE_SW });
    await settle(sw.listeners.push, {
        data: { json: () => ({ title: "Lan", body: "Bạn có tin nhắn mới.", url: "/messages/12", tag: "c12" }) }
    });
    assert.equal(sw.shown.length, 1);
    assert.equal(sw.shown[0].title, "Lan");
    assert.equal(sw.shown[0].options.tag, "c12");
    assert.equal(sw.shown[0].options.data.url, `${ORIGIN}/messages/12`);
});

// ---------------------------------------------------------------- the "Khẩn cấp" worker

test("the emergency worker handles the page's requests and messages, never pushes", () => {
    const sw = worker();
    for (const type of ["install", "activate", "fetch", "message"]) {
        assert.equal(typeof sw.listeners[type], "function", type);
    }
    assert.equal(sw.listeners.push, undefined);
    assert.equal(sw.listeners.notificationclick, undefined);
});

test("opening /emergency goes to the network first and keeps the page", async () => {
    const sw = worker();
    const result = await dispatchFetch(sw, { url: `${ORIGIN}/emergency?from=home`, mode: "navigate" });
    assert.equal(result.response.body, `net:${ORIGIN}/emergency?from=home`);
    assert.equal(sw.kept("/emergency").body, `net:${ORIGIN}/emergency?from=home`);
});

test("other addresses of the scope and other sites are left alone", async () => {
    const sw = worker();
    for (const path of ["/emergency/x", "/emergency-old", "/emergency-sw.js", "/", "/admin/emergency"]) {
        assert.equal(await dispatchFetch(sw, { url: `${ORIGIN}${path}`, mode: "navigate" }), undefined, path);
    }
    assert.equal(await dispatchFetch(sw, { url: "https://evil.example/emergency", mode: "navigate" }), undefined);
    assert.equal(sw.fetched.length, 0);
});

test("offline, /emergency opens from the kept copy", async () => {
    let online = true;
    const sw = worker({
        network: (url) => {
            if (!online) throw new TypeError("Failed to fetch");
            return response(`net:${url}`);
        }
    });
    await open(sw);
    online = false;
    assert.equal((await open(sw)).response.body, `net:${ORIGIN}/emergency`);
});

test("offline without a kept copy, the network's error comes through", async () => {
    const sw = worker({ network: () => { throw new TypeError("Failed to fetch"); } });
    await assert.rejects(open(sw), TypeError);
});

test("a slow network gives the kept copy after the wait", async () => {
    let slow = false;
    const sw = worker({
        network: (url) => (slow
            ? new Promise((resolve) => setTimeout(() => resolve(response(`late:${url}`)), 300))
            : response(`net:${url}`))
    });
    await open(sw);
    slow = true;
    assert.equal((await open(sw)).response.body, `net:${ORIGIN}/emergency`);
});

test("after a good visit, an error answer (502) gives the kept copy, for the page and for the list", async () => {
    let failing = false;
    const sw = worker({
        network: (url) => (failing ? response("Bad gateway", { ok: false, status: 502 }) : response(`net:${url}`))
    });
    await open(sw);
    await dispatchFetch(sw, { url: LIST, clientId: "a" });
    failing = true;
    assert.equal((await open(sw)).response.body, `net:${ORIGIN}/emergency`);
    assert.equal((await dispatchFetch(sw, { url: LIST, clientId: "b" })).response.body, `net:${LIST}`);
    // and the copies stay as they were
    assert.equal(sw.kept("/emergency").body, `net:${ORIGIN}/emergency`);
    assert.equal(sw.kept(LIST).body, `net:${LIST}`);
});

test("an error answer with no kept copy comes through as it is, and is not kept", async () => {
    const sw = worker({ network: () => response("Not found", { ok: false, status: 404 }) });
    assert.equal((await open(sw)).response.status, 404);
    assert.equal((await dispatchFetch(sw, { url: LIST })).response.status, 404);
    assert.equal(sw.kept("/emergency"), undefined);
    assert.equal(sw.kept(LIST), undefined);
});

test("a redirected answer is not kept (a guest sent elsewhere must not become the offline page)", async () => {
    const sw = worker({ network: (url) => response(`net:${url}`, { redirected: true }) });
    await open(sw);
    assert.equal(sw.kept("/emergency"), undefined);
});

test("a redirect of the navigation itself goes to the browser, even with a kept copy", async () => {
    let redirect = false;
    const sw = worker({
        network: (url) => (redirect
            ? response("", { ok: false, status: 0, type: "opaqueredirect" })
            : response(`net:${url}`))
    });
    await open(sw);
    redirect = true;
    assert.equal((await open(sw)).response.type, "opaqueredirect");
});

test("a page shown from the kept copy takes its files from the kept copies, the list from the network", async () => {
    let version = "v1";
    let pageFails = false;
    const sw = worker({
        network: (url) => (pageFails && url.endsWith("/emergency")
            ? response("Bad gateway", { ok: false, status: 502 })
            : response(`${version}:${url}`))
    });
    const script = `${ORIGIN}/assets/js/pages/emergency.js`;
    await open(sw, { resultingClientId: "first" });
    await dispatchFetch(sw, { url: script, clientId: "first" });
    await dispatchFetch(sw, { url: LIST, clientId: "first" });
    // a new version is out, but the page itself cannot be read right now
    version = "v2";
    pageFails = true;
    const page = await open(sw, { resultingClientId: "second" });
    assert.equal(page.response.body, `v1:${ORIGIN}/emergency`);
    assert.equal((await dispatchFetch(sw, { url: script, clientId: "second" })).response.body, `v1:${script}`);
    assert.equal((await dispatchFetch(sw, { url: LIST, clientId: "second" })).response.body, `v2:${LIST}`);
    // a page that came from the network takes the new files
    pageFails = false;
    await open(sw, { resultingClientId: "third" });
    assert.equal((await dispatchFetch(sw, { url: script, clientId: "third" })).response.body, `v2:${script}`);
});

test("other files, queries, other methods and other sites are never touched", async () => {
    const sw = worker();
    for (const url of [`${ORIGIN}/assets/css/blog.css`, `${LIST}?all=1`, `${ORIGIN}/api/me/home`,
        `${ORIGIN}/api/admin/emergency-contacts`, `${ORIGIN}/assets/js/components/site-header.js`,
        "https://unpkg.com/leaflet.js", "http://fonts.googleapis.com/css2?family=x"]) {
        assert.equal(await dispatchFetch(sw, { url, clientId: "em" }), undefined, url);
    }
    assert.equal(await dispatchFetch(sw, { url: LIST, method: "POST", clientId: "em" }), undefined);
    assert.equal(sw.fetched.length, 0);
});

test("fonts are asked again as CORS requests without cookies and kept; an opaque answer never is", async () => {
    const sheet = "https://fonts.googleapis.com/css2?family=Be+Vietnam+Pro";
    const sw = worker();
    const result = await dispatchFetch(sw, { url: sheet, clientId: "em" });
    assert.equal(result.response.body, `net:${sheet}`);
    assert.ok(sw.kept(sheet));
    assert.equal(sw.fetched[0].options.mode, "cors");
    assert.equal(sw.fetched[0].options.credentials, "omit");

    const opaque = worker({ network: (url) => response(`net:${url}`, { ok: false, status: 0, type: "opaque" }) });
    await dispatchFetch(opaque, { url: sheet, clientId: "em" });
    assert.equal(opaque.kept(sheet), undefined);
});

test("when the CORS request fails and nothing is kept, the page's own font request goes out, not kept", async () => {
    const sheet = "https://fonts.googleapis.com/css2?family=x";
    const sw = worker({
        network: (url, options) => {
            if (options.mode === "cors") throw new TypeError("CORS refused");
            return response(`plain:${url}`, { ok: false, status: 0, type: "opaque" });
        }
    });
    const result = await dispatchFetch(sw, { url: sheet, mode: "no-cors", clientId: "em" });
    assert.equal(result.response.body, `plain:${sheet}`);
    assert.equal(sw.kept(sheet), undefined);
});

test("at most 20 fonts are kept: the ones kept longest ago go first", async () => {
    const sw = worker();
    const font = (i) => `https://fonts.gstatic.com/s/x/v1/${i}.woff2`;
    for (let i = 0; i < 25; i++) {
        await dispatchFetch(sw, { url: font(i), clientId: "em" });
    }
    const fonts = [...sw.stores.get(CACHE).keys()].filter((url) => url.includes("fonts.gstatic.com"));
    assert.equal(fonts.length, 20);
    assert.equal(sw.kept(font(4)), undefined);
    assert.ok(sw.kept(font(5)));
    assert.ok(sw.kept(font(24)));
});

test("the page's message keeps every file and the fonts it names, and answers ok", async () => {
    const sw = worker();
    const reply = await askToKeep(sw, {
        type: "emergency-keep",
        urls: ["https://fonts.googleapis.com/css2?family=x", "https://evil.example/a.js", 5]
    });
    assert.deepEqual(reply, { ok: true, fromCopy: false });
    for (const path of ["/emergency", LIST, "/assets/js/pages/emergency.js", "/assets/js/lib/emergency-view.js",
        "/assets/js/lib/ui.js", "/assets/js/api/client.js", "/assets/css/emergency.css", "/assets/css/site.css"]) {
        assert.ok(sw.kept(path), path);
    }
    assert.ok(sw.kept("https://fonts.googleapis.com/css2?family=x"));
    assert.equal(sw.kept("https://evil.example/a.js"), undefined);
    assert.ok(!sw.fetched.some((item) => item.url.includes("evil.example")));
    // same-site files are asked again from the server (no-cache), fonts as CORS requests without cookies
    assert.equal(sw.fetched.find((item) => item.url === "/emergency").options.cache, "no-cache");
    const sheet = sw.fetched.find((item) => item.url.startsWith("https://fonts"));
    assert.equal(sheet.options.mode, "cors");
    assert.equal(sheet.options.credentials, "omit");
});

test("the message keeps no opaque font and no more than 20 fonts", async () => {
    const sw = worker({
        network: (url) => (url.includes("opaque") ? response("x", { ok: false, status: 0, type: "opaque" }) : response(url))
    });
    const urls = ["https://fonts.gstatic.com/opaque.woff2"];
    for (let i = 0; i < 30; i++) urls.push(`https://fonts.gstatic.com/s/x/${i}.woff2`);
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep", urls }), { ok: true, fromCopy: false });
    const fonts = [...sw.stores.get(CACHE).keys()].filter((url) => url.includes("fonts.gstatic.com"));
    assert.ok(fonts.length <= 20);
    assert.equal(sw.kept("https://fonts.gstatic.com/opaque.woff2"), undefined);
});

test("the message answers not ok when a file cannot be kept, and other messages are ignored", async () => {
    const sw = worker({ network: (url) => (url === "/api/emergency-contacts" ? response("x", { ok: false, status: 503 }) : response(url)) });
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep" }), { ok: false, fromCopy: false });
    let called = false;
    sw.listeners.message({ data: { type: "other" }, ports: [], waitUntil() { called = true; } });
    sw.listeners.message({ data: null, ports: [], waitUntil() { called = true; } });
    assert.equal(called, false);
});

test("opened while the server cannot be reached, the page is still saved and hears it is the kept copy", async () => {
    let online = true;
    const sw = worker({
        network: (url) => {
            if (!online) throw new TypeError("Failed to fetch");
            return response(`net:${url}`);
        }
    });
    await open(sw, { resultingClientId: "first" });
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep" }, "first"), { ok: true, fromCopy: false });
    online = false;
    await open(sw, { resultingClientId: "second" });
    await dispatchFetch(sw, { url: LIST, clientId: "second" });
    // nothing could be fetched again, but every file has its copy: still saved
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep" }, "second"), { ok: true, fromCopy: true });
});

test("a page from the network whose list came from the copy (503) hears it is the kept copy", async () => {
    let listFails = false;
    const sw = worker({
        network: (url) => (listFails && url.endsWith("/api/emergency-contacts")
            ? response("Unavailable", { ok: false, status: 503 })
            : response(`net:${url}`))
    });
    await open(sw, { resultingClientId: "first" });
    await askToKeep(sw, { type: "emergency-keep" }, "first");
    listFails = true;
    await open(sw, { resultingClientId: "second" });
    assert.equal((await dispatchFetch(sw, { url: LIST, clientId: "second" })).response.body, "net:/api/emergency-contacts");
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep" }, "second"), { ok: true, fromCopy: true });
    // another page whose list came from the network does not
    listFails = false;
    await open(sw, { resultingClientId: "third" });
    await dispatchFetch(sw, { url: LIST, clientId: "third" });
    assert.deepEqual(await askToKeep(sw, { type: "emergency-keep" }, "third"), { ok: true, fromCopy: false });
});

test("on activation only this version's files move over from an older cache, which then goes", async () => {
    const sw = worker();
    const older = await sw.caches.open("senpai-emergency-v1");
    await older.put("/emergency", response("old page"));
    await older.put("/api/emergency-contacts", response("old list"));
    await older.put("/assets/js/pages/old-emergency.js", response("a file of before"));
    await older.put("https://fonts.googleapis.com/css2?family=x", response("", { ok: false, status: 0, type: "opaque" }));
    await older.put("https://fonts.gstatic.com/s/x/1.woff2", response("font", { type: "cors" }));
    const current = await sw.caches.open(CACHE);
    await current.put("/api/emergency-contacts", response("new list"));
    await current.put("/assets/js/pages/gone.js", response("dropped from FILES"));
    await settle(sw.listeners.activate);
    assert.equal(sw.stores.has("senpai-emergency-v1"), false);
    assert.equal(sw.kept("/emergency").body, "old page");
    assert.equal(sw.kept("/api/emergency-contacts").body, "new list");
    assert.equal(sw.kept("/assets/js/pages/old-emergency.js"), undefined);
    assert.equal(sw.kept("/assets/js/pages/gone.js"), undefined);
    assert.equal(sw.kept("https://fonts.googleapis.com/css2?family=x"), undefined);
    assert.equal(sw.kept("https://fonts.gstatic.com/s/x/1.woff2").body, "font");
    // the site's own caches are not touched
    await sw.caches.open("other-cache");
    await settle(sw.listeners.activate);
    assert.ok(sw.stores.has("other-cache"));
});
