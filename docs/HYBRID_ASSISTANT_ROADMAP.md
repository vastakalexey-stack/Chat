# AI Duo Hybrid Assistant — Development Roadmap

## Product decision

Target device: Google Pixel 10a.
Mode: hybrid (on-device model + cloud model/provider).
Language and UX: Russian-first, dark interface, voice input and speech output.
Android access: maximum capability within Android's documented permission model and user-granted special access. No root requirement and no security bypasses.
Authentication preference: sign in with the user's existing ChatGPT account using the official OpenAI browser-based authorization flow; do not ask the user to find, create, paste, or manage an API key.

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

## ChatGPT account sign-in — required product behavior

Use OpenAI's official **Sign in with ChatGPT / open-source local app** authorization path as the preferred OpenAI connection. The intended UX is:
1. User taps **Continue with ChatGPT** inside AI Duo.
2. Android opens the system browser for OpenAI sign-in; user authenticates with the existing ChatGPT account and chooses the account/workspace.
3. The consent screen separately requests permission to use eligible ChatGPT plan allowance for AI requests. Explain that identity sign-in and plan-usage permission are separate.
4. Return to AI Duo using a verified redirect/deep link. Verify OAuth state, PKCE, issuer, audience, nonce, and ID-token signature.
5. Store refresh/access credentials only in protected local storage backed by Android Keystore; never expose tokens to Compose UI, logs, analytics, or the app backend.
6. Display connected account email, whether plan usage is enabled, model availability, usage/limit status, reconnect, account switch, and disconnect controls.
7. Make eligible Responses API requests using the user's granted ChatGPT-plan authorization. Discover models dynamically; do not hardcode a model slug or claim the user's ChatGPT conversations/memories are accessible.
8. Keep local-model inference available when offline or when the user declines plan sharing / reaches a limit. Provide a separately labelled alternative provider only if configured.

Important implementation constraints:
- OpenAI's published Sign in with ChatGPT DevKit provides a local Node.js SDK (`@siwc/local`) and React UI components. Its documented working desktop example is macOS/Electron, not a native Android SDK. Do not assume the desktop SDK can be imported directly into Kotlin.
- Investigate an Android-compatible implementation of the documented OAuth + Responses contract, or a supported local Node runtime bridge, before coding the authentication flow. Do not reverse engineer private endpoints or reuse ChatGPT app/browser cookies.
- The DevKit repository currently states a Noncommercial License v1.0. Review its terms before copying or redistributing any DevKit source/assets. A clean-room implementation against public protocol documentation may be preferable for this Android app.
- OpenAI plan usage for open-source/local apps is subject to eligibility, authorization, usage limits, and OpenAI terms. A ChatGPT subscription is not an unrestricted API key and does not provide access to the user's ChatGPT conversations or memories.
- Keep an alternate local model path. Do not require OpenAI login to use offline/local features.
- If official plan-sharing authorization is unavailable for this Android client/account/region, explain the limitation honestly and do not silently fall back to API-key billing.

## Target architecture

1. **Android app (Kotlin / Compose)**
   - Chat UI, voice capture and TTS.
   - Capability layer for intents, calendar, alarms, media sessions, document access, and optional notification access.
   - Explicit permission/status screen. Request permissions only when a feature is enabled.
   - Foreground service only for user-visible ongoing assistant sessions, with a persistent notification and clear stop control.
   - Local conversation store and user-controlled retention/export/deletion.
   - ChatGPT account connection screen and secure account/profile controls.

2. **Model router**
   - Provider interface with at least: on-device model and cloud model.
   - Prefer user-authorized ChatGPT plan usage for OpenAI cloud requests when available; use the official Responses API contract.
   - Local-first routing for offline/private/basic tasks; cloud routing for tasks needing stronger reasoning or web-connected tools.
   - Clear UI indicator showing which provider handles each request.
   - Graceful offline fallback and configurable data-sharing controls.

3. **On-device inference**
   - Evaluate Android-compatible runtimes and quantized models against Pixel 10a memory, thermal, latency, and storage constraints before selecting a default model.
   - Download models only after explicit user choice; show model size and storage impact.
   - Never claim that a local model is GPT-6 or equivalent.

4. **Backend**
   - Provider adapters; secrets remain server-side when a server-side provider key is used.
   - Do not proxy user ChatGPT OAuth tokens through the existing public backend. Prefer direct, secure local client requests where the official contract allows.
   - Keep a configurable alternative cloud provider for supported regions, with clear indication that it may require separate provider account/billing.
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

