# Third-Party OAuth Setup & User Override Guide (#49, #50)

Velum is strictly **local-first and serverless**. Third-party OAuth integrations use on-device **OAuth 2.0 + PKCE (RFC 7636 S256)** with tokens stored in platform secure storage (Android Keystore / macOS Keychain / iOS Keychain).

OAuth providers stay hidden from `IntegrationRegistry` and Settings UI unless a client ID is configured (via build/environment config or user-supplied client ID override).

## 1. Google Workspace (`#49`: Calendar, Docs, Drive, Gmail Drafts)

1. In Google Cloud Console, create an OAuth 2.0 Client ID (Android + Desktop/iOS public PKCE client — no client secret).
2. Configure OAuth consent screen with privacy policy and homepage URLs.
3. Request least-privilege scopes:
   - `https://www.googleapis.com/auth/calendar.readonly` (`#51`)
   - `https://www.googleapis.com/auth/drive.file` (`#53` — avoids full-Drive restricted verification)
   - `https://www.googleapis.com/auth/documents` (`#52`)
   - `https://www.googleapis.com/auth/gmail.compose` (`#54` — draft-only; restricted scope verification required for public users)
4. Redirect URI: `dev.velum.app:/oauth2redirect`.
5. Configure via environment/build config or user override:
   ```sh
   export VELUM_GOOGLE_CLIENT_ID="<your-google-oauth-client-id>"
   ```

## 2. Microsoft 365 / Entra ID (`#50`: Outlook, OneDrive, OneNote, Teams)

1. In Microsoft Entra admin center, register a **Public client/native** app supporting multi-tenant + personal Microsoft accounts (`common`).
2. Add delegated Microsoft Graph permissions:
   - `Calendars.ReadWrite` (`#55`)
   - `Files.ReadWrite` (`#56`)
   - `Notes.Create` (`#57`)
   - `ChatMessage.Send`, `ChannelMessage.Send` (`#58` — some work tenants require admin consent)
   - `offline_access`
3. Add redirect URI `msauth.dev.velum.app://auth` (plus Android signing-key hash redirect URI for MSAL).
4. Configure via environment/build config or user override:
   ```sh
   export VELUM_MICROSOFT_CLIENT_ID="<your-entra-application-client-id>"
   export VELUM_MICROSOFT_TENANT="common"
   ```
