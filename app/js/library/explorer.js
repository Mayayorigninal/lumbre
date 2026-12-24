// Secciones «Descargas» y «Explorar archivos», y la búsqueda de libros nuevos en el dispositivo.
import * as db from '../db.js'
import { h, icon, iconBtn, sheet, menu, toast, size, date, confirmBox, promptBox, pushLayer } from '../ui.js'
import { native, isAndroid } from '../platform.js'
import { local, saveLocal } from '../prefs.js'
import { toggle } from '../controls.js'
import { device, knownPaths, remember, relocate, isSame } from '../files.js'
import { importFile } from './books.js'

const nameIn = path => path.split(/[\\/]/).filter(Boolean).at(-1) ?? path
const dirOf = path => path.replace(/[\\/][^\\/]*$/, '')
const msg = e => e?.message ?? String(e)
const byName = (a, b) => a.name.localeCompare(b.name, 'es', { numeric: true })

/** Añade un archivo del dispositivo. En el móvil se lee desde su carpeta; en el ordenador se copia. */
export const importPath = async item => {
    const link = local.linkFiles ? { path: item.path, size: item.size } : null
    const id = await device.hash(item.path)
    let book = await db.get('books', id), duplicate = book && !book.del && !book.trash
    if (duplicate) { if (!await db.get('files', id)) await db.set('files', id, link ?? await device.read(item.path)) }
    else ({ book, duplicate } = await importFile(new File([await device.read(item.path)], item.name), { folder: nameIn(dirOf(item.path)) }, link))
    await remember(item, { id: book.id })
    return { book, duplicate }
}
let busy = false
const addMany = async items => {
    if (busy) return toast('Ya se están añadiendo libros')
    busy = true
    let added = 0
    const failed = []
    try {
        for (const [i, it] of items.entries()) {
            toast(`Añadiendo ${i + 1} de ${items.length}: ${it.name}`, 0)
            // se anota antes de abrirlo: si un archivo dañado cerrara la app, no volvería a intentarse solo
            await remember(it, { skip: true })
            try { if (!(await importPath(it)).duplicate) added++ } catch (e) { console.error(it.path, e); failed.push([it.name, msg(e)]) }
        }
    } finally { busy = false }
    db.notify('files')
    toast(`${added} ${added === 1 ? 'libro añadido' : 'libros añadidos'}${failed.length ? ` · ${failed.length} sin abrir` : ''}`)
    if (failed.length) sheet('No se pudieron abrir', h('div', {}, failed.map(([n, m]) => h('p', {}, h('strong', {}, n), ` — ${m}`))), { kind: 'dialog' })
}

// ---- Búsqueda ----

