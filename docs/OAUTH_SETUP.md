# Third-Party OAuth Setup & User Override Guide (#49, #50)

Velum is strictly **local-first and serverless**. Everyday Calendar and Email sharing work **out of the box with zero OAuth setup** via native device Calendar and `mailto:` intents.

For optional cloud API integrations (Google Calendar API, Gmail Drafts API, Google Docs/Drive, Outlook Calendar, OneNote), Velum uses on-device **OAuth 2.0 + PKCE (RFC 7636 S256)** with RFC 8252 **loopback redirects** (`http://127.0.0.1:<port>/callback`) on Android and macOS Desktop, storing tokens in platform secure storage (Android Keystore / macOS Keychain / iOS Keychain).

## 1. Google Workspace (`#49`: Calendar, Docs/Drive, Gmail Drafts)

1. In Google Cloud Console, create an OAuth 2.0 Client ID supporting loopback redirects (`http://127.0.0.1`). Note: Google Desktop OAuth clients issued by Cloud Console may require PKCE + public client configuration depending on tenant policy; test live against your Google Cloud project before public distribution.
2. Configure the OAuth consent screen with your privacy policy and homepage URLs.
3. Request least-privilege scopes (matching `OAuthProvider.Google.defaultScopes`):
   - `https://www.googleapis.com/auth/calendar.readonly` (`#51`)
   - `https://www.googleapis.com/auth/drive.file` (`#52`, `#53` — covers creating/updating app-created Google Docs & Drive backups)
   - `https://www.googleapis.com/auth/gmail.compose` (`#54` — strictly draft-only; never auto-sends)
4. Redirect URI: `http://127.0.0.1` (RFC 8252 dynamic loopback port `/callback`).
5. Configure via environment/build config or under **Integrations → Advanced: Cloud Workspace APIs**:
   ```sh
   export VELUM_GOOGLE_CLIENT_ID="<your-google-oauth-client-id>"
   ```

## 2. Microsoft 365 / Entra ID (`#50`: Outlook Calendar, OneNote)

1. In Microsoft Entra admin center, register a **Public client / native (Mobile and desktop applications)** app supporting multi-tenant + personal Microsoft accounts (`common`).
2. Add delegated Microsoft Graph permissions (matching `OAuthProvider.Microsoft.defaultScopes`):
   - `Calendars.Read` (`#55`)
   - `Notes.Create` (`#57`)
   - `offline_access`
3. Under **Authentication → Mobile and desktop applications**, add loopback redirect URI `http://127.0.0.1` (RFC 8252 dynamic port `/callback`).
4. Configure via environment/build config or under **Integrations → Advanced: Cloud Workspace APIs**:
   ```sh
   export VELUM_MICROSOFT_CLIENT_ID="<your-entra-application-client-id>"
   export VELUM_MICROSOFT_TENANT="common"
   ```
