// "Khẩn cấp" (/emergency): what the page draws from GET /api/emergency-contacts, and the Japanese phrases of "Đưa cho
// người xung quanh xem". No DOM access here, so Node tests it (src/test/js/emergency-view.test.mjs). Every value from
// the server goes into HTML through esc().
import { esc, ic } from "./ui.js";

/** What a phone dials: digits, # and *, with an optional + in front (the server's rule, EmergencyService). */
const DIAL = /^\+?[0-9#*]{2,20}$/;

/**
 * The tel: link of a dial string, or null when it is not one. "#" starts the fragment of an address, so "#7119"
 * becomes "tel:%237119" (else the phone would dial nothing).
 */
export function telHref(dial) {
    const value = typeof dial === "string" ? dial.trim() : "";
    if (!DIAL.test(value) || value.length > 20) return null;
    return `tel:${value.replace(/#/g, "%23")}`;
}

/** An http(s) address as given, or null for anything else (javascript:, relative paths, rubbish). */
export function webAddress(url) {
    if (typeof url !== "string") return null;
    try {
        const parsed = new URL(url);
        return parsed.protocol === "https:" || parsed.protocol === "http:" ? parsed.href : null;
    } catch {
        return null;
    }
}

/** The site's name for the link to the source: "pref.aichi.jp" for "https://www.pref.aichi.jp/…". */
export function sourceLabel(url) {
    const address = webAddress(url);
    return address ? new URL(address).hostname.replace(/^www\./, "") : "";
}

/** "2026-12-08" → "08/12/2026"; anything else → "". */
export function dayLabel(isoDate) {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(typeof isoDate === "string" ? isoDate : "");
    return match ? `${match[3]}/${match[2]}/${match[1]}` : "";
}

/** "08/12/2026 14:05" in Japan time, for "Danh sách cập nhật lúc …"; "" when there is no time. */
export function updatedLabel(iso) {
    const time = iso ? new Date(iso) : null;
    if (!time || Number.isNaN(time.getTime())) return "";
    const parts = Object.fromEntries(new Intl.DateTimeFormat("en-GB", {
        timeZone: "Asia/Tokyo", day: "2-digit", month: "2-digit", year: "numeric", hour: "2-digit", minute: "2-digit",
        hourCycle: "h23"
    }).formatToParts(time).map((part) => [part.type, part.value]));
    return `${parts.day}/${parts.month}/${parts.year} ${parts.hour}:${parts.minute}`;
}

/** One number: name, what it is for, languages, hours and area, the source with its date, and the call button. */
export function contactHtml(contact) {
    const tel = telHref(contact.dial);
    const source = webAddress(contact.sourceUrl);
    const checked = dayLabel(contact.verifiedOn);
    const facts = [
        ["translate", "Ngôn ngữ", contact.languages],
        ["schedule", "Giờ", contact.hours],
        ["location_on", "Khu vực", contact.regionNote]
    ].filter(([, , value]) => value)
        .map(([icon, label, value]) => `<li>${ic(icon)}<span><span class="sr-only">${esc(label)}: </span>${esc(value)}</span></li>`)
        .join("");
    const call = tel
        ? `<a class="btn em-dial" href="${esc(tel)}">${ic("call")}<span><span class="sr-only">Gọi ${esc(contact.name)}: </span>${esc(contact.phone)}</span></a>`
        : `<span class="em-dial em-nodial">${esc(contact.phone)}</span>`;
    const sourceLine = source
        ? `Nguồn: <a href="${esc(source)}" target="_blank" rel="noopener">${esc(sourceLabel(source))}</a>`
        : "";
    const checkedLine = checked ? `Kiểm tra ngày ${esc(checked)}` : "";
    return `<li class="em-contact">
        <div class="em-c-body">
            <h3>${esc(contact.name)}</h3>
            ${contact.description ? `<p class="em-c-desc">${esc(contact.description)}</p>` : ""}
            ${facts ? `<ul class="em-facts">${facts}</ul>` : ""}
            ${sourceLine || checkedLine ? `<p class="em-src">${[sourceLine, checkedLine].filter(Boolean).join(" · ")}</p>` : ""}
        </div>
        ${call}
    </li>`;
}

/** Every group of the answer, in the server's order; a group without numbers is left out. */
export function groupsHtml(data) {
    const groups = Array.isArray(data?.groups) ? data.groups : [];
    return groups.filter((group) => Array.isArray(group.contacts) && group.contacts.length)
        .map((group) => `<section class="em-group" aria-labelledby="em-g-${esc(group.category)}">
            <h2 id="em-g-${esc(group.category)}">${esc(group.label)}</h2>
            <ul class="em-contacts">${group.contacts.map(contactHtml).join("")}</ul>
        </section>`).join("");
}

/** A typed address or station, kept to one short line. */
export function cleanLine(text, max = 120) {
    return String(text ?? "").replace(/[\u0000-\u001F\u007F\u200B-\u200F\u2028-\u202E\u2060-\u206F\uFEFF]/g, " ")
        .replace(/\s+/g, " ").trim().slice(0, max);
}

/** "Shinjuku-eki", "新宿駅" or "ga Shinjuku" typed for the station: the name alone, without the word for station. */
export function stationName(text) {
    return cleanLine(text).replace(/^(nhà\s+)?ga\s+/i, "").replace(/([\s\-‐ー]+eki|\s+station|駅)$/i, "").trim();
}

/**
 * The phrases of "Đưa cho người xung quanh xem", in two groups: what to say on the phone (119 / 110) and what to ask
 * the people around. {@code address} and {@code station} fill the two phrases that need them; left empty they show a
 * blank to fill in.
 */
export function phraseGroups(address = "", station = "") {
    const place = cleanLine(address);
    const near = stationName(station);
    return [
        {
            title: "Khi gọi 119 / 110",
            phrases: [
                { ja: "救急です。", romaji: "Kyūkyū desu.", vi: "Tôi cần cấp cứu." },
                { ja: "火事です。", romaji: "Kaji desu.", vi: "Có cháy." },
                { ja: "救急車をお願いします。", romaji: "Kyūkyūsha o onegai shimasu.", vi: "Làm ơn cho xe cấp cứu đến." },
                {
                    ja: `住所は${place || "＿＿＿"}です。`,
                    romaji: `Jūsho wa ${place || "…"} desu.`,
                    vi: place ? `Địa chỉ là ${place}.` : "Địa chỉ là … (nhập địa chỉ ở trên)",
                    key: "address", filled: Boolean(place)
                },
                {
                    ja: `${near || "＿＿＿"}駅の近くです。`,
                    romaji: `${near || "…"} eki no chikaku desu.`,
                    vi: near ? `Gần ga ${near}.` : "Gần ga … (nhập tên ga ở trên)",
                    key: "station", filled: Boolean(near)
                },
                { ja: "日本語が話せません。", romaji: "Nihongo ga hanasemasen.", vi: "Tôi không nói được tiếng Nhật." },
                { ja: "ベトナム語の通訳をお願いします。", romaji: "Betonamugo no tsūyaku o onegai shimasu.", vi: "Làm ơn cho tôi người phiên dịch tiếng Việt." }
            ]
        },
        {
            title: "Nhờ người xung quanh",
            phrases: [
                { ja: "助けてください。", romaji: "Tasukete kudasai.", vi: "Làm ơn giúp tôi." },
                { ja: "119番に電話してください。", romaji: "Hyaku-jū-kyū ban ni denwa shite kudasai.", vi: "Làm ơn gọi 119 (cứu hỏa, cấp cứu) giúp tôi." },
                { ja: "110番に電話してください。", romaji: "Hyaku-tō ban ni denwa shite kudasai.", vi: "Làm ơn gọi 110 (cảnh sát) giúp tôi." },
                { ja: "日本語が話せません。", romaji: "Nihongo ga hanasemasen.", vi: "Tôi không nói được tiếng Nhật." }
            ]
        }
    ];
}

/** One phrase as a big card (a button: pressed, it fills the screen alone). */
export function phraseHtml(phrase, index) {
    return `<li><button type="button" class="em-phrase${phrase.filled === false ? " blank" : ""}" data-phrase="${index}"
            ${phrase.key ? `data-key="${esc(phrase.key)}"` : ""}>
        <span class="em-ja" lang="ja">${esc(phrase.ja)}</span>
        <span class="em-romaji">${esc(phrase.romaji)}</span>
        <span class="em-vi">${esc(phrase.vi)}</span>
    </button></li>`;
}

/** Both groups of phrases; indexes run across the groups (data-phrase). */
export function phrasesHtml(groups) {
    let index = 0;
    return groups.map((group) => `<section class="em-pgroup"><h3>${esc(group.title)}</h3>
        <ul class="em-phrases">${group.phrases.map((phrase) => phraseHtml(phrase, index++)).join("")}</ul></section>`).join("");
}

/** The links to Cẩm nang searches (never a guide id: ids differ between databases). */
export const GUIDE_SEARCHES = [
    ["local_police", "Gọi cảnh sát và cấp cứu", "cấp cứu"],
    ["earthquake", "Khi có động đất", "động đất"],
    ["badge", "Khi mất hộ chiếu", "mất hộ chiếu"]
];

export const guideSearchUrl = (q) => `/guides?${new URLSearchParams({ q })}`;
