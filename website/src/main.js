import "./style.css";

// ------------------------------------------------------------------ links
const GITHUB = "https://github.com/abhinavrenjithg-sys/ENCRYNX";
const APK = `${GITHUB}/raw/main/apk/ENCRYNX.apk`;
const EXE = "https://github.com/abhinavrenjithg-sys/ENCRYNX-laptop/releases/download/latest/ENCRYNX.exe";
document.querySelectorAll("[data-exe]").forEach((a) => (a.href = EXE));

// Opened from an invite or room link in a browser: offer to open it in the app.
{
  const m = location.pathname.match(/^\/(join|room)/);
  if (m && location.hash.length > 1) {
    const app = `encrynx://${m[1]}/${location.hash.slice(1)}`;
    const bar = document.createElement("div");
    bar.className = "link-banner";
    bar.innerHTML = `<span>${m[1] === "room" ? "You were invited to an ENCRYNX room." : "Someone invited you to chat on ENCRYNX."}</span>
      <a class="pill" href="${app}">Open in ENCRYNX</a>`;
    document.body.prepend(bar);
  }
}

document.querySelectorAll("[data-apk]").forEach((a) => (a.href = APK));
document.querySelectorAll("[data-github]").forEach((a) => {
  a.href = GITHUB;
  a.target = "_blank";
  a.rel = "noopener";
});
document.querySelectorAll("[data-doc]").forEach((a) => {
  a.href = `${GITHUB}/blob/main/${a.dataset.doc}`;
  a.target = "_blank";
  a.rel = "noopener";
});

// ------------------------------------------------------------------ halftone hero
// Two phones linked by Bluetooth, drawn procedurally into a small "field" canvas and then
// rendered as a grid of dots (the same halftone style as the original template, with no
// external images).
const LOOP = 12; // seconds per animation cycle
const TAU = Math.PI * 2;
const LEVELS = [0, 0.26, 0.52, 0.78, 1];
const canvas = document.querySelector("#dots");
const ctx = canvas.getContext("2d");
const field = document.createElement("canvas").getContext("2d", { willReadFrequently: true });
const reducedMotion = matchMedia("(prefers-reduced-motion: reduce)");
let grid;
let frame;
let startTime;
let lastTime = 0;

const clamp = (v, lo = 0, hi = 1) => Math.max(lo, Math.min(hi, v));
const smooth = (a, b, v) => {
  const x = clamp((v - a) / (b - a));
  return x * x * (3 - 2 * x);
};
function hash(a, b) {
  const v = Math.sin(a * 127.1 + b * 311.7) * 43758.5453;
  return v - Math.floor(v);
}

function resize() {
  const width = canvas.clientWidth;
  const height = canvas.clientHeight;
  if (!width || !height) return;
  const dpr = Math.min(2, window.devicePixelRatio || 1);
  canvas.width = Math.round(width * dpr);
  canvas.height = Math.round(height * dpr);
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  const step = Math.max(5, width / 205);
  const rowStep = step * 2.05;
  const cols = Math.ceil(width / step);
  const rows = Math.ceil(height / rowStep);
  const portrait = height > width;
  const seeds = new Float64Array(cols * rows);
  const fade = new Float64Array(cols * rows);
  for (let j = 0; j < rows; j++) {
    const rowBias = 0.45 * hash(j * 3.1, 7.7);
    // Keep the headline area clear.
    const ey = ((j + 0.5) * rowStep / height - (portrait ? 0.36 : 0.43)) / (portrait ? 0.2 : 0.17);
    for (let i = 0; i < cols; i++) {
      const cell = j * cols + i;
      const cx = Math.abs((i + 0.5) / cols - 0.5);
      seeds[cell] = 0.55 * hash(i, j) + rowBias;
      fade[cell] = smooth(0.85, 1.2, Math.hypot(cx / (portrait ? 0.46 : 0.21), ey));
    }
  }
  field.canvas.width = cols;
  field.canvas.height = rows;
  grid = { width, height, step, rowStep, cols, rows, portrait, seeds, fade };
  render(lastTime);
}

function roundRect(c, x, y, w, h, r) {
  c.beginPath();
  c.moveTo(x + r, y);
  c.arcTo(x + w, y, x + w, y + h, r);
  c.arcTo(x + w, y + h, x, y + h, r);
  c.arcTo(x, y + h, x, y, r);
  c.arcTo(x, y, x + w, y, r);
  c.closePath();
}

