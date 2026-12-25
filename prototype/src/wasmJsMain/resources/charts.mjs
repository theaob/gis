// The panel for nautical charts, and the one with what was clicked on a chart. Chart files bring their own texts, so
// they are only ever set as text, never as HTML.

function make(tag, properties = {}, ...children) {
  const node = Object.assign(document.createElement(tag), properties);
  node.append(...children);
  return node;
}

/** Fills `panel`, which `button` shows and hides, and `details` for `map`, the module of the prototype. */
export function createCharts(map, panel, button, details) {
  const file = make("input", { type: "file", multiple: true, hidden: true });
  const open = make("button", { textContent: "Open charts" });
  const example = make("button", { textContent: "Show example" });
  const remove = make("button", { textContent: "Remove all" });
  const state = make("p");
  state.setAttribute("role", "status");
  const problem = make("p", { className: "problem", hidden: true });
  problem.setAttribute("role", "alert");
  const settings = make("div", { className: "settings" });
  panel.append(
    make("h2", { textContent: "Nautical charts" }), make("div", { className: "row" }, open, example, remove, file),
    state, problem, settings, make("p", { className: "notice", textContent: map.chartsNotice() }),
  );

  /** What shows the current value of each setting again. */
  const refresh = [];
  function choice(name, setting) {
    const select = make("select", {}, ...map.chartChoices(setting).split("\n").map((text, index) => new Option(text, index)));
    select.onchange = () => map.changeChart(setting, Number(select.value));
    refresh.push(() => select.value = map.chartSetting(setting));
    settings.append(make("label", {}, make("span", { textContent: name }), select));
  }
  function toggle(name, setting) {
    const box = make("input", { type: "checkbox" });
    box.onchange = () => map.changeChart(setting, box.checked ? 1 : 0);
    refresh.push(() => box.checked = map.chartSetting(setting) > 0);
    settings.append(make("label", { className: "toggle" }, box, name));
  }
  choice("Colours", "palette");
  choice("Detail", "detail");
  const depth = make("input", { type: "number", min: 0, max: 1000, step: "any" });
  depth.onchange = () => {
    if (!Number.isNaN(depth.valueAsNumber)) map.changeChart("safety", depth.valueAsNumber);
    depth.value = map.chartSetting("safety");
  };
  refresh.push(() => { if (document.activeElement !== depth) depth.value = map.chartSetting("safety"); });
  settings.append(make("label", {}, make("span", { textContent: "Safety depth, m" }), depth));
  toggle("Soundings", "soundings");
  toggle("Names and lights", "texts");
  toggle("Depths in feet", "feet");

  function openFiles(files) {
    if (panel.hidden) button.click();
    for (const file of files) map.addChartFile(file.name, file);
    map.openCharts();
  }
  open.onclick = () => file.click();
  file.onchange = () => {
    if (file.files.length) openFiles([...file.files]);
    // Allows the same file to be chosen again.
    file.value = "";
  };
  example.onclick = async () => {
    example.disabled = true;
    problem.hidden = true;
    try {
      const response = await fetch("charts/example.zip");
      if (!response.ok) throw new Error(`error ${response.status}`);
      openFiles([new File([await response.blob()], "example.zip")]);
    } catch (error) {
      problem.textContent = `The example could not be loaded: ${error.message}`;
      problem.hidden = false;
    }
    example.disabled = false;
  };
  remove.onclick = () => map.removeCharts();

  let shown = -1, shownObjects = "";
  function showObjects() {
    const text = map.chartObjects();
    if (text === shownObjects) return;
    shownObjects = text;
    details.hidden = !text;
    if (!text) return details.replaceChildren();
    const things = [];
    for (const line of text.split("\n")) {
      const [name, value] = line.split("\t");
      if (value === undefined) {
        const rows = make("dl");
        // The first thing is what was most likely meant.
        things.push({ rows, node: make("details", { open: !things.length }, make("summary", { textContent: name }), rows) });
      } else {
        things.at(-1).rows.append(make("div", {}, make("dt", { textContent: name }), make("dd", { textContent: value })));
      }
    }
    const close = make("button", { textContent: "Close" });
    close.onclick = () => map.clearChartObjects();
    details.replaceChildren(make("h2", { textContent: "On the chart here" }), make("div", { className: "things" }, ...things.map(thing => thing.node)), close);
  }

  button.disabled = false;
  button.onclick = () => {
    panel.hidden = !panel.hidden;
    button.setAttribute("aria-pressed", !panel.hidden);
  };

  return {
    open: openFiles,
    /** Call it in each frame. */
    update() {
      const version = map.chartsVersion();
      if (version === shown) return;
      shown = version;
      state.textContent = map.chartsText() || "Open S-57 or S-101 charts (.000 files with their updates), S-102 depth grids (.h5), or a ZIP file with them.";
      problem.textContent = map.chartsProblem();
      problem.hidden = !problem.textContent;
      remove.hidden = map.chartCount() === 0;
      refresh.forEach(show => show());
      showObjects();
    },
    /** While the speed is measured, nobody can change the map. */
    pause(on) { panel.inert = details.inert = on; },
  };
}
