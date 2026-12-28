// The names of the tools in the toolbar, which only have icons, and the menus that hold the tools on a phone.

/** Lets the buttons with the class `tool-menu` open the group of tools after them. The styles show them only on phones. */
export function setupMenus(toolbar) {
  const menus = [...toolbar.querySelectorAll(".tool-menu")];
  const isOpen = menu => menu.getAttribute("aria-expanded") === "true";
  const close = () => menus.forEach(menu => menu.setAttribute("aria-expanded", false));

  for (const tool of toolbar.querySelectorAll(".tool")) {
    const name = document.createElement("span");
    name.className = "tool-name";
    name.ariaHidden = "true";
    name.append(tool.dataset.name ?? tool.dataset.tip);
    if (tool.querySelector("select")) name.append(document.createElement("small"));
    tool.append(name);
  }
  for (const menu of menus) {
    const group = menu.nextElementSibling;
    menu.addEventListener("click", () => {
      const opens = !isOpen(menu);
      close();
      menu.setAttribute("aria-expanded", opens);
      // The map can change a choice by itself, but not while its menu is open.
      for (const select of group.querySelectorAll("select")) {
        select.parentElement.querySelector("small").textContent = select.selectedOptions[0]?.textContent ?? "";
      }
    });
    // The menu covers the map, so it closes after each choice.
    group.addEventListener("click", event => { if (event.target.closest("button")) close(); });
    group.addEventListener("change", close);
  }
  addEventListener("pointerdown", event => { if (!toolbar.contains(event.target)) close(); });
  addEventListener("keydown", event => {
    const menu = menus.find(isOpen);
    if (event.key !== "Escape" || !menu) return;
    close();
    if (menu.offsetWidth) menu.focus();
  });
}

/** `tip` is the element for the names. A tool has its name in `data-tip`. */
export function setupTips(toolbar, tip) {
  let timer = 0;

  function show(tool) {
    clearTimeout(timer);
    // On a phone, the menu shows the name already, or has closed.
    if (tool.querySelector(".tool-name")?.offsetWidth || !tool.offsetWidth) return;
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
