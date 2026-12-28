# ESL Schrijver

Zet je eigen tekst, vormen en foto's op een elektronisch prijskaartje (ESL). Het werkt in je browser: je hoeft niets te installeren en hebt geen account nodig.

**Openen: https://haomin2010.github.io/esl-schrijver/**

## Zo werkt het

1. Open de pagina in **Chrome** of **Edge**, op een Android-telefoon of een computer met Bluetooth.
2. Tik op **Tag zoeken** en kies je tag. Zijn naam begint met `ATC_`.
3. Voeg tekst, vormen of een foto toe en sleep alles op zijn plek.
4. Tik op **Versturen**. Na ongeveer 17 seconden staat het op je tag.

## Wat heb je nodig?

- Een prijskaartje van 2,13 inch (128×250 pixels, zwart/wit/rood), zoals de Hanshow Stellar-M3N@.
- Op dat kaartje de gratis software [ATC_BLE_OEPL](https://github.com/atc1441/ATC_TLSR_Paper) van atc1441. Een kaartje dat zo uit de winkel komt, werkt nog niet.

Safari en Firefox ondersteunen geen Web Bluetooth. Op een iPhone of iPad kun je daar dus wel ontwerpen, maar niet versturen.

## Privacy

Je ontwerpen en foto's blijven in je eigen browser. De pagina stuurt niets naar internet en praat alleen via Bluetooth met je tag.

## Voor ontwikkelaars

Gewone HTML, CSS en JavaScript, zonder bouwstap of libraries.

| Bestand | Inhoud |
|---|---|
| `protocol.js` | Bluetooth-pakketten van ATC_BLE_OEPL |
| `tag.js` | Verbinden, versturen en het lampje |
| `design.js` | Rekenwerk voor onderdelen, kleuren en draaien |
| `render.js` | Tekenen in zwart, wit en rood |
| `preview.js` | Voorbeeld en slepen |
| `store.js` | Ontwerpen bewaren in de browser |
| `app.js` | Schermen en knoppen |

Testen met Node.js: `node --test test.mjs`

Lokaal openen kan via een webserver op `localhost`; rechtstreeks het bestand openen werkt niet.
