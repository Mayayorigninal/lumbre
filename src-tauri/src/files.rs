//! Archivos del dispositivo: explorar, buscar libros y organizarlos.
//!
//! La interfaz solo alcanza lo que cuelga de `storage_roots`, solo ve carpetas y libros, y solo
//! puede cambiar o borrar libros y carpetas vacías. Nada se sobrescribe.
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::{
    fs, io::{self, Read},
    path::{Path, PathBuf},
    time::UNIX_EPOCH,
};
use tauri::{ipc::Response, AppHandle, Manager};

const BOOKS: &[&str] = &[
    "epub", "pdf", "mobi", "prc", "azw", "azw3", "kf8", "fb2", "fbz", "djvu", "djv", "cbz", "cbr", "cb7", "cbt", "docx", "doc", "odt", "rtf", "chm",
];
/// Se ven al explorar, pero una búsqueda automática no los propone: casi nunca son libros.
const TEXTS: &[&str] = &["txt", "text", "md", "markdown", "html", "htm", "xhtml"];
/// Más allá de esto la vista web podría quedarse sin memoria.
const MAX: u64 = 500 << 20;

type Res<T> = Result<T, String>;

#[derive(Serialize)]
pub struct Root {
    id: String,
    name: String,
    path: PathBuf,
}
#[derive(Serialize)]
pub struct Item {
    name: String,
    path: PathBuf,
    dir: bool,
    size: u64,
    time: u64,
}

fn say(e: io::Error) -> String {
    match e.kind() {
        io::ErrorKind::NotFound => "Ya no existe".into(),
        io::ErrorKind::PermissionDenied => "El sistema no permite acceder aquí".into(),
        io::ErrorKind::AlreadyExists => "Ya hay otro con ese nombre".into(),
        io::ErrorKind::DirectoryNotEmpty => "La carpeta no está vacía".into(),
        _ => e.to_string(),
    }
}
fn ext(p: &Path) -> String {
    let name = p.file_name().unwrap_or_default().to_string_lossy().to_lowercase();
    if name.ends_with(".fb2.zip") {
        return "fbz".into();
    }
    p.extension().unwrap_or_default().to_string_lossy().to_lowercase()
}
fn is_book(p: &Path, texts: bool) -> bool {
    let e = ext(p);
    BOOKS.contains(&e.as_str()) || (texts && TEXTS.contains(&e.as_str()))
}
/// `canonicalize` de Windows añade `\\?\`, que confunde a la persona y a otras funciones.
fn real(p: &Path) -> io::Result<PathBuf> {
    let c = fs::canonicalize(p)?;
    #[cfg(windows)]
    if let Some(s) = c.to_str().and_then(|s| s.strip_prefix(r"\\?\")).filter(|s| !s.starts_with("UNC")) {
        return Ok(s.into());
    }
    Ok(c)
}
fn hidden(name: &str, meta: &fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if meta.file_attributes() & 0x6 != 0 {
            return true; // oculto o de sistema
        }
    }
    let _ = meta;
    name.starts_with('.') || name.starts_with('$')
}
fn item(path: PathBuf, meta: &fs::Metadata) -> Item {
    Item {
        name: path.file_name().unwrap_or_default().to_string_lossy().into_owned(),
        dir: meta.is_dir(),
        size: if meta.is_dir() { 0 } else { meta.len() },
        time: meta.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_millis() as u64),
        path,
    }
}

