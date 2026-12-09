# Velum Cloud — Public Client Contract, Free-Forever Scope & Privacy (#74–#84)

## 1. Free-Forever Guarantee (`#74`)

All local-first and user-owned features remain **free forever** and are never degraded to promote subscriptions:
- On-device ASR (Parakeet, Whisper, SenseVoice, Whistle), speaker diarization, voice profiles, and local Gemma/LLM summaries.
- Bring-Your-Own OpenAI-compatible API endpoints (Ollama, LM Studio, vLLM, OpenAI, Anthropic-compatible gateways).
- Plaud hardware support and community-tested multi-device drivers (Omi/Friend, Pocket, Soundcore).
- macOS Desktop dual-channel meeting recording (microphone + ScreenCaptureKit system audio) and local MCP/CLI.
- Serverless E2EE P2P sync (LAN TCP/mDNS, public-STUN WebRTC, offline `.vlmb` bundles, Bluetooth).
- On-device OAuth 2.0 + PKCE third-party integrations (`docs/OAUTH_SETUP.md`).

Optional **Velum Cloud** (post-1.0, `store` builds only) sells convenience for users who prefer hosted best-in-class models, managed integration brokering, or cloud backup/relay without managing API keys or OAuth apps.

## 2. Strict `oss` vs `store` Build Boundary (`#75`, `#76`)

- **Default build (`-PvelumFlavor=oss`, GitHub Releases & F-Droid)**:
  - Does **not** depend on `:cloud-store`.
  - `BuildConfig.VELUM_CLOUD_ENABLED` is always `false`; `BuildConfig.VELUM_CLOUD_BASE_URL` is always `""`.
  - Verified in CI by `scripts/check-oss-no-cloud.sh`, which scans all `classes*.dex` in assembled `oss` APKs and fails if any `:cloud-store` class or endpoint string is present.
- **Store build (`-PvelumFlavor=store`, Google Play & App Store)**:
  - Includes `:cloud-store`, which remains completely inactive (`StoreCloudConfig.fromInjected(...) == null`) unless an HTTPS `VELUM_CLOUD_BASE_URL` is injected at build time from CI secrets.
  - Zero server source code, production URLs, or secrets ever exist in this public repository (`#77` private server repo pointer).

## 3. Public Client-Server Contract (`#76`, `#78`–`#82`)

Defined in `core/src/commonMain/kotlin/dev/velum/core/cloud/CloudContracts.kt`:
1. **Accounts (`#78`)**: `POST /v1/auth/signin` (Google/Apple ID token exchange), `DELETE /v1/account` (immediate full account & data deletion).
2. **Billing (`#79`)**: `POST /v1/billing/verify` (Play Billing purchase token / StoreKit 2 JWS validation), `GET /v1/billing/entitlement` (active status, plan, grace period).
3. **Hosted Metered AI (`#80`)**: `GET /v1/ai/quota`, `POST /v1/ai/transcribe`, `POST /v1/ai/summarize`. HTTP `402 Payment Required` returns `HostedAiResult.QuotaExceededFallbackToLocal` so the app cleanly falls back to on-device Local AI.
4. **E2EE Backup & Sync Relay (`#81`)**: `PUT/GET /v1/backup/{id}` receives **only** client-side `SealedBundle` ciphertext (PBKDF2-HMAC-SHA256 600k + ChaCha20-Poly1305); the server never receives plaintext or the user's passphrase. **Key-loss warning**: losing the E2EE passphrase makes cloud backups permanently unrecoverable. Relay endpoints (`/v1/relay/send`, `/v1/relay/poll`) forward opaque `EncryptedSyncChannel` frames for P2P sync (`#73`).
5. **Managed Integrations Broker (`#82`)**: `GET /v1/integrations`, `POST /v1/integrations/{provider}/connect-url`, `DELETE /v1/integrations/{provider}`, `POST /v1/integrations/{provider}/export`.

## 4. Privacy, Terms & LGPD/GDPR Compliance (`#83`)

- **No AI training**: User audio, transcripts, and summaries are never used to train foundation or hosted models.
- **Data minimization**: Ephemeral audio submitted to hosted transcription is deleted immediately after transcription completes unless the user explicitly enables encrypted cloud backup.
- **User rights (LGPD / GDPR)**: Export all data locally (`.vlmb` / Markdown) at any time; instant self-service deletion (`DELETE /v1/account`) purges account metadata, billing tokens, brokered OAuth tokens, and stored backups.
- **Owner-gated legal publication**: Final legal entity details, hosted privacy policy URL, and Terms of Service publication remain owner actions before enabling `store` cloud builds.
