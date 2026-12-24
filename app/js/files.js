// Archivos del dispositivo: acceso nativo y de dónde sale el contenido de cada libro.
//
// La tabla `files` guarda el contenido del libro (Blob) o, si se lee desde su carpeta, { path, size }.
// `local/paths` recuerda cada archivo visto: { [ruta]: { id | skip, size, time } }.
import * as db from './db.js'
import { invoke, bytesOf } from './platform.js'

export const device = {
    /** ¿Hay permiso para ver los archivos? Con `ask`, lo pide. */
    access: (ask = false) => invoke('storage_access', { ask }),
    roots: () => invoke('storage_roots'),
    list: path => invoke('list_dir', { path }),
    scan: paths => invoke('scan_books', { paths }),
    info: path => invoke('book_info', { path }),
    hash: path => invoke('hash_book', { path }),
    read: async path => new Blob([bytesOf(await invoke('read_book', { path }))]),
    makeDir: (parent, name) => invoke('make_dir', { parent, name }),
    rename: (path, name) => invoke('rename_item', { path, name }),
    move: (path, dir) => invoke('move_item', { path, dir }),
    remove: path => invoke('delete_item', { path }),
}

/** Contenido de un libro, o undefined si no está en este dispositivo. */
export const blobOf = async id => {
    const v = await db.get('files', id)
    if (!v?.path) return v
    const blob = await device.read(v.path).catch(e => { throw new Error(`No se pudo leer ${v.path}: ${e.message ?? e}`) })
    if (blob.size !== v.size) throw new Error(`El archivo de ${v.path} ha cambiado`)
    return blob
}
/** ¿Se puede leer ahora? Un libro enlazado puede haberse movido o borrado desde otra app. */
export const hasFile = async id => {
    const v = await db.get('files', id)
    if (!v?.path) return !!v
    if (!await device.access()) throw new Error('Lumbre necesita permiso para leer tus archivos. Actívalo en «Explorar archivos».')
    return (await device.info(v.path).catch(() => null))?.size === v.size
}

export const knownPaths = async () => await db.get('local', 'paths') ?? {}
export const remember = async (item, what) => {
    const p = await knownPaths()
    p[item.path] = { ...what, size: item.size, time: item.time }
    await db.set('local', 'paths', p)
}
export const isSame = (known, item) => known && known.size === item.size && known.time === item.time

/** Tras mover, renombrar o borrar (to = null) un archivo o carpeta, actualiza lo que apuntaba allí. */
export const relocate = async (from, to) => {
    const under = p => p === from || p.startsWith(`${from}/`) || p.startsWith(`${from}\\`)
    const p = await knownPaths()
    for (const old of Object.keys(p).filter(under)) {
        const v = p[old]
        delete p[old]
        if (to) p[to + old.slice(from.length)] = v
    }
    await db.set('local', 'paths', p)
    for (const id of await db.keys('files')) {
        const v = await db.get('files', id)
        if (!v?.path || !under(v.path)) continue
        if (to) await db.set('files', id, { ...v, path: to + v.path.slice(from.length) }); else await db.del('files', id)
    }
    db.notify('files')
}
