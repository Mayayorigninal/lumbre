// Simula lo que Lumbre usa de Google Drive y su OAuth para dispositivos.
export const fakeDrive = () => {
    const files = new Map([['root', { id: 'root' }]]), uploads = new Map()
    let n = 0, polls = 0
    const J = (o, status = 200, headers) => new Response(JSON.stringify(o), { status, headers })
    return async (url, { method = 'GET', headers = {}, body } = {}) => {
        const u = new URL(url), q = u.searchParams
        if (u.pathname === '/device/code') return J({ device_code: 'd', user_code: 'ABCD-EFGH', verification_url: 'https://www.google.com/device', interval: 0.01, expires_in: 60 })
        if (u.pathname === '/token') {
            const f = new URLSearchParams(body)
            if (f.get('grant_type') === 'refresh_token') return f.get('refresh_token') === 'r1' ? J({ access_token: 'a1', expires_in: 3600 }) : J({ error: 'invalid_grant' }, 400)
            return ++polls < 3 ? J({ error: 'authorization_pending' }, 428) : J({ refresh_token: 'r1', access_token: 'a1' })
        }
        if (headers.Authorization !== 'Bearer a1') return J({}, 401)
        if (u.pathname === '/up') {
            const up = uploads.get(q.get('id'))
            const buf = new Uint8Array(await new Response(body).arrayBuffer())
            const id = up.id ?? `f${++n}`
            files.set(id, { ...files.get(id), ...up.meta, id, buf, md5Checksum: `m${++n}` })
            return J({ id })
        }
        if (u.pathname.startsWith('/upload/')) {
            const k = `u${++n}`
            uploads.set(k, { id: u.pathname.split('/')[5], meta: JSON.parse(body) })
            return J({}, 200, { location: `https://www.googleapis.com/up?id=${k}` })
        }
        const id = u.pathname.split('/')[4]
        if (method === 'POST') { const f = { ...JSON.parse(body), id: `d${++n}` }; files.set(f.id, f); return J({ id: f.id }) }
        if (method === 'DELETE') return new Response(null, { status: files.delete(id) ? 204 : 404 })
        if (id) return files.has(id) ? new Response(files.get(id).buf) : J({}, 404)
        const s = q.get('q'), parent = /'([^']+)' in parents/.exec(s)[1], name = /name='([^']+)'/.exec(s)?.[1]
        const list = [...files.values()].filter(f => f.parents?.includes(parent) && (!name || f.name === name))
        const at = +(q.get('pageToken') ?? 0) // páginas de 2 para probar la paginación
        return J({ files: list.slice(at, at + 2).map(({ id, name, md5Checksum }) => ({ id, name, md5Checksum })), ...list.length > at + 2 && { nextPageToken: String(at + 2) } })
    }
}
