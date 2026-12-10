package com.droidmcp.agent.tunnel

import android.os.SystemClock
import android.util.Log
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Logger
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyAgreement

/**
 * Negotiated JSch algorithm lists tailored to the active Android ART / JVM JCA security providers.
 */
data class SshAlgorithmProfile(
    val kex: String,
    val serverHostKey: String,
    val pubkeyAcceptedAlgorithms: String,
    val edDsaSupported: Boolean,
    val xdhSupported: Boolean
)

/**
 * Probes runtime JCA capabilities so `mwiede:jsch` never negotiates `ssh-ed25519` or
 * `curve25519-sha256` on Android ART versions that lack Java 15 `EdDSA` / `XDH` providers.
 */
object AndroidJcaSshCapabilities {

    fun isEdDsaSupported(): Boolean {
        val hasFactory = runCatching { KeyFactory.getInstance("EdDSA") }.isSuccess ||
            runCatching { KeyFactory.getInstance("Ed25519") }.isSuccess
        val hasSig = runCatching { Signature.getInstance("Ed25519") }.isSuccess ||
            runCatching { Signature.getInstance("EdDSA") }.isSuccess
        return hasFactory && hasSig
    }

    fun isXdhSupported(): Boolean {
        return runCatching { KeyAgreement.getInstance("XDH") }.isSuccess ||
            runCatching { KeyAgreement.getInstance("X25519") }.isSuccess
    }

    fun negotiatedSessionAlgorithms(
        edDsaSupported: Boolean = isEdDsaSupported(),
        xdhSupported: Boolean = isXdhSupported()
    ): SshAlgorithmProfile {
        val kexList = buildList {
            if (xdhSupported) {
                add("curve25519-sha256")
                add("curve25519-sha256@libssh.org")
            }
            add("ecdh-sha2-nistp256")
            add("ecdh-sha2-nistp384")
            add("ecdh-sha2-nistp521")
            add("diffie-hellman-group-exchange-sha256")
            add("diffie-hellman-group16-sha512")
            add("diffie-hellman-group14-sha256")
        }

        val hostKeyList = buildList {
            if (edDsaSupported) {
                add("ssh-ed25519")
            }
            add("ecdsa-sha2-nistp256")
            add("ecdsa-sha2-nistp384")
            add("ecdsa-sha2-nistp521")
            add("rsa-sha2-512")
            add("rsa-sha2-256")
            add("ssh-rsa")
        }

        val joinedHostKeys = hostKeyList.joinToString(",")
        return SshAlgorithmProfile(
            kex = kexList.joinToString(","),
            serverHostKey = joinedHostKeys,
            pubkeyAcceptedAlgorithms = joinedHostKeys,
            edDsaSupported = edDsaSupported,
            xdhSupported = xdhSupported
        )
    }
}

/**
 * Endpoint definition for a free, zero-binary SSH reverse-tunnel gateway.
 */
data class SshGatewaySpec(
    val providerType: TunnelProviderType,
    val host: String,
    val port: Int = 443,
    val fallbackPorts: List<Int> = emptyList(),
    val username: String,
    val remoteBindHost: String = "",
    val remotePort: Int = 80,
    val execCommand: String? = null,
    val fallbackToShell: Boolean = false,
    val requestPty: Boolean = false,
    val fallbackPty: Boolean = true,
    val usePersistentKey: Boolean = true,
    val preferredAuthentications: String = "publickey,none,keyboard-interactive,password"
) {
    fun candidatePorts(): List<Int> = buildList {
        add(port)
        fallbackPorts.forEach { if (it != port && it !in this) add(it) }
    }
}

/**
 * Materialized app-scoped SSH keypair used to stabilize gateway sessions (e.g. avoiding Serveo
 * anonymous 10-minute cutoffs).
 */
data class SshIdentityKey(
    val name: String,
    val algorithm: String,
    val privateKeyBytes: ByteArray,
    val publicKeyBytes: ByteArray
)

/**
 * Generates and persists an app-scoped SSH keypair inside the app's private directory
 * with owner-only (`0600`) file permissions.
 *
 * Uses OpenSSH `openssh-key-v1` encoding for Ed25519 when JCA `EdDSA` is available,
 * and automatically falls back to JSch `KeyPair.ECDSA` (256-bit) or `KeyPair.RSA` (2048-bit)
 * on Android ART runtimes lacking JCA Ed25519.
 */
