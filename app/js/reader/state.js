// Lo que comparten los módulos del lector mientras hay un libro abierto.
/** @type {{book:object, view:HTMLElement, doc:object, fixed:boolean, comic:boolean, anns:object[], loc:object, root:HTMLElement, close:Function, refresh:Function}} */
export const R = {}
export const contents = () => R.view?.renderer?.getContents?.() ?? []
/** Rectángulo de un rango del libro en coordenadas de la ventana. */
export const toWindow = (rect, doc) => {
    const f = doc.defaultView?.frameElement
    if (!f) return rect
    const o = f.getBoundingClientRect(), k = o.width / (f.offsetWidth || 1)
    return { left: o.left + rect.left * k, top: o.top + rect.top * k, right: o.left + rect.right * k, bottom: o.top + rect.bottom * k }
}
export const wait = ms => new Promise(ok => setTimeout(ok, ms))
