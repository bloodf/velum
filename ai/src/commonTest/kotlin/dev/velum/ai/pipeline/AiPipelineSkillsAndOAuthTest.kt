package dev.velum.ai.pipeline

import dev.velum.ai.engine.AiTaskRouter
import dev.velum.ai.engine.AudioInput
import dev.velum.ai.engine.DiarizationResult
import dev.velum.ai.engine.Diarizer
import dev.velum.ai.engine.LlmEngine
import dev.velum.ai.engine.LlmRequest
import dev.velum.ai.engine.LlmResult
import dev.velum.ai.engine.Transcriber
import dev.velum.ai.engine.TranscriptionResult
import dev.velum.core.data.DriverFactory
import dev.velum.core.data.VelumRepository
import dev.velum.core.data.createDatabase
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import dev.velum.core.model.ComputeMode
import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.settings.AiApiTask
import dev.velum.core.settings.ApiEndpointProfile
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.SettingsRepository
import dev.velum.core.settings.TaskModelBinding
import dev.velum.core.skills.AiSkill
import dev.velum.core.skills.AiSkillScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiPipelineSkillsAndOAuthTest {

    private class CapturingLlm : LlmEngine {
        override val engineId: String = "capturing"
        var lastRequest: LlmRequest? = null
        override suspend fun complete(request: LlmRequest, modelId: String): LlmResult {
            lastRequest = request
            return LlmResult(text = "Answer [1]", engineId = engineId, modelId = modelId.ifBlank { "test-model" })
        }
    }

    private object NoopTranscriber : Transcriber {
        override val engineId: String = "noop"
        override suspend fun transcribe(input: AudioInput, modelId: String) =
            TranscriptionResult(text = "", engineId = engineId, modelId = modelId)
    }

    private object NoopDiarizer : Diarizer {
        override val engineId: String = "noop"
        override suspend fun diarize(input: AudioInput, modelId: String) =
            DiarizationResult(emptyList(), engineId = engineId, modelId = modelId)
    }

    @Test
    fun askAcrossInjectsActiveSkillsAndAllowsChatGptOAuthWithoutStaticApiKey() = runTest {
        val store = InMemorySecureStore()
        val settings = SettingsRepository(store)
        settings.load()

        val oauthStore = ChatGptOAuthStore(store)
        oauthStore.save(
            ChatGptOAuthSession(
                accessToken = "oauth-fixture-token",
                refreshToken = "oauth-fixture-refresh",
                expiresAtEpochSeconds = Long.MAX_VALUE,
                email = "user@example.com",
            ),
        )
        val oauthProfile = ApiEndpointProfile(
            id = ChatGptOAuth.PROFILE_ID,
            name = ChatGptOAuth.PROFILE_NAME,
            baseUrl = ChatGptOAuth.API_RESOURCE,
            protocol = ApiProtocolMode.ChatGptOAuth,
        )
        settings.upsertProfile(oauthProfile)
        settings.setActiveProfile(oauthProfile.id)
        settings.setTaskBinding(AiApiTask.Ask, TaskModelBinding(oauthProfile.id, "gpt-5-mini"))
        settings.setSummaryMode(ComputeMode.Api)
        settings.setCustomInstructions("Be concise and cite exact numbers.")
        settings.upsertSkill(
            AiSkill(
                id = "skill-budget",
                name = "Budget Auditor",
                instructions = "Always highlight budget figures in bold.",
                scope = AiSkillScope.Ask,
                enabled = true,
            ),
        )

        val db = createDatabase(DriverFactory())
        try {
            val repo = VelumRepository(db)
            repo.insertRecording(
                id = "rec-1",
                sessionId = null,
                folderId = null,
                title = "Q4 Planning",
                source = "phone",
                deviceSerial = null,
                startedAt = 1_700_000_000L,
                durationSeconds = 120,
                sizeBytes = 1024,
                localPath = null,
                transcript = "Speaker 1 · 0:10\nWe approved a budget of 500k for Q4.",
                summaryMarkdown = null,
                status = "ready",
            )

            val llm = CapturingLlm()
            val router = AiTaskRouter(
                settings = settings.settings,
                localTranscriber = NoopTranscriber,
                apiTranscriber = NoopTranscriber,
                localDiarizer = NoopDiarizer,
                apiDiarizer = NoopDiarizer,
                localLlm = llm,
                apiLlm = llm,
            )
            val askAcross = AskAcrossRecordings(router, repo, settings, chatGptOAuthStore = oauthStore)
            val answer = askAcross.ask("What budget was approved?")

            assertTrue(answer.markdown.contains("Answer"))
            val captured = assertNotNull(llm.lastRequest)
            assertTrue(captured.systemPrompt.contains("Budget Auditor"))
            assertTrue(captured.systemPrompt.contains("Always highlight budget figures in bold."))
            assertTrue(captured.systemPrompt.contains("Be concise and cite exact numbers."))

            val askChat = AskAiChat(router, repo, settings, chatGptOAuthStore = oauthStore)
            askChat.ask("rec-1", "Summarize the budget")
            val chatCaptured = assertNotNull(llm.lastRequest)
            assertTrue(chatCaptured.systemPrompt.contains("Budget Auditor"))
        } finally {
            db.driver.close()
        }
    }
}
