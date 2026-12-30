// Het hoofdscherm, het scherm Ontwerpen en alles wat daar op knoppen reageert.
import * as D from './design.js?v=1.3';
import * as store from './store.js';
import * as tag from './tag.js?v=1.3';
import { tagFormat } from './taglist.js?v=1.3';
import { createPreview } from './preview.js?v=1.3';
import { encode, render, toCanvas } from './render.js?v=1.3';

const { KIND, NONE } = D;
const MAX_STEPS = 30;
const MAX_PHOTO = 1024;
const ORIENTATIONS = ['Liggend', 'Staand', 'Liggend, ondersteboven', 'Staand, ondersteboven'];

const ui = Object.fromEntries([...document.querySelectorAll('[id]')].map((e) => [e.id, e]));
const on = (element, type, action) => element.addEventListener(type, action);
const click = (element, action) => on(element, 'click', action);

// ---------- Het ontwerp ----------

let design = D.newDesign();
let photo = null; // canvas
let selectedId = null;
let history = [];
let lastGroup = null;
let lastEdit = 0;
let saved = { design: JSON.stringify(design), photo };
/** Telt mee met openen en nieuw, zodat trage taken niet in een ander project terechtkomen. */
let project = 0;
/** Onderdelen voor en na de laatste kwartslag, om zonder verlies terug te kunnen draaien. */
let turnMemory = { before: [], after: null };

const selectedPart = () => design.parts.find((p) => p.id === selectedId);
const isUnsaved = () => JSON.stringify(design) !== saved.design || photo !== saved.photo;

function remember(group = null) {
  if (!group || group !== lastGroup || Date.now() - lastEdit > 1500) {
    history.push({ design, photo });
    if (history.length > MAX_STEPS) history.shift();
  }
  lastGroup = group;
  lastEdit = Date.now();
}

/** Opeenvolgende wijzigingen met dezelfde group tellen samen als één stap. */
function edit(change, group = null) {
  const next = { ...design, ...change };
  if (JSON.stringify(next) === JSON.stringify(design)) return;
  remember(group);
  design = next;
  show();
}

const editParts = (change, group) => edit({ parts: change(design.parts) }, group);

function editPart(change, group = null) {
  if (selectedId === null) return;
  editParts((parts) => parts.map((p) => (p.id === selectedId ? { ...p, ...change(p) } : p)), group && group + selectedId);
}

function undo() {
  const step = history.pop();
  if (!step) return;
  design = { ...step.design, id: design.id, name: design.name };
  photo = step.photo;
  lastGroup = null;
  show();
}

function select(id) {
  selectedId = id;
  lastGroup = null;
  show();
}

const nextId = () => Math.max(0, ...design.parts.map((p) => p.id)) + 1;

function addPart(kind) {
  const [w, h] = ({ [KIND.TEXT]: [110, 36], [KIND.LINE]: [100, 3], [KIND.OVAL]: [50, 50], [KIND.TRIANGLE]: [50, 50] }[kind] ?? [80, 50])
    .map((size) => D.scaled(design, size));
  // Iets verschoven, zodat nieuwe onderdelen niet precies op elkaar liggen.
  const shift = (design.parts.length % 5) * 6;
  const x = Math.trunc((D.widthOf(design) - w) / 2) + shift;
  const y = Math.trunc((D.heightOf(design) - h) / 2) + shift;
  const part = D.newPart(nextId(), kind, { x, y, w, h }, D.scaled(design, 24));
  selectedId = part.id;
  editParts((parts) => [...parts, part]);
}

function duplicatePart() {
  const source = selectedPart();
  const box = { ...source.box, x: source.box.x + 8, y: source.box.y + 8 };
  const copy = { ...source, id: nextId(), box: D.keepVisible(box, D.widthOf(design), D.heightOf(design)) };
  selectedId = copy.id;
  editParts((parts) => parts.flatMap((p) => (p === source ? [p, copy] : [p])));
}