class SshIdentityStore(
    private val keyDirectoryProvider: () -> File
) {
    @Synchronized
    fun getOrCreateKeyPair(jsch: JSch = JSch()): SshIdentityKey? {
        return runCatching {
            val dir = keyDirectoryProvider().apply { mkdirs() }
            val privateFile = File(dir, PRIVATE_KEY_FILENAME)
            val publicFile = File(dir, PUBLIC_KEY_FILENAME)

            if (privateFile.exists() && publicFile.exists() && privateFile.length() > 0L) {
                val prv = privateFile.readBytes()
                val pub = publicFile.readBytes()
                val algo = detectAlgorithm(pub)
                // If an Ed25519 key was persisted on another runtime but current ART lacks EdDSA,
                // regenerate an ECDSA-256 key so authentication never throws NoSuchAlgorithmException.
                if (algo != "ssh-ed25519" || AndroidJcaSshCapabilities.isEdDsaSupported()) {
                    return SshIdentityKey(
                        name = IDENTITY_NAME,
                        algorithm = algo,
                        privateKeyBytes = prv,
                        publicKeyBytes = pub
                    )
                }
            }

            val generated = generateBestSerializableKey(jsch)
            privateFile.writeBytes(generated.privateKeyBytes)
            restrictToOwnerOnly(privateFile)
            publicFile.writeBytes(generated.publicKeyBytes)
            generated
        }.onFailure { err ->
            runCatching { Log.w(TAG, "Failed preparing persistent SSH identity: ${err.message}") }
        }.getOrNull()
    }

    private fun generateBestSerializableKey(jsch: JSch): SshIdentityKey {
        // 1. Prefer Ed25519 only when JCA EdDSA is actually available on this Android ART runtime
        if (AndroidJcaSshCapabilities.isEdDsaSupported()) {
            runCatching {
                val candidate = generateOpenSshEd25519Key()
                JSch().addIdentity(candidate.name, candidate.privateKeyBytes, candidate.publicKeyBytes, null)
                return candidate
            }
        }

        // 2. Fallback to JSch ECDSA-256 (universally supported by Conscrypt on Android API 29+)
        runCatching {
            return generateJschKeyPair(jsch, KeyPair.ECDSA, 256, "ecdsa-sha2-nistp256")
        }

        // 3. Final fallback to JSch RSA-2048
        return generateJschKeyPair(jsch, KeyPair.RSA, 2048, "ssh-rsa")
    }

    private fun generateJschKeyPair(
        jsch: JSch,
        keyType: Int,
        keySize: Int,
        algorithm: String
    ): SshIdentityKey {
        val keyPair = KeyPair.genKeyPair(jsch, keyType, keySize)
        val prvOut = ByteArrayOutputStream()
        val pubOut = ByteArrayOutputStream()
        try {
            keyPair.writePrivateKey(prvOut)
            keyPair.writePublicKey(pubOut, KEY_COMMENT)
        } finally {
            keyPair.dispose()
        }
        return SshIdentityKey(
            name = IDENTITY_NAME,
            algorithm = algorithm,
            privateKeyBytes = prvOut.toByteArray(),
            publicKeyBytes = pubOut.toByteArray()
        )
    }

    private fun generateOpenSshEd25519Key(): SshIdentityKey {
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        val jcaPair = kpg.generateKeyPair()
        val pkcs8 = jcaPair.private.encoded
        val spki = jcaPair.public.encoded
        require(pkcs8.size >= 48 && pkcs8[pkcs8.size - 34] == 0x04.toByte() && pkcs8[pkcs8.size - 33] == 0x20.toByte()) {
            "Unexpected Ed25519 PKCS#8 encoding"
        }
        require(spki.size >= 44 && spki[spki.size - 33] == 0x00.toByte()) {
            "Unexpected Ed25519 SPKI encoding"
        }
        val seed32 = pkcs8.copyOfRange(pkcs8.size - 32, pkcs8.size)
        val pub32 = spki.copyOfRange(spki.size - 32, spki.size)

        val pubBlob = ByteArrayOutputStream().apply {
            writeSshString("ssh-ed25519".toByteArray(Charsets.UTF_8))
            writeSshString(pub32)
        }.toByteArray()

        val checkInt = java.security.SecureRandom().nextInt()
        val priv64 = ByteArray(64).apply {
            System.arraycopy(seed32, 0, this, 0, 32)
            System.arraycopy(pub32, 0, this, 32, 32)
        }
        val privSection = ByteArrayOutputStream().apply {
            writeUint32(checkInt)
            writeUint32(checkInt)
            writeSshString("ssh-ed25519".toByteArray(Charsets.UTF_8))
            writeSshString(pub32)
            writeSshString(priv64)
            writeSshString(KEY_COMMENT.toByteArray(Charsets.UTF_8))
            var pad = 1
            while (size() % 8 != 0) {
                write(pad++)
            }
        }.toByteArray()

        val keyBlob = ByteArrayOutputStream().apply {
            write("openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII))
            writeSshString("none".toByteArray(Charsets.US_ASCII))
            writeSshString("none".toByteArray(Charsets.US_ASCII))
            writeSshString(ByteArray(0))
            writeUint32(1)
            writeSshString(pubBlob)
            writeSshString(privSection)
        }.toByteArray()

        val b64Private = java.util.Base64.getEncoder().encodeToString(keyBlob)
        val wrappedPrivate = buildString {
            append("-----BEGIN OPENSSH PRIVATE KEY-----\n")
            var idx = 0
            while (idx < b64Private.length) {
                val end = (idx + 70).coerceAtMost(b64Private.length)
                append(b64Private, idx, end)
                append('\n')
                idx = end
            }
            append("-----END OPENSSH PRIVATE KEY-----\n")
        }
        val pubLine = "ssh-ed25519 ${java.util.Base64.getEncoder().encodeToString(pubBlob)} $KEY_COMMENT\n"

        return SshIdentityKey(
            name = IDENTITY_NAME,
            algorithm = "ssh-ed25519",
            privateKeyBytes = wrappedPrivate.toByteArray(Charsets.US_ASCII),
            publicKeyBytes = pubLine.toByteArray(Charsets.US_ASCII)
        )
    }

    private fun ByteArrayOutputStream.writeUint32(value: Int) {
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writeSshString(bytes: ByteArray) {
        writeUint32(bytes.size)
        write(bytes)
    }

    private fun detectAlgorithm(publicKeyBytes: ByteArray): String {
        val text = String(publicKeyBytes, Charsets.UTF_8).trim()
        return text.substringBefore(' ').ifBlank { "ssh-ed25519" }
    }

    private fun restrictToOwnerOnly(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    companion object {
        private const val TAG = "SshIdentityStore"
        private const val IDENTITY_NAME = "droidmcp_tunnel_identity"
        private const val KEY_COMMENT = "droidmcp@android"
        const val PRIVATE_KEY_FILENAME = "id_ed25519"
        const val PUBLIC_KEY_FILENAME = "id_ed25519.pub"
    }
}

/**
 * Handle to an active SSH reverse-tunnel session, abstracting JSch for clean unit testing.
 */
interface SshTunnelSessionHandle {
    val stdout: InputStream
    val stderr: InputStream
        get() = ByteArrayInputStream(ByteArray(0))
    fun isConnected(): Boolean
    fun close()
}

/**
 * Pluggable transport layer so unit tests can simulate SSH stream lines, disconnects, and errors
 * without opening external network sockets.
 */
fun interface SshTransport {
    fun openSession(spec: SshGatewaySpec, localPort: Int): SshTunnelSessionHandle
}

/**
 * Low-level session/channel operations abstracted for deterministic unit testing of JSch
 * connection sequencing (channel-before-forward, keep-alive stdin, PTY fallback, port fallback).
 */
internal interface SshChannelAdapter {
    val inputStream: InputStream
    val extInputStream: InputStream
    val isConnected: Boolean
    val isClosed: Boolean
    fun setCommand(command: String)
    fun setPty(enable: Boolean)
    fun setKeepAliveInputStream(inputStream: InputStream)
    fun connect(timeoutMs: Int)
    fun disconnect()
}

internal interface SshSessionAdapter {
    val isConnected: Boolean
    fun openChannel(type: String): SshChannelAdapter
    fun setPortForwardingR(bindAddress: String, rport: Int, host: String, lport: Int)
    fun setPortForwardingR(rport: Int, host: String, lport: Int)
    fun disconnect()
}

internal fun interface SshSessionConnector {
    fun connect(spec: SshGatewaySpec, port: Int, identity: SshIdentityKey?): SshSessionAdapter
}

/**
 * Pure-JVM SSH reverse-tunnel transport built on maintained JSch (`com.github.mwiede:jsch`).
 *
 * Hardened Android ART transport invariants:
 * 1. **Channel-before-forward**: Opens & connects `ChannelShell` / `ChannelExec` BEFORE requesting
 *    `setPortForwardingR(...)` so gateways like Serveo & Pinggy emit the URL/banner on an already-open channel.
 * 2. **Captures `stderr` (`extInputStream`) & JSch `Logger`**: Surfaces KEX, host-key, auth-method,
 *    and channel-open diagnostics into [TunnelLogBuffer] and `logcat`.
 * 3. **Keep-alive stdin & PTY resilience**: Attaches a non-closing [PipedInputStream] to `ChannelShell`
 *    so gateways never terminate immediately on stdin EOF, with automatic `setPty(true)` and
 *    `ChannelExec -> ChannelShell` fallbacks.
 * 4. **Android ART JCA algorithm negotiation & per-gateway auth**: Dynamically probes `EdDSA`/`XDH`
 *    so KEX and host-key verification never crash on Conscrypt, and skips `publickey` on anonymous
 *    gateways (`nokey@localhost.run`, `a.pinggy.io`).
 */
class JschSshTransport internal constructor(
    private val connectTimeoutMs: Int = 12_000,
    private val serverAliveIntervalMs: Int = 15_000,
    private val identityStore: SshIdentityStore? = null,
    private val logBuffer: TunnelLogBuffer = TunnelLogBuffer(),
    private val sessionConnector: SshSessionConnector
) : SshTransport {

    constructor(
        connectTimeoutMs: Int = 12_000,
        serverAliveIntervalMs: Int = 15_000,
        identityStore: SshIdentityStore? = null,
        logBuffer: TunnelLogBuffer = TunnelLogBuffer()
    ) : this(
        connectTimeoutMs = connectTimeoutMs,
        serverAliveIntervalMs = serverAliveIntervalMs,
        identityStore = identityStore,
        logBuffer = logBuffer,
        sessionConnector = defaultSessionConnector(connectTimeoutMs, serverAliveIntervalMs, logBuffer)
    )

    override fun openSession(spec: SshGatewaySpec, localPort: Int): SshTunnelSessionHandle {
        val identity = if (spec.usePersistentKey) identityStore?.getOrCreateKeyPair() else null
        val ports = spec.candidatePorts()
        var lastError: Throwable? = null

        for (port in ports) {
            try {
                logBuffer.append(
                    LOG_SOURCE,
                    "Connecting ${spec.username}@${spec.host}:$port (auth=${spec.preferredAuthentications}, key=${identity?.algorithm ?: "none"}, exec=${spec.execCommand ?: "shell"})"
                )
                return openSessionOnPort(spec, port, localPort, identity)
            } catch (t: Throwable) {
                lastError = t
                logBuffer.append(
                    LOG_SOURCE,
                    "${spec.host}:$port connect failed: ${t.javaClass.simpleName}: ${t.message}",
                    isError = true
                )
            }
        }
        throw lastError ?: IllegalStateException("Failed connecting to ${spec.host}")
    }

    private fun openSessionOnPort(
        spec: SshGatewaySpec,
        port: Int,
        localPort: Int,
        identity: SshIdentityKey?
    ): SshTunnelSessionHandle {
        val session = sessionConnector.connect(spec, port, identity)
        var openedChannel: SshChannelAdapter? = null
        var keepAliveOut: PipedOutputStream? = null
        var keepAliveIn: PipedInputStream? = null

        try {
            // STEP 1 (CRITICAL): Open and connect ChannelShell / ChannelExec BEFORE setPortForwardingR
            val channelResult = openAndConnectChannel(session, spec)
            openedChannel = channelResult.channel
            keepAliveIn = channelResult.keepAliveIn
            keepAliveOut = channelResult.keepAliveOut

            // STEP 2: Request remote port forwarding after channel is live so gateway banner/URL streams cleanly
            if (spec.remoteBindHost.isNotBlank()) {
                session.setPortForwardingR(spec.remoteBindHost, spec.remotePort, "127.0.0.1", localPort)
            } else {
                session.setPortForwardingR(spec.remotePort, "127.0.0.1", localPort)
            }
            logBuffer.append(
                LOG_SOURCE,
                "${spec.host}:$port remote forward active (remote:${spec.remotePort} -> 127.0.0.1:$localPort)"
            )

            val channel = openedChannel
            val stdoutStream = channelResult.stdout
            val stderrStream = channelResult.stderr
            val stdinIn = keepAliveIn
            val stdinOut = keepAliveOut

            return object : SshTunnelSessionHandle {
                override val stdout: InputStream = stdoutStream
                override val stderr: InputStream = stderrStream
                override fun isConnected(): Boolean =
                    session.isConnected && channel.isConnected && !channel.isClosed

                override fun close() {
                    runCatching { stdinOut?.close() }
                    runCatching { stdinIn?.close() }
                    runCatching { channel.disconnect() }
                    runCatching { session.disconnect() }
                }
            }
        } catch (t: Throwable) {
            runCatching { keepAliveOut?.close() }
            runCatching { keepAliveIn?.close() }
            runCatching { openedChannel?.disconnect() }
            runCatching { session.disconnect() }
            throw t
        }
    }

    private data class ConnectedChannelResult(
        val channel: SshChannelAdapter,
        val stdout: InputStream,
        val stderr: InputStream,
        val keepAliveIn: PipedInputStream?,
        val keepAliveOut: PipedOutputStream?
    )

    private fun openAndConnectChannel(
        session: SshSessionAdapter,
        spec: SshGatewaySpec
    ): ConnectedChannelResult {
        val attempts = buildList {
            if (!spec.execCommand.isNullOrBlank()) {
                add(ChannelAttempt(type = "exec", command = spec.execCommand, pty = spec.requestPty))
                if (spec.fallbackPty && !spec.requestPty) {
                    add(ChannelAttempt(type = "exec", command = spec.execCommand, pty = true))
                }
                if (spec.fallbackToShell) {
                    add(ChannelAttempt(type = "shell", command = null, pty = spec.requestPty))
                    if (spec.fallbackPty && !spec.requestPty) {
                        add(ChannelAttempt(type = "shell", command = null, pty = true))
                    }
                }
            } else {
                add(ChannelAttempt(type = "shell", command = null, pty = spec.requestPty))
                if (spec.fallbackPty && !spec.requestPty) {
                    add(ChannelAttempt(type = "shell", command = null, pty = true))
                }
            }
        }

        var lastError: Throwable? = null
        for (attempt in attempts) {
            var ch: SshChannelAdapter? = null
            var pipedIn: PipedInputStream? = null
            var pipedOut: PipedOutputStream? = null
            try {
                ch = session.openChannel(attempt.type)
                ch.setPty(attempt.pty)
                if (attempt.type == "exec" && attempt.command != null) {
                    ch.setCommand(attempt.command)
                } else if (attempt.type == "shell") {
                    // Keep ChannelShell stdin open so gateways do not immediately exit on EOF
                    pipedOut = PipedOutputStream()
                    pipedIn = PipedInputStream(pipedOut)
                    ch.setKeepAliveInputStream(pipedIn)
                }

                val stdout = ch.inputStream
                val stderr = ch.extInputStream
                ch.connect(connectTimeoutMs)
                logBuffer.append(
                    LOG_SOURCE,
                    "${spec.host} channel opened (type=${attempt.type}, pty=${attempt.pty})"
                )

                return ConnectedChannelResult(
                    channel = ch,
                    stdout = stdout,
                    stderr = stderr,
                    keepAliveIn = pipedIn,
                    keepAliveOut = pipedOut
                )
            } catch (t: Throwable) {
                lastError = t
                logBuffer.append(
                    LOG_SOURCE,
                    "${spec.host} channel ${attempt.type} (pty=${attempt.pty}) rejected: ${t.message}",
                    isError = true
                )
                runCatching { pipedOut?.close() }
                runCatching { pipedIn?.close() }
                runCatching { ch?.disconnect() }
            }
        }
        throw lastError ?: IllegalStateException("Unable to open SSH channel on ${spec.host}")
    }

    private data class ChannelAttempt(
        val type: String,
        val command: String?,
        val pty: Boolean
    )

    private class EmptyPasswordUserInfo : UserInfo {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String = ""
        override fun promptPassword(message: String?): Boolean = true
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = true
        override fun showMessage(message: String?) = Unit
    }

    companion object {
        private const val LOG_SOURCE = "JSch"

        internal fun createJschLogger(logBuffer: TunnelLogBuffer): Logger = object : Logger {
            override fun isEnabled(level: Int): Boolean = level >= Logger.INFO

            override fun log(level: Int, message: String?) {
                val msg = message?.trim().orEmpty()
                if (msg.isEmpty()) return
                val isError = level >= Logger.WARN
                // Capture all WARN/ERROR/FATAL lines plus high-signal INFO negotiation lines
                val highSignalInfo = msg.contains("kex", ignoreCase = true) ||
                    msg.contains("Authentications", ignoreCase = true) ||
                    msg.contains("Authentication", ignoreCase = true) ||
                    msg.contains("Host", ignoreCase = true) ||
                    msg.contains("Connecting", ignoreCase = true) ||
                    msg.contains("Connection established", ignoreCase = true) ||
                    msg.contains("Disconnecting", ignoreCase = true) ||
                    msg.contains("signature", ignoreCase = true) ||
                    msg.contains("channel", ignoreCase = true)
                if (isError || highSignalInfo) {
                    logBuffer.append(LOG_SOURCE, msg, isError = isError)
                }
            }
        }

        private fun defaultSessionConnector(
            connectTimeoutMs: Int,
            serverAliveIntervalMs: Int,
            logBuffer: TunnelLogBuffer
        ): SshSessionConnector = SshSessionConnector { spec, port, identity ->
            JSch.setLogger(createJschLogger(logBuffer))
            val jsch = JSch()
            if (identity != null && spec.usePersistentKey) {
                runCatching {
                    jsch.addIdentity(identity.name, identity.privateKeyBytes, identity.publicKeyBytes, null)
                }.onFailure { err ->
                    logBuffer.append(LOG_SOURCE, "Failed loading SSH identity: ${err.message}", isError = true)
                }
            }
            val algoProfile = AndroidJcaSshCapabilities.negotiatedSessionAlgorithms()
            val session: Session = jsch.getSession(spec.username, spec.host, port).apply {
                val config = Properties().apply {
                    // Public ephemeral tunnel gateways rotate edge host keys across POPs.
                    put("StrictHostKeyChecking", "no")
                    put("PreferredAuthentications", spec.preferredAuthentications)
                    put("MaxAuthTries", "6")
                    put("ConnectTimeout", (connectTimeoutMs / 1000).coerceAtLeast(5).toString())
                    put("kex", algoProfile.kex)
                    put("server_host_key", algoProfile.serverHostKey)
                    put("PubkeyAcceptedAlgorithms", algoProfile.pubkeyAcceptedAlgorithms)
                }
                setConfig(config)
                setPassword("")
                userInfo = EmptyPasswordUserInfo()
                setServerAliveInterval(serverAliveIntervalMs)
                setServerAliveCountMax(3)
            }
            session.connect(connectTimeoutMs)
            RealJschSessionAdapter(session)
        }
    }

    private class RealJschSessionAdapter(
        private val session: Session
    ) : SshSessionAdapter {
        override val isConnected: Boolean get() = session.isConnected

        override fun openChannel(type: String): SshChannelAdapter {
            val channel = session.openChannel(type)
            return RealJschChannelAdapter(channel)
        }

        override fun setPortForwardingR(bindAddress: String, rport: Int, host: String, lport: Int) {
            session.setPortForwardingR(bindAddress, rport, host, lport)
        }

        override fun setPortForwardingR(rport: Int, host: String, lport: Int) {
            session.setPortForwardingR(rport, host, lport)
        }

        override fun disconnect() {
            session.disconnect()
        }
    }

    private class RealJschChannelAdapter(
        private val channel: Channel
    ) : SshChannelAdapter {
        override val inputStream: InputStream get() = channel.inputStream
        override val extInputStream: InputStream get() = channel.extInputStream
        override val isConnected: Boolean get() = channel.isConnected
        override val isClosed: Boolean get() = channel.isClosed

        override fun setCommand(command: String) {
            (channel as? ChannelExec)?.setCommand(command)
        }

        override fun setPty(enable: Boolean) {
            when (channel) {
                is ChannelExec -> channel.setPty(enable)
                is ChannelShell -> channel.setPty(enable)
            }
        }

        override fun setKeepAliveInputStream(inputStream: InputStream) {
            channel.setInputStream(inputStream, true)
        }

        override fun connect(timeoutMs: Int) {
            channel.connect(timeoutMs)
        }

        override fun disconnect() {
            channel.disconnect()
        }
    }
}

/**
 * Pure-JVM SSH Reverse Tunnel provider (`a.pinggy.io` / `localhost.run` / `serveo.net`).
 *
 * Keeps full parity with [NgrokTunnelManager] robustness:
 * - Supervisor loop with 2s -> 60s exponential backoff
 * - Parallel stdout + stderr (`extInputStream`) drains so SSH channel pipes never stall and
 *   gateway error banners surface directly in [TunnelState.Error] and [TunnelLogBuffer]
 * - Automatic `ChannelExec -> ChannelShell` retry fallback if an `exec`-mode session closes
 *   without ever emitting a public URL (e.g. `localhost.run` banner fallback)
 * - Lightweight OkHttp `/health` latency probe once the public URL is assigned
 * - Zero native binaries or `.so` extraction required (works on every Android ABI and API 29+ W^X)
 */
class SshTunnelProvider(
    private val spec: SshGatewaySpec,
    private val okHttpClient: OkHttpClient,
    private val transport: SshTransport = JschSshTransport(),
    private val logBuffer: TunnelLogBuffer = TunnelLogBuffer(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val latencyProbeIntervalMs: Long = 15_000L
) : TunnelProvider {

    override val type: TunnelProviderType = spec.providerType

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var activePort = 8765
    @Volatile
    private var activeSession: SshTunnelSessionHandle? = null

    private var supervisorJob: Job? = null

    override fun isAvailable(): Boolean = true

    override fun start(config: TunnelLaunchConfig) {
        activePort = config.localPort
        desiredRunning = true
        restartLoop()
    }

    override fun stop() {
        desiredRunning = false
        supervisorJob?.cancel()
        supervisorJob = null
        closeActiveSession()
        _state.value = TunnelState.Disconnected
    }

    internal fun reconnectIfNeeded() {
        if (desiredRunning && _state.value !is TunnelState.Online) {
            restartLoop()
        }
    }

    private fun restartLoop() {
        supervisorJob?.cancel()
        closeActiveSession()
        supervisorJob = scope.launch {
            var backoffMs = initialBackoffMs
            var forceShellFallback = false
            val logSource = "SSH:${spec.host}"

            while (isActive && desiredRunning) {
                _state.value = TunnelState.Connecting

                val effectiveSpec = if (forceShellFallback) {
                    spec.copy(execCommand = null)
                } else {
                    spec
                }

                val session = runCatching {
                    transport.openSession(effectiveSpec, activePort)
                }.getOrElse { err ->
                    if (!desiredRunning) break
                    val msg = err.message?.take(140) ?: "SSH connection failed"
                    logBuffer.append(logSource, "Connect error: $msg", isError = true)
                    _state.value = TunnelState.Error(
                        "${spec.host}: $msg. Retrying in ${(backoffMs / 1000).coerceAtLeast(1)}s..."
                    )
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs)
                    continue
                }

                activeSession = session
                val resolvedUrlRef = AtomicReference<String?>(null)
                val lastStderrDiag = AtomicReference<String?>(null)
                val lastStdoutDiag = AtomicReference<String?>(null)
                val probeJobRef = AtomicReference<Job?>(null)

                fun onLineReceived(rawLine: String, isStderr: Boolean) {
                    val parsed = parseTunnelUrlFromLine(rawLine)
                    if (parsed != null && resolvedUrlRef.getAndSet(parsed) != parsed) {
                        backoffMs = initialBackoffMs
                        logBuffer.append(logSource, "Assigned URL: $parsed")
                        val currentOnline = _state.value as? TunnelState.Online
                        _state.value = TunnelState.Online(
                            publicUrl = parsed,
                            latencyMs = currentOnline?.latencyMs ?: 0L,
                            startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                        )

                        probeJobRef.getAndSet(
                            launch {
                                while (isActive && desiredRunning && session.isConnected()) {
                                    val rtt = probeTunnelHealthLatency(parsed)
                                    if (rtt != null) {
                                        val cur = _state.value as? TunnelState.Online
                                        if (cur != null && cur.publicUrl == parsed) {
                                            _state.value = cur.copy(latencyMs = rtt)
                                        }
                                    }
                                    delay(latencyProbeIntervalMs)
                                }
                            }
                        )?.cancel()
                        return
                    }

                    val diagnostic = extractDiagnosticLine(rawLine)
                    if (diagnostic != null) {
                        if (isStderr) {
                            logBuffer.append(logSource, "stderr: $diagnostic", isError = true)
                            lastStderrDiag.set(diagnostic)
                        } else if (isHighSignalDiagnostic(diagnostic) || lastStdoutDiag.get() == null) {
                            logBuffer.append(logSource, "stdout: $diagnostic", isError = isHighSignalDiagnostic(diagnostic))
                            lastStdoutDiag.set(diagnostic)
                        }
                    }
                }

                // Drain stderr (extInputStream) concurrently so auth/rate-limit banners and stderr URLs
                // are captured and never block or vanish into silent EOF.
                val stderrJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(session.stderr)).use { errReader ->
                            var errLine: String? = null
                            while (isActive && desiredRunning && errReader.readLine().also { errLine = it } != null) {
                                onLineReceived(errLine.orEmpty(), isStderr = true)
                            }
                        }
                    }
                }

                try {
                    BufferedReader(InputStreamReader(session.stdout)).use { reader ->
                        var line: String? = null
                        while (isActive && desiredRunning && reader.readLine().also { line = it } != null) {
                            onLineReceived(line.orEmpty(), isStderr = false)
                        }
                    }
                } catch (err: Exception) {
                    if (desiredRunning) {
                        logBuffer.append(logSource, "Stream interrupted: ${err.message}", isError = true)
                    }
                } finally {
                    // Allow stderr drain a brief moment to flush final banner bytes before cancelling
                    runCatching {
                        if (stderrJob.isActive) {
                            delay(50L)
                        }
                    }
                    stderrJob.cancel()
                    probeJobRef.getAndSet(null)?.cancel()
                    closeActiveSession()
                }

                if (!desiredRunning) break

                // Automatic exec -> ChannelShell fallback if exec exited/EOFs without emitting a URL
                if (!effectiveSpec.execCommand.isNullOrBlank() &&
                    resolvedUrlRef.get() == null &&
                    spec.fallbackToShell &&
                    !forceShellFallback
                ) {
                    forceShellFallback = true
                    logBuffer.append(
                        logSource,
                        "Exec mode closed without URL; retrying immediately in ChannelShell banner mode"
                    )
                    delay(100L)
                    continue
                }

                val diag = lastStderrDiag.get() ?: lastStdoutDiag.get()
                val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                val errMessage = if (!diag.isNullOrBlank()) {
                    "${spec.host}: $diag. Retrying in ${retrySec}s..."
                } else {
                    "${spec.host} tunnel disconnected. Retrying in ${retrySec}s..."
                }
                logBuffer.append(logSource, errMessage, isError = true)
                _state.value = TunnelState.Error(errMessage)
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs)
            }
        }
    }

    private fun probeTunnelHealthLatency(publicUrl: String): Long? {
        return runCatching {
            val start = SystemClock.elapsedRealtime()
            val req = Request.Builder()
                .url("${publicUrl.trimEnd('/')}/health")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
            }
        }.getOrNull()
    }

    private fun closeActiveSession() {
        val current = activeSession
        activeSession = null
        runCatching { current?.close() }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        // Matches public HTTPS tunnel URLs emitted by:
        // - localhost.run (*.lhr.life / *.localhost.run)
        // - serveo.net (*.serveo.net / *.serveousercontent.com)
        // - pinggy (*.pinggy.link / *.a.pinggy.io / *.pinggy.io / *.pinggy.online)
        private val TUNNEL_URL_REGEX = Regex(
            """https://[a-zA-Z0-9][a-zA-Z0-9.-]*\.(?:lhr\.life|localhost\.run|serveo\.net|serveousercontent\.com|pinggy\.link|a\.pinggy\.io|pinggy\.io|pinggy\.online)(?::\d+)?""",
            RegexOption.IGNORE_CASE
        )

        val PINGGY_SPEC = SshGatewaySpec(
            providerType = TunnelProviderType.SSH_PINGGY,
            host = "a.pinggy.io",
            port = 443,
            fallbackPorts = emptyList(),
            username = "droidmcp",
            remotePort = 0,
            execCommand = null,
            fallbackToShell = false,
            requestPty = false,
            fallbackPty = true,
            usePersistentKey = false,
            preferredAuthentications = "none,password,keyboard-interactive"
        )

        val LOCALHOST_RUN_SPEC = SshGatewaySpec(
            providerType = TunnelProviderType.SSH_LOCALHOST_RUN,
            host = "localhost.run",
            port = 22,
            fallbackPorts = listOf(443),
            username = "nokey",
            remotePort = 80,
            execCommand = "-- --output json",
            fallbackToShell = true,
            requestPty = false,
            fallbackPty = true,
            usePersistentKey = false,
            preferredAuthentications = "none,keyboard-interactive,password"
        )

        val SERVEO_SPEC = SshGatewaySpec(
            providerType = TunnelProviderType.SSH_SERVEO,
            host = "serveo.net",
            port = 443,
            fallbackPorts = listOf(22),
            username = "droidmcp",
            remotePort = 80,
            execCommand = null,
            fallbackToShell = false,
            requestPty = false,
            fallbackPty = true,
            usePersistentKey = true,
            preferredAuthentications = "publickey,none,keyboard-interactive,password"
        )

        /**
         * Extracts the assigned public HTTPS URL from either a `localhost.run --output json`
         * frame (`{"address":"abc.lhr.life",...}` / `{"public_url":"https://..."}`) or a
         * human-readable banner line from `localhost.run`, `serveo.net`, or `a.pinggy.io`.
         */
        fun parseTunnelUrlFromLine(line: String): String? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null

            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                if (obj != null) {
                    val directUrl = obj["public_url"]?.jsonPrimitive?.content?.trim()
                    if (!directUrl.isNullOrBlank() && directUrl.startsWith("https://", ignoreCase = true)) {
                        val candidate = directUrl.trimEnd('/')
                        if (isValidTunnelHost(candidate)) return candidate
                    }
                    val address = obj["address"]?.jsonPrimitive?.content?.trim()
                    if (!address.isNullOrBlank()) {
                        val normalized = if (address.startsWith("https://", ignoreCase = true)) {
                            address
                        } else if (address.startsWith("http://", ignoreCase = true)) {
                            "https://${address.removePrefix("http://")}"
                        } else {
                            "https://$address"
                        }
                        if (isValidTunnelHost(normalized)) {
                            return normalized.trimEnd('/')
                        }
                    }
                }
            }

            // Strip ANSI escape sequences before regex matching
            val clean = stripAnsi(trimmed)
            val matches = TUNNEL_URL_REGEX.findAll(clean)
            for (match in matches) {
                val candidate = match.value.trimEnd('/')
                if (isValidTunnelHost(candidate)) {
                    return candidate
                }
            }
            return null
        }

        fun stripAnsi(text: String): String = text.replace(ANSI_REGEX, "")

        internal fun extractDiagnosticLine(rawLine: String): String? {
            val clean = stripAnsi(rawLine).trim()
            if (clean.length < 4) return null
            // Skip pure box-drawing / QR / separator lines
            val alnumCount = clean.count { it.isLetterOrDigit() }
            if (alnumCount < 4) return null
            return clean.take(140)
        }

        private fun isHighSignalDiagnostic(cleanLine: String): Boolean {
            val lower = cleanLine.lowercase()
            return lower.contains("error") ||
                lower.contains("denied") ||
                lower.contains("rate") ||
                lower.contains("limit") ||
                lower.contains("quota") ||
                lower.contains("refused") ||
                lower.contains("failed") ||
                lower.contains("timeout") ||
                lower.contains("expired") ||
                lower.contains("unauthorized")
        }

        private val ANSI_REGEX = Regex("""\u001B\[[0-9;?]*[a-zA-Z]""")

        private fun isValidTunnelHost(url: String): Boolean {
            val lower = url.lowercase().trimEnd('/')
            return !lower.contains("admin.localhost.run") &&
                !lower.contains("dashboard.pinggy.io") &&
                !lower.contains("docs.") &&
                !lower.contains("twitter.") &&
                TUNNEL_URL_REGEX.matches(lower)
        }
    }
}
