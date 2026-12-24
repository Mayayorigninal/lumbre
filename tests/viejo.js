// Con /tests/index.html?viejo se quitan las funciones recientes, para probar como en un WebView de 2023 (Chrome 113).
// No alcanza a los procesos aparte (Worker): eso lo comprueba el emulador de Android.
if (parent.location.search.includes('viejo')) {
    const quit = (o, ...names) => { for (const n of names) if (o) delete o[n] }
    quit(Object, 'groupBy'); quit(Map, 'groupBy'); quit(Promise, 'withResolvers', 'try'); quit(Array, 'fromAsync')
    quit(Set.prototype, 'union', 'intersection', 'difference', 'symmetricDifference', 'isSubsetOf', 'isSupersetOf', 'isDisjointFrom')
    quit(URL, 'parse', 'canParse'); quit(AbortSignal, 'any'); quit(RegExp, 'escape'); quit(Math, 'sumPrecise')
    quit(Uint8Array, 'fromBase64', 'fromHex'); quit(Uint8Array.prototype, 'toBase64', 'toHex', 'setFromBase64', 'setFromHex')
    quit(Map.prototype, 'getOrInsert', 'getOrInsertComputed'); quit(WeakMap.prototype, 'getOrInsert', 'getOrInsertComputed')
    quit(ArrayBuffer.prototype, 'transfer', 'transferToFixedLength')
    quit(Object.getPrototypeOf(Object.getPrototypeOf([].values())), 'map', 'filter', 'take', 'drop', 'flatMap', 'reduce', 'toArray', 'forEach', 'some', 'every', 'find')
    quit(window, 'Iterator'); quit(ReadableStream.prototype, Symbol.asyncIterator)
}
