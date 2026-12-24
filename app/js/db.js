// Almacenamiento local en IndexedDB.
const STORES = ['books', 'annotations', 'words', 'prefs', 'mangas', 'files', 'covers', 'local', 'dicts', 'fonts']
/** Tablas que viajan en la sincronización y en las copias de seguridad. */
export const SYNCED = ['books', 'annotations', 'words', 'prefs', 'mangas']

let dbp
const open = () => dbp ??= new Promise((ok, ko) => {
    const r = indexedDB.open(globalThis.LUMBRE_DB ?? 'lumbre', 2) // súbelo al añadir una tabla
    r.onupgradeneeded = () => {
        for (const s of STORES) if (!r.result.objectStoreNames.contains(s))
            r.result.createObjectStore(s, SYNCED.includes(s) ? { keyPath: 'id' } : undefined)
    }
    r.onsuccess = () => ok(r.result)
    r.onerror = () => ko(r.error)
})

const run = async (store, mode, f) => {
    const tx = (await open()).transaction(store, mode)
    const req = f(tx.objectStore(store))
    return new Promise((ok, ko) => {
        tx.oncomplete = () => ok(req?.result)
        tx.onerror = tx.onabort = () => ko(tx.error)
    })
}

export const get = (s, k) => run(s, 'readonly', o => o.get(k))
export const all = s => run(s, 'readonly', o => o.getAll())
export const keys = s => run(s, 'readonly', o => o.getAllKeys())
export const set = (s, k, v) => run(s, 'readwrite', o => o.put(v, k))
export const del = (s, k) => run(s, 'readwrite', o => o.delete(k))
/** Guarda un registro sincronizable tal cual, sin tocar su marca de tiempo. */
export const putRaw = (s, v) => run(s, 'readwrite', o => o.put(v))

const listeners = new Set()
export const onChange = f => (listeners.add(f), () => listeners.delete(f))
export const notify = (table, id) => listeners.forEach(f => f(table, id))

/** Guarda un registro sincronizable y marca cuándo cambió. */
export const put = async (s, v) => {
    v.u = Date.now()
    await putRaw(s, v)
    notify(s, v.id)
    return v
}
/** Borrado que se propaga a los demás dispositivos: deja una lápida. */
export const tombstone = async (s, id) => {
    await putRaw(s, { id, u: Date.now(), del: true })
    notify(s, id)
}
export const live = async s => (await all(s)).filter(x => !x.del)
export const uid = () => crypto.randomUUID()
