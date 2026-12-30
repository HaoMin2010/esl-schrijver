// Praat via Web Bluetooth met de tags. Er loopt steeds één opdracht tegelijk, voor een of meer tags.
import * as P from './protocol.js';
import * as L from './large.js?v=1.3';
import { addTag, changeTag, labelOf, parseTags, summarize, tagFormat } from './taglist.js?v=1.3';

/** Zoveel tags krijgen tegelijk een verbinding; de rest wacht op zijn beurt. */
export const MAX_PARALLEL = 3;

const CHANNEL = 0x1337;
const CONNECT_TRIES = 3;
const MAX_ERRORS = 20;
const MAX_DROPS = 3;
const MAX_LOSSES = 8;
const ALL_LEDS = { red: true, green: true, blue: true };
const LEDS_OFF = { red: false, green: false, blue: false };

class TagError extends Error {}
/** Er kwam helemaal geen contact; opnieuw proberen heeft dan zin. */
class UnreachableError extends TagError {}

const LOST = 'De verbinding met de tag is weggevallen.';
const NO_ANSWER = 'De tag geeft geen antwoord.';
const NO_CONNECTION = 'Verbinden met de tag is niet gelukt. Houd de tag dichtbij, haal de batterijen er 10 seconden uit en probeer het opnieuw.';
const LED_LOST = 'De verbinding is weg en het lampje kan nog aan staan. Kom dichter bij de tag en tik op Stoppen of Opnieuw.';
const UPLOAD_FAILED = 'Het versturen is misgegaan.';

const isLarge = (tag) => tagFormat(tag) === 'groot';
const sleep = (ms) => new Promise((resolve) => { setTimeout(resolve, ms); });

function withTimeout(promise, ms, error) {
  let timer;
  const limit = new Promise((_, reject) => { timer = setTimeout(() => reject(error), ms); });
  return Promise.race([promise, limit]).finally(() => clearTimeout(timer));
}

// ---------- Gekoppelde tags ----------

const devices = new Map(); // per uitgezonden naam, alleen bekend zolang de pagina open is
export let tags = parseTags(localStorage.getItem('tags'), localStorage.getItem('tag'));
export const selected = () => tags.filter((t) => t.selected);

function saveTags(next) {
  tags = next;
  localStorage.setItem('tags', JSON.stringify(tags));
  listener();
}
export const selectTag = (code, on) => saveTags(changeTag(tags, code, { selected: on }));
export const renameTag = (code, name) => saveTags(changeTag(tags, code, { name: name === code ? '' : name }));
export const removeTag = (code) => saveTags(tags.filter((t) => t.code !== code));

// ---------- Toestand ----------

let running = null;
let last = null; // de laatste opdracht, voor Opnieuw
let targets = [];
let allDone = () => '';
let stopLight = null;
let picked = null;
let listener = () => {};
const maybeLit = new Set(); // lampjes die hier zijn aangezet en nog niet zeker uit zijn

export const isSupported = () => Boolean(navigator.bluetooth?.requestDevice);
export let progress = new Map(); // per uitgezonden naam: { kind, text, percent }
export let state = { kind: 'idle', text: '' };

export function onState(callback) {
  listener = callback;
  callback();
}

function setState(kind, text = '', percent = null) {
  state = { kind, text, percent };
  listener();
}

function report(tag, kind, text, percent = null) {
  progress.set(tag.code, { kind, text, percent });
  state = summarize(targets, progress, allDone);
  listener();
}

function errorText(e) {
  if (e instanceof TagError) return e.message;
  console.error(e);
  return 'Er ging iets mis. Probeer het opnieuw.';
}

/** Een taak heeft find() voor de tags, work(tag, device) en allDone(aantal). */
async function start(task) {
  if (running && state.kind !== 'lit') return;
  last = task;
  const previous = running;
  if (previous) {
    // Brandende lampjes gaan eerst netjes uit.
    stopLight?.();
    setState('busy', 'Lampje instellen…');
  }
  const job = (async () => {
    await previous;
    try {
      await runTask(task);
    } catch (e) {
      targets = [];
      setState('failed', errorText(e));
    }
    if (running === job) running = null;
  })();
  running = job;
}

