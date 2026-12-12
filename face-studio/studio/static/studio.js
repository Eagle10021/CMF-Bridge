"use strict";
const S = 466, C = S / 2;
const $ = (id) => document.getElementById(id);
const canvas = $("canvas"), ctx = canvas.getContext("2d");
const LIVE = new Set(["number", "weekday", "ring", "hand", "pictures"]);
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
/* Extra items picked with Ctrl-click; `selected` stays the one whose properties show. */
const extra = new Set();
function group() { const ids = new Set([selected, ...extra]); return els().filter((e) => ids.has(e.id)); }
function pickOnly(id) { selected = id; extra.clear(); }
/* Ctrl-click: adds the item to the selection, or takes it out if it was already in. */
function toggleSel(id) {
  if (!id) return;
  if (id === selected) { const next = [...extra].find((x) => els().some((e) => e.id === x)); if (next) extra.delete(next); selected = next || null; }
  else if (extra.has(id)) extra.delete(id);
  else { if (selected) extra.add(selected); selected = id; }
  const n = group().length; if (n > 1) status(`${n} selected: drag one to move them together, or use the arrow keys.`);
}
const movable = (e) => "x" in e && !["track", "ticks", "ring", "hand"].includes(e.kind);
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
    case "image": return { ...base, x: 118, y: 92, w: 230, h: 244, src: null, shape: "rect", cut: 26, radius: 24, zoom: 1, panX: 0, panY: 0,
      filter: "none", opacity: 1, outline: "#ffe13a", outlineW: 0 };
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
    case "hand-hour": return { ...base, kind: "hand", source: "hour", style: "sword", color: "#ffffff", length: 125, width: 16, tail: 20,
      cap: 0, capColor: "#ff5fa2", outline: "#000000", outlineW: 0, src: null, opacity: 1 };
    case "hand-minute": return { ...base, kind: "hand", source: "minute", style: "sword", color: "#ffffff", length: 190, width: 11, tail: 24,
      cap: 0, capColor: "#ff5fa2", outline: "#000000", outlineW: 0, src: null, opacity: 1 };
    case "hand-second": return { ...base, kind: "hand", source: "second", style: "needle", color: "#ff5fa2", length: 205, width: 4, tail: 42,
      cap: 9, capColor: "#ff5fa2", outline: "#000000", outlineW: 0, src: null, opacity: 1 };
    case "pictures": return { ...base, source: "weekday", x: 163, y: 296, w: 140, h: 70, fit: "cover", radius: 14, images: {}, opacity: 1 };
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
    case "pictures": return [e.x, e.y, e.w, e.h];
    case "hand": { const r = Math.max(e.length, e.tail, e.cap || 0) + 4; return [C - r, C - r, 2 * r, 2 * r]; }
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
/* Sample time in the editor: 10:08:42 on Wednesday the 9th of December. */
const HAND_ANGLE = { hour: (10 + 8 / 60) * 30, minute: 8 * 6 + 42 / 10, second: 42 * 6 };
const PICK = {
  weekday: { name: "Weekday", labels: ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"], sample: 3 },
  month: { name: "Month", labels: ["Dec", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov"], sample: 0 },
  ampm: { name: "AM / PM", labels: ["AM", "PM"], sample: 0 },
  hour: { name: "Hour", labels: ["12", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"], sample: 10 },
};
const handCache = new Map();
/* The hand as the watch gets it: drawn pointing at 12 o'clock, with its pivot at (px, py). */
function handCanvas(e) {
  const key = JSON.stringify([e.style, e.color, e.length, e.width, e.tail, e.cap, e.capColor, e.outline, e.outlineW, e.opacity, e.src]);
  if (handCache.has(key)) return handCache.get(key);
  const L = Number(e.length), T = Number(e.tail), w = Number(e.width), r = Number(e.cap) || 0, o = Number(e.outlineW) || 0;
  const pad = o + 2;
  let cw = Math.ceil(Math.max(w, 2 * r)) + 2 * pad, ch = Math.ceil(L + Math.max(T, r)) + 2 * pad;
  let im = null, iw = 0;
  if (e.style === "image") {
    im = image(e.src); if (!im) return null;
    iw = im.naturalWidth * (L + T) / im.naturalHeight; cw = Math.max(cw, Math.ceil(iw) + 2 * pad);
  }
  cw += cw % 2;
  const cv = document.createElement("canvas"); cv.width = cw; cv.height = ch;
  const c = cv.getContext("2d"), px = cw / 2, py = L + pad;
  c.globalAlpha = e.opacity ?? 1;
  if (im) c.drawImage(im, px - iw / 2, py - L, iw, L + T);
  else {
    c.beginPath();
    if (e.style === "bar") c.roundRect(px - w / 2, py - L, w, L + T, w / 2);
    else if (e.style === "needle") {
      c.moveTo(px, py - L); c.lineTo(px + w / 2, py); c.lineTo(px + w * 0.35, py + T); c.lineTo(px - w * 0.35, py + T); c.lineTo(px - w / 2, py);
    } else {
      c.moveTo(px, py - L); c.lineTo(px + w / 2, py - L * 0.72); c.lineTo(px + w * 0.3, py + T); c.lineTo(px - w * 0.3, py + T); c.lineTo(px - w / 2, py - L * 0.72);
    }
    c.closePath();
    if (o) { c.lineWidth = o * 2; c.lineJoin = "round"; c.strokeStyle = e.outline; c.stroke(); }
    c.fillStyle = e.color; c.fill();
  }
  if (r) { c.beginPath(); c.arc(px, py, r, 0, Math.PI * 2); c.fillStyle = e.capColor; c.fill(); }
  const out = { cv, px, py };
  if (handCache.size > 60) handCache.clear();
  handCache.set(key, out);
  return out;
}
/* One state of a picture switcher at its widget size. */
function pictureCanvas(e, idx) {
  const im = image(e.images?.[idx]); if (!im) return null;
  const cv = document.createElement("canvas"); cv.width = e.w; cv.height = e.h;
  const c = cv.getContext("2d");
  if (e.radius) { c.beginPath(); c.roundRect(0, 0, e.w, e.h, Math.min(e.radius, e.w / 2, e.h / 2)); c.clip(); }
  const k = (e.fit === "contain" ? Math.min : Math.max)(e.w / im.naturalWidth, e.h / im.naturalHeight);
  const dw = im.naturalWidth * k, dh = im.naturalHeight * k;
  c.globalAlpha = e.opacity ?? 1;
  c.drawImage(im, (e.w - dw) / 2, (e.h - dh) / 2, dw, dh);
  return cv;
}
function drawLive(c, e) {
  c.save();
  c.globalAlpha = e.opacity ?? 1;
  if (e.kind === "hand") {
    c.globalAlpha = 1;
    const h = handCanvas(e);
    if (h) { c.translate(C, C); c.rotate(HAND_ANGLE[e.source] * Math.PI / 180); c.drawImage(h.cv, -h.px, -h.py); }
    c.restore(); return;
  }
  if (e.kind === "pictures") {
    c.globalAlpha = 1;
    const pk = PICK[e.source];
    pk.labels.forEach((_, i) => image(e.images?.[i]));  // load every state, so export never misses one
    const cv = pictureCanvas(e, pk.sample);
    if (cv) c.drawImage(cv, e.x, e.y);
    else {
      c.setLineDash([5, 4]); c.strokeStyle = "#ff8fbf"; c.lineWidth = 1.5; c.strokeRect(e.x + 0.5, e.y + 0.5, e.w - 1, e.h - 1);
      c.fillStyle = "#ff8fbf"; c.font = `13px ${fontFamily(defaultFont)}`; c.textAlign = "center"; c.textBaseline = "middle";
      c.fillText(`${pk.labels[pk.sample]} picture`, e.x + e.w / 2, e.y + e.h / 2);
    }
    c.restore(); return;
  }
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
  els().splice(els().indexOf(e) + 1, 0, c); pickOnly(c.id); commit(); refresh();
}
function render(c, list, withLive) {
  c.clearRect(0, 0, S, S);
  c.fillStyle = "#000"; c.fillRect(0, 0, S, S);
  for (const e of list) if (!e.hidden) (LIVE.has(e.kind) ? (withLive && drawLive(c, e)) : drawStatic(c, e));
}
let guides = null;
function draw() {
  render(ctx, els(), true);
  updateThumbs();
  if (guides && (guides.v || guides.h)) {
    ctx.save(); ctx.strokeStyle = "#ff5fa2"; ctx.lineWidth = 1; ctx.setLineDash([4, 4]); ctx.beginPath();
    if (guides.v) { ctx.moveTo(C + 0.5, 0); ctx.lineTo(C + 0.5, S); }
    if (guides.h) { ctx.moveTo(0, C + 0.5); ctx.lineTo(S, C + 0.5); }
    ctx.stroke(); ctx.restore();
  }
  const many = group();
  for (const e of many) {
    const b = bounds(e); if (!b) continue;
    ctx.save(); ctx.setLineDash([5, 4]); ctx.strokeStyle = e.id === selected ? "#ffb0c8" : "#c58aa6"; ctx.lineWidth = 1.5;
    ctx.strokeRect(b[0] - 0.5, b[1] - 0.5, b[2] + 1, b[3] + 1);
    if (many.length === 1 && resizable(e)) { ctx.setLineDash([]); ctx.fillStyle = "#ffb0c8"; ctx.fillRect(b[0] + b[2] - 5, b[1] + b[3] - 5, 10, 10); }
    ctx.restore();
  }
}
const resizable = (e) => ["image", "rect", "brackets", "stripes", "weekday", "number", "pictures"].includes(e.kind);

/* ---------- layers and properties ---------- */
function describe(e) {
  if (e.kind === "number") return SOURCE_LABEL[e.source] || e.source;
  if (e.kind === "ring") return "Ring · " + (SOURCE_LABEL[e.source] || e.source);
  if (e.kind === "hand") return { hour: "Hour hand", minute: "Minute hand", second: "Second hand" }[e.source];
  if (e.kind === "pictures") return "Pictures · " + PICK[e.source].name;
  if (e.kind === "text") return "Label · " + e.text.slice(0, 14);
  if (e.wallpaper) return "Wallpaper";
  return { image: "Image", fill: "Background", grid: "Grid", rect: "Panel", brackets: "Brackets", stripes: "Hazard stripes",
    track: "Ring track", ticks: "Tick scale", weekday: "Weekday" }[e.kind] || e.kind;
}
const ICON = {
  eye: '<svg viewBox="0 0 24 24"><path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>',
  eyeOff: '<svg viewBox="0 0 24 24"><path d="M3 3l18 18M10.6 5.1A10 10 0 0 1 12 5c6.4 0 10 7 10 7a17 17 0 0 1-3.2 4.1M6.6 6.6A17 17 0 0 0 2 12s3.6 7 10 7a9.7 9.7 0 0 0 5.4-1.6"/></svg>',
  copy: '<svg viewBox="0 0 24 24"><rect x="8" y="8" width="13" height="13" rx="3"/><path d="M16 8V6a3 3 0 0 0-3-3H6a3 3 0 0 0-3 3v7a3 3 0 0 0 3 3h2"/></svg>',
  trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/></svg>',
};
const thumbScratch = document.createElement("canvas"); thumbScratch.width = thumbScratch.height = S;
/* Draws one layer on its own, cropped to its bounds, into a layer-list preview. */
function paintThumb(cv, e) {
  const c = thumbScratch.getContext("2d"); c.clearRect(0, 0, S, S);
  try { (LIVE.has(e.kind) ? drawLive : drawStatic)(c, { ...e, hidden: false }); } catch { return; }
  let [x, y, w, h] = (e.kind === "fill" ? null : bounds(e)) || [0, 0, S, S];
  const side = Math.max(w, h) * 1.1 + 6, cx = x + w / 2, cy = y + h / 2;
  const t = cv.getContext("2d"); t.clearRect(0, 0, cv.width, cv.height);
  t.drawImage(thumbScratch, cx - side / 2, cy - side / 2, side, side, 0, 0, cv.width, cv.height);
}
let thumbTimer = null;
function updateThumbs() {
  clearTimeout(thumbTimer);
  thumbTimer = setTimeout(() => {
    const byId = new Map(els().map((e) => [e.id, e]));
    for (const cv of document.querySelectorAll("#layers canvas.thumb")) { const e = byId.get(cv.dataset.id); if (e) paintThumb(cv, e); }
  }, 120);
}
function layerDetail(e) {
  if (LIVE.has(e.kind)) return "Drawn by the watch";
  if (e.wallpaper) return "Full screen picture";
  if (e.kind === "fill") return e.color;
  const b = bounds(e);
  return b ? `${Math.round(b[2])} × ${Math.round(b[3])}` : "";
}
function moveLayer(e, to) {
  const list = els(), from = list.indexOf(e);
  to = Math.max(0, Math.min(list.length - 1, to));
  if (from < 0 || from === to) return;
  list.splice(from, 1); list.splice(to, 0, e); commit(); refresh();
}
let dragId = null;
function refreshLayers() {
  const ol = $("layers"); ol.innerHTML = "";
  [...els()].reverse().forEach((e) => {
    const li = document.createElement("li"); li.draggable = true;
    li.className = (e.id === selected || extra.has(e.id) ? "sel " : "") + (LIVE.has(e.kind) ? "live " : "") + (e.hidden ? "off" : "");
    li.innerHTML = `<button class="eye" title="${e.hidden ? "Show" : "Hide"}">${e.hidden ? ICON.eyeOff : ICON.eye}</button>
      <canvas class="thumb" width="72" height="72"></canvas>
      <span class="kind"><b></b><small></small></span>
      <span class="acts"><button title="Duplicate">${ICON.copy}</button><button title="Delete">${ICON.trash}</button></span>`;
    li.querySelector("b").textContent = describe(e);
    li.querySelector("small").textContent = layerDetail(e);
    const cv = li.querySelector("canvas"); cv.dataset.id = e.id; paintThumb(cv, e);
    li.onclick = (ev) => {
      const t = ev.target.closest("button")?.title, list = els();
      if (t === "Delete") { list.splice(list.indexOf(e), 1); extra.delete(e.id); if (selected === e.id) selected = null; }
      else if (t === "Hide" || t === "Show") e.hidden = !e.hidden;
      else if (t === "Duplicate") return duplicate(e);
      else { if (ev.ctrlKey || ev.metaKey) toggleSel(e.id); else pickOnly(e.id); return refresh(); }
      commit(); refresh();
    };
    li.ondragstart = (ev) => { dragId = e.id; ev.dataTransfer.effectAllowed = "move"; li.classList.add("dragging"); };
    li.ondragend = () => { dragId = null; li.classList.remove("dragging"); };
    li.ondragover = (ev) => {
      if (!dragId || dragId === e.id) return;
      ev.preventDefault();
      const r = li.getBoundingClientRect(), above = ev.clientY < r.top + r.height / 2;
      li.classList.toggle("drop-above", above); li.classList.toggle("drop-below", !above);
    };
    li.ondragleave = () => li.classList.remove("drop-above", "drop-below");
    li.ondrop = (ev) => {
      ev.preventDefault(); li.classList.remove("drop-above", "drop-below");
      const list = els(), moving = list.find((x) => x.id === dragId); if (!moving) return;
      const r = li.getBoundingClientRect(), above = ev.clientY < r.top + r.height / 2;
      const rest = list.filter((x) => x !== moving), at = rest.indexOf(e) + (above ? 1 : 0);
      rest.splice(at, 0, moving); list.length = 0; list.push(...rest); commit(); refresh();
    };
    ol.appendChild(li);
  });
}
const DEFAULTS = { corners: "linked", rTL: 16, rTR: 16, rBR: 16, rBL: 16, opacity: 1, glow: 0, brightness: 1, contrast: 1, saturation: 1, hue: 0, blur: 0, minorOpacity: 0.5,
  radius: 16, spacing: 0, cap: "butt", weight: "", shape: "cut", glowColor: "#ffffff", lineColor: "#eef0f2" };
const LABELS = { capColor: "cap colour", fit: "fit", rTL: "top left", rTR: "top right", rBR: "bottom right", rBL: "bottom left", outlineW: "outline width",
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
  hand: [["source", ["hour", "minute", "second"]], ["style", ["sword", "bar", "needle", "image"]], ["color", "color"],
    ["length", "range", 20, 230, 1], ["width", "range", 1, 40, 1], ["tail", "range", 0, 80, 1], ["cap", "range", 0, 30, 1],
    ["capColor", "color"], ["outlineW", "range", 0, 6, 1], ["outline", "color"], ["opacity", "range", 0.1, 1, 0.01]],
  pictures: [["source", ["weekday", "month", "ampm", "hour"]], ["x", "num"], ["y", "num"], ["w", "num"], ["h", "num"],
    ["fit", ["cover", "contain"]], ["radius", "range", 0, 80, 1], ["opacity", "range", 0.1, 1, 0.01]],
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
  if (e.kind === "hand") {
    box.insertAdjacentHTML("beforeend", `<p class="hint">Hands turn around the centre. The preview shows 10:08:42.</p>`);
    if (e.style === "image") {
      const b = document.createElement("button"); b.className = "tonal wide";
      b.textContent = e.src ? "Change hand picture…" : "Choose hand picture…";
      b.title = "A picture of the hand pointing straight up; its full height spans length + tail.";
      b.onclick = () => pickFile(e); box.appendChild(b);
      box.insertAdjacentHTML("beforeend", `<p class="hint">Draw it pointing straight up. Its height covers length + tail, with the pivot at the length mark.</p>`);
    }
  }
  if (e.kind === "pictures") {
    const pk = PICK[e.source];
    box.insertAdjacentHTML("beforeend", `<p class="hint">One picture per ${pk.name.toLowerCase()}; the watch switches them by itself. Click a slot to add or change its picture.</p>`);
    const grid = document.createElement("div"); grid.className = "pickgrid";
    pk.labels.forEach((label, idx) => {
      const b = document.createElement("button"); b.className = "pickslot" + (e.images[idx] ? " has" : "");
      b.innerHTML = `<span class="ph"></span><small></small>${e.images[idx] ? '<i title="Remove">✕</i>' : ""}`;
      b.querySelector("small").textContent = label;
      if (e.images[idx]) b.querySelector(".ph").style.backgroundImage = `url("${e.images[idx]}")`;
      b.onclick = (ev) => {
        if (ev.target.tagName === "I") { delete e.images[idx]; commit(); return refresh(); }
        $("filePick").onchange = async () => {
          const f = $("filePick").files[0]; $("filePick").value = "";
          if (!f) return;
          e.images[idx] = await shrinkImage(await readFile(f), 466); commit(); refresh();
        };
        $("filePick").click();
      };
      grid.appendChild(b);
    });
    box.appendChild(grid);
  }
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
        if (["shape", "corners", "style"].includes(key) || (key === "source" && e.kind === "pictures")) refreshFields();
        if (key === "source") refreshLayers();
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
  pickOnly(e.id); commit(); refresh(); return e;
}
document.querySelectorAll("[data-add]").forEach((b) => b.onclick = () => {
  const e = add(b.dataset.add);
  if (e.kind === "image") pickFile(e);
});
/* Keeps stored pictures small: at most `max` pixels on the long side. */
function shrinkImage(src, max) {
  return new Promise((ok) => {
    const im = new Image();
    im.onload = () => {
      const k = Math.min(1, max / Math.max(im.naturalWidth, im.naturalHeight));
      const cv = document.createElement("canvas"); cv.width = Math.round(im.naturalWidth * k); cv.height = Math.round(im.naturalHeight * k);
      cv.getContext("2d").drawImage(im, 0, 0, cv.width, cv.height); ok(cv.toDataURL("image/png"));
    };
    im.onerror = () => ok(src); im.src = src;
  });
}
const AFFINITY = /\.(af|afdesign|afphoto|afpub|aftemplate)$/i;
function isArt(f) { return f.type.startsWith("image/") || AFFINITY.test(f.name); }
function readFile(file) {
  if (AFFINITY.test(file.name)) return affinityPreview(file);
  return new Promise((ok) => { const r = new FileReader(); r.onload = () => ok(r.result); r.readAsDataURL(file); });
}
/* Affinity files carry a flattened PNG of the document; the largest one embedded is used. */
async function affinityPreview(file) {
  const b = new Uint8Array(await file.arrayBuffer());
  const sig = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], end = [0x49, 0x45, 0x4e, 0x44];
  const at = (i, pat) => pat.every((v, k) => b[i + k] === v);
  let best = null;
  for (let i = 0; i < b.length - 8; i++) {
    if (b[i] !== 0x89 || !at(i, sig)) continue;
    let j = i + 8;
    while (j < b.length - 4 && !at(j, end)) j++;
    if (j >= b.length - 4) break;
    if (!best || j + 8 - i > best[1] - best[0]) best = [i, j + 8];
    i = j;
  }
  if (!best) { status(`${file.name} has no preview inside. In Affinity, export it as PNG instead.`); return null; }
  const blob = new Blob([b.slice(best[0], best[1])], { type: "image/png" });
  return new Promise((ok) => { const r = new FileReader(); r.onload = () => ok(r.result); r.readAsDataURL(blob); });
}
/* Sizes an image element to its picture's shape. A square picture as big as the screen fills it;
   others fit inside the screen, centred on (cx, cy). */
function fitToPicture(e, src, cx, cy) {
  return new Promise((ok) => {
    const im = new Image();
    im.onload = () => {
      const nw = im.naturalWidth, nh = im.naturalHeight;
      if (nw >= S && nh >= S && Math.abs(nw - nh) <= 2) { Object.assign(e, { x: 0, y: 0, w: S, h: S }); return ok(); }
      const k = Math.min(1, S / Math.max(nw, nh));
      e.w = Math.round(nw * k); e.h = Math.round(nh * k);
      e.x = Math.round(Math.min(Math.max((cx ?? S / 2) - e.w / 2, 0), S - e.w));
      e.y = Math.round(Math.min(Math.max((cy ?? S / 2) - e.h / 2, 0), S - e.h));
      ok();
    };
    im.onerror = () => ok(); im.src = src;
  });
}
function pickFile(e) {
  $("filePick").onchange = async () => {
    const f = $("filePick").files[0]; $("filePick").value = "";
    const src = f && await readFile(f); if (!src) return;
    if (!e.src) await fitToPicture(e, src);
    e.src = src; commit(); refresh();
  };
  $("filePick").click();
}
function pointer(ev) { const r = canvas.getBoundingClientRect(); return [(ev.clientX - r.left) * S / r.width, (ev.clientY - r.top) * S / r.height]; }
function hit(x, y) {
  for (const e of [...els()].reverse()) {
    const b = bounds(e); if (!b) continue;
    if (e.hidden) continue;
    if (e.kind === "hand") {
      const a = HAND_ANGLE[e.source] * Math.PI / 180, ux = Math.sin(a), uy = -Math.cos(a);
      const t = Math.max(-e.tail, Math.min(e.length, (x - C) * ux + (y - C) * uy));
      if (Math.hypot(x - (C + ux * t), y - (C + uy * t)) <= Math.max(e.width, 10)) return e;
      continue;
    }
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
  if (cur && b && group().length === 1 && resizable(cur) && Math.abs(x - (b[0] + b[2])) < 9 && Math.abs(y - (b[1] + b[3])) < 9) {
    drag = { mode: "resize", e: cur, x, y, start: { ...cur } };
  } else {
    const e = hit(x, y);
    if (ev.ctrlKey || ev.metaKey) toggleSel(e && e.id);
    else if (!e || !group().some((g) => g.id === e.id)) pickOnly(e ? e.id : null);
    else if (e.id !== selected) { extra.delete(e.id); if (selected) extra.add(selected); selected = e.id; }  // keeps the group, drags all of it
    const inGroup = e && group().some((g) => g.id === e.id);
    if (inGroup && movable(e)) {
      const members = group().filter(movable).map((g) => ({ g, ox: g.x, oy: g.y }));
      drag = { mode: "move", e, x, y, ox: e.x, oy: e.y, members };
    }
    refresh();
  }
  canvas.setPointerCapture(ev.pointerId);
});
canvas.addEventListener("pointermove", (ev) => {
  if (!drag) return;
  const [x, y] = pointer(ev), dx = Math.round(x - drag.x), dy = Math.round(y - drag.y), e = drag.e;
  if (drag.mode === "move" && drag.members.length > 1) {
    for (const m of drag.members) { m.g.x = m.ox + dx; m.g.y = m.oy + dy; }
    guides = null;
  } else if (drag.mode === "move") {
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
  } else if (ev.shiftKey) {
    // Shift keeps the starting aspect ratio, following whichever axis moved further.
    const sw = drag.start.w, sh = drag.start.h;
    const k = Math.max(8 / sw, 4 / sh, Math.abs(dx) / sw > Math.abs(dy) / sh ? (sw + dx) / sw : (sh + dy) / sh);
    e.w = Math.round(sw * k); e.h = Math.round(sh * k);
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
  if ((ev.ctrlKey || ev.metaKey) && (ev.key === "]" || ev.key === "[")) {
    ev.preventDefault(); return moveLayer(e, els().indexOf(e) + (ev.key === "]" ? 1 : -1));
  }
  const step = ev.shiftKey ? 10 : 1, moves = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] };
  if (moves[ev.key]) {
    for (const g of group()) if ("x" in g) { g.x += moves[ev.key][0]; g.y += moves[ev.key][1]; }
    ev.preventDefault(); refresh(); commitSoon();
  }
  if (ev.key === "Delete") {
    const gone = new Set(group().map((g) => g.id)), list = els();
    for (let i = list.length - 1; i >= 0; i--) if (gone.has(list[i].id)) list.splice(i, 1);
    pickOnly(null); commit(); refresh();
  }
});
const watch = document.querySelector(".watch");
watch.addEventListener("dragover", (ev) => { ev.preventDefault(); watch.classList.add("drop"); });
watch.addEventListener("dragleave", () => watch.classList.remove("drop"));
watch.addEventListener("drop", async (ev) => {
  ev.preventDefault(); watch.classList.remove("drop");
  const f = [...ev.dataTransfer.files].find(isArt); if (!f) return;
  const src = await readFile(f), [x, y] = pointer(ev), target = hit(x, y); if (!src) return;
  if (target && target.kind === "image" && !target.wallpaper) { target.src = src; selected = target.id; commit(); refresh(); }
  else { const e = { ...make("image"), src }; await fitToPicture(e, src, x, y); add("image", e); }
});

/* ---------- screens, AOD ---------- */
document.querySelectorAll(".tab").forEach((t) => t.onclick = () => {
  document.querySelectorAll(".tab").forEach((x) => x.classList.toggle("active", x === t));
  screen = t.dataset.screen; pickOnly(null); refresh();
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
    else if (e.kind === "hand") {
      const h = handCanvas(e);
      if (h) widgets.push({ type: "hand", source: e.source, image: h.cv.toDataURL("image/png"), px: h.px, py: h.py, cx: C, cy: C });
    } else if (e.kind === "pictures") {
      const n = PICK[e.source].labels.length;
      widgets.push({ type: "pictures", source: e.source, x: e.x, y: e.y, w: e.w, h: e.h,
        images: [...Array(n).keys()].map((i) => pictureCanvas(e, i)?.toDataURL("image/png") || null) });
    }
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
    const ids = [dialId(project.name), dialId(project.name + "\u0001")];
    const self = r.faces.find((f) => ids.includes(f.id))?.id ?? ids[0];
    $("slotNote").textContent = r.readAt ? `From your watch, read ${new Date(r.readAt).toLocaleString().replace(/\.$/, "")}` +
      (r.capacity ? ` · ${r.faces.length} of ${r.capacity} used${full ? ", so pick one to replace" : ""}.` : ".")
      : "Your phone hasn't read the watch yet: open CMF Bridge and make sure the watch is connected.";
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
$("btnSend").onclick = async () => {
  $("phoneUrl").value = localStorage.phoneUrl || "http://lynx:47191"; $("phoneToken").value = localStorage.phoneToken || "";
  const cfg = await api("/api/phone-config", {}).catch(() => ({}));
  $("phoneToken").placeholder = cfg.saved_token ? "Saved on this computer" : "CMF Bridge: Watch faces, Copy token";
  $("sendDialog").showModal();
  if ($("phoneToken").value || cfg.saved_token) loadWatchFaces();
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

/* ---------- directions screen ---------- */
const MAPS_COLORS = { shapeColor: "Shape", arrow: "Arrow", distance: "Distance", street: "Street", arrival: "Arrival", pill: "Arrival pill" };
const wavy = (n, depth) => (a) => (1 + depth * Math.cos(n * a)) / (1 + depth);
const MAPS_SHAPES = { cookie: ["Cookie", wavy(9, 0.055)], circle: ["Circle", () => 1],
  square: ["Squircle", (a) => (Math.abs(Math.sin(a)) ** 4.5 + Math.abs(Math.cos(a)) ** 4.5) ** (-1 / 4.5)],
  clover: ["Clover", wavy(4, 0.14)], sun: ["Sunny", wavy(12, 0.04)], flower: ["Flower", wavy(6, 0.07)] };
const MAPS_PRESETS = {
  "Pinky Promise": { shapeColor: "#f5d1cf", arrow: "#5e1133", distance: "#ffffff", street: "#fdd6e2", arrival: "#fdd6e2", pill: "#4a2a36" },
  Phrolova: { shapeColor: "#a3142c", arrow: "#ffdad9", distance: "#ffffff", street: "#ffb3b2", arrival: "#ffdad9", pill: "#3b1114" },
  Shorekeeper: { shapeColor: "#b9c8ff", arrow: "#122b6b", distance: "#ffffff", street: "#dbe1ff", arrival: "#dbe1ff", pill: "#22305c" },
};
let mapsStyle = { shape: "cookie", ...MAPS_PRESETS["Pinky Promise"] }, mapsPhone = null;
/* Same positions as firmware/maps_screen.c. */
function drawMaps() {
  const c = $("mapsCanvas").getContext("2d"), s = mapsStyle, sans = `"Google Sans Flex", "Google Sans", "Outfit", system-ui, sans-serif`;
  c.setTransform(1, 0, 0, 1, 0, 0); c.clearRect(0, 0, 466, 466);
  c.fillStyle = "#000"; c.beginPath(); c.arc(233, 233, 233, 0, Math.PI * 2); c.fill();
  c.textAlign = "center"; c.font = `500 28px ${sans}`;
  const eta = "14:52 · 3.4 km", half = c.measureText(eta).width / 2 + 18;
  c.fillStyle = s.pill; c.beginPath(); c.roundRect(233 - half, 24, 2 * half, 44, 22); c.fill();
  c.fillStyle = s.arrival; c.fillText(eta, 233, 57);
  c.fillStyle = s.shapeColor; c.beginPath();
  for (let k = 0; k < 360; k++) { const a = k * Math.PI / 180, r = 92 * MAPS_SHAPES[s.shape][1](a); c.lineTo(233 + r * Math.sin(a), 170 - r * Math.cos(a)); }
  c.closePath(); c.fill();
  c.strokeStyle = s.arrow; c.lineWidth = 13; c.lineCap = c.lineJoin = "round";
  c.beginPath(); c.moveTo(192, 211); c.lineTo(192, 163); c.arcTo(192, 157, 198, 157, 6); c.lineTo(271, 157); c.moveTo(249, 135); c.lineTo(271, 157); c.lineTo(249, 179); c.stroke();
  c.fillStyle = s.distance; c.font = `700 84px ${sans}`; c.fillText("200 m", 233, 330);
  c.fillStyle = s.street; c.font = `600 36px ${sans}`; c.fillText("Rideau Street", 233, 385);
}
function showMaps() {
  const chips = (box, entries) => { $(box).innerHTML = ""; for (const [name, on, pick] of entries) {
    const b = document.createElement("button"); b.type = "button"; b.className = "chip" + (on ? " on" : ""); b.textContent = name;
    b.onclick = () => { pick(); showMaps(); }; $(box).appendChild(b); } };
  const same = (p) => Object.keys(MAPS_COLORS).every((k) => p[k] === mapsStyle[k]);
  const { shape: _, ...you } = mapsPhone?.phone || {};
  chips("mapsPresets", Object.entries({ ...(mapsPhone ? { "Phone's colours": you } : {}), ...MAPS_PRESETS })
    .map(([name, p]) => [name, same(p), () => Object.assign(mapsStyle, p)]));
  chips("mapsShapes", Object.entries(MAPS_SHAPES).map(([k, [name]]) => [name, mapsStyle.shape === k, () => { mapsStyle.shape = k; }]));
  $("mapsColors").innerHTML = "";
  for (const [k, name] of Object.entries(MAPS_COLORS)) {
    const l = document.createElement("label"); l.innerHTML = `<span></span><input type="color">`;
    l.querySelector("span").textContent = name; const i = l.querySelector("input"); i.value = mapsStyle[k];
    i.oninput = () => { mapsStyle[k] = i.value; drawMaps(); }; i.onchange = showMaps;
    $("mapsColors").appendChild(l);
  }
  drawMaps();
}
async function callMaps(body) {
  return api("/api/phone-maps", { url: localStorage.phoneUrl || "http://lynx:47191", token: localStorage.phoneToken || "", ...body });
}
function noteMaps(r, text) {
  mapsPhone = r;
  $("mapsNote").textContent = text || `The phone uses ${r.materialYou ? "its Material You colours" : "colours from here"}.` +
    (r.enabled ? "" : " Directions are switched off in CMF Bridge.");
}
$("btnMaps").onclick = async () => {
  showMaps(); $("mapsNote").textContent = "Asking your phone…"; $("mapsDialog").showModal();
  try { const r = await callMaps({}); mapsStyle = { ...(r.custom && !r.materialYou ? r.custom : r.phone) }; noteMaps(r); showMaps(); }
  catch (e) { $("mapsNote").textContent = `Couldn't read the phone: ${e.message}`; }
};
async function mapsAction(btn, fn) {
  btn.disabled = true;
  try { await fn(); } catch (e) { $("mapsNote").textContent = "Failed: " + e.message; } finally { btn.disabled = false; }
}
$("mapsSend").onclick = () => mapsAction($("mapsSend"), async () => { noteMaps(await callMaps({ style: mapsStyle })); showMaps(); });
$("mapsYou").onclick = () => mapsAction($("mapsYou"), async () => {
  const r = await callMaps({ style: { materialYou: true } }); mapsStyle = { ...r.phone }; noteMaps(r); showMaps(); });
$("mapsTest").onclick = () => mapsAction($("mapsTest"), async () => {
  await callMaps({ style: mapsStyle, test: true }); $("mapsNote").textContent = "Sent: it shows on the watch for a few seconds, if its firmware has the screen."; });

/* ---------- watch colours ---------- */
const UI_COLORS = { surface: "Buttons and circles", secondary: "Secondary text", accent: "Accent" };
const UI_PRESETS = {
  "Pinky Promise": { surface: "#46302e", secondary: "#d0adaa", accent: "#c26a70" },
  "Piggy Pink": { surface: "#432b35", secondary: "#d3a9b7", accent: "#c75f86" },
  Phrolova: { surface: "#3f191c", secondary: "#d69c9c", accent: "#c22a3f" },
  Shorekeeper: { surface: "#1c2e4f", secondary: "#9fb4da", accent: "#4a7fd6" },
};
let uiColors = { ...UI_PRESETS["Pinky Promise"] }, uiPhone = null;
function drawColors() {
  const c = $("colorsCanvas").getContext("2d"), s = uiColors, sans = `"Google Sans Flex", "Google Sans", "Outfit", system-ui, sans-serif`;
  const disc = (x, y, r, color) => { c.fillStyle = color; c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2); c.fill(); };
  const line = (pts) => { c.beginPath(); pts.forEach(([x, y], i) => (i ? c.lineTo(x, y) : c.moveTo(x, y))); c.stroke(); };
  c.clearRect(0, 0, 466, 466); disc(233, 233, 233, "#000");
  for (const [x, y] of [[110, 165], [233, 120], [356, 165]]) disc(x, y, 56, s.surface);
  c.strokeStyle = c.fillStyle = "#fff"; c.lineWidth = 6; c.lineCap = c.lineJoin = "round";
  c.beginPath(); c.arc(110, 165, 22, 0, Math.PI * 2); c.stroke(); line([[110, 151], [110, 166], [120, 172]]);
  line([[206, 122], [221, 122], [229, 103], [239, 139], [246, 122], [260, 122]]);
  line([[334, 150], [378, 150]]); line([[334, 165], [378, 165]]); line([[334, 180], [364, 180]]);
  c.textAlign = "center"; c.fillStyle = "#fff"; c.font = `600 34px ${sans}`; c.fillText("Good morning", 233, 270);
  c.fillStyle = s.secondary; c.font = `500 28px ${sans}`; c.fillText("No notifications", 233, 308);
  disc(168, 375, 50, s.surface); disc(298, 375, 50, s.accent);
  line([[154, 361], [182, 389]]); line([[182, 361], [154, 389]]); line([[278, 376], [293, 390], [320, 362]]);
}
function showColors() {
  const same = (p) => Object.keys(UI_COLORS).every((k) => p[k] === uiColors[k]);
  $("colorsPresets").innerHTML = "";
  for (const [name, p] of Object.entries({ ...(uiPhone ? { "Phone's colours": uiPhone.phone } : {}), ...UI_PRESETS })) {
    const b = document.createElement("button"); b.type = "button"; b.className = "chip" + (same(p) ? " on" : ""); b.textContent = name;
    b.onclick = () => { uiColors = { ...p }; showColors(); }; $("colorsPresets").appendChild(b);
  }
  $("colorsInputs").innerHTML = "";
  for (const [k, name] of Object.entries(UI_COLORS)) {
    const l = document.createElement("label"); l.innerHTML = `<span></span><input type="color">`;
    l.querySelector("span").textContent = name; const i = l.querySelector("input"); i.value = uiColors[k];
    i.oninput = () => { uiColors[k] = i.value; drawColors(); }; i.onchange = showColors;
    $("colorsInputs").appendChild(l);
  }
  drawColors();
}
async function callColors(btn, style) {
  if (btn) btn.disabled = true;
  try {
    const r = uiPhone = await api("/api/phone-colors", { url: localStorage.phoneUrl || "http://lynx:47191", token: localStorage.phoneToken || "", style });
    uiColors = { ...(r.mode === "custom" ? r.custom : r.mode === "phone" ? r.phone : style ? r.original : uiColors) };
    $("colorsNote").textContent = { original: "The watch uses its original colours.", phone: "The watch follows your phone's colours.", custom: "The watch uses colours from here." }[r.mode] +
      (r.connected ? "" : " It isn't connected right now, so changes reach it the next time it is.");
    showColors();
  } catch (e) { $("colorsNote").textContent = `Couldn't reach the phone: ${e.message}`; } finally { if (btn) btn.disabled = false; }
}
$("btnColors").onclick = () => { showColors(); $("colorsNote").textContent = "Asking your phone…"; $("colorsDialog").showModal(); callColors(); };
$("colorsSend").onclick = () => callColors($("colorsSend"), { mode: "custom", ...uiColors });
$("colorsPhone").onclick = () => callColors($("colorsPhone"), { mode: "phone" });
$("colorsOriginal").onclick = () => callColors($("colorsOriginal"), { mode: "original" });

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
    m("image", { shape: "cut", outlineW: 2 }),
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
  if (h.startsWith("#open=")) fetch("/api/projects/" + h.slice(6).split("&")[0]).then((r) => r.json()).then((p) => { openProject(p); if (h.includes("&preview")) setTimeout(() => $("btnPreview").click(), 500); const m = h.match(/&sel=(\w+)/); if (m) { selected = m[1]; refresh(); } });
  if (h.includes("corners")) { const p = project.screens.main.find((x) => x.kind === "rect" && x.cut === 12); Object.assign(p, { shape: "round", corners: "individual", rTL: 30, rTR: 4, rBR: 30, rBL: 4 }); selected = p.id; refresh(); }
});
