package com.droidmcp.agent

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.tunnel.LocalhostOnlyTunnelProvider
import com.droidmcp.agent.tunnel.ManagedProcess
import com.droidmcp.agent.tunnel.NgrokProcessLauncher
import com.droidmcp.agent.tunnel.NgrokTunnelManager
import com.droidmcp.agent.tunnel.NgrokUrlPoller
import com.droidmcp.agent.tunnel.SshTunnelProvider
import com.droidmcp.agent.tunnel.SshTunnelSessionHandle
import com.droidmcp.agent.tunnel.TunnelLaunchConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class TunnelReworkTest {

    @Test
    fun tunnelProviderAndRateLimitPersistAcrossStoreRestart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsFile = File(context.cacheDir, "test_tunnel_prefs_${UUID.randomUUID()}.preferences_pb")
        try {
            // Session 1: fresh store defaults to NGROK and 120 rpm (backward compatible)
            val job1 = SupervisorJob()
            val scope1 = CoroutineScope(job1 + Dispatchers.IO)
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { prefsFile }
            val store1 = SecureConfigStore(context, ds1)
            val initial = store1.awaitLoadedConfig()
            assertEquals(TunnelProviderType.NGROK, initial.tunnelProvider)
            assertEquals(SecureConfigStore.DEFAULT_RATE_LIMIT_RPM, initial.rateLimitRpm)

            store1.updateTunnelProvider(TunnelProviderType.SSH_LOCALHOST_RUN)
            store1.updateRateLimitRpm(300)
            val afterUpdate1 = store1.awaitLoadedConfig()
            assertEquals(TunnelProviderType.SSH_LOCALHOST_RUN, afterUpdate1.tunnelProvider)
            assertEquals(300, afterUpdate1.rateLimitRpm)
            store1.close()
            job1.cancel()
            job1.join()

            // Session 2: simulated process restart reading the exact same DataStore file
            val job2 = SupervisorJob()
            val scope2 = CoroutineScope(job2 + Dispatchers.IO)
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { prefsFile }
            val store2 = SecureConfigStore(context, ds2)
            val reloaded = store2.awaitLoadedConfig()
            assertEquals(TunnelProviderType.SSH_LOCALHOST_RUN, reloaded.tunnelProvider)
            assertEquals(300, reloaded.rateLimitRpm)

            // Switch to LOCALHOST_ONLY and Unlimited (0) and verify across another restart
            store2.updateTunnelProvider(TunnelProviderType.LOCALHOST_ONLY)
            store2.updateRateLimitRpm(0)
            store2.close()
            job2.cancel()
            job2.join()

            val job3 = SupervisorJob()
            val scope3 = CoroutineScope(job3 + Dispatchers.IO)
            val ds3 = PreferenceDataStoreFactory.create(scope = scope3) { prefsFile }
            val store3 = SecureConfigStore(context, ds3)
            val reloadedAgain = store3.awaitLoadedConfig()
            assertEquals(TunnelProviderType.LOCALHOST_ONLY, reloadedAgain.tunnelProvider)
            assertEquals(0, reloadedAgain.rateLimitRpm)
            store3.close()
            job3.cancel()
            job3.join()
        } finally {
            prefsFile.delete()
        }
    }

    @Test
    fun ngrokCommandArgsNeverContainAuthTokenAndEnvironmentInjectsItSecurely() {
        val secretToken = "2abcXYZ_super_secret_ngrok_token_999"
        val args = NgrokTunnelManager.buildCommandArgs(
            binaryPath = "/data/app/lib/arm64/libngrok.so",
            port = 8765,
            customDomain = "agent.example.ngrok.app"
        )
        val env = NgrokTunnelManager.buildEnvironment(
            cacheDirPath = "/data/user/0/com.droidmcp.zfzckr/cache",
            authToken = secretToken
        )

        // CRITICAL security assertion: secret must NEVER appear anywhere in argv
        assertFalse("Argv must not include --authtoken flag", args.any { it.contains("authtoken", ignoreCase = true) })
        assertFalse("Argv must never leak secret token", args.any { it.contains(secretToken) })
        assertEquals(
            listOf(
                "/data/app/lib/arm64/libngrok.so",
                "http",
                "8765",
                "--log=stdout",
                "--log-format=json",
                "--domain",
                "agent.example.ngrok.app"
            ),
            args
        )

        // Secret is delivered strictly through child process environment with sandboxed HOME/TMPDIR
        assertEquals(secretToken, env[NgrokTunnelManager.ENV_NGROK_AUTHTOKEN])
        assertEquals("/data/user/0/com.droidmcp.zfzckr/cache", env["HOME"])
        assertEquals("/data/user/0/com.droidmcp.zfzckr/cache", env["TMPDIR"])

        // Secret scrubbing redacts token from any error/log text
        val rawLog = "ERR_NGROK_105 invalid token $secretToken for account"
        val scrubbed = NgrokTunnelManager.redactSecrets(rawLog, secretToken)
        assertFalse(scrubbed.contains(secretToken))
        assertTrue(scrubbed.contains("[REDACTED]"))
    }

    @Test
    fun sshUrlParserExtractsPublicUrlsFromJsonAndBannerLines() {
        assertEquals(
            "https://abc123.lhr.life",
            SshTunnelProvider.parseTunnelUrlFromLine("""{"event":"tcpip-forward","address":"abc123.lhr.life"}""")
        )
        assertEquals(
            "https://my-node.localhost.run",
            SshTunnelProvider.parseTunnelUrlFromLine("""{"public_url":"https://my-node.localhost.run/"}""")
        )
        assertEquals(
            "https://xyz999.lhr.life",
            SshTunnelProvider.parseTunnelUrlFromLine("abc123.lhr.life tunneled with tls termination, https://xyz999.lhr.life")
        )
        assertEquals(
            "https://droid42.serveo.net",
            SshTunnelProvider.parseTunnelUrlFromLine("\u001B[32mForwarding HTTP traffic from https://droid42.serveo.net\u001B[0m")
        )
        assertEquals(
            "https://droid42.serveousercontent.com",
            SshTunnelProvider.parseTunnelUrlFromLine("Forwarding HTTP traffic from https://droid42.serveousercontent.com/")
        )
        assertNull(SshTunnelProvider.parseTunnelUrlFromLine("Welcome to localhost.run! Follow docs at https://localhost.run/docs"))
        assertNull(SshTunnelProvider.parseTunnelUrlFromLine("""{"address":"admin.localhost.run"}"""))
        assertNull(SshTunnelProvider.parseTunnelUrlFromLine(""))
    }

    @Test
    fun ngrokStateMachineTransitionsConnectingOnlineErrorRetryAndStop() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = File(context.cacheDir, "fake_libngrok_${UUID.randomUUID()}.so").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }
        val secretToken = "ngrok_secret_state_machine_test"
        val launchCount = AtomicInteger(0)
        val firstExitLatch = CountDownLatch(1)
        val secondExitLatch = CountDownLatch(1)
        val capturedArgs = mutableListOf<List<String>>()
        val capturedEnvs = mutableListOf<Map<String, String>>()

        val launcher = NgrokProcessLauncher { args, env ->
            capturedArgs.add(args)
            capturedEnvs.add(env)
            val attempt = launchCount.incrementAndGet()
            val latch = if (attempt == 1) firstExitLatch else secondExitLatch
            val alive = AtomicBoolean(true)
            object : ManagedProcess {
                override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int {
                    latch.await(5, TimeUnit.SECONDS)
                    alive.set(false)
                    return if (attempt == 1) 1 else 0
                }

                override fun destroy() {
                    alive.set(false)
                    latch.countDown()
                }
            }
        }

        val poller = NgrokUrlPoller {
            val n = launchCount.get()
            "https://attempt-$n.ngrok-free.app" to 18L
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = poller,
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 160L,
            pollInitialDelayMs = 15L,
            pollIntervalMs = 20L
        )

        try {
            assertEquals(TunnelState.Disconnected, manager.state.value)
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = secretToken))

            val online1 = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://attempt-1.ngrok-free.app", online1.publicUrl)
            assertFalse(capturedArgs.first().any { it.contains(secretToken) })
            assertEquals(secretToken, capturedEnvs.first()[NgrokTunnelManager.ENV_NGROK_AUTHTOKEN])

            // Trigger first process crash -> Error -> backoff retry -> Online attempt 2
            firstExitLatch.countDown()
            val errState = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(errState.reason.contains("Retrying"))

            val online2 = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online && it.publicUrl.contains("attempt-2") } as TunnelState.Online
            }
            assertEquals("https://attempt-2.ngrok-free.app", online2.publicUrl)

            manager.stop()
            assertEquals(TunnelState.Disconnected, manager.state.value)
        } finally {
            manager.stop()
            fakeBinary.delete()
        }
    }

    @Test
    fun sshTunnelStateMachineTransitionsConnectingOnlineErrorRetryAndStop() = runBlocking {
        val attempts = AtomicInteger(0)
        var firstWriter: PipedOutputStream? = null
        var secondWriter: PipedOutputStream? = null

        val provider = SshTunnelProvider(
            spec = SshTunnelProvider.LOCALHOST_RUN_SPEC,
            okHttpClient = OkHttpClient(),
            transport = { _, _ ->
                val attempt = attempts.incrementAndGet()
                val pipedIn = PipedInputStream()
                val pipedOut = PipedOutputStream(pipedIn)
                val connected = AtomicBoolean(true)
                if (attempt == 1) {
                    firstWriter = pipedOut
                    pipedOut.write("""{"address":"first-try.lhr.life"}""".plus("\n").toByteArray())
                    pipedOut.flush()
                } else {
                    secondWriter = pipedOut
                    pipedOut.write("""{"address":"second-try.lhr.life"}""".plus("\n").toByteArray())
                    pipedOut.flush()
                }
                object : SshTunnelSessionHandle {
                    override val stdout: InputStream = pipedIn
                    override fun isConnected(): Boolean = connected.get()
                    override fun close() {
                        connected.set(false)
                        runCatching { pipedOut.close() }
                        runCatching { pipedIn.close() }
                    }
                }
            },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 160L,
            latencyProbeIntervalMs = 60_000L
        )

        try {
            assertEquals(TunnelState.Disconnected, provider.state.value)
            provider.start(TunnelLaunchConfig(localPort = 8765))

            val online1 = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://first-try.lhr.life", online1.publicUrl)

            // Close stdout pipe to simulate dropped SSH gateway connection -> Error -> retry -> Online
            firstWriter?.close()
            val error = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(error.reason.contains("Retrying"))

            val online2 = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Online && it.publicUrl == "https://second-try.lhr.life" } as TunnelState.Online
            }
            assertEquals("https://second-try.lhr.life", online2.publicUrl)

            provider.stop()
            assertEquals(TunnelState.Disconnected, provider.state.value)
        } finally {
            runCatching { firstWriter?.close() }
            runCatching { secondWriter?.close() }
            provider.stop()
        }
    }

    @Test
    fun localhostOnlyProviderRemainsDisconnectedAndAvailable() {
        val local = LocalhostOnlyTunnelProvider()
        assertTrue(local.isAvailable())
        local.start(TunnelLaunchConfig(localPort = 8765))
        assertEquals(TunnelState.Disconnected, local.state.value)
        local.stop()
        assertEquals(TunnelState.Disconnected, local.state.value)
    }
}