const removePart = () => editParts((parts) => parts.filter((p) => p.id !== selectedId));

/** Eén laag naar voren (1) of naar achteren (-1). */
function shiftLayer(by) {
  const parts = [...design.parts];
  const from = parts.findIndex((p) => p.id === selectedId);
  const to = from + by;
  if (from < 0 || to < 0 || to >= parts.length) return;
  parts.splice(to, 0, ...parts.splice(from, 1));
  edit({ parts });
}

function turnTag() {
  const next = { ...design, rotation: (design.rotation + 1) % 4 };
  const size = [D.widthOf(design), D.heightOf(design), D.widthOf(next), D.heightOf(next)];
  const before = design.parts;
  const after = before === turnMemory.after ? turnMemory.before : before.map((p) => D.refit(p, ...size));
  turnMemory = { before, after };
  edit({ rotation: next.rotation, offsetX: 0, offsetY: 0, parts: after });
}

/** Wisselt tussen de kleine en de grote tag; alles schaalt mee. */
function switchFormat() {
  const next = D.convert(design, D.FORMATS[D.formatOf(design)].other, photo);
  edit({ ...next, zoom: D.clamp(next.zoom, D.MIN_ZOOM, D.MAX_ZOOM) });
}

function movePhoto(dx, dy, factor, gesture) {
  const zoom = D.clamp(design.zoom * factor, D.MIN_ZOOM, D.MAX_ZOOM);
  const change = zoom / design.zoom;
  // De foto blijft altijd voor een deel in beeld.
  const limit = Math.max(1, zoom);
  edit({
    zoom,
    offsetX: D.clamp(design.offsetX * change + dx, -limit, limit),
    offsetY: D.clamp(design.offsetY * change + dy, -limit, limit),
  }, `foto${gesture}`);
}

