//! Motor de manga del ordenador: descarga Suwayomi y el Java que necesita, lo enciende oculto y lo apaga.
//! Las versiones van fijadas con su huella (SHA-256): solo se ejecuta exactamente lo que se probó con esta versión de Lumbre.
//! Cuándo se enciende y se apaga lo decide `app/js/manga/motor.js`. En Android no hace falta: allí va dentro de la app.

use base64::{engine::general_purpose::STANDARD, Engine};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    fs,
    io::{Read, Write},
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant},
};

struct Asset {
    url: &'static str,
    size: u64,
    sha: &'static str,
}

const SERVER: Asset = Asset {
    url: "https://github.com/Suwayomi/Suwayomi-Server/releases/download/v2.4.2373/Suwayomi-Server-v2.4.2373.jar",
    size: 182957524,
    sha: "dd05d523cc785b7acf90c9feac0bc84c53d5fb3af5ab2a33653646e2076e5217",
};
#[cfg(all(target_os = "windows", target_arch = "x86_64"))]
const JAVA: Asset = Asset {
    url: "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jre_x64_windows_hotspot_21.0.13.1_2.zip",
    size: 49108427,
    sha: "e15ee1e54a5a3b38027a09cedfa87bc3348d7dd3ce50866dd3d9671d7fffc6c1",
};
#[cfg(all(target_os = "windows", target_arch = "aarch64"))]
const JAVA: Asset = Asset {
    url: "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.12.1%2B1/OpenJDK21U-jre_aarch64_windows_hotspot_21.0.12.1_1.zip",
    size: 40078274,
    sha: "e82cc17e0bf89a25b0b0ed106d072f2ea420587d0a6870534b71b1dce3ae28c3",
};
#[cfg(all(not(target_os = "windows"), target_arch = "aarch64"))]
const JAVA: Asset = Asset {
    url: "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jre_aarch64_linux_hotspot_21.0.13.1_2.tar.gz",
    size: 51283573,
    sha: "52bc58323d9266538a6361a3cf8365fc1186dd9510d7f33f623681c4aabb7e72",
};
#[cfg(not(any(target_os = "windows", target_arch = "aarch64")))]
const JAVA: Asset = Asset {
    url: "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jre_x64_linux_hotspot_21.0.13.1_2.tar.gz",
    size: 52190567,
    sha: "18f44fab9065217f3ba61d0eef8a7b5f3c3713aa7293001b0d4ac10ede3850f0",
};

const USER: &str = "lumbre";
const READY: &str = "listo.json";
type Res<T> = Result<T, String>;
fn text(e: impl std::fmt::Display) -> String {
    e.to_string()
}

/// Lo instalado, con nombres relativos a la carpeta del motor. Se escribe al final: si no está, falta algo.
#[derive(Serialize, Deserialize, Clone, PartialEq)]
struct Ready {
    jar: String,
    java: String,
    id: String,
}
/// Cambia con cualquiera de las dos versiones.
fn wanted() -> String {
    format!("{}-{}", &SERVER.sha[..12], &JAVA.sha[..12])
}
fn ready(dir: &Path) -> Option<Ready> {
    let r: Ready = serde_json::from_slice(&fs::read(dir.join(READY)).ok()?).ok()?;
    (dir.join(&r.jar).is_file() && dir.join(&r.java).is_file()).then_some(r)
}

/// Un programa sin ventana y sin las rutas que un AppImage añade para sí mismo, que romperían otros programas.
fn quiet(program: impl AsRef<std::ffi::OsStr>) -> Command {
    let mut c = Command::new(program);
    c.stdin(Stdio::null()).env_remove("LD_LIBRARY_PATH").env_remove("LD_PRELOAD");
    for v in ["JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"] {
        c.env_remove(v);
    }
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut c, 0x0800_0000); // CREATE_NO_WINDOW
    c
}

// ---- Instalar ----

const CANCELLED: &str = "cancelado";

