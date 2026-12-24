// Draws the layer list. The order and the settings are kept in Kotlin, by LayerList and the map.

const REFRESH_MILLIS = 200;
const HANDLE = `<svg width="14" height="14" viewBox="0 0 14 14" fill="currentColor" aria-hidden="true"><path d="M3 1h3v3H3zM8 1h3v3H8zM3 5.5h3v3H3zM8 5.5h3v3H8zM3 10h3v3H3zM8 10h3v3H8z"/></svg>`;

function make(tag, properties = {}, ...children) {
  const node = Object.assign(document.createElement(tag), properties);
  node.append(...children);
  return node;
}

/** Fills `panel` with the layers of `map`, the module of the prototype. `button` shows and hides it. */
export function createLayers(map, panel, button) {
  const list = make("ol");
  panel.append(
    make("div", { className: "layer-head" },
      make("h2", { textContent: "Layers" }), make("span", { textContent: "Opacity" }), make("span", { textContent: "Zoom" })),
    list,
  );

  /** The rows by the numbers of their layers. */
  const rows = new Map();
  let shown = "", lastRefresh = 0;
  const change = action => (...values) => {
    action(...values);
    refresh();
  };

  function createRow(number) {
    const handle = make("button", { className: "layer-handle", innerHTML: HANDLE, title: "Drag to change the order, or press the up and down arrow keys" });
    const visible = make("input", { type: "checkbox" });
    const name = make("span");
    const opacity = make("input", { type: "range", min: 0, max: 100 });
    const percent = make("output");
    const zoom = make("button", { title: "Zoom levels at which the layer is shown" });
    const levels = none => {
      const select = make("select", {}, new Option(none, 0));
      for (let level = 1; level <= map.lastZoomLevel(); level++) select.add(new Option(level, level));
      return select;
    };
    const first = levels("any"), last = levels("any"), now = make("p");
    const remove = make("button", { textContent: "Remove layer", className: "layer-remove" }), note = make("p", { className: "layer-note" });
    const range = make("div", { className: "layer-zoom", id: `layer-zoom-${number}`, hidden: true },
      make("label", {}, "From zoom", first), make("label", {}, "to", last), remove, now);
    zoom.setAttribute("aria-controls", range.id);
    zoom.setAttribute("aria-expanded", false);
    const node = make("li", {},
      make("div", { className: "layer-line" }, handle, make("label", {}, visible, name), opacity, percent, zoom), note, range);

    visible.onchange = change(() => map.showLayer(number, visible.checked));
    opacity.oninput = change(() => map.setLayerOpacity(number, Number(opacity.value)));
    first.onchange = change(() => map.setFirstZoom(number, Number(first.value)));
    last.onchange = change(() => map.setLastZoom(number, Number(last.value)));
    remove.onclick = change(() => map.removeLayer(number));
    zoom.onclick = () => {
      range.hidden = !range.hidden;
      zoom.setAttribute("aria-expanded", !range.hidden);
      showZoom();
    };
    handle.onpointerdown = event => {
      if (event.button !== 0) return;
      dragged = number;
      // The list keeps the pointer, because the row itself moves.
      list.setPointerCapture(event.pointerId);
      node.classList.add("dragged");
    };
    handle.onkeydown = event => {
      const step = { ArrowUp: -1, ArrowDown: 1 }[event.key];
      if (!step) return;
      event.preventDefault();
      const row = [...list.children].indexOf(node) + step;
      if (row < 0 || row >= list.children.length) return;
      map.moveLayer(number, row);
      refresh();
      node.scrollIntoView({ block: "nearest" });
    };

    function show([, title, isVisible, share, from, to, isShown, canRemove, about]) {
      name.textContent = name.title = title;
      handle.setAttribute("aria-label", `Move ${title}`);
      opacity.setAttribute("aria-label", `Opacity of ${title}`);
      visible.checked = isVisible === "1";
      if (opacity.value !== share) opacity.value = share;
      percent.textContent = `${share}%`;
      first.value = from;
      last.value = to;
      const text = from === "0" && to === "0" ? "All" : from === "0" ? `≤ ${to}` : to === "0" ? `≥ ${from}` : `${from}–${to}`;
      zoom.textContent = text;
      zoom.setAttribute("aria-label", `Zoom levels of ${title}: ${text}`);
      node.classList.toggle("off", isShown !== "1");
      remove.hidden = canRemove !== "1";
      note.textContent = about;
      note.hidden = !about;
    }
    return { node, range, now, show };
  }

  let dragged = -1;
  list.onpointermove = event => {
    if (dragged < 0) return;
    const nodes = [...list.children], from = nodes.indexOf(rows.get(dragged)?.node);
    if (from < 0) return;
    // A row changes places with its neighbour when the pointer reaches the middle of it.
    const middle = node => { const { top, height } = node.getBoundingClientRect(); return top + height / 2; };
    let to = from;
    while (to > 0 && event.clientY < middle(nodes[to - 1])) to--;
    while (to < nodes.length - 1 && event.clientY > middle(nodes[to + 1])) to++;
    if (to === from) return;
    map.moveLayer(dragged, to);
    refresh();
  };
  list.onlostpointercapture = () => {
    rows.get(dragged)?.node.classList.remove("dragged");
    dragged = -1;
  };

  function refresh() {
    showZoom();
    const text = map.layerList();
    if (text === shown) return;
    shown = text;
    const lines = text ? text.split("\n").map(line => line.split("\t")) : [];
    const numbers = new Set(lines.map(([number]) => Number(number)));
    for (const [number, row] of rows) {
      if (numbers.has(number)) continue;
      row.node.remove();
      rows.delete(number);
    }
    const focused = document.activeElement;
    lines.forEach((line, index) => {
      const number = Number(line[0]);
      if (!rows.has(number)) rows.set(number, createRow(number));
      const row = rows.get(number);
      row.show(line);
      if (list.children[index] !== row.node) list.insertBefore(row.node, list.children[index] ?? null);
    });
    // An element that moves loses the keyboard.
    if (list.contains(focused) && document.activeElement !== focused) focused.focus();
  }

  function showZoom() {
    const text = `The map is at zoom ${map.zoomLevel().toFixed(1)}.`;
    for (const { range, now } of rows.values()) if (!range.hidden && now.textContent !== text) now.textContent = text;
  }

  button.disabled = false;
  button.onclick = () => {
    panel.hidden = !panel.hidden;
    button.setAttribute("aria-pressed", !panel.hidden);
    if (!panel.hidden) refresh();
  };

  return {
    /** Call it in each frame. */
    update(time) {
      if (panel.hidden || time - lastRefresh < REFRESH_MILLIS) return;
      lastRefresh = time;
      refresh();
    },
    /** While the speed is measured, nobody can change the layers. */
    pause(on) { panel.inert = on; },
  };
}
