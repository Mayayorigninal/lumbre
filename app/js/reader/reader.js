// Pantalla de lectura: abre el libro, gestos, teclado, barras y progreso.
import * as db from '../db.js'
import { openBook, isPaged, isComic } from '../formats.js'
import { h, $, icon, iconBtn, pushLayer, goBack, layerCount, toast, pct, menu } from '../ui.js'
import { prefs, local, saveLocal } from '../prefs.js'
import { hasFile } from '../files.js'
import { fileOf, savePosition, update } from '../library/books.js'
import { about, bookMenu } from '../library/bookmenu.js'
import { openExternal } from '../platform.js'
import { fetchBook, syncState, inCloud } from '../sync/view.js'
import { R, contents, toWindow, wait } from './state.js'
import * as HL from './highlights.js'
import * as sel from './selection.js'
import * as tts from './tts.js'
import { openContents, toggleMark, markHere } from './contents.js'
import { openSearch, endSearch } from './search.js'
import { openAppearance, applyReading, toggleDayNight } from './appearance.js'

const root = $('#reader')
let closeLayer, ui = false, els, saveT, wake, zoom = null, opening = false
const setUI = on => { ui = on; root.classList.toggle('ui', on); root.classList.toggle('noui', !on) }
let onEnd = async () => false
/** `f(libro)` se llama al avanzar desde la última página; devuelve true si se encarga (p. ej. abre otro). */
export const onBookEnd = f => { onEnd = f }
const strip = () => R.fixed && R.book.dir === 'strip'
const step = async forward => {
    sel.closeBar()
    const r = R.view.renderer
    if (strip()) { // tira vertical: primero se recorre la página
        const room = forward ? r.scrollHeight - r.clientHeight - r.scrollTop : r.scrollTop
        if (room > 4) return r.scrollBy({ top: (forward ? 1 : -1) * r.clientHeight * 0.85, behavior: prefs.reading.animate ? 'smooth' : 'auto' })
    }
    const place = () => `${R.loc?.section?.current} ${R.fixed ? r.half : R.loc?.cfi}`, was = place(), { book } = R
    await (forward ? R.view.next() : R.view.prev())
    if (forward && book.manga && R.book === book && R.view?.renderer === r && place() === was && R.loc?.section?.current >= R.loc?.section?.total - 2) { await persist(); await onEnd(book) }
}
const next = () => step(true)
const prev = () => step(false)
const goLeft = () => step(R.doc.dir === 'rtl')
const goRight = () => step(R.doc.dir !== 'rtl')

const refresh = () => {
    const l = R.loc
    if (!l) return
    const n = l.section, total = n?.total ?? 1
    const ch = l.tocItem?.label?.trim() ?? ''
    const frac = l.fraction ?? 0
    const half = R.fixed ? R.view.renderer.half : null
    const place = R.fixed ? `${n.current + 1}${half == null ? '' : ` (${half + 1}/2)`} de ${total}` : pct(frac)
    const left = !R.fixed && l.time?.section > 0 ? ` · ${Math.max(1, Math.round(l.time.section))} min para acabar el capítulo` : ''
    els.status.replaceChildren(h('span', {}, ch), h('span', {}, place))
    els.chapter.textContent = `${ch || R.book.author || ''}`
    els.place.textContent = R.fixed ? `Página ${place}` : `${place}${left}`
    els.slider.value = frac
    els.slider.setAttribute('aria-valuetext', place)
    els.ribbon.hidden = !markHere()
    els.undo.hidden = !R.view.history.canGoBack
}
const persist = () => {
    clearTimeout(saveT)
    if (!R.loc?.cfi || !R.book) return
    const last = R.fixed && R.loc.section.current >= R.loc.section.total - (contents().length || 1)
    const progress = last ? 1 : R.loc.fraction ?? 0
    return savePosition(R.book.id, { cfi: R.loc.cfi, progress, opened: Date.now() })
}

const tap = (x, y) => {
    if (sel.barOpen()) return sel.closeBar()
    if (ui) return setUI(false)
    const w = innerWidth, corner = Math.min(72, w * 0.16)
    if (y < corner && x > w - corner) return toggleMark()
    if (y < corner && x < corner) return toggleDayNight()
    if (!R.fixed && prefs.reading.flow === 'scrolled') return setUI(true)
    if (x < w * 0.3) return goLeft()
    if (x > w * 0.7) return goRight()
    setUI(true)
}

