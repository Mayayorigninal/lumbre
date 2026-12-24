// Búsqueda de capítulos nuevos, a mano y automática, y avisos.
// Con la app abierta (u oculta en la bandeja del ordenador) busca este módulo; en Android con la app cerrada,
// Vigilante.kt, que recibe de aquí la lista y lo que ya se conoce.
import * as db from '../db.js'
import { local } from '../prefs.js'
import { native, isAndroid, invoke } from '../platform.js'
import { toast } from '../ui.js'
import { engine, server } from './engine.js'
import { forecast, due, HOUR } from './schedule.js'
import { match, numberOf } from './migrate.js'
import { isHidden, shown } from './hide.js'
import { WebDAV } from '../sync/webdav.js'
import { NEWS, NEWS_DAYS } from '../sync/engine.js'

/** 'smart' | 'daily' | 'off' | 'picked': solo los que llevan `auto`. En el móvil es lo normal: del resto se ocupa el ordenador. */
export const mode = () => local.mangaAuto ?? (isAndroid ? 'picked' : 'smart')
/** ¿Tiene una web donde preguntar? Lo descargado con otras apps en un móvil y lo de Kotatsu sin enlazar, no. */
const asks = m => m.source !== 'disp' && !String(m.source).startsWith('kotatsu:')
const mine = m => asks(m) && (mode() !== 'picked' || !!m.auto)
/** Guarda lo que trae la fuente con su propia marca, sin competir con lo leído en otro dispositivo (ver sync/engine.js). */
export const saveSource = async m => { m.cu = Date.now(); await db.putRaw('mangas', m); db.notify('mangas', m.id); return m }
// Novedades de las que este dispositivo ya sabe; las demás las encontró otro
const keyOf = (id, url) => `${id}#${url}`
const seenNews = async () => await db.get('local', 'newsSeen')
const addSeen = async keys => { if (keys.length) await db.set('local', 'newsSeen', [...new Set([...await seenNews() ?? [], ...keys])].slice(-1000)) }
const checks = async () => await db.get('local', 'mangaChecks') ?? {} // no se sincroniza: cada equipo busca por su cuenta
const mark = async (id, t = Date.now()) => { const c = await checks(); c[id] = t; await db.set('local', 'mangaChecks', c) }
const SECRET = 'Un manga de tu lista' // igual que en Vigilante.kt
const news = n => n === 1 ? '1 capítulo nuevo' : `${n} capítulos nuevos`

/** Vuelve a pedir los capítulos y conserva lo que ya se sabía del manga. */
export const refresh = async m => {
    const d = await (await engine()).details(m.source, m)
    const cur = await db.get('mangas', m.id), followed = cur && !cur.del
    const was = (followed ? cur : m).chapters ?? []
    // casi siempre es un fallo pasajero de la web: no se vacía la ficha por eso
    if (was.length && !d.chapters.length) throw new Error('La fuente no ha devuelto ningún capítulo')
    const known = new Set(was.map(c => c.url)), now = new Set(d.chapters.map(c => c.url))
    // algunas webs cambian las direcciones: un capítulo que vuelve con otra no es nuevo y sigue leído
    const gone = was.filter(c => !now.has(c.url)), back = new Set(gone.filter(c => c.number >= 0).map(numberOf))
    const fresh = d.chapters.filter(c => !known.has(c.url) && !back.has(numberOf(c)))
    const lost = new Set(gone.map(c => c.url)), read = followed && cur.read?.filter(u => lost.has(u))
    const again = read?.length ? match({ ...cur, chapters: gone, read }, d.chapters).read : []
    const next = { ...m, ...followed ? cur : {}, ...d, title: followed && cur.title || d.title || m.title, ...again.length && { read: [...new Set([...cur.read, ...again])] } }
    if (known.size && fresh.length) next.news = [...fresh.map(c => ({ url: c.url, t: Date.now() })), ...next.news ?? []].slice(0, 30)
    if (followed) {
        if (known.size) await addSeen(fresh.map(c => keyOf(m.id, c.url)))
        // sin cambios no se guarda: obligaría a subir y bajar otra vez todo el estado
        if (JSON.stringify(next) !== JSON.stringify(cur)) await (again.length ? db.put('mangas', { ...next, cu: Date.now() }) : saveSource(next))
        await mark(m.id)
    }
    return { m: next, fresh: known.size ? fresh : [] }
}

