// Panel lateral con contenidos, señaladores, citas y miniaturas de páginas.
import * as db from '../db.js'
import { h, icon, iconBtn, sheet, toast, date } from '../ui.js'
import { quoteCard } from '../library/quotes.js'
import { R } from './state.js'
import { hide, jump } from './highlights.js'
import { pages } from './strips.js'

const tocTree = (items, go, depth = 0) => h('div', { class: 'toc' }, items.map(it => {
    const on = R.loc?.tocItem === it
    const has = it.subitems?.length
    const inside = has && JSON.stringify(it.subitems.map(x => x.href)).includes(JSON.stringify(R.loc?.tocItem?.href ?? '\0'))
    const kids = has && tocTree(it.subitems, go, depth + 1)
    if (kids) kids.hidden = !inside && depth > 0
    const line = h('div', { style: `padding-left:${10 + depth * 16}px` }, h('button', { class: `l ${on ? 'on' : ''}`, onclick: () => go(it.href) }, it.label?.trim() || 'Sin título'),
        has && iconBtn('next', 'Mostrar u ocultar apartados', e => { kids.hidden = !kids.hidden; e.currentTarget.classList.toggle('open', !kids.hidden) }, kids.hidden ? '' : 'open'))
    return [line, kids]
}))

export const openContents = (tab = 'toc') => {
    const go = async t => {
        s.close()
        if (t?.anchor == null) return R.view.goTo(t)
        await R.view.renderer.goTo(t) // página concreta dentro de una sección
        R.view.history.pushState(R.loc.cfi)
    }
    const body = h('div')
    const marks = () => R.anns.filter(a => a.type === 'mark').sort((a, b) => a.fraction - b.fraction)
    const TABS = {
        toc: ['Contenidos', () => R.doc.toc?.length ? tocTree(R.doc.toc, go) : h('p', { class: 'empty' }, 'Este documento no trae índice.')],
        marks: ['Señaladores', () => marks().length ? marks().map(a => h('div', { class: 'opt', style: 'border-bottom:1px solid var(--line)' }, h('button', { class: 'hit', style: 'border:0;flex:1;width:auto', onclick: () => go(a.cfi) }, h('strong', {}, a.chapter || 'Señalador'), h('p', { class: 'sm mut' }, `${Math.round(a.fraction * 100)} % · ${date(a.created)}`), a.text && h('p', { class: 'sm' }, a.text)),
            iconBtn('trash', 'Eliminar señalador', async () => { R.anns = R.anns.filter(x => x !== a); await db.tombstone('annotations', a.id); R.refresh(); draw('marks') })))
            : h('p', { class: 'empty' }, 'Toca la esquina superior derecha de la página para poner un señalador.')],
        quotes: ['Citas', () => { const l = R.anns.filter(a => a.type !== 'mark'); return l.length ? l.sort((a, b) => a.index - b.index || a.created - b.created).map(a => quoteCard(a, null, { onopen: () => { s.close(); jump(a.cfi) } })) : h('p', { class: 'empty' }, 'Selecciona texto y elige un color para guardar una cita.') }],
        ...pages() && { pages: ['Páginas', () => pages()(go)] },
    }
    const tabs = h('div', { class: 'tabs', role: 'tablist' })
    const clean = () => body.querySelector('.strips')?.dispatchEvent(new Event('leave'))
    const draw = id => {
        tabs.replaceChildren(...Object.entries(TABS).map(([k, [n]]) => h('button', { role: 'tab', 'aria-selected': String(k === id), class: k === id ? 'on' : '', onclick: () => draw(k) }, n)))
        clean()
        body.replaceChildren(...[TABS[id][1]()].flat())
        body.querySelector('.on')?.scrollIntoView({ block: 'center' })
    }
    const s = sheet(R.book.title, body, { kind: 'side', onclose: async () => {
        clean()
        // las citas pueden haberse editado o borrado desde el panel
        const now = new Map((await db.live('annotations')).filter(a => a.book === R.book?.id).map(a => [a.id, a]))
        if (!R.view) return
        for (const a of [...R.anns]) if (!now.has(a.id)) { R.anns.splice(R.anns.indexOf(a), 1); hide(a) } else Object.assign(a, now.get(a.id))
        R.refresh()
    } })
    s.box.querySelector('header').after(tabs)
    draw(tab)
}

export const toggleMark = async () => {
    const { cfi, fraction = 0, section, range } = R.loc ?? {}
    if (!cfi) return
    const old = markHere()
    if (old) { R.anns = R.anns.filter(a => a !== old); await db.tombstone('annotations', old.id) }
    else R.anns.push(await db.put('annotations', { id: db.uid(), book: R.book.id, type: 'mark', cfi, index: section.current, fraction, end: R.loc.end, created: Date.now(), chapter: R.loc.tocItem?.label?.trim() ?? (R.fixed ? `Página ${section.current + 1}` : ''), text: R.fixed ? '' : range?.toString().trim().replace(/\s+/g, ' ').slice(0, 90) ?? '' }))
    R.refresh()
    toast(old ? 'Señalador quitado' : 'Señalador añadido', 1400)
}
export const markHere = () => R.anns?.find(a => a.type === 'mark' && (a.cfi === R.loc?.cfi || (!R.fixed && a.index === R.loc?.section?.current && inPage(a))))
const inPage = a => { const n = R.loc.location?.next; return n && a.fraction >= R.loc.fraction - 1e-6 && a.fraction < n / R.loc.location.total - 1e-6 }
