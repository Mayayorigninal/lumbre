// Aspecto de las páginas: colores, tramas de fondo, fuentes y CSS que se inyecta en cada libro.
import * as db from './db.js'
import { THEMES, FONTS } from './config.js'
import { prefs } from './prefs.js'

const lum = hex => { const [r, g, b] = [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16)); return (r * 299 + g * 587 + b * 114) / 255000 }
export const isDark = t => lum(t.bg) < 0.45

export const patternCSS = t => {
    const c = t.ink ?? (isDark(t) ? '#ffffff30' : '#00000025')
    switch (t.pattern) {
        case 'grid': return `linear-gradient(${c} 1px, transparent 1px) 0 0/24px 24px, linear-gradient(90deg, ${c} 1px, transparent 1px) 0 0/24px 24px, ${t.bg}`
        case 'lines': return `linear-gradient(${c} 1px, transparent 1px) 0 0/100% 30px, ${t.bg}`
        case 'dots': return `radial-gradient(${c} 1.300px, transparent 1.500px) 0 0/22px 22px, ${t.bg}`
        default: return t.bg
    }
}

const LATIN = 'U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215'
const EXT = 'U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1E00-1E9F,U+1EF2-1EFF,U+20A0-20AB,U+20AD-20C0'
const face = (family, file, weight, style, range) => `@font-face{font-family:"${family}";src:url("${new URL(`../fonts/${file}.woff2`, import.meta.url)}") format("woff2");font-weight:${weight};font-style:${style};${range ? `unicode-range:${range};` : ''}font-display:swap}`
const FACES = ['normal', 'italic'].flatMap(s => [
    face('Literata', `literata-latin-wght-${s}`, '200 900', s, LATIN), face('Literata', `literata-latin-ext-wght-${s}`, '200 900', s, EXT),
    ...['400', '700'].flatMap(w => [
        face('Atkinson Hyperlegible', `atkinson-hyperlegible-latin-${w}-${s}`, w, s, LATIN), face('Atkinson Hyperlegible', `atkinson-hyperlegible-latin-ext-${w}-${s}`, w, s, EXT),
        face('OpenDyslexic', `opendyslexic-latin-${w}-${s}`, w, s)]),
]).join('')
let userFaces = ''
export const userFonts = []
/** Fuentes propias: [[nombre, dirección]]. */
export const setUserFonts = list => {
    userFonts.length = 0
    userFaces = ''
    for (const [name, url] of list) {
        const fam = name.replace(/["\\]/g, '')
        userFonts.push([`user:${fam}`, fam, fam])
        userFaces += `@font-face{font-family:"${fam}";src:url("${url}")}`
    }
}
export const loadUserFonts = async () => setUserFonts(await Promise.all((await db.keys('fonts')).map(async name => [name, URL.createObjectURL(await db.get('fonts', name))])))

export const allThemes = () => [...THEMES, ...prefs.themes.list]
export const themeOf = id => allThemes().find(t => t.id === id) ?? THEMES[0]

export const bookCSS = p => {
    const t = themeOf(p.theme)
    const fam = [...FONTS, ...userFonts].find(f => f[0] === p.font)?.[2]
    const family = /^(serif|system-ui|monospace)$/.test(fam) ? fam : `"${fam}", serif`
    const o = p.override
    return [`${FACES}${userFaces}
html{font-size:${p.size}px;color-scheme:${isDark(t) ? 'dark' : 'light'}}`, `
html,body{background:transparent !important;color:${t.fg} !important}
body *:not(img,svg,svg *,video,canvas){color:inherit !important;background-color:transparent !important;border-color:currentColor}
a:any-link,a:any-link *{color:${t.link} !important}
${fam ? `body,body *:not(pre,code,pre *,code *,kbd,samp){font-family:${family} !important}` : ''}
body{font-size:1rem !important;font-weight:${p.weight}}
${o ? `p,li,blockquote,dd,div{line-height:${p.line} !important;-webkit-hyphens:${p.hyphens ? 'auto' : 'manual'};hyphens:${p.hyphens ? 'auto' : 'manual'}}
p{margin-block:0 ${p.para}em !important;widows:2;orphans:2}
p:not([align],[style*="center"],[style*="right"]){text-indent:${p.indent}em !important}
p:not([align],[style*="center"],[style*="right"]),li,blockquote,dd{text-align:${p.align} !important}` : ''}
pre{white-space:pre-wrap !important}
img,svg{max-width:100%}
aside[epub\\:type~="footnote"]{display:none}
::selection{background:#4fa3e077}`]
}
