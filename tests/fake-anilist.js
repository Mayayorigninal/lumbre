// AniList de mentira: responde a lo que pide app/js/manga/anilist.js. `list` es la lista del usuario.
export const fakeAniList = win => {
    const real = win.fetch.bind(win), list = new Map(), saves = []
    const state = { expired: false }
    const MEDIA = [
        { id: 11, title: { romaji: 'Kami no Ken', english: 'La espada de papel', native: null }, synonyms: [], chapters: 6, startDate: { year: 2020 } },
        { id: 12, title: { romaji: 'La espada de papel: Gaiden', english: null, native: null }, synonyms: [], chapters: null, startDate: { year: 2022 } },
    ]
    const answer = (q, v) => {
        if (q.includes('Viewer')) return { Viewer: { id: 7, name: 'prueba' } }
        if (q.includes('Page(')) return { Page: { media: /espada/i.test(v.s) ? MEDIA : [] } }
        if (q.includes('MediaListCollection')) { const entries = [...list].map(([mediaId, e]) => ({ mediaId, ...e })); return { MediaListCollection: { lists: [{ entries }, { entries }] } } }
        if (q.includes('SaveMediaListEntry')) { list.set(v.m, { progress: v.p, status: v.s }); saves.push([v.m, v.p, v.s]); return { SaveMediaListEntry: { progress: v.p, media: { chapters: MEDIA.find(m => m.id === v.m).chapters } } } }
    }
    win.fetch = async (url, o) => {
        if (!String(url).startsWith('https://graphql.anilist.co')) return real(url, o)
        const { query, variables } = JSON.parse(o.body)
        const ok = o.headers.Authorization === 'Bearer codigo-de-prueba' && !state.expired
        return new win.Response(JSON.stringify(ok ? { data: answer(query, variables) } : { errors: [{ message: 'Invalid token', status: 400 }] }), { status: ok ? 200 : 400 })
    }
    return { list, saves, state }
}
