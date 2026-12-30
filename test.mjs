// Draaien met: node --test test.mjs
// De verwachte waarden komen van de originele webpagina van ATC_BLE_OEPL.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import * as P from './protocol.js';
import * as D from './design.js';
import * as T from './taglist.js';
import * as L from './large.js';

const hex = (data) => Buffer.from(data).toString('hex').toUpperCase();
const sha = (data) => createHash('sha256').update(data).digest('hex');

const image = P.encodeImage(Uint8Array.from({ length: 128 * 250 }, (_, i) => {
  const x = i % 128;
  const y = Math.floor(i / 128);
  return (x * 7 + y * 13 + ((x * y) >> 5)) % 3;
}));

test('beeld en aankondiging zijn gelijk aan de originele webpagina', () => {
  assert.equal(image.length, 8000);
  assert.equal(sha(image), '04d29396a9c69aac248ce9b3c5cc05441b0c58586eecfd4cb6f832dbb79f3a94');
  assert.equal(hex(P.announceImage(image)), '0064FF1196C80600000000401F000021000000');
});

test('pakketten zijn gelijk aan de originele webpagina', () => {
  const packetsSha = (block) => sha(Buffer.concat(P.blockPackets(image, block).map((p) => p.subarray(2))));
  assert.equal(P.blockPackets(image, 0).length, 18);
  assert.ok(P.blockPackets(image, 0).every((p) => p.length === 235 && p[0] === 0 && p[1] === 0x65));
  assert.equal(packetsSha(0), '79517bcbc859085181273622eeabee55c10e616e88067b5496e70059ed99bc2c');
  assert.equal(P.blockPackets(image, 1).length, 17);
  assert.equal(packetsSha(1), '32bea08a7474bb5d625c6550eca6d177e0e6a850fa991aa0b1c0c3104c518d06');
  assert.deepEqual(P.blockPackets(image, 2), []);
  assert.deepEqual(P.blockPackets(image, -1), []);
});

test('leest het gevraagde blok en het schermformaat', () => {
  const request = new Uint8Array(19);
  request[1] = 0xc6;
  request[11] = 1;
  assert.equal(P.messageType(request), P.MSG.BLOCK_REQUEST);
  assert.equal(P.requestedBlock(request), 1);
  const info = new Uint8Array(60);
  info[1] = 0xcd;
  info[11] = 250;
  info[13] = 128;
  assert.deepEqual(P.parseDisplaySize(info), { width: 128, height: 250 });
  info[8] = 1;
  assert.deepEqual(P.parseDisplaySize(info), { width: 250, height: 128 });
  assert.equal(P.parseDisplaySize(new Uint8Array(10)), null);
});

test('lampjesopdrachten kloppen', () => {
  assert.equal(hex(P.setPin(0x0320, true)), '001B31200301');
  assert.equal(hex(P.setPin(0x0320, false)), '001B31200300');
  assert.equal(hex(P.configurePin(0x0320)), '001B32200300010000');
  const pins = Uint8Array.of(0, 0xd3, 0x35, 0, 1, 2, 3, 4, 5, 1, 9, 9, 0x20, 8, 3, 0x21, 1, 1, 0x22, 0x80, 0);
  const config = new Uint8Array(102);
  assert.deepEqual(P.parseLedPins(pins, config), { red: 0x308, green: 0x101, blue: 0x80, activeLow: true });
  config[81] = 1;
  assert.equal(P.parseLedPins(pins, config).activeLow, false);
  assert.equal(P.parseLedPins(pins.slice(0, 15), config), null);
  pins[3] = 2;
  assert.equal(P.parseLedPins(pins, config), null);
});