const onKey = e => {
    if (root.hidden || e.ctrlKey || e.metaKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName) || $('.wrap')) return
    const K = {
        ArrowRight: goRight, ArrowLeft: goLeft, PageDown: next, PageUp: prev, ArrowDown: next, ArrowUp: prev,
        ' ': () => setUI(!ui), Home: () => R.view.goToFraction(0), End: () => R.view.goTo(R.doc.sections.length - 1),
        Backspace: goBack, f: () => openSearch(), c: () => openContents(), b: toggleMark, n: toggleDayNight, t: tts.start,
        '+': () => setZoom(1.15), '-': () => setZoom(1 / 1.15), '0': () => setZoom(0),
    }
    if (prefs.reading.flow === 'scrolled' && !R.fixed && /Arrow(Up|Down)/.test(e.key)) return
    const f = K[e.key]
    if (f) { e.preventDefault(); f() }
}
const setZoom = k => {
    if (!R.fixed) return
    const c = contents()[0]?.doc?.defaultView?.frameElement
    const cur = zoom ?? (c ? c.getBoundingClientRect().height / (parseFloat(/height=([\d.]+)/.exec(c.contentDocument.querySelector('meta[name=viewport]')?.content)?.[1]) || c.getBoundingClientRect().height) : 1)
    zoom = k ? Math.min(6, Math.max(0.2, cur * k)) : null
    R.view.renderer.setAttribute('zoom', zoom ?? (strip() ? 'fit-width' : 'fit-page'))
}

let wheelT = 0
const onWheel = e => {
    if (e.ctrlKey) { e.preventDefault(); return setZoom(e.deltaY < 0 ? 1.1 : 1 / 1.1) }
    if ((!R.fixed && prefs.reading.flow === 'scrolled') || (R.fixed && (zoom || strip()))) return
    e.preventDefault()
    const d = Math.abs(e.deltaY) > Math.abs(e.deltaX) ? e.deltaY : e.deltaX
    if (Math.abs(d) < 8 || Date.now() - wheelT < 260) return
    wheelT = Date.now()
    d > 0 ? next() : prev()
}

/** Deslizar por el borde izquierdo cambia el brillo; en páginas fijas, deslizar pasa página y pellizcar amplía. */
const gestures = (target, doc) => {
    let g = null
    const pt = t => doc ? toWindow({ left: t.clientX, top: t.clientY, right: 0, bottom: 0 }, doc) : { left: t.clientX, top: t.clientY }
    target.addEventListener('touchstart', e => {
        const p = pt(e.touches[0])
        g = { x: p.left, y: p.top, b: local.brightness, edge: p.left < 28, pinch: null }
        if (e.touches.length === 2 && R.fixed) { const q = pt(e.touches[1]); g.pinch = Math.hypot(q.left - p.left, q.top - p.top) }
    }, { passive: true })
    target.addEventListener('touchmove', e => {
        if (!g) return
        const p = pt(e.touches[0])
        if (g.edge && Math.abs(p.top - g.y) > 12) {
            e.preventDefault(); e.stopImmediatePropagation()
            g.used = true
            saveLocal({ brightness: Math.min(1, Math.max(0.15, g.b - (p.top - g.y) / innerHeight * 1.2)) })
            $('.dim', root).style.opacity = 1 - local.brightness
        } else if (g.pinch && e.touches.length === 2) e.preventDefault()
        if (e.touches.length === 2) { const q = pt(e.touches[1]); g.ratio = Math.hypot(q.left - p.left, q.top - p.top) / (g.pinch || 1) }
    }, { passive: false, capture: true })
    target.addEventListener('touchend', e => {
        if (!g || e.touches.length) return
        const p = pt(e.changedTouches[0]), dx = p.left - g.x
        if (g.pinch && g.ratio) setZoom(g.ratio)
        else if (!g.used && R.fixed && !zoom && Math.abs(dx) > 50 && Math.abs(dx) > 2 * Math.abs(p.top - g.y) && !sel.barOpen()) dx < 0 ? goRight() : goLeft()
        g = null
    })
}