let busy = false
const retry = new Map() // lo que falló no se vuelve a intentar hasta pasada una hora
const run = async (list, onStep) => {
    const found = []
    let bad = 0
    for (const [i, m] of list.entries()) {
        onStep?.(i, m)
        try {
            const r = await refresh(m)
            if (!r.fresh.length) continue
            const cur = await db.get('mangas', m.id)
            if (cur.del) continue
            await saveSource({ ...cur, fresh: (cur.fresh ?? 0) + r.fresh.length })
            found.push({ m: r.m, fresh: r.fresh })
        } catch (e) { console.warn(m.title, e); retry.set(m.id, Date.now()); bad++ }
    }
    return { found, bad, n: found.reduce((a, f) => a + f.fresh.length, 0) }
}

/** Todos, porque lo pide el usuario. */
export const refreshAll = async () => {
    if (busy) return
    busy = true
    try {
        await (await engine()).check()
        const list = (await db.live('mangas')).filter(asks)
        const r = await run(list, i => toast(`Buscando capítulos nuevos: ${i + 1} de ${list.length}`, 0))
        toast(`${r.n ? news(r.n) : 'No hay capítulos nuevos'}${r.bad ? ` · ${r.bad} sin respuesta` : ''}`)
        after(r.found)
    } catch (e) { toast(e.message ?? String(e), 6000) } finally { busy = false }
}

/** Los que tocan según su ritmo. Si no hay motor o conexión lo deja para la próxima vez, sin molestar. */
export const autoUpdate = async (now = Date.now()) => {
    if (busy || mode() === 'off' || !navigator.onLine) return
    busy = true
    try {
        const e = await engine()
        if (!e) return
        const c = await checks(), waiting = await seenByPhone()
        const list = (await db.live('mangas')).filter(m => now - (retry.get(m.id) ?? 0) > HOUR && (asks(m) && waiting.has(m.id) || mine(m) && due(forecast(m, now), c[m.id], now, mode() === 'daily')))
        if (!list.length) return
        await e.check()
        const { found, n } = await run(list)
        if (!n) return
        await tell(found, n)
        after(found)
        return n
    } catch (e) { console.warn('Búsqueda automática:', e) } finally { busy = false; watch() }
}
const tell = async (found, n) => {
    // los avisos del sistema los puede ver cualquiera: de un manga oculto no dicen cuál es
    const secret = m => document.hidden ? isHidden(m) : !shown(m)
    const text = found.map(f => secret(f.m) ? `${SECRET}: ${news(f.fresh.length)}` : `${f.m.title}: ${f.fresh.length === 1 ? f.fresh[0].name : news(f.fresh.length)}`)
    if (!document.hidden) toast(text.length === 1 ? text[0] : `${news(n)} en ${text.length} mangas`, 5000)
    else if (local.mangaNotify !== false && native && !isAndroid) await invoke('notify', text.length === 1 && !secret(found[0].m) ? { title: found[0].m.title, body: found[0].fresh.map(x => x.name).join(', ') } : { title: news(n), body: text.join('\n') })
}

/** Tras sincronizar: capítulos que encontró otro dispositivo. */
export const arrived = async (now = Date.now()) => {
    const list = await db.live('mangas'), before = await seenNews(), seen = new Set(before)
    const found = list.map(m => ({ m, fresh: (m.news ?? []).filter(x => x.t > now - NEWS_DAYS * 24 * HOUR && !seen.has(keyOf(m.id, x.url)) && !m.read?.includes(x.url)).map(x => m.chapters?.find(c => c.url === x.url)).filter(Boolean) })).filter(f => f.fresh.length)
    if (!before) return void await db.set('local', 'newsSeen', found.flatMap(f => f.fresh.map(c => keyOf(f.m.id, c.url)))) // la primera vez no hay nada que contar
    if (!found.length) return
    await addSeen(found.flatMap(f => f.fresh.map(c => keyOf(f.m.id, c.url))))
    await tell(found, found.reduce((a, f) => a + f.fresh.length, 0))
    if (local.mangaDownload) fetchAll(found)
    return found
}

