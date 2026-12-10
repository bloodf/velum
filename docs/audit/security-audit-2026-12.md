# Velum Security Audit Report (2026-12)

Defensive source-first security audit conducted using **Cloudflare `security-audit-skill`** (network/crypto, desktop/mobile/local IPC, data lifecycle, supply-chain/archives) and **`vibe-security`** checklists.

## Fixed Findings

### High
1. **URL Validator Bypass (`AiBaseUrl`, `WebhookUrl`)**:
   - *Root cause*: String-prefix host extraction allowed RFC 3986 `@` userinfo bypasses (`http://localhost:80@attacker.example`), `#` fragments, trailing dots on metadata hosts, alternate-radix IP literals (decimal/hex/octal), and private RFC 1918 webhook targets.
   - *Fix*: Strict parser in `core/.../settings/AiBaseUrl.kt` shared by `WebhookUrl` (`WebhookSettingsStore.kt`) rejecting userinfo, fragments, whitespace/backslashes, alternate-radix IPs, link-local/unspecified/metadata hosts, and RFC 1918/ULA webhook ranges.
2. **Cross-Host Redirect Credential Leak (`HttpClientFactory.kt`)**:
   - *Root cause*: `createAiHttpClient()` left Ktor `followRedirects = true`, which forwards non-`Authorization` headers (`x-api-key` for Anthropic) across cross-host redirects and bypasses `AiBaseUrl` validation.
   - *Fix*: Disabled redirects (`followRedirects = false`) in `createAiHttpClient()`.
3. **Unconditional Desktop LAN TCP + mDNS Exposure & Pre-Auth OOM DoS (`TcpSyncTransport.kt`, `Main.kt`)**:
   - *Root cause*: Desktop auto-started `TcpSyncServer` + `dns-sd` mDNS broadcast even with zero paired peers; inbound handler accepted unbounded coroutines and 4 MiB frames pre-auth.
   - *Fix*: Gated `DesktopSyncDaemon.start()` on `activePeers().isNotEmpty()`, capped concurrent handlers with `Semaphore(8)`, enforced 4 KiB frame limit and 5 s timeout pre-auth before raising to 4 MiB post-auth, and tracked active sockets for shutdown cleanup.
4. **CWD-Relative Binary Hijacking in `MacosHelperLocator.kt`**:
   - *Root cause*: Unconditional relative CWD path lookup (`build/macos-helper/...`) ran before classpath resource extraction.
   - *Fix*: Removed unconditional CWD lookup (opt-in `-Dvelum.dev.helper=true` only), enforced `0700` POSIX permissions on `~/.velum/bin`, and verified extracted helper SHA-256 against bundled bytes before execution.

### Medium
5. **`DesktopSecureStore` Fallback File Permissions (`DesktopSecureStore.kt`)**: Atomic temp-file writes with `0700` dir and `0600` (`rw-------`) POSIX file permissions.
6. **OAuth PKCE State Verification & Secret Redaction (`OAuthPkce.kt`, `IntegrationConfig.kt`)**: Added constant-time `verifyCallbackState` + `parseAndVerifyCallbackCode` and redacted `toString()` on `OAuthPkceChallenge` and `OAuthTokenBundle`.
7. **Sync Audio Chunk Bounds & Retired-Key Pinning (`SyncEngine.kt`, `PairedPeerStore.kt`)**: Enforced `^[0-9a-f]{64}$` on `sha256Hex`, strict monotonic chunk offsets/sizes bounded by `offer.totalBytes`, and persisted retired public keys so revoked keys cannot be re-activated under a new `peerId`.
8. **Google Drive `sessionUri` & Gmail MIME Header Injection (`GoogleWorkspaceClients.kt`)**: Validated `sessionUri` pins `https://www.googleapis.com/upload/drive/` without `@`/`#` before sending Bearer tokens; stripped CR/LF and quotes from Gmail MIME headers.
9. **Temp Files & Sensitive Android Clipboard (`TempSessionFile.jvm.kt`, `RecordingFiles.desktop.kt`, `VelumMacosHelper.swift`, `ClipboardShare.android.kt`)**: Switched BLE temp files to `Files.createTempFile` (`0600`), `~/.velum/recordings` to `0700`, macOS WAV capture to `open(..., O_NOFOLLOW, 0o600)`, and added `android.content.extra.IS_SENSITIVE` for P2P pairing URIs and voice-profile backups.
10. **`cloud-store` Path Injection & Token-in-Query (`CloudBackupRelayClient.kt`, `ManagedIntegrationBrokerClient.kt`)**: Validated `backupId`/`provider` path segments (`^[a-zA-Z0-9._-]{1,64}$`) and moved relay `session_token` from GET query string to `X-Velum-Relay-Token` header.

### Low
11. **Trashed Recording Exposure in `VelumMcpServer` / `VelumCli`**: Filtered `trashed == 0L` on `get_recording`/`show` and `list_speakers`/`speakers`.
12. **JVM/Android `ModelArchiveExtractor`**: Rejected tar links/special files, zip Unix symlinks, root-colliding files, and added a 4 GiB cumulative extraction cap.
13. **Android Backup Exclusions**: Excluded `velum_export_folder.xml` and `velum_watched_folders.xml` in `data_extraction_rules.xml` and `backup_rules.xml`.

## Release-Signing Follow-Up (Requires Apple Developer Certificate)
- **macOS Keychain In-Process Migration**: When shipping signed macOS `.app`/`.dmg` releases with an Apple Developer ID, migrate `MacosKeychainStore` from the standalone helper CLI subcommands to an in-process signed `Security.framework` bridge using `kSecUseDataProtectionKeychain: true` and a `keychain-access-groups` entitlement so `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` is enforced by macOS app-group isolation.
