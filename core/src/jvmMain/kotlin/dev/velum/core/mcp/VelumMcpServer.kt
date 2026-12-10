package dev.velum.core.mcp

import dev.velum.core.data.DriverFactory
import dev.velum.core.data.VelumRepository
import dev.velum.core.db.VelumDatabase
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Local-only read-only MCP (Model Context Protocol, JSON-RPC 2.0 over stdio) server & CLI
 * exposing Velum's SQLite notes database to local agents without any cloud server (#34).
 */
class VelumMcpServer(
    private val repository: VelumRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun handleRequestLine(line: String): String? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return errorResponse(JsonNull, -32700, "Parse error")
        val id = root["id"] ?: JsonNull
        val method = root["method"]?.jsonPrimitive?.content.orEmpty()
        if (method == "notifications/initialized") return null
        val params = root["params"] as? JsonObject

        return when (method) {
            "initialize" -> okResponse(
                id,
                buildJsonObject {
                    put("protocolVersion", "2024-11-05")
                    put("serverInfo", buildJsonObject {
                        put("name", "velum-mcp")
                        put("version", "1.0.0")
                    })
                    put("capabilities", buildJsonObject {
                        put("tools", buildJsonObject {})
                    })
                },
            )
            "tools/list" -> okResponse(id, toolsListPayload())
            "tools/call" -> handleToolCall(id, params)
            else -> errorResponse(id, -32601, "Method not found: $method")
        }
    }

    private fun toolsListPayload(): JsonObject = buildJsonObject {
        put(
            "tools",
            buildJsonArray {
                add(toolDef("list_recordings", "List non-trashed Velum recordings ordered by newest first."))
                add(toolDef("search_recordings", "Search recordings by query text across titles, transcripts, and summaries.", "query"))
                add(toolDef("get_recording", "Get full transcript, summary, and speakers for a recording id.", "id"))
                add(toolDef("list_speakers", "List speakers and talk seconds for a recording id.", "recording_id"))
                add(toolDef("list_templates", "List available note summary templates."))
            },
        )
    }

    private fun toolDef(name: String, description: String, requiredArg: String? = null): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put(
            "inputSchema",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        if (requiredArg != null) {
                            put(requiredArg, buildJsonObject { put("type", "string") })
                        }
                    },
                )
                if (requiredArg != null) {
                    put("required", buildJsonArray { add(JsonPrimitive(requiredArg)) })
                }
            },
        )
    }

    private suspend fun handleToolCall(id: JsonElement, params: JsonObject?): String {
        val toolName = params?.get("name")?.jsonPrimitive?.content
            ?: return errorResponse(id, -32602, "Missing tool name")
        val args = params["arguments"] as? JsonObject ?: buildJsonObject {}
        val text = when (toolName) {
            "list_recordings" -> {
                val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 200) ?: 50
                val rows = repository.getAllRecordings().take(limit)
                buildJsonArray {
                    rows.forEach { r ->
                        add(
                            buildJsonObject {
                                put("id", r.id)
                                put("title", r.title)
                                put("source", r.source)
                                put("startedAt", r.started_at)
                                put("durationSeconds", r.duration_seconds)
                                put("status", r.status)
                            },
                        )
                    }
                }.toString()
            }
            "search_recordings" -> {
                val query = args["query"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (query.isEmpty()) return errorResponse(id, -32602, "Missing required argument: query")
                val matches = repository.getAllRecordings().filter { r ->
                    r.title.contains(query, ignoreCase = true) ||
                        r.transcript.orEmpty().contains(query, ignoreCase = true) ||
                        r.summary_markdown.orEmpty().contains(query, ignoreCase = true)
                }
                buildJsonArray {
                    matches.forEach { r ->
                        add(
                            buildJsonObject {
                                put("id", r.id)
                                put("title", r.title)
                                put("startedAt", r.started_at)
                                put("durationSeconds", r.duration_seconds)
                            },
                        )
                    }
                }.toString()
            }
            "get_recording" -> {
                val recId = args["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (recId.isEmpty()) return errorResponse(id, -32602, "Missing required argument: id")
                val r = repository.getRecording(recId)?.takeIf { it.trashed == 0L }
                    ?: return errorResponse(id, -32004, "Recording not found: $recId")
                val speakers = repository.getSpeakers(recId)
                buildJsonObject {
                    put("id", r.id)
                    put("title", r.title)
                    put("source", r.source)
                    put("startedAt", r.started_at)
                    put("durationSeconds", r.duration_seconds)
                    put("status", r.status)
                    put("summaryMarkdown", r.summary_markdown.orEmpty())
                    put("transcript", r.transcript.orEmpty())
                    put(
                        "speakers",
                        buildJsonArray {
                            speakers.forEach { s ->
                                add(
                                    buildJsonObject {
                                        put("label", s.label)
                                        put("displayName", s.display_name.orEmpty())
                                        put("talkSeconds", s.talk_seconds)
                                    },
                                )
                            }
                        },
                    )
                }.toString()
            }
            "list_speakers" -> {
                val recId = args["recording_id"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (recId.isEmpty()) return errorResponse(id, -32602, "Missing required argument: recording_id")
                val r = repository.getRecording(recId)?.takeIf { it.trashed == 0L }
                    ?: return errorResponse(id, -32004, "Recording not found: $recId")
                val speakers = repository.getSpeakers(r.id)
                buildJsonArray {
                    speakers.forEach { s ->
                        add(
                            buildJsonObject {
                                put("id", s.id)
                                put("label", s.label)
                                put("displayName", s.display_name.orEmpty())
                                put("talkSeconds", s.talk_seconds)
                            },
                        )
                    }
                }.toString()
            }
            "list_templates" -> {
                val templates = repository.observeTemplates().first()
                buildJsonArray {
                    templates.forEach { t ->
                        add(
                            buildJsonObject {
                                put("id", t.id)
                                put("name", t.name)
                                put("category", t.category)
                                put("builtin", t.builtin == 1L)
                            },
                        )
                    }
                }.toString()
            }
            else -> return errorResponse(id, -32602, "Unknown tool: $toolName")
        }
        return okResponse(
            id,
            buildJsonObject {
                put(
                    "content",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                    },
                )
            },
        )
    }

    private fun okResponse(id: JsonElement, result: JsonElement): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString()

    private fun errorResponse(id: JsonElement, code: Int, message: String): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("error", buildJsonObject {
                put("code", code)
                put("message", message)
            })
        }.toString()

    fun serveStdio(
        input: BufferedReader = BufferedReader(InputStreamReader(System.`in`)),
        output: PrintWriter = PrintWriter(System.out, true),
    ) = runBlocking {
        while (true) {
            val line = input.readLine() ?: break
            val reply = handleRequestLine(line)
            if (reply != null) {
                output.println(reply)
                output.flush()
            }
        }
    }
}

