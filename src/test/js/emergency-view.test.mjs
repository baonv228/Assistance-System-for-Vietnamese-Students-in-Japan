// Tests of what the "Khẩn cấp" page draws (assets/js/lib/emergency-view.js): call links, sources, dates, the groups of
// numbers and the Japanese phrases of "Đưa cho người xung quanh xem".
// Run: node --test src/test/js/

import { test } from "node:test";
import assert from "node:assert/strict";

const view = await import("../../main/resources/static/assets/js/lib/emergency-view.js");
const {
    telHref, webAddress, sourceLabel, dayLabel, updatedLabel, contactHtml, groupsHtml, cleanLine, stationName,
    phraseGroups, phrasesHtml, GUIDE_SEARCHES, guideSearchUrl
} = view;

const BS = String.fromCharCode(92);
const ZWSP = String.fromCharCode(0x200B);
const RLO = String.fromCharCode(0x202E);
const BOM = String.fromCharCode(0xFEFF);

const contact = (extra = {}) => ({
    id: 1,
    name: "Tổng Lãnh sự quán Việt Nam tại Osaka",
    phone: "072-221-6666",
    dial: "0722216666",
    description: "Tổng đài của Tổng Lãnh sự quán.",
    languages: "Tiếng Việt",
    hours: "Giờ hành chính",
    regionNote: "Kansai",
    sourceUrl: "https://www.vnconsulate-osaka.org/vi",
    verifiedOn: "2026-12-08",
    ...extra
});

test("tel: links: digits, # and * with an optional +; # is written %23 so the phone dials it", () => {
    assert.equal(telHref("110"), "tel:110");
    assert.equal(telHref("0334663311"), "tel:0334663311");
    assert.equal(telHref("#7119"), "tel:%237119");
    assert.equal(telHref("#9110"), "tel:%239110");
    assert.equal(telHref("+81312345678"), "tel:+81312345678");
    assert.equal(telHref("*67#"), "tel:*67%23");
    assert.equal(telHref(" 171 "), "tel:171");
    assert.equal(telHref("12345678901234567890"), "tel:12345678901234567890");
});

test("anything else gives no call link", () => {
    for (const bad of ["", "1", "03-3466-3311", "03 3466 3311", "+", "++8131", "81+31", "123456789012345678901",
        "javascript:alert(1)", "110;ext=1", "tel:110", "１１０", null, undefined, 110, {}]) {
        assert.equal(telHref(bad), null, String(bad));
    }
});

test("only http(s) addresses are sources; the label is the site's name without www", () => {
    assert.equal(webAddress("https://www.pref.aichi.jp/a/b.html"), "https://www.pref.aichi.jp/a/b.html");
    assert.equal(webAddress("http://example.jp"), "http://example.jp/");
    for (const bad of ["javascript:alert(1)", "JAVASCRIPT:alert(1)", "data:text/html,<b>x</b>", "/emergency",
        "//evil.example/", "ftp://example.jp/", "mailto:a@example.jp", "", "   ", null, undefined, 5]) {
        assert.equal(webAddress(bad), null, String(bad));
        assert.equal(sourceLabel(bad), "", String(bad));
    }
    assert.equal(sourceLabel("https://www.fdma.go.jp/mission/x.html"), "fdma.go.jp");
    assert.equal(sourceLabel("https://check-roudou.mhlw.go.jp/soudan/foreigner_vnm.html"), "check-roudou.mhlw.go.jp");
    assert.equal(sourceLabel("https://www.vnconsulate-osaka.org/vi"), "vnconsulate-osaka.org");
});

test("dates are written day/month/year; the update time in Japan time", () => {
    assert.equal(dayLabel("2026-12-08"), "08/12/2026");
    for (const bad of ["2026-1-8", "08/12/2026", "", null, undefined, "2026-12-08T00:00:00Z"]) {
        assert.equal(dayLabel(bad), "", String(bad));
    }
    // 15:30 UTC = 00:30 the next day in Tokyo (UTC+9, no summer time)
    assert.equal(updatedLabel("2026-12-07T15:30:00Z"), "08/12/2026 00:30");
    assert.equal(updatedLabel("2026-12-08T03:05:59.900Z"), "08/12/2026 12:05");
    assert.equal(updatedLabel(null), "");
    assert.equal(updatedLabel("not a time"), "");
});

