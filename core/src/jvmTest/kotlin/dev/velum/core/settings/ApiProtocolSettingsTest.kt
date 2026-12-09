package dev.velum.core.settings

import dev.velum.core.security.InMemorySecureStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

class ApiProtocolSettingsTest {

    @Test
    fun legacyProfileJsonWithoutProtocol_defaultsToOpenAiCompatible() {
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<ApiEndpointProfile>(
            """{"id":"default","name":"Default","baseUrl":"https://api.openai.com/v1"}""",
        )
        assertEquals(ApiProtocolMode.OpenAiCompatible, decoded.protocol)
    }

    @Test
    fun settingsRepository_persistsAnthropicAndCustomPresetsAcrossReload(): Unit = runBlocking {
        val store = InMemorySecureStore()
        val repo1 = SettingsRepository(store)
        repo1.load()

        val anthropic = repo1.createProfile(ApiProviderPreset.Anthropic)
        assertEquals("Anthropic", anthropic.name)
        assertEquals("https://api.anthropic.com/v1", anthropic.baseUrl)
        assertEquals(ApiProtocolMode.AnthropicCompatible, anthropic.protocol)

        val customAnthropic = repo1.createProfile(ApiProviderPreset.CustomAnthropic)
        repo1.upsertProfile(customAnthropic.copy(name = "My Claude Proxy", baseUrl = "https://proxy.example.com/anthropic/v1"))

        val repo2 = SettingsRepository(store)
        repo2.load()
        val loaded = repo2.settings.value.profiles
        assertEquals(ApiProtocolMode.AnthropicCompatible, loaded.first { it.id == anthropic.id }.protocol)
        val loadedProxy = loaded.first { it.id == customAnthropic.id }
        assertEquals("My Claude Proxy", loadedProxy.name)
        assertEquals("https://proxy.example.com/anthropic/v1", loadedProxy.baseUrl)
        assertEquals(ApiProtocolMode.AnthropicCompatible, loadedProxy.protocol)

        // Resolver defaults Anthropic chat tasks to Claude fallback and propagates protocol
        val resolved = ApiModelResolver.resolve(
            task = AiApiTask.Summary,
            profiles = loaded,
            taskDefaults = mapOf(AiApiTask.Summary.name to TaskModelBinding(profileId = anthropic.id)),
            cachedModelIdsByProfile = emptyMap(),
        )
        assertEquals(ApiProtocolMode.AnthropicCompatible, resolved.protocol)
        assertEquals(ApiModelResolver.ANTHROPIC_DEFAULT_CHAT_MODEL, resolved.modelId)
        Unit
    }
}
