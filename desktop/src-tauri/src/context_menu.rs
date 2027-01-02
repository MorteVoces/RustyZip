#[cfg(windows)]
mod win_impl {
    use winreg::enums::{HKEY_CURRENT_USER, KEY_READ, KEY_WRITE};
    use winreg::RegKey;

    const ARCHIVE_EXTS: &[&str] = &[
        ".rzx", ".zip", ".7z", ".rar", ".tar", ".gz", ".tgz", ".xz", ".bz2", ".zst", ".iso",
    ];

    fn current_exe_quoted() -> Result<String, String> {
        let exe = std::env::current_exe().map_err(|e| format!("Failed to locate exe: {}", e))?;
        Ok(format!("\"{}\"", exe.to_string_lossy()))
    }

    fn write_shell_verb(
        classes: &RegKey,
        subkey_path: &str,
        label: &str,
        icon_val: &str,
        command_val: &str,
    ) -> Result<(), String> {
        let (key, _) = classes
            .create_subkey(subkey_path)
            .map_err(|e| format!("Registry write failed ({}): {}", subkey_path, e))?;
        key.set_value("", &label)
            .map_err(|e| format!("Failed to set menu label: {}", e))?;
        key.set_value("Icon", &icon_val)
            .map_err(|e| format!("Failed to set menu icon: {}", e))?;

        let (cmd_key, _) = key
            .create_subkey("command")
            .map_err(|e| format!("Failed to create command subkey: {}", e))?;
        cmd_key
            .set_value("", &command_val)
            .map_err(|e| format!("Failed to set command value: {}", e))?;
        Ok(())
    }

    const SHARE_VERB: &str = r"*\shell\RustyZipShareLink";

    fn write_share_verb(classes: &RegKey) -> Result<(), String> {
        let exe_quoted = current_exe_quoted()?;
        write_shell_verb(
            classes,
            SHARE_VERB,
            "Share via Link (RustyZip)",
            &format!("{},0", exe_quoted),
            &format!("{} --share-link \"%1\"", exe_quoted),
        )
    }

    /// People who installed the menu before "Share via Link" existed get it without reinstalling.
    pub fn add_missing_entries() {
        if !is_context_menu_enabled() {
            return;
        }
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        if let Ok(classes) =
            hkcu.open_subkey_with_flags(r"Software\Classes", KEY_READ | KEY_WRITE)
        {
            if classes.open_subkey_with_flags(SHARE_VERB, KEY_READ).is_err() {
                let _ = write_share_verb(&classes);
            }
        }
    }

    fn delete_shell_verb(classes: &RegKey, subkey_path: &str) {
        let _ = classes.delete_subkey_all(subkey_path);
    }

    pub fn is_context_menu_enabled() -> bool {
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        hkcu.open_subkey_with_flags(
            r"Software\Classes\*\shell\RustyZipCompress",
            KEY_READ,
        )
        .is_ok()
    }

    pub fn set_context_menu_enabled(enabled: bool) -> Result<bool, String> {
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        let (classes, _) = hkcu
            .create_subkey_with_flags(r"Software\Classes", KEY_WRITE)
            .map_err(|e| format!("Failed to open HKCU\\Software\\Classes: {}", e))?;

        if enabled {
            let exe_quoted = current_exe_quoted()?;
            let icon_val = format!("{},0", exe_quoted);
            let cmd_compress = format!("{} --compress \"%1\"", exe_quoted);
            let cmd_send = format!("{} --send-to-phone \"%1\"", exe_quoted);
            let cmd_extract = format!("{} --extract \"%1\"", exe_quoted);
            let cmd_extract_here = format!("{} --extract-here \"%1\"", exe_quoted);

            write_shell_verb(
                &classes,
                r"*\shell\RustyZipCompress",
                "Compress with RustyZip",
                &icon_val,
                &cmd_compress,
            )?;
            write_shell_verb(
                &classes,
                r"*\shell\RustyZipSendPhone",
                "Send to Phone (RustyZip)",
                &icon_val,
                &cmd_send,
            )?;
            write_shell_verb(
                &classes,
                r"Directory\shell\RustyZipCompress",
                "Compress with RustyZip",
                &icon_val,
                &cmd_compress,
            )?;
            write_shell_verb(
                &classes,
                r"Directory\shell\RustyZipSendPhone",
                "Send to Phone (RustyZip)",
                &icon_val,
                &cmd_send,
            )?;

            write_share_verb(&classes)?;

            for ext in ARCHIVE_EXTS {
                let path_here =
                    format!(r"SystemFileAssociations\{}\shell\RustyZipExtractHere", ext);
                write_shell_verb(
                    &classes,
                    &path_here,
                    "Extract Here (RustyZip)",
                    &icon_val,
                    &cmd_extract_here,
                )?;
                let path = format!(r"SystemFileAssociations\{}\shell\RustyZipExtract", ext);
                write_shell_verb(
                    &classes,
                    &path,
                    "Extract with RustyZip...",
                    &icon_val,
                    &cmd_extract,
                )?;
            }
            Ok(true)
        } else {
            delete_shell_verb(&classes, r"*\shell\RustyZipCompress");
            delete_shell_verb(&classes, r"*\shell\RustyZipSendPhone");
            delete_shell_verb(&classes, SHARE_VERB);
            delete_shell_verb(&classes, r"Directory\shell\RustyZipCompress");
            delete_shell_verb(&classes, r"Directory\shell\RustyZipSendPhone");
            for ext in ARCHIVE_EXTS {
                let path_here =
                    format!(r"SystemFileAssociations\{}\shell\RustyZipExtractHere", ext);
                delete_shell_verb(&classes, &path_here);
                let path = format!(r"SystemFileAssociations\{}\shell\RustyZipExtract", ext);
                delete_shell_verb(&classes, &path);
            }
            Ok(false)
        }
    }
}

#[cfg(not(windows))]
mod win_impl {
    pub fn add_missing_entries() {}

    pub fn is_context_menu_enabled() -> bool {
        false
    }

    pub fn set_context_menu_enabled(_enabled: bool) -> Result<bool, String> {
        Err("Windows Explorer context menu is only available on Windows".to_string())
    }
}

pub use win_impl::{add_missing_entries, is_context_menu_enabled, set_context_menu_enabled};
