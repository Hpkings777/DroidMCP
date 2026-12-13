package com.droidmcp.agent.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Full-duplex PCM audio engine for Voice Control (`16 kHz` 16-bit mono capture -> `24 kHz` 16-bit
 * mono playback) with:
 * - Hardware AEC/NS when available and lock-synchronized non-blocking playback writes.
 * - Proper `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` lifecycle so background music ducks smoothly
 *   during active sessions and resumes on pause/stop.
 * - Modern Android 12+ (`setCommunicationDevice`) and API 29-30 Bluetooth SCO/LE headset +
 *   speakerphone routing with live device availability tracking.
 */
@Singleton
class GeminiLiveAudioEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager: AudioManager? =
        runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
    private val trackLock = Any()
    private val routingLock = Any()

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var focusRequest: AudioFocusRequest? = null
    private var deviceCallbackRegistered = false
    private var onFocusLostCallback: (() -> Unit)? = null

    private val playbackQueue = Channel<ByteArray>(capacity = 256)
    private val isCapturing = AtomicBoolean(false)
    private val isSpeakerMuted = AtomicBoolean(false)
    private val isFlushing = AtomicBoolean(false)
    private val isSessionAudioActive = AtomicBoolean(false)

    private val _audioRoute = MutableStateFlow(AudioOutputRoute.AUTO)
    val audioRoute: StateFlow<AudioOutputRoute> = _audioRoute.asStateFlow()

    private val _bluetoothAvailable = MutableStateFlow(false)
    val bluetoothAvailable: StateFlow<Boolean> = _bluetoothAvailable.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothAvailability()
            if (isSessionAudioActive.get() && _audioRoute.value == AudioOutputRoute.AUTO) {
                applyAudioRoutingLocked(_audioRoute.value)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothAvailability()
            if (isSessionAudioActive.get()) {
                applyAudioRoutingLocked(_audioRoute.value)
            }
        }
    }

    init {
        refreshBluetoothAvailability()
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun setSpeakerMuted(muted: Boolean) {
        isSpeakerMuted.set(muted)
        if (muted) {
            flushPlayback()
        }
    }

    fun refreshBluetoothAvailability(): Boolean {
        val available = findPreferredBluetoothDevice() != null
        _bluetoothAvailable.value = available
        return available
    }

    fun setAudioRoute(route: AudioOutputRoute) {
        val effective = if (route == AudioOutputRoute.BLUETOOTH && !refreshBluetoothAvailability()) {
            AudioOutputRoute.AUTO
        } else {
            route
        }
        _audioRoute.value = effective
        if (isSessionAudioActive.get()) {
            synchronized(routingLock) {
                applyAudioRoutingLocked(effective)
            }
        }
    }

    fun cycleAudioRoute(): AudioOutputRoute {
        val btAvail = refreshBluetoothAvailability()
        val next = when (_audioRoute.value) {
            AudioOutputRoute.AUTO -> if (btAvail) AudioOutputRoute.BLUETOOTH else AudioOutputRoute.SPEAKER
            AudioOutputRoute.BLUETOOTH -> AudioOutputRoute.SPEAKER
            AudioOutputRoute.SPEAKER -> AudioOutputRoute.AUTO
        }
        setAudioRoute(next)
        return _audioRoute.value
    }

    /**
     * Requests `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` and applies the active Bluetooth/Speaker
     * communication route for the Voice Control session.
     */
    fun activateSessionAudio(onPermanentFocusLoss: (() -> Unit)? = null) {
        onFocusLostCallback = onPermanentFocusLoss
        isSessionAudioActive.set(true)
        synchronized(routingLock) {
            registerDeviceCallbackLocked()
            requestAudioFocusLocked()
            refreshBluetoothAvailability()
            applyAudioRoutingLocked(_audioRoute.value)
        }
    }

    /**
     * Releases audio focus & communication device routing cleanly (called on pause or session stop)
     * so background music/podcasts automatically unduck and resume.
     */
    fun releaseSessionAudio() {
        isSessionAudioActive.set(false)
        synchronized(routingLock) {
            clearAudioRoutingLocked()
            abandonAudioFocusLocked()
            unregisterDeviceCallbackLocked()
        }
    }

    @SuppressLint("MissingPermission")
    fun startCapture(
        onAudioFrame: (ByteArray) -> Unit,
        onInputLevel: (Float) -> Unit
    ): Boolean {
        if (!hasRecordAudioPermission()) {
            onInputLevel(0f)
            return false
        }
        if (isCapturing.getAndSet(true)) return true

        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(INPUT_CHUNK_BYTES)

        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull()

        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record?.release() }
            isCapturing.set(false)
            Log.w(TAG, "AudioRecord failed to initialize")
            return false
        }

        audioRecord = record
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }

        runCatching { record.startRecording() }.onFailure { err ->
            Log.w(TAG, "AudioRecord.startRecording failed: ${err.message}")
            stopCapture(onInputLevel)
            return false
        }

        recordJob = audioScope.launch {
            val buffer = ByteArray(INPUT_CHUNK_BYTES)
            while (isActive && isCapturing.get()) {
                val read = runCatching { record.read(buffer, 0, buffer.size) }.getOrDefault(-1)
                if (read > 0) {
                    val frame = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    onInputLevel(computeNormalizedRms(frame))
                    onAudioFrame(frame)
                } else if (read < 0) {
                    break
                }
            }
            onInputLevel(0f)
        }
        return true
    }

    fun stopCapture(onInputLevel: ((Float) -> Unit)? = null) {
        isCapturing.set(false)
        recordJob?.cancel()
        recordJob = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        onInputLevel?.invoke(0f)
    }

    fun startPlaybackLoop(onOutputLevel: (Float) -> Unit) {
        if (playbackJob?.isActive == true) return

        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUTPUT_MIN_BUFFER_BYTES)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track?.release() }
            Log.w(TAG, "AudioTrack failed to initialize")
            return
        }

        synchronized(trackLock) {
            audioTrack = track
            runCatching { track.play() }
        }

        playbackJob = audioScope.launch {
            for (chunk in playbackQueue) {
                if (!isActive) break
                if (isSpeakerMuted.get() || isFlushing.get()) {
                    onOutputLevel(0f)
                    continue
                }
                onOutputLevel(computeNormalizedRms(chunk))
                var offset = 0
                while (offset < chunk.size && isActive && !isSpeakerMuted.get() && !isFlushing.get()) {
                    val toWrite = minOf(WRITE_SUBCHUNK_BYTES, chunk.size - offset)
                    val written = synchronized(trackLock) {
                        val activeTrack = audioTrack
                        if (activeTrack == null ||
                            activeTrack.state != AudioTrack.STATE_INITIALIZED ||
                            isFlushing.get() ||
                            isSpeakerMuted.get()
                        ) {
                            -1
                        } else {
                            runCatching {
                                activeTrack.write(chunk, offset, toWrite, AudioTrack.WRITE_NON_BLOCKING)
                            }.getOrDefault(-1)
                        }
                    }
                    when {
                        written > 0 -> offset += written
                        written == 0 -> delay(4L)
                        else -> break
                    }
                }
            }
            onOutputLevel(0f)
        }
    }

    fun enqueuePlayback(pcm24kBytes: ByteArray) {
        if (isSpeakerMuted.get() || pcm24kBytes.isEmpty()) return
        playbackQueue.trySend(pcm24kBytes)
    }

    /**
     * Immediately halts queued & hardware-buffered speech on model barge-in (`interrupted`)
     * while synchronized with [trackLock] so `pause/flush/play` never races `write()`.
     */
    fun flushPlayback() {
        isFlushing.set(true)
        while (playbackQueue.tryReceive().isSuccess) {
            // drain queued chunks immediately
        }
        synchronized(trackLock) {
            runCatching {
                audioTrack?.let { track ->
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        track.pause()
                        track.flush()
                        track.play()
                    }
                }
            }
        }
        isFlushing.set(false)
    }

    fun stopAll(onInputLevel: ((Float) -> Unit)? = null, onOutputLevel: ((Float) -> Unit)? = null) {
        stopCapture(onInputLevel)
        isFlushing.set(true)
        playbackJob?.cancel()
        playbackJob = null
        while (playbackQueue.tryReceive().isSuccess) {
            // drain
        }
        synchronized(trackLock) {
            val track = audioTrack
            audioTrack = null
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
        isFlushing.set(false)
        releaseSessionAudio()
        onOutputLevel?.invoke(0f)
    }

    private fun requestAudioFocusLocked() {
        val am = audioManager ?: return
        if (focusRequest != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        onFocusLostCallback?.invoke()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        flushPlayback()
                    }
                }
            }
            .build()
        val res = runCatching { am.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focusRequest = req
        }
    }

    private fun abandonAudioFocusLocked() {
        val am = audioManager ?: return
        val req = focusRequest ?: return
        focusRequest = null
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    private fun registerDeviceCallbackLocked() {
        val am = audioManager ?: return
        if (deviceCallbackRegistered) return
        runCatching {
            am.registerAudioDeviceCallback(deviceCallback, null)
            deviceCallbackRegistered = true
        }
    }

    private fun unregisterDeviceCallbackLocked() {
        val am = audioManager ?: return
        if (!deviceCallbackRegistered) return
        runCatching { am.unregisterAudioDeviceCallback(deviceCallback) }
        deviceCallbackRegistered = false
    }

    private fun findPreferredBluetoothDevice(): AudioDeviceInfo? {
        val am = audioManager ?: return null
        val devices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.availableCommunicationDevices }.getOrNull().orEmpty()
        } else {
            runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrNull().orEmpty()
        }
        return devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    }

    private fun applyAudioRoutingLocked(route: AudioOutputRoute) {
        val am = audioManager ?: return
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = runCatching { am.availableCommunicationDevices }.getOrNull().orEmpty()
            val targetDevice: AudioDeviceInfo? = when (route) {
                AudioOutputRoute.BLUETOOTH -> findPreferredBluetoothDevice()
                AudioOutputRoute.SPEAKER -> commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                AudioOutputRoute.AUTO -> {
                    findPreferredBluetoothDevice()
                        ?: commDevices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                        }
                        ?: commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                }
            }
            if (targetDevice != null) {
                runCatching { am.setCommunicationDevice(targetDevice) }
            }
        } else {
            applyLegacyAudioRouting(am, route)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLegacyAudioRouting(am: AudioManager, route: AudioOutputRoute) {
        val useBt = (route == AudioOutputRoute.BLUETOOTH) ||
            (route == AudioOutputRoute.AUTO && findPreferredBluetoothDevice() != null)
        runCatching {
            if (useBt) {
                am.isSpeakerphoneOn = false
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
            } else {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                am.isSpeakerphoneOn = true
            }
        }
    }

    private fun clearAudioRoutingLocked() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            clearLegacyAudioRouting(am)
        }
        runCatching { am.mode = AudioManager.MODE_NORMAL }
    }

    @Suppress("DEPRECATION")
    private fun clearLegacyAudioRouting(am: AudioManager) {
        runCatching {
            am.stopBluetoothSco()
            am.isBluetoothScoOn = false
            am.isSpeakerphoneOn = false
        }
    }

    companion object {
        private const val TAG = "VoiceControlAudio"
        const val INPUT_SAMPLE_RATE = 16_000
        const val OUTPUT_SAMPLE_RATE = 24_000
        // 100ms of 16kHz 16-bit mono PCM = 1600 samples * 2 bytes = 3200 bytes
        const val INPUT_CHUNK_BYTES = 3_200
        private const val OUTPUT_MIN_BUFFER_BYTES = 4_800
        // 40ms sub-chunks at 24kHz 16-bit mono so barge-in flushes never stall
        private const val WRITE_SUBCHUNK_BYTES = 1_920

        /**
         * Computes a smooth normalized `[0f, 1f]` RMS loudness level from little-endian 16-bit PCM.
         */
        fun computeNormalizedRms(pcm16Le: ByteArray): Float {
            if (pcm16Le.size < 2) return 0f
            var sumSq = 0.0
            val sampleCount = pcm16Le.size / 2
            var i = 0
            while (i + 1 < pcm16Le.size) {
                val lo = pcm16Le[i].toInt() and 0xFF
                val hi = pcm16Le[i + 1].toInt()
                val sample = (hi shl 8) or lo
                val norm = sample / 32768.0
                sumSq += norm * norm
                i += 2
            }
            val rms = sqrt(sumSq / sampleCount.coerceAtLeast(1))
            return (rms * 3.8).toFloat().coerceIn(0f, 1f)
        }
    }
}
