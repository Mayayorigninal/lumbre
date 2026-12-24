// Progreso de lectura en AniList, en los dos sentidos. Sin interfaz: la hoja está en view.js.
// Cada manga enlazado guarda `track: { id, title, sent, seen }`: su número en AniList, lo último que se subió y lo último
// que se vio allí. Lo que cambie en un lado pasa al otro y nunca se rebaja lo que ya hay en AniList.
import { shown } from './hide.js'
import * as db from '../db.js'
import { http } from '../platform.js'

const API = 'https://graphql.anilist.co'
export const CLIENTS = 'https://anilist.co/settings/developer'
export const PIN = 'https://anilist.co/api/v2/oauth/pin'
export const authURL = id => `https://anilist.co/api/v2/oauth/authorize?client_id=${encodeURIComponent(id)}&response_type=token`

/** { clientId, token, user: { id, name }, expired } o undefined. No se sincroniza ni entra en las copias. */
export const account = () => db.get('local', 'anilist')
const save = a => db.set('local', 'anilist', a)
export const disconnect = async () => { const a = await account(); if (a) await save({ clientId: a.clientId }) }

const gql = async (query, variables, token) => {
    let r
    try {
        r = await http('POST', API, { headers: { 'Content-Type': 'application/json', Accept: 'application/json', ...token ? { Authorization: `Bearer ${token}` } : {} }, body: JSON.stringify({ query, variables }) })
    } catch (e) { console.warn(e); throw new Error('AniList no responde. Comprueba la conexión.') }
    if (r.status === 429) throw new Error('AniList pide esperar un minuto antes de seguir')
    let d
    try { d = JSON.parse(new TextDecoder().decode(r.bytes)) } catch { throw new Error(`AniList respondió con el error ${r.status}`) }
    const m = d.errors?.[0]?.message
    if (r.status === 401 || /invalid token|unauthorized/i.test(m ?? '')) throw Object.assign(new Error('AniList ya no acepta el acceso. Vuelve a conectar tu cuenta.'), { expired: true })
    if (m || r.status >= 400) throw new Error(`AniList: ${m ?? `error ${r.status}`}`)
    return d.data
}

/** `code` es lo que muestra AniList tras autorizar. */
export const connect = async (clientId, code) => {
    const token = code.trim()
    const { Viewer: user } = await gql('{Viewer{id name}}', {}, token)
    await save({ clientId: clientId.trim(), token, user })
    return user
}

// ---- Enlazar un manga con su ficha ----

const plain = s => (s ?? '').normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '')
export const search = async text => (await gql('query($s:String){Page(perPage:10){media(search:$s,type:MANGA,format_not:NOVEL){id title{romaji english native} synonyms chapters startDate{year}}}}', { s: text }, (await account())?.token)).Page.media
export const nameOf = x => x.title.english || x.title.romaji || x.title.native
/** Solo si el título coincide por completo con una única ficha; ante la duda elige el usuario. */
const exact = (title, list) => { const same = list.filter(x => [x.title.romaji, x.title.english, x.title.native, ...x.synonyms ?? []].some(t => plain(t) === plain(title))); return plain(title) && same.length === 1 ? same[0] : null }

const patch = async (id, track) => { const m = await db.get('mangas', id); if (m && !m.del) await db.put('mangas', { ...m, track }) }
export const link = async (id, media) => { await patch(id, media ? { id: media.id, title: nameOf(media), sent: 0, seen: 0 } : { off: true }); if (media) await sync() }
/** Enlaza lo que se reconoce sin duda. Devuelve los títulos que necesitan ayuda. */
export const linkAll = async onStep => {
    const list = (await db.live('mangas')).filter(m => !m.track), unsure = []
    for (const [i, m] of list.entries()) {
        onStep?.(i, list.length)
        if (i) await pause()
        const media = exact(m.title, await search(m.title))
        if (media) await patch(m.id, { id: media.id, title: nameOf(media), sent: 0, seen: 0 }); else unsure.push(shown(m) ? m.title : 'uno oculto')
    }
    await sync()
    return { linked: list.length - unsure.length, unsure }
}

