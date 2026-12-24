// Motor de lectura para la app nativa de Android (android/): dibuja en un WebView los libros de texto y DJVU, sin interfaz propia.
// La app manda órdenes a `Lector` y este contesta con mensajes por `Nativa`. No guarda nada: los datos los tiene la app.
import './compat.js'
import { openBook, readMeta, isPaged } from './formats.js'
import { prefs } from './prefs.js'
import { bookCSS, patternCSS, themeOf, isDark, setUserFonts } from './themes.js'
import { R, contents, toWindow } from './reader/state.js'
import * as HL from './reader/highlights.js'
import { sentences } from './reader/tts.js'
import { pages } from './reader/strips.js'

const root = R.root = document.querySelector('#reader'), page = root.querySelector('.page')
const post = (t, x = {}) => globalThis.Nativa?.postMessage(JSON.stringify({ t, ...x }))
const fail = e => { console.error(e); post('error', { message: e?.message ?? String(e) }) }
let gen = 0

const style = () => {
    const p = prefs.reading, t = themeOf(p.theme), dark = isDark(t), r = R.view?.renderer
    root.style.background = patternCSS(t)
    page.style.colorScheme = dark ? 'dark' : 'light' // si no coincide con el del libro, se pinta un fondo opaco que tapa la trama
    root.className = `${dark ? 'dark' : 'light'} ${R.fixed ? 'fx' : ''} ${R.fixed && !R.comic && p.invertPages ? 'tint' : ''}`
    if (!r) return
    if (R.fixed) return void r.toggleAttribute('split', p.split)
    for (const [k, v] of Object.entries({ flow: p.flow, gap: `${p.margin}%`, margin: '30px', 'max-inline-size': p.flow === 'scrolled' ? '820px' : '720px', 'max-column-count': p.columns })) r.setAttribute(k, v)
    r.toggleAttribute('animated', p.animate)
    r.setStyles(bookCSS(p))
}
const label = () => R.loc?.tocItem?.label?.trim() ?? ''
const relocate = ({ detail: l }) => {
    R.loc = l
    const n = l.location?.next, total = l.location?.total
    post('loc', { cfi: l.cfi, fraction: l.fraction ?? 0, index: l.section.current, total: l.section.total, chapter: label(), href: l.tocItem?.href ?? null, minutes: !R.fixed && l.time?.section > 0 ? Math.max(1, Math.round(l.time.section)) : 0,
        end: n && total ? n / total : null, back: R.view.history.canGoBack, half: R.fixed ? R.view.renderer.half ?? null : null, last: R.fixed && l.section.current >= l.section.total - (contents().length || 1),
        text: R.fixed ? '' : l.range?.toString().trim().replace(/\s+/g, ' ').slice(0, 90) ?? '' })
}
/** Dónde está un rango en la pantalla, en píxeles CSS. */
const rectOf = (range, doc) => {
    const rs = [...range.getClientRects()].map(r => toWindow(r, doc)).filter(r => r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight)
    return rs.length ? { left: rs[0].left, right: rs[0].right, top: Math.min(...rs.map(r => r.top)), bottom: Math.max(...rs.map(r => r.bottom)) } : { left: 0, right: innerWidth, top: innerHeight, bottom: innerHeight }
}
const strip = s => s.replace(/[ \t]*\n[ \t]*/g, R.fixed ? ' ' : '\n').trim()
const onLoad = ({ detail: { doc, index } }) => {
    let t, down = false, had = false, hit = false
    R.hitQuote = () => { hit = true }
    const check = () => {
        clearTimeout(t)
        t = setTimeout(() => {
            if (down) return
            const s = doc.getSelection(), text = s && !s.isCollapsed && s.rangeCount ? strip(s.toString()) : ''
            if (!text) { if (had) { had = false; post('unsel') } return }
            had = true
            const range = s.getRangeAt(0)
            post('sel', { text, index, cfi: R.view.getCFI(index, range), chapter: label(), rect: rectOf(range, doc) })
        }, 200)
    }
    doc.addEventListener('pointerdown', () => { down = true })
    for (const e of ['pointerup', 'pointercancel', 'touchend', 'touchcancel']) doc.addEventListener(e, () => { down = false; check() })
    doc.addEventListener('selectionchange', check)
    doc.addEventListener('contextmenu', e => { if (doc.getSelection()?.isCollapsed) e.preventDefault() })
    doc.addEventListener('click', e => {
        if (e.target.closest?.('a[href]')) return
        const s = doc.getSelection()
        setTimeout(() => {
            if (hit) { hit = false; return }
            if (s && !s.isCollapsed) return
            const q = R.fixed && HL.hitFixed(doc, index, e.clientX, e.clientY)
            const p = toWindow({ left: e.clientX, top: e.clientY, right: e.clientX, bottom: e.clientY }, doc)
            q ? post('quote', { id: q.id, rect: p }) : post('tap', { x: p.left / innerWidth, y: p.top / innerHeight })
        })
    })
    HL.onDocLoad(doc, index)
}
page.addEventListener('click', e => post('tap', { x: e.clientX / innerWidth, y: e.clientY / innerHeight }))

