// Het ontwerp en al het rekenwerk eromheen. Geen browserfuncties, dus los te testen.
import { WIDTH, HEIGHT, WHITE, BLACK, RED } from './protocol.js';
import * as Large from './large.js?v=1.3';

/** Van de kleine tag zitten de laatste 6 van de 128 kolommen achter de rand. */
export const FORMATS = {
  klein: { long: 250, short: 122, label: 'Klein (250×122)', other: 'groot' },
  groot: { long: 400, short: 300, label: 'Groot (400×300)', other: 'klein' },
};
const MAX_SIZE = FORMATS.groot.long;
const MAX_STROKE = 60;
export const MIN_ZOOM = 0.2;
export const MAX_ZOOM = 10;

export const KIND = { RECTANGLE: 0, ROUNDED: 1, OVAL: 2, LINE: 3, TRIANGLE: 4, TEXT: 5 };
export const KIND_NAMES = ['Rechthoek', 'Afgeronde rechthoek', 'Cirkel of ovaal', 'Lijn', 'Driehoek', 'Tekstvak'];

/** Kleurkeuzes van een onderdeel, in de volgorde van de knoppen. */
export const NONE = -1;
export const TAG_COLORS = [BLACK, RED, WHITE];

const SNAP = 4;
const MIN_SIZE = 4;
const KEEP_VISIBLE = 8;

export const newDesign = (format = 'klein') => ({
  id: null, name: '', format,
  parts: [], // achterste eerst
  rotation: 0, // kwartslagen met de klok mee; 0 is liggend
  dither: true, photoRed: true,
  zoom: 1, offsetX: 0, offsetY: 0, // 1 = foto vult precies het hele scherm
});

export const newPart = (id, kind, box, textSize = 24) => ({
  id, kind, box, turn: 0,
  fill: kind === KIND.TEXT ? NONE : 1, stroke: NONE, strokeWidth: 3,
  text: '', textSize, textColor: 0, bold: false, font: 0, horizontal: 1, vertical: 1,
});

export const isText = (part) => part.kind === KIND.TEXT;
/** Ontwerpen van voor de grote tag hebben geen formaat en zijn klein. */
export const formatOf = (d) => (d.format === 'groot' ? 'groot' : 'klein');
export const longSide = (d) => FORMATS[formatOf(d)].long;
export const widthOf = (d) => FORMATS[formatOf(d)][d.rotation % 2 ? 'short' : 'long'];
export const heightOf = (d) => FORMATS[formatOf(d)][d.rotation % 2 ? 'long' : 'short'];
/** Nieuwe onderdelen beginnen op de grote tag even groot in verhouding. */
export const scaled = (d, size) => Math.round((size * longSide(d)) / FORMATS.klein.long);

export const clamp = (value, low, high) => Math.min(Math.max(value, low), high);
const nearest = (options, value) =>
  options.reduce((a, b) => (Math.abs(b.at - value) < Math.abs(a.at - value) ? b : a));

// ---------- Slepen, maat aanpassen en draaien ----------

export function move(start, dx, dy, width, height) {
  const h = snapPosition(start.x + dx, start.w, width);
  const v = snapPosition(start.y + dy, start.h, height);
  return { box: keepVisible({ ...start, x: h.at, y: v.at }, width, height), guideX: h.guide, guideY: v.guide };
}

function snapPosition(at, size, total) {
  const target = nearest([
    { at: 0, guide: 0 },
    { at: Math.trunc((total - size) / 2), guide: total / 2 },
    { at: total - size, guide: total },
  ], at);
  return Math.abs(target.at - at) <= SNAP ? target : { at, guide: null };
}

/** hx en hy zijn -1, 0 of 1 en wijzen naar de zijde of hoek van de greep. */
export function resize(start, hx, hy, dx, dy, width, height, proportional) {
  const limit = Math.max(width, height);
  if (proportional && hx && hy) return { box: scale(start, hx, hy, dx, dy, limit), guideX: null, guideY: null };
  const h = resizeSide(start.x, start.w, hx, dx, width, limit);
  const v = resizeSide(start.y, start.h, hy, dy, height, limit);
  return { box: { x: h.at, y: v.at, w: h.size, h: v.size }, guideX: h.guide, guideY: v.guide };
}

function scale({ x, y, w, h }, hx, hy, dx, dy, limit) {
  const smallest = Math.min(1, Math.max(MIN_SIZE / w, MIN_SIZE / h));
  const largest = Math.max(1, Math.min(limit / w, limit / h));
  const factor = clamp(((w + hx * dx) * w + (h + hy * dy) * h) / (w * w + h * h), smallest, largest);
  const newW = Math.max(1, Math.round(w * factor));
  const newH = Math.max(1, Math.round(h * factor));
  return { x: hx < 0 ? x + w - newW : x, y: hy < 0 ? y + h - newH : y, w: newW, h: newH };
}

