import { test } from "node:test";
import assert from "node:assert/strict";
import { installModalDocument } from "./helpers/admin-dom.mjs";
import { closeModal, formatDateTime, showModal } from "../../main/resources/static/assets/js/components/admin-layout.js";

const key = (name) => Object.assign(new Event("keydown", { cancelable: true }), { key: name });
/** A button of the page that has the keyboard focus, as the one that opens a dialog. */
function focusedButton() {
    const button = document.createElement("button");
    document.page.add(button);
    button.focus();
    return button;
}
const settle = () => new Promise((resolve) => setImmediate(resolve));

test("Admin timestamps include seconds for exact Activity Log times", () => {
    assert.match(formatDateTime("2025-01-02T03:04:05Z"), /\d{2}:\d{2}:\d{2}/);
});

test("Admin modal submits once while pending and cannot be dismissed before it finishes", async (t) => {
    installModalDocument(t);
    let resolveWrite;
    const write = new Promise((resolve) => {
        resolveWrite = resolve;
    });
    let writes = 0;
    showModal({
        title: "Save",
        bodyHtml: "",
        onConfirm: () => {
            writes++;
            return write;
        }
    });
    const modal = document.getElementById("activeAdminModal");
    const confirm = modal.querySelector("#modalConfirmBtn");
    const cancel = modal.querySelector("#modalCancelBtn");
    const close = modal.querySelector("#modalCloseBtn");

    // Dispatch deliberately bypasses native disabled-button handling, as repeated submit/click events can.
    confirm.click();
    confirm.click();
    cancel.click();
    close.click();
    modal.click();
    assert.equal(writes, 1);
    assert.equal(document.getElementById("activeAdminModal"), modal);
    assert.ok([confirm, cancel, close].every((button) => button.hasAttribute("disabled")));

    resolveWrite(false);
    await settle();
    assert.equal(document.getElementById("activeAdminModal"), null);
});

test("Admin modal restores controls after a failed write and allows one retry", async (t) => {
    installModalDocument(t);
    let rejectWrite;
    const write = new Promise((_, reject) => {
        rejectWrite = reject;
    });
    let writes = 0;
    showModal({ title: "Save", bodyHtml: "", onConfirm: () => (++writes === 1 ? write : false) });
    const modal = document.getElementById("activeAdminModal");
    const confirm = modal.querySelector("#modalConfirmBtn");
    confirm.click();
    rejectWrite(new Error("Server unavailable"));
    await settle();

    assert.equal(document.getElementById("activeAdminModal"), modal);
    assert.ok(
        [confirm, modal.querySelector("#modalCancelBtn"), modal.querySelector("#modalCloseBtn")].every(
            (button) => !button.hasAttribute("disabled")
        )
    );
    confirm.click();
    await settle();
    assert.equal(writes, 2);
    assert.equal(document.getElementById("activeAdminModal"), null);
});

test("Escape closes the dialog and gives the keyboard focus back to the button that opened it", (t) => {
    installModalDocument(t);
    const opener = focusedButton();
    showModal({ title: "Details", bodyHtml: "" });
    const modal = document.getElementById("activeAdminModal");
    assert.equal(document.activeElement, modal.querySelector(".admin-modal"), "the focus is in the dialog");

    modal.dispatchEvent(key("Enter"));
    assert.equal(document.getElementById("activeAdminModal"), modal, "other keys leave it open");
    modal.dispatchEvent(key("Escape"));
    assert.equal(document.getElementById("activeAdminModal"), null);
    assert.equal(document.activeElement, opener);
});

test("an Escape a calendar in the dialog has taken, or one of an input method, leaves the dialog open", (t) => {
    installModalDocument(t);
    showModal({ title: "Form", bodyHtml: "" });
    const modal = document.getElementById("activeAdminModal");
    const taken = key("Escape");
    taken.preventDefault();
    modal.dispatchEvent(taken);
    modal.dispatchEvent(Object.assign(key("Escape"), { isComposing: true }));
    assert.equal(document.getElementById("activeAdminModal"), modal);
});

test("Escape cannot dismiss the dialog while its write is running, and the focus never leaves it", async (t) => {
    installModalDocument(t);
    const opener = focusedButton();
    let finish;
    showModal({ title: "Save", bodyHtml: "", onConfirm: () => new Promise((resolve) => { finish = resolve; }) });
    const modal = document.getElementById("activeAdminModal");
    const confirm = modal.querySelector("#modalConfirmBtn");
    for (const keepOpen of [true, false]) {
        confirm.focus();
        confirm.click();                                     // the pressed button is switched off meanwhile
        assert.equal(document.activeElement, modal.querySelector(".admin-modal"));
        modal.dispatchEvent(key("Escape"));
        assert.equal(document.getElementById("activeAdminModal"), modal);
        finish(keepOpen);
        await settle();
        assert.equal(document.getElementById("activeAdminModal"), keepOpen ? modal : null);
    }
    assert.equal(document.activeElement, opener);
});

test("closing never pulls the focus back from where the page put it, nor to a button that is gone", (t) => {
    installModalDocument(t);
    const opener = focusedButton();
    showModal({ title: "One", bodyHtml: "" });
    const elsewhere = focusedButton();
    closeModal();
    assert.equal(document.activeElement, elsewhere);

    opener.focus();
    showModal({ title: "Two", bodyHtml: "" });
    document.page.delete(opener);                            // the list was drawn again meanwhile
    closeModal();
    assert.equal(document.activeElement, null);
});
