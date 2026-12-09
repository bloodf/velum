# Velum status

Owner standing rule: nothing may remain stub/demo-only. Prefer **blocked-on-owner** over fake success.

**No unimplemented UI (app-wide):** remove any menu item, button, tab, row, sheet entry, or toggle whose feature is not actually implemented and working. No “coming soon”, disabled placeholders, or dead links — covers library top bar, FAB overlay, Explore, Integrations, AutoFlow, Device, Templates, recording detail menus, share sheet, onboarding, desktop layout, and Settings. Velum has **no telemetry / analytics / crash reporting**; do not expose opt-in toggles or strings that imply otherwise.

## Working

### Protocol / BLE
- [x] Pluggable `RecorderDriver` registry (`:recorder`): Plaud (only hardware-tested family) + Omi/Friend/DIY XIAO (`#15`, `#16`, read-only GATT) + Pocket/OpenPocket (`#17`, allow-list `PocketWriteGuard`) + Soundcore Work D3200 (`#432`, deny-by-default `SoundcoreWriteGuard`), all wired into Kable scanner, `DeviceViewModel`, and `DeviceScreen` with community-tested badges and simulated-peripheral E2E tests — **only Plaud is hardware-tested; non-Plaud drivers are community-tested / hardware-unverified**
- [x] Protocol-20 framing, unlock (FE10/FE11/FE12), handshake, list (26), download (28/type-2/29), battery (9)
- [x] Forbidden opcodes never sent: **5, 30 (delete file, receive-only), 104, 128, 0xFE20, 143 (OTA)**; never write settings **4 / 26** (every model)
- [x] Unused cmds left alone: 5, 13, 38, 50, 51, 109, 141, 142, 145, 151
- [x] Fixed session key/nonce/aad; plaintext = `seq ‖ packet`; FE10 snSignature on every connect (prot ≥ 20)
- [x] Cmd 138 feature bit 0x08 (AES-GCM Wi-Fi); SoftAP + **WebSocket `:8081`** (`org.java_websocket`, Plaud parity) with token preamble, fixed session nonce, BLE fallback (JVM fake E2E green; confirm on hardware). SoftAP per-socket bind is attempted, not proven: see `docs/protocol/WIFI_FAST_PATH.md` (#8)
- [x] Android: `allowBackup=false`, cleartext off, networkSecurityConfig + dataExtractionRules; release R8 on
- [x] Model downloads: HTTPS + SHA-256 required (streaming hash + atomic rename); ASR catalog pins included
- [x] BYO API base URL validated (`AiBaseUrl`: HTTPS except localhost; block link-local metadata)
- [x] `VelumApplication` process-scoped `AppContainer` / `AiRuntimeHolder` for WorkManager cold start
- [x] Project **881/883** Note Pro family (no OTA)
- [x] Per-model command tables (`DeviceModel` / `CommandTable`)
- [x] **Device capability registry** — auto-detect on scan/connect (product code + name prefix); gate Wi‑Fi SoftAP; show model name on device screen
- [x] `PlaudDeviceClient` + JCA `SessionCipher` / `FileDecryptor` (Android + JVM)
- [x] `FakeBleTransport` / `FakePlaudPeripheral` + JVM E2E unlock→download→decrypt (rejects empty FE10)
- [x] Device screen: scan / connect / sessions / battery when identity keys imported
- [x] Static analysis notes: `docs/APK_ANALYSIS.md`

### Supported devices matrix

| Model | Product code(s) | BLE protocol | Wi‑Fi SoftAP `:8081` | Audio formats | Notes |
|---|---|---|---|---|---|
| Plaud One | 860 | 30–39 | Yes (if handshake) | Ogg Opus in PLAUD.AI | ECC unlock |
| NotePin | 880 | 20–29 | Yes (if handshake) | Ogg Opus / ADPCM | |
| NotePin S | 882 | 20–29 | Yes (if handshake) | Ogg Opus / ADPCM | |
| Note Pro | 881, 883 | 20–29 | Yes (if handshake) | Ogg Opus in PLAUD.AI | Never send 143 OTA |
| Note | 888 | 10–29 | **No** | Raw Opus / Ogg Opus | BLE transfer only |
| Unknown / newer same protocol | other | 20–39 (default) | Attempt after handshake | Ogg Opus (conservative) | Refined by handshake |

Phone-only / external (no Plaud required):

| Source | Path | Pipeline |
|---|---|---|
| Phone mic (+ BT headset / USB mic) | Mic FGS, pause/resume, markers, input-source picker | Same ASR → diarize → summary |
| SAF / share sheet (“Open with Velum”) | mp3, m4a/aac, wav, ogg/opus, flac, amr, 3gp, webm, mp4 | MediaCodec normalize → PCM WAV 16 kHz → same pipeline; SHA-256 dedupe |
| USB OTG / SD / sync folder | SAF tree watched folders + re-sync | Same import pipeline |
| User template JSON | Templates → JSON import | Upserts local templates; built-ins untouched |

### Audio / AI
- [x] Ogg demux + Opus decode (kopus) → PCM 16 kHz mono (same contract as import; OpusHead rate/channels are metadata only, #95)
- [x] OpenAI-compatible API: URL / key / model list refresh / transcribe / chat (BYO URL only; no Plaud hosts)
- [x] Per-task Local vs API settings (mix allowed); **default Local** for every task
- [x] `resolveModeOrPrompt`: Local when model Ready, else UI prompts Download or switch to API
- [x] `RecordingProcessor`: decode → ASR → diarize → Markdown transcript → summarize → DB
- [x] Glossary + memory injected into ASR `initial_prompt` / LLM system prompts
- [x] Map-reduce summarization for long transcripts
- [x] LocalModelManager: real Ktor download + archive extract + disk Ready checks + **SHA-256 verify**
- [x] ASR catalog URLs (Parakeet / Whisper turbo / Whisper Tiny / SenseVoice from k2-fsa)
- [x] Tiny / low-end ASR: **Whistle** (Needle JNI, 16.9 MB, Apache-2.0) for en/de/fr/es/it/nl/pl on low RAM / Tiny tier; **Whisper Tiny** for pt and other important languages; SHA-verified `.cact` download; manual Auto/Tiny/Standard/Quality override → `docs/WHISTLE_EVAL.md`
- [x] Android 15+ **16 KB page size**: `libvelum_needle` linked with `-Wl,-z,max-page-size=16384` (NDK r28+); sherpa-onnx/onnxruntime, LiteRT-LM, kopus, androidx.graphics-path 16 KB-aligned; `useLegacyPackaging=false`; CI `zipalign -c -P 16` + `llvm-readelf` PT_LOAD ≥ 0x4000 on 64-bit libs
- [x] Dark-theme primary buttons: `VelumOnBlack` / Material `onPrimary` (no white-on-white); WCAG AA contrast test
- [x] Model catalog + onboarding copy is user-facing (pt-BR + en); no engine/JNI/doc jargon in UI; recommended-model pack on first run
- [x] Voice profiles: encrypted embeddings, multi-sample centroid, auto-label + confidence, refine on confirm, CRUD/merge/export/import, management screen
- [x] Streaming ASR catalog packs (Zipformer EN mobile / ES Kroko / multilingual) with verified SHA-256
- [x] Diarization + embedding + LLM catalog URLs + verified SHA-256 (pyannote, 3D-Speaker preferred, WeSpeaker, TitaNet, Gemma E4B/E2B LiteRT-LM, Qwen3-4B GGUF) — see `docs/LOCAL_MODELS_RESEARCH.md` §8
- [x] Android sherpa-onnx `OfflineRecognizer` (Parakeet / Whisper / SenseVoice)
- [x] `StreamingTranscriber` (Android OnlineRecognizer when streaming pack Ready; else overlapping Offline windows)
- [x] Phone mic: runtime RECORD_AUDIO + rationale → PCM WAV (`MicCapture` / `WavWriter`) → process via WorkManager
- [x] Mic foreground service (`MicRecordingService`, `FOREGROUND_SERVICE_MICROPHONE`) + Pause/Stop notification; process-death WAV recover (`WavWriter.recoverOrFinalize`); POST_NOTIFICATIONS on API 33+
- [x] Mic first-class: pause/resume, markers, input-source picker (Mic / VoiceCommunication / Unprocessed / Camcorder for BT/USB routes)
- [x] External import hub + share intents + watched SAF folders + MediaCodec normalize + hash dedupe
- [x] Phone-first onboarding: Use phone mic / Import from a recorder / Connect a Plaud
- [x] Device session download FGS (`SessionDownloadService`, `connectedDevice`, or `dataSync` without `BLUETOOTH_CONNECT`), started and stopped with the download notification (#85). Background, Doze and process-death behaviour on real hardware is still unverified. Wi-Fi fast transfer is not wired into the app in 1.0, so BLE is the only path it covers today.
- [x] Processing FGS via WorkManager `setForegroundAsync` (`FOREGROUND_SERVICE_DATA_SYNC`) on `RecordingProcessWorker`
- [x] Live record UI with partial Markdown (mic when permitted; with no streaming model the pane says so and the audio is saved)
- [x] Mind-map from summary H2 + list items ("Mapa mental" sheet)
- [x] Local diarization + cosine voice profiles (`VoiceProfileStore`); preferred embedding `3dspeaker-eres2net-base`
- [x] Local LLM LiteRT-LM on Android when Gemma Ready (with no model selected: the best downloaded Gemma, else `gemma-4-e2b`, which the first-run recommendation downloads)
- [x] Ask AI on recording notes via local/`AiTaskRouter` LLM (no Plaud ask endpoints)
- [x] Compose Markdown preview for Fontes / Notas (deterministic Compose renderer: bold speakers, timestamps, headings/lists, task checkboxes; Roborazzi fixtures seed diarized transcript + summary)
- [x] Summary/template H2 headings follow output language (pt-BR / en pinned; other langs via LLM instruction) — `SummaryLocalization`
- [x] Dark theme + TalkBack labels + 48 dp chrome targets + secondary ink contrast; player disabled without local audio
- [x] Generate sheet + retranscribe launch processor
- [x] AutoFlow matcher + runner on matching recordings
- [x] AutoFlow post-actions: share Markdown intent / calendar ACTION_INSERT / folder export / webhook / Slack / Notion (gated on configuration)
- [x] WorkManager (`RecordingProcessWorker`) + `ThermalMonitor` pause/resume + DB checkpoints (`paused_thermal`)
- [x] First-run UX guiding model downloads (or Use API / Skip) → Model manager / Account
- [x] CI E2E: Fake BLE → mock API ASR/LLM → Markdown in DB (`DeviceToSummaryE2ETest`)

### Local data / search / templates
- [x] SQLite FTS5 over recording title+transcript+summary and templates (raw `SqlDriver` DDL/MATCH — SQLDelight dialect SOEs on FTS5); Files/Templates search uses FTS with `ListSearch` fallback
- [x] Glossary + memory tables in `Velum.sq`; CRUD under Personalization / Memory
- [x] Local JSON/Markdown templates create/edit persist locally (community/cloud templates removed)
- [x] Built-in catalog: **15 Velum originals** + curated **1,500 Plaud** templates (100×15 categories; unique names within category; lazy classpath asset) + optional Velum PR contributions (`contributor` credit on detail only). Plaud author/official stay in JSONL + `docs/TEMPLATES_CREDITS.md` (not shown in app UI). Discover: category tabs, FTS over name/description/body, popularity sort. Local JSON importer kept (`TemplateJsonImporter`). Sync via `scripts/sync-plaud-templates.sh`
- [x] Official-template baseline (#101): the 41-row official baseline (`core/src/jvmTest/resources/templates/official_baseline.txt`) is the current official set and is enforced by `TemplateHygieneCatalogTest`. The Featured floor (100 distinct exact bodies per category, renamed copies counted once) is enforced by the same test.
- [ ] Official-template external inventory check (#101): **blocked (#101 owner decision)**. No citable authoritative inventory exists given the Plaud branding rules, so the baseline is not checked against one. Nothing is invented to fill a gap.
- [x] CalendarProvider read current/next event title to name recordings after sync (permission-denied reported clearly)
- [x] Runtime READ_CALENDAR permission with rationale (Integrations + AutoFlow blocked path)

### Integrations (no owner OAuth registration)
- [x] Framework: `IntegrationRegistry` + Keystore `IntegrationAuthStore` / `WebhookSettingsStore`; OAuth providers omitted until client ID registered
- [x] Obsidian / local folder: SAF picker + persistable URI; Markdown + YAML frontmatter (`MarkdownNoteExport`); AutoFlow `folder_export`
- [x] Webhook: HTTPS URL + optional HMAC-SHA256 (`X-Velum-Signature`); schema v1 + retries; docs in `docs/WEBHOOK.md`; AutoFlow `webhook`
- [x] Slack (Incoming Webhook) + Notion (internal integration token): manual send from a recording and AutoFlow `slack` / `notion`; docs in `docs/SLACK_NOTION.md` (#59, #61)
- [x] On-device OAuth 2.0 + PKCE (S256) engine (`OAuthPkce.kt`, `MultiProviderOAuthStore`, `OAuthTokenClient`) with user-supplied client ID override (`VELUM_GOOGLE_CLIENT_ID`, `VELUM_MICROSOFT_CLIENT_ID`; setup guide in `docs/OAUTH_SETUP.md`) (`#49`, `#50`)
- [x] Google Workspace clients (`GoogleCalendarClient` with offline device fallback, `GoogleDocsExporter`, `GoogleDriveExporter` resumable 308 upload, `GmailDraftClient` draft-only) and Microsoft 365 Graph clients (`OutlookCalendarClient`, `OneDriveExporter` resumable upload session, `OneNoteExporter`, `TeamsPoster` confirmation-guarded), all verified with Ktor `MockEngine` tests (`#51`–`#58`)
- [ ] Owner: register official Google Cloud OAuth client (`#49`) and Azure Entra app (`#50`) — OAuth rows stay hidden in `IntegrationRegistry` until configured

### macOS Desktop Meeting App (#30–#34, #45)
- [x] Native Swift helper (`tools/macos-helper/VelumMacosHelper.swift`, `:composeApp:buildMacosHelper`): ScreenCaptureKit system audio + AVFoundation mic synchronized 2-channel 16 kHz PCM16 WAV capture (`L = Mic / You`, `R = System Audio / Remote`), TCC permission checks, CoreAudio input device list, EventKit calendar + attendees, Security Keychain, and active meeting detection (`#30`, `#32`, `#33`)
- [x] Dual-channel meeting speaker attribution (`DualChannelMeetingPipeline`, wired into `RecordingProcessor` for `source = "desktop_meeting"` and `DesktopMicCapture`): mic channel attributed to `You`, system audio channel diarized into remote speakers with voice-profile and calendar-attendee matching (`#30`, `#31`)
- [x] macOS local STT (`LocalAsrRuntime.jvm.kt` sherpa-onnx CLI runner + `SherpaTokenSegmenter`, `StreamingTranscriberFactory.jvm.kt` chunked streaming transcriber) (`#31`)
- [x] macOS Keychain `SecureStore` (`MacosKeychainStore`, default in `DesktopSecureStore`, closing desktop S15) + EventKit `MacosCalendarEventProvider` (`#32`, `#33`)
- [x] Desktop UX parity: `/usr/bin/afconvert` normalization for mp3/m4a/aac/flac/caf/aiff, Compose Desktop `Tray` menu bar, startup orphan PCM spill sweep, locale fix, DMG packaging script (`scripts/build-macos-dmg.sh`), and `.github/workflows/release-macos.yml` (`#33`; Apple Developer ID signing/notarization secrets remain owner release step)
- [x] Local read-only JSON-RPC 2.0 MCP server + CLI (`VelumMcpServer`, `VelumCli`: `list_recordings`, `search_recordings`, `get_recording`, `list_speakers`, `list_templates`) (`#34`)

### iOS 1.0 (#35–#37, #46 — software & CI complete; physical iPhone + Apple Developer account owner-gated)
- [x] Keychain-backed `IosSecureStore` (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, device-local, no iCloud sync; closes iOS S15) + `IosSecureStoreTest` (`#35`)
- [x] CryptoKit AES-256-GCM `ProfileCipher.ios.kt` (replacing passthrough) + `IosProfileCipherTest` (`#36`)
- [x] Xcode project (`iosApp/project.yml`), `UIBackgroundModes: [audio, bluetooth-central]`, `CFBundleDocumentTypes` (`public.audio`), `PrivacyInfo.xcprivacy` ("Data Not Collected"), `scripts/check-ios-plist.sh`, and macOS `ios-build` CI job in `.github/workflows/ci.yml` (`#35`, `#36`, `#37`)
- [x] On-device iOS AI bridge (`LocalAiRuntime.swift` -> `sherpa-onnx @ 1.13.8` + `LiteRT-LM @ 0.16.1`), `AVAudioRecorder` mic capture, `IosChunkedStreamingTranscriber`, Files/share-sheet import (`#36`)
- [x] Fastlane TestFlight/App Store lanes (`iosApp/fastlane/`), EN/PT-BR metadata, `.github/workflows/release-ios.yml`, and `docs/IOS_RELEASE.md` (`#37`)
- [ ] Owner: physical iPhone BLE unlock/download + thermal check (`#35`, `#36`) and Apple Developer secrets for TestFlight/App Store (`#37`)

### Serverless P2P Sync (#65–#73)
- [x] Pure-Kotlin RFC 7748 X25519 + HKDF-SHA256 + 3-message Noise-style mutually authenticated forward-secret handshake + monotonic-nonce ChaCha20-Poly1305 `EncryptedSyncChannel` (`X25519.kt`, `PairedPeerStore.kt`, `SyncCryptoSession.kt`, `docs/P2P_SYNC_SECURITY.md`) (`#68`)
- [x] Device pairing via single-use QR URI (`velum-pair://v1?...`) + Beans-style 4-word passphrase (`SyncPairing.kt`), peer rename & revocation (`#65`)
- [x] SQLDelight v8 CRDT sync engine (`7.sqm`, `SyncEngine.kt`: per-field LWW `HlcClock`/`SyncRecord`, tombstones, drift rejection, secret-stripping settings allowlist) + 64 KiB resumable SHA-256 content-dedup chunked audio (`ChunkedAudioTransfer.kt`) (`#69`)
- [x] Direct LAN TCP transport (`TcpSyncTransport.kt`), macOS mDNS advertiser (`MacosMdnsDiscovery.kt`), Android NSD discovery (`AndroidNsdDiscovery`) (`#66`)
- [x] Cross-network WebRTC DataChannel transport (`WebRtcSyncTransport.kt`: public STUN-only, copy-paste/QR Offer-Answer signaling, 16 KiB SCTP-safe chunking, explicit NAT/CGNAT diagnostics) (`#67`)
- [x] Offline fallbacks: `.vlmb` encrypted bundle bridge (`SyncBundleBridge.kt`, passphrase or paired-key) + 244-byte MTU Bluetooth stream transport (`BluetoothSyncTransport.kt`) (`#71`)
- [x] Background sync (`P2pSyncWorker`/`P2pSyncScheduler` unmetered + battery-not-low WorkManager on Android; `DesktopSyncDaemon` on macOS) + Settings `P2pSyncSettingsScreen` UI (`#70`, `#72`)

### Velum Cloud (`oss` vs `store` separation, #74–#84) & F-Droid (#27)
- [x] Strict `-PvelumFlavor=oss` (default) vs `-PvelumFlavor=store` separation in `composeApp/build.gradle.kts` with `scripts/check-oss-no-cloud.sh` CI guard proving `oss` APKs contain zero `:cloud-store` classes or endpoints (`#75`)
- [x] Public client contract (`core/src/commonMain/kotlin/dev/velum/core/cloud/CloudContracts.kt`) + `docs/CLOUD_CONTRACT.md` documenting free-forever scope (`#74`), contract (`#76`), private server boundary (`#77`), and LGPD/GDPR privacy/deletion (`#83`)
- [x] Store-only `:cloud-store` KMP module (`StoreCloudConfig`, `StoreAccountClient` `#78`, `StoreBillingClient` `#79`, `HostedAiClient` with 402 Local fallback `#80`, `CloudBackupRelayClient` client-side E2EE `#81`, `ManagedIntegrationBrokerClient` `#82`) verified with `StoreCloudClientsTest`
- [x] F-Droid dependency audit (`docs/FDROID_AUDIT.md`) + `metadata/dev.velum.app.yml` pinned to `velumFlavor=oss` (`#27`); full release ship-gate report in `docs/audit/release-readiness-2026-12.md` (`#107`)

### App surfaces
- [x] Search (Files / Templates)
- [x] Share / export Markdown (Android share sheet; desktop clipboard/file)
- [x] Trash + move-to-folder
- [x] FAB start recording (mic WAV) + import audio → processor
- [x] Find/replace on transcript
- [x] Preferences / personalization / languages persist
- [x] Key import UI (Settings → paste fields and/or Plaud JSON v1 → Keystore; optional templates as `plaud-import-*`) — see `docs/PLAUD_IMPORT.md`
- [x] Integrations screen: device calendar + folder export + webhook + Slack + Notion (working paths only; no placeholder OAuth rows)
- [x] Roborazzi phone screenshots (~1080×2400) in CI artifacts
- [x] Instrumented Compose UI smoke tests (`MainFlowUiTest`)
- [x] Signed debug APK as CI artifact — fixed `composeApp/debug.keystore` (android/androiddebugkey) so every CI debug build shares one signature (`adb install -r` without wipe)
- [x] UI comparison vs owner Plaud reference zip → `docs/UI_COMPARISON.md`
- [x] Hardware validation checklist for Note Pro owner runs → `docs/HARDWARE_VALIDATION.md`

## Reviews

- [x] Full security / systems / UX review → `docs/REVIEW_2026-10.md` (2026-10-26)
- [x] Critical/high/medium findings fixed on `main` (`eb2b2b6`, `aa2af18`, `c61e5ae`) except intentional deferrals listed in that doc
- [x] Forbidden opcodes **5 / 30 / 104 / 128 / 0xFE20 / 143** + settings **4 / 26** re-verified with client send-path tests

## In progress

- [x] Chunked / windowed ASR + BLE-to-file sync (Y14/Y17); PCM above ~48 MiB spills to temp file and is window-read (no 200 MiB hard fail)
- [x] Mic + processing foreground services (FOREGROUND_SERVICE) — mic `microphone` + processing `dataSync`
- [x] SoftAP + WebSocket `:8081` token preamble + BLE fallback (fixed AEAD nonce kept for Plaud parity, on BLE too: S13 in `docs/REVIEW_2026-10.md`). Per-socket bind is attempted, not proven: see `docs/protocol/WIFI_FAST_PATH.md` (#8)

### Release / distribution (code-ready; Play upload needs owner secrets)

- [x] Release signing reads `VELUM_UPLOAD_*` env / CI secrets; debug keystore never used for release
- [x] Tag workflow `.github/workflows/release.yml` builds signed AAB when secrets present
- [x] R8/ProGuard minify + shrink on release; crash-free process start (Keystore/`VoiceProfileStore` guarded)
- [x] Privacy policy `docs/PRIVACY.md` + About link (pt-BR + en); Play/F-Droid metadata under `fastlane/metadata/` + `metadata/dev.velum.app.yml`
- [x] OSV CI job (`osv-scan`); fixed AEAD nonce and segment keystream reuse (S13): **Accepted risk (owner decision, 2026-12-09)** for Plaud wire parity across BLE, files, and SoftAP Wi-Fi. See `docs/REVIEW_2026-10.md` (#28)
- [ ] Owner: create upload keystore, set GitHub secrets, push `v*` tag, complete Play Console data-safety + internal track
- [ ] Owner: decide Renovate PR #2; open F-Droid `fdroiddata` PR from `metadata/dev.velum.app.yml`

## Blocked on owner

- [ ] **One-time device identity values** (`snSignature` / `sn-sign` + bind token + optional RSA) from owner Plaud dump — **cannot be generated locally**. Import UI + JSON schema + unit tests ready (`docs/PLAUD_IMPORT.md`); waiting on Heitor export. Hardware checklist: `docs/HARDWARE_VALIDATION.md`.
- [ ] Confirm Ogg Opus rate/channels + PLAUD.AI decrypt against a real Note Pro capture
  - Synthetic coverage only (#95): `OggOpusPlaudSyntheticTest` (generated Ogg Opus mono/stereo x 8/12/16/24/48 kHz, malformed/truncated, PLAUD.AI round-trip, wrong key/nonce, tamper) and `OpusDecode16kMonoTest` (48 kHz stereo → 16 kHz mono: rate, channels, duration, pitch, OpusHead pre-skip dropped, multistream rejected). `OggOpusDecodeDeviceTest` (`:composeApp` androidInstrumentedTest, 3 tests: decrypt → native decode → 16 kHz mono, wrong key, MediaCodec normalizer) is compile-checked only until run on an emulator. Real-device rate/channels, listening and ASR quality remain unconfirmed (#7).
- [ ] Real Note Pro BLE unlock / reconnect / battery (#5) and FE10-only with E2EE off (#9) — **simulated coverage only** (#93, #97): `SimulatedPeripheralScenariosTest` (`:ble:jvmTest`) and `DeviceSimulatedPeripheralTest` (`:composeApp:testDebugUnitTest`) run synthetic identity against the in-process fake peripheral. Simulator success is not evidence of device support. The client tolerates an FE10-only unlock (no FE11) in simulation; whether a real Note Pro accepts it is unconfirmed (#9). Reproduce: `./gradlew :ble:jvmTest --rerun` and `./gradlew :composeApp:testDebugUnitTest --tests '*DeviceSimulatedPeripheralTest*'`.

## Removed (server inventory → local)

- Auth / billing / membership / Stripe / Shopify / telemetry (Datadog, PostHog, Crashlytics, Firebase Messaging)
- Plaud host URLs (`api.plaud.ai`, regional, `wss://realtime.plaud.ai`, …) — not present in app code; BYO OpenAI-compatible base URL only
- Community/cloud templates, hosted share links, teams, OTA catalogue, SoundPlus license
- Unimplemented chrome audit: Preferences “Help improve Velum” / usage-data toggle + `prefs.help_improve`; Preferences App lock (info-only dialog); Settings hub Current workspace (noop); Integrations “More apps coming” panel; Templates Photo-to-template create option; AutoFlow “Send suggestion” inert label; Template detail “Set for later” mislabel (replaced with Close)
- Settings redesign (local-only): sectioned hub (Devices / Recording / Transcription & AI / API / Speakers / Templates / Automation / Appearance / Storage & privacy / About); Account/profile/avatar chrome removed; library top-bar person → settings gear; theme + language prefs; Devices (Wi‑Fi prefer + auto-sync watched folders); Recording default mic; Storage usage + delete-audio-after-process; library export + wipe

## Confirm only on owner’s real Plaud Note Pro

- Live BLE advertise `portVersion` / project 881, unlock with owner keys, battery notify
- Screen-off and background download on real hardware. **Simulated only** (#94): `DownloadBackgroundDeviceTest` runs a paced simulated transfer on an emulator under the download service. An emulator can't show Doze, CPU suspend or a real BLE link, and instrumentation keeps the process alive, so it doesn't show the service is what keeps a real download running
- Full multi-hour download resume + CRC. **Simulated only** (#94): `ResumableSessionDownloadTest` and `TransferIntegrityTest` (`:ble:jvmTest`) cover a 2-hour synthetic transfer, resume after disconnects and integrity failures, and CRC handling against the fake peripheral. `DeviceResumeRestartTest` (`:composeApp:testDebugUnitTest`) covers resuming through `DeviceViewModel` from a partial left by an earlier process, kept in `filesDir/downloads`. Still unconfirmed on hardware (#6): whether a Note Pro honours a non-zero SYNC_FILE_START offset, whether chunk offsets are absolute (community protocol notes say so), how it answers SYNC_FILE_STOP and which CRC it reports (the only capture shows `0xFFFF`), real transfer time and battery drain. Offset gaps and short transfers are hard failures everywhere, because decryption is positional; real-device CRC mismatches are report-only. One real download under #6 should check the stop reply and the Ogg page CRCs of the result, and whether a resumed file decrypts: joining bytes across attempts assumes the device's encrypted file is the same on each transfer. Repeated chunks are compared with the stored bytes, but a device that honours the start offset sends none, so nothing checks the join on such a device except the CRC and the decrypt. It should also check that a hung Kable write honours cancellation, which the write timeouts depend on.
- On-device Parakeet/Whisper/Gemma quality + thermal throttling on physical silicon
- Whether FE10 alone works with E2EE off (no FE11) after one-time key import
- Wi-Fi SoftAP against real Note Pro hardware (JVM fake path is green)
