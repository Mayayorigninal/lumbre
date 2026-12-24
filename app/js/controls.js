// Controles de formulario que comparten Ajustes y el lector.
import { h, icon } from './ui.js'

export const row = (label, ...ctl) => h('div', { class: 'opt' }, h('span', {}, label), ...ctl)
export const toggle = (label, value, on) => h('label', { class: 'opt' }, h('span', {}, label),
    h('input', { type: 'checkbox', checked: !!value, onchange: e => on(e.target.checked) }))
export const segment = (options, value, on, label) => {
    const el = h('div', { class: 'seg', role: 'group', 'aria-label': label })
    const draw = v => el.replaceChildren(...options.map(([id, text]) =>
        h('button', { class: id === v ? 'on' : '', 'aria-pressed': String(id === v), onclick: () => { draw(id); on(id) } }, text)))
    draw(value)
    return el
}
export const stepper = (label, value, { min, max, step, fmt = x => x }, on) => {
    const out = h('output', {}, fmt(value))
    const go = d => { value = Math.min(max, Math.max(min, +(value + d * step).toFixed(3))); out.textContent = fmt(value); on(value) }
    return row(label, h('span', { class: 'step' },
        h('button', { class: 'ib', 'aria-label': `${label}: menos`, onclick: () => go(-1) }, '−'), out,
        h('button', { class: 'ib', 'aria-label': `${label}: más`, onclick: () => go(1) }, icon('add'))))
}
export const select = (label, options, value, on) => row(label, h('select', { 'aria-label': label, onchange: e => on(e.target.value) },
    options.map(([id, text]) => h('option', { value: id, selected: id === value }, text))))
