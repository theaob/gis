// The panel for highlighting the items in an area of the map. The outline is drawn in the map module.

const TOOLS = [["BOX", "Box", "rectangle"], ["CIRCLE", "Circle", "circle"], ["POLYGON", "Polygon", "polygon"]];
const HINTS = {
  BOX: "Drag from corner to corner. A click highlights one item.",
  CIRCLE: "Drag from the centre outwards. A click highlights one item.",
  POLYGON: "Click for each corner. Click the first one again, or press Enter, to finish. Dragging moves the map.",
};
const MODES = [["REPLACE", "New", "Highlight only what is in the next area"],
  ["ADD", "Add", "Add the next area. The same as holding Shift."],
  ["REMOVE", "Remove", "Take the next area out. The same as holding Alt."]];

const STYLE = `
  #selecting {
    width: 300px; max-width: 100%; display: grid; gap: 10px; padding: 12px 16px;
    background: #12283ff2; border: 1px solid #37596b;
  }
  #selecting[hidden] { display: none; }
  #selecting h2 { margin: 0; font-size: 16px; }
  #selecting p { margin: 0; color: #b4cbd6; font-variant-numeric: tabular-nums; }
  #selecting .count { color: inherit; }
  #selecting .tools, #selecting .modes { display: grid; grid-template-columns: repeat(3, 1fr); }
  #selecting .tools button, #selecting .modes button { padding: 0; margin-right: -1px; }
  #selecting .tools button { display: grid; place-items: center; }
  #selecting .row { display: flex; gap: 8px; }
  #selecting .row button { flex: 1 0 auto; padding: 0 10px; }
  #selecting .row[hidden] { display: none; }
`;

/**
 * Adds the panel.
 * @param ratio gives the pixel ratio of the canvas.
 * @param onPick called after the user picked something on the map.
 * @returns the same functions as `setupDrawing`.
 */
export function setupSelecting(map, canvas, button, parent, ratio, onPick) {
  document.head.append(Object.assign(document.createElement("style"), { textContent: STYLE }));
  const panel = document.createElement("section");
  panel.id = "selecting";
  panel.hidden = true;
  panel.setAttribute("aria-label", "Select items");
  panel.innerHTML = `
    <h2>Select items</h2>
    <div class="tools" role="group" aria-label="Kind of area">${TOOLS.map(([id, name, icon]) =>
      `<button data-tool="${id}" title="${name}" aria-label="${name}"><svg aria-hidden="true"><use href="icons.svg#${icon}"/></svg></button>`).join("")}</div>
    <div class="modes" role="group" aria-label="What the next area does">${MODES.map(([id, name, title]) =>
      `<button data-mode="${id}" title="${title}">${name}</button>`).join("")}</div>
    <p class="hint"></p>
    <div class="row corners" hidden><button data-do="finish">Finish</button><button data-do="undo">Undo corner</button></div>
    <p class="count" role="status"></p>
    <div class="row"><button data-do="centre">Centre</button><button data-do="clear">Clear</button></div>`;
  parent.append(panel);

  const all = selector => [...panel.querySelectorAll(selector)];
  const one = selector => panel.querySelector(selector);
  let active = false, tool = "BOX", mode = "REPLACE", shown = "";

  const press = (attribute, value) => all(`[data-${attribute}]`).forEach(choice =>
    choice.setAttribute("aria-pressed", choice.dataset[attribute] === value));
  function chooseTool(id) {
    tool = id;
    map.chooseAreaTool(id);
    press("tool", id);
    one(".hint").textContent = HINTS[id];
  }
  function chooseMode(id) {
    mode = id;
    map.choosePickMode(id);
    press("mode", id);
  }
  all("[data-tool]").forEach(choice => choice.onclick = () => chooseTool(choice.dataset.tool));
  all("[data-mode]").forEach(choice => choice.onclick = () => chooseMode(choice.dataset.mode));

  /** Does something that can pick items, with what the keys say at that moment. */
  function pick(event, action) {
    map.holdPickMode(event.altKey ? "REMOVE" : event.shiftKey || event.ctrlKey || event.metaKey ? "ADD" : "");
    action();
    map.holdPickMode("");
    onPick();
  }
  const actions = {
    finish: event => pick(event, () => map.finishArea()),
    undo: () => map.removeAreaCorner(),
    centre: () => map.centerPicked(),
    clear: () => { map.clearPicked(); onPick(); },
  };
  all("[data-do]").forEach(action => action.onclick = event => actions[action.dataset.do](event));

  function setActive(on) {
    active = on;
    panel.hidden = !on;
    button.setAttribute("aria-pressed", on);
    map.setSelecting(on);
    canvas.style.cursor = on ? "crosshair" : "";
  }

  addEventListener("keydown", event => {
    if (!active || event.target.matches?.("input, select")) return;
    const key = event.key.toLowerCase();
    // Enter on a button presses that button.
    if (key === "enter" && !event.target.matches?.("button") && map.areaCornerCount() > 2) actions.finish(event);
    else if (key === "escape") map.cancelArea();
    else if ((key === "backspace" || key === "delete" || (key === "z" && (event.ctrlKey || event.metaKey))) && map.areaCornerCount()) map.removeAreaCorner();
    else return;
    event.preventDefault();
  });

  function update() {
    if (!active) return;
    const corners = map.areaCornerCount(), count = map.pickedCount();
    const next = `${corners} ${count}`;
    if (next === shown) return;
    shown = next;
    one(".corners").hidden = corners === 0;
    one("[data-do=finish]").disabled = corners < 3;
    one(".count").textContent = count === 1 ? "1 item highlighted" : `${count.toLocaleString("en")} items highlighted`;
    one("[data-do=centre]").disabled = one("[data-do=clear]").disabled = count === 0;
  }

  chooseTool(tool);
  chooseMode(mode);
  const at = event => [event.offsetX * ratio(), event.offsetY * ratio()];
  return {
    get active() { return active; },
    setActive,
    update,
    down: event => map.selectingDown(...at(event), event.pointerType === "mouse" ? 8 : 18),
    move: event => map.selectingMove(...at(event)),
    up: event => pick(event, () => map.selectingUp(...at(event))),
    cancel: () => map.cancelSelectingPointer(),
  };
}
