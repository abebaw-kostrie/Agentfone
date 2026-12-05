package com.example

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConnectionSettingsDataStore
import com.example.data.remote.EnvoWebSocketClient
import com.example.data.remote.ServerEvent
import com.example.security.RdpProfile
import com.example.security.SecureCredentialStore
import com.example.security.ServerConfig
import com.example.ui.components.MarkdownAndDiffParser
import com.example.ui.components.MarkdownBlock
import com.example.ui.theme.EnvoBranding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EnvoSecurityAndParserTest {

    @Test
    fun `https enforced by default and cleartext blocked in release`() {
        assertNull(
            SecureCredentialStore.validateServerUrl(
                "https://rdp.tail1234.ts.net",
                allowDebugCleartext = false,
                isDebugBuild = false,
            ),
        )

        val releaseHttpErr = SecureCredentialStore.validateServerUrl(
            "http://192.168.1.10:8765",
            allowDebugCleartext = true,
            isDebugBuild = false,
        )
        assertNotNull(releaseHttpErr)

        val debugHttpWithoutToggle = SecureCredentialStore.validateServerUrl(
            "http://192.168.1.10:8765",
            allowDebugCleartext = false,
            isDebugBuild = true,
        )
        assertNotNull(debugHttpWithoutToggle)

        val debugHttpWithToggle = SecureCredentialStore.validateServerUrl(
            "http://192.168.1.10:8765",
            allowDebugCleartext = true,
            isDebugBuild = true,
        )
        assertNull(debugHttpWithToggle)
    }

    @Test
    fun `websocket url preserves wss scheme and after_seq replay cursor`() {
        val wss = SecureCredentialStore.toWebSocketUrl("https://rdp.tail1234.ts.net/", "abc123", 42L)
        assertEquals("wss://rdp.tail1234.ts.net/ws/abc123?after_seq=42", wss)
    }

    @Test
    fun `credential store persists bearer token operator pin and multi rdp profiles`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(ctx)
        store.save(
            ServerConfig(
                serverUrl = "https://envo.example.ts.net/",
                authToken = "envo_secret_token_xyz987",
                biometricLockEnabled = true,
                lastSessionId = "sess_01",
            ),
        )
        val loaded = store.load()
        assertEquals("https://envo.example.ts.net", loaded.serverUrl)
        assertEquals("envo_secret_token_xyz987", loaded.authToken)
        assertTrue(loaded.biometricLockEnabled)
        assertEquals("sess_01", loaded.lastSessionId)

        // Operator PIN PBKDF2 auth
        store.registerOrUpdateAccount("Alex", "alex@envo.dev", "482910")
        assertTrue(store.verifyPin("482910"))
        assertFalse(store.verifyPin("000000"))
        assertTrue(store.loadAccount().signedIn)

        store.signOutAndLock()
        assertFalse(store.loadAccount().signedIn)

        // Multi-profile vault
        val profiles = store.saveProfile(
            RdpProfile(
                id = "win_rdp",
                name = "Windows Workstation",
                serverUrl = "https://win.tail.ts.net/",
                authToken = "tok_123456",
                shellHint = "powershell",
            ),
        )
        assertEquals(1, profiles.size)
        assertEquals("https://win.tail.ts.net", profiles[0].serverUrl)
    }

    @Test
    fun `pairing payload parser supports envo deep links and json bundles`() {
        val fromUri = SecureCredentialStore.parsePairingPayload(
            "envo://pair?url=https%3A%2F%2Frdp.tail.ts.net&token=abc_999&name=WSL2+Box",
        )
        assertNotNull(fromUri)
        assertEquals("WSL2 Box", fromUri!!.name)
        assertEquals("https://rdp.tail.ts.net", fromUri.serverUrl)
        assertEquals("abc_999", fromUri.authToken)

        val fromJson = SecureCredentialStore.parsePairingPayload(
            """{"name":"WinRDP","url":"https://win.ts.net/","token":"secret_tok"}""",
        )
        assertNotNull(fromJson)
        assertEquals("WinRDP", fromJson!!.name)
        assertEquals("https://win.ts.net", fromJson.serverUrl)
        assertEquals("secret_tok", fromJson.authToken)
    }

    @Test
    fun `websocket event parser handles sequenced approval and usage events`() {
        val approvalJson = """
            {"seq": 15, "type": "approval_request", "approval_id": "ap1", "tool_call_id": "tc1",
             "tool": "edit_file", "args": {"path": "main.py"}, "risk": "MEDIUM",
             "reason": "Requires approval", "diff_preview": "@@ -1 +1 @@\n-a\n+b", "suggested_pattern": "main.py"}
        """.trimIndent()
        val ev = EnvoWebSocketClient.parseServerEvent(approvalJson)
        assertTrue(ev is ServerEvent.ApprovalRequest)
        val ap = ev as ServerEvent.ApprovalRequest
        assertEquals(15L, ap.seq)
        assertEquals("edit_file", ap.tool)
        assertEquals("MEDIUM", ap.risk)

        val usageJson = """
            {"seq": 16, "type": "usage", "model": "deepseek-chat", "prompt_tokens": 1200,
             "completion_tokens": 300, "est_cost": 0.00065, "latency_ms": 2400, "ttft_ms": 420, "context_percent": 12.5}
        """.trimIndent()
        val usage = EnvoWebSocketClient.parseServerEvent(usageJson) as ServerEvent.Usage
        assertEquals(420, usage.ttftMs)
        assertEquals(12.5f, usage.contextPercent)

        val thinkJson = """{"seq": 17, "type": "thinking_changed", "enabled": false}"""
        val thinkEv = EnvoWebSocketClient.parseServerEvent(thinkJson) as ServerEvent.ThinkingChanged
        assertFalse(thinkEv.enabled)

        val snapJson = """{"seq": 18, "type": "session_state", "mode": "auto", "model": "DeepSeek-V4.1-Flash", "thinking_enabled": false, "full_rdp_access": true, "running": false, "todos": [], "tasks": []}"""
        val snapEv = EnvoWebSocketClient.parseServerEvent(snapJson) as ServerEvent.SessionStateSnapshot
        assertEquals("auto", snapEv.mode)
        assertFalse(snapEv.thinkingEnabled)
        assertTrue(snapEv.fullRdpAccess)

        val artJson = """
            {"seq": 19, "type": "artifact_created", "artifact": {"id": "art_1", "path": "reports/summary.pdf",
             "filename": "summary.pdf", "mime_type": "application/pdf", "size_bytes": 42100, "title": "Summary Report", "created_at": 1730000000.0}}
        """.trimIndent()
        val artEv = EnvoWebSocketClient.parseServerEvent(artJson) as ServerEvent.ArtifactCreated
        assertEquals("art_1", artEv.artifact.id)
        assertEquals("reports/summary.pdf", artEv.artifact.path)
        assertEquals("summary.pdf", artEv.artifact.filename)
        assertEquals(42100L, artEv.artifact.sizeBytes)
        assertEquals("Summary Report", artEv.artifact.title)

        val xlsxJson = """
            {"seq": 20, "type": "artifact_created", "artifact": {"id": "art_2", "path": "reports/budget.xlsx",
             "filename": "budget.xlsx", "mime_type": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "size_bytes": 18500, "title": "Q4 Budget"}}
        """.trimIndent()
        val xlsxEv = EnvoWebSocketClient.parseServerEvent(xlsxJson) as ServerEvent.ArtifactCreated
        assertEquals("budget.xlsx", xlsxEv.artifact.filename)
        assertEquals("Q4 Budget", xlsxEv.artifact.title)
    }

    @Test
    fun `agentfone branding maps backend models to Agentfone Flash and Agentfone Pro`() {
        assertEquals("Agentfone Flash", EnvoBranding.displayModelName("gpt-6.2-sol"))
        assertEquals("Agentfone Pro", EnvoBranding.displayModelName("gpt-6.2-astra"))
        assertTrue(EnvoBranding.isCanonicalTierModel("gpt-6.2-sol"))
        assertTrue(EnvoBranding.isCanonicalTierModel("gpt-6.2-astra"))
        assertEquals("Agentfone Flash", EnvoBranding.displayModelName("DeepSeek-V4.1-Flash"))
        assertEquals("Agentfone Flash", EnvoBranding.displayModelName("deepseek-chat"))
        assertEquals("Agentfone Flash", EnvoBranding.displayModelName("fast"))
        assertEquals("Agentfone Flash", EnvoBranding.displayModelName(""))
        assertEquals("Agentfone Pro", EnvoBranding.displayModelName("planner"))
        assertEquals("Agentfone Pro", EnvoBranding.displayModelName("DeepSeek-R1"))
        assertEquals("Agentfone Pro", EnvoBranding.displayModelName("deepseek-reasoner"))
        assertEquals("41.1 KB", EnvoBranding.formatFileSize(42100L))

        // Verify tier subtitles dynamically reflect whatever backend model the server configured in .env
        assertEquals(
            "Powered by deepseek-v4.1-flash · Fast everyday coding",
            EnvoBranding.tierSubtitle("fast", "deepseek-v4.1-flash"),
        )
        assertEquals(
            "Powered by gpt-6.2-sol · Deep planning & complex tasks",
            EnvoBranding.tierSubtitle("planner", "gpt-6.2-sol"),
        )
        assertEquals(
            "Server planner model · Deep planning & complex tasks",
            EnvoBranding.tierSubtitle("planner", ""),
        )

        // Verify concrete model resolution honors dynamic server .env models
        assertEquals(
            "gpt-6.2-sol",
            EnvoBranding.resolveConcreteModelId(
                tierOrModel = "planner",
                fastBackend = "deepseek-v4.1-flash",
                plannerBackend = "gpt-6.2-sol",
                availableModels = listOf("deepseek-v4.1-flash", "gpt-6.2-sol"),
            ),
        )
        assertEquals(
            "deepseek-v4.1-flash",
            EnvoBranding.resolveConcreteModelId(
                tierOrModel = "fast",
                fastBackend = "deepseek-v4.1-flash",
                plannerBackend = "gpt-6.2-sol",
                availableModels = listOf("deepseek-v4.1-flash", "gpt-6.2-sol"),
            ),
        )
    }

    @Test
    fun `websocket event parser decodes lifecycle stages turn diffs screenshots terminal and plan ready`() {
        val actJson = """{"seq": 21, "type": "activity", "phase": "tool", "label": "Running pytest", "tool": "run_command", "lifecycle_stage": "testing", "visited_stages": ["planning", "searching", "coding", "testing"]}"""
        val actEv = EnvoWebSocketClient.parseServerEvent(actJson) as ServerEvent.Activity
        assertEquals("testing", actEv.lifecycleStage)
        assertEquals(listOf("planning", "searching", "coding", "testing"), actEv.visitedStages)

        val diffJson = """{"seq": 22, "type": "turn_diff", "turn_index": 3, "checkpoint_id": "cp_9", "files_changed": 2, "additions": 18, "deletions": 4, "files": [{"path": "app.py", "additions": 18, "deletions": 4, "diff": "@@ -1 +1 @@\n-old\n+new"}]}"""
        val diffEv = EnvoWebSocketClient.parseServerEvent(diffJson) as ServerEvent.TurnDiff
        assertEquals(2, diffEv.diff.filesChanged)
        assertEquals(18, diffEv.diff.additions)
        assertEquals("cp_9", diffEv.diff.checkpointId)
        assertEquals("app.py", diffEv.diff.files.first().path)

        val shotJson = """{"seq": 23, "type": "ui_screenshot", "screenshot_id": "shot_1", "filename": "ui_1.png", "url": "http://127.0.0.1:3000", "image_url": "/sessions/s1/screenshots/ui_1.png", "viewport": "mobile", "width": 390, "height": 844, "caption": "Mobile Home", "frame_index": 1, "total_frames": 2, "console_errors": ["TypeError: null"]}"""
        val shotEv = EnvoWebSocketClient.parseServerEvent(shotJson) as ServerEvent.UiScreenshot
        assertEquals("shot_1", shotEv.screenshot.screenshotId)
        assertEquals("mobile", shotEv.screenshot.viewport)
        assertEquals(1, shotEv.screenshot.consoleErrors.size)

        val termChunk = EnvoWebSocketClient.parseServerEvent("""{"seq": 24, "type": "terminal_chunk", "run_id": "term_1", "text": "ok\n"}""") as ServerEvent.TerminalChunk
        assertEquals("term_1", termChunk.runId)
        assertEquals("ok\n", termChunk.text)

        val doneJson = """{"seq": 25, "type": "done", "content": "1. Step one\n2. Step two", "reason": "complete", "plan_ready": {"recommended_model": "planner", "step_count": 7, "reason": "Complex architecture plan"}}"""
        val doneEv = EnvoWebSocketClient.parseServerEvent(doneJson) as ServerEvent.Done
        assertNotNull(doneEv.planReady)
        assertEquals("planner", doneEv.planReady?.recommendedModel)
        assertEquals(7, doneEv.planReady?.stepCount)
    }

    @Test
    fun `markdown parser extracts headings bullets quotes and code blocks cleanly`() {
        val md = "# Summary\n- First item\n- Second item\n> Verified locally\n```kotlin\nfun ok() = true\n```"
        val blocks = MarkdownAndDiffParser.parseBlocks(md)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertTrue(blocks[1] is MarkdownBlock.BulletList)
        assertTrue(blocks[2] is MarkdownBlock.Quote)
        assertEquals("kotlin", (blocks[3] as MarkdownBlock.Code).language)
    }

    @Test
    fun `markdown parser respects crlf paragraphs single newlines and ordered lists`() {
        val md = "First line\r\nSecond line\r\n\r\nSecond paragraph\r\n\r\n1. Install deps\r\n2. Run bot\r\n```python\r\nprint('hi')\r\n```"
        val blocks = MarkdownAndDiffParser.parseBlocks(md)
        assertEquals(4, blocks.size)
        val p1 = blocks[0] as MarkdownBlock.Prose
        assertEquals("First line\nSecond line", p1.text)
        val p2 = blocks[1] as MarkdownBlock.Prose
        assertEquals("Second paragraph", p2.text)
        val ordered = blocks[2] as MarkdownBlock.OrderedList
        assertEquals(listOf("1." to "Install deps", "2." to "Run bot"), ordered.items)
        val code = blocks[3] as MarkdownBlock.Code
        assertEquals("python", code.language)
        assertEquals("print('hi')", code.code)
    }

    @Test
    fun `datastore persists server url and encrypted auth token across restarts`(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backingFile = File(ctx.filesDir, "test_conn_${UUID.randomUUID()}.preferences_pb")
        val rawToken = "envo_live_bearer_secret_998877"

        // First app lifecycle: save server URL and auth token
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { backingFile }
        val repo1 = ConnectionSettingsDataStore(ds1)
        repo1.saveConfig(
            ServerConfig(
                serverUrl = "https://rdp.envo.ts.net/",
                authToken = rawToken,
                biometricLockEnabled = true,
                lastSessionId = "sess_restart_42",
                activeProfileId = "prof_main",
            ),
        )
        assertEquals("https://rdp.envo.ts.net", repo1.serverUrlFlow.first())
        assertEquals(rawToken, repo1.authTokenFlow.first())
        scope1.cancel()

        // Verify raw token is never stored in plaintext on disk
        val rawBytesAsText = backingFile.readBytes().toString(Charsets.UTF_8)
        assertFalse(rawBytesAsText.contains(rawToken))

        // Second app lifecycle (simulated restart): open same persisted file in a fresh DataStore instance
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { backingFile }
        val repo2 = ConnectionSettingsDataStore(ds2)
        val restored = repo2.getConnectionSettings()
        assertEquals("https://rdp.envo.ts.net", restored.serverUrl)
        assertEquals(rawToken, restored.authToken)
        assertTrue(restored.biometricLockEnabled)
        assertEquals("sess_restart_42", restored.lastSessionId)
        assertEquals("prof_main", restored.activeProfileId)

        repo2.clearCredentials()
        val cleared = repo2.getConnectionSettings()
        assertEquals("", cleared.serverUrl)
        assertEquals("", cleared.authToken)
        scope2.cancel()
        backingFile.delete()
    }

    @Test
    fun `websocket session isolation extracts session_id and bumps connection generation on disconnect`() {
        assertEquals(
            "sess_alpha",
            EnvoWebSocketClient.parseEventSessionId("""{"seq": 5, "session_id": "sess_alpha", "type": "token", "text": "hi"}"""),
        )
        assertEquals(
            "",
            EnvoWebSocketClient.parseEventSessionId("""{"seq": 5, "type": "token", "text": "hi"}"""),
        )
        assertEquals("", EnvoWebSocketClient.parseEventSessionId("not-json"))

        val client = EnvoWebSocketClient(okhttp3.OkHttpClient())
        val genBefore = client.currentConnectionId()
        assertEquals("", client.currentSessionId())

        client.disconnect()
        val genAfter = client.currentConnectionId()
        assertTrue(genAfter > genBefore)
        assertEquals("", client.currentSessionId())
    }
}