const usualDirs = async () => (await device.roots()).filter(r => isAndroid ? r.id === 'volume' : ['downloads', 'documents', 'desktop'].includes(r.id)).map(r => r.path)
/** Libros que aún no están en la biblioteca. `all` incluye los que se descartaron o borraron antes. */
export const findNew = async (dirs, all) => {
    const items = await device.scan(dirs ?? await usualDirs())
    const known = await knownPaths(), books = new Map((await db.live('books')).map(b => [b.id, b])), sizes = new Set([...books.values()].map(b => b.size))
    const out = []
    for (const it of items) {
        const k = known[it.path]
        if (isSame(k, it) && (books.has(k.id) || !all)) continue
        // mismo tamaño que uno del catálogo: puede ser ese libro movido de sitio
        if (sizes.has(it.size)) {
            const id = await device.hash(it.path).catch(() => null)
            if (books.has(id)) {
                const f = await db.get('files', id)
                if (f?.path ? !await device.info(f.path).catch(() => null) : !f && local.linkFiles) { await db.set('files', id, { path: it.path, size: it.size }); db.notify('files', id) }
                await remember(it, { id })
                continue
            }
        }
        out.push(it)
    }
    return out
}
const chooseNew = items => {
    const picked = new Set(items), folders = Map.groupBy ? Map.groupBy(items, i => dirOf(i.path)) : items.reduce((m, i) => m.set(dirOf(i.path), [...m.get(dirOf(i.path)) ?? [], i]), new Map())
    const btn = h('button', { class: 'btn main', onclick: () => { for (const i of items) if (!picked.has(i)) rest.push(i); s.close(); accept() } })
    const rest = []
    const count = () => { btn.textContent = picked.size ? `Añadir ${picked.size}` : 'Descartar todos' }
    const accept = async () => { for (const i of rest) await remember(i, { skip: true }); if (picked.size) await addMany([...picked]) }
    const check = (label, on, f) => h('input', { type: 'checkbox', checked: on, 'aria-label': label, onchange: e => { f(e.target.checked); count() } })
    const list = [...folders].map(([dir, its]) => {
        const boxes = its.map(i => check(i.name, true, on => { on ? picked.add(i) : picked.delete(i); head.checked = its.every(x => picked.has(x)) }))
        const head = check(`Toda la carpeta ${dir}`, true, on => its.forEach((i, n) => { boxes[n].checked = on; on ? picked.add(i) : picked.delete(i) }))
        return h('section', {}, h('label', { class: 'pick head' }, head, icon('folder'), h('span', {}, dir)),
            its.map((i, n) => h('label', { class: 'pick' }, boxes[n], h('span', {}, i.name, h('small', { class: 'mut' }, ` ${size(i.size)}`)))))
    })
    count()
    const s = sheet(items.length === 1 ? 'Un libro nuevo' : `${items.length} libros nuevos`, [h('p', { class: 'sm mut' }, 'Los que desmarques no se volverán a proponer.'), h('div', {}, list)], { actions: [h('button', { class: 'btn', onclick: () => s.close() }, 'Ahora no'), btn] })
}
let last = 0
export const searchBooks = async ({ dirs, quiet } = {}) => {
    if (busy) return
    last = Date.now()
    try {
        if (!await device.access() && (quiet || !await device.access(true))) return quiet || toast('Sin permiso no se pueden buscar libros')
        if (!quiet) toast('Buscando libros…', 0)
        const found = await findNew(dirs, !quiet)
        if (!found.length) return quiet || toast('No hay libros nuevos')
        if (!quiet) toast('', 1)
        quiet && local.autoAdd ? await addMany(found) : chooseNew(found)
    } catch (e) { console.error(e); if (!quiet) toast(`No se pudo buscar: ${msg(e)}`, 6000) }
}
/** Búsqueda automática al abrir la app y al volver a ella pasado un rato. */
export const initFinder = async () => {
    if (!native) return
    addEventListener('visibilitychange', () => { if (!document.hidden && local.autoFind && !document.querySelector('.wrap') && document.querySelector('#reader').hidden && Date.now() - last > 10 * 60000) searchBooks({ quiet: true }) })
    if (!local.autoFind) return
    if (await device.access()) return searchBooks({ quiet: true })
    if (local.askedFiles) return
    saveLocal({ askedFiles: true })
    const s = sheet('Encuentra tus libros', [h('p', {}, 'Lumbre puede buscar los libros que ya tienes en el teléfono, mostrar tus descargas y organizar tus carpetas.'),
        h('p', { class: 'sm mut' }, 'Android te llevará a una pantalla para permitir el acceso a todos los archivos. Lumbre no envía nada a ningún sitio salvo a tu cuenta de sincronización, si la conectas.')],
    { kind: 'dialog', actions: [h('button', { class: 'btn', onclick: () => s.close() }, 'Ahora no'), h('button', { class: 'btn main', onclick: () => { s.close(); searchBooks() } }, 'Permitir y buscar')] })
}
export const finderControls = () => [
    toggle('Buscar libros nuevos al abrir Lumbre', local.autoFind, autoFind => saveLocal({ autoFind })),
    toggle('Añadirlos sin preguntar', local.autoAdd, autoAdd => saveLocal({ autoAdd })),
    toggle('Leerlos desde su carpeta, sin copiarlos', local.linkFiles, linkFiles => saveLocal({ linkFiles })),
    h('p', { class: 'sm mut' }, 'Sin copiarlos ocupan la mitad, pero si borras el archivo original el libro deja de poder abrirse en este dispositivo.'),
    h('button', { class: 'btn line', onclick: () => searchBooks() }, 'Buscar libros ahora'),
]

// ---- Explorador ----

let where = null, trail = [], cut = null, leave = null
/** Cierra las carpetas abiertas, p. ej. al cambiar de sección. */
export const leaveExplorer = () => { leave?.(); where = null }

