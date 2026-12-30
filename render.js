// Tekent een ontwerp precies zoals de tag het toont: alleen zwart, wit en rood.
import { encodeImage, WHITE, BLACK } from './protocol.js';
import * as Large from './large.js?v=1.3';
import {
  KIND, NONE, TAG_COLORS, areaOn, convert, formatOf, heightOf, isText, quantize, toLargeTag, toTag, widthOf,
} from './design.js?v=1.3';

const FONTS = ['Roboto, Arial, Helvetica, sans-serif', '"Noto Serif", Georgia, "Times New Roman", serif', '"Roboto Mono", Consolas, Menlo, monospace'];

const canvas = document.createElement('canvas');
const ctx = canvas.getContext('2d', { willReadFrequently: true });

/**
 * pixels: een kleur per pixel; ink: waar tekst echt staat; overflow: tekstvakken waar de
 * tekst niet in past.
 */
export function render(design, photo) {
  const width = widthOf(design);
  const height = heightOf(design);
  canvas.width = width;
  canvas.height = height;
  let pixels = new Uint8Array(width * height).fill(WHITE);
  if (photo) {
    const scale = Math.max(width / photo.width, height / photo.height) * design.zoom;
    const w = photo.width * scale;
    const h = photo.height * scale;
    ctx.fillStyle = '#fff';
    ctx.fillRect(0, 0, width, height);
    ctx.imageSmoothingQuality = 'high';
    ctx.drawImage(photo, (width - w) / 2 + design.offsetX * width, (height - h) / 2 + design.offsetY * height, w, h);
    pixels = quantize(ctx.getImageData(0, 0, width, height).data, width, design.dither, design.photoRed);
  }
  const ink = new Map();
  const overflow = new Set();
  for (const part of design.parts) {
    if (isText(part)) drawText(pixels, part, ink, overflow);
    else drawShape(pixels, part);
  }
  return { pixels, width, height, ink, overflow };
}

/** Het beeld voor een tag van dit formaat; een ontwerp voor een ander formaat krijgt witte randen. */
export function renderFor(format, design, photo) {
  const result = render(convert(design, format, photo), photo);
  if (format === formatOf(design)) return result;
  const area = areaOn(design, format);
  for (let i = 0; i < result.pixels.length; i++) {
    const x = (i % result.width) - area.x;
    const y = Math.floor(i / result.width) - area.y;
    if (x < 0 || y < 0 || x >= area.w || y >= area.h) result.pixels[i] = WHITE;
  }
  return result;
}

export function encode(format, design, photo) {
  const { pixels, width, height } = renderFor(format, design, photo);
  return format === 'groot'
    ? Large.encodeImage(toLargeTag(pixels, width, height, design.rotation))
    : encodeImage(toTag(pixels, width, height, design.rotation));
}

/** Tekent eerst een masker en neemt dat zonder grijze randen over; grijs bestaat niet op de tag. */
function stamp(pixels, part, color, draw) {
  const { x, y, w, h } = part.box;
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.clearRect(0, 0, canvas.width, canvas.height);
  ctx.save();
  ctx.translate(x + w / 2, y + h / 2);
  ctx.rotate((part.turn * Math.PI) / 2);
  const [pw, ph] = part.turn % 2 ? [h, w] : [w, h];
  ctx.translate(-pw / 2, -ph / 2);
  ctx.fillStyle = '#000';
  ctx.strokeStyle = '#000';
  draw(pw, ph);
  ctx.restore();
  const mask = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
  for (let i = 0; i < pixels.length; i++) if (mask[i * 4 + 3] >= 128) pixels[i] = TAG_COLORS[color];
}

function outline(kind, w, h) {
  const path = new Path2D();
  if (kind === KIND.OVAL) path.ellipse(w / 2, h / 2, w / 2, h / 2, 0, 0, 2 * Math.PI);
  else if (kind === KIND.TRIANGLE) {
    path.moveTo(w / 2, 0);
    path.lineTo(w, h);
    path.lineTo(0, h);
    path.closePath();
  } else if (kind === KIND.ROUNDED) {
    const r = Math.min(14, w / 3, h / 3);
    path.moveTo(r, 0);
    path.arcTo(w, 0, w, h, r);
    path.arcTo(w, h, 0, h, r);
    path.arcTo(0, h, 0, 0, r);
    path.arcTo(0, 0, w, 0, r);
    path.closePath();
  } else path.rect(0, 0, w, h);
  return path;
}

