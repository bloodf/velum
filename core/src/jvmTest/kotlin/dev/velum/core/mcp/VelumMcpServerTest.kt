package dev.velum.core.mcp

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.velum.core.data.VelumRepository
import dev.velum.core.db.VelumDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class VelumMcpServerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun seededRepo(): VelumRepository {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VelumDatabase.Schema.create(driver)
        val repo = VelumRepository(VelumDatabase(driver), driver)
        repo.insertRecording(
            id = "rec-1",
            sessionId = null,
            folderId = null,
            title = "Q4 Release Planning",
            source = "desktop_meeting",
            deviceSerial = null,
            startedAt = 1_700_000_000L,
            durationSeconds = 180,
            sizeBytes = 5760000,
            localPath = "/tmp/rec-1.wav",
            transcript = null,
            summaryMarkdown = null,
            status = "ready",
        )
        repo.updateTranscript("rec-1", "**You** (0:00): Ship Android and macOS.\n**Alice** (0:15): Agreed.")
        repo.updateSummary("rec-1", "## Overview\nShip Velum 1.0 on Android and macOS.")
        repo.updateSpeakers(
            "rec-1",
            listOf(
                VelumRepository.SpeakerUpsert("rec-1-You", "You", "You", 90),
                VelumRepository.SpeakerUpsert("rec-1-S1", "Speaker 1", "Alice", 85),
            ),
        )
        return repo
    }

    @Test
    fun mcpServer_handlesInitializeToolsListAndAllReadOnlyTools() = runBlocking {
        val repo = seededRepo()
        val server = VelumMcpServer(repo)

        val initResp = assertNotNull(server.handleRequestLine("""{"jsonrpc":"2.0","id":1,"method":"initialize"}"""))
        assertTrue("velum-mcp" in initResp)

        val listTools = assertNotNull(server.handleRequestLine("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}"""))
        val tools = json.parseToJsonElement(listTools).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(5, tools.size)

        val listRecs = assertNotNull(
            server.handleRequestLine("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_recordings","arguments":{}}}"""),
        )
        assertTrue("Q4 Release Planning" in listRecs)

        val searchRecs = assertNotNull(
            server.handleRequestLine("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"search_recordings","arguments":{"query":"macOS"}}}"""),
        )
        assertTrue("rec-1" in searchRecs)

        val getRec = assertNotNull(
            server.handleRequestLine("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"get_recording","arguments":{"id":"rec-1"}}}"""),
        )
        assertTrue("Alice" in getRec && "Ship Velum 1.0" in getRec)

        val speakers = assertNotNull(
            server.handleRequestLine("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"list_speakers","arguments":{"recording_id":"rec-1"}}}"""),
        )
        assertTrue("Alice" in speakers && "90" in speakers)
    }

    @Test
    fun cli_listsSearchesShowsAndPrintsSpeakers() = runBlocking {
        val repo = seededRepo()
        assertTrue("Q4 Release Planning" in VelumCli.run(arrayOf("list"), repo))
        assertTrue("rec-1" in VelumCli.run(arrayOf("search", "Android"), repo))
        assertTrue("## Overview" in VelumCli.run(arrayOf("show", "rec-1"), repo))
        assertTrue("Alice\t85s" in VelumCli.run(arrayOf("speakers", "rec-1"), repo))
    }
}
