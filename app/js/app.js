// Arranque.
import './compat.js'
import { loadPrefs } from './prefs.js'
import { loadUserFonts } from './themes.js'
import { initLibrary, importAndReport } from './library/library.js'
import { openReader, onBookEnd } from './reader/reader.js'
import { nextChapter, initManga } from './manga/view.js'
import { initSync } from './sync/view.js'
import { openedFiles, onOpened } from './platform.js'
import { initFinder } from './library/explorer.js'
import { toast } from './ui.js'

await loadPrefs()
await loadUserFonts()
await initLibrary(openReader)
onBookEnd(nextChapter)
initManga()
navigator.storage?.persist?.().catch(() => {})
initSync()

// «Abrir con…»: uno detrás de otro, por si llegan varios seguidos
let queue = Promise.resolve()
const receive = () => queue = queue.then(async () => {
    const { files, failed } = await openedFiles()
    if (failed.length) toast(failed[0], 6000)
    if (!files.length) return false
    const r = await importAndReport(files)
    const b = r?.added[0] ?? r?.added.dup
    if (files.length === 1 && b) await openReader(b.id)
    return true
}).catch(e => (console.error(e), false))
onOpened(receive)
if (!await receive()) initFinder().catch(e => console.error(e))
