//! En el ordenador: seguir abierta en la bandeja del sistema para buscar capítulos nuevos, y avisar.
//! En Android de eso se ocupa el complemento `mihon`, así que estas órdenes no hacen nada.
use tauri::AppHandle;

#[cfg(desktop)]
pub use desktop::*;

#[cfg(desktop)]
mod desktop {
    use std::sync::atomic::{AtomicBool, Ordering};
    use tauri::{
        menu::{Menu, MenuItem},
        tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
        AppHandle, Manager, Window, WindowEvent,
    };

    /// Argumento con el que arranca el sistema: sin mostrar la ventana.
    pub const HIDDEN: &str = "--segundo-plano";
    #[derive(Default)]
    pub struct Background(AtomicBool);

    pub fn show(app: &AppHandle) {
        if let Some(w) = app.get_webview_window("main") {
            let _ = w.show();
            let _ = w.unminimize();
            let _ = w.set_focus();
        }
    }
    /// Cerrar la ventana solo la oculta si el usuario pidió seguir en segundo plano.
    pub fn on_window_event(window: &Window, event: &WindowEvent) {
        if let WindowEvent::CloseRequested { api, .. } = event {
            if window.state::<Background>().0.load(Ordering::Relaxed) {
                api.prevent_close();
                let _ = window.hide();
            }
        }
    }
    pub fn set(app: &AppHandle, on: bool, boot: bool) -> tauri::Result<()> {
        use tauri_plugin_autostart::ManagerExt;
        let auto = app.autolaunch();
        if auto.is_enabled().unwrap_or(false) != boot {
            let r = if boot { auto.enable() } else { auto.disable() };
            r.map_err(|e| tauri::Error::Anyhow(e.into()))?;
        }
        if on && app.tray_by_id("lumbre").is_none() {
            let open = MenuItem::with_id(app, "abrir", "Abrir Lumbre", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "salir", "Salir", true, None::<&str>)?;
            let mut tray = TrayIconBuilder::with_id("lumbre")
                .tooltip("Lumbre")
                .menu(&Menu::with_items(app, &[&open, &quit])?)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, e| if e.id == "salir" { app.exit(0) } else { show(app) })
                .on_tray_icon_event(|tray, e| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                        show(tray.app_handle());
                    }
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;
        }
        app.state::<Background>().0.store(on, Ordering::Relaxed);
        if !on {
            app.remove_tray_by_id("lumbre");
            // no dejar una ventana oculta sin forma de recuperarla
            if app.get_webview_window("main").is_some_and(|w| !w.is_visible().unwrap_or(true)) {
                show(app);
            }
        }
        Ok(())
    }
}

#[tauri::command]
pub async fn set_background(app: AppHandle, on: bool, boot: bool) -> Result<(), String> {
    #[cfg(desktop)]
    return set(&app, on, boot).map_err(|e| e.to_string());
    #[cfg(mobile)]
    {
        let _ = (app, on, boot);
        Ok(())
    }
}

#[tauri::command]
pub async fn notify(app: AppHandle, title: String, body: String) -> Result<(), String> {
    #[cfg(desktop)]
    {
        use tauri_plugin_notification::NotificationExt;
        return app.notification().builder().title(title).body(body).show().map_err(|e| e.to_string());
    }
    #[cfg(mobile)]
    {
        let _ = (app, title, body);
        Ok(())
    }
}
