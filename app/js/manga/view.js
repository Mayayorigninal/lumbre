// Sección «Manga»: mi lista, fuentes, extensiones y repositorios. Los capítulos se guardan como libros CBZ.
import * as db from '../db.js'
import { h, icon, iconBtn, sheet, menu, toast, date, confirmBox, promptBox, pushLayer, goBack } from '../ui.js'
import { local, saveLocal } from '../prefs.js'
import { toggle, segment, select, row } from '../controls.js'
import { openExternal, native, isAndroid } from '../platform.js'
import { importFile, update } from '../library/books.js'
import { hasFile } from '../files.js'
import { engine, server, setServer, idOf } from './engine.js'
import { motorIntro, initMotor } from './motorview.js'
import { onPc } from './motor.js'
import { importMihon } from './mihon.js'
import { refresh, refreshAll, autoUpdate, watch, askNotify, background, initUpdates, mode, saveSource } from './update.js'
import { syncState } from '../sync/view.js'
import * as anilist from './anilist.js'
import { catNames, mangaCats, catsSheet, pickMangas } from './cats.js'
import { shown, isHidden, catShown, isHiddenCat, anyHidden, isOpen, unlock, lock, keepHidden } from './hide.js'
import { match, migrate } from './migrate.js'
import { editable, changes, filterSheet, prefSheet } from './filters.js'
import { forecast, describe, dayName, startOf } from './schedule.js'