/**
 * Local read-only CLI for Velum notes (`list`, `search <q>`, `show <id>`, `speakers <id>`, `mcp`, #34).
 */
object VelumCli {
    suspend fun run(args: Array<String>, repository: VelumRepository): String {
        val cmd = args.firstOrNull()?.lowercase() ?: "help"
        return when (cmd) {
            "list" -> repository.getAllRecordings().joinToString("\n") { r ->
                "${r.id}\t${r.title}\t${r.duration_seconds}s\t${r.status}"
            }
            "search" -> {
                val q = args.drop(1).joinToString(" ").trim()
                if (q.isEmpty()) return "Usage: velum-cli search <query>"
                repository.getAllRecordings().filter { r ->
                    r.title.contains(q, ignoreCase = true) ||
                        r.transcript.orEmpty().contains(q, ignoreCase = true) ||
                        r.summary_markdown.orEmpty().contains(q, ignoreCase = true)
                }.joinToString("\n") { r -> "${r.id}\t${r.title}" }
            }
            "show" -> {
                val id = args.getOrNull(1) ?: return "Usage: velum-cli show <recordingId>"
                val r = repository.getRecording(id)?.takeIf { it.trashed == 0L } ?: return "Not found: $id"
                buildString {
                    appendLine("# ${r.title}")
                    if (!r.summary_markdown.isNullOrBlank()) {
                        appendLine()
                        appendLine(r.summary_markdown)
                    }
                    if (!r.transcript.isNullOrBlank()) {
                        appendLine()
                        appendLine("## Transcript")
                        appendLine(r.transcript)
                    }
                }.trimEnd()
            }
            "speakers" -> {
                val id = args.getOrNull(1) ?: return "Usage: velum-cli speakers <recordingId>"
                val r = repository.getRecording(id)?.takeIf { it.trashed == 0L } ?: return "Not found: $id"
                repository.getSpeakers(r.id).joinToString("\n") { s ->
                    val name = s.display_name?.takeIf { it.isNotBlank() } ?: s.label
                    "$name\t${s.talk_seconds}s"
                }
            }
            "mcp" -> {
                VelumMcpServer(repository).serveStdio()
                ""
            }
            else -> "Usage: velum-cli <list|search <query>|show <id>|speakers <id>|mcp>"
        }
    }

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val driver = DriverFactory().createDriver()
        val repo = VelumRepository(VelumDatabase(driver), driver)
        val out = run(args, repo)
        if (out.isNotEmpty()) println(out)
    }
}
