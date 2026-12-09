"use strict";
const S = 466, C = S / 2;
const $ = (id) => document.getElementById(id);
const canvas = $("canvas"), ctx = canvas.getContext("2d");
const LIVE = new Set(["number", "weekday", "ring"]);
const SAMPLE = { hour: "10", hour12: "10", hour24: "22", minute: "08", second: "42", day: "09", month: "12", battery: "87" };
const SOURCE_LABEL = { hour: "Hours", hour12: "Hours (12h ring)", hour24: "Hours (24h)", minute: "Minutes", second: "Seconds",
  day: "Day of month", month: "Month", battery: "Battery %" };
const RING_FILL = 0.62;
let fonts = [], defaultFont = "", monoFont = "";
let project = blankProject(), screen = "main", selected = null, drag = null;
const imgCache = new Map(), fontLoaded = new Map();

const undoStack = [], future = [];
let commitTimer = null;
function snapshot() { return JSON.stringify(project); }
function commit() {
  const snap = snapshot();
  if (undoStack[undoStack.length - 1] !== snap) { undoStack.push(snap); if (undoStack.length > 80) undoStack.shift(); future.length = 0; }
}
function commitSoon() { clearTimeout(commitTimer); commitTimer = setTimeout(commit, 400); }
function restore(snap) {
  project = JSON.parse(snap); $("faceName").value = project.name;
  if (!els().some((e) => e.id === selected)) selected = null; refresh();
}
function undo() { if (undoStack.length < 2) return; future.push(undoStack.pop()); restore(undoStack[undoStack.length - 1]); status("Undone."); }
function redo() { if (!future.length) return; const s = future.pop(); undoStack.push(s); restore(s); status("Redone."); }
function uid() { return Math.random().toString(36).slice(2, 9); }
function blankProject() { return { name: "My Face", screens: { main: [{ id: uid(), kind: "fill", color: "#000000" }], aod: [] } }; }
function els() { return project.screens[screen]; }
function sel() { return els().find((e) => e.id === selected) || null; }
function status(t) { $("status").textContent = t; }