/** Draws one phone (body, screen and chat bubbles) centred at (cx, cy). */
function drawPhone(c, cx, cy, h, tilt, left, t) {
  const w = h * 0.5;
  c.save();
  c.translate(cx, cy);
  c.rotate(tilt);
  // body
  c.fillStyle = "#000";
  roundRect(c, -w / 2, -h / 2, w, h, w * 0.16);
  c.fill();
  // screen (light grey, so it reads as a fine dot texture)
  c.fillStyle = "#c4c4c4";
  roundRect(c, -w / 2 + w * 0.07, -h / 2 + w * 0.12, w * 0.86, h - w * 0.24, w * 0.08);
  c.fill();
  // chat bubbles (appear one by one)
  const sw = w * 0.86;
  const x0 = -w / 2 + w * 0.07;
  const shown = Math.floor(((t / LOOP) * 8 + (left ? 0 : 2)) % 6) + 1;
  for (let k = 0; k < Math.min(5, shown); k++) {
    const mine = (k + (left ? 0 : 1)) % 2 === 0;
    const bw = sw * (0.42 + 0.18 * hash(k, left ? 1 : 2));
    const by = -h / 2 + w * 0.3 + k * h * 0.13;
    c.fillStyle = mine ? "#222" : "#999";
    roundRect(c, mine ? x0 + sw - bw - sw * 0.08 : x0 + sw * 0.08, by, bw, h * 0.075, h * 0.03);
    c.fill();
  }
  c.restore();
}

/** Draws a laptop (screen with chat bubbles, keyboard base) centred at (cx, cy). */
function drawLaptop(c, cx, cy, h, tilt, t) {
  const w = h * 1.25;
  const sh = h * 0.72;
  c.save();
  c.translate(cx, cy);
  c.rotate(tilt);
  c.fillStyle = "#000";
  roundRect(c, -w / 2, -h / 2, w, sh, w * 0.04);
  c.fill();
  c.fillStyle = "#c4c4c4";
  roundRect(c, -w / 2 + w * 0.04, -h / 2 + w * 0.04, w * 0.92, sh - w * 0.08, w * 0.02);
  c.fill();
  // sidebar + chat bubbles, like the Windows app
  c.fillStyle = "#888";
  roundRect(c, -w / 2 + w * 0.07, -h / 2 + w * 0.07, w * 0.22, sh - w * 0.14, w * 0.015);
  c.fill();
  const x0 = -w / 2 + w * 0.33;
  const sw = w * 0.6;
  const shown = Math.floor(((t / LOOP) * 8 + 1) % 6) + 1;
  for (let k = 0; k < Math.min(4, shown); k++) {
    const mine = k % 2 === 1;
    const bw = sw * (0.4 + 0.2 * hash(k, 3));
    c.fillStyle = mine ? "#222" : "#999";
    roundRect(c, mine ? x0 + sw - bw : x0, -h / 2 + w * 0.09 + k * sh * 0.19, bw, sh * 0.12, sh * 0.05);
    c.fill();
  }
  // base
  c.fillStyle = "#000";
  c.beginPath();
  c.moveTo(-w / 2 - w * 0.06, -h / 2 + sh + h * 0.02);
  c.lineTo(w / 2 + w * 0.06, -h / 2 + sh + h * 0.02);
  c.lineTo(w / 2 + w * 0.12, -h / 2 + sh + h * 0.13);
  c.lineTo(-w / 2 - w * 0.12, -h / 2 + sh + h * 0.13);
  c.closePath();
  c.fill();
  c.restore();
}

const LAPTOP = document.body.dataset.scene === "windows";