const onLoad = ({ detail: { doc, index } }) => {
    let hit = false
    gestures(doc, doc)
    doc.addEventListener('keydown', onKey)
    doc.addEventListener('wheel', onWheel, { passive: false })
    doc.addEventListener('contextmenu', e => { if (doc.getSelection()?.isCollapsed) e.preventDefault() })
    R.hitQuote = () => { hit = true }
    doc.addEventListener('click', e => {
        if (e.target.closest?.('a[href]')) return
        const s = doc.getSelection()
        setTimeout(() => {
            if (hit) { hit = false; return }
            if (s && !s.isCollapsed) return
            const q = R.fixed && HL.hitFixed(doc, index, e.clientX, e.clientY)
            if (q) return sel.openFor(q, doc.caretRangeFromPoint?.(e.clientX, e.clientY) ?? doc.createRange(), doc)
            const p = toWindow({ left: e.clientX, top: e.clientY, right: 0, bottom: 0 }, doc)
            tap(p.left, p.top)
        })
    })
    sel.watch(doc, index)
    HL.onDocLoad(doc, index)
}

const build = () => {
    const tool = (ic, label, f) => h('button', { onclick: () => { setUI(false); f() } }, icon(ic), label)
    els = {
        status: h('div', { class: 'status' }), chapter: h('span'), place: h('span'), ribbon: h('div', { class: 'ribbon', hidden: true }),
        slider: h('input', { type: 'range', min: '0', max: '1', step: 'any', 'aria-label': 'Posición en el libro', onchange: e => R.fixed ? R.view.goTo(Math.min(R.doc.sections.length - 1, Math.floor(e.target.value * R.doc.sections.length))) : R.view.goToFraction(+e.target.value) }),
        undo: iconBtn('undo', 'Volver a la posición anterior', () => R.view.history.back()), page: h('div', { class: 'page' }),
    }
    root.replaceChildren(els.page, els.status, els.ribbon, h('div', { class: 'dim' }),
        h('header', { class: 'rt' }, iconBtn('back', 'Volver a la biblioteca', () => closeLayer()), h('div', {}, h('strong', {}, R.book.title), h('span', { class: 'sm mut' }, R.book.author)),
            els.undo, iconBtn('search', 'Buscar en el libro', () => { setUI(false); openSearch() }), iconBtn('mark', 'Poner o quitar señalador', toggleMark), iconBtn('more', 'Más opciones', () => menu(R.book.title, [
                ['book', 'Acerca del documento', () => about(R.book.id, { openAt: a => HL.jump(a.cfi) })], ['check', 'Marcar como leído', () => update(R.book.id, { done: true, todo: false }).then(() => toast('Marcado como leído'))],
                document.documentElement.requestFullscreen && ['grid', 'Pantalla completa', () => document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen().catch(() => {})]]))),
        h('footer', { class: 'rb' }, h('div', { class: 'pos' }, els.chapter, els.place), els.slider,
            h('div', { class: 'tools' }, tool('toc', 'Contenidos', () => openContents()), tool('text', 'Aspecto', () => openAppearance(reopen)), tool('sun', 'Día/Noche', toggleDayNight), tool('sound', 'Escuchar', tts.start), tool('quote', 'Citas', () => openContents('quotes')))))
    gestures(els.page)
}