/* ---------- fonts ---------- */
async function loadFonts() {
  fonts = await (await fetch("/api/fonts")).json();
  const pick = (re) => (fonts.find((f) => re.test(f.name)) || fonts[0] || { path: "" }).path;
  defaultFont = pick(/^NotoSans-Bold$/);
  monoFont = pick(/^JetBrainsMono-Bold$|^DejaVuSansMono-Bold$/);
}
function fontFamily(path) {
  if (!path) return "sans-serif";
  const fam = "f" + btoa(path).replace(/[^A-Za-z0-9]/g, "").slice(-24);
  if (!fontLoaded.has(path)) {
    const url = "/api/font/" + btoa(path).replace(/\+/g, "-").replace(/\//g, "_");
    const face = new FontFace(fam, `url(${url})`);
    fontLoaded.set(path, face.load().then((f) => { document.fonts.add(f); draw(); }).catch(() => {}));
  }
  return `"${fam}"`;
}

/* ---------- element defaults ---------- */
function make(kind) {
  const base = { id: uid(), kind };
  switch (kind) {
    case "image": return { ...base, x: 118, y: 92, w: 230, h: 244, src: null, shape: "cut", cut: 26, radius: 24, zoom: 1, panX: 0, panY: 0,
      filter: "none", opacity: 1, outline: "#ffe13a", outlineW: 2 };
    case "fill": return { ...base, color: "#16181c" };
    case "grid": return { ...base, step: 24, color: "#ffffff", opacity: 0.05 };
    case "rect": return { ...base, x: 160, y: 200, w: 146, h: 60, shape: "cut", radius: 16, fill: "#0e0f12", fillOpacity: 0.85, stroke: "#ffe13a", strokeW: 2, cut: 12, opacity: 1 };
    case "text": return { ...base, x: 122, y: 68, text: "OPERATOR // NAME", font: monoFont, size: 11, color: "#ffe13a", opacity: 1 };
    case "brackets": return { ...base, x: 110, y: 84, w: 246, h: 260, len: 14, width: 2, color: "#eef0f2" };
    case "stripes": return { ...base, x: 118, y: 342, w: 70, h: 8, color: "#ffe13a", bg: "#16181c", step: 10 };
    case "track": return { ...base, d: 448, width: 16, start: 0, end: 360, color: "#3a3d44", opacity: 1, segments: 0 };
    case "ticks": return { ...base, d: 448, start: 180, end: 360, count: 60, major: 5, len: 12, majorLen: 18, inset: 12,
      width: 1, majorWidth: 2, color: "#eef0f2" };
    case "ring": return { ...base, source: "minute", d: 448, width: 16, start: 180, end: 360, color: "#eef0f2" };
    case "weekday": return { ...base, x: 180, y: 366, w: 106, h: 32, size: 22, font: defaultFont, color: "#ffe13a" };
    default: return { ...base, kind: "number", source: kind, x: 183, y: 200, digit_w: 50, digit_h: 80, size: 76,
      font: defaultFont, color: "#ffffff", digits: kind === "battery" ? 3 : 2 };
  }
}

/* ---------- geometry ---------- */
function bounds(e) {
  switch (e.kind) {
    case "image": case "rect": case "brackets": case "stripes": case "weekday": return [e.x, e.y, e.w, e.h];
    case "text": { ctx.font = `${e.size}px ${fontFamily(e.font)}`; const w = ctx.measureText(e.text).width; return [e.x, e.y, w, e.size * 1.25]; }
    case "number": return [e.x, e.y, e.digits * e.digit_w + 4, e.digit_h];
    case "track": case "ticks": case "ring": return [C - e.d / 2, C - e.d / 2, e.d, e.d];
    default: return null;
  }
}
const rad = (deg) => (deg - 90) * Math.PI / 180;
function cutPath(c, x, y, w, h, k) {
  c.beginPath();
  c.moveTo(x + k, y); c.lineTo(x + w, y); c.lineTo(x + w, y + h - k); c.lineTo(x + w - k, y + h); c.lineTo(x, y + h); c.lineTo(x, y + k);
  c.closePath();
}
function shapePath(c, e) {
  const shape = e.shape || "cut";
  if (shape === "circle") { c.beginPath(); c.ellipse(e.x + e.w / 2, e.y + e.h / 2, e.w / 2, e.h / 2, 0, 0, Math.PI * 2); }
  else if (shape === "rect") { c.beginPath(); c.rect(e.x, e.y, e.w, e.h); }
  else if (shape === "round") {
    const lim = (r) => Math.max(0, Math.min(r ?? 16, e.w / 2, e.h / 2));
    const radii = e.corners === "individual" ? [e.rTL, e.rTR, e.rBR, e.rBL].map((r) => lim(r ?? e.radius)) : lim(e.radius);
    c.beginPath(); c.roundRect(e.x, e.y, e.w, e.h, radii);
  }
  else cutPath(c, e.x, e.y, e.w, e.h, e.cut ?? 0);
}
function hexA(hex, a) {
  const n = parseInt(hex.slice(1), 16);
  return `rgba(${n >> 16},${(n >> 8) & 255},${n & 255},${a})`;
}

/* ---------- images and filters ---------- */
function image(src) {
  if (!src) return null;
  if (!imgCache.has(src)) { const im = new Image(); im.onload = draw; im.src = src; imgCache.set(src, im); }
  const im = imgCache.get(src);
  return im.complete && im.naturalWidth ? im : null;
}
function coverDraw(c, im, e, w, h, filter) {
  const scale = Math.max(w / im.naturalWidth, h / im.naturalHeight) * e.zoom;
  const dw = im.naturalWidth * scale, dh = im.naturalHeight * scale;
  const ox = (w - dw) / 2 + e.panX * (dw - w) / 2, oy = (h - dh) / 2 + e.panY * (dh - h) / 2;
  const adj = `brightness(${e.brightness ?? 1}) contrast(${e.contrast ?? 1}) saturate(${e.saturation ?? 1}) hue-rotate(${e.hue ?? 0}deg) blur(${e.blur ?? 0}px)`;
  c.filter = filter && filter !== "none" ? filter : adj;
  c.drawImage(im, ox, oy, dw, dh);
  c.filter = "none";
}
const lineCache = new Map();
function lineArt(im, e, color, alpha) {
  const key = [e.src.length, e.src.slice(-40), e.w, e.h, e.zoom, e.panX, e.panY, color, alpha].join("|");
  if (lineCache.has(key)) return lineCache.get(key);
  const w = Math.round(e.w), h = Math.round(e.h);
  const layer = (blur) => {
    const c = new OffscreenCanvas(w, h), x = c.getContext("2d");
    coverDraw(x, im, e, w, h, `grayscale(1) blur(${blur}px)`);
    return x.getImageData(0, 0, w, h).data;
  };
  const fine = layer(0.8), wide = layer(2.6);
  const diff = new Float32Array(w * h);
  const hist = new Uint32Array(256);
  for (let i = 0; i < w * h; i++) {
    const v = Math.max(0, wide[i * 4] - fine[i * 4]);
    diff[i] = v; hist[Math.min(255, v | 0)]++;
  }
  let acc = 0, hi = 255;
  for (let v = 255; v >= 0; v--) { acc += hist[v]; if (acc > w * h * 0.01) { hi = Math.max(1, v); break; } }
  const out = new OffscreenCanvas(w, h), ox = out.getContext("2d"), img = ox.createImageData(w, h);
  const n = parseInt(color.slice(1), 16), r = n >> 16, g = (n >> 8) & 255, b = n & 255;
  for (let i = 0; i < w * h; i++) {
    const v = Math.min(255, diff[i] * 255 / hi);
    const a = v < 45 ? 0 : Math.min(255, (v - 45) * 3);
    img.data[i * 4] = r; img.data[i * 4 + 1] = g; img.data[i * 4 + 2] = b; img.data[i * 4 + 3] = a * alpha;
  }
  ox.putImageData(img, 0, 0);
  lineCache.set(key, out);
  if (lineCache.size > 12) lineCache.delete(lineCache.keys().next().value);
  return out;
}

/* ---------- drawing ---------- */
function drawStatic(c, e) {
  c.save();
  if (e.kind !== "fill") c.globalAlpha = e.opacity ?? 1;
  if (e.glow > 0) { c.shadowColor = e.glowColor || e.color || e.stroke || "#ffffff"; c.shadowBlur = e.glow; }
  switch (e.kind) {
    case "fill": c.fillStyle = e.color; c.fillRect(0, 0, S, S); break;
    case "grid":
      c.strokeStyle = hexA(e.color, e.opacity); c.lineWidth = 1;
      for (let k = 0.5; k < S; k += e.step) { c.beginPath(); c.moveTo(k, 0); c.lineTo(k, S); c.moveTo(0, k); c.lineTo(S, k); c.stroke(); }
      break;
    case "image": {
      const im = image(e.src);
      shapePath(c, e); c.save(); c.clip();
      if (!im) {
        c.fillStyle = "#26232b"; c.fillRect(e.x, e.y, e.w, e.h);
        c.fillStyle = "#a49da8"; c.font = "14px sans-serif"; c.textAlign = "center";
        c.fillText("Drop art here", e.x + e.w / 2, e.y + e.h / 2);
      } else if (e.filter === "lineart") {
        c.drawImage(lineArt(im, e, e.lineColor || "#eef0f2", 1), e.x, e.y);
      } else {
        c.translate(e.x, e.y);
        coverDraw(c, im, e, e.w, e.h, e.filter === "mono" ? "grayscale(1)" : "none");
        if (e.filter === "scanlines") { c.fillStyle = "rgba(0,0,0,.16)"; for (let y = 0; y < e.h; y += 3) c.fillRect(0, y, e.w, 1); }
      }
      c.restore();
      if (e.outlineW > 0) { shapePath(c, e); c.strokeStyle = e.outline; c.lineWidth = e.outlineW; c.stroke(); }
      break;
    }
    case "rect":
      shapePath(c, e);
      c.fillStyle = hexA(e.fill, e.fillOpacity); c.fill();
      if (e.strokeW > 0) { c.strokeStyle = e.stroke; c.lineWidth = e.strokeW; c.stroke(); }
      break;
    case "text":
      c.fillStyle = e.color; c.textBaseline = "top";
      c.font = `${e.weight || ""} ${e.size}px ${fontFamily(e.font)}`.trim();
      c.letterSpacing = (e.spacing || 0) + "px";
      c.fillText(e.text, e.x, e.y);
      break;
    case "brackets": {
      c.strokeStyle = e.color; c.lineWidth = e.width; const L = e.len;
      c.beginPath();
      c.moveTo(e.x + e.w - L, e.y); c.lineTo(e.x + e.w, e.y); c.lineTo(e.x + e.w, e.y + L);
      c.moveTo(e.x + L, e.y + e.h); c.lineTo(e.x, e.y + e.h); c.lineTo(e.x, e.y + e.h - L);
      c.stroke(); break;
    }
    case "stripes":
      c.beginPath(); c.rect(e.x, e.y, e.w, e.h); c.clip();
      c.fillStyle = e.color; c.fillRect(e.x, e.y, e.w, e.h); c.fillStyle = e.bg;
      for (let k = -e.h; k < e.w; k += e.step) {
        c.beginPath(); c.moveTo(e.x + k, e.y + e.h); c.lineTo(e.x + k + e.step / 2, e.y + e.h);
        c.lineTo(e.x + k + e.step / 2 + e.h, e.y); c.lineTo(e.x + k + e.h, e.y); c.fill();
      }
      break;
    case "track": {
      const r = e.d / 2 - e.width / 2;
      c.strokeStyle = e.color; c.lineWidth = e.width; c.lineCap = e.cap || "butt";
      if (e.segments > 0) {
        const span = (e.end - e.start) / e.segments, gap = Math.min(2.4, span / 4);
        for (let i = 0; i < e.segments; i++) { c.beginPath(); c.arc(C, C, r, rad(e.start + i * span + gap / 2), rad(e.start + (i + 1) * span - gap / 2)); c.stroke(); }
      } else { c.beginPath(); c.arc(C, C, r, rad(e.start), rad(e.end)); c.stroke(); }
      break;
    }
    case "ticks": {
      const r = e.d / 2 - e.inset;
      c.strokeStyle = e.color;
      for (let i = 0; i <= e.count; i++) {
        const a = rad(e.start + (e.end - e.start) * i / e.count), major = e.major > 0 && i % e.major === 0;
        const L = major ? e.majorLen : e.len;
        c.lineWidth = major ? e.majorWidth : e.width; c.globalAlpha = (e.opacity ?? 1) * (major ? 1 : (e.minorOpacity ?? 0.5));
        c.beginPath(); c.moveTo(C + (r - L) * Math.cos(a), C + (r - L) * Math.sin(a)); c.lineTo(C + r * Math.cos(a), C + r * Math.sin(a)); c.stroke();
      }
      break;
    }
  }
  c.restore();
}
function drawLive(c, e) {
  c.save();
  c.globalAlpha = e.opacity ?? 1;
  if (e.kind === "number") {
    const text = (SAMPLE[e.source] || "00").padStart(e.digits, e.digits === 3 && e.source === "battery" ? " " : "0").slice(-e.digits).trim();
    c.font = `${e.size}px ${fontFamily(e.font)}`; c.fillStyle = e.color; c.textAlign = "center"; c.textBaseline = "middle";
    const w = e.digits * e.digit_w + 4, start = e.x + (w - text.length * e.digit_w) / 2;
    [...text].forEach((ch, i) => c.fillText(ch, start + e.digit_w * (i + 0.5), e.y + e.digit_h / 2 + e.size * 0.04));
  } else if (e.kind === "weekday") {
    c.font = `${e.size}px ${fontFamily(e.font)}`; c.fillStyle = e.color; c.textAlign = "center"; c.textBaseline = "middle";
    c.fillText("WED", e.x + e.w / 2, e.y + e.h / 2);
  } else if (e.kind === "ring") {
    c.strokeStyle = e.color; c.lineWidth = e.width;
    c.beginPath(); c.arc(C, C, e.d / 2 - e.width / 2, rad(e.start), rad(e.start + (e.end - e.start) * RING_FILL)); c.stroke();
  }
  c.restore();
}
function duplicate(e) {
  const c = JSON.parse(JSON.stringify(e)); c.id = uid(); c.wallpaper = false;
  if ("x" in c) { c.x += 12; c.y += 12; }
  els().splice(els().indexOf(e) + 1, 0, c); selected = c.id; commit(); refresh();
}
function render(c, list, withLive) {
  c.clearRect(0, 0, S, S);
  c.fillStyle = "#000"; c.fillRect(0, 0, S, S);
  for (const e of list) if (!e.hidden) (LIVE.has(e.kind) ? (withLive && drawLive(c, e)) : drawStatic(c, e));
}
let guides = null;
function draw() {
  render(ctx, els(), true);
  if (guides && (guides.v || guides.h)) {
    ctx.save(); ctx.strokeStyle = "#ff5fa2"; ctx.lineWidth = 1; ctx.setLineDash([4, 4]); ctx.beginPath();
    if (guides.v) { ctx.moveTo(C + 0.5, 0); ctx.lineTo(C + 0.5, S); }
    if (guides.h) { ctx.moveTo(0, C + 0.5); ctx.lineTo(S, C + 0.5); }
    ctx.stroke(); ctx.restore();
  }
  const e = sel(), b = e && bounds(e);
  if (b) {
    ctx.save(); ctx.setLineDash([5, 4]); ctx.strokeStyle = "#ffb0c8"; ctx.lineWidth = 1.5;
    ctx.strokeRect(b[0] - 0.5, b[1] - 0.5, b[2] + 1, b[3] + 1);
    if (resizable(e)) { ctx.setLineDash([]); ctx.fillStyle = "#ffb0c8"; ctx.fillRect(b[0] + b[2] - 5, b[1] + b[3] - 5, 10, 10); }
    ctx.restore();
  }
}
const resizable = (e) => ["image", "rect", "brackets", "stripes", "weekday", "number"].includes(e.kind);

/* ---------- layers and properties ---------- */
function describe(e) {
  if (e.kind === "number") return SOURCE_LABEL[e.source] || e.source;
  if (e.kind === "ring") return "Ring · " + (SOURCE_LABEL[e.source] || e.source);
  if (e.kind === "text") return "Label · " + e.text.slice(0, 14);
  if (e.wallpaper) return "Wallpaper";
  return { image: "Image", fill: "Background", grid: "Grid", rect: "Panel", brackets: "Brackets", stripes: "Hazard stripes",
    track: "Ring track", ticks: "Tick scale", weekday: "Weekday" }[e.kind] || e.kind;
}
function refreshLayers() {
  const ol = $("layers"); ol.innerHTML = "";
  [...els()].reverse().forEach((e) => {
    const li = document.createElement("li");
    li.className = (e.id === selected ? "sel " : "") + (LIVE.has(e.kind) ? "live " : "") + (e.hidden ? "off" : "");
    li.innerHTML = `<span class="kind"></span><button title="${e.hidden ? "Show" : "Hide"}">${e.hidden ? "○" : "◉"}</button><button title="Duplicate">⧉</button><button title="Move up">↑</button><button title="Move down">↓</button><button title="Delete">✕</button>`;
    li.querySelector(".kind").textContent = describe(e);
    li.onclick = (ev) => {
      const list = els(), i = list.indexOf(e), t = ev.target.title;
      if (t === "Move up" && i < list.length - 1) [list[i], list[i + 1]] = [list[i + 1], list[i]];
      else if (t === "Move down" && i > 0) [list[i], list[i - 1]] = [list[i - 1], list[i]];
      else if (t === "Delete") { list.splice(i, 1); if (selected === e.id) selected = null; }
      else if (t === "Hide" || t === "Show") e.hidden = !e.hidden;
      else if (t === "Duplicate") { duplicate(e); return; }
      else { selected = e.id; return refresh(); }
      commit(); refresh();
    };
    ol.appendChild(li);
  });
}
const DEFAULTS = { corners: "linked", rTL: 16, rTR: 16, rBR: 16, rBL: 16, opacity: 1, glow: 0, brightness: 1, contrast: 1, saturation: 1, hue: 0, blur: 0, minorOpacity: 0.5,
  radius: 16, spacing: 0, cap: "butt", weight: "", shape: "cut", glowColor: "#ffffff", lineColor: "#eef0f2" };
const LABELS = { rTL: "top left", rTR: "top right", rBR: "bottom right", rBL: "bottom left", outlineW: "outline width",
  strokeW: "stroke width", fillOpacity: "fill opacity", glowColor: "glow colour", lineColor: "line colour", panX: "pan x", panY: "pan y",
  digit_w: "digit width", digit_h: "digit height", majorLen: "major length", majorWidth: "major width", minorOpacity: "minor opacity" };
const STYLE = [["opacity", "range", 0, 1, 0.01], ["glow", "range", 0, 40, 1], ["glowColor", "color"]];
const FIELDS = {
  image: [["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"], ["shape", ["cut", "round", "rect", "circle"]], ["cut", "num"],
    ["corners", ["linked", "individual"]], ["radius", "range", 0, 200, 1], ["rTL", "range", 0, 200, 1], ["rTR", "range", 0, 200, 1],
    ["rBR", "range", 0, 200, 1], ["rBL", "range", 0, 200, 1], ["zoom", "range", 1, 5, 0.05], ["panX", "range", -1, 1, 0.01], ["panY", "range", -1, 1, 0.01],
    ["filter", ["none", "scanlines", "mono", "lineart"]], ["lineColor", "color"], ["brightness", "range", 0, 2, 0.02],
    ["contrast", "range", 0, 2, 0.02], ["saturation", "range", 0, 2, 0.02], ["hue", "range", -180, 180, 1], ["blur", "range", 0, 10, 0.5],
    ["outline", "color"], ["outlineW", "num"], ...STYLE, ["src", "file"]],
  fill: [["color", "color"]],
  grid: [["step", "num"], ["color", "color"], ...STYLE],
  rect: [["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"], ["shape", ["cut", "round", "rect", "circle"]], ["cut", "num"],
    ["corners", ["linked", "individual"]], ["radius", "range", 0, 200, 1], ["rTL", "range", 0, 200, 1], ["rTR", "range", 0, 200, 1],
    ["rBR", "range", 0, 200, 1], ["rBL", "range", 0, 200, 1], ["fill", "color"], ["fillOpacity", "range", 0, 1, 0.01], ["stroke", "color"], ["strokeW", "num"], ...STYLE],
  text: [["text", "text"], ["x", "num"], ["y", "num"], ["size", "num"], ["font", "font"], ["weight", ["", "300", "400", "500", "600", "700", "800"]],
    ["spacing", "range", -2, 12, 0.5], ["color", "color"], ...STYLE],
  brackets: [["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"], ["len", "num"], ["width", "num"], ["color", "color"], ...STYLE],
  stripes: [["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"], ["step", "num"], ["color", "color"], ["bg", "color"], ...STYLE],
  track: [["d", "num"], ["width", "num"], ["start", "num"], ["end", "num"], ["segments", "num"], ["cap", ["butt", "round"]], ["color", "color"], ...STYLE],
  ticks: [["d", "num"], ["start", "num"], ["end", "num"], ["count", "num"], ["major", "num"], ["inset", "num"], ["len", "num"],
    ["majorLen", "num"], ["width", "num"], ["majorWidth", "num"], ["minorOpacity", "range", 0, 1, 0.01], ["color", "color"], ...STYLE],
  ring: [["source", ["hour12", "hour", "minute", "second", "day", "month", "battery"]], ["d", "num"], ["width", "num"],
    ["start", "num"], ["end", "num"], ["color", "color"]],
  weekday: [["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"], ["size", "num"], ["font", "font"], ["color", "color"], ["opacity", "range", 0.1, 1, 0.01]],
  number: [["source", ["hour", "hour24", "minute", "second", "day", "month", "battery"]], ["x", "num"], ["y", "num"],
    ["digit_w", "num"], ["digit_h", "num"], ["size", "num"], ["digits", ["2", "3"]], ["font", "font"], ["color", "color"], ["opacity", "range", 0.1, 1, 0.01]],
};
function refreshFields() {
  const box = $("fields"), e = sel();
  if (!e) { box.innerHTML = `<p class="hint">Select something on the watch, or add an element.</p>`; return; }
  box.innerHTML = "";
  const other = screen === "main" ? "aod" : "main";
  const bar = document.createElement("div"); bar.className = "propbar";
  bar.innerHTML = `<button class="tonal">Copy to ${other === "aod" ? "Always-on" : "Main"}</button><button class="text">Duplicate</button>`;
  bar.children[0].onclick = () => {
    const c = JSON.parse(JSON.stringify(e)); c.id = uid();
    if (c.wallpaper) project.screens[other] = project.screens[other].filter((x) => !x.wallpaper);
    project.screens[other].push(c); commit(); status(`Copied to the ${other === "aod" ? "always-on" : "main"} screen.`);
  };
  bar.children[1].onclick = () => duplicate(e);
  box.appendChild(bar);
  if (e.kind === "ring") box.insertAdjacentHTML("beforeend", `<p class="hint">Angles: 0 = 12 o'clock, clockwise. Preview shows ${Math.round(RING_FILL * 100)}% full.</p>`);
  const hidden = (key) => (["rTL", "rTR", "rBR", "rBL"].includes(key) && e.corners !== "individual")
    || (["radius", "rTL", "rTR", "rBR", "rBL", "corners"].includes(key) && (e.shape || "cut") !== "round")
    || (key === "radius" && e.corners === "individual") || (key === "cut" && (e.shape || "cut") !== "cut");
  for (const [key, type, min, max, step] of FIELDS[e.kind] || []) {
    if (hidden(key)) continue;
    const lab = document.createElement("label"); lab.textContent = LABELS[key] || key;
    let inp;
    if (Array.isArray(type)) { inp = document.createElement("select"); type.forEach((o) => inp.add(new Option(o, o))); }
    else if (type === "font") { inp = document.createElement("select"); fonts.forEach((f) => inp.add(new Option(f.name, f.path))); }
    else if (type === "file") { inp = document.createElement("button"); inp.className = "tonal"; inp.textContent = "Choose image…"; inp.onclick = () => pickFile(e); }
    else { inp = document.createElement("input"); inp.type = { num: "number", range: "range", color: "color", text: "text" }[type];
      if (type === "range") { inp.min = min; inp.max = max; inp.step = step; } }
    if (type !== "file") {
      inp.value = String(e[key] ?? DEFAULTS[key] ?? "");
      inp.oninput = () => {
        let v = inp.value;
        if (type === "num" || type === "range" || key === "digits") v = Number(v);
        e[key] = v; draw(); if (key === "text" || key === "source") refreshLayers();
        if (["shape", "corners"].includes(key)) refreshFields();
        commitSoon();
      };
    }
    lab.appendChild(inp);
    if (type === "range") {
      const out = document.createElement("output"); out.textContent = inp.value;
      inp.addEventListener("input", () => out.textContent = inp.value); lab.appendChild(out);
    }
    box.appendChild(lab);
  }
}
function refresh() { draw(); refreshLayers(); refreshFields(); }

/* ---------- adding, dragging, dropping ---------- */
function add(kind, extra) {
  const e = { ...make(kind), ...extra };
  if (e.kind === "fill") els().unshift(e); else els().push(e);
  selected = e.id; commit(); refresh(); return e;
}
document.querySelectorAll("[data-add]").forEach((b) => b.onclick = () => {
  const e = add(b.dataset.add);
  if (e.kind === "image") pickFile(e);
});
function readFile(file) { return new Promise((ok) => { const r = new FileReader(); r.onload = () => ok(r.result); r.readAsDataURL(file); }); }
function pickFile(e) {
  $("filePick").onchange = async () => { const f = $("filePick").files[0]; if (f) { e.src = await readFile(f); refresh(); } $("filePick").value = ""; };
  $("filePick").click();
}
function pointer(ev) { const r = canvas.getBoundingClientRect(); return [(ev.clientX - r.left) * S / r.width, (ev.clientY - r.top) * S / r.height]; }
function hit(x, y) {
  for (const e of [...els()].reverse()) {
    const b = bounds(e); if (!b) continue;
    if (["track", "ticks", "ring"].includes(e.kind)) {
      const d = Math.hypot(x - C, y - C), r = e.d / 2;
      if (d <= r && d >= r - Math.max(e.width || 0, e.majorLen || 0, 14) - (e.inset || 0)) return e;
      continue;
    }
    if (x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3]) return e;
  }
  return null;
}
canvas.addEventListener("pointerdown", (ev) => {
  const [x, y] = pointer(ev), cur = sel(), b = cur && bounds(cur);
  if (cur && b && resizable(cur) && Math.abs(x - (b[0] + b[2])) < 9 && Math.abs(y - (b[1] + b[3])) < 9) {
    drag = { mode: "resize", e: cur, x, y, start: { ...cur } };
  } else {
    const e = hit(x, y); selected = e ? e.id : null;
    if (e && !["track", "ticks", "ring"].includes(e.kind)) drag = { mode: "move", e, x, y, ox: e.x, oy: e.y };
    refresh();
  }
  canvas.setPointerCapture(ev.pointerId);
});
canvas.addEventListener("pointermove", (ev) => {
  if (!drag) return;
  const [x, y] = pointer(ev), dx = Math.round(x - drag.x), dy = Math.round(y - drag.y), e = drag.e;
  if (drag.mode === "move") {
    e.x = drag.ox + dx; e.y = drag.oy + dy; guides = null;
    const b = bounds(e);
    if (b && !ev.altKey) {
      const cx = b[0] + b[2] / 2, cy = b[1] + b[3] / 2;
      guides = {};
      if (Math.abs(cx - C) < 5) { e.x += Math.round(C - cx); guides.v = true; }
      if (Math.abs(cy - C) < 5) { e.y += Math.round(C - cy); guides.h = true; }
    }
  }
  else if (e.kind === "number") {
    const k = Math.max(0.2, (drag.start.digit_h + dy) / drag.start.digit_h);
    e.digit_h = Math.round(drag.start.digit_h * k); e.digit_w = Math.round(drag.start.digit_w * k); e.size = Math.round(drag.start.size * k);
  } else { e.w = Math.max(8, drag.start.w + dx); e.h = Math.max(4, drag.start.h + dy); }
  draw();
});
canvas.addEventListener("pointerup", () => { if (drag) { drag = null; guides = null; commit(); draw(); refreshFields(); } });
document.addEventListener("keydown", (ev) => {
  if (ev.target.closest("input,select,textarea")) return;
  const k = ev.key.toLowerCase();
  if ((ev.ctrlKey || ev.metaKey) && k === "z") { ev.preventDefault(); return ev.shiftKey ? redo() : undo(); }
  if ((ev.ctrlKey || ev.metaKey) && k === "y") { ev.preventDefault(); return redo(); }
  const e = sel(); if (!e) return;
  if ((ev.ctrlKey || ev.metaKey) && k === "d") { ev.preventDefault(); return duplicate(e); }
  const step = ev.shiftKey ? 10 : 1, moves = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] };
  if (moves[ev.key] && "x" in e) { e.x += moves[ev.key][0]; e.y += moves[ev.key][1]; ev.preventDefault(); refresh(); }
  if (moves[ev.key]) commitSoon();
  if (ev.key === "Delete") { els().splice(els().indexOf(e), 1); selected = null; commit(); refresh(); }
});
const watch = document.querySelector(".watch");
watch.addEventListener("dragover", (ev) => { ev.preventDefault(); watch.classList.add("drop"); });
watch.addEventListener("dragleave", () => watch.classList.remove("drop"));
watch.addEventListener("drop", async (ev) => {
  ev.preventDefault(); watch.classList.remove("drop");
  const f = [...ev.dataTransfer.files].find((x) => x.type.startsWith("image/")); if (!f) return;
  const src = await readFile(f), [x, y] = pointer(ev), target = hit(x, y);
  if (target && target.kind === "image") { target.src = src; selected = target.id; refresh(); }
  else add("image", { src, x: Math.round(x - 115), y: Math.round(y - 122) });
});

