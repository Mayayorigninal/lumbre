// Copia de seguridad en un ZIP: state.json + books/ + covers/ + fonts/.
import * as db from '../db.js'
import { blobOf } from '../files.js'
import { saveFile } from '../platform.js'
import { exportState, importState, bookPath } from './engine.js'

const LIMIT = 3.5e9 // el ZIP clásico no pasa de 4 GB

export const exportBackup = async (withBooks, onStep) => {
    const { Zip, ZipPassThrough, ZipDeflate } = await import('../../vendor/fflate.js')
    const state = await exportState()
    const total = withBooks ? state.books.reduce((n, b) => n + (b.size ?? 0), 0) : 0
    if (total > LIMIT) throw new Error('La biblioteca supera los 3,5 GB: usa la sincronización o la copia ligera')
    const chunks = []
    const missing = []
    let fail
    const zip = new Zip((e, d) => { if (e) fail = e; else chunks.push(new Blob([d])) })
    const add = async (name, blob, Type = ZipPassThrough) => { const f = new Type(name); zip.add(f); f.push(new Uint8Array(await blob.arrayBuffer()), true) }
    await add('state.json', new Blob([JSON.stringify(state)]), ZipDeflate)
    for (const id of await db.keys('covers')) await add(`covers/${id}.jpg`, await db.get('covers', id))
    for (const name of await db.keys('fonts')) await add(`fonts/${encodeURIComponent(name)}`, await db.get('fonts', name))
    if (withBooks) for (const b of state.books) {
        const f = !b.del && await blobOf(b.id).catch(e => (console.warn(e), missing.push(b.title), null))
        if (f) { onStep?.(`Copiando «${b.title}»`); await add(bookPath(b), f) }
    }
    zip.end()
    if (fail) throw fail
    const saved = await saveFile(`Lumbre ${new Date().toISOString().slice(0, 10)}.zip`, new Blob(chunks, { type: 'application/zip' }))
    return saved && missing.length ? `Copia guardada sin ${missing.length} libros cuyo archivo ya no está: ${missing.slice(0, 3).join(', ')}` : saved
}

export const importBackup = async (file, onStep) => {
    const { configure, ZipReader, BlobReader, BlobWriter, TextWriter } = await import('../../vendor/foliate-js/vendor/zip.js')
    configure({ useWebWorkers: false })
    const entries = await new ZipReader(new BlobReader(file)).getEntries().catch(() => { throw new Error('El archivo no es una copia de Lumbre') })
    const st = entries.find(e => e.filename === 'state.json')
    if (!st) throw new Error('El archivo no es una copia de Lumbre')
    const state = JSON.parse(await st.getData(new TextWriter()))
    await importState(state)
    const live = new Set((await db.live('books')).map(b => b.id))
    let files = 0
    for (const e of entries) {
        const [, dir, name] = /^(books|covers|fonts)\/([^/]+)$/.exec(e.filename) ?? []
        if (!dir) continue
        if (dir === 'fonts') { await db.set('fonts', decodeURIComponent(name), await e.getData(new BlobWriter())); continue }
        const id = name.replace(/\.\w+$/, ''), store = dir === 'books' ? 'files' : 'covers'
        if (!live.has(id)) continue
        if (dir === 'books') { files++; onStep?.(`Recuperando libro ${files}`) }
        if (!await db.get(store, id)) await db.set(store, id, await e.getData(new BlobWriter(dir === 'covers' ? 'image/jpeg' : undefined)))
    }
    return { books: live.size, files }
}