/** Verkleint een foto en maakt doorzichtige delen wit, net als het scherm van de tag. */
async function readPhoto(blob) {
  const image = await createImageBitmap(blob);
  const scale = Math.min(1, MAX_PHOTO / Math.max(image.width, image.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(image.width * scale));
  canvas.height = Math.max(1, Math.round(image.height * scale));
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = '#fff';
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
  return canvas;
}

const photoBlob = () => photo && new Promise((resolve) => { photo.toBlob(resolve, 'image/jpeg', 0.92); });

async function setPhoto(file) {
  const started = project;
  try {
    const loaded = await readPhoto(file);
    if (started !== project) return;
    remember();
    photo = loaded;
    design = { ...design, zoom: 1, offsetX: 0, offsetY: 0 };
    show();
  } catch {
    toast('Deze afbeelding kan niet worden geopend.');
  }
}

// ---------- Hoofdscherm ----------

const preview = createPreview(ui.preview, {
  select,
  place: (id, box, gesture) =>
    editParts((parts) => parts.map((p) => (p.id === id ? { ...p, box } : p)), `sleep${gesture}`),
  photo: movePhoto,
});

/** Maakt van elk .choices-blok een rij knoppen waarvan er één gekozen is. */
const choices = Object.fromEntries([...document.querySelectorAll('.choices')].map((block) => {
  const { name, label, options } = block.dataset;
  const title = document.createElement('span');
  title.id = `label-${name}`;
  title.textContent = label;
  const group = document.createElement('div');
  group.setAttribute('role', 'group');
  group.setAttribute('aria-labelledby', title.id);
  const buttons = options.split(',').map((text) => {
    const button = document.createElement('button');
    button.textContent = text;
    return button;
  });
  group.append(...buttons);
  block.append(title, group);
  return [name, {
    block, title, buttons, value: 0,
    choose(index) {
      this.value = index;
      buttons.forEach((b, i) => b.setAttribute('aria-pressed', i === index));
    },
    onChoice(action) {
      buttons.forEach((b, i) => click(b, () => action(i)));
    },
  }];
}));

function show() {
  const result = render(design, photo);
  const part = selectedPart();
  const format = D.FORMATS[D.formatOf(design)];
  ui.preview.classList.toggle('tall', design.rotation % 2 === 1);
  ui.preview.classList.toggle('large', D.formatOf(design) === 'groot');
  preview.show({ design, result, selectedId, hasPhoto: Boolean(photo) });
  ui.subtitle.textContent = ui.designs.hidden ? design.name : '';
  ui.orientation.textContent = `${format.label} · ${ORIENTATIONS[design.rotation]}`;
  ui.switchFormat.textContent = `Maak ${format.other}`;
  ui.partWidth.max = format.long;
  ui.partHeight.max = format.long;
  ui.textSize.max = D.scaled(design, 100);
  showTagHelp();
  ui.undo.disabled = !history.length;
  ui.partsHelp.hidden = Boolean(part);
  showLayers();
  ui.partPanel.hidden = !part;
  if (part) showPart(part, result.overflow.has(part.id));

  ui.choosePhoto.textContent = photo ? 'Andere kiezen' : 'Afbeelding kiezen';
  ui.removePhoto.hidden = !photo;
  ui.photoOptions.hidden = !photo;
  ui.zoom.value = Math.log(design.zoom);
  ui.dither.checked = design.dither;
  ui.photoRed.checked = design.photoRed;
}

const partName = (part) =>
  (D.isText(part) && part.text.trim() ? `Tekst: ${part.text.trim().replace(/\s+/g, ' ')}` : D.KIND_NAMES[part.kind]);

function setSlider(name, value) {
  ui[name].value = value;
  ui[`${name}Value`].textContent = value;
}

function showPart(part, tooLong) {
  const at = design.parts.indexOf(part);
  ui.partTitle.textContent = partName(part);
  ui.toFront.disabled = at === design.parts.length - 1;
  ui.toBack.disabled = at === 0;
  setSlider('partWidth', part.box.w);
  setSlider('partHeight', part.box.h);
  ui.textPanel.hidden = !D.isText(part);
  ui.shapePanel.hidden = D.isText(part);
  if (D.isText(part)) {
    if (ui.text.value !== part.text) ui.text.value = part.text;
    ui.textWarning.hidden = !tooLong;
    setSlider('textSize', part.textSize);
    for (const name of ['textColor', 'font', 'horizontal', 'vertical']) choices[name].choose(part[name]);
    ui.bold.checked = part.bold;
  } else {
    const line = part.kind === KIND.LINE;
    choices.fill.title.textContent = line ? 'Kleur van de lijn' : 'Vulling';
    choices.fill.buttons[0].hidden = line;
    choices.fill.choose(part.fill + 1);
    choices.stroke.choose(part.stroke + 1);
    ui.strokePanel.hidden = line;
    ui.strokeWidthPanel.hidden = part.stroke === NONE;
    setSlider('strokeWidth', part.strokeWidth);
  }
}

/** Lijst met lagen, voorste bovenaan. */
function showLayers() {
  const focused = document.activeElement?.closest?.('#layers li')?.dataset.id;
  ui.layers.replaceChildren(...design.parts.toReversed().map((part) => {
    const item = document.createElement('li');
    item.dataset.id = part.id;
    item.classList.toggle('selected', part.id === selectedId);
    const name = document.createElement('button');
    name.className = 'name';
    name.textContent = partName(part);
    name.setAttribute('aria-pressed', part.id === selectedId);
    click(name, () => select(part.id));
    const grip = document.createElement('button');
    grip.className = 'grip';
    grip.textContent = '≡';
    grip.tabIndex = -1;
    grip.setAttribute('aria-hidden', 'true');
    grip.title = 'Versleep om de volgorde te wijzigen';
    on(grip, 'pointerdown', (event) => dragLayer(event, item, grip));
    item.append(name, grip);
    return item;
  }));
  if (focused) ui.layers.querySelector(`[data-id="${focused}"] .name`)?.focus();
}

function dragLayer(event, item, grip) {
  event.preventDefault();
  grip.setPointerCapture(event.pointerId);
  item.classList.add('selected');
  grip.onpointermove = ({ clientY }) => {
    const middle = (e) => e.getBoundingClientRect().top + e.offsetHeight / 2;
    const { previousElementSibling: above, nextElementSibling: below } = item;
    // Verplaats de buurman, want de gesleepte rij mag het slepen niet kwijtraken.
    if (above && clientY < middle(above)) item.after(above);
    else if (below && clientY > middle(below)) item.before(below);
  };
  const end = () => {
    grip.onpointermove = null;
    const order = [...ui.layers.children].map((e) => Number(e.dataset.id)).reverse();
    selectedId = Number(item.dataset.id);
    editParts((parts) => order.map((id) => parts.find((p) => p.id === id)));
    show();
  };
  grip.onpointerup = end;
  grip.onpointercancel = end;
}

click(ui.undo, undo);
click(ui.rotate, turnTag);
click(ui.switchFormat, switchFormat);
click(ui.addText, () => {
  addPart(KIND.TEXT);
  ui.text.focus();
});

function toggleShapes(open) {
  ui.shapes.hidden = !open;
  ui.addShape.setAttribute('aria-expanded', open);
}
click(ui.addShape, () => toggleShapes(ui.shapes.hidden));
ui.shapes.append(...D.KIND_NAMES.slice(0, KIND.TEXT).map((name, kind) => {
  const button = document.createElement('button');
  button.textContent = name;
  click(button, () => {
    toggleShapes(false);
    addPart(kind);
  });
  return button;
}));

click(ui.toFront, () => shiftLayer(1));
click(ui.toBack, () => shiftLayer(-1));
click(ui.turnPart, () => editPart(D.turnPart));
click(ui.copyPart, duplicatePart);
click(ui.deletePart, removePart);

const onSlide = (name, change) => on(ui[name], 'input', () => editPart((p) => change(Number(ui[name].value), p), name));
on(ui.text, 'input', () => editPart(() => ({ text: ui.text.value }), 'tekst'));
onSlide('textSize', (textSize) => ({ textSize }));
onSlide('strokeWidth', (strokeWidth) => ({ strokeWidth }));
onSlide('partWidth', (w, p) => ({ box: D.withSize(p.box, w, p.box.h) }));
onSlide('partHeight', (h, p) => ({ box: D.withSize(p.box, p.box.w, h) }));
for (const name of ['textColor', 'font', 'horizontal', 'vertical']) {
  choices[name].onChoice((i) => editPart(() => ({ [name]: i })));
}
on(ui.bold, 'change', () => editPart(() => ({ bold: ui.bold.checked })));
// De eerste knop is Geen; een vorm zonder vulling en rand zou onzichtbaar zijn.
for (const [name, other] of [['fill', 'stroke'], ['stroke', 'fill']]) {
  choices[name].onChoice((i) => editPart((p) => ({
    [name]: i - 1,
    [other]: i - 1 === NONE && p[other] === NONE ? 0 : p[other],
  })));
}

click(ui.choosePhoto, () => ui.photoFile.click());
on(ui.photoFile, 'change', () => {
  const [file] = ui.photoFile.files;
  ui.photoFile.value = '';
  if (file) setPhoto(file);
});
click(ui.removePhoto, () => {
  remember();
  photo = null;
  show();
});
on(ui.zoom, 'input', () => movePhoto(0, 0, Math.exp(ui.zoom.value) / design.zoom, 'zoom'));
on(ui.dither, 'change', () => edit({ dither: ui.dither.checked }));
on(ui.photoRed, 'change', () => edit({ photoRed: ui.photoRed.checked }));

on(ui.preview, 'keydown', (event) => {
  const step = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[event.key];
  if (!selectedPart() || (!step && event.key !== 'Delete')) return;
  event.preventDefault();
  if (!step) removePart();
  else {
    editPart(({ box }) => ({
      box: D.keepVisible({ ...box, x: box.x + step[0], y: box.y + step[1] }, D.widthOf(design), D.heightOf(design)),
    }), 'toets');
  }
});
on(document, 'keydown', (event) => {
  const typing = event.target.matches?.('textarea, input[type="text"]');
  if ((event.ctrlKey || event.metaKey) && event.key === 'z' && !typing && !ui.editor.hidden) {
    event.preventDefault();
    undo();
  }
});

// ---------- Tag en lampje ----------

const ledColor = () => ({ red: ui.ledRed.checked, green: ui.ledGreen.checked, blue: ui.ledBlue.checked });

/** Maakt het beeld per formaat, en maar één keer; een latere wijziging verandert Opnieuw dus niet. */
function imagesOf(source, picture) {
  const ready = {};
  return (format) => (ready[format] ??= encode(format, source, picture));
}

const openMenus = new Set();

function tagItem({ code, name, selected }, busy) {
  const label = name || code;
  const item = document.createElement('li');
  const row = document.createElement('div');
  row.className = 'row';
  const choice = document.createElement('label');
  choice.className = 'check grow';
  const box = document.createElement('input');
  box.type = 'checkbox';
  box.id = `tag-${code}`;
  box.checked = selected;
  box.disabled = busy;
  on(box, 'change', () => tag.selectTag(code, box.checked));
  const text = document.createElement('span');
  const title = document.createElement('b');
  title.textContent = label;
  const detail = document.createElement('small');
  const progress = tag.progress.get(code);
  detail.textContent = [name && code, tagFormat({ code }) === 'groot' && D.FORMATS.groot.label, progress?.text].filter(Boolean).join(' · ');
  detail.classList.toggle('error', progress?.kind === 'failed');
  text.append(title, detail);
  choice.append(box, text);

  const menu = document.createElement('div');
  menu.className = 'menu';
  menu.hidden = busy || !openMenus.has(code);
  const more = document.createElement('button');
  more.className = 'icon';
  more.id = `menu-${code}`;
  more.textContent = '⋮';
  more.disabled = busy;
  more.setAttribute('aria-label', `Opties voor ${label}`);
  more.setAttribute('aria-expanded', !menu.hidden);
  click(more, () => {
    if (!openMenus.delete(code)) openMenus.add(code);
    showTag();
  });
  const rename = document.createElement('button');
  rename.textContent = 'Naam wijzigen';
  click(rename, async () => {
    const answer = await ask({ title: 'Naam wijzigen', name: label, ok: 'Opslaan' });
    if (answer.choice !== 'ok') return;
    openMenus.delete(code);
    tag.renameTag(code, answer.name);
  });
  const remove = document.createElement('button');
  remove.textContent = 'Uit de lijst halen';
  click(remove, async () => {
    const answer = await ask({
      title: 'Tag uit de lijst halen?',
      text: `"${label}" verdwijnt uit de lijst. Het beeld op de tag blijft staan. Je kunt hem later opnieuw koppelen.`,
      ok: 'Uit de lijst halen',
    });
    if (answer.choice !== 'ok') return;
    openMenus.delete(code);
    tag.removeTag(code);
  });
  menu.append(rename, remove);
  row.append(choice, more);
  item.append(row, menu);
  return item;
}

function showTagHelp() {
  const fits = tag.selected().every((t) => tagFormat(t) === D.formatOf(design));
  if (!tag.tags.length) ui.tagText.textContent = 'Nog geen tag gekoppeld';
  else {
    ui.tagText.textContent = `Alle aangevinkte tags krijgen hetzelfde ontwerp.${fits ? '' : ' Op een tag met een ander formaat wordt het passend gemaakt, met witte randen.'}`;
  }
}

function showTag() {
  const { kind, text, percent } = tag.state;
  const busy = kind === 'busy' || kind === 'pick';
  const chosen = tag.selected().length;
  const ready = chosen > 0 && !busy;
  const tooMany = chosen > tag.MAX_PARALLEL;
  const color = ledColor();
  const focused = ui.tagList.contains(document.activeElement) && document.activeElement.id;
  ui.tagList.replaceChildren(...tag.tags.map((t) => tagItem(t, busy)));
  if (focused) document.getElementById(focused)?.focus();
  showTagHelp();
  ui.scan.textContent = tag.tags.length ? 'Tag toevoegen' : 'Tag zoeken';
  ui.scan.disabled = busy;
  ui.send.disabled = !ready;
  ui.send.textContent = chosen > 1 ? `Versturen naar ${chosen} tags` : 'Versturen';
  // Een brandend lampje moet altijd uit kunnen, ook als de vinkjes zijn weggehaald.
  ui.ledStop.disabled = !ready && kind !== 'lit';
  // Rood doet niets op de grote tag.
  const formats = tag.selected().map(tagFormat);
  const visible = color.green || color.blue || (color.red && formats.includes('klein'));
  ui.ledStart.disabled = !ready || tooMany || !visible;
  ui.ledLarge.hidden = !formats.includes('groot');
  ui.ledWarning.hidden = !tooMany;
  ui.ledWarning.textContent = `Het lampje werkt bij maximaal ${tag.MAX_PARALLEL} tags tegelijk. Vink er minder aan.`;
  ui.ledSwatch.style.background = `rgb(${color.red * 255} ${color.green * 255} ${color.blue * 255})`;

  ui.status.hidden = kind === 'idle';
  ui.status.classList.toggle('failed', kind === 'failed');
  if (ui.statusText.textContent !== text) ui.statusText.textContent = text;
  ui.retry.hidden = kind !== 'failed';
  ui.pick.hidden = kind !== 'pick';
  ui.progress.hidden = kind !== 'busy';
  if (percent === null || percent === undefined) ui.progress.removeAttribute('value');
  else ui.progress.value = percent;
}

click(ui.scan, tag.pair);
click(ui.pick, tag.pickNext);
click(ui.send, () => tag.sendImage(imagesOf(design, photo)));
click(ui.retry, tag.retry);
choices.ledMode.choose(0);
choices.ledMode.onChoice((i) => choices.ledMode.choose(i));
for (const input of [ui.ledRed, ui.ledGreen, ui.ledBlue]) on(input, 'change', showTag);
click(ui.ledStart, () => tag.startLed(ledColor(), choices.ledMode.value === 1));
click(ui.ledStop, tag.stopLed);

// ---------- Vensters ----------

let toastTimer;
function toast(text) {
  ui.toast.textContent = text;
  ui.toast.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { ui.toast.hidden = true; }, 4000);
}

