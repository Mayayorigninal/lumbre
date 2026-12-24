// Secciones del menú lateral. Para añadir una de libros basta una línea con su filtro.
import { native } from '../platform.js'

export const SECTIONS = [
    { id: 'now', icon: 'book', name: 'Leyendo ahora', filter: b => b.opened && b.progress < 0.995 && !b.done, sort: 'opened' },
    { id: 'all', icon: 'books', name: 'Libros y documentos', filter: b => !b.manga },
    { id: 'manga', icon: 'layers', name: 'Manga', view: 'manga' },
    '-',
    { id: 'fav', icon: 'star', name: 'Favoritos', filter: b => b.fav },
    { id: 'todo', icon: 'clock', name: 'Por leer', filter: b => b.todo },
    { id: 'done', icon: 'check', name: 'Leídos', filter: b => b.done },
    '-',
    { id: 'authors', icon: 'user', name: 'Autores', group: b => (b.author ? b.author.split(', ') : ['Autor desconocido']) },
    { id: 'series', icon: 'list', name: 'Series', group: b => (b.series ? [b.series] : []) },
    { id: 'cols', icon: 'layers', name: 'Colecciones', group: b => b.cols ?? [] },
    { id: 'formats', icon: 'file', name: 'Formatos', group: b => [b.format.toUpperCase()] },
    { id: 'folders', icon: 'folder', name: 'Carpetas', group: b => (b.folder ? [b.folder] : []) },
    ...native ? ['-', { id: 'downloads', icon: 'save', name: 'Descargas', view: 'files' }, { id: 'files', icon: 'folder', name: 'Explorar archivos', view: 'files' }] : [],
    '-',
    { id: 'quotes', icon: 'quote', name: 'Citas y notas', view: 'quotes' },
    { id: 'words', icon: 'dict', name: 'Diccionario', view: 'words' },
    { id: 'places', icon: 'cloud', name: 'Dispositivo y nube', view: 'places' },
    { id: 'sync', icon: 'sync', name: 'Sincronización', view: 'sync' },
    { id: 'kids', icon: 'star', name: 'Modo niños', view: 'kids' },
    { id: 'trash', icon: 'trash', name: 'Papelera', trash: true, filter: () => true },
    { id: 'settings', icon: 'gear', name: 'Ajustes', view: 'settings' },
]
export const SORTS = {
    opened: ['Última lectura', (a, b) => (b.opened ?? 0) - (a.opened ?? 0) || b.added - a.added],
    added: ['Fecha de incorporación', (a, b) => b.added - a.added],
    title: ['Título', (a, b) => a.title.localeCompare(b.title, 'es', { numeric: true })],
    author: ['Autor', (a, b) => (a.author || '\uffff').localeCompare(b.author || '\uffff', 'es') || a.title.localeCompare(b.title, 'es', { numeric: true })],
    format: ['Formato', (a, b) => a.format.localeCompare(b.format) || a.title.localeCompare(b.title, 'es')],
    size: ['Tamaño', (a, b) => b.size - a.size],
}
