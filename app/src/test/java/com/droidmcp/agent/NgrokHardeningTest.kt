package com.droidmcp.agent

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.tunnel.ManagedProcess
import com.droidmcp.agent.tunnel.NgrokDynamicUrlPoller
import com.droidmcp.agent.tunnel.NgrokErrorKind
import com.droidmcp.agent.tunnel.NgrokOrphanSweeper
import com.droidmcp.agent.tunnel.NgrokProcessLauncher
import com.droidmcp.agent.tunnel.NgrokTunnelManager
import com.droidmcp.agent.tunnel.TunnelLaunchConfig
import com.droidmcp.agent.tunnel.TunnelLogBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NgrokHardeningTest {

    private fun createFakeBinary(context: Context): File =
        File(context.cacheDir, "fake_libngrok_${UUID.randomUUID()}.so").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }

    @Test
    fun gracefulShutdownSendsSigtermBeforeEscalatingToSigkill() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = { _, _ -> error("unused") },
            urlPoller = { null },
            gracefulShutdownTimeoutMs = 80L
        )
        try {
            // Case 1: cooperative process exits on SIGTERM -> SIGKILL must NOT be called
            val cleanEvents = Collections.synchronizedList(mutableListOf<String>())
            val cleanProc = object : ManagedProcess {
                private val alive = AtomicBoolean(true)
                override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int = 0
                override fun waitFor(timeoutMs: Long): Boolean {
                    cleanEvents.add("WAIT:$timeoutMs")
                    return !alive.get()
                }
                override fun destroy() {
                    cleanEvents.add("SIGTERM")
                    alive.set(false)
                }
                override fun destroyForcibly() {
                    cleanEvents.add("SIGKILL")
                    alive.set(false)
                }
            }
            manager.terminateProcessGracefully(cleanProc)
            assertEquals(listOf("SIGTERM", "WAIT:80"), cleanEvents)

            // Case 2: stubborn process ignores SIGTERM -> waits timeout, then escalates to SIGKILL
            val stubbornEvents = Collections.synchronizedList(mutableListOf<String>())
            val stubbornProc = object : ManagedProcess {
                private val alive = AtomicBoolean(true)
                override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int = 137
                override fun waitFor(timeoutMs: Long): Boolean {
                    stubbornEvents.add("WAIT:$timeoutMs")
                    return !alive.get()
                }
                override fun destroy() {
                    stubbornEvents.add("SIGTERM")
                    // stays alive
                }
                override fun destroyForcibly() {
                    stubbornEvents.add("SIGKILL")
                    alive.set(false)
                }
            }
            manager.terminateProcessGracefully(stubbornProc)
            assertEquals(
                listOf("SIGTERM", "WAIT:80", "SIGKILL", "WAIT:${NgrokTunnelManager.FORCE_KILL_WAIT_MS}"),
                stubbornEvents
            )
        } finally {
            fakeBinary.delete()
        }
    }

    @Test
    fun rapidRestartsAreSerializedWithZeroOverlappingProcesses() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val liveCount = AtomicInteger(0)
        val maxConcurrentLive = AtomicInteger(0)
        val sweepCalls = AtomicInteger(0)
        val launchCount = AtomicInteger(0)

        val launcher = NgrokProcessLauncher { _, _ ->
            val currentLive = liveCount.incrementAndGet()
            maxConcurrentLive.accumulateAndGet(currentLive, ::maxOf)
            val attempt = launchCount.incrementAndGet()
            val latch = CountDownLatch(1)
            val alive = AtomicBoolean(true)
            val payload = """{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://serial-$attempt.ngrok-free.app"}""" + "\n"
            object : ManagedProcess {
                override val inputStream: InputStream = ByteArrayInputStream(payload.toByteArray())
                override val isAlive: Boolean get() = alive.get()
                override val pid: Long = 50_000L + attempt
                override fun waitFor(): Int {
                    latch.await(5, TimeUnit.SECONDS)
                    alive.set(false)
                    liveCount.decrementAndGet()
                    return 0
                }
                override fun waitFor(timeoutMs: Long): Boolean {
                    val done = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
                    return done && !alive.get()
                }
                override fun destroy() {
                    // Simulate brief deregistration delay before exiting cleanly on SIGTERM
                    Thread {
                        Thread.sleep(25L)
                        alive.set(false)
                        latch.countDown()
                    }.start()
                }
                override fun destroyForcibly() {
                    alive.set(false)
                    latch.countDown()
                }
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { null },
            orphanSweeper = NgrokOrphanSweeper { _, _ -> sweepCalls.incrementAndGet() },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 120L,
            pollInitialDelayMs = 200L,
            pollIntervalMs = 200L,
            gracefulShutdownTimeoutMs = 500L,
            jitterFactor = 0.0
        )

        try {
            // Fire 5 rapid restarts back-to-back
            repeat(5) { idx ->
                manager.start(
                    TunnelLaunchConfig(
                        localPort = 8765 + idx,
                        authToken = "tok_serial_test"
                    )
                )
                delay(15L)
            }

            val finalOnline = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertTrue(finalOnline.publicUrl.startsWith("https://serial-"))
            assertEquals("Two libngrok.so processes must NEVER overlap", 1, maxConcurrentLive.get())
            assertTrue("Orphan sweeper should run prior to launch", sweepCalls.get() >= 1)

            manager.stopAndAwait()
            assertEquals(TunnelState.Disconnected, manager.state.value)
            assertEquals("No live processes should remain after stopAndAwait", 0, liveCount.get())
            assertNull("PID file should be cleaned up after stop", NgrokTunnelManager.readPidFile(context.cacheDir))
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun jsonLogExtractsStartedTunnelUrlAndDynamicWebAddrWithoutPort4040() = runBlocking {
        // Pure parser checks
        assertEquals(
            "https://alpha-42.ngrok-free.app",
            NgrokTunnelManager.parseStartedTunnelUrl(
                """{"t":"2026-12-11T00:00:00Z","lvl":"info","msg":"started tunnel","obj":"tunnels","name":"command_line","addr":"http://localhost:8765","url":"https://alpha-42.ngrok-free.app/"}"""
            )
        )
        assertNull(
            NgrokTunnelManager.parseStartedTunnelUrl("""{"lvl":"info","msg":"client session established"}""")
        )
        assertEquals(
            "http://127.0.0.1:4041/api/tunnels",
            NgrokTunnelManager.parseWebServiceApiUrl(
                """{"lvl":"info","msg":"starting web service","obj":"web","addr":"127.0.0.1:4041"}"""
            )
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val polledApiUrls = Collections.synchronizedList(mutableListOf<String>())
        val exitLatch = CountDownLatch(1)

        val launcher = NgrokProcessLauncher { _, _ ->
            val pipeOut = PipedOutputStream()
            val pipeIn = PipedInputStream(pipeOut)
            val alive = AtomicBoolean(true)
            Thread {
                pipeOut.write(
                    ("""{"lvl":"info","msg":"starting web service","obj":"web","addr":"127.0.0.1:4041"}""" + "\n").toByteArray()
                )
                pipeOut.write(
                    ("""{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://direct-json.ngrok-free.app"}""" + "\n").toByteArray()
                )
                pipeOut.flush()
            }.start()
            object : ManagedProcess {
                override val inputStream: InputStream = pipeIn
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int {
                    exitLatch.await(5, TimeUnit.SECONDS)
                    alive.set(false)
                    runCatching { pipeOut.close() }
                    return 0
                }
                override fun destroy() {
                    alive.set(false)
                    runCatching { pipeOut.close() }
                    exitLatch.countDown()
                }
            }
        }

        val dynamicPoller = NgrokDynamicUrlPoller { apiUrl ->
            polledApiUrls.add(apiUrl)
            if (apiUrl == "http://127.0.0.1:4041/api/tunnels") {
                "https://direct-json.ngrok-free.app" to 9L
            } else {
                null
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { null },
            dynamicUrlPoller = dynamicPoller,
            ioDispatcher = Dispatchers.IO,
            pollInitialDelayMs = 30L,
            pollIntervalMs = 40L
        )

        try {
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = "tok_json_log_test"))
            val online = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://direct-json.ngrok-free.app", online.publicUrl)

            // Confirm poller switched to detected :4041 web_addr
            withTimeout(3_000L) {
                while (!polledApiUrls.contains("http://127.0.0.1:4041/api/tunnels")) {
                    delay(20L)
                }
            }
            assertTrue(polledApiUrls.contains("http://127.0.0.1:4041/api/tunnels"))
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun domainSanitizationAndPoolingFlagAreBuiltCleanly() {
        assertEquals(
            "my-phone.ngrok-free.app",
            NgrokTunnelManager.sanitizeCustomDomain("  https://my-phone.ngrok-free.app/mcp?token=1#frag  ")
        )
        assertEquals(
            "agent.ngrok.io",
            NgrokTunnelManager.sanitizeCustomDomain("HTTP://agent.ngrok.io///")
        )
        assertEquals(
            "",
            NgrokTunnelManager.sanitizeCustomDomain("   ")
        )

        val argsWithPooling = NgrokTunnelManager.buildCommandArgs(
            binaryPath = "/lib/libngrok.so",
            port = 8765,
            customDomain = " https://my-phone.ngrok-free.app/mcp ",
            poolingEnabled = true
        )
        assertTrue(argsWithPooling.contains("--domain"))
        assertTrue(argsWithPooling.contains("my-phone.ngrok-free.app"))
        assertTrue(argsWithPooling.contains("--pooling-enabled"))
        assertFalse(argsWithPooling.any { it.contains("https://") || it.contains("/mcp") })
    }

    @Test
    fun errNgrok18019AutomaticallyDisablesPoolingAndRetriesCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val capturedArgs = Collections.synchronizedList(mutableListOf<List<String>>())
        val attemptCounter = AtomicInteger(0)
        val secondExitLatch = CountDownLatch(1)

        val launcher = NgrokProcessLauncher { args, _ ->
            capturedArgs.add(args)
            val attempt = attemptCounter.incrementAndGet()
            if (attempt == 1) {
                val errLine = """{"lvl":"eror","msg":"failed to start tunnel","err":"ERR_NGROK_18019 Your account is not allowed to use endpoint pooling."}""" + "\n"
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(errLine.toByteArray())
                    override val isAlive: Boolean = false
                    override fun waitFor(): Int = 1
                    override fun destroy() = Unit
                }
            } else {
                val okLine = """{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://no-pool-fallback.ngrok-free.app"}""" + "\n"
                val alive = AtomicBoolean(true)
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(okLine.toByteArray())
                    override val isAlive: Boolean get() = alive.get()
                    override fun waitFor(): Int {
                        secondExitLatch.await(5, TimeUnit.SECONDS)
                        alive.set(false)
                        return 0
                    }
                    override fun destroy() {
                        alive.set(false)
                        secondExitLatch.countDown()
                    }
                }
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { null },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 2_000L,
            maxBackoffMs = 4_000L,
            jitterFactor = 0.0
        )

        try {
            manager.start(
                TunnelLaunchConfig(
                    localPort = 8765,
                    authToken = "tok_pooling_fallback",
                    customDomain = "my-phone.ngrok-free.app",
                    poolingEnabled = true
                )
            )
            val online = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://no-pool-fallback.ngrok-free.app", online.publicUrl)
            assertEquals(2, capturedArgs.size)
            assertTrue("Attempt 1 should pass --pooling-enabled", capturedArgs[0].contains("--pooling-enabled"))
            assertFalse("Attempt 2 must disable --pooling-enabled after ERR_NGROK_18019", capturedArgs[1].contains("--pooling-enabled"))
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun errNgrok6030And334WaitCooldownSurfaceActionableMessageAndRecover() = runBlocking {
        // Error classification verification
        assertEquals(
            NgrokErrorKind.ENDPOINT_CONFLICT,
            NgrokTunnelManager.classifyNgrokError("ERR_NGROK_6030 The url 'https://x.ngrok-free.app' has multiple endpoints, but they do not all have pooling enabled").kind
        )
        assertEquals(
            NgrokErrorKind.ENDPOINT_CONFLICT,
            NgrokTunnelManager.classifyNgrokError("ERR_NGROK_334 The endpoint 'https://x.ngrok-free.app' is already online").kind
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val attemptCounter = AtomicInteger(0)
        val launchTimestamps = Collections.synchronizedList(mutableListOf<Long>())
        val secondExitLatch = CountDownLatch(1)

        val launcher = NgrokProcessLauncher { _, _ ->
            launchTimestamps.add(System.currentTimeMillis())
            val attempt = attemptCounter.incrementAndGet()
            if (attempt == 1) {
                val errLine = """{"lvl":"eror","msg":"failed to start tunnel","err":"ERR_NGROK_6030 The url 'https://droid.ngrok-free.app' has multiple endpoints, but they do not all have pooling enabled."}""" + "\n"
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(errLine.toByteArray())
                    override val isAlive: Boolean = false
                    override fun waitFor(): Int = 1
                    override fun destroy() = Unit
                }
            } else {
                val okLine = """{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://droid.ngrok-free.app"}""" + "\n"
                val alive = AtomicBoolean(true)
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(okLine.toByteArray())
                    override val isAlive: Boolean get() = alive.get()
                    override fun waitFor(): Int {
                        secondExitLatch.await(5, TimeUnit.SECONDS)
                        alive.set(false)
                        return 0
                    }
                    override fun destroy() {
                        alive.set(false)
                        secondExitLatch.countDown()
                    }
                }
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { null },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 40L,
            maxBackoffMs = 400L,
            conflictCooldownMs = 220L,
            maxConflictRetries = 3,
            jitterFactor = 0.0
        )

        try {
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = "tok_conflict_test"))
            val conflictErr = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(conflictErr.reason.contains("ERR_NGROK_6030"))
            assertTrue(conflictErr.reason.contains("dashboard.ngrok.com/endpoints"))

            val recovered = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://droid.ngrok-free.app", recovered.publicUrl)
            assertEquals(2, launchTimestamps.size)
            val cooldownElapsed = launchTimestamps[1] - launchTimestamps[0]
            assertTrue("Expected cooldown wait >= 180ms, got ${cooldownElapsed}ms", cooldownElapsed >= 180L)
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun permanentConfigErrorsStopInfiniteRetryLoopImmediately() = runBlocking {
        assertEquals(NgrokErrorKind.PERMANENT_CONFIG, NgrokTunnelManager.classifyNgrokError("ERR_NGROK_105 invalid token").kind)
        assertEquals(NgrokErrorKind.PERMANENT_CONFIG, NgrokTunnelManager.classifyNgrokError("ERR_NGROK_108 account is limited to 1 simultaneous ngrok agent").kind)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val launches = AtomicInteger(0)

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = { _, _ ->
                launches.incrementAndGet()
                val errLine = """{"lvl":"eror","msg":"session closed","err":"ERR_NGROK_108 Your account is limited to 1 simultaneous ngrok agent sessions."}""" + "\n"
                object : ManagedProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(errLine.toByteArray())
                    override val isAlive: Boolean = false
                    override fun waitFor(): Int = 1
                    override fun destroy() = Unit
                }
            },
            urlPoller = { null },
            ioDispatcher = Dispatchers.IO,
            initialBackoffMs = 30L,
            maxBackoffMs = 60L,
            jitterFactor = 0.0
        )

        try {
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = "tok_perm_err"))
            val err = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(err.reason.contains("ERR_NGROK_108"))
            assertTrue(err.reason.contains("dashboard.ngrok.com/agents"))

            // Wait well past backoff window and verify it did NOT loop infinitely
            delay(250L)
            assertEquals("Permanent error must stop retrying after attempt 1", 1, launches.get())
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun networkTransitionWhileOnlineRefreshesDnsAndRecyclesSessionCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val activeDns = AtomicReference(listOf("192.168.1.1"))
        val attemptCounter = AtomicInteger(0)
        val latches = listOf(CountDownLatch(1), CountDownLatch(1))

        val launcher = NgrokProcessLauncher { _, _ ->
            val attempt = attemptCounter.incrementAndGet()
            val latch = latches.getOrElse(attempt - 1) { CountDownLatch(1) }
            val alive = AtomicBoolean(true)
            val okLine = """{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://net-$attempt.ngrok-free.app"}""" + "\n"
            object : ManagedProcess {
                override val inputStream: InputStream = ByteArrayInputStream(okLine.toByteArray())
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int {
                    latch.await(5, TimeUnit.SECONDS)
                    alive.set(false)
                    return 0
                }
                override fun destroy() {
                    alive.set(false)
                    latch.countDown()
                }
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { "https://net-1.ngrok-free.app" to 12L },
            dnsServersProvider = { activeDns.get() },
            logBuffer = TunnelLogBuffer(),
            ioDispatcher = Dispatchers.IO,
            pollInitialDelayMs = 200L,
            pollIntervalMs = 200L,
            gracefulShutdownTimeoutMs = 300L
        )

        try {
            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = "tok_net_switch"))
            val online1 = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Online && it.publicUrl.contains("net-1") } as TunnelState.Online
            }
            assertEquals("https://net-1.ngrok-free.app", online1.publicUrl)

            // Simulate Wi-Fi -> Cellular switch (DNS changes while state is still Online)
            activeDns.set(listOf("10.0.0.53"))
            manager.onNetworkChanged(networkLost = false)

            val online2 = withTimeout(5_000L) {
                manager.state.first { it is TunnelState.Online && it.publicUrl.contains("net-2") } as TunnelState.Online
            }
            assertEquals("https://net-2.ngrok-free.app", online2.publicUrl)

            val yaml = File(File(context.cacheDir, "ngrok"), NgrokTunnelManager.ANDROID_CONFIG_FILENAME).readText()
            assertTrue("ngrok_android.yml should be refreshed with cellular DNS", yaml.contains("\"10.0.0.53\""))
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }

    @Test
    fun androidConfigDisablesCrlVerifyAndUpdateCheckWithTunedTimeouts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cfgFile = NgrokTunnelManager.writeAndroidDnsConfigFile(
            cacheDir = context.cacheDir,
            dnsIps = listOf("1.1.1.1", "8.8.8.8")
        )
        val yaml = cfgFile.readText()
        assertTrue("Config must disable CRL check to prevent Android DNS failures", yaml.contains("crl_noverify: true"))
        assertTrue("Config must disable background update_check", yaml.contains("update_check: false"))
        assertTrue("Config must include connect_timeout", yaml.contains("connect_timeout: 15s"))
        assertTrue("Config must include heartbeat_interval", yaml.contains("heartbeat_interval: 15s"))
        assertTrue("Config must include heartbeat_tolerance", yaml.contains("heartbeat_tolerance: 20s"))
        assertFalse("Config must never contain authtoken", yaml.contains("authtoken"))
    }

    @Test
    fun liveSessionReconnectErrorSurfacesImmediatelyAndRecoversOnStartedTunnel() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeBinary = createFakeBinary(context)
        val logBuffer = TunnelLogBuffer()
        val exitLatch = CountDownLatch(1)

        val launcher = NgrokProcessLauncher { _, _ ->
            val pipeOut = PipedOutputStream()
            val pipeIn = PipedInputStream(pipeOut)
            val alive = AtomicBoolean(true)
            Thread {
                // Routine /api/tunnels info lines that MUST be filtered out of TunnelLogBuffer
                pipeOut.write(
                    ("""{"lvl":"info","msg":"start","obj":"web","pg":"/api/tunnels"}""" + "\n").toByteArray()
                )
                pipeOut.write(
                    ("""{"lvl":"info","msg":"end","obj":"web","pg":"/api/tunnels"}""" + "\n").toByteArray()
                )
                // Live CRL / session reconnect error while process stays alive
                pipeOut.write(
                    ("""{"lvl":"eror","msg":"failed to reconnect session","obj":"tunnels.session","err":"failed to send authentication request: failed to fetch CRL"}""" + "\n").toByteArray()
                )
                pipeOut.flush()
                Thread.sleep(160L)
                // Later succeeds and establishes tunnel
                pipeOut.write(
                    ("""{"lvl":"info","msg":"started tunnel","obj":"tunnels","url":"https://crl-fixed.ngrok-free.app"}""" + "\n").toByteArray()
                )
                pipeOut.flush()
            }.start()
            object : ManagedProcess {
                override val inputStream: InputStream = pipeIn
                override val isAlive: Boolean get() = alive.get()
                override fun waitFor(): Int {
                    exitLatch.await(5, TimeUnit.SECONDS)
                    alive.set(false)
                    runCatching { pipeOut.close() }
                    return 0
                }
                override fun destroy() {
                    alive.set(false)
                    runCatching { pipeOut.close() }
                    exitLatch.countDown()
                }
            }
        }

        val manager = NgrokTunnelManager(
            binaryFileProvider = { fakeBinary },
            cacheDirProvider = { context.cacheDir },
            processLauncher = launcher,
            urlPoller = { null },
            logBuffer = logBuffer,
            ioDispatcher = Dispatchers.IO,
            pollInitialDelayMs = 300L,
            pollIntervalMs = 300L
        )

        try {
            // Pure helper check for local API log spam filter
            assertTrue(
                NgrokTunnelManager.isRoutineLocalApiLogLine(
                    """{"lvl":"info","msg":"start","obj":"web","pg":"/api/tunnels"}"""
                )
            )
            assertTrue(
                NgrokTunnelManager.isRoutineLocalApiLogLine(
                    """{"lvl":"info","msg":"end","obj":"web","pg":"/api/status"}"""
                )
            )
            assertFalse(
                NgrokTunnelManager.isRoutineLocalApiLogLine(
                    """{"lvl":"eror","msg":"failed to reconnect session","obj":"tunnels.session","err":"timeout"}"""
                )
            )

            manager.start(TunnelLaunchConfig(localPort = 8765, authToken = "tok_live_err_test"))

            val surfacedErr = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Error } as TunnelState.Error
            }
            assertTrue(
                "Live session reconnect error should surface immediately",
                surfacedErr.reason.contains("failed to fetch CRL", ignoreCase = true)
            )

            val recovered = withTimeout(4_000L) {
                manager.state.first { it is TunnelState.Online } as TunnelState.Online
            }
            assertEquals("https://crl-fixed.ngrok-free.app", recovered.publicUrl)

            val capturedLogs = logBuffer.lines.value
            assertFalse(
                "Routine /api/tunnels polling lines must be filtered from TunnelLogBuffer",
                capturedLogs.any { it.contains("\"/api/tunnels\"") }
            )
        } finally {
            manager.stopAndAwait()
            fakeBinary.delete()
        }
    }
}
