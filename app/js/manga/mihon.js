// Lee copias de seguridad de Mihon y de apps con el mismo formato (.tachibk, .proto.gz) y las suma a la lista. Sin interfaz.
// Es Protocol Buffers comprimido con gzip; los números de campo salen de data/backup/models de Mihon.
// Solo se lee lo que Lumbre usa: ni los ajustes ni las cuentas que pueda llevar la copia.
import * as db from '../db.js'
import { idOf } from './engine.js'
import { addCats } from './cats.js'

const STATUS = [, 'En publicación', 'Terminado', 'Con licencia', 'Publicación terminada', 'Cancelado', 'En pausa', 'Abandonado', 'Próximamente']
const DIR = { 1: 'ltr', 2: 'rtl', 3: 'strip', 4: 'strip', 5: 'strip' }
const ANILIST = 2
const utf8 = new TextDecoder()

/** Campos de un mensaje: Map(número → valores). Enteros como BigInt, textos y submensajes como bytes. */
const fields = u => {
    const out = new Map(), view = new DataView(u.buffer, u.byteOffset, u.byteLength)
    let i = 0
    const varint = () => {
        let v = 0n, s = 0n
        for (;;) {
            if (i >= u.length || s > 63n) throw new Error('copia dañada')
            const b = u[i++]
            v |= BigInt(b & 127) << s
            if (b < 128) return BigInt.asIntN(64, v)
            s += 7n
        }
    }
    while (i < u.length) {
        const tag = Number(varint()), n = tag >> 3
        let v
        switch (tag & 7) {
            case 0: v = varint(); break
            case 1: v = view.getFloat64(i, true); i += 8; break
            case 2: { const len = Number(varint()); if (len < 0 || i + len > u.length) throw new Error('copia dañada'); v = u.subarray(i, i += len); break }
            case 5: v = view.getFloat32(i, true); i += 4; break
            default: throw new Error('copia dañada')
        }
        out.has(n) ? out.get(n).push(v) : out.set(n, [v])
    }
    return out
}
const reader = u => {
    const f = fields(u), last = n => f.get(n)?.at(-1)
    return { int: (n, or = 0) => { const v = last(n); return v === undefined ? or : Number(v) }, big: n => String(last(n) ?? 0), text: n => { const v = last(n); return v ? utf8.decode(v) : '' }, list: n => f.get(n) ?? [], float: n => last(n) ?? 0 }
}
const memoOf = r => n => { const t = r.text(n); return t && t !== '{}' ? { memo: t } : {} }

const chapterOf = u => {
    const r = reader(u)
    // Mihon guarda el número como float: 10.1 llega como 10.100000381
    const number = r.text(15) && isFinite(r.text(15)) ? +r.text(15) : Math.round(r.float(9) * 1000) / 1000
    const group = r.list(16).map(x => utf8.decode(x)).join(', ') || r.text(3)
    return { read: !!r.int(4), order: r.int(10), c: { url: r.text(1), name: r.text(2), number, date: r.int(8) || null, ...group && { group }, ...memoOf(r)(13) } }
}
const mangaOf = (u, names, cats) => {
    const r = reader(u)
    if (!r.int(100, 1)) return null // solo estaba en el historial, no en la biblioteca
    const source = r.big(1), url = r.text(2), chapters = r.list(16).map(chapterOf).sort((a, b) => a.order - b.order)
    const ani = r.list(18).map(reader).find(t => t.int(1) === ANILIST), media = ani && (ani.int(3) || ani.int(100))
    const dir = DIR[r.int(103, r.int(14)) & 7], cover = r.text(9)
    return {
        id: idOf(source, url), source, url, title: r.text(3), artist: r.text(4), author: r.text(5), description: r.text(6), genres: r.list(7).map(x => utf8.decode(x)),
        status: STATUS[r.int(8)], sourceName: names.get(source) ?? '', cats: r.list(17).map(n => cats.get(Number(n))).filter(Boolean), added: r.int(13) || Date.now(),
        chapters: chapters.map(x => x.c), read: chapters.filter(x => x.read).map(x => x.c.url),
        ...cover && { cover: `cover ${source} ${cover}` }, ...dir && { dir }, ...media && { track: { id: media, title: ani.text(5) || r.text(3), sent: 0, seen: 0 } }, ...memoOf(r)(112),
    }
}

export const isMihon = async file => { const b = new Uint8Array(await file.slice(0, 2).arrayBuffer()); return b[0] === 0x1f && b[1] === 0x8b || /\.(tachibk|proto)$/i.test(file.name) }

/** { mangas, cats: [nombre], repos: [{ name, url }], sources: [{ id, name }] } */
export const readMihon = async file => {
    try {
        let u = new Uint8Array(await file.arrayBuffer())
        if (u[0] === 0x1f && u[1] === 0x8b) u = (await import('../../vendor/fflate.js')).gunzipSync(u)
        const r = reader(u)
        const names = new Map(r.list(101).map(reader).map(s => [s.big(2), s.text(1)]))
        // cada manga apunta el puesto de sus categorías, no su nombre
        const cats = new Map(r.list(2).map(reader).map(c => [c.int(2), c.text(1)]).filter(c => c[1]).sort((a, b) => a[0] - b[0]))
        const mangas = r.list(1).map(x => mangaOf(x, names, cats)).filter(m => m?.url && m.title)
        const repos = r.list(106).map(reader).map(x => ({ url: x.text(1), name: x.text(2) })).filter(x => /^https?:\/\//.test(x.url))
            // las versiones antiguas guardaban solo la carpeta
            .map(x => ({ ...x, url: /\.\w+$/.test(new URL(x.url).pathname) ? x.url : `${x.url.replace(/\/+$/, '')}/index.min.json` }))
        const used = new Set(mangas.map(m => m.source))
        return { mangas, repos, cats: [...new Set(cats.values())], sources: [...names].filter(([id]) => used.has(id)).map(([id, name]) => ({ id, name })) }
    } catch (e) { console.error(e); throw new Error('El archivo no es una copia de Mihon o está dañado') }
}

/** Suma lo leído a lo que ya hubiera; nunca quita nada. */
export const importMihon = async (file, onStep) => {
    const data = await readMihon(file)
    let added = 0, read = 0
    addCats(data.cats)
    for (const [i, m] of data.mangas.entries()) {
        if (i % 20 === 0) onStep?.(`Recuperando manga ${i + 1} de ${data.mangas.length}`)
        const old = await db.get('mangas', m.id), live = old && !old.del
        const all = [...new Set([...live ? old.read ?? [] : [], ...m.read])]
        read += all.length - (live ? old.read?.length ?? 0 : 0)
        if (!live) added++
        await db.put('mangas', live ? { ...m, ...old, chapters: old.chapters?.length ? old.chapters : m.chapters, track: old.track ?? m.track, cats: [...new Set([...old.cats ?? [], ...m.cats])], read: all } : m)
    }
    return { ...data, added, merged: data.mangas.length - added, read }
}
