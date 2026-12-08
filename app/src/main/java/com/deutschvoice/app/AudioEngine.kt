package com.deutschvoice.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

class LiveDuplexAudioEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val playbackGen = AtomicLong(0L)

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null

    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    private val playbackQueue = LinkedBlockingQueue<Pair<Long, ByteArray>>()
    private val trackLock = Any()

    private var onAiLevelCb: ((Float) -> Unit)? = null
    private var onAiSpeakingCb: ((Boolean) -> Unit)? = null

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun start(
        onMicPcm16k: (ByteArray) -> Unit,
        onMicLevel: (Float) -> Unit,
        onAiLevel: (Float) -> Unit,
        onAiSpeaking: (Boolean) -> Unit
    ): Boolean {
        stop()
        onAiLevelCb = onAiLevel
        onAiSpeakingCb = onAiSpeaking

        // Enable Android voice communication mode so hardware echo cancellation works
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (!isExternalAudioConnected()) {
                audioManager.isSpeakerphoneOn = true
            }
        } catch (_: Exception) {
        }

        val inSampleRate = 16000
        val minInBuf = AudioRecord.getMinBufferSize(
            inSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minInBuf <= 0) return false

        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            inSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minInBuf * 2, 6400)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)?.apply {
                enabled = true
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)?.apply {
                enabled = true
            }
        }

        val outSampleRate = 24000
        val minOutBuf = AudioTrack.getMinBufferSize(
            outSampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(outSampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minOutBuf * 2, 9600))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioRecord = rec
        audioTrack = track
        playbackQueue.clear()
        muted.set(false)
        running.set(true)

        track.play()
        rec.startRecording()

        // Thread 1: Stream 100ms 16kHz PCM chunks from microphone
        recordThread = Thread {
            val bytesPerChunk = 3200 // 100ms at 16kHz 16-bit mono
            val buf = ByteArray(bytesPerChunk)
            while (running.get()) {
                val read = rec.read(buf, 0, buf.size)
                if (read <= 0) continue

                if (muted.get()) {
                    mainHandler.post { onMicLevel(0f) }
                    continue
                }

                val chunk = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                val level = computeRmsLevel(chunk, 5000.0)
                mainHandler.post { onMicLevel(level) }
                onMicPcm16k(chunk)
            }
            mainHandler.post { onMicLevel(0f) }
        }.apply {
            name = "LiveMicThread"
            start()
        }

        // Thread 2: Stream 24kHz PCM native voice from Gemini Live API
        playThread = Thread {
            var speakingNow = false
            while (running.get()) {
                val item = try {
                    playbackQueue.poll(180, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }

                if (item == null) {
                    if (speakingNow) {
                        speakingNow = false
                        mainHandler.post {
                            onAiLevelCb?.invoke(0f)
                            onAiSpeakingCb?.invoke(false)
                        }
                    }
                    continue
                }

                val (gen, pcm) = item
                if (gen != playbackGen.get()) continue

                if (!speakingNow) {
                    speakingNow = true
                    mainHandler.post { onAiSpeakingCb?.invoke(true) }
                }

                val level = computeRmsLevel(pcm, 6500.0)
                mainHandler.post { onAiLevelCb?.invoke(level) }

                // Write in ~40ms slices so barge-in interrupts instantaneously
                var offset = 0
                val sliceSize = 1920
                while (offset < pcm.size && running.get() && gen == playbackGen.get()) {
                    val count = minOf(sliceSize, pcm.size - offset)
                    synchronized(trackLock) {
                        if (running.get() && gen == playbackGen.get()) {
                            try {
                                track.write(pcm, offset, count)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    offset += count
                }
            }
            mainHandler.post {
                onAiLevelCb?.invoke(0f)
                onAiSpeakingCb?.invoke(false)
            }
        }.apply {
            name = "LivePlayThread"
            start()
        }

        return true
    }

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
    }

    fun enqueueAiPcm24k(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        playbackQueue.offer(playbackGen.get() to pcmBytes)
    }

    fun interruptPlayback() {
        playbackGen.incrementAndGet()
        playbackQueue.clear()
        synchronized(trackLock) {
            try {
                audioTrack?.pause()
                audioTrack?.flush()
                if (running.get()) {
                    audioTrack?.play()
                }
            } catch (_: Exception) {
            }
        }
        mainHandler.post {
            onAiLevelCb?.invoke(0f)
            onAiSpeakingCb?.invoke(false)
        }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        running.set(false)
        playbackGen.incrementAndGet()
        playbackQueue.clear()

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            recordThread?.join(500)
        } catch (_: InterruptedException) {
        }
        recordThread = null

        try {
            playThread?.join(500)
        } catch (_: InterruptedException) {
        }
        playThread = null

        try {
            echoCanceler?.release()
        } catch (_: Exception) {
        }
        echoCanceler = null
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        noiseSuppressor = null

        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null

        synchronized(trackLock) {
            try {
                audioTrack?.stop()
                audioTrack?.release()
            } catch (_: Exception) {
            }
            audioTrack = null
        }

        try {
            audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {
        }
    }

    private fun isExternalAudioConnected(): Boolean {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    private fun computeRmsLevel(pcmBytes: ByteArray, scale: Double): Float {
        val samples = pcmBytes.size / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumSq += sample * sample
            i += 2
        }
        val rms = sqrt(sumSq / samples.toDouble())
        return ((rms / scale).toFloat()).coerceIn(0f, 1f)
    }
}