/** Vraagt iets en geeft { choice: 'ok' | 'other' | 'cancel', name } terug. */
function ask({ title, text = '', ok, other = '', name }) {
  const withName = name !== undefined;
  ui.askTitle.textContent = title;
  ui.askText.textContent = text;
  ui.askField.hidden = !withName;
  ui.askName.required = withName;
  ui.askName.value = name ?? '';
  ui.askOk.textContent = ok;
  ui.askOther.textContent = other;
  ui.askOther.hidden = !other;
  ui.ask.returnValue = 'cancel';
  ui.ask.showModal();
  if (withName) ui.askName.select();
  return new Promise((resolve) => {
    ui.ask.onclose = () => resolve({ choice: ui.ask.returnValue, name: ui.askName.value.trim() });
  });
}
on(ui.askName, 'input', () => ui.askName.setCustomValidity(ui.askName.value.trim() ? '' : 'Vul een naam in'));
// Enter in het naamveld hoort bij de rode knop, niet bij de eerste knop van het venster.
on(ui.askName, 'keydown', (event) => {
  if (event.key !== 'Enter') return;
  event.preventDefault();
  ui.askOk.click();
});

click(ui.openHelp, () => ui.help.showModal());
click(ui.introHelp, () => ui.help.showModal());
ui.intro.hidden = localStorage.getItem('intro') === 'gezien';
click(ui.closeIntro, () => {
  localStorage.setItem('intro', 'gezien');
  ui.intro.hidden = true;
});