const tocOf = list => (list ?? []).map(x => ({ label: x.label?.trim() || 'Sin título', href: x.href ?? null, items: tocOf(x.subitems) }))
const sentence = () => { const c = contents(); return (c.find(x => x.index === R.loc?.section?.current) ?? c[0])?.doc }
let spoken = null
const mark = r => {
    const doc = spoken?.doc, W = doc?.defaultView
    if (!W?.Highlight) return
    W.CSS.highlights.delete('tts')
    if (!r) return
    if (!doc.getElementById('lumbre-tts')) doc.head.append(Object.assign(doc.createElement('style'), { id: 'lumbre-tts', textContent: '::highlight(tts){background:#4fa3e066}' }))
    W.CSS.highlights.set('tts', new W.Highlight(r))
}
const base64 = blob => new Promise((ok, ko) => { const r = new FileReader(); r.onload = () => ok(r.result.slice(r.result.indexOf(',') + 1)); r.onerror = () => ko(r.error); r.readAsDataURL(blob) })

const api = {
    /** `url`: de dónde se lee el archivo; `wantMeta`: el libro aún no tiene portada ni autor. */
    async open({ url, name, format, at, reading, themes, fonts, anns, wantMeta }) {
        api.close()
        const mine = ++gen
        Object.assign(prefs.reading, reading); prefs.themes.list = themes ?? []
        setUserFonts(fonts ?? [])
        const res = await fetch(url)
        if (!res.ok) throw new Error('No se pudo leer el archivo')
        const file = new File([await res.blob()], name)
        R.fixed = isPaged(format); R.comic = false; R.anns = anns ?? []; R.book = { id: '', title: name, format }
        const doc = R.doc = await openBook(file, format, {})
        if (mine !== gen) return
        if (R.fixed) doc.rendition = { ...doc.rendition, spread: prefs.reading.fxSpread === 'none' ? 'none' : doc.rendition?.spread }
        const view = R.view = document.createElement('foliate-view')
        page.replaceChildren(view)
        view.addEventListener('load', onLoad)
        view.addEventListener('relocate', e => { if (R.view === view) relocate(e) })
        view.addEventListener('create-overlay', e => HL.drawAll(e.detail.index))
        view.addEventListener('draw-annotation', HL.drawer)
        view.addEventListener('show-annotation', e => { R.hitQuote?.(); const a = R.anns.find(x => x.cfi === e.detail.value); if (a) post('quote', { id: a.id, rect: rectOf(e.detail.range, e.detail.range.startContainer.ownerDocument) }) })
        view.addEventListener('external-link', e => { e.preventDefault(); post('link', { href: e.detail.href_ }) })
        await view.open(doc)
        R.fixed = view.isFixedLayout; R.comic = R.fixed && format === 'epub'
        style()
        post('ready', { toc: tocOf(doc.toc), total: doc.sections.length, fixed: R.fixed, lang: view.language?.locale?.language ?? '', dir: doc.dir ?? 'ltr' })
        await view.init({ lastLocation: at ?? null })
        if (!R.loc) await view.goTo(0) // una posición de otra versión del libro puede no existir
        // hay libros, sobre todo MOBI, que empiezan con una sección vacía
        for (let i = 0; !at && !R.fixed && i < 3; i++) {
            const c = view.renderer.getContents()[0]
            if (!c?.doc.body || c.doc.body.textContent.trim() || c.doc.querySelector('img,svg,video,canvas,object') || !view.book.sections[c.index + 1]) break
            await view.goTo(c.index + 1)
        }
        post('open', { pages: !!pages() })
        if (wantMeta) try {
            const m = readMeta(doc, file, format), cover = await Promise.resolve(doc.getCover?.()).catch(() => null)
            if (mine === gen) post('meta', { ...m, cover: cover ? await base64(cover) : null })
        } catch (e) { console.warn(e) }
    },
    close() { api.pages(null); gen++; mark(); spoken = null; HL.reset(); R.found = null; try { R.view?.close(); R.doc?.destroy?.() } catch (e) { console.warn(e) } R.view = R.doc = R.loc = null; page.replaceChildren() },
    next: () => R.view?.next(), prev: () => R.view?.prev(),
    left: () => R.doc?.dir === 'rtl' ? R.view.next() : R.view?.prev(), right: () => R.doc?.dir === 'rtl' ? R.view.prev() : R.view?.next(),
    back: () => R.view?.history.back(),
    goTo: x => HL.jump(x), fraction: f => R.fixed ? R.view.goTo(Math.min(R.doc.sections.length - 1, Math.floor(f * R.doc.sections.length))) : R.view.goToFraction(f),
    style(reading, themes) { Object.assign(prefs.reading, reading); prefs.themes.list = themes ?? prefs.themes.list; style() },
    /** Deja dibujadas estas citas y ninguna más. */
    anns(list) { const old = R.anns; if (!R.fixed) for (const a of old) if (a.type !== 'mark') HL.hide(a); R.anns = list; if (R.fixed) HL.repaintFixed(); else for (const a of list) if (a.type !== 'mark') HL.show(a) },
    clear() { for (const c of contents()) c.doc?.getSelection()?.removeAllRanges() },
    async search(query, id) {
        const mine = gen; api.searching = id
        let n = 0
        const send = (group, items) => { if (items.length) { n += items.length; post('hits', { id, group, items }) } }
        if (R.fixed) for (const [index, s] of R.doc.sections.entries()) {
            const low = ((await s.getText?.()) ?? '').replace(/\s+/g, ' '), hay = low.toLowerCase(), q = query.toLowerCase(), items = []
            if (mine !== gen || api.searching !== id) return
            for (let i = hay.indexOf(q); i >= 0 && items.length < 20; i = hay.indexOf(q, i + q.length)) items.push({ index, pre: low.slice(Math.max(0, i - 50), i), match: low.slice(i, i + q.length), post: low.slice(i + q.length, i + q.length + 60) })
            send(`Página ${index + 1}`, items)
        } else for await (const r of R.view.search({ query })) {
            if (mine !== gen || api.searching !== id) return
            if (r.subitems) send(r.label || 'Sin capítulo', r.subitems.map(x => ({ cfi: x.cfi, ...x.excerpt })))
            else if (r.progress) post('searching', { id, progress: r.progress })
            if (n > 1000) break
        }
        post('searched', { id })
    },
    async hit(x) { if (x.cfi) return R.view.goTo(x.cfi); R.found = R.aim = { index: x.index, query: x.match }; await R.view.goTo(x.index); HL.repaintFixed() },
    endSearch() { api.searching = null; R.found = null; if (R.fixed) HL.repaintFixed(); else R.view?.clearSearch() },
    /** Frases de la sección actual para leerlas en voz alta. Al terminar, la app pide `more` y sigue en la siguiente. */
    speech(more) {
        const run = async () => {
            mark()
            if (more) { const n = R.loc.section.current + 1; if (n >= R.doc.sections.length) return post('speech', { list: null }); await R.view.goTo(n); await new Promise(ok => setTimeout(ok, R.fixed ? 900 : 150)) }
            const doc = sentence(), list = doc ? sentences(doc, more || R.fixed ? null : R.loc?.range) : []
            spoken = { doc, list }
            post('speech', { list: list.map(x => x[0]) })
        }
        return run()
    },
    /** Miniaturas por encima del libro, a partir de `top`; con null se quitan. Al elegir una avisa con `paged`. */
    pages(top, colors) {
        const box = document.querySelector('#pages')
        box.querySelector('.strips')?.dispatchEvent(new Event('leave'))
        box.replaceChildren(); box.hidden = top == null
        if (box.hidden) return
        box.style.top = `${top}px`
        for (const [k, v] of Object.entries(colors)) box.style.setProperty(`--${k}`, v)
        box.append(pages()(async t => {
            api.pages(null); post('paged')
            if (t?.anchor == null) return R.view.goTo(t)
            await R.view.renderer.goTo(t)
            R.view.history.pushState(R.loc.cfi)
        }))
        box.querySelector('.thumbs .on')?.scrollIntoView({ block: 'center' })
    },
    async say(i) { const r = spoken?.list[i]?.[1]; mark(r); if (r && !R.fixed) await R.view.renderer.scrollToAnchor(r) },
}
globalThis.Lector = Object.fromEntries(Object.entries(api).map(([k, f]) => [k, (...a) => { try { const r = f(...a); r?.catch?.(fail) } catch (e) { fail(e) } }]))
post('hello')
