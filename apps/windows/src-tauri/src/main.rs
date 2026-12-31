#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod updates;
mod background;
use tauri::Manager;

#[cfg(windows)]
fn protect(value: &[u8], decrypt: bool) -> Result<Vec<u8>, String> {
    use windows::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN};
    use windows::Win32::Foundation::{HLOCAL, LocalFree};
    let input = CRYPT_INTEGER_BLOB { cbData: value.len() as u32, pbData: value.as_ptr() as *mut u8 };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe {
        let result = if decrypt { CryptUnprotectData(&input, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut output) }
        else { CryptProtectData(&input, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut output) };
        result.map_err(|_| "Windows credential protection failed".to_string())?;
        let bytes = std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec();
        let _ = LocalFree(Some(HLOCAL(output.pbData as *mut core::ffi::c_void)));
        Ok(bytes)
    }
}
#[cfg(not(windows))]
fn protect(_value: &[u8], _decrypt: bool) -> Result<Vec<u8>, String> { Err("Secure storage requires Windows".into()) }
#[tauri::command]
fn save_session(app: tauri::AppHandle, value: Option<String>) -> Result<(), String> {
    let directory = app.path().app_data_dir().map_err(|e|e.to_string())?;
    std::fs::create_dir_all(&directory).map_err(|e|e.to_string())?;
    let file=directory.join("session.dat");
    match value { Some(text) => { if text.len()>32768 { return Err("Session too large".into()); } let encrypted=protect(text.as_bytes(),false)?; std::fs::write(file,encrypted).map_err(|e|e.to_string()) },
    None => { if file.exists() {std::fs::remove_file(file).map_err(|e|e.to_string())?;} Ok(()) } }
}
#[tauri::command]
fn load_session(app: tauri::AppHandle) -> Result<Option<String>,String> {
    let file=app.path().app_data_dir().map_err(|e|e.to_string())?.join("session.dat");
    if !file.exists() {return Ok(None)}
    let encrypted=std::fs::read(file).map_err(|e|e.to_string())?;
    Ok(Some(String::from_utf8(protect(&encrypted,true)?).map_err(|e|e.to_string())?))
}
fn main() {
    tauri::Builder::default()
      .plugin(tauri_plugin_single_instance::init(|app, _, _| background::open(app)))
      .plugin(tauri_plugin_notification::init()).plugin(tauri_plugin_opener::init())
      .manage(background::Background::default())
      .setup(|app| {
          if let Err(error) = background::install(app) {
              eprintln!("BroTalk tray unavailable: {error}");
          }
          Ok(())
      })
      .on_window_event(background::on_window_event)
      .invoke_handler(tauri::generate_handler![save_session,load_session,updates::stage_update,updates::install_update,
          background::set_background_mode, background::finish_quit, background::restore_window])
      .run(tauri::generate_context!()).expect("Could not start BroTalk");
}