async function runTask(task) {
  progress = new Map();
  targets = [];
  const found = await task.find();
  if (!found.length) {
    if (!task.nothing) throw new TagError('Koppel een tag op het hoofdscherm en vink hem aan.');
    setState('done', task.nothing);
    return;
  }
  allDone = task.allDone;
  for (const tag of found) progress.set(tag.code, { kind: 'busy', text: 'Wacht op zijn beurt…' });
  targets = found;
  await chooseMissing();

  const queue = targets.filter((t) => progress.get(t.code).kind !== 'failed');
  const worker = async () => {
    for (let tag = queue.shift(); tag; tag = queue.shift()) {
      try {
        report(tag, 'done', await task.work(tag, devices.get(tag.code)));
      } catch (e) {
        report(tag, 'failed', errorText(e));
      }
    }
  };
  await Promise.all(Array.from({ length: MAX_PARALLEL }, worker));
}

/** Herhaalt de laatste opdracht, alleen voor de tags waarbij het misging. */
export function retry() {
  const failed = targets.filter((t) => progress.get(t.code)?.kind === 'failed');
  if (last) start(failed.length ? { ...last, find: () => failed } : last);
}

// ---------- Opdrachten ----------

/** Koppelt een tag: controleert het schermformaat en onthoudt hem daarna. */
export const pair = () => start({
  async find() {
    const device = await choose({ namePrefix: 'ATC_' }, { namePrefix: L.NAME_PREFIX });
    devices.set(device.name, device);
    return [tags.find((t) => t.code === device.name) ?? { code: device.name, name: '' }];
  },
  allDone: (n) => `${n} tags zijn gekoppeld`,
  async work(tag, device) {
    await withSession(tag, device, async (session) => {
      if (isLarge(tag)) {
        if (!(await session.readModel()).startsWith(L.MODEL)) {
          throw new TagError('Deze TLSR-tag heeft een ander scherm. ESL Schrijver werkt met de grote tag van 400×300 (TLSR-420RN).');
        }
        return;
      }
      const size = P.parseDisplaySize(await ask(session, P.CMD_READ_CONFIG, P.MSG.CONFIG));
      if (!size) throw new TagError(NO_ANSWER);
      if (size.width !== P.WIDTH || size.height !== P.HEIGHT) {
        throw new TagError(`Deze tag heeft ${size.width}×${size.height} pixels. ESL Schrijver werkt met kleine tags van 128×250 en grote van 400×300.`);
      }
    });
    saveTags(addTag(tags, tag.code));
    return `${labelOf(tag)} is gekoppeld`;
  },
});

/** Stuurt hetzelfde ontwerp naar alle aangevinkte tags; images(formaat) maakt het beeld. */
export const sendImage = (images) => start({
  find: selected,
  allDone: (n) => `Verstuurd naar ${n} tags. De schermen verversen nu, dat duurt ongeveer 20 seconden.`,
  work(tag, device) {
    const image = images(tagFormat(tag));
    return withSession(tag, device, (session) => (isLarge(tag) ? uploadLarge : upload)(tag, session, image));
  },
});

/** Bedient de lampjes en houdt de verbindingen open totdat iets anders wordt gestart. */
export function startLed(color, steady) {
  let stop;
  return start({
    find() {
      stop = { requested: false };
      stop.promise = new Promise((resolve) => {
        stopLight = () => { stop.requested = true; resolve(); };
      });
      return selected().slice(0, MAX_PARALLEL);
    },
    allDone: () => 'Lampjes uit',
    async work(tag, device) {
      let drops = 0;
      while (!stop.requested) {
        let litSince = 0;
        try {
          await withSession(tag, device, (session) =>
            keepLit(tag, session, color, steady, stop, () => { litSince = Date.now(); }), stop);
        } catch (e) {
          if (stop.requested) break;
          if (!(e instanceof TagError)) throw e;
          // Viel de verbinding weg terwijl het lampje aan was, ga dan vanzelf verder.
          if (!litSince) throw drops ? new TagError(LED_LOST) : e;
          if (Date.now() - litSince > 30_000) drops = 0;
          if (++drops > MAX_DROPS) throw new TagError(LED_LOST);
        }
      }
      return 'Lampje uit';
    },
  });
}

