# AI Duo Hybrid Assistant — Development Roadmap

## Product decision

Target device: Google Pixel 10a.
Mode: hybrid (on-device model + cloud model/provider).
Language and UX: Russian-first, dark interface, voice input and speech output.
Android access: maximum capability within Android's documented permission model and user-granted special access. No root requirement and no security bypasses.

## Current baseline audit (2026-12-21)

The existing `main` branch contains:
- Kotlin / Jetpack Compose Android application, package `com.aiduo.app`.
- Voice input/TTS approach using Android speech services.
- A phone-assistant panel with intents for calendar, alarm/reminder creation, document picker, and media-session controls requiring Notification Listener access.
- Node.js/Express backend that currently orchestrates YandexGPT + GigaChat.
- GitHub Actions workflow for a debug APK.

Known blockers and gaps:
- Android `API_BASE_URL` is still the placeholder `https://YOUR-BACKEND-HOST/`.
- Existing cloud flow is YandexGPT + GigaChat, not an OpenAI GPT provider.
- No on-device model runtime or model download/management yet.
- Document picker currently selects a file but does not parse its contents.
- Notification listener callbacks are empty; there is no notification-reading feature.
- No foreground assistant service, explicit capability registry, durable encrypted settings, or permission onboarding flow.
- Debug APK is not a production release and backend credentials must never be embedded in the APK.

## Target architecture

1. **Android app (Kotlin / Compose)**
   - Chat UI, voice capture and TTS.
   - Capability layer for intents, calendar, alarms, media sessions, document access, and optional notification access.
   - Explicit permission/status screen. Request permissions only when a feature is enabled.
   - Foreground service only for user-visible ongoing assistant sessions, with a persistent notification and clear stop control.
   - Local conversation store and user-controlled retention/export/deletion.

2. **Model router**
   - Provider interface with at least: on-device model and cloud provider.
   - Local-first routing for offline/private/basic tasks; cloud routing for tasks needing stronger reasoning or web-connected tools.
   - Clear UI indicator showing which provider handles each request.
   - Graceful offline fallback and configurable data-sharing controls.

3. **On-device inference**
   - Evaluate Android-compatible runtimes and quantized models against Pixel 10a memory, thermal, latency, and storage constraints before selecting a default model.
   - Download models only after explicit user choice; show model size and storage impact.
   - Never claim that a local model is GPT-6 or equivalent.

4. **Backend**
   - Provider adapters; secrets remain server-side.
   - Add an OpenAI-compatible provider only where account, regional availability, and network access permit.
   - Keep a configurable alternative cloud provider for supported regions.
   - TLS verification, authentication, rate limits, usage limits, request timeouts, redacted logs, and privacy notice.
   - Do not forward files, notification content, or personal data to cloud providers without explicit per-feature consent.

## Android access and safety boundaries

- "Maximum" means all supported capabilities after the user grants the relevant Android permissions or special access.
- Accessibility service, notification listener, microphone, contacts/calendar, and file access must each be disclosed and separately enabled where Android requires it.
- Do not collect passwords, bypass app sandboxing, defeat Play Protect, or automate sensitive financial/security actions.
- High-impact actions (sending messages, deleting data, purchases, account changes) require an in-app confirmation step.
- Provide a visible stop/pause control and an activity log for assistant-initiated actions.

## Milestones

### M0 — Baseline and build reliability
- Preserve current working app and backend.
- Verify CI build and fix reproducible build failures.
- Record package ID, signing strategy, SDK versions, and artifact provenance.

### M1 — Core app foundation
- Add settings/data layer, provider interface, capability registry, and permission onboarding.
- Remove placeholder backend URL from release path; configure environment-specific endpoints safely.

### M2 — Hybrid model routing
- Add local inference adapter and model lifecycle.
- Add cloud provider adapter and router policies.
- Test airplane-mode behavior and provider failover.

### M3 — Phone capabilities
- Implement document text extraction for supported formats.
- Add calendar read/write with runtime permissions where required.
- Add media controls and optional notification summaries with clear consent.
- Add foreground voice session and user-visible stop control.

### M4 — Reliability, privacy, and release
- Test on the actual Pixel 10a.
- Measure RAM, battery, thermal behavior, latency, and offline capability.
- Add tests, privacy disclosures, export/delete controls, and signed release build.

## Immediate next technical task

Inspect the complete Android UI and Gradle configuration, then introduce a small provider abstraction without changing existing behavior. Do not select or bundle a local model until an on-device benchmark on the target phone has established a safe memory/thermal budget.
