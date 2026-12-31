use std::sync::atomic::{AtomicBool, Ordering::SeqCst};
use std::time::Duration;
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    App, AppHandle, Emitter, Manager, Window, WindowEvent,
};
use tauri_plugin_notification::NotificationExt;

const TRAY: &str = "brotalk";

#[derive(Default)]
pub struct Background {
    signed_in: AtomicBool,
    enabled: AtomicBool,
    in_call: AtomicBool,
    explained: AtomicBool,
    quitting: AtomicBool,
}

impl Background {
    fn configure(&self, signed_in: bool, enabled: bool, in_call: bool, has_tray: bool) {
        self.signed_in.store(signed_in, SeqCst);
        self.in_call.store(signed_in && in_call, SeqCst);
        self.enabled.store(signed_in && enabled && has_tray, SeqCst);
    }

    fn hide_on_close(&self) -> bool {
        self.enabled.load(SeqCst) && !self.quitting.load(SeqCst)
    }
}

pub fn open(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.show();
        if window.is_minimized().unwrap_or(false) {
            let _ = window.unminimize();
        }
        let _ = window.set_focus();
    }
}

#[tauri::command]
pub fn restore_window(app: AppHandle) {
    open(&app);
}

pub fn install(app: &App) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, "show", "Open BroTalk", true, None::<&str>)?;
    let exit = MenuItem::with_id(app, "quit", "Quit BroTalk", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &exit])?;
    let Some(icon) = app.default_window_icon() else { return Ok(()) };
    TrayIconBuilder::with_id(TRAY)
        .icon(icon.clone())
        .tooltip("BroTalk")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id().as_ref() {
            "show" => open(app),
            "quit" => quit(app),
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if matches!(event, TrayIconEvent::Click {
                button: MouseButton::Left, button_state: MouseButtonState::Up, ..
            }) {
                open(tray.app_handle());
            }
        })
        .build(app)?;
    Ok(())
}

#[tauri::command]
pub fn set_background_mode(app: AppHandle, signed_in: bool, enabled: bool, in_call: bool) -> bool {
    let tray = app.tray_by_id(TRAY);
    app.state::<Background>().configure(signed_in, enabled, in_call, tray.is_some());
    if let Some(tray) = tray {
        let _ = tray.set_tooltip(Some(if signed_in && in_call {
            "BroTalk · Call in progress"
        } else {
            "BroTalk"
        }));
        return true;
    }
    false
}

pub fn on_window_event(window: &Window, event: &WindowEvent) {
    let WindowEvent::CloseRequested { api, .. } = event else { return };
    if window.label() != "main" { return; }
    let state = window.state::<Background>();
    let app = window.app_handle();
    // Only intercept X if there is a working route back to the window.
    if state.hide_on_close() && app.tray_by_id(TRAY).is_some() && window.hide().is_ok() {
        api.prevent_close();
        let calling = state.in_call.load(SeqCst);
        if !state.explained.swap(true, SeqCst) || calling {
            let message = if calling {
                "Your call continues, including any active camera or screen share. Open BroTalk from the system tray to return."
            } else {
                "You can still receive calls and messages. Right-click the system tray icon to quit."
            };
            let _ = app.notification().builder().title("BroTalk is running in the background").body(message).show();
        }
    } else if state.signed_in.load(SeqCst) {
        api.prevent_close();
        quit(app);
    }
}

fn quit(app: &AppHandle) {
    let state = app.state::<Background>();
    if state.quitting.swap(true, SeqCst) { return; }
    // The WebView can own a pending Start or Accept before its status update
    // reaches the tray. Give every signed-in session the shutdown handshake.
    if !state.signed_in.load(SeqCst) {
        app.exit(0);
        return;
    }
    if app.emit("brotalk-quit", ()).is_err() {
        eprintln!("BroTalk: could not request call shutdown");
        app.exit(0);
        return;
    }
    // Give the call owner time to release devices and tell the peer. A stalled
    // webview or offline connection must never strand a hidden process.
    let handle = app.clone();
    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_secs(12));
        eprintln!("BroTalk: call shutdown timed out");
        handle.exit(0);
    });
}

#[tauri::command]
pub fn finish_quit(app: AppHandle) {
    if app.state::<Background>().quitting.load(SeqCst) {
        app.exit(0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_hide_with_a_tray_and_an_enabled_session() {
        let state = Background::default();
        assert!(!state.hide_on_close());
        for (signed_in, enabled, tray) in [(false, true, true), (true, false, true), (true, true, false)] {
            state.configure(signed_in, enabled, false, tray);
            assert!(!state.hide_on_close());
        }
        state.configure(true, true, true, true);
        assert!(state.hide_on_close());
        state.quitting.store(true, SeqCst);
        assert!(!state.hide_on_close());
    }

    #[test]
    fn logout_clears_call_status_and_disables_hiding() {
        let state = Background::default();
        state.configure(true, true, true, true);
        state.configure(false, true, true, true);
        assert!(!state.in_call.load(SeqCst));
        assert!(!state.hide_on_close());
    }
}
