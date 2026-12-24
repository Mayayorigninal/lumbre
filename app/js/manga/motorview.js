// Pantallas del motor de manga del ordenador: prepararlo la primera vez y sus ajustes.
import { h, icon, toast, confirmBox } from '../ui.js'
import { local, saveLocal } from '../prefs.js'
import { row, segment, toggle } from '../controls.js'
import { engine, server, resetEngine } from './engine.js'
import { info, install, cancel, remove, stop, wake, rest, always, downloading, onDownload, onPc, IDLE } from './motor.js'

const msg = e => e?.message ?? String(e)
const mb = n => `${Math.round(n / 1e6)} MB`

/** Barra de la descarga. Se quita sola de la lista de oyentes cuando deja de estar en pantalla. */
const bar = () => {
    const fill = h('i'), label = h('p', { class: 'sm mut', role: 'status' })
    const el = h('div', { style: 'width:100%' }, h('div', { class: 'prog' }, fill), label, h('button', { class: 'btn', onclick: () => cancel() }, 'Cancelar'))
    const show = p => {
        if (!p) return
        fill.style.width = `${p.total ? p.done / p.total * 100 : 0}%`
        label.textContent = !p.total ? 'Empezando…' : p.done < p.total ? `Descargando: ${mb(p.done)} de ${mb(p.total)}` : 'Colocando los archivos…'
    }
    let shown = false
    const off = onDownload(p => { shown ||= el.isConnected; if (shown && !el.isConnected) return off(); show(p) })
    show(downloading())
    return el
}
const prepare = async redraw => {
    const work = install()
    redraw()
    try {
        await work
        resetEngine()
        toast('Manga preparado. Encendiendo el motor…', 0)
        await wake()
        toast('Ya puedes añadir repositorios y extensiones')
    } catch (e) { console.error(e); toast(msg(e) === 'cancelado' ? 'Descarga cancelada. Si la retomas, seguirá por donde iba.' : msg(e), 8000) }
    redraw()
}

/** Lo que se ve en «Fuentes» y «Extensiones» hasta que se prepara. */
export const motorIntro = async (redraw, connect) => h('div', { class: 'empty' }, icon('layers'), h('h2', {}, downloading() ? 'Preparando el manga' : 'Prepara el manga'),
    h('p', {}, downloading() ? 'Puedes seguir usando Lumbre mientras tanto.' : `Las extensiones de Mihon son programas de Android. Para usarlas aquí, Lumbre descarga una sola vez un motor que pesa ${mb((await info()).download)}. No tienes que instalar ni configurar nada más.`),
    downloading() ? bar() : [h('button', { class: 'btn main', onclick: () => prepare(redraw) }, 'Preparar el manga'), h('button', { class: 'btn', onclick: connect }, 'Ya uso un servidor Suwayomi')])

const NOTES = {
    auto: `Se enciende al entrar en Manga o para buscar capítulos nuevos, y se apaga tras ${IDLE} minutos sin usarlo. A cambio, al entrar tarda unos segundos en estar listo.`,
    always: 'Se enciende con Lumbre y no se apaga hasta que la cierras, tampoco con la ventana oculta. Manga responde al momento, pero ocupa unos 400 MB de memoria todo el tiempo y gasta más batería.',
}
/** Sección de Ajustes, solo en Windows y Linux. */
export const motorSection = () => {
    if (!onPc) return null
    const el = h('section', {})
    const act = async f => { try { await f() } catch (e) { console.error(e); toast(msg(e), 8000) } draw() }
    const draw = async () => {
        let i, own
        try { [i, own] = await Promise.all([info(true), server()]) } catch (e) { return console.warn(e) }
        const mode = always() ? 'always' : 'auto', text = h('p', { class: 'sm mut' }, NOTES[mode])
        el.replaceChildren(h('h3', {}, 'Motor de manga'), ...[
            own && h('p', { class: 'sm mut' }, `Usas el servidor Suwayomi de ${own.url}, así que el motor de Lumbre no se enciende.`),
            downloading() ? bar() : !i.installed && [!own && h('p', { class: 'sm mut' }, `Ejecuta las extensiones de manga. Es una descarga de ${mb(i.download)} que se hace una vez.`), h('button', { class: 'btn line', onclick: () => prepare(draw) }, 'Preparar el manga')],
            i.installed && !downloading() && [
                !own && [row('Encenderlo', segment([['auto', 'Al usar Manga'], ['always', 'Al abrir Lumbre']], mode, async motorOn => {
                    text.textContent = NOTES[motorOn]
                    await saveLocal({ motorOn })
                    if (motorOn === 'always') wake().catch(e => toast(msg(e), 8000)); else rest()
                }, 'Cuándo encender el motor')), text,
                toggle('Navegador interno para las fuentes que lo piden', local.motorWeb, async v => { await saveLocal({ motorWeb: v }); await act(stop); if (always()) wake().catch(e => toast(msg(e), 8000)) }),
                h('p', { class: 'sm mut' }, 'Algunas webs solo funcionan con un navegador completo. Al activarlo, el motor descarga Chromium y usa bastante más memoria: hazlo solo si una fuente falla sin él.')],
                i.update && h('button', { class: 'btn line', onclick: () => prepare(draw) }, 'Actualizar el motor'),
                row(`Ocupa ${mb(i.size)} en el disco`, h('button', { class: 'btn', onclick: async () => {
                    if (!await confirmBox('Quitar el motor', 'Se borran el motor, sus extensiones y los repositorios que hayas añadido. Tu lista de mangas y los capítulos descargados se quedan en Lumbre.', 'Quitar', true)) return
                    await act(async () => { await remove(); resetEngine() })
                } }, 'Quitar'))],
        ].flat(3).filter(Boolean))
    }
    draw()
    return el
}
/** Al abrir Lumbre. */
export const initMotor = async () => { if (onPc) try { await (await engine())?.init?.() } catch (e) { console.warn('Motor de manga:', e) } }
