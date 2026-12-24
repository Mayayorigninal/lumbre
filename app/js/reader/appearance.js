// Hoja «Aspecto»: temas, tipografía y página.
import { h, icon, iconBtn, sheet, confirmBox } from '../ui.js'
import { FONTS, PATTERNS, THEMES } from '../config.js'
import { prefs, savePrefs, local, saveLocal } from '../prefs.js'
import { allThemes, patternCSS, userFonts, isDark, bookCSS, themeOf } from '../themes.js'
import { row, toggle, segment, stepper, select } from '../controls.js'
import { R } from './state.js'
import { voices } from './tts.js'

/** Aplica los ajustes de lectura al libro abierto. */
export const applyReading = () => {
    if (!R.view) return
    const p = prefs.reading, t = themeOf(p.theme), dark = isDark(t)
    const { root, view } = R
    root.style.setProperty('--rbg', t.bg)
    root.style.background = patternCSS(t)
    root.style.setProperty('--rfg', t.fg)
    // si el esquema de la página y el del marco difieren, el navegador pinta un fondo opaco que tapa la trama
    root.querySelector('.page').style.colorScheme = dark ? 'dark' : 'light'
    root.classList.toggle('dark', dark)
    root.classList.toggle('light', !dark)
    root.classList.toggle('fx', R.fixed)
    root.classList.toggle('tint', R.fixed && !R.comic && p.invertPages)
    root.classList.toggle('nofoot', !p.footer)
    root.querySelector('.dim').style.opacity = 1 - local.brightness
    const r = view.renderer
    if (R.fixed) return void r.toggleAttribute('split', p.split)
    r.setAttribute('flow', p.flow)
    r.setAttribute('gap', `${p.margin}%`)
    r.setAttribute('margin', '30px')
    r.setAttribute('max-inline-size', p.flow === 'scrolled' ? '820px' : '720px')
    r.setAttribute('max-column-count', String(p.columns))
    r.toggleAttribute('animated', p.animate && !matchMedia('(prefers-reduced-motion: reduce)').matches)
    r.setStyles(bookCSS(p))
}
export const setTheme = id => {
    savePrefs('reading', { theme: id, [isDark(themeOf(id)) ? 'nightTheme' : 'dayTheme']: id })
    applyReading()
}
/** Alterna entre el último tema claro y el último oscuro. */
export const toggleDayNight = () => setTheme(isDark(themeOf(prefs.reading.theme)) ? prefs.reading.dayTheme : prefs.reading.nightTheme)

export const themeEditor = (t, done) => {
    const isNew = !t
    t = { ...(t ?? { ...themeOf(prefs.reading.theme), id: `u-${crypto.randomUUID().slice(0, 8)}`, name: 'Mi tema' }) }
    t.ink ??= '#8fa9c0'
    const show = h('div', { style: 'padding:22px;border:1px solid var(--line);border-radius:8px;font:17px/30px Literata,Georgia,serif' })
    const draw = () => { show.style.background = patternCSS(t); show.style.color = t.fg; show.replaceChildren('En un lugar de la Mancha, de cuyo nombre no quiero acordarme. ', h('span', { style: `color:${t.link};text-decoration:underline` }, 'Enlace')) }
    const color = (l, k) => row(l, h('input', { type: 'color', 'aria-label': l, value: t[k], oninput: e => { t[k] = e.target.value; draw() } }))
    const name = h('input', { class: 'field', value: t.name, 'aria-label': 'Nombre del tema' })
    draw()
    const s = sheet(isNew ? 'Nuevo tema' : 'Editar tema', [show, name, color('Fondo', 'bg'), color('Texto', 'fg'), color('Enlaces', 'link'),
        segment(Object.entries(PATTERNS), t.pattern ?? 'none', v => { t.pattern = v; draw() }, 'Trama del fondo'), color('Color de la trama', 'ink')], { actions: [
        !isNew && h('button', { class: 'btn', onclick: async () => { if (await confirmBox('Eliminar tema', `Se eliminará «${t.name}».`, 'Eliminar', true)) { savePrefs('themes', { list: prefs.themes.list.filter(x => x.id !== t.id) }); if (prefs.reading.theme === t.id) setTheme('day'); s.close(); done?.() } } }, 'Eliminar'),
        h('button', { class: 'btn main', onclick: () => { t.name = name.value.trim() || 'Mi tema'; savePrefs('themes', { list: [...prefs.themes.list.filter(x => x.id !== t.id), t] }); setTheme(t.id); s.close(); done?.() } }, 'Guardar tema')] })
}
export const themeGrid = () => {
    const el = h('div', { class: 'sw' })
    const draw = () => el.replaceChildren(...allThemes().map(t => h('button', { class: t.id === prefs.reading.theme ? 'on' : '', 'aria-pressed': String(t.id === prefs.reading.theme), style: `background:${patternCSS(t)};color:${t.fg}`, onclick: () => { setTheme(t.id); draw() },
        oncontextmenu: e => { if (!THEMES.some(x => x.id === t.id)) { e.preventDefault(); themeEditor(t, draw) } } }, h('b', {}, 'Aa'), t.name)),
        h('button', { onclick: () => themeEditor(null, draw) }, icon('add'), 'Crear tema'),
        ...(prefs.themes.list.some(x => x.id === prefs.reading.theme) ? [h('button', { onclick: () => themeEditor(themeOf(prefs.reading.theme), draw) }, icon('edit'), 'Editar este tema')] : []))
    draw()
    return el
}

