package dev.velum.ai.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogFormatsTest {
    @Test fun every_catalog_entry_is_a_format_a_runtime_can_load() {
        val unloadable = DefaultLocalCatalog.filterNot { LocalModelFormats.isLoadable(it) }.map { "${it.id} (${it.archiveFileName})" }
        assertEquals(emptyList(), unloadable, "catalog offers models no runtime can load")
    }

    @Test fun llm_weights_are_litertlm_or_task_only() {
        assertTrue(LocalModelFormats.isLoadableLlmWeights("gemma-4-E4B-it.litertlm"))
        assertTrue(LocalModelFormats.isLoadableLlmWeights("model.TASK"))
        assertFalse(LocalModelFormats.isLoadableLlmWeights("Qwen3-4B-Instruct-2507-Q4_K_M.gguf"))
        assertFalse(LocalModelFormats.isLoadableLlmWeights("model.tflite"))
    }

    @Test fun a_gguf_llm_entry_would_be_rejected() {
        val gguf = LocalModelSpec("x", "X", LocalModelKind.Llm, 1, "MIT", "", "", archiveFileName = "x-Q4_K_M.gguf")
        assertFalse(LocalModelFormats.isLoadable(gguf))
    }

    @Test fun catalog_has_verified_flagship_mobile_llms() {
        val llms = DefaultLocalCatalog.filter { it.kind == LocalModelKind.Llm }
        assertEquals(
            listOf(
                "gemma-4-e4b-gpu",
                "gemma-4-e4b",
                "phi-4-mini-instruct",
                "qwen3-4b",
                "gemma-4-e2b-gpu",
                "gemma-4-e2b",
                "deepseek-r1-qwen-1.5b",
                "qwen3-1.7b",
                "qwen2.5-1.5b-instruct",
            ),
            llms.map { it.id },
        )
        for (m in llms) {
            assertTrue(m.downloadUrl?.startsWith("https://") == true, "${m.id} must use HTTPS")
            assertEquals(64, m.sha256?.length, "${m.id} must pin 64-char SHA-256")
        }
    }

    @Test fun gguf_bin_and_tflite_are_never_layouts_or_ready_llm_weights() {
        for (name in listOf("x.gguf", "x.bin", "x.tflite")) {
            val spec = LocalModelSpec("x", "X", LocalModelKind.Llm, 1, "MIT", "", "", archiveFileName = name)
            assertEquals(ModelLayout.OpaqueFile, ModelReadiness.layoutFor(spec), name)
        }
        assertEquals("*.litertlm / *.task", ModelLayout.LlmWeights.describe())
    }

    @Test fun retired_ids_are_not_in_the_catalog() {
        assertTrue(RetiredModels.ids.none { id -> DefaultLocalCatalog.any { it.id == id } })
    }
}
