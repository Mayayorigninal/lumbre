// Piezas de interfaz: elementos, iconos, navegación «atrás», hojas, menús y avisos.
export const h = (tag, props, ...kids) => {
    const el = document.createElement(tag)
    for (const [k, v] of Object.entries(props ?? {})) {
        if (v == null || v === false) continue
        if (k.startsWith('on')) el.addEventListener(k.slice(2), v)
        else if (k === 'class') el.className = v
        else if (k === 'style') el.style.cssText = v
        else if (k in el && typeof v !== 'string') el[k] = v
        else el.setAttribute(k, v === true ? '' : v)
    }
    el.append(...kids.flat(9).filter(x => x != null && x !== false))
    return el
}
export const $ = (s, root = document) => root.querySelector(s)

const P = {
    menu: 'M4 6h16M4 12h16M4 18h16', back: 'M20 12H5M11 5l-7 7 7 7', close: 'M6 6l12 12M18 6L6 18',
    search: 'M10.5 4a6.5 6.5 0 100 13 6.5 6.5 0 000-13zM15.5 15.5L21 21',
    more: 'M12 5.5v.01M12 12v.01M12 18.5v.01', add: 'M12 5v14M5 12h14',
    star: 'M12 3.5l2.6 5.5 6 .8-4.400 4.200 1.100 6L12 17l-5.300 3 1.100-6L3.400 9.800l6-.8z',
    clock: 'M12 3.500a8.500 8.500 0 100 17 8.500 8.500 0 000-17zM12 7.500V12l3 2',
    check: 'M4.500 12.500l5 5L19.500 7', book: 'M12 6.500C10 5 7 4.500 3.500 4.500v13.500c3.500 0 6.500.5 8.500 2 2-1.500 5-2 8.500-2V4.500C17 4.500 14 5 12 6.500zM12 6.500V20',
    books: 'M5 4h4v16H5zM9 4h4v16H9zM14 5.500l3.800-1 4 15-3.800 1z',
    user: 'M12 4a4 4 0 100 8 4 4 0 000-8zM4.500 20.500c.5-4 3.500-6 7.500-6s7 2 7.500 6',
    lock: 'M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 017 0v3',
    layers: 'M12 3.500l9 5-9 5-9-5zM3 13l9 5 9-5', folder: 'M3 6h6l2 2.500h10V19H3z',
    file: 'M6 3h8l4.500 4.500V21H6zM14 3v5h4.500', quote: 'M5 17c2.500-1 4-3 4-6V7H4v5h3M15 17c2.500-1 4-3 4-6V7h-5v5h3',
    dict: 'M5 4h13v16H6.500A1.500 1.500 0 015 18.500zM5 18.500A1.500 1.500 0 016.500 17H18M9 12.500l2.500-5.500 2.500 5.500M9.800 11h3.400',
    trash: 'M4 6.500h16M9 6.500V4h6v2.500M6 6.500l1 14h10l1-14M10 10.500v6M14 10.500v6',
    sync: 'M20 11a8 8 0 00-14.500-3.500L3.500 10M3.500 5v5h5M4 13a8 8 0 0014.500 3.500l2-2.500M20.500 19v-5h-5',
    cloudok: 'M7 18.500a4 4 0 01-.5-8 6 6 0 0111.500 1.200 3.500 3.500 0 01-.5 6.800zM9.300 13.500l2.200 2.200 3.700-3.900', cloudup: 'M7 18.500a4 4 0 01-.5-8 6 6 0 0111.500 1.200 3.500 3.500 0 01-.5 6.800zM12 16.500v-5M9.800 13.500l2.200-2.200 2.200 2.200',
    device: 'M7 3h10v18H7zM11 18h2',
    cloud: 'M7 18.500a4 4 0 01-.5-8 6 6 0 0111.500 1.200 3.500 3.500 0 01-.5 6.800zM12 11v5M9.800 14l2.200 2.200 2.200-2.200',
    gear: 'M12 8.500a3.500 3.500 0 100 7 3.500 3.500 0 000-7zM12 2.500v3M12 18.500v3M2.500 12h3M18.500 12h3M5.300 5.300l2.100 2.100M16.600 16.600l2.100 2.100M18.700 5.300l-2.100 2.100M7.400 16.600l-2.100 2.100',
    list: 'M4 5h4v5H4zM4 14h4v5H4zM11 7.500h9M11 16.500h9', grid: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z',
    sort: 'M7 5v14M3.500 15.500L7 19l3.500-3.500M13 6h8M13 12h6M13 18h4', mark: 'M6.500 3.500h11V21L12 16.500 6.500 21z',
    text: 'M3 19L8.500 5 14 19M5 14.500h7M14.500 19l3.200-8 3.300 8M15.500 16.500h4.500', toc: 'M8.500 6H20M8.500 12H20M8.500 18H20M4 6v.01M4 12v.01M4 18v.01',
    copy: 'M8 8h12v12H8zM16 8V4H4v12h4', note: 'M4 4h16v11l-5 5H4zM15 20v-5h5M8 9h8M8 13h4', underline: 'M7 4v7a5 5 0 0010 0V4M5 20h14',
    up: 'M5 15l7-7 7 7', down: 'M5 9l7 7 7-7', prev: 'M15 5l-7 7 7 7', next: 'M9 5l7 7-7 7', edit: 'M4 20l1-4.500L16 4.500 19.500 8 8.500 19z', save: 'M12 4v11M7.500 11L12 15.500 16.500 11M4 19.500h16',
    play: 'M8 5l11 7-11 7z', pause: 'M8 5v14M16 5v14', sound: 'M4 9.500v5h4l5 4v-13l-5 4zM16.500 9a4 4 0 010 6M19 6.500a8 8 0 010 11',
    sun: 'M12 8a4 4 0 100 8 4 4 0 000-8zM12 2.500v2.500M12 19v2.500M2.500 12H5M19 12h2.500M5.300 5.300L7 7M17 17l1.700 1.700M18.700 5.300L17 7M7 17l-1.700 1.700',
    undo: 'M4 9h11a5 5 0 010 10H8M4 9l4.500-4.500M4 9l4.500 4.500',
    history: 'M4 12a8.200 8.200 0 1 0 2.600-6L4 8.300M4 4v4.300h4.300M12 7.500V12l3.200 2', mask: 'M3 11.500h18M6.500 11.500L8 5l4 1.500L16 5l1.500 6.500M7.300 14a2.700 2.700 0 1 0 0 5.400 2.700 2.700 0 0 0 0-5.400zM16.700 14a2.700 2.700 0 1 0 0 5.400 2.700 2.700 0 0 0 0-5.400zM10 16.200c1.300-.8 2.700-.8 4 0', chart: 'M4 20.500h16M6.500 17v-5M11 17V5M15.500 17V9M20 17v-3', dice: 'M5 5h14v14H5zM9 9v.01M15 9v.01M12 12v.01M9 15v.01M15 15v.01', disk: 'M4 6c0-3 16-3 16 0v12c0 3-16 3-16 0zM4 6c0 3 16 3 16 0M4 12c0 3 16 3 16 0',
    turn: 'M7 3h7a2 2 0 0 1 2 2v5M4 8v11a2 2 0 0 0 2 2h7M20 12v7a2 2 0 0 1-2 2h-1M13 7l3 3 3-3M10 14l-3-3-3 3',
    pages: 'M12 5v15M12 5c-2-1.5-5-2-9-2v15c4 0 7 .5 9 2 2-1.5 5-2 9-2V3c-4 0-7 .5-9 2z',
    turnlock: 'M4 9V5a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v3M4 9v10a2 2 0 0 0 2 2h4M13 14h8v7h-8zM15 14v-1.5a2 2 0 0 1 4 0V14', palette: 'M12 3.500a8.500 8.500 0 100 17c1.500 0 2-1 1.500-2-.7-1.500.3-3 2-3H18a2.500 2.500 0 002.500-2.500c0-5-3.500-9.500-8.500-9.500zM8 11v.01M11 7.500v.01M15.500 8.500v.01',
}
export const icon = (name, cls = '') => {
    const NS = 'http://www.w3.org/2000/svg'
    const svg = document.createElementNS(NS, 'svg')
    svg.setAttribute('viewBox', '0 0 24 24')
    svg.setAttribute('class', `i ${cls}`)
    svg.setAttribute('aria-hidden', 'true')
    const p = document.createElementNS(NS, 'path')
    p.setAttribute('d', P[name])
    svg.append(p)
    return svg
}
export const iconBtn = (name, label, onclick, cls = '') =>
    h('button', { class: `ib ${cls}`, 'aria-label': label, title: label, onclick }, icon(name))

