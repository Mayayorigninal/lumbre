use base64::{engine::general_purpose::STANDARD, Engine};
use std::{collections::HashMap, path::PathBuf, sync::Mutex, time::Duration};
use tauri::{ipc::Response, AppHandle, State};
use tauri_plugin_fs::{FilePath, FsExt};

mod background;
mod files;
mod manga;
#[cfg(desktop)]
mod motor;
use tauri::{Emitter, Manager};

/// Libros recibidos con «Abrir con…» o «Compartir», pendientes de leer. La interfaz solo puede leer estos.
#[derive(Default)]
struct Opened(Mutex<Vec<FilePath>>);

struct Http(reqwest::Client);

/// Petición HTTP sin las restricciones CORS del WebView (WebDAV y OAuth las necesitan).
/// Respuesta: longitud de la cabecera JSON (u32 big endian), cabecera y cuerpo.
#[tauri::command]
async fn http_request(
    http: State<'_, Http>,
    method: String,
    url: String,
    headers: HashMap<String, String>,
    body: Option<String>,
) -> Result<Response, String> {
    let method = reqwest::Method::from_bytes(method.as_bytes()).map_err(|e| e.to_string())?;
    let url = reqwest::Url::parse(&url).map_err(|e| e.to_string())?;
    if !matches!(url.scheme(), "http" | "https") {
        return Err("Solo se admiten direcciones http y https".into());
    }
    let mut req = http.0.request(method, url);
    for (k, v) in headers {
        req = req.header(k, v);
    }
    if let Some(b) = body {
        req = req.body(STANDARD.decode(b).map_err(|e| e.to_string())?);
    }
    // `without_url` evita que la dirección acabe en mensajes de error o registros.
    let res = req.send().await.map_err(|e| e.without_url().to_string())?;
    let header = |k: &str| res.headers().get(k).and_then(|v| v.to_str().ok()).map(String::from);
    let head = serde_json::json!({
        "status": res.status().as_u16(),
        "location": header("location"),
        "etag": header("etag"),
    })
    .to_string();
    let bytes = res.bytes().await.map_err(|e| e.without_url().to_string())?;
    let mut out = Vec::with_capacity(bytes.len() + head.len() + 4);
    out.extend_from_slice(&(head.len() as u32).to_be_bytes());
    out.extend_from_slice(head.as_bytes());
    out.extend_from_slice(&bytes);
    Ok(Response::new(out))
}

/// Entrega el siguiente libro pendiente: longitud del nombre (u32 big endian), nombre y contenido.
/// Vacío si no queda ninguno.
#[tauri::command]
async fn next_opened(app: AppHandle, opened: State<'_, Opened>) -> Result<Response, String> {
    let Some(file) = opened.0.lock().unwrap().pop() else { return Ok(Response::new(Vec::new())) };
    let name = match &file {
        FilePath::Path(p) => p.file_name().unwrap_or_default().to_string_lossy().into_owned(),
        FilePath::Url(u) => opened_name(&app, u).await,
    };
    let bytes = tauri::async_runtime::spawn_blocking(move || app.fs().read(file))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| format!("No se pudo leer «{name}»: {e}"))?;
    let mut out = Vec::with_capacity(bytes.len() + name.len() + 4);
    out.extend_from_slice(&(name.len() as u32).to_be_bytes());
    out.extend_from_slice(name.as_bytes());
    out.extend_from_slice(&bytes);
    Ok(Response::new(out))
}
#[cfg(target_os = "android")]
async fn opened_name(app: &AppHandle, url: &tauri::Url) -> String {
    let s = app.state::<tauri_plugin_almacenamiento::Almacenamiento<tauri::Wry>>();
    s.name(url.to_string()).await.ok().flatten().unwrap_or_else(|| "Libro".into())
}
#[cfg(not(target_os = "android"))]
async fn opened_name(_: &AppHandle, _: &tauri::Url) -> String {
    "Libro".into()
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let files: Vec<FilePath> = std::env::args_os()
        .skip(1)
        .map(PathBuf::from)
        .filter(|p| p.is_file())
        .map(FilePath::Path)
        .rev()
        .collect();
    let client = reqwest::Client::builder()
        .user_agent("Lumbre")
        .connect_timeout(Duration::from_secs(20))
        .timeout(Duration::from_secs(600))
        .build()
        .expect("cliente HTTP");

    let builder = tauri::Builder::default();
    // una sola ventana: abrir otro libro, o Lumbre estando en la bandeja, usa la que ya hay
    #[cfg(desktop)]
    let builder = builder
        .plugin(tauri_plugin_single_instance::init(|app, args, cwd| {
            let books: Vec<_> = args.iter().skip(1).map(|a| std::path::Path::new(&cwd).join(a)).filter(|p| p.is_file()).map(FilePath::Path).collect();
            app.state::<Opened>().0.lock().unwrap().extend(books);
            background::show(app);
            let _ = app.emit("opened", ());
        }))
        .plugin(tauri_plugin_autostart::init(tauri_plugin_autostart::MacosLauncher::LaunchAgent, Some(vec![background::HIDDEN])))
        .plugin(tauri_plugin_notification::init())
        .manage(background::Background::default())
        .manage(motor::Motor::default())
        .on_window_event(background::on_window_event)
        .setup(|app| {
            if !std::env::args().any(|a| a == background::HIDDEN) {
                background::show(app.handle());
            }
            Ok(())
        });
    #[cfg(any(target_os = "android", target_os = "linux"))]
    let builder = builder.plugin(tauri_plugin_tts::init());
    #[cfg(target_os = "android")]
    let builder = builder.plugin(tauri_plugin_almacenamiento::init()).plugin(tauri_plugin_mihon::init());
    builder
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_opener::init())
        .manage(Opened(Mutex::new(files)))
        .manage(Http(client))
        .invoke_handler(tauri::generate_handler![
            http_request, next_opened, files::storage_access, files::storage_roots, files::list_dir, files::scan_books, files::book_info,
            files::hash_book, files::read_book, files::make_dir, files::rename_item, files::move_item, files::delete_item,
            manga::manga_call, manga::manga_file, background::set_background, background::notify,
            #[cfg(desktop)] motor::motor_info, #[cfg(desktop)] motor::motor_install, #[cfg(desktop)] motor::motor_cancel,
            #[cfg(desktop)] motor::motor_start, #[cfg(desktop)] motor::motor_stop, #[cfg(desktop)] motor::motor_remove
        ])
        .build(tauri::generate_context!())
        .expect("error al iniciar Lumbre")
        .run(|_app, _event| {
            // Android entrega aquí los libros de «Abrir con» y «Compartir», también con la app ya abierta
            #[cfg(target_os = "android")]
            if let tauri::RunEvent::Opened { urls } = _event {
                let books = urls.into_iter().filter(|u| matches!(u.scheme(), "content" | "file"));
                _app.state::<Opened>().0.lock().unwrap().extend(books.map(FilePath::Url));
                let _ = _app.emit("opened", ());
            }
        });
}