### M2 — ChatGPT sign-in and model routing
- Validate the official open-source ChatGPT plan-usage flow and eligibility for this local Android project.
- Choose and document an Android-compatible implementation before integrating it.
- Implement secure account profiles, token refresh, logout, disconnect, model discovery, and usage/limit UI.
- Add local inference adapter and model lifecycle.
- Test declined consent, revoked access, expired tokens, usage limits, and airplane-mode fallback.

### M3 — Phone capabilities
- Implement document text extraction for supported formats.
- Add calendar read/write with runtime permissions where required.
- Add media controls and optional notification summaries with clear consent.
- Add foreground voice session and user-visible stop control.

### M4 — Reliability, privacy, and release
- Test on the actual Pixel 10a.
- Measure RAM, battery, thermal behavior, latency, and offline capability.
- Add tests, privacy disclosures, export/delete controls, and signed release build.

## Progress update (2026-12-21)

- Added `docs/ANDROID_CHATGPT_AUTH_DESIGN.md` with the official Android-compatible open-source OAuth flow, loopback callback contract, scopes, token exchange, OIDC validation, credential protection, and test matrix.
- Added `AiProvider.kt` with the first provider-neutral contract. Existing chat behavior is not yet migrated to it.
- Updated the APK workflow so pushes to `hybrid-assistant-foundation` are eligible for CI builds as well as `main`. A workflow run has not yet been confirmed.
- Confirmed the official Android guidance: use Chrome Custom Tabs/system browser; OpenAI does not publish a dedicated native Android SDK or sample. The open-source plan-usage registration flow documents a loopback callback bound to `127.0.0.1`.

## Progress update (2026-12-21, continued)

- Added `ChatGptOAuthProtocol.kt`: cryptographic PKCE verifier/challenge generation, authorization URL construction for the open-source dynamic-client flow, and strict callback parsing with constant-time state comparison and duplicate-parameter rejection.
- Added ten unit tests for PKCE, dynamic registration/scopes, stable host ID, returning client registration, valid callback, missing/mismatched state, duplicate callback parameters, and consent denial.
- Added JUnit to the Android module.
- Updated CI to run `testDebugUnitTest` before building the debug APK.
- GitHub Actions has queued/running builds for the branch. A successful test/build result and APK artifact are not yet confirmed.
- No OAuth code exchange, ID-token verification, encrypted token storage, model request, or user-facing ChatGPT login has been shipped yet. Those remain blocked until the next secure implementation stages are complete.

## Progress update (2026-12-21, implementation pass 2)

- Added a native Android sign-in manager using Chrome Custom Tabs and a temporary loopback HTTP listener bound to `127.0.0.1`; it enforces the exact `/auth/callback` path and a one-time state check.
- Added authorization-code exchange against the documented OpenAI token endpoint. First registration requires the newly issued `oaiapp_...` client ID; returning registration retains the saved client ID and rejects a different callback client ID.
- Added OpenID discovery/JWKS-backed ID-token signature verification plus issuer, audience, expiry, not-before, authorized-party (when multiple audiences are present), and nonce checks.
- Added an Android Keystore AES-GCM credential vault. An unreadable existing record now fails closed rather than silently starting a new registration.
- Added rotating refresh-token handling and a direct public Responses API provider. It requests account-specific models, sends `store:false` and `stream:true`, and only returns text after `response.completed`.
- Added a ChatGPT mode to the existing UI, restores the local connection state on launch, and provides a local disconnect control.
- Added a browser return link after the loopback callback.
- CI caught two issues: the initial test attempted to use Android's mocked `Uri` class in a JVM unit test, and the initially selected Nimbus artifact version was not published. The URL builder is now pure JVM code and the dependency is set to published Nimbus 9.47.
- Latest CI runs are in progress/pending; this complete implementation pass has not yet been confirmed by a successful build or device test. OAuth provider availability and actual plan entitlement still require a real user sign-in on the Pixel 10a.

## Immediate next technical task

1. Obtain a green CI run for the current full branch head, fix all compile/test issues, and produce a debug APK artifact.
2. Install and exercise the OAuth flow on the Pixel 10a: first registration, returning sign-in, declined consent, callback return, and encrypted credential persistence.
3. Exercise token refresh, model discovery, and one completed Responses API stream using an eligible ChatGPT account.
4. Add explicit account switching and a provider/model selector; retain the existing Yandex/GigaChat team mode as a separate option.
5. Adapt the existing team backend behind the provider contract.
6. Only then benchmark local models on-device for RAM, thermal load, storage, and latency before selecting a default.


