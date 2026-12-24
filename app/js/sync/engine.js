// Motor de sincronización, independiente del servicio.
//
// Cada dispositivo escribe solo su archivo state/<dispositivo>.json con todos sus registros y lee
// los de los demás, así que nunca hay dos escribiendo lo mismo. Al mezclar gana, registro a
// registro, el cambio más reciente (`u`). Aparte se comparan la posición de lectura (`pu`) y, en el manga, lo que trae
// la fuente (`cu`): así un ordenador que busca capítulos no pisa lo que se acaba de leer en el móvil.
//
// Un servicio (driver) ofrece: init(), list(dir) -> [{name, tag, size}], get(path), put(path, bytes), del(path)
// y, si puede, space() -> { free } en bytes.
import * as db from '../db.js'
import { blobOf } from '../files.js'

const APART = { books: ['pu', ['cfi', 'progress', 'opened']], mangas: ['cu', ['title', 'author', 'artist', 'description', 'genres', 'status', 'cover', 'memo', 'chapters', 'fresh', 'news']] }
/** Mezcla dos versiones de un registro. Devuelve `mine` si no aporta nada nuevo. */
export const merge = (table, mine, theirs) => {
    if (!mine) return theirs
    let base = (theirs.u ?? 0) > (mine.u ?? 0) ? theirs : mine
    if (APART[table] && !mine.del && !theirs.del) {
        const [mark, keys] = APART[table], a = mine[mark] ?? 0, b = theirs[mark] ?? 0, last = a === b ? base : b > a ? theirs : mine
        if (last !== base) {
            base = { ...base, [mark]: last[mark] }
            for (const k of keys) if (last[k] !== undefined) base[k] = last[k]
        }
    }
    return base
}
const enc = x => new TextEncoder().encode(JSON.stringify(x))
export const bookPath = b => `books/${b.id}.${b.format}`

/** Libros que hay en la nube, según la última vez que se miró: Map(id → tamaño, o null si el servicio no lo dice). */
export const remoteBooks = async () => new Map(Object.entries(await db.get('local', 'remote') ?? {}))
export const saveRemote = async map => { await db.set('local', 'remote', Object.fromEntries(map)); db.notify('sync') }
const idOf = x => x.name.split('.')[0]
export const listRemote = async (driver, list) => new Map((list ?? await driver.list('books')).map(x => [idOf(x), x.size ?? null]))
/** ¿Debe subirse? Lo elegido a mano manda; el manga nunca se sube solo, porque se vuelve a descargar de su fuente. */
const wanted = (b, uploadAll) => !b.trash && (b.cloud ?? (uploadAll && !b.manga))

export const deviceId = async () => {
    let id = await db.get('local', 'device')
    if (!id) await db.set('local', 'device', id = crypto.randomUUID())
    return id
}
export const exportState = async () => Object.fromEntries(await Promise.all(db.SYNCED.map(async t => [t, await db.all(t)])))

/** Mezcla un estado ajeno en la base local. Devuelve las tablas que cambiaron. */
export const importState = async state => {
    const changed = new Set()
    for (const t of db.SYNCED) {
        const mine = new Map((await db.all(t)).map(x => [x.id, x]))
        for (const r of state[t] ?? []) {
            if (typeof r?.id !== 'string') continue
            const m = merge(t, mine.get(r.id), r)
            if (m !== mine.get(r.id)) {
                await db.putRaw(t, m)
                changed.add(t)
                if (t === 'books' && m.del) { await db.del('files', r.id); await db.del('covers', r.id) }
            }
        }
    }
    return changed
}

/** Capítulos nuevos sin leer de los últimos días, para que Vigilante.kt avise en el móvil sin bajar todo el estado. */
export const newsFile = (state, now = Date.now()) => {
    const hidden = state.prefs.find(p => p.id === 'manga')?.value?.hidden ?? [], items = []
    for (const m of state.mangas) if (!m.del) for (const n of m.news ?? []) {
        const c = m.chapters?.find(c => c.url === n.url)
        if (c && n.t > now - NEWS_DAYS * 86400000 && !m.read?.includes(n.url)) items.push({ id: m.id, url: n.url, title: m.title, name: c.name, t: n.t, hidden: !!m.cats?.some(x => hidden.includes(x)) })
    }
    return JSON.stringify({ items: items.sort((a, b) => b.t - a.t || a.url.localeCompare(b.url)).slice(0, 100) })
}
export const NEWS_DAYS = 14
export const NEWS = 'state/novedades.txt' // no acaba en .json para que nadie lo lea como el estado de un dispositivo

