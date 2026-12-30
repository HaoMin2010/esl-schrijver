// Voorbeeld van de tag met behuizing, en alles wat je daarin kunt slepen.
import { KIND, clamp, formatOf, hits, isText, move, resize } from './design.js?v=1.3';
import { toCanvas } from './render.js?v=1.3';

const BARS = Array.from('1211321112311213112123111', Number);
const BLUE = '#1E88E5';
const DRAG_START = 6;

/**
 * Het ontwerp staat altijd rechtop; de streepjescode op de behuizing laat zien hoe je de tag
 * dan vasthoudt. on: { select(id), place(id, box, gesture), photo(dx, dy, zoom, gesture) }.
 */
export function createPreview(canvas, on) {
  const ctx = canvas.getContext('2d');
  const bitmap = document.createElement('canvas');
  const pointers = new Map();
  let view = null; // { design, result, selectedId, hasPhoto }
  let screen = null; // plaats van het beeld op het canvas
  let pixel = 1;
  let gesture = 0;
  let drag = null;
  let guides = {};

  function show(next) {
    view = next;
    toCanvas(view.result, bitmap);
    draw();
  }

  function draw() {
    const { clientWidth: width, clientHeight: height } = canvas;
    if (!view || !width) return;
    const ratio = window.devicePixelRatio || 1;
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);

    const w = bitmap.width;
    const h = bitmap.height;
    // De streepjescode zit alleen op de kleine tag; de rand van de grote is rondom even breed.
    const barcode = formatOf(view.design) === 'klein';
    const rim = Math.max(w, h) * 0.056;
    const side = barcode ? rim / 0.35 : rim;
    const totalW = w + 2 * (w > h ? side : rim);
    const totalH = h + 2 * (w > h ? rim : side);
    pixel = Math.min(width / totalW, height / totalH);
    screen = { x: (width - w * pixel) / 2, y: (height - h * pixel) / 2, w: w * pixel, h: h * pixel };
    const body = {
      x: (width - totalW * pixel) / 2, y: (height - totalH * pixel) / 2, w: totalW * pixel, h: totalH * pixel,
    };

    ctx.fillStyle = '#ECECEC';
    ctx.beginPath();
    ctx.roundRect(body.x, body.y, body.w, body.h, 6 * pixel);
    ctx.fill();
    ctx.fillStyle = '#A0AAB0';
    const border = 3 * pixel;
    ctx.fillRect(screen.x - border, screen.y - border, screen.w + 2 * border, screen.h + 2 * border);
    if (barcode) drawBarcode(body, side * pixel);
    ctx.imageSmoothingEnabled = false;
    ctx.drawImage(bitmap, screen.x, screen.y, screen.w, screen.h);
    drawSelection(body);
  }

  function drawBarcode(body, side) {
    const { rotation } = view.design;
    const vertical = rotation % 2 === 0;
    const length = (vertical ? body.h : body.w) * 0.6;
    const near = side * 0.25;
    const thick = side * 0.4;
    const unit = length / BARS.reduce((a, b) => a + b);
    let at = (vertical ? body.y + body.h / 2 : body.x + body.w / 2) - length / 2;
    ctx.fillStyle = '#282828';
    BARS.forEach((bar, i) => {
      const size = bar * unit;
      if (i % 2 === 0) {
        if (rotation === 0) ctx.fillRect(body.x + near, at, thick, size);
        else if (rotation === 1) ctx.fillRect(at, body.y + body.h - near - thick, size, thick);
        else if (rotation === 2) ctx.fillRect(body.x + body.w - near - thick, at, thick, size);
        else ctx.fillRect(at, body.y + near, size, thick);
      }
      at += size;
    });
  }

  function drawSelection(body) {
    const part = selected();
    if (!part) return;
    const area = onScreen(part.box);
    ctx.strokeStyle = BLUE;
    ctx.lineWidth = 1.5;
    ctx.setLineDash([5, 3]);
    ctx.strokeRect(area.x, area.y, area.w, area.h);
    ctx.setLineDash([]);
    for (const { x, y } of handles(part)) {
      dot(x, y, 7, '#fff');
      dot(x, y, 5.5, BLUE);
    }
    ctx.beginPath();
    if (guides.x != null) {
      ctx.moveTo(screen.x + guides.x * pixel, body.y);
      ctx.lineTo(screen.x + guides.x * pixel, body.y + body.h);
    }
    if (guides.y != null) {
      ctx.moveTo(body.x, screen.y + guides.y * pixel);
      ctx.lineTo(body.x + body.w, screen.y + guides.y * pixel);
    }
    ctx.stroke();
  }

  function dot(x, y, radius, color) {
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.arc(x, y, radius, 0, 2 * Math.PI);
    ctx.fill();
  }

  const selected = () => view.design.parts.find((p) => p.id === view.selectedId);

  const onScreen = (b) => ({
    x: screen.x + b.x * pixel, y: screen.y + b.y * pixel, w: b.w * pixel, h: b.h * pixel,
  });

  /** Grepen van een onderdeel; op kleine onderdelen alleen wat niet in de weg zit. */
  function handles(part) {
    const area = onScreen(part.box);
    let ends;
    if (part.kind === KIND.LINE) {
      ends = area.w >= area.h ? [[-1, 0], [1, 0]] : [[0, -1], [0, 1]];
    } else {
      ends = [[-1, -1], [-1, 1], [1, -1], [1, 1]];
      if (area.h >= 56 && area.w >= 36) ends.push([-1, 0], [1, 0]);
      if (area.w >= 56 && area.h >= 36) ends.push([0, -1], [0, 1]);
    }
    // Grepen blijven binnen het voorbeeld, ook als het onderdeel er deels buiten valt.
    return ends.map(([hx, hy]) => ({
      hx, hy,
      x: clamp(area.x + (area.w * (hx + 1)) / 2, 8, canvas.clientWidth - 8),
      y: clamp(area.y + (area.h * (hy + 1)) / 2, 8, canvas.clientHeight - 8),
    }));
  }

  function handleAt(x, y) {
    const part = selected();
    if (!part) return null;
    const distance = (h) => Math.hypot(h.x - x, h.y - y);
    const nearest = handles(part).reduce((a, b) => (distance(b) < distance(a) ? b : a));
    const area = onScreen(part.box);
    // Dichter bij het midden dan bij de greep betekent verplaatsen.
    const toCenter = Math.hypot(area.x + area.w / 2 - x, area.y + area.h / 2 - y);
    return distance(nearest) <= 22 && distance(nearest) < toCenter ? nearest : null;
  }

  const partAt = (x, y) => view.design.parts.findLast((p) =>
    hits(p, view.result.ink.get(p.id), (x - screen.x) / pixel, (y - screen.y) / pixel, 8 / pixel));

  // ---------- Aanraken en slepen ----------

  const position = (event) => {
    const rect = canvas.getBoundingClientRect();
    return { x: event.clientX - rect.left, y: event.clientY - rect.top };
  };

  /** Midden van alle vingers en hun onderlinge afstand. */
  function fingers() {
    const all = [...pointers.values()];
    const x = all.reduce((sum, p) => sum + p.x, 0) / all.length;
    const y = all.reduce((sum, p) => sum + p.y, 0) / all.length;
    return { x, y, spread: all.length > 1 ? Math.hypot(all[0].x - all[1].x, all[0].y - all[1].y) : 0 };
  }

  canvas.addEventListener('pointerdown', (event) => {
    if (event.button !== 0 || !view) return;
    canvas.setPointerCapture(event.pointerId);
    const at = position(event);
    pointers.set(event.pointerId, at);
    if (pointers.size === 1) {
      gesture++;
      const handle = handleAt(at.x, at.y);
      const part = handle ? selected() : partAt(at.x, at.y);
      drag = { part, handle, from: at, moved: false };
      if (part && part.id !== view.selectedId) on.select(part.id);
    }
    drag.last = fingers();
  });

  canvas.addEventListener('pointermove', (event) => {
    if (!pointers.has(event.pointerId)) {
      canvas.style.cursor = view ? cursorAt(position(event)) : '';
      return;
    }
    const at = position(event);
    pointers.set(event.pointerId, at);
    if (Math.hypot(at.x - drag.from.x, at.y - drag.from.y) >= DRAG_START || pointers.size > 1) drag.moved = true;
    if (!drag.moved) return;
    if (drag.part) dragPart(at);
    else dragPhoto();
  });

  function dragPart(at) {
    const { part, handle, from } = drag;
    const dx = Math.round((at.x - from.x) / pixel);
    const dy = Math.round((at.y - from.y) / pixel);
    const { width, height } = view.result;
    const placed = handle
      ? resize(part.box, handle.hx, handle.hy, dx, dy, width, height, !isText(part))
      : move(part.box, dx, dy, width, height);
    guides = { x: placed.guideX, y: placed.guideY };
    on.place(part.id, placed.box, gesture);
    draw();
  }

  function dragPhoto() {
    if (!view.hasPhoto) return;
    const now = fingers();
    const zoom = now.spread && drag.last.spread ? now.spread / drag.last.spread : 1;
    on.photo((now.x - drag.last.x) / screen.w, (now.y - drag.last.y) / screen.h, zoom, gesture);
    drag.last = now;
  }

  function release(event) {
    if (!pointers.delete(event.pointerId)) return;
    if (pointers.size) {
      drag.last = fingers();
      return;
    }
    if (event.type === 'pointerup' && !drag.part && !drag.moved) on.select(null);
    drag = null;
    guides = {};
    draw();
  }
  canvas.addEventListener('pointerup', release);
  canvas.addEventListener('pointercancel', release);

  function cursorAt({ x, y }) {
    const handle = handleAt(x, y);
    if (handle) {
      if (!handle.hx) return 'ns-resize';
      if (!handle.hy) return 'ew-resize';
      return handle.hx === handle.hy ? 'nwse-resize' : 'nesw-resize';
    }
    return partAt(x, y) || view.hasPhoto ? 'move' : '';
  }

  canvas.addEventListener('wheel', (event) => {
    if (!view?.hasPhoto) return;
    event.preventDefault();
    on.photo(0, 0, Math.exp(-event.deltaY / 500), 'wiel');
  }, { passive: false });

  new ResizeObserver(draw).observe(canvas);
  return { show };
}
