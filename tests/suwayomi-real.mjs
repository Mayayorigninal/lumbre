// Prueba app/js/manga/suwayomi.js contra un servidor Suwayomi auténtico (ver .github/workflows/suwayomi.yml).
// Necesita tools/manga_repo.py en marcha.  node tests/suwayomi-real.mjs [dirección del servidor] [usuario] [contraseña] [todo|otra-vez]
import assert from 'node:assert/strict'
import { Suwayomi } from '../app/js/manga/suwayomi.js'

const PKG = 'eu.kanade.tachiyomi.extension.es.prueba'
const s = new Suwayomi({ url: process.argv[2] ?? 'http://127.0.0.1:4567', user: process.argv[3], pass: process.argv[4] })
const step = async (t, f) => { try { const r = await f(); console.log('OK  ', t); return r } catch (e) { console.log('MAL ', t); throw e } }

for (let i = 0; ; i++) try { console.log((await s.check()).version); break } catch (e) { if (i > 60) throw e; await new Promise(r => setTimeout(r, 2000)) }
if (process.argv[5] === 'otra-vez') { // tras apagarlo y encenderlo
    await step('conserva el repositorio y la extensión', async () => {
        assert.deepEqual((await s.repos()).map(r => r.name), ['Repo de prueba'])
        const x = (await s.sources()).find(x => x.name === 'Fuente de prueba')
        assert.equal((await s.browse(x.id, { type: 'popular', page: 1 })).items[0].title, 'La espada de papel')
    })
    process.exit()
}
await step('repositorio', async () => {
    await s.addRepo('http://127.0.0.1:8099/index.json')
    assert.deepEqual((await s.repos()).map(r => r.name), ['Repo de prueba'])
})
await step('extensión', async () => {
    const e = (await s.extensions(true)).find(e => e.id === PKG)
    assert.deepEqual([e.name, e.lang, e.nsfw, e.installed], ['Prueba', 'es', false, false])
    await s.install(PKG)
    assert.equal((await s.extensions()).find(e => e.id === PKG).installed, true)
})
const src = await step('fuente', async () => {
    const x = (await s.sources()).find(x => x.name === 'Fuente de prueba')
    assert.equal(typeof x.id, 'string')
    return x
})
const m = await step('explorar y buscar', async () => {
    const a = await s.browse(src.id, { type: 'popular', page: 1 })
    assert.deepEqual([a.items.map(i => i.title), a.more], [['La espada de papel'], true])
    assert.equal((await s.browse(src.id, { type: 'latest', page: 2 })).items[0].title, 'Otra historia')
    assert.equal((await s.browse(src.id, { type: 'search', page: 1, query: 'espada' })).items.length, 1)
    assert.ok((await s.image(a.items[0].cover)).size > 100)
    return a.items[0]
})
await step('filtros', async () => {
    const f = await s.filters(src.id)
    assert.deepEqual(f.map(x => x.type), ['header', 'select', 'check', 'text', 'sort', 'group'])
    assert.deepEqual([f[1].values, f[4].value.index, f[4].value.ascending, f[5].filters.map(x => [x.type, x.name, x.value])[1]], [['Todos', 'Abierto'], 0, true, ['tri', 'Drama', 0]])
    const filters = [{ at: [1], type: 'select', value: 1 }, { at: [2], type: 'check', value: true }, { at: [3], type: 'text', value: 'Ana' }, { at: [4], type: 'sort', value: { index: 1, ascending: false } }, { at: [5, 0], type: 'tri', value: 1 }, { at: [5, 1], type: 'tri', value: 2 }]
    assert.deepEqual((await s.browse(src.id, { type: 'search', page: 1, query: '', filters })).items.map(i => i.title), ['Otra historia'])
})
await step('ajustes de la fuente', async () => {
    assert.equal(src.config, true)
    const p = await s.prefs(src.id)
    assert.deepEqual(p.map(x => [x.type, x.title, x.value ?? '']), [['check', 'Títulos en mayúsculas', false], ['text', 'Marca', ''], ['select', 'Lado', '']])
    assert.equal((await s.setPref(src.id, p[0], true))[0].value, true)
    assert.equal((await s.setPref(src.id, p[1], '«ñ"')).find(x => x.title === 'Marca').value, '«ñ"')
    assert.equal((await s.setPref(src.id, p[2], '1'))[2].value, '1')
    const { items } = await s.browse(src.id, { type: 'latest', page: 2 })
    assert.equal(items[0].title, 'OTRA HISTORIA«ñ"1')
    await s.setPref(src.id, p[0], false); await s.setPref(src.id, p[1], ''); await s.setPref(src.id, p[2], '')
})
await step('ficha y capítulo', async () => {
    const d = await s.details(src.id, m)
    assert.deepEqual(d.chapters.map(c => [c.name, c.number]), [['Capítulo 3', 3], ['Capítulo 2', 2], ['Capítulo 1', 1]])
    assert.deepEqual([d.status, d.genres, d.chapters[0].date], ['En publicación', ['Aventura', 'Prueba'], 1700000000000])
    assert.ok((await s.chapter(src.id, m, d.chapters[2])).size > 500)
})
await step('manga llegado de otro dispositivo', async () => {
    const other = new Suwayomi({ url: s.base, user: process.argv[3], pass: process.argv[4] })
    assert.equal((await other.details(src.id, { url: m.url, title: m.title })).chapters.length, 3)
})
// con «todo», motor.rs lo apaga y lo enciende después para ver si conserva lo instalado
if (process.argv[5] !== 'todo') await step('quitar', async () => { await s.uninstall(PKG); await s.removeRepo('http://127.0.0.1:8099/index.json'); assert.equal((await s.repos()).length, 0) })
