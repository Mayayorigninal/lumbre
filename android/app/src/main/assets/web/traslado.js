// Lee los datos que dejó la app anterior (0.3 o menos, hecha con Tauri) y se los pasa a la nueva. Ver datos/Traslado.kt.
// Cada mensaje espera respuesta: así nunca hay más de un trozo en memoria.
const PART = 900 * 1024
let answer
Nativa.onmessage = e => answer(JSON.parse(e.data))
const send = m => new Promise(ok => { answer = ok; Nativa.postMessage(JSON.stringify(m)) })
const wrap = r => new Promise((ok, ko) => { r.onsuccess = () => ok(r.result); r.onerror = () => ko(r.error) })
const base64 = blob => new Promise((ok, ko) => { const r = new FileReader(); r.onload = () => ok(r.result.slice(r.result.indexOf(',') + 1)); r.onerror = () => ko(r.error); r.readAsDataURL(blob) })

const run = async () => {
    let made = false
    const req = indexedDB.open('lumbre')
    req.onupgradeneeded = () => { made = true }
    const db = await wrap(req)
    const has = s => db.objectStoreNames.contains(s)
    if (made || !has('books')) { db.close(); if (made) indexedDB.deleteDatabase('lumbre'); return send({ t: 'done' }) }
    const store = (s, mode = 'readonly') => db.transaction(s, mode).objectStore(s)
    const keys = async s => has(s) ? wrap(store(s).getAllKeys()) : []
    const get = (s, k) => wrap(store(s).get(k))
    /** Envía un archivo a trozos; `m` dice qué es. Devuelve si la app se lo ha quedado. */
    const file = async (m, blob) => {
        for (let at = 0; at < blob.size; at += PART) await send({ t: 'part', first: !at, data: await base64(blob.slice(at, at + PART)) })
        return (await send({ ...m, size: blob.size })).ok
    }
    const files = await keys('files')
    await send({ t: 'start', files: files.length })
    for (const s of ['prefs', 'books', 'annotations', 'words', 'mangas']) {
        const ids = await keys(s), step = s === 'mangas' ? 10 : 300 // un manga pasa de 100 KB
        for (let i = 0; i < ids.length; i += step) await send({ t: 'state', table: s, list: await wrap(store(s).getAll(IDBKeyRange.bound(ids[i], ids[Math.min(i + step, ids.length) - 1]))) })
    }
    for (const k of await keys('local')) await send({ t: 'local', key: k, value: (await get('local', k)) ?? null })
    for (const s of ['covers', 'fonts']) for (const k of await keys(s)) { const b = await get(s, k); if (b instanceof Blob) await file({ t: s, key: k }, b) }
    for (const k of await keys('dicts')) {
        const d = await get('dicts', k)
        for (const [n, name] of [['ifo', 'd.ifo'], ['idx', 'd.idx'], ['dict', 'd.dict.dz'], ['syn', 'd.syn']]) if (d[n]) await file({ t: 'dict', name }, d[n])
        await send({ t: 'dicts', key: k })
    }
    let bad = 0
    for (const k of files) {
        const v = await get('files', k)
        let ok
        try { ok = v?.path ? (await send({ t: 'link', id: k, path: v.path, size: v.size })).ok : await file({ t: 'book', id: k }, v) } catch (e) { console.warn(k, e); await send({ t: 'skip' }) }
        // cada libro se borra de aquí al estar a salvo allí: no hace falta espacio para dos bibliotecas
        if (ok) await wrap(store('files', 'readwrite').delete(k)); else bad++
    }
    db.close()
    if (!bad) await wrap(indexedDB.deleteDatabase('lumbre'))
    await send({ t: 'done', bad })
}
run().catch(e => Nativa.postMessage(JSON.stringify({ t: 'error', message: e?.message ?? String(e) })))
