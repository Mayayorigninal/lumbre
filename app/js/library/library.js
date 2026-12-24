// Pantalla principal: barra, menú lateral y contenido de cada sección.
import * as db from '../db.js'
import { h, $, icon, iconBtn, sheet, menu, toast, pct, size, promptBox, pushLayer, goBack, closeAll } from '../ui.js'
import { prefs, savePrefs } from '../prefs.js'
import { ACCEPT } from '../formats.js'
import { isAndroid, native } from '../platform.js'
import { importFiles, update } from './books.js'
import { VIEWS } from '../config.js'
import { SECTIONS, SORTS } from './sections.js'
import { coverEl } from './cover.js'
import { bookMenu, editCollections } from './bookmenu.js'
import { quoteCard, exportQuotes } from './quotes.js'
import { wordsView } from '../dictionary.js'
import { syncView, syncState } from '../sync/view.js'
import { settingsView } from '../settings.js'
import { mangaView, mangaTitle, leaveManga } from '../manga/view.js'
import { shownBooks, onLock } from '../manga/hide.js'
import { R } from '../reader/state.js'
import { placesView, PLACES } from './places.js'
import { placeOf, remoteBooks } from '../sync/cloud.js'
import { filesView, leaveExplorer, searchBooks } from './explorer.js'

