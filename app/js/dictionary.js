// Diccionario: StarDict sin conexión, Wikcionario y Wikipedia; y la sección con las palabras guardadas.
import { shownBooks } from './manga/hide.js'
import * as db from './db.js'
import { h, icon, iconBtn, sheet, toast, date, confirmBox } from './ui.js'
import { http } from './platform.js'
import { prefs } from './prefs.js'

/** Idiomas de consulta: código, nombre y cómo titula cada Wikcionario su propia sección. */
export const LANGS = { es: 'Español', en: 'English', fr: 'Français', pt: 'Português', it: 'Italiano', de: 'Deutsch', ca: 'Català' }

const cache = new Map()
const offline = async name => {
    if (cache.has(name)) return cache.get(name)
    const { StarDict } = await import('../vendor/foliate-js/dict.js')
    const { inflateSync } = await import('../vendor/fflate.js')
    const f = await db.get('dicts', name)
    const d = new StarDict()
    await d.loadIfo(f.ifo)
    await d.loadIdx(f.idx)
    if (f.syn) await d.loadSyn(f.syn)
    await d.loadDict(f.dict, x => inflateSync(x))
    cache.set(name, d)
    return d
}
/** Instala un diccionario StarDict a partir de sus archivos sueltos o de un ZIP/TAR. */
export const installDict = async files => {
    let list = [...files]
    if (list.length === 1 && /\.(zip|tar|gz|bz2|xz|7z|rar|tgz)$/i.test(list[0].name)) {
        const { Archive } = await import('../vendor/libarchive/libarchive.js')
        Archive.init({ workerUrl: new URL('../vendor/libarchive/worker-bundle.js', import.meta.url).href })
        const out = []
        const walk = o => { for (const v of Object.values(o)) v instanceof File ? out.push(v) : v && walk(v) }
        walk(await (await Archive.open(list[0])).extractFiles())
        list = out
    }
    const find = re => list.find(f => re.test(f.name))
    const ifo = find(/\.ifo$/i), dict = find(/\.dict(\.dz)?$/i)
    let idx = find(/\.idx(\.gz)?$/i)
    if (!ifo || !idx || !dict) throw new Error('Faltan archivos: un diccionario StarDict tiene .ifo, .idx y .dict.dz')
    const { gunzipSync, gzipSync } = await import('../vendor/fflate.js')
    if (/\.gz$/i.test(idx.name)) idx = new Blob([gunzipSync(new Uint8Array(await idx.arrayBuffer()))])
    if (!/\.dz$/i.test(dict.name)) throw new Error('El diccionario debe estar comprimido como .dict.dz')
    const name = /^bookname=(.+)$/m.exec(await ifo.text())?.[1]?.trim() || ifo.name
    const blob = async f => f && new Blob([await f.arrayBuffer()])
    await db.set('dicts', name, { ifo: await blob(ifo), idx: await blob(idx), dict: await blob(dict), syn: await blob(find(/\.syn$/i)) })
    return name
}

const api = async (host, params) => {
    const r = await http('GET', `https://${host}/w/api.php?${new URLSearchParams({ action: 'query', format: 'json', origin: '*', redirects: '1', prop: 'extracts', explaintext: '1', ...params })}`)
    if (r.status !== 200) throw new Error(`HTTP ${r.status}`)
    const pages = JSON.parse(new TextDecoder().decode(r.bytes)).query?.pages ?? {}
    return Object.values(pages)[0]?.extract || ''
}
/** Se queda con la sección del idioma y quita apartados que no definen (traducciones, referencias…). */
export const trimEntry = (text, lang) => {
    const parts = text.split(/^(?===[^=])/m)
    const own = parts.find(p => new RegExp(`^==\\s*(${LANGS[lang]}|.*\\(${LANGS[lang]}\\))\\s*==`, 'i').test(p)) ?? parts.find(p => /^==[^=]/.test(p)) ?? text
    const out = []
    let skip = 0
    for (const line of own.split('\n')) {
        const m = /^(=+)\s*(.*?)\s*=+$/.exec(line)
        if (m) {
            const lv = m[1].length
            if (skip && lv > skip) continue
            skip = /^(etimolog|etymolog|étymolog|pronunci|traducci|translat|traduction|referenc|véase|see also|conjuga|further|informaci|voir aussi|übersetz|derived|related|anagram|declin|locuciones|descend)/i.test(m[2]) ? lv : 0
            if (!skip && lv > 2) out.push({ head: m[2] })
        } else if (!skip && /\p{L}/u.test(line) && !/^(ejemplos?|examples?|uso):?$/i.test(line.trim())) out.push({ text: line.trim() })
    }
    return out.filter((x, i) => !x.head || (out[i + 1] && !out[i + 1].head) || i === 0).slice(0, 45)
}
const online = async (word, lang) => {
    for (const w of new Set([word, word.toLowerCase()])) {
        const t = await api(`${lang}.wiktionary.org`, { titles: w })
        if (t) return trimEntry(t, lang)
    }
    return null
}