/// Descarga y comprueba la huella. Si se corta, la próxima vez sigue por donde iba.
async fn download(asset: &Asset, to: &Path, stop: &AtomicBool, step: &(dyn Fn(u64) + Sync)) -> Res<()> {
    let part = to.with_extension("parte");
    let client = reqwest::Client::builder()
        .user_agent("Lumbre")
        .connect_timeout(Duration::from_secs(20))
        .read_timeout(Duration::from_secs(60))
        .build()
        .map_err(text)?;
    let mut hash = Sha256::new();
    let mut done = 0u64;
    if let Ok(mut f) = fs::File::open(&part) {
        let mut buf = vec![0; 1 << 20];
        loop {
            let n = f.read(&mut buf).map_err(text)?;
            if n == 0 {
                break;
            }
            hash.update(&buf[..n]);
            done += n as u64;
        }
    }
    if done > asset.size {
        done = 0;
    }
    if done < asset.size {
        let mut req = client.get(asset.url);
        if done > 0 {
            req = req.header("Range", format!("bytes={done}-"));
        }
        let lost = |e: reqwest::Error| format!("Se cortó la descarga: {}", e.without_url());
        let mut res = req.send().await.map_err(lost)?.error_for_status().map_err(lost)?;
        if res.status().as_u16() != 206 {
            done = 0;
        }
        if done == 0 {
            hash = Sha256::new();
        }
        let mut out = fs::OpenOptions::new().create(true).write(true).append(done > 0).truncate(done == 0).open(&part).map_err(text)?;
        while let Some(bytes) = res.chunk().await.map_err(lost)? {
            if stop.load(Ordering::Relaxed) {
                return Err(CANCELLED.into());
            }
            out.write_all(&bytes).map_err(|e| format!("No se pudo guardar la descarga: {e}"))?;
            hash.update(&bytes);
            done += bytes.len() as u64;
            step(done);
        }
        out.sync_all().map_err(text)?;
    }
    let got: String = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if got != asset.sha {
        let _ = fs::remove_file(&part); // es la descarga que acaba de fallar
        return Err("La descarga no coincide con la original y se ha descartado. Vuelve a intentarlo.".into());
    }
    fs::rename(&part, to).map_err(text)
}

/// `tar` viene con Windows 10 (y abre ZIP) y con Linux.
fn unpack(archive: &Path, to: &Path) -> Res<()> {
    #[cfg(windows)]
    let tar = PathBuf::from(std::env::var_os("SystemRoot").unwrap_or_else(|| r"C:\Windows".into())).join(r"System32\tar.exe");
    #[cfg(not(windows))]
    let tar = PathBuf::from("tar");
    fs::create_dir_all(to).map_err(text)?;
    let out = quiet(tar).arg("-xf").arg(archive).arg("-C").arg(to).output().map_err(|e| format!("No se pudo descomprimir: {e}"))?;
    if !out.status.success() {
        return Err(format!("No se pudo descomprimir: {}", String::from_utf8_lossy(&out.stderr).trim()));
    }
    Ok(())
}

async fn install(dir: &Path, stop: &AtomicBool, step: &(dyn Fn(u64, u64) + Sync)) -> Res<()> {
    let id = wanted();
    if ready(dir).is_some_and(|r| r.id == id) {
        return Ok(());
    }
    fs::create_dir_all(dir).map_err(text)?;
    let total = SERVER.size + JAVA.size;
    let (jar, home) = (format!("servidor-{}.jar", &SERVER.sha[..12]), format!("java-{}", &JAVA.sha[..12]));
    let zip = dir.join(format!("{home}.descarga"));
    if !dir.join(&jar).is_file() {
        download(&SERVER, &dir.join(&jar), stop, &|n| step(n, total)).await?;
    }
    if !zip.is_file() {
        download(&JAVA, &zip, stop, &|n| step(SERVER.size + n, total)).await?;
    }
    step(total, total);
    let folder = dir.join(&home);
    if folder.exists() {
        fs::remove_dir_all(&folder).map_err(text)?; // restos de un intento a medias
    }
    let (from, to) = (zip.clone(), folder.clone());
    tauri::async_runtime::spawn_blocking(move || unpack(&from, &to)).await.map_err(text)??;
    // dentro del archivo todo cuelga de una carpeta con el nombre de la versión
    let exe = if cfg!(windows) { "bin/java.exe" } else { "bin/java" };
    let top = fs::read_dir(&folder)
        .map_err(text)?
        .flatten()
        .find(|e| e.path().join(exe).is_file())
        .ok_or("La descarga de Java está incompleta")?;
    let new = Ready { java: format!("{home}/{}/{exe}", top.file_name().to_string_lossy()), jar, id };
    fs::write(dir.join(READY), serde_json::to_vec(&new).map_err(text)?).map_err(text)?;
    Ok(())
}
/// Quita versiones anteriores y restos de descargas. El motor tiene que estar apagado.
fn tidy(dir: &Path) {
    let (Some(r), Ok(list)) = (ready(dir), fs::read_dir(dir)) else { return };
    for e in list.flatten() {
        let name = e.file_name().to_string_lossy().into_owned();
        if name != r.jar && name.starts_with("servidor-") || name.ends_with(".descarga") {
            let _ = fs::remove_file(e.path());
        } else if name.starts_with("java-") && !r.java.starts_with(&format!("{name}/")) {
            let _ = fs::remove_dir_all(e.path());
        }
    }
}