async fn roots(app: &AppHandle) -> Res<Vec<Root>> {
    let mut out: Vec<Root> = Vec::new();
    #[cfg(target_os = "android")]
    for v in app.state::<tauri_plugin_almacenamiento::Almacenamiento<tauri::Wry>>().volumes().await? {
        let path = PathBuf::from(v.path);
        if out.is_empty() {
            out.push(Root { id: "downloads".into(), name: "Descargas".into(), path: path.join("Download") });
        }
        out.push(Root { id: "volume".into(), name: v.name, path });
    }
    #[cfg(not(target_os = "android"))]
    {
        let p = app.path();
        for (id, name, dir) in [
            ("downloads", "Descargas", p.download_dir()),
            ("documents", "Documentos", p.document_dir()),
            ("desktop", "Escritorio", p.desktop_dir()),
            ("home", "Carpeta personal", p.home_dir()),
        ] {
            if let Some(path) = dir.ok().filter(|d| d.is_dir()) {
                out.push(Root { id: id.into(), name: name.into(), path });
            }
        }
        #[cfg(windows)]
        for c in b'A'..=b'Z' {
            let path = PathBuf::from(format!("{}:\\", c as char));
            if path.is_dir() {
                out.push(Root { id: "volume".into(), name: format!("Disco {}:", c as char), path });
            }
        }
        #[cfg(target_os = "linux")]
        {
            let user = std::env::var("USER").unwrap_or_default();
            for base in [format!("/media/{user}"), format!("/run/media/{user}"), "/mnt".into()] {
                for e in fs::read_dir(base).into_iter().flatten().flatten().filter(|e| e.path().is_dir()) {
                    out.push(Root { id: "volume".into(), name: e.file_name().to_string_lossy().into_owned(), path: e.path() });
                }
            }
        }
    }
    Ok(out)
}
/// Raíces permitidas, resueltas. Así un enlace simbólico no puede llevar fuera de ellas.
async fn bounds(app: &AppHandle) -> Res<Vec<PathBuf>> {
    Ok(roots(app).await?.iter().filter_map(|r| real(&r.path).ok()).collect())
}
fn inside(path: &str, bounds: &[PathBuf]) -> Res<PathBuf> {
    let p = real(Path::new(path)).map_err(say)?;
    if bounds.iter().any(|b| p.starts_with(b)) { Ok(p) } else { Err("Fuera de las carpetas permitidas".into()) }
}
fn book(path: &str, bounds: &[PathBuf]) -> Res<PathBuf> {
    let p = inside(path, bounds)?;
    if p.is_file() && is_book(&p, true) { Ok(p) } else { Err("No es un libro".into()) }
}
/// Libro o carpeta que se puede cambiar: nunca una de las raíces ni algo que las contenga.
fn movable(path: &str, bounds: &[PathBuf]) -> Res<PathBuf> {
    let p = inside(path, bounds)?;
    if p.is_dir() {
        if bounds.iter().any(|b| b.starts_with(&p)) || hidden(&p.file_name().unwrap_or_default().to_string_lossy(), &p.metadata().map_err(say)?) {
            return Err("Esta carpeta no se puede cambiar".into());
        }
        return Ok(p);
    }
    book(path, bounds)
}
fn clean_name(name: &str) -> Res<&str> {
    let n = name.trim().trim_end_matches('.');
    if n.is_empty() || n.starts_with('.') || n.len() > 200 || n.chars().any(|c| c.is_control() || r#"/\:*?"<>|"#.contains(c)) {
        return Err(r#"El nombre no puede estar vacío, empezar por punto ni llevar / \ : * ? " < > |"#.into());
    }
    Ok(n)
}
fn move_file(from: &Path, to: &Path) -> Res<()> {
    // en Windows y Android, cambiar solo mayúsculas apunta al mismo archivo
    let same = real(to).is_ok_and(|t| real(from).is_ok_and(|f| f == t));
    if to.exists() && !same {
        return Err("Ya hay otro con ese nombre".into());
    }
    let Err(e) = fs::rename(from, to) else { return Ok(()) };
    if e.kind() != io::ErrorKind::CrossesDevices || !from.is_file() {
        return Err(if from.is_dir() && e.kind() == io::ErrorKind::CrossesDevices { "Las carpetas no se pueden mover a otro disco".into() } else { say(e) });
    }
    // a otro disco: copiar, comprobar y solo entonces quitar el original
    let done = fs::copy(from, to).and_then(|_| Ok(sha(from)? == sha(to)?));
    if !matches!(done, Ok(true)) {
        let _ = fs::remove_file(to);
        return Err(done.err().map_or("La copia llegó dañada".into(), say));
    }
    fs::remove_file(from).map_err(say)
}
fn sha(path: &Path) -> io::Result<String> {
    let (mut f, mut h, mut buf) = (fs::File::open(path)?, Sha256::new(), vec![0; 1 << 16]);
    loop {
        match f.read(&mut buf)? {
            0 => break,
            n => h.update(&buf[..n]),
        }
    }
    Ok(h.finalize().iter().map(|b| format!("{b:02x}")).collect())
}
fn list(dir: &Path) -> Res<Vec<Item>> {
    let mut out = Vec::new();
    for e in fs::read_dir(dir).map_err(say)?.flatten() {
        let (path, Ok(meta)) = (e.path(), e.metadata()) else { continue };
        if !hidden(&e.file_name().to_string_lossy(), &meta) && (meta.is_dir() || (meta.is_file() && is_book(&path, true))) {
            out.push(item(path, &meta));
        }
    }
    Ok(out)
}
fn scan(dir: &Path, depth: u8, out: &mut Vec<Item>) {
    for e in fs::read_dir(dir).into_iter().flatten().flatten() {
        // `metadata` de una entrada no sigue enlaces, así que no hay bucles
        let (path, name, Ok(meta)) = (e.path(), e.file_name().to_string_lossy().into_owned(), e.metadata()) else { continue };
        if hidden(&name, &meta) {
            continue;
        }
        if meta.is_dir() {
            if depth > 0 && !matches!(name.as_str(), "Android" | "node_modules" | "AppData" | "Windows" | "Program Files" | "Program Files (x86)" | "ProgramData") {
                scan(&path, depth - 1, out);
            }
        } else if meta.is_file() && (1..=MAX).contains(&meta.len()) && is_book(&path, false) {
            out.push(item(path, &meta));
        }
    }
}
async fn blocking<T: Send + 'static>(f: impl FnOnce() -> Res<T> + Send + 'static) -> Res<T> {
    tauri::async_runtime::spawn_blocking(f).await.map_err(|e| e.to_string())?
}