// ---------- Opslaan en openen ----------

click(ui.save, async () => {
  const known = Boolean(design.id);
  const { choice, name } = await ask({
    title: 'Ontwerp opslaan', name: design.name, ok: known ? 'Bijwerken' : 'Opslaan', other: known ? 'Als nieuw' : '',
  });
  if (choice === 'cancel') return;
  const started = project;
  const picture = photo;
  const copy = { ...design, name, id: choice === 'other' ? null : design.id };
  try {
    const stored = await store.save(copy, await photoBlob());
    if (started === project) {
      design = { ...design, id: stored.id, name };
      saved = { design: JSON.stringify(stored), photo: picture };
      show();
    }
    toast('Ontwerp opgeslagen');
    if (!ui.designs.hidden) showDesigns(); // de lijst kan intussen al geopend zijn
  } catch (e) {
    console.error(e);
    toast('Opslaan is niet gelukt.');
  }
});

/** Begint met een leeg ontwerp. Tags en opgeslagen ontwerpen blijven zoals ze zijn. */
click(ui.newProject, async () => {
  const lose = 'Als je een nieuw project begint, raak je de wijzigingen in je huidige ontwerp kwijt. Sla het eerst op als je het wilt bewaren. ';
  const { choice } = await ask({
    title: 'Nieuw project',
    text: `${isUnsaved() ? lose : ''}Voor welke tag maak je het? Klein is 2,13 inch, groot is 4,2 inch. Je kunt later nog wisselen.`,
    ok: 'Groot',
    other: 'Klein',
  });
  if (choice === 'cancel') return;
  project += 1;
  design = D.newDesign(choice === 'ok' ? 'groot' : 'klein');
  photo = null;
  saved = { design: JSON.stringify(design), photo };
  history = [];
  lastGroup = null;
  selectedId = null;
  show();
});

