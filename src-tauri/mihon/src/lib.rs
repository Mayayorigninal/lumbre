//! Puente con `MihonPlugin.kt`, que ejecuta las extensiones de manga. Solo lo usa Rust.
use serde::{Deserialize, Serialize};
use tauri::{
    plugin::{Builder, PluginHandle, TauriPlugin},
    Manager, Runtime,
};

pub struct Mihon<R: Runtime>(PluginHandle<R>);

#[derive(Serialize)]
struct Call {
    method: String,
    args: String,
}
#[derive(Deserialize)]
struct Value {
    value: String,
}

impl<R: Runtime> Mihon<R> {
    /// Respuesta en JSON.
    pub async fn call(&self, method: String, args: String) -> Result<String, String> {
        self.run("call", method, args).await
    }
    /// Ruta de un archivo temporal con la respuesta. Hay que borrarlo después de leerlo.
    pub async fn file(&self, method: String, args: String) -> Result<String, String> {
        self.run("file", method, args).await
    }
    async fn run(&self, cmd: &str, method: String, args: String) -> Result<String, String> {
        let r = self.0.run_mobile_plugin_async::<Value>(cmd, Call { method, args }).await;
        r.map(|x| x.value).map_err(|e| e.to_string())
    }
}

pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("mihon")
        .setup(|app, api| {
            let handle = api.register_android_plugin("io.github.mayayorigninal.lumbre.mihon", "MihonPlugin")?;
            app.manage(Mihon(handle));
            Ok(())
        })
        .build()
}