const root = $('#library')
let cur = 'all', group = null, query = null, openBookAt, gen = 0, leaveGroup, leaveSearch
const sec = () => SECTIONS.find(s => s.id === cur)
const fold = s => (s ?? '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()

const navEl = books => h('nav', { class: 'nav', 'aria-label': 'Secciones' }, SECTIONS.map(s => {
    if (s === '-') return h('hr')
    const list = books.filter(b => !!b.trash === !!s.trash)
    const n = s.filter ? list.filter(s.filter).length : s.group ? new Set(list.flatMap(s.group)).size : 0
    return h('button', { class: s.id === cur ? 'on' : '', 'aria-current': s.id === cur ? 'page' : null, onclick: () => go(s.id) }, icon(s.icon), s.name, n ? h('b', {}, n) : null)
}))
let navLayer
const go = id => { navLayer?.close(); navLayer = null; if (id === 'kids') return kids(); leaveGroup?.(); leaveSearch?.(); leaveExplorer(); leaveManga(); cur = id; group = null; query = null; draw(); $('.main', root).scrollTop = 0 }

const mark = (b, key, others = {}) => update(b.id, { [key]: !b[key], ...others })
const act = (ic, label, on, f, cls = '') => { const x = iconBtn(ic, label, f, `${cls} ${on ? 'on' : ''}`); x.setAttribute('aria-pressed', String(!!on)); return x }
const rowEl = (b, place) => h('article', { class: 'row' }, coverEl(b, { place, onclick: () => openBookAt(b.id) }),
    h('div', { class: 'info' }, h('button', { class: 't', onclick: () => openBookAt(b.id) }, b.title), h('p', { class: 'mut' }, b.author || 'Autor desconocido'),
        b.series && h('p', { class: 'sm mut' }, `${b.series}${b.seriesPos ? ` · ${b.seriesPos}` : ''}`),
        h('p', { class: 'sm mut' }, [b.format.toUpperCase(), size(b.size), b.progress ? `leído ${pct(b.progress)}` : 'sin empezar', (place !== 'here' || syncState.configured) && PLACES[place][1].toLowerCase()].filter(Boolean).join(' · ')),
        h('div', { class: 'prog' }, h('i', { style: `width:${(b.progress || 0) * 100}%` })),
        h('div', { class: 'acts' }, act('star', 'Favorito', b.fav, () => mark(b, 'fav'), 'star'),
            act('clock', 'Por leer', b.todo, () => mark(b, 'todo', { done: false })), act('check', 'Leído', b.done, () => mark(b, 'done', { todo: false })),
            act('layers', 'Colecciones', b.cols?.length, () => editCollections(b)), iconBtn('more', 'Más opciones', () => bookMenu(b, { openAt: a => openBookAt(b.id, a.cfi) })))))
const cellEl = (b, place) => h('article', { class: 'cell' },
    coverEl(b, { place, onclick: () => openBookAt(b.id) }), h('div', { class: 'prog' }, h('i', { style: `width:${(b.progress || 0) * 100}%` })), h('div', { class: 't' }, b.title), h('p', { class: 'sm mut' }, b.author))

const EMPTY = { all: ['Tu biblioteca está vacía', 'Añade libros con el botón +, o arrástralos aquí. También puedes traer tu catálogo de otro dispositivo desde Sincronización.'],
    now: ['No tienes lecturas a medias', 'Los libros que abras aparecerán aquí.'], trash: ['La papelera está vacía', 'Lo que borres pasará primero por aquí.'],
    cols: ['Sin colecciones', 'Créalas desde el icono de colecciones de cualquier libro.'], series: ['Sin series', 'Aparecen cuando el libro lo indica, o al editar sus datos.'], folders: ['Sin carpetas', 'Aparecen al añadir una carpeta completa desde un ordenador.'],
    quotes: ['Aún no hay citas', 'Selecciona texto mientras lees y elige un color para guardarlo aquí.'] }
export const empty = (id, ic, btn) => { const [t, d] = EMPTY[id] ?? ['Nada por aquí', 'Marca libros desde sus iconos para verlos en esta sección.']; return h('div', { class: 'empty' }, icon(ic), h('h2', {}, t), h('p', {}, d), btn) }

const briefEl = (b, place) => h('article', { class: 'row' }, coverEl(b, { place, onclick: () => openBookAt(b.id) }),
    h('div', { class: 'info' }, h('button', { class: 't', onclick: () => openBookAt(b.id) }, b.title), h('p', { class: 'sm mut' }, [b.author, b.format.toUpperCase(), pct(b.progress)].filter(Boolean).join(' · '))),
    iconBtn('more', 'Más opciones', () => bookMenu(b, { openAt: a => openBookAt(b.id, a.cfi) })))
const bareEl = (b, place) => coverEl(b, { place, onclick: () => openBookAt(b.id) })
/** Cada vista de config.VIEWS: clase del contenedor y cómo se dibuja un libro. */
const LAYOUTS = { full: ['', rowEl], brief: ['brief', briefEl], thumbs: ['grid', cellEl], grid: ['grid bare', bareEl] }
const bookList = (list, files, remote) => {
    const [cls, el] = LAYOUTS[prefs.app.view] ?? LAYOUTS.full
    return h('div', { class: cls }, list.map(b => {
        const x = el(b, placeOf(b, files.has(b.id), remote))
        x.oncontextmenu = e => { e.preventDefault(); bookMenu(b, { openAt: a => openBookAt(b.id, a.cfi) }) }
        return x
    }))
}

const quotesView = async books => {
    const map = new Map(books.map(b => [b.id, b]))
    const q = fold(query)
    const list = (await db.live('annotations')).filter(a => a.type !== 'mark' && map.has(a.book) && (!q || fold(`${a.text} ${a.note} ${map.get(a.book).title}`).includes(q))).sort((a, b) => b.created - a.created)
    return list.length ? h('div', {}, h('div', { class: 'chip' }, h('button', { onclick: () => exportQuotes(list) }, 'Exportar a Markdown')), list.map(a => quoteCard(a, map.get(a.book), { onopen: () => openBookAt(a.book, a.cfi) }))) : empty('quotes', 'quote')
}

const content = async (books, files, remote) => {
    const s = sec()
    if (s.view === 'quotes') return quotesView(books)
    if (s.view === 'words') return wordsView(query)
    if (s.view === 'sync') return syncView()
    if (s.view === 'places') return placesView(query, { go, draw })
    if (s.view === 'files') return filesView(s.id, query, { open: openBookAt, draw })
    if (s.view === 'manga') return mangaView(query, { open: openBookAt, draw })
    if (s.view === 'settings') return settingsView()
    let list = books.filter(b => !!b.trash === !!s.trash)
    const q = fold(query)
    if (s.group && group == null) {
        const m = new Map()
        for (const b of list) for (const g of s.group(b)) m.set(g, (m.get(g) ?? 0) + 1)
        const gs = [...m].filter(([g]) => fold(g).includes(q)).sort((a, b) => a[0].localeCompare(b[0], 'es', { numeric: true }))
        return gs.length ? h('div', {}, gs.map(([g, n]) => h('button', { class: 'group', onclick: () => { group = g; const c = pushLayer(() => { group = null; leaveGroup = null; draw() }); leaveGroup = c; draw() } }, icon(s.icon), h('b', {}, g), h('span', { class: 'mut' }, n)))) : empty(s.id, s.icon)
    }
    list = list.filter(s.group ? b => s.group(b).includes(group) : s.filter)
    if (q) list = list.filter(b => fold(`${b.title} ${b.author} ${b.series} ${b.name}`).includes(q))
    list.sort(s.id === 'series' ? (a, b) => parseFloat(a.seriesPos || 1e9) - parseFloat(b.seriesPos || 1e9) : SORTS[s.sort ?? prefs.app.sort][1])
    return list.length ? bookList(list, files, remote) : q ? h('div', { class: 'empty' }, icon('search'), h('h2', {}, 'Sin resultados'), h('p', {}, `Ningún libro coincide con «${query}».`)) : empty(s.id, s.icon, s.id === 'all' && h('button', { class: 'btn main', onclick: addMenu }, 'Añadir libros'))
}

const viewMenu = () => menu('Ver y ordenar', [
    ...Object.entries(VIEWS).map(([id, n]) => [id === 'full' || id === 'brief' ? 'list' : 'grid', n, () => { savePrefs('app', { view: id }); draw() }, prefs.app.view === id]),
    ...Object.entries(SORTS).map(([id, [n]]) => ['sort', `Ordenar por ${n.toLowerCase()}`, () => { savePrefs('app', { sort: id }); draw() }, prefs.app.sort === id])])

export const draw = async () => {
    const g = ++gen
    const [books, fileKeys, remote] = await Promise.all([db.live('books').then(shownBooks), db.keys('files'), remoteBooks()])
    const body = await content(books, new Set(fileKeys), remote)
    if (g !== gen) return // llegó otro repintado más nuevo
    const s = sec(), old = $('.main', root), top = old?.scrollTop ?? 0
    const inManga = s.view === 'manga' && mangaTitle()
    const isList = s.filter || s.group, searchable = isList || ['quotes', 'words', 'files', 'places'].includes(s.view) || s.view === 'manga' && !inManga
    let bar = $('.bar.find', root)
    if (query == null || !bar) bar = query != null
        ? h('header', { class: 'bar find' }, iconBtn('back', 'Cerrar búsqueda', () => leaveSearch?.()), h('input', { type: 'search', placeholder: 'Buscar', 'aria-label': 'Buscar', value: query, oninput: e => { query = e.target.value; draw() } }))
        : h('header', { class: 'bar' }, group != null || inManga ? iconBtn('back', 'Volver', () => inManga ? goBack() : leaveGroup()) : iconBtn('menu', 'Menú', () => { navLayer = sheet('Lumbre', navEl(books), { kind: 'side' }); navLayer.box.classList.add('navbox') }, 'burger'),
            h('h1', {}, group ?? (inManga || s.name)), searchable && iconBtn('search', 'Buscar', () => { query = ''; leaveSearch = pushLayer(() => { query = null; leaveSearch = null; draw() }); draw().then(() => $('.bar input', root)?.focus()) }),
            isList && iconBtn('sort', 'Ver y ordenar', viewMenu), iconBtn('sync', 'Sincronizar', () => syncState.configured ? syncState.run(true) : go('sync'), syncState.busy ? 'spin' : ''))
    const main = h('main', { class: 'main' }, body)
    if (root.contains(bar)) { $('.nav', root).replaceWith(navEl(books)); old.replaceWith(main) } else root.replaceChildren(bar, navEl(books), main)
    main.scrollTop = top
    $('.fab')?.remove()
    if (isList && !s.trash) root.append(h('button', { class: 'fab', 'aria-label': 'Añadir libros', title: 'Añadir libros', onclick: addMenu }, icon('add')))
}

const doImport = async files => {
    if (!files.length) return
    const r = await importFiles(files, (i, n, name) => toast(n > 1 ? `Añadiendo ${i} de ${n}: ${name}` : `Añadiendo ${name}`, 0))
    await draw()
    const parts = [r.added.length && `${r.added.length} ${r.added.length === 1 ? 'libro añadido' : 'libros añadidos'}`, r.dup && `${r.dup} ya ${r.dup === 1 ? 'estaba' : 'estaban'}`, r.failed.length && `${r.failed.length} sin abrir`].filter(Boolean)
    toast(parts.join(' · '))
    if (r.failed.length) sheet('No se pudieron abrir', h('div', {}, r.failed.map(([n, m]) => h('p', {}, h('strong', {}, n), ` — ${m}`))), { kind: 'dialog' })
    return r
}
export { doImport as importAndReport }
const pick = folder => {
    // Android no reconoce muchas de estas extensiones: allí se muestran todos los archivos
    const i = h('input', { type: 'file', multiple: true, accept: isAndroid || folder ? null : `${ACCEPT},.zip,.rar,.7z`, onchange: () => doImport(folder ? [...i.files].filter(f => new RegExp(`(${ACCEPT.replaceAll('.', '\\.').replaceAll(',', '|')})$`, 'i').test(f.name)) : i.files) })
    if (folder) i.webkitdirectory = true
    i.click()
}
const addMenu = () => menu('Añadir a la biblioteca', [['file', 'Elegir archivos', () => pick()], !isAndroid && ['folder', 'Elegir una carpeta completa', () => pick(true)], native && ['search', 'Buscar libros en este dispositivo', () => searchBooks()], native && ['save', 'Ver las descargas', () => go('downloads')]])

const kids = async () => {
    const pin = await promptBox('Modo niños', '', { yes: 'Entrar', label: 'Código para salir' , })
    if (pin == null) return
    const list = (await db.live('books').then(shownBooks)).filter(b => b.kid && !b.trash)
    if (!list.length) return toast('Primero marca libros con «Modo niños» en su menú')
    const leave = async () => { if (!pin || await promptBox('Código para salir', '', { yes: 'Salir' }) === pin) { el.remove(); kidsOn = false } else toast('Código incorrecto') }
    const el = h('div', { class: 'kids', style: 'position:fixed;inset:0;background:var(--bg);z-index:8;display:flex;flex-direction:column' },
        h('header', { class: 'bar' }, h('h1', {}, 'Mis libros'), iconBtn('close', 'Salir del modo niños', leave)), h('div', { class: 'main grid', style: 'align-content:start' }, list.map(b => h('div', {}, coverEl(b, { onclick: () => openBookAt(b.id) }), h('div', { class: 't' }, b.title)))))
    kidsOn = true
    document.body.append(el)
}
export let kidsOn = false

export const initLibrary = open => {
    openBookAt = open
    let t
    db.onChange(table => { if (['books', 'files', 'annotations', 'words', 'sync', 'mangas'].includes(table) && $('#reader').hidden && !(cur === 'settings' && table !== 'sync')) { clearTimeout(t); t = setTimeout(draw, 60) } })
    addEventListener('dragover', e => e.preventDefault())
    addEventListener('drop', e => { e.preventDefault(); if ($('#reader').hidden) doImport(e.dataTransfer.files) })
    // al cerrarse las categorías ocultas no puede quedar nada suyo en pantalla
    onLock(async () => {
        const reading = !$('#reader').hidden && R.book
        if (reading && (await shownBooks([reading])).length) return // un libro corriente: que siga
        closeAll()
        leaveManga()
        draw()
    })
    return db.live('books').then(shownBooks).then(b => { if (b.some(SECTIONS[0].filter)) cur = 'now'; return draw() })
}