/// Si la app puede ver los archivos. Con `ask`, lo pide.
#[tauri::command]
pub async fn storage_access(app: AppHandle, ask: bool) -> Res<bool> {
    #[cfg(target_os = "android")]
    {
        let s = app.state::<tauri_plugin_almacenamiento::Almacenamiento<tauri::Wry>>();
        return if ask { s.request().await } else { s.granted().await };
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, ask);
        Ok(true)
    }
}
#[tauri::command]
pub async fn storage_roots(app: AppHandle) -> Res<Vec<Root>> {
    roots(&app).await
}
#[tauri::command]
pub async fn list_dir(app: AppHandle, path: String) -> Res<Vec<Item>> {
    let dir = inside(&path, &bounds(&app).await?)?;
    blocking(move || list(&dir)).await
}
#[tauri::command]
pub async fn scan_books(app: AppHandle, paths: Vec<String>) -> Res<Vec<Item>> {
    let b = bounds(&app).await?;
    blocking(move || {
        let mut out = Vec::new();
        for p in paths {
            // una carpeta que ya no está no debe impedir mirar las demás
            if let Ok(dir) = inside(&p, &b) {
                scan(&dir, 12, &mut out);
            }
        }
        out.sort_by(|a, b| a.path.cmp(&b.path));
        out.dedup_by(|a, b| a.path == b.path);
        Ok(out)
    })
    .await
}
#[tauri::command]
pub async fn book_info(app: AppHandle, path: String) -> Res<Option<Item>> {
    let b = bounds(&app).await?;
    Ok(book(&path, &b).ok().and_then(|p| p.metadata().ok().map(|m| item(p, &m))))
}
#[tauri::command]
pub async fn hash_book(app: AppHandle, path: String) -> Res<String> {
    let p = book(&path, &bounds(&app).await?)?;
    blocking(move || sha(&p).map_err(say)).await
}
#[tauri::command]
pub async fn read_book(app: AppHandle, path: String) -> Res<Response> {
    let p = book(&path, &bounds(&app).await?)?;
    blocking(move || {
        if p.metadata().map_err(say)?.len() > MAX {
            return Err("El archivo supera los 500 MB".into());
        }
        fs::read(p).map(Response::new).map_err(say)
    })
    .await
}
#[tauri::command]
pub async fn make_dir(app: AppHandle, parent: String, name: String) -> Res<PathBuf> {
    let p = inside(&parent, &bounds(&app).await?)?.join(clean_name(&name)?);
    fs::create_dir(&p).map_err(say)?;
    Ok(p)
}
/// Cambia el nombre. En los libros `name` va sin extensión, que no cambia.
#[tauri::command]
pub async fn rename_item(app: AppHandle, path: String, name: String) -> Res<PathBuf> {
    let p = movable(&path, &bounds(&app).await?)?;
    let to = p.with_file_name(new_name(&p, &name)?);
    blocking(move || move_file(&p, &to).map(|_| to)).await
}
fn new_name(p: &Path, name: &str) -> Res<String> {
    let n = clean_name(name)?;
    let old = p.file_name().unwrap_or_default().to_string_lossy();
    let dot = if p.is_dir() { None } else if ext(p) == "fbz" && old.to_lowercase().ends_with(".fb2.zip") { Some(old.len() - 8) } else { old.rfind('.') };
    Ok(dot.map_or(n.to_string(), |i| format!("{n}{}", &old[i..])))
}
#[tauri::command]
pub async fn move_item(app: AppHandle, path: String, dir: String) -> Res<PathBuf> {
    let b = bounds(&app).await?;
    let (p, dir) = (movable(&path, &b)?, inside(&dir, &b)?);
    if !dir.is_dir() || dir.starts_with(&p) {
        return Err("No se puede mover ahí".into());
    }
    let to = dir.join(p.file_name().unwrap_or_default());
    blocking(move || move_file(&p, &to).map(|_| to)).await
}
/// Borra un libro (a la papelera del sistema, salvo en Android, que no tiene) o una carpeta vacía.
#[tauri::command]
pub async fn delete_item(app: AppHandle, path: String) -> Res<()> {
    let p = movable(&path, &bounds(&app).await?)?;
    blocking(move || {
        if p.is_dir() {
            return fs::remove_dir(&p).map_err(say);
        }
        #[cfg(target_os = "android")]
        return fs::remove_file(&p).map_err(say);
        #[cfg(not(target_os = "android"))]
        trash::delete(&p).map_err(|_| "No se pudo enviar a la papelera".to_string())
    })
    .await
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("lumbre-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        fs::create_dir_all(&d).unwrap();
        real(&d).unwrap()
    }
    fn s(p: &Path) -> &str {
        p.to_str().unwrap()
    }

    #[test]
    fn busca_libros_y_se_salta_lo_demas() {
        let d = tmp("busca");
        for f in ["a.epub", "b.TXT", "c.exe", "sub/c.PDF", ".oculta/d.pdf", "Android/e.pdf", "sub/f.fb2.zip", "sub/g.zip"] {
            fs::create_dir_all(d.join(f).parent().unwrap()).unwrap();
            fs::write(d.join(f), "x").unwrap();
        }
        fs::write(d.join("vacio.epub"), "").unwrap();
        let mut out = vec![];
        scan(&d, 12, &mut out);
        let mut names: Vec<_> = out.iter().map(|i| i.name.as_str()).collect();
        names.sort();
        assert_eq!(names, ["a.epub", "c.PDF", "f.fb2.zip"]);
        let mut seen: Vec<_> = list(&d).unwrap().into_iter().map(|i| i.name).collect();
        seen.sort();
        assert_eq!(seen, ["Android", "a.epub", "b.TXT", "sub", "vacio.epub"]);
        fs::remove_dir_all(d).unwrap();
    }

    #[test]
    fn no_sale_de_las_raices_ni_toca_lo_que_no_es_libro() {
        let d = tmp("raices");
        fs::create_dir_all(d.join("raiz/dentro")).unwrap();
        fs::write(d.join("fuera.epub"), "x").unwrap();
        fs::write(d.join("raiz/clave.key"), "x").unwrap();
        fs::write(d.join("raiz/l.epub"), "x").unwrap();
        let b = vec![d.join("raiz")];
        assert!(inside(s(&d.join("raiz/../fuera.epub")), &b).is_err());
        assert!(book(s(&d.join("raiz/clave.key")), &b).is_err());
        assert!(movable(s(&d.join("raiz/clave.key")), &b).is_err());
        assert!(movable(s(&d.join("raiz")), &b).is_err());
        assert!(movable(s(&d.join("raiz/l.epub")), &b).is_ok());
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(d.join("fuera.epub"), d.join("raiz/enlace.epub")).unwrap();
            assert!(book(s(&d.join("raiz/enlace.epub")), &b).is_err());
        }
        fs::remove_dir_all(d).unwrap();
    }

    #[test]
    fn renombra_y_mueve_sin_pisar() {
        let d = tmp("mueve");
        for f in ["uno.epub", "dos.epub", "tres.fb2.zip"] {
            fs::write(d.join(f), f).unwrap();
        }
        assert_eq!(new_name(&d.join("uno.epub"), " Otro v1.5 ").unwrap(), "Otro v1.5.epub");
        assert_eq!(new_name(&d.join("tres.fb2.zip"), "T").unwrap(), "T.fb2.zip");
        for bad in ["", "..", "a/b", "a\\b", ".oculto", "a:b"] {
            assert!(clean_name(bad).is_err(), "{bad}");
        }
        assert!(move_file(&d.join("uno.epub"), &d.join("dos.epub")).is_err());
        assert_eq!(fs::read_to_string(d.join("dos.epub")).unwrap(), "dos.epub");
        move_file(&d.join("uno.epub"), &d.join("UNO.epub")).unwrap();
        assert!(list(&d).unwrap().iter().any(|i| i.name == "UNO.epub"));
        assert_eq!(sha(&d.join("dos.epub")).unwrap().len(), 64);
        fs::remove_dir_all(d).unwrap();
    }
}
