// The window with the version and the terms, which the logo in the toolbar opens.

/** `button` opens `dialog`. The version appears in `version`, once it is loaded. */
export function setupAbout(button, dialog, version) {
  button.onclick = async () => {
    dialog.showModal();
    if (version.textContent) return;
    // Without it, the rest of the window is still useful.
    const answer = await fetch("version.txt").catch(() => null);
    if (answer?.ok) version.textContent = await answer.text();
  };
  // A click next to the window closes it too.
  dialog.onclick = event => {
    const { left, right, top, bottom } = dialog.getBoundingClientRect();
    const isInside = event.clientX >= left && event.clientX <= right && event.clientY >= top && event.clientY <= bottom;
    // Enter on a button counts as a click at 0, 0.
    if (event.target === dialog && !isInside) dialog.close();
  };
  // Escape closes only this window. The tools of the map must not see it, or any other key.
  addEventListener("keydown", event => { if (dialog.open) event.stopImmediatePropagation(); }, true);
}