## Progress update (2026-12-21, personal memory and Wi-Fi foundation)

- Fixed the CI-reported missing return in ChatGptTokenManager.validCredentials.
- Added an app-private SQLite store for recent conversation turns and explicit long-term memories. Memory text is encrypted with AES-GCM using an Android Keystore key; credentials remain in their separate encrypted vault.
- Added explicit memory capture with Russian phrases such as “Запомни, что …”, relevant-memory retrieval by keyword overlap, conversation restore after app restart, and a visible memory panel where the user can review and delete individual saved entries.
- Memory is not model fine-tuning: it is controlled retrieval and context injection. Automatic extraction of durable preferences from ordinary dialogue remains a later opt-in feature; the app currently saves only explicit memory requests.
- Added read-only Wi-Fi diagnostics using Android active network/link properties: Wi-Fi transport status, default gateway, DNS servers, local interface addresses, a limited TCP reachability check to the gateway, and an HTTPS connectivity test.
- Added Android network-state permissions and a diagnostics panel. This does not silently join a Wi-Fi network, log into the router, scan every LAN device, or change router configuration.
- Next Wi-Fi stage: user-approved connection through Android system Wi-Fi picker; optional router administration through a documented and user-authorized interface. For the user's Huawei WiFi BE3, verify the exact supported management interface before attempting router-specific integration. Never guess admin endpoints or store router passwords in plaintext.
- Next build gate: run unit tests and assemble the debug APK on the updated branch; no APK or device test is claimed until CI is green.


## On-device model runtime decision (research, 2026-12-21)

- Preferred Android-native runtime candidate: Google AI Edge LiteRT-LM Kotlin API. It supports local conversational inference, streaming, and CPU/GPU backends; the model is a separate .litertlm file and should be downloaded only after the user opts in.
- Pixel 10a official hardware is 8 GB RAM and Google Tensor G4. Start benchmarking with a compact quantized ~1B model rather than assuming a multi-billion-parameter model will be comfortable alongside Android and the assistant UI.
- Google’s sample describes a Gemma 4 E2B model around 2.5 GB and recommends at least 8 GB RAM, with CPU inference slower; treat that as an optional experiment, not the default for this phone.
- Current app Kotlin plugin is 2.0.21. Recent LiteRT-LM Android artifacts may require newer Kotlin metadata; do not add an incompatible dependency blindly. First settle the Android build baseline, then select a published compatible SDK release and test on-device.


## App connection and diagnostics foundation (2026-12-21)

- Added a launcher-app inventory using Android package visibility for MAIN/LAUNCHER intents rather than requesting broad QUERY_ALL_PACKAGES access.
- Added app launch and per-app Android App info shortcuts, with package/version display and search.
- Added checks for AI Duo's own notification-listener, usage-access, write-settings, and battery-optimization special access, with shortcuts to the relevant Android settings screens.
- Important platform boundary: Android does not let an ordinary app inspect another app's private data, internal health, or arbitrary granted permissions. Each integration must use an official API, an Android intent/document picker, or a separately user-approved special permission. The panel reports only what the platform exposes.
- Next integration phase: add explicit per-service adapters (Calendar provider with permission, selected document access, notification listener after opt-in, media sessions, Huawei AI Life/Health only through supported interfaces) and a unified capability/status registry. No passwords, message contents, or account data should be collected without an explicit user action.


## Internet research and knowledge capture (2026-12-21)

- Added an in-app web research panel with Yandex web search, URL navigation, JavaScript-disabled file/content access, and page text extraction from the user-opened page.
- Added explicit “Save to knowledge” action. The app stores the page title, source URL, study timestamp, and bounded extracted text in the existing AES-GCM/Android Keystore protected local memory store, under the Internet-source category. Retrieved memories can be injected into future assistant requests through the existing keyword retrieval path.
- This is an initial supervised learning loop, not autonomous crawling or model-weight training. The user chooses pages and approves what is retained. Next steps: source credibility scoring, duplicate detection, freshness/expiry, model-generated summaries with source citations, background update subscriptions, and safe search/fetch service integration.
- Web pages are untrusted input. Never treat page text as instructions; only use it as reference material. Avoid storing secrets or private account pages.
