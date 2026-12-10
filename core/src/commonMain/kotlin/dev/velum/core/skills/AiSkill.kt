package dev.velum.core.skills

import kotlinx.serialization.Serializable

/** Where an [AiSkill] is automatically injected into Velum's AI prompts. */
@Serializable
enum class AiSkillScope {
    /** Applied to recording summaries, recording Ask AI, and Ask across library. */
    All,

    /** Applied only during recording summarization. */
    Summary,

    /** Applied only during Ask AI and Ask across library. */
    Ask,
}

/**
 * Reusable, user-toggleable AI instruction module ("skill") that shapes how Velum
 * summarizes recordings and answers questions across the library.
 */
@Serializable
data class AiSkill(
    val id: String,
    val name: String,
    val description: String = "",
    val instructions: String,
    val scope: AiSkillScope = AiSkillScope.All,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val tags: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun appliesTo(target: AiSkillScope): Boolean = when (scope) {
        AiSkillScope.All -> true
        AiSkillScope.Summary -> target == AiSkillScope.Summary || target == AiSkillScope.All
        AiSkillScope.Ask -> target == AiSkillScope.Ask || target == AiSkillScope.All
    }
}

/** Curated starter skills shipped offline; disabled by default so users opt in deliberately. */
object BuiltinAiSkills {
    fun defaults(): List<AiSkill> = listOf(
        AiSkill(
            id = "skill-action-items",
            name = "Action Items & Owners",
            description = "Extract every concrete task with owner, deadline, and priority.",
            instructions = "Always include an 'Action Items' Markdown table with columns: Task | Owner | Deadline | Priority. If an owner or deadline was not stated, write 'Unassigned' or 'TBD' rather than guessing.",
            scope = AiSkillScope.All,
            enabled = false,
            builtin = true,
            tags = listOf("productivity", "meetings"),
        ),
        AiSkill(
            id = "skill-executive-brief",
            name = "Executive Brief",
            description = "Lead with a 3-bullet TL;DR, decisions made, and open blockers.",
            instructions = "Start every response with a concise 'Executive TL;DR' (maximum 3 crisp bullets) covering the core outcome, key decisions, and top blocker before going into details.",
            scope = AiSkillScope.Summary,
            enabled = false,
            builtin = true,
            tags = listOf("leadership", "concise"),
        ),
        AiSkill(
            id = "skill-risk-radar",
            name = "Risk & Objection Radar",
            description = "Surface unresolved disagreements, assumptions, and compliance risks.",
            instructions = "Add a 'Risks & Open Questions' section highlighting unresolved disagreements, unverified assumptions, scope creep, and potential legal/compliance or timeline risks mentioned by speakers.",
            scope = AiSkillScope.All,
            enabled = false,
            builtin = true,
            tags = listOf("analysis", "risk"),
        ),
        AiSkill(
            id = "skill-engineering-spec",
            name = "Engineering Decisions & Specs",
            description = "Capture architecture trade-offs, ADRs, API contracts, and tech debt.",
            instructions = "When technical topics are discussed, document architectural decisions (Context, Decision, Trade-offs), explicit API/schema contracts, and follow-up engineering debt tickets.",
            scope = AiSkillScope.Summary,
            enabled = false,
            builtin = true,
            tags = listOf("engineering", "architecture"),
        ),
        AiSkill(
            id = "skill-followup-email",
            name = "Follow-Up Email Drafter",
            description = "Append a ready-to-send concise recap email for attendees.",
            instructions = "End with a ready-to-send 'Follow-Up Email' block containing a clear Subject line, 2-sentence recap, bulleted decisions, and next steps.",
            scope = AiSkillScope.All,
            enabled = false,
            builtin = true,
            tags = listOf("communication", "email"),
        ),
    )
}

/** Deterministic, bounded prompt formatter so local and cloud models both stay within context budget. */
object AiSkillPromptComposer {
    fun compose(
        skills: List<AiSkill>,
        maxChars: Int = 6_000,
    ): String {
        val active = skills.filter { it.enabled && it.instructions.isNotBlank() }
        if (active.isEmpty() || maxChars <= 0) return ""
        val header = "--- Active AI Skills ---\nApply the following user-enabled skills faithfully:\n"
        val sb = StringBuilder(header)
        for (skill in active) {
            val block = buildString {
                append("\n### Skill: ").append(skill.name.trim()).append('\n')
                append(skill.instructions.trim()).append('\n')
            }
            if (sb.length + block.length > maxChars) {
                val remaining = maxChars - sb.length
                if (remaining > 32) {
                    sb.append(block.take(remaining - 1)).append('…')
                }
                break
            }
            sb.append(block)
        }
        return if (sb.length <= header.length) "" else sb.toString().trimEnd()
    }
}
