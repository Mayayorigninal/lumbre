// Menú y ficha («Acerca del documento») de un libro.
import * as db from '../db.js'
import { h, sheet, menu, confirmBox, promptBox, toast, pct, size, date, iconBtn } from '../ui.js'
import { update, dropFile, destroyBook, fileOf } from './books.js'
import { saveFile } from '../platform.js'
import { coverEl } from './cover.js'
import { PLACES, ACTIONS, CAN, moveBooks } from './places.js'
import { placeOf, remoteBooks } from '../sync/cloud.js'
import { syncState } from '../sync/view.js'
import { quoteCard, exportQuotes } from './quotes.js'

export const editCollections = async b => {
    const names = [...new Set((await db.live('books')).flatMap(x => x.cols ?? []))].sort((a, c) => a.localeCompare(c))
    const mine = new Set(b.cols ?? [])
    const list = h('div', { class: 'menu' })
    const line = n => h('label', { class: 'opt', style: 'padding:4px 20px' }, h('span', {}, n),
        h('input', { type: 'checkbox', checked: mine.has(n), onchange: e => { e.target.checked ? mine.add(n) : mine.delete(n); update(b.id, { cols: [...mine] }) } }))
    list.append(...names.map(line))
    sheet('Colecciones', [list, h('button', { class: 'btn line', onclick: async () => {
        const n = await promptBox('Nueva colección', '', { yes: 'Crear' })
        if (!n) return
        mine.add(n)
        await update(b.id, { cols: [...mine] })
        if (!names.includes(n)) { names.push(n); list.append(line(n)) }
    } }, 'Nueva colección')])
}

const editInfo = b => {
    const f = Object.fromEntries([['title', 'Título'], ['author', 'Autor'], ['series', 'Serie'], ['seriesPos', 'Número en la serie']]
        .map(([k, l]) => [k, [l, h('input', { class: 'field', value: String(b[k] ?? '') })]]))
    const s = sheet('Editar datos', Object.values(f).map(([l, i]) => h('label', {}, h('span', { class: 'sm mut' }, l), i)), { kind: 'dialog', actions: [
        h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'),
        h('button', { class: 'btn main', onclick: () => { update(b.id, Object.fromEntries(Object.entries(f).map(([k, [, i]]) => [k, i.value.trim()]))); s.close() } }, 'Guardar')] })
}

export const about = async (id, { openAt } = {}) => {
    const b = await db.get('books', id), place = placeOf(b, !!await db.get('files', id), await remoteBooks())
    const notes = (await db.live('annotations')).filter(a => a.book === id && a.type !== 'mark').sort((x, y) => x.created - y.created)
    const s = sheet('Acerca del documento', [
        h('div', { class: 'about' }, coverEl(b), h('div', {}, h('h3', {}, b.title), h('p', { class: 'mut' }, b.author || 'Autor desconocido'),
            b.series && h('p', { class: 'sm' }, `${b.series} ${b.seriesPos ?? ''}`),
            h('p', { class: 'sm mut' }, `${b.format.toUpperCase()} · ${size(b.size)} · leído ${pct(b.progress)}`),
            h('p', { class: 'sm mut' }, PLACES[place][2]), h('p', { class: 'sm mut' }, `Añadido el ${date(b.added)}`), h('p', { class: 'sm mut', style: 'white-space:normal;overflow-wrap:anywhere' }, b.name))),
        b.description && h('p', {}, b.description),
        h('div', { class: 'opt' }, h('h3', {}, 'Mi reseña'), iconBtn('edit', 'Escribir reseña', async () => {
            const r = await promptBox('Mi reseña', b.review ?? '', { area: true })
            if (r != null) { b.review = r; await update(id, { review: r }); rev.textContent = r || 'Sin reseña todavía.' }
        })),
        h('p', { style: 'white-space:pre-wrap' }, b.review || 'Sin reseña todavía.'),
        notes.length && h('div', { class: 'opt' }, h('h3', {}, `Citas y notas (${notes.length})`), iconBtn('save', 'Exportar citas', () => exportQuotes(notes, b))),
        h('div', { style: 'margin:0 -18px' }, notes.map(a => quoteCard(a, null, { onopen: openAt && (() => { s.close(); openAt(a) }) }))),
    ])
    const rev = s.body.querySelector('p[style*="pre-wrap"]')
}

export const bookMenu = async (b, { openAt } = {}) => {
    const file = await db.get('files', b.id), local = !!file, linked = !!file?.path, place = placeOf(b, local, await remoteBooks())
    if (b.trash) return menu(b.title, [
        ['undo', 'Restaurar', () => update(b.id, { trash: false })],
        ['trash', 'Eliminar definitivamente', async () => {
            if (await confirmBox('Eliminar definitivamente', `Se borrará «${b.title}» con sus citas y notas en todos tus dispositivos sincronizados. No se puede deshacer.`, 'Eliminar', true)) destroyBook(b.id)
        }]])
    menu(b.title, [
        ['book', 'Acerca del documento', () => about(b.id, { openAt })],
        ['edit', 'Editar datos', () => editInfo(b)],
        ['layers', 'Colecciones', () => editCollections(b)],
        ['user', 'Modo niños', () => update(b.id, { kid: !b.kid }).then(x => toast(x.kid ? 'Visible en el modo niños' : 'Quitado del modo niños')), b.kid],
        ...syncState.configured ? CAN[place].map(k => [...ACTIONS[k], () => moveBooks(k, [b])]) : [],
        local && ['save', 'Guardar una copia del archivo', async () => { if (await saveFile(b.name, await fileOf(b))) toast('Archivo guardado') }],
        local && (linked || place === 'here') && ['close', linked ? 'Dejar de usar el archivo de este dispositivo' : 'Quitar el archivo de este dispositivo', async () => {
            if (await confirmBox('Quitar el archivo', `El libro seguirá en tu catálogo con su progreso y sus citas. ${linked ? `El original no se borra: sigue en ${file.path}. ` : ''}${place === 'here' && !linked ? 'No está en la nube: si no lo tienes en otro sitio, perderás el archivo. ' : ''}Para volver a leerlo aquí tendrás que descargarlo de la nube o añadirlo otra vez.`, 'Quitar', place === 'here' && !linked)) dropFile(b.id)
        }],
        ['trash', 'Mover a la papelera', () => update(b.id, { trash: true }).then(() => toast('Movido a la papelera'))]])
}