// ---- Progreso ----

let gap = 2200 // admite unas 30 peticiones por minuto
export const setGap = ms => { gap = ms }
const pause = () => new Promise(r => setTimeout(r, gap))
/** AniList cuenta capítulos enteros: el 12.5 vale como 12. */
const progressOf = async (m, books) => {
    const read = new Set(m.read ?? [])
    for (const b of books) if (b.manga === m.id && (b.done || b.progress > 0.98)) read.add(b.chapter)
    return Math.max(0, ...(m.chapters ?? []).filter(c => read.has(c.url) && c.number > 0).map(c => Math.floor(c.number)))
}
const LIST = 'query($u:Int){MediaListCollection(userId:$u,type:MANGA){lists{entries{mediaId progress status}}}}'
const SAVE = 'mutation($m:Int,$p:Int,$s:MediaListStatus){SaveMediaListEntry(mediaId:$m,progress:$p,status:$s){progress media{chapters}}}'

let running = null, again = false
const round = async () => {
    const a = await account(), tracked = (await db.live('mangas')).filter(m => m.track?.id)
    if (!a?.token || a.expired || !tracked.length) return
    try {
        const { MediaListCollection: c } = await gql(LIST, { u: a.user.id }, a.token)
        const there = new Map(c.lists.flatMap(l => l.entries).map(e => [e.mediaId, e])) // las listas propias repiten entradas
        const books = await db.live('books')
        for (const { id } of tracked) {
            const m = await db.get('mangas', id)
            if (m.del || !m.track?.id) continue
            const e = there.get(m.track.id), remote = e?.progress ?? 0, mine = await progressOf(m, books), t = { ...m.track }
            let read = m.read
            if (remote > t.seen && remote > mine) read = [...new Set([...read ?? [], ...(m.chapters ?? []).filter(c => c.number > 0 && c.number <= remote).map(c => c.url)])]
            t.seen = remote
            // «sent» evita volver a subir lo que alguien rebajó a propósito en AniList
            if (mine > remote && mine > t.sent) {
                await pause()
                const status = e && ['COMPLETED', 'REPEATING'].includes(e.status) ? e.status : 'CURRENT'
                const { SaveMediaListEntry: r } = await gql(SAVE, { m: t.id, p: mine, s: status }, a.token)
                t.sent = t.seen = mine
                if (r.media?.chapters && mine >= r.media.chapters && status === 'CURRENT') { await pause(); await gql(SAVE, { m: t.id, p: mine, s: 'COMPLETED' }, a.token) }
            }
            if (read !== m.read || t.seen !== m.track.seen || t.sent !== m.track.sent) {
                const cur = await db.get('mangas', id) // pudo cambiar mientras se esperaba
                if (!cur.del) await db.put('mangas', { ...cur, track: t, read: [...new Set([...cur.read ?? [], ...read !== m.read ? read : []])] })
            }
        }
    } catch (e) {
        if (e.expired) await save({ ...a, expired: true })
        throw e
    }
}
/** Iguala los dos lados. Si ya está en ello, repite al acabar. */
export const sync = () => {
    if (running) { again = true; return running }
    return running = (async () => { do { again = false; await round() } while (again) })().finally(() => { running = null })
}

const quiet = () => sync().catch(e => console.warn('AniList:', e))
let timer
export const initAniList = () => {
    // cada cambio guardado aquí también avisa: solo interesa si cambió lo leído
    const last = new Map(), key = m => `${m.track?.id}:${m.read?.length ?? 0}`
    db.live('mangas').then(l => l.forEach(m => last.set(m.id, key(m))))
    db.onChange(async (table, id) => {
        if (table !== 'mangas') return
        const m = await db.get('mangas', id)
        if (!m?.track?.id || last.get(id) === key(m)) return
        last.set(id, key(m))
        clearTimeout(timer)
        timer = setTimeout(quiet, 5000)
    })
    setTimeout(quiet, 6000)
    setInterval(quiet, 30 * 60000)
    addEventListener('visibilitychange', () => { if (!document.hidden) { clearTimeout(timer); timer = setTimeout(quiet, 3000) } })
}
