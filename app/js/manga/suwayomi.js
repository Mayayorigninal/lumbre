// Motor de manga: un servidor Suwayomi (https://github.com/Suwayomi/Suwayomi-Server), en este equipo o en la red.
import { http } from '../platform.js'

const q = JSON.stringify // las cadenas de GraphQL se escriben como las de JSON
const STATUS = { ONGOING: 'En publicación', COMPLETED: 'Terminado', LICENSED: 'Con licencia', PUBLISHING_FINISHED: 'Publicación terminada', CANCELLED: 'Cancelado', ON_HIATUS: 'En pausa' }
const EXT = 'pkgName name lang versionName contentWarning isInstalled hasUpdate isObsolete iconUrl storeIndexUrl'
const b64 = s => btoa(String.fromCharCode(...new TextEncoder().encode(s)))

// ---- Filtros y ajustes de las fuentes. Cada tipo da un `default` distinto y GraphQL exige pedirlo con otro nombre ----

const FILTER = 't:__typename ...on HeaderFilter{name} ...on SeparatorFilter{name} ...on SelectFilter{name values select:default} ...on TextFilter{name text:default} ...on CheckBoxFilter{name check:default} ...on TriStateFilter{name tri:default} ...on SortFilter{name values sort:default{index ascending}}'
const TRI = ['IGNORE', 'INCLUDE', 'EXCLUDE']
const filterOf = f => {
    const type = { HeaderFilter: 'header', SeparatorFilter: 'separator', SelectFilter: 'select', TextFilter: 'text', CheckBoxFilter: 'check', TriStateFilter: 'tri', SortFilter: 'sort', GroupFilter: 'group' }[f.t]
    return { type, name: f.name, ...f.values && { values: f.values }, ...type === 'group' ? { filters: f.filters.map(filterOf) } : { value: type === 'tri' ? TRI.indexOf(f.tri) : f[type] } }
}
const change = ({ at: [i, ...rest], type, value }) => `{position:${i},${rest.length ? `groupChange:${change({ at: rest, type, value })}`
    : { select: () => `selectState:${value}`, text: () => `textState:${q(value)}`, check: () => `checkBoxState:${value}`, tri: () => `triState:${TRI[value]}`, sort: () => `sortState:{index:${value.index},ascending:${value.ascending}}` }[type]()}}`
const COMMON = 'title summary visible enabled'
const PREF = `t:__typename ...on SwitchPreference{${COMMON} check:currentValue off:default} ...on CheckBoxPreference{${COMMON} check:currentValue off:default} ...on EditTextPreference{${COMMON} one:currentValue} ...on ListPreference{${COMMON} one:currentValue entries entryValues} ...on MultiSelectListPreference{${COMMON} many:currentValue entries entryValues}`
const PREFS = { SwitchPreference: ['check', 'switchState'], CheckBoxPreference: ['check', 'checkBoxState'], EditTextPreference: ['text', 'editTextState'], ListPreference: ['select', 'listState'], MultiSelectListPreference: ['multi', 'multiSelectState'] }
const prefsOf = list => list.map((p, at) => {
    const [type, kind] = PREFS[p.t]
    return { at, type, kind, visible: p.visible, title: p.title ?? '', summary: p.summary ?? '', enabled: p.enabled, value: type === 'check' ? p.check ?? p.off : type === 'multi' ? p.many ?? [] : p.one, values: p.entryValues, names: p.entries }
}).filter(p => p.visible)

export class Suwayomi {
    #ids = new Map() // «fuente:dirección» → número que le da este servidor
    constructor({ url, user, pass }) {
        this.connect({ url, user, pass })
    }
    connect({ url, user, pass }) {
        this.base = url.replace(/\/+$/, '')
        this.auth = user ? { Authorization: `Basic ${b64(`${user}:${pass}`)}` } : {}
    }
    // Lo que cambia en el motor propio (motor.js): encenderlo antes de cada petición y saber si se cerró
    async open() {}
    close() {}
    async lost() { return false }
    async #request(method, path, body, again) {
        await this.open()
        let r, error
        try {
            r = await http(method, this.base + path, { headers: { ...this.auth, ...body ? { 'Content-Type': 'application/json' } : {} }, body })
        } catch (e) { console.warn(e); error = e } finally { this.close() }
        if (error) {
            if (!again && await this.lost()) return this.#request(method, path, body, true)
            throw new Error(this.away ?? `Suwayomi no responde en ${this.base}. Comprueba que está abierto.`)
        }
        if (r.status === 401) throw new Error('Suwayomi pide un usuario y una contraseña correctos')
        if (r.status >= 400) throw new Error(`Suwayomi respondió con el error ${r.status}`)
        return r.bytes
    }
    async #gql(query) {
        const text = new TextDecoder().decode(await this.#request('POST', '/api/graphql', JSON.stringify({ query })))
        let r
        try { r = JSON.parse(text) } catch { throw new Error(`En ${this.base} no hay un servidor Suwayomi`) }
        if (r.errors?.length) throw new Error(r.errors[0].message.replace(/^Exception while fetching data \(.*?\) : /, ''))
        return r.data
    }
    async check() { return (await this.#gql('{aboutServer{name version}}')).aboutServer }

    async repos() {
        const { extensionStores: { nodes } } = await this.#gql('{extensionStores{nodes{indexUrl name contactWebsite signingKey}}}')
        return nodes.map(s => ({ url: s.indexUrl, name: s.name, web: s.contactWebsite, key: s.signingKey }))
    }
    addRepo(url) { return this.#gql(`mutation{addExtensionStore(input:{indexUrl:${q(url)}}){extensionStore{name}}}`) }
    removeRepo(url) { return this.#gql(`mutation{removeExtensionStore(input:{indexUrl:${q(url)}}){extensionStore{name}}}`) }

    async extensions(refresh) {
        const list = refresh ? (await this.#gql(`mutation{fetchExtensions(input:{}){extensions{${EXT}}}}`)).fetchExtensions.extensions
            : (await this.#gql(`{extensions{nodes{${EXT}}}}`)).extensions.nodes
        return list.map(e => ({ id: e.pkgName, name: e.name, lang: e.lang, version: e.versionName, nsfw: e.contentWarning !== 'SAFE', installed: e.isInstalled, update: e.hasUpdate, obsolete: e.isObsolete, icon: e.iconUrl, repo: e.storeIndexUrl }))
    }
    async install(id) {
        const { extension } = (await this.#gql(`{extension(pkgName:${q(id)}){isInstalled}}`))
        await this.#gql(`mutation{updateExtension(input:{id:${q(id)},patch:{${extension.isInstalled ? 'update' : 'install'}:true}}){extension{isInstalled}}}`)
    }
    uninstall(id) { return this.#gql(`mutation{updateExtension(input:{id:${q(id)},patch:{uninstall:true}}){extension{isInstalled}}}`) }

    async sources() {
        const { sources: { nodes } } = await this.#gql('{sources{nodes{id name lang supportsLatest isConfigurable contentWarning iconUrl}}}')
        // la fuente 0 es la carpeta local del servidor
        return nodes.filter(s => s.id !== '0').map(s => ({ id: s.id, name: s.name, lang: s.lang, latest: s.supportsLatest, config: s.isConfigurable, nsfw: s.contentWarning !== 'SAFE', icon: s.iconUrl }))
    }
    async browse(source, { type, page, query, filters = [] }) {
        const r = (await this.#gql(`mutation{fetchSourceManga(input:{source:${q(source)},type:${type.toUpperCase()},page:${page}${type === 'search' ? `,query:${q(query ?? '')}${filters.length ? `,filters:[${filters.map(change)}]` : ''}` : ''}}){hasNextPage mangas{id url title thumbnailUrl}}}`)).fetchSourceManga
        for (const m of r.mangas) this.#ids.set(`${source}:${m.url}`, m.id)
        return { items: r.mangas.map(m => ({ url: m.url, title: m.title, cover: m.thumbnailUrl })), more: r.hasNextPage }
    }
    async filters(source) { return (await this.#gql(`{source(id:${q(source)}){filters{${FILTER} ...on GroupFilter{name filters{${FILTER}}}}}}`)).source.filters.map(filterOf) }
    async prefs(source) { return prefsOf((await this.#gql(`{source(id:${q(source)}){preferences{${PREF}}}}`)).source.preferences) }
    async setPref(source, { at, kind }, value) {
        return prefsOf((await this.#gql(`mutation{updateSourcePreference(input:{source:${q(source)},change:{position:${at},${kind}:${q(value)}}}){preferences{${PREF}}}}`)).updateSourcePreference.preferences)
    }
    async #id(source, { url, title }) {
        const key = `${source}:${url}`
        if (this.#ids.has(key)) return this.#ids.get(key)
        const { mangas: { nodes } } = await this.#gql(`{mangas(condition:{sourceId:${q(source)},url:${q(url)}}){nodes{id}}}`)
        if (nodes[0]) this.#ids.set(key, nodes[0].id)
        else await this.browse(source, { type: 'search', page: 1, query: title }) // viene de otro dispositivo: este servidor aún no lo conoce
        if (!this.#ids.has(key)) throw new Error(`Suwayomi no encuentra «${title}» en esta fuente`)
        return this.#ids.get(key)
    }
    async details(source, manga) {
        const id = await this.#id(source, manga)
        const { manga: m, chapters } = (await this.#gql(`mutation{fetchMangaAndChapters(input:{id:${id},fetchManga:true,fetchChapters:true}){manga{title author artist description genre status thumbnailUrl} chapters{id url name chapterNumber uploadDate scanlator sourceOrder}}}`)).fetchMangaAndChapters
        chapters.sort((a, b) => b.sourceOrder - a.sourceOrder)
        for (const c of chapters) this.#ids.set(`${source}:${manga.url}#${c.url}`, c.id)
        return { title: m.title, author: m.author, artist: m.artist, description: m.description, genres: m.genre, status: STATUS[m.status], cover: m.thumbnailUrl,
            chapters: chapters.map(c => ({ url: c.url, name: c.name, number: c.chapterNumber, date: +c.uploadDate || 0, group: c.scanlator })) }
    }
    async chapter(source, manga, chapter) {
        const key = `${source}:${manga.url}#${chapter.url}`
        if (!this.#ids.has(key)) await this.details(source, manga)
        const id = this.#ids.get(key)
        if (id == null) throw new Error('Este capítulo ya no está en la fuente')
        // el servidor solo entrega como CBZ lo que ya ha descargado: aquí se piden las páginas y se empaquetan
        const { pages } = (await this.#gql(`mutation{fetchChapterPages(input:{chapterId:${id}}){pages}}`)).fetchChapterPages
        if (!pages.length) throw new Error('La fuente no devolvió ninguna página')
        const { zipPages } = await import('./cbz.js')
        return zipPages(pages.length, i => this.#request('GET', pages[i]))
    }
    async image(ref) { if (ref.startsWith('cover ')) throw new Error('portada de otro motor'); // la apuntó Android o una copia de Mihon; se renueva al actualizar el manga
        return new Blob([await this.#request('GET', ref)]) }
}
