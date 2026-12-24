// Un «dispositivo» aislado: los módulos reales de la app con su propia base de datos.
import '/js/compat.js'
import * as db from '/js/db.js'
import * as books from '/js/library/books.js'
import * as formats from '/js/formats.js'
import * as engine from '/js/sync/engine.js'
import * as cloud from '/js/sync/cloud.js'
import * as backup from '/js/sync/backup.js'
import * as dictionary from '/js/dictionary.js'
import { WebDAV } from '/js/sync/webdav.js'
// los archivos deben nacer en este marco: algunas librerías comprueban su tipo con instanceof
const sample = async n => new File([await (await fetch(`samples/${encodeURIComponent(n)}`)).blob()], n)
import * as drive from '/js/sync/drive.js'
import { Suwayomi } from '/js/manga/suwayomi.js'
import * as mihon from '/js/manga/mihon.js'
import * as anilist from '/js/manga/anilist.js'
import * as cats from '/js/manga/cats.js'
import * as hide from '/js/manga/hide.js'
import { prefs } from '/js/prefs.js'
import * as migrate from '/js/manga/migrate.js'
import * as update from '/js/manga/update.js'
import * as motor from '/js/manga/motor.js'
import * as mangaEngine from '/js/manga/engine.js'
import { saveLocal } from '/js/prefs.js'
import { editable, changes } from '/js/manga/filters.js'
window.L = { win: window, motor, mangaEngine, saveLocal, cats, hide, prefs, migrate, update, refresh: update.refresh, filters: { editable, changes }, mihon, cloud, Suwayomi, anilist, drive, sample, db, books, formats, engine, backup, dictionary, WebDAV }
parent.postMessage('listo', '*')
