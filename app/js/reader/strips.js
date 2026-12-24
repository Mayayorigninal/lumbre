// Miniaturas de páginas.
//
// En páginas fijas las da el propio formato. En texto fluido, un capítulo maquetado en columnas ya es una tira con todas sus páginas una tras otra. Cada fila
// es ese capítulo reducido, con un botón encima de cada página; solo se cargan las filas visibles.
import { h } from '../ui.js'
import { prefs } from '../prefs.js'
import { bookCSS, patternCSS, themeOf } from '../themes.js'
import { R, contents, wait } from './state.js'

const HEIGHT = 190 // alto de cada miniatura
const styles = el => [...el.style].map(k => [k, el.style.getPropertyValue(k)])
const apply = (el, list) => { for (const [k, v] of list) el.style.setProperty(k, v, 'important') }

/** Medidas de página: las del lector, para que cada miniatura sea la página real. */
const geometry = () => {
    const box = R.root.querySelector('.page').getBoundingClientRect(), doc = contents()[0]?.doc
    if (prefs.reading.flow === 'paginated' && doc?.documentElement.style.columnWidth) {
        const f = doc.documentElement
        return { width: parseFloat(f.style.width), height: parseFloat(f.style.height), root: styles(f), body: styles(doc.body), exact: true }
    }
    // en paso vertical no hay páginas: se maqueta en hojas del tamaño de la pantalla, o más estrechas
    const width = Math.min(box.width, 620), height = Math.min(box.height, width * 1.45), gap = width * 0.12
    return { width, height, body: [['margin', '0'], ['max-width', 'none']], root: Object.entries({
        'box-sizing': 'border-box', 'column-width': `${Math.trunc(width - gap)}px`, 'column-gap': `${gap}px`, 'column-fill': 'auto',
        width: `${width}px`, height: `${height}px`, padding: `0 ${gap / 2}px`, overflow: 'hidden', 'overflow-wrap': 'break-word' }) }
}

/** Título de cada sección, según el índice. */
const titles = async () => {
    const map = new Map()
    const walk = async items => { for (const it of items ?? []) {
        const i = (await Promise.resolve(R.doc.resolveHref?.(it.href)).catch(() => null))?.index
        if (i != null && !map.has(i)) map.set(i, it.label?.trim())
        await walk(it.subitems)
    } }
    await walk(R.doc.toc)
    return map
}

