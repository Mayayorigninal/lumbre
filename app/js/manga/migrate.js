// Pasar un manga a otra fuente sin perder lo leído, lo descargado ni sus enlaces. Sin interfaz.
import { keepHidden } from './hide.js'
import * as db from '../db.js'
import { idOf } from './engine.js'

/** Las fuentes dan el número con precisión simple: 10.1 puede llegar como 10.100000381. */
export const numberOf = c => Math.round(c.number * 1000) / 1000
const known = c => c.number >= 0 && isFinite(c.number)
const plain = s => (s ?? '').normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '')

/**
 * Qué se conserva al pasar de unos capítulos a otros: los capítulos se emparejan por número y, si la fuente no lo da, por nombre.
 * @returns {{ read: string[], kept: number, total: number, urlOf: (url: string) => string | undefined }}
 */
export const match = (old, chapters, books = []) => {
    const done = new Set(old.read ?? [])
    for (const b of books) if (b.manga === old.id && (b.done || b.progress > 0.98)) done.add(b.chapter)
    const byNumber = new Map(), byName = new Map()
    for (const c of chapters) { if (known(c) && !byNumber.has(numberOf(c))) byNumber.set(numberOf(c), c.url); if (!byName.has(plain(c.name))) byName.set(plain(c.name), c.url) }
    const was = new Map((old.chapters ?? []).map(c => [c.url, c]))
    const urlOf = url => { const c = was.get(url); return c && (known(c) ? byNumber.get(numberOf(c)) : byName.get(plain(c.name))) }
    const mine = [...done].filter(u => was.has(u)), numbers = new Set(mine.map(u => was.get(u)).filter(known).map(numberOf))
    // hasta donde se leyó sin saltos: cubre capítulos que la fuente nueva parte de otra manera (10.1, 10.2…)
    let top = -1
    for (const c of [...was.values()].filter(known).sort((a, b) => a.number - b.number)) { if (!numbers.has(numberOf(c))) break; top = numberOf(c) }
    const read = new Set(mine.map(urlOf).filter(Boolean))
    for (const c of chapters) if (known(c) && (numbers.has(numberOf(c)) || numberOf(c) <= top)) read.add(c.url)
    return { read: [...read], kept: mine.filter(urlOf).length, total: mine.length, urlOf }
}

/** `to`: { source, url, title, sourceName }; `d`: su ficha, tal como la da el motor. Devuelve el manga nuevo. */
export const migrate = async (old, to, d) => {
    const id = idOf(to.source, to.url), books = await db.live('books'), m = match(old, d.chapters, books)
    if (id === old.id) throw new Error('Es el mismo manga')
    const there = await db.get('mangas', id), had = there && !there.del ? there : {}
    await db.put('mangas', { ...had, ...d, id, source: to.source, url: to.url, sourceName: to.sourceName, title: d.title || to.title,
        added: had.added ?? old.added ?? Date.now(), dir: had.dir ?? old.dir, track: had.track?.id ? had.track : old.track,
        cats: [...new Set([...had.cats ?? [], ...old.cats ?? []])], read: [...new Set([...had.read ?? [], ...m.read])] })
    // lo descargado pasa a ser de la fuente nueva si aún no lo tenía
    const taken = new Set(books.filter(b => b.manga === id).map(b => b.chapter))
    for (const b of books.filter(b => b.manga === old.id)) {
        const url = m.urlOf(b.chapter)
        if (!url || taken.has(url)) continue
        taken.add(url)
        await db.put('books', { ...await db.get('books', b.id), manga: id, chapter: url })
    }
    await keepHidden(old)
    await db.tombstone('mangas', old.id)
    await db.del('covers', `manga:${old.id}`)
    return db.get('mangas', id)
}