// El botón «atrás» (de Android o Escape) cierra lo último que se abrió.
const stack = []
let skip = 0
const commit = () => {
    for (const l of stack) if (!l.pushed) {
        l.pushed = true
        history.pushState({}, '')
    }
}
addEventListener('popstate', () => {
    // history.go() es asíncrono: lo abierto mientras tanto se registra al terminar
    if (skip) { if (!--skip) commit(); return }
    stack.pop()?.close()
})
export const pushLayer = close => {
    const layer = { close }
    stack.push(layer)
    if (!skip) commit()
    return () => drop(layer)
}
const drop = layer => {
    const i = stack.indexOf(layer)
    if (i < 0) return
    const removed = stack.splice(i)
    const n = removed.filter(x => x.pushed).length
    if (n) { skip++; history.go(-n) }
    removed.reverse().forEach(x => x.close())
}
export const closeAll = () => drop(stack[0])
export const goBack = () => stack.length ? (history.back(), true) : false
export const layerCount = () => stack.length

/** Hoja modal. `kind`: 'sheet' (inferior), 'dialog' (centrada) o 'side' (lateral). */
export const sheet = (title, body, { kind = 'sheet', onclose, actions, clear } = {}) => {
    const last = document.activeElement
    const box = h('section', { class: `box ${kind}`, role: 'dialog', 'aria-modal': 'true', 'aria-label': title, tabIndex: -1 },
        h('header', {}, h('h2', {}, title), iconBtn('close', 'Cerrar', () => close())),
        h('div', { class: 'body' }, body), actions && h('footer', {}, actions))
    const wrap = h('div', { class: `wrap ${kind} ${clear ? 'clear' : ''}`, onclick: e => e.target === wrap && close() }, box)
    document.body.append(wrap)
    const close = pushLayer(() => { wrap.remove(); last?.focus?.({ preventScroll: true }); onclose?.() })
    box.focus({ preventScroll: true })
    return { close, box, body: $('.body', box) }
}