/* ---------- screens, AOD ---------- */
document.querySelectorAll(".tab").forEach((t) => t.onclick = () => {
  document.querySelectorAll(".tab").forEach((x) => x.classList.toggle("active", x === t));
  screen = t.dataset.screen; selected = null; refresh();
});
function dim(hex, k = 0.68) {
  const n = parseInt(hex.slice(1), 16), f = (v) => Math.round(v * k).toString(16).padStart(2, "0");
  return "#" + f(n >> 16) + f((n >> 8) & 255) + f(n & 255);
}
$("btnMakeAod").onclick = () => {
  if (project.screens.aod.length && !confirm("Replace the current always-on screen?")) return;
  const out = [{ id: uid(), kind: "fill", color: "#000000" }];
  for (const e of project.screens.main) {
    const c = JSON.parse(JSON.stringify(e)); c.id = uid();
    if (["fill", "grid", "track", "ring", "stripes"].includes(c.kind)) continue;
    if (c.kind === "image") { c.filter = "lineart"; c.lineColor = "#a8aaae"; c.opacity = 0.6; c.outline = dim(c.outline); c.outlineW = 1; }
    if (c.kind === "rect") { c.fill = "#000000"; c.fillOpacity = 1; c.stroke = dim(c.stroke); c.strokeW = 1; }
    if ("color" in c && c.kind !== "fill") c.color = dim(c.color);
    out.push(c);
  }
  project.screens.aod = out;
  document.querySelector('.tab[data-screen="aod"]').click();
  status("Always-on screen generated: art turned into dimmed line art, colours dimmed, rings and grid removed.");
};

