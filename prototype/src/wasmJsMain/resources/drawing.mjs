// The panel with the drawing tools. The drawing itself happens in the map module.

const TOOLS = [
  ["SELECT", "Select", "M5 3l12 8-6 1-2 6z"],
  ["POINT", "Point", "M11 7a4 4 0 1 0 .1 0z"],
  ["LINE", "Line", "M3 17l6-9 4 5 6-9"],
  ["ARROW", "Arrow", "M3 18L18 4m-7 0h7v7"],
  ["POLYGON", "Polygon", "M4 8l7-5 8 6-3 10H6z"],
  ["RECTANGLE", "Rectangle", "M3 5h16v12H3z"],
  ["CIRCLE", "Circle", "M11 3a8 8 0 1 0 .1 0zM11 11h8"],
  ["ELLIPSE", "Ellipse", "M11 6c-5 0-9 2-9 5s4 5 9 5 9-2 9-5-4-5-9-5z"],
  ["SECTOR", "Sector", "M4 18L8 3a15 15 0 0 1 11 11z"],
  ["CORRIDOR", "Corridor", "M2 13l7-7 11 4M4 19l6-7 9 4"],
  ["FREEHAND_LINE", "Freehand line", "M3 15c3-12 6-10 7-4s4 7 9-6"],
  ["FREEHAND_AREA", "Freehand area", "M5 7c4-7 14-3 14 3s-6 4-8 7-8 0-8-4 1-4 2-6z"],
];
const HINTS = {
  SELECT: "Click a shape to change it. Drag its points, or drag the shape to move it. Right-click a point to remove it.",
  POINT: "Click where the point goes.",
  LINE: "Click for each point. Click the last one again to finish.",
  ARROW: "Click for each point. Click the last one again to finish.",
  POLYGON: "Click for each corner. Click the first one to close the area.",
  CORRIDOR: "Click for each point. Click the last one again to finish.",
  RECTANGLE: "Drag from corner to corner.",
  CIRCLE: "Drag from the centre to the edge.",
  ELLIPSE: "Drag from the centre outwards.",
  SECTOR: "Drag from the centre in the direction of the sector.",
  FREEHAND_LINE: "Drag along the line.",
  FREEHAND_AREA: "Drag around the area.",
};
const DASHES = [["SOLID", "Solid"], ["DASHED", "Dashed"], ["DOTTED", "Dotted"], ["DASH_DOT", "Dash and dot"]];
const PATTERNS = [
  ["SOLID", "Solid"], ["DIAGONAL", "Diagonal"], ["BACK_DIAGONAL", "Diagonal, other way"], ["CROSS", "Crossed"],
  ["HORIZONTAL", "Horizontal"], ["VERTICAL", "Vertical"], ["GRID", "Grid"], ["DOTS", "Dots"],
];

const STYLE = `
  #drawing {
    width: 300px; max-width: 100%; display: grid; gap: 10px; padding: 12px 16px;
    background: #12283ff2; border: 1px solid #37596b; overflow-y: auto; max-height: calc(100dvh - 170px);
  }
  #drawing[hidden] { display: none; }
  #drawing h2 { margin: 0; font-size: 16px; }
  #drawing p { margin: 0; color: #b4cbd6; }
  #drawing .tools { display: grid; grid-template-columns: repeat(6, 1fr); }
  #drawing .tools button { padding: 0; margin: 0 -1px -1px 0; display: grid; place-items: center; }
  #drawing svg { width: 22px; height: 22px; fill: none; stroke: currentColor; stroke-width: 1.8; stroke-linejoin: round; stroke-linecap: round; }
  #drawing .fields { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: 5px 12px; }
  #drawing label { display: contents; }
  #drawing select, #drawing input { width: 100%; min-width: 0; font: inherit; }
  #drawing input[type=color] { min-height: 32px; padding: 2px; border: 1px solid #37596b; background: none; }
  #drawing input[type=range] { min-height: 32px; margin: 0; accent-color: #80e0ff; }
  #drawing input[type=text] { min-height: 40px; padding: 0 10px; border: 1px solid #37596b; background: #0b1a24; color: inherit; }
  #drawing input:focus-visible { outline: 3px solid #ffd166; outline-offset: 1px; }
  #drawing .row { display: flex; flex-wrap: wrap; gap: 8px; }
  #drawing .row button { flex: 1 0 auto; padding: 0 10px; }
  #drawing .problem { color: #ffb4a2; overflow-wrap: anywhere; }
  @media (max-width: 600px) { #drawing { max-height: 45dvh; } }
`;

/**
 * Adds the button and the panel.
 * @param ratio gives the pixel ratio of the canvas.
 * @returns functions for the pointer, and `update` for each frame.
 */