const strips = go => {
    const geo = geometry(), k = HEIGHT / geo.height, w = geo.width * k
    const here = R.loc?.section?.current, theme = themeOf(prefs.reading.theme), css = bookCSS(prefs.reading)
    const el = h('div', { class: 'strips' }), open = new Map()

    const unload = row => { const o = open.get(row); if (!o) return; open.delete(row); o.gone = true; o.frame?.remove(); if (o.loaded) R.doc.sections[o.i]?.unload?.() }
    const load = async row => {
        if (open.has(row)) return
        const i = +row.dataset.i, o = { i }, strip = row.querySelector('.strip')
        open.set(row, o)
        try {
            const src = await R.doc.sections[i].load()
            o.loaded = true
            if (o.gone) return R.doc.sections[i]?.unload?.()
            // sandbox sin allow-scripts: una miniatura no necesita ejecutar nada
            const frame = o.frame = h('iframe', { sandbox: 'allow-same-origin', scrolling: 'no', tabIndex: -1, 'aria-hidden': 'true', style: `width:${geo.width}px;height:${geo.height}px;transform:scale(${k})` })
            const ready = new Promise(ok => frame.addEventListener('load', ok, { once: true }))
            frame.src = src
            strip.prepend(frame)
            await ready
            if (o.gone) return
            const doc = frame.contentDocument
            const st = doc.createElement('style')
            st.textContent = `${css}\nimg,svg,video{max-width:100%!important;max-height:${geo.height - 60}px!important;object-fit:contain;break-inside:avoid}`
            ;(doc.head ?? doc.documentElement).append(st)
            apply(doc.documentElement, geo.root)
            apply(doc.body, geo.body)
            await Promise.race([doc.fonts.ready, wait(1500)])
            if (o.gone) return
            const range = doc.createRange()
            range.selectNodeContents(doc.body)
            const r = range.getBoundingClientRect(), left = doc.documentElement.getBoundingClientRect().left
            const cur = i === here ? R.view.renderer : null
            // en la sección abierta manda la cuenta del lector
            const n = cur && geo.exact ? cur.pages - 2 : Math.max(1, Math.ceil((r.right - left - 1) / geo.width))
            const at = !cur ? -1 : geo.exact ? cur.page - 1 : Math.min(n - 1, Math.floor((cur.start / cur.viewSize) * n))
            frame.style.width = `${n * geo.width}px`
            strip.style.width = `${n * w}px`
            strip.querySelectorAll('button').forEach(b => b.remove())
            strip.append(...Array.from({ length: n }, (_, p) => h('button', { class: p === at ? 'on' : '', style: `left:${p * w}px;width:${w}px`, 'aria-label': `${row.dataset.name}, página ${p + 1} de ${n}`,
                onclick: () => go({ index: i, anchor: prefs.reading.flow === 'scrolled' ? p / n : p / Math.max(1, n - 1) }) }, h('em', {}, p + 1))))
            row.querySelector('.mut').textContent = n === 1 ? '1 página' : `${n} páginas`
            if (at > 0) strip.parentElement.scrollLeft = at * w - 40
        } catch (e) { console.warn(e); unload(row) }
    }
    const io = new IntersectionObserver(es => { for (const e of es) e.isIntersecting ? load(e.target) : unload(e.target) }, { rootMargin: '300px' })
    el.addEventListener('leave', () => { io.disconnect(); for (const row of [...open.keys()]) unload(row) })
    titles().then(names => {
        let last = ''
        for (const [i, s] of R.doc.sections.entries()) {
            if (s.linear === 'no') continue
            const name = names.get(i) ?? (last ? `${last} (sigue)` : 'Inicio')
            if (names.has(i)) last = names.get(i)
            const row = h('section', { 'data-i': String(i), 'data-name': name, class: i === here ? 'here' : '' }, h('h3', {}, h('span', {}, name), h('span', { class: 'sm mut' })),
                h('div', { class: 'reel', style: `height:${HEIGHT}px` }, h('div', { class: 'strip', style: `width:${w}px;height:${HEIGHT}px;background:${patternCSS(theme)};color-scheme:${R.root.querySelector('.page').style.colorScheme}` })))
            el.append(row)
        }
        el.querySelector('.here')?.scrollIntoView({ block: 'center' })
        el.querySelectorAll('section').forEach(row => io.observe(row))
    })
    return el
}

const thumbs = go => {
    const io = new IntersectionObserver(async es => {
        for (const { isIntersecting, target } of es) if (isIntersecting) {
            io.unobserve(target)
            try {
                const src = URL.createObjectURL(await R.doc.sections[target.dataset.i].getThumb())
                target.prepend(h('img', { src, alt: '', onload: () => URL.revokeObjectURL(src) }))
            } catch (e) { console.warn(e) }
        }
    }, { rootMargin: '200px' })
    const marks = new Set(R.anns.filter(a => a.type === 'mark').map(a => a.index))
    return h('div', { class: 'thumbs', style: 'padding:12px' }, R.doc.sections.map((_, i) => {
        const b = h('button', { 'data-i': String(i), class: i === R.loc?.section?.current ? 'on' : '', 'aria-label': `Página ${i + 1}`, onclick: () => go(i) }, marks.has(i) && h('i'), h('em', {}, i + 1))
        io.observe(b)
        return b
    }))
}

/** Las tiras de miniaturas solo saben leer de izquierda a derecha. */
const horizontal = () => { const d = contents()[0]?.doc; return R.doc.dir !== 'rtl' && !!d && getComputedStyle(d.body).writingMode.startsWith('horizontal') && getComputedStyle(d.body).direction === 'ltr' }
/** Quien dibuja las miniaturas de este libro, o nada si no se puede. */
export const pages = () => R.doc.sections[0]?.getThumb ? thumbs : !R.fixed && horizontal() ? strips : null
