<!-- impeccable:product-schema 1 -->
# Velum — Product Context

## Platform
adaptive

Velum ships from one Kotlin Multiplatform + Compose Multiplatform codebase across **Android** (phones & tablets), **iOS** (iPhone & iPad), and **macOS Desktop** (menu-bar & windowed meeting recorder), alongside the static marketing/documentation site in `website/`.

## Product & Audience
Velum is a local-first, privacy-respecting voice & meeting companion for hardware voice recorders and desktop meetings.
- **Primary users**: Professionals, researchers, journalists, and engineers who record conversations, interviews, and meetings and want accurate transcripts, speaker diarization, and structured summaries without surrendering audio to a vendor cloud.
- **Hardware support**: Plaud hardware recorders are first-class tested hardware. Community-tested recorders (Omi/DIY XIAO, Pocket, Soundcore D3200) are supported with explicit capability/write guards. On macOS Desktop, Velum captures dual-channel system audio (ScreenCaptureKit) + local microphone into synchronized meeting recordings.

## Core Principles & Non-Negotiables
1. **Local-first by default**: Speech-to-text (Sherpa ONNX), speaker diarization, embeddings, and on-device LLMs (Gemma 4, Phi-4 Mini, Qwen3, DeepSeek-R1 via LiteRT-LM) run locally. Remote APIs (OpenAI, Anthropic, and custom OpenAI/Anthropic-compatible endpoints) and serverless E2EE P2P sync are explicit user opt-ins.
2. **Strict `oss` vs `store` separation**: The `oss` flavor contains zero Velum Cloud code or endpoints (verified by DEX guard `scripts/check-oss-no-cloud.sh`).
3. **Calm, editorial, high-craft UI**: Monochrome charcoal & paper surfaces with crisp typographic hierarchy, clear state feedback, and subtle motion — never cluttered SaaS chrome or neon AI-slop gradients.
4. **Accessibility & platform fidelity**:
   - WCAG AA contrast (≥4.5:1) across both Light and Dark themes.
   - Respect Android `font_scale` and iOS Dynamic Type (`sp` units throughout; no hardcoded pixel text sizes).
   - Honor Reduce Motion (`Motion.reduceMotion()`) on all animations.
   - Preserve semantic accessibility trees on interactive controls (never attach `graphicsLayer` after `clickable` on primary buttons/tabs due to R8 a11y node splitting).
5. **No placeholders**: Never ship fake data, stubbed buttons, or unimplemented flows.
