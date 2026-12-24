// Dónde está el archivo de cada libro y cómo pasarlo de un sitio a otro. Sin interfaz: está en library/places.js.
// Regla: nunca se borra una copia sin haber comprobado antes que la otra está entera.
import * as db from '../db.js'
import { blobOf, device, hasFile, relocate } from '../files.js'
import { update, dropFile } from '../library/books.js'
import { bookPath, download, remoteBooks, saveRemote, listRemote } from './engine.js'

/** here: solo aquí · both: aquí y en la nube · cloud: solo en la nube · away: en ninguno de los dos, lo tiene otro dispositivo */
export const placeOf = (b, has, remote) => has ? remote.has(b.id) ? 'both' : 'here' : remote.has(b.id) ? 'cloud' : 'away'

const put = async (driver, b, remote) => {
    if (!await hasFile(b.id)) throw new Error('el archivo no está en este dispositivo')
    if (!remote.has(b.id) || (remote.get(b.id) ?? b.size) !== b.size) { await driver.put(bookPath(b), await blobOf(b.id)); remote.set(b.id, b.size) }
    await update(b.id, { cloud: true })
}
const get = async (driver, b) => { if (!await db.get('files', b.id)) await download(driver, b) }
/** ¿Está entero en la nube? Si el servicio no dice el tamaño, se descarga para compararlo. */
const whole = async (driver, b, remote) => {
    if (!remote.has(b.id)) return false
    const size = remote.get(b.id)
    if (size != null) return size === b.size
    const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', await driver.get(bookPath(b))))
    return [...hash].map(x => x.toString(16).padStart(2, '0')).join('') === b.id
}

/** Cada operación recibe (driver, libro, mapa de la nube). `finish` se ejecuta al final, con la nube releída. */
const OPS = {
    up: { run: put },
    down: { run: get },
    move: {
        run: put,
        finish: async (driver, b, remote) => {
            if (!await whole(driver, b, remote)) throw new Error('la copia de la nube no está completa; se conserva la de este dispositivo')
            const f = await db.get('files', b.id)
            // si se lee desde su carpeta, solo se libera espacio borrando el original (places.js lo avisa antes)
            if (f?.path) { await device.remove(f.path); await relocate(f.path, null) }
            await dropFile(b.id)
        },
    },
    only: {
        run: get,
        finish: async (driver, b, remote) => {
            if (!await hasFile(b.id)) throw new Error('el archivo no está en este dispositivo; se conserva el de la nube')
            await driver.del(bookPath(b))
            remote.delete(b.id)
            await update(b.id, { cloud: false })
        },
    },
    ask: {
        run: async (driver, b) => {
            await update(b.id, { cloud: true })
            await db.set('local', 'asked', [...new Set([...await db.get('local', 'asked') ?? [], b.id])])
        },
    },
}

export const transfer = async (driver, kind, books, onStep = () => {}) => {
    const { run, finish } = OPS[kind], errors = [], ready = []
    await driver.init()
    let remote = await listRemote(driver)
    const step = async (b, f) => { try { await f(driver, b, remote); return true } catch (e) { console.error(e); errors.push(`${b.title}: ${e.message ?? e}`) } }
    for (const [i, b] of books.entries()) {
        onStep(books.length > 1 ? `${i + 1} de ${books.length}: ${b.title}` : b.title)
        if (await step(b, run)) ready.push(b)
    }
    if (finish) {
        remote = await listRemote(driver)
        for (const b of ready) await step(b, finish)
    }
    await saveRemote(remote)
    return errors
}
export { remoteBooks }