/* ---------- export ---------- */
function layoutFor(list) {
  if (!list.length) return null;
  const off = document.createElement("canvas"); off.width = off.height = S;
  render(off.getContext("2d"), list, false);
  const widgets = [];
  for (const e of list) {
    if (e.hidden) continue;
    if (e.kind === "number") widgets.push({ type: "number", source: e.source, x: e.x, y: e.y, digit_w: e.digit_w, digit_h: e.digit_h,
      size: e.size, font: e.font, color: e.color, digits: Number(e.digits), opacity: e.opacity ?? 1 });
    else if (e.kind === "weekday") widgets.push({ type: "weekday", x: e.x, y: e.y, w: e.w, h: e.h, size: e.size, font: e.font, color: e.color, opacity: e.opacity ?? 1 });
    else if (e.kind === "ring") widgets.push({ type: "ring", source: e.source, x: Math.round(C - e.d / 2), y: Math.round(C - e.d / 2), d: e.d,
      start: e.start, end: e.end, width: e.width, color: e.color });
  }
  return { background: off.toDataURL("image/png"), widgets };
}
function layout() {
  project.name = $("faceName").value || "My Face";
  return { name: project.name, main: layoutFor(project.screens.main), aod: layoutFor(project.screens.aod) };
}
async function api(path, body, as = "json") {
  const r = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  if (!r.ok) { let m = r.statusText; try { const j = await r.json(); m = j.error || j.log || m; } catch {} throw new Error(m); }
  return as === "blob" ? r.blob() : r.json();
}
async function busy(btn, label, fn) {
  btn.disabled = true; status(label);
  try { await fn(); } catch (err) { status("Failed: " + err.message); } finally { btn.disabled = false; }
}
$("btnPreview").onclick = () => busy($("btnPreview"), "Rendering on the watch firmware (about 40 s)…", async () => {
  saveProject(true).catch(() => {});
  const blob = await api("/api/preview", { layout: layout(), screen }, "blob");
  $("emuImg").src = URL.createObjectURL(blob); $("emuWrap").hidden = false;
  status(`Emulator render of the ${screen === "aod" ? "always-on" : "main"} screen.`);
});
$("btnDownload").onclick = () => busy($("btnDownload"), "Building…", async () => {
  saveProject(true).catch(() => {});
  const blob = await api("/api/build", { layout: layout() }, "blob");
  const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = project.name.replace(/\s+/g, "-") + ".bin"; a.click();
  status(`Built ${Math.round(blob.size / 1024)} KB.`);
});
let stockFaces = null;
/* Face id the watch derives from a name (FNV-1a over UTF-16 units). */
function dialId(name) {
  let h = 0x811c9dc5;
  for (let i = 0; i < name.length; i++) { h ^= name.charCodeAt(i); h = Math.imul(h, 0x01000193) >>> 0; }
  return 10000 + (h % (0x7fffffff - 10000));
}
async function loadWatchFaces() {
  const grid = $("slotGrid"); grid.innerHTML = `<p class="hint">Asking your phone…</p>`;
  try {
    if (!stockFaces) stockFaces = await (await fetch("stock-faces.json")).json();
    const r = await api("/api/phone-faces", { url: $("phoneUrl").value, token: $("phoneToken").value });
    const full = r.capacity && r.faces.length >= r.capacity;
    const self = dialId(project.name);
    $("slotNote").textContent = r.readAt ? `From your watch, read ${new Date(r.readAt).toLocaleString().replace(/\.$/, "")}` +
      (r.capacity ? ` · ${r.faces.length} of ${r.capacity} used${full ? ", so pick one to replace" : ""}.` : ".")
      : "Your phone hasn't read the watch yet: open Face Sender and tap Refresh under On your watch.";
    grid.innerHTML = "";
    const cell = (id, name, sub, img) => {
      const b = document.createElement("button"); b.type = "button"; b.className = "slot" + (Number($("oldId").value) === id ? " on" : "");
      b.innerHTML = `<span class="pic"></span><b></b><small></small>`;
      if (img) b.querySelector(".pic").style.backgroundImage = img.startsWith("/") ? `url("${img}")` : `url(data:image/png;base64,${img})`;
      else b.querySelector(".pic").textContent = id === 0 ? "+" : name.split(" ").map((w) => w[0]).join("").slice(0, 2);
      b.querySelector("b").textContent = name; b.querySelector("small").textContent = sub;
      b.onclick = () => { $("oldId").value = id; grid.querySelectorAll(".slot").forEach((x) => x.classList.toggle("on", x === b)); };
      grid.appendChild(b);
    };
    if (r.faces.some((f) => f.id === self)) $("oldId").value = self;
    else if (full && Number($("oldId").value) === 0) $("oldId").value = "";
    if (!full) cell(0, "Free slot", `${r.capacity ? r.capacity - r.faces.length + " open" : "if one is open"}`, null);
    for (const f of r.faces) cell(f.id, f.name, f.id === self ? "This face · update it" : f.ours ? "Added by you" : (f.group || "id " + f.id),
      f.preview || f.thumb || stockFaces[f.id]?.preview);
  } catch (err) {
    grid.innerHTML = `<p class="hint">Couldn't reach the phone (${err.message}). Type a face id instead.</p>`;
  }
}
$("btnSend").onclick = () => {
  $("phoneUrl").value = localStorage.phoneUrl || "http://lynx:47191"; $("phoneToken").value = localStorage.phoneToken || "";
  $("sendDialog").showModal();
  if ($("phoneToken").value) loadWatchFaces();
};
$("slotRefresh").onclick = () => { localStorage.phoneToken = $("phoneToken").value; loadWatchFaces(); };
$("sendDialog").addEventListener("close", () => {
  if ($("sendDialog").returnValue !== "go") return;
  if ($("oldId").value === "") return status("Your watch is full: open Send again and pick a face to replace.");
  const route = document.querySelector('input[name="route"]:checked').value, old_id = Number($("oldId").value) || 0;
  localStorage.phoneUrl = $("phoneUrl").value; localStorage.phoneToken = $("phoneToken").value;
  saveProject(true).catch(() => {});
  busy($("btnSend"), route === "phone" ? "Sending to the phone…" : "Uploading over Bluetooth (a few minutes)…", async () => {
    if (route === "phone") { const r = await api("/api/send-phone", { layout: { ...layout(), old_id }, url: $("phoneUrl").value, token: $("phoneToken").value }); status("Phone: " + r.phone); }
    else { const r = await api("/api/flash", { layout: layout(), old_id }); status(r.log); }
  });
});