export const sync = async (driver, { onStep = () => {}, allBooks = false, uploadAll = false } = {}) => {
    const me = `${await deviceId()}.json`
    onStep('Conectando')
    await driver.init()
    const seen = await db.get('local', 'seen') ?? {}
    const changed = new Set()
    onStep('Leyendo cambios')
    const states = await driver.list('state'), errors = []
    for (const { name, tag } of states) {
        if (name === me || !name.endsWith('.json') || (tag && seen[name] === tag)) continue
        const text = new TextDecoder().decode(await driver.get(`state/${name}`))
        let st
        // una subida cortada no debe impedir sincronizar con los demás; ese dispositivo lo reescribe la próxima vez que cambie algo
        try { st = JSON.parse(text) } catch (e) { console.error(name, e); errors.push('Los datos de otro dispositivo llegaron incompletos. Sincroniza en él otra vez.'); continue }
        for (const t of await importState(st)) changed.add(t)
        seen[name] = tag
    }
    // Los datos van antes que los archivos: si la subida se corta, el progreso ya está a salvo.
    const state = await exportState()
    const body = enc(state)
    const hash = [...new Uint8Array(await crypto.subtle.digest('SHA-256', body))].join()
    if (hash !== await db.get('local', 'pushed') || !states.some(s => s.name === me)) {
        onStep('Guardando cambios')
        await driver.put(`state/${me}`, body)
        await db.set('local', 'pushed', hash)
    }
    const news = newsFile(state), before = await db.get('local', 'pushedNews')
    if (news !== (before ?? newsFile({ prefs: [], mangas: [] }))) { await driver.put(NEWS, new TextEncoder().encode(news)); await db.set('local', 'pushedNews', news) }
    await db.set('local', 'seen', seen)

    const rBooks = await driver.list('books'), remote = await listRemote(driver, rBooks), rCovers = new Set((await driver.list('covers')).map(x => x.name))
    const asked = new Set(await db.get('local', 'asked') ?? [])
    const local = new Set(await db.keys('files')), covers = new Set(await db.keys('covers'))
    for (const b of state.books) {
        const cover = `${b.id}.jpg`
        try {
            if (b.del) {
                // la marca de borrado no conserva el formato: se busca por el id
                for (const x of rBooks) if (idOf(x) === b.id) { await driver.del(`books/${x.name}`); remote.delete(b.id) }
                if (rCovers.has(cover)) await driver.del(`covers/${cover}`)
                continue
            }
            if (covers.has(b.id) && !rCovers.has(cover)) await driver.put(`covers/${cover}`, await db.get('covers', b.id))
            else if (!covers.has(b.id) && rCovers.has(cover)) { await db.set('covers', b.id, new Blob([await driver.get(`covers/${cover}`)], { type: 'image/jpeg' })); changed.add('books') }
            if (local.has(b.id) && !remote.has(b.id) && wanted(b, uploadAll)) { onStep(`Subiendo «${b.title}»`); await driver.put(bookPath(b), await blobOf(b.id)); remote.set(b.id, b.size) }
            else if ((asked.has(b.id) || allBooks && !b.trash && !b.manga) && !local.has(b.id) && remote.has(b.id)) { onStep(`Descargando «${b.title}»`); await download(driver, b); changed.add('books') }
        } catch (e) { console.error(e); errors.push(`${b.title}: ${e.message}`) }
    }
    if (asked.size) await db.set('local', 'asked', (await Promise.all([...asked].map(async id => await db.get('files', id) ? null : id))).filter(Boolean))
    await saveRemote(remote)
    await db.set('local', 'space', await driver.space?.().catch(() => null) ?? null)
    return { changed, errors }
}

export const download = async (driver, b) => {
    const bytes = await driver.get(bookPath(b))
    const id = [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map(x => x.toString(16).padStart(2, '0')).join('')
    if (id !== b.id) throw new Error('La descarga llegó dañada; inténtalo de nuevo')
    await db.set('files', b.id, new Blob([bytes]))
}
