// Het Bluetooth-protocol van de ATC_BLE_OEPL-firmware. Geen browserfuncties, dus los te testen.

export const WIDTH = 128;
export const HEIGHT = 250;

export const WHITE = 0;
export const BLACK = 1;
export const RED = 2;

export const MSG = {
  CONFIG: 0xcd,
  PART_ERROR: 0xc4,
  PART_OK: 0xc5,
  BLOCK_REQUEST: 0xc6,
  UPLOAD_DONE: 0xc7,
  ALREADY_PRESENT: 0xc8,
  DEBUG: 0xd3,
};

export const BLOCK_SIZE = 4096;
export const PART_SIZE = 230;

export const CMD_READ_CONFIG = Uint8Array.of(0x00, 0x11);
export const CMD_BLOCK_ACCEPTED = Uint8Array.of(0x00, 0x02);
export const CMD_FINISHED = Uint8Array.of(0x00, 0x03);
export const CMD_READ_PINS = Uint8Array.of(0x00, 0x1b, 0x35);

export const messageType = (m) => (m.length < 2 ? -1 : (m[0] << 8) | m[1]);

/** Zet kleuren (rij voor rij) om naar het zwarte vlak, gevolgd door het rode vlak. */
export function encodeImage(pixels) {
  const plane = (WIDTH * HEIGHT) / 8;
  const out = new Uint8Array(plane * 2);
  pixels.forEach((color, i) => {
    const bit = 0x80 >> (i % 8);
    if (color === BLACK) out[i >> 3] |= bit;
    else if (color === RED) out[plane + (i >> 3)] |= bit;
  });
  return out;
}

export function announceImage(image) {
  const crc = crc32(withHeader(image));
  const out = new Uint8Array(19);
  out.set([0x00, 0x64, 0xff]);
  const view = new DataView(out.buffer);
  view.setUint32(3, crc, true);
  view.setUint32(11, image.length, true);
  out[15] = 0x21; // ongecomprimeerd beeld met twee kleuren
  return out;
}

export const requestedBlock = (m) => (m.length > 11 ? m[11] : -1);

export function blockPackets(image, block) {
  const start = block * BLOCK_SIZE;
  if (block < 0 || start >= image.length) return [];
  const data = withHeader(image.subarray(start, start + BLOCK_SIZE));
  const packets = [];
  for (let part = 0; part * PART_SIZE < data.length; part++) {
    const packet = new Uint8Array(5 + PART_SIZE);
    packet[1] = 0x65;
    packet[3] = block;
    packet[4] = part;
    packet.set(data.subarray(part * PART_SIZE, (part + 1) * PART_SIZE), 5);
    packet[2] = sum(packet.subarray(3));
    packets.push(packet);
  }
  return packets;
}

/** Afmetingen zoals de tag ze meldt, of null als het antwoord te kort is. */
export function parseDisplaySize(m) {
  if (m.length < 15) return null;
  const u16 = (at) => m[at] | (m[at + 1] << 8);
  const swapped = m[8] !== 0;
  return swapped ? { width: u16(11), height: u16(13) } : { width: u16(13), height: u16(11) };
}

/** Zoekt de pinnen van het lampje in de pinlijst van de tag, of null als er geen lampje is. */
export function parseLedPins(pins, config) {
  if (!isDebugAnswer(pins, CMD_READ_PINS)) return null;
  const found = {};
  // Vier bytes kop, vijf bytes met gebruikte pinnen, daarna steeds rol en pin.
  for (let i = 9; i <= pins.length - 3; i += 3) found[pins[i]] = pins[i + 1] | (pins[i + 2] << 8);
  const [red, green, blue] = [found[0x20], found[0x21], found[0x22]];
  if (red === undefined || green === undefined || blue === undefined) return null;
  return { red, green, blue, activeLow: ledIsActiveLow(config) };
}

/** De configuratie groeide een paar keer; de lengte zegt waar het lampjesblok staat. */
function ledIsActiveLow(config) {
  const start = { 102: 75, 98: 75, 100: 73, 96: 73, 95: 72, 94: 71 }[config.length];
  return start === undefined || config[start + 6] === 0;
}

export const configurePin = (pin) => Uint8Array.of(0, 0x1b, 0x32, pin, pin >> 8, 0, 1, 0, 0);
export const setPin = (pin, high) => Uint8Array.of(0, 0x1b, 0x31, pin, pin >> 8, high ? 1 : 0);

/** Hoort het antwoord bij deze pinopdracht en is die gelukt? */
export const isDebugAnswer = (answer, command) =>
  answer.length >= 4 && messageType(answer) === MSG.DEBUG && answer[2] === command[2] && answer[3] === 0;

function withHeader(data) {
  const out = new Uint8Array(4 + data.length);
  const total = sum(data);
  out.set([data.length, data.length >> 8, total, total >> 8]);
  out.set(data, 4);
  return out;
}

const sum = (data) => data.reduce((a, b) => a + b, 0);

function crc32(data) {
  let crc = ~0;
  for (const byte of data) {
    crc ^= byte;
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
  }
  return ~crc >>> 0;
}
