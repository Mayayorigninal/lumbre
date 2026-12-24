// Filtros de búsqueda y ajustes propios de cada fuente. La forma de los datos está en engine.js.
import { h, sheet, promptBox, toast } from '../ui.js'
import { select, toggle, segment, row } from '../controls.js'
import { engine } from './engine.js'

const same = (a, b) => JSON.stringify(a ?? null) === JSON.stringify(b ?? null)
/** Copia editable: recuerda en `was` el valor de fábrica. */
export const editable = list => list.map(f => ({ ...f, was: f.value, ...f.filters && { filters: editable(f.filters) } }))
/** Solo lo que se ha cambiado: [{ at, type, value }]. `at` es la posición, dentro de un grupo con dos números. */
export const changes = (list, at = []) => list.flatMap((f, i) => f.filters ? changes(f.filters, [...at, i]) : same(f.value, f.was) ? [] : [{ at: [...at, i], type: f.type, value: f.value }])

const TRI = ['', '+ ', '− '], TRI_NAME = ['da igual', 'incluir', 'excluir']
const chipOf = f => {
    const tri = f.type === 'tri', b = h('button', { onclick: () => { f.value = tri ? (f.value + 1) % 3 : !f.value; paint() } })
    const paint = () => { const v = +f.value; b.textContent = `${tri ? TRI[v] : ''}${f.name}`; b.className = v === 2 ? 'no' : v ? 'on' : ''; if (tri) b.setAttribute('aria-label', `${f.name}: ${TRI_NAME[v]}`); else b.setAttribute('aria-pressed', String(!!v)) }
    paint()
    return b
}
const control = f => {
    switch (f.type) {
        case 'header': return f.name && h('p', { class: 'sm mut' }, f.name)
        case 'separator': return h('hr')
        case 'text': return h('label', {}, h('span', { class: 'sm mut' }, f.name), h('input', { class: 'field', value: f.value ?? '', oninput: e => { f.value = e.target.value } }))
        case 'select': return select(f.name, f.values.map((v, i) => [String(i), v]), String(f.value), v => { f.value = +v })
        case 'check': return toggle(f.name, f.value, v => { f.value = v })
        case 'tri': return row(f.name, segment([['0', 'Da igual'], ['1', 'Incluir'], ['2', 'Excluir']], String(f.value), v => { f.value = +v }, f.name))
        case 'sort': {
            const way = segment([['false', 'Descendente'], ['true', 'Ascendente']], String(!!f.value?.ascending), v => { if (f.value) f.value = { ...f.value, ascending: v === 'true' } }, 'Sentido')
            return h('div', {}, select(f.name, [...f.was ? [] : [['', 'Sin elegir']], ...f.values.map((v, i) => [String(i), v])], f.value ? String(f.value.index) : '', v => { f.value = v === '' ? null : { index: +v, ascending: way.querySelector('.on')?.textContent === 'Ascendente' } }), way)
        }
        case 'group': {
            const flat = f.filters.length > 3 && f.filters.every(x => x.type === 'tri' || x.type === 'check')
            return h('details', { class: 'fgroup', open: f.filters.some(x => !same(x.value, x.was)) }, h('summary', {}, f.name), flat ? h('div', { class: 'chips' }, f.filters.map(chipOf)) : f.filters.map(control))
        }
    }
}
/** `list` ya editable. `apply(list)` recibe lo elegido; `reset()` vuelve a pedirlos, porque hay fuentes que los completan al usarlas. */
export const filterSheet = (list, { apply, reset }) => {
    const mine = structuredClone(list)
    const box = sheet('Filtros', [mine.length ? mine.map(control) : h('p', { class: 'mut' }, 'Esta fuente no tiene filtros.'), mine.some(f => f.filters?.some(x => x.type === 'tri')) && h('p', { class: 'sm mut' }, 'Toca un género una vez para incluirlo (+) y otra para excluirlo (−).')],
        { kind: 'dialog', actions: [h('button', { class: 'btn', onclick: () => { box.close(); reset() } }, 'Restablecer'), h('button', { class: 'btn main', onclick: () => { box.close(); apply(mine) } }, 'Buscar')] })
}

/** Ajustes de una fuente. Cada cambio se guarda al momento; `done(changed)` al cerrar. */
export const prefSheet = async (source, done) => {
    const e = await engine(), body = h('div', {}, h('p', { class: 'mut' }, 'Cargando…'))
    let changed = false
    sheet(`Ajustes de ${source.name}`, [body], { onclose: () => done(changed) })
    const put = async (p, value) => { let l; try { l = await e.setPref(source.id, p, value); changed = true } catch (x) { console.error(x); toast(x.message ?? String(x), 6000); l = await e.prefs(source.id).catch(() => []) } paint(l) }
    const button = (p, text, onclick) => h('button', { class: 'group', disabled: !p.enabled, onclick }, h('b', {}, p.title), h('span', { class: 'mut sm' }, text))
    const one = p => {
        const about = p.summary && h('p', { class: 'sm mut' }, p.summary)
        if (p.type === 'title') return h('h3', { class: 'sm' }, p.title)
        if (p.type === 'check') return h('div', {}, toggle(p.title, p.value, v => put(p, v)), about)
        if (p.type === 'select') return h('div', {}, select(p.title, [...p.values.includes(p.value) ? [] : [['', 'Sin elegir']], ...p.values.map((v, i) => [v, p.names[i] ?? v])], p.value ?? '', v => v !== '' && put(p, v)))
        if (p.type === 'text') return h('div', {}, button(p, 'Cambiar', async () => { const v = await promptBox(p.title, p.value ?? '', { label: p.title }); if (v != null) put(p, v) }), about)
        if (p.type === 'multi') return button(p, `${p.value.length} de ${p.values.length}`, () => {
            const on = new Set(p.value)
            const box = sheet(p.title, p.values.map((v, i) => toggle(p.names[i] ?? v, on.has(v), x => { x ? on.add(v) : on.delete(v) })), { kind: 'dialog', actions: [h('button', { class: 'btn main', onclick: () => { box.close(); put(p, [...on]) } }, 'Guardar')] })
        })
        return h('div', {}, h('b', {}, p.title), about)
    }
    const paint = list => body.replaceChildren(...list.length ? list.map(one) : [h('p', { class: 'mut' }, 'Esta fuente no tiene ajustes.')])
    try { paint(await e.prefs(source.id)) } catch (x) { console.error(x); body.replaceChildren(h('p', {}, x.message ?? String(x))) }
}
