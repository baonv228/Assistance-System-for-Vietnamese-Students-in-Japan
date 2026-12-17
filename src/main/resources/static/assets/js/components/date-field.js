import {
    WEEKDAYS, WEEKDAY_NAMES, addDays, addMonths, clampDay, dayLabel, daysInMonth, formatDayVi, inRange, isoDay,
    maskDateTyping, monthGrid, normalizeIsoDay, parseDayVi, parseIsoDay, readDayLoose, todayIso, weekdayIndex, yearRange
} from "../lib/date-field.js";
import { FieldPanel } from "./field-panel.js";

/**
 * <date-field>: a day written dd/mm/yyyy, in place of <input type="date">, whose order (mm/dd/yyyy in an English
 * browser) and calendar language follow the browser and cannot be changed by the page (user request 16/12/2026, Sổ làm
 * thêm). A text box (digits, the "/" added while typing; on leaving, "20122026", "20/12/26" and a pasted ISO day are
 * tidied to dd/mm/yyyy) and a button opening a calendar in Vietnamese (weeks from Monday, month and year lists, "Hôm
 * nay", "Xóa" when not `required`; arrows, PageUp/PageDown, Home/End, Escape; Alt+↓ opens it from the box).
 *
 * Used like that input: `value` is the ISO day "yyyy-mm-dd" or "" (also while the day typed is unfinished or does not
 * exist), the `value` attribute gives the first value, `min` / `max` (ISO) limit the calendar, `disabled`, `focus()`;
 * it fires "input" and "change" (bubbling, from itself) only when its value changes, never per keystroke.
 * `input-class` names the page's input class for the box (`wk-input`, `admin-input`); `aria-invalid`,
 * `aria-describedby` and `required` (as aria-required) are passed on to the box; a <label for> names the box and, when
 * clicked, focuses it. The calendar is a FieldPanel (components/field-panel.js). Styles: `.date-field` / `.df-*` /
 * `.field-*` in site.css. Import this module before reading or setting
 * `value` (a property set on an element not yet upgraded would hide the class's accessor).
 */
class DateField extends HTMLElement {
    static formAssociated = true;
    static observedAttributes = ["disabled", "aria-invalid", "aria-describedby", "required"];

    #text = null;
    #button = null;
    #panel = null;
    #shown = null;
    #value = "";
    #lastInput = "";
    #lastChange = "";

