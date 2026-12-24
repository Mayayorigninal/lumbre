// Barra que aparece al seleccionar texto o tocar una cita: colores, nota, diccionario, traducir…
import * as db from '../db.js'
import { h, icon, toast } from '../ui.js'
import { COLORS, COLOR_NAMES } from '../config.js'
import { prefs } from '../prefs.js'
import { openExternal } from '../platform.js'
import { editNote, copyText } from '../library/quotes.js'
import { lookup } from '../dictionary.js'
import { R, contents, toWindow } from './state.js'
import { show, hide } from './highlights.js'
import * as tts from './tts.js'

let bar, pill, lastColor = 'yellow'
export const closeBar = () => { bar?.remove(); pill?.remove(); bar = pill = null }
export const barOpen = () => !!bar

const chapter = () => R.loc?.tocItem?.label?.trim() ?? (R.fixed ? `Página ${(R.loc?.section?.current ?? 0) + 1}` : '')
const open = (ctx) => {
    closeBar()
    const { text, doc, index, range } = ctx
    let ann = ctx.ann
    const done = () => { closeBar(); for (const c of contents()) c.doc?.getSelection()?.removeAllRanges() }
    const save = async patch => {
        if (ann) { hide(ann); Object.assign(ann, await db.put('annotations', { ...ann, ...patch })) }
        else {
            ann = await db.put('annotations', { id: db.uid(), book: R.book.id, type: 'quote', cfi: R.view.getCFI(index, range), index, text, note: '', color: lastColor, chapter: chapter(), created: Date.now(), ...patch })
            R.anns.push(ann)
        }
        show(ann)
        return ann
    }
    const colors = h('div', { class: 'hl', role: 'group', 'aria-label': 'Color de la cita' }, Object.entries(COLORS).map(([id, c]) =>
        h('button', { class: `c ${ann?.color === id ? 'on' : ''}`, style: `--c:${c}`, 'aria-label': COLOR_NAMES[id], title: COLOR_NAMES[id], onclick: async () => { lastColor = id; await save({ color: id }); done() } })))
    const tool = (ic, label, f) => h('button', { onclick: f }, icon(ic), label)
    const word = text.trim()
    bar = h('div', { class: 'sel', role: 'toolbar', 'aria-label': 'Texto seleccionado' }, h('div', { class: 'tools' },
        tool('copy', 'Copiar', () => { copyText(text); done() }),
        tool('note', 'Nota', async () => { const a = await save({}); done(); Object.assign(a, await editNote(a)) }),
        tool('underline', 'Subrayar', async () => { await save({ style: ann?.style === 'underline' ? '' : 'underline' }); done() }),
        word.split(/\s+/).length <= 4 && tool('dict', 'Diccionario', () => { done(); lookup(word, { book: R.book, lang: R.view.language?.locale?.language }) }),
        word.split(/\s+/).length > 4 && tool('sound', 'Escuchar', () => { done(); tts.repeat(text) }),
        ann ? tool('trash', 'Eliminar', async () => { hide(ann); R.anns = R.anns.filter(x => x.id !== ann.id); if (!R.fixed) hide(ann); await db.tombstone('annotations', ann.id); if (R.fixed) show(ann); done(); toast('Cita eliminada') })
            : tool('more', 'Más', () => more.hidden = !more.hidden)))
    const more = h('div', { class: 'tools', hidden: true },
        tool('text', 'Traducir', () => { openExternal(`https://translate.google.com/?sl=auto&tl=${prefs.app.transLang}&text=${encodeURIComponent(text.slice(0, 4000))}`); done() }),
        tool('search', 'Buscar en la web', () => { openExternal(`https://www.google.com/search?q=${encodeURIComponent(text.slice(0, 300))}`); done() }),
        tool('sound', 'Escuchar', () => { done(); tts.repeat(text) }),
        navigator.share && tool('save', 'Compartir', () => { navigator.share({ text: `«${text}»\n— ${R.book.title}` }).catch(() => {}); done() }))
    bar.append(more)
    if (ann?.note) bar.append(h('p', { style: 'padding:6px 10px;white-space:pre-wrap;max-height:120px;overflow:auto' }, ann.note))
    pill = colors
    R.root.append(bar, colors)
    const rs = [...range.getClientRects()].map(r => toWindow(r, doc)).filter(r => r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight)
    const top = Math.min(...rs.map(r => r.top), innerHeight), bottom = Math.max(...rs.map(r => r.bottom), 0)
    const mid = rs.length ? (rs[0].left + rs[0].right) / 2 : innerWidth / 2
    const { width, height } = bar.getBoundingClientRect()
    bar.style.left = `${Math.max(8, Math.min(innerWidth - width - 8, mid - width / 2))}px`
    bar.style.top = `${top - height - 14 > 4 ? top - height - 14 : Math.min(bottom + 18, innerHeight - height - 90)}px`
}

const strip = s => s.replace(/[ \t]*\n[ \t]*/g, R.fixed ? ' ' : '\n').trim()
export const watch = (doc, index) => {
    let t, down = false
    const check = () => {
        clearTimeout(t)
        t = setTimeout(() => {
            if (down) return
            const s = doc.getSelection()
            const text = s && !s.isCollapsed && s.rangeCount ? strip(s.toString()) : ''
            if (text) open({ text, doc, index, range: s.getRangeAt(0).cloneRange() })
        }, 250)
    }
    doc.addEventListener('pointerdown', () => { down = true })
    doc.addEventListener('pointerup', () => { down = false; check() })
    doc.addEventListener('pointercancel', () => { down = false; check() })
    doc.addEventListener('selectionchange', check)
}
export const openFor = (ann, range, doc) => open({ text: ann.text, ann, range, doc, index: ann.index })
