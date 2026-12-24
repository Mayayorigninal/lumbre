// Convierte documentos sin formato de libro (TXT, MD, HTML, DOCX, ODT, RTF) a secciones legibles.
import { unzipSync, strFromU8 } from '../vendor/fflate.js'

export const esc = s => s.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c])
const parse = s => new DOMParser().parseFromString(s, 'text/html')
export const BASE = `body{line-height:1.5}img{max-width:100%;height:auto}table{border-collapse:collapse}td,th{border:1px solid;padding:.3em .5em}p{margin:0 0 .7em}pre{white-space:pre-wrap}`

export const decodeText = buf => {
    const b = new Uint8Array(buf)
    if (b[0] === 0xff && b[1] === 0xfe) return new TextDecoder('utf-16le').decode(b)
    if (b[0] === 0xfe && b[1] === 0xff) return new TextDecoder('utf-16be').decode(b)
    try { return new TextDecoder('utf-8', { fatal: true }).decode(b) } catch { /* no es UTF-8 */ }
    return new TextDecoder('windows-1252').decode(b)
}

export const clean = root => {
    root.querySelectorAll('script,iframe,object,embed,form,base,link,meta,noscript').forEach(x => x.remove())
    for (const el of root.querySelectorAll('*')) for (const { name, value } of [...el.attributes])
        if (/^on/i.test(name) || (/^(href|src|action)$/i.test(name) && /^\s*javascript:/i.test(value))) el.removeAttribute(name)
}

