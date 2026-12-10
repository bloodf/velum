package dev.velum.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.velum.ai.AiApiException
import dev.velum.ai.ChatGptOAuthClient
import dev.velum.ai.MissingApiKeyException
import dev.velum.ai.OpenAiCompatibleClient
import dev.velum.app.platform.ChatGptOAuthLauncher
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import dev.velum.core.model.AiProviderSettings
import dev.velum.core.model.ComputeMode
import dev.velum.core.settings.AiApiTask
import dev.velum.core.settings.AiBaseUrl
import dev.velum.core.settings.ApiEndpointProfile
import dev.velum.core.settings.ApiModelResolver
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.ApiProviderPreset
import dev.velum.core.settings.SettingsRepository
import dev.velum.core.security.SecureStoreUnavailableException
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import dev.velum.core.settings.TaskModelBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** [SettingsUiState.errorStatus] when models were refreshed before an API key was saved. */
internal const val MISSING_API_KEY_STATUS = -2

data class SettingsUiState(
    val refreshing: Boolean = false,
    val chatGptSigningIn: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    /** HTTP status from the last /models failure, when known. */
    val errorStatus: Int? = null,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val aiClient: OpenAiCompatibleClient,
    private val chatGptOAuthStore: ChatGptOAuthStore? = null,
    private val oauthHttpClient: HttpClient? = null,
) : ViewModel() {
    val settings: StateFlow<AiProviderSettings> = settingsRepository.settings

    private val _ui = MutableStateFlow(SettingsUiState())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    private val _chatGptSession = MutableStateFlow<ChatGptOAuthSession?>(null)
    val chatGptSession: StateFlow<ChatGptOAuthSession?> = _chatGptSession.asStateFlow()

    init {
        reloadSettings()
    }

    fun reloadSettings() = storageAction {
        settingsRepository.load()
        _chatGptSession.value = chatGptOAuthStore?.load()?.takeIf { it.isSignedIn }
    }

    private fun storageAction(action: suspend () -> Unit) = viewModelScope.launch {
        try {
            action()
            clearMessage()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecureStoreUnavailableException) {
            storageFailed()
        } catch (_: Exception) {
            _ui.value = SettingsUiState(error = "generic")
        }
    }

    /** UI settings actions share a non-destructive failure path; unrelated bugs still propagate. */
    fun runStorageAction(action: suspend () -> Unit) = viewModelScope.launch { handleStorageFailure(action) }

    suspend fun handleStorageFailure(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecureStoreUnavailableException) {
        storageFailed()
        false
    }

    private fun storageFailed() {
        settingsRepository.reportStorageUnavailable()
        _ui.value = SettingsUiState(error = "storage_unavailable")
    }

    fun setBaseUrl(url: String) { storageAction { settingsRepository.setBaseUrl(url) } }
    fun setApiKey(key: String) { storageAction { settingsRepository.setApiKey(key) } }
    fun setProfileApiKey(profileId: String, key: String) { storageAction { settingsRepository.setProfileApiKey(profileId, key) } }
    fun createProfile(onCreated: (String) -> Unit) { storageAction { onCreated(settingsRepository.createProfile().id) } }
    fun createProfile(preset: ApiProviderPreset, onCreated: (String) -> Unit) {
        storageAction { onCreated(settingsRepository.createProfile(preset).id) }
    }
    fun upsertProfile(profile: ApiEndpointProfile) { storageAction { settingsRepository.upsertProfile(profile) } }
    fun deleteProfile(profileId: String) { storageAction { settingsRepository.deleteProfile(profileId) } }
    fun setActiveProfile(profileId: String) { storageAction { settingsRepository.setActiveProfile(profileId) } }

    /**
     * Atomically creates or updates an endpoint profile from a staged setup draft.
     * Never persists an empty profile until the user confirms Save.
     */
    fun saveProviderProfile(
        existingProfileId: String?,
        name: String,
        baseUrl: String,
        protocol: ApiProtocolMode,
        apiKey: String?,
        autoActivateAndFetch: Boolean = true,
        onSaved: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            try {
                val normalizedUrl = AiBaseUrl.normalizeAndValidate(baseUrl)
                val trimmedName = name.trim().ifBlank {
                    when {
                        protocol == ApiProtocolMode.AnthropicCompatible -> "Anthropic"
                        normalizedUrl.contains("generativelanguage.googleapis.com") -> "Gemini"
                        normalizedUrl.contains("api.openai.com") -> "OpenAI"
                        else -> "Custom API"
                    }
                }
                val profileId = existingProfileId ?: nextProfileId(settings.value.profiles)
                val profile = ApiEndpointProfile(
                    id = profileId,
                    name = trimmedName,
                    baseUrl = normalizedUrl,
                    protocol = protocol,
                )
                settingsRepository.upsertProfile(profile)
                val trimmedKey = apiKey?.trim().orEmpty()
                if (trimmedKey.isNotEmpty()) {
                    settingsRepository.setProfileApiKey(profileId, trimmedKey)
                }
                if (autoActivateAndFetch) {
                    settingsRepository.setActiveProfile(profileId)
                    if (trimmedKey.isNotEmpty() && settings.value.summaryMode == ComputeMode.Local) {
                        settingsRepository.setSummaryMode(ComputeMode.Api)
                    }
                }
                clearMessage()
                onSaved(profileId)
                val hasKeyNow = trimmedKey.isNotEmpty() ||
                    !settingsRepository.getProfileApiKey(profileId).isNullOrBlank() ||
                    AiBaseUrl.isLoopback(normalizedUrl)
                if (autoActivateAndFetch && hasKeyNow) {
                    refreshModels(profileId, autoBindPreferred = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecureStoreUnavailableException) {
                storageFailed()
            } catch (_: IllegalArgumentException) {
                _ui.value = SettingsUiState(error = "bad_url", errorStatus = -1)
            } catch (_: Exception) {
                _ui.value = SettingsUiState(error = "generic")
            }
        }
    }

    private fun nextProfileId(existing: List<ApiEndpointProfile>): String {
        var number = existing.size + 1
        while (existing.any { it.id == "profile-$number" }) number++
        return "profile-$number"
    }
    fun setTaskBinding(task: AiApiTask, binding: TaskModelBinding) { storageAction { settingsRepository.setTaskBinding(task, binding) } }
    fun selectTranscriptionModel(id: String) { storageAction { settingsRepository.setTranscriptionModel(id) } }
    fun selectDiarizationModel(id: String) { storageAction { settingsRepository.setDiarizationModel(id) } }
    fun selectChatModel(id: String) { storageAction { settingsRepository.setChatModel(id) } }
    fun selectEmbeddingModel(id: String) { storageAction { settingsRepository.setEmbeddingModel(id) } }

    fun signInWithChatGpt(onSignedIn: () -> Unit = {}) {
        val store = chatGptOAuthStore ?: return
        val http = oauthHttpClient ?: return
        viewModelScope.launch {
            _ui.value = SettingsUiState(chatGptSigningIn = true)
            val result = ChatGptOAuthLauncher.signIn(store, http)
            result.fold(
                onSuccess = { session ->
                    try {
                        val profile = ApiEndpointProfile(
                            id = ChatGptOAuth.PROFILE_ID,
                            name = ChatGptOAuth.PROFILE_NAME,
                            baseUrl = ChatGptOAuth.API_RESOURCE,
                            protocol = ApiProtocolMode.ChatGptOAuth,
                        )
                        settingsRepository.upsertProfile(profile)
                        settingsRepository.setActiveProfile(profile.id)
                        val models = runCatching {
                            aiClient.listModels(profile.baseUrl, session.accessToken, ApiProtocolMode.ChatGptOAuth)
                        }.getOrDefault(emptyList())
                        if (models.isNotEmpty()) {
                            settingsRepository.setProfileModels(profile.id, models)
                        }
                        val preferred = ChatGptOAuth.pickPreferredModel(models) ?: "gpt-5-mini"
                        val updatedSession = session.copy(activeModel = preferred)
                        store.save(updatedSession)
                        _chatGptSession.value = updatedSession
                        listOf(
                            AiApiTask.Summary,
                            AiApiTask.Ask,
                            AiApiTask.AutoTitle,
                            AiApiTask.Translation,
                            AiApiTask.AutoFlow,
                        ).forEach { task ->
                            settingsRepository.setTaskBinding(
                                task,
                                TaskModelBinding(profileId = profile.id, modelId = preferred),
                            )
                        }
                        settingsRepository.setSummaryMode(ComputeMode.Api)
                        _ui.value = SettingsUiState(message = "loaded:${models.size}")
                        onSignedIn()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        _ui.value = SettingsUiState(error = t.message ?: "ChatGPT sign-in failed")
                    }
                },
                onFailure = { err ->
                    _ui.value = SettingsUiState(error = err.message ?: "ChatGPT sign-in cancelled or failed")
                },
            )
        }
    }

    fun clearInMemorySession() {
        _chatGptSession.value = null
    }

    fun signOutChatGpt() {
        val store = chatGptOAuthStore ?: return
        viewModelScope.launch {
            ChatGptOAuthClient.invalidateSession()
            val previous = runCatching { store.signOut() }.getOrNull()
            _chatGptSession.value = null
            if (previous != null && oauthHttpClient != null) {
                ChatGptOAuthClient.revokeToken(oauthHttpClient, previous)
            }
            runCatching {
                settingsRepository.deleteProfile(ChatGptOAuth.PROFILE_ID)
                settingsRepository.setSummaryMode(ComputeMode.Local)
            }
            clearMessage()
        }
    }

    fun clearAllApiKeys() = storageAction {
        settings.value.profiles.forEach { profile ->
            settingsRepository.setProfileApiKey(profile.id, "")
        }
        settingsRepository.setApiKey("")
        chatGptOAuthStore?.signOut()
        _chatGptSession.value = null
    }

    fun refreshModels(profileId: String? = null, autoBindPreferred: Boolean = false) {
        viewModelScope.launch {
            _ui.value = SettingsUiState(refreshing = true)
            try {
                val cfg = settings.value
                val id = profileId
                    ?: cfg.activeProfileId
                    ?: cfg.profiles.firstOrNull()?.id
                    ?: ApiModelResolver.DEFAULT_PROFILE_ID
                val profile = cfg.profiles.firstOrNull { it.id == id }
                    ?: ApiEndpointProfile(
                        id = id,
                        name = ApiModelResolver.DEFAULT_PROFILE_NAME,
                        baseUrl = cfg.baseUrl,
                    )
                val key = if (profile.protocol == ApiProtocolMode.ChatGptOAuth) {
                    val store = chatGptOAuthStore
                        ?: throw MissingApiKeyException("Sign in with ChatGPT first.")
                    val http = oauthHttpClient
                        ?: throw MissingApiKeyException("ChatGPT OAuth HTTP client unavailable.")
                    ChatGptOAuthClient.getValidAccessToken(http, store)
                } else {
                    val savedKey = settingsRepository.getProfileApiKey(profile.id)?.takeIf { it.isNotBlank() }
                    when {
                        savedKey != null -> savedKey
                        AiBaseUrl.isLoopback(profile.baseUrl) -> ""
                        else -> throw MissingApiKeyException(
                            "API key required to refresh models. Add your OpenAI-compatible key first.",
                        )
                    }
                }
                val models = aiClient.listModels(profile.baseUrl, key, profile.protocol)
                settingsRepository.setProfileModels(profile.id, models)
                if (autoBindPreferred && models.isNotEmpty()) {
                    val preferred = pickBestChatModel(models, profile.protocol)
                    if (preferred != null) {
                        listOf(
                            AiApiTask.Summary,
                            AiApiTask.Ask,
                            AiApiTask.AutoTitle,
                            AiApiTask.Translation,
                            AiApiTask.AutoFlow,
                        ).forEach { task ->
                            settingsRepository.setTaskBinding(task, TaskModelBinding(profile.id, preferred))
                        }
                    }
                }
                _ui.value = SettingsUiState(
                    refreshing = false,
                    message = "loaded:${models.size}",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecureStoreUnavailableException) {
                storageFailed()
            } catch (t: MissingApiKeyException) {
                _ui.value = SettingsUiState(
                    refreshing = false,
                    error = t.message,
                    errorStatus = MISSING_API_KEY_STATUS,
                )
            } catch (t: AiApiException) {
                _ui.value = SettingsUiState(
                    refreshing = false,
                    error = t.message,
                    errorStatus = t.status,
                )
            } catch (t: IllegalArgumentException) {
                _ui.value = SettingsUiState(
                    refreshing = false,
                    error = "bad_url",
                    errorStatus = -1,
                )
            } catch (_: Exception) {
                _ui.value = SettingsUiState(
                    refreshing = false,
                    error = "generic",
                )
            }
        }
    }

    fun clearMessage() {
        _ui.value = _ui.value.copy(message = null, error = null, errorStatus = null)
    }

    private fun pickBestChatModel(
        models: List<dev.velum.core.model.AiModelInfo>,
        protocol: ApiProtocolMode,
    ): String? {
        val ids = models.map { it.id }
        val preferredOrder = when (protocol) {
            ApiProtocolMode.AnthropicCompatible -> listOf("claude-sonnet-4-5", "claude-sonnet-4", "claude-3-7-sonnet", "claude-3-5-sonnet", "claude-3-5-haiku")
            ApiProtocolMode.ChatGptOAuth -> listOf("gpt-5-mini", "gpt-5", "gpt-4.1-mini", "gpt-4o-mini")
            ApiProtocolMode.OpenAiCompatible -> listOf("gemini-2.5-flash", "gemini-2.5-pro", "gpt-5-mini", "gpt-4.1-mini", "gpt-4o-mini", "gpt-4o")
        }
        for (candidate in preferredOrder) {
            ids.firstOrNull { it.equals(candidate, ignoreCase = true) || it.startsWith("$candidate-", ignoreCase = true) }
                ?.let { return it }
        }
        return ids.firstOrNull()
    }
}
