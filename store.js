// Bewaart ontwerpen in de browser zelf (IndexedDB). Er gaat niets naar internet.

let opened = null;

function database() {
  opened ??= new Promise((resolve, reject) => {
    const request = indexedDB.open('esl-schrijver', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('designs', { keyPath: 'id' });
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => {
      opened = null;
      reject(request.error);
    };
  });
  return opened;
}

async function run(mode, work) {
  const transaction = (await database()).transaction('designs', mode);
  const request = work(transaction.objectStore('designs'));
  return new Promise((resolve, reject) => {
    transaction.oncomplete = () => resolve(request.result);
    transaction.onabort = () => reject(transaction.error);
  });
}

/** Een bewaard ontwerp: { id, saved, design, photo }, met photo als Blob of null. */
export const load = (id) => run('readonly', (s) => s.get(id));
export const remove = (id) => run('readwrite', (s) => s.delete(id));

export async function list() {
  const all = await run('readonly', (s) => s.getAll());
  return all.sort((a, b) => b.saved - a.saved);
}

export async function save(design, photo) {
  const id = design.id ?? `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
  const entry = { id, saved: Date.now(), design: { ...design, id }, photo };
  await run('readwrite', (s) => s.put(entry));
  return entry.design;
}

export async function rename(id, name) {
  const entry = await load(id);
  await run('readwrite', (s) => s.put({ ...entry, design: { ...entry.design, name } }));
}

export async function duplicate(id) {
  const { design, photo } = await load(id);
  return save({ ...design, id: null, name: `${design.name} (kopie)` }, photo);
}
