//! Motor de manga incluido en Android (complemento `mihon`). En los demás sistemas se usa un servidor Suwayomi.
use tauri::{ipc::Response, AppHandle};
#[cfg(target_os = "android")]
use tauri::Manager;

#[cfg(target_os = "android")]
type Mihon = tauri_plugin_mihon::Mihon<tauri::Wry>;

#[tauri::command]
pub async fn manga_call(app: AppHandle, method: String, args: String) -> Result<String, String> {
    #[cfg(target_os = "android")]
    return app.state::<Mihon>().call(method, args).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, method, args);
        Err("El motor de manga solo está incluido en Android".into())
    }
}

/// Como `manga_call`, para capítulos (CBZ) e imágenes.
#[tauri::command]
pub async fn manga_file(app: AppHandle, method: String, args: String) -> Result<Response, String> {
    #[cfg(target_os = "android")]
    {
        let path = app.state::<Mihon>().file(method, args).await?;
        let bytes = std::fs::read(&path);
        let _ = std::fs::remove_file(&path); // es un temporal que acaba de crear el motor
        return bytes.map(Response::new).map_err(|e| e.to_string());
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, method, args);
        Err("El motor de manga solo está incluido en Android".into())
    }
}
