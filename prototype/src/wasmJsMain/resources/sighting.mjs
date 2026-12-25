// The panel and the chart for lines of sight, elevation profiles and viewsheds. The work happens in the
// raster module, and the drawing on the map in Sighting.kt.

const MODES = [
  ["LINE", "Line of sight", "Click the observer, then the target. Points can be dragged, and more clicks add more lines."],
  ["PROFILE", "Profile", "Click for each point. Right-click or click the last one again to finish, Esc cancels."],
  ["VIEWSHED", "Viewshed", "Click where the observer is. Each click adds another one. Coloured land can be seen. Points can be dragged."],
  ["ANTENNA", "Antenna", "Click where the antenna stands. Each click adds another one. Coloured land is covered. Points can be dragged, and the end of the dashed line turns a fixed antenna."],
];
// In the order of Sight in the raster module.
const GROUND = [["#3ddc97", "Visible"], ["#ff7a6b", "Hidden"], ["#b4cbd6", "Not known"]];
const MARGIN = { left: 58, right: 12, top: 10, bottom: 26 };

const STYLE = `
  #sighting {
    width: 320px; max-width: 100%; display: grid; gap: 10px; padding: 12px 16px;
    background: #12283ff2; border: 1px solid #37596b;
  }
  #sighting[hidden], #sighting [hidden], #profile[hidden] { display: none; }
  #sighting { max-height: calc(100dvh - 130px); overflow-y: auto; grid-auto-rows: max-content; }
  #sighting ul { margin: 0; padding: 0; list-style: none; max-height: 168px; overflow-y: auto; border: 1px solid #37596b; }
  #sighting li { display: flex; }
  #sighting li + li { border-top: 1px solid #37596b; }
  #sighting li button { min-height: 34px; border: 0; }
  #sighting li button:first-child { flex: 1; min-width: 0; display: flex; align-items: center; gap: 8px; padding: 0 10px; text-align: left; }
  #sighting li button:first-child::before { content: ""; flex: none; width: 12px; height: 12px; background: var(--color); border: 1px solid #0b1a24; }
  #sighting li span { margin-left: auto; font-variant-numeric: tabular-nums; }
  #sighting li button:last-child { width: 36px; padding: 0; }
  #sighting li input { margin: 7px 8px; }
  #sighting li.part { padding-left: 18px; }
  #sighting fieldset { margin: 0; padding: 0; border: 0; display: grid; gap: 8px; }
  #sighting legend { padding: 0 0 8px; }
  #sighting .target { display: flex; align-items: center; gap: 8px; }
  #sighting .target input[type=color] { width: 44px; padding: 4px; flex: none; }
  #sighting .target input[type=number] { flex: 1; min-width: 0; }
  #sighting .target button { width: 40px; padding: 0; }
  #sighting input[type=checkbox] { width: 20px; min-height: 20px; }
  #sighting h2 { margin: 0; font-size: 16px; }
  #sighting p { margin: 0; color: #b4cbd6; }
  #sighting .result { color: inherit; white-space: pre-line; font-variant-numeric: tabular-nums; }
  #sighting .result::first-line { font-size: 18px; }
  #sighting .result:empty { display: none; }
  #sighting .row { display: flex; flex-wrap: wrap; gap: 8px; }
  #sighting .row button { flex: 1 0 auto; padding: 0 10px; }
  #sighting .modes { gap: 0; flex-wrap: nowrap; }
  #sighting .modes button { padding: 0 4px; font-size: 14px; }
  #sighting .modes button { margin-right: -1px; }
  #sighting label { justify-content: space-between; }
  #sighting input {
    width: 84px; min-height: 40px; padding: 0 10px; border: 1px solid #37596b; background: #0b1a24; color: inherit; font: inherit;
  }
  #sighting input:focus-visible { outline: 3px solid #ffd166; outline-offset: 1px; }
  #profile {
    position: absolute; left: 352px; bottom: 52px; width: min(640px, calc(100% - 644px));
    padding: 8px 10px; background: #12283ff2; border: 1px solid #37596b;
  }
  #profile canvas { position: static; display: block; height: 170px; cursor: crosshair; }
  #profile p { margin: 0 0 4px; display: flex; flex-wrap: wrap; gap: 2px 16px; font-size: 13px; color: #b4cbd6; font-variant-numeric: tabular-nums; }
  #profile span::before { content: ""; display: inline-block; width: 14px; margin-right: 6px; vertical-align: middle; border-top: 3px solid var(--color); }
  #profile .dashed::before { border-top-style: dashed; }
  #profile output { margin-left: auto; color: #e4eff4; }
  #sighting #profile { position: static; width: auto; padding: 0; border: 0; }
  #sighting #profile canvas { height: 120px; }
  @media (max-width: 600px) { #sighting { max-height: 45dvh; overflow-y: auto; } #sighting .hint:has(+ .result:not(:empty)) { display: none; } }
`;

