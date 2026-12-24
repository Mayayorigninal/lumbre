// Sección «Ajustes».
import * as db from './db.js'
import { h, iconBtn, toast } from './ui.js'
import { ACCENTS } from './config.js'
import { prefs, savePrefs } from './prefs.js'
import { loadUserFonts, userFonts } from './themes.js'
import { segment, select, row } from './controls.js'
import { readingControls, voicePicker } from './reader/appearance.js'
import { LANGS, installDict } from './dictionary.js'
import { openExternal, native } from './platform.js'
import { motorSection } from './manga/motorview.js'
import { finderControls } from './library/explorer.js'

const picker = (accept, f) => { const i = h('input', { type: 'file', multiple: true, hidden: true, accept, onchange: () => f([...i.files]) }); return i }
const itemList = (names, store, after) => names.map(n => row(n, iconBtn('trash', `Eliminar ${n}`, async () => { await db.del(store, n); await after() })))

export const settingsView = async () => {
    const el = h('div', { class: 'set' })
    const draw = async () => {
        const fonts = picker('.ttf,.otf,.woff,.woff2', async fs => {
            for (const f of fs) {
                const name = f.name.replace(/\.\w+$/, '')
                try { await new FontFace(name, await f.arrayBuffer()).load(); await db.set('fonts', name, new Blob([f])) } catch { toast(`«${f.name}» no es una fuente válida`) }
            }
            await loadUserFonts(); draw()
        })
        const dicts = picker(null, async fs => { try { toast(`Instalado: ${await installDict(fs)}`) } catch (e) { toast(e.message, 6000) } draw() })
        const accent = h('div', { class: 'dots' })
        const drawAccent = () => accent.replaceChildren(...ACCENTS.map(c => h('button', { class: c === prefs.app.accent ? 'on' : '', style: `--c:${c}`, 'aria-label': `Color ${c}`, onclick: () => { savePrefs('app', { accent: c }); drawAccent() } })), h('input', { type: 'color', value: prefs.app.accent, 'aria-label': 'Otro color', onchange: e => { savePrefs('app', { accent: e.target.value }); drawAccent() } }))
        drawAccent()
        const langs = Object.entries(LANGS)
        el.replaceChildren(...[
            h('section', {}, h('h3', {}, 'Aspecto de la app'), row('Modo', segment([['system', 'Sistema'], ['light', 'Claro'], ['dark', 'Oscuro'], ['oled', 'OLED']], prefs.app.mode, mode => savePrefs('app', { mode }))), row('Color', accent)),
            h('section', {}, h('h3', {}, 'Lectura'), ...readingControls({ all: true }).flat(3).filter(Boolean)),
            native && h('section', {}, h('h3', {}, 'Libros de este dispositivo'), ...finderControls()),
            motorSection(),
            h('section', {}, h('h3', {}, 'Mis fuentes'), ...itemList(userFonts.map(f => f[1]), 'fonts', async () => { await loadUserFonts(); draw() }), h('button', { class: 'btn line', onclick: () => fonts.click() }, 'Añadir fuente'), fonts),
            h('section', {}, h('h3', {}, 'Diccionario y traducción'), select('Idioma del diccionario', langs, prefs.app.dictLang, dictLang => savePrefs('app', { dictLang })), select('Traducir al', langs, prefs.app.transLang, transLang => savePrefs('app', { transLang })),
                h('p', { class: 'sm mut' }, 'Sin conexión puedes usar diccionarios StarDict (.ifo, .idx y .dict.dz, o el ZIP que los contiene).'), ...itemList(await db.keys('dicts'), 'dicts', draw), h('button', { class: 'btn line', onclick: () => dicts.click() }, 'Instalar diccionario'), dicts),
            h('section', {}, h('h3', {}, 'Lectura en voz alta'), voicePicker()),
            h('section', {}, h('h3', {}, 'Lumbre 0.3'), h('p', { class: 'sm mut' }, 'Software libre con licencia GPL-3.0 o posterior. Usa foliate-js, PDF.js, libarchive, mammoth, marked, fflate y DjVu.js. Para el manga, código de Mihon en Android y el motor de Suwayomi (MPL-2.0) con Java de Eclipse Temurin en el ordenador.'), h('button', { class: 'btn line', onclick: () => openExternal('https://www.gnu.org/licenses/gpl-3.0.html') }, 'Ver licencia'))].filter(Boolean))
    }
    await draw()
    return el
}