    connectedCallback() {
        if (this.#text) return;
        this.classList.add("date-field");
        if (!this.#value && this.hasAttribute("value")) this.#value = normalizeIsoDay(this.getAttribute("value"));
        const text = document.createElement("input");
        text.type = "text";
        text.className = `field-box df-input ${this.getAttribute("input-class") || ""}`.trim();
        text.inputMode = "numeric";
        text.autocomplete = "off";
        text.spellcheck = false;
        text.maxLength = 10;
        text.placeholder = "dd/mm/yyyy";
        const button = document.createElement("button");
        button.type = "button";
        button.className = "field-open df-open";
        button.setAttribute("aria-label", "Mở lịch chọn ngày");
        button.setAttribute("aria-haspopup", "dialog");
        button.setAttribute("aria-expanded", "false");
        button.innerHTML = `<span class="ic" aria-hidden="true">calendar_month</span>`;
        this.#text = text;
        this.#button = button;
        this.replaceChildren(text, button);

        // The box's own events stop here: the page hears this element's "input" / "change", sent when the day changes.
        text.addEventListener("input", (event) => {
            event.stopPropagation();
            if (event.inputType === "insertText" && text.selectionStart === text.value.length) {
                const masked = maskDateTyping(text.value);
                if (masked !== text.value) text.value = masked;
            } else if (event.inputType === "insertFromPaste" || event.inputType === "insertReplacementText") {
                const day = readDayLoose(text.value);
                if (day) text.value = formatDayVi(day);
            }
            this.#close(false);
            this.#announce();
        });
        text.addEventListener("change", (event) => {
            event.stopPropagation();
            const day = readDayLoose(text.value);
            if (day) text.value = formatDayVi(day);
            this.#announce();
            this.#commit();
        });
        text.addEventListener("keydown", (event) => {
            if ((event.altKey && event.key === "ArrowDown") || event.key === "F4") {
                event.preventDefault();
                this.#open();
            }
        });
        button.addEventListener("click", () => (this.#isOpen() ? this.#close(true) : this.#open()));
        this.addEventListener("click", (event) => {
            if (event.target === this) this.focus();
        });
        const label = this.id ? document.querySelector(`label[for="${CSS.escape(this.id)}"]`) : null;
        if (label) {
            if (!label.id) label.id = `${this.id}-label`;
            text.setAttribute("aria-labelledby", label.id);
        }
        this.#show(this.#value);
        DateField.observedAttributes.forEach((name) => this.#apply(name, this.getAttribute(name)));
    }

    disconnectedCallback() {
        this.#close(false);
    }

    attributeChangedCallback(name, _old, value) {
        this.#apply(name, value);
    }

    get value() {
        return this.#text ? parseDayVi(this.#text.value) : this.#value;
    }

    set value(value) {
        this.#value = normalizeIsoDay(value);
        this.#show(this.#value);
    }

    get min() {
        return this.getAttribute("min") || "";
    }

    set min(value) {
        this.setAttribute("min", value ?? "");
    }

    get max() {
        return this.getAttribute("max") || "";
    }

    set max(value) {
        this.setAttribute("max", value ?? "");
    }

    get disabled() {
        return this.hasAttribute("disabled");
    }

    set disabled(value) {
        this.toggleAttribute("disabled", Boolean(value));
    }

    focus(options) {
        if (this.#text) this.#text.focus(options);
        else super.focus(options);
    }

    #show(value) {
        if (!this.#text) return;
        this.#text.value = formatDayVi(value);
        this.#lastInput = this.value;
        this.#lastChange = this.#lastInput;
        if (this.#isOpen()) this.#render(this.value || this.#focusDay());
    }

    #announce() {
        const value = this.value;
        if (value === this.#lastInput) return;
        this.#lastInput = value;
        this.dispatchEvent(new Event("input", { bubbles: true }));
    }

    #commit() {
        const value = this.value;
        if (value === this.#lastChange) return;
        this.#lastChange = value;
        this.dispatchEvent(new Event("change", { bubbles: true }));
    }

    #apply(name, value) {
        if (!this.#text) return;
        if (name === "disabled") {
            this.#text.disabled = value !== null;
            this.#button.disabled = value !== null;
            if (value !== null) this.#close(false);
        } else if (name === "aria-invalid" || name === "aria-describedby") {
            if (value === null) this.#text.removeAttribute(name);
            else this.#text.setAttribute(name, value);
        } else if (name === "required") {
            if (value === null) this.#text.removeAttribute("aria-required");
            else this.#text.setAttribute("aria-required", "true");
        }
    }

    // ---- calendar ----

    #isOpen() {
        return Boolean(this.#panel?.isOpen);
    }

    /** The day the calendar starts on: the value (or a day typed loosely), else today, kept within min…max. */
    #focusDay() {
        const day = this.value || readDayLoose(this.#text.value) || todayIso();
        return clampDay(day, this.min, this.max);
    }

    #open() {
        if (this.disabled || this.#isOpen()) return;
        const panel = this.#ensurePanel();
        const day = this.#focusDay();
        const { year, month } = parseIsoDay(day);
        this.#shown = { year, month };
        this.#render(day);
        panel.show();
        panel.element.querySelector(".df-day[tabindex='0']")?.focus();
    }

    #close(returnFocus) {
        this.#panel?.close(returnFocus);
    }

    #ensurePanel() {
        if (this.#panel) return this.#panel;
        this.#panel = new FieldPanel(this, this.#button, "df-pop", "Lịch chọn ngày");
        const pop = this.#panel.element;
        const months = Array.from({ length: 12 }, (_, i) => `<option value="${i + 1}">Tháng ${i + 1}</option>`).join("");
        pop.innerHTML = `
            <div class="df-head">
                <button type="button" class="df-nav" data-nav="-1" aria-label="Tháng trước"><span class="ic" aria-hidden="true">chevron_left</span></button>
                <select class="df-month" aria-label="Tháng">${months}</select>
                <select class="df-year" aria-label="Năm"></select>
                <button type="button" class="df-nav" data-nav="1" aria-label="Tháng sau"><span class="ic" aria-hidden="true">chevron_right</span></button>
            </div>
            <table class="df-grid">
                <thead><tr>${WEEKDAYS.map((day, i) => `<th scope="col" abbr="${WEEKDAY_NAMES[i]}">${day}</th>`).join("")}</tr></thead>
                <tbody></tbody>
            </table>
            <div class="df-foot">
                <button type="button" class="df-today">Hôm nay</button>
                <button type="button" class="df-clear">Xóa</button>
            </div>`;
        pop.addEventListener("click", (event) => {
            const target = event.target.closest("button");
            if (!target || !pop.contains(target)) return;
            if (target.matches(".df-day")) this.#pick(target.dataset.iso);
            else if (target.matches(".df-nav")) this.#turn(Number(target.dataset.nav));
            else if (target.matches(".df-today")) this.#pick(clampDay(todayIso(), this.min, this.max));
            else if (target.matches(".df-clear")) this.#pick("");
        });
        const month = pop.querySelector(".df-month");
        const year = pop.querySelector(".df-year");
        const jump = () => {
            this.#shown = { year: Number(year.value), month: Number(month.value) };
            this.#render(this.#dayIn(this.#shown));
        };
        month.addEventListener("change", jump);
        year.addEventListener("change", jump);
        pop.querySelector("tbody").addEventListener("keydown", (event) => this.#key(event));
        return this.#panel;
    }

    /** The day of the grid that keeps the tab stop: the one focused before when shown, else the value, today, the 1st. */
    #dayIn({ year, month }) {
        const current = this.#panel.element.querySelector(".df-day[tabindex='0']")?.dataset.iso;
        const day = Math.min(parseIsoDay(current)?.day ?? 1, daysInMonth(year, month));
        return clampDay(isoDay(year, month, day), this.min, this.max);
    }

    #turn(step) {
        const iso = addMonths(this.#dayIn(this.#shown), step);
        if (!iso) return;
        const { year, month } = parseIsoDay(iso);
        this.#shown = { year, month };
        this.#render(clampDay(iso, this.min, this.max));
    }

    #key(event) {
        const day = event.target.closest(".df-day")?.dataset.iso;
        if (!day) return;
        const moves = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 };
        let next = "";
        if (event.key in moves) next = addDays(day, moves[event.key]);
        else if (event.key === "Home") next = addDays(day, -weekdayIndex(day));
        else if (event.key === "End") next = addDays(day, 6 - weekdayIndex(day));
        else if (event.key === "PageUp") next = addMonths(day, event.shiftKey ? -12 : -1);
        else if (event.key === "PageDown") next = addMonths(day, event.shiftKey ? 12 : 1);
        else return;
        event.preventDefault();
        if (!inRange(next, this.min, this.max)) return;
        const { year, month } = parseIsoDay(next);
        if (year !== this.#shown.year || month !== this.#shown.month) {
            this.#shown = { year, month };
        }
        this.#render(next);
        this.#panel.element.querySelector(`.df-day[data-iso="${next}"]`)?.focus();
    }

    #pick(iso) {
        this.#text.value = formatDayVi(iso);
        this.#close(true);
        this.#announce();
        this.#commit();
    }

    /** Draws the month shown; `focusIso` (a day of that month) keeps the tab stop. */
    #render(focusIso) {
        const pop = this.#panel.element;
        const { year, month } = this.#shown;
        const min = this.min;
        const max = this.max;
        const today = todayIso();
        const value = this.value;
        const years = pop.querySelector(".df-year");
        years.innerHTML = yearRange(min, max, today, year).map((y) => `<option value="${y}">${y}</option>`).join("");
        years.value = String(year);
        pop.querySelector(".df-month").value = String(month);
        const first = `${year}-${String(month).padStart(2, "0")}-01`;
        pop.querySelector(".df-nav[data-nav='-1']").disabled = Boolean(min) && addDays(first, -1) < min;
        pop.querySelector(".df-nav[data-nav='1']").disabled = Boolean(max) && addMonths(first, 1) > max;
        pop.querySelector(".df-today").disabled = !inRange(today, min, max);
        pop.querySelector(".df-clear").hidden = this.hasAttribute("required");

        const weeks = monthGrid(year, month);
        const days = weeks.flat();
        const usable = (cell) => cell.inMonth && inRange(cell.iso, min, max);
        const stop = [focusIso, value, today].find((iso) => days.some((cell) => cell.iso === iso && usable(cell)))
            ?? days.find(usable)?.iso;
        pop.querySelector("tbody").innerHTML = weeks.map((week) => `<tr>${week.map((cell) => `<td><button type="button"
            class="df-day${cell.inMonth ? "" : " out"}" data-iso="${cell.iso}" tabindex="${cell.iso === stop ? 0 : -1}"
            aria-label="${dayLabel(cell.iso)}" aria-pressed="${cell.iso === value}"${cell.iso === today ? ` aria-current="date"` : ""}
            ${inRange(cell.iso, min, max) ? "" : "disabled"}>${cell.day}</button></td>`).join("")}</tr>`).join("");
        this.#panel.place();
    }
}

if (!customElements.get("date-field")) {
    customElements.define("date-field", DateField);
}
