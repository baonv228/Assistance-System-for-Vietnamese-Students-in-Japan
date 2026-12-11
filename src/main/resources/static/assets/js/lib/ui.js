// Small DOM helpers shared by the app pages.

const ESCAPES = { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };

/** Escapes text before putting it into innerHTML. Always use it for data from the API. */
export const esc = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ESCAPES[c]);

/** Material Symbols icon. Escaped: some icon names come from the database (category icons). */
export const ic = (name, extra = "") => `<span class="ic ${esc(extra)}" aria-hidden="true">${esc(name)}</span>`;

export const stars = (n) => "★".repeat(n) + "☆".repeat(Math.max(0, 5 - n));

/**
 * A button group (`.seg`) that scrolls sideways on a phone: brings its pressed button into view inside the group, so
 * "Đánh giá cao" chosen from the address is not hidden past the edge. The page itself never scrolls.
 */
export function showPressed(group) {
    const on = group.querySelector('[aria-pressed="true"]');
    if (!on || group.scrollWidth <= group.clientWidth) return;
    const box = group.getBoundingClientRect();
    const button = on.getBoundingClientRect();
    if (button.right > box.right) group.scrollLeft += button.right - box.right + 4;
    else if (button.left < box.left) group.scrollLeft -= box.left - button.left + 4;
}

export const LOGO_SVG = `<svg viewBox="0 0 40 40" aria-hidden="true"><g fill="#C2456E"><circle cx="20" cy="9" r="7"/><circle cx="30.5" cy="16.6" r="7"/><circle cx="26.5" cy="29" r="7"/><circle cx="13.5" cy="29" r="7"/><circle cx="9.5" cy="16.6" r="7"/></g><circle cx="20" cy="20" r="4.5" fill="#E8A33C"/></svg>`;

export const STAGES = { PRE: "Sắp sang Nhật", ARR: "Mới đến", LEAVE: "Sắp về nước", HOME: "Đã về nước" };

/** Area display names (V10): "Arakawa-ku, Tokyo · 東京都荒川区" → "Arakawa-ku, Tokyo". */
export const areaRoman = (name) => (name || "").split(" · ")[0].trim();

/** "Arakawa-ku, Tokyo · 東京都荒川区" → "Arakawa-ku"; "Kita-ku, Osaka-shi, Osaka · …" → "Kita-ku, Osaka-shi". */
export const areaShort = (name) => {
    const roman = areaRoman(name);
    return roman.includes(",") ? roman.slice(0, roman.lastIndexOf(",")).trim() : roman;
};

/** "Arakawa-ku, Tokyo · 東京都荒川区" → "Tokyo". */
export const prefectureShort = (name) => {
    const roman = areaRoman(name);
    return roman.slice(roman.lastIndexOf(",") + 1).trim();
};

/**
 * The sign-in page, which sends a member back to this page afterwards ("/login?next=%2Fqa%2F7"; login.js only follows
 * a path of this site). `path` is another page of this site to go to instead, e.g. "Viết bài" → "/blog/new".
 */
export const loginUrl = (path = location.pathname + location.search) => `/login?${new URLSearchParams({ next: path })}`;

const OSM_TYPES = { N: "node", W: "way", R: "relation" };

/**
 * A linked place on openstreetmap.org: the OSM object itself when ASVSJ has its osmId ("N772389775"), else a marker at
 * its position, else a search by name (Google places saved without a position).
 */
export function osmUrl(place) {
    const m = /^([NWR])(\d+)$/.exec(place.osmId || "");
    if (m) return `https://www.openstreetmap.org/${OSM_TYPES[m[1]]}/${m[2]}`;
    if (place.lat != null && place.lng != null) {
        return `https://www.openstreetmap.org/?mlat=${place.lat}&mlon=${place.lng}#map=18/${place.lat}/${place.lng}`;
    }
    return `https://www.openstreetmap.org/search?${new URLSearchParams({ query: place.name })}`;
}

/**
 * Directions to a place in Google Maps (a plain Maps URL: no key, no Maps Platform call). On phones it opens the Google
 * Maps app when installed, else the website. Uses the position, else the name and address.
 */
export function googleDirectionsUrl(place) {
    const destination =
        place.lat != null && place.lng != null
            ? `${place.lat},${place.lng}`
            : [place.name, place.address].filter(Boolean).join(", ");
    return `https://www.google.com/maps/dir/?${new URLSearchParams({ api: "1", destination })}`;
}

/** Place chip linking to openstreetmap.org (new tab). */
export const placeChip = (place) => `<a class="place" href="${esc(osmUrl(place))}" target="_blank" rel="noopener"
    title="Xem ${esc(place.name)} trên OpenStreetMap">${ic("location_on")}${esc(place.name)}</a>`;

/** Tag chips coloured with the tag's own colour. */
export const tagChips = (tags = []) =>
    tags.map((t) => `<span class="badge tag" style="color:${esc(t.color)}">${esc(t.name)}</span>`).join(" ");

/** "Còn 3 ngày", "Đang diễn ra"… */
export function eventWhen(event) {
    if (event.daysUntil === 0) {
        return "Đang diễn ra";
    }
    return `Còn ${event.daysUntil} ngày`;
}

/** "2026-10-03" → "03/10/2026". */
export const dmy = (isoDate) => isoDate.split("-").reverse().join("/");

/** "03/10/2026 – 05/10/2026", or one date for a one-day event. */
export const eventRange = (event) =>
    event.startDate === event.endDate ? dmy(event.startDate) : `${dmy(event.startDate)} – ${dmy(event.endDate)}`;

/** Label of an event card from the API (state NOW | UPCOMING | PAST): "Đang diễn ra", "Còn 12 ngày", "Đã qua". */
export function eventStateLabel(event) {
    if (event.state === "NOW") return "Đang diễn ra";
    if (event.state === "PAST") return "Đã qua";
    return `Còn ${event.daysUntil} ngày`;
}

/** Badge class for that label: green while happening, lantern-yellow before, plain after. */
export const eventStateClass = (event) => ({ NOW: "ok", UPCOMING: "lan" })[event.state] || "";

export function formatDay(isoDate) {
    const [, m, d] = isoDate.split("-");
    return { day: Number(d), month: `Th${Number(m)}` };
}

/** "Vừa xong", "5 phút trước", "3 ngày trước", then dd/mm/yyyy after 30 days. */
export function timeAgo(iso) {
    const then = new Date(iso);
    const seconds = Math.max(0, (Date.now() - then.getTime()) / 1000);
    if (seconds < 60) return "Vừa xong";
    if (seconds < 3600) return `${Math.floor(seconds / 60)} phút trước`;
    if (seconds < 86400) return `${Math.floor(seconds / 3600)} giờ trước`;
    if (seconds < 30 * 86400) return `${Math.floor(seconds / 86400)} ngày trước`;
    return then.toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" });
}

export const fullDate = (iso) => new Date(iso).toLocaleString("vi-VN", { dateStyle: "medium", timeStyle: "short" });

/** Round avatar: the user's picture, or the first letter of their given name (the last word). */
export function avatar(user) {
    if (user.avatarUrl) {
        return `<img class="avatar" src="${esc(user.avatarUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer">`;
    }
    const initial = (user.displayName || "?").trim().split(/\s+/).pop().charAt(0).toUpperCase();
    return `<span class="avatar" aria-hidden="true">${esc(initial)}</span>`;
}
