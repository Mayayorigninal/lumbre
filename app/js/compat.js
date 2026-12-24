// Funciones recientes de JavaScript que usan las librerías y que faltan en un WebView de Android sin actualizar
// o en un WebKitGTK antiguo. Debe ser lo primero que importe app.js. PDF.js trae las suyas (edición «legacy»).
const add = (o, name, value) => { if (!o[name]) Object.defineProperty(o, name, { value, writable: true, configurable: true }) }

add(Map, 'groupBy', (items, f) => {
    const m = new Map()
    let i = 0
    for (const x of items) { const k = f(x, i++); m.has(k) ? m.get(k).push(x) : m.set(k, [x]) }
    return m
})
add(Object, 'groupBy', (items, f) => Object.assign(Object.create(null), Object.fromEntries(Map.groupBy(items, (x, i) => { const k = f(x, i); return typeof k === 'symbol' ? k : String(k) }))))
add(Promise, 'withResolvers', function () {
    let resolve, reject
    const promise = new this((a, b) => { resolve = a; reject = b })
    return { promise, resolve, reject }
})
add(Promise, 'try', function (f, ...args) { return new this(ok => ok(f(...args))) })
// Chrome 124: PDF.js lo usa para leer el texto de las páginas
if (globalThis.ReadableStream && !ReadableStream.prototype[Symbol.asyncIterator]) ReadableStream.prototype[Symbol.asyncIterator] = async function* () {
    const reader = this.getReader()
    try { for (;;) { const { done, value } = await reader.read(); if (done) return; yield value } } finally { reader.releaseLock() }
}
