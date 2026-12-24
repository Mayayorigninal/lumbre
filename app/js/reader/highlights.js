// Dibuja citas sobre el texto. Los libros con texto fluido usan el Overlayer de foliate-js;
// los de páginas fijas (PDF, DJVU), que no lo tienen, la API CSS Custom Highlight.
import { Overlayer } from '../../vendor/foliate-js/overlayer.js'
import { COLORS } from '../config.js'
import { R } from './state.js'

const fixedDocs = new Map() // índice de página -> documento
const rangeIn = (doc, cfi) => { try { return R.view.resolveCFI(cfi).anchor(doc) } catch { return null } }
/** Las citas de PDF hechas en la app de Android solo señalan la página (sin «!»): se buscan por su texto. */
const rangeOf = (doc, a) => R.fixed && a.text && !a.cfi.includes('!') ? findIn(doc, a.text) : rangeIn(doc, a.cfi)

const paint = (index, doc) => {
    const HL = doc.defaultView?.Highlight, reg = doc.defaultView?.CSS?.highlights
    if (!HL || !reg) return
    reg.clear()
    let css = ''
    for (const [name, color] of Object.entries(COLORS)) {
        const ranges = R.anns.filter(a => a.type !== 'mark' && a.index === index && a.color === name).map(a => rangeOf(doc, a)).filter(Boolean)
        if (!ranges.length) continue
        reg.set(`c-${name}`, new HL(...ranges))
        css += `::highlight(c-${name}){background:${color}70}`
    }
    if (R.found && R.found.index === index) {
        const r = findIn(doc, R.found.query)
        if (r) { reg.set('found', new HL(r)); css += '::highlight(found){background:#ff9800a0}' }
    }
    // en páginas dobles partidas, muestra la mitad donde está lo que se busca
    const goal = R.aim?.index === index && (R.aim.cfi ? rangeIn(doc, R.aim.cfi) : findIn(doc, R.aim.query))
    if (goal && goal.getClientRects().length) { const b = goal.getClientRects()[0], w = pageWidth(doc); if (w) R.view.renderer.reveal((b.left + b.width / 2) / w); R.aim = null }
    let st = doc.getElementById('lumbre-hl')
    if (!st) { st = doc.createElement('style'); st.id = 'lumbre-hl'; doc.head.append(st) }
    st.textContent = css
}
const pageWidth = doc => doc.defaultView.frameElement?.offsetWidth ?? 0
export const findIn = (doc, query) => {
    const nodes = [], w = doc.createTreeWalker(doc.querySelector('.textLayer') ?? doc.body, NodeFilter.SHOW_TEXT)
    let s = ''
    for (let n; (n = w.nextNode());) { nodes.push([n, s.length]); s += n.data }
    if (!s || !query.trim()) return null
    const strip = x => x.toLowerCase()
    let i = strip(s).indexOf(strip(query)), len = query.length
    if (i < 0) { const m = new RegExp(query.trim().split(/\s+/).map(x => x.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('\\s*'), 'i').exec(s); if (!m) return null; i = m.index; len = m[0].length }
    const at = p => { const [n, o] = nodes.findLast(([, o]) => o <= p); return [n, Math.min(p - o, n.length)] }
    const r = doc.createRange()
    r.setStart(...at(i)); r.setEnd(...at(i + len))
    return r
}

export const onDocLoad = (doc, index) => {
    if (!R.fixed) return
    fixedDocs.set(index, doc)
    let t
    // la capa de texto del PDF se rehace al cambiar el zoom
    const later = () => { clearTimeout(t); t = setTimeout(() => paint(index, doc), 120) }
    const layer = doc.querySelector('.textLayer')
    if (layer) new MutationObserver(later).observe(layer, { childList: true })
    later()
}
export const drawAll = index => { if (!R.fixed) for (const a of R.anns) if (a.type !== 'mark' && a.index === index) R.view.addAnnotation({ value: a.cfi, color: a.color, style: a.style }) }
export const show = a => R.fixed ? repaintFixed() : R.view.addAnnotation({ value: a.cfi, color: a.color, style: a.style })
export const hide = a => R.fixed ? repaintFixed() : R.view.deleteAnnotation({ value: a.cfi })
/** Va a una cita; en páginas dobles partidas, además a la mitad donde está. */
export const jump = async cfi => {
    if (R.fixed) R.aim = { index: R.view.resolveNavigation(cfi)?.index, cfi }
    await R.view.goTo(cfi)
    if (R.fixed) repaintFixed()
}
export const repaintFixed = () => { for (const [i, d] of fixedDocs) d.defaultView ? paint(i, d) : fixedDocs.delete(i) }
export const reset = () => fixedDocs.clear()
export const drawer = e => {
    const { draw, annotation: a } = e.detail
    const color = COLORS[a.color] ?? COLORS.yellow
    a.style === 'underline' ? draw(Overlayer.underline, { color }) : draw(Overlayer.highlight, { color })
}
/** Cita bajo un punto en páginas fijas. */
export const hitFixed = (doc, index, x, y) => R.anns.find(a => a.type !== 'mark' && a.index === index
    && [...rangeOf(doc, a)?.getClientRects() ?? []].some(r => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom))