export function stopLed() {
  const lit = state.kind === 'lit';
  return start({
    // Lampjes die via deze verbindingen brandden, zijn bij het stoppen al uitgezet.
    find: () => tags.filter((t) => maybeLit.has(t.code) || (!lit && t.selected)),
    nothing: lit && 'Lampje uit',
    allDone: () => 'Lampjes uit',
    async work(tag, device) {
      await withSession(tag, device, async (session) => {
        report(tag, 'busy', 'Lampje instellen…');
        await light(session, isLarge(tag) ? null : await readLedPins(session), LEDS_OFF);
      });
      maybeLit.delete(tag.code);
      return 'Lampje uit';
    },
  });
}

// ---------- Tags kiezen en verbinden ----------

/** Opent het keuzevenster van de browser. Dat mag alleen vlak na een tik of klik. */
async function choose(...filters) {
  if (!isSupported()) throw new TagError('Deze browser kan niet met Bluetooth-tags praten. Open deze pagina in Chrome of Edge.');
  if (await navigator.bluetooth.getAvailability?.() === false) {
    throw new TagError('Bluetooth staat uit of ontbreekt. Zet Bluetooth aan en probeer het opnieuw.');
  }
  setState('busy', 'Kies je tag in het venster van de browser…');
  try {
    return await navigator.bluetooth.requestDevice({ filters, optionalServices: [CHANNEL, L.SERVICE, L.INFO_SERVICE] });
  } catch (e) {
    if (e.name === 'NotFoundError') {
      throw new TagError('Geen tag gekozen. Stond hij niet in de lijst? Houd hem dichtbij en controleer de batterijen.');
    }
    if (e.name === 'SecurityError' || e.name === 'NotAllowedError') {
      throw new TagError('De browser heeft geen toestemming voor Bluetooth.');
    }
    throw e;
  }
}

/**
 * Na het herladen van de pagina moet de browser elke tag nog een keer laten kiezen.
 * Voor elk keuzevenster is een nieuwe tik nodig, vandaar de knop Kiezen bij de tweede en volgende.
 */
async function chooseMissing() {
  const missing = targets.filter((t) => !devices.has(t.code));
  for (const [i, tag] of missing.entries()) {
    if (i) {
      await new Promise((resolve) => {
        picked = resolve;
        setState('pick', `Kies nu ook ${labelOf(tag)} (${i + 1} van ${missing.length}).`);
      });
    }
    try {
      devices.set(tag.code, await choose({ name: tag.code }));
    } catch (e) {
      progress.set(tag.code, { kind: 'failed', text: errorText(e) });
    }
  }
  if (missing.length) state = summarize(targets, progress, allDone);
  listener();
}
export const pickNext = () => picked?.();

let turn = Promise.resolve();
/** Verbinden gaat één voor één; daarna lopen de verbindingen naast elkaar. */
function inTurn(work) {
  const result = turn.then(work);
  turn = result.catch(() => {});
  return result;
}

