pub mod commands;
pub mod context_menu;
pub mod models;
pub mod state;

use rpr_core::format::ArchiveFormat;
use std::path::Path;
use tauri::{Emitter, Manager, RunEvent};

use crate::commands::{
    addons_commands, archive_commands, doc_commands, fs_commands, hub_commands, link_commands,
    mirror_commands, search_commands, share_commands, system_commands, toolkit_commands,
};
use crate::models::StartupAction;
use crate::state::AppState;

fn parse_args_from<I>(args: I) -> Option<StartupAction>
where
    I: IntoIterator<Item = String>,
{
    let args: Vec<String> = args.into_iter().collect();
    if args.is_empty() {
        return None;
    }

    let mut action: Option<&str> = None;
    let mut paths = Vec::new();

    for arg in args {
        match arg.as_str() {
            "--compress" => action = Some("compress"),
            "--extract" => action = Some("extract"),
            "--extract-here" => action = Some("extract_here"),
            "--send-to-phone" => action = Some("send_to_phone"),
            "--share-link" => action = Some("share_link"),
            "--inspect" => action = Some("inspect"),
            other if !other.starts_with('-') => paths.push(other.to_string()),
            _ => {}
        }
    }

    if paths.is_empty() {
        return None;
    }

    let resolved_action = match action {
        Some(a) => a.to_string(),
        None => {
            if paths.len() == 1 && ArchiveFormat::detect(Path::new(&paths[0])).is_some() {
                "inspect".to_string()
            } else {
                "compress".to_string()
            }
        }
    };

    Some(StartupAction {
        action: resolved_action,
        paths,
    })
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let raw_args: Vec<String> = std::env::args().skip(1).collect();
    let start_minimized = raw_args.iter().any(|a| a == "--minimized");
    let startup_action = parse_args_from(raw_args);

    let builder = tauri::Builder::default();

    #[cfg(not(any(target_os = "android", target_os = "ios")))]
    let builder = builder.plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| {
        if let Some(win) = app.get_webview_window("main") {
            let _ = win.unminimize();
            let _ = win.show();
            let _ = win.set_focus();
        }
        if let Some(action) = parse_args_from(argv.into_iter().skip(1)) {
            if let Some(state) = app.try_state::<AppState>() {
                state.push_instance_action(action);
            }
        }
    }));

    let app = builder
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .on_window_event(|window, event| match event {
            tauri::WindowEvent::CloseRequested { api, .. } => {
                if let Some(state) = window.app_handle().try_state::<AppState>() {
                    let min_to_tray = state.settings.lock().unwrap().minimize_to_tray;
                    let quitting = state.quitting.load(std::sync::atomic::Ordering::SeqCst);
                    if min_to_tray && !quitting {
                        api.prevent_close();
                        let _ = window.hide();
                    }
                }
            }
            tauri::WindowEvent::Destroyed => {
                if window.label() == "main" {
                    let _ = rpr_core::display::restore_display_mode_if_needed();
                }
            }
            _ => {}
        })
        .setup(move |app| {
            // Layer 3 Auto-Restore: recover original display mode if PC crashed/rebooted in Phone Mode
            let _ = rpr_core::display::restore_display_mode_if_needed();

            // Adds menu entries introduced after the user installed the Explorer menu
            context_menu::add_missing_entries();

            let state = AppState::init(app.handle().clone(), startup_action, start_minimized);
            let auto_start = state.settings.lock().unwrap().auto_start_link;
            let initial_surface = state.settings.lock().unwrap().surface.clone();
            app.manage(state);

            let _ = system_commands::apply_window_surface(app.handle(), &initial_surface);

            if start_minimized {
                if let Some(win) = app.get_webview_window("main") {
                    let _ = win.hide();
                }
            }

            #[cfg(not(any(target_os = "android", target_os = "ios")))]
            {
                use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
                use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};

                let open_item =
                    MenuItem::with_id(app, "open", "Open RustyZip", true, None::<&str>)?;
                let hub_on_item =
                    MenuItem::with_id(app, "hub_on", "Remote Hub: ON", true, None::<&str>)?;
                let hub_off_item =
                    MenuItem::with_id(app, "hub_off", "Remote Hub: OFF", true, None::<&str>)?;
                let sep = PredefinedMenuItem::separator(app)?;
                let quit_item =
                    MenuItem::with_id(app, "quit", "Quit RustyZip", true, None::<&str>)?;
                let menu =
                    Menu::with_items(app, &[&open_item, &hub_on_item, &hub_off_item, &sep, &quit_item])?;

                let mut tray = TrayIconBuilder::with_id("rustyzip-tray")
                    .menu(&menu)
                    .tooltip("RustyZip")
                    .show_menu_on_left_click(false)
                    .on_tray_icon_event(|tray_icon, event| {
                        if let TrayIconEvent::Click {
                            button: MouseButton::Left,
                            button_state: MouseButtonState::Up,
                            ..
                        } = event
                        {
                            if let Some(win) = tray_icon.app_handle().get_webview_window("main") {
                                let _ = win.unminimize();
                                let _ = win.show();
                                let _ = win.set_focus();
                            }
                        }
                    })
                    .on_menu_event(|app_handle, event| match event.id.as_ref() {
                        "open" => {
                            if let Some(win) = app_handle.get_webview_window("main") {
                                let _ = win.unminimize();
                                let _ = win.show();
                                let _ = win.set_focus();
                            }
                        }
                        "hub_on" => {
                            let handle = app_handle.clone();
                            std::thread::Builder::new()
                                .name("rzy-hub-on".to_string())
                                .spawn(move || {
                                    let _ = hub_commands::set_remote_hub_enabled_internal(
                                        &handle,
                                        true,
                                        hub_commands::HubServiceSelection::default(),
                                    );
                                    let _ = handle.emit("hub-status-changed", ());
                                })
                                .ok();
                        }
                        "hub_off" => {
                            let handle = app_handle.clone();
                            std::thread::Builder::new()
                                .name("rzy-hub-off".to_string())
                                .spawn(move || {
                                    let _ = hub_commands::set_remote_hub_enabled_internal(
                                        &handle,
                                        false,
                                        hub_commands::HubServiceSelection::default(),
                                    );
                                    let _ = handle.emit("hub-status-changed", ());
                                })
                                .ok();
                        }
                        "quit" => {
                            if let Some(state) = app_handle.try_state::<AppState>() {
                                state
                                    .quitting
                                    .store(true, std::sync::atomic::Ordering::SeqCst);
                            }
                            app_handle.exit(0);
                        }
                        _ => {}
                    });

                if let Some(icon) = app.default_window_icon().cloned() {
                    tray = tray.icon(icon);
                }
                tray.build(app)?;
            }

            if auto_start {
                let handle = app.handle().clone();
                std::thread::Builder::new()
                    .name("rzy-link-autostart".to_string())
                    .spawn(move || {
                        if let Some(st) = handle.try_state::<AppState>() {
                            let _ = st.start_link_server_internal(None);
                        }
                    })
                    .ok();
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            fs_commands::list_drives,
            fs_commands::list_directory,
            search_commands::search_files_cmd,
            search_commands::cancel_file_search_cmd,
            fs_commands::open_in_explorer_cmd,
            fs_commands::scan_folder_archives_cmd,
            fs_commands::delete_local_paths_cmd,
            fs_commands::rename_local_path_cmd,
            archive_commands::compress_pro_cmd,
            archive_commands::list_archive_cmd,
            archive_commands::extract_all_cmd,
            archive_commands::extract_single_cmd,
            archive_commands::extract_selected_cmd,
            archive_commands::read_entry_text_cmd,
            archive_commands::read_entry_preview_image_cmd,
            archive_commands::modify_archive_cmd,
            archive_commands::modify_zip_cmd,
            archive_commands::test_archive_cmd,
            archive_commands::repair_archive_cmd,
            archive_commands::generate_recovery_cmd,
            archive_commands::convert_to_rzx_cmd,
            archive_commands::convert_archive_cmd,
            archive_commands::cancel_active_job_cmd,
            doc_commands::parse_document_cmd,
            doc_commands::parse_archive_document_cmd,
            doc_commands::read_pdf_bytes_cmd,
            doc_commands::read_archive_pdf_bytes_cmd,
            doc_commands::open_document_default_app_cmd,
            toolkit_commands::search_archives_cmd,
            toolkit_commands::find_duplicates_cmd,
            toolkit_commands::shred_paths_cmd,
            link_commands::get_link_status_cmd,
            link_commands::start_link_server_cmd,
            link_commands::stop_link_server_cmd,
            link_commands::update_link_config_cmd,
            link_commands::regenerate_link_credentials_cmd,
            link_commands::discover_phones_cmd,
            link_commands::pair_phone_cmd,
            link_commands::ping_phone_cmd,
            link_commands::send_files_to_phone_cmd,
            link_commands::list_remote_archives_cmd,
            link_commands::peek_remote_archive_cmd,
            link_commands::pull_remote_entry_cmd,
            link_commands::forget_trusted_peer_cmd,
            addons_commands::list_addons_cmd,
            addons_commands::install_addon_cmd,
            addons_commands::launch_addon_cmd,
            addons_commands::uninstall_addon_cmd,
            addons_commands::check_addon_updates_cmd,
            system_commands::get_context_menu_status_cmd,
            system_commands::set_context_menu_enabled_cmd,
            system_commands::get_startup_action_cmd,
            system_commands::take_start_minimized_cmd,
            system_commands::get_start_with_windows_cmd,
            system_commands::set_start_with_windows_cmd,
            system_commands::get_desktop_settings_cmd,
            system_commands::save_desktop_settings_cmd,
            system_commands::apply_window_surface_cmd,
            system_commands::get_default_paths_cmd,
            system_commands::get_app_version_cmd,
            system_commands::get_changelog_cmd,
            system_commands::open_external_url_cmd,
            system_commands::download_and_run_installer_cmd,
            system_commands::set_prevent_sleep_cmd,
            system_commands::get_incomplete_cache_info_cmd,
            system_commands::clear_incomplete_cache_cmd,
            mirror_commands::get_mirror_status_cmd,
            mirror_commands::download_scrcpy_cmd,
            mirror_commands::start_mirror_cmd,
            mirror_commands::stop_mirror_cmd,
            mirror_commands::adb_pair_wireless_cmd,
            mirror_commands::adb_connect_wireless_cmd,
            mirror_commands::enable_usb_direct_link_cmd,
            hub_commands::get_remote_hub_status_cmd,
            hub_commands::set_remote_hub_enabled_cmd,
            hub_commands::toggle_single_hub_service_cmd,
            hub_commands::sunshine_pair_pin_cmd,
            hub_commands::sunshine_optimize_gpu_cmd,
            hub_commands::get_display_mode_cmd,
            hub_commands::set_phone_display_mode_cmd,
            hub_commands::get_touch_prefs_cmd,
            hub_commands::set_touch_prefs_cmd,
            share_commands::get_share_status_cmd,
            share_commands::create_share_cmd,
            share_commands::stop_share_cmd,
        ])
        .build(tauri::generate_context!())
        .expect("error while building RustyZip Desktop");

    app.run(|app_handle, event| {
        if let RunEvent::Exit = event {
            // Layer 2 Auto-Restore: always restore original display mode on clean app exit
            let _ = rpr_core::display::restore_display_mode_if_needed();
            if let Some(state) = app_handle.try_state::<AppState>() {
                let _ = state.stop_link_server_internal();
                state.stop_mirror_internal();
                state.shares.stop_all();
            }
        }
    });
}
