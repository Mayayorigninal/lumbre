// Pasa a Kotlin los temas, colores, fuentes, ajustes por defecto e iconos del PC, para no mantenerlos dos veces.
//   node tools/nativa.mjs        (tras cambiar app/js/config.js, app/js/symbols.js o los iconos de app/js/ui.js; la CI comprueba que está al día)
import { readFileSync, writeFileSync } from 'node:fs'
import * as C from '../app/js/config.js'
import { SYMBOLS } from '../app/js/symbols.js'
const q = s => JSON.stringify(s).replaceAll('$', '\\$')
const map = o => `linkedMapOf(${Object.entries(o).map(([k, v]) => `${q(k)} to ${q(v)}`).join(', ')})`

// Compose no entiende las banderas de arco pegadas («a4 4 0 01-.5-8»): se separan
const NUM = /^[\s,]*([-+]?(?:\d+\.?\d*|\.\d+)(?:e[-+]?\d+)?)/i, FLAG = /^[\s,]*([01])/
const arcs = d => d.replace(/([aA])([^a-zA-Z]*)/g, (_, c, args) => {
    const out = []
    while (args.trim()) for (const re of [NUM, NUM, NUM, FLAG, FLAG, NUM, NUM]) { const m = re.exec(args); out.push(m[1]); args = args.slice(m[0].length) }
    return c + out.join(' ')
})
const icons = new Function(`return {${/const P = \{([\s\S]*?)\n\}/.exec(readFileSync(new URL('../app/js/ui.js', import.meta.url), 'utf8'))[1]}}`)()

writeFileSync(new URL('../android/app/src/main/kotlin/lumbre/app/ui/Generado.kt', import.meta.url), `// Creado por tools/nativa.mjs a partir de app/js/config.js, symbols.js y ui.js. No editar a mano.
package lumbre.app.ui

data class ReadTheme(val id: String, val name: String, val bg: String, val fg: String, val link: String, val pattern: String = "none", val ink: String? = null)
val THEMES = listOf(
${C.THEMES.map(t => `    ReadTheme(${[t.id, t.name, t.bg, t.fg, t.link, t.pattern ?? 'none'].map(q).join(', ')}, ${t.ink ? q(t.ink) : 'null'}),`).join('\n')}
)
val PATTERNS = ${map(C.PATTERNS)}
val ACCENTS = listOf(${C.ACCENTS.map(q).join(', ')})
val COLORS = ${map(C.COLORS)}
val COLOR_NAMES = ${map(C.COLOR_NAMES)}
val VIEWS = ${map(C.VIEWS)}
/** id, nombre y familia CSS. */
val FONTS = listOf(${C.FONTS.map(f => `Triple(${f.map(q).join(', ')})`).join(', ')})
val DEFAULTS = mapOf(
${Object.entries(C.DEFAULTS).map(([k, v]) => `    ${q(k)} to ${q(JSON.stringify(v))},`).join('\n')}
)
internal val ICONS = mapOf(
${Object.entries(icons).map(([k, d]) => `    ${q(k)} to ${q(arcs(d))},`).join('\n')}
)
/** Los de colecciones y series. «words»: con qué se proponen y se buscan. */
class Symbol(val group: String, val name: String, val words: String, val path: String)
val SYMBOLS = linkedMapOf(
${Object.entries(SYMBOLS).flatMap(([g, l]) => Object.entries(l).map(([k, [n, w, d]]) => `    ${q(k)} to Symbol(${q(g)}, ${q(n)}, ${q(w)}, ${q(arcs(d))}),`)).join('\n')}
)
`)
