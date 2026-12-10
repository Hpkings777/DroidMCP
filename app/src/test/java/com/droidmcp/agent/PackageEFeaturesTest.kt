package com.droidmcp.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import com.droidmcp.agent.accessibility.DeviceAutomationBridge
import com.droidmcp.agent.accessibility.NodeBounds
import com.droidmcp.agent.accessibility.SerializedUiNode
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.data.db.AuditRepository
import com.droidmcp.agent.domain.ToolCategory
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.mcp.SlidingWindowRateLimiter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
@Config(sdk = [36], application = android.app.Application::class)
class PackageEFeaturesTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun screenshotSupportsLosslessPngAndRedactsStatusBarWhenEnabled() {
        val source = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)

        val result = DeviceAutomationBridge.encodeScreenshotBitmap(
            rawBitmap = source,
            scale = 1.0f,
            quality = 75,
            format = "png",
            redactStatusBar = true,
            statusBarHeightPx = 30
        )

        assertFalse(result.isError)
        val imageItem = result.content.first { it.type == "image" }
        assertEquals("image/png", imageItem.mimeType)
        val rawBytes = Base64.decode(requireNotNull(imageItem.data), Base64.NO_WRAP)
        // Verify PNG magic signature: 89 50 4E 47
        assertEquals(0x89.toByte(), rawBytes[0])
        assertEquals(0x50.toByte(), rawBytes[1])
        assertEquals(0x4E.toByte(), rawBytes[2])
        assertEquals(0x47.toByte(), rawBytes[3])

        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
        assertNotNull(decoded)
        // Top status bar region must be solid black; content region below remains red
        assertEquals(Color.BLACK, decoded.getPixel(50, 10))
        assertEquals(Color.BLACK, decoded.getPixel(50, 29))
        assertEquals(Color.RED, decoded.getPixel(50, 40))
        decoded.recycle()

        val meta = json.parseToJsonElement(requireNotNull(result.content[1].text)).jsonObject
        assertEquals("image/png", meta["mimeType"]?.jsonPrimitive?.content)
        assertTrue(meta["redact_status_bar"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun screenshotDefaultKeepsStatusBarIntactAndEncodesJpeg() {
        val source = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)

        val result = DeviceAutomationBridge.encodeScreenshotBitmap(
            rawBitmap = source,
            scale = 1.0f,
            quality = 90,
            format = "jpeg",
            redactStatusBar = false,
            statusBarHeightPx = 24
        )

        assertFalse(result.isError)
        val imageItem = result.content.first { it.type == "image" }
        assertEquals("image/jpeg", imageItem.mimeType)
        val rawBytes = Base64.decode(requireNotNull(imageItem.data), Base64.NO_WRAP)
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
        assertNotNull(decoded)
        // Status bar was NOT redacted, so pixel at y=5 should still be blue-dominant (not black)
        val topPixel = decoded.getPixel(40, 5)
        assertTrue("Expected unredacted blue pixel, got $topPixel", Color.blue(topPixel) > 180)
        decoded.recycle()

        val meta = json.parseToJsonElement(requireNotNull(result.content[1].text)).jsonObject
        assertFalse(meta["redact_status_bar"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun waitForIdleCatalogSpecAndStabilitySemantics() = runTest {
        val spec = requireNotNull(McpToolCatalog.find("wait_for_idle"))
        assertEquals(ToolCategory.PERCEPTION, spec.category)
        assertFalse(spec.isMutating)
        assertFalse(spec.isPrivacySensitive)

        // 1. Changes once at 200ms, then remains stable for 500ms -> succeeds at 700ms
        var virtualNow = 0L
        var pollIdx = 0
        val fingerprints = listOf("frame_a", "frame_b", "frame_b", "frame_b", "frame_b", "frame_b", "frame_b")
        val settled = DeviceAutomationBridge.awaitTreeIdle(
            stableMs = 500L,
            timeoutMs = 2_000L,
            pollIntervalMs = 150L,
            nowMs = { virtualNow },
            sleepFn = { virtualNow += it },
            snapshotFingerprint = { fingerprints.getOrElse(pollIdx++) { "frame_b" } }
        )
        assertTrue(settled.idle)
        assertTrue(settled.elapsedMs >= 600L)

        // 2. Continuously mutating tree -> times out cleanly with idle = false
        virtualNow = 0L
        var counter = 0
        val timedOut = DeviceAutomationBridge.awaitTreeIdle(
            stableMs = 500L,
            timeoutMs = 900L,
            pollIntervalMs = 150L,
            nowMs = { virtualNow },
            sleepFn = { virtualNow += it },
            snapshotFingerprint = { "changing_${counter++}" }
        )
        assertFalse(timedOut.idle)
        assertTrue(timedOut.elapsedMs >= 900L)
    }

    @Test
    fun scrollToCatalogSpecAndDeterministicScrollLoop() = runTest {
        val spec = requireNotNull(McpToolCatalog.find("scroll_to"))
        assertEquals(ToolCategory.ACTION, spec.category)
        assertTrue(spec.isMutating)

        val visibleNode = SerializedUiNode(
            node_id = "n_42",
            className = "TextView",
            text = "About phone",
            bounds = NodeBounds(left = 40, top = 800, right = 1000, bottom = 920)
        )

        // Case A: Already visible -> 0 scroll swipes performed
        var scrollCalls = 0
        val immediate = DeviceAutomationBridge.executeScrollToLoop(
            maxAttempts = 5,
            screenWidth = 1080,
            screenHeight = 2400,
            findCandidate = { visibleNode },
            performScrollStep = { scrollCalls++; true },
            settleDelay = {}
        )
        assertTrue(immediate.found)
        assertEquals(0, immediate.attempts)
        assertEquals(0, scrollCalls)

        // Case B: Found after 2 swipes
        var step = 0
        val afterTwo = DeviceAutomationBridge.executeScrollToLoop(
            maxAttempts = 5,
            screenWidth = 1080,
            screenHeight = 2400,
            findCandidate = { if (step >= 2) visibleNode else null },
            performScrollStep = { step++; true },
            settleDelay = {}
        )
        assertTrue(afterTwo.found)
        assertEquals(2, afterTwo.attempts)
        assertEquals("n_42", afterTwo.matchedNode?.node_id)

        // Case C: Never found -> clamped to max 5 attempts even when caller asks for 99
        var missSwipes = 0
        val missed = DeviceAutomationBridge.executeScrollToLoop(
            maxAttempts = 99,
            screenWidth = 1080,
            screenHeight = 2400,
            findCandidate = { null },
            performScrollStep = { missSwipes++; true },
            settleDelay = {}
        )
        assertFalse(missed.found)
        assertEquals(5, missed.attempts)
        assertEquals(5, missSwipes)
        assertNull(missed.matchedNode)
    }

    @Test
    fun auditCsvExportFormatsRfc4180AndNeutralizesSpreadsheetFormulas() {
        val logs = listOf(
            AuditLogEntity(
                id = 7L,
                timestampMs = 1_700_000_000_000L,
                toolName = "input_text",
                method = "tools/call",
                sanitizedArgs = "{\"text\":\"hello, \"world\"\nline2\"}",
                responsePreview = "=CMD|' /C calc'!A0",
                status = "OK",
                durationMs = 42L,
                clientIp = "127.0.0.1"
            )
        )

        val csv = AuditRepository.formatAsCsv(logs)
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertEquals(AuditRepository.CSV_HEADER, lines[0])
        assertTrue(lines[1].startsWith("7,1700000000000,input_text,tools/call,OK,42,127.0.0.1,"))
        // Quotes are doubled and newlines collapsed
        assertTrue(lines[1].contains("\"\"world\"\""))
        assertTrue(lines[1].contains("line2"))
        // Leading '=' formula trigger is neutralized with leading apostrophe
        assertTrue(lines[1].contains("'=CMD|' /C calc'!A0"))
    }

    @Test
    fun slidingWindowRateLimiterEnforcesConfiguredLimitsAndUnlimitedMode() {
        var now = 1_000L
        val limiter = SlidingWindowRateLimiter(maxRequestsPerMinute = 3, nowMs = { now })

        assertTrue(limiter.allow("127.0.0.1"))
        assertTrue(limiter.allow("127.0.0.1"))
        assertTrue(limiter.allow("127.0.0.1"))
        assertFalse("4th request within window must be rejected", limiter.allow("127.0.0.1"))

        // Updating limit to 0 enables unlimited mode immediately
        limiter.updateLimit(0)
        repeat(10) {
            assertTrue(limiter.allow("127.0.0.1"))
        }
        assertEquals(13, limiter.currentGlobalRpm())

        // After window expires, counter resets
        now += 61_000L
        assertEquals(0, limiter.currentGlobalRpm())
    }
}