async function openDesign(id) {
  if (isUnsaved()) {
    const { choice } = await ask({
      title: 'Wijzigingen niet opgeslagen',
      text: 'Als je dit ontwerp opent, raak je de wijzigingen in je huidige ontwerp kwijt.',
      ok: 'Openen',
    });
    if (choice !== 'ok') return;
  }
  try {
    const entry = await store.load(id);
    photo = entry.photo && await readPhoto(entry.photo);
    design = entry.design;
    project += 1;
    saved = { design: JSON.stringify(design), photo };
    history = [];
    lastGroup = null;
    selectedId = null;
    window.history.back();
  } catch (e) {
    console.error(e);
    toast('Dit ontwerp kan niet worden geopend.');
  }
}

/** Hernoemen en verwijderen gebeurt in de lijst; neem dat over in het open ontwerp. */
function syncOpenDesign(id, change) {
  if (design.id !== id) return;
  design = { ...design, ...change };
  saved = change.id === null
    ? { design: JSON.stringify(D.newDesign()), photo: null }
    : { ...saved, design: JSON.stringify({ ...JSON.parse(saved.design), ...change }) };
}

async function showDesigns() {
  let entries = [];
  try {
    entries = await store.list();
  } catch (e) {
    console.error(e);
    toast('De ontwerpen kunnen niet worden geopend.');
  }
  ui.noDesigns.hidden = entries.length > 0;
  ui.designList.replaceChildren(...await Promise.all(entries.map(designItem)));
}

