// Ayuda compilada de Windows (CHM) como libro para foliate-js. Es una carpeta de páginas HTML comprimida con LZX.
// Formato: https://www.russotto.net/chm/chmformat.html y [MS-PATCH] para LZX.
import { clean, BASE, dataURL, esc } from './convert.js'

const bad = () => new Error('El archivo CHM está dañado')

// ---- LZX ----

const EXTRA = Array.from({ length: 51 }, (_, i) => i < 4 ? 0 : Math.min(17, (i >> 1) - 1))
const START = EXTRA.reduce((a, x) => [...a, a.at(-1) + 2 ** x], [0])
/** Tabla directa: con los próximos 16 bits da «símbolo × 32 + longitud del código». */
const huffman = lengths => {
    const table = new Uint32Array(65536)
    let at = 0
    for (let len = 1; len <= 16; len++) for (let s = 0; s < lengths.length; s++) if (lengths[s] === len) { const n = 1 << 16 - len; if (at + n > 65536) throw bad(); table.fill(s * 32 + len, at, at += n) }
    return table
}
/** Descomprime trozos que empiezan de cero: `frames` son [inicio, fin] dentro de `data`; cada uno da hasta 32 KB. */
const lzx = (data, frames, windowBits, size) => {
    const slots = { 15: 30, 16: 32, 17: 34, 18: 36, 19: 38, 20: 42, 21: 50 }[windowBits], out = new Uint8Array(size)
    if (!slots) throw bad()
    const mainLen = new Uint8Array(256 + slots * 8), lenLen = new Uint8Array(249)
    let pos = 0, end = 0, buf = 0, left = 0 // bits pendientes, en la parte alta de `buf`
    const need = n => { while (left < n) { const x = pos + 1 < end ? data[pos] | data[pos + 1] << 8 : 0; pos += 2; buf |= x << 16 - left; left += 16 } }
    const bits = n => { if (!n) return 0; if (n > 16) return bits(n - 16) * 65536 + bits(16); need(n); const v = buf >>> 32 - n; buf <<= n; left -= n; return v }
    const symbol = table => { need(16); const e = table[buf >>> 16], n = e & 31; if (!n) throw bad(); buf <<= n; left -= n; return e >>> 5 }
    const lengths = (arr, from, to) => { // cada tabla se guarda como diferencia con la anterior
        const pre = huffman(Array.from({ length: 20 }, () => bits(4)))
        for (let i = from; i < to;) {
            const s = symbol(pre)
            if (s < 17) arr[i] = (arr[i++] - s + 17) % 17
            else if (s < 19) { const n = s === 17 ? bits(4) + 4 : bits(5) + 20; arr.fill(0, i, Math.min(to, i + n)); i += n }
            else { const n = bits(1) + 4, v = (arr[i] - symbol(pre) + 17) % 17; arr.fill(v, i, Math.min(to, i + n)); i += n }
        }
    }
    let o = 0, type = 0, blockLeft = 0, r0 = 1, r1 = 1, r2 = 1, main, len, aligned, intel = 0, odd = false
    for (const [f, [from, to]] of frames.entries()) {
        pos = from; end = to; buf = left = 0
        if (!f && bits(1)) intel = bits(32)
        const stop = Math.min(size, o + 32768)
        while (o < stop) {
            if (!blockLeft) {
                if (type === 3 && odd) pos++
                type = bits(3); blockLeft = bits(24); odd = false
                if (type === 1 || type === 2) {
                    if (type === 2) aligned = huffman(Array.from({ length: 8 }, () => bits(3)))
                    lengths(mainLen, 0, 256); lengths(mainLen, 256, mainLen.length); main = huffman(mainLen)
                    lengths(lenLen, 0, 249); len = huffman(lenLen)
                } else if (type === 3) {
                    if (left === 0) pos += 2
                    else pos -= left >> 4 << 1
                    buf = left = 0
                    const u = () => { const v = data[pos] + data[pos + 1] * 256 + data[pos + 2] * 65536 + data[pos + 3] * 16777216; pos += 4; return v }
                    r0 = u(); r1 = u(); r2 = u()
                    odd = blockLeft % 2 === 1
                } else throw bad()
            }
            if (type === 3) {
                const n = Math.min(blockLeft, stop - o)
                out.set(data.subarray(pos, pos + n), o)
                pos += n; o += n; blockLeft -= n
                continue
            }
            const startAt = o, until = Math.min(stop, o + blockLeft)
            while (o < until) {
                let s = symbol(main)
                if (s < 256) { out[o++] = s; continue }
                s -= 256
                let n = s & 7, d
                if (n === 7) n += symbol(len)
                n += 2
                const slot = s >> 3
                if (slot === 0) d = r0
                else if (slot === 1) { d = r1; r1 = r0; r0 = d }
                else if (slot === 2) { d = r2; r2 = r0; r0 = d }
                else {
                    const x = EXTRA[slot]
                    d = START[slot] - 2 + (type === 2 && x >= 3 ? bits(x - 3) * 8 + symbol(aligned) : bits(x))
                    r2 = r1; r1 = r0; r0 = d
                }
                if (d > o) throw bad()
                for (const e = Math.min(size, o + n); o < e; o++) out[o] = out[o - d]
            }
            blockLeft -= o - startAt
            if (blockLeft < 0) throw bad() // una copia no puede pasar del final de su bloque
        }
        if (intel) { // los saltos de los programas x86 se guardan como direcciones absolutas
            const base = f * 32768, v = new DataView(out.buffer)
            for (let i = base; i < o - 10; i++) if (out[i] === 0xe8) { const a = v.getInt32(i + 1, true); if (a >= -i && a < intel) v.setInt32(i + 1, a >= 0 ? a - i : a + intel, true); i += 4 }
        }
    }
    return out
}

