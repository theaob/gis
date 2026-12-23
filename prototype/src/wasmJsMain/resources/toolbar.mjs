// Shows the name of a tool in the toolbar, because the tools only have icons.

/** `tip` is the element for the names. A tool has its name in `data-tip`. */
export function setupTips(toolbar, tip) {
  let timer = 0;

  function show(tool) {
    clearTimeout(timer);
    const select = tool.querySelector("select");
    const choice = select?.selectedOptions[0]?.textContent;
    tip.textContent = choice ? `${tool.dataset.tip}: ${choice}` : tool.dataset.tip;
    tip.hidden = false;
    const { left, width, bottom } = tool.getBoundingClientRect();
    const furthest = document.documentElement.clientWidth - tip.offsetWidth - 4;
    tip.style.left = `${Math.max(4, Math.min(furthest, left + width / 2 - tip.offsetWidth / 2))}px`;
    tip.style.top = `${bottom + 6}px`;
  }
  function hide() {
    clearTimeout(timer);
    tip.hidden = true;
  }

  for (const tool of toolbar.querySelectorAll("[data-tip]")) {
    tool.addEventListener("pointerenter", event => { if (event.pointerType === "mouse") show(tool); });
    tool.addEventListener("pointerleave", event => { if (event.pointerType === "mouse") hide(); });
    tool.addEventListener("focusin", event => { if (event.target.matches(":focus-visible")) show(tool); });
    tool.addEventListener("focusout", hide);
    tool.addEventListener("click", event => {
      hide();
      // A finger can't point without pressing, so it sees the name after the press.
      if (event.pointerType !== "touch" || tool.querySelector("select")) return;
      show(tool);
      timer = setTimeout(hide, 1500);
    });
  }
  addEventListener("keydown", event => { if (event.key === "Escape") hide(); });
}