test('draaien zet linksboven in de juiste hoek', () => {
  const position = (rotation) => {
    const [w, h] = rotation % 2 ? [122, 250] : [250, 122];
    const pixels = new Uint8Array(w * h);
    pixels[0] = P.BLACK;
    const at = D.toTag(pixels, w, h, rotation).indexOf(P.BLACK);
    return [at % 128, Math.floor(at / 128)];
  };
  assert.deepEqual([0, 1, 2, 3].map(position), [[121, 0], [121, 249], [0, 249], [0, 0]]);
});

test('een foto houdt alleen kleuren van de tag over', () => {
  const rgba = Uint8ClampedArray.from({ length: 100 * 50 * 4 }, (_, i) => (i * 7919) % 256);
  for (const dither of [true, false]) {
    assert.ok(D.quantize(rgba, 100, dither, true).includes(P.RED));
    assert.ok(!D.quantize(rgba, 100, dither, false).includes(P.RED));
  }
});

test('slepen klikt vast op het midden en blijft in beeld', () => {
  const box = { x: 10, y: 10, w: 50, h: 22 };
  const centered = D.move(box, 88, 42, 250, 122);
  assert.deepEqual(centered, { box: { x: 100, y: 50, w: 50, h: 22 }, guideX: 125, guideY: 61 });
  assert.deepEqual(D.move(box, 900, 900, 250, 122).box, { x: 242, y: 114, w: 50, h: 22 });
});

test('grepen passen de maat aan', () => {
  const box = { x: 20, y: 20, w: 40, h: 20 };
  assert.deepEqual(D.resize(box, 1, 1, 40, 20, 250, 122, true).box, { x: 20, y: 20, w: 80, h: 40 });
  assert.deepEqual(D.resize(box, -1, 0, -9, 5, 250, 122, true).box, { x: 11, y: 20, w: 49, h: 20 });
  assert.equal(D.resize(box, 1, 0, -100, 0, 250, 122, true).box.w, 4);
});

test('de lijst met tags neemt de oude ene tag over en houdt eigen namen', () => {
  const old = T.parseTags(null, 'ATC_1');
  assert.deepEqual(old, [{ code: 'ATC_1', name: '', selected: true }]);
  assert.deepEqual(T.parseTags('kapot', null), []);
  const named = T.changeTag(T.addTag(old, 'ATC_2'), 'ATC_1', { name: 'Keuken', selected: false });
  assert.deepEqual(T.parseTags(JSON.stringify(named), 'ATC_9'), named);
  assert.deepEqual(T.addTag(named, 'ATC_1')[0], { code: 'ATC_1', name: 'Keuken', selected: true });
});

test('voortgang van meerdere tags telt op tot één melding', () => {
  const tags = T.addTag(T.addTag(T.addTag([], 'ATC_1'), 'ATC_2'), 'ATC_3');
  const sum = (...items) => T.summarize(tags, new Map(items.map((item, i) => [tags[i].code, item])), (n) => `alle ${n}`);
  const [done, failed, lit] = ['done', 'failed', 'lit'].map((kind) => ({ kind, text: kind }));
  assert.deepEqual(sum(done, failed, { kind: 'busy', percent: 40 }), { kind: 'busy', text: '1 van 3 tags klaar…', percent: 80 });
  assert.equal(sum(lit, { kind: 'busy' }, failed).kind, 'lit');
  assert.deepEqual(sum(done, done, done), { kind: 'done', text: 'alle 3' });
  assert.equal(sum(done, failed, done).text, '2 van 3 tags gelukt. Niet gelukt: ATC_2.');
});

test('een open vorm is alleen bij de rand aan te raken', () => {
  const part = { ...D.newPart(1, D.KIND.RECTANGLE, { x: 10, y: 10, w: 100, h: 80 }), fill: D.NONE, stroke: 0 };
  assert.ok(D.hits(part, null, 11, 50, 2));
  assert.ok(!D.hits(part, null, 60, 50, 2));
  assert.ok(D.hits({ ...part, fill: 1 }, null, 60, 50, 2));
});