// ---- Carpeta ----

/** { names: [ruta], read(ruta) → Uint8Array | null }. Las rutas no distinguen mayúsculas. */
export const readChm = buf => {
    const v = new DataView(buf), u8 = new Uint8Array(buf), u32 = o => v.getUint32(o, true), u64 = o => u32(o) + u32(o + 4) * 2 ** 32
    if (u32(0) !== 0x46535449) throw bad()
    const dir = u64(0x48), content = u32(4) >= 3 ? u64(0x58) : dir + u64(0x50)
    const chunk = u32(dir + 0x10), first = dir + u32(dir + 8), files = new Map(), utf8 = new TextDecoder()
    // todo tamaño que declare el archivo se comprueba: en uno dañado puede ser cualquier número
    if (chunk < 32 || first + chunk > buf.byteLength) throw bad()
    for (let i = 0, n = Math.min(u32(dir + 0x2c), Math.floor((buf.byteLength - first) / chunk)); i < n; i++) {
        const at = first + i * chunk
        if (u32(at) !== 0x4c474d50) continue // solo las hojas; el resto es un índice
        const end = at + chunk - u32(at + 4)
        let p = at + 20
        const int = () => { let x = 0, b; do { b = u8[p++]; x = x * 128 + (b & 127) } while (b & 128); return x }
        while (p < end) { const n = int(), name = utf8.decode(u8.subarray(p, p += n)); files.set(name.toLowerCase(), { name, packed: int() === 1, at: int(), size: int() }) }
    }
    const raw = name => { const f = files.get(name.toLowerCase()); return f && u8.subarray(content + f.at, content + f.at + f.size) }
    const root = '::DataSpace/Storage/MSCompressed/', data = raw(`${root}Content`), control = raw(`${root}ControlData`)
    let part = () => { throw bad() }, step = 1, total = 0
    if (data && control) {
        const c = new DataView(control.buffer, control.byteOffset), unit = c.getUint32(8, true) === 2 ? 32768 : 1
        const table = raw(`${root}Transform/{7FC28940-9D31-11D0-9B27-00A0C91E9C7C}/InstanceData/ResetTable`)
        if (!(table?.length >= 40) || control.length < 20) throw bad()
        const t = new DataView(table.buffer, table.byteOffset)
        const count = t.getUint32(4, true), list = t.getUint32(12, true), compressed = t.getUint32(24, true), cache = new Map()
        total = t.getUint32(16, true)
        step = c.getUint32(12, true) * unit
        if (!step || step % 32768 || step > 1 << 25) throw bad()
        const windowBits = Math.log2(c.getUint32(16, true) * unit), per = step / 32768, at = i => i < count ? t.getUint32(list + i * 8, true) : compressed
        part = k => {
            if (!cache.has(k)) {
                const size = Math.min(step, total - k * step), frames = Array.from({ length: Math.ceil(size / 32768) }, (_, i) => [at(k * per + i), at(k * per + i + 1)])
                cache.set(k, lzx(data, frames, windowBits, size))
                if (cache.size > 64) cache.delete(cache.keys().next().value)
            }
            return cache.get(k)
        }
    }
    const read = name => {
        const f = files.get(name.toLowerCase())
        if (!f) return null
        if (!f.packed) return raw(name)
        if (f.at + f.size > total) throw bad()
        const out = new Uint8Array(f.size)
        for (let o = 0; o < f.size;) { const p = f.at + o, k = Math.floor(p / step), piece = part(k).subarray(p - k * step); if (!piece.length) throw bad(); out.set(piece.subarray(0, f.size - o), o); o += piece.length }
        return out
    }
    return { names: [...files.values()].map(f => f.name), read, size: name => files.get(name.toLowerCase()).size }
}