test("a number shows its name, facts, source with the check date and a call button", () => {
    const html = contactHtml(contact());
    assert.match(html, /<h3>Tổng Lãnh sự quán Việt Nam tại Osaka<\/h3>/);
    assert.match(html, /href="tel:0722216666"/);
    assert.match(html, />072-221-6666</);
    assert.match(html, /Gọi Tổng Lãnh sự quán Việt Nam tại Osaka: /);
    assert.match(html, /Tổng đài của Tổng Lãnh sự quán\./);
    assert.match(html, /Ngôn ngữ: <\/span>Tiếng Việt/);
    assert.match(html, /Giờ: <\/span>Giờ hành chính/);
    assert.match(html, /Khu vực: <\/span>Kansai/);
    assert.match(html, /Nguồn: <a href="https:\/\/www\.vnconsulate-osaka\.org\/vi" target="_blank" rel="noopener">vnconsulate-osaka\.org<\/a>/);
    assert.match(html, /Kiểm tra ngày 08\/12\/2026/);
});

test("missing parts are left out; a number the phone cannot dial is shown without a link", () => {
    const html = contactHtml(contact({ description: null, languages: "", hours: null, regionNote: undefined, dial: "bad" }));
    assert.doesNotMatch(html, /em-c-desc/);
    assert.doesNotMatch(html, /em-facts/);
    assert.doesNotMatch(html, /tel:/);
    assert.match(html, /<span class="em-dial em-nodial">072-221-6666<\/span>/);
    const noSource = contactHtml(contact({ sourceUrl: "javascript:alert(1)", verifiedOn: "x" }));
    assert.doesNotMatch(noSource, /javascript:/);
    assert.doesNotMatch(noSource, /em-src/);
});

test("every value from the server is escaped", () => {
    const evil = `<img src=x onerror=alert(1)>"'&`;
    const html = contactHtml(contact({
        name: evil, phone: evil, description: evil, languages: evil, hours: evil, regionNote: evil,
        sourceUrl: `https://example.jp/?q="><script>alert(1)</script>`
    }));
    assert.doesNotMatch(html, /<img/);
    assert.doesNotMatch(html, /<script/);
    assert.doesNotMatch(html, /onerror=alert\(1\)>"/);
    assert.match(html, /&lt;img src=x onerror=alert\(1\)&gt;&quot;&#39;&amp;/);
    // the address keeps its own (URL-encoded) quotes, never a raw one that would end the attribute
    const href = /href="(https:[^"]*)"/.exec(html);
    assert.ok(href, "source link drawn");
    assert.doesNotMatch(href[1], /[<>]/);
});

test("groups come in the server's order, empty groups are left out, the category goes into the heading id", () => {
    const html = groupsHtml({
        groups: [
            { category: "URGENT", label: "Gọi ngay", contacts: [contact({ name: "Cảnh sát", phone: "110", dial: "110" })] },
            { category: "MEDICAL", label: "Y tế", contacts: [] },
            { category: "EMBASSY", label: "Đại sứ quán và Lãnh sự quán", contacts: [contact()] },
            { category: "SUPPORT", label: "Hỗ trợ", contacts: null }
        ]
    });
    assert.match(html, /id="em-g-URGENT"/);
    assert.match(html, /aria-labelledby="em-g-EMBASSY"/);
    assert.doesNotMatch(html, /MEDICAL|Y tế/);
    assert.doesNotMatch(html, /SUPPORT/);
    assert.ok(html.indexOf("Gọi ngay") < html.indexOf("Đại sứ quán"));
    assert.equal(groupsHtml(null), "");
    assert.equal(groupsHtml({}), "");
    assert.equal(groupsHtml({ groups: "x" }), "");
    assert.match(groupsHtml({ groups: [{ category: `"><b>`, label: "<i>", contacts: [contact()] }] }),
        /id="em-g-&quot;&gt;&lt;b&gt;">&lt;i&gt;/);
});

