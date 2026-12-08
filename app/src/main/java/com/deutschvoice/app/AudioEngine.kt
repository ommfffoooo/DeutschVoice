package com.deutschvoice.app

import android.annotation.SuppressLint
import android.content.Context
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
import android.os.Handler
import android.os.Looper
import android.os.Process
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
    private val aiSpeakingFlag = AtomicBoolean(false)
    private val playbackGen = AtomicLong(0L)

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    private val playbackQueue = LinkedBlockingQueue<Pair<Long, ByteArray>>()
    private val trackLock = Any()

    private var onAiLevelCb: ((Float) -> Unit)? = null
    private var onAiSpeakingCb: ((Boolean) -> Unit)? = null
    private var onRouteChangedCb: ((String) -> Unit)? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) applyBestAudioRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) applyBestAudioRoute()
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        onMicPcm16k: (ByteArray) -> Unit,
        onMicLevel: (Float) -> Unit,
        onAiLevel: (Float) -> Unit,
        onAiSpeaking: (Boolean) -> Unit,
        onRouteChanged: (String) -> Unit
    ): Boolean {
        stop()
        onAiLevelCb = onAiLevel
        onAiSpeakingCb = onAiSpeaking
        onRouteChangedCb = onRouteChanged

        requestCallAudioFocus()
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Exception) {
        }

        val routedToBluetooth = applyBestAudioRoute()
        try {
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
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
            .setBufferSizeInBytes(maxOf(minOutBuf * 4, 24000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioRecord = rec
        audioTrack = track
        playbackQueue.clear()
        muted.set(false)
        aiSpeakingFlag.set(false)
        running.set(true)

        track.play()

        // Thread 1: Stream 40ms 16kHz PCM chunks with Bluetooth hiss gate during AI speech
        recordThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            if (routedToBluetooth) {
                try {
                    Thread.sleep(260)
                } catch (_: InterruptedException) {
                }
            }
            if (!running.get()) return@Thread

            try {
                rec.startRecording()
            } catch (_: Exception) {
                return@Thread
            }

            val bytesPerChunk = 1280 // 40ms at 16kHz 16-bit mono
            val buf = ByteArray(bytesPerChunk)
            val silenceChunk = ByteArray(bytesPerChunk)
            var bargeInHoldFrames = 0

            while (running.get()) {
                val read = rec.read(buf, 0, buf.size)
                if (read <= 0) continue

                if (muted.get()) {
                    mainHandler.post { onMicLevel(0f) }
                    continue
                }

                val chunk = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                val rawRms = computeRawRms(chunk)
                val level = ((rawRms / 4200.0).toFloat()).coerceIn(0f, 1f)

                if (aiSpeakingFlag.get()) {
                    // Suppress low-level BT hiss/echo while tutor speaks; allow real voice to interrupt
                    if (rawRms >= 1150.0) {
                        bargeInHoldFrames = 14
                    }
                    if (bargeInHoldFrames > 0) {
                        bargeInHoldFrames--
                        mainHandler.post { onMicLevel(level) }
                        onMicPcm16k(chunk)
                    } else {
                        mainHandler.post { onMicLevel(0f) }
                        onMicPcm16k(silenceChunk)
                    }
                } else {
                    bargeInHoldFrames = 0
                    mainHandler.post { onMicLevel(level) }
                    onMicPcm16k(chunk)
                }
            }
            mainHandler.post { onMicLevel(0f) }
        }.apply {
            name = "LiveMicThread"
            start()
        }

        // Thread 2: Stream 24kHz PCM native voice from Gemini Live API
        playThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var speakingNow = false
            while (running.get()) {
                val item = try {
                    playbackQueue.poll(420, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }

                if (item == null) {
                    if (speakingNow) {
                        speakingNow = false
                        aiSpeakingFlag.set(false)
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
                    aiSpeakingFlag.set(true)
                    mainHandler.post { onAiSpeakingCb?.invoke(true) }
                }

                val level = ((computeRawRms(pcm) / 5800.0).toFloat()).coerceIn(0f, 1f)
                mainHandler.post { onAiLevelCb?.invoke(level) }

                var offset = 0
                val sliceSize = 1920 // 40ms at 24kHz 16-bit mono
                while (offset < pcm.size && running.get() && gen == playbackGen.get()) {
                    val count = minOf(sliceSize, pcm.size - offset)
                    synchronized(trackLock) {
                        if (running.get() && gen == playbackGen.get()) {
                            try {
                                track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    offset += count
                }
            }
            aiSpeakingFlag.set(false)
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

    @Suppress("DEPRECATION")
    private fun applyBestAudioRoute(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val available = audioManager.availableCommunicationDevices
                val ble = available.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                val sco = available.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                val wired = available.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                val speaker = available.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

                val chosen = ble ?: sco ?: wired ?: speaker
                if (chosen != null) {
                    val ok = audioManager.setCommunicationDevice(chosen)
                    val label = when (chosen.type) {
                        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                            val name = chosen.productName?.toString()?.take(14).orEmpty()
                            if (name.isNotBlank()) "BT: $name" else "Bluetooth"
                        }
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> "Headset"
                        else -> "Speaker"
                    }
                    mainHandler.post { onRouteChangedCb?.invoke(label) }
                    return ok && (chosen == ble || chosen == sco)
                }
            } catch (_: Exception) {
            }
        }

        return try {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hasBt = outputs.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            }
            val hasWired = outputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            when {
                hasBt -> {
                    audioManager.isSpeakerphoneOn = false
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    mainHandler.post { onRouteChangedCb?.invoke("Bluetooth") }
                    true
                }
                hasWired -> {
                    audioManager.isSpeakerphoneOn = false
                    mainHandler.post { onRouteChangedCb?.invoke("Headset") }
                    false
                }
                else -> {
                    audioManager.isSpeakerphoneOn = true
                    mainHandler.post { onRouteChangedCb?.invoke("Speaker") }
                    false
                }
            }
        } catch (_: Exception) {
            mainHandler.post { onRouteChangedCb?.invoke("Speaker") }
            false
        }
    }

    private fun requestCallAudioFocus() {
        try {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } catch (_: Exception) {
        }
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
        aiSpeakingFlag.set(false)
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
        aiSpeakingFlag.set(false)
        playbackGen.incrementAndGet()
        playbackQueue.clear()

        try {
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        } catch (_: Exception) {
        }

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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
                audioManager.isSpeakerphoneOn = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {
        }

        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } catch (_: Exception) {
        }
    }

    private fun computeRawRms(pcmBytes: ByteArray): Double {
        val samples = pcmBytes.size / 2
        if (samples <= 0) return 0.0
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumSq += sample * sample
            i += 2
        }
        return sqrt(sumSq / samples.toDouble())
    }
}