function render(seconds) {
  lastTime = ((seconds % LOOP) + LOOP) % LOOP;
  if (!grid) return;
  const t = lastTime;
  const { width, height, step, rowStep, cols, rows, portrait, seeds, fade } = grid;
  const a = (TAU * t) / LOOP;

  // ---- draw the scene into the low-resolution field (white = no dot, black = big dot)
  const f = field;
  f.setTransform(cols / width, 0, 0, rows / height, 0, 0);
  f.fillStyle = "#fff";
  f.fillRect(0, 0, width, height);

  const ph = Math.min(height * (portrait ? 0.21 : 0.44), width * (portrait ? 0.42 : 0.36));
  const cy = height * (portrait ? 0.63 : 0.58);
  const dip = height * (portrait ? 0.08 : 0.24);
  const lx = width * (portrait ? 0.2 : LAPTOP ? 0.16 : 0.15) + 0.01 * width * Math.sin(a);
  const rx = width * (portrait ? 0.83 : 0.85) - 0.01 * width * Math.sin(a);
  const bob = 0.012 * height;

  // Bluetooth waves: rings expanding from each phone, alternating.
  for (const [x, phase] of [[lx, 0], [rx, 0.5]]) {
    for (let k = 0; k < 3; k++) {
      const p = (t / LOOP * 3 + phase + k / 3) % 1;
      const r = ph * (0.42 + 0.55 * p);
      f.strokeStyle = `rgba(0,0,0,${0.75 * (1 - p)})`;
      f.lineWidth = ph * 0.035;
      f.beginPath();
      f.arc(x, cy, r, x < width / 2 ? -0.55 : Math.PI - 0.55, x < width / 2 ? 0.55 : Math.PI + 0.55);
      f.stroke();
    }
  }

  // The link: a faint curve along the bottom, below the headline and buttons.
  f.strokeStyle = "rgba(0,0,0,0.35)";
  f.lineWidth = ph * 0.02;
  f.beginPath();
  for (let k = 0; k <= 40; k++) {
    const q = k / 40;
    const x = lx + (rx - lx) * q;
    const y = cy + Math.sin(Math.PI * q) * dip;
    if (k === 0) f.moveTo(x, y);
    else f.lineTo(x, y);
  }
  f.stroke();

  // An encrypted packet travelling along the link, then back.
  const p = (t / LOOP * 2) % 1;
  const forward = Math.floor((t / LOOP) * 2) % 2 === 0;
  const s = forward ? p : 1 - p;
  f.fillStyle = "#000";
  for (let k = 0; k < 6; k++) {
    const q = clamp(s + (forward ? -1 : 1) * k * 0.012);
    f.globalAlpha = 1 - k / 6;
    f.beginPath();
    f.arc(lx + (rx - lx) * q, cy + Math.sin(Math.PI * q) * dip, ph * (0.07 - k * 0.008), 0, TAU);
    f.fill();
  }
  f.globalAlpha = 1;

  if (LAPTOP) drawLaptop(f, lx, cy + bob * Math.sin(a), ph * (portrait ? 0.62 : 0.7), -0.05 + 0.02 * Math.sin(a), t);
  else drawPhone(f, lx, cy + bob * Math.sin(a), ph, -0.12 + 0.03 * Math.sin(a), true, t);
  drawPhone(f, rx, cy + bob * Math.sin(a + Math.PI), ph, 0.12 - 0.03 * Math.sin(a), false, t);

  const pixels = f.getImageData(0, 0, cols, rows).data;

  // ---- halftone render
  const tick = Math.floor(t * 7);
  const baseRadius = step * 0.46;
  ctx.clearRect(0, 0, width, height);
  ctx.fillStyle = "#0d0d0d";
  ctx.beginPath();
  for (let j = 0; j < rows; j++) {
    const shift = hash(j, tick) > 0.975 ? Math.round((hash(tick, j) - 0.5) * 6) : 0;
    const y = (j + 0.5) * rowStep;
    for (let i = 0; i < cols; i++) {
      const cell = j * cols + i;
      const sample = (j * cols + clamp(i - shift, 0, cols - 1)) * 4;
      let value = clamp((1 - pixels[sample] / 255 - 0.12) / 0.5);
      if (!value) continue;
      value *= (0.86 + 0.14 * Math.sin(t * 3.2 + seeds[cell] * 40)) * fade[cell];
      let level = LEVELS.length - 1;
      while (level > 0 && value < LEVELS[level] - 0.13) level--;
      if (!level) continue;
      const radius = baseRadius * (level === 1 ? 0.38 : LEVELS[level]);
      const x = (i + 0.5) * step;
      ctx.moveTo(x + radius, y);
      ctx.arc(x, y, radius, 0, TAU);
    }
  }
  ctx.fill();
}

function animate(now) {
  startTime ??= now;
  render((now - startTime) / 1000);
  frame = requestAnimationFrame(animate);
}

function updateMotion() {
  cancelAnimationFrame(frame);
  if (reducedMotion.matches) {
    render(2.5);
  } else {
    startTime = undefined;
    frame = requestAnimationFrame(animate);
  }
}

// Pause the animation while the hero is off screen, to save battery.
new IntersectionObserver(([entry]) => {
  if (entry.isIntersecting) updateMotion();
  else cancelAnimationFrame(frame);
}).observe(canvas);

window.__render = (seconds) => {
  cancelAnimationFrame(frame);
  render(seconds);
};
window.addEventListener("resize", resize);
reducedMotion.addEventListener("change", updateMotion);
resize();
updateMotion();
