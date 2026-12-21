# Android Sign in with ChatGPT — implementation decision

Date: 2026-12-21
Target: AI Duo on Android / Pixel 10a
Status: architecture decision; implementation not yet complete

## Decision

Implement the OpenAI open-source/local-app ChatGPT plan-usage flow natively in Kotlin. Do not embed the OpenAI DevKit desktop runtime, do not copy DevKit source/assets (its repository is under a Noncommercial License), and do not route the user's ChatGPT OAuth tokens through the existing Yandex/GigaChat backend.

This is a local-first Android app. The user's ChatGPT account is an optional cloud provider; the app must remain usable with a local provider when disconnected, offline, when consent is declined, or when plan usage is unavailable.

## Official protocol contract

For the open-source dynamic-registration flow:

- Generate and persist one opaque host identifier before first sign-in. UUIDv4 in `urn:uuid:<uuid>` form is supported; reuse it for the life of this app installation.
- First authorization uses `client_id=dynamic_agent_client`, the real app name as `agent_name_hint`, and the stable `ext_agent_host_id`.
- Returning authorization uses the issued client ID returned by the first callback, not `dynamic_agent_client`.
- Open `https://auth.openai.com/api/accounts/authorize` in the Android system browser (Chrome Custom Tabs), never an embedded WebView.
- Use a loopback callback bound only to `127.0.0.1`, with path `/auth/callback`. The chosen port may vary; the exact URI and port must be reused in both authorize and token requests. Do not replace `127.0.0.1` with `localhost`.
- Generate fresh cryptographically random `state`, OIDC `nonce`, and PKCE verifier per attempt; use S256.
- Request identity scopes `openid profile email` and plan usage scopes `offline_access resource.invoke chatgpt.tokens.use.direct`; resource is `https://api.openai.com/v1`.
- Validate state and OAuth errors before exchanging the code. For new registration, require and retain the issued client ID from the callback.
- Exchange at `https://auth.openai.com/api/accounts/oauth/token` using the authorization code, issued client ID, exact redirect URI, PKCE verifier, and resource. No client secret or API key is used in this open-source flow.
- Validate the ID token signature using OpenAI's published JWKS; verify issuer, audience (issued client ID), expiry, and nonce. Use the validated subject as account identity. Confirm granted scopes include `chatgpt.tokens.use.direct` before enabling ChatGPT-plan inference.
- Keep a separate account profile per issued client ID/workspace registration. Refresh rotating credentials atomically.
- Discover available models from `GET https://api.openai.com/v1/models` with the account access token. Send inference to `POST https://api.openai.com/v1/responses`, with `store:false` and `stream:true`; accept success only after `response.completed`. Never call private `backend-api` endpoints.

## Important distinction: native partner flow vs open-source local-client flow

OpenAI's separate native-mobile guide describes partner/public OAuth clients using a registered HTTPS Android App Link callback (or a website-backend callback). It explicitly says there is no dedicated Android SDK/sample and requires Chrome Custom Tabs, PKCE, state, nonce, ID-token verification, and the exact registered HTTPS redirect URI.

The open-source ChatGPT-plan-usage guide is a different integration: it explicitly documents dynamic client registration with `dynamic_agent_client`, the issued per-account client ID, and a loopback callback on `http://127.0.0.1:<port>/auth/callback`. This is the flow relevant to a local open-source app that wants eligible users to authorize plan usage without an API key.

Do not mix the two flows. AI Duo must follow the open-source token-sharing contract for plan usage; the native-mobile partner guide is not a substitute and cannot be used to claim plan-use eligibility. The Android loopback callback must be tested on real Chrome/Android devices, including devices using a VPN/proxy, before treating the flow as production-ready. If the callback is unreliable on Android or OpenAI changes its support policy, stop and reassess rather than silently switching redirect types.

## Android implementation shape

1. A dedicated `ChatGptAuthManager` owns the sign-in attempt, loopback callback listener, browser launch, token exchange, OIDC validation, and refresh.
2. Launch Chrome Custom Tabs using AndroidX Browser. Do not use the in-app WebView already present for ordinary browsing.
3. Bind the callback listener to loopback only; select an available port and keep the listener alive only for the pending sign-in. Apply strict request/path/state checks, a short timeout, and one-time callback handling.
4. Use a maintained OIDC/JWT library for JWKS signature verification rather than hand-written JWT cryptography. Pin and review dependencies.
5. Protect long-lived credentials with Android Keystore-backed encryption (for example, an AES-GCM key in AndroidKeyStore and encrypted app-private storage). Never put tokens in Compose state, intents, logs, analytics, crash reports, or the AI Duo backend.
6. Keep the ChatGPT access token in the Android process and call the public Responses API directly over TLS. Do not send it to the existing backend.
7. UI states must distinguish: signed out; identity connected only; plan usage authorized; reauthorization needed; usage limit reached; provider unavailable.
8. Add disconnect/revoke handling and account switching. Never infer plan access merely from a valid email/ID token.

## Provider architecture

The UI must call an `AiProvider` abstraction, not a hard-coded Yandex/GigaChat URL. Each provider declares its identity, availability, and a request method. The first implementation milestone adds the contract without changing the existing team-chat behavior. The next milestone adapts the existing backend as a legacy/team provider and adds the local and ChatGPT providers independently.

## Security and privacy requirements

- No API-key entry screen for the preferred ChatGPT connection.
- No cookie extraction, ChatGPT app session reuse, private endpoints, or WebView-based OAuth.
- No backend proxy for ChatGPT user tokens.
- No transcript upload without a clear user-visible provider/data disclosure.
- `store:false` on ChatGPT plan inference.
- Treat failed, incomplete, interrupted, and usage-limit streams as failures; do not present partial output as a completed answer.
- Local inference remains available as a fallback, but no model is selected until measured on the target phone for RAM, thermal load, storage, and latency.

## Test matrix before enabling the feature

- Fresh dynamic registration and issued client ID persistence.
- Returning sign-in for the same account/workspace.
- User cancels consent / `access_denied`.
- State mismatch, wrong callback path, unexpected client ID, expired/invalid code.
- Invalid signature, issuer, audience, expiry, or nonce.
- Identity-only grant without plan-usage scope.
- Successful model discovery and completed Responses stream.
- Expired access token and rotating refresh token.
- Revoked permission, usage limit, offline mode, process death during callback.
- Disconnect and account switch.

## Scope boundary

This document records the protocol and architecture. It does not claim that ChatGPT login, token storage, model calls, local inference, or a working APK have been implemented. Those require code, automated tests, and a device build/test pass.