// ---- Encender y apagar ----

#[derive(Serialize, Clone)]
pub struct Access {
    url: String,
    user: String,
    pass: String,
}
struct Running {
    child: Child,
    access: Access,
    /// En Windows, el motor pertenece a un «trabajo» que el sistema cierra con Lumbre, aunque termine de golpe.
    #[cfg(windows)]
    _job: std::os::windows::io::OwnedHandle,
    /// En Linux el sistema lo cierra al acabar el hilo que lo creó: este lo mantiene vivo.
    #[cfg(not(windows))]
    _thread: std::sync::mpsc::Sender<()>,
}
impl Running {
    fn alive(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }
    fn stop(mut self) {
        #[cfg(not(windows))]
        {
            // primero por las buenas
            unsafe { libc::kill(self.child.id() as i32, libc::SIGTERM) };
            let t = Instant::now();
            while self.alive() && t.elapsed() < Duration::from_secs(8) {
                std::thread::sleep(Duration::from_millis(100));
            }
        }
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

#[cfg(windows)]
fn launch(mut c: Command) -> std::io::Result<(Child, std::os::windows::io::OwnedHandle)> {
    use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
    use windows_sys::Win32::System::JobObjects::*;
    unsafe {
        let raw = CreateJobObjectW(std::ptr::null(), std::ptr::null());
        if raw.is_null() {
            return Err(std::io::Error::last_os_error());
        }
        let job = OwnedHandle::from_raw_handle(raw as _);
        let mut info: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = std::mem::zeroed();
        info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        let size = std::mem::size_of_val(&info) as u32;
        if SetInformationJobObject(raw, JobObjectExtendedLimitInformation, &info as *const _ as *const _, size) == 0 {
            return Err(std::io::Error::last_os_error());
        }
        let mut child = c.spawn()?;
        if AssignProcessToJobObject(raw, child.as_raw_handle() as _) == 0 {
            let e = std::io::Error::last_os_error();
            let _ = child.kill();
            return Err(e);
        }
        Ok((child, job))
    }
}
#[cfg(not(windows))]
fn launch(mut c: Command) -> std::io::Result<(Child, std::sync::mpsc::Sender<()>)> {
    let (keep, wait) = std::sync::mpsc::channel::<()>();
    let (tell, told) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        #[cfg(target_os = "linux")]
        unsafe {
            std::os::unix::process::CommandExt::pre_exec(&mut c, || {
                libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGTERM);
                Ok(())
            });
        }
        let _ = tell.send(c.spawn());
        let _ = wait.recv(); // hasta que se suelte `Running`
    });
    let child = told.recv().map_err(|e| std::io::Error::other(e.to_string()))??;
    Ok((child, keep))
}

/// Las opciones de Java se le pasan en un archivo, no en la orden: así otros programas no ven la contraseña.
fn options(dir: &Path, jar: &str, port: u16, pass: &str, web: bool) -> String {
    let quote = |s: String| format!("\"{}\"", s.replace('\\', "\\\\").replace('"', "\\\""));
    let mut out = vec!["-Xmx768m".to_string(), "-XX:+UseSerialGC".into(), "-XX:TieredStopAtLevel=1".into(), "-Dfile.encoding=UTF-8".into()];
    if !web {
        out.push("-Djava.awt.headless=true".into());
    }
    let web = web.to_string();
    let (port, root) = (port.to_string(), dir.join("datos").to_string_lossy().into_owned());
    for (k, v) in [
        ("rootDir", root.as_str()), ("ip", "127.0.0.1"), ("port", &port),
        ("authMode", "basic_auth"), ("authUsername", USER), ("authPassword", pass),
        ("webUIEnabled", "false"), ("initialOpenInBrowserEnabled", "false"), ("systemTrayEnabled", "false"), ("kcefEnabled", &web),
        // de buscar capítulos y de las copias se ocupa Lumbre
        ("globalUpdateInterval", "0"), ("backupInterval", "0"), ("maxLogFiles", "2"),
    ] {
        out.push(quote(format!("-Dsuwayomi.tachidesk.config.server.{k}={v}")));
    }
    out.push("-jar".into());
    out.push(quote(dir.join(jar).to_string_lossy().into_owned()));
    out.join("\n")
}

