# ESL Schrijver

Zet je eigen tekst, vormen en foto's op een elektronisch prijskaartje (ESL). Het werkt in je browser: je hoeft niets te installeren en hebt geen account nodig.

**Openen: https://haomin2010.github.io/esl-schrijver/**

## Zo werkt het

1. Open de pagina in **Chrome** of **Edge**, op een Android-telefoon of een computer met Bluetooth.
2. Tik op **Tag zoeken** en kies je tag. Zijn naam begint met `ATC_` (klein) of `TLSR-` (groot).
3. Voeg tekst, vormen of een foto toe en sleep alles op zijn plek.
4. Tik op **Versturen**. Na ongeveer 20 seconden staat het op je tag.

Heb je meer tags? Voeg ze allemaal toe en vink aan welke hetzelfde ontwerp krijgen. Er worden er steeds drie tegelijk bijgewerkt.

## Liever een app?

Voor Android 10 en nieuwer is er ook een app. Die kan hetzelfde als de website, en heeft in het menu een **Advanced mode** met onder andere QR-codes, vrij draaien, tekenen, eigen kleuren en een lampje dat je met codeblokjes programmeert.

1. Download [ESL-Schrijver.apk](https://github.com/HaoMin2010/esl-schrijver/releases/latest/download/ESL-Schrijver.apk) op je telefoon en open het bestand.
2. Android vraagt of je apps uit deze bron wilt toestaan. Dat is normaal bij een app die niet uit de Play Store komt.
3. Tik op **Installeren**.

De app en de website bewaren hun ontwerpen apart van elkaar.

## Wat heb je nodig?

- Een klein prijskaartje van 2,13 inch (128×250 pixels, zwart/wit/rood), zoals de Hanshow Stellar-M3N@, of een groot van 4,2 inch (400×300 pixels) dat zich meldt als `TLSR-420RN`.
- Op het kleine kaartje de gratis software [ATC_BLE_OEPL](https://github.com/atc1441/ATC_TLSR_Paper) van atc1441, op het grote een aangepaste versie van [tlsr-epaper-dual-stack](https://github.com/zb87/tlsr-epaper-dual-stack). Een kaartje dat zo uit de winkel komt, werkt nog niet.

Safari en Firefox ondersteunen geen Web Bluetooth. Op een iPhone of iPad kun je daar dus wel ontwerpen, maar niet versturen.

## Privacy

Je ontwerpen en foto's blijven op je eigen apparaat. De website en de app sturen ze niet naar internet en praten alleen via Bluetooth met je tag. De app kan ze wel meenemen in de back-up van je telefoon, als die aanstaat.

## Voor ontwikkelaars

De website is gewone HTML, CSS en JavaScript, zonder bouwstap of libraries. De app gebruikt ZXing voor de codes en Material Icons voor de stickers.

| Bestand | Inhoud |
|---|---|
| `protocol.js` | Bluetooth-pakketten van ATC_BLE_OEPL |
| `large.js` | Bluetooth-pakketten van de grote tag |
| `tag.js` | Verbinden, versturen en het lampje |
| `taglist.js` | De lijst met tags en de voortgang |
| `design.js` | Rekenwerk voor onderdelen, kleuren en draaien |
| `render.js` | Tekenen in zwart, wit en rood |
| `preview.js` | Voorbeeld en slepen |
| `store.js` | Ontwerpen bewaren in de browser |
| `app.js` | Schermen en knoppen |

Testen met Node.js: `node --test test.mjs`

De broncode van de app staat in de map `android`. Open die map in Android Studio.

De website lokaal openen kan via een webserver op `localhost`; rechtstreeks het bestand openen werkt niet.
