// Une las páginas de un capítulo en un CBZ (un ZIP sin comprimir: las imágenes ya lo están).
const TABLE = Uint32Array.from({ length: 256 }, (_, n) => { for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ n >>> 1 : n >>> 1; return n })
const crc32 = b => { let c = ~0; for (let i = 0; i < b.length; i++) c = TABLE[(c ^ b[i]) & 255] ^ c >>> 8; return ~c >>> 0 }
const has = (b, at, s) => [...s].every((c, i) => b[at + i] === c.charCodeAt(0))
export const imageType = b => b[0] === 0xff && b[1] === 0xd8 ? 'jpg' : has(b, 1, 'PNG') ? 'png' : has(b, 0, 'GIF8') ? 'gif'
    : has(b, 0, 'RIFF') && has(b, 8, 'WEBP') ? 'webp' : has(b, 4, 'ftypavi') ? 'avif' : b[0] === 0xff && b[1] === 0x0a || has(b, 4, 'JXL ') ? 'jxl' : null

/** `load(i)` devuelve los bytes de la página i. Se piden de tres en tres. */
export const zipPages = async (count, load) => {
    const pages = []
    let at = 0
    await Promise.all(Array.from({ length: 3 }, async () => {
        while (at < count) {
            const i = at++
            const data = await load(i).catch(() => load(i)) // un segundo intento por página
            const type = imageType(data)
            if (!type) throw new Error(`La página ${i + 1} no es una imagen`)
            pages[i] = { name: `${String(i + 1).padStart(4, '0')}.${type}`, data }
        }
    }))
    return zip(pages)
}
export const zip = files => {
    const parts = [], dir = []
    let offset = 0
    for (const { name, data } of files) {
        const n = new TextEncoder().encode(name)
        const common = new DataView(new ArrayBuffer(26)) // campos que comparten la cabecera local y el índice
        common.setUint16(0, 20, true); common.setUint16(2, 0x800, true)
        common.setUint16(8, 0x21, true) // 1 de enero de 1980: así el mismo capítulo da siempre el mismo archivo
        common.setUint32(10, crc32(data), true); common.setUint32(14, data.length, true); common.setUint32(18, data.length, true)
        common.setUint16(22, n.length, true)
        const end = new DataView(new ArrayBuffer(14))
        end.setUint32(10, offset, true)
        parts.push(Uint8Array.of(0x50, 0x4b, 3, 4), common.buffer, n, data)
        dir.push(Uint8Array.of(0x50, 0x4b, 1, 2, 20, 0), common.buffer, end.buffer, n)
        offset += 30 + n.length + data.length
    }
    const size = dir.reduce((s, x) => s + x.byteLength, 0), tail = new DataView(new ArrayBuffer(22))
    tail.setUint32(0, 0x06054b50, true)
    tail.setUint16(8, files.length, true); tail.setUint16(10, files.length, true)
    tail.setUint32(12, size, true); tail.setUint32(16, offset, true)
    return new Blob([...parts, ...dir, tail.buffer])
}