async function withSession(tag, target, work, stop = null) {
  for (let attempt = 1; ; attempt++) {
    report(tag, 'busy', 'Verbinden…');
    let session = null;
    try {
      session = await inTurn(() => {
        if (stop?.requested) throw new TagError(LOST);
        return isLarge(tag) ? openLarge(target) : openSession(target);
      });
      return await work(session);
    } catch (e) {
      if (!(e instanceof UnreachableError) || attempt === CONNECT_TRIES) throw e;
    } finally {
      target.gatt.disconnect();
      session?.close();
      await sleep(300);
    }
    // De tag zendt maar eens per 2 seconden uit.
    await sleep(1500);
  }
}
/** De grote tag wordt gelezen in plaats van dat hij zelf berichten stuurt. */
async function openLarge(target) {
  const step = (promise, ms) => withTimeout(promise, ms, new Error('timeout'));
  let lost = false;
  const onLost = () => { lost = true; };
  const close = () => target.removeEventListener('gattserverdisconnected', onLost);
  let server;
  let command;
  let data;
  try {
    server = await step(target.gatt.connect(), 20_000);
    target.addEventListener('gattserverdisconnected', onLost);
    const service = await step(server.getPrimaryService(L.SERVICE), 15_000);
    command = await step(service.getCharacteristic(L.COMMAND), 10_000);
    data = await step(service.getCharacteristic(L.DATA), 10_000);
  } catch (e) {
    close();
    if (e.name === 'NotFoundError') {
      throw new TagError('Deze tag heeft geen ondersteunde firmware. Kijk bij Hulp wat je nodig hebt.');
    }
    console.warn('Verbinden mislukt', e);
    throw new UnreachableError(NO_CONNECTION);
  }
  await sleep(500);

  async function run(work, ms = 10_000) {
    if (lost) throw new TagError(LOST);
    try {
      return await withTimeout(work(), ms, new TagError(NO_ANSWER));
    } catch (e) {
      if (e instanceof TagError) throw e;
      console.warn('Opdracht mislukt', e);
      throw new TagError(LOST);
    }
  }
  const read = async (channel) => {
    const value = await run(() => channel.readValue());
    return new Uint8Array(value.buffer.slice(value.byteOffset, value.byteOffset + value.byteLength));
  };
  return {
    close,
    /** Wacht tot de tag de opdracht heeft uitgevoerd. */
    command: (bytes) => run(() => command.writeValueWithResponse(bytes)),
    block: (bytes, confirmed) =>
      run(() => (confirmed ? data.writeValueWithResponse(bytes) : data.writeValueWithoutResponse(bytes))),
    status: () => read(command),
    received: () => read(data),
    readModel: () => run(async () => {
      const service = await server.getPrimaryService(L.INFO_SERVICE);
      return new TextDecoder().decode(await (await service.getCharacteristic(L.INFO_MODEL)).readValue());
    }),
  };
}

async function openSession(target) {
  const queue = [];
  let lost = false;
  let wake = () => {};
  const onLost = () => { lost = true; wake(); };
  const close = () => target.removeEventListener('gattserverdisconnected', onLost);

  let channel;
  try {
    const server = await withTimeout(target.gatt.connect(), 20_000, new Error('timeout'));
    target.addEventListener('gattserverdisconnected', onLost);
    const service = await withTimeout(server.getPrimaryService(CHANNEL), 15_000, new Error('timeout'));
    channel = await withTimeout(service.getCharacteristic(CHANNEL), 10_000, new Error('timeout'));
    channel.addEventListener('characteristicvaluechanged', ({ target: { value } }) => {
      queue.push(new Uint8Array(value.buffer.slice(value.byteOffset, value.byteOffset + value.byteLength)));
      wake();
    });
    await withTimeout(channel.startNotifications(), 10_000, new Error('timeout'));
  } catch (e) {
    close();
    if (e.name === 'NotFoundError') {
      throw new TagError('Deze tag heeft geen ondersteunde firmware. Kijk bij Hulp wat je nodig hebt.');
    }
    console.warn('Verbinden mislukt', e);
    throw new UnreachableError(NO_CONNECTION);
  }
  // De tag is niet meteen klaar voor opdrachten.
  await sleep(500);

  return {
    close,
    async write(data) {
      if (lost) throw new TagError(LOST);
      try {
        await withTimeout(channel.writeValueWithoutResponse(data), 5_000, new TagError(NO_ANSWER));
      } catch (e) {
        if (e instanceof TagError) throw e;
        console.warn('Schrijven mislukt', e);
        throw new TagError(LOST);
      }
    },
    /** Eerstvolgende bericht van de tag, of null als het te lang duurt. */
    async receive(ms) {
      if (!queue.length && !lost) {
        await new Promise((resolve) => {
          const timer = setTimeout(resolve, ms);
          wake = () => { clearTimeout(timer); resolve(); };
        });
      }
      if (queue.length) return queue.shift();
      if (lost) throw new TagError(LOST);
      return null;
    },
  };
}