export const filesView = async (section, query, { open, draw }) => {
    if (where !== section) { leave?.(); where = section; trail = [] }
    if (!await device.access()) return h('div', { class: 'empty' }, icon('folder'), h('h2', {}, 'Falta un permiso'), h('p', {}, 'Para mostrar tus archivos, Android tiene que darle a Lumbre acceso al almacenamiento.'),
        h('button', { class: 'btn main', onclick: async () => { await device.access(true); draw() } }, 'Permitir acceso'))
    const roots = await device.roots()
    const base = section === 'downloads' ? roots.find(r => r.id === 'downloads')?.path : null
    const dir = trail.at(-1) ?? base
    const enter = path => {
        trail.push(path)
        const close = pushLayer(() => { trail.pop(); if (!trail.length) leave = null; draw() })
        leave ??= close
        draw()
    }
    const act = async (f, ok) => { try { const r = await f(); if (r === false) return; if (ok) toast(ok) } catch (e) { console.error(e); toast(msg(e), 5000) } draw() }

    const paste = cut && dir && h('div', { class: 'paste' }, h('span', {}, `Mover «${cut.name}»`), h('button', { class: 'btn', onclick: () => { cut = null; draw() } }, 'Cancelar'),
        h('button', { class: 'btn main', disabled: dirOf(cut.path) === dir, onclick: () => act(async () => { const it = cut; await relocate(it.path, await device.move(it.path, dir)); cut = null }, 'Movido') }, 'Mover aquí'))
    if (!dir) return h('div', {}, section === 'downloads' ? h('div', { class: 'empty' }, icon('save'), h('h2', {}, 'No se encuentra la carpeta de descargas')) :
        roots.map(r => h('button', { class: 'group', onclick: () => enter(r.path) }, icon(r.id === 'downloads' ? 'save' : 'folder'), h('b', {}, r.name), h('span', { class: 'mut sm' }, r.path))))

    let items
    try { items = await device.list(dir) } catch (e) { return h('div', { class: 'empty' }, icon('folder'), h('h2', {}, 'No se puede abrir la carpeta'), h('p', {}, msg(e))) }
    const known = await knownPaths(), books = new Map((await db.live('books')).map(b => [b.id, b]))
    const bookAt = it => { const k = known[it.path]; return isSame(k, it) ? books.get(k.id) : null }
    const fold = s => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
    const shown = items.filter(i => !query || fold(i.name).includes(fold(query))).sort((a, b) => b.dir - a.dir || (section === 'downloads' && !a.dir ? b.time - a.time : byName(a, b)))
    const fresh = shown.filter(i => !i.dir && !bookAt(i))

    const read = it => act(async () => {
        let b = bookAt(it)
        if (!b) { toast(`Abriendo ${it.name}`, 0); b = (await importPath(it)).book; toast('Añadido a la biblioteca', 1200) }
        open(b.id)
    })
    const rename = async it => {
        const n = await promptBox('Cambiar nombre', it.dir ? it.name : it.name.replace(/(\.fb2)?\.[^.]+$/i, ''), { yes: 'Cambiar' })
        if (n) act(async () => relocate(it.path, await device.rename(it.path, n)).then(() => true), 'Nombre cambiado')
    }
    const remove = async it => {
        const b = bookAt(it), extra = b ? ' El libro seguirá en tu catálogo con sus citas y su progreso.' : ''
        const text = it.dir ? `Se borrará la carpeta «${it.name}». Solo es posible si está vacía.` : isAndroid ? `Se borrará «${it.name}» del teléfono. No se puede deshacer.${extra}` : `«${it.name}» irá a la papelera del sistema.${extra}`
        if (await confirmBox(it.dir ? 'Eliminar carpeta' : 'Eliminar archivo', text, 'Eliminar', true)) act(async () => { await device.remove(it.path); await relocate(it.path, null) }, 'Eliminado')
    }
    const more = it => menu(it.name, [
        it.dir ? ['folder', 'Abrir', () => enter(it.path)] : ['book', 'Leer', () => read(it)],
        it.dir ? ['search', 'Buscar libros dentro', () => searchBooks({ dirs: [it.path] })] : !bookAt(it) && ['add', 'Añadir a la biblioteca', () => addMany([it])],
        ['edit', 'Cambiar nombre', () => rename(it)],
        ['undo', 'Mover a otra carpeta', () => { cut = it; toast('Abre la carpeta de destino y pulsa «Mover aquí»', 4000); draw() }],
        ['trash', it.dir ? 'Eliminar carpeta vacía' : 'Eliminar archivo', () => remove(it)]])
    const row = it => {
        const b = bookAt(it)
        const el = h('div', { class: 'frow' }, h('button', { onclick: () => it.dir ? enter(it.path) : read(it) }, icon(it.dir ? 'folder' : 'file'),
            h('span', {}, h('b', {}, it.name), !it.dir && h('small', { class: 'mut' }, [size(it.size), it.time && date(it.time), b && 'en tu biblioteca'].filter(Boolean).join(' · ')))),
        iconBtn('more', `Opciones de ${it.name}`, () => more(it)))
        el.oncontextmenu = e => { e.preventDefault(); more(it) }
        return el
    }
    return h('div', {}, h('p', { class: 'crumb sm mut' }, dir),
        h('div', { class: 'chip' }, h('button', { onclick: async () => { const n = await promptBox('Nueva carpeta', '', { yes: 'Crear' }); if (n) act(() => device.makeDir(dir, n), 'Carpeta creada') } }, 'Nueva carpeta'),
            h('button', { onclick: () => searchBooks({ dirs: [dir] }) }, 'Buscar libros aquí'), fresh.length > 1 && h('button', { onclick: () => addMany(fresh) }, `Añadir los ${fresh.length}`)),
        paste, shown.length ? shown.map(row) : h('div', { class: 'empty' }, icon('folder'), h('h2', {}, query ? 'Sin resultados' : 'No hay libros aquí'), h('p', {}, 'Solo se muestran carpetas y archivos que Lumbre puede abrir.')))
}
