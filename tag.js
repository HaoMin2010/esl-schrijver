// Praat via Web Bluetooth met de tag. Er loopt steeds één opdracht tegelijk.
import * as P from './protocol.js';

const CHANNEL = 0x1337;
const CONNECT_TRIES = 3;
const MAX_ERRORS = 20;
const MAX_DROPS = 3;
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

const sleep = (ms) => new Promise((resolve) => { setTimeout(resolve, ms); });

function withTimeout(promise, ms, error) {
  let timer;
  const limit = new Promise((_, reject) => { timer = setTimeout(() => reject(error), ms); });
  return Promise.race([promise, limit]).finally(() => clearTimeout(timer));
}

// ---------- Toestand ----------

let device = null; // alleen bekend zolang de pagina open is
let running = null;
let lastAction = null;
let stopLight = null;
let listener = () => {};

export const isSupported = () => Boolean(navigator.bluetooth?.requestDevice);
export const tagName = () => localStorage.getItem('tag');

export let state = { kind: 'idle', text: '' };

export function onState(callback) {
  listener = callback;
  callback();
}

function setState(kind, text = '', percent = null) {
  state = { kind, text, percent };
  listener();
}

async function start(action) {
  if (running && state.kind !== 'lit') return;
  lastAction = action;
  const previous = running;
  if (previous) {
    // Een brandend lampje gaat eerst netjes uit.
    stopLight?.();
    setState('busy', 'Lampje instellen…');
  }
  const job = (async () => {
    await previous;
    let result;
    try {
      result = ['done', await action()];
    } catch (e) {
      if (!(e instanceof TagError)) console.error(e);
      result = ['failed', e instanceof TagError ? e.message : 'Er ging iets mis. Probeer het opnieuw.'];
    }
    if (running === job) {
      running = null;
      setState(...result);
    }
  })();
  running = job;
}

export const retry = () => lastAction && start(lastAction);

// ---------- Opdrachten ----------

/** Koppelt een tag: controleert het schermformaat en onthoudt hem daarna. */
export const pair = () => start(async () => {
  const found = await choose({ namePrefix: 'ATC_' });
  await withSession(found, async (session) => {
    const size = P.parseDisplaySize(await ask(session, P.CMD_READ_CONFIG, P.MSG.CONFIG));
    if (!size) throw new TagError(NO_ANSWER);
    if (size.width !== P.WIDTH || size.height !== P.HEIGHT) {
      throw new TagError(`Deze tag heeft ${size.width}×${size.height} pixels. ESL Schrijver werkt alleen met tags van 128×250.`);
    }
  });
  device = found;
  localStorage.setItem('tag', found.name);
  return `${found.name} is gekoppeld`;
});

export const sendImage = (image) => start(async () => withSession(await findTag(), (session) => upload(session, image)));

/** Bedient het lampje en houdt de verbinding open totdat iets anders wordt gestart. */
export const startLed = (color, steady) => start(async () => {
  const stop = { requested: false };
  stop.promise = new Promise((resolve) => {
    stopLight = () => { stop.requested = true; resolve(); };
  });
  let drops = 0;
  while (!stop.requested) {
    let litSince = 0;
    try {
      await withSession(await findTag(), (session) =>
        keepLit(session, color, steady, stop, () => { litSince = Date.now(); }));
    } catch (e) {
      if (!(e instanceof TagError)) throw e;
      // Viel de verbinding weg terwijl het lampje aan was, ga dan vanzelf verder.
      if (!litSince) throw drops ? new TagError(LED_LOST) : e;
      if (Date.now() - litSince > 30_000) drops = 0;
      if (++drops > MAX_DROPS) throw new TagError(LED_LOST);
    }
  }
  return 'Lampje uit';
});

export function stopLed() {
  const lit = state.kind === 'lit';
  return start(async () => {
    // Brandt het lampje via deze verbinding, dan is het bij het stoppen al uitgezet.
    if (!lit) {
      await withSession(await findTag(), async (session) => {
        setState('busy', 'Lampje instellen…');
        await light(session, await readLedPins(session), LEDS_OFF);
      });
    }
    return 'Lampje uit';
  });
}

// ---------- Tag kiezen en verbinden ----------

/** Opent het keuzevenster van de browser. Dat mag alleen vlak na een tik of klik. */
async function choose(filter) {
  if (!isSupported()) throw new TagError('Deze browser kan niet met Bluetooth-tags praten. Open deze pagina in Chrome of Edge.');
  if (await navigator.bluetooth.getAvailability?.() === false) {
    throw new TagError('Bluetooth staat uit of ontbreekt. Zet Bluetooth aan en probeer het opnieuw.');
  }
  setState('busy', 'Kies je tag in het venster van de browser…');
  try {
    return await navigator.bluetooth.requestDevice({ filters: [filter], optionalServices: [CHANNEL] });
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

/** Na het herladen van de pagina moet de browser de tag nog een keer laten kiezen. */
async function findTag() {
  if (!tagName()) throw new TagError('Koppel eerst een tag.');
  device ??= await choose({ name: tagName() });
  return device;
}

async function withSession(target, work) {
  for (let attempt = 1; ; attempt++) {
    setState('busy', 'Verbinden…');
    let session = null;
    try {
      session = await openSession(target);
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

async function upload(session, image) {
  const progress = (percent) => setState('busy', `Versturen… ${percent}%`, percent);
  progress(0);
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
        progress(Math.min(100, Math.floor(((block * P.BLOCK_SIZE + part * P.PART_SIZE) * 100) / image.length)));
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

// ---------- Lampje ----------

async function readLedPins(session) {
  const config = await ask(session, P.CMD_READ_CONFIG, P.MSG.CONFIG);
  const pins = P.parseLedPins(await ask(session, P.CMD_READ_PINS, P.MSG.DEBUG), config);
  if (!pins) throw new TagError('Deze tag meldt geen lampje.');
  return pins;
}

async function keepLit(session, color, steady, stop, onLit) {
  setState('busy', 'Lampje instellen…');
  const pins = await readLedPins(session);
  for (const pin of [pins.red, pins.green, pins.blue]) await command(session, [P.configurePin(pin)]);
  const pause = (ms) => Promise.race([sleep(ms), stop.promise]);
  try {
    await light(session, pins, color);
    onLit();
    setState('lit', steady ? 'Lampje brandt' : 'Lampje knippert');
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
    await light(session, pins, LEDS_OFF).catch(() => {});
  }
}

/** Zet de kleuren uit only aan of uit; de andere pinnen blijven zoals ze zijn. */
const light = (session, pins, color, only = ALL_LEDS) => command(session,
  ['red', 'green', 'blue'].filter((c) => only[c]).map((c) => P.setPin(pins[c], color[c] !== pins.activeLow)));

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