export const confirmBox = (title, text, yes, danger) => new Promise(ok => {
    let r = false
    const s = sheet(title, h('p', {}, text), { kind: 'dialog', onclose: () => ok(r), actions: [
        h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'),
        h('button', { class: `btn main ${danger ? 'danger' : ''}`, onclick: () => { r = true; s.close() } }, yes)] })
})
export const promptBox = (title, value = '', { yes = 'Guardar', area, label } = {}) => new Promise(ok => {
    let r = null
    const inp = h(area ? 'textarea' : 'input', { class: 'field', rows: area ? '6' : null, 'aria-label': label ?? title })
    inp.value = value
    const done = () => { r = inp.value.trim(); s.close() }
    if (!area) inp.addEventListener('keydown', e => e.key === 'Enter' && done())
    const s = sheet(title, inp, { kind: 'dialog', onclose: () => ok(r), actions: [
        h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'),
        h('button', { class: 'btn main', onclick: done }, yes)] })
    inp.focus()
})
/** items: [icono, texto, acción, seleccionado] */
export const menu = (title, items) => {
    const s = sheet(title, h('div', { class: 'menu' }, items.filter(Boolean).map(([ic, text, f, on]) =>
        h('button', { class: on ? 'on' : '', onclick: () => { s.close(); f() } }, icon(ic), h('span', {}, text), on && icon('check')))))
    return s
}

let toastEl, toastT
export const toast = (text, ms = 3200) => {
    toastEl ??= document.body.appendChild(h('div', { class: 'toast', role: 'status' }))
    toastEl.textContent = text
    toastEl.classList.add('show')
    clearTimeout(toastT)
    if (ms) toastT = setTimeout(() => toastEl.classList.remove('show'), ms)
}
export const pct = x => `${Math.round((x || 0) * 100)} %`
export const size = n => n > 1048576 ? `${(n / 1048576).toLocaleString('es', { maximumFractionDigits: 1 })} MB` : `${Math.max(1, Math.round(n / 1024))} KB`
export const date = t => new Date(t).toLocaleDateString('es', { day: 'numeric', month: 'short', year: 'numeric' })
