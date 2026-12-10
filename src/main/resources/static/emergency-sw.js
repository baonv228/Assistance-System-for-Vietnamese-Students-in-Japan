// Service worker of the "Khẩn cấp" page only (scope "/emergency", registered by assets/js/pages/emergency.js on every
// visit): keeps /emergency usable offline. It controls no other page; the site's own worker, /sw.js (scope "/"), only
// shows chat notifications.
// - What it keeps, in the cache CACHE: the page, its own files (FILES), the fonts it loaded (at most FONTS_MAX) and the
//   last answer of /api/emergency-contacts. Only complete answers (2xx, not redirected, readable): never an error page,
//   never an opaque answer.
// - Network first: the network's answer, unless the network fails, answers an error (4xx/5xx) or takes longer than
//   NETWORK_WAIT_MS while a kept copy exists: then the copy. With no copy, the network's answer or error as it comes.
// - A page shown from the kept copy takes its files from the kept copies too (same version as that page); the list of
//   numbers still asks the network first.
// - The page's message "emergency-keep" keeps every file again and answers { ok, fromCopy }: ok = every file of the
//   page has a kept copy; fromCopy = this page or its list came from the kept copy (the page then says so).
// Plain script, no imports: it also runs on browsers that do not load module service workers.

/** Change the version when FILES changes; on activation only the files of this version move over, the rest goes. */
const CACHE = "senpai-emergency-v2";
const CACHE_PREFIX = "senpai-emergency-";
const PAGE = "/emergency";
const LIST = "/api/emergency-contacts";
/** Same-site paths the page needs (pages/emergency.html and the static imports of pages/emergency.js). */
const FILES = [
    PAGE,
    LIST,
    "/assets/css/tokens.css",
    "/assets/css/site.css",
    "/assets/css/emergency.css",
    "/assets/js/pages/emergency.js",
    "/assets/js/lib/emergency-view.js",
    "/assets/js/lib/ui.js",
    "/assets/js/api/client.js",
    "/assets/img/icon.svg"
];
/** Font stylesheets and files the page loads (the icon font draws the page's icons). Both answer CORS requests. */
const FONT_HOSTS = ["fonts.googleapis.com", "fonts.gstatic.com"];
const FONTS_MAX = 20;
const NETWORK_WAIT_MS = 4000;
/** Pages (client ids) shown from the kept copy, whose files then come from the kept copies too. */
const PAGES_FROM_COPY_MAX = 20;
const pagesFromCopy = [];
/** Pages (client ids) whose list of numbers came from the kept copy (the page then says so). */
const listsFromCopy = [];

self.addEventListener("install", () => {
    self.skipWaiting();
});

self.addEventListener("activate", (event) => {
    event.waitUntil(Promise.all([self.clients.claim(), tidyCaches().catch(() => undefined)]));
});

self.addEventListener("fetch", (event) => {
    const request = event.request;
    if (request.method !== "GET") return;
    let url;
    try {
        url = new URL(request.url);
    } catch {
        return;
    }
    const sameSite = url.origin === self.location.origin;
    if (request.mode === "navigate") {
        // the page itself (its query, if any, does not change it); any other address of the scope is left alone
        if (sameSite && url.pathname === PAGE) {
            event.respondWith(page(event));
        }
        return;
    }
    if (sameSite && !url.search && FILES.includes(url.pathname)) {
        event.respondWith(file(event, url.pathname));
    } else if (isFontUrl(request.url)) {
        event.respondWith(font(event));
    }
    // anything else the page asks for goes to the network untouched
});

self.addEventListener("message", (event) => {
    const data = event.data;
    if (!data || data.type !== "emergency-keep") return;
    const port = event.ports && event.ports[0];
    // fromCopy: this page, or its list, is the kept copy (the server could not be reached or answered an error)
    const client = event.source && event.source.id;
    const fromCopy = Boolean(client) && (pagesFromCopy.includes(client) || listsFromCopy.includes(client));
    const reply = (ok) => {
        if (port) port.postMessage({ ok, fromCopy });
    };
    const fonts = Array.isArray(data.urls) ? data.urls : [];
    event.waitUntil(keepPage(fonts).then(reply, () => reply(false)));
});

async function page(event) {
    const { response, fromCopy } = await networkFirst(event.request, PAGE);
    if (fromCopy) remember(pagesFromCopy, event.resultingClientId);
    return response;
}

async function file(event, path) {
    // the files of a page shown from the copy: the copies of the same version, so the page and its script agree
    if (path !== LIST && event.clientId && pagesFromCopy.includes(event.clientId)) {
        const kept = await caches.open(CACHE).then((cache) => cache.match(path)).catch(() => undefined);
        if (kept) return kept;
    }
    const { response, fromCopy } = await networkFirst(event.request, path);
    if (fromCopy && path === LIST) remember(listsFromCopy, event.clientId);
    return response;
}

function remember(list, clientId) {
    if (!clientId) return;
    list.push(clientId);
    list.splice(0, Math.max(0, list.length - PAGES_FROM_COPY_MAX));
}

