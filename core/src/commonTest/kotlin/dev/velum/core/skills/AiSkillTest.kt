package dev.velum.core.skills

import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.settings.ApiEndpointProfile
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.SettingsRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiSkillTest {

    @Test
    fun starterSkillsSeedDisabledAndPersistAcrossReload() = runTest {
        val store = InMemorySecureStore()
        val repo = SettingsRepository(store)
        repo.load()

        val initial = repo.aiSkills.value
        assertTrue(initial.size >= 5, "Expected curated starter skills")
        assertTrue(initial.none { it.enabled }, "Starter skills should be disabled by default")

        val custom = AiSkill(
            id = "skill-custom-legal",
            name = "Legal Review",
            description = "Highlight legal obligations",
            instructions = "List all contractual obligations and liabilities.",
            scope = AiSkillScope.Summary,
            enabled = true,
            builtin = false,
        )
        repo.upsertSkill(custom)
        repo.toggleSkill("skill-action-items", true)

        assertEquals(2, repo.activeSkillsFor(AiSkillScope.Summary).size)
        assertEquals(1, repo.activeSkillsFor(AiSkillScope.Ask).size)

        val reloaded = SettingsRepository(store)
        reloaded.load()
        assertTrue(reloaded.aiSkills.value.any { it.id == "skill-custom-legal" && it.enabled })
        assertTrue(reloaded.aiSkills.value.any { it.id == "skill-action-items" && it.enabled })

        reloaded.deleteSkill("skill-custom-legal")
        assertFalse(reloaded.aiSkills.value.any { it.id == "skill-custom-legal" })
    }

    @Test
    fun promptComposerRespectsEnabledFlagAndMaxChars() {
        val skills = listOf(
            AiSkill(id = "1", name = "Enabled A", instructions = "Rule A " + "x".repeat(80), enabled = true),
            AiSkill(id = "2", name = "Disabled B", instructions = "Should not appear", enabled = false),
            AiSkill(id = "3", name = "Enabled C", instructions = "Rule C " + "y".repeat(200), enabled = true),
        )
        val composed = AiSkillPromptComposer.compose(skills, maxChars = 220)
        assertTrue(composed.contains("Enabled A"))
        assertFalse(composed.contains("Disabled B"))
        assertTrue(composed.length <= 220)
    }

    @Test
    fun defaultTemplateIdAndConfiguredProfileIdsPersistCorrectly() = runTest {
        val store = InMemorySecureStore()
        val repo = SettingsRepository(store)
        repo.load()

        repo.setDefaultTemplateId("tpl-custom-123")
        assertEquals("tpl-custom-123", repo.preferences.value.defaultTemplateId)

        val anthropic = ApiEndpointProfile(
            id = "profile-anthropic",
            name = "Anthropic",
            baseUrl = "https://api.anthropic.com/v1",
            protocol = ApiProtocolMode.AnthropicCompatible,
        )
        repo.upsertProfile(anthropic)
        assertFalse("profile-anthropic" in repo.settings.value.configuredProfileIds)

        repo.setProfileApiKey("profile-anthropic", "sk-ant-fixture")
        assertTrue("profile-anthropic" in repo.settings.value.configuredProfileIds)

        val reloaded = SettingsRepository(store)
        reloaded.load()
        assertEquals("tpl-custom-123", reloaded.preferences.value.defaultTemplateId)
        assertTrue("profile-anthropic" in reloaded.settings.value.configuredProfileIds)

        reloaded.clearAllApiKeys()
        assertTrue(reloaded.settings.value.configuredProfileIds.isEmpty())
    }
}
