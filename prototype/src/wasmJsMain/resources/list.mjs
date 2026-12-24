// Draws the item list. Which rows and columns there are is decided in Kotlin, by ItemTable. This file
// only puts the rows that are in sight on the page, so the length of the list makes no difference.

// Pixels. A longer title makes its column wider, see `widthOf`.
const WIDTHS = { text: 120, choice: 104, number: 104 };
// Browsers limit how high an element can be. A longer list scrolls in larger steps.
const MAX_HEIGHT = 8e6;
const PAINT_MILLIS = 250, REFRESH_MILLIS = 500;
// Rows stay where they are for this long after the pointer moved over them, so that a click never
// lands on another item.
const HOLD_MILLIS = 1000;
const CROSSHAIR = `<svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true"><circle cx="8" cy="8" r="4.5"/><path d="M8 0v5M8 11v5M0 8h5M11 8h5"/></svg>`;

/** Room for the cells, and for the title with its sort mark. */
const widthOf = ({ kind, title }) => Math.max(WIDTHS[kind], title.length * 8 + 34);

function make(tag, properties = {}, ...children) {
  const node = Object.assign(document.createElement(tag), properties);
  node.append(...children);
  return node;
}

const store = {
  get(key) { try { return localStorage.getItem(`aob-gis-${key}`); } catch { return null; } },
  set(key, value) { try { localStorage.setItem(`aob-gis-${key}`, value); } catch { /* Private windows can refuse. */ } },
};

