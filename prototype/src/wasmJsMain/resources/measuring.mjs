// The panel for measuring distances and areas. The measuring itself happens in the drawing module.

const MODES = [
  ["LINE", "Distance", "Click for each point. Right-click or click the last one again to finish, Esc cancels."],
  ["POLYGON", "Area", "Click for each corner. Right-click or click the first one to finish, Esc cancels."],
  ["SELECT", "Change", "Click a measurement, then drag its points. Right-click a point to remove it."],
];

const STYLE = `
  #measuring {
    width: 300px; max-width: 100%; display: grid; gap: 10px; padding: 12px 16px;
    background: #12283ff2; border: 1px solid #37596b;
  }
  #measuring[hidden] { display: none; }
  #measuring h2 { margin: 0; font-size: 16px; }
  #measuring p { margin: 0; color: #b4cbd6; }
  #measuring .result { color: inherit; font-size: 18px; white-space: pre-line; font-variant-numeric: tabular-nums; }
  #measuring .result:empty { display: none; }
  #measuring .row { display: flex; flex-wrap: wrap; gap: 8px; }
  #measuring .modes { gap: 0; }
  #measuring .modes button { flex: 1; margin-right: -1px; }
  #measuring .row button { padding: 0 10px; }
  #measuring .row:not(.modes) button { flex: 1 0 auto; }
  #measuring select { flex: 1; min-width: 0; }
`;

/** Adds the panel. It has the same functions as the one for drawing. */
export function setupMeasuring(map, canvas, button, parent, ratio) {
  document.head.append(Object.assign(document.createElement("style"), { textContent: STYLE }));
  const panel = document.createElement("section");
  panel.id = "measuring";
  panel.hidden = true;
  panel.setAttribute("aria-label", "Measure");
  const units = map.measuringUnits().split("\n").map(line => {
    const at = line.indexOf(" ");
    return `<option value="${line.slice(0, at)}">${line.slice(at + 1)}</option>`;
  });
  panel.innerHTML = `
    <h2>Measure</h2>
    <div class="row modes" role="group" aria-label="What to measure">${MODES.map(([id, name]) =>
      `<button data-mode="${id}">${name}</button>`).join("")}</div>
    <p class="hint"></p>
    <p class="result"></p>
    <label>Units <select>${units.join("")}</select></label>
    <div class="row"><button data-key="UNDO">Undo</button><button data-key="REDO">Redo</button><button data-key="REMOVE">Delete</button><button data-do="clear">Clear all</button></div>`;
  parent.append(panel);

  const all = selector => [...panel.querySelectorAll(selector)];
  const one = selector => panel.querySelector(selector);
  all("[data-mode]").forEach(mode => mode.onclick = () => map.chooseMeasuringMode(mode.dataset.mode));
  all("[data-key]").forEach(key => key.onclick = () => map.measuringKey(key.dataset.key));
  one("[data-do=clear]").onclick = () => map.clearMeasuring();
  one("select").onchange = event => map.chooseMeasuringUnits(event.target.value);

  let active = false, shown = "";
  function setActive(on) {
    active = on;
    panel.hidden = !on;
    button.setAttribute("aria-pressed", on);
    map.setMeasuring(on);
    canvas.style.cursor = "";
    shown = "";
  }

  addEventListener("keydown", event => {
    if (!active || event.target.matches?.("input:not([type=range], [type=color])")) return;
    // A list keeps the keyboard after a choice, but has no use for Escape.
    if (event.key !== "Escape" && event.target.matches?.("select")) return;
    const key = event.key.toLowerCase(), command = event.ctrlKey || event.metaKey;
    if (command && key === "z") map.measuringKey(event.shiftKey ? "REDO" : "UNDO");
    else if (command && key === "y") map.measuringKey("REDO");
    else if (key === "enter" && JSON.parse(map.measuringState()).isDrawing) map.measuringKey("FINISH");
    else if (key === "escape") {
      if (!map.measuringKey("CANCEL")) setActive(false);
    } else if (key === "delete" || key === "backspace") map.measuringKey("REMOVE");
    else return;
    event.preventDefault();
  });

  function update() {
    if (!active) return;
    const text = map.measuringState();
    if (text === shown) return;
    shown = text;
    const state = JSON.parse(text);
    all("[data-mode]").forEach(mode => mode.setAttribute("aria-pressed", mode.dataset.mode === state.mode));
    one(".hint").textContent = MODES.find(([id]) => id === state.mode)[2];
    one(".result").textContent = state.result;
    one("select").value = state.units;
    one("[data-key=UNDO]").disabled = !state.canUndo;
    one("[data-key=REDO]").disabled = !state.canRedo;
    one("[data-key=REMOVE]").disabled = state.selected < 0;
    one("[data-do=clear]").disabled = state.count === 0;
    canvas.style.cursor = state.mode === "SELECT" ? "" : "crosshair";
  }

  const at = event => [event.offsetX * ratio(), event.offsetY * ratio()];
  return {
    get active() { return active; },
    setActive,
    update,
    /** Returns true if the drag belongs to the measuring. */
    down: event => map.measuringDown(...at(event), event.pointerType === "mouse" ? 7 : 18),
    move: event => map.measuringMove(...at(event)),
    up: event => map.measuringUp(...at(event)),
    cancel: () => map.measuringCancelPointer(),
  };
}
