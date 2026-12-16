/**
 * The floating panel of <date-field> (the calendar) and <time-field> (hours and minutes). It is a child of the field
 * shown in the top layer (popover="manual"; `hidden` + position: fixed where the Popover API is missing), so a <dialog>
 * around the field never clips it. It sits under the field (above it when the room below is short) and follows it
 * every frame while open (scrolling, resizing, and a dialog that grows and centres itself again when the page redraws
 * a part of it), and closes on a press outside the field, when the focus leaves the field, and on Escape, which
 * goes no further (the dialog around the field stays open). The field's button carries aria-expanded.
 * Styles: `.field-pop` in site.css.
 */
export class FieldPanel {
    #host;
    #button;
    #pop;
    #frame = 0;
    #onOutside = (event) => {
        if (!this.#host.contains(event.target)) this.close(false);
    };
    #follow = () => {
        this.#frame = 0;
        if (!this.isOpen) return;
        this.place();
        this.#frame = requestAnimationFrame(this.#follow);
    };

    /** `className` is added to `field-pop`; `label` names the panel (role dialog). */
    constructor(host, button, className, label) {
        const pop = document.createElement("div");
        pop.className = `field-pop ${className}`;
        pop.setAttribute("role", "dialog");
        pop.setAttribute("aria-label", label);
        pop.tabIndex = -1;
        if (typeof pop.showPopover === "function") pop.popover = "manual";
        else pop.hidden = true;
        host.append(pop);
        this.#host = host;
        this.#button = button;
        this.#pop = pop;
        pop.addEventListener("keydown", (event) => {
            if (event.key !== "Escape") return;
            event.preventDefault();
            event.stopPropagation();
            this.close(true);
        });
        host.addEventListener("focusout", (event) => {
            if (this.isOpen && event.relatedTarget && !host.contains(event.relatedTarget)) this.close(false);
        });
    }

    get element() {
        return this.#pop;
    }

    get isOpen() {
        return typeof this.#pop.showPopover === "function" ? this.#pop.matches(":popover-open") : !this.#pop.hidden;
    }

    /** Shows the panel where it belongs; the caller moves the focus into it. */
    show() {
        if (this.isOpen) return;
        if (typeof this.#pop.showPopover === "function") this.#pop.showPopover();
        else this.#pop.hidden = false;
        this.#button.setAttribute("aria-expanded", "true");
        this.place();
        document.addEventListener("pointerdown", this.#onOutside, true);
        if (!this.#frame) this.#frame = requestAnimationFrame(this.#follow);
    }

    /** Hides the panel; `returnFocus` gives the focus back to the field's button. */
    close(returnFocus) {
        if (!this.isOpen) return;
        if (typeof this.#pop.hidePopover === "function") this.#pop.hidePopover();
        else this.#pop.hidden = true;
        this.#button.setAttribute("aria-expanded", "false");
        document.removeEventListener("pointerdown", this.#onOutside, true);
        cancelAnimationFrame(this.#frame);
        this.#frame = 0;
        if (returnFocus) this.#button.focus();
    }

    /**
     * Below the field (above it when the room below is short), its left edge on the field's, or its right edge on the
     * field's when it would pass the window's edge (a field on the right of a phone), always within the window.
     */
    place() {
        if (!this.isOpen) return;
        const pop = this.#pop;
        const box = this.#host.getBoundingClientRect();
        const width = pop.offsetWidth;
        const height = pop.offsetHeight;
        const viewWidth = document.documentElement.clientWidth;
        const viewHeight = window.innerHeight;
        const start = box.left + width <= viewWidth - 8 ? box.left : box.right - width;
        const left = Math.max(8, Math.min(start, viewWidth - width - 8));
        let top = box.bottom + 4;
        if (top + height > viewHeight - 8) {
            top = box.top - 4 - height >= 8 ? box.top - 4 - height : Math.max(8, viewHeight - 8 - height);
        }
        const x = `${Math.round(left)}px`;
        const y = `${Math.round(top)}px`;
        if (pop.style.left !== x) pop.style.left = x;
        if (pop.style.top !== y) pop.style.top = y;
    }
}
