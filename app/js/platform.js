// Puente con la parte nativa. Sin Tauri (en un navegador) todo usa APIs web.
const T = globalThis.__TAURI__
export const native = !!T
export const isAndroid = /Android/i.test(navigator.userAgent)

const toBase64 = async data => {
    const url = await new Promise((ok, ko) => {
        const r = new FileReader()
        r.onload = () => ok(r.result)
        r.onerror = () => ko(r.error)
        r.readAsDataURL(new Blob([data]))
    })
    return url.slice(url.indexOf(',') + 1)
}
export const bytesOf = r => r instanceof Uint8Array ? r : new Uint8Array(r)

/** @returns {Promise<{status:number, location?:string, etag?:string, bytes:Uint8Array}>} */
export const http = async (method, url, { headers = {}, body } = {}) => {
    if (native) {
        const raw = bytesOf(await T.core.invoke('http_request', {
            method, url, headers, body: body == null ? null : await toBase64(body),
        }))
        const n = new DataView(raw.buffer, raw.byteOffset).getUint32(0)
        const head = JSON.parse(new TextDecoder().decode(raw.subarray(4, 4 + n)))
        return { ...head, bytes: raw.subarray(4 + n) }
    }
    const res = await fetch(url, { method, headers, body, cache: 'no-store' })
    return {
        status: res.status, location: res.headers.get('location'), etag: res.headers.get('etag'),
        bytes: new Uint8Array(await res.arrayBuffer()),
    }
}

export const openExternal = url => /^(https?|mailto):/i.test(url)
    ? (native ? T.opener.openUrl(url) : void window.open(url, '_blank', 'noopener')) : undefined

/** Guarda un archivo donde elija el usuario. Devuelve false si cancela. */
export const saveFile = async (name, blob) => {
    if (native) {
        const path = await T.dialog.save({ defaultPath: name })
        if (!path) return false
        await T.fs.writeFile(path, new Uint8Array(await blob.arrayBuffer()))
        return true
    }
    const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(blob), download: name })
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 60000)
    return true
}

export const invoke = (cmd, args) => native ? T.core.invoke(cmd, args) : Promise.reject(new Error('Solo disponible en la app instalada'))

/** Libros recibidos con «Abrir con…» o «Compartir» que aún no se han leído. */
export const openedFiles = async () => {
    const files = [], failed = []
    if (native) for (;;) {
        try {
            const raw = bytesOf(await invoke('next_opened'))
            if (!raw.length) break
            const n = new DataView(raw.buffer, raw.byteOffset).getUint32(0)
            files.push(new File([raw.subarray(4 + n)], new TextDecoder().decode(raw.subarray(4, 4 + n))))
        } catch (e) { console.error(e); failed.push(e.message ?? String(e)) }
    }
    return { files, failed }
}
/** Escucha un evento de la parte nativa; `f` recibe lo que trae. */
export const listen = (name, f) => native ? T.event.listen(name, e => f(e.payload)) : Promise.resolve()
/** Avisa cuando llega otro libro con la app ya abierta (Android). */
export const onOpened = f => { if (native) T.event.listen('opened', f) }