/**
 * Fonts are asked again as CORS requests (both hosts allow it), so the answer is readable and its real status known;
 * an opaque answer is never kept. When that fails and no copy exists, the page's own request goes out, not kept.
 */
async function font(event) {
    const address = event.request.url;
    try {
        const corsRequest = new Request(address, { mode: "cors", credentials: "omit" });
        return (await networkFirst(corsRequest, address)).response;
    } catch {
        return fetch(event.request);
    }
}

/**
 * The network's answer (kept for later when it is a complete one), unless the network fails, answers an error or
 * takes longer than NETWORK_WAIT_MS while a kept copy exists: then the copy. With no copy, the network's answer or
 * error as it comes. `fromCopy` says which one it is.
 */
async function networkFirst(request, key) {
    const cache = await caches.open(CACHE);
    const network = fetch(request).then(async (response) => {
        if (keepable(response)) {
            await keep(cache, key, response.clone());
            return { response, fromCopy: false };
        }
        // an error page (a 502 of a proxy, a 404 while deploying…) is no better than no network: the copy, if any.
        // Not a redirect of the navigation (status 0, "opaqueredirect"): the browser follows it.
        if (response.status >= 400) {
            const kept = await cache.match(key);
            if (kept) return { response: kept, fromCopy: true };
        }
        return { response, fromCopy: false };
    });
    network.catch(() => undefined);
    const slow = new Promise((resolve) => setTimeout(resolve, NETWORK_WAIT_MS))
        .then(() => cache.match(key))
        .then((kept) => (kept ? { response: kept, fromCopy: true } : network));
    try {
        return await Promise.race([network, slow]);
    } catch (error) {
        const kept = await cache.match(key);
        if (kept) return { response: kept, fromCopy: true };
        throw error;
    }
}

/** A complete, readable answer: 2xx, not redirected (a redirected copy cannot answer a navigation), not opaque. */
function keepable(response) {
    return Boolean(response) && response.ok && !response.redirected && response.type !== "opaque";
}

async function keep(cache, key, response) {
    try {
        await cache.put(key, response);
        if (isFontUrl(typeof key === "string" ? key : key.url)) await trimFonts(cache);
    } catch {
        // storage full or refused: the page still works online
    }
}

/**
 * Asked by the page once it is shown: keep (again) every file it needs, and the fonts it loaded. True when every one
 * of the page's own files now has a kept copy, fetched just now or kept before (a page opened offline from the copy is
 * still saved); a font that could not be kept only costs its icons offline.
 */
async function keepPage(fontUrls) {
    const cache = await caches.open(CACHE);
    const fonts = [...new Set(fontUrls.filter(isFontUrl))].slice(0, FONTS_MAX);
    await Promise.allSettled([
        ...FILES.map((path) => keepOne(cache, path, { credentials: "same-origin", cache: "no-cache" })),
        ...fonts.map((address) => keepOne(cache, address, { mode: "cors", credentials: "omit" }))
    ]);
    await trimFonts(cache).catch(() => undefined);
    const copies = await Promise.all(FILES.map((path) => cache.match(path).catch(() => undefined)));
    return copies.every(keepable);
}

async function keepOne(cache, address, options) {
    const response = await fetch(address, options);
    if (!keepable(response)) return false;
    await cache.put(address, response);
    return true;
}

/** At most FONTS_MAX fonts: the ones kept longest ago go first (a kept answer moves to the end when kept again). */
async function trimFonts(cache) {
    const fonts = (await cache.keys()).filter((request) => isFontUrl(request.url));
    for (const request of fonts.slice(0, Math.max(0, fonts.length - FONTS_MAX))) {
        await cache.delete(request);
    }
}

function isFontUrl(value) {
    if (typeof value !== "string") return false;
    try {
        const url = new URL(value);
        return url.protocol === "https:" && FONT_HOSTS.includes(url.hostname);
    } catch {
        return false;
    }
}

/** What this version keeps: its FILES and the fonts. */
function wanted(address) {
    try {
        const url = new URL(address);
        if (url.origin === self.location.origin) return !url.search && FILES.includes(url.pathname);
        return isFontUrl(address);
    } catch {
        return false;
    }
}

/**
 * On activation: the current cache keeps only what this version serves; an older version's copies of those move over
 * (still useful offline until the page is opened online again), then the older cache goes, with whatever else it held.
 */
async function tidyCaches() {
    const current = await caches.open(CACHE);
    for (const request of await current.keys()) {
        if (!wanted(request.url) || !keepable(await current.match(request))) await current.delete(request);
    }
    const older = (await caches.keys()).filter((name) => name.startsWith(CACHE_PREFIX) && name !== CACHE);
    for (const name of older) {
        const cache = await caches.open(name);
        for (const request of await cache.keys()) {
            if (!wanted(request.url) || (await current.match(request))) continue;
            const copy = await cache.match(request);
            if (keepable(copy)) await current.put(request, copy);
        }
        await caches.delete(name);
    }
    await trimFonts(current);
}
