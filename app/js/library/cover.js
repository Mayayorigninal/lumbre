// Portada de un libro, o una generada con su título.
import { h, icon } from '../ui.js'
import { coverURL } from './books.js'
import { PLACES } from './places.js'

const TONES = ['#3f6373', '#5a6b45', '#7a4b52', '#4f5480', '#806038', '#3c6b62', '#6a5078']
export const coverEl = (b, { place, onclick } = {}) => {
    const el = h(onclick ? 'button' : 'div', { class: 'cover', onclick, 'aria-label': onclick ? `Leer ${b.title}${place ? `. ${PLACES[place][2]}` : ''}` : null, title: place && PLACES[place][2], style: `--c:${TONES[parseInt(b.id.slice(0, 6), 16) % TONES.length]}` },
        h('span', {}, b.title), h('em', {}, b.format.toUpperCase()), place && PLACES[place][0] && icon(PLACES[place][0]))
    if (b.hasCover) coverURL(b.id).then(src => src && el.querySelector('span').replaceWith(h('img', { src, alt: '', loading: 'lazy' })))
    return el
}
