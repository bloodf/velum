# Velum Serverless P2P Sync — Security & Threat Model (#65–#73)

## Goals
Synchronize recordings, transcripts, notes, user templates, voice profiles, and non-secret preferences directly between a user's own devices (phone ↔ macOS desktop) with **no Velum server, no account, and no telemetry**.

## Cryptographic Design
1. **Static Identity Keys**: Each install generates a random 32-byte X25519 private key (`dev.velum.core.sync.X25519`) and a random `node-<hex>` identifier stored in platform secure storage (Android Keystore / macOS Keychain / iOS Keychain — never backed up to cloud).
2. **Pairing (`#65`)**:
   - Initiating device generates a single-use `velum-pair://v1?...` ticket (QR code + 4-word Beans-style passphrase fallback) valid for 5 minutes.
   - Once paired, each device pins the remote peer's static X25519 public key in `PairedPeerStore`.
   - Revoking a peer marks `revoked = true` and immediately rejects all subsequent handshakes from that public key.
3. **Mutually Authenticated Forward-Secret Handshake (`#68`)**:
   - Every transport session (LAN TCP, WebRTC DataChannel, Bluetooth) runs the 3-message Noise-style handshake (`SyncHandshake`):
     - Combines `ee`, `es`, `se`, and `ss` X25519 shared secrets (4-DH mutual authentication + forward secrecy).
     - Rejects all-zero low-order X25519 points (RFC 7748 §6.1).
     - Derives directional 32-byte keys (`initToResp`, `respToInit`) and transcript-bound confirmation tags (`confirmI`, `confirmR`) via RFC 5869 HKDF-SHA256.
     - Unpaired or revoked peers fail authentication before any application payload is sent.
4. **Transport-Independent Payload AEAD**:
   - Every framed payload is encrypted with RFC 8439 ChaCha20-Poly1305 (`dev.velum.protocol.ChaCha20Poly1305`) using monotonic 64-bit counter nonces (`0x00000000 || u64Le(seq)`) bound to sequence number AAD.
   - Replayed, reordered, truncated, or tampered frames abort the session immediately.
   - Session keys are zeroed in memory when the channel closes; keys and plaintext payloads are never logged.
5. **Offline Sealed Bundles (`#71`)**:
   - `.vlmb` bundles use `SealedBundle` (PBKDF2-HMAC-SHA256 600,000 iterations + random 16-byte salt + random 12-byte nonce + ChaCha20-Poly1305 AEAD over the entire header + payload).
   - Wrong passphrase, wrong paired key, or any single-byte modification raises `BundleUnreadableException` before mutating local data.
6. **Secret Exclusion**:
   - Synced settings allowlist only non-secret user preferences (`summary_language`, `default_template_id`, `glossary`). API keys, webhook secrets, Plaud identity keys, and local sync private keys are **never** included in sync payloads or bundles.

## Network & NAT Privacy Limitations
- **LAN (`#66`)**: mDNS/NSD (`_velum-sync._tcp.`) advertises only the service name and port on the local subnet. Corporate/guest Wi-Fi that blocks multicast can use manual `host:port` entry.
- **Cross-Network WebRTC (`#67`)**: Uses public STUN only (`stun.l.google.com:19302`, `stun.cloudflare.com:3478`) with serverless copy-paste/QR offer-answer signaling — zero Velum server and zero TURN relay by default. STUN servers observe only public IP/port for ICE candidate discovery; all application payloads remain E2EE inside `EncryptedSyncChannel`.
- **NAT Limitations**: Symmetric NAT and carrier-grade NAT (CGNAT) on both peers cannot punch direct UDP holes with STUN alone. When ICE fails, Velum surfaces a clear `SymmetricNatOrFirewall` / `IceTimeout` diagnostic and directs the user to LAN sync, an optional user-supplied TURN server, or offline `.vlmb` bundle transfer.