// ---- Libro ----

const PAGES = { 1: 1256, 2: 1251, 5: 1250, 8: 1253, 13: 1255, 14: 1250, 21: 1250, 24: 1250, 25: 1251, 26: 1250, 27: 1250, 30: 874, 31: 1254, 34: 1251, 35: 1251, 36: 1250, 37: 1257, 38: 1257, 39: 1257, 42: 1258 }
const charsetOf = lcid => ({ 4: [0x404, 0xc04, 0x1404].includes(lcid) ? 'big5' : 'gbk', 17: 'shift_jis', 18: 'euc-kr' })[lcid & 1023] ?? `windows-${PAGES[lcid & 1023] ?? 1252}`
const TYPES = { png: 'image/png', gif: 'image/gif', jpg: 'image/jpeg', jpeg: 'image/jpeg', jpe: 'image/jpeg', bmp: 'image/bmp', svg: 'image/svg+xml', webp: 'image/webp', ico: 'image/x-icon' }
// en la ayuda antigua casi todas las tablas son para colocar cosas: solo llevan borde si lo piden
const STYLE = BASE.replace('td,th{border:1px solid;padding:.3em .5em}', 'table[border]:not([border="0"]) :is(td,th){border:1px solid;padding:.3em .5em}')
const isPage = n => /\.x?html?$/i.test(n)

