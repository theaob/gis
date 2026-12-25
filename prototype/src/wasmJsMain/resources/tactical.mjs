// The panel for tactical graphics. The drawing itself happens in the map, drawing and symbols modules.

const STYLE = `
  #tactical {
    width: 320px; max-width: 100%; display: grid; gap: 10px; padding: 12px 16px;
    background: #12283ff2; border: 1px solid #37596b; overflow-y: auto; max-height: calc(100dvh - 170px);
  }
  #tactical[hidden], #tactical [hidden] { display: none !important; }
  #tactical h2 { margin: 0; font-size: 16px; }
  #tactical p { margin: 0; color: #b4cbd6; }
  #tactical input:not([type=checkbox]) {
    width: 100%; min-width: 0; min-height: 40px; padding: 0 10px; border: 1px solid #37596b;
    background: #0b1a24; color: inherit; font: inherit;
  }
  #tactical input:focus-visible, #tactical .types:focus-visible { outline: 3px solid #ffd166; outline-offset: 1px; }
  #tactical .types { height: 170px; overflow-y: auto; border: 1px solid #37596b; background: #0b1a24; }
  #tactical .types h3 {
    position: sticky; top: 0; margin: 0; padding: 4px 10px; font-size: 13px; font-weight: 600; color: #b4cbd6; background: #122835;
  }
  #tactical .types button {
    display: block; width: 100%; min-height: 32px; padding: 4px 10px; border: 0; text-align: left; line-height: 1.3;
  }
  #tactical .fields { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: 6px 12px; }
  #tactical .fields label { display: contents; }
  #tactical .fields select { width: 100%; min-width: 0; }
  #tactical input[type=checkbox] { justify-self: start; width: 20px; height: 20px; accent-color: #80e0ff; }
  #tactical .row { display: flex; flex-wrap: wrap; gap: 8px; }
  #tactical .row button { flex: 1 0 auto; padding: 0 10px; }
  #tactical .problem { color: #ffb4a2; overflow-wrap: anywhere; }
  @media (max-width: 600px) { #tactical { max-height: 45dvh; } #tactical .types { height: 120px; } }
`;

