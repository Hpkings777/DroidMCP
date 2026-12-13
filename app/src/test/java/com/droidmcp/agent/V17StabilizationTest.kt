package com.droidmcp.agent

import android.view.WindowManager
import androidx.compose.ui.graphics.luminance
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.live.AudioLevelSnapshot
import com.droidmcp.agent.service.GeminiLiveFloatingDockController
import com.droidmcp.agent.ui.screens.VoiceGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for DroidMCP v17 stabilization guarantees:
 * - Single authoritative HITL surface (no dual-overlay jitter)
 * - Light & Dark Voice Glass theme contrast parity
 * - Zero `FLAG_BLUR_BEHIND` on floating HUD
 * - Decoupled audio RMS snapshot defaults
 */
class V17StabilizationTest {

    private fun sampleHitlState(): AgentPillState.AwaitingHitl = AgentPillState.AwaitingHitl(
        request = HitlRequest(
            requestId = "req-v17",
            toolName = "click_node",
            summary = "Tap 'Confirm Payment'",
            argsPreview = """{"text":"Confirm Payment"}""",
            timeoutSec = 20
        ),
        onDecision = {}
    )

    @Test
    fun `floating dock suppresses fallback HITL when top AgentPill is attached`() {
        val hitl = sampleHitlState()
        val resolved = GeminiLiveFloatingDockController.resolveFallbackHitl(
            pillState = hitl,
            isTopPillAttached = true
        )
        assertNull("Fallback HITL must be suppressed when top AgentPill is attached", resolved)
    }

    @Test
    fun `floating dock shows fallback HITL when top AgentPill is detached`() {
        val hitl = sampleHitlState()
        val resolved = GeminiLiveFloatingDockController.resolveFallbackHitl(
            pillState = hitl,
            isTopPillAttached = false
        )
        assertNotNull("Fallback HITL must appear when top AgentPill is detached", resolved)
        assertEquals("req-v17", resolved?.request?.requestId)
    }

    @Test
    fun `floating dock ignores non-HITL pill states even when top pill detached`() {
        val resolved = GeminiLiveFloatingDockController.resolveFallbackHitl(
            pillState = AgentPillState.Executing(toolName = "tap", summary = "Tapping"),
            isTopPillAttached = false
        )
        assertNull(resolved)
    }

    @Test
    fun `floating dock flags never include FLAG_BLUR_BEHIND`() {
        @Suppress("DEPRECATION")
        val blurBehindFlag = WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        val combos = listOf(
            false to false,
            true to false,
            false to true,
            true to true
        )
        for ((needsKeyboard, passthrough) in combos) {
            val flags = GeminiLiveFloatingDockController.computeFloatingDockFlags(
                needsKeyboardFocus = needsKeyboard,
                agentPassthrough = passthrough
            )
            assertEquals(
                "FLAG_BLUR_BEHIND must never be set (keyboard=$needsKeyboard, passthrough=$passthrough)",
                0,
                flags and blurBehindFlag
            )
        }
    }

    @Test
    fun `VoiceGlassTheme Light and Dark palettes maintain clear luminance contrast`() {
        val dark = VoiceGlassTheme.resolve(isDark = true)
        val light = VoiceGlassTheme.resolve(isDark = false)

        assertTrue(dark.isDark)
        assertFalse(light.isDark)

        // Dark mode: dark backdrop & glass fill, bright text & waveform bars
        assertTrue("Dark backdrop should be dark", dark.backdropBase.luminance() < 0.12f)
        assertTrue("Dark glass fill should be dark", dark.glassFill.luminance() < 0.15f)
        assertTrue("Dark primary text should be bright", dark.primaryText.luminance() > 0.75f)
        assertTrue("Dark wave bars should be bright", dark.centerWaveBarColor.luminance() > 0.75f)

        // Light mode: bright frosted backdrop & glass fill, dark ink text & waveform bars
        assertTrue("Light backdrop should be bright", light.backdropBase.luminance() > 0.80f)
        assertTrue("Light glass fill should be bright", light.glassFill.luminance() > 0.85f)
        assertTrue("Light primary text should be dark ink", light.primaryText.luminance() < 0.10f)
        assertTrue("Light muted text should be readable dark slate", light.mutedText.luminance() < 0.25f)
        assertTrue("Light wave bars should be dark ink", light.centerWaveBarColor.luminance() < 0.10f)
    }

    @Test
    fun `AudioLevelSnapshot defaults to silence and supports decoupled equality`() {
        val silent = AudioLevelSnapshot()
        assertEquals(0f, silent.inputLevel, 0.0001f)
        assertEquals(0f, silent.outputLevel, 0.0001f)

        val active = AudioLevelSnapshot(inputLevel = 0.62f, outputLevel = 0.15f)
        assertEquals(AudioLevelSnapshot(0.62f, 0.15f), active)
    }
}
