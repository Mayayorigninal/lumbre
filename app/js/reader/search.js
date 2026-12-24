// Búsqueda dentro del libro, con historial y salto entre resultados.
import * as db from '../db.js'
import { h, icon, iconBtn, sheet } from '../ui.js'
import { R } from './state.js'
import { repaintFixed } from './highlights.js'

let hits = [], at = 0, gen = 0, bar
const fixedSearch = async function* (query) {
    const q = query.toLowerCase()
    for (const [index, s] of R.doc.sections.entries()) {
        if (!s.getText) return
        const t = (await s.getText()).replace(/\s+/g, ' '), low = t.toLowerCase()
        const subitems = []
        for (let i = low.indexOf(q); i >= 0 && subitems.length < 20; i = low.indexOf(q, i + q.length))
            subitems.push({ index, excerpt: { pre: t.slice(Math.max(0, i - 50), i), match: t.slice(i, i + q.length), post: t.slice(i + q.length, i + q.length + 60) } })
        yield { progress: (index + 1) / R.doc.sections.length }
        if (subitems.length) yield { label: `Página ${index + 1}`, subitems }
    }
}
const goHit = async i => {
    at = (i + hits.length) % hits.length
    const x = hits[at]
    if (R.fixed) { R.found = { index: x.index, query: x.excerpt.match }; R.aim = R.found; await R.view.goTo(x.index); repaintFixed() } else await R.view.goTo(x.cfi)
    bar?.remove()
    bar = h('div', { class: 'finder', role: 'toolbar', 'aria-label': 'Resultados' }, iconBtn('list', 'Ver resultados', () => openSearch(true)), h('span', {}, `${at + 1} / ${hits.length}`), iconBtn('prev', 'Anterior', () => goHit(at - 1)), iconBtn('next', 'Siguiente', () => goHit(at + 1)), iconBtn('close', 'Terminar búsqueda', endSearch))
    R.root.append(bar)
}
export const endSearch = () => { gen++; bar?.remove(); bar = null; hits = []; R.found = null; if (R.fixed) repaintFixed(); else R.view?.clearSearch() }

let lastQuery = ''
export const openSearch = async again => {
    const hist = await db.get('local', 'searches') ?? []
    const out = h('div', { 'aria-live': 'polite' })
    const hitEl = (x, i) => h('button', { class: 'hit', onclick: () => { s.close(); goHit(i) } }, x.excerpt.pre, h('mark', {}, x.excerpt.match), x.excerpt.post)
    const showHist = q => out.replaceChildren(...hist.filter(x => x.toLowerCase().includes(q.toLowerCase())).slice(0, 12).map(x => h('button', { class: 'hit', onclick: () => { inp.value = x; go() } }, x)))
    const inp = h('input', { class: 'field', type: 'search', 'aria-label': 'Buscar en el libro', placeholder: 'Buscar en el libro', enterkeyhint: 'search', onkeydown: e => e.key === 'Enter' && go(), oninput: () => showHist(inp.value) })
    const go = async () => {
        const query = inp.value.trim()
        if (query.length < 2) return
        endSearch()
        const g = gen
        lastQuery = query
        db.set('local', 'searches', [query, ...hist.filter(x => x !== query)].slice(0, 30))
        const state = h('p', { class: 'hit mut' }, 'Buscando…')
        out.replaceChildren(state)
        for await (const r of R.fixed ? fixedSearch(query) : R.view.search({ query })) {
            if (g !== gen) return
            if (r.subitems) {
                out.append(h('h3', { class: 'hit sm', style: 'color:var(--acc)' }, r.label || 'Sin capítulo'))
                for (const x of r.subitems) if (hits.push(x) <= 1000) out.append(hitEl(x, hits.length - 1))
            } else if (r.progress) state.textContent = `Buscando… ${Math.round(r.progress * 100)} %`
        }
        state.textContent = hits.length ? `${hits.length} resultados` : `«${query}» no aparece en este libro.`
    }
    const s = sheet('Buscar', [h('div', { style: 'padding:0 14px 10px;display:flex;gap:6px' }, inp, iconBtn('search', 'Buscar', () => go())), out], { kind: 'side' })
    if (again && hits.length) { inp.value = lastQuery; out.append(...hits.slice(0, 1000).map(hitEl)) } else { showHist(''); inp.focus() }
}