function resizeSide(at, size, direction, delta, total, limit) {
  if (!direction) return { at, size, guide: null };
  const dragged = (direction > 0 ? at + size : at) + delta;
  const target = nearest([{ at: 0 }, { at: total / 2 }, { at: total }], dragged).at;
  const edge = Math.abs(target - dragged) <= SNAP ? target : dragged;
  const newSize = clamp(direction > 0 ? edge - at : at + size - edge, MIN_SIZE, limit);
  const newAt = direction > 0 ? at : at + size - newSize;
  const reached = direction > 0 ? newAt + newSize : newAt;
  return { at: newAt, size: newSize, guide: target === reached ? target : null };
}

/** Een onderdeel blijft altijd een stukje in beeld, zodat je het terug kunt pakken. */
export const keepVisible = (box, width, height) => ({
  ...box,
  x: clamp(box.x, KEEP_VISIBLE - box.w, width - KEEP_VISIBLE),
  y: clamp(box.y, KEEP_VISIBLE - box.h, height - KEEP_VISIBLE),
});

/** Andere maat, met het midden op dezelfde plek. */
export const withSize = (box, w, h) => ({
  x: box.x + Math.trunc((box.w - w) / 2), y: box.y + Math.trunc((box.h - h) / 2), w, h,
});

export const turnPart = (part) => ({
  ...part, box: withSize(part.box, part.box.h, part.box.w), turn: (part.turn + 1) % 4,
});

/** Het gebied dat een ontwerp inneemt op een tag van een ander formaat, met zijn eigen verhouding. */
export function areaOn(d, format) {
  const next = { ...d, format };
  const factor = Math.min(widthOf(next) / widthOf(d), heightOf(next) / heightOf(d));
  const w = Math.round(widthOf(d) * factor);
  const h = Math.round(heightOf(d) * factor);
  return { x: Math.trunc((widthOf(next) - w) / 2), y: Math.trunc((heightOf(next) - h) / 2), w, h, factor };
}

/** Maakt het hele ontwerp passend voor een ander formaat; photo is nodig om de foto mee te schalen. */
export function convert(d, format, photo) {
  if (format === formatOf(d)) return d;
  const next = { ...d, format };
  const { x, y, factor } = areaOn(d, format);
  const cover = (a) => (photo ? Math.max(widthOf(a) / photo.width, heightOf(a) / photo.height) : 1);
  return {
    ...next,
    parts: d.parts.map((part) => scalePart(part, factor, x, y)),
    zoom: (d.zoom * factor * cover(d)) / cover(next),
    offsetX: (d.offsetX * widthOf(d) * factor) / widthOf(next),
    offsetY: (d.offsetY * heightOf(d) * factor) / heightOf(next),
  };
}

function scalePart(part, factor, dx, dy) {
  const { box: b } = part;
  const size = (old, limit) => clamp(Math.round(old * factor), 1, limit);
  const w = size(b.w, MAX_SIZE);
  const h = size(b.h, MAX_SIZE);
  return {
    ...part,
    box: {
      x: Math.round(dx + (b.x + b.w / 2) * factor - w / 2), y: Math.round(dy + (b.y + b.h / 2) * factor - h / 2), w, h,
    },
    // Naar beneden afgerond, zodat tekst die paste ook blijft passen.
    textSize: clamp(Math.floor(part.textSize * factor), 1, MAX_SIZE),
    strokeWidth: size(part.strokeWidth, MAX_STROKE),
  };
}

/** Past een onderdeel aan als de tag van liggend naar staand gaat of andersom. */
export function refit(part, oldW, oldH, newW, newH) {
  const b = part.box;
  let w;
  let h;
  if (isText(part)) {
    const limit = Math.max(newW, newH);
    w = refitText(b.w, oldW, newW, limit);
    h = refitText(b.h, oldH, newH, limit);
  } else if (part.kind === KIND.LINE) {
    // Een lijn wordt korter, maar niet dunner.
    w = Math.min(b.w, newW);
    h = Math.min(b.h, newH);
  } else {
    const factor = Math.min(1, newW / b.w, newH / b.h);
    w = Math.max(1, Math.round(b.w * factor));
    h = Math.max(1, Math.round(b.h * factor));
  }
  const box = {
    x: Math.round(((b.x + b.w / 2) * newW) / oldW - w / 2),
    y: Math.round(((b.y + b.h / 2) * newH) / oldH - h / 2),
    w, h,
  };
  return { ...part, box: keepVisible(box, newW, newH) };
}

