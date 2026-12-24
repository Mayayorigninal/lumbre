// Pruebas en el navegador: python tools/make_samples.py; python tools/dev.py; abrir /tests/index.html
import { fakeDrive } from './fake-drive.js'
import { fakeSuwayomi, SUWAYOMI } from './fake-suwayomi.js'
import './fake-motor.js'
import { fakeMihon, BIG } from './fake-mihon.js'
import { fakeAniList } from './fake-anilist.js'
import { forecast, due, DAY, HOUR } from '/js/manga/schedule.js'
const log = (ok, t) => { results.push({ ok, t }); document.body.append(`${ok ? 'OK  ' : 'MAL '} ${t}\n`) }
const results = window.results = []
const eq = (a, b, t) => log(JSON.stringify(a) === JSON.stringify(b), `${t}${JSON.stringify(a) === JSON.stringify(b) ? '' : `: ${JSON.stringify(a)} en vez de ${JSON.stringify(b)}`}`)
// ?parte=1|2|3 pasa solo un tercio, para lanzarlas a la vez en navegadores distintos; sin él, todas
const part = +new URLSearchParams(location.search).get('parte')
let now = 1
const attempt = async (t, f) => { if (part && part !== now) return; try { await f() } catch (e) { log(false, `${t}: ${e.stack ?? e}`) } }

const device = async (name, keep) => {
    if (!keep) await new Promise(ok => { const r = indexedDB.deleteDatabase(`prueba-${name}`); r.onsuccess = r.onerror = r.onblocked = ok })
    const f = document.createElement('iframe')
    f.hidden = true
    const ready = new Promise(ok => addEventListener('message', function g(e) { if (e.source === f.contentWindow) { removeEventListener('message', g); ok() } }))
    f.src = `device.html#${name}`
    document.body.append(f)
    await ready
    return f.contentWindow.L
}

const A = await device('a'), B = await device('b'), C = await device('c')
const { sample } = A
const have = async n => (await fetch(`samples/${encodeURIComponent(n)}`, { method: 'HEAD' })).ok // make_samples.py no siempre puede crearlos todos
const want = { // archivo: [formato, título, autor, mínimo de secciones, entradas de índice]
    'quijote.epub': ['epub', 'Don Quijote EPUB', 'Miguel de Cervantes', 3, 3], 'quijote.fb2': ['fb2', 'Quijote FB2', 'Miguel de Cervantes', 3, 3],
    'quijote.fb2.zip': ['fbz', 'Quijote FB2', 'Miguel de Cervantes', 3, 3], 'quijote.mobi': ['mobi', 'Quijote MOBI', 'Miguel de Cervantes', 3, null],
    'quijote.pdf': ['pdf', 'Quijote HTML', null, 2, null], 'DjVu3Spec.djvu': ['djvu', 'DjVu3Spec', '', 50, null], 'quijote.docx': ['docx', 'Quijote DOCX', 'Miguel de Cervantes', 3, 3],
    'quijote.doc': ['doc', 'Quijote DOC', 'Miguel de Cervantes', 3, 3], 'ayuda.chm': ['chm', 'Ayuda de prueba', '', 3, 2],
    'quijote.odt': ['odt', 'Quijote ODT', 'Miguel de Cervantes', 3, 3], 'quijote.rtf': ['rtf', 'Quijote RTF', 'Miguel de Cervantes', 3, 3], 'quijote.html': ['html', 'Quijote HTML', 'Miguel de Cervantes', 3, 3],
    'quijote.md': ['md', 'quijote', '', 3, 1], 'Cervantes - Quijote TXT.txt': ['txt', 'Quijote TXT', 'Cervantes', 3, 3],
    'comic.cbz': ['cbz', 'comic', '', 5, 5], 'comic.cbr': ['cbr', 'comic', '', 5, 5], 'comic.cb7': ['cb7', 'comic', '', 5, 5], 'comic.cbt': ['cbt', 'comic', '', 5, 5],
}
for (const [name, [format, title, author, min, toc]] of Object.entries(want)) await attempt(name, async () => {
    if (!await have(name)) return
    const file = await sample(name)
    const { book } = await A.books.importFile(file)
    eq([book.format, book.title], [format, title], `${name}: formato y título`)
    if (author != null) eq(book.author, author, `${name}: autor`)
    const b = await A.formats.openBook(file, format)
    log(b.sections.length >= min, `${name}: ${b.sections.length} secciones`)
    if (toc != null) eq(b.toc?.length, toc, `${name}: índice`)
    const s = b.sections[0], src = await s.load()
    log(!!(src?.src ?? src), `${name}: carga la primera sección`)
    if (s.createDocument && !/^cb/.test(format)) { const t = (await s.createDocument()).body?.textContent ?? ''; const all = (await Promise.all(b.sections.map(async x => (await x.createDocument()).documentElement.textContent))).join(''); log(/lugar de la Mancha/.test(all) && /salpicón|— 你好/.test(all), `${name}: texto y acentos`) }
    if (s.getText) { const t = await b.sections[1].getText(); log(t.length > 40, `${name}: texto para buscar`) }
    if (s.getThumb) log((await s.getThumb()).size > 100, `${name}: miniatura`)
    b.destroy?.()
})
now = 2
if (part === 2) for (const n of Object.keys(want)) if (await have(n)) await A.books.importFile(await sample(n)) // lo que dejaba la parte 1
await attempt('DOC y CHM', async () => {
    if (await have('quijote.doc')) {
        const d = await (await A.formats.openBook(await sample('quijote.doc'), 'doc')).sections[1].createDocument(), one = await (await A.formats.openBook(await sample('quijote.doc'), 'doc')).sections[0].createDocument()
        const half = (await sample('quijote.doc')).slice(0, 40000)
        try { await A.formats.openBook(new File([half], 'x.doc'), 'doc'); log(false, 'DOC a medias') } catch (e) { log(/dañado/.test(e.message), 'DOC: explica que el archivo está dañado', e.message) }
        eq([one.querySelector('b').textContent, one.querySelector('i').textContent, one.querySelector('small').textContent.trim()], ['no quiero', 'tiempo', '(Nota sobre el hidalgo.)'], 'DOC: negrita, cursiva y notas')
        eq([[...d.querySelectorAll('li')].map(x => [x.className, x.textContent]), [...d.querySelectorAll('body > table td')].map(x => x.textContent), d.querySelector('a').href, d.querySelectorAll('img').length], [[['n', 'Primero'], ['n', 'Segundo'], ['', 'Viñeta']], ['A1', 'B1', 'A2', 'B2'], 'https://example.org/pagina', 1], 'DOC: listas, tablas, enlaces e imágenes')
    }
    if (await have('ayuda.chm')) {
        const raw = new Uint8Array(await (await sample('ayuda.chm')).arrayBuffer()), t = performance.now()
        for (let k = 0; k < 40; k++) {
            const c = raw.slice(0, k % 2 ? raw.length : raw.length * k / 40)
            for (let j = 0; j < 12; j++) c[(k * 7919 + j * 104729) % c.length] = (k * 31 + j * 17) % 256
            try { (await A.formats.openBook(new File([c], 'x.chm'), 'chm')).sections.forEach(s => s.createDocument()) } catch { /* lo que importa es que termine */ }
        }
        log(performance.now() - t < 20000, 'CHM: los archivos dañados no lo atascan')
        const b = await A.formats.openBook(await sample('ayuda.chm'), 'chm'), d = await b.sections[1].createDocument(), href = b.sections[0].resolveHref(b.sections[0].createDocument().querySelector('a').getAttribute('href'))
        eq([b.toc.map(x => [x.label, x.subitems?.length ?? 0]), d.querySelectorAll('p').length, d.querySelectorAll('img[src^=data]').length], [[['Inicio', 0], ['Capítulo dos', 1]], 3000, 1], 'CHM: índice con subcapítulos, texto comprimido e imágenes')
        const to = b.resolveHref(href)
        eq([to.index, to.anchor(d).textContent], [1, 'Párrafo 2990 con eñe'], 'CHM: los enlaces entre páginas funcionan')
    }
})
await attempt('duplicados', async () => { const r = await A.books.importFile(await sample('quijote.epub')); eq(r.duplicate, true, 'reconoce duplicados') })
await attempt('libros en zip', async () => { const r = await A.books.importFiles([await sample('quijote.fb2.zip'), new File(['x'], 'nada.xyz')]); eq([r.failed.length], [1], 'rechaza formatos desconocidos sin detener el resto') })