/** Controles de lectura; también se usan en Ajustes sin libro abierto. */
export const readingControls = ({ fixed, all, reopen } = {}) => {
    const p = prefs.reading
    const set = patch => { savePrefs('reading', patch); applyReading() }
    const pctF = x => `${x} %`
    return [
        themeGrid(),
        (!fixed || all) && [
            select('Fuente', [...FONTS, ...userFonts].map(([id, n]) => [id, n]), p.font, font => set({ font })),
            stepper('Tamaño', p.size, { min: 10, max: 48, step: 1, fmt: x => `${x} px` }, size => set({ size })),
            stepper('Grosor', p.weight, { min: 300, max: 800, step: 100 }, weight => set({ weight })),
            stepper('Interlineado', p.line, { min: 1, max: 2.6, step: 0.1, fmt: x => x.toFixed(1) }, line => set({ line })),
            stepper('Espacio entre párrafos', p.para, { min: 0, max: 2, step: 0.2, fmt: x => x.toFixed(1) }, para => set({ para })),
            stepper('Sangría', p.indent, { min: 0, max: 3, step: 0.3, fmt: x => x.toFixed(1) }, indent => set({ indent })),
            stepper('Márgenes', p.margin, { min: 1, max: 20, step: 1, fmt: pctF }, margin => set({ margin })),
            row('Alineación', segment([['justify', 'Justificada'], ['start', 'Izquierda']], p.align, align => set({ align }))),
            row('Paso de página', segment([['paginated', 'Horizontal'], ['scrolled', 'Vertical']], p.flow, flow => set({ flow }))),
            row('Columnas en pantalla ancha', segment([[1, 'Una'], [2, 'Dos']], p.columns, columns => set({ columns }))),
            toggle('Separar palabras con guion', p.hyphens, hyphens => set({ hyphens })),
            toggle('Animar el paso de página', p.animate, animate => set({ animate })),
            toggle('Usar mi espaciado en vez del diseño del libro', p.override, override => set({ override })),
        ],
        (fixed || all) && [
            row('Páginas a la vez', segment([['none', 'Una'], ['auto', 'Dos si caben']], p.fxSpread, fxSpread => { set({ fxSpread }); reopen?.() })),
            toggle('Partir en dos las páginas dobles escaneadas', p.split, split => { set({ split }); reopen?.() }),
            toggle('Recortar márgenes en PDF', p.crop, crop => { set({ crop }); reopen?.() }),
            toggle('Aplicar el tema a PDF y DJVU', p.invertPages, invertPages => set({ invertPages })),
        ],
        toggle('Mostrar progreso al pie', p.footer, footer => set({ footer })),
    ]
}
const voicePicker = () => {
    const box = h('div')
    voices().then(v => v.length && box.append(select('Voz', [['', 'Automática'], ...v.map(x => [x.id, `${x.name} (${x.language})`])], prefs.reading.ttsVoice, ttsVoice => savePrefs('reading', { ttsVoice }))))
    return box
}
export { voicePicker }
export const openAppearance = reopen => sheet('Aspecto', [
    !local.autoBright && row('Brillo', h('input', { type: 'range', style: 'max-width:240px', min: '0.15', max: '1', step: '0.05', value: String(local.brightness), 'aria-label': 'Brillo', oninput: e => { saveLocal({ brightness: +e.target.value }); applyReading() } })),
    ...readingControls({ fixed: R.fixed, reopen }).flat()], { clear: true })
