// Operaciones sobre libros: importar, abrir su archivo, marcar, borrar.
import * as db from '../db.js'
import { blobOf } from '../files.js'
import { detect, openBook, readMeta } from '../formats.js'

const hex = b => [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, '0')).join('')
const thumb = async blob => {
    try {
        const img = await createImageBitmap(blob)
        const w = Math.min(360, img.width), hgt = Math.round(img.height * w / img.width)
        const c = Object.assign(document.createElement('canvas'), { width: w, height: hgt })
        c.getContext('2d').drawImage(img, 0, 0, w, hgt)
        return await new Promise(ok => c.toBlob(ok, 'image/jpeg', 0.82))
    } catch { return null } // p. ej. portadas SVG o dañadas
}

/** Importa un archivo. El identificador es su SHA-256, así que los duplicados se reconocen solos.
 *  Con `link` ({ path, size }) se guarda dónde está en vez de copiarlo. */
export const importFile = async (file, extra = {}, link = null) => {
    const format = await detect(file)
    if (!format) throw new Error('Formato no reconocido')
    const buf = await file.arrayBuffer()
    const id = hex(await crypto.subtle.digest('SHA-256', buf))
    const old = await db.get('books', id)
    if (old && !old.del) {
        const had = await db.get('files', id)
        if (!had) await db.set('files', id, link ?? new Blob([buf]))
        if (old.trash) await db.put('books', { ...old, trash: false })
        db.notify('files', id)
        return { book: await db.get('books', id), duplicate: !!had }
    }
    const book = await openBook(file, format)
    let meta, cover
    try {
        meta = readMeta(book, file, format)
        const raw = await Promise.resolve(book.getCover?.()).catch(() => null)
        cover = raw && await thumb(raw)
    } finally { try { book.destroy?.() } catch (e) { console.warn(e) } }
    await db.set('files', id, link ?? new Blob([buf]))
    if (cover) await db.set('covers', id, cover)
    const rec = await db.put('books', { id, ...meta, format, name: file.name, size: file.size, added: Date.now(), progress: 0, cols: [], hasCover: !!cover, ...extra })
    return { book: rec, duplicate: false }
}

const folderOf = f => f.webkitRelativePath?.split('/').slice(0, -1).join('/') || ''
/** Libros sueltos dentro de un ZIP o RAR (como hace ReadEra). */
const unpack = async file => {
    if (!/\.(zip|rar|7z)$/i.test(file.name) || /\.fb2\.zip$/i.test(file.name)) return [file]
    const { Archive } = await import('../../vendor/libarchive/libarchive.js')
    Archive.init({ workerUrl: new URL('../../vendor/libarchive/worker-bundle.js', import.meta.url).href })
    const out = []
    const walk = o => { for (const v of Object.values(o)) v instanceof File ? out.push(v) : v && walk(v) }
    walk(await (await Archive.open(file)).extractFiles())
    const books = out.filter(f => /\.(epub|pdf|mobi|azw3?|fb2|djvu?|cb[zr7t]|docx?|chm|odt|rtf|txt|md|html?)$/i.test(f.name))
    return books.length ? books : [file]
}

export const importFiles = async (files, onProgress) => {
    const added = [], failed = []
    let dup = 0
    const list = [...files]
    for (const [i, src] of list.entries()) {
        onProgress?.(i + 1, list.length, src.name)
        try {
            for (const file of await unpack(src)) {
                const r = await importFile(file, folderOf(src) ? { folder: folderOf(src) } : {})
                r.duplicate ? dup++ : added.push(r.book)
                if (r.duplicate) r.book.already = true
                if (list.length === 1 && r.duplicate) added.dup = r.book
            }
        } catch (e) { console.error(src.name, e); failed.push([src.name, e.message]) }
    }
    return { added, dup, failed }
}

export const update = async (id, patch) => db.put('books', { ...await db.get('books', id), ...patch })
/** La posición lleva su propia marca de tiempo: leer no pisa cambios de datos hechos en otro equipo. */
export const savePosition = async (id, patch) => {
    const b = await db.get('books', id)
    if (!b || b.del) return
    await db.putRaw('books', { ...b, ...patch, pu: Date.now() })
    db.notify('position', id)
}
export const fileOf = async b => {
    const blob = await blobOf(b.id)
    return blob && new File([blob], b.name)
}
export const dropFile = async id => { await db.del('files', id); db.notify('files', id) }
export const destroyBook = async id => {
    await db.del('files', id)
    await db.del('covers', id)
    for (const a of await db.live('annotations')) if (a.book === id) await db.tombstone('annotations', a.id)
    await db.tombstone('books', id)
}

const urls = new Map()
export const coverURL = async id => {
    if (!urls.has(id)) {
        const b = await db.get('covers', id)
        if (!b) return null
        urls.set(id, URL.createObjectURL(b))
    }
    return urls.get(id)
}
