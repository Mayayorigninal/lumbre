// Cada cuánto sale un manga y cuándo conviene volver a mirar. Idea tomada de ReleaseSchedule de Mihon (Apache-2.0).
// `due` y los márgenes están repetidos en src-tauri/mihon/android/.../Vigilante.kt, que busca con la app cerrada.
export const DAY = 86400000, HOUR = 3600000
const ENDED = /^(Terminado|Publicación terminada|Cancelado|Abandonado)$/
/** Medianoche local del día de `t`. */
export const startOf = t => new Date(t).setHours(0, 0, 0, 0)
const days = (a, b) => Math.round((startOf(b) - startOf(a)) / DAY) // redondear absorbe los cambios de hora

/**
 * @returns {{ last, every, average, next, late, paused, ended }} momentos en ms y plazos en días. `every` es la mediana,
 * que no se altera con un parón; falta si hay menos de tres días distintos con capítulos.
 */
export const forecast = (m, now = Date.now()) => {
    // hay fuentes que fechan capítulos en el futuro
    const dates = [...new Set((m.chapters ?? []).map(c => c.date).filter(d => d > 0 && d <= now + DAY).map(startOf))].sort((a, b) => b - a)
    const f = { last: dates[0], ended: ENDED.test(m.status ?? '') }
    const recent = dates.slice(0, m.chapters?.length <= 8 ? 4 : 11)
    if (recent.length < 3) return f
    const gaps = recent.slice(1).map((d, i) => days(d, recent[i])).sort((a, b) => a - b)
    f.every = Math.min(90, Math.max(1, gaps[(gaps.length - 1) >> 1]))
    const usual = gaps.filter(g => g <= f.every * 4)
    f.average = Math.round(usual.reduce((a, b) => a + b, 0) / usual.length * 10) / 10
    f.late = Math.min(Math.floor(f.every / 2), Math.max(0, usual.at(-1) - f.every))
    f.paused = days(f.last, now) > f.every * 4
    if (!f.paused && !f.ended) f.next = startOf(f.last + f.every * DAY + DAY / 2)
    return f
}
/** ¿Toca mirar ya? `checked` es la última vez que se miró. */
export const due = (f, checked, now = Date.now(), daily = false) => {
    const since = now - (checked ?? 0)
    if (daily) return startOf(now) > (checked ?? 0)
    if (f.next && now >= f.next - DAY) return since >= 6 * HOUR // se espera uno: varias veces al día
    if (f.ended) return since >= 28 * DAY
    if (f.paused) return since >= Math.min(28, Math.max(7, f.every)) * DAY
    if (!f.every) return since >= DAY
    return since >= 7 * DAY // por si sale antes de lo previsto
}

const short = d => new Date(d).toLocaleDateString('es', { weekday: 'long', day: 'numeric', month: 'long' })
export const dayName = (d, now = Date.now()) => { const n = days(now, d); return n === 0 ? 'hoy' : n === 1 ? 'mañana' : n === -1 ? 'ayer' : short(d) }
/** Frase para la ficha. */
export const describe = (f, now = Date.now()) => {
    if (f.ended) return 'Publicación cerrada: no se esperan más capítulos'
    if (!f.every) return 'Aún no hay fechas suficientes para prever el próximo capítulo'
    const rate = f.every === 1 ? 'Sale un capítulo casi a diario' : `Sale un capítulo cada ${f.every} días`
    const avg = Math.abs(f.average - f.every) >= 0.5 ? ` (media: ${f.average.toLocaleString('es')})` : ''
    if (f.paused) return `Antes salía cada ${f.every} días; en pausa desde el ${short(f.last)}`
    return `${rate}${avg} · ${f.next < startOf(now) ? 'se esperaba' : 'próximo:'} ${dayName(f.next, now)}`
}