/** Adds the panel. It has the same functions as the one for drawing. */
export function setupTactical(map, canvas, button, parent, ratio) {
  document.head.append(Object.assign(document.createElement("style"), { textContent: STYLE }));
  const sentence = name => name[0] + name.slice(1).toLowerCase().replaceAll("_", " ");
  const sides = map.tacticalSides().split("\n").map(line => line.split(" "));
  const panel = document.createElement("section");
  panel.id = "tactical";
  panel.hidden = true;
  panel.setAttribute("aria-label", "Tactical graphics");
  panel.innerHTML = `
    <h2>Tactical graphics</h2>
    <select data-set="standard" aria-label="Standard of new graphics and of the symbols on the map">${map.symbolChoices().split("\n").slice(0, -1)
      .map((name, index) => `<option value="${index}">${name}</option>`).join("")}</select>
    <input type="search" placeholder="Search lines and areas" aria-label="Search lines and areas" autocomplete="off">
    <div class="types" tabindex="0" role="group" aria-label="Lines and areas"></div>
    <p class="hint"></p>
    <div class="fields">
      <label><span>Side</span><select data-set="side">${sides.map(([id, name]) => `<option value="${id}">${name}</option>`).join("")}</select></label>
      <label><span>Planned</span><input type="checkbox" data-set="planned"></label>
      <label class="size"><span>Unit size</span><select data-set="size">${map.tacticalSizes().split("\n").map(id =>
        `<option value="${id}">${sentence(id)}</option>`).join("")}</select></label>
    </div>
    <div class="fields texts"></div>
    <div class="row"><button data-key="UNDO">Undo</button><button data-key="REDO">Redo</button><button data-key="REMOVE">Delete</button></div>
    <div class="row"><button data-do="save">Save</button><button data-do="open">Open</button><button data-do="examples">Add examples</button></div>
    <p class="problem" role="alert" hidden></p>
    <input type="file" accept=".geojson,.json" hidden>`;
  parent.append(panel);

  const all = selector => [...panel.querySelectorAll(selector)];
  const one = selector => panel.querySelector(selector);
  const search = one("[type=search]"), types = one(".types"), texts = one(".texts"), file = one("[type=file]"), problem = one(".problem");
  let active = false, shown = -1, state = {}, shownFields = "", shownStandard = -1;

  function showProblem(text) {
    problem.textContent = text;
    problem.hidden = !text;
  }

  // Names come from the symbol library, so they are only ever set as text.
  function listTypes() {
    let group = "";
    shownStandard = JSON.parse(map.tacticalState()).standard;
    types.replaceChildren(...JSON.parse(map.tacticalTypes()).flatMap(([entity, name, title]) => {
      const row = Object.assign(document.createElement("button"), { textContent: title });
      row.dataset.entity = entity;
      row.dataset.words = `${name} ${title} ${entity}`.toLowerCase();
      row.onclick = () => map.chooseTactical(entity);
      if (name === group) return [row];
      group = name;
      return [Object.assign(document.createElement("h3"), { textContent: name }), row];
    }));
    filterTypes();
  }

  function filterTypes() {
    const words = search.value.toLowerCase().split(/\s+/).filter(word => word);
    let heading = null;
    for (const row of types.children) {
      if (row.tagName === "H3") {
        heading = row;
        heading.hidden = true;
      } else {
        row.hidden = !words.every(word => row.dataset.words.includes(word));
        if (!row.hidden) heading.hidden = false;
      }
    }
    types.scrollTop = 0;
  }
  search.oninput = filterTypes;
  search.onkeydown = event => {
    if (event.key === "Enter") types.querySelector("button:not([hidden])")?.click();
  };

  const setters = {
    standard: input => map.setSymbolStandard(Number(input.value)),
    side: input => map.setTacticalSide(input.value),
    planned: input => map.setTacticalPlanned(input.checked),
    size: input => map.setTacticalSize(input.value),
  };
  all("[data-set]").forEach(input => input.onchange = () => setters[input.dataset.set](input));
  all("[data-key]").forEach(key => key.onclick = () => map.tacticalKey(key.dataset.key));
  const actions = {
    examples: () => map.addTacticalExamples(),
    open: () => file.click(),
    save() {
      const url = URL.createObjectURL(new Blob([map.saveTactical()], { type: "application/geo+json" }));
      Object.assign(document.createElement("a"), { href: url, download: "tactical-graphics.geojson" }).click();
      setTimeout(() => URL.revokeObjectURL(url), 10000);
    },
  };
  all("[data-do]").forEach(action => action.onclick = () => {
    showProblem("");
    actions[action.dataset.do]();
  });
  file.onchange = async () => {
    if (!file.files[0]) return;
    showProblem(map.openTactical(await file.files[0].text()));
    file.value = "";
  };

  function setActive(on) {
    active = on;
    panel.hidden = !on;
    button.setAttribute("aria-pressed", on);
    map.setTactical(on);
    canvas.style.cursor = "";
    shown = -1;
    if (!on || types.children.length) return;
    map.loadTactical(message => {
      showProblem(message ? "The military symbols could not be loaded." : "");
      if (message) console.error(message);
      else listTypes();
    });
  }

  addEventListener("keydown", event => {
    if (!active || event.target.matches?.("input:not([type=checkbox])")) return;
    // A list keeps the keyboard after a choice, but has no use for Escape.
    if (event.key !== "Escape" && event.target.matches?.("select")) return;
    const key = event.key.toLowerCase(), command = event.ctrlKey || event.metaKey;
    if (command && key === "z") map.tacticalKey(event.shiftKey ? "REDO" : "UNDO");
    else if (command && key === "y") map.tacticalKey("REDO");
    else if (key === "enter" && state.isDrawing) map.tacticalKey("FINISH");
    else if (key === "escape") {
      if (!map.tacticalKey("CANCEL")) setActive(false);
    } else if (key === "delete" || key === "backspace") map.tacticalKey("REMOVE");
    else return;
    event.preventDefault();
  });

  /** The texts depend on the graphic, so their fields change with it. */
  function showFields() {
    const fields = JSON.stringify([state.selected, state.entity, state.fields.map(field => field.id)]);
    if (fields !== shownFields) {
      shownFields = fields;
      texts.replaceChildren(...state.fields.map(({ id, name }) => {
        const label = document.createElement("label"), input = document.createElement("input");
        input.type = "text";
        input.maxLength = 60;
        input.autocomplete = "off";
        input.dataset.text = id;
        input.oninput = () => map.setTacticalText(id, input.value);
        label.append(Object.assign(document.createElement("span"), { textContent: name }), input);
        return label;
      }));
    }
    state.fields.forEach(({ id, text }) => {
      const input = texts.querySelector(`[data-text=${id}]`);
      if (input !== document.activeElement) input.value = text;
    });
  }

  function update() {
    if (!active || shown === map.tacticalVersion()) return;
    shown = map.tacticalVersion();
    state = JSON.parse(map.tacticalState());
    if (state.isReady && shownStandard !== state.standard) listTypes();
    all("[data-entity]").forEach(row => row.setAttribute("aria-pressed", row.dataset.entity === state.entity));
    one(".hint").textContent = state.isReady ? (state.name ? `${state.name}. ${state.hint}` : state.hint) : "Loading the military symbols";
    one("[data-set=standard]").value = state.standard;
    one("[data-set=side]").value = state.side;
    one("[data-set=planned]").checked = state.isPlanned;
    one("[data-set=size]").value = state.size;
    one(".size").hidden = !state.hasSize;
    showFields();
    one("[data-key=UNDO]").disabled = !state.canUndo;
    one("[data-key=REDO]").disabled = !state.canRedo;
    one("[data-key=REMOVE]").disabled = state.selected < 0;
    one("[data-do=save]").disabled = state.count === 0;
    one("[data-do=open]").disabled = one("[data-do=examples]").disabled = !state.isReady;
    canvas.style.cursor = state.isChoosing ? "crosshair" : "";
  }

  const at = event => [event.offsetX * ratio(), event.offsetY * ratio()];
  return {
    get active() { return active; },
    setActive,
    update,
    /** Returns true if the drag belongs to the tool. */
    down: event => map.tacticalDown(...at(event), event.pointerType === "mouse" ? 7 : 18),
    move: event => map.tacticalMove(...at(event)),
    up: event => map.tacticalUp(...at(event)),
    cancel: () => map.tacticalCancelPointer(),
  };
}
