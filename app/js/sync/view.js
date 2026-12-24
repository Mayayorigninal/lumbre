// Sección «Sincronización»: conectar una cuenta, estado y copias de seguridad.
import * as db from '../db.js'
import { h, icon, sheet, toast, confirmBox } from '../ui.js'
import { local, saveLocal, loadPrefs } from '../prefs.js'
import { toggle, row } from '../controls.js'
import { native, openExternal } from '../platform.js'
import { sync, download, remoteBooks, listRemote, saveRemote } from './engine.js'
import { transfer } from './cloud.js'
import { WebDAV } from './webdav.js'
import { Drive, requestCode, waitForToken } from './drive.js'
import { exportBackup, importBackup } from './backup.js'
import { isMihon } from '../manga/mihon.js'

/** Para añadir otro servicio: su clase con la interfaz de engine.js y una línea aquí. */
const DRIVERS = { webdav: [WebDAV, 'WebDAV'], drive: [Drive, 'Google Drive'] }
let account, driver
export const syncState = { configured: false, busy: false, last: null, error: null, step: '' }

const setAccount = async (a, same) => {
    account = a
    driver = a && new DRIVERS[a.type][0](a)
    syncState.configured = !!a
    syncState.error = null
    if (a) await db.set('local', 'account', a); else await db.del('local', 'account')
    syncState.expired = syncState.denied = false
    if (same) return db.notify('sync')
    // otra cuenta empieza de cero: hay que volver a leer y publicar todo
    await db.del('local', 'seen')
    for (const k of ['pushed', 'pushedNews', 'remote', 'asked', 'space']) await db.del('local', k)
    db.notify('sync')
}
syncState.run = async loud => {
    if (!driver || syncState.busy) return
    syncState.busy = true
    syncState.error = null
    db.notify('sync')
    try {
        const { changed, errors } = await sync(driver, { allBooks: local.autoBooks, uploadAll: local.uploadAll, onStep: s => { syncState.step = s; const el = document.querySelector('#sync-step'); if (el) el.textContent = s; if (loud) toast(s, 0) } })
        if (changed.has('prefs')) await loadPrefs()
        syncState.last = Date.now()
        syncState.expired = syncState.denied = false
        await db.set('local', 'last', syncState.last)
        if (errors.length) syncState.error = `${errors.length} libros no se pudieron copiar. ${errors[0]}`
        if (loud) toast(errors.length ? syncState.error : 'Todo está sincronizado')
    } catch (e) {
        console.error(e)
        syncState.error = e.message ?? String(e)
        if (e.expired && !syncState.expired && !loud) toast(syncState.error, 6000)
        syncState.expired = !!e.expired
        syncState.denied = !!e.denied
        if (loud) toast(`No se pudo sincronizar: ${syncState.error}`, 6000)
    } finally {
        syncState.busy = false
        db.notify('sync')
    }
}
// con la contraseña rechazada no se insiste: algunos servicios bloquean la cuenta un rato
syncState.auto = () => { if (local.autoSync && !syncState.denied) return syncState.run() }
/** Mueve archivos entre este dispositivo y la nube (ver cloud.js) y avisa a los demás dispositivos. */
export const moveFiles = async (kind, books) => {
    if (syncState.busy) return toast('Espera a que termine la sincronización', 4000)
    syncState.busy = true
    db.notify('sync')
    let errors
    try { errors = await transfer(driver, kind, books, s => toast(s, 0)) } catch (e) { console.error(e); errors = [e.message ?? String(e)] }
    syncState.busy = false
    db.notify('files')
    await syncState.run()
    toast(errors.length ? `${errors.length === 1 ? 'No se pudo completar' : `${errors.length} no se pudieron completar`}. ${errors[0]}` : 'Hecho', errors.length ? 8000 : 2500)
}
export const fetchBook = b => download(driver, b)

/** Mira primero lo que ya se sabe; si no aparece, pregunta a la nube por si acaba de llegar. */
export const inCloud = async id => {
    if ((await remoteBooks()).has(id)) return true
    await driver.init()
    const now = await listRemote(driver)
    await saveRemote(now)
    return now.has(id)
}

export const initSync = async () => {
    const a = await db.get('local', 'account')
    if (a) { account = a; driver = new DRIVERS[a.type][0](a); syncState.configured = true }
    syncState.last = await db.get('local', 'last')
    addEventListener('visibilitychange', () => { if (document.hidden) syncState.auto() })
    setInterval(() => syncState.auto(), 5 * 60000)
    syncState.auto()
}