export function setupDrawing(map, canvas, button, parent, ratio) {
  document.head.append(Object.assign(document.createElement("style"), { textContent: STYLE }));
  const options = list => list.map(([value, name]) => `<option value="${value}">${name}</option>`).join("");
  const panel = document.createElement("section");
  panel.id = "drawing";
  panel.hidden = true;
  panel.setAttribute("aria-label", "Draw shapes");
  panel.innerHTML = `
    <h2>Draw shapes</h2>
    <div class="tools" role="group" aria-label="Tools">${TOOLS.map(([id, name, path]) =>
      `<button data-tool="${id}" title="${name}" aria-label="${name}"><svg viewBox="0 0 22 22" aria-hidden="true"><path d="${path}"/></svg></button>`).join("")}</div>
    <p class="hint"></p>
    <div class="fields">
      <label data-for="text"><span>Text</span><input type="text" data-part="text" maxlength="60" autocomplete="off"></label>
      <label><span>Line</span><input type="color" data-part="line"></label>
      <label><span>Width</span><input type="range" data-part="width" min="0" max="12" step="0.5"></label>
      <label><span>Style</span><select data-part="dash">${options(DASHES)}</select></label>
      <label data-for="area"><span>Fill</span><input type="color" data-part="fill"></label>
      <label data-for="area"><span>Strength</span><input type="range" data-part="opacity" min="0" max="1" step="0.05"></label>
      <label data-for="area"><span>Pattern</span><select data-part="pattern">${options(PATTERNS)}</select></label>
    </div>
    <div class="row"><button data-do="undo">Undo</button><button data-do="redo">Redo</button><button data-do="remove">Delete</button></div>
    <div class="row"><button data-do="save">Save</button><button data-do="open">Open</button><button data-do="examples">Add examples</button></div>
    <p class="problem" role="alert" hidden></p>
    <input type="file" accept=".geojson,.json" hidden>`;
  parent.append(panel);

  const all = selector => [...panel.querySelectorAll(selector)];
  const one = selector => panel.querySelector(selector);
  const file = one("input[type=file]"), problem = one(".problem");
  let shown = -1, state = {};

  const actions = {
    undo: () => map.undoDrawing(),
    redo: () => map.redoDrawing(),
    remove: () => map.removeDrawing(),
    examples: () => map.addExampleShapes(),
    open: () => file.click(),
    save() {
      const url = URL.createObjectURL(new Blob([map.saveDrawing()], { type: "application/geo+json" }));
      Object.assign(document.createElement("a"), { href: url, download: "shapes.geojson" }).click();
      setTimeout(() => URL.revokeObjectURL(url), 10000);
    },
  };
  all("[data-tool]").forEach(tool => tool.onclick = () => {
    map.chooseDrawingTool(tool.dataset.tool);
    shown = -1;
  });
  all("[data-do]").forEach(action => action.onclick = () => {
    problem.hidden = true;
    actions[action.dataset.do]();
  });
  all("[data-part]").forEach(input => input.onchange = () => {
    if (input.dataset.part === "text") map.setDrawingText(input.value);
    else map.setDrawingStyle(input.dataset.part, input.value.replace("#", ""));
    shown = -1;
  });
  file.onchange = async () => {
    if (!file.files[0]) return;
    const message = map.openDrawing(await file.files[0].text());
    problem.textContent = message;
    problem.hidden = !message;
    file.value = "";
  };

  let active = false;
  function setActive(on) {
    active = on;
    panel.hidden = !on;
    button.setAttribute("aria-pressed", on);
    map.setDrawing(on);
    canvas.style.cursor = "";
    shown = -1;
  }
  button.onclick = () => setActive(!active);

  addEventListener("keydown", event => {
    if (!active || event.target.matches?.("input:not([type=range], [type=color]), select")) return;
    const key = event.key.toLowerCase(), command = event.ctrlKey || event.metaKey;
    if (command && key === "z") event.shiftKey ? map.redoDrawing() : map.undoDrawing();
    else if (command && key === "y") map.redoDrawing();
    else if (key === "enter" && state.isDrawing) map.finishDrawing();
    else if (key === "escape") map.cancelDrawing();
    else if (key === "delete" || key === "backspace") map.removeDrawing();
    else return;
    event.preventDefault();
    shown = -1;
  });
  canvas.addEventListener("contextmenu", event => {
    if (!active) return;
    event.preventDefault();
    map.removeDrawingPoint(event.offsetX * ratio(), event.offsetY * ratio());
  });

  function update() {
    if (!active || shown === map.drawingVersion()) return;
    shown = map.drawingVersion();
    state = JSON.parse(map.drawingState());
    all("[data-tool]").forEach(tool => tool.setAttribute("aria-pressed", tool.dataset.tool === state.tool));
    all("[data-part]").forEach(input => {
      if (input !== document.activeElement && input.dataset.part !== "text") input.value = state[input.dataset.part];
    });
    const text = one("[data-part=text]");
    if (text !== document.activeElement) text.value = map.drawingText();
    text.disabled = state.selected < 0;
    text.placeholder = state.selected < 0 ? "Select a shape first" : "";
    all("[data-for=area] [data-part]").forEach(input => input.disabled = !state.isArea);
    one(".hint").textContent = HINTS[state.tool];
    one("[data-do=undo]").disabled = !state.canUndo;
    one("[data-do=redo]").disabled = !state.canRedo;
    one("[data-do=remove]").disabled = state.selected < 0;
    one("[data-do=save]").disabled = state.count === 0;
    canvas.style.cursor = state.tool === "SELECT" ? "" : "crosshair";
  }

  const at = event => [event.offsetX * ratio(), event.offsetY * ratio()];
  return {
    get active() { return active; },
    setActive,
    update,
    /** Returns true if the drag belongs to the drawing. */
    down: event => map.drawingDown(...at(event), event.pointerType === "mouse" ? 7 : 18),
    move: event => map.drawingMove(...at(event)),
    up: event => map.drawingUp(...at(event)),
    cancel: () => map.drawingCancelPointer(),
  };
}