/* ---------- wallpapers ---------- */
let wallList = null, wallFolder = "All";
async function openWallpapers() {
  $("wallTitle").textContent = `Wallpaper for the ${screen === "aod" ? "always-on" : "main"} screen`;
  if (!wallList) wallList = await (await fetch("/api/wallpapers")).json();
  const folders = ["All", ...new Set(wallList.map((w) => w.folder))];
  const chips = $("wallFolders"); chips.innerHTML = "";
  folders.forEach((f) => {
    const b = document.createElement("button"); b.className = "chip" + (f === wallFolder ? " on" : ""); b.textContent = f;
    b.onclick = () => { wallFolder = f; openWallpapers(); }; chips.appendChild(b);
  });
  const grid = $("wallGrid"); grid.innerHTML = "";
  for (const w of wallList.filter((w) => wallFolder === "All" || w.folder === wallFolder)) {
    const b = document.createElement("button"); b.className = "wcell"; b.title = w.name;
    b.innerHTML = `<img loading="lazy" alt="">`; b.querySelector("img").src = "/api/wallpaper-thumb/" + w.id;
    b.onclick = async () => {
      status("Loading wallpaper…");
      const blob = await (await fetch("/api/wallpaper/" + w.id)).blob();
      setWallpaper(await readFile(blob)); $("wallDialog").close();
    };
    grid.appendChild(b);
  }
  if (!$("wallDialog").open) $("wallDialog").showModal();
}
function setWallpaper(src) {
  const list = els(), old = list.find((e) => e.wallpaper);
  if (old) { old.src = src; selected = old.id; }
  else {
    const e = { ...make("image"), x: 0, y: 0, w: S, h: S, shape: "rect", outlineW: 0, src, wallpaper: true };
    const at = list[0] && list[0].kind === "fill" ? 1 : 0;
    list.splice(at, 0, e); selected = e.id;
  }
  commit(); refresh(); status(`Wallpaper set for the ${screen === "aod" ? "always-on" : "main"} screen. Zoom and pan it in Properties.`);
}
$("btnWallpaper").onclick = openWallpapers;
$("wallUpload").onclick = () => {
  $("filePick").onchange = async () => { const f = $("filePick").files[0]; if (f) { setWallpaper(await readFile(f)); $("wallDialog").close(); } $("filePick").value = ""; };
  $("filePick").click();
};
$("wallRemove").onclick = () => {
  const list = els(), i = list.findIndex((e) => e.wallpaper);
  if (i >= 0) { list.splice(i, 1); selected = null; commit(); refresh(); status("Wallpaper removed."); }
  $("wallDialog").close();
};

