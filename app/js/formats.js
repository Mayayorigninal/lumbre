// Detecta el formato y devuelve un «libro» que entiende foliate-js.
import { makeBook } from '../vendor/foliate-js/view.js'
import { makeComicBook } from '../vendor/foliate-js/comic-book.js'
import { makeHTMLBook, decodeText, txtToHTML, mdToHTML, docxToHTML, odtToHTML, rtfToHTML, loadGlobal } from './convert.js'

const ALIAS = { htm: 'html', xhtml: 'html', markdown: 'md', djv: 'djvu', azw: 'azw3', prc: 'mobi', kf8: 'azw3', text: 'txt', cb7: 'cb7' }
export const FORMATS = ['epub', 'pdf', 'mobi', 'azw3', 'fb2', 'fbz', 'djvu', 'cbz', 'cbr', 'cb7', 'cbt', 'docx', 'doc', 'odt', 'rtf', 'chm', 'txt', 'md', 'html']
/** Extensiones para el selector de archivos. */
export const ACCEPT = [...FORMATS, ...Object.keys(ALIAS)].map(x => `.${x}`).join(',')
export const isPaged = f => ['pdf', 'djvu', 'cbz', 'cbr', 'cb7', 'cbt'].includes(f)
export const isComic = f => /^cb/.test(f)

const zipEntries = async file => {
    const { configure, ZipReader, BlobReader, BlobWriter } = await import('../vendor/foliate-js/vendor/zip.js')
    configure({ useWebWorkers: false })
    const list = await new ZipReader(new BlobReader(file)).getEntries()
    return list.map(e => ({ filename: e.filename, size: e.uncompressedSize, blob: type => e.getData(new BlobWriter(type)) }))
}

export const detect = async file => {
    let ext = /\.fb2\.zip$/i.test(file.name) ? 'fbz' : (/\.([a-z0-9]+)$/i.exec(file.name)?.[1] ?? '').toLowerCase()
    ext = ALIAS[ext] ?? ext
    const b = new Uint8Array(await file.slice(0, 80).arrayBuffer())
    const s = String.fromCharCode(...b)
    // la firma del archivo manda sobre la extensión
    if (s.startsWith('%PDF-')) return 'pdf'
    if (s.startsWith('AT&TFORM')) return 'djvu'
    if (s.startsWith('Rar!')) return 'cbr'
    if (s.startsWith('7z\xbc\xaf')) return 'cb7'
    if (s.startsWith('{\\rtf')) return 'rtf'
    if (s.startsWith('ITSF')) return 'chm'
    if (s.startsWith('\xd0\xcf\x11\xe0')) return ['doc', 'dot'].includes(ext) || !['xls', 'ppt', 'msi', 'msg'].includes(ext) && 'WordDocument' in (await import('./doc.js')).readOle(await file.arrayBuffer()) ? 'doc' : null
    if (/^(BOOKMOBI|TEXtREAd)/.test(s.slice(60))) return ext === 'azw3' ? 'azw3' : 'mobi'
    if (s.startsWith('PK\x03\x04')) {
        if (['epub', 'docx', 'odt', 'cbz', 'fbz'].includes(ext)) return ext
        const names = (await zipEntries(file)).map(x => x.filename)
        if (names.includes('META-INF/container.xml')) return 'epub'
        if (names.includes('word/document.xml')) return 'docx'
        if (names.includes('content.xml')) return 'odt'
        if (names.some(n => /\.fb2$/i.test(n))) return 'fbz'
        if (names.some(n => /\.(jpe?g|png|webp|gif|avif)$/i.test(n))) return 'cbz'
        return null
    }
    if (['fb2', 'txt', 'md', 'html', 'cbt'].includes(ext)) return ext
    if (/<FictionBook/i.test(await file.slice(0, 2000).text())) return 'fb2'
    return null
}

