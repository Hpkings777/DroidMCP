package com.droidmcp.agent.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Full-duplex PCM audio engine for Voice Control (`16 kHz` 16-bit mono capture -> `24 kHz` 16-bit
 * mono playback) with hardware AEC/NS when available, real-time RMS metering, and lock-synchronized
 * non-blocking playback writes for stutter-free instantaneous barge-in flushes.
 */
@Singleton
class GeminiLiveAudioEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trackLock = Any()

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private val playbackQueue = Channel<ByteArray>(capacity = 256)
    private val isCapturing = AtomicBoolean(false)
    private val isSpeakerMuted = AtomicBoolean(false)
    private val isFlushing = AtomicBoolean(false)

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun setSpeakerMuted(muted: Boolean) {
        isSpeakerMuted.set(muted)
        if (muted) {
            flushPlayback()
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
                        .setUsage(AudioAttributes.USAGE_MEDIA)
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
                        written == 0 -> delay(4L) // Buffer momentarily full — yield without holding trackLock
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
        onOutputLevel?.invoke(0f)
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