const field = (label, props) => { const i = h('input', { class: 'field', ...props }); return [i, h('label', {}, h('span', { class: 'sm mut' }, label), i)] }
const KOOFR = 'https://app.koofr.net/dav/Koofr'
const connectWebdav = koofr => {
    const [url, lu] = field('Dirección WebDAV', { type: 'url', value: koofr ? KOOFR : '', placeholder: 'https://nube.ejemplo.com/remote.php/dav/files/usuario' })
    const [user, ln] = field(koofr ? 'Correo de tu cuenta de Koofr' : 'Usuario', { autocomplete: 'username', ...koofr && { type: 'email' } })
    const [pass, lp] = field('Contraseña de aplicación', { type: 'password', autocomplete: 'off' })
    const msg = h('p', { class: 'sm', role: 'alert', style: 'color:var(--bad)' })
    const btn = h('button', { class: 'btn main', onclick: async () => {
        msg.textContent = ''
        if (!/^https?:\/\/\S+/.test(url.value.trim())) return void (msg.textContent = 'Escribe la dirección completa, con https://')
        if (/^http:/.test(url.value.trim()) && !await confirmBox('Conexión sin cifrar', 'Con http:// tu contraseña y tus libros viajan sin cifrar. Úsalo solo dentro de tu red de casa.', 'Continuar')) return
        if (!user.value.trim() || !pass.value.trim()) return void (msg.textContent = `Faltan ${koofr ? 'el correo' : 'el usuario'} o la contraseña`)
        btn.disabled = true
        try {
            const a = { type: 'webdav', url: url.value.trim(), user: user.value.trim(), pass: pass.value.trim() }
            await new WebDAV(a).init()
            s.close()
            await setAccount(a)
            syncState.run(true)
        } catch (e) { msg.textContent = e.message ?? String(e) } finally { btn.disabled = false }
    } }, 'Conectar')
    const s = sheet(koofr ? 'Conectar Koofr' : 'Conectar WebDAV', [koofr ? [
        h('p', {}, '1. Crea una cuenta gratuita de Koofr: 10 GB, sin tarjeta.'),
        h('p', {}, '2. En su web, pulsa tu foto (arriba a la derecha) → Preferences → Password. Baja hasta «App passwords», escribe «Lumbre» y pulsa Generate.'),
        h('p', {}, '3. Copia aquí esa contraseña. La de tu cuenta no sirve, y la generada solo se muestra una vez.'),
        h('div', { class: 'chip' }, h('button', { onclick: () => openExternal('https://koofr.eu') }, 'Crear cuenta'), h('button', { onclick: () => openExternal('https://app.koofr.net') }, 'Abrir mi Koofr'))] : lu, ln, lp,
    h('p', { class: 'sm mut' }, koofr ? 'La contraseña se guarda solo en este dispositivo.' : 'La contraseña se guarda solo en este dispositivo. Si tu servicio lo permite, crea una contraseña de aplicación en vez de usar la principal.'), msg], { kind: 'dialog', actions: [h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'), btn] })
}
/** Con `old`, renueva el acceso de la misma cuenta sin volver a pedir las credenciales. */
const connectDrive = old => {
    const [id, li] = field('ID de cliente', { autocomplete: 'off', value: old?.clientId ?? '' })
    const [secret, ls] = field('Secreto de cliente', { type: 'password', autocomplete: 'off', value: old?.clientSecret ?? '' })
    const file = h('input', { type: 'file', hidden: true, onchange: async () => {
        try {
            const d = JSON.parse(await file.files[0].text()), c = d.installed ?? d.web
            if (!c?.client_id || !c.client_secret) throw new Error('sin credenciales')
            id.value = c.client_id; secret.value = c.client_secret
            msg.replaceChildren()
            btn.click()
        } catch (e) { console.warn(e); msg.replaceChildren(h('p', { style: 'color:var(--bad)' }, 'Ese archivo no es el de credenciales de Google (client_secret_….json)')) }
    } })
    const msg = h('div', { 'aria-live': 'polite' })
    let gone = false
    const btn = h('button', { class: 'btn main', onclick: async () => {
        btn.disabled = true
        try {
            const c = { clientId: id.value.trim(), clientSecret: secret.value.trim() }
            if (!c.clientId || !c.clientSecret) throw new Error('Faltan el ID y el secreto de cliente')
            const code = await requestCode(c.clientId)
            msg.replaceChildren(h('p', {}, 'Abre la página de Google y escribe este código:'), h('p', { style: 'font:600 28px monospace;user-select:all;padding:8px 0' }, code.user_code), h('button', { class: 'btn line', onclick: () => openExternal(code.verification_url) }, 'Abrir google.com/device'))
            const refreshToken = await waitForToken({ ...c, code, cancelled: () => gone })
            if (!refreshToken) return
            s.close()
            await setAccount({ type: 'drive', ...c, refreshToken }, !!old)
            syncState.run(true)
        } catch (e) { msg.replaceChildren(h('p', { style: 'color:var(--bad)' }, e.message ?? String(e))) } finally { btn.disabled = false }
    } }, 'Obtener código')
    const s = sheet(old ? 'Renovar el acceso' : 'Conectar Google Drive', [old ? null : [h('p', { class: 'sm mut' }, 'Google pide credenciales propias, que se crean una vez: 1) crea un proyecto y activa «Google Drive API»; 2) en Clientes, crea uno del tipo «TVs y dispositivos de entrada limitada»; 3) elige aquí su archivo JSON, o pega el ID y el secreto.'), h('div', { class: 'chip' }, h('button', { onclick: () => openExternal('https://console.cloud.google.com/apis/library/drive.googleapis.com') }, 'Activar Google Drive API'), h('button', { onclick: () => openExternal('https://console.cloud.google.com/auth/clients') }, 'Crear el cliente'), h('button', { onclick: () => file.click() }, 'Elegir el archivo JSON')), file, li, ls], msg], { kind: 'dialog', onclose: () => { gone = true }, actions: [h('button', { class: 'btn', onclick: () => s.close() }, 'Cancelar'), btn] })
    if (old) btn.click()
}

const busyToast = async (f, done) => { try { const r = await f(); if (r !== false) toast(typeof r === 'string' ? r : done, 5000) } catch (e) { console.error(e); toast(`No se pudo completar: ${e.message}`, 6000) } }
export const syncView = async () => {
    const pick = h('input', { type: 'file', hidden: true, onchange: () => busyToast(async () => { if (await isMihon(pick.files[0])) { await (await import('../manga/view.js')).restoreMihon(pick.files[0]); return false } const r = await importBackup(pick.files[0], t => toast(t, 0)); await loadPrefs(); db.notify('books'); return `Copia recuperada: ${r.books} libros en el catálogo, ${r.files} archivos` }) })
    return h('div', { class: 'set' },
        h('section', {}, account ? [
            h('div', { class: 'opt' }, h('div', {}, h('strong', {}, account.url === KOOFR ? 'Koofr' : DRIVERS[account.type][1]), h('p', { class: 'sm mut' }, account.type === 'webdav' ? new URL(account.url).host : 'Carpeta Lumbre de tu unidad')), h('button', { class: 'btn main', disabled: syncState.busy, onclick: () => syncState.run(true) }, 'Sincronizar ahora')),
            h('p', { class: 'sm mut', id: 'sync-step' }, syncState.busy ? syncState.step : syncState.last ? `Última vez: ${new Date(syncState.last).toLocaleString('es')}` : 'Aún no se ha sincronizado'),
            syncState.error && h('p', { class: 'sm', style: 'color:var(--bad)' }, syncState.error),
            syncState.expired && account.type === 'drive' && h('button', { class: 'btn main', onclick: () => connectDrive(account) }, 'Renovar el acceso'),
            toggle('Sincronizar automáticamente', local.autoSync, autoSync => saveLocal({ autoSync })),
            toggle('Subir todos los libros de este dispositivo', local.uploadAll, uploadAll => { saveLocal({ uploadAll }); if (uploadAll) syncState.run(true) }),
            h('p', { class: 'sm mut' }, 'Si está apagado, solo se suben los que elijas en «Dispositivo y nube». El manga nunca se sube solo.'),
            toggle('Descargar todos los libros en este dispositivo', local.autoBooks, autoBooks => saveLocal({ autoBooks })),
            h('button', { class: 'btn line', onclick: async () => { if (await confirmBox('Desconectar', 'Tus libros y citas se quedan en este dispositivo y en la nube; solo se olvida la cuenta.', 'Desconectar')) setAccount(null) } }, 'Desconectar cuenta'),
        ] : [
            h('h3', {}, 'Lleva tu biblioteca a todos tus dispositivos'),
            h('p', {}, 'Conecta la misma cuenta en cada uno. Se copian el catálogo con sus portadas, el progreso, los señaladores, las citas, las notas, tu diccionario, los temas y los ajustes. Tú decides qué libros se guardan en la nube.'),
            h('button', { class: 'btn main', onclick: () => connectWebdav(true) }, 'Conectar Koofr (10 GB gratis)'),
            h('p', { class: 'sm mut' }, 'O con otro servicio:'), h('div', { class: 'seg' }, h('button', { onclick: () => connectWebdav() }, 'Otro WebDAV'), h('button', { onclick: () => connectDrive() }, 'Google Drive')),
        ]),
        h('section', {}, h('h3', {}, 'Copia de seguridad'), h('p', {}, 'Un solo archivo con todo, para pasarlo a otro dispositivo sin cuentas ni internet. Al recuperarlo se suma a lo que ya haya. También puedes elegir una copia de Mihon (.tachibk).'),
            row('Con los libros', h('button', { class: 'btn line', onclick: () => busyToast(() => exportBackup(true, t => toast(t, 0)), 'Copia guardada') }, 'Guardar copia completa')),
            row('Solo catálogo, citas y ajustes', h('button', { class: 'btn line', onclick: () => busyToast(() => exportBackup(false, t => toast(t, 0)), 'Copia guardada') }, 'Guardar copia ligera')),
            row('Recuperar una copia', h('button', { class: 'btn line', onclick: () => { pick.value = ''; pick.click() } }, 'Elegir archivo')), pick),
        !native && h('section', {}, h('p', { class: 'sm mut' }, 'En el navegador, WebDAV y Google Drive pueden fallar por restricciones del propio navegador; en la app instalada no ocurre.')))
}