/** Stelt een vraag en herhaalt die als het antwoord uitblijft. */
async function ask(session, question, answerType) {
  for (let i = 0; i < 3; i++) {
    await session.write(question);
    let message;
    while ((message = await session.receive(4_000))) {
      if (P.messageType(message) === answerType) return message;
    }
  }
  throw new TagError(NO_ANSWER);
}

// ---------- Beeld versturen ----------

async function upload(tag, session, image) {
  const sending = (percent) => report(tag, 'busy', `Versturen… ${percent}%`, percent);
  sending(0);
  await session.write(P.announceImage(image));
  let block = -1;
  let part = 0;
  let errors = 0;
  let packets = [];
  for (;;) {
    const message = await session.receive(20_000);
    if (!message) throw new TagError(NO_ANSWER);
    switch (P.messageType(message)) {
      case P.MSG.BLOCK_REQUEST:
        block = P.requestedBlock(message);
        packets = P.blockPackets(image, block);
        part = 0;
        if (!packets.length || ++errors > MAX_ERRORS) throw new TagError(UPLOAD_FAILED);
        await session.write(P.CMD_BLOCK_ACCEPTED);
        await sleep(50);
        await session.write(packets[0]);
        break;
      case P.MSG.PART_OK:
        part++;
        sending(Math.min(100, Math.floor(((block * P.BLOCK_SIZE + part * P.PART_SIZE) * 100) / image.length)));
        if (part < packets.length) await session.write(packets[part]);
        break;
      case P.MSG.PART_ERROR:
        if (++errors > MAX_ERRORS || !packets[part]) throw new TagError(UPLOAD_FAILED);
        await sleep(100);
        await session.write(packets[part]);
        break;
      case P.MSG.UPLOAD_DONE:
        await finish(session);
        return 'Verstuurd. Het scherm ververst nu, dat duurt ongeveer 17 seconden.';
      case P.MSG.ALREADY_PRESENT:
        await finish(session);
        return 'Dit ontwerp staat al op de tag.';
      default:
    }
  }
}

async function finish(session) {
  try {
    await session.write(P.CMD_FINISHED);
    await sleep(500);
  } catch {
    // Het beeld is al ontvangen; een verbroken verbinding is hier geen fout meer.
  }
}

// ---------- Grote tag ----------

async function uploadLarge(tag, session, image) {
  const sending = (percent) => report(tag, 'busy', `Versturen… ${percent}%`, percent);
  await waitUntilIdle(tag, session);
  sending(0);
  // De tag wist eerst de oude inhoud van deze plek.
  await session.command(L.prepare(L.SLOT));
  await sleep(1600);
  if ((await received(session)).bytes) throw new TagError(UPLOAD_FAILED);
  const total = L.blockCount(image);
  let next = 0;
  let errors = 0;
  while (next < total) {
    const end = Math.min(next + L.BLOCKS_PER_CHECK, total);
    // Raakt er veel kwijt, dan moet de tag elk blok bevestigen.
    const confirmed = errors >= 2;
    for (let block = next; block < end; block++) {
      await session.block(L.packet(image, block), confirmed);
      if (!confirmed) await sleep(5);
    }
    const answer = await received(session);
    next = Math.min(Math.floor(answer.bytes / L.BLOCK_SIZE), end);
    if (next === end && !answer.error) errors = 0;
    else if (++errors > MAX_LOSSES) throw new TagError(UPLOAD_FAILED);
    else await sleep(100);
    sending(Math.floor((next * 100) / total));
  }
  await session.command(L.commit(image));
  await waitForRefresh(session);
  return 'Verstuurd. Het scherm ververst nu, dat duurt ongeveer 20 seconden.';
}