/* ---------- gallery ---------- */
function thumbnail() {
  const off = document.createElement("canvas"); off.width = off.height = 200;
  const big = document.createElement("canvas"); big.width = big.height = S;
  render(big.getContext("2d"), project.screens.main, true);
  const c = off.getContext("2d"); c.beginPath(); c.arc(100, 100, 100, 0, Math.PI * 2); c.clip(); c.drawImage(big, 0, 0, 200, 200);
  return off.toDataURL("image/png");
}
async function saveProject(quiet) {
  project.name = $("faceName").value || "My Face";
  await api("/api/projects", { name: project.name, project, thumb: thumbnail() });
  if (!quiet) status("Saved " + project.name + " to the gallery.");
}
function openProject(p, name) {
  project = p; if (name) project.name = name;
  $("faceName").value = project.name; selected = null;
  undoStack.length = 0; future.length = 0; commit();
  document.querySelector('.tab[data-screen="main"]').click(); $("gallery").close();
}
$("galleryImport").onclick = () => {
  const pick = document.createElement("input"); pick.type = "file"; pick.accept = ".bin";
  pick.onchange = async () => {
    const f = pick.files[0]; if (!f) return;
    try {
      const r = await api("/api/import", { file: await readFile(f) });
      openProject(r.project, (r.project.name + " 2").slice(0, 15));
      await saveProject(true);
      status(`Opened “${f.name}” as an editable copy, saved as “${project.name}”.` + (r.notes.length ? ` Not editable yet: ${r.notes.length} widget(s), such as hands.` : ""));
    } catch (e) { status("Couldn't open that face: " + e.message); }
  };
  pick.click();
};
async function openGallery() {
  const list = await (await fetch("/api/projects")).json(), grid = $("galleryGrid");
  grid.innerHTML = list.length ? "" : `<p class="hint">No saved faces yet. Press Save, or send a face, and it appears here.</p>`;
  for (const p of list) {
    const card = document.createElement("div"); card.className = "gcard";
    card.innerHTML = `<img alt=""><b></b><small></small><div><button class="tonal open">Open</button><button class="text dup">Clone</button><button class="text del">Delete</button></div>`;
    card.querySelector("img").src = "/api/thumb/" + encodeURIComponent(p.name) + "?t=" + p.modified;
    card.querySelector("b").textContent = p.name;
    card.querySelector("small").textContent = new Date(p.modified * 1000).toLocaleString();
    const load = async () => (await fetch("/api/projects/" + encodeURIComponent(p.name))).json();
    card.querySelector(".open").onclick = async () => { openProject(await load()); status("Opened " + project.name + "."); };
    card.querySelector(".dup").onclick = async () => {
      const name = prompt("Name for the copy (15 characters max):", (p.name + " 2").slice(0, 15));
      if (!name) return;
      openProject(await load(), name.slice(0, 15));
      await saveProject(true); status(`Made “${project.name}”, a copy of “${p.name}”. You're editing the copy.`);
    };
    card.querySelector(".del").onclick = async () => {
      if (!confirm(`Delete “${p.name}” from the gallery?`)) return;
      await api("/api/projects/delete", { name: p.name }); openGallery();
    };
    grid.appendChild(card);
  }
  if (!$("gallery").open) $("gallery").showModal();
}
$("btnGallery").onclick = openGallery;
$("btnSave").onclick = () => busy($("btnSave"), "Saving…", () => saveProject(false));
$("btnNew").onclick = () => { if (confirm("Start a new face?")) { project = blankProject(); $("faceName").value = project.name; selected = null; refresh(); } };