async function designItem({ id, design: stored, photo: blob }) {
  const picture = blob && await readPhoto(blob).catch(() => null);
  const item = document.createElement('li');
  const row = document.createElement('div');
  row.className = 'row';
  const open = document.createElement('button');
  open.className = 'open grow';
  const name = document.createElement('span');
  name.textContent = stored.name;
  open.append(toCanvas(render(stored, picture)), name);
  click(open, () => openDesign(id));

  const menu = document.createElement('div');
  menu.className = 'menu';
  menu.hidden = true;
  const more = document.createElement('button');
  more.className = 'icon';
  more.textContent = '⋮';
  more.setAttribute('aria-label', `Opties voor ${stored.name}`);
  more.setAttribute('aria-expanded', 'false');
  click(more, () => {
    menu.hidden = !menu.hidden;
    more.setAttribute('aria-expanded', !menu.hidden);
  });

  /** Voert een wijziging uit en toont daarna de nieuwe lijst. */
  const change = async (work) => {
    try {
      await work();
    } catch (e) {
      console.error(e);
      toast('Dat is niet gelukt.');
    }
    showDesigns();
  };
  const action = (text, work) => {
    const button = document.createElement('button');
    button.textContent = text;
    click(button, work);
    return button;
  };
  menu.append(
    action('Direct versturen', () => {
      if (tag.selected().length) tag.sendImage(imagesOf(stored, picture));
      else toast('Koppel een tag op het hoofdscherm en vink hem aan.');
    }),
    action('Naam wijzigen', async () => {
      const answer = await ask({ title: 'Naam wijzigen', name: stored.name, ok: 'Opslaan' });
      if (answer.choice !== 'ok') return;
      change(async () => {
        await store.rename(id, answer.name);
        syncOpenDesign(id, { name: answer.name });
      });
    }),
    action('Dupliceren', () => change(() => store.duplicate(id))),
    action('Verwijderen', async () => {
      const answer = await ask({
        title: 'Ontwerp verwijderen?', text: `"${stored.name}" wordt definitief verwijderd.`, ok: 'Verwijderen',
      });
      if (answer.choice !== 'ok') return;
      change(async () => {
        await store.remove(id);
        syncOpenDesign(id, { id: null, name: '' });
      });
    }),
  );
  row.append(open, more);
  item.append(row, menu);
  return item;
}

