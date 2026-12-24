// Categorías de la lista de manga. Cada manga guarda los nombres en `cats`; el orden, y las que estén vacías, en prefs.manga.cats.
import * as db from '../db.js'
import { h, sheet, menu, promptBox, confirmBox, iconBtn, toast } from '../ui.js'
import { prefs, savePrefs } from '../prefs.js'
import { shown, catShown, isHiddenCat, hideCat, anyHidden, hasPin, isOpen, unlock, pinMenu } from './hide.js'

/** Nombres en orden. Las que lleguen de otro dispositivo antes que el orden van al final. */
export const catNames = mangas => [...new Set([...prefs.manga.cats, ...mangas.flatMap(m => m.cats ?? []).sort((a, b) => a.localeCompare(b, 'es'))])]
const order = cats => savePrefs('manga', { cats })
/** Añade al orden las que falten. */
export const addCats = names => { const all = [...new Set([...prefs.manga.cats, ...names])]; if (all.length > prefs.manga.cats.length) order(all) }
export const setCat = async (id, name, on) => {
    const m = await db.get('mangas', id), cats = new Set(m.cats ?? [])
    if (m.del || cats.has(name) === on) return
    on ? cats.add(name) : cats.delete(name)
    await db.put('mangas', { ...m, cats: [...cats] })
}
export const renameCat = async (from, to) => {
    const list = await db.live('mangas')
    order([...new Set(catNames(list).map(n => n === from ? to : n))])
    if (isHiddenCat(from)) { hideCat(from, false); hideCat(to, true) }
    for (const m of list) if (m.cats?.includes(from)) await db.put('mangas', { ...m, cats: [...new Set(m.cats.map(n => n === from ? to : n))] })
}
export const removeCat = async name => {
    const list = await db.live('mangas')
    order(catNames(list).filter(n => n !== name))
    hideCat(name, false)
    for (const m of list) if (m.cats?.includes(name)) await db.put('mangas', { ...m, cats: m.cats.filter(n => n !== name) })
}

const ask = async (title, value) => {
    const n = (await promptBox(title, value, { label: 'Nombre', yes: 'Guardar' }))?.trim()
    if (!n || n === value) return
    if (catNames(await db.live('mangas')).includes(n)) return void toast('Ya hay una categoría con ese nombre')
    return n
}
const check = (text, on, change) => h('label', { class: 'opt' }, h('span', {}, text), h('input', { type: 'checkbox', checked: on, onchange: e => change(e.target.checked) }))

/** En qué categorías está un manga. */
export const mangaCats = async m => {
    const mine = new Set((await db.get('mangas', m.id)).cats ?? []), list = h('div', {}), names = catNames(await db.live('mangas')).filter(catShown)
    const line = n => check(n, mine.has(n), v => setCat(m.id, n, v))
    list.append(...names.map(line))
    sheet('Categorías', [h('p', { class: 'sm mut' }, m.title), list, h('button', { class: 'btn line', onclick: async () => { const n = await ask('Nueva categoría', ''); if (n) { addCats([n]); mine.add(n); await setCat(m.id, n, true); list.append(line(n)) } } }, 'Nueva categoría')])
}
/** Marcar mangas de la lista: `on(m)` dice si lo está y `set(m, v)` lo cambia. */
export const pickMangas = async (title, text, on, set, done) => {
    const all = (await db.live('mangas')).filter(shown).sort((a, b) => a.title.localeCompare(b.title, 'es'))
    const fold = s => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
    const rows = all.map(m => [fold(m.title), check(m.title, on(m), v => set(m, v))])
    const find = h('input', { type: 'search', class: 'field', placeholder: 'Buscar en mi lista', 'aria-label': 'Buscar en mi lista', oninput: () => { for (const [t, el] of rows) el.hidden = !t.includes(fold(find.value)) } })
    sheet(title, [text && h('p', { class: 'sm mut' }, text), find, ...rows.map(r => r[1])], { onclose: done })
}
/** Qué mangas tiene una categoría. */
const choose = (name, done) => pickMangas(name, '', m => !!m.cats?.includes(name), (m, v) => setCat(m.id, name, v), done)
/** Crear, ordenar, renombrar, ocultar y quitar. */
export const catsSheet = async done => {
    const list = h('div', {}), extra = h('div', { class: 'mbtns' })
    const paint = async () => {
        const mangas = await db.live('mangas'), every = catNames(mangas), names = every.filter(catShown)
        // las ocultas cerradas no se ven, pero conservan su sitio en el orden
        const move = (n, d) => { const i = every.indexOf(n), j = every.indexOf(names[names.indexOf(n) + d]); [every[i], every[j]] = [every[j], every[i]]; order(every); paint() }
        list.replaceChildren(...names.length ? names.map((n, i) => h('div', { class: 'opt' }, h('span', {}, n, h('small', { class: 'mut' }, ` ${mangas.filter(m => shown(m) && m.cats?.includes(n)).length}${isHiddenCat(n) ? ' · oculta' : ''}`)), iconBtn('more', `Opciones de ${n}`, () => menu(n, [
            ['list', 'Elegir mangas', () => choose(n, paint)],
            ['edit', 'Cambiar el nombre', async () => { const to = await ask('Cambiar el nombre', n); if (to) { await renameCat(n, to); paint() } }],
            i > 0 && ['up', 'Subir', () => move(n, -1)], i < names.length - 1 && ['down', 'Bajar', () => move(n, 1)],
            isHiddenCat(n) ? ['lock', 'Dejar de ocultar', () => { hideCat(n, false); paint() }] : ['lock', 'Ocultar', async () => {
                if (!await confirmBox('Ocultar la categoría', `Los mangas de «${n}» y sus capítulos dejarán de verse en Lumbre, y sus avisos no dirán el título. Para verlos, pulsa «Ocultas» en tu lista.`, 'Ocultar')) return
                hideCat(n, true)
                await paint()
                toast(hasPin() ? 'Categoría oculta' : 'Categoría oculta. Aquí mismo puedes ponerle un PIN.', 5000)
            }],
            ['trash', 'Quitar la categoría', async () => { if (await confirmBox('Quitar la categoría', `«${n}» desaparecerá. Sus mangas siguen en tu lista${isHiddenCat(n) ? ' y volverán a verse' : ''}.`, 'Quitar')) { await removeCat(n); paint() } }]])))) : [h('p', { class: 'mut' }, anyHidden() ? 'Todas tus categorías están ocultas.' : 'Aún no hay ninguna. Sirven para separar, por ejemplo, lo que lees de lo pendiente.')])
        extra.replaceChildren(...anyHidden() ? [!isOpen() && h('button', { class: 'btn line', onclick: async () => { if (await unlock()) paint() } }, 'Ver las ocultas'), h('button', { class: 'btn line', onclick: () => pinMenu(paint) }, hasPin() ? 'Cambiar o quitar el PIN' : 'Proteger las ocultas con PIN')].filter(Boolean) : [])
    }
    await paint()
    sheet('Categorías', [list, h('button', { class: 'btn line', onclick: async () => { const n = await ask('Nueva categoría', ''); if (n) { addCats([n]); await paint(); choose(n, paint) } } }, 'Nueva categoría'), extra], { onclose: done })
}
