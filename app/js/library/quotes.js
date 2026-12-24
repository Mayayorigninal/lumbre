// Citas y notas: tarjeta, edición y exportación.
import * as db from '../db.js'
import { h, iconBtn, promptBox, confirmBox, toast, date } from '../ui.js'
import { COLORS } from '../config.js'
import { saveFile } from '../platform.js'

export const editNote = async a => {
    const note = await promptBox('Nota', a.note ?? '', { area: true })
    if (note == null) return a
    return db.put('annotations', { ...a, note })
}
export const copyText = async t => { await navigator.clipboard.writeText(t); toast('Copiado') }

/** @param {object} [book] si se indica, se muestra de qué libro es */
export const quoteCard = (a, book, { onopen } = {}) => {
    const card = h('article', { class: 'card', style: `--c:${COLORS[a.color] ?? COLORS.yellow}` },
        book && h('strong', { class: 'sm' }, `${book.title}${book.author ? ` · ${book.author}` : ''}`),
        a.text && (onopen ? h('button', { onclick: onopen }, h('blockquote', {}, a.text)) : h('blockquote', {}, a.text)),
        a.note && h('p', { class: 'note' }, a.note),
        h('div', { class: 'foot' }, h('span', {}, [a.chapter, date(a.created)].filter(Boolean).join(' · ')),
            iconBtn('note', 'Editar nota', async () => card.replaceWith(quoteCard(await editNote(a), book, { onopen }))),
            iconBtn('copy', 'Copiar cita', () => copyText(`«${a.text}»${a.note ? `\n\n${a.note}` : ''}${book ? `\n— ${book.title}` : ''}`)),
            iconBtn('trash', 'Eliminar cita', async () => { if (await confirmBox('Eliminar cita', 'Se eliminará en todos tus dispositivos.', 'Eliminar', true)) { await db.tombstone('annotations', a.id); card.remove() } })))
    return card
}

export const exportQuotes = async (notes, book) => {
    const books = new Map((await db.live('books')).map(b => [b.id, b]))
    const by = Map.groupBy ? Map.groupBy(notes, n => n.book) : notes.reduce((m, n) => m.set(n.book, [...m.get(n.book) ?? [], n]), new Map())
    let md = ''
    for (const [id, list] of by) {
        const b = books.get(id)
        md += `# ${b?.title ?? 'Libro'}\n\n${b?.author ? `*${b.author}*\n\n` : ''}`
        for (const n of list) md += `${n.chapter ? `**${n.chapter}**\n\n` : ''}> ${(n.text ?? '').replace(/\n/g, '\n> ')}\n\n${n.note ? `${n.note}\n\n` : ''}`
    }
    if (await saveFile(`Citas${book ? ` - ${book.title.replace(/[\\/:*?"<>|]/g, '').slice(0, 60)}` : ''}.md`, new Blob([md], { type: 'text/markdown' }))) toast('Citas exportadas')
}