let download = async () => {}, publish = () => {}
const fetchAll = found => (async () => { for (const f of found) await download(f.m, [...f.fresh].reverse()) })().catch(e => console.warn(e))
/** Lo encontrado aquí pasa cuanto antes a los otros dispositivos. */
const after = found => { if (found.length) publish(); if (local.mangaDownload) fetchAll(found) }

// ---- Android con la app cerrada ----

const phone = async (method, args = {}) => JSON.parse(await invoke('manga_call', { method, args: JSON.stringify(args) }))
/** Mangas en los que el teléfono ya encontró algo con la app cerrada. */
const seenByPhone = async () => {
    if (!native || !isAndroid) return new Set()
    try {
        const { items } = await phone('watchState'), c = await checks()
        // lo que encontró sigue pendiente aquí hasta que esta app lo compruebe, por si ahora no hay conexión
        for (const i of items) if (!i.found && i.checked > (c[i.id] ?? 0)) c[i.id] = i.checked
        await db.set('local', 'mangaChecks', c)
        return new Set(items.filter(i => i.found).map(i => i.id))
    } catch (e) { console.warn(e); return new Set() }
}
let timer
/** Deja al sistema la lista de lo que hay que vigilar. */
export const watch = () => {
    if (!native || !isAndroid) return
    clearTimeout(timer)
    timer = setTimeout(async () => {
        try {
            const c = await checks(), list = await server() || mode() === 'off' ? [] : (await db.live('mangas')).filter(mine)
            // para mirar lo que encontró el ordenador; con Google Drive haría falta renovar el acceso, así que solo al abrir la app
            const a = local.autoSync && local.mangaCloud !== false && local.mangaNotify !== false && await db.get('local', 'account'), dav = a?.type === 'webdav' && new WebDAV(a)
            await phone('watch', { cloud: dav ? { url: dav.base + NEWS, auth: dav.auth } : null, seen: await seenNews() ?? [], daily: mode() === 'daily', wifi: !!local.mangaWifi, notify: local.mangaNotify !== false, items: list.map(m => {
                const f = forecast(m)
                return { id: m.id, source: m.source, url: m.url, title: m.title, hidden: isHidden(m), memo: m.memo ?? '', known: (m.chapters ?? []).map(x => x.url), numbers: (m.chapters ?? []).map(x => x.number >= 0 ? numberOf(x) : -1), checked: c[m.id] ?? 0,
                    every: f.ended ? 28 : f.every ?? 0, next: f.next ?? 0, slow: !!(f.ended || f.paused) }
            }) })
        } catch (e) { console.warn('Vigilancia:', e) }
    }, 1500)
}
/** Android 13 pide permiso para avisar: se pregunta al seguir el primer manga, no al abrir la app. */
export const askNotify = async () => { if (native && isAndroid && local.mangaNotify !== false) try { await phone('askNotify') } catch (e) { console.warn(e) } }

/** En el ordenador: seguir en la bandeja al cerrar la ventana y arrancar con el equipo. */
export const background = () => native && !isAndroid ? invoke('set_background', { on: !!local.mangaBack, boot: !!(local.mangaBack && local.mangaBoot) }) : Promise.resolve()

export const initUpdates = (downloader, publisher) => {
    download = downloader
    publish = publisher
    let turn = Promise.resolve()
    background().catch(e => console.warn(e))
    db.onChange(t => {
        if (t === 'sync') turn = turn.then(() => arrived()).catch(e => console.warn(e))
        if (['mangas', 'prefs', 'sync'].includes(t)) watch() // en `prefs` está qué categorías se ocultan
    })
    setTimeout(() => autoUpdate(), 4000) // sin estorbar al arranque
    setInterval(() => autoUpdate(), 15 * 60000)
    addEventListener('visibilitychange', () => { if (!document.hidden) autoUpdate() })
}