// Het scherm Ontwerpen staat in de geschiedenis, zodat de terugknop van de telefoon werkt.
function showScreen() {
  const list = Boolean(window.history.state?.designs);
  ui.editor.hidden = list;
  ui.designs.hidden = !list;
  ui.actions.hidden = list;
  ui.back.hidden = !list;
  ui.openDesigns.hidden = list;
  ui.title.textContent = list ? 'Ontwerpen' : 'ESL Schrijver';
  show();
  if (list) showDesigns();
}
click(ui.openDesigns, () => {
  window.history.pushState({ designs: true }, '');
  showScreen();
});
click(ui.back, () => window.history.back());
on(window, 'popstate', showScreen);

on(window, 'beforeunload', (event) => {
  if (isUnsaved() || tag.state.kind === 'lit') event.preventDefault();
});

// ---------- Start ----------

if (!tag.isSupported()) {
  const apple = /iPhone|iPad/.test(navigator.userAgent) || (/Mac/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
  ui.noBluetooth.hidden = false;
  ui.noBluetoothText.textContent = apple
    ? 'Op een iPhone of iPad kunnen Safari en Chrome niet met de tag praten. Gebruik een Android-telefoon of een computer met Chrome of Edge. Ontwerpen maken kan hier wel.'
    : 'Open deze pagina in Chrome of Edge op een Android-telefoon of computer. Ontwerpen maken kan hier wel.';
}
if (window.history.state) window.history.replaceState(null, '');
tag.onState(showTag);
showScreen();
