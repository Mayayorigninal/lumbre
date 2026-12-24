// Casos al azar resueltos con el JavaScript del PC, para que la app nativa (android/nucleo) responda lo mismo.
//   node tools/paridad.mjs android/paridad.json      (la misma zona horaria, TZ, al crearlo y al probarlo)
import { writeFileSync } from 'node:fs'
// los módulos tocan la página al cargarse, aunque aquí solo se usan sus funciones puras
const any = new Proxy(function () {}, { get: (_, k) => k === Symbol.toPrimitive ? () => '' : k === 'then' ? undefined : any, apply: () => any, construct: () => any, set: () => true })
for (const k of ['document', 'matchMedia', 'indexedDB', 'addEventListener', 'location', 'localStorage', 'MutationObserver', 'HTMLElement', 'customElements']) if (!(k in globalThis)) globalThis[k] = any
globalThis.window ??= globalThis
const { merge, newsFile } = await import('../app/js/sync/engine.js')
const S = await import('../app/js/manga/schedule.js'), { match } = await import('../app/js/manga/migrate.js')

let seed = 20261223
const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648
const int = (a, b) => a + Math.floor(rnd() * (b - a + 1)), pick = a => a[int(0, a.length - 1)], maybe = (p, f) => rnd() < p ? f() : undefined
const clean = x => JSON.parse(JSON.stringify(x)), now = Date.UTC(2026, 11, 23, 18)
const chapter = i => ({ url: `/c/${i}`, name: pick([`Capítulo ${i}`, `Épílogo ${i}`, `Ch. ${i} — Fin`]), number: pick([i, i, i, i + 0.1, Math.fround(i + 0.1), -1]), date: pick([0, now - int(0, 400) * S.DAY - int(0, S.DAY), now + int(0, 3) * S.DAY]) })
const manga = id => {
    const n = int(0, 14), chapters = Array.from({ length: n }, (_, i) => chapter(n - i)), some = () => chapters.filter(() => rnd() < 0.5).map(c => c.url)
    return clean({ id, title: `Título ${int(1, 9)}`, status: pick(['En publicación', 'Terminado', 'Cancelado', undefined]), chapters, read: maybe(0.8, some), cats: maybe(0.7, () => [pick(['Una', 'Dos', 'Tres'])]),
        u: maybe(0.9, () => int(1, 6)), cu: maybe(0.6, () => int(1, 6)), fresh: maybe(0.5, () => int(0, 5)), del: maybe(0.1, () => true), news: maybe(0.7, () => some().map(url => ({ url, t: now - int(0, 20) * S.DAY }))) })
}
const book = id => clean({ id, title: `Libro ${int(1, 9)}`, u: maybe(0.9, () => int(1, 6)), pu: maybe(0.6, () => int(1, 6)), cfi: maybe(0.7, () => `epubcfi(/6/${int(1, 9)})`), progress: maybe(0.7, () => rnd()), opened: maybe(0.5, () => int(1, 99)), del: maybe(0.1, () => true), raro: maybe(0.3, () => ({ algo: [1, null] })) })
// regular: con ritmo de verdad, para que la previsión no salga siempre vacía
const steady = () => { const gap = int(1, 40), late = int(0, 60); return { chapters: Array.from({ length: int(3, 20) }, (_, i) => ({ url: `/${i}`, date: now - late * S.DAY - i * gap * S.DAY - int(0, 3) * S.DAY })), status: pick(['En publicación', 'En publicación', 'Terminado']) } }

const out = { now, merge: [], news: [], forecast: [], match: [] }
for (let i = 0; i < 600; i++) { const t = pick(['books', 'mangas', 'words']), make = t === 'mangas' ? manga : book, a = maybe(0.95, () => make('x')) ?? null, b = make('x'); out.merge.push({ t, a, b, out: clean(merge(t, a, b)) }) }
for (let i = 0; i < 60; i++) { const state = { prefs: maybe(0.8, () => [{ id: 'manga', value: { hidden: [pick(['Una', 'Dos'])] } }]) ?? [], mangas: Array.from({ length: int(0, 6) }, (_, k) => manga(`m${k}`)) }; out.news.push({ state, out: JSON.parse(newsFile(state, now)) }) }
for (let i = 0; i < 400; i++) {
    const m = rnd() < 0.7 ? steady() : manga('m'), f = S.forecast(m, now), checked = pick([0, now - int(1, 700) * S.HOUR])
    out.forecast.push({ m, f: clean({ last: f.last ?? null, ended: f.ended, every: f.every ?? 0, average: f.average ?? 0, late: f.late ?? 0, paused: !!f.paused, next: f.next ?? null }), checked, due: S.due(f, checked, now), daily: S.due(f, checked, now, true), text: S.describe(f, now) })
}
for (let i = 0; i < 300; i++) {
    const old = manga('m'), n = int(0, 14), to = Array.from({ length: n }, (_, k) => ({ ...chapter(n - k), url: `/n/${n - k}` })), books = old.chapters.filter(() => rnd() < 0.2).map(c => ({ manga: 'm', chapter: c.url, progress: pick([0.5, 0.99, 1]), done: rnd() < 0.2 }))
    const r = match(old, to, books); out.match.push({ old, to, books, read: r.read, kept: r.kept, total: r.total, urls: old.chapters.map(c => r.urlOf(c.url) ?? null) })
}
writeFileSync(process.argv[2], JSON.stringify(out))
console.log(Object.entries(out).filter(([, v]) => Array.isArray(v)).map(([k, v]) => `${k}: ${v.length}`).join(', '))
