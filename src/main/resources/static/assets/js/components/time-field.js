import {
    HOURS, MINUTE_STEPS, maskTimeTyping, minuteStepOf, normalizeTime24, pad2, readTimeLoose, readTimeTyped
} from "../lib/time-field.js";
import { FieldPanel } from "./field-panel.js";

let panels = 0;

/**
 * <time-field>: a time of day written hh:mm in 24 hours, in place of <input type="time">, whose AM/PM follows the
 * browser's language and cannot be changed by the page (user request 16/12/2026, Sổ làm thêm). It looks like
 * <date-field>: a text box (digits, the ":" added while typing; on leaving, "2230", "7h", "7:3" are tidied to hh:mm)
 * and a clock button opening a panel with the hours 00–23 and the minutes 00, 05 … 55 (any other minute is typed in
 * the box): an hour moves on to the minutes, a minute closes the panel; arrows, Home/End and Escape work there, Alt+↓
 * opens it from the box; "Xóa" when not `required`.
 *
 * Used like that input: `value` is "HH:mm" or "" (also while the minutes are unfinished), the `value` attribute gives
 * the first value, `disabled`, `focus()`; it fires "input" and "change" (bubbling, from itself) only when its value
 * changes, never per keystroke. `input-class` names the page's input class for the box (`wk-input`); `aria-invalid`,
 * `aria-describedby` and `required` (as aria-required) are passed on to the box; a <label for> names the box and, when
 * clicked, focuses it. The panel is a FieldPanel (components/field-panel.js). Styles: `.time-field` / `.tf-*` /
 * `.field-*` in site.css. Import this module before reading or setting `value` (a property set on an element not yet
 * upgraded would hide the class's accessor).
 */
class TimeField extends HTMLElement {
    static formAssociated = true;
    static observedAttributes = ["disabled", "aria-invalid", "aria-describedby", "required"];

    #text = null;
    #button = null;
    #panel = null;
    #value = "";
    #lastInput = "";
    #lastChange = "";