/* ---------- menu: firmware block ---------- */
function showFw(st, animate) {
  const knob = $("fwBlock").nextElementSibling;
  if (!animate) { knob.classList.add("instant"); setTimeout(() => knob.classList.remove("instant"), 50); }
  $("fwBlock").checked = !!st.blocked; $("fwBlock").disabled = false; knob.dataset.state = st.blocked ? "on" : "off";
  $("fwState").textContent = st.error ? "Not available: " + st.error
    : st.blocked ? "On: Nothing X can't check for watch firmware" : st.partial ? "Partly on, switch it to fix" : "Off: updates can be offered";
}
async function loadFw() {
  try { const r = await fetch("/api/firmware-block"); showFw(await r.json()); } catch (e) { showFw({ error: e.message }); }
}
$("btnMenu").onclick = (ev) => { ev.stopPropagation(); $("menu").hidden = !$("menu").hidden; if (!$("menu").hidden) loadFw(); };
document.addEventListener("click", (ev) => { if (!ev.target.closest(".menuwrap")) $("menu").hidden = true; });
$("fwBlock").onchange = async () => {
  const on = $("fwBlock").checked; $("fwBlock").nextElementSibling.dataset.state = on ? "on" : "off"; $("fwBlock").disabled = true; $("fwState").textContent = on ? "Turning on…" : "Turning off…";
  try { showFw(await api("/api/firmware-block", { on }), true); status(on ? "Firmware updates blocked." : "Firmware block removed."); }
  catch (e) { showFw({ error: e.message }); }
};

