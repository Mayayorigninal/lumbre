// Documentos DOC (Word 97 a 2003) a HTML. Es un archivo OLE2 («disquete» con varios flujos) con el formato descrito en [MS-DOC].
// Recoge texto, títulos, negrita, cursiva, listas, tablas, enlaces, notas e imágenes PNG y JPEG en línea. No lee objetos flotantes.
import { esc, dataURL } from './convert.js'

/** Flujos de un archivo OLE2: { nombre: Uint8Array }. */
export const readOle = buf => {
    const v = new DataView(buf), u8 = new Uint8Array(buf), u32 = o => v.getUint32(o, true)
    const size = 1 << v.getUint16(30, true), mini = 1 << v.getUint16(32, true), END = 0xfffffffa
    const at = s => (s + 1) * size
    const limit = Math.ceil(buf.byteLength / size) // ninguna cadena puede ser más larga: evita bucles en archivos dañados
    const fatSectors = []
    for (let i = 0; i < 109; i++) { const s = u32(76 + i * 4); if (s < END) fatSectors.push(s) }
    for (let s = u32(68), n = 0; s < END && n < limit; n++) {
        for (let i = 0; i < size / 4 - 1; i++) { const x = u32(at(s) + i * 4); if (x < END) fatSectors.push(x) }
        s = u32(at(s) + size - 4)
    }
    const next = s => { const f = fatSectors[Math.floor(s / (size / 4))]; return f === undefined ? 0xffffffff : u32(at(f) + s % (size / 4) * 4) }
    const chain = start => {
        const parts = []
        for (let s = start, n = 0; s < END; s = next(s)) { if (n++ > limit || at(s) > buf.byteLength) throw new Error('El documento está dañado'); parts.push(u8.subarray(at(s), at(s) + size)) }
        const out = new Uint8Array(parts.length * size)
        parts.forEach((p, i) => out.set(p, i * size))
        return out
    }
    const dir = chain(u32(48)), d = new DataView(dir.buffer), name = o => new TextDecoder('utf-16le').decode(dir.subarray(o, o + Math.max(0, d.getUint16(o + 64, true) - 2)))
    const miniFat = new DataView(chain(u32(60)).buffer), root = chain(d.getUint32(116, true)), cutoff = u32(56)
    const out = {}
    for (let o = 128; o + 128 <= dir.length; o += 128) {
        if (dir[o + 66] !== 2) continue
        const start = d.getUint32(o + 116, true), length = d.getUint32(o + 120, true)
        if (length >= cutoff) out[name(o)] ??= chain(start).slice(0, length)
        else {
            const s8 = new Uint8Array(Math.ceil(length / mini) * mini)
            for (let s = start, i = 0; s < END && i < s8.length; s = miniFat.getUint32(s * 4, true), i += mini) s8.set(root.subarray(s * mini, (s + 1) * mini), i)
            out[name(o)] ??= s8.slice(0, length)
        }
    }
    return out
}

const view = u => new DataView(u.buffer, u.byteOffset, u.byteLength)
const utf16 = new TextDecoder('utf-16le'), ansi = new TextDecoder('windows-1252')

/** Recorre una lista de propiedades («sprm»): f(código, posición del valor). */
const sprms = (d, from, to, f) => {
    for (let i = from; i + 2 < to;) {
        const op = d.getUint16(i, true), at = i + 2
        f(op, at)
        const kind = op >> 13
        i = at + (kind === 6 ? op === 0xd608 ? d.getUint16(at, true) + 1 : d.getUint8(at) + 1 : [1, 1, 2, 4, 2, 2, 0, 3][kind])
    }
}
const toggled = (v, base) => v === 0x80 ? base : v === 0x81 ? !base : !!v
const charProps = (d, from, to, p, base) => sprms(d, from, to, (op, at) => {
    const v = d.getUint8(at)
    if (op === 0x0835) p.b = toggled(v, base.b)
    else if (op === 0x0836) p.i = toggled(v, base.i)
    else if (op === 0x0837) p.s = toggled(v, base.s)
    else if (op === 0x2a3e) p.u = v > 0
    else if (op === 0x2a48) p.pos = v
    else if (op === 0x083c || op === 0x0800) p.hidden = !!v // oculto, o borrado con control de cambios
    else if (op === 0x6a03) p.pic = d.getUint32(at, true)
    else if (op === 0x0855) p.special = !!v
    else if (op === 0x4a30) p.style = d.getUint16(at, true)
})

