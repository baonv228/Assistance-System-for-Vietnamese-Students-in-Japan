// Phần không cần DOM của thẻ "Từ khóa cấm" (pages/adminKeywords.js): hai mức xử lý, số lần trong 30 ngày, lọc và đếm,
// HTML của từng từ khóa. Test Node: src/test/js/admin-keyword-view.test.mjs.
import { fold } from "./chat-text.js";
import { esc, ic } from "./ui.js";

/** mức → [tên, biểu tượng, giải thích ngắn]; phân biệt bằng chữ, biểu tượng và viền, không chỉ bằng màu */
export const LEVELS = {
    BLOCK: ["Chặn ngay", "block", "Không cho gửi."],
    REVIEW: ["Chờ duyệt", "pending_actions", "Giữ lại, chỉ người viết thấy, đến khi được duyệt."]
};

/** Máy chủ cũ không gửi mức: mọi từ khóa đều là "Chặn ngay". */
export const levelOf = (kw) => (kw?.level === "REVIEW" ? "REVIEW" : "BLOCK");

const times = (n) => Math.max(0, Number(n) || 0);

/** "30 ngày: chặn 12 · giữ 3"; chỉ nêu số khác 0, chưa có lần nào thì không ghi gì. */
export function usageText(kw) {
    const parts = [[times(kw?.blocked30), "chặn"], [times(kw?.held30), "giữ"]].filter(([n]) => n)
        .map(([n, word]) => `${word} ${n.toLocaleString("vi-VN")}`);
    return parts.length ? `30 ngày: ${parts.join(" · ")}` : "";
}

/** Số từ khóa của từng mức, trong những từ khớp ô tìm. */
export function countLevels(keywords, q = "") {
    const found = filterKeywords(keywords, { q });
    const review = found.filter((kw) => levelOf(kw) === "REVIEW").length;
    return { ALL: found.length, BLOCK: found.length - review, REVIEW: review };
}

/** Lọc theo mức ("ALL" = mọi mức) và theo chữ gõ ở ô tìm (bỏ qua dấu, chữ hoa/thường). */
export function filterKeywords(keywords, { level = "ALL", q = "" } = {}) {
    const text = fold(q);
    return keywords.filter((kw) => (level === "ALL" || levelOf(kw) === level) && (!text || fold(kw.keyword).includes(text)));
}

export const levelOptions = (chosen) => Object.entries(LEVELS).map(([key, [name]]) =>
    `<option value="${key}"${key === chosen ? " selected" : ""}>${esc(name)}</option>`).join("");

/** Một từ khóa: bấm vào chữ để sửa (chữ và mức), bấm × để xóa. */
export function keywordHtml(kw) {
    const level = levelOf(kw);
    const [name, icon] = LEVELS[level];
    const usage = usageText(kw);
    return `
        <li class="admin-kw${level === "REVIEW" ? " review" : ""}">
            <button type="button" class="admin-kw-text" data-edit="${esc(kw.id)}" title="${esc(name)}. Bấm để sửa"
                    >${ic(icon)}<span class="sr-only">${esc(name)}: </span><span>${esc(kw.keyword)}${usage ? ` <small>${esc(usage)}</small>` : ""}</span></button>
            <button type="button" class="admin-kw-x" data-del="${esc(kw.id)}" aria-label="Xóa từ khóa ${esc(kw.keyword)}">${ic("close")}</button>
        </li>`;
}

/** Từ khóa đang sửa: ô chữ, mức và hai nút. */
export function keywordEditHtml(kw) {
    const id = esc(kw.id);
    return `
        <li class="admin-kw-editing"><form class="admin-kw-edit" data-edit-form="${id}" novalidate>
            <label class="sr-only" for="kwEdit${id}">Sửa từ khóa</label>
            <input id="kwEdit${id}" name="keyword" class="admin-input" maxlength="100" value="${esc(kw.keyword)}"
                   autocomplete="off" aria-describedby="kwEditError">
            <label class="sr-only" for="kwEditLevel${id}">Mức xử lý</label>
            <select id="kwEditLevel${id}" name="level" class="admin-filter-select">${levelOptions(levelOf(kw))}</select>
            <span class="admin-kw-edit-buttons">
                <button type="submit" class="btn sm pri">${ic("check")} Lưu</button>
                <button type="button" class="btn sm" data-cancel>Hủy</button>
            </span>
        </form>
        <p class="field-error" id="kwEditError" role="alert" hidden></p></li>`;
}