    connectedCallback() {
        if (this.#text) return;
        this.classList.add("time-field");
        if (!this.#value && this.hasAttribute("value")) this.#value = normalizeTime24(this.getAttribute("value"));
        const text = document.createElement("input");
        text.type = "text";
        text.className = `field-box tf-input ${this.getAttribute("input-class") || ""}`.trim();
        text.inputMode = "numeric";
        text.autocomplete = "off";
        text.spellcheck = false;
        text.maxLength = 10;
        text.placeholder = "hh:mm";
        const button = document.createElement("button");
        button.type = "button";
        button.className = "field-open tf-open";
        button.setAttribute("aria-label", "Mở bảng chọn giờ");
        button.setAttribute("aria-haspopup", "dialog");
        button.setAttribute("aria-expanded", "false");
        button.innerHTML = `<span class="ic" aria-hidden="true">schedule</span>`;
        this.#text = text;
        this.#button = button;
        this.replaceChildren(text, button);

        // The box's own events stop here: the page hears this element's "input" / "change", sent when the time changes.
        text.addEventListener("input", (event) => {
            event.stopPropagation();
            if (event.inputType === "insertText" && text.selectionStart === text.value.length) {
                const masked = maskTimeTyping(text.value);
                if (masked !== text.value) text.value = masked;
            } else if (event.inputType === "insertFromPaste" || event.inputType === "insertReplacementText") {
                const time = readTimeLoose(text.value);
                if (time) text.value = time;
            }
            this.#close(false);
            this.#announce();
        });
        text.addEventListener("change", (event) => {
            event.stopPropagation();
            const time = readTimeLoose(text.value);
            if (time) text.value = time;
            this.#announce();
            this.#commit();
        });
        text.addEventListener("keydown", (event) => {
            if ((event.altKey && event.key === "ArrowDown") || event.key === "F4") {
                event.preventDefault();
                this.#open();
            }
        });
        button.addEventListener("click", () => (this.#panel?.isOpen ? this.#close(true) : this.#open()));
        this.addEventListener("click", (event) => {
            if (event.target === this) this.focus();
        });
        const label = this.id ? document.querySelector(`label[for="${CSS.escape(this.id)}"]`) : null;
        if (label) {
            if (!label.id) label.id = `${this.id}-label`;
            text.setAttribute("aria-labelledby", label.id);
        }
        this.#show(this.#value);
        TimeField.observedAttributes.forEach((name) => this.#apply(name, this.getAttribute(name)));
    }

    disconnectedCallback() {
        this.#close(false);
    }

    attributeChangedCallback(name, _old, value) {
        this.#apply(name, value);
    }

    get value() {
        return this.#text ? readTimeTyped(this.#text.value) : this.#value;
    }

    set value(value) {
        this.#value = normalizeTime24(value);
        this.#show(this.#value);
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
        this.#text.value = value;
        this.#lastInput = this.value;
        this.#lastChange = this.#lastInput;
        if (this.#panel?.isOpen) this.#render();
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

    // ---- hours and minutes ----

    /** The time the panel shows: the value, else what the box holds read loosely ("22:3" → 22:03), else none. */
    #shownTime() {
        return this.value || readTimeLoose(this.#text.value);
    }

    #open() {
        if (this.disabled || this.#panel?.isOpen) return;
        const panel = this.#ensurePanel();
        this.#render();
        panel.show();
        panel.element.querySelector(".tf-cell[data-hour][tabindex='0']")?.focus();
    }

    #close(returnFocus) {
        this.#panel?.close(returnFocus);
    }

    #ensurePanel() {
        if (this.#panel) return this.#panel;
        this.#panel = new FieldPanel(this, this.#button, "tf-pop", "Chọn giờ");
        const pop = this.#panel.element;
        const id = `tf-panel-${++panels}`;
        const cells = (values, key, unit) => values.map((value) => `<button type="button" class="tf-cell"
            data-${key}="${value}" aria-label="${Number(value)} ${unit}" aria-pressed="false" tabindex="-1">${value}</button>`).join("");
        pop.innerHTML = `
            <p class="tf-title" id="${id}-h">Giờ</p>
            <div class="tf-grid" role="group" aria-labelledby="${id}-h">${cells(HOURS, "hour", "giờ")}</div>
            <p class="tf-title" id="${id}-m">Phút</p>
            <div class="tf-grid" role="group" aria-labelledby="${id}-m">${cells(MINUTE_STEPS, "minute", "phút")}</div>
            <div class="tf-foot"><button type="button" class="tf-clear">Xóa</button></div>`;
        pop.addEventListener("click", (event) => {
            const target = event.target.closest("button");
            if (!target || !pop.contains(target) || target.disabled) return;
            if (target.dataset.hour) this.#pickHour(target.dataset.hour);
            else if (target.dataset.minute) this.#pickMinute(target.dataset.minute);
            else if (target.matches(".tf-clear")) this.#set("", true);
        });
        pop.addEventListener("keydown", (event) => this.#key(event));
        return this.#panel;
    }

    /** An hour keeps the minutes already chosen (else :00) and moves the focus on to the minutes. */
    #pickHour(hour) {
        const time = this.#shownTime();
        this.#set(`${hour}:${time ? time.slice(3) : "00"}`, false);
        this.#panel.element.querySelector(".tf-cell[data-minute][tabindex='0']")?.focus();
    }

    /** A minute (once an hour is there) finishes the time and closes the panel. */
    #pickMinute(minute) {
        const time = this.#shownTime();
        if (time) this.#set(`${time.slice(0, 2)}:${minute}`, true);
    }

    #set(time, close) {
        this.#text.value = time;
        if (close) this.#close(true);
        else this.#render();
        this.#announce();
        this.#commit();
    }

    /** Arrows (6 to a row), Home and End move within the hours or the minutes; the buttons press with Enter / Space. */
    #key(event) {
        const cell = event.target.closest(".tf-cell");
        if (!cell) return;
        const cells = [...cell.parentElement.querySelectorAll(".tf-cell:not(:disabled)")];
        const at = cells.indexOf(cell);
        const moves = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -6, ArrowDown: 6 };
        let next;
        if (event.key in moves) next = at + moves[event.key];
        else if (event.key === "Home") next = 0;
        else if (event.key === "End") next = cells.length - 1;
        else return;
        event.preventDefault();
        if (next < 0 || next >= cells.length) return;
        cell.tabIndex = -1;
        cells[next].tabIndex = 0;
        cells[next].focus();
    }

    /** Marks the hour and minute shown; the tab stops are on them (the hour of now, :00 when there is none yet). */
    #render() {
        const pop = this.#panel.element;
        const time = this.#shownTime();
        const hour = time.slice(0, 2);
        const minute = time.slice(3);
        const hourStop = hour || pad2(new Date().getHours());
        const minuteStop = minute ? minuteStepOf(minute) : "00";
        pop.querySelectorAll(".tf-cell[data-hour]").forEach((cell) => {
            cell.setAttribute("aria-pressed", String(cell.dataset.hour === hour));
            cell.tabIndex = cell.dataset.hour === hourStop ? 0 : -1;
        });
        pop.querySelectorAll(".tf-cell[data-minute]").forEach((cell) => {
            cell.setAttribute("aria-pressed", String(cell.dataset.minute === minute));
            cell.tabIndex = cell.dataset.minute === minuteStop ? 0 : -1;
            cell.disabled = !hour;
        });
        pop.querySelector(".tf-foot").hidden = this.hasAttribute("required");
        this.#panel.place();
    }
}

if (!customElements.get("time-field")) {
    customElements.define("time-field", TimeField);
}
