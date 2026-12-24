// Runs the map for hours for the desktop program, which opened this page and saves the reports.
export async function runLongTest(map, minutes, card) {
  if (!globalThis.gc || !performance.memory) throw new Error("the desktop program has to open this page.");
  // Keeps the screen on for as long as the page can be seen.
  await navigator.wakeLock?.request("screen").catch(() => {});
  map.startLongRun(`Web, ${navigator.userAgent}\nGraphics: ${card}`, minutes);
  let shown = "";
  setInterval(async () => {
    const progress = map.longRunProgress();
    if (progress !== shown) document.title = `The AoB's GIS. ${shown = progress}. Leave the windows open, and don't minimize them.`;
    if (!map.longRunWantsReading() || isReading) return;
    isReading = true;
    try {
      const program = Number(await (await fetch("memory")).text());
      globalThis.gc();
      const data = performance.memory.usedJSHeapSize;
      const report = map.addLongRunReading(data, Math.max(0, program - performance.memory.totalJSHeapSize));
      await fetch("report", { method: "POST", body: report });
    } finally {
      isReading = false;
    }
  }, 250);
}

let isReading = false;