async fn start(dir: &Path, web: bool) -> Res<Running> {
    let r = ready(dir).ok_or("Falta preparar el motor de manga")?;
    let port = std::net::TcpListener::bind(("127.0.0.1", 0)).and_then(|l| l.local_addr()).map_err(text)?.port();
    // la contraseña cambia cada vez: impide que otra web o programa del equipo use el motor
    let mut bytes = [0u8; 24];
    getrandom::fill(&mut bytes).map_err(text)?;
    let pass: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
    let (args, log) = (dir.join("opciones.txt"), dir.join("motor.log"));
    fs::create_dir_all(dir.join("datos")).map_err(text)?;
    fs::write(&args, options(dir, &r.jar, port, &pass, web)).map_err(text)?;
    let out = fs::File::create(&log).map_err(text)?;
    let mut c = quiet(dir.join(&r.java));
    c.arg(format!("@{}", args.display())).current_dir(dir).stdout(out.try_clone().map_err(text)?).stderr(out);
    let (child, keep) = launch(c).map_err(|e| format!("No se pudo encender el motor de manga: {e}"))?;
    let access = Access { url: format!("http://127.0.0.1:{port}"), user: USER.into(), pass };
    let mut run = Running {
        child,
        #[cfg(windows)]
        _job: keep,
        #[cfg(not(windows))]
        _thread: keep,
        access,
    };
    let client = reqwest::Client::builder().no_proxy().timeout(Duration::from_secs(5)).build().map_err(text)?;
    let auth = format!("Basic {}", STANDARD.encode(format!("{USER}:{}", run.access.pass)));
    let t = Instant::now();
    let result = loop {
        let r = client
            .post(format!("{}/api/graphql", run.access.url))
            .header("Authorization", &auth)
            .header("Content-Type", "application/json")
            .body(r#"{"query":"{aboutServer{version}}"}"#)
            .send()
            .await;
        if r.is_ok_and(|r| r.status().is_success()) {
            break Ok(());
        }
        if !run.alive() {
            let end = fs::read(&log).map(|b| String::from_utf8_lossy(&b[b.len().saturating_sub(600)..]).into_owned()).unwrap_or_default();
            break Err(format!("El motor de manga se cerró al encenderlo. {}", end.trim()));
        }
        if t.elapsed() > Duration::from_secs(120) {
            break Err("El motor de manga tarda demasiado en encenderse".into());
        }
        let _ = tauri::async_runtime::spawn_blocking(|| std::thread::sleep(Duration::from_millis(250))).await;
    };
    let _ = fs::remove_file(&args);
    match result {
        Ok(()) => Ok(run),
        Err(e) => {
            run.stop();
            Err(e)
        }
    }
}

// ---- Órdenes ----

pub use commands::*;
mod commands {
    use super::*;
    use tauri::{async_runtime::Mutex, AppHandle, Emitter, Manager, State};

    #[derive(Default)]
    pub struct Motor {
        run: Mutex<Option<Running>>,
        busy: AtomicBool,
        stop: AtomicBool,
    }
    fn folder(app: &AppHandle) -> Res<PathBuf> {
        Ok(app.path().app_local_data_dir().map_err(text)?.join("motor"))
    }
    fn weight(p: &Path) -> u64 {
        fs::read_dir(p).map(|d| d.flatten().map(|e| match e.metadata() {
            Ok(m) if m.is_dir() => weight(&e.path()),
            Ok(m) => m.len(),
            _ => 0,
        }).sum()).unwrap_or(0)
    }

    #[tauri::command]
    pub async fn motor_info(app: AppHandle, motor: State<'_, Motor>, sizes: bool) -> Res<serde_json::Value> {
        let dir = folder(&app)?;
        let r = ready(&dir);
        // si está ocupado, es que se está encendiendo o apagando
        let running = motor.run.try_lock().ok().and_then(|mut m| m.as_mut().map(Running::alive)).unwrap_or(false);
        Ok(serde_json::json!({
            "installed": r.is_some(), "update": r.is_some_and(|r| r.id != wanted()), "running": running,
            "installing": motor.busy.load(Ordering::Relaxed), "download": SERVER.size + JAVA.size,
            "size": if sizes { weight(&dir) } else { 0 },
        }))
    }

    #[tauri::command]
    pub async fn motor_install(app: AppHandle, motor: State<'_, Motor>) -> Res<()> {
        if motor.busy.swap(true, Ordering::SeqCst) {
            return Err("Ya se está preparando".into());
        }
        motor.stop.store(false, Ordering::Relaxed);
        let last = std::sync::atomic::AtomicU64::new(0);
        let result = async {
            let dir = folder(&app)?;
            install(&dir, &motor.stop, &|done, total| {
                if done == total || done.abs_diff(last.load(Ordering::Relaxed)) > 1 << 20 {
                    last.store(done, Ordering::Relaxed);
                    let _ = app.emit("motor", serde_json::json!({ "done": done, "total": total }));
                }
            })
            .await?;
            // al actualizar, el anterior sigue sirviendo hasta aquí
            let mut run = motor.run.lock().await;
            if let Some(r) = run.take() {
                r.stop();
            }
            tidy(&dir);
            Ok(())
        }
        .await;
        motor.busy.store(false, Ordering::SeqCst);
        result
    }
    #[tauri::command]
    pub fn motor_cancel(motor: State<'_, Motor>) {
        motor.stop.store(true, Ordering::Relaxed);
    }

    #[tauri::command]
    pub async fn motor_start(app: AppHandle, motor: State<'_, Motor>, web: bool) -> Res<Access> {
        let mut run = motor.run.lock().await;
        if let Some(r) = run.as_mut() {
            if r.alive() {
                return Ok(r.access.clone());
            }
        }
        *run = None;
        let r = start(&folder(&app)?, web).await?;
        let access = r.access.clone();
        *run = Some(r);
        Ok(access)
    }
    #[tauri::command]
    pub async fn motor_stop(motor: State<'_, Motor>) -> Res<()> {
        if let Some(r) = motor.run.lock().await.take() {
            tauri::async_runtime::spawn_blocking(move || r.stop()).await.map_err(text)?;
        }
        Ok(())
    }
    /// Borra el motor con sus extensiones. La lista de mangas y los capítulos descargados son de Lumbre y no están aquí.
    #[tauri::command]
    pub async fn motor_remove(app: AppHandle, motor: State<'_, Motor>) -> Res<()> {
        let mut run = motor.run.lock().await;
        if let Some(r) = run.take() {
            r.stop();
        }
        let dir = folder(&app)?;
        if !dir.exists() {
            return Ok(());
        }
        let _ = fs::remove_file(dir.join(READY));
        fs::remove_dir_all(&dir).map_err(|e| format!("No se pudo borrar del todo: {e}"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tauri::async_runtime::block_on;

    #[test]
    fn opciones_con_espacios_y_barras() {
        let o = options(Path::new(r"C:\Mis cosas\motor"), "s.jar", 5, "x", false);
        assert!(o.contains(r#""-Dsuwayomi.tachidesk.config.server.rootDir=C:\\Mis cosas\\motor"#));
        assert!(o.contains("server.ip=127.0.0.1\"") && o.contains("kcefEnabled=false"));
    }
    #[test]
    fn sin_instalar_lo_dice() {
        let dir = std::env::temp_dir().join("lumbre-motor-vacio");
        assert!(ready(&dir).is_none());
        assert!(block_on(start(&dir, false)).err().unwrap().contains("preparar"));
    }

    fn real() -> PathBuf {
        PathBuf::from(std::env::var_os("MOTOR_DIR").expect("MOTOR_DIR"))
    }
    fn node(a: &Access, mode: &str) {
        let s = Command::new("node").args(["../tests/suwayomi-real.mjs", &a.url, &a.user, &a.pass, mode]).status().unwrap();
        assert!(s.success(), "falló tests/suwayomi-real.mjs {mode}");
    }
    fn exists(pid: u32) -> bool {
        let (cmd, args) = if cfg!(windows) { ("tasklist", vec!["/NH".into(), "/FI".into(), format!("PID eq {pid}")]) } else { ("ps", vec!["-o".into(), "stat=".into(), "-p".into(), pid.to_string()]) };
        let out = String::from_utf8_lossy(&Command::new(cmd).args(args).output().unwrap().stdout).into_owned();
        if cfg!(windows) { out.contains("java") } else { !out.trim().is_empty() && !out.trim().starts_with('Z') }
    }
    fn memory(pid: u32) -> String {
        let out = if cfg!(windows) { Command::new("tasklist").args(["/NH", "/FI", &format!("PID eq {pid}")]).output() } else { Command::new("ps").args(["-o", "rss=", "-p", &pid.to_string()]).output() };
        String::from_utf8_lossy(&out.unwrap().stdout).trim().into()
    }

    /// Con descargas y programas de verdad: solo en .github/workflows/motor-pc.yml (necesita tools/manga_repo.py en marcha).
    #[test]
    #[ignore]
    fn de_verdad() {
        let dir = real();
        let go = AtomicBool::new(false);
        // cortada a medias, sigue por donde iba
        let halt = AtomicBool::new(false);
        let r = block_on(install(&dir, &halt, &|n, _| if n > 20_000_000 { halt.store(true, Ordering::Relaxed) }));
        assert_eq!(r.unwrap_err(), CANCELLED);
        let first = std::sync::Mutex::new(None);
        block_on(install(&dir, &go, &|n, _| { first.lock().unwrap().get_or_insert(n); })).unwrap();
        assert!(first.lock().unwrap().unwrap() > 20_000_000, "no siguió la descarga");
        fs::create_dir_all(dir.join("java-vieja/bin")).unwrap();
        fs::write(dir.join("servidor-viejo.jar"), "x").unwrap();
        tidy(&dir);
        let mut left: Vec<_> = fs::read_dir(&dir).unwrap().flatten().map(|e| e.file_name().to_string_lossy().into_owned()).collect();
        left.sort();
        assert!(left.len() == 3 && left[0] == format!("java-{}", &JAVA.sha[..12]) && left[1] == READY && left[2] == format!("servidor-{}.jar", &SERVER.sha[..12]), "{left:?}");
        for (i, mode) in ["todo", "otra-vez"].iter().enumerate() {
            let t = Instant::now();
            let mut run = block_on(start(&dir, false)).unwrap();
            println!("DATO arranque {}: {:.1} s; memoria al arrancar: {}", i + 1, t.elapsed().as_secs_f32(), memory(run.child.id()));
            assert!(!dir.join("opciones.txt").exists());
            // sin la contraseña no deja entrar ni cuenta nada (Suwayomi convierte su 401 en un 404)
            for auth in [None, Some("lumbre:otra"), Some(&*format!("{USER}:{}", run.access.pass))] {
                let mut q = reqwest::Client::new().post(format!("{}/api/graphql", run.access.url)).header("Content-Type", "application/json").body(r#"{"query":"{aboutServer{version}}"}"#);
                if let Some(a) = auth {
                    q = q.header("Authorization", format!("Basic {}", STANDARD.encode(a)));
                }
                let (code, body) = block_on(async { let r = q.send().await.unwrap(); (r.status().as_u16(), r.text().await.unwrap()) });
                let good = auth.is_some_and(|a| a.ends_with(&run.access.pass));
                assert!(if good { code == 200 && body.contains("version") } else { (400..500).contains(&code) && !body.contains("version") }, "{good} {code} {body}");
            }
            node(&run.access, mode);
            println!("DATO memoria tras usarlo: {}", memory(run.child.id()));
            let pid = run.child.id();
            assert!(run.alive() && exists(pid));
            let t = Instant::now();
            run.stop();
            println!("DATO apagado: {:.1} s", t.elapsed().as_secs_f32());
            assert!(!exists(pid));
        }
        // si Lumbre termina de golpe, el motor no se queda encendido
        let out = Command::new(std::env::current_exe().unwrap()).args(["--ignored", "--nocapture", "--exact", "motor::tests::de_golpe"]).output().unwrap();
        let out = String::from_utf8_lossy(&out.stdout).into_owned();
        let pid: u32 = out.split("PID=").nth(1).unwrap_or_else(|| panic!("{out}")).split_whitespace().next().unwrap().parse().unwrap();
        let t = Instant::now();
        while exists(pid) && t.elapsed() < Duration::from_secs(15) {
            std::thread::sleep(Duration::from_millis(200));
        }
        assert!(!exists(pid), "el motor sigue encendido");
        println!("DATO cierre de golpe: el motor se apagó en {:.1} s", t.elapsed().as_secs_f32());
        let run = block_on(start(&dir, false)).unwrap();
        node(&run.access, "otra-vez");
        run.stop();
    }
    #[test]
    #[ignore]
    fn de_golpe() {
        let run = block_on(start(&real(), false)).unwrap();
        println!("PID={} ", run.child.id());
        std::io::stdout().flush().unwrap();
        std::process::abort();
    }
}