export const makeChmBook = (buf, fallback) => {
    const { names, read, size } = readChm(buf), key = new Map(names.map(n => [n.toLowerCase(), n]))
    // #SYSTEM: título (3) e idioma (4)
    let charset = 'windows-1252', title = '', lcid = 0
    const sys = read('/#SYSTEM')
    if (sys) {
        const v = new DataView(sys.buffer, sys.byteOffset, sys.byteLength), found = new Map()
        for (let p = 4; p + 4 <= sys.length;) { const n = v.getUint16(p + 2, true); found.set(v.getUint16(p, true), p + 4); found.set(`${v.getUint16(p, true)}n`, n); p += 4 + n }
        if (found.has(4)) { lcid = v.getUint32(found.get(4), true); charset = charsetOf(lcid) }
        if (found.has(3)) title = new TextDecoder(charset).decode(sys.subarray(found.get(3), found.get(3) + found.get('3n'))).replace(/\0[^]*$/, '').trim()
    }
    const decode = b => {
        if (b[0] === 0xff && b[1] === 0xfe) return new TextDecoder('utf-16le').decode(b)
        const said = /charset\s*=\s*["']?([\w-]+)/i.exec(new TextDecoder('latin1').decode(b.subarray(0, 3000)))?.[1]
        try { return new TextDecoder(said ?? 'utf-8', { fatal: !said }).decode(b) } catch { return new TextDecoder(charset).decode(b) }
    }
    const parse = b => new DOMParser().parseFromString(decode(b), 'text/html')
    /** Ruta completa de una referencia hecha desde `from`; null si es externa. */
    const resolve = (href, from = '/') => {
        const s = href.replace(/^(ms-its|mk:@msitstore|its):.*?::/i, '').replace(/\\/g, '/')
        if (/^[a-z][\w+.-]*:/i.test(s)) return null
        let [, path, hash] = /^([^#?]*)[^#]*(#.*)?$/s.exec(s)
        try { path = decodeURIComponent(path) } catch { /* un % suelto */ }
        const parts = []
        for (const x of (path.startsWith('/') ? path : path ? from.replace(/[^/]*$/, '') + path : from).split('/')) x === '..' ? parts.pop() : x && x !== '.' && parts.push(x)
        return { path: `/${parts.join('/')}`, hash: hash?.slice(1) ?? '' }
    }

    // ---- Índice (.hhc) y orden de las páginas ----
    const order = [], at = new Map()
    const add = n => { const k = n.toLowerCase(), real = key.get(k); if (!real || !isPage(real)) return -1; if (!at.has(k)) at.set(k, order.push(real) - 1); return at.get(k) }
    const hhc = names.filter(n => /\.hhc$/i.test(n)).map(n => [n, read(n)]).find(x => x[1]?.length)
    const walk = (ul, from) => {
        const list = []
        for (const el of ul?.children ?? []) {
            if (el.tagName === 'UL') { const sub = walk(el, from); list.length ? (list.at(-1).subitems = [...list.at(-1).subitems ?? [], ...sub]) : list.push(...sub); continue }
            const o = el.tagName === 'OBJECT' ? el : el.querySelector(':scope > object'), get = n => [...o?.querySelectorAll('param') ?? []].find(p => p.getAttribute('name')?.toLowerCase() === n)?.getAttribute('value') ?? ''
            const label = get('name'), to = get('local') && resolve(get('local'), from)
            if (to) add(to.path)
            const item = { label, href: to ? to.path + (to.hash ? `#${to.hash}` : '') : null }
            const subs = [...el.children].filter(x => x.tagName === 'UL').flatMap(x => walk(x, from))
            if (label) list.push({ ...item, ...subs.length && { subitems: subs } }); else list.push(...subs)
        }
        return list
    }
    const toc = hhc ? walk(parse(hhc[1]).querySelector('ul'), hhc[0]) : []
    for (const n of names) if (n.startsWith('/') && !/^\/[#$]/.test(n)) add(n)
    if (!order.length) throw new Error('El CHM no contiene páginas')

    const build = name => {
        const doc = parse(read(name)), styles = []
        for (const l of doc.querySelectorAll('link[rel~=stylesheet i],style')) {
            const to = l.tagName === 'LINK' && resolve(l.getAttribute('href') ?? '', name), css = to ? read(to.path) : null
            styles.push(l.tagName === 'STYLE' ? l.textContent : css ? decode(css) : '')
            l.remove()
        }
        clean(doc)
        for (const i of doc.querySelectorAll('img[src]')) {
            const to = resolve(i.getAttribute('src'), name), type = TYPES[to?.path.split('.').pop().toLowerCase()], data = type && read(to.path)
            data ? i.setAttribute('src', dataURL(type, data)) : i.remove()
        }
        doc.querySelectorAll('[background]').forEach(x => x.removeAttribute('background'))
        const css = styles.join('\n').replace(/<\//g, '').replace(/@import[^;]*;|url\([^)]*\)/gi, '')
        return `<!DOCTYPE html><html lang="${esc(doc.documentElement.lang)}"><head><meta charset="utf-8"><style>${STYLE}${css}</style></head><body>${doc.body.innerHTML}</body></html>`
    }
    const sections = order.map((name, i) => {
        let url
        return {
            id: i, size: Math.max(1, size(name)),
            load: () => url ??= URL.createObjectURL(new Blob([build(name)], { type: 'text/html' })),
            unload: () => { URL.revokeObjectURL(url); url = null },
            createDocument: () => new DOMParser().parseFromString(build(name), 'text/html'),
            resolveHref: href => { const to = resolve(href, name); return to ? to.path + (to.hash ? `#${to.hash}` : '') : href },
        }
    })
    const split = href => { const [path, hash = ''] = href.split('#'); return [at.get(path.toLowerCase()) ?? 0, hash] }
    const byId = (d, id) => id ? d.getElementById(id) ?? d.getElementsByName(id)[0] : null
    let language
    try { language = lcid ? { 10: 'es', 9: 'en', 12: 'fr', 7: 'de', 16: 'it', 22: 'pt', 25: 'ru', 17: 'ja', 4: 'zh' }[lcid & 1023] : undefined } catch { /* sin idioma */ }
    return {
        metadata: { title: title || fallback, language }, sections, toc, dir: 'ltr',
        resolveHref: href => { const [index, id] = split(href); return { index, anchor: d => byId(d, id) ?? 0 } },
        splitTOCHref: split,
        getTOCFragment: (d, id) => byId(d, id) ?? d.body,
        isExternal: href => /^(?!ms-its|mk:|its:)\w+:/i.test(href),
        getCover: () => null,
        destroy: () => sections.forEach(s => s.unload()),
    }
}
