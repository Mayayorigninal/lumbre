// Categorías de manga ocultas (prefs.manga.hidden), con PIN opcional. Solo las esconde: los datos no se cifran.
// Quien muestre mangas o libros fuera de esta sección tiene que pasar por `shown` o `shownBooks`.
import * as db from '../db.js'
import { h, sheet, menu, confirmBox, toast } from '../ui.js'
import { prefs, savePrefs } from '../prefs.js'

const AWAY = 60000 // tiempo fuera de la app tras el que se vuelven a cerrar
const WAIT = 24 * 3600000 // espera para quitar un PIN olvidado
let opened = false // no se guarda: al abrir la app siempre están cerradas
const lockers = new Set()

export const isOpen = () => opened
export const hasPin = () => !!prefs.manga.pin
export const anyHidden = () => prefs.manga.hidden.length > 0
export const isHiddenCat = name => prefs.manga.hidden.includes(name)
export const catShown = name => opened || !isHiddenCat(name)
/** Basta con que una de sus categorías esté oculta. */
export const isHidden = m => !!m.cats?.some(isHiddenCat)
export const shown = m => opened || !isHidden(m)
/** Quita los capítulos de mangas ocultos. `priv` marca los que se quedaron sin manga al dejar de seguirlo o cambiar de fuente. */
export const shownBooks = async books => {
    if (opened || !anyHidden() && !books.some(b => b.priv)) return books // `priv` también lo llevan los libros ocultados en Android
    const mangas = new Map((await db.live('mangas')).map(m => [m.id, m]))
    return books.filter(b => { const m = mangas.get(b.manga); return m ? !isHidden(m) : !b.priv })
}
/** Antes de quitar un manga oculto de la lista: lo descargado tiene que seguir oculto. */
export const keepHidden = async m => {
    if (isHidden(m)) for (const b of await db.live('books')) if (b.manga === m.id && !b.priv) await db.put('books', { ...b, priv: true })
}
export const hideCat = (name, on) => savePrefs('manga', { hidden: [...prefs.manga.hidden.filter(n => n !== name), ...on ? [name] : []] })

export const onLock = f => lockers.add(f)
export const lock = () => { if (!opened) return; opened = false; for (const f of lockers) f() }
let left = 0
addEventListener('visibilitychange', () => { if (document.hidden) left = Date.now(); else if (left && Date.now() - left > AWAY) lock() })

// ---- PIN ----

const hex = b => [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, '0')).join('')
const derive = async (pin, salt) => hex(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: new TextEncoder().encode(salt), iterations: 200000 }, await crypto.subtle.importKey('raw', new TextEncoder().encode(pin), 'PBKDF2', false, ['deriveBits']), 256))
/** Guarda el PIN (solo su huella); sin él, lo quita. */
export const setPin = async pin => {
    const salt = db.uid()
    savePrefs('manga', { pin: pin ? { salt, hash: await derive(pin, salt) } : null })
    await db.del('local', 'pinReset')
}
/** Abre las categorías ocultas si el PIN es correcto o no hay ninguno. */
export const open = async pin => {
    const p = prefs.manga.pin
    if (p && await derive(pin ?? '', p.salt) !== p.hash) return false
    await db.del('local', 'pinReset') // quien sabe el PIN no lo ha olvidado
    return opened = true
}
/** La primera vez empieza la espera; cuando se cumple, quita el PIN. Devuelve cuándo se podrá, o 0 si ya se ha quitado. */
export const forgot = async (now = Date.now()) => {
    let at = await db.get('local', 'pinReset')
    if (!at) await db.set('local', 'pinReset', at = now + WAIT)
    if (now < at) return at
    await setPin(null)
    return 0
}

/** Cuadro para escribir un PIN. `check` devuelve un mensaje de error, o nada si vale. */
const pinBox = (title, text, yes, check, extra) => new Promise(ok => {
    let r = false
    const err = h('p', { class: 'sm', role: 'alert', style: 'color:var(--bad)' })
    const inp = h('input', { class: 'field', type: 'password', inputmode: 'numeric', autocomplete: 'off', 'aria-label': 'PIN', onkeydown: e => e.key === 'Enter' && done() })
    const done = async () => { const bad = await check(inp.value.trim()); if (bad) { err.textContent = bad; inp.value = ''; inp.focus() } else { r = true; s.close() } }
    const s = sheet(title, [text && h('p', { class: 'sm mut' }, text), inp, err, extra?.(() => s.close())], { kind: 'dialog', onclose: () => ok(r), actions: [
        h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'), h('button', { class: 'btn main', onclick: done }, yes)] })
    inp.focus()
})
/** Muestra las ocultas; pide el PIN si hace falta. Devuelve si han quedado abiertas. */
export const unlock = async () => {
    if (opened || !hasPin()) return open()
    const lost = close => h('button', { class: 'btn line', onclick: async () => {
        const at = await db.get('local', 'pinReset')
        if (!at && !await confirmBox('He olvidado el PIN', 'Por seguridad hay que esperar 24 horas. Después, pulsa aquí otra vez y el PIN se quitará. Si antes escribes el correcto, la espera se anula.', 'Empezar la espera')) return
        const when = await forgot()
        if (when) return toast(`Podrás quitar el PIN el ${new Date(when).toLocaleString('es', { weekday: 'long', hour: '2-digit', minute: '2-digit' })}`, 6000)
        close()
        toast('PIN quitado. Ya puedes abrir las ocultas.', 5000)
    } }, 'He olvidado el PIN')
    return pinBox('Categorías ocultas', '', 'Abrir', async pin => await open(pin) ? '' : 'Ese no es el PIN', lost)
}
const newPin = async () => {
    let first
    if (!await pinBox('PIN nuevo', 'Evita miradas, pero no cifra nada: quien pueda abrir una copia de seguridad verá lo que hay. Vale para todos tus dispositivos sincronizados.', 'Seguir', pin => { first = pin; return /^\d{4,}$/.test(pin) ? '' : 'Usa al menos 4 números' })) return
    if (await pinBox('Repite el PIN', '', 'Guardar', pin => pin === first ? '' : 'No coincide con el primero')) { await setPin(first); toast('PIN guardado') }
}
/** Poner, cambiar o quitar el PIN. */
export const pinMenu = async done => {
    if (!hasPin()) { await newPin(); return done() }
    if (!await unlock()) return
    done()
    menu('PIN de las ocultas', [['edit', 'Cambiar el PIN', () => newPin().then(done)], ['trash', 'Quitar el PIN', () => setPin(null).then(() => { toast('PIN quitado'); done() })]])
}
