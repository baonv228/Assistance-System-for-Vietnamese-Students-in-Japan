/** Minimal DOM boundary for exercising the real Admin modal callbacks in Node. */
export function installModalDocument(t, { lockReason = "" } = {}) {
    const previousDocument = globalThis.document;
    let active = null;
    let focused = null;

    class Element extends EventTarget {
        constructor() {
            super();
            this.attributes = new Map();
            this.children = new Map();
        }

        setAttribute(name, value) {
            this.attributes.set(name, value);
            if (name === "disabled" && focused === this) focused = null;   // as browsers do
        }
        removeAttribute(name) {
            this.attributes.delete(name);
        }
        hasAttribute(name) {
            return this.attributes.has(name);
        }

        querySelector(selector) {
            if (!this.children.has(selector)) {
                const child = new Element();
                child.parent = this;
                this.children.set(selector, child);
            }
            return this.children.get(selector);
        }

        contains(element) {
            for (let at = element; at; at = at.parent) if (at === this) return true;
            return false;
        }
        get isConnected() {
            return active !== null && active.contains(this) || document.page.has(this);
        }
        focus() {
            focused = this;
        }

        remove() {
            if (this.contains(focused)) focused = null;
            if (active === this) active = null;
        }
        click() {
            this.dispatchEvent(new Event("click"));
        }
    }

    globalThis.document = {
        createElement: () => new Element(),
        page: new Set(),                                    // what stands on the page under the dialog
        get activeElement() {
            return focused;
        },
        body: {
            appendChild: (element) => {
                active = element;
            }
        },
        getElementById: (id) =>
            id === "activeAdminModal" ? active : id === "lockReasonInput" ? { value: lockReason } : null
    };
    t.after(() => {
        if (previousDocument === undefined) delete globalThis.document;
        else globalThis.document = previousDocument;
    });
}
