// «Dispositivo y nube»: dónde está cada libro y acciones para pasarlo de un sitio a otro.
import * as db from '../db.js'
import { h, icon, confirmBox, size, toast } from '../ui.js'
import { placeOf, remoteBooks } from '../sync/cloud.js'
import { syncState, moveFiles } from '../sync/view.js'
import { coverEl } from './cover.js'
import { shownBooks } from '../manga/hide.js'

/** [icono de la portada, nombre corto, explicación] */
export const PLACES = {
    here: [null, 'Solo aquí', 'Solo en este dispositivo'],
    both: ['cloudok', 'Aquí y en la nube', 'En este dispositivo y en la nube'],
    cloud: ['cloud', 'Solo en la nube', 'Solo en la nube: se descarga al abrirlo'],
    away: ['device', 'En otro dispositivo', 'Ni aquí ni en la nube: lo tiene otro dispositivo'],
}
export const ACTIONS = {
    up: ['cloudup', 'Guardar también en la nube'],
    move: ['cloud', 'Dejar solo en la nube'],
    down: ['save', 'Descargar a este dispositivo'],
    only: ['device', 'Dejar solo en este dispositivo'],
    ask: ['sync', 'Pedirlo a mi otro dispositivo'],
}
export const CAN = { here: ['up', 'move'], both: ['move', 'only'], cloud: ['down', 'only'], away: ['ask'] }

const total = l => l.length ? size(l.reduce((n, b) => n + (b.size || 0), 0)) : '0 KB'
/** Pregunta antes de quitar una copia y la mueve. */
export const moveBooks = async (kind, books) => {
    if (!books.length) return
    if (!syncState.configured) return toast('Primero conecta tu nube en «Sincronización»', 5000)
    const what = books.length === 1 ? `«${books[0].title}»` : `${books.length} libros (${total(books)})`
    if (kind === 'move') {
        const linked = (await Promise.all(books.map(b => db.get('files', b.id)))).filter(f => f?.path)
        const warn = linked.length ? ` También se borrará ${linked.length === 1 ? `el archivo original, ${linked[0].path}` : `el archivo original de ${linked.length} libros que se leen desde sus carpetas`}.` : ''
        if (!await confirmBox('Dejar solo en la nube', `Se subirá ${what} y, tras comprobar que llegó entero, se quitará de este dispositivo.${warn} Para leerlo hará falta conexión la primera vez.`, 'Dejar en la nube', !!linked.length)) return
    }
    if (kind === 'only' && !await confirmBox('Dejar solo en este dispositivo', `Se quitará ${what} de la nube. Tus otros dispositivos no podrán descargarlo, salvo que ya lo tengan.`, 'Quitar de la nube', true)) return
    await moveFiles(kind, books)
    if (kind === 'ask') toast('Pedido. Llegará aquí cuando se sincronice el dispositivo que lo tiene.', 7000)
}

let tab = 'here'
const picked = new Set()
export const placesView = async (query, { go, draw }) => {
    if (!syncState.configured) return h('div', { class: 'empty' }, icon('cloud'), h('h2', {}, 'Aún no hay ninguna nube conectada'), h('p', {}, 'Conéctala para pasar libros entre dispositivos y ver dónde está cada uno.'), h('button', { class: 'btn main', onclick: () => go('sync') }, 'Conectar una nube'))
    const [all, keys, remote, space] = await Promise.all([db.live('books').then(shownBooks), db.keys('files'), remoteBooks(), db.get('local', 'space')])
    const files = new Set(keys), by = { here: [], both: [], cloud: [], away: [] }
    for (const b of all) { const p = placeOf(b, files.has(b.id), remote); if (!b.trash && !(p === 'away' && b.manga)) by[p].push(b) }
    const fold = s => (s ?? '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
    const list = by[tab].filter(b => fold(`${b.title} ${b.author}`).includes(fold(query))).sort((a, b) => b.size - a.size)
    for (const id of picked) if (!list.some(b => b.id === id)) picked.delete(id)
    const chosen = () => list.filter(b => picked.has(b.id))
    const bar = h('div', { class: 'pbar', 'aria-live': 'polite' })
    const paint = () => {
        const l = chosen()
        bar.hidden = !l.length
        bar.replaceChildren(h('span', {}, `${l.length} ${l.length === 1 ? 'elegido' : 'elegidos'} · ${total(l)}`),
            ...CAN[tab].map((k, i) => h('button', { class: i ? 'btn line' : 'btn main', disabled: syncState.busy, onclick: () => moveBooks(k, chosen()) }, ACTIONS[k][1].replace('Pedirlo', 'Pedir'))))
        for (const el of rows) el.box.checked = picked.has(el.id)
    }
    const rows = list.map(b => {
        const box = h('input', { type: 'checkbox', onchange: e => { e.target.checked ? picked.add(b.id) : picked.delete(b.id); paint() } })
        const wait = tab === 'here' && b.cloud || tab === 'away' && b.cloud
        const el = h('label', { class: 'prow' }, box, coverEl(b), h('div', { class: 'info' }, h('b', {}, b.title), h('p', { class: 'sm mut' }, [b.author, b.format.toUpperCase(), size(b.size)].filter(Boolean).join(' · ')), wait && h('p', { class: 'sm' }, tab === 'here' ? 'Pendiente de subir' : 'Pedido a tu otro dispositivo')))
        return { el, box, id: b.id }
    })
    const cloud = [...by.both, ...by.cloud]
    const out = h('div', { class: 'places' },
        h('div', { class: 'psum' }, h('div', {}, h('b', {}, total([...by.here, ...by.both])), h('span', { class: 'sm mut' }, `En este dispositivo · ${by.here.length + by.both.length}`)),
            h('div', {}, h('b', {}, total(cloud)), h('span', { class: 'sm mut' }, `En la nube · ${cloud.length}${space?.free != null ? ` · quedan ${size(space.free)}` : ''}`))),
        h('div', { class: 'chip' }, Object.entries(PLACES).map(([id, [ic, name]]) => h('button', { class: id === tab ? 'on' : '', 'aria-pressed': String(id === tab), onclick: () => { tab = id; picked.clear(); draw() } }, ic && icon(ic), `${name} (${by[id].length})`))),
        h('p', { class: 'sm mut pnote' }, PLACES[tab][2]),
        rows.length ? [h('div', { class: 'chip' }, h('button', { onclick: () => { const every = picked.size === list.length; picked.clear(); if (!every) for (const b of list) picked.add(b.id); paint() } }, 'Elegir todos')), rows.map(r => r.el)]
            : h('p', { class: 'mut pnote' }, 'Aquí no hay ninguno.'), bar)
    paint()
    return out
}
