// Crea una copia de seguridad como las de Mihon (Protocol Buffers + gzip) para las pruebas.
const varint = v => { v = BigInt.asUintN(64, BigInt(v)); const o = []; do { const b = Number(v & 127n); v >>= 7n; o.push(v ? b | 128 : b) } while (v); return o }
const bytes = x => typeof x === 'string' ? [...new TextEncoder().encode(x)] : x
const F = v => ({ float: v })
/** msg([número, valor], …): número o BigInt → entero; texto o mensaje → bytes; F(x) → float. */
const msg = (...f) => f.flatMap(([n, v]) => v.float !== undefined ? [...varint(n << 3 | 5), ...new Uint8Array(new Float32Array([v.float]).buffer)]
    : typeof v === 'number' || typeof v === 'bigint' ? [...varint(n << 3), ...varint(v)] : [...varint(n << 3 | 2), ...varint(bytes(v).length), ...bytes(v)])
export const BIG = 9088766554433221109n // no cabe en un number de JavaScript
export const fakeMihon = async (repo = 'https://repo.test/index.min.json') => {
    const cap = (n, order, ...more) => msg([1, `/c/${n}`], [2, `Capítulo ${n}`], [8, 17e11 + Math.floor(n)], [9, F(n)], [10, order], ...more)
    const data = msg(
        [1, msg([1, BIG], [2, '/m/1'], [3, 'La espada ñ'], [5, 'Autora'], [7, 'Acción'], [7, 'Drama'], [8, 1], [9, 'https://x.test/p.jpg'], [13, 16e11], [17, 1], [17, 0],
            [16, cap(1, 2, [4, 1])], [16, cap(10.1, 1, [3, 'Grupo'], [4, 1], [6, 4])], [16, cap(11, 0, [13, '{"k":1}'])],
            [18, msg([1, 1], [100, 5])], [18, msg([1, 2], [100, 11], [5, 'Kami no Ken'])], [103, 4], [112, '{}'])],
        [1, msg([1, 5], [2, '/m/2'], [3, 'Solo historial'], [100, 0])],
        [1, msg([1, -7], [2, '/m/3'], [3, 'Fuente negativa'])],
        [2, msg([1, 'Pendientes'], [2, 1])], [2, msg([1, 'Leyendo'])], [101, msg([1, 'Fuente grande'], [2, BIG])], [101, msg([1, 'Sin usar'], [2, 99])], [104, msg([1, 'clave'], [2, msg([1, 'x'])])],
        [106, msg([1, repo], [2, 'Repo de prueba'])], [106, msg([1, 'https://viejo.test/repo'], [2, 'Antiguo'])])
    const { gzipSync } = await import('/vendor/fflate.js')
    return new File([gzipSync(new Uint8Array(data))], 'app.mihon_2026-12-23.tachibk')
}