const summary = u8 => {
    const out = {}
    if (!u8 || u8.length < 48) return out
    const d = view(u8), base = d.getUint32(44, true), n = d.getUint32(base + 4, true), props = new Map()
    for (let i = 0; i < Math.min(n, 60); i++) props.set(d.getUint32(base + 8 + i * 8, true), base + d.getUint32(base + 12 + i * 8, true))
    const cp = props.has(1) ? d.getUint16(props.get(1) + 4, true) : 1252
    let dec = ansi
    try { dec = new TextDecoder(cp === 65001 ? 'utf-8' : `windows-${cp}`) } catch { /* página de códigos poco común */ }
    for (const [id, key] of [[2, 'title'], [4, 'author']]) {
        const at = props.get(id)
        if (at === undefined) continue
        const type = d.getUint32(at, true), len = d.getUint32(at + 4, true)
        const s = type === 30 ? dec.decode(u8.subarray(at + 8, at + 8 + len)) : type === 31 ? utf16.decode(u8.subarray(at + 8, at + 8 + len * 2)) : ''
        out[key] = s.replace(/\0[^]*$/, '').trim() || undefined
    }
    return out
}

export const docToHTML = buf => {
    const ole = readOle(buf), w = ole.WordDocument
    if (!w) throw new Error('No es un documento de Word')
    const d = view(w), flags = d.getUint16(10, true)
    if (flags & 0x100) throw new Error('El documento está protegido con contraseña')
    if (d.getUint16(2, true) < 0xc1) throw new Error('Es de una versión de Word anterior a la 97. Ábrelo con LibreOffice y guárdalo como DOCX')
    const t = ole[flags & 0x200 ? '1Table' : '0Table'], td = view(t)
    const table = i => ({ at: d.getUint32(154 + i * 8, true), size: d.getUint32(158 + i * 8, true) })
    let [ccpText, ccpNotes, ccpHead, ccpMacro, ccpAnn] = [0, 1, 2, 3, 4].map(i => d.getUint32(76 + i * 4, true))

    // ---- Texto: va en trozos que pueden estar desordenados en el archivo ----
    const pieces = []
    for (let { at, size } = table(33), end = at + size; at < end;) {
        if (t[at] === 1) { at += 3 + td.getUint16(at + 1, true); continue }
        if (t[at] !== 2) break
        const n = (td.getUint32(at + 1, true) - 4) / 12
        at += 5
        for (let i = 0; i < n; i++) {
            const fc = td.getUint32(at + (n + 1) * 4 + i * 8 + 2, true), narrow = !!(fc & 0x40000000)
            pieces.push({ cp: td.getUint32(at + i * 4, true), end: td.getUint32(at + i * 4 + 4, true), fc: narrow ? (fc & 0x3fffffff) >> 1 : fc, step: narrow ? 1 : 2 })
        }
        break
    }
    const text = pieces.map(p => (p.step === 1 ? ansi : utf16).decode(w.subarray(p.fc, p.fc + (p.end - p.cp) * p.step))).join('')
    ccpText = Math.min(ccpText, text.length) // en un archivo dañado puede ser cualquier número
    let piece = 0
    const fcOf = cp => { while (piece && pieces[piece].cp > cp) piece--; while (piece < pieces.length - 1 && pieces[piece].end <= cp) piece++; const p = pieces[piece]; return p.fc + (cp - p.cp) * p.step }

    // ---- Estilos ----
    const styles = []
    {
        const { at, size } = table(1), info = td.getUint16(at, true), count = td.getUint16(at + 2, true), base = td.getUint16(at + 4, true)
        for (let i = 0, o = at + 2 + info; i < count && o + 2 <= at + size; i++) {
            const len = td.getUint16(o, true), s = { sti: 0, base: 0xfff, own: {} }
            styles.push(s)
            if (len) {
                const x = o + 2, kind = td.getUint16(x + 2, true)
                s.sti = td.getUint16(x, true) & 0xfff
                s.base = kind >> 4
                let u = x + base
                u += 2 + td.getUint16(u, true) * 2 + 2 // el nombre
                if ((kind & 15) === 1) u += (n => 2 + n + n % 2)(td.getUint16(u, true)) // propiedades de párrafo
                if ((kind & 15) <= 2 && u + 2 <= x + len) charProps(td, u + 2, Math.min(x + len, u + 2 + td.getUint16(u, true)), s.own, {})
            }
            o += 2 + len
        }
    }
    const styleOf = (i, depth = 0) => { const s = styles[i]; return !s || depth > 10 ? {} : { ...styleOf(s.base, depth + 1), ...s.own } }

    // ---- Formato: tablas de posiciones del archivo → propiedades, en páginas de 512 bytes ----
    const runs = (index, read) => {
        const { at, size } = table(index), n = (size - 4) / 8, out = []
        for (let i = 0; i < n; i++) {
            const page = (td.getUint32(at + (n + 1) * 4 + i * 4, true) & 0x3fffff) * 512
            for (let j = 0, k = w[page + 511]; j < k; j++) out.push({ from: d.getUint32(page + j * 4, true), to: d.getUint32(page + j * 4 + 4, true), ...read(page, (k + 1) * 4 + page, j) })
        }
        return out.sort((a, b) => a.from - b.from)
    }
    const chars = runs(12, (page, rg, j) => { const o = page + w[rg + j] * 2; return w[rg + j] ? { a: o + 1, b: o + 1 + w[o] } : { a: 0, b: 0 } })
    const paras = runs(13, (page, rg, j) => {
        const o = page + w[rg + j * 13] * 2, long = !w[o], a = o + (long ? 2 : 1), b = a + (long ? w[o + 1] * 2 : w[o] * 2 - 1), p = { style: d.getUint16(a, true) }
        sprms(d, a + 2, b, (op, at) => {
            const v = d.getUint8(at)
            if (op === 0x2403 || op === 0x2461) p.align = v; else if (op === 0x2416) p.cell = !!v; else if (op === 0x2417) p.row = !!v
            else if (op === 0x2640) p.outline = v; else if (op === 0x460b) p.list = d.getUint16(at, true); else if (op === 0x260a) p.level = v
        })
        return { p }
    })
    const finder = list => { let i = 0; return fc => { if (!list[i] || list[i].from > fc) i = 0; while (i < list.length && list[i].to <= fc) i++; return list[i]?.from <= fc ? list[i] : null } }
    const charAt = finder(chars), paraAt = finder(paras)

    // ---- Listas: solo si llevan número o viñeta ----
    const lists = new Map(), order = []
    {
        const { at, size } = table(73), { at: lfo, size: lfoSize } = table(74)
        if (size) {
            const n = td.getUint16(at, true), defs = []
            for (let i = 0; i < n; i++) defs.push([td.getInt32(at + 2 + i * 28, true), t[at + 2 + i * 28 + 26] & 1 ? 1 : 9])
            let o = at + 2 + n * 28
            for (const [id, levels] of defs) lists.set(id, Array.from({ length: levels }, () => {
                const l = { start: td.getUint32(o, true), bullet: [23, 255].includes(t[o + 4]) }
                o += 28 + t[o + 24] + t[o + 25]
                o += 2 + td.getUint16(o, true) * 2
                return l
            }))
        }
        if (lfoSize) for (let i = 0, n = td.getUint32(lfo, true); i < n; i++) order.push(td.getInt32(lfo + 4 + i * 16, true))
    }
    const counters = new Map()
    const itemOf = p => {
        const id = order[p.list - 1], level = p.level ?? 0, l = lists.get(id)?.[level]
        if (!l || l.bullet) return '<li>'
        const c = counters.get(id) ?? counters.set(id, []).get(id)
        c.length = Math.min(c.length, level + 1)
        c[level] = (c[level] ?? l.start - 1) + 1
        return `<li class="n" value="${c[level]}">`
    }

    // ---- Notas al pie y al final ----
    const notes = new Map()
    const addNotes = (refs, texts, base) => {
        const r = table(refs), x = table(texts), n = Math.max(0, (r.size - 4) / 6)
        for (let i = 0; i < n; i++) notes.set(td.getUint32(r.at + i * 4, true), text.slice(base + td.getUint32(x.at + i * 4, true), base + td.getUint32(x.at + i * 4 + 4, true)).replace(/[\x00-\x1f]+/g, ' ').trim())
    }
    addNotes(2, 3, ccpText)
    addNotes(46, 47, ccpText + ccpNotes + ccpHead + ccpMacro + ccpAnn)

    const picture = at => {
        const data = ole.Data
        if (!data || at + 68 > data.length) return ''
        const p = view(data), end = Math.min(data.length, at + p.getUint32(at, true))
        let o = at + p.getUint16(at + 4, true)
        if (p.getUint16(at + 6, true) === 0x66) o += 1 + data[o] // nombre del archivo original
        for (o += 8 + p.getUint32(o + 4, true); o + 8 < end;) {
            const inst = p.getUint16(o, true) >> 4, type = p.getUint16(o + 2, true), len = p.getUint32(o + 4, true)
            if (type === 0xf007) { o += 8 + 36 + data[o + 8 + 33]; continue } // la imagen va dentro
            const mime = { 0xf01d: 'image/jpeg', 0xf02a: 'image/jpeg', 0xf01e: 'image/png' }[type]
            if (mime) return `<img src="${dataURL(mime, data.subarray(o + 8 + ([0x46b, 0x6e3, 0x6e1, 0x6e5].includes(inst) ? 33 : 17), o + 8 + len))}">`
            o += 8 + len
        }
        return ''
    }

    // ---- Montaje ----
    const out = [], fields = []
    let para = '', run = '', last = '', cell = '', row = '', rows = '', inList = false
    const tags = p => [p.b && 'b', p.i && 'i', p.u && 'u', p.s && 's', p.pos === 1 && 'sup', p.pos === 2 && 'sub'].filter(Boolean)
    const flush = () => { if (run) { const g = last ? last.split(',') : []; para += g.map(x => `<${x}>`).join('') + run + g.reverse().map(x => `</${x}>`).join('') } run = '' }
    const endTable = () => { if (rows) out.push(`<table>${rows}</table>`); rows = row = cell = '' }
    const endPara = p => {
        flush()
        const s = para
        para = ''
        const sti = styles[p.style]?.sti ?? 0, h = sti >= 1 && sti <= 9 ? Math.min(6, sti) : sti === 62 ? 1 : p.outline < 6 ? p.outline + 1 : 0
        const align = p.align === 1 ? ' style="text-align:center"' : p.align === 2 ? ' style="text-align:right"' : ''
        const item = p.list > 0 && p.list !== 2047 && !h
        const html = !s.trim() ? '' : h ? `<h${h}>${s.replace(/<\/?b>/g, '')}</h${h}>` : item ? `${itemOf(p)}${s}</li>` : `<p${align}>${s}</p>`
        if (p.cell) { if (inList) { out.push('</ul>'); inList = false } cell += html; return }
        endTable()
        if (item !== inList && (html || !item)) { out.push(item ? '<ul>' : '</ul>'); inList = item }
        if (html) out.push(html)
    }
    const instr = () => fields.some(f => !f.shown)
    for (let cp = 0, c = null, p = {}; cp < ccpText; cp++) {
        const ch = text[cp], fc = fcOf(cp)
        if (!c || fc < c.from || fc >= c.to) {
            c = charAt(fc) ?? { from: fc, to: fc + 1, a: 0, b: 0 }
            const base = styleOf(paraAt(fc)?.p.style), own = {}
            if (c.a) charProps(d, c.a, c.b, own, base)
            p = { ...base, ...own.style ? styleOf(own.style) : {}, ...own }
        }
        if (ch === '\x13') { flush(); fields.push({ code: '', shown: false }); continue }
        if (ch === '\x14') { flush(); const f = fields.at(-1); if (f) { f.shown = true; f.url = /^\s*HYPERLINK\s+"([^"]+)"/i.exec(f.code)?.[1]; if (/^(https?|mailto):/i.test(f.url ?? '')) para += `<a href="${esc(f.url)}">`; else f.url = null } continue }
        if (ch === '\x15') { flush(); if (fields.pop()?.url) para += '</a>'; continue }
        if (instr()) { fields.at(-1).code += ch; continue }
        if (ch === '\r' || ch === '\x07' || ch === '\x0c') {
            const q = paraAt(fc)?.p ?? {}
            if (ch === '\x07' && q.row) { flush(); para = ''; rows += `<tr>${row}</tr>`; row = cell = ''; continue }
            endPara(ch === '\x07' ? { ...q, cell: true } : q)
            if (ch === '\x07') { row += `<td>${cell}</td>`; cell = '' }
            continue
        }
        if (p.hidden) continue
        const g = tags(p).join()
        if (g !== last) { flush(); last = g }
        if (ch >= ' ') run += esc(ch)
        else if (ch === '\x01') { if (p.special && p.pic !== undefined) run += picture(p.pic) }
        else if (ch === '\x02') { if (notes.has(cp)) { flush(); para += `<small> (${esc(notes.get(cp))})</small>` } }
        else if (ch === '\x0b') run += '<br>'
        else if (ch === '\t') run += ' '
        else if (ch === '\x1e') run += '‑'
    }
    endPara({})
    endTable()
    if (inList) out.push('</ul>')
    return { html: `<style>li.n{list-style-type:decimal}</style>${out.join('\n')}`, meta: summary(ole['\x05SummaryInformation']) }
}