/** Adds the panel. It has the same functions as the one for drawing. @param needTerrain opens a terrain if there is none. */
export function setupSighting(map, canvas, button, parent, ratio, needTerrain) {
  document.head.append(Object.assign(document.createElement("style"), { textContent: STYLE }));
  const panel = document.createElement("section");
  panel.id = "sighting";
  panel.hidden = true;
  panel.setAttribute("aria-label", "Line of sight");
  panel.innerHTML = `
    <h2>Line of sight</h2>
    <div class="row modes" role="group" aria-label="What to find out">${MODES.map(([id, name]) =>
      `<button data-mode="${id}">${name}</button>`).join("")}</div>
    <p class="hint"></p>
    <ul aria-label="Analyses on the map" hidden></ul>
    <div class="row merging"><button data-merge>Merge ticked antennas</button><button data-split></button></div>
    <p class="result" role="status"></p>
    <label data-merged>Stronger where several cover <input data-value="overlap" type="checkbox"></label>
    <label data-for="VIEWSHED ANTENNA">Follow the mouse <input data-value="follows" type="checkbox"></label>
    <label data-for="ANTENNA" data-own>Antenna <select data-value="fixed"><option value="">Rotating, full circle</option><option value="fixed">Fixed, one sector</option></select></label>
    <label data-for="LINE VIEWSHED ANTENNA" data-own><span class="who"></span> <input data-value="observer" type="number" min="0" step="any"></label>
    <label data-for="LINE VIEWSHED">Target above ground, m <input data-value="target" type="number" min="0" step="any"></label>
    <fieldset data-for="ANTENNA" data-shared><legend>Target altitudes, m</legend>
      <div class="targets"></div>
      <div class="row"><select data-value="sea" aria-label="Altitudes are measured from"><option value="">Above ground</option><option value="sea">Above sea level</option></select><button data-add>Add</button></div>
    </fieldset>
    <label data-for="VIEWSHED ANTENNA" data-own>Radius, km <input data-value="radius" type="number" min="0.1" max="500" step="any"></label>
    <label data-for="ANTENNA" data-fixed>Direction, ° from north <input data-value="bearing" type="number" step="any"></label>
    <label data-for="ANTENNA" data-fixed>Beam width, ° <input data-value="width" type="number" min="0.1" max="360" step="any"></label>
    <label data-for="ANTENNA" data-own>Lowest beam angle, ° <input data-value="lowest" type="number" min="-90" max="90" step="any"></label>
    <label data-for="ANTENNA" data-own>Highest beam angle, ° <input data-value="highest" type="number" min="-90" max="90" step="any"></label>
    <label data-for="LINE VIEWSHED">Seen by <select data-value="radar"><option value="">Eye or camera</option><option value="radar">Radar</option></select></label>
    <div class="row"><button data-key="UNDO">Undo</button><button data-key="REDO">Redo</button><button data-clear>Clear all</button></div>`;
  parent.append(panel);

  const chart = document.createElement("section");
  chart.id = "profile";
  chart.hidden = true;
  chart.setAttribute("aria-label", "Heights along the line");
  chart.innerHTML = `<p></p><canvas role="img"></canvas>`;
  const legend = chart.querySelector("p"), picture = chart.querySelector("canvas");

  const all = selector => [...panel.querySelectorAll(selector)];
  const one = selector => panel.querySelector(selector);
  const field = name => one(`[data-value=${name}]`);
  all("[data-mode]").forEach(mode => mode.onclick = () => map.chooseSightingMode(mode.dataset.mode));
  all("[data-key]").forEach(key => key.onclick = () => map.sightingKey(key.dataset.key));
  one("[data-clear]").onclick = () => map.clearSightings();
  field("follows").onchange = event => map.followSightingPointer(event.target.checked);
  field("overlap").onchange = event => map.showSightingOverlap(event.target.checked);
  one("[data-merge]").onclick = () => {
    map.mergeSightings([...ticked].join());
    ticked.clear();
    listed = "";
  };
  one("[data-split]").onclick = () => map.splitSighting(JSON.parse(map.sightingState()).selected);
  one("[data-add]").onclick = () => map.addSightingTarget();
  field("sea").onchange = event => map.measureSightingFromSea(event.target.value === "sea");
  field("radar").onchange = event => map.chooseSightingRadar(event.target.value === "radar");
  all("input[data-value][type=number], [data-value=fixed]").forEach(input => input.onchange = () => {
    const state = JSON.parse(map.sightingState());
    const value = name => field(name).value === "" ? state[name] : field(name).valueAsNumber;
    map.chooseSightingHeights(value("observer"), value("target"), value("radius"));
    if (state.mode === "ANTENNA") map.chooseSightingBeam(field("fixed").value === "fixed", ...["bearing", "width", "lowest", "highest"].map(value));
    // Shows what became of a value that is too large.
    shown = "";
  });

  let active = false, shown = "", drawn = "", data = null, pointed = -1;
  function setActive(on) {
    active = on;
    panel.hidden = !on;
    if (!on) chart.hidden = true;
    button.setAttribute("aria-pressed", on);
    map.setSighting(on);
    canvas.style.cursor = on ? "crosshair" : "";
    shown = drawn = "";
    if (on) needTerrain();
  }

  addEventListener("keydown", event => {
    if (!active || event.target.matches?.("input:not([type=range], [type=color])")) return;
    if (event.key !== "Escape" && event.target.matches?.("select")) return;
    const key = event.key.toLowerCase(), command = event.ctrlKey || event.metaKey;
    if (command && key === "z") map.sightingKey(event.shiftKey ? "REDO" : "UNDO");
    else if (command && key === "y") map.sightingKey("REDO");
    else if (key === "enter" && JSON.parse(map.sightingState()).isDrawing) map.sightingKey("FINISH");
    else if (key === "escape") {
      if (!map.sightingKey("CANCEL")) setActive(false);
    } else if (key === "delete" || key === "backspace") map.sightingKey("REMOVE");
    else return;
    event.preventDefault();
  });

  const rows = one(".targets");
  /** A colour and a height for each target. */
  function showTargets(targets) {
    while (rows.children.length > targets.length) rows.lastChild.remove();
    while (rows.children.length < targets.length) {
      const index = rows.children.length, row = document.createElement("div");
      row.className = "target";
      row.innerHTML = `<input type="color" aria-label="Colour of altitude ${index + 1}"><input type="number" min="0" step="any" aria-label="Altitude ${index + 1} in metres"><button aria-label="Remove altitude ${index + 1}" title="Remove">×</button>`;
      const [color, height, remove] = row.children;
      color.onchange = height.onchange = () => {
        if (height.value !== "") map.changeSightingTarget(index, height.valueAsNumber, parseInt(color.value.slice(1), 16));
        shown = "";
      };
      remove.onclick = () => map.removeSightingTarget(index);
      rows.append(row);
    }
    targets.forEach(({ height, color }, index) => {
      const [picker, field, remove] = rows.children[index].children;
      if (document.activeElement !== picker) picker.value = color;
      if (document.activeElement !== field) field.value = height;
      remove.hidden = targets.length === 1;
    });
  }

  const list = one("ul");
  let listed = "";
  /** The antennas to merge, by their place in the list. */
  const ticked = new Set();
  /** One row for each analysis, with a button that selects it and one that removes it. */
  function showList(analyses, selected) {
    list.hidden = !analyses.length;
    const names = analyses.map(({ name, color, kind }) => name + color + kind).join();
    const canMerge = ({ kind }) => ["antenna", "merged"].includes(kind);
    const areSeveral = analyses.filter(canMerge).length > 1;
    if (names !== listed) {
      // Another analysis can have the place now.
      const last = [...list.children].filter((row, index) => ticked.has(index)).map(row => row.dataset.name);
      ticked.clear();
      listed = names;
      list.replaceChildren(...analyses.map((analysis, index) => {
        const { name, color, kind } = analysis, row = document.createElement("li");
        const isTickable = areSeveral && canMerge(analysis);
        if (isTickable && last.includes(name)) ticked.add(index);
        row.className = kind;
        row.dataset.name = name;
        row.innerHTML = `<button>${name}<span></span></button>${isTickable ? `<input type="checkbox" aria-label="Merge ${name}" title="Merge" ${ticked.has(index) ? "checked" : ""}>` : ""}<button aria-label="Remove ${name}" title="Remove">×</button>`;
        row.style.setProperty("--color", color);
        row.firstChild.onclick = () => map.selectSighting(index);
        row.lastChild.onclick = () => map.removeSighting(index);
        if (isTickable) row.children[1].onchange = event => {
          event.target.checked ? ticked.add(index) : ticked.delete(index);
          one("[data-merge]").disabled = ticked.size < 2;
        };
        return row;
      }));
    }
    analyses.forEach(({ summary }, index) => {
      const choice = list.children[index].firstChild;
      if (choice.lastChild.textContent !== summary) choice.lastChild.textContent = summary;
      const isNew = index === selected && choice.getAttribute("aria-pressed") !== "true";
      choice.setAttribute("aria-pressed", index === selected);
      if (isNew) choice.scrollIntoView({ block: "nearest" });
    });
    const kind = analyses[selected]?.kind;
    one("[data-merge]").hidden = !areSeveral;
    one("[data-merge]").disabled = ticked.size < 2;
    one("[data-split]").hidden = kind !== "merged" && kind !== "part";
    one("[data-split]").textContent = kind === "part" ? "Take out" : "Split";
    one(".merging").hidden = !areSeveral && one("[data-split]").hidden;
  }

  function update() {
    if (!active) return;
    const text = map.sightingState();
    if (text !== shown) {
      shown = text;
      const state = JSON.parse(text), kind = state.analyses[state.selected]?.kind;
      all("[data-mode]").forEach(mode => mode.setAttribute("aria-pressed", mode.dataset.mode === state.mode));
      all("[data-for]").forEach(label => label.hidden = !label.dataset.for.includes(state.mode) || "fixed" in label.dataset && !state.fixed
        || "own" in label.dataset && kind === "merged" || "shared" in label.dataset && kind === "part");
      one("[data-merged]").hidden = kind !== "merged";
      field("overlap").checked = state.overlap;
      one(".who").textContent = `${state.mode === "ANTENNA" ? "Antenna" : "Observer"} above ground, m`;
      one(".hint").textContent = MODES.find(([id]) => id === state.mode)[2];
      // The list and the result need the room.
      one(".hint").hidden = state.selected >= 0 && !state.isDrawing;
      if (one(".result").textContent !== state.result) one(".result").textContent = state.result;
      for (const name of ["observer", "target", "radius", "bearing", "width", "lowest", "highest"]) if (document.activeElement !== field(name)) field(name).value = state[name];
      field("radar").value = state.radar ? "radar" : "";
      field("fixed").value = state.fixed ? "fixed" : "";
      one("[data-key=UNDO]").disabled = !state.canUndo;
      one("[data-key=REDO]").disabled = !state.canRedo;
      one("[data-clear]").disabled = !state.analyses.length;
      field("follows").checked = state.follows;
      field("sea").value = state.sea ? "sea" : "";
      one("[data-add]").disabled = !state.canAddTarget;
      showTargets(state.targets);
      showList(state.analyses, state.selected);
      chart.dataset.revision = state.revision;
      chart.dataset.mode = state.mode;
    }
    const version = `${chart.dataset.revision} ${chart.dataset.mode} ${innerWidth} ${ratio()}`;
    if (version === drawn) return;
    drawn = version;
    const read = ["VIEWSHED", "ANTENNA"].includes(chart.dataset.mode) ? "" : map.sightingChart(600);
    data = read ? JSON.parse(read) : null;
    if (data && !data.heights.some(height => height !== null)) data = null;
    pointed = -1;
    chart.hidden = !data;
    // Beside the panel, a small screen has no room for it.
    const home = innerWidth < 1000 ? panel : parent.parentElement;
    if (chart.parentElement !== home) home === panel ? one(".result").after(chart) : home.append(chart);
    if (data) draw();
  }

  /** Round numbers from low to high. */
  function ticks(low, high, count) {
    const rough = (high - low) / count, power = 10 ** Math.floor(Math.log10(rough));
    const step = [1, 2, 5, 10].find(factor => factor * power >= rough) * power;
    const result = [];
    for (let i = Math.ceil(low / step - 1e-9); i * step <= high + step * 1e-9; i++) result.push(i * step || 0);
    return result;
  }

  let scale = null;
  function draw() {
    const { distances, heights, line, seen } = data;
    const width = picture.clientWidth, height = picture.clientHeight;
    picture.width = Math.round(width * ratio());
    picture.height = Math.round(height * ratio());
    const known = heights.filter(value => value !== null);
    let low = Math.min(...known), high = Math.max(...known, ...(line ?? []));
    const room = Math.max(10, (high - low) * .08);
    low -= room;
    high += room;
    const length = distances.at(-1) || 1, bottom = height - MARGIN.bottom;
    const x = distance => MARGIN.left + distance / length * (width - MARGIN.left - MARGIN.right);
    const y = value => bottom - (value - low) / (high - low) * (bottom - MARGIN.top);
    scale = { x, y };
    const pen = picture.getContext("2d");
    pen.scale(ratio(), ratio());
    pen.font = "12px system-ui, sans-serif";
    pen.lineJoin = "round";

    pen.strokeStyle = "#37596b80";
    pen.fillStyle = "#b4cbd6";
    pen.textAlign = "right";
    pen.textBaseline = "middle";
    for (const tick of ticks(low, high, 4)) {
      pen.beginPath();
      pen.moveTo(MARGIN.left, y(tick));
      pen.lineTo(width - MARGIN.right, y(tick));
      pen.stroke();
      pen.fillText(`${tick.toLocaleString("en")} m`, MARGIN.left - 8, y(tick));
    }
    const isFar = length >= 2000, unit = isFar ? 1000 : 1;
    pen.textBaseline = "top";
    for (const tick of ticks(0, length / unit, Math.min(6, width / 90))) {
      // The last one would run over the edge if it were in the middle.
      pen.textAlign = x(tick * unit) > width - 30 ? "right" : "center";
      pen.fillText(`${Number(tick.toFixed(3)).toLocaleString("en")} ${isFar ? "km" : "m"}`, x(tick * unit), bottom + 8);
    }

    // The ground, with a gap where it is not known.
    for (let i = 0; i < heights.length; i++) {
      if (heights[i] === null) continue;
      let end = i;
      while (end + 1 < heights.length && heights[end + 1] !== null) end++;
      pen.beginPath();
      pen.moveTo(x(distances[i]), bottom);
      for (let j = i; j <= end; j++) pen.lineTo(x(distances[j]), y(heights[j]));
      pen.lineTo(x(distances[end]), bottom);
      pen.fillStyle = "#7f9dab59";
      pen.fill();
      pen.lineWidth = 2;
      for (let j = i; j < end;) {
        const kind = seen?.[j + 1];
        pen.strokeStyle = seen ? GROUND[kind][0] : "#ffd166";
        pen.setLineDash(kind === 1 ? [5, 3] : []);
        pen.beginPath();
        pen.moveTo(x(distances[j]), y(heights[j]));
        do pen.lineTo(x(distances[++j]), y(heights[j])); while (j < end && seen?.[j + 1] === kind);
        pen.stroke();
      }
      i = end;
    }
    pen.setLineDash([]);
    if (line) {
      pen.strokeStyle = "#ffd166";
      pen.beginPath();
      line.forEach((value, i) => pen.lineTo(x(distances[i]), y(value)));
      pen.stroke();
    }
    if (pointed >= 0) {
      pen.strokeStyle = "#e4eff4";
      pen.lineWidth = 1;
      pen.beginPath();
      pen.moveTo(x(distances[pointed]), MARGIN.top);
      pen.lineTo(x(distances[pointed]), bottom);
      pen.stroke();
      if (heights[pointed] !== null) {
        pen.fillStyle = "#e4eff4";
        pen.beginPath();
        pen.arc(x(distances[pointed]), y(heights[pointed]), 4, 0, 7);
        pen.fill();
      }
    }

    const kinds = seen ? GROUND.filter((_, i) => seen.includes(i)) : [];
    legend.innerHTML = kinds.map(([color, name]) =>
      `<span style="--color: ${color}"${name === "Hidden" ? ' class="dashed"' : ""}>${name}</span>`).join("") +
      (line ? `<span style="--color: #ffd166">Line of sight</span>` : "") + "<output></output>";
    const summary = pointed < 0 ? "Point at the chart for heights" : `${length >= 2000 ? `${(distances[pointed] / 1000).toFixed(2)} km` : `${distances[pointed].toFixed(0)} m`}: ` +
      (heights[pointed] === null ? "height not known" : `ground ${Math.round(heights[pointed]).toLocaleString("en")} m`) +
      (line ? `, line ${Math.round(line[pointed]).toLocaleString("en")} m` : "");
    legend.lastChild.textContent = summary;
    picture.setAttribute("aria-label", `Heights along the line, from ${Math.round(Math.min(...known))} to ${Math.round(Math.max(...known))} metres`);
  }

  picture.onpointermove = picture.onpointerdown = event => {
    if (!data) return;
    let nearest = 0;
    data.distances.forEach((distance, i) => {
      if (Math.abs(scale.x(distance) - event.offsetX) < Math.abs(scale.x(data.distances[nearest]) - event.offsetX)) nearest = i;
    });
    pointed = nearest;
    map.markSighting(data.places[pointed]);
    draw();
  };
  picture.onpointerleave = () => {
    pointed = -1;
    map.markSighting(-1);
    if (data) draw();
  };

  const at = event => [event.offsetX * ratio(), event.offsetY * ratio()];
  return {
    get active() { return active; },
    setActive,
    update,
    /** Returns true if the drag belongs to the tool. */
    down: event => map.sightingDown(...at(event), event.pointerType === "mouse" ? 8 : 18),
    move: event => map.sightingMove(...at(event)),
    up: event => map.sightingUp(...at(event)),
    cancel: () => map.sightingCancelPointer(),
    leave: () => map.sightingLeave(),
  };
}