const comic = (list, file) => {
    // foliate-js solo reconoce extensiones en minúscula
    const map = new Map(list.filter(e => e.filename && !/(^|\/)(__MACOSX|\.)/.test(e.filename))
        .map(e => [e.filename.replace(/\.\w+$/, x => x.toLowerCase()), e]))
    const book = makeComicBook({
        entries: [...map.keys()].map(filename => ({ filename })),
        loadBlob: name => map.get(name).blob(),
        getSize: name => map.get(name).size ?? 1,
    }, file)
    book.sections.forEach(s => { s.getThumb = () => map.get(s.id).blob() })
    book.toc = book.sections.map((s, i) => ({ label: `Página ${i + 1}`, href: s.id }))
    return book
}

const openArchive = async file => {
    const { Archive } = await import('../vendor/libarchive/libarchive.js')
    Archive.init({ workerUrl: new URL('../vendor/libarchive/worker-bundle.js', import.meta.url).href })
    const archive = await Archive.open(file)
    if (await archive.hasEncryptedData()) throw new Error('El archivo está protegido con contraseña')
    const flat = []
    const walk = (o, path) => { for (const [k, v] of Object.entries(o)) v instanceof File ? flat.push({ filename: path + k, size: v.size, blob: async () => v }) : v && walk(v, `${path}${k}/`) }
    // se extrae todo de una vez: en RAR y 7z sólidos ir página a página es muy lento
    walk(await archive.extractFiles(), '')
    return comic(flat, file)
}

const openDjvu = async file => {
    const DjVu = await loadGlobal('DjVu', '../vendor/djvu.js')
    const worker = new DjVu.Worker()
    await worker.createDocument(await file.arrayBuffer())
    const [sizes, contents] = await worker.run(worker.doc.getPagesSizes(), worker.doc.getContents())
    const cache = new Map()
    const png = i => worker.doc.getPage(i + 1).createPngObjectUrl().run()
    const page = async i => {
        const [{ url }, zones] = [await png(i), await worker.doc.getPage(i + 1).getNormalizedTextZones().run().catch(() => null)]
        const { width, height } = sizes[i]
        const doc = document.implementation.createHTMLDocument('')
        doc.head.innerHTML = `<meta charset="utf-8"><meta name="viewport" content="width=${width}, height=${height}"><style>html,body{margin:0}img{position:absolute;width:${width}px;height:${height}px;user-select:none}span{position:absolute;color:transparent;white-space:pre;line-height:1;transform-origin:0 0}::selection{background:#3b82f666}</style>`
        doc.body.append(Object.assign(doc.createElement('img'), { src: url }))
        for (const z of zones ?? []) {
            const s = doc.createElement('span')
            s.textContent = `${z.text.trim()} `
            s.dataset.w = z.width
            s.style.cssText = `left:${z.x}px;top:${z.y}px;font-size:${z.height}px`
            doc.body.append(s)
        }
        const src = URL.createObjectURL(new Blob([`<!DOCTYPE html>${doc.documentElement.outerHTML}`], { type: 'text/html' }))
        return [src, url]
    }
    const drop = i => { cache.get(i)?.then(a => a.forEach(u => URL.revokeObjectURL(u))); cache.delete(i) }
    const toc = list => list?.map(x => ({ label: x.description, href: x.url, subitems: toc(x.children) }))
    const pages = new Map()
    const links = async list => { for (const x of list ?? []) { pages.set(x.url, (await worker.doc.getPageNumberByUrl(x.url).run()) ?? 1); await links(x.children) } }
    await links(contents)
    return {
        metadata: {}, toc: toc(contents) ?? [], rendition: { layout: 'pre-paginated' },
        sections: sizes.map((_, i) => ({
            id: i, size: 1000,
            load: async () => {
                if (!cache.has(i)) cache.set(i, page(i))
                // conserva pocas páginas: cada una puede ocupar varios MB
                for (const k of [...cache.keys()].slice(0, -8)) if (Math.abs(k - i) > 3) drop(k)
                return (await cache.get(i))[0]
            },
            // reducida: varias páginas enteras a la vez llenarían la memoria de un móvil
            getThumb: async () => {
                const { url } = await png(i), img = await createImageBitmap(await (await fetch(url)).blob(), { resizeWidth: 260, resizeQuality: 'medium' }); URL.revokeObjectURL(url)
                const c = Object.assign(document.createElement('canvas'), { width: img.width, height: img.height }); c.getContext('2d').drawImage(img, 0, 0); img.close()
                return new Promise((ok, ko) => c.toBlob(b => b ? ok(b) : ko(new Error('Sin miniatura'))))
            },
            getText: async () => (await worker.doc.getPage(i + 1).getText().run()) ?? '',
        })),
        resolveHref: href => ({ index: (pages.get(href) ?? 1) - 1 }),
        splitTOCHref: href => [(pages.get(href) ?? 1) - 1, null],
        getTOCFragment: d => d.documentElement,
        isExternal: href => /^\w+:/i.test(href),
        getCover: async () => { const { url } = await png(0); const b = await (await fetch(url)).blob(); URL.revokeObjectURL(url); return b },
        destroy: () => { for (const i of [...cache.keys()]) drop(i); worker.reset?.() },
    }
}