/** Fills `panel` with the list of `map`, the module of the prototype. `button` shows and hides it. */
export function createList(map, panel, button) {
  const number = value => value.toLocaleString("en");
  const rowHeight = matchMedia("(pointer: coarse)").matches ? 40 : 30;
  panel.style.setProperty("--list-row", `${rowHeight}px`);

  const search = make("input", { type: "search", placeholder: "Search", title: "Search names, sides and types", autocomplete: "off" });
  search.setAttribute("aria-label", "Search names, sides and types");
  const chooser = make("button", { textContent: "Columns" });
  const titles = make("div", { className: "list-line" });
  titles.setAttribute("role", "row");
  const head = make("div", { className: "list-head" }, titles);
  const rows = make("div", { className: "list-rows", tabIndex: 0 });
  rows.setAttribute("role", "rowgroup");
  rows.setAttribute("aria-label", "Items. Arrow keys highlight an item, Enter centres the map on it.");
  const empty = make("p", { className: "list-empty", textContent: "No item matches the filters.", hidden: true });
  rows.append(empty);
  const table = make("div", { className: "list-table" }, head, rows);
  table.setAttribute("role", "grid");
  table.setAttribute("aria-multiselectable", "true");
  const scroll = make("div", { className: "list-scroll" }, table);
  const status = make("p", { className: "list-status" });
  status.setAttribute("role", "status");
  const center = make("button", { textContent: "Centre", title: "Centre the map on the highlighted items" });
  const all = make("button", { textContent: "Highlight all", title: "Highlight all items in the list" });
  const none = make("button", { textContent: "Clear", title: "Clear highlights" });
  const unfilter = make("button", { textContent: "✕", title: "Clear search and filters", hidden: true });
  unfilter.setAttribute("aria-label", unfilter.title);
  const filterButton = make("button", { textContent: "Filters" });
  const closeDrawer = make("button", { textContent: "Close" });
  const filters = make("div");
  const drawer = make("section", { className: "list-drawer", id: "list-drawer", hidden: true },
    make("div", { className: "list-drawer-head" }, make("h2", { textContent: "Filters" }), closeDrawer), filters);
  drawer.setAttribute("aria-label", "Column filters");
  filterButton.setAttribute("aria-controls", drawer.id);
  const edge = make("div", { className: "list-edge", tabIndex: 0 });
  edge.setAttribute("role", "separator");
  edge.setAttribute("aria-orientation", "vertical");
  edge.setAttribute("aria-label", "Width of the list");
  panel.append(
    make("div", { className: "list-tools" }, search, filterButton, unfilter, chooser, center, all, none),
    make("div", { className: "list-main" }, scroll, drawer), status, edge,
  );

  let paused = false, stale = true, lastRefresh = 0, lastPointer = -Infinity, message = "", messageUntil = 0;
  const say = text => {
    message = text;
    messageUntil = performance.now() + 4000;
    paint();
  };

  // Columns: their titles and filter fields are made once, and put in place for each layout.

  const columns = new Map(map.listColumns().split("\n").map(line => {
    const [id, title, kind, ...choices] = line.split("\t");
    return [id, { id, title, kind, choices, filtered: false }];
  }));
  let layout = [];

  for (const column of columns.values()) {
    const arrow = make("span");
    arrow.setAttribute("aria-hidden", "true");
    const sort = make("button", { title: "Click to sort by this column, drag to move it" }, column.title, arrow);
    column.arrow = arrow;
    column.titleCell = make("div", { className: `list-title ${column.kind}` }, sort);
    column.titleCell.setAttribute("role", "columnheader");
    sort.onclick = () => {
      if (dragEnded) return;
      map.sortList(column.id);
      changed();
      scroll.scrollTop = 0;
    };
    sort.onpointerdown = event => startDrag(event, column, sort);
    if (column.kind === "choice") addChoiceFilter(column); else addTextFilter(column);
  }

  function addTextFilter(column) {
    const field = make("input", { placeholder: column.kind === "number" ? "> 10" : "Contains", autocomplete: "off" });
    if (column.kind === "number") field.title = "Such as > 500, <= 20, 100-250 or 12";
    field.oninput = () => {
      const understood = map.filterList(column.id, field.value);
      field.setAttribute("aria-invalid", !understood);
      column.filtered = understood && field.value.trim() !== "";
      field.classList.toggle("on", column.filtered);
      messageUntil = 0;
      changed();
      if (!understood) say(`${column.title}: type > 500, <= 20, 100-250 or 12`);
    };
    column.clear = () => {
      field.value = "";
      field.removeAttribute("aria-invalid");
      field.classList.remove("on");
      column.filtered = false;
    };
    column.filterField = make("label", { className: "list-filter" }, column.title, field);
  }

  function addChoiceFilter(column) {
    const group = make("fieldset", { className: "list-filter" }, make("legend", { textContent: column.title }));
    const boxes = column.choices.map(choice => {
      const box = make("input", { type: "checkbox" });
      group.append(make("label", {}, box, choice));
      return box;
    });
    group.onchange = () => {
      const chosen = boxes.flatMap((box, i) => box.checked ? [i] : []);
      map.filterListChoices(column.id, chosen.join());
      column.filtered = chosen.length > 0 && chosen.length < boxes.length;
      changed();
    };
    column.clear = () => {
      boxes.forEach(box => box.checked = false);
      column.filtered = false;
    };
    column.filterField = group;
  }

  function attachPopup(opener, popup, prepare = () => {}) {
    panel.append(popup);
    opener.popoverTargetElement = popup;
    popup.addEventListener("beforetoggle", event => { if (event.newState === "open") prepare(); });
    popup.addEventListener("toggle", event => {
      if (event.newState !== "open") return;
      const at = opener.getBoundingClientRect();
      popup.style.left = `${Math.max(8, Math.min(at.left, innerWidth - popup.offsetWidth - 8))}px`;
      popup.style.top = `${Math.max(8, Math.min(at.bottom + 4, innerHeight - popup.offsetHeight - 8))}px`;
    });
  }

  function applyLayout() {
    layout = map.listLayout().split(",").map(id => columns.get(id));
    for (const column of columns.values()) if (!layout.includes(column)) column.clear();
    panel.style.setProperty("--list-columns", layout.map(column => `minmax(${widthOf(column)}px, 1fr)`).join(" "));
    table.style.minWidth = `${layout.reduce((sum, column) => sum + widthOf(column), 36)}px`;
    titles.replaceChildren(make("div"), ...layout.map(column => column.titleCell));
    filters.replaceChildren(...layout.map(column => column.filterField));
    table.setAttribute("aria-colcount", layout.length);
    // The cells of the rows no longer fit.
    for (const row of pool) row.node.remove();
    pool.length = 0;
    changed();
  }

  function saveLayout() {
    store.set("columns", map.listLayout());
    applyLayout();
  }

  const popup = make("div", { className: "list-popup", popover: "auto" });
  function fillChooser() {
    const hidden = [...columns.values()].filter(column => !layout.includes(column));
    const lines = [...layout, ...hidden].map(column => {
      const shown = layout.includes(column), index = layout.indexOf(column);
      const box = make("input", { type: "checkbox", checked: shown });
      // A list without columns would be of no use.
      box.disabled = shown && layout.length === 1;
      box.onchange = () => {
        map.showListColumn(column.id, box.checked);
        update(column.id, "input");
      };
      const mover = (text, label, by) => {
        const move = make("button", { textContent: text });
        move.setAttribute("aria-label", `Move ${column.title} ${label}`);
        move.disabled = !shown || index + by < 0 || index + by >= layout.length;
        move.onclick = () => {
          map.moveListColumn(column.id, index + by);
          update(column.id, by < 0 ? "button" : "button:last-child");
        };
        return move;
      };
      const line = make("div", {}, make("label", {}, box, column.title), mover("↑", "left", -1), mover("↓", "right", 1));
      line.dataset.id = column.id;
      return line;
    });
    const reset = make("button", { textContent: "Reset columns" });
    reset.onclick = () => {
      map.resetListLayout();
      saveLayout();
      fillChooser();
    };
    popup.replaceChildren(...lines, reset);
  }
  function update(id, focused) {
    saveLayout();
    fillChooser();
    // The line was made again, so the keyboard goes back to where it was.
    const line = popup.querySelector(`[data-id="${id}"]`);
    (line.querySelector(`${focused}:not(:disabled)`) ?? line.querySelector("input")).focus();
  }
  attachPopup(chooser, popup, fillChooser);

  // Dragging a title moves its column.

  let dragEnded = false;
  function startDrag(event, column, handle) {
    dragEnded = false;
    if (event.button !== 0) return;
    const startX = event.clientX;
    let target = -1;
    handle.setPointerCapture(event.pointerId);
    const unmark = () => layout.forEach(({ titleCell }) => titleCell.classList.remove("before", "after", "dragged"));
    handle.onpointermove = move => {
      if (target < 0 && Math.abs(move.clientX - startX) < 6) return;
      const middles = layout.map(({ titleCell }) => {
        const box = titleCell.getBoundingClientRect();
        return (box.left + box.right) / 2;
      });
      target = middles.filter(middle => middle < move.clientX).length;
      unmark();
      column.titleCell.classList.add("dragged");
      if (target < layout.length) layout[target].titleCell.classList.add("before");
      else layout[target - 1].titleCell.classList.add("after");
    };
    const stop = moved => {
      handle.onpointermove = handle.onpointerup = handle.onpointercancel = null;
      unmark();
      if (target < 0) return;
      dragEnded = true;
      const from = layout.indexOf(column);
      if (!moved || from < 0) return;
      // Taking the column out moves the ones after it one place to the left.
      map.moveListColumn(column.id, target > from ? target - 1 : target);
      saveLayout();
    };
    handle.onpointerup = () => stop(true);
    handle.onpointercancel = () => stop(false);
  }

  // Rows. Elements are used again for other items while the list scrolls.

  const pool = [];
  function rowElement(index) {
    if (index < pool.length) return pool[index];
    const button = make("button", { className: "list-center", tabIndex: -1, title: "Centre on map" });
    button.innerHTML = CROSSHAIR;
    const cells = layout.map(({ kind }) => make("span", { className: kind }));
    const node = make("div", { className: "list-line list-row", id: `list-row-${index}` }, button, ...cells);
    node.setAttribute("role", "row");
    cells.forEach(cell => cell.setAttribute("role", "gridcell"));
    const row = { node, button, cells, texts: [], item: -1 };
    node.onclick = event => {
      if (event.target.closest("button")) return centre(row.item);
      map.pickItem(row.item, event.ctrlKey || event.metaKey, event.shiftKey);
      paint();
    };
    node.ondblclick = event => { if (!event.target.closest("button")) centre(row.item); };
    rows.append(node);
    pool.push(row);
    return row;
  }

  /** Room for rows, below the titles. */
  const pageHeight = () => Math.max(rowHeight, scroll.clientHeight - head.offsetHeight);

  function paint() {
    if (panel.hidden || paused) return;
    const count = map.listRowCount(), page = pageHeight();
    const height = Math.min(count * rowHeight, MAX_HEIGHT);
    rows.style.height = `${Math.max(height, page)}px`;
    // In a list that is not cut short, this is the same as scrollTop / rowHeight.
    const steps = Math.max(1, height - page);
    const top = Math.min(1, scroll.scrollTop / steps) * Math.max(0, count - page / rowHeight);
    const first = Math.floor(top);
    const offset = Math.min(scroll.scrollTop, Math.max(0, height - page)) - (top - first) * rowHeight;
    const text = count ? map.listRows(first, Math.ceil(page / rowHeight) + 1) : "";
    const lines = text ? text.split("\n") : [];
    const current = map.currentItem();
    let active = "";
    lines.forEach((line, i) => {
      const [item, picked, ...texts] = line.split("\t");
      const row = rowElement(i);
      row.item = Number(item);
      row.node.hidden = false;
      row.node.style.display = "";
      row.node.style.transform = `translateY(${offset + i * rowHeight}px)`;
      row.node.setAttribute("aria-selected", picked === "1");
      row.node.setAttribute("aria-rowindex", first + i + 1);
      row.node.classList.toggle("current", row.item === current);
      if (row.item === current) active = row.node.id;
      row.cells.forEach((cell, c) => {
        if (row.texts[c] !== texts[c]) cell.textContent = row.texts[c] = texts[c];
      });
    });
    for (let i = lines.length; i < pool.length; i++) pool[i].node.style.display = "none";
    if (active) rows.setAttribute("aria-activedescendant", active); else rows.removeAttribute("aria-activedescendant");
    table.setAttribute("aria-rowcount", count);
    empty.hidden = count > 0;

    // The filters can be out of sight, so the button and the titles tell which ones are on.
    const filterCount = layout.filter(column => column.filtered).length;
    const filtered = search.value.trim() !== "" || filterCount > 0;
    const caption = filterCount ? `Filters (${filterCount})` : "Filters";
    if (filterButton.textContent !== caption) filterButton.textContent = caption;
    const picked = map.pickedCount();
    const total = `${number(count)} ${filtered ? "matching " : ""}${count === 1 ? "item" : "items"}`;
    const next = performance.now() < messageUntil ? message : picked ? `${total}, ${number(picked)} highlighted` : total;
    if (status.textContent !== next) status.textContent = next;
    center.disabled = none.disabled = picked === 0;
    all.disabled = count === 0;
    unfilter.hidden = !filtered;
    const sorted = map.listSort();
    for (const column of layout) {
      const direction = sorted === column.id ? "ascending" : sorted === `-${column.id}` ? "descending" : "none";
      column.titleCell.setAttribute("aria-sort", direction);
      column.titleCell.classList.toggle("sorted", direction !== "none");
      column.titleCell.classList.toggle("filtered", column.filtered);
      const arrow = { ascending: "▲", descending: "▼", none: "↕" }[direction];
      if (column.arrow.textContent !== arrow) column.arrow.textContent = arrow;
    }
  }

  // A long list is worked out in parts, a few milliseconds in each frame, so that the map keeps moving.
  let refreshing = false;
  function refresh(millis = 4) {
    stale = false;
    const done = map.refreshList(millis);
    if (done) lastRefresh = performance.now();
    if (!done && !refreshing) requestAnimationFrame(continueRefresh);
    refreshing = !done;
  }
  function continueRefresh() {
    refreshing = false;
    if (panel.hidden || paused) return stale = true;
    refresh();
    if (!refreshing) paint();
  }

  /** After a change by the user, which has to show at once. */
  function changed() {
    stale = true;
    if (panel.hidden || paused) return;
    refresh(12);
    paint();
  }

  setInterval(() => {
    if (panel.hidden || paused || refreshing || document.hidden) return;
    const now = performance.now();
    const held = now - lastPointer < HOLD_MILLIS && map.listRowCount() > 0;
    if (stale || (now - lastRefresh >= REFRESH_MILLIS && !held)) refresh();
    paint();
  }, PAINT_MILLIS);
  scroll.onscroll = paint;
  rows.onpointermove = rows.onpointerdown = () => lastPointer = performance.now();
  new ResizeObserver(paint).observe(scroll);

  function scrollToRow(row) {
    const count = map.listRowCount(), page = pageHeight(), height = Math.min(count * rowHeight, MAX_HEIGHT);
    const scale = Math.max(1, height - page) / Math.max(1, count - page / rowHeight);
    const top = scroll.scrollTop / scale, fits = page / rowHeight;
    if (row < top) scroll.scrollTop = row * scale;
    else if (row + 1 > top + fits) scroll.scrollTop = (row + 1 - fits) * scale;
  }

  function centre(item) {
    if (!map.centerItem(item)) say("This item is not on the map in this projection.");
  }

  center.onclick = () => {
    if (!map.centerPicked()) say("These items are not on the map in this projection.");
  };
  all.onclick = () => { map.pickAllItems(); paint(); };
  none.onclick = () => { map.clearPicked(); paint(); };
  unfilter.onclick = () => {
    search.value = "";
    map.clearListFilters();
    for (const column of columns.values()) column.clear();
    changed();
  };
  search.oninput = () => {
    map.searchList(search.value);
    changed();
  };

  rows.onkeydown = event => {
    if (event.target !== rows) return;
    const page = Math.max(1, Math.floor(pageHeight() / rowHeight) - 1);
    const steps = { ArrowUp: -1, ArrowDown: 1, PageUp: -page, PageDown: page, Home: -1e9, End: 1e9 }[event.key];
    if (steps) {
      const row = map.stepPicked(steps, event.shiftKey);
      if (row >= 0) scrollToRow(row);
    } else if (event.key === "Enter") {
      if (map.currentItem() >= 0) centre(map.currentItem());
    } else if (event.key === "Escape") {
      map.clearPicked();
    } else if (event.key === "a" && (event.ctrlKey || event.metaKey)) {
      map.pickAllItems();
    } else {
      return;
    }
    event.preventDefault();
    // Rows must not move away under the keyboard either.
    lastPointer = performance.now();
    paint();
  };

  function setWidth(width) {
    const next = Math.round(Math.max(280, Math.min(innerWidth * .7, width)));
    panel.style.setProperty("--list-width", `${next}px`);
    store.set("list-width", next);
  }
  edge.onpointerdown = event => edge.setPointerCapture(event.pointerId);
  edge.onpointermove = event => {
    if (edge.hasPointerCapture(event.pointerId)) setWidth(panel.getBoundingClientRect().right - event.clientX);
  };
  edge.onkeydown = event => {
    const by = { ArrowLeft: 40, ArrowRight: -40 }[event.key];
    if (by) setWidth(panel.offsetWidth + by);
  };

  function setDrawer(open) {
    drawer.hidden = !open;
    filterButton.setAttribute("aria-expanded", open);
    if (open) drawer.querySelector("input")?.focus(); else filterButton.focus();
  }
  filterButton.setAttribute("aria-expanded", false);
  filterButton.onclick = () => setDrawer(drawer.hidden);
  closeDrawer.onclick = () => setDrawer(false);
  drawer.onkeydown = event => { if (event.key === "Escape") setDrawer(false); };

  function setOpen(open) {
    panel.hidden = !open;
    button.setAttribute("aria-pressed", open);
    if (open) changed();
  }
  button.onclick = () => setOpen(panel.hidden);
  button.disabled = false;

  const width = Number(store.get("list-width"));
  if (width) setWidth(width);
  const saved = store.get("columns");
  if (saved) map.setListLayout(saved);
  applyLayout();
  setOpen(innerWidth > 1000);

  return {
    /** Highlights an item that was clicked on the map, and shows its row. */
    pick(item, event) {
      map.pickItem(item, event.ctrlKey || event.metaKey || event.shiftKey, false);
      if (panel.hidden) return;
      const row = map.listRowOf(item);
      if (row >= 0) scrollToRow(row);
      paint();
    },
    /** Shows what was picked on the map. */
    showPicked() {
      if (panel.hidden) return;
      const row = map.firstPickedRow();
      if (row >= 0) scrollToRow(row);
      paint();
    },
    /** The benchmark measures the map alone, at the full size of the window. */
    pause(on) {
      paused = on;
      button.disabled = on;
      panel.style.display = on ? "none" : "";
      if (!on) changed();
    },
  };
}
