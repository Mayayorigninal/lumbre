// Manga: de dónde salen los repositorios, las extensiones y los capítulos.
//
// Las extensiones de Mihon son código de Android. En el móvil las ejecuta el motor incluido (android.js);
// en el ordenador, un Suwayomi (suwayomi.js) que enciende la propia Lumbre (motor.js) o uno que ya tenga el usuario. Ofrecen lo mismo:
//   check()                        falla con un mensaje claro si el motor no está disponible
//   repos() addRepo(url) removeRepo(url)           [{ url, name, web, key }]
//   extensions(refresh)            [{ id, name, lang, version, nsfw, installed, update, obsolete, icon, repo }]
//   install(id) uninstall(id)      instalar sirve también para actualizar
//   sources()                      [{ id, name, lang, latest, nsfw, icon, config }]; config: tiene ajustes propios
//   browse(source, { type: 'popular'|'latest'|'search', page, query, filters })   { items: [{ url, title, cover }], more }
//                                  `filters`, solo al buscar: [{ at, type, value }], lo cambiado respecto a filters()
//   filters(source)                [{ type, name, value, values, filters }]; type: header, separator, select (value: posición), text,
//                                  check, tri (0 da igual, 1 incluir, 2 excluir), sort ({ index, ascending } o null), group
//   prefs(source)                  [{ at, type, title, summary, enabled, value, values, names }]; type: title, note, check, select, text, multi
//   setPref(source, pref, value)   los ajustes ya cambiados
//   details(source, { url, title }) { title, author, artist, description, genres, status, cover, chapters: [{ url, name, number, date, group }] }
//                                  puede añadir `memo` (al manga y a cada capítulo): dato interno de la fuente que se devuelve tal cual
//   chapter(source, manga, chapter)  Blob (CBZ)
//   image(ref)                     Blob, para `icon` y `cover`
// El id de una fuente y la dirección de un manga son iguales en los dos, así que la lista se sincroniza.
import * as db from '../db.js'
import { native, isAndroid } from '../platform.js'
import { Suwayomi } from './suwayomi.js'
import { Android } from './android.js'
import { Motor, onPc, info, stop } from './motor.js'

/** Id de un manga en la tabla `mangas`. */
export const idOf = (source, url) => `${source}:${url}`

const builtIn = native && isAndroid
let current
/** Servidor Suwayomi que eligió el usuario, o null si se usa el motor de Lumbre. */
export const server = () => db.get('local', 'suwayomi')
/** Null si en el ordenador aún no se ha preparado el motor. */
export const engine = async () => {
    if (current) return current
    const s = await server()
    const ready = !s && onPc && (await info()).installed
    return current ??= s ? new Suwayomi(s) : builtIn ? new Android() : ready ? new Motor() : null
}
export const resetEngine = () => { current = null }
export const setServer = async s => {
    if (s) await new Suwayomi(s).check()
    if (s) await db.set('local', 'suwayomi', s); else await db.del('local', 'suwayomi')
    current = null
    if (s && onPc) stop().catch(e => console.warn(e))
}