// De verwachte waarden hieronder komen van de webpagina die bij de firmware van de grote tag hoort.
test('beeld en pakketten van de grote tag kloppen', () => {
  const large = (color) => L.encodeImage(Uint8Array.from({ length: 400 * 300 }, (_, i) => color(i % 400, Math.floor(i / 400))));
  const noise = large((x, y) => (x * 7 + y * 13 + ((x * y) >> 5)) % 3);
  const block = large((x, y) => (x > 40 && x < 300 && y > 20 && y < 200 ? P.BLACK : P.WHITE));
  assert.equal(noise.length, 29459);
  assert.equal(sha(noise), 'ea1a3710ae87c19464803f8aeb304985c949f885d7328890d35dfacf0f4799c0');
  assert.equal(sha(block), '23be2e1e1d097eeffc93b230713b1d09744bd94e1e76190f10d172a9c9e61a59');
  assert.equal(hex(L.packet(noise, 0)), '0000425A010190012C01AD39563900000000E067');
  assert.equal(L.blockCount(noise), 1842);
  assert.equal(hex(L.packet(noise, 1841)), '31078BC7E3FFFFFFFFFFFFFFFFFFFFFFFFFFDFBF');
  assert.equal(hex(L.commit(noise)), '150101');
  assert.equal(hex(L.commit(block)), '150100');
  assert.equal(hex(L.led({ red: true, green: true, blue: true })), '2003');
  assert.equal(hex(L.led({ red: true, green: false, blue: false })), '2000');
  assert.deepEqual(L.parseReceived(Uint8Array.of(0x10, 0x73, 2, 0)), { bytes: 0x7310, error: 2 });
  assert.equal(L.isRefreshing(Uint8Array.of(0x83, 1, 0, 0, 0, 0, 0, 0, 1)), true);
  assert.equal(L.isRefreshing(new Uint8Array(23)), null);
});

test('de naam van de tag bepaalt het formaat', () => {
  assert.deepEqual(['ATC_12AB34', 'TLSR-12AB34'].map((code) => T.tagFormat({ code })), ['klein', 'groot']);
});

test('draaien klopt ook op de grote tag', () => {
  const corners = [0, 1, 2, 3].map((rotation) => {
    const d = { ...D.newDesign('groot'), rotation };
    const pixels = new Uint8Array(400 * 300);
    pixels[0] = P.RED;
    const at = D.toLargeTag(pixels, D.widthOf(d), D.heightOf(d), rotation).indexOf(P.RED);
    return [at % 400, Math.floor(at / 400)];
  });
  assert.deepEqual(corners, [[0, 0], [399, 0], [399, 299], [0, 299]]);
});

test('een ontwerp groeit en krimpt in zijn geheel', () => {
  const part = { ...D.newPart(1, D.KIND.TEXT, { x: 25, y: 11, w: 100, h: 50 }), strokeWidth: 5 };
  const small = { ...D.newDesign(), parts: [part], zoom: 1.5, offsetX: 0.1 };
  const photo = { width: 300, height: 900 };
  const large = D.convert(small, 'groot', photo);
  assert.deepEqual(large.parts[0].box, { x: 40, y: 70, w: 160, h: 80 });
  assert.deepEqual([large.parts[0].textSize, large.parts[0].strokeWidth], [38, 8]);
  const left = (d) => {
    const cover = Math.max(D.widthOf(d) / photo.width, D.heightOf(d) / photo.height);
    return (D.widthOf(d) - photo.width * cover * d.zoom) / 2 + d.offsetX * D.widthOf(d);
  };
  assert.ok(Math.abs(left(small) * 1.6 - left(large)) < 0.1);
  const { x, y, w, h } = D.areaOn(large, 'klein');
  assert.deepEqual([x, y, w, h], [43, 0, 163, 122]);
  // Een ontwerp van voor de grote tag heeft geen formaat.
  const { format, ...old } = small;
  assert.equal(D.widthOf(old), 250);
  assert.equal(D.convert(old, 'klein'), old);
});