function drawShape(pixels, part) {
  if (part.fill !== NONE) stamp(pixels, part, part.fill, (w, h) => ctx.fill(outline(part.kind, w, h)));
  if (part.stroke !== NONE && part.kind !== KIND.LINE) {
    // Dubbel zo dik en beperkt tot de vorm: de rand valt dan altijd binnen de vorm.
    stamp(pixels, part, part.stroke, (w, h) => {
      const path = outline(part.kind, w, h);
      ctx.clip(path);
      ctx.lineWidth = 2 * part.strokeWidth;
      ctx.stroke(path);
    });
  }
}

function drawText(pixels, part, ink, overflow) {
  if (!part.text.trim()) return;
  stamp(pixels, part, part.textColor, (w, h) => {
    ctx.font = `${part.bold ? 'bold ' : ''}${part.textSize}px ${FONTS[part.font]}`;
    const { fontBoundingBoxAscent: ascent, fontBoundingBoxDescent: descent } = ctx.measureText('Hg');
    const lineHeight = Math.ceil(ascent + descent);
    const lines = wrap(part.text, w).map((text) => {
      const width = ctx.measureText(text).width;
      return { text, width, x: Math.round(((w - width) * part.horizontal) / 2) };
    });
    const space = h - lines.length * lineHeight;
    if (space < 0) overflow.add(part.id);
    const top = space < 0 ? 0 : Math.trunc((space * part.vertical) / 2);
    lines.forEach((line, i) => ctx.fillText(line.text, line.x, Math.round(top + i * lineHeight + ascent)));

    const left = Math.min(...lines.map((l) => l.x));
    const right = Math.max(...lines.map((l) => l.x + l.width));
    ink.set(part.id, turned(part, w, h, left, top, right, top + lines.length * lineHeight));
  });
}

/** Vak in het ontwerp van een gebied binnen een gedraaid onderdeel. */
function turned(part, w, h, left, top, right, bottom) {
  const cx = part.box.x + part.box.w / 2;
  const cy = part.box.y + part.box.h / 2;
  let [l, t, r, b] = [left - w / 2, top - h / 2, right - w / 2, bottom - h / 2];
  for (let i = 0; i < part.turn; i++) [l, t, r, b] = [-b, l, -t, r];
  return { x: cx + l, y: cy + t, w: r - l, h: b - t };
}

/** Breekt tekst af op spaties, en een te lang woord op letters. */
function wrap(text, width) {
  const fits = (s) => ctx.measureText(s.trimEnd()).width <= width;
  const lines = [];
  for (const paragraph of text.split('\n')) {
    let line = '';
    for (const word of paragraph.match(/\S+\s*|\s+/g) ?? []) {
      if (line && !fits(line + word)) {
        lines.push(line);
        line = '';
      }
      line += word;
      while (!fits(line)) {
        const letters = Array.from(line);
        let count = letters.length - 1;
        while (count > 1 && !fits(letters.slice(0, count).join(''))) count--;
        if (count < 1) break;
        lines.push(letters.slice(0, count).join(''));
        line = letters.slice(count).join('');
      }
    }
    lines.push(line);
  }
  return lines.map((line) => line.trimEnd());
}

/** Zet de pixels op een klein canvas, een beeldpunt per pixel van de tag. */
export function toCanvas({ pixels, width, height }, target = document.createElement('canvas')) {
  target.width = width;
  target.height = height;
  const image = new ImageData(width, height);
  pixels.forEach((color, i) => {
    const light = color === WHITE ? 255 : 0;
    image.data.set([color === BLACK ? 0 : 255, light, light, 255], i * 4);
  });
  target.getContext('2d').putImageData(image, 0, 0);
  return target;
}
