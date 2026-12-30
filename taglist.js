// De gekoppelde tags en de voortgang van een opdracht. Geen browserfuncties, dus los te testen.
// Een tag is { code, name, selected }: code is de naam die hij uitzendt, name de eigen naam of leeg.
import { NAME_PREFIX } from './large.js?v=1.3';

export const labelOf = (tag) => tag.name || tag.code;
export const tagFormat = (tag) => (tag.code.startsWith(NAME_PREFIX) ? 'groot' : 'klein');

/** Leest de opgeslagen lijst. Eerder onthield de website één tag, alleen als naam. */
export function parseTags(stored, single) {
  try {
    const tags = JSON.parse(stored);
    if (Array.isArray(tags)) {
      return tags.filter((t) => t?.code)
        .map((t) => ({ code: String(t.code), name: String(t.name ?? ''), selected: t.selected !== false }));
    }
  } catch {
    // Onleesbaar: begin met een lege lijst.
  }
  return single ? [{ code: single, name: '', selected: true }] : [];
}

/** Een tag die al in de lijst staat, houdt zijn eigen naam. */
export const addTag = (tags, code) => (tags.some((t) => t.code === code)
  ? changeTag(tags, code, { selected: true })
  : [...tags, { code, name: '', selected: true }]);

export const changeTag = (tags, code, change) => tags.map((t) => (t.code === code ? { ...t, ...change } : t));

/** Maakt van de voortgang per tag ({ kind, text, percent }) één melding voor alle tags samen. */
export function summarize(targets, progress, allDone) {
  const items = targets.map((t) => progress.get(t.code));
  if (items.length === 1) return items[0];
  const count = (kind) => items.filter((i) => i.kind === kind).length;
  const total = items.length;
  // Zodra er één lampje aan is, moet Stoppen meteen kunnen.
  if (count('lit')) return { kind: 'lit', text: `Lampje aan bij ${count('lit')} van ${total} tags` };
  if (count('busy')) {
    const sum = items.reduce((a, i) => a + (i.kind === 'busy' ? i.percent ?? 0 : 100), 0);
    return { kind: 'busy', text: `${count('done')} van ${total} tags klaar…`, percent: sum ? Math.floor(sum / total) : null };
  }
  const failed = targets.filter((t) => progress.get(t.code).kind === 'failed');
  if (!failed.length) return { kind: 'done', text: allDone(total) };
  return { kind: 'failed', text: `${count('done')} van ${total} tags gelukt. Niet gelukt: ${failed.map(labelOf).join(', ')}.` };
}