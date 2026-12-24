// Motor de manga incluido en Android: piezas de Mihon cargadas aparte (ver src-tauri/mihon).
import { invoke, bytesOf } from '../platform.js'

const call = async (method, args = {}) => JSON.parse(await invoke('manga_call', { method, args: JSON.stringify(args) }))
const file = async (method, args) => new Blob([bytesOf(await invoke('manga_file', { method, args: JSON.stringify(args) }))])

export class Android {
    check() { return call('check') }
    repos() { return call('repos') }
    addRepo(url) { return call('addRepo', { url }) }
    removeRepo(url) { return call('removeRepo', { url }) }
    extensions(refresh) { return call('extensions', { refresh: !!refresh }) }
    install(id) { return call('install', { id }) }
    uninstall(id) { return call('uninstall', { id }) }
    sources() { return call('sources') }
    browse(source, { type, page, query = '', filters = [] }) { return call('browse', { source, type, page, query, filters }) }
    filters(source) { return call('filters', { source }) }
    prefs(source) { return call('prefs', { source }) }
    setPref(source, { at, title }, value) { return call('setPref', { source, at, title, value }) }
    details(source, { url, title, memo }) { return call('details', { source, url, title, memo }) }
    chapter(source, manga, { url, name, memo }) { return file('chapter', { source, manga: manga.url, url, name, memo }) }
    image(ref) { return file('image', { ref }) }
}
