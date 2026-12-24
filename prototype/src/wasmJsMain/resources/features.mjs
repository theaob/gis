// The panel for data from a server (WFS), and the one with the properties of a clicked feature. Servers choose
// all of these texts, so they are only ever set as text, never as HTML.

function make(tag, properties = {}, ...children) {
  const node = Object.assign(document.createElement(tag), properties);
  node.append(...children);
  return node;
}

/** From this number of layers on, the list can be searched. */
const SEARCH_FROM = 8;

/** Fills `panel`, which `button` shows and hides, and `details` for `map`, the module of the prototype. */
export function createFeatures(map, panel, button, details) {
  const address = make("input", { type: "text", inputMode: "url", placeholder: "https://example.com/geoserver/wfs", autocomplete: "off", spellcheck: false });
  address.setAttribute("aria-label", "Address of a WFS server");
  const connect = make("button", { textContent: "Connect" });
  const form = make("form", {}, address, connect);
  const state = make("p", { textContent: "Enter the address of a WFS server to see what it offers." });
  state.setAttribute("role", "status");
  const search = make("input", { type: "search", placeholder: "Search", hidden: true });
  search.setAttribute("aria-label", "Search the data of this server");
  const list = make("ul");
  panel.append(make("h2", { textContent: "Data from a server" }), form, state, search, list);

  form.onsubmit = event => {
    event.preventDefault();
    map.connectService(address.value);
  };

  /** The rows of the list, in the order of the server. */
  let rows = [], shownTypes = "", shownFeature = "", shown = -1;

  function showState() {
    const [kind, text, version] = map.serviceState().split("\t");
    connect.disabled = kind === "connecting";
    state.classList.toggle("problem", kind === "problem");
    if (kind === "connecting") state.textContent = "Connecting";
    else if (kind === "problem") state.textContent = text;
    else if (kind === "connected") state.textContent = `${text || "Connected"}, WFS ${version}`;
  }

  function showTypes() {
    const types = map.serviceTypes();
    if (types === shownTypes) return;
    shownTypes = types;
    const lines = types ? types.split("\n").map(line => line.split("\t")) : [];
    // Only the buttons change while the server stays the same, so that the list keeps its place.
    if (lines.length !== rows.length || lines.some(([, name], i) => rows[i].name !== name)) {
      search.value = "";
      search.hidden = lines.length < SEARCH_FROM;
      rows = lines.map(([title, name, description, isReadable], index) => {
        const toggle = make("button");
        toggle.onclick = () => rows[index].isAdded ? map.removeFeatures(index) : map.addFeatures(index);
        const about = isReadable === "1" ? description || name : "Only in formats that can't be read yet";
        const node = make("li", { title: description || name }, make("div", {}, make("span", { textContent: title }), make("p", { textContent: about })), toggle);
        return { node, toggle, name, title, text: `${title} ${name} ${description}`.toLowerCase() };
      });
      list.replaceChildren(...rows.map(row => row.node));
    }
    lines.forEach(([title, , , isReadable, isAdded], index) => {
      const row = rows[index];
      row.isAdded = isAdded === "1";
      row.toggle.textContent = row.isAdded ? "Remove" : "Add";
      row.toggle.setAttribute("aria-label", `${row.toggle.textContent} ${title}`);
      row.toggle.disabled = isReadable !== "1";
    });
  }
  search.oninput = () => {
    const wanted = search.value.trim().toLowerCase();
    for (const row of rows) row.node.hidden = !row.text.includes(wanted);
  };

  function showFeature() {
    const text = map.pickedFeature();
    if (text === shownFeature) return;
    shownFeature = text;
    details.hidden = !text;
    if (!text) return details.replaceChildren();
    const [[title, layer], ...properties] = text.split("\n").map(line => line.split("\t"));
    const close = make("button", { textContent: "Close" });
    close.onclick = () => map.clearFeature();
    details.replaceChildren(
      make("h2", { textContent: title }), make("p", { textContent: layer }),
      make("dl", {}, ...properties.map(([name, value]) => make("div", {}, make("dt", { textContent: name }), make("dd", { textContent: value })))),
      close,
    );
  }

  button.disabled = false;
  button.onclick = () => {
    panel.hidden = !panel.hidden;
    button.setAttribute("aria-pressed", !panel.hidden);
    if (!panel.hidden) address.focus();
  };

  return {
    /** Call it in each frame. */
    update() {
      const version = map.featuresVersion();
      if (version === shown) return;
      shown = version;
      showState();
      showTypes();
      showFeature();
    },
    /** While the speed is measured, nobody can change the map. */
    pause(on) { panel.inert = details.inert = on; },
  };
}
