// Servicio WebDAV (Nextcloud, ownCloud, Koofr, un NAS…).
import { http } from '../platform.js'

export class WebDAV {
    constructor({ url, user, pass }) {
        this.base = `${url.replace(/\/+$/, '')}/Lumbre/`
        this.auth = `Basic ${btoa(String.fromCharCode(...new TextEncoder().encode(`${user}:${pass}`)))}`
    }
    async #req(method, path, { ok = [200, 201, 204, 207], headers, body } = {}) {
        const r = await http(method, this.base + path, { headers: { Authorization: this.auth, ...headers }, body })
        if (r.status === 401 || r.status === 403) throw Object.assign(new Error('El servidor rechazó el usuario o la contraseña'), { denied: true })
        // Koofr responde así, durante una hora, tras varias contraseñas erróneas
        if (r.status === 429) throw Object.assign(new Error('El servidor pide esperar. Suele pasar tras varias contraseñas incorrectas: revísala y prueba dentro de una hora.'), { denied: true })
        if (r.status === 507) throw new Error('No queda espacio en el servidor')
        if (!ok.includes(r.status)) throw new Error(`El servidor respondió ${r.status} a ${method}`)
        return r
    }
    async init() {
        // 405: la carpeta ya existe
        for (const d of ['', 'state/', 'books/', 'covers/']) await this.#req('MKCOL', d, { ok: [200, 201, 204, 301, 405] })
    }
    async list(dir) {
        const r = await this.#req('PROPFIND', `${dir}/`, { headers: { Depth: '1', 'Content-Type': 'application/xml' }, body: '<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:getlastmodified/><d:getcontentlength/><d:resourcetype/></d:prop></d:propfind>' })
        const doc = new DOMParser().parseFromString(new TextDecoder().decode(r.bytes), 'application/xml')
        const text = (el, n) => el.getElementsByTagNameNS('DAV:', n)[0]?.textContent
        return [...doc.getElementsByTagNameNS('DAV:', 'response')].filter(x => !x.getElementsByTagNameNS('DAV:', 'collection').length)
            .map(x => ({ name: decodeURIComponent(text(x, 'href')).split('/').pop(), tag: text(x, 'getetag') || text(x, 'getlastmodified'), size: text(x, 'getcontentlength') ? +text(x, 'getcontentlength') : null })).filter(x => x.name)
    }
    async space() {
        const r = await this.#req('PROPFIND', '', { headers: { Depth: '0', 'Content-Type': 'application/xml' }, body: '<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:quota-available-bytes/></d:prop></d:propfind>' })
        const n = new DOMParser().parseFromString(new TextDecoder().decode(r.bytes), 'application/xml').getElementsByTagNameNS('DAV:', 'quota-available-bytes')[0]?.textContent
        return n && +n >= 0 ? { free: +n } : null // los valores negativos significan «sin límite» o «no se sabe»
    }
    async get(path) { return (await this.#req('GET', path)).bytes }
    async put(path, body) { await this.#req('PUT', path, { body, headers: { 'Content-Type': 'application/octet-stream' } }) }
    async del(path) { await this.#req('DELETE', path, { ok: [200, 204, 404] }) }
}