test("typed lines are kept to one short line without invisible characters", () => {
    assert.equal(cleanLine("  東京都新宿区\n西新宿2-8-1  "), "東京都新宿区 西新宿2-8-1");
    assert.equal(cleanLine(`a${ZWSP}b${RLO}c${BOM}d`), "a b c d");
    assert.equal(cleanLine(`a${BS}b`), `a${BS}b`);
    assert.equal(cleanLine("x".repeat(200)).length, 120);
    assert.equal(cleanLine("x".repeat(200), 60).length, 60);
    assert.equal(cleanLine(null), "");
    assert.equal(cleanLine(undefined), "");
});

test("the station's name loses the word for station, but not a name that ends in eki", () => {
    assert.equal(stationName("新宿駅"), "新宿");
    assert.equal(stationName("Shinjuku-eki"), "Shinjuku");
    assert.equal(stationName("Shinjuku eki"), "Shinjuku");
    assert.equal(stationName("Shinjuku Station"), "Shinjuku");
    assert.equal(stationName("ga Shinjuku"), "Shinjuku");
    assert.equal(stationName("Nhà ga Ueno"), "Ueno");
    assert.equal(stationName("Seki"), "Seki");
    assert.equal(stationName("関"), "関");
    assert.equal(stationName("Gamagori"), "Gamagori");
    assert.equal(stationName(""), "");
});

test("the phrases hold the calls the page promises, each with romaji and Vietnamese", () => {
    const groups = phraseGroups();
    assert.equal(groups.length, 2);
    const all = groups.flatMap((group) => group.phrases);
    for (const ja of ["救急です。", "火事です。", "救急車をお願いします。", "日本語が話せません。", "助けてください。"]) {
        assert.ok(all.some((phrase) => phrase.ja === ja), ja);
    }
    for (const phrase of all) {
        assert.ok(phrase.ja && phrase.romaji && phrase.vi, JSON.stringify(phrase));
    }
    const address = all.find((phrase) => phrase.key === "address");
    const station = all.find((phrase) => phrase.key === "station");
    assert.equal(address.filled, false);
    assert.equal(address.ja, "住所は＿＿＿です。");
    assert.equal(station.filled, false);
    assert.equal(station.ja, "＿＿＿駅の近くです。");
});

test("the address and the station fill their phrases", () => {
    const all = phraseGroups(" 東京都新宿区西新宿2-8-1 ", "新宿駅").flatMap((group) => group.phrases);
    const address = all.find((phrase) => phrase.key === "address");
    const station = all.find((phrase) => phrase.key === "station");
    assert.equal(address.ja, "住所は東京都新宿区西新宿2-8-1です。");
    assert.equal(address.vi, "Địa chỉ là 東京都新宿区西新宿2-8-1.");
    assert.equal(address.filled, true);
    assert.equal(station.ja, "新宿駅の近くです。");
    assert.equal(station.romaji, "新宿 eki no chikaku desu.");
    assert.equal(station.filled, true);
});

test("phrase cards: indexes run across both groups, blanks are marked, typed text is escaped", () => {
    const html = phrasesHtml(phraseGroups(`<script>alert(1)</script>`, ""));
    const indexes = [...html.matchAll(/data-phrase="(\d+)"/g)].map((match) => Number(match[1]));
    const count = phraseGroups().flatMap((group) => group.phrases).length;
    assert.deepEqual(indexes, [...Array(count).keys()]);
    assert.doesNotMatch(html, /<script/);
    assert.match(html, /&lt;script&gt;/);
    assert.match(html, /class="em-phrase blank" data-phrase="\d+"\s+data-key="station"/);
    assert.match(html, /class="em-phrase" data-phrase="\d+"\s+data-key="address"/);
    assert.equal((html.match(/lang="ja"/g) || []).length, count);
});

test("Cẩm nang links are searches, never guide ids", () => {
    assert.ok(GUIDE_SEARCHES.length >= 3);
    for (const [icon, label, q] of GUIDE_SEARCHES) {
        assert.ok(icon && label && q);
        const url = guideSearchUrl(q);
        assert.match(url, /^\/guides\?q=/);
        assert.equal(new URLSearchParams(url.split("?")[1]).get("q"), q);
    }
    assert.equal(guideSearchUrl("mất hộ chiếu & visa"), "/guides?q=m%E1%BA%A5t+h%E1%BB%99+chi%E1%BA%BFu+%26+visa");
});
