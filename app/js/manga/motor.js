// Motor de manga del ordenador: un Suwayomi que Lumbre descarga, enciende oculto y apaga (src-tauri/src/motor.rs).
// Se enciende con la primera petición, o al entrar en Manga, y se apaga tras un rato sin peticiones. Con `local.motorOn`
// en 'always' arranca con Lumbre y no se apaga. La pantalla está en motorview.js.
import { local } from '../prefs.js'
import { invoke, listen, native, isAndroid } from '../platform.js'
import { Suwayomi } from './suwayomi.js'

export const onPc = native && !isAndroid
/** Minutos sin usarlo hasta que se apaga; con la ventana oculta solo se ha encendido para buscar capítulos. */
export const IDLE = 5, HIDDEN = 1
export const always = () => local.motorOn === 'always'
export const info = (sizes = false) => invoke('motor_info', { sizes })

let busy = 0, timer, on = null, turn = Promise.resolve()
// encender y apagar van siempre en orden
const inTurn = f => turn = turn.catch(() => {}).then(f)
export const wake = () => {
    if (!on) {
        const mine = on = inTurn(() => invoke('motor_start', { web: !!local.motorWeb }))
        mine.then(rest, () => { if (on === mine) on = null })
    }
    return on
}
export const stop = () => { clearTimeout(timer); on = null; return inTurn(() => invoke('motor_stop')) }
/** Empieza a contar el tiempo sin uso. */
export const rest = () => {
    clearTimeout(timer)
    if (on && !busy && !always()) timer = setTimeout(() => { if (!busy && !always()) stop().catch(e => console.warn('Apagar el motor:', e)) }, (document.hidden ? HIDDEN : IDLE) * 60000)
}

export class Motor extends Suwayomi {
    away = 'El motor de manga no responde. Vuelve a intentarlo.'
    constructor() { super({ url: '' }) }
    wake() { return wake() }
    async open() {
        busy++
        clearTimeout(timer)
        try { this.connect(await wake()) } catch (e) { this.close(); throw e }
    }
    close() { busy--; rest() }
    /** ¿Se cerró solo? Entonces se puede encender y repetir la petición. */
    async lost() {
        if ((await info()).running) return false
        on = null
        return true
    }
    /** Al abrir Lumbre, o si se recarga la página con el motor encendido. */
    async init() { if (always() || (await info()).running) await wake() }
}

// ---- Descarga ----

let progress = null
const watchers = new Set()
const tell = () => { for (const f of watchers) f(progress) }
export const downloading = () => progress
/** `f` recibe { done, total }, o null al terminar. Devuelve cómo dejar de escuchar. */
export const onDownload = f => { watchers.add(f); return () => watchers.delete(f) }
let heard
export const install = async () => {
    if (progress) return
    progress = { done: 0, total: 0 }
    tell()
    heard ??= listen('motor', p => { if (progress) { progress = p; tell() } })
    try { await heard; await invoke('motor_install') } finally { on = null; progress = null; tell() }
}
export const cancel = () => invoke('motor_cancel')
export const remove = async () => { await stop(); await invoke('motor_remove') }