const SUWAYOMI = 'https://github.com/Suwayomi/Suwayomi-Server/releases/latest'
const PREPARE = onPc ? 'Prepara primero el manga en «Fuentes».' : 'Conecta primero un servidor Suwayomi en «Fuentes».'
const TABS = [['list', 'Mi lista'], ['news', 'Nuevos'], ['next', 'Próximos'], ['sources', 'Fuentes'], ['extensions', 'Extensiones']]
const DIRS = [['rtl', 'Derecha a izquierda'], ['ltr', 'Izquierda a derecha'], ['strip', 'Tira vertical']]
const msg = e => e?.message ?? String(e)
const fold = s => (s ?? '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
const langName = l => { if (l === 'all' || l === 'mul') return 'Varios idiomas'; try { return new Intl.DisplayNames('es', { type: 'language' }).of(l) } catch { return l } }
const langs = () => new Set(local.mangaLangs ?? ['es', 'es-419', 'all'])
const visible = x => (langs().has(x.lang) || x.lang === 'mul' && langs().has('all')) && (!x.nsfw || local.mangaAdult)

// ---- Navegación: una pila de pantallas; cada una guarda sus datos para no pedirlos en cada repintado ----

let tab = 'list', trail = [], leave = null, draw = () => {}, open = () => {}, inside = false
let ext = null, src = null // extensiones y fuentes, ya cargadas
const scroller = () => document.querySelector('#library .main')
const enter = screen => {
    trail.at(-1) && (trail.at(-1).top = scroller()?.scrollTop)
    trail.push(screen)
    const close = pushLayer(() => { trail.pop(); if (!trail.length) leave = null; const top = trail.at(-1)?.top ?? 0; draw().then(() => { const s = scroller(); if (s) s.scrollTop = top }) })
    leave ??= close
    if (scroller()) scroller().scrollTop = 0
    draw()
}
export const leaveManga = () => { leave?.(); trail = []; inside = false }
export const mangaTitle = () => trail.at(-1)?.title

/** Carga una vez `key` de una pantalla y repinta al terminar. */
const load = (s, key, f) => {
    if (s[key] !== undefined || s.busy === key) return s[key]
    s.busy = key
    f().then(v => { s[key] = v; s.error = null }, e => { console.error(e); s[key] = null; s.error = msg(e) }).finally(() => { s.busy = null; if (inside) draw() })
}
const note = (ic, title, text, ...more) => h('div', { class: 'empty' }, icon(ic), h('h2', {}, title), text && h('p', {}, text), ...more)
const waiting = text => note('sync', text)
const failed = (s, key) => note('cloud', 'No se pudo cargar', s.error, h('button', { class: 'btn main', onclick: () => { delete s[key]; s.error = null; draw() } }, 'Reintentar'))

// ---- Imágenes de las fuentes: se piden al acercarse a la pantalla, de cuatro en cuatro ----

const images = new Map(), waitingImages = []
let running = 0
const pump = () => {
    while (running < 4 && waitingImages.length) {
        const job = waitingImages.pop() // primero lo último que se ha visto
        running++
        job().finally(() => { running--; pump() })
    }
}
const imageURL = ref => {
    if (!images.has(ref)) {
        images.set(ref, new Promise(ok => { waitingImages.push(async () => { try { ok(URL.createObjectURL(await (await engine()).image(ref))) } catch { images.delete(ref); ok(null) } }); pump() }))
        if (images.size > 400) { const [k, v] = images.entries().next().value; images.delete(k); v.then(u => u && URL.revokeObjectURL(u)) }
    }
    return images.get(ref)
}
const seen = new IntersectionObserver(es => { for (const e of es) if (e.isIntersecting) { seen.unobserve(e.target); imageURL(e.target.ref).then(u => { if (u) e.target.replaceChildren(h('img', { src: u, alt: '' })) }) } }, { rootMargin: '300px' })
const picture = (ref, cls, fallback) => { const el = h('div', { class: cls }, fallback); if (ref) { el.ref = ref; seen.observe(el) } return el }
/** Portada de un manga seguido: se guarda para verla sin conexión y sin el motor. */
const savedCover = m => {
    const el = h('div', { class: 'cover' }, h('span', {}, m.title))
    db.get('covers', `manga:${m.id}`).then(async b => {
        if (!b && m.cover) try { b = await (await engine()).image(m.cover); await db.set('covers', `manga:${m.id}`, b) } catch { return }
        if (b) { const src = URL.createObjectURL(b); el.replaceChildren(h('img', { src, alt: '', onload: () => URL.revokeObjectURL(src) })) }
    })
    return el
}

// ---- Capítulos ----

const chapterBooks = async m => new Map((await db.live('books')).filter(b => b.manga === m.id && !b.trash).map(b => [b.chapter, b]))
const isRead = (m, c, b) => !!(m.read?.includes(c.url) || b && (b.done || b.progress > 0.98))
const orderOf = m => [...m.chapters].reverse() // las fuentes dan primero el más nuevo
const inFlight = new Map()
const download = (m, c) => {
    const key = `${m.id}#${c.url}`
    if (!inFlight.has(key)) inFlight.set(key, (async () => {
        const blob = await (await engine()).chapter(m.source, m, c)
        const file = new File([blob], `${m.title} - ${c.name}.cbz`.replace(/[\\/:*?"<>|]/g, '_'))
        const extra = { title: `${m.title} · ${c.name}`, author: m.author ?? '', series: m.title, seriesPos: c.number > 0 ? String(c.number) : '', manga: m.id, chapter: c.url, dir: m.dir ?? 'rtl' }
        const { book, duplicate } = await importFile(file, extra)
        if (duplicate) await update(book.id, extra)
        return book.id
    })().finally(() => inFlight.delete(key)))
    return inFlight.get(key)
}
const fileFor = async (m, c) => { const b = (await chapterBooks(m)).get(c.url); return b && await hasFile(b.id) ? b.id : null }
const ahead = async (m, c) => { // tener listo el siguiente mientras se lee este
    const list = orderOf(m), next = list[list.findIndex(x => x.url === c.url) + 1]
    if (next && local.mangaAhead !== false && !await fileFor(m, next)) await download(m, next)
}
const read = async (m, c) => {
    try {
        let id = await fileFor(m, c)
        if (!id) { toast(`Descargando «${c.name}»…`, 0); id = await download(m, c); toast('', 1) }
        await open(id)
        ahead(m, c).catch(e => console.warn(e))
    } catch (e) { console.error(e); toast(`No se pudo abrir el capítulo: ${msg(e)}`, 6000) }
}
/** Al pasar de la última página de un capítulo, sigue con el siguiente. */
export const nextChapter = async book => {
    if (!book.manga) return false
    const m = await db.get('mangas', book.manga)
    if (!m || m.del) return false
    if (!m.read?.includes(book.chapter)) await db.put('mangas', { ...m, read: [...m.read ?? [], book.chapter] })
    const list = orderOf(m), next = list[list.findIndex(c => c.url === book.chapter) + 1]
    if (!next) return toast('Has llegado al último capítulo'), true
    await read(m, next)
    return true
}
const downloadMany = async (m, list) => {
    let n = 0
    for (const c of list) {
        if (await fileFor(m, c)) continue
        const name = shown(m) ? c.name : 'capítulo'
        toast(`Descargando ${++n}: ${name}`, 0)
        try { await download(m, c) } catch (e) { console.error(e); return toast(`«${name}»: ${msg(e)}`, 6000) }
    }
    toast(n ? 'Capítulos descargados' : 'Ya estaban descargados')
}
const markRead = async (m, urls, on) => {
    const cur = await db.get('mangas', m.id) ?? m
    const set = new Set(cur.read ?? [])
    for (const u of urls) on ? set.add(u) : set.delete(u)
    if (!on) { const books = await chapterBooks(m); for (const u of urls) { const b = books.get(u); if (b && (b.done || b.progress > 0.98)) await update(b.id, { done: false, progress: 0, cfi: null, pu: Date.now() }) } }
    await db.put('mangas', { ...cur, read: [...set] })
}

// ---- Mi lista ----

const cell = (m, cover, extra, onclick = () => openManga(m)) => h('button', { class: 'cell mcell', onclick }, cover, h('div', { class: 't' }, m.title), extra && h('p', { class: 'sm mut' }, extra))
const NONE = '\n' // «sin categoría»; ningún nombre puede llevar un salto de línea
const listTab = async query => {
    const every = await db.live('mangas'), all = every.filter(shown), names = catNames(all).filter(catShown), cats = names.length > 0 || anyHidden(), loose = all.filter(m => !m.cats?.length).length
    const cat = names.includes(local.mangaCat) || local.mangaCat === NONE && names.length && loose ? local.mangaCat : null
    const peek = async () => { if (await unlock()) { await saveLocal({ mangaCat: catNames(every).find(isHiddenCat) }); draw() } }
    // al buscar por título se mira en toda la lista; las ocultas nunca salen en «Todos»
    const list = all.filter(m => fold(m.title).includes(fold(query)) && (query || (!cat ? !isHidden(m) : cat === NONE ? !m.cats?.length : m.cats?.includes(cat)))).sort((a, b) => (b.fresh ? 1 : 0) - (a.fresh ? 1 : 0) || a.title.localeCompare(b.title, 'es'))
    if (!list.length && (query || !every.length)) return query ? note('search', 'Sin resultados') : note('book', 'Tu lista está vacía', 'Busca un manga en Fuentes y pulsa «Seguir». Si aún no tienes ninguna fuente, empieza por Extensiones.',
        h('button', { class: 'btn main', onclick: () => go('extensions') }, 'Ir a Extensiones'), h('button', { class: 'btn line', onclick: pickMihon }, 'Traer mi copia de Mihon'))
    return h('div', {}, h('div', { class: 'chip' }, h('button', { onclick: refreshAll }, 'Buscar capítulos nuevos'), h('button', { onclick: autoSheet }, 'Avisos y búsqueda automática'), h('button', { onclick: aniSheet }, 'AniList'), h('button', { onclick: pickMihon }, 'Copia de Mihon'), !cats && h('button', { onclick: () => catsSheet(() => draw()) }, 'Categorías')),
        cats && !query && h('div', { class: 'chip', role: 'group', 'aria-label': 'Categorías' }, [[null, 'Todos', all.filter(m => !isHidden(m)).length], ...names.map(n => [n, n, all.filter(m => m.cats?.includes(n)).length]), loose > 0 && [NONE, 'Sin categoría', loose]].filter(Boolean)
            .map(([id, name, n]) => h('button', { class: cat === id ? 'on' : '', 'aria-pressed': String(cat === id), onclick: () => { saveLocal({ mangaCat: id }); draw() } }, isHiddenCat(id) && icon('lock'), `${name} (${n})`)), anyHidden() && h('button', { onclick: isOpen() ? lock : peek }, icon('lock'), isOpen() ? 'Cerrar ocultas' : 'Ocultas'), h('button', { onclick: () => catsSheet(() => draw()) }, 'Organizar')),
        !list.length && (cat ? note('layers', 'Esta categoría está vacía', 'Añade mangas desde «Organizar» o desde la ficha de cada uno.') : note('lock', 'Nada a la vista', 'Todos tus mangas están en categorías ocultas.')),
        h('div', { class: 'grid' }, list.map(m => cell(m, savedCover(m), m.fresh ? `${m.fresh} ${m.fresh === 1 ? 'nuevo' : 'nuevos'}` : m.sourceName))))
}

/** Que el móvil busque este manga por su cuenta. */
const setAuto = async (m, auto) => { await db.put('mangas', { ...await db.get('mangas', m.id), auto }); if (auto) askNotify() }
const autoSheet = async () => {
    const cloud = syncState.configured && (await db.get('local', 'account'))?.type, onPhone = native && isAndroid
    const save = async patch => { await saveLocal(patch); watch() }
    const desk = async patch => { const old = { mangaBack: local.mangaBack, mangaBoot: local.mangaBoot }; await saveLocal(patch); try { await background() } catch (e) { console.error(e); await saveLocal(old); toast(`No se pudo cambiar: ${msg(e)}`, 6000) } }
    sheet('Avisos y búsqueda automática', [
        select('Buscar capítulos nuevos', [onPhone && ['picked', 'Solo los mangas que yo elija'], ['smart', onPhone ? 'Todos, según su ritmo' : 'Según el ritmo de cada manga'], ['daily', 'Todos, cada día'], ['off', 'Solo a mano']].filter(Boolean), mode(), v => save({ mangaAuto: v }).then(() => autoUpdate())),
        onPhone && h('button', { class: 'btn line', onclick: () => pickMangas('Buscar en este móvil', 'El móvil busca capítulos por su cuenta solo de estos. Los demás se miran al pulsar «Buscar capítulos nuevos», o los busca tu ordenador.', m => !!m.auto, setAuto, () => draw()) }, 'Elegir los mangas'),
        h('p', { class: 'sm mut' }, 'Según el ritmo: mira varias veces al día cuando se espera un capítulo y casi nunca en series paradas. Así gasta menos batería y datos.'),
        native && toggle('Avisar con una notificación', local.mangaNotify !== false, v => save({ mangaNotify: v }).then(() => v && askNotify())),
        toggle('Descargar los capítulos nuevos', local.mangaDownload, v => save({ mangaDownload: v })),
        onPhone && cloud === 'webdav' && toggle('Avisar de lo que encuentre mi ordenador', local.mangaCloud !== false, v => save({ mangaCloud: v })),
        native && isAndroid && toggle('Buscar solo con wifi', local.mangaWifi, v => save({ mangaWifi: v })),
        native && !isAndroid && toggle('Seguir buscando al cerrar la ventana', local.mangaBack, v => desk({ mangaBack: v })),
        native && !isAndroid && toggle('Abrir oculta al encender el equipo', local.mangaBack && local.mangaBoot, v => desk({ mangaBoot: v, ...v ? { mangaBack: true } : {} })),
        h('p', { class: 'sm mut' }, !cloud ? 'Conecta la misma nube en «Sincronización» en el ordenador y en el móvil para que lo que encuentre uno llegue al otro.' : !onPhone ? 'Lo que se encuentre aquí pasa a tu móvil por la nube.' : cloud === 'webdav' ? 'El móvil mira cada hora, más o menos, si tu ordenador ha encontrado algo. Gasta muy poco: no consulta las webs.' : 'Con Google Drive, lo que encuentre tu ordenador aparece al abrir Lumbre.'),
        h('p', { class: 'sm mut' }, !native ? 'En el navegador solo se busca con esta página abierta.' : isAndroid ? 'Android decide el momento exacto: puede retrasarse si hay poca batería. La descarga automática ocurre al abrir Lumbre.' : await server() ? 'Suwayomi también tiene que estar abierto.' : 'Lumbre tiene que estar abierta, aunque sea oculta en la bandeja. El motor de manga se enciende solo mientras busca.'),
    ])
}
// ---- Copias de Mihon ----

const pickMihon = () => { const i = h('input', { type: 'file', onchange: () => i.files[0] && restoreMihon(i.files[0]) }); i.click() }
/** Suma una copia de Mihon a la lista y explica qué falta para poder leer. */
export const restoreMihon = async file => {
    let r
    try { r = await importMihon(file, t => toast(t, 0)) } catch (e) { return toast(msg(e), 6000) }
    toast('', 1)
    watch()
    draw()
    const e = await engine(), have = e && await Promise.all([e.sources(), e.repos()]).catch(x => (console.warn(x), null))
    const missing = have ? r.sources.filter(s => !have[0].some(x => String(x.id) === s.id)) : r.sources
    const folder = u => u.replace(/\/[^/]*$/, '') // el mismo repositorio puede figurar como index.min.json o repo.json
    const repos = r.repos.filter(x => !have?.[1].some(y => folder(y.url) === folder(x.url)))
    const n = (k, one, many) => `${k} ${k === 1 ? one : many}`
    const box = sheet('Copia de Mihon recuperada', [
        h('p', {}, [n(r.added, 'manga añadido', 'mangas añadidos'), r.merged && n(r.merged, 'ya estaba en tu lista', 'ya estaban en tu lista'), n(r.read, 'capítulo marcado como leído', 'capítulos marcados como leídos'), r.cats.length && n(r.cats.length, 'categoría', 'categorías')].filter(Boolean).join(' · ')),
        !have && h('p', {}, PREPARE),
        repos.length > 0 && [h('h3', { class: 'sm' }, 'Repositorios de la copia'), h('p', { class: 'sm mut' }, 'Lumbre no los añade por su cuenta: hazlo solo si te fías de ellos.'),
            repos.map(x => h('div', { class: 'group' }, h('b', {}, x.name || new URL(x.url).host), have && h('button', { class: 'btn line', onclick: async ev => { const b = ev.currentTarget; if (await addRepo(x.url)) { b.disabled = true; b.textContent = 'Añadido' } } }, 'Añadir')))],
        missing.length > 0 && [h('h3', { class: 'sm' }, 'Fuentes que faltan'), h('p', { class: 'sm mut' }, 'Instala su extensión en «Extensiones». Hasta entonces verás la lista y lo leído, pero no podrás abrir capítulos nuevos.'), h('p', {}, missing.map(s => s.name || s.id).join(', '))],
        have && !missing.length && r.mangas.length > 0 && h('button', { class: 'btn main', onclick: () => { box.close(); refreshAll() } }, 'Buscar capítulos nuevos'),
        h('p', { class: 'sm mut' }, 'No se copian la página exacta de cada capítulo, los ajustes ni las cuentas de Mihon.'),
    ])
}

// ---- AniList ----

const aniSheet = async () => {
    const a = await anilist.account()
    if (!a?.token || a.expired) return aniConnect(a)
    const list = (await db.live('mangas')).filter(shown), linked = list.filter(m => m.track?.id).length
    const work = f => async e => { e.target.disabled = true; try { await f() } catch (x) { console.error(x); toast(msg(x), 6000) } box.close(); draw() }
    const box = sheet('AniList', [
        h('p', {}, `Conectado como ${a.user.name}`), h('p', { class: 'sm mut' }, `${linked} de ${list.length} mangas enlazados. Lo que lees aquí sube a AniList, y lo que otra app apunte allí se marca aquí como leído.`),
        h('button', { class: 'btn main', onclick: work(async () => {
            const r = await anilist.linkAll((i, n) => toast(`Buscando en AniList: ${i + 1} de ${n}`, 0))
            toast(r.unsure.length ? `Quedan ${r.unsure.length} por enlazar a mano desde su ficha: ${r.unsure.slice(0, 3).join(', ')}${r.unsure.length > 3 ? '…' : ''}` : 'Todo al día', 7000)
        }) }, 'Enlazar y sincronizar ahora'),
        h('button', { class: 'btn', onclick: work(async () => { if (await confirmBox('Desconectar AniList', 'Tu lista de AniList y la de Lumbre se quedan como están.', 'Desconectar')) await anilist.disconnect() }) }, 'Desconectar'),
    ])
}
const aniConnect = a => {
    const id = h('input', { class: 'field', inputmode: 'numeric', autocomplete: 'off', value: a?.clientId ?? '' }), code = h('textarea', { class: 'field', rows: 3, autocomplete: 'off', spellcheck: 'false' })
    const err = h('p', { class: 'sm', role: 'alert', style: 'color:var(--bad)' })
    const valid = () => { err.textContent = /^\d+$/.test(id.value.trim()) ? '' : 'Escribe el ID de tu aplicación: es un número'; return !err.textContent }
    const ok = h('button', { class: 'btn main', onclick: async () => {
        if (!valid()) return
        if (!code.value.trim()) return void (err.textContent = 'Pega el código que muestra AniList')
        ok.disabled = true
        try { const u = await anilist.connect(id.value, code.value); box.close(); toast(`Conectado como ${u.name}`); aniSheet() } catch (e) { console.error(e); err.textContent = e.expired ? 'AniList no reconoce ese código. Cópialo entero.' : msg(e) }
        ok.disabled = false
    } }, 'Conectar')
    const box = sheet('Conectar AniList', [a?.expired && h('p', {}, 'El acceso ha caducado. Autoriza otra vez.'),
        h('p', { class: 'sm mut' }, `1. En AniList, crea una aplicación con la dirección de retorno ${anilist.PIN}`),
        h('div', { class: 'chip' }, h('button', { onclick: () => navigator.clipboard.writeText(anilist.PIN).then(() => toast('Copiada')) }, 'Copiar esa dirección'), h('button', { onclick: () => openExternal(anilist.CLIENTS) }, 'Crear aplicación')),
        h('label', {}, h('span', { class: 'sm mut' }, '2. ID de la aplicación (el número, no el «secret»)'), id),
        h('button', { class: 'btn line', onclick: () => valid() && openExternal(anilist.authURL(id.value.trim())) }, 'Abrir AniList y autorizar'),
        h('label', {}, h('span', { class: 'sm mut' }, '3. Código que muestra AniList'), code), err,
        h('p', { class: 'sm mut' }, 'El código da acceso a tu lista durante un año. Se guarda solo en este dispositivo; no lo compartas.')], { kind: 'dialog', actions: [ok] })
}
/** Elegir a mano la ficha de un manga. */
const aniLink = async m => {
    if (!(await anilist.account())?.token) return aniSheet()
    const out = h('div', {}, h('p', { class: 'mut' }, 'Buscando…')), field = h('input', { type: 'search', class: 'field', 'aria-label': 'Buscar en AniList', value: m.title, enterkeyhint: 'search', onkeydown: e => { if (e.key === 'Enter') find() } })
    const pick = async x => { box.close(); try { await anilist.link(m.id, x); toast(x ? `Enlazado con «${anilist.nameOf(x)}»` : 'Sin enlazar') } catch (e) { console.error(e); toast(msg(e), 6000) } draw() }
    const find = async () => { try { const l = await anilist.search(field.value.trim()); out.replaceChildren(...l.length ? l.map(x => h('button', { class: 'group', onclick: () => pick(x) }, h('b', {}, anilist.nameOf(x)), h('span', { class: 'mut sm' }, [x.startDate?.year, x.chapters && `${x.chapters} capítulos`].filter(Boolean).join(' · ')))) : [h('p', { class: 'mut' }, 'Sin resultados. Prueba con otro título.')]) } catch (e) { out.replaceChildren(h('p', {}, msg(e))) } }
    const box = sheet(m.track?.id ? `Enlazado con «${m.track.title}»` : 'Enlazar con AniList', [field, out, m.track?.id && h('button', { class: 'btn', onclick: () => pick(null) }, 'Quitar el enlace')])
    find()
}

/** Últimos capítulos encontrados, aquí o en otro dispositivo. */
const newsTab = async query => {
    const books = new Map((await db.live('books')).filter(b => b.manga && !b.trash).map(b => [`${b.manga}#${b.chapter}`, b])), files = new Set(await db.keys('files'))
    const all = (await db.live('mangas')).filter(m => shown(m) && fold(m.title).includes(fold(query))).flatMap(m => (m.news ?? []).map(n => ({ m, t: n.t, c: m.chapters?.find(c => c.url === n.url) }))).filter(x => x.c)
        .map(x => { const b = books.get(`${x.m.id}#${x.c.url}`); return { ...x, here: b && files.has(b.id), read: isRead(x.m, x.c, b) } }).sort((a, b) => b.t - a.t).slice(0, 200)
    const left = all.filter(x => !x.read && !x.here)
    const every = async () => { for (const m of new Set(left.map(x => x.m))) await downloadMany(m, left.filter(x => x.m === m).map(x => x.c).reverse()) }
    const line = ({ m, c, here, read: done }) => h('div', { class: `frow ${done ? 'read' : ''}` }, h('button', { onclick: () => read(m, c) }, icon(done ? 'check' : here ? 'save' : 'book'), h('span', {}, h('b', {}, m.title), h('small', { class: 'mut' }, [c.name, here && 'descargado'].filter(Boolean).join(' · ')))),
        iconBtn('more', `Opciones de ${m.title}, ${c.name}`, () => menu(`${m.title} · ${c.name}`, [['book', 'Leer', () => read(m, c)], !here && ['save', 'Descargar', () => downloadMany(m, [c])], ['check', done ? 'Marcar como no leído' : 'Marcar como leído', () => markRead(m, [c.url], !done)], ['list', 'Ver todos sus capítulos', () => openManga(m)]])))
    const groups = new Map()
    for (const x of all) { const k = dayName(x.t).replace(/^./, c => c.toUpperCase()); groups.set(k, [...groups.get(k) ?? [], x]) }
    return h('div', {}, h('div', { class: 'chip' }, h('button', { onclick: refreshAll }, 'Buscar capítulos nuevos'), left.length > 0 && h('button', { onclick: every }, `Descargar los que faltan (${left.length})`), h('button', { onclick: autoSheet }, 'Avisos y búsqueda automática')),
        all.length ? [...groups].map(([k, l]) => [h('h3', { class: 'mgroup' }, k), l.map(line)]) : note(query ? 'search' : 'clock', query ? 'Sin resultados' : 'Nada nuevo por ahora', !query && 'Aquí aparecerán los capítulos que vayan saliendo de los mangas que sigues.'))
}

/** Calendario con lo previsto para cada manga de la lista. */
const nextTab = async query => {
    const now = Date.now(), all = (await db.live('mangas')).filter(m => shown(m) && fold(m.title).includes(fold(query))).map(m => ({ m, f: forecast(m, now) }))
    if (!all.length) return query ? note('search', 'Sin resultados') : note('clock', 'Nada previsto', 'Cuando sigas un manga verás aquí cuándo se espera su próximo capítulo.')
    const line = ({ m, f }) => h('button', { class: 'group', onclick: () => openManga(m) }, h('b', {}, m.title), h('span', { class: 'mut sm' }, f.every && !f.ended ? `cada ${f.every === 1 ? 'día' : `${f.every} días`}` : m.status ?? ''))
    const groups = new Map(), put = (k, x) => groups.set(k, [...groups.get(k) ?? [], x])
    for (const x of all.filter(x => x.f.next).sort((a, b) => a.f.next - b.f.next)) put(x.f.next < startOf(now) ? 'Se esperaban ya' : dayName(x.f.next, now).replace(/^./, c => c.toUpperCase()), x)
    for (const x of all.filter(x => !x.f.next)) put(x.f.ended ? 'Terminados' : x.f.paused ? 'En pausa' : 'Sin fecha prevista', x)
    return h('div', {}, h('p', { class: 'crumb sm mut' }, 'Fechas estimadas por el ritmo de los últimos capítulos.'), [...groups].map(([k, l]) => [h('h3', { class: 'mgroup' }, k), l.map(line)]))
}

// ---- Fuentes ----

const sourcesTab = query => {
    src ??= {}
    const list = load(src, 'items', async () => (await engine()).sources())
    if (list === undefined) return waiting('Cargando fuentes…')
    if (!list) return failed(src, 'items')
    const shown = list.filter(s => visible(s) && fold(s.name).includes(fold(query))).sort((a, b) => a.name.localeCompare(b.name, 'es'))
    const everywhere = list.some(visible) && h('div', { class: 'msearch' }, h('input', { type: 'search', class: 'field', placeholder: 'Buscar un manga en todas las fuentes', 'aria-label': 'Buscar un manga en todas las fuentes', enterkeyhint: 'search', onkeydown: e => { const v = e.target.value.trim(); if (e.key === 'Enter' && v) enter({ type: 'global', title: 'Todas las fuentes', query: v }) } }))
    if (!shown.length) return list.length ? note('search', 'Ninguna fuente coincide', 'Revisa los idiomas en Extensiones.') : note('layers', 'Aún no hay fuentes', 'Instala una extensión para tener de dónde leer.', h('button', { class: 'btn main', onclick: () => go('extensions') }, 'Ir a Extensiones'))
    return h('div', {}, !query && everywhere, shown.map(s => h('button', { class: 'group', onclick: () => enter({ type: 'source', source: s, title: s.name, mode: 'popular' }) }, picture(s.icon, 'mico', icon('book')), h('b', {}, s.name), h('span', { class: 'mut sm' }, langName(s.lang)))))
}
const sourceScreen = s => {
    const again = patch => { Object.assign(s, patch, { items: undefined, page: 1, more: false, busy: null, error: null }); draw() }
    const get = page => async () => { const r = await (await engine()).browse(s.source.id, { type: s.mode, page, query: s.query, filters: s.mode === 'search' && s.filters ? changes(s.filters) : [] }); s.page = page; s.more = r.more; return r.items }
    const items = load(s, 'items', get(1)), used = () => s.filters ? changes(s.filters).length : 0
    const pickFilters = async () => {
        try { s.filters ??= editable(await (await engine()).filters(s.source.id)) } catch (e) { console.error(e); return toast(msg(e), 6000) }
        filterSheet(s.filters, { apply: filters => again({ filters, mode: changes(filters).length || s.query ? 'search' : 'popular' }), reset: () => { s.filters = null; again({ mode: s.query ? 'search' : 'popular' }) } })
    }
    const box = h('input', { type: 'search', class: 'field', placeholder: `Buscar en ${s.source.name}`, 'aria-label': `Buscar en ${s.source.name}`, value: s.query ?? '', enterkeyhint: 'search', onkeydown: e => { if (e.key === 'Enter') { const v = e.target.value.trim(); again({ query: v, mode: v || used() ? 'search' : 'popular' }) } } })
    const chip = (mode, name) => h('button', { class: s.mode === mode ? 'on' : '', onclick: () => again({ mode, query: '', filters: null }) }, name)
    const more = async e => { e.target.disabled = true; e.target.textContent = 'Cargando…'; try { const known = new Set(s.items.map(x => x.url)), next = await get(s.page + 1)(); s.items = [...s.items, ...next.filter(x => !known.has(x.url))] } catch (x) { toast(msg(x), 5000) } draw() }
    return h('div', {}, h('div', { class: 'msearch' }, box), h('div', { class: 'chip' }, chip('popular', 'Populares'), s.source.latest && chip('latest', 'Novedades'), h('button', { class: used() ? 'on' : '', onclick: pickFilters }, used() ? `Filtros (${used()})` : 'Filtros'),
        s.source.config && h('button', { onclick: () => prefSheet(s.source, changed => changed && again({ filters: null, mode: s.query ? 'search' : 'popular' })) }, 'Ajustes')),
        items === undefined ? waiting('Cargando…') : !items ? failed(s, 'items') : !items.length ? note('search', 'Sin resultados') :
            [h('div', { class: 'grid' }, items.map(m => cell({ ...m, source: s.source.id, sourceName: s.source.name }, picture(m.cover, 'cover', h('span', {}, m.title))))), s.more && h('button', { class: 'btn line mmore', onclick: more }, 'Cargar más')])
}

// ---- Buscar en todas las fuentes; con `from`, para pasar ese manga a otra ----

const globalScreen = s => {
    if (!s.el) {
        s.el = h('div', {})
        const out = h('div', { 'aria-live': 'polite' }), field = h('input', { type: 'search', class: 'field', 'aria-label': 'Buscar en todas las fuentes', value: s.query, enterkeyhint: 'search', onkeydown: e => { if (e.key === 'Enter' && e.target.value.trim()) find(e.target.value.trim()) } })
        const find = async query => {
            const turn = s.turn = (s.turn ?? 0) + 1, live = () => s.turn === turn && trail.includes(s), none = [], bad = []
            out.replaceChildren(waiting('Buscando…'))
            let e, sources
            try { e = await engine(); if (!e) throw new Error(PREPARE); sources = (await e.sources()).filter(x => visible(x) && x.id !== s.from?.source).sort((a, b) => a.name.localeCompare(b.name, 'es')) } catch (x) { console.error(x); return out.replaceChildren(note('cloud', 'No se pudo buscar', msg(x))) }
            if (!sources.length) return out.replaceChildren(note('layers', s.from ? 'No hay otra fuente' : 'Aún no hay fuentes', 'Instala otra extensión y revisa los idiomas en Extensiones.'))
            const step = h('p', { class: 'crumb sm mut' }), rows = h('div', {}), left = [...sources]
            const paint = () => { const n = none.length + bad.length + rows.childElementCount; step.textContent = n < sources.length ? `Buscando: ${n} de ${sources.length} fuentes` : [`${rows.childElementCount} de ${sources.length} fuentes lo tienen`, bad.length && `sin respuesta: ${bad.join(', ')}`].filter(Boolean).join(' · ') }
            paint()
            out.replaceChildren(step, rows)
            const work = async () => {
                for (let x; live() && (x = left.shift());) {
                    try {
                        const { items } = await e.browse(x.id, { type: 'search', page: 1, query })
                        if (!live()) return
                        if (!items.length) none.push(x.name)
                        else rows.append(h('section', {}, h('button', { class: 'mgroup mmoreof', onclick: () => s.from ? null : enter({ type: 'source', source: x, title: x.name, mode: 'search', query }), disabled: !!s.from }, `${x.name} · ${langName(x.lang)}`),
                            h('div', { class: 'mstrip' }, items.slice(0, 20).map(m => { const full = { ...m, source: x.id, sourceName: x.name }; return cell(full, picture(m.cover, 'cover', h('span', {}, m.title)), null, s.from ? () => moveTo(s, full) : undefined) }))))
                    } catch (z) { console.warn(x.name, z); bad.push(x.name) }
                    if (live()) paint()
                }
            }
            await Promise.all(Array.from({ length: 4 }, work))
        }
        s.el.append(s.from ? h('p', { class: 'crumb' }, `Elige en qué fuente seguir leyendo «${s.from.title}».`) : '', h('div', { class: 'msearch' }, field), out)
        find(s.query)
    }
    return s.el
}
const moveTo = async (s, to) => {
    let d
    try { toast('Comparando capítulos…', 0); d = await (await engine()).details(to.source, to); toast('', 1) } catch (e) { console.error(e); return toast(msg(e), 6000) }
    const old = await db.get('mangas', s.from.id)
    if (!old || old.del) return toast('Ese manga ya no está en tu lista')
    if (!d.chapters.length) return toast('En esa fuente no tiene capítulos')
    const m = match(old, d.chapters, await db.live('books')), had = old.chapters?.length ?? 0
    if (!await confirmBox(`Pasar a ${to.sourceName}`, [`«${d.title || to.title}» tiene ahí ${d.chapters.length} capítulos; en la fuente actual hay ${had}.`, m.total ? `Se reconocen ${m.kept} de los ${m.total} que has leído.` : '', 'Se conservan las categorías, AniList y lo descargado. El de la fuente actual saldrá de tu lista.'].filter(Boolean).join(' '), 'Cambiar de fuente')) return
    try {
        const next = await migrate(old, to, d)
        // la ficha del manga anterior, que está debajo, pasa a ser la del nuevo
        const under = trail.at(-2)
        if (under?.type === 'manga') { Object.assign(under, { m: next, title: next.title, loaded: true, error: null }); goBack() } else draw()
        toast('Fuente cambiada')
    } catch (e) { console.error(e); toast(`No se pudo cambiar: ${msg(e)}`, 6000) }
}

// ---- Ficha de un manga ----

const openManga = m => enter({ type: 'manga', title: m.title, m: { ...m, id: m.id ?? idOf(m.source, m.url) } })
const mangaScreen = async s => {
    const saved = await db.get('mangas', s.m.id), followed = saved && !saved.del
    const done = load(s, 'loaded', async () => { const r = await refresh(followed ? saved : s.m); s.m = r.m; if (followed && (await db.get('mangas', s.m.id)).fresh) await saveSource({ ...await db.get('mangas', s.m.id), fresh: 0 }); return true })
    const m = followed ? { ...s.m, ...saved } : s.m
    if (!m.chapters) return done === null ? h('div', {}, failed(s, 'loaded'), followed && h('div', { class: 'mcenter' }, h('button', { class: 'btn', onclick: () => enter({ type: 'global', title: 'Cambiar de fuente', query: m.title, from: m }) }, 'Cambiar de fuente'))) : waiting('Cargando capítulos…')
    const books = await chapterBooks(m), list = orderOf(m)
    const files = new Set(await db.keys('files')), linked = (await anilist.account())?.token
    const follow = async () => {
        if (followed) { if (!await confirmBox('Dejar de seguir', `«${m.title}» saldrá de tu lista. Los capítulos descargados se quedan en tu biblioteca.`, 'Dejar de seguir')) return; await keepHidden(saved); await db.tombstone('mangas', m.id); await db.del('covers', `manga:${m.id}`) }
        else { const { busy, error, ...rec } = m; await db.put('mangas', { ...rec, added: Date.now(), read: m.read ?? [] }); askNotify() }
        draw()
    }
    const setDir = async dir => { s.m.dir = dir; if (followed) await db.put('mangas', { ...await db.get('mangas', m.id), dir }); for (const b of books.values()) await update(b.id, { dir }) }
    const pending = list.find(c => !isRead(m, c, books.get(c.url))), start = pending ?? list[0]
    const begun = list.some(c => isRead(m, c, books.get(c.url)) || books.get(c.url)?.progress)
    // sin seguirlo no habría dónde apuntar lo leído ni cuál es el capítulo siguiente
    const start_ = async c => { if (!followed) await db.put('mangas', { ...m, added: Date.now(), read: [] }); read(m, c) }
    const options = c => { const b = books.get(c.url), r = isRead(m, c, b), at = list.findIndex(x => x.url === c.url); menu(c.name, [['book', 'Leer', () => start_(c)], !(b && files.has(b.id)) && ['save', 'Descargar', () => downloadMany(m, [c])], ['save', 'Descargar este y los 10 siguientes', () => downloadMany(m, list.slice(at, at + 11))],
        followed && ['check', r ? 'Marcar como no leído' : 'Marcar como leído', () => markRead(m, [c.url], !r)], followed && ['check', 'Marcar los anteriores como leídos', () => markRead(m, list.slice(0, at).map(x => x.url), true)],
        b && files.has(b.id) && ['trash', 'Borrar la descarga', async () => { await db.del('files', b.id); db.notify('files', b.id) }]]) }
    return h('div', { class: 'mpage' }, h('div', { class: 'mhead' }, followed ? savedCover(m) : picture(m.cover, 'cover', h('span', {}, m.title)),
        h('div', { class: 'info' }, h('h2', {}, m.title), h('p', { class: 'mut' }, [...new Set([m.author, m.artist].filter(Boolean))].join(', ')), h('p', { class: 'sm mut' }, [m.status, m.sourceName].filter(Boolean).join(' · ')),
            h('div', { class: 'mbtns' }, start && h('button', { class: 'btn main', onclick: () => start_(start) }, !pending ? 'Volver a empezar' : begun ? `Continuar: ${start.name}` : 'Empezar a leer'), h('button', { class: 'btn line', onclick: follow }, followed ? 'Siguiendo' : 'Seguir'), followed && linked && h('button', { class: 'btn line', onclick: () => aniLink(m) }, m.track?.id ? 'En AniList' : 'Enlazar AniList'),
                followed && native && isAndroid && mode() === 'picked' && h('button', { class: 'btn line', 'aria-pressed': String(!!m.auto), onclick: () => setAuto(m, !m.auto) }, m.auto ? 'Vigilado en el móvil' : 'Vigilar en el móvil'), followed && h('button', { class: 'btn line', onclick: () => mangaCats(m) }, m.cats?.some(catShown) ? `Categorías: ${m.cats.filter(catShown).join(', ')}` : 'Categorías'), followed && h('button', { class: 'btn line', onclick: () => enter({ type: 'global', title: 'Cambiar de fuente', query: m.title, from: m }) }, 'Cambiar de fuente')))),
    m.description && h('details', {}, h('summary', {}, 'Sinopsis'), h('p', {}, m.description), m.genres?.length ? h('p', { class: 'sm mut' }, m.genres.join(' · ')) : null),
    h('div', { class: 'mdir' }, segment(DIRS, m.dir ?? 'rtl', setDir, 'Sentido de lectura')),
    done === null && h('p', { class: 'crumb sm mut' }, `No se han podido buscar capítulos nuevos: ${s.error}`),
    h('p', { class: 'mwhen sm mut' }, icon('clock'), describe(forecast(m))),
    h('p', { class: 'crumb sm mut' }, list.length === 1 ? '1 capítulo' : `${list.length} capítulos`),
    m.chapters.map(c => {
        const b = books.get(c.url), here = b && files.has(b.id), r = isRead(m, c, b)
        const el = h('div', { class: `frow ${r ? 'read' : ''}` }, h('button', { onclick: () => start_(c) }, icon(r ? 'check' : here ? 'save' : 'book'),
            h('span', {}, h('b', {}, c.name), h('small', { class: 'mut' }, [c.date && date(c.date), c.group, here && 'descargado', !r && b?.progress > 0 && `leído ${Math.round(b.progress * 100)} %`].filter(Boolean).join(' · ')))), iconBtn('more', `Opciones de ${c.name}`, () => options(c)))
        el.oncontextmenu = e => { e.preventDefault(); options(c) }
        return el
    }))
}

// ---- Extensiones y repositorios ----

const reloadExt = () => { ext = null; src = null; if (inside) draw() }
const addRepo = async given => {
    const url = given ?? await promptBox('Añadir repositorio', '', { yes: 'Continuar', label: 'Dirección del repositorio' })
    if (!url) return
    if (!/^https?:\/\/\S+$/.test(url)) return toast('Escribe la dirección completa del repositorio, por ejemplo https://…/index.min.json', 5000)
    if (!await confirmBox('¿Confías en este repositorio?', `${new URL(url).host} podrá ofrecerte extensiones. Cada una es un programa hecho por otras personas que se ejecutará en tu dispositivo: añade solo repositorios de los que te fíes. Lumbre no los revisa ni responde de su contenido.`, 'Añadir')) return
    try { toast('Leyendo el repositorio…', 0); await (await engine()).addRepo(url); toast('Repositorio añadido'); ext = { refresh: true }; draw(); return true } catch (e) { console.error(e); toast(`No se pudo añadir: ${msg(e)}`, 6000) }
}
const repoMenu = r => menu(r.name, [r.web && ['book', 'Abrir su página', () => openExternal(r.web)], ['copy', 'Copiar dirección', () => navigator.clipboard.writeText(r.url).then(() => toast('Copiada'))],
    ['trash', 'Quitar repositorio', async () => { if (!await confirmBox('Quitar repositorio', `Dejarás de recibir extensiones y actualizaciones de «${r.name}».`, 'Quitar', true)) return; try { await (await engine()).removeRepo(r.url) } catch (e) { toast(msg(e), 5000) } reloadExt() }]])
const extAct = async (e, f, doing) => { try { toast(`${doing} ${e.name}…`, 0); await f(); toast('Hecho', 1200) } catch (x) { console.error(x); toast(`${e.name}: ${msg(x)}`, 6000) } reloadExt() }
const extRow = e => {
    const E = async m => (await engine())[m](e.id)
    const btn = e.installed && !e.update ? h('button', { class: 'btn', onclick: async () => { if (await confirmBox('Quitar extensión', `Se quitará «${e.name}». Tu lista y lo descargado no cambian.`, 'Quitar')) extAct(e, () => E('uninstall'), 'Quitando') } }, 'Quitar')
        : h('button', { class: 'btn line', onclick: () => extAct(e, () => E('install'), e.update ? 'Actualizando' : 'Instalando') }, e.update ? 'Actualizar' : 'Instalar')
    return h('div', { class: 'group' }, picture(e.icon, 'mico', icon('layers')), h('b', {}, e.name, h('small', { class: 'mut' }, ` ${e.version}${e.nsfw ? ' · adultos' : ''}${e.obsolete ? ' · ya no está en su repositorio' : ''}`)), h('span', { class: 'mut sm' }, langName(e.lang)), btn)
}
const settingsSheet = all => {
    const found = [...new Set([...all.map(e => e.lang), ...langs()])].sort((a, b) => langName(a).localeCompare(langName(b), 'es')), on = langs()
    sheet('Ajustes de manga', [
        toggle('Tener listo el capítulo siguiente', local.mangaAhead !== false, mangaAhead => saveLocal({ mangaAhead })),
        toggle('Mostrar contenido para adultos', local.mangaAdult, mangaAdult => saveLocal({ mangaAdult })),
        h('button', { class: 'btn line', onclick: connect }, native ? 'Usar un servidor Suwayomi' : 'Servidor Suwayomi'),
        h('h3', { class: 'sm' }, 'Idiomas'), ...found.map(l => toggle(langName(l), on.has(l), v => { v ? on.add(l) : on.delete(l); saveLocal({ mangaLangs: [...on] }) })),
    ], { onclose: () => draw() })
}
const extensionsTab = query => {
    ext ??= {}
    const d = load(ext, 'data', async () => { const e = await engine(), repos = await e.repos(); return { repos, items: await e.extensions(ext.refresh || !!repos.length && !ext.tried) } })
    if (d === undefined) return waiting('Cargando extensiones…')
    if (!d) return h('div', {}, failed(ext, 'data'), h('div', { class: 'mcenter' }, h('button', { class: 'btn', onclick: () => settingsSheet([]) }, 'Ajustes de manga')))
    const match = d.items.filter(e => fold(e.name).includes(fold(query))), by = (a, b) => a.name.localeCompare(b.name, 'es')
    const group = (name, list) => list.length ? [h('h3', { class: 'mgroup' }, name), list.sort(by).map(extRow)] : []
    return h('div', {}, h('div', { class: 'chip' }, h('button', { onclick: () => addRepo() }, 'Añadir repositorio'), d.repos.map(r => h('button', { onclick: () => repoMenu(r) }, r.name)),
        d.repos.length > 0 && h('button', { onclick: () => { ext = { refresh: true }; draw() } }, 'Actualizar lista'), h('button', { onclick: () => settingsSheet(d.items) }, 'Ajustes')),
    !d.repos.length && note('layers', 'Añade un repositorio', 'Lumbre no trae ninguno. Pega la dirección de un repositorio de extensiones de Mihon para ver qué ofrece.', h('button', { class: 'btn main', onclick: () => addRepo() }, 'Añadir repositorio')),
    group('Con actualización', match.filter(e => e.installed && e.update)), group('Instaladas', match.filter(e => e.installed && !e.update)), group('Disponibles', match.filter(e => !e.installed && !e.obsolete && visible(e))))
}

// ---- Conexión con Suwayomi ----

const connect = async () => {
    const now = await server()
    const field = (label, props) => { const i = h('input', { class: 'field', ...props }); return [i, h('label', {}, h('span', { class: 'sm mut' }, label), i)] }
    const [url, lu] = field('Dirección', { type: 'url', value: now?.url ?? 'http://127.0.0.1:4567' }), [user, ln] = field('Usuario (si lo tiene)', { value: now?.user ?? '', autocomplete: 'off' }), [pass, lp] = field('Contraseña', { type: 'password', value: now?.pass ?? '', autocomplete: 'off' })
    const err = h('p', { class: 'sm', role: 'alert', style: 'color:var(--bad)' })
    const save = async s => { try { await setServer(s); box.close(); src = null; ext = null; toast(s ? 'Conectado' : 'Desconectado'); draw() } catch (e) { err.textContent = msg(e) } }
    const ok = h('button', { class: 'btn main', onclick: async () => {
        err.textContent = ''
        if (!/^https?:\/\/\S+$/.test(url.value.trim())) return void (err.textContent = 'Escribe la dirección completa, con http:// o https://')
        ok.disabled = true
        await save({ url: url.value.trim(), user: user.value.trim(), pass: pass.value })
        ok.disabled = false
    } }, 'Conectar')
    const box = sheet('Servidor Suwayomi', [h('p', { class: 'sm mut' }, `${native ? 'No hace falta: Lumbre ya trae su motor. Úsalo solo si ya tienes un servidor en marcha. ' : ''}Suwayomi es un programa libre y gratuito que ejecuta las extensiones de Mihon en un ordenador. Ábrelo y deja la dirección como está si es este mismo equipo.`), lu, ln, lp, err,
        h('button', { class: 'btn', onclick: () => openExternal(SUWAYOMI) }, 'Descargar Suwayomi')], { kind: 'dialog', actions: [now && h('button', { class: 'btn', onclick: () => save(null) }, native ? 'Usar el motor de Lumbre' : 'Desconectar'), ok] })
}

export const initManga = () => { initUpdates(downloadMany, () => syncState.auto()); anilist.initAniList(); initMotor() }

const go = t => { tab = t; if (scroller()) scroller().scrollTop = 0; draw() }
export const mangaView = async (query, hooks) => {
    ({ draw, open } = hooks)
    if (!inside) engine().then(e => e?.wake?.()).catch(e => console.warn('Motor de manga:', e)) // que esté listo cuando haga falta
    inside = true
    const s = trail.at(-1)
    if (s) return s.type === 'source' ? sourceScreen(s) : s.type === 'global' ? globalScreen(s) : mangaScreen(s)
    const bar = h('div', { class: 'tabs mtabs', role: 'tablist' }, TABS.map(([id, name]) => h('button', { role: 'tab', class: id === tab ? 'on' : '', 'aria-selected': String(id === tab), onclick: () => go(id) }, name)))
    const body = tab === 'list' ? await listTab(query) : tab === 'news' ? await newsTab(query) : tab === 'next' ? await nextTab(query) : await engine() ? (tab === 'sources' ? sourcesTab : extensionsTab)(query)
        : onPc ? await motorIntro(() => { src = null; ext = null; if (inside) draw() }, connect)
        : note('layers', 'Conecta Suwayomi', 'Las extensiones de Mihon son programas de Android. En el ordenador las ejecuta Suwayomi, un programa libre que se instala aparte; Lumbre lo usa para buscar y descargar.',
            h('button', { class: 'btn main', onclick: connect }, 'Conectar'), h('button', { class: 'btn', onclick: () => openExternal(SUWAYOMI) }, 'Descargar Suwayomi'))
    return h('div', {}, bar, body)
}