await attempt('mezcla', async () => {
    const m = A.engine.merge
    const x = { id: '1', u: 5, pu: 1, title: 'nuevo', progress: 0.1 }, y = { id: '1', u: 2, pu: 9, title: 'viejo', progress: 0.8 }
    for (const [a, b] of [[x, y], [y, x]]) eq([m('books', a, b).title, m('books', a, b).progress], ['nuevo', 0.8], 'mezcla título y posición por separado')
    eq(m('books', x, { id: '1', u: 9, del: true }).del, true, 'el borrado más reciente gana')
    eq(m('books', x, { ...x }) === x, true, 'sin cambios no se reescribe')
})
const dav = { url: `http://localhost:${+location.port + 1}/${Date.now()}${part || ''}`, user: 'prueba', pass: 'prueba' }
await fetch(dav.url + '/', { method: 'MKCOL', headers: { Authorization: 'Basic ' + btoa('prueba:prueba') } })
await attempt('sincronización', async () => {
    const [da, dbb] = [new A.WebDAV(dav), new B.WebDAV(dav)]
    const id = (await A.db.live('books')).find(b => b.format === 'epub').id
    await A.db.put('annotations', { id: 'n1', book: id, type: 'quote', text: 'cita', note: 'ñ', cfi: 'epubcfi(/6/2!/4)', created: 1 })
    await A.books.savePosition(id, { progress: 0.4, cfi: 'x' })
    let r = await A.engine.sync(da, { uploadAll: true }); eq(r.errors, [], 'A sube todo')
    r = await B.engine.sync(dbb); eq(r.errors, [], 'B sincroniza')
    eq((await B.db.live('books')).length, (await A.db.live('books')).length, 'B recibe el catálogo completo')
    eq((await B.db.live('annotations'))[0]?.note, 'ñ', 'B recibe citas y notas')
    eq((await B.db.keys('files')).length, 0, 'B no descarga archivos sin pedirlo')
    log((await B.db.keys('covers')).length > 3, 'B recibe portadas')
    const b = await B.db.get('books', id)
    await B.engine.download(dbb, b)
    eq((await B.db.get('files', id)).size, b.size, 'B descarga un libro íntegro')
    await B.books.savePosition(id, { progress: 0.9, cfi: 'y' })
    await A.books.update(id, { fav: true })
    await B.engine.sync(dbb); await A.engine.sync(da); await B.engine.sync(dbb)
    await da.put('state/roto.json', new TextEncoder().encode('{"books":[{'))
    r = await B.engine.sync(dbb); eq(r.errors.length, 1, 'un estado a medias de otro dispositivo se avisa y no detiene la sincronización'); await da.del('state/roto.json')
    for (const [n, d] of [['A', A], ['B', B]]) { const x = await d.db.get('books', id); eq([x.fav, x.progress], [true, 0.9], `${n} converge tras cambios cruzados`) }
    await B.books.destroyBook(id); await B.engine.sync(dbb); await A.engine.sync(da)
    eq([(await A.db.get('books', id)).del, await A.db.get('files', id), (await A.db.live('annotations')).length, (await da.list('books')).some(x => x.name.startsWith(id))], [true, undefined, 0, false].map(x => x), 'el borrado llega a A y al servidor')
    try { await new A.WebDAV({ ...dav, pass: 'mal' }).init(); log(false, 'clave incorrecta') } catch (e) { log(/rechazó/.test(e.message) && e.denied, 'avisa si la clave es incorrecta') }
})
await attempt('dispositivo y nube', async () => {
    const url = `${dav.url}-n`
    await fetch(url + '/', { method: 'MKCOL', headers: { Authorization: 'Basic ' + btoa('prueba:prueba') } })
    const F = await device('f'), G = await device('g'), f = new F.WebDAV({ ...dav, url }), g = new G.WebDAV({ ...dav, url })
    const [e, m, c] = (await Promise.all(['quijote.epub', 'quijote.md', 'comic.cbz'].map(async n => F.books.importFile(await F.sample(n))))).map(r => r.book)
    const at = async (D, b) => D.cloud.placeOf(b, !!await D.db.get('files', b.id), await D.cloud.remoteBooks())
    const where = async b => [await at(F, b), await at(G, b)]
    await F.engine.sync(f); await G.engine.sync(g)
    eq([(await G.db.live('books')).length, await where(e)], [3, ['here', 'away']], 'nube: el catálogo llega sin subir archivos')
    eq(await F.cloud.transfer(f, 'up', [e]), [], 'nube: sube el elegido'); await F.engine.sync(f); await G.engine.sync(g)
    eq([await where(e), await where(m)], [['both', 'cloud'], ['here', 'away']], 'nube: cada dispositivo sabe dónde está')
    eq(await F.cloud.transfer(f, 'move', [e]), [], 'nube: deja solo en la nube')
    eq(await where(e), ['cloud', 'cloud'], 'nube: libera el dispositivo')
    eq(await G.cloud.transfer(g, 'only', [e]), [], 'nube: pasa de la nube al dispositivo')
    await G.engine.sync(g); await F.engine.sync(f)
    eq([await where(e), (await G.db.get('files', e.id)).size], [['away', 'both'].map((x, i) => i ? 'here' : x), e.size], 'nube: el libro cambia de dispositivo')
    await G.engine.sync(g, { uploadAll: true })
    eq(await at(G, e), 'here', 'nube: lo quitado a mano no vuelve a subirse')
    await G.cloud.transfer(g, 'ask', [m]); await G.engine.sync(g); await F.engine.sync(f); await G.engine.sync(g)
    eq([await where(m), await G.db.get('local', 'asked')], [['both', 'both'], []], 'nube: un libro pedido llega solo')
    // si la nube guarda el archivo cortado, el de aquí no se toca
    const real = f.put.bind(f); f.put = (p, b) => real(p, p.startsWith('books/') ? b.slice(0, 100) : b)
    const bad = await F.cloud.transfer(f, 'move', [c])
    eq([bad.length, !!await F.db.get('files', c.id)], [1, true], 'nube: no borra el original si la subida quedó incompleta')
    f.put = real
    f.del = () => Promise.reject(new Error('sin conexión'))
    eq([(await F.cloud.transfer(f, 'only', [m])).length, await at(F, m), (await F.db.get('books', m.id)).cloud], [1, 'both', true], 'nube: si falla el borrado, nada cambia')
    await F.db.put('books', { ...c, id: 'cap', manga: 'x' }); await F.db.set('files', 'cap', await F.db.get('files', c.id))
    delete f.del
    await F.engine.sync(f, { uploadAll: true })
    eq((await F.cloud.remoteBooks()).has('cap'), false, 'nube: el manga no se sube solo')
})
await attempt('copia de seguridad', async () => {
    const W = document.querySelectorAll('iframe')[0].contentWindow
    let blob
    const orig = W.URL.createObjectURL
    W.URL.createObjectURL = b => { if (b.type === 'application/zip') blob = b; return orig.call(W.URL, b) }
    W.HTMLAnchorElement.prototype.click = () => {}
    await A.backup.exportBackup(true)
    W.URL.createObjectURL = orig
    const r = await C.backup.importBackup(new File([blob], 'c.zip'))
    eq([r.books, r.files], [(await A.db.live('books')).length, (await A.db.keys('files')).length], 'otro dispositivo recupera la copia completa')
})
now = 3
await attempt('Google Drive', async () => {
    const D = await device('d'), E = await device('e'), fake = fakeDrive()
    for (const f of [...document.querySelectorAll('iframe')].slice(-2)) { const real = f.contentWindow.fetch.bind(f.contentWindow); f.contentWindow.fetch = (u, o) => /googleapis/.test(u) ? fake(u, o) : real(u, o) }
    const code = await D.drive.requestCode('c')
    const refreshToken = await D.drive.waitForToken({ clientId: 'c', clientSecret: 's', code, cancelled: () => false })
    eq([code.user_code, refreshToken], ['ABCD-EFGH', 'r1'], 'Drive: autorización por código')
    for (const n of ['quijote.epub', 'quijote.md', 'comic.cbz']) await D.books.importFile(await D.sample(n))
    const cfg = { clientId: 'c', clientSecret: 's', refreshToken }
    const d = new D.drive.Drive(cfg), e = new E.drive.Drive(cfg)
    eq((await D.engine.sync(d, { uploadAll: true })).errors, [], 'Drive: sube libros, portadas y estado')
    eq((await E.engine.sync(e, { allBooks: true })).errors, [], 'Drive: el otro dispositivo sincroniza')
    eq([(await E.db.live('books')).length, (await E.db.keys('files')).length], [3, 3], 'Drive: recibe catálogo y archivos')
    const id = (await E.db.live('books'))[0].id
    await E.books.update(id, { fav: true }); await E.engine.sync(e); await D.engine.sync(d)
    eq((await D.db.get('books', id)).fav, true, 'Drive: los cambios vuelven')
    await D.books.destroyBook(id); await D.engine.sync(d)
    eq((await d.list('books')).length, 2, 'Drive: borra el archivo remoto')
    try { await new D.drive.Drive({ ...cfg, refreshToken: 'x' }).init(); log(false, 'Drive: acceso caducado') } catch (x) { log(/caducó/.test(x.message), 'Drive: avisa si el acceso caducó') }
})
await attempt('manga', async () => {
    const fake = fakeSuwayomi(A.win), s = new A.Suwayomi({ url: `${SUWAYOMI}/` })
    await s.check()
    await s.addRepo('https://repo.test/index.min.json')
    eq((await s.repos()).map(r => r.name), ['Repo de prueba'], 'manga: añade un repositorio')
    eq((await s.extensions(true)).map(e => [e.id, e.installed]), [['prueba.fuente', false]], 'manga: lista las extensiones')
    await s.install('prueba.fuente')
    const [src] = await s.sources()
    eq(src.id, '9007199254740993', 'manga: conserva el id de la fuente entero')
    const { items, more } = await s.browse(src.id, { type: 'popular', page: 1 })
    eq([items[0].title, more], ['La espada de papel', true], 'manga: explora la fuente')
    const d = await s.details(src.id, items[0]), first = d.chapters.find(c => c.number === 1)
    eq([d.chapters.length, first.name, first.date], [3, 'Capítulo 1', 1700000000000], 'manga: ficha y capítulos')
    const cbz = () => s.chapter(src.id, items[0], first).then(b => new A.win.File([b], 'capitulo.cbz'))
    const a = await A.books.importFile(await cbz()), again = await A.books.importFile(await cbz())
    eq([a.book.format, again.duplicate], ['cbz', true], 'manga: el mismo capítulo da siempre el mismo libro')
    eq((await A.formats.openBook(await cbz(), 'cbz')).sections.length, 3, 'manga: el capítulo tiene todas sus páginas')
    const f = A.filters.editable(await s.filters(src.id))
    eq([f.map(x => x.type), A.filters.changes(f)], [['header', 'select', 'sort', 'group'], []], 'manga: lee los filtros de la fuente')
    f[1].value = 1; f[2].value = { index: 1, ascending: false }; f[3].filters[1].value = 2
    eq((await s.browse(src.id, { type: 'search', page: 1, filters: A.filters.changes(f) })).items[0].title, 'Otra historia', 'manga: busca con filtros')
    eq(/filters:.*\](?=\})/.exec(fake.calls.at(-1))[0], 'filters:[{position:1,selectState:1},{position:2,sortState:{index:1,ascending:false}},{position:3,groupChange:{position:1,triState:EXCLUDE}}]', 'manga: solo manda los filtros cambiados')
    const p = await s.prefs(src.id)
    eq(p.map(x => [x.at, x.type, x.value]), [[0, 'check', false], [2, 'select', 'a']], 'manga: ajustes de la fuente, sin los ocultos')
    eq([(await s.setPref(src.id, p[0], true))[0].value, (await s.setPref(src.id, p[1], 'b'))[1].value], [true, 'b'], 'manga: cambia los ajustes de la fuente')
    // la web ha cambiado las direcciones de sus capítulos
    await A.db.set('local', 'suwayomi', { url: SUWAYOMI })
    await A.db.put('mangas', { id: 'dir', source: src.id, url: '/m/1', title: 'La espada de papel', chapters: [2, 1].map(n => ({ url: `/antes/${n}`, number: n + 4e-8 })), read: ['/antes/1'] })
    const re = await A.refresh(await A.db.get('mangas', 'dir'))
    eq([re.fresh.map(c => c.number), re.m.read], [[3], ['/antes/1', '/c/1']], 'manga: si la web cambia las direcciones, lo leído sigue leído')
    const n = fake.state.chapters
    fake.state.chapters = 0
    try { await A.refresh(await A.db.get('mangas', 'dir')); log(false, 'manga: respuesta sin capítulos') } catch (x) { eq([/ningún capítulo/.test(x.message), (await A.db.get('mangas', 'dir')).chapters.length > 0], [true, true], 'manga: una respuesta vacía no borra los capítulos') }
    fake.state.chapters = n
    await A.db.del('mangas', 'dir')
    fake.state.down = true
    try { await s.check(); log(false, 'manga: servidor apagado') } catch (e) { log(/Suwayomi/.test(e.message), 'manga: explica que el servidor no responde') }

    await A.db.put('mangas', { id: 'm1', source: src.id, url: '/m/1', title: 'La espada de papel', read: ['/c/1'] })
    const [da, dbb] = [new A.WebDAV(dav), new B.WebDAV(dav)]
    await A.engine.sync(da); await B.engine.sync(dbb)
    eq((await B.db.live('mangas')).map(m => m.read), [['/c/1']], 'manga: la lista y lo leído se sincronizan')
    await B.db.tombstone('mangas', 'm1'); await B.engine.sync(dbb); await A.engine.sync(da)
    eq((await A.db.live('mangas')).length, 0, 'manga: dejar de seguir se sincroniza')
})
await attempt('categorías y cambio de fuente', async () => {
    const G = await device('cf'), ch = (p, ...n) => n.map(x => ({ url: `/${p}${x}`, name: `Capítulo ${x}`, number: x })), get = id => G.db.get('mangas', id)
    await G.db.put('mangas', { id: 'a:/x', source: 'a', url: '/x', title: 'X', added: 5, dir: 'ltr', cats: ['Uno'], track: { id: 9 }, chapters: [...ch('v', 5, 4, 3, 2, 1), { url: '/extra', name: 'Especial: Año Nuevo', number: -1 }], read: ['/v1', '/v2', '/v5', '/extra'] })
    await G.db.put('mangas', { id: 'a:/y', source: 'a', url: '/y', title: 'Y', chapters: [], read: [] })
    G.cats.addCats(['Uno', 'Dos'])
    await G.cats.setCat('a:/y', 'Uno', true); await G.cats.renameCat('Uno', 'Primera')
    eq([G.cats.catNames(await G.db.live('mangas')), (await get('a:/y')).cats], [['Primera', 'Dos'], ['Primera']], 'categorías: cambia el nombre en todos y conserva el orden')
    await G.cats.removeCat('Primera')
    eq([G.cats.catNames(await G.db.live('mangas')), (await G.db.live('mangas')).length], [['Dos'], 2], 'categorías: quitarla no quita los mangas')
    await G.cats.setCat('a:/x', 'Dos', true)
    await G.db.put('books', { id: 'b3', title: 'c3', manga: 'a:/x', chapter: '/v3', progress: 0.4 }); await G.db.put('books', { id: 'b4', title: 'c4', manga: 'a:/x', chapter: '/v4', done: true })
    // la fuente nueva parte el capítulo 2, no tiene el 4 y repite el 5 con otro grupo
    const chapters = [...ch('n', 6, 5), { url: '/n5b', name: 'Capítulo 5 (otro)', number: 5 }, ...ch('n', 3, 2, 1.5, 1), { url: '/esp', name: 'Especial - año nuevo', number: -1 }]
    const n = await G.migrate.migrate(await get('a:/x'), { source: 'b', url: '/z', title: 'X', sourceName: 'Otra' }, { title: 'X (nueva)', chapters })
    eq(n.read.toSorted(), ['/esp', '/n1', '/n1.5', '/n2', '/n5', '/n5b'], 'cambio de fuente: reconoce lo leído por número o por nombre')
    eq([n.id, n.sourceName, n.added, n.dir, n.cats, n.track], ['b:/z', 'Otra', 5, 'ltr', ['Dos'], { id: 9 }], 'cambio de fuente: conserva categorías, AniList y sentido')
    eq([(await get('a:/x')).del, (await G.db.get('books', 'b3')).chapter, (await G.db.get('books', 'b3')).progress, (await G.db.get('books', 'b4')).manga], [true, '/n3', 0.4, 'a:/x'], 'cambio de fuente: lo descargado sigue a su capítulo')
})
await attempt('capítulos entre dispositivos', async () => {
    const P = await device('pc'), T = await device('tel'), fake = fakeSuwayomi(P.win), dav = { url: `http://${location.hostname}:${+location.port + 1}/reparto-${Date.now()}`, user: 'prueba', pass: 'prueba' }
    const [dp, dt] = [new P.WebDAV(dav), new T.WebDAV(dav)], sync = async () => { await P.engine.sync(dp); await T.engine.sync(dt); await P.engine.sync(dp) }
    await P.db.set('local', 'suwayomi', { url: SUWAYOMI })
    Object.assign(fake.state, { installed: true, chapters: 2 })
    const src = (await new P.Suwayomi({ url: SUWAYOMI }).sources())[0]
    await P.db.put('mangas', { id: 'r', source: src.id, url: '/m/1', title: 'La espada de papel', chapters: [], read: [], cats: ['Mía'] })
    await P.refresh(await P.db.get('mangas', 'r'))
    await sync(); await T.update.arrived()
    // el móvil lee mientras el ordenador encuentra un capítulo, y lo guarda después
    const t = await T.db.get('mangas', 'r')
    await T.db.put('mangas', { ...t, read: [t.chapters[1].url] })
    await new Promise(r => setTimeout(r, 5))
    fake.state.chapters = 3
    const r = await P.refresh(await P.db.get('mangas', 'r'))
    await sync()
    const both = [await P.db.get('mangas', 'r'), await T.db.get('mangas', 'r')]
    eq([r.fresh.length, both.map(m => [m.chapters.length, m.read.length, m.news.length])], [1, [[3, 1, 1], [3, 1, 1]]], 'reparto: lo que encuentra el ordenador no pisa lo leído en el móvil')
    const found = await T.update.arrived()
    eq([found?.map(f => f.fresh.map(c => c.url)), await T.update.arrived() ?? null, await P.update.arrived() ?? null], [[[r.fresh[0].url]], null, null], 'reparto: el móvil se entera una sola vez, y el ordenador ya lo sabía')
    const file = async () => JSON.parse(new TextDecoder().decode(await dt.get(T.engine.NEWS))).items
    eq((await file()).map(x => [x.id, x.url, x.title, x.hidden]), [['r', r.fresh[0].url, 'La espada de papel', false]], 'reparto: deja las novedades en la nube para avisar con la app cerrada')
    const { cu } = await P.db.get('mangas', 'r'); await P.refresh(await P.db.get('mangas', 'r'))
    eq((await P.db.get('mangas', 'r')).cu, cu, 'reparto: si no hay cambios no se vuelve a subir')
    P.hide.hideCat('Mía', true); await P.db.put('prefs', { id: 'manga', value: P.prefs.manga }); await P.engine.sync(dp)
    eq((await file())[0].hidden, true, 'reparto: las novedades dicen si el manga está oculto')
    await T.db.put('mangas', { ...await T.db.get('mangas', 'r'), read: both[1].chapters.map(c => c.url) }); await T.engine.sync(dt)
    eq(await file(), [], 'reparto: lo leído deja de ser novedad')
    const M = T.engine.merge, x = { id: 1, u: 1, chapters: [1] }, y = { id: 1, u: 2, chapters: [1, 2] }
    eq([M('mangas', x, y), M('mangas', y, x) === y, M('mangas', { ...x, cu: 5 }, { id: 1, u: 9, del: true }).del], [y, true, true], 'reparto: se entiende con versiones anteriores y con los borrados')
})
await attempt('motor del ordenador', async () => {
    const O = await device('motor'), s = window.motor, { motor, mangaEngine: E, win, saveLocal } = O, fake = fakeSuwayomi(win)
    const real = win.setTimeout, timers = [] // los de minutos no se esperan: se guardan para lanzarlos aquí
    win.setTimeout = (f, ms, ...a) => ms >= 60000 ? -timers.push({ f, ms }) : real.call(win, f, ms, ...a)
    const clear = win.clearTimeout; win.clearTimeout = id => id < 0 ? void delete timers[-id - 1] : clear.call(win, id)
    const pending = () => timers.filter(Boolean).map(t => t.ms / 60000), fire = async () => { const list = timers.filter(Boolean); timers.length = 0; for (const t of list) await t.f(); await new Promise(r => real.call(win, r, 20)) }
    eq([await E.engine(), s.starts], [null, 0], 'motor: sin preparar no hay motor')
    const seen = [], off = motor.onDownload(p => seen.push(p && p.done))
    await motor.install(); off()
    eq([seen.length, seen[0], seen.at(-2), seen.at(-1)], [12, 0, 232065950, null], 'motor: cuenta cómo va la descarga')
    const e = await E.engine()
    eq([e instanceof motor.Motor, s.starts, pending()], [true, 0, []], 'motor: preparado, pero apagado hasta que hace falta')
    fake.state.installed = true
    const [a, b] = await Promise.all([e.sources(), e.check()])
    eq([a.length, b.name, s.starts, pending()], [1, 'Suwayomi', 1, [5]], 'motor: se enciende una sola vez con la primera petición y cuenta cinco minutos')
    let go; const fetch = win.fetch; win.fetch = async (...x) => { await new Promise(r => go = r); return fetch(...x) }
    const long = e.check(); while (!go) await new Promise(r => setTimeout(r, 10))
    eq(pending(), [], 'motor: no se apaga con una petición en marcha'); win.fetch = fetch; go(); await long
    await fire(); eq([s.running, s.stops, pending()], [false, 1, []], 'motor: se apaga solo')
    await e.check(); eq([s.starts, s.running], [2, true], 'motor: vuelve a encenderse solo')
    s.running = false
    eq([(await e.check()).name, s.starts], ['Suwayomi', 3], 'motor: si se cierra de golpe, lo enciende y repite la petición')
    await saveLocal({ motorOn: 'always' }); motor.rest(); await e.check()
    eq(pending(), [], 'motor: encendido siempre, no se apaga')
    await motor.stop(); await e.init(); eq(s.running, true, 'motor: encendido siempre, arranca con Lumbre')
    await saveLocal({ motorOn: 'auto' }); motor.rest(); eq(pending(), [5], 'motor: al volver a «al usar Manga» cuenta otra vez')
    await fire(); await e.init(); eq(s.running, false, 'motor: al abrir Lumbre no se enciende')
    s.fail = 'no arranca'
    try { await e.check(); log(false, 'motor: fallo al encender') } catch (x) { eq([String(x), pending()], ['no arranca', []], 'motor: cuenta por qué no se enciende') }
    s.fail = null; await e.check()
    await motor.remove(); E.resetEngine(); eq([s.installed, s.running, await E.engine()], [false, false, null], 'motor: se puede quitar')
    s.slow = 20; const half = motor.install().catch(String); setTimeout(motor.cancel, 60)
    eq([await half, motor.downloading()], ['cancelado', null], 'motor: se puede cancelar la descarga')
})
await attempt('categorías ocultas', async () => {
    const O = await device('oc'), { hide, cats, db } = O, titles = async () => (await hide.shownBooks(await db.live('books'))).map(b => b.title).toSorted()
    const mangas = async () => (await db.live('mangas')).filter(hide.shown).map(m => m.id)
    cats.addCats(['Una', 'Dos', 'Tres'])
    await db.put('mangas', { id: 'a:/v', source: 'a', url: '/v', title: 'Visible', cats: ['Una'], chapters: [], read: [] })
    await db.put('mangas', { id: 'a:/o', source: 'a', url: '/o', title: 'Oculto', cats: ['Una', 'Dos'], chapters: [{ url: '/1', name: '1', number: 1 }, { url: '/2', name: '2', number: 2 }], read: [] })
    for (const [id, title, manga, chapter] of [['l', 'Libro'], ['v', 'Visible 1', 'a:/v', '/1'], ['o1', 'Oculto 1', 'a:/o', '/1'], ['o2', 'Oculto 2', 'a:/o', '/2']]) await db.put('books', { id, title, manga, chapter })
    hide.hideCat('Dos', true)
    eq([await mangas(), await titles()], [['a:/v'], ['Libro', 'Visible 1']], 'ocultas: esconde el manga, aunque esté en otra categoría, y sus capítulos')
    await cats.renameCat('Dos', 'Secreta')
    eq([await mangas(), cats.catNames(await db.live('mangas')), O.prefs.manga.hidden], [['a:/v'], ['Una', 'Secreta', 'Tres'], ['Secreta']], 'ocultas: sigue oculta al cambiarle el nombre')
    await hide.setPin('1234')
    eq([await hide.open('4321'), hide.isOpen(), await hide.open(), await hide.open('1234'), (await mangas()).length, (await titles()).length], [false, false, false, true, 2, 4], 'ocultas: solo se abren con su PIN')
    eq(JSON.stringify(O.prefs.manga).includes('1234'), false, 'ocultas: el PIN no se guarda a la vista')
    let locked = 0
    hide.onLock(() => locked++); hide.lock(); hide.lock()
    eq([locked, await mangas()], [1, ['a:/v']], 'ocultas: se vuelven a cerrar')
    // en la fuente nueva no está el capítulo 2: lo descargado se queda sin manga, pero no a la vista
    await O.migrate.migrate(await db.get('mangas', 'a:/o'), { source: 'b', url: '/o', title: 'Oculto' }, { title: 'Oculto', chapters: [{ url: '/n1', name: '1', number: 1 }] })
    eq([await mangas(), await titles()], [['a:/v'], ['Libro', 'Visible 1']], 'ocultas: al cambiar de fuente todo sigue oculto')
    const at = await hide.forgot(1000)
    eq([at, await hide.forgot(at - 1), hide.hasPin(), await hide.forgot(at), hide.hasPin()], [1000 + 24 * 3600000, at, true, 0, false], 'ocultas: un PIN olvidado se quita tras un día')
    await hide.setPin('1234'); await hide.forgot(1000); await hide.open('1234')
    eq(await db.get('local', 'pinReset') ?? null, null, 'ocultas: el PIN correcto anula la espera')
    hide.lock(); await cats.removeCat('Secreta')
    eq([(await mangas()).length, O.prefs.manga.hidden], [2, []], 'ocultas: al quitar la categoría se vuelven a ver')
})
await attempt('AniList', async () => {
    const f = fakeAniList(C.win), a = C.anilist, get = () => C.db.get('mangas', 't')
    a.setGap(0)
    try { await a.connect('123', 'malo'); log(false, 'AniList: código incorrecto') } catch (e) { log(e.expired, 'AniList: rechaza un código incorrecto') }
    eq((await a.connect('123', ' codigo-de-prueba\n')).name, 'prueba', 'AniList: conecta')
    const chapters = [6, 5, 4.5, 4, 3, 2, 1].map(n => ({ url: `/${n}`, number: n })).concat({ url: '/x', number: -1 })
    await C.db.put('mangas', { id: 't', title: 'La Espada de Papel', chapters, read: ['/1', '/2', '/x'] })
    await C.db.put('mangas', { id: 'z', title: 'Desconocido', chapters: [], read: [] })
    eq(await a.linkAll(), { linked: 1, unsure: ['Desconocido'] }, 'AniList: enlaza solo lo que coincide')
    eq([f.saves, (await get()).track.id], [[[11, 2, 'CURRENT']], 11], 'AniList: sube lo leído')
    f.list.set(11, { progress: 4, status: 'CURRENT' }); await a.sync()
    eq([(await get()).read.toSorted(), f.saves.length], [['/1', '/2', '/3', '/4', '/x'], 1], 'AniList: recibe lo leído en otra app')
    await C.db.put('mangas', { ...await get(), read: ['/1'] }); await a.sync()
    eq([(await get()).read, f.list.get(11).progress], [['/1'], 4], 'AniList: marcar como no leído no se deshace ni rebaja AniList')
    await C.db.put('mangas', { ...await get(), read: ['/1', '/4.5', '/5', '/6'] }); await a.sync()
    eq(f.list.get(11), { progress: 6, status: 'COMPLETED' }, 'AniList: completa al llegar al último capítulo')
    f.state.expired = true
    try { await a.sync(); log(false, 'AniList: acceso caducado') } catch { eq((await a.account()).expired, true, 'AniList: avisa si el acceso caducó') }
    eq((await C.db.live('prefs')).some(p => JSON.stringify(p).includes('codigo-de-prueba')), false, 'AniList: el acceso no se sincroniza')
})
await attempt('copia de Mihon', async () => {
    const M = await device('m'), f = await fakeMihon(), id = `${BIG}:/m/1`
    eq([await M.mihon.isMihon(f), await M.mihon.isMihon(new File(['PK'], 'a.zip'))], [true, false], 'Mihon: reconoce su copia')
    let r = await M.mihon.importMihon(f)
    eq([r.added, r.merged, r.read], [2, 0, 2], 'Mihon: añade la biblioteca y omite el historial suelto')
    const m = await M.db.get('mangas', id)
    eq([m.source, m.title, m.author, m.genres, m.status, m.sourceName, m.dir, m.added], [String(BIG), 'La espada ñ', 'Autora', ['Acción', 'Drama'], 'En publicación', 'Fuente grande', 'strip', 16e11], 'Mihon: datos del manga')
    eq(m.chapters, [{ url: '/c/11', name: 'Capítulo 11', number: 11, date: 17e11 + 11, memo: '{"k":1}' }, { url: '/c/10.1', name: 'Capítulo 10.1', number: 10.1, date: 17e11 + 10, group: 'Grupo' }, { url: '/c/1', name: 'Capítulo 1', number: 1, date: 17e11 + 1 }], 'Mihon: capítulos, del más nuevo al más antiguo')
    eq([m.read.toSorted(), m.track], [['/c/1', '/c/10.1'], { id: 11, title: 'Kami no Ken', sent: 0, seen: 0 }], 'Mihon: lo leído y el enlace con AniList')
    eq([m.cats, M.cats.catNames([])], [['Pendientes', 'Leyendo'], ['Leyendo', 'Pendientes']], 'Mihon: categorías, en su orden')
    eq(!!await M.db.get('mangas', '-7:/m/3'), true, 'Mihon: identificadores negativos')
    eq([r.repos.map(x => x.url), r.sources.map(x => x.name)], [['https://repo.test/index.min.json', 'https://viejo.test/repo/index.min.json'], ['Fuente grande']], 'Mihon: repositorios y fuentes, sin añadirlos')
    await M.db.put('mangas', { ...m, read: ['/c/11'], dir: 'ltr' })
    r = await M.mihon.importMihon(f)
    const again = await M.db.get('mangas', id)
    eq([r.added, r.merged, again.read.length, again.dir], [0, 2, 3, 'ltr'], 'Mihon: al repetir suma lo leído y respeta lo de aquí')
    try { await M.mihon.importMihon(new File([(await f.arrayBuffer()).slice(0, 200)], 'x.tachibk')); log(false, 'Mihon: copia dañada') } catch (e) { log(/dañado/.test(e.message), 'Mihon: avisa si la copia está dañada') }
})
await attempt('previsión de capítulos', async () => {
    const now = new Date(2026, 5, 15, 12).getTime()
    const f = (gaps, ago, status) => { let t = now - ago * DAY; const chapters = [{ date: t }]; for (const g of gaps) chapters.push({ date: t -= g * DAY }); return forecast({ chapters, status }, now) }
    const when = x => [6 * HOUR, DAY, 7 * DAY, 28 * DAY].findIndex(g => due(x, now - g, now))
    const a = f([7, 7, 8, 6, 7], 2)
    eq([a.every, Math.round((a.next - now) / DAY), when(a)], [7, 5, 2], 'previsión: semanal, sin prisa hasta que toque')
    eq(when(f([7, 7, 7], 7)), 0, 'previsión: el día previsto mira cada 6 horas')
    eq([f([7, 7, 40, 7, 7], 3).every, f([7, 7, 40, 7, 7], 3).average], [7, 7], 'previsión: un parón no cambia el ritmo')
    eq([f([7, 7, 7], 60).paused, f([7, 7, 7], 60).next], [true, undefined], 'previsión: reconoce una serie en pausa')
    eq([when(f([7, 7], 3, 'Terminado')), when(f([5], 2))], [3, 1], 'previsión: terminadas una vez al mes, sin datos una al día')
    eq([due(a, now - 11 * HOUR, now, true), due(a, now - 13 * HOUR, now, true)], [false, true], 'previsión: modo diario, una vez por día')
})
await attempt('base de datos de la versión 0.1', async () => {
    const name = 'prueba-v1'
    const wait = r => new Promise((ok, ko) => { r.onsuccess = () => ok(r.result); r.onerror = () => ko(r.error) })
    await wait(indexedDB.deleteDatabase(name))
    const r = indexedDB.open(name, 1)
    r.onupgradeneeded = () => { for (const s of ['books', 'annotations', 'words', 'prefs']) r.result.createObjectStore(s, { keyPath: 'id' }); for (const s of ['files', 'covers', 'local', 'dicts', 'fonts']) r.result.createObjectStore(s) }
    const old = await wait(r), tx = old.transaction('books', 'readwrite')
    tx.objectStore('books').put({ id: 'x', title: 'Mío', u: 1 })
    await new Promise(ok => { tx.oncomplete = ok })
    old.close()
    const V = await device('v1', true)
    eq([(await V.db.get('books', 'x')).title, await V.db.live('mangas')], ['Mío', []], 'al actualizar conserva la biblioteca de la versión 0.1')
})
await attempt('páginas dobles', async () => {
    await import('/vendor/foliate-js/fixed-layout.js')
    const page = (w, h) => ({ load: () => URL.createObjectURL(new Blob([`<meta name="viewport" content="width=${w}, height=${h}">`], { type: 'text/html' })) })
    for (const [dir, halves] of [['ltr', [null, 0, 1, null]], ['rtl', [null, 0, 1, null]]]) {
        const f = document.createElement('foliate-fxl'), seen = []
        f.style.cssText = 'position:fixed;inset:0;width:300px;height:400px'
        document.body.append(f)
        f.addEventListener('relocate', e => seen.push([e.detail.index, f.half]))
        f.toggleAttribute('split', true)
        f.open({ dir, rendition: { spread: 'none' }, sections: [page(200, 300), page(400, 300), page(200, 300)] })
        for (let i = 0; i < 4; i++) await f.next()
        eq(seen, [[0, halves[0]], [1, halves[1]], [1, halves[2]], [2, halves[3]]], `páginas dobles (${dir}): avanza por mitades`)
        await f.prev(); await f.prev()
        eq(seen.slice(4), [[1, 1], [1, 0]], `páginas dobles (${dir}): retrocede por mitades`)
        f.reveal(0.9)
        eq(f.half, dir === 'ltr' ? 1 : 0, `páginas dobles (${dir}): muestra la mitad de una cita`)
        f.remove()
    }
})
await attempt('paso de página', async () => {
    await import('/vendor/foliate-js/paginator.js')
    for (const [name, dir, css, side] of [['de izquierda a derecha', 'ltr', '', 'left'], ['de derecha a izquierda', 'rtl', '', 'left'], ['vertical', 'rtl', 'writing-mode:vertical-rl', 'top']]) {
        const f = document.createElement('foliate-paginator')
        f.style.cssText = 'position:fixed;inset:0;width:300px;height:400px'
        document.body.append(f)
        f.setAttribute('animated', '')
        let doc
        f.addEventListener('load', e => { doc = e.detail.doc })
        const load = () => URL.createObjectURL(new Blob([`<html dir="${css ? 'ltr' : dir}" style="${css}"><body style="${css}">${'<p>Uno dos tres cuatro cinco seis siete ocho nueve diez.</p>'.repeat(60)}`], { type: 'text/html' }))
        f.open({ dir, sections: [{ load }] })
        await f.goTo({ index: 0, anchor: 0 })
        await new Promise(r => setTimeout(r, 300))
        const at = () => Math.round(f.getContents()[0].doc.defaultView.frameElement.getBoundingClientRect()[side]), sign = dir === 'rtl' && side === 'left' ? 1 : -1
        const from = at(), page = f.page, seen = []
        let on = true
        const watch = () => { seen.push((at() - from) * sign); if (on) requestAnimationFrame(watch) }
        const turn = f.next()
        watch()
        await turn
        on = false
        const moved = (at() - from) * sign
        log(moved > 200 && f.page === page + 1, `paso de página ${name}: avanza una (${moved})`)
        if (!document.hidden) log(seen[0] < moved / 2 && seen.some(x => x > 5 && x < moved - 5) && seen.every((x, i) => !i || x >= seen[i - 1] - 1), `paso de página ${name}: se desliza sin saltos (${seen.slice(0, 6)}…)`)
        await f.prev()
        eq([at(), f.page], [from, page], `paso de página ${name}: vuelve`)
        const again = f.next()
        doc.body.style.paddingBottom = '900px' // como cuando llega una imagen o una letra
        await again
        eq(f.page, page + 1, `paso de página ${name}: avanza aunque el texto se recoloque a la vez`)
        f.remove()
    }
})
eq(A.dictionary.trimEntry('== Español ==\n=== Sustantivo ===\n1 Lugar.\n=== Traducciones ===\ninglés: place\n== Inglés ==\nx', 'es'), [{ head: 'Sustantivo' }, { text: '1 Lugar.' }], 'recorta la entrada del diccionario')
log(!window.HACK && ![...document.querySelectorAll('iframe')].some(f => f.contentWindow.HACK), 'los scripts de los libros no se ejecutan')
const bad = results.filter(r => !r.ok).length
document.title = bad ? `${bad} fallos` : 'Todo bien'
document.body.append(`\n${results.length - bad} de ${results.length} correctas`)
window.finished = true
