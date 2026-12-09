package dev.velum.core.integrations

import dev.velum.core.autoflow.AutoFlowPostAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Catalog of integrations that are safe to show in Settings / AutoFlow.
 * OAuth-gated providers stay out of the list until the owner registers a client ID.
 */
enum class IntegrationId(val stored: String) {
    LocalCalendar("local_calendar"),
    FolderExport("folder_export"),
    Webhook("webhook"),
    Slack("slack"),
    Notion("notion"),
    GoogleWorkspace("google_workspace"),
    Microsoft365("microsoft_365"),
}

data class IntegrationEntry(
    val id: IntegrationId,
    /** True when the user has finished setup (folder picked / URL saved / calendar usable). */
    val configured: Boolean,
    val capabilities: Set<String>,
)

class IntegrationRegistry(
    private val webhook: WebhookSettingsStore,
    private val exportFolderConfigured: () -> Boolean,
    private val googleCalendarClientConfigured: Boolean = false,
    private val slack: SlackSettingsStore? = null,
    private val notion: NotionSettingsStore? = null,
    private val microsoft365ClientConfigured: Boolean = false,
    private val googleConnected: suspend () -> Boolean = { false },
    private val microsoftConnected: suspend () -> Boolean = { false },
) {
    // The configured-checks read SharedPreferences / the secure store: never run them on the caller's (main) thread.
    /**
     * Integrations with working end-to-end code paths.
     * Google Calendar OAuth is omitted until [googleCalendarClientConfigured] is true
     * (owner registration). Local device calendar remains listed separately.
     */
    suspend fun listed(): List<IntegrationEntry> = withContext(Dispatchers.IO) { buildList {
        add(
            IntegrationEntry(
                id = IntegrationId.LocalCalendar,
                configured = true,
                capabilities = setOf("calendar_read", "calendar_insert"),
            ),
        )
        add(
            IntegrationEntry(
                id = IntegrationId.FolderExport,
                configured = exportFolderConfigured(),
                capabilities = setOf("markdown_export"),
            ),
        )
        add(
            IntegrationEntry(
                id = IntegrationId.Webhook,
                configured = webhook.isConfigured(),
                capabilities = setOf("webhook_post"),
            ),
        )
        if (slack != null) {
            add(
                IntegrationEntry(
                    id = IntegrationId.Slack,
                    configured = slack.isConfigured(),
                    capabilities = setOf("slack_post"),
                ),
            )
        }
        if (notion != null) {
            add(
                IntegrationEntry(
                    id = IntegrationId.Notion,
                    configured = notion.isConfigured(),
                    capabilities = setOf("notion_page"),
                ),
            )
        }
        // OAuth providers intentionally absent when client ID missing — no placeholder rows (#49, #50).
        if (googleCalendarClientConfigured) {
            add(
                IntegrationEntry(
                    id = IntegrationId.GoogleWorkspace,
                    configured = googleConnected(),
                    capabilities = setOf("google_calendar", "google_docs", "google_drive", "gmail_draft"),
                ),
            )
        }
        if (microsoft365ClientConfigured) {
            add(
                IntegrationEntry(
                    id = IntegrationId.Microsoft365,
                    configured = microsoftConnected(),
                    capabilities = setOf("outlook_calendar", "onedrive", "onenote", "teams_post"),
                ),
            )
        }
    } }

    /** Post-actions AutoFlow may offer based on what the user has configured. */
    suspend fun availablePostActions(): List<AutoFlowPostAction> = withContext(Dispatchers.IO) { buildList {
        add(AutoFlowPostAction.None)
        add(AutoFlowPostAction.ShareMarkdown)
        add(AutoFlowPostAction.CalendarInsert)
        if (exportFolderConfigured()) add(AutoFlowPostAction.FolderExport)
        if (webhook.isConfigured()) add(AutoFlowPostAction.Webhook)
        if (slack?.isConfigured() == true) add(AutoFlowPostAction.Slack)
        if (notion?.isConfigured() == true) add(AutoFlowPostAction.Notion)
    } }
}
