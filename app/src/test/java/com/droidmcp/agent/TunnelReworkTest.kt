package com.droidmcp.agent

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.tunnel.AndroidJcaSshCapabilities
import com.droidmcp.agent.tunnel.CloudflareEdgeResolver
import com.droidmcp.agent.tunnel.CloudflareTunnelProvider
import com.droidmcp.agent.tunnel.LocalhostOnlyTunnelProvider
import com.droidmcp.agent.tunnel.ManagedProcess
import com.droidmcp.agent.tunnel.NgrokProcessLauncher
import com.droidmcp.agent.tunnel.NgrokTunnelManager
import com.droidmcp.agent.tunnel.NgrokUrlPoller
import com.droidmcp.agent.tunnel.QuickTunnelCredentials
import com.droidmcp.agent.tunnel.QuickTunnelProvisioner
import com.droidmcp.agent.tunnel.SshTunnelProvider
import com.droidmcp.agent.tunnel.SshTunnelSessionHandle
import com.droidmcp.agent.tunnel.TunnelLaunchConfig
import com.droidmcp.agent.tunnel.TunnelLogBuffer
import com.droidmcp.agent.tunnel.TunnelManager
import kotlinx.coroutines.delay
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

    @Test
    fun jschSshTransportOpensAndConnectsChannelBeforePortForwardingWithKeepAliveStdin() {
        val events = mutableListOf<String>()
        val attemptedPorts = mutableListOf<Int>()
        val keepAliveAttached = AtomicBoolean(false)

        val transport = com.droidmcp.agent.tunnel.JschSshTransport(
            connectTimeoutMs = 5_000,
            serverAliveIntervalMs = 10_000,
            identityStore = null,
            sessionConnector = { _, port, _ ->
                attemptedPorts.add(port)
                events.add("session.connect:$port")
                object : com.droidmcp.agent.tunnel.SshSessionAdapter {
                    override val isConnected: Boolean = true
                    override fun openChannel(type: String): com.droidmcp.agent.tunnel.SshChannelAdapter {
                        events.add("channel.open:$type")
                        return object : com.droidmcp.agent.tunnel.SshChannelAdapter {
                            override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                            override val extInputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                            override val isConnected: Boolean = true
                            override val isClosed: Boolean = false
                            override fun setCommand(command: String) {
                                events.add("channel.cmd:$command")
                            }
                            override fun setPty(enable: Boolean) {
                                events.add("channel.pty:$enable")
                            }
                            override fun setKeepAliveInputStream(inputStream: InputStream) {
                                keepAliveAttached.set(true)
                                events.add("channel.keepAliveStdin")
                            }
                            override fun connect(timeoutMs: Int) {
                                events.add("channel.connect")
                            }
                            override fun disconnect() {
                                events.add("channel.disconnect")
                            }
                        }
                    }

                    override fun setPortForwardingR(bindAddress: String, rport: Int, host: String, lport: Int) {
                        events.add("session.forwardR:$rport->$lport")
                    }

                    override fun setPortForwardingR(rport: Int, host: String, lport: Int) {
                        events.add("session.forwardR:$rport->$lport")
                    }

                    override fun disconnect() {
                        events.add("session.disconnect")
                    }
                }
            }
        )

        // SERVEO_SPEC defaults to port 443 with port 22 fallback
        assertEquals(443, SshTunnelProvider.SERVEO_SPEC.port)
        assertEquals(listOf(443, 22), SshTunnelProvider.SERVEO_SPEC.candidatePorts())

        val handle = transport.openSession(SshTunnelProvider.SERVEO_SPEC, 8765)
        try {
            assertEquals(listOf(443), attemptedPorts)
            assertTrue("ChannelShell must attach non-closing keep-alive stdin", keepAliveAttached.get())
            val channelConnectIdx = events.indexOf("channel.connect")
            val forwardIdx = events.indexOf("session.forwardR:80->8765")
            assertTrue("channel.connect must occur BEFORE setPortForwardingR", channelConnectIdx in 0 until forwardIdx)
        } finally {
            handle.close()
        }
    }

    @Test
    fun jschSshTransportFallsBackToPort22AndExecToShellAndPty() {
        val attemptedPorts = mutableListOf<Int>()
        val channelAttempts = mutableListOf<String>()

        val transport = com.droidmcp.agent.tunnel.JschSshTransport(
            connectTimeoutMs = 5_000,
            serverAliveIntervalMs = 10_000,
            identityStore = null,
            sessionConnector = { _, port, _ ->
                attemptedPorts.add(port)
                if (port == 443) {
                    throw java.io.IOException("Simulated carrier block on 443")
                }
                object : com.droidmcp.agent.tunnel.SshSessionAdapter {
                    override val isConnected: Boolean = true
                    override fun openChannel(type: String): com.droidmcp.agent.tunnel.SshChannelAdapter {
                        var ptyFlag = false
                        return object : com.droidmcp.agent.tunnel.SshChannelAdapter {
                            override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                            override val extInputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                            override val isConnected: Boolean = true
                            override val isClosed: Boolean = false
                            override fun setCommand(command: String) = Unit
                            override fun setPty(enable: Boolean) {
                                ptyFlag = enable
                            }
                            override fun setKeepAliveInputStream(inputStream: InputStream) = Unit
                            override fun connect(timeoutMs: Int) {
                                channelAttempts.add("$type:pty=$ptyFlag")
                                if (type == "exec" || !ptyFlag) {
                                    throw IllegalStateException("Reject $type pty=$ptyFlag")
                                }
                            }
                            override fun disconnect() = Unit
                        }
                    }

                    override fun setPortForwardingR(bindAddress: String, rport: Int, host: String, lport: Int) = Unit
                    override fun setPortForwardingR(rport: Int, host: String, lport: Int) = Unit
                    override fun disconnect() = Unit
                }
            }
        )

        val fallbackSpec = SshTunnelProvider.LOCALHOST_RUN_SPEC.copy(
            port = 443,
            fallbackPorts = listOf(22)
        )
        val handle = transport.openSession(fallbackSpec, 8765)
        try {
            assertEquals(listOf(443, 22), attemptedPorts)
            assertEquals(
                listOf("exec:pty=false", "exec:pty=true", "shell:pty=false", "shell:pty=true"),
                channelAttempts
            )
        } finally {
            handle.close()
        }
    }

    @Test
    fun sshTunnelProviderCapturesStderrUrlsAndSurfacesStderrErrors() = runBlocking {
        val attempts = AtomicInteger(0)
        var stderrWriter: PipedOutputStream? = null

        val provider = SshTunnelProvider(
            spec = SshTunnelProvider.PINGGY_SPEC,
            okHttpClient = OkHttpClient(),
            transport = { _, _ ->
                val n = attempts.incrementAndGet()
                if (n == 1) {
                    // Attempt 1: stderr emits rate-limit error and closes without URL -> surfaced in TunnelState.Error
                    object : SshTunnelSessionHandle {
                        override val stdout: InputStream = ByteArrayInputStream(ByteArray(0))
                        override val stderr: InputStream = ByteArrayInputStream(
                            "Rate limit exceeded for anonymous session\n".toByteArray()
                        )
                        override fun isConnected(): Boolean = false
                        override fun close() = Unit
                    }
                } else {
                    // Attempt 2: URL arrives on stderr -> transitions cleanly to Online
                    val stdoutPipeIn = PipedInputStream()
                    val stdoutPipeOut = PipedOutputStream(stdoutPipeIn)
                    val errPipeIn = PipedInputStream()
                    val errPipeOut = PipedOutputStream(errPipeIn)
                    stderrWriter = errPipeOut
                    errPipeOut.write("https://rnxyz-1-2.a.free.pinggy.link\n".toByteArray())
                    errPipeOut.flush()
                    object : SshTunnelSessionHandle {
                        override val stdout: InputStream = stdoutPipeIn
                        override val stderr: InputStream = errPipeIn
                        override fun isConnected(): Boolean = true
                        override fun close() {
                            runCatching { stdoutPipeOut.close() }
                            runCatching { stdoutPipeIn.close() }
                            runCatching { errPipeOut.close() }
                            runCatching { errPipeIn.close() }
                        }
                    }
                }
            },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 160L,
            latencyProbeIntervalMs = 60_000L
        )

        try {
            provider.start(TunnelLaunchConfig(localPort = 8765))
            val error = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(
                "Expected stderr diagnostic in error state, got: ${error.reason}",
                error.reason.contains("Rate limit exceeded")
            )

            val online = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://rnxyz-1-2.a.free.pinggy.link", online.publicUrl)
        } finally {
            runCatching { stderrWriter?.close() }
            provider.stop()
        }
    }

    @Test
    fun sshIdentityStoreGeneratesAndPersistsAppScopedKeypair() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val keyDir = File(context.cacheDir, "ssh_key_test_${UUID.randomUUID()}")
        try {
            val store = com.droidmcp.agent.tunnel.SshIdentityStore { keyDir }
            val key1 = store.getOrCreateKeyPair()
            assertTrue("Expected SSH keypair to be generated", key1 != null)
            assertEquals("ssh-ed25519", key1!!.algorithm)
            assertTrue(key1.privateKeyBytes.isNotEmpty())
            assertTrue(key1.publicKeyBytes.isNotEmpty())

            // Verify JSch parses and loads the persisted OpenSSH Ed25519 private key cleanly
            val verifyJsch = com.jcraft.jsch.JSch()
            verifyJsch.addIdentity(key1.name, key1.privateKeyBytes, key1.publicKeyBytes, null)
            assertEquals(1, verifyJsch.identityNames.size)

            // Reloading returns the exact same persisted keypair
            val key2 = store.getOrCreateKeyPair()
            assertTrue(key2 != null)
            assertEquals("ssh-ed25519", key2!!.algorithm)
            assertTrue(key1.privateKeyBytes.contentEquals(key2.privateKeyBytes))
            assertTrue(key1.publicKeyBytes.contentEquals(key2.publicKeyBytes))
        } finally {
            keyDir.deleteRecursively()
        }
    }

    @Test
    fun pinggySpecAndParserSupportPort443AndPinggyUrls() {
        assertEquals("a.pinggy.io", SshTunnelProvider.PINGGY_SPEC.host)
        assertEquals(443, SshTunnelProvider.PINGGY_SPEC.port)
        assertEquals(
            "https://abcde-12-34.a.free.pinggy.link",
            SshTunnelProvider.parseTunnelUrlFromLine("https://abcde-12-34.a.free.pinggy.link")
        )
        assertEquals(
            "https://droid.a.pinggy.io",
            SshTunnelProvider.parseTunnelUrlFromLine("Tunnel active: https://droid.a.pinggy.io/")
        )
        assertNull(SshTunnelProvider.parseTunnelUrlFromLine("Manage at https://dashboard.pinggy.io"))
    }

    @Test
    fun cloudflareQuickAndNamedTunnelArgsEnvAndStateMachineWorkSecurely() = runBlocking {
        val secretCfToken = "eyJhIjoiY2xvdWRmbGFyZV9zZWNyZXRfdG9rZW5fMTIzNDU2In0="

        // 1. Android Quick Tunnel provisioned files & separate --edge flags (never comma-separated)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val quickCreds = CloudflareTunnelProvider.parseQuickTunnelResponse(
            """{"success":true,"result":{"id":"11111111-2222-3333-4444-555555555555","hostname":"fast-droid-99.trycloudflare.com","account_tag":"acct123","secret":"super_quick_secret_abcdef"}}"""
        )
        assertEquals("fast-droid-99.trycloudflare.com", quickCreds.hostname)
        val quickCfgFile = CloudflareTunnelProvider.writeQuickTunnelFiles(
            cacheDir = context.cacheDir,
            creds = quickCreds,
            localPort = 8765
        )
        val yamlText = quickCfgFile.readText()
        assertTrue(yamlText.contains("protocol: http2"))
        assertTrue(yamlText.contains("service: http://127.0.0.1:8765"))

        val quickArgs = CloudflareTunnelProvider.buildCommandArgs(
            binaryPath = "/data/app/lib/arm64/libcloudflared.so",
            port = 8765,
            namedTunnel = false,
            edgeIpv4s = listOf("198.41.192.107", "198.41.200.53"),
            configFilePath = quickCfgFile.absolutePath,
            tunnelId = quickCreds.id
        )
        assertEquals(
            listOf(
                "/data/app/lib/arm64/libcloudflared.so",
                "tunnel",
                "--no-autoupdate",
                "--edge-ip-version", "4",
                "--protocol", "http2",
                "--edge", "198.41.192.107:7844",
                "--edge", "198.41.200.53:7844",
                "--config", quickCfgFile.absolutePath,
                "run",
                quickCreds.id
            ),
            quickArgs
        )
        assertFalse("Edge flags must never be comma-separated", quickArgs.any { it.contains(",") })

        // 2. Named Tunnel argv/env — secret NEVER in argv, strictly in TUNNEL_TOKEN env
        val namedArgs = CloudflareTunnelProvider.buildCommandArgs(
            binaryPath = "/data/app/lib/arm64/libcloudflared.so",
            port = 8765,
            namedTunnel = true,
            edgeIpv4s = listOf("198.41.192.7")
        )
        assertFalse("Argv must never include --token flag", namedArgs.any { it.contains("token", ignoreCase = true) })
        assertFalse("Argv must never leak secret token", namedArgs.any { it.contains(secretCfToken) })
        assertTrue(namedArgs.contains("--edge"))
        assertTrue(namedArgs.contains("198.41.192.7:7844"))
        val namedEnv = CloudflareTunnelProvider.buildEnvironment(
            cacheDirPath = "/data/user/0/com.droidmcp.zfzckr/cache",
            tunnelToken = secretCfToken
        )
        assertEquals(secretCfToken, namedEnv[CloudflareTunnelProvider.ENV_TUNNEL_TOKEN])

        // 3. URL parsing for Quick Tunnel and Named Tunnel
        assertEquals(
            "https://gentle-river-42.trycloudflare.com",
            CloudflareTunnelProvider.parseTunnelUrlFromLine(
                "2026-12-10 INF |  https://gentle-river-42.trycloudflare.com  |"
            )
        )
        assertEquals(
            "https://mcp.example.com",
            CloudflareTunnelProvider.parseTunnelUrlFromLine(
                line = "2026-12-10 INF Registered tunnel connection connIndex=0",
                configuredHostname = "https://mcp.example.com/",
                isNamedTunnel = true
            )
        )

        // 4. Full state machine smoke with Online gating: stays Connecting until Registered tunnel connection
        val fakeBin = File(context.cacheDir, "fake_libcloudflared_${UUID.randomUUID()}.so").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }
        val exitLatch = CountDownLatch(1)
        val pipeIn = PipedInputStream()
        val pipeOut = PipedOutputStream(pipeIn)
        val logBuffer = TunnelLogBuffer()
        val capturedArgs = mutableListOf<List<String>>()
        val provider = CloudflareTunnelProvider(
            binaryFileProvider = { fakeBin },
            cacheDirProvider = { context.cacheDir },
            processLauncher = { args, _ ->
                capturedArgs.add(args)
                val alive = AtomicBoolean(true)
                object : ManagedProcess {
                    override val inputStream: InputStream = pipeIn
                    override val isAlive: Boolean get() = alive.get()
                    override fun waitFor(): Int {
                        exitLatch.await(5, TimeUnit.SECONDS)
                        alive.set(false)
                        return 0
                    }
                    override fun destroy() {
                        alive.set(false)
                        runCatching { pipeOut.close() }
                        runCatching { pipeIn.close() }
                        exitLatch.countDown()
                    }
                }
            },
            okHttpClient = OkHttpClient(),
            quickTunnelProvisioner = QuickTunnelProvisioner { quickCreds },
            edgeResolver = CloudflareEdgeResolver { listOf("198.41.192.107", "198.41.200.53") },
            logBuffer = logBuffer,
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 160L,
            latencyProbeIntervalMs = 60_000L
        )
        try {
            provider.start(TunnelLaunchConfig(localPort = 8765))
            // Wait until process has launched and verify state is still Connecting BEFORE Registered line
            withTimeout(3_000L) {
                while (capturedArgs.isEmpty()) delay(15L)
            }
            pipeOut.write("2026-12-10 INF Starting tunnel tunnelID=${quickCreds.id} secret=${quickCreds.secret}\n".toByteArray())
            pipeOut.flush()
            delay(80L)
            assertEquals(
                "Quick Tunnel must stay Connecting until Registered tunnel connection is logged",
                TunnelState.Connecting,
                provider.state.value
            )
            assertTrue("Passed separate --edge flags", capturedArgs.first().count { it == "--edge" } == 2)

            // Now emit Registered tunnel connection -> Online!
            pipeOut.write("2026-12-10 INF Registered tunnel connection connIndex=0 protocol=http2\n".toByteArray())
            pipeOut.flush()
            val online = withTimeout(5_000L) {
                provider.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://fast-droid-99.trycloudflare.com", online.publicUrl)
            assertFalse(
                "Quick tunnel secret must be redacted from TunnelLogBuffer",
                logBuffer.exportText().contains(quickCreds.secret)
            )
            provider.stop()
            assertEquals(TunnelState.Disconnected, provider.state.value)
        } finally {
            provider.stop()
            fakeBin.delete()
        }
    }

    @Test
    fun secureConfigStorePersistsPinggyAndCloudflareSettings() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsFile = File(context.cacheDir, "test_cf_prefs_${UUID.randomUUID()}.preferences_pb")
        try {
            val job1 = SupervisorJob()
            val ds1 = PreferenceDataStoreFactory.create(scope = CoroutineScope(job1 + Dispatchers.IO)) { prefsFile }
            val store1 = SecureConfigStore(context, ds1)
            store1.updateTunnelProvider(TunnelProviderType.CLOUDFLARE)
            store1.updateCloudflareSettings("cf_secret_token_999", "https://mcp.myhost.dev/")
            val saved = store1.awaitLoadedConfig()
            assertEquals(TunnelProviderType.CLOUDFLARE, saved.tunnelProvider)
            assertEquals("cf_secret_token_999", saved.cloudflareTunnelToken)
            assertEquals("mcp.myhost.dev", saved.cloudflareHostname)
            store1.close()
            job1.cancel()
            job1.join()

            val job2 = SupervisorJob()
            val ds2 = PreferenceDataStoreFactory.create(scope = CoroutineScope(job2 + Dispatchers.IO)) { prefsFile }
            val store2 = SecureConfigStore(context, ds2)
            val reloaded = store2.awaitLoadedConfig()
            assertEquals(TunnelProviderType.CLOUDFLARE, reloaded.tunnelProvider)
            assertEquals("cf_secret_token_999", reloaded.cloudflareTunnelToken)
            assertEquals("mcp.myhost.dev", reloaded.cloudflareHostname)

            store2.updateTunnelProvider(TunnelProviderType.SSH_PINGGY)
            assertEquals(TunnelProviderType.SSH_PINGGY, store2.awaitLoadedConfig().tunnelProvider)
            store2.close()
            job2.cancel()
            job2.join()
        } finally {
            prefsFile.delete()
        }
    }

    @Test
    fun tailscaleCgnatIpDetectionAndPublicTunnelGuardrailWorkCorrectly() = runBlocking {
        // RFC 6598 Tailscale CGNAT range: 100.64.0.0/10
        assertTrue(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("100.64.0.1"))
        assertTrue(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("100.100.42.7"))
        assertTrue(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("100.127.255.254"))
        assertFalse(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("100.63.255.254"))
        assertFalse(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("100.128.0.1"))
        assertFalse(com.droidmcp.agent.ui.DroidMcpViewModel.isTailscaleCgnatIp("192.168.1.42"))

        // TunnelManager blocks starting any public tunnel when MCP Bearer token is missing/weak
        // and guardrail error must NOT be overwritten by async stateForwardJob collecting Disconnected.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val okHttp = OkHttpClient()
        val logBuffer = TunnelLogBuffer()
        val manager = TunnelManager(
            context = context,
            ngrokProvider = NgrokTunnelManager(context, okHttp, logBuffer),
            cloudflareProvider = CloudflareTunnelProvider(context, okHttp, logBuffer),
            localhostOnlyProvider = LocalhostOnlyTunnelProvider(),
            logBuffer = logBuffer,
            okHttpClient = okHttp
        )
        manager.start(
            providerType = TunnelProviderType.SSH_PINGGY,
            port = 8765,
            mcpBearerToken = ""
        )
        val blockedImmediate = manager.state.value as? TunnelState.Error
        assertTrue("Public tunnel must be blocked immediately when Bearer token is blank", blockedImmediate != null)
        assertTrue(blockedImmediate!!.reason.contains("guardrail", ignoreCase = true))

        // Wait for async stateForwardJob on Dispatchers.IO and confirm error stays latched
        delay(120L)
        val blockedAfterDelay = manager.state.value as? TunnelState.Error
        assertTrue("Guardrail Error must not be overwritten by provider Disconnected state", blockedAfterDelay != null)
        assertEquals(blockedImmediate.reason, blockedAfterDelay!!.reason)

        // LOCALHOST_ONLY remains permitted even with empty token parameter
        manager.start(providerType = TunnelProviderType.LOCALHOST_ONLY, port = 8765, mcpBearerToken = "")
        assertEquals(TunnelState.Disconnected, manager.state.value)
        manager.stop()
    }

    @Test
    fun ngrokAndroidDnsConfigAndRealFailureDiagnosticsWork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secretToken = "ngrok_secret_diag_987654"
        val cfgFile = NgrokTunnelManager.writeAndroidDnsConfigFile(
            cacheDir = context.cacheDir,
            dnsIps = listOf("192.168.1.1", "127.0.0.1", "1.1.1.1")
        )
        val yaml = cfgFile.readText()
        assertTrue(yaml.contains("version: \"2\""))
        assertTrue(yaml.contains("dns_resolver_ips:"))
        assertTrue(yaml.contains("\"192.168.1.1\""))
        assertTrue(yaml.contains("\"1.1.1.1\""))
        assertTrue(yaml.contains("\"8.8.8.8\""))
        assertFalse("Loopback DNS must be filtered out", yaml.contains("127.0.0.1"))
        assertFalse("Authtoken must NEVER be written to ngrok_android.yml", yaml.contains("authtoken", ignoreCase = true))

        val argsWithConfig = NgrokTunnelManager.buildCommandArgs(
            binaryPath = "/data/app/lib/arm64/libngrok.so",
            port = 8765,
            configFilePath = cfgFile.absolutePath
        )
        assertTrue(argsWithConfig.contains("--config"))
        assertTrue(argsWithConfig.contains(cfgFile.absolutePath))

        // Verify real failure stderr/JSON line surfaces in TunnelState.Error and TunnelLogBuffer (redacted)
        val fakeBin = File(context.cacheDir, "fake_libngrok_diag_${UUID.randomUUID()}.so").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }
        val logBuffer = TunnelLogBuffer()
        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBin },
            cacheDirProvider = { context.cacheDir },
            processLauncher = { _, _ ->
                val payload = """{"lvl":"eror","msg":"authentication failed","err":"ERR_NGROK_105 invalid token $secretToken"}""" + "\n"
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(payload.toByteArray())
                    override val isAlive: Boolean = false
                    override fun waitFor(): Int = 1
                    override fun destroy() = Unit
                }
            },
            urlPoller = { null },
            dnsServersProvider = { listOf("9.9.9.9") },
            logBuffer = logBuffer,
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 5_000L,
            maxBackoffMs = 10_000L
        )
        try {
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = secretToken))
            val err = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue("Expected ERR_NGROK_105 in error reason, got: ${err.reason}", err.reason.contains("ERR_NGROK_105"))
            assertFalse("Secret must be redacted from TunnelState.Error", err.reason.contains(secretToken))
            assertFalse("Secret must be redacted from TunnelLogBuffer", logBuffer.exportText().contains(secretToken))
            assertTrue("TunnelLogBuffer should capture redacted error", logBuffer.exportText().contains("[REDACTED]"))
        } finally {
            manager.stop()
            fakeBin.delete()
        }
    }

    @Test
    fun sshAndroidArtAlgorithmsAnonymousAuthOrderAndExecToShellFallbackWork() = runBlocking {
        // 1. Anonymous endpoints do NOT send unregistered publickey first; Serveo keeps persistent key
        assertFalse(SshTunnelProvider.PINGGY_SPEC.usePersistentKey)
        assertTrue(SshTunnelProvider.PINGGY_SPEC.preferredAuthentications.startsWith("none"))
        assertFalse(SshTunnelProvider.PINGGY_SPEC.requestPty)
        assertTrue(SshTunnelProvider.PINGGY_SPEC.fallbackPty)

        assertFalse(SshTunnelProvider.LOCALHOST_RUN_SPEC.usePersistentKey)
        assertTrue(SshTunnelProvider.LOCALHOST_RUN_SPEC.preferredAuthentications.startsWith("none"))

        assertTrue(SshTunnelProvider.SERVEO_SPEC.usePersistentKey)
        assertTrue(SshTunnelProvider.SERVEO_SPEC.preferredAuthentications.startsWith("publickey"))

        // 2. Android ART JCA capability probing excludes Ed25519/Curve25519 when unsupported
        val restrictedProfile = AndroidJcaSshCapabilities.negotiatedSessionAlgorithms(
            edDsaSupported = false,
            xdhSupported = false
        )
        assertFalse(restrictedProfile.kex.contains("curve25519"))
        assertTrue(restrictedProfile.kex.contains("ecdh-sha2-nistp256"))
        assertFalse(restrictedProfile.serverHostKey.contains("ssh-ed25519"))
        assertTrue(restrictedProfile.serverHostKey.contains("ecdsa-sha2-nistp256"))
        assertTrue(restrictedProfile.serverHostKey.contains("rsa-sha2-512"))

        val modernProfile = AndroidJcaSshCapabilities.negotiatedSessionAlgorithms(
            edDsaSupported = true,
            xdhSupported = true
        )
        assertTrue(modernProfile.kex.startsWith("curve25519-sha256"))
        assertTrue(modernProfile.serverHostKey.startsWith("ssh-ed25519"))

        // 3. localhost.run automatic exec -> ChannelShell retry fallback when exec EOFs without URL
        val observedExecCommands = mutableListOf<String?>()
        val logBuffer = TunnelLogBuffer()
        var shellOut: PipedOutputStream? = null
        val provider = SshTunnelProvider(
            spec = SshTunnelProvider.LOCALHOST_RUN_SPEC,
            okHttpClient = OkHttpClient(),
            transport = { effectiveSpec, _ ->
                observedExecCommands.add(effectiveSpec.execCommand)
                if (effectiveSpec.execCommand != null) {
                    // Simulate exec channel closing immediately without emitting a URL
                    object : SshTunnelSessionHandle {
                        override val stdout: InputStream = ByteArrayInputStream(ByteArray(0))
                        override fun isConnected(): Boolean = false
                        override fun close() = Unit
                    }
                } else {
                    val pIn = PipedInputStream()
                    val pOut = PipedOutputStream(pIn)
                    shellOut = pOut
                    pOut.write("fallback.lhr.life tunneled with tls termination, https://fallback.lhr.life\n".toByteArray())
                    pOut.flush()
                    object : SshTunnelSessionHandle {
                        override val stdout: InputStream = pIn
                        override fun isConnected(): Boolean = true
                        override fun close() {
                            runCatching { pOut.close() }
                            runCatching { pIn.close() }
                        }
                    }
                }
            },
            logBuffer = logBuffer,
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 5_000L,
            maxBackoffMs = 10_000L,
            latencyProbeIntervalMs = 60_000L
        )
        try {
            provider.start(TunnelLaunchConfig(localPort = 8765))
            val online = withTimeout(4_000L) {
                provider.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://fallback.lhr.life", online.publicUrl)
            assertEquals(listOf("-- --output json", null), observedExecCommands)
        } finally {
            runCatching { shellOut?.close() }
            provider.stop()
        }
    }

    @Test
    fun tunnelLogBufferEnforcesRingCapStripsAnsiAndRedactsSecrets() {
        val buf = TunnelLogBuffer()
        val secret = "top_secret_bearer_token_999"
        for (i in 1..40) {
            buf.append(
                source = "Test",
                rawMessage = "\u001B[31mLine $i token=$secret\u001B[0m",
                secretsToRedact = listOf(secret)
            )
        }
        val lines = buf.lines.value
        assertEquals(TunnelLogBuffer.MAX_ENTRIES, lines.size)
        assertTrue(lines.first().contains("Line 11"))
        assertTrue(lines.last().contains("Line 40"))
        assertFalse(lines.any { it.contains(secret) })
        assertFalse(lines.any { it.contains("\u001B") })
        assertTrue(lines.last().contains("[REDACTED]"))

        buf.clear()
        assertTrue(buf.lines.value.isEmpty())
    }
}
