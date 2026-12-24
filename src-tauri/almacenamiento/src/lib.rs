//! Puente con `AlmacenamientoPlugin.kt`. Solo lo usa Rust: la interfaz no puede llamarlo directamente.
use serde::{Deserialize, Serialize};
use tauri::{
    plugin::{Builder, PluginHandle, TauriPlugin},
    Manager, Runtime,
};

pub struct Almacenamiento<R: Runtime>(PluginHandle<R>);

#[derive(Deserialize)]
struct Access {
    granted: bool,
}
#[derive(Deserialize)]
struct Name {
    name: Option<String>,
}
#[derive(Deserialize)]
pub struct Volume {
    pub name: String,
    pub path: String,
}
#[derive(Deserialize)]
struct Volumes {
    volumes: Vec<Volume>,
}
#[derive(Serialize)]
struct Uri {
    uri: String,
}

impl<R: Runtime> Almacenamiento<R> {
    /// ¿Puede la app leer y organizar los archivos del teléfono?
    pub async fn granted(&self) -> Result<bool, String> {
        self.call::<Access>("access", ()).await.map(|x| x.granted)
    }
    /// Abre la pantalla de permisos del sistema y espera a que la persona vuelva.
    pub async fn request(&self) -> Result<bool, String> {
        self.call::<Access>("request", ()).await.map(|x| x.granted)
    }
    /// Memoria interna y tarjetas SD.
    pub async fn volumes(&self) -> Result<Vec<Volume>, String> {
        self.call::<Volumes>("volumes", ()).await.map(|x| x.volumes)
    }
    /// Nombre de un archivo recibido de otra app (`content://…`).
    pub async fn name(&self, uri: String) -> Result<Option<String>, String> {
        self.call::<Name>("name", Uri { uri }).await.map(|x| x.name)
    }
    async fn call<T: serde::de::DeserializeOwned>(&self, cmd: &str, args: impl Serialize) -> Result<T, String> {
        self.0.run_mobile_plugin_async(cmd, args).await.map_err(|e| e.to_string())
    }
}

pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("almacenamiento")
        .setup(|app, api| {
            let handle = api.register_android_plugin("io.github.mayayorigninal.lumbre.almacenamiento", "AlmacenamientoPlugin")?;
            app.manage(Almacenamiento(handle));
            Ok(())
        })
        .build()
}
