// Todo lo que se añade o cambia a mano: temas, tramas, colores, fuentes y ajustes por defecto.
/** fondo, texto, enlaces, trama: none | grid | lines | dots */
export const THEMES = [
    { id: 'day', name: 'Día', bg: '#ffffff', fg: '#1d1d1f', link: '#0b6286' },
    { id: 'night', name: 'Noche', bg: '#1e2124', fg: '#b9bdc1', link: '#7fb6cc' },
    { id: 'sepia', name: 'Sepia', bg: '#f4e8d0', fg: '#4a3826', link: '#8a4b14' },
    { id: 'twilight', name: 'Crepúsculo', bg: '#3b3f4a', fg: '#dcd5c8', link: '#e3b577' },
    { id: 'console', name: 'Consola', bg: '#0a0f0a', fg: '#6fdc6f', link: '#c9f29b' },
    { id: 'oled', name: 'OLED', bg: '#000000', fg: '#a8a8a8', link: '#7fb6cc' },
    { id: 'contrast', name: 'Alto contraste', bg: '#000000', fg: '#ffffff', link: '#ffe600' },
    { id: 'contrast-day', name: 'Contraste claro', bg: '#ffffff', fg: '#000000', link: '#0000c8' },
    { id: 'grid', name: 'Cuadrícula', bg: '#fdfcf6', fg: '#22304a', link: '#0b6286', pattern: 'grid', ink: '#c3d5e7' },
    { id: 'grid-night', name: 'Cuadrícula noche', bg: '#17212b', fg: '#c8d3dc', link: '#8cc4de', pattern: 'grid', ink: '#2c4152' },
    { id: 'lines', name: 'Cuaderno', bg: '#fffdf3', fg: '#26324a', link: '#0b6286', pattern: 'lines', ink: '#c0d2e4' },
    { id: 'dots', name: 'Puntos', bg: '#f7f5f0', fg: '#2b2b2b', link: '#0b6286', pattern: 'dots', ink: '#a29d90' },
]
export const PATTERNS = { none: 'Liso', grid: 'Cuadrícula', lines: 'Rayas', dots: 'Puntos' }
export const ACCENTS = ['#075d76', '#1d3f4a', '#2f5d3a', '#6b3f69', '#8c3b2e', '#1c4fa0']
/** Colores para citas. */
export const COLORS = { gray: '#8d8d8d', red: '#f04a4a', yellow: '#ffb81c', green: '#6fc400', blue: '#16a5e0', pink: '#e8589b', purple: '#9a63d8' }
export const COLOR_NAMES = { gray: 'Gris', red: 'Rojo', yellow: 'Ámbar', green: 'Verde', blue: 'Azul', pink: 'Rosa', purple: 'Morado' }
/** Cómo se muestra la biblioteca. */
export const VIEWS = { full: 'Completa', brief: 'Breve', thumbs: 'Miniaturas', grid: 'Cuadrícula' }

export const FONTS = [
    ['book', 'La del libro', ''], ['literata', 'Literata', 'Literata'], ['atkinson', 'Atkinson Hyperlegible', 'Atkinson Hyperlegible'],
    ['dyslexic', 'OpenDyslexic', 'OpenDyslexic'], ['serif', 'Serif del sistema', 'serif'], ['sans', 'Sans del sistema', 'system-ui'], ['mono', 'Monoespaciada', 'monospace'],
]
/** Ajustes sincronizados, por grupo. Uno nuevo solo necesita su valor aquí y su control en la interfaz. */
export const DEFAULTS = {
    reading: {
        theme: 'day', dayTheme: 'day', nightTheme: 'night', font: 'literata', size: 19, weight: 400, line: 1.5, para: 0.6, indent: 1.2, margin: 7,
        align: 'justify', hyphens: true, override: true, flow: 'paginated', columns: 2, animate: true,
        fxSpread: 'auto', crop: false, split: false, wideTurn: false, wideSwap: false, footer: true, invertPages: true, ttsRate: 1, ttsVoice: '',
    },
    app: { mode: 'system', accent: ACCENTS[0], view: 'full', sort: 'opened', dictLang: 'es', transLang: 'es' },
    themes: { list: [] },
    manga: { cats: [], hidden: [], pin: null },
}
