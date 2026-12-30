// Het Bluetooth-protocol van de grote tag (tlsr-epaper-dual-stack). Geen browserfuncties, dus los te testen.
import { BLACK, RED } from './protocol.js';

export const WIDTH = 400;
export const HEIGHT = 300;
export const NAME_PREFIX = 'TLSR-';
/** Andere tags met deze firmware hebben een ander scherm of te weinig ruimte. */
export const MODEL = 'TLSR-420RN';
/** De tag bewaart vier beelden; de website gebruikt altijd de eerste plek. */
export const SLOT = 1;

export const SERVICE = 0x1314;
export const COMMAND = 0x1315;
export const DATA = 0x1316;
export const INFO_SERVICE = 0x180a;
export const INFO_MODEL = 0x2a24;

export const BLOCK_SIZE = 16;
/** Na zoveel blokken vraagt de website wat er is aangekomen. */
export const BLOCKS_PER_CHECK = 16;

const LINE = WIDTH / 8;

export const prepare = (slot) => Uint8Array.of(0x14, slot, 0);
/** Bewaart het beeld en laat het meteen zien. */
export const commit = (image) => Uint8Array.of(0x15, 1, image[3]);
/** De rode lamp deelt een draad met het scherm en blijft daarom altijd uit. */
export const led = ({ green, blue }) => Uint8Array.of(0x20, (green ? 2 : 0) | (blue ? 1 : 0));

/** Is het scherm aan het verversen? null als dit geen statusbericht is. */
export const isRefreshing = (m) => (m.length < 9 || m[0] !== 0x83 ? null : m[8] === 1);

/** bytes is wat de tag aaneengesloten heeft ontvangen. */
export const parseReceived = (m) =>
  (m.length < 3 ? null : { bytes: m[0] | (m[1] << 8) | ((m[3] ?? 0) << 16), error: m[2] });

export const blockCount = (image) => Math.ceil(image.length / BLOCK_SIZE);

/** Bloknummer, zestien bytes en een controlegetal. */
export function packet(image, block) {
  const out = new Uint8Array(BLOCK_SIZE + 4).fill(0xff);
  out[0] = block;
  out[1] = block >> 8;
  out.set(image.subarray(block * BLOCK_SIZE, (block + 1) * BLOCK_SIZE), 2);
  const crc = crc16(out.subarray(0, BLOCK_SIZE + 2));
  out[BLOCK_SIZE + 2] = crc;
  out[BLOCK_SIZE + 3] = crc >> 8;
  return out;
}

/** Zet kleuren (rij voor rij) om naar een kop met daarachter het zwarte en eventueel het rode vlak. */
export function encodeImage(pixels) {
  const black = new Uint8Array(pixels.length / 8).fill(0xff);
  const red = new Uint8Array(pixels.length / 8);
  pixels.forEach((color, i) => {
    const bit = 0x80 >> (i % 8);
    if (color === BLACK) black[i >> 3] &= ~bit;
    else if (color === RED) red[i >> 3] |= bit;
  });
  const first = compress(black);
  const second = red.some(Boolean) ? compress(red) : new Uint8Array(0);
  const out = new Uint8Array(16 + first.length + second.length);
  const view = new DataView(out.buffer);
  view.setUint16(0, 0x5a42, true);
  out[2] = 1;
  out[3] = second.length ? 1 : 0;
  [WIDTH, HEIGHT, first.length, second.length].forEach((value, i) => view.setUint16(4 + 2 * i, value, true));
  out.set(first, 16);
  out.set(second, 16 + first.length);
  return out;
}

/** Bewaart per rij het verschil met de rij erboven, en pakt herhalingen in (PackBits). */
function compress(plane) {
  const data = plane.map((byte, i) => (i < LINE ? byte : byte ^ plane[i - LINE]));
  const out = [];
  let i = 0;
  while (i < data.length) {
    let run = 1;
    while (i + run < data.length && run < 128 && data[i + run] === data[i]) run++;
    if (run >= 3) {
      out.push(1 - run, data[i]);
      i += run;
      continue;
    }
    const start = i;
    while (i < data.length && i - start < 128) {
      if (i + 2 < data.length && data[i] === data[i + 1] && data[i] === data[i + 2]) break;
      i++;
    }
    out.push(i - start - 1, ...data.subarray(start, i));
  }
  return Uint8Array.from(out);
}

function crc16(data) {
  let crc = 0xffff;
  for (const byte of data) {
    crc ^= byte;
    for (let i = 0; i < 8; i++) crc = crc & 1 ? (crc >> 1) ^ 0xa001 : crc >> 1;
  }
  return crc;
}
