// Servicio Google Drive. Usa el flujo OAuth «para dispositivos» (código en google.com/device), que sirve
// igual en Android, Windows y Linux, y el permiso drive.file: la app solo ve los archivos que ella crea.
import { http } from '../platform.js'

const OAUTH = 'https://oauth2.googleapis.com', API = 'https://www.googleapis.com'
const json = r => JSON.parse(new TextDecoder().decode(r.bytes))
const form = o => new URLSearchParams(o).toString()
const FORM = { 'Content-Type': 'application/x-www-form-urlencoded' }

export const requestCode = async clientId => {
    const r = await http('POST', `${OAUTH}/device/code`, { headers: FORM, body: form({ client_id: clientId, scope: 'https://www.googleapis.com/auth/drive.file' }) })
    const d = json(r)
    if (r.status !== 200) throw new Error(d.error === 'invalid_client' ? 'Google no reconoce ese ID de cliente' : d.error_description ?? d.error ?? `HTTP ${r.status}`)
    return d // device_code, user_code, verification_url, interval, expires_in
}
/** Espera a que el usuario apruebe. Devuelve el refresh token, o null si se canceló. */
export const waitForToken = async ({ clientId, clientSecret, code, cancelled }) => {
    let wait = code.interval ?? 5
    const end = Date.now() + code.expires_in * 1000
    while (Date.now() < end) {
        await new Promise(ok => setTimeout(ok, wait * 1000))
        if (cancelled()) return null
        const d = json(await http('POST', `${OAUTH}/token`, { headers: FORM, body: form({ client_id: clientId, client_secret: clientSecret, device_code: code.device_code, grant_type: 'urn:ietf:params:oauth:grant-type:device_code' }) }))
        if (d.refresh_token) return d.refresh_token
        if (d.error === 'slow_down') wait += 5
        else if (d.error !== 'authorization_pending') throw new Error(d.error === 'access_denied' ? 'No se concedió el permiso' : d.error_description ?? d.error)
    }
    throw new Error('El código caducó')
}

export class Drive {
    #token; #expires = 0; #folders = {}; #files = {}
    constructor({ clientId, clientSecret, refreshToken }) { Object.assign(this, { clientId, clientSecret, refreshToken }) }
    async #auth() {
        if (Date.now() < this.#expires) return this.#token
        const r = await http('POST', `${OAUTH}/token`, { headers: FORM, body: form({ client_id: this.clientId, client_secret: this.clientSecret, refresh_token: this.refreshToken, grant_type: 'refresh_token' }) })
        const d = json(r)
        if (!d.access_token) throw d.error === 'invalid_grant' ? Object.assign(new Error('El acceso a Google Drive caducó. Renuévalo en «Sincronización».'), { expired: true }) : new Error(d.error ?? `HTTP ${r.status}`)
        this.#expires = Date.now() + (d.expires_in - 120) * 1000
        return this.#token = d.access_token
    }
    async #req(method, url, { headers, body, ok = [200, 204] } = {}) {
        const r = await http(method, url.startsWith('http') ? url : API + url, { headers: { Authorization: `Bearer ${await this.#auth()}`, ...headers }, body })
        if (!ok.includes(r.status)) throw new Error(`Google Drive respondió ${r.status}`)
        return r
    }
    async #find(q) {
        const out = []
        let pageToken
        do {
            const d = json(await this.#req('GET', `/drive/v3/files?${form({ q: `${q} and trashed=false`, fields: 'nextPageToken,files(id,name,md5Checksum,modifiedTime,size)', orderBy: 'createdTime', pageSize: '1000', ...pageToken && { pageToken } })}`))
            out.push(...d.files)
            pageToken = d.nextPageToken
        } while (pageToken)
        return out
    }
    async #folder(name, parent) {
        const f = (await this.#find(`name='${name}' and '${parent}' in parents and mimeType='application/vnd.google-apps.folder'`))[0]
        return f?.id ?? json(await this.#req('POST', '/drive/v3/files?fields=id', { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ name, parents: [parent], mimeType: 'application/vnd.google-apps.folder' }) })).id
    }
    async init() {
        if (this.#folders.state) return
        const top = await this.#folder('Lumbre', 'root')
        for (const d of ['state', 'books', 'covers']) this.#folders[d] = await this.#folder(d, top)
    }
    async list(dir) {
        const l = await this.#find(`'${this.#folders[dir]}' in parents`)
        this.#files[dir] = new Map(l.map(f => [f.name, f.id]))
        return l.map(f => ({ name: f.name, tag: f.md5Checksum ?? f.modifiedTime, size: f.size == null ? null : +f.size }))
    }
    async #id(path) {
        const [dir, name] = path.split('/')
        if (!this.#folders[dir]) await this.init()
        if (!this.#files[dir]) await this.list(dir)
        return [dir, name, this.#files[dir].get(name)]
    }
    async space() {
        const { storageQuota: q } = json(await this.#req('GET', '/drive/v3/about?fields=storageQuota'))
        return q?.limit ? { free: q.limit - q.usage } : null
    }
    async get(path) {
        const [, , id] = await this.#id(path)
        if (!id) throw new Error('El archivo aún no está en Google Drive')
        return (await this.#req('GET', `/drive/v3/files/${id}?alt=media`)).bytes
    }
    async put(path, body) {
        const [dir, name, id] = await this.#id(path)
        const start = await this.#req(id ? 'PATCH' : 'POST', `/upload/drive/v3/files${id ? `/${id}` : ''}?uploadType=resumable&fields=id`, { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(id ? {} : { name, parents: [this.#folders[dir]] }) })
        if (!start.location) throw new Error('Google Drive no aceptó la subida')
        const r = json(await this.#req('PUT', start.location, { body, ok: [200, 201] }))
        this.#files[dir].set(name, r.id)
    }
    async del(path) {
        const [dir, name, id] = await this.#id(path)
        if (id) await this.#req('DELETE', `/drive/v3/files/${id}`, { ok: [200, 204, 404] })
        this.#files[dir].delete(name)
    }
}