const LIMIT = 60000
/** Libro para foliate-js a partir de HTML: un capítulo por título, troceando los muy largos. */
export const makeHTMLBook = (html, metadata, { css = '' } = {}) => {
    const doc = parse(html)
    clean(doc)
    let root = doc.body
    // baja por contenedores únicos (<body><main><article>…)
    while (root.children.length === 1 && /^(DIV|MAIN|ARTICLE|SECTION)$/.test(root.firstElementChild.tagName)
        && root.textContent.trim() === root.firstElementChild.textContent.trim()) root = root.firstElementChild

    const toc = []
    doc.querySelectorAll('h1,h2,h3').forEach((el, i) => {
        el.id ||= `lumbre-${i}`
        const label = el.textContent.trim().replace(/\s+/g, ' ')
        if (!label) return
        const item = { label, href: `#${el.id}`, level: +el.tagName[1] }
        let list = toc
        while (list.length && list.at(-1).level < item.level) list = list.at(-1).subitems ??= []
        list.push(item)
    })
    const parts = []
    let cur = [], len = 0
    const flush = () => { if (cur.length) parts.push(cur); cur = []; len = 0 }
    for (const n of [...root.childNodes]) {
        const heading = n.nodeType === 1 && /^H[12]$/.test(n.tagName)
        const onlyHeadings = cur.every(x => x.nodeType !== 1 || /^H[1-6]$/.test(x.tagName))
        if ((heading && !onlyHeadings) || len > LIMIT) flush()
        cur.push(n)
        len += n.textContent.length
    }
    flush()
    if (!parts.length) parts.push([doc.createElement('p')])

    const styles = [...doc.querySelectorAll('style')].map(x => x.textContent).join('\n')
    const lang = esc(metadata.language ?? '')
    const ids = new Map()
    const sections = parts.map((nodes, i) => {
        const div = doc.createElement('div')
        div.append(...nodes)
        for (const el of div.querySelectorAll('[id]')) ids.set(el.id, i)
        const src = `<!DOCTYPE html><html lang="${lang}"><head><meta charset="utf-8"><style>${BASE}${css}${styles}</style></head><body>${div.innerHTML}</body></html>`
        let url
        return {
            id: i, size: src.length,
            load: () => url ??= URL.createObjectURL(new Blob([src], { type: 'text/html' })),
            unload: () => { URL.revokeObjectURL(url); url = null },
            createDocument: () => parse(src),
        }
    })
    const split = href => {
        const id = decodeURIComponent(href.replace(/^[^#]*#/, ''))
        return [ids.get(id) ?? 0, id]
    }
    return {
        metadata, sections, toc, dir: 'ltr',
        resolveHref: href => {
            const [index, id] = split(href)
            return { index, anchor: d => d.getElementById(id) ?? 0 }
        },
        splitTOCHref: split,
        getTOCFragment: (d, id) => d.getElementById(id),
        isExternal: href => /^\w+:/i.test(href),
        getCover: () => null,
        destroy: () => sections.forEach(s => s.unload()),
    }
}

const CHAPTER = /^\s*((cap[ií]tulo|chapter|parte|part|libro|book|pr[oó]logo|ep[ií]logo|introducci[oó]n|prologue|epilogue)\b.{0,70}|[IVXLC]{1,7}\.?|\d{1,3}\.)\s*$/i
export const txtToHTML = text => {
    const lines = text.replace(/\r\n?/g, '\n').split('\n')
    const blank = lines.filter(l => !l.trim()).length
    // con líneas en blanco, estas separan párrafos; sin ellas, cada línea es uno
    const paras = blank > lines.length / 25 && lines.length > 3
        ? lines.join('\n').split(/\n\s*\n+/) : lines
    return paras.filter(p => p.trim()).map(p => CHAPTER.test(p)
        ? `<h2>${esc(p.trim())}</h2>`
        : `<p>${esc(p.trim()).replace(/\n\s*[-–—]\s/g, m => `<br>${m.trim()} `).replace(/\n/g, ' ')}</p>`).join('\n')
}

export const mdToHTML = async text => {
    const { marked } = await import('../vendor/marked.esm.js')
    return marked.parse(text.replace(/^---\n[\s\S]*?\n---\n/, ''))
}

const xml = u8 => new DOMParser().parseFromString(strFromU8(u8), 'application/xml')
const tagText = (doc, name) => [...doc.getElementsByTagName('*')].find(x => x.localName === name)?.textContent?.trim() || undefined

const loadScript = src => new Promise((ok, ko) => {
    const s = Object.assign(document.createElement('script'), { src, onload: ok, onerror: () => ko(new Error(`No se pudo cargar ${src}`)) })
    document.head.append(s)
})
export const loadGlobal = async (name, url) => {
    if (!globalThis[name]) await loadScript(new URL(url, import.meta.url).href)
    return globalThis[name]
}

export const docxToHTML = async buf => {
    const mammoth = await loadGlobal('mammoth', '../vendor/mammoth.browser.min.js')
    const { value } = await mammoth.convertToHtml({ arrayBuffer: buf }, { styleMap: ["p[style-name='Title'] => h1:fresh", "p[style-name='Título'] => h1:fresh"] })
    const core = unzipSync(new Uint8Array(buf), { filter: f => f.name === 'docProps/core.xml' })['docProps/core.xml']
    const d = core && xml(core)
    return { html: value, meta: d ? { title: tagText(d, 'title'), author: tagText(d, 'creator'), language: tagText(d, 'language') } : {} }
}

const b64 = u8 => { let s = ''; for (let i = 0; i < u8.length; i += 8192) s += String.fromCharCode(...u8.subarray(i, i + 8192)); return btoa(s) }
export const dataURL = (type, u8) => `data:${type};base64,${b64(u8)}`
const mimeOf = n => ({ png: 'image/png', gif: 'image/gif', svg: 'image/svg+xml', webp: 'image/webp' })[n.split('.').pop().toLowerCase()] ?? 'image/jpeg'

export const odtToHTML = buf => {
    const zip = unzipSync(new Uint8Array(buf))
    const doc = xml(zip['content.xml'])
    const styles = new Map()
    for (const s of doc.getElementsByTagName('*')) if (s.localName === 'style' && s.getAttribute('style:name')) {
        const t = [...s.children].find(x => x.localName === 'text-properties')
        styles.set(s.getAttribute('style:name'), {
            b: t?.getAttribute('fo:font-weight') === 'bold', i: t?.getAttribute('fo:font-style') === 'italic',
            parent: s.getAttribute('style:parent-style-name'),
        })
    }
    const kids = n => [...n.childNodes].map(walk).join('')
    const walk = n => {
        if (n.nodeType === 3) return esc(n.data)
        if (n.nodeType !== 1) return ''
        const st = styles.get(n.getAttribute('text:style-name'))
        switch (n.localName) {
            case 'h': { const l = Math.min(6, +n.getAttribute('text:outline-level') || 1); return `<h${l}>${kids(n)}</h${l}>` }
            case 'p': {
                const name = n.getAttribute('text:style-name'), title = name === 'Title' || st?.parent === 'Title'
                let s = kids(n)
                if (st?.b) s = `<b>${s}</b>`
                if (st?.i) s = `<i>${s}</i>`
                return title ? `<h1>${s}</h1>` : `<p>${s}</p>`
            }
            case 'span': { let s = kids(n); if (st?.b) s = `<b>${s}</b>`; if (st?.i) s = `<i>${s}</i>`; return s }
            case 'a': return `<a href="${esc(n.getAttribute('xlink:href') ?? '')}">${kids(n)}</a>`
            case 'list': return `<ul>${kids(n)}</ul>`
            case 'list-item': return `<li>${kids(n)}</li>`
            case 'table': return `<table>${kids(n)}</table>`
            case 'table-row': return `<tr>${kids(n)}</tr>`
            case 'table-cell': return `<td>${kids(n)}</td>`
            case 'line-break': return '<br>'
            case 'tab': return ' '
            case 's': return ' '.repeat(+n.getAttribute('text:c') || 1)
            case 'image': {
                const name = n.getAttribute('xlink:href'), data = zip[name]
                return data ? `<img src="data:${mimeOf(name)};base64,${b64(data)}">` : ''
            }
            case 'note': return `<small> (${[...n.children].filter(x => x.localName === 'note-body').map(x => esc(x.textContent.trim())).join('')})</small>`
            case 'tracked-changes': case 'sequence-decls': case 'annotation': case 'forms': return ''
            default: return kids(n)
        }
    }
    const body = [...doc.getElementsByTagName('*')].find(x => x.localName === 'text' && x.prefix === 'office')
    const m = zip['meta.xml'] && xml(zip['meta.xml'])
    return { html: body ? kids(body) : '', meta: m ? { title: tagText(m, 'title'), author: tagText(m, 'initial-creator') ?? tagText(m, 'creator'), language: tagText(m, 'language') } : {} }
}

const SKIP = new Set('fonttbl colortbl stylesheet listtable listoverridetable rsidtbl generator themedata colorschememapping datastore latentstyles header headerl headerr headerf footer footerl footerr footerf xmlnstbl fldinst pgptbl nonshppict object filetbl revtbl'.split(' '))
export const rtfToHTML = buf => {
    const src = new TextDecoder('latin1').decode(buf)
    let cp = +(/\\ansicpg(\d+)/.exec(src)?.[1] ?? 1252)
    let dec
    try { dec = new TextDecoder(cp === 10000 ? 'macintosh' : `windows-${cp}`) } catch { dec = new TextDecoder('windows-1252') }
    const meta = {}, out = []
    let st = { b: 0, i: 0, uc: 1, level: 0 }, para = '', bytes = [], ignore = 0
    const stack = []
    const flushBytes = () => {
        if (!bytes.length) return
        const s = dec.decode(new Uint8Array(bytes))
        bytes = []
        text(s)
    }
    const text = s => {
        if (st.skip) return
        if (st.info) { st.sink.v += s; return }
        if (st.pict) { st.pict.hex += s; return }
        let t = esc(s)
        if (st.b) t = `<b>${t}</b>`
        if (st.i) t = `<i>${t}</i>`
        para += t
    }
    const endPara = () => {
        const p = para.replaceAll('</b><b>', '').replaceAll('</i><i>', '')
        const l = st.level
        if (p.trim()) out.push(l ? `<h${l}>${p.replace(/<\/?b>/g, '')}</h${l}>` : `<p>${p}</p>`)
        para = ''
    }
    const re = /\\([a-z]+)(-?\d+)? ?|\\'([0-9a-f]{2})|\\([^a-z])|([{}])|([^\\{}\r\n]+)|[\r\n]+/gi
    for (let m; (m = re.exec(src));) {
        const [, word, num, hex, sym, brace, plain] = m
        if (hex) { if (ignore) ignore--; else bytes.push(parseInt(hex, 16)); continue }
        flushBytes()
        if (brace === '{') { stack.push(st); st = { ...st, first: true } }
        else if (brace === '}') {
            if (st.info && st.root) meta[st.info] = st.sink.v.trim()
            if (st.pict && st.root) {
                const { type, hex } = st.pict
                const data = new Uint8Array((hex.replace(/[^0-9a-f]/gi, '').match(/../g) ?? []).map(x => parseInt(x, 16)))
                if (type) para += `<img src="data:${type};base64,${b64(data)}">`
            }
            st = stack.pop() ?? st
            ignore = 0
        }
        else if (plain) {
            let s = plain
            if (ignore) { const n = Math.min(ignore, s.length); s = s.slice(n); ignore -= n }
            text(s)
            st.first = false
        }
        else if (sym) {
            if (sym === '*') { st.star = true; continue }
            if (sym === '~') text('\u00a0')
            else if (sym === '_') text('-')
            else if ('\\{}'.includes(sym)) text(sym)
            else if (sym === '\n' || sym === '\r') endPara()
        }
        else if (word) {
            const n = num == null ? null : +num
            if (st.first || st.star) {
                if (SKIP.has(word)) st.skip = true
                else if (['title', 'author'].includes(word) && !st.skip) Object.assign(st, { info: word, sink: { v: '' }, root: true })
                else if (word === 'info') st.isInfo = true
                else if (st.isInfo) st.skip = true
                else if (word === 'pict') Object.assign(st, { pict: { hex: '' }, root: true })
                else if (st.star && word !== 'shppict') st.skip = true
                st.first = st.star = false
                if (st.info || st.pict) continue
            }
            if (st.pict) { if (word === 'pngblip') st.pict.type = 'image/png'; if (word === 'jpegblip') st.pict.type = 'image/jpeg'; if (word === 'bin') re.lastIndex += n; continue }
            switch (word) {
                case 'par': case 'sect': case 'page': if (!st.skip && !st.isInfo) endPara(); break
                case 'line': if (!st.skip) para += '<br>'; break
                case 'tab': case 'cell': text(' '); break
                case 'row': if (!st.skip) endPara(); break
                case 'pard': st.level = 0; break
                case 'plain': st.b = st.i = 0; break
                case 'b': st.b = n !== 0; break
                case 'i': st.i = n !== 0; break
                case 'outlinelevel': st.level = Math.min(6, n + 1); break
                case 'uc': st.uc = n; break
                case 'u': text(String.fromCharCode(n < 0 ? n + 65536 : n)); ignore = st.uc; break
                case 'emdash': text('—'); break
                case 'endash': text('–'); break
                case 'lquote': text('‘'); break
                case 'rquote': text('’'); break
                case 'ldblquote': text('“'); break
                case 'rdblquote': text('”'); break
                case 'bullet': text('•'); break
            }
        }
    }
    flushBytes()
    endPara()
    return { html: out.join('\n'), meta }
}