/* ---------- Endfield HUD template ---------- */
$("btnTemplate").onclick = () => {
  const Y = "#ffe13a", W = "#eef0f2";
  const m = (k, o) => ({ ...make(k), ...o });
  project = { name: "Endfield HUD", screens: { main: [
    m("fill", { color: "#16181c" }), m("grid", {}),
    m("track", { start: 0, end: 180, segments: 12, color: "#5a5222" }),
    m("track", { start: 180, end: 360, color: "#30333a" }),
    m("ticks", { start: 180, end: 360, count: 60, major: 5, color: W }),
    m("ticks", { start: 0, end: 180, count: 12, major: 1, majorLen: 14, majorWidth: 2, color: Y }),
    m("image", {}),
    m("rect", { x: 118, y: 226, w: 230, h: 92, cut: 0, fill: "#0e0f12", fillOpacity: 0.84, strokeW: 0 }),
    m("rect", { x: 229, y: 260, w: 8, h: 8, cut: 0, fill: Y, fillOpacity: 1, strokeW: 0 }),
    m("rect", { x: 229, y: 286, w: 8, h: 8, cut: 0, fill: Y, fillOpacity: 1, strokeW: 0 }),
    m("brackets", {}), m("stripes", {}),
    m("text", { text: "OPERATOR // ESTELLA", x: 122, y: 70 }),
    m("text", { text: "HR", x: 262, y: 46, color: Y }), m("text", { text: "MIN", x: 180, y: 46, color: W }),
    m("rect", { x: 181, y: 362, w: 104, h: 74, cut: 12, fill: "#0e0f12", fillOpacity: 1, stroke: Y, strokeW: 1 }),
    m("ring", { source: "hour12", start: 0, end: 180, color: Y }),
    m("ring", { source: "minute", start: 180, end: 360, color: W }),
    m("hour", { x: 117, y: 236, color: Y }), m("minute", { x: 245, y: 236, color: W }),
    m("weekday", { x: 180, y: 366, w: 106, h: 32, color: Y }),
    m("day", { x: 209, y: 398, digit_w: 22, digit_h: 36, size: 30, color: W }),
  ], aod: [] } };
  $("faceName").value = project.name; selected = null; commit();
  document.querySelector('.tab[data-screen="main"]').click();
  status("Template loaded. Drop your art onto the panel, then Generate from main for the always-on screen.");
};

$("btnUndo").onclick = undo; $("btnRedo").onclick = redo;
loadFonts().then(() => { commit(); refresh(); const h = location.hash;
  if (h.includes("endfield")) $("btnTemplate").click();
  if (h.includes("panel")) { selected = project.screens.main[7].id; refresh(); }
  if (h.includes("menu")) setTimeout(() => $("btnMenu").click(), 300);
  if (h.includes("gallery")) setTimeout(openGallery, 300);
  if (h.includes("wall")) setTimeout(openWallpapers, 300);
  if (h.includes("send=")) { localStorage.phoneToken = h.split("send=")[1]; setTimeout(() => $("btnSend").click(), 600); }
  if (h.startsWith("#open=")) fetch("/api/projects/" + h.slice(6).split("&")[0]).then((r) => r.json()).then((p) => { openProject(p); if (h.includes("&preview")) setTimeout(() => $("btnPreview").click(), 500); });
  if (h.includes("corners")) { const p = project.screens.main.find((x) => x.kind === "rect" && x.cut === 12); Object.assign(p, { shape: "round", corners: "individual", rTL: 30, rTR: 4, rBR: 30, rBL: 4 }); selected = p.id; refresh(); }
});
