// Estado de los ajustes: carga, guardado y aplicación a la app.
import * as db from './db.js'
import { DEFAULTS } from './config.js'
import { isAndroid } from './platform.js'

/** Ajustes sincronizados. */
export const prefs = structuredClone(DEFAULTS)
/** Ajustes de este dispositivo. */
export const local = { brightness: 1, autoSync: true, autoBooks: false, uploadAll: false, autoFind: isAndroid, autoAdd: false, linkFiles: isAndroid }

export const loadPrefs = async () => {
    for (const p of await db.all('prefs')) if (prefs[p.id]) prefs[p.id] = { ...DEFAULTS[p.id], ...p.value }
    Object.assign(local, await db.get('local', 'ui'))
    applyApp()
}
const timers = {}
export const savePrefs = (id, patch = {}) => {
    Object.assign(prefs[id], patch)
    clearTimeout(timers[id])
    timers[id] = setTimeout(() => db.put('prefs', { id, value: prefs[id] }), 400)
    if (id === 'app') applyApp()
}
export const saveLocal = patch => { Object.assign(local, patch); return db.set('local', 'ui', { ...local }) }

const media = matchMedia('(prefers-color-scheme: dark)')
export const applyApp = () => {
    const { mode, accent } = prefs.app
    const dark = mode === 'dark' || mode === 'oled' || (mode === 'system' && media.matches)
    const r = document.documentElement
    r.dataset.theme = mode === 'oled' ? 'oled' : dark ? 'dark' : 'light'
    r.style.setProperty('--bar', accent)
    document.querySelector('meta[name=theme-color]').content = accent
}
media.addEventListener('change', applyApp)