/** Een tekstvak over (bijna) het hele scherm groeit mee; een kleiner vak houdt zijn maat. */
const refitText = (size, old, next, limit) =>
  size >= old * 0.8 ? clamp(Math.round((size * next) / old), 1, limit) : Math.min(size, next);

/**
 * Raakt een vinger dit onderdeel? Bij tekst telt de getekende tekst (ink), bij een open vorm
 * alleen de rand. Zo blijft de foto daarachter te verslepen.
 */
export function hits(part, ink, x, y, slop) {
  if (!contains((isText(part) && ink) || part.box, x, y, slop)) return false;
  const open = !isText(part) && part.kind !== KIND.LINE && part.fill === NONE;
  return !open || !contains(part.box, x, y, -(part.strokeWidth + slop));
}

const contains = (b, x, y, extra) =>
  x >= b.x - extra && x <= b.x + b.w + extra && y >= b.y - extra && y <= b.y + b.h + extra;

// ---------- Kleuren ----------

/** Draait het ontwerp naar de vaste pixelvolgorde van de tag: 128 breed, 250 hoog. */
export function toTag(pixels, width, height, rotation) {
  const out = new Uint8Array(WIDTH * HEIGHT);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const [tagX, tagY] = [
        [height - 1 - y, x],
        [width - 1 - x, height - 1 - y],
        [y, width - 1 - x],
        [x, y],
      ][rotation];
      out[tagY * WIDTH + tagX] = pixels[y * width + x];
    }
  }
  return out;
}

/** Hetzelfde voor de grote tag: 400 breed, 300 hoog, zonder draaiing gelijk aan het ontwerp. */
export function toLargeTag(pixels, width, height, rotation) {
  const out = new Uint8Array(Large.WIDTH * Large.HEIGHT);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const [tagX, tagY] = [
        [x, y],
        [height - 1 - y, x],
        [width - 1 - x, height - 1 - y],
        [y, width - 1 - x],
      ][rotation];
      out[tagY * Large.WIDTH + tagX] = pixels[y * width + x];
    }
  }
  return out;
}

/** Beperkt een foto (RGBA) tot zwart, wit en eventueel rood. */
export const quantize = (rgba, width, dither, red) => (dither ? ditherPhoto(rgba, width, red) : threshold(rgba, red));

function threshold(rgba, red) {
  const out = new Uint8Array(rgba.length / 4);
  for (let i = 0; i < out.length; i++) {
    const [r, g, b] = [rgba[i * 4], rgba[i * 4 + 1], rgba[i * 4 + 2]];
    if (red && r > 128 && g < 128 && b < 128) out[i] = RED;
    else out[i] = r * 0.299 + g * 0.587 + b * 0.114 < 128 ? BLACK : WHITE;
  }
  return out;
}

/** Floyd-Steinberg: verdeelt het kleurverschil van elke pixel over zijn buren. */
function ditherPhoto(rgba, width, red) {
  const count = rgba.length / 4;
  const height = count / width;
  const out = new Uint8Array(count);
  const value = new Float32Array(count * 3);
  for (let i = 0; i < count; i++) {
    const [r, g, b] = [rgba[i * 4], rgba[i * 4 + 1], rgba[i * 4 + 2]];
    const gray = r * 0.299 + g * 0.587 + b * 0.114;
    value.set(red ? [r, g, b] : [gray, gray, gray], i * 3);
  }
  const palette = [[BLACK, 0, 0, 0], [WHITE, 255, 255, 255]];
  if (red) palette.push([RED, 255, 0, 0]);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = y * width + x;
      const now = [0, 1, 2].map((c) => clamp(value[i * 3 + c], 0, 255));
      let best = palette[0];
      let least = Infinity;
      for (const color of palette) {
        const distance = (now[0] - color[1]) ** 2 + (now[1] - color[2]) ** 2 + (now[2] - color[3]) ** 2;
        if (distance < least) [best, least] = [color, distance];
      }
      out[i] = best[0];
      for (let c = 0; c < 3; c++) {
        const error = now[c] - best[c + 1];
        if (x + 1 < width) value[(i + 1) * 3 + c] += (error * 7) / 16;
        if (y + 1 < height) {
          if (x > 0) value[(i + width - 1) * 3 + c] += (error * 3) / 16;
          value[(i + width) * 3 + c] += (error * 5) / 16;
          if (x + 1 < width) value[(i + width + 1) * 3 + c] += error / 16;
        }
      }
    }
  }
  return out;
}
