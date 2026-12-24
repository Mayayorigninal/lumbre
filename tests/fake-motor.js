// Parte nativa de mentira para probar el motor del ordenador (app/js/manga/motor.js) en el navegador.
// Se pone como `__TAURI__` antes de cargar la app; las peticiones acaban en fake-suwayomi.js.
globalThis.fakeMotor = (win, base) => {
    const s = { installed: false, update: false, running: false, starts: 0, stops: 0, web: null, pass: 0, fail: null, slow: 0, log: [] }, heard = {}
    const wait = ms => new Promise(r => win.setTimeout(r, ms))
    const emit = (name, payload) => { for (const f of heard[name] ?? []) f({ payload }) }
    const http = async ({ method, url, headers, body }) => {
        if (!s.running) throw 'error sending request'
        if (headers.Authorization !== `Basic ${win.btoa(`lumbre:${s.pass}`)}`) return answer(401, new Uint8Array())
        const r = await win.fetch(url, { method, body: body && new TextDecoder().decode(Uint8Array.from(win.atob(body), c => c.charCodeAt(0))) })
        return answer(r.status, new Uint8Array(await r.arrayBuffer()))
    }
    const answer = (status, bytes) => {
        const head = new TextEncoder().encode(JSON.stringify({ status })), out = new Uint8Array(4 + head.length + bytes.length)
        new DataView(out.buffer).setUint32(0, head.length)
        out.set(head, 4); out.set(bytes, 4 + head.length)
        return out.buffer
    }
    const orders = {
        http_request: http,
        next_opened: async () => new ArrayBuffer(0), set_background: async () => {}, notify: async a => { s.log.push(a) }, storage_access: async () => true, storage_roots: async () => [], scan_books: async () => [],
        motor_info: async ({ sizes }) => ({ installed: s.installed, update: s.update, running: s.running, installing: false, download: 232065951, size: sizes && s.installed ? 330e6 : 0 }),
        motor_install: async () => {
            s.cancel = false
            for (let i = 1; i <= 10; i++) { await wait(s.slow); if (s.cancel) throw 'cancelado'; emit('motor', { done: i * 23206595, total: 232065950 }) }
            s.installed = true; s.update = false; s.running = false
        },
        motor_cancel: async () => { s.cancel = true },
        motor_start: async ({ web }) => { if (s.fail) throw s.fail; await wait(s.slow); if (!s.running) { s.starts++; s.running = true; s.web = web; s.pass++ } return { url: base, user: 'lumbre', pass: String(s.pass) } },
        motor_stop: async () => { if (s.running) s.stops++; s.running = false },
        motor_remove: async () => { s.installed = s.running = false },
    }
    win.__TAURI__ = {
        core: { invoke: async (cmd, args = {}) => { if (!orders[cmd]) throw `orden desconocida: ${cmd}`; return orders[cmd](args) } },
        event: { listen: async (name, f) => { (heard[name] ??= []).push(f); return () => {} } },
        opener: { openUrl: async () => {} }, dialog: { save: async () => null }, fs: {},
    }
    return s
}