const nameOf = file => file.name.replace(/(\.fb2)?\.\w+$/, '').replace(/_/g, ' ').trim()

/** @param {{crop?: boolean}} [opts] */
export const openBook = async (file, format, opts = {}) => {
    format ??= await detect(file)
    if (!format) throw new Error('Formato no reconocido')
    const named = new File([file], `libro.${format === 'azw3' ? 'mobi' : format}`)
    const doc = (html, meta = {}) => makeHTMLBook(html, { ...meta, title: meta.title || nameOf(file) })
    switch (format) {
        case 'cbz': return comic(await zipEntries(file), named)
        case 'cbr': case 'cb7': case 'cbt': return openArchive(file)
        case 'djvu': return openDjvu(file)
        case 'txt': return doc(txtToHTML(decodeText(await file.arrayBuffer())))
        case 'md': return doc(await mdToHTML(decodeText(await file.arrayBuffer())))
        case 'html': {
            const text = decodeText(await file.arrayBuffer())
            const d = new DOMParser().parseFromString(text, 'text/html')
            return doc(text, { title: d.title, author: d.querySelector('meta[name=author]')?.content, language: d.documentElement.lang })
        }
        case 'docx': { const r = await docxToHTML(await file.arrayBuffer()); return doc(r.html, r.meta) }
        case 'doc': { const { docToHTML } = await import('./doc.js'), buf = await file.arrayBuffer(), r = whole(() => docToHTML(buf)); return doc(r.html, r.meta) }
        case 'chm': { const { makeChmBook } = await import('./chm.js'), buf = await file.arrayBuffer(); return whole(() => makeChmBook(buf, nameOf(file))) }
        case 'odt': { const r = odtToHTML(await file.arrayBuffer()); return doc(r.html, r.meta) }
        case 'rtf': { const r = rtfToHTML(await file.arrayBuffer()); return doc(r.html, r.meta) }
        case 'pdf': { const { makePDF } = await import('../vendor/foliate-js/pdf.js'); return makePDF(named, opts) }
        default: return makeBook(named)
    }
}

/** Leer fuera del archivo solo pasa si está incompleto o dañado. */
const whole = f => { try { return f() } catch (e) { throw e instanceof RangeError ? new Error('El archivo está dañado', { cause: e }) : e } }
const str = x => !x ? '' : typeof x === 'string' ? x : typeof x === 'number' ? String(x) : x[Object.keys(x)[0]] ?? ''
const people = x => (Array.isArray(x) ? x : [x]).map(p => typeof p === 'string' ? p : str(p?.name)).filter(Boolean).join(', ')
export const readMeta = (book, file, format) => {
    const m = book.metadata ?? {}
    const series = [m.belongsTo?.series].flat()[0]
    const lang = [m.language].flat()[0]
    const guess = nameOf(file)
    let title = isComic(format) ? guess : str(m.title).trim() || guess
    let author = people(m.author)
    // «Autor - Título.pdf» cuando el archivo no trae metadatos
    if (!author && title === guess) { const p = guess.split(' - '); if (p.length === 2) [author, title] = p }
    return { title, author, series: str(series?.name), seriesPos: series?.position ?? '', lang: typeof lang === 'string' ? lang : '', description: typeof m.description === 'string' ? new DOMParser().parseFromString(m.description, 'text/html').body.textContent.slice(0, 3000) : '' }
}