const mount = async (book, at) => {
    const file = await fileOf(book)
    R.fixed = isPaged(book.format)
    R.comic = isComic(book.format)
    R.doc = await openBook(file, book.format, { crop: prefs.reading.crop, split: prefs.reading.split })
    if (book.dir) R.doc.dir = book.dir === 'rtl' ? 'rtl' : 'ltr' // capítulos de manga: el sentido se elige en su ficha
    els.page.classList.toggle('strip', strip())
    if (R.fixed) R.doc.rendition = { ...R.doc.rendition, spread: strip() || prefs.reading.fxSpread === 'none' || prefs.reading.split ? 'none' : R.doc.rendition?.spread }
    const view = R.view = document.createElement('foliate-view')
    els.page.replaceChildren(view)
    view.addEventListener('load', onLoad)
    view.addEventListener('relocate', e => { if (R.view !== view) return; if (strip() && R.loc && R.loc.section.current !== e.detail.section.current) view.renderer.scrollTop = e.detail.section.current > R.loc.section.current ? 0 : view.renderer.scrollHeight; R.loc = e.detail; refresh(); clearTimeout(saveT); saveT = setTimeout(persist, 800) })
    view.addEventListener('create-overlay', e => HL.drawAll(e.detail.index))
    view.addEventListener('draw-annotation', HL.drawer)
    view.addEventListener('show-annotation', e => { R.hitQuote?.(); const a = R.anns.find(x => x.cfi === e.detail.value); if (a) sel.openFor(a, e.detail.range, e.detail.range.startContainer.ownerDocument) })
    view.addEventListener('external-link', e => { e.preventDefault(); openExternal(e.detail.href_) })
    await view.open(R.doc)
    R.fixed = view.isFixedLayout // incluye los EPUB de maquetación fija
    R.comic ||= R.fixed && book.format === 'epub'
    applyReading()
    if (strip()) { view.renderer.setAttribute('zoom', 'fit-width'); view.renderer.style.overflowX = 'hidden' }
    await view.init({ lastLocation: at ?? null })
    // una posición de otra versión del libro puede no existir: empezar por el principio
    if (!R.loc) await view.goTo(0)
    // hay libros, sobre todo MOBI, que empiezan con una sección vacía
    for (let i = 0; !at && !R.fixed && i < 3; i++) {
        const c = view.renderer.getContents()[0]
        if (!c?.doc.body || c.doc.body.textContent.trim() || c.doc.querySelector('img,svg,video,canvas,object') || !view.book.sections[c.index + 1]) break
        await view.goTo(c.index + 1)
    }
}
const unmount = () => { tts.stop(); sel.closeBar(); endSearch(); HL.reset(); try { R.view?.close(); R.doc?.destroy?.() } catch (e) { console.warn(e) } R.view = null; R.loc = null; zoom = null }
const reopen = async () => { const at = R.loc?.cfi; unmount(); await mount(R.book, at) }

export const openReader = async (id, at) => {
    if (opening) return
    opening = true
    try {
        let book = await db.get('books', id)
        if (!book) return
        if (!root.hidden) closeLayer()
        if (!await hasFile(id)) {
            if (!syncState.configured) return toast('El archivo no está en este dispositivo o ha cambiado de carpeta. Búscalo desde el botón +, añádelo o activa la sincronización.')
            if (book.manga && !await inCloud(id)) return toast('Este capítulo no está aquí. Ábrelo desde «Manga» para descargarlo de su fuente.', 6000)
            if (!await inCloud(id)) return toast('Este libro está en otro dispositivo. En su menú, elige «Pedirlo a mi otro dispositivo».', 6000)
            toast('Descargando el libro de la nube…', 0)
            await fetchBook(book)
            toast('Libro descargado')
        }
        Object.assign(R, { book, root, refresh, found: null, loc: null, close: () => closeLayer(), anns: (await db.live('annotations')).filter(a => a.book === id) })
        root.hidden = false
        build()
        setUI(false)
        closeLayer = pushLayer(async () => {
            const p = persist()
            unmount()
            root.hidden = true
            wake?.release?.().catch(() => {}); wake = null
            await p
            db.notify('books')
            syncState.auto?.()
        })
        try { await mount(book, at ?? book.cfi); if (at && R.fixed) await HL.jump(at) } catch (e) { closeLayer(); throw e }
        navigator.wakeLock?.request('screen').then(w => { wake = w }).catch(() => {})
    } catch (e) {
        console.error(e)
        toast(`No se pudo abrir el libro: ${e.message}`, 6000)
    } finally { opening = false }
}
root.addEventListener('click', e => { if (e.target.closest('.page') || e.target === root) tap(e.clientX, e.clientY) })
root.addEventListener('wheel', e => { if (e.target.closest('.page')) onWheel(e) }, { passive: false })
addEventListener('keydown', e => { if (e.key === 'Escape' && layerCount()) { e.preventDefault(); goBack() } else onKey(e) })
addEventListener('visibilitychange', () => { if (document.hidden && !root.hidden) persist() })
