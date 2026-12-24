// Lectura en voz alta: frase a frase, siguiendo el texto y pasando de sección sola.
import { h, iconBtn, toast } from '../ui.js'
import { prefs, savePrefs } from '../prefs.js'
import { R, contents, wait } from './state.js'

const T = globalThis.__TAURI__
let engine
/** Voz del WebView si existe; si no, la nativa (Android y Linux). */
const getEngine = async () => {
    if (engine) return engine
    if (globalThis.speechSynthesis) {
        const S = speechSynthesis
        if (!S.getVoices().length) await Promise.race([new Promise(ok => S.addEventListener('voiceschanged', ok, { once: true })), wait(1500)])
        if (S.getVoices().length) return engine = {
            voices: async () => S.getVoices().map(v => ({ id: v.voiceURI, name: v.name, language: v.lang })),
            stop: async () => S.cancel(),
            speak: (text, { voice, lang, rate }) => new Promise(ok => {
                const u = new SpeechSynthesisUtterance(text)
                const v = S.getVoices().find(v => v.voiceURI === voice) ?? S.getVoices().find(v => lang && v.lang.toLowerCase().startsWith(lang))
                if (v) u.voice = v
                u.lang = v?.lang ?? lang ?? ''
                u.rate = rate
                u.onend = () => ok(true); u.onerror = () => ok(false)
                engine.keep = u // Chromium puede descartarla a media frase
                S.speak(u)
            }),
        }
    }
    if (T) {
        const call = (c, payload) => T.core.invoke(`plugin:tts|${c}`, payload && { payload })
        const pending = new Map(), early = new Map()
        const end = ok => ({ payload: { id } }) => { pending.has(id) ? pending.get(id)(ok) : early.set(id, ok); pending.delete(id) }
        await Promise.all([T.event.listen('tts://speech:finish', end(true)), T.event.listen('tts://speech:cancel', end(false)), T.event.listen('tts://speech:error', end(false))])
        return engine = {
            voices: async () => (await call('get_voices', { language: null })).voices,
            stop: () => call('stop'),
            speak: async (text, { voice, lang, rate }) => {
                const { utteranceId: id } = await call('speak', { text, voiceId: voice || null, language: lang || null, rate, queueMode: 'flush' })
                if (early.has(id)) { const v = early.get(id); early.delete(id); return v }
                return new Promise(ok => pending.set(id, ok))
            },
        }
    }
    throw new Error('Este sistema no ofrece voces')
}
const opts = () => ({ voice: prefs.reading.ttsVoice, rate: prefs.reading.ttsRate, lang: R.view?.language?.locale?.language })

/** Frases de un documento como rangos, empezando en `from`. */
export const sentences = (doc, from) => {
    const root = doc.querySelector('.textLayer') ?? doc.body
    const w = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT, n => n.parentElement.closest('style,script,rt') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT)
    const blocks = []
    let last
    for (let n; (n = w.nextNode());) {
        const b = R.fixed ? root : n.parentElement.closest('p,li,h1,h2,h3,h4,h5,h6,blockquote,td,th,dd,dt,pre,figcaption,div,section,body')
        if (b !== last) blocks.push([]), last = b
        blocks.at(-1).push(n)
    }
    const seg = new Intl.Segmenter(R.view?.language?.canonical || undefined, { granularity: 'sentence' })
    const out = []
    for (const nodes of blocks) {
        let s = ''
        const at = nodes.map(n => { const o = s.length; s += n.data; if (R.fixed) s += ' '; return [n, o] })
        const pos = p => { const [n, o] = at.findLast(x => x[1] <= p); return [n, Math.min(p - o, n.length)] }
        for (const { segment, index } of seg.segment(s)) {
            if (!/[\p{L}\p{N}]/u.test(segment)) continue
            const r = doc.createRange()
            r.setStart(...pos(index)); r.setEnd(...pos(index + segment.trimEnd().length))
            if (!from || r.compareBoundaryPoints(Range.START_TO_END, from) > 0) out.push([segment.replace(/\s+/g, ' ').trim(), r])
        }
    }
    return out
}

let run = 0, bar
const mark = (doc, r) => {
    const W = doc.defaultView
    if (!W?.Highlight) return
    W.CSS.highlights.delete('tts')
    if (!r) return
    if (!doc.getElementById('lumbre-tts')) doc.head.append(Object.assign(doc.createElement('style'), { id: 'lumbre-tts', textContent: '::highlight(tts){background:#4fa3e066}' }))
    W.CSS.highlights.set('tts', new W.Highlight(r))
}
const current = () => { const c = contents(); return (c.find(x => x.index === R.loc?.section?.current) ?? c.find(x => x.doc?.body?.textContent.trim()) ?? c[0])?.doc }

export const stop = async () => {
    run++
    bar?.remove(); bar = null
    for (const c of contents()) mark(c.doc)
    if (engine) await engine.stop()
}
const play = async (list, doc, i = 0) => {
    const id = ++run
    const e = await getEngine()
    for (;;) {
        for (; i < list.length; i++) {
            if (id !== run) return
            play.at = [list, doc, i]
            const [text, range] = list[i]
            mark(doc, range)
            if (!R.fixed) await R.view.renderer.scrollToAnchor(range)
            const ok = await e.speak(text.slice(0, 3000), opts())
            if (id !== run) return
            if (!ok) return stop()
        }
        const next = R.loc.section.current + 1
        if (next >= R.doc.sections.length) return stop()
        mark(doc)
        await R.view.goTo(next)
        await wait(R.fixed ? 900 : 150)
        if (id !== run) return
        doc = current(); list = sentences(doc); i = 0
    }
}
const jump = d => { const [l, doc, i] = play.at ?? []; if (l) engine.stop().then(() => play(l, doc, Math.max(0, i + d))) }

export const start = async () => {
    try {
        const e = await getEngine()
        const doc = current()
        const list = doc ? sentences(doc, R.fixed ? null : R.loc?.range) : []
        if (!list.length) return toast('Esta página no tiene texto que leer')
        bar?.remove()
        let on = true
        const btn = iconBtn('pause', 'Pausar o seguir', async () => {
            on = !on
            btn.replaceChildren(iconBtn(on ? 'pause' : 'play', '').firstChild)
            if (on) play(...play.at); else { run++; await e.stop() }
        })
        const rate = h('button', { class: 'btn', 'aria-label': 'Velocidad de lectura', onclick: () => { const v = [0.75, 1, 1.25, 1.5, 1.75, 2]; const n = v[(v.indexOf(prefs.reading.ttsRate) + 1) % v.length]; savePrefs('reading', { ttsRate: n }); rate.textContent = `${n}×`; if (on) jump(0) } }, `${prefs.reading.ttsRate}×`)
        bar = h('div', { class: 'finder', role: 'toolbar', 'aria-label': 'Lectura en voz alta' }, iconBtn('prev', 'Frase anterior', () => jump(-1)), btn, iconBtn('next', 'Frase siguiente', () => jump(1)), rate, iconBtn('close', 'Terminar', stop))
        R.root.append(bar)
        play(list, doc)
    } catch (e) { console.error(e); toast(e.message ?? 'No se pudo iniciar la voz') }
}
/** Lee una selección; repetir ayuda a practicar idiomas. */
export const repeat = async text => { try { const e = await getEngine(); await stop(); await e.speak(text.slice(0, 3000), opts()) } catch (e) { toast(e.message) } }
export const voices = async () => { try { return await (await getEngine()).voices() } catch { return [] } }
