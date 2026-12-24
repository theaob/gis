// The panel for positions: what is under the pointer, going to a position, and the coordinate systems of the
// EPSG register. All calculations happen in the core and epsg modules.

function make(tag, properties = {}, ...children) {
  const node = Object.assign(document.createElement(tag), properties);
  node.append(...children);
  return node;
}

/** Fills `panel`, which `button` shows and hides, for `map`, the module of the prototype, which draws on `canvas`. */
export function createCoordinates(map, canvas, panel, button) {
  const position = make("input", { type: "text", placeholder: "35T PF 68207 40683 or 41.0123, 29.0", autocomplete: "off", spellcheck: false });
  position.setAttribute("aria-label", "Position to go to");
  const form = make("form", {}, position, make("button", { textContent: "Go" }));
  const answer = make("p", { hidden: true });
  answer.setAttribute("role", "status");
  const subject = make("h3"), rows = make("dl");
  const angles = make("select", {}, ...["Degrees", "Minutes", "Seconds"].map((name, i) => new Option(name, i, i === 2, i === 2)));
  angles.setAttribute("aria-label", "Angles in");
  const clear = make("button", { textContent: "Remove mark" });
  const search = make("input", { type: "search", placeholder: "Number or name, such as 23035 or ED50 zone 35", autocomplete: "off", spellcheck: false });
  search.setAttribute("aria-label", "Search the coordinate systems");
  const about = make("p", { textContent: "Loading the coordinate systems" });
  const list = make("ul");
  const chosen = make("p"), datum = make("p");
  const show = make("button", { textContent: "Show the map in it" }), drop = make("button", { textContent: "Choose another" });
  const choice = make("div", { hidden: true, style: "display: grid; gap: 8px" }, chosen, datum, make("div", { className: "row" }, show, drop));
  const notice = make("p", { className: "notice", hidden: true });
  panel.append(
    make("h2", { textContent: "Coordinates" }), form, answer, subject, rows, make("div", { className: "row" }, angles, clear),
    make("h3", { textContent: "Coordinate system" }), search, about, list, choice, notice,
  );

  form.onsubmit = event => {
    event.preventDefault();
    const text = map.goToPosition(position.value), isWrong = text.startsWith("!");
    answer.hidden = false;
    answer.classList.toggle("problem", isWrong);
    answer.textContent = isWrong ? text.slice(1) : `Read as: ${text}`;
    if (!isWrong) {
      uncover();
      showSystems();
    }
    // The keyboard of a phone would cover the place.
    if (!isWrong && matchMedia("(pointer: coarse)").matches) position.blur();
  };
  /** Moves the found place from the middle of the map to the middle of what this panel leaves free. */
  function uncover() {
    const covered = panel.getBoundingClientRect(), whole = canvas.getBoundingClientRect();
    if (whole.right - covered.right < 160) return;
    map.pan((covered.right - whole.left) / 2 * canvas.width / whole.width, 0);
  }
  angles.onchange = () => map.chooseAngles(Number(angles.value));
  clear.onclick = () => {
    map.clearMark();
    showSystems();
    answer.hidden = true;
  };

  /** The register is loaded once, when someone needs it. */
  let loading = null, isLoaded = false;
  function load() {
    loading ??= fetch("epsg.txt").then(response => {
      if (!response.ok) throw new Error(`error ${response.status}`);
      return response.text();
    }).then(text => {
      map.setRegister(text);
      isLoaded = true;
      const version = map.registerNotice().match(/version (\S+)/)?.[1] ?? "";
      const terms = make("a", { href: "https://epsg.org/terms-of-use.html", target: "_blank", rel: "noopener", textContent: "Terms of use" });
      notice.replaceChildren(`EPSG Dataset ${version}, owned by the International Association of Oil & Gas Producers (IOGP), in extracts. `, terms);
      notice.title = map.registerNotice();
      notice.hidden = false;
    }).catch(error => {
      // The next try begins anew.
      loading = null;
      throw error;
    });
    return loading;
  }

  function showSystems() {
    if (!isLoaded) return;
    const found = map.searchSystems(search.value);
    about.textContent = search.value.trim()
      ? found ? "" : "Nothing found. Some projections and deprecated systems are not included."
      : found ? `For the ${map.hasMark() ? "marked place" : "middle of the map"}:` : "There is no local system for this place.";
    about.hidden = !about.textContent;
    list.replaceChildren(...(found ? found.split("\n") : []).map(line => {
      const [code, name] = line.split("\t");
      const row = make("button", {}, make("span", { textContent: code }), make("span", { textContent: name }));
      row.onclick = () => choose(Number(code));
      return make("li", {}, row);
    }));
    list.scrollTop = 0;
  }
  function choose(code) {
    map.chooseSystem(code);
    const [number, name, isKnown, text] = map.chosenSystem().split("\t");
    const isChosen = Boolean(number);
    choice.hidden = !isChosen;
    choice.style.display = isChosen ? "grid" : "none";
    search.hidden = list.hidden = isChosen;
    about.hidden = isChosen || !about.textContent;
    if (!isChosen) {
      showSystems();
      return;
    }
    chosen.textContent = `EPSG:${number} ${name}`;
    datum.textContent = text;
    datum.classList.toggle("problem", isKnown !== "1");
    show.focus();
  }
  search.oninput = showSystems;
  show.onclick = () => map.showSystemOnMap();
  drop.onclick = () => {
    choose(0);
    search.focus();
  };

  button.disabled = false;
  button.onclick = () => {
    panel.hidden = !panel.hidden;
    button.setAttribute("aria-pressed", !panel.hidden);
    if (panel.hidden) return;
    if (matchMedia("(pointer: fine)").matches) position.focus();
    load().then(() => { if (choice.hidden) showSystems(); }, error => {
      about.textContent = `The coordinate systems could not be loaded: ${error.message}`;
      about.hidden = false;
    });
  };

  let shown = "";
  return {
    get isOpen() { return !panel.hidden; },
    /** Loads the register, for map files that need it. */
    load,
    /** Call it in each frame. */
    update() {
      if (panel.hidden) return;
      const text = map.coordinateRows();
      if (text === shown) return;
      shown = text;
      const [title, ...lines] = text.split("\n");
      subject.textContent = title;
      clear.disabled = !map.hasMark();
      if (rows.children.length !== lines.length) {
        rows.replaceChildren(...lines.map(() => {
          const value = make("dd"), copy = make("button", { textContent: "Copy" });
          copy.onclick = async () => {
            let done = "Copied";
            try { await navigator.clipboard.writeText(value.textContent); } catch { done = "Not allowed"; }
            copy.textContent = done;
            setTimeout(() => copy.textContent = "Copy", 1500);
          };
          return make("div", {}, make("dt"), value, copy);
        }));
      }
      lines.forEach((line, i) => {
        const [name, value] = line.split("\t"), [term, field, copy] = rows.children[i].children;
        term.textContent = name;
        field.textContent = value || "None here";
        copy.disabled = !value;
        copy.setAttribute("aria-label", `Copy ${name}`);
      });
    },
    /** While the speed is measured, nobody can change the map. */
    pause(on) { panel.inert = on; },
  };
}
