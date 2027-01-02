# Share Link: send files to anyone, straight from the PC

**Intent.** Send files of up to 10 GB from the Windows PC to someone who has nothing installed, without uploading them anywhere first.

**What the user does.** In RustyZip Desktop, pick files, choose how long the link lives (1 hour / 24 hours / 7 days), optionally set a password, press **Create link**, and paste the link into a chat. The recipient opens it in a browser and downloads. **Stop** ends the link at once.

## Approaches
| | Recipient installs | Trade-off |
| --- | --- | --- |
| **Tailscale Funnel (chosen)** | nothing | Stable HTTPS host, relay cannot decrypt; non-configurable speed limit; enabled once per tailnet |
| Built-in P2P (`iroh`) | RustyZip | Usually direct and faster, but useless for a plain browser; possible later addition |
| Cloudflare Quick Tunnel | nothing | Extra binary, random host per run, Cloudflare terminates TLS, documented for testing only |

## Rules
- Only the exact files picked are reachable, by index. No directory listing and no path ever comes from a request. Folders are refused (compress them first).
- The server listens on `127.0.0.1` only. Each link has a 128-bit random token; unknown, stopped and expired links all answer the same 404.
- Downloads support `Range` / `If-Range`, so a browser can resume a large file. Files are streamed, never loaded whole.
- Expiry refuses new downloads but lets a running one finish. Stop cuts running downloads too.
- Passwords are kept only as a salted hash in memory; five wrong tries lock the link for 30 seconds.
- Links live in memory. Closing RustyZip ends all of them, and Funnel runs in the foreground (never `--bg`) so it does not outlive the app on a normal exit.
- Funnel runs only while a link exists, on a port (443, 8443, 10000) the user's own Tailscale Serve setup is not using. If it drops, it is restarted.
- The PC is kept awake while a link is active.

## Parts
- `rust-core/src/share.rs` (feature `share`, desktop only, so the Android library does not contain the server): links, HTTP server, Funnel process.
- `desktop/src-tauri/src/commands/share_commands.rs`: Tauri commands.
- `desktop/src/components/ShareLinkCard.tsx`: the share card, shown in Phone Link and in a dialog (`ShareModal.tsx`) opened from the Files toolbar, right-click menu, Inspector, and the Windows Explorer menu (`--share-link`). Picking a folder opens Compress instead.

## From the phone
The Android file manager and its PC file browser both offer **Share via Link**. The PC always hosts the link, because Tailscale does not offer Funnel to the Android app.

- Files on the PC: the phone sends `createShareLink` over the encrypted PC Link. The PC checks the paths against the same browsing rules as downloads (plus its save folder), creates the link and answers once it is public, within 45 seconds. If that fails, the link is removed.
- Files on the phone: they are sent to the PC's save folder first, then shared from there. The copy stays on the PC. A failed link can be retried without sending the files again.
- `ShareLinkSession.kt` keeps this going outside the activity; a PC that is too old answers with a request to update it.

## Not included
Folders, receiving files from others, links that survive a restart, stopping a link from the phone.
