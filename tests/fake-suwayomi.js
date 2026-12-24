// Suwayomi de mentira para las pruebas: responde a lo que pide app/js/manga/suwayomi.js, con páginas dibujadas aquí.
export const SUWAYOMI = 'http://suwayomi.test'
export const fakeSuwayomi = win => {
    const real = win.fetch.bind(win), calls = []
    const state = { repos: [], installed: false, chapters: 3, pages: 3, down: false, tall: false, second: false, prefs: [false, '', 'a'] }
    const EXT = () => ({ pkgName: 'prueba.fuente', name: 'Fuente de prueba', lang: 'es', versionName: '1.6.1', contentWarning: 'SAFE', isInstalled: state.installed, hasUpdate: false, isObsolete: false, iconUrl: '/icon', storeIndexUrl: state.repos[0] })
    const MANGA = [1, 2].map(id => ({ id, url: `/m/${id}`, title: id === 1 ? 'La espada de papel' : 'Otra historia', thumbnailUrl: `/thumb/${id}`, author: 'Autora', artist: 'Autora', description: 'Una sinopsis.', genre: ['Aventura'], status: 'ONGOING' }))
    const chapters = () => Array.from({ length: state.chapters }, (_, i) => ({ id: i + 1, url: `/c/${i + 1}`, name: `Capítulo ${i + 1}`, chapterNumber: i + 1, uploadDate: '1700000000000', scanlator: null, sourceOrder: i + 1 }))
    const answer = q => {
        if (q.includes('aboutServer')) return { aboutServer: { name: 'Suwayomi', version: 'x' } }
        if (q.includes('addExtensionStore')) { state.repos.push(/indexUrl:"(.*?)"/.exec(q)[1]); return { addExtensionStore: {} } }
        if (q.includes('removeExtensionStore')) { state.repos.pop(); return { removeExtensionStore: {} } }
        if (q.includes('extensionStores')) return { extensionStores: { nodes: state.repos.map(indexUrl => ({ indexUrl, name: 'Repo de prueba', contactWebsite: '', signingKey: 'x' })) } }
        if (q.includes('fetchExtensions')) return { fetchExtensions: { extensions: state.repos.length ? [EXT()] : [] } }
        if (q.includes('updateExtension')) { state.installed = q.includes('{install:true'); return { updateExtension: {} } }
        if (q.includes('{extension(')) return { extension: EXT() }
        if (q.includes('{extensions{')) return { extensions: { nodes: state.repos.length ? [EXT()] : [] } }
        if (q.includes('{sources{')) return { sources: { nodes: state.installed ? [{ id: '9007199254740993', name: 'Fuente de prueba', lang: 'es', supportsLatest: true, isConfigurable: true, contentWarning: 'SAFE', iconUrl: '/icon' }, ...state.second ? [{ id: '7', name: 'Segunda fuente', lang: 'es', supportsLatest: false, isConfigurable: false, contentWarning: 'SAFE', iconUrl: '/icon' }] : []] : [] } }
        if (q.includes('{filters{')) return { source: { filters: [{ t: 'HeaderFilter', name: 'Aviso' }, { t: 'SelectFilter', name: 'Estado', values: ['Todos', 'Abierto'], select: 0 }, { t: 'SortFilter', name: 'Orden', values: ['Título', 'Fecha'], sort: { index: 0, ascending: true } },
            { t: 'GroupFilter', name: 'Géneros', filters: ['Acción', 'Drama', 'Humor', 'Misterio'].map(name => ({ t: 'TriStateFilter', name, tri: 'IGNORE' })) }] } }
        if (q.includes('preferences{')) {
            const c = /position:(\d).*?State:(.*?)\}/.exec(q)
            if (c) state.prefs[c[1]] = JSON.parse(c[2])
            const base = { summary: null, visible: true, enabled: true }, preferences = [{ ...base, t: 'SwitchPreference', title: 'Mayúsculas', check: state.prefs[0], off: false }, { ...base, t: 'EditTextPreference', title: 'Oculto', visible: false, one: '' }, { ...base, t: 'ListPreference', title: 'Calidad', one: state.prefs[2], entries: ['Alta', 'Baja'], entryValues: ['a', 'b'] }]
            return c ? { updateSourcePreference: { preferences } } : { source: { preferences } }
        }
        if (q.includes('fetchSourceManga')) {
            if (q.includes('filters:')) return { fetchSourceManga: { hasNextPage: false, mangas: [MANGA[1]] } }
            const found = q.includes('SEARCH') ? MANGA.filter(m => m.title.toLowerCase().includes(/query:"(.*?)"/.exec(q)[1].toLowerCase())) : [MANGA[q.includes('page:2') ? 1 : 0]]
            return { fetchSourceManga: { hasNextPage: q.includes('page:1') && q.includes('POPULAR'), mangas: found } }
        }
        if (q.includes('{mangas(')) return { mangas: { nodes: [] } }
        if (q.includes('fetchMangaAndChapters')) return { fetchMangaAndChapters: { manga: MANGA[+/id:(\d)/.exec(q)[1] - 1], chapters: chapters() } }
        if (q.includes('fetchChapterPages')) return { fetchChapterPages: { pages: Array.from({ length: state.pages }, (_, i) => `/page/${/chapterId:(\d+)/.exec(q)[1]}/${i + 1}`) } }
        return null
    }
    const draw = async (text, w, h) => {
        const c = Object.assign(win.document.createElement('canvas'), { width: w, height: h }), x = c.getContext('2d')
        x.fillStyle = '#fff'
        x.fillRect(0, 0, w, h)
        x.strokeRect(20, 20, w - 40, h - 40)
        x.fillStyle = '#123'
        x.font = '60px sans-serif'
        x.fillText(text, 60, 140)
        return new Promise(ok => c.toBlob(ok, 'image/png'))
    }
    win.fetch = async (url, o) => {
        if (!String(url).startsWith(SUWAYOMI)) return real(url, o)
        if (state.down) throw new TypeError('Failed to fetch')
        const path = String(url).slice(SUWAYOMI.length)
        if (path !== '/api/graphql') return new win.Response(await draw(path.replace('/page/', ''), 600, state.tall ? 2400 : 900))
        const { query } = JSON.parse(o.body), data = answer(query)
        calls.push(query)
        return new win.Response(JSON.stringify(data ? { data } : { errors: [{ message: `sin respuesta para ${query}` }] }))
    }
    return { state, calls }
}