async function received(session) {
  const answer = L.parseReceived(await session.received());
  if (!answer) throw new TagError(UPLOAD_FAILED);
  return answer;
}

/** Tijdens het verversen kan de tag geen nieuw beeld tonen. */
async function waitUntilIdle(tag, session) {
  for (let i = 0; i < 45; i++) {
    if (!L.isRefreshing(await session.status())) return;
    report(tag, 'busy', 'Het scherm ververst nog. Even wachten…');
    await sleep(1000);
  }
  throw new TagError(NO_ANSWER);
}

/** Zonder verbinding begint de tag niet meer met verversen; wacht dus tot hij begonnen is. */
async function waitForRefresh(session) {
  for (let i = 0; i < 20; i++) {
    await sleep(500);
    if (L.isRefreshing(await session.status())) {
      await sleep(1500);
      return;
    }
  }
  throw new TagError('Het beeld is verstuurd, maar het scherm begint niet met verversen. Probeer het opnieuw.');
}

// ---------- Lampje ----------

async function readLedPins(session) {
  const config = await ask(session, P.CMD_READ_CONFIG, P.MSG.CONFIG);
  const pins = P.parseLedPins(await ask(session, P.CMD_READ_PINS, P.MSG.DEBUG), config);
  if (!pins) throw new TagError('Deze tag meldt geen lampje.');
  return pins;
}

async function keepLit(tag, session, color, steady, stop, onLit) {
  report(tag, 'busy', 'Lampje instellen…');
  const pins = isLarge(tag) ? null : await readLedPins(session);
  for (const pin of pins ? [pins.red, pins.green, pins.blue] : []) await command(session, [P.configurePin(pin)]);
  const pause = (ms) => Promise.race([sleep(ms), stop.promise]);
  maybeLit.add(tag.code);
  try {
    await light(session, pins, color);
    onLit();
    report(tag, 'lit', steady ? 'Lampje brandt' : 'Lampje knippert');
    while (!stop.requested) {
      if (steady) {
        // Herhalen, want de tag kan het lampje ook zelf even gebruiken.
        await pause(3_000);
      } else {
        await pause(250);
        await light(session, pins, LEDS_OFF, color);
        await pause(350);
      }
      if (!stop.requested) await light(session, pins, color, steady ? ALL_LEDS : color);
    }
  } finally {
    // Is de verbinding al weg, dan kan uitzetten niet meer.
    await light(session, pins, LEDS_OFF).then(() => maybeLit.delete(tag.code), () => {});
  }
}

/** Zet de kleuren uit only aan of uit. De grote tag heeft geen pins en krijgt steeds alle kleuren. */
const light = (session, pins, color, only = ALL_LEDS) => (pins
  ? command(session, ['red', 'green', 'blue'].filter((c) => only[c]).map((c) => P.setPin(pins[c], color[c] !== pins.activeLow)))
  : session.command(L.led(color)));

/** Stuurt opdrachten direct na elkaar, zodat gemengde kleuren tegelijk schakelen. */
async function command(session, commands) {
  for (let i = 0; i < 3; i++) {
    for (const data of commands) await session.write(data);
    let answered = 0;
    while (answered < commands.length) {
      const answer = await session.receive(2_000);
      if (!answer) break;
      if (P.messageType(answer) !== P.MSG.DEBUG) continue;
      if (!P.isDebugAnswer(answer, commands[0])) throw new TagError('De tag kon het lampje niet bedienen.');
      answered++;
    }
    if (answered === commands.length) return;
  }
  throw new TagError(NO_ANSWER);
}