export const lookup = async (word, { book, lang } = {}) => {
    word = word.replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, '')
    if (!word) return
    const langs = [...new Set([prefs.app.dictLang, lang].filter(l => LANGS[l]))]
    const out = h('div', { class: 'dict', 'aria-live': 'polite' }, 'Buscando…')
    let short = ''
    const star = iconBtn('star', 'Guardar en mi diccionario', async () => {
        const id = word.toLowerCase()
        const old = await db.get('words', id)
        if (old && !old.del) { await db.tombstone('words', id); toast('Quitada de tu diccionario') } else {
            await db.put('words', { id, word, def: short, book: book?.id, lang, created: Date.now() })
            toast('Guardada en tu diccionario')
        }
        star.classList.toggle('on', !(old && !old.del))
    }, 'star')
    const s = sheet(word, out)
    s.box.querySelector('header .ib').before(star)
    const draw = blocks => blocks.map(b => b.head ? h('h4', {}, b.head) : h('p', {}, b.text))
    const res = []
    const add = (title, blocks) => { short ||= blocks.find(b => b.text && !/\[.*\]|^\(|¦|plural/.test(b.text))?.text?.slice(0, 200) ?? ''; if (!res.length) out.replaceChildren(); res.push(title); out.append(h('h3', { class: 'sm mut' }, title), ...draw(blocks)) }
    for (const name of await db.keys('dicts')) try {
        const d = await offline(name)
        const found = [...await d.lookup(word), ...await d.lookup(word.toLowerCase())]
        const texts = new Set(found.map(f => { const t = new TextDecoder().decode(f.data[0][1]); return f.data[0][0] === 'm' ? t : new DOMParser().parseFromString(t.replace(/<br\s*\/?>|<\/(p|div|li)>/gi, '\n'), 'text/html').body.textContent }))
        if (texts.size) add(name, [...texts].map(text => ({ text })))
    } catch (e) { console.warn(name, e) }
    let failed = false
    for (const l of langs) try { const b = await online(word, l); if (b?.length) add(`Wikcionario · ${LANGS[l]}`, b) } catch { failed = true }
    if (!res.length && !failed) try { const t = await api(`${langs[0] ?? 'es'}.wikipedia.org`, { titles: word, exintro: '1' }); if (t) add('Wikipedia', [{ text: t.slice(0, 1500) }]) } catch { failed = true }
    if (!res.length) out.replaceChildren(h('p', {}, failed ? 'Sin conexión con Wikcionario. Puedes instalar un diccionario para usarlo sin internet en Ajustes.' : `No encontré «${word}».`))
    const old = await db.get('words', word.toLowerCase())
    star.classList.toggle('on', !!old && !old.del)
    if (old && !old.del && !old.def && short) db.put('words', { ...old, def: short })
}

export const wordsView = async query => {
    const books = new Map((await shownBooks(await db.live('books'))).map(b => [b.id, b]))
    const q = (query ?? '').toLowerCase()
    const list = (await db.live('words')).filter(w => `${w.word} ${w.def}`.toLowerCase().includes(q)).sort((a, b) => b.created - a.created)
    if (!list.length) return h('div', { class: 'empty' }, icon('dict'), h('h2', {}, q ? 'Sin resultados' : 'Tu diccionario está vacío'), h('p', {}, 'Selecciona una palabra mientras lees, toca Diccionario y guárdala con la estrella.'))
    return h('div', {}, list.map(w => h('article', { class: 'card' }, h('button', { style: 'text-align:left', onclick: () => lookup(w.word, { lang: w.lang }) }, h('strong', {}, w.word), w.def && h('p', {}, w.def)),
        h('div', { class: 'foot' }, h('span', {}, [books.get(w.book)?.title, date(w.created)].filter(Boolean).join(' · ')), iconBtn('trash', 'Eliminar palabra', async () => { if (await confirmBox('Eliminar palabra', `«${w.word}» se quitará de tu diccionario.`, 'Eliminar', true)) db.tombstone('words', w.id) })))))
}
