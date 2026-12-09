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
    private enum class RouteType { BT_HEADSET, BT_A2DP_SPEAKER, WIRED_HEADSET, PHONE_SPEAKER }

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

    @Volatile private var activeRoute = RouteType.PHONE_SPEAKER
    @Volatile private var activeA2dpDevice: AudioDeviceInfo? = null

    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    private val playbackQueue = LinkedBlockingQueue<Pair<Long, ByteArray>>()
    private val trackLock = Any()

    private var onAiLevelCb: ((Float) -> Unit)? = null
    private var onAiSpeakingCb: ((Boolean) -> Unit)? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) refreshRouteIfNeeded()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) refreshRouteIfNeeded()
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        onMicPcm16k: (ByteArray) -> Unit,
        onMicLevel: (Float) -> Unit,
        onAiLevel: (Float) -> Unit,
        onAiSpeaking: (Boolean) -> Unit
    ): Boolean {
        stop()
        onAiLevelCb = onAiLevel
        onAiSpeakingCb = onAiSpeaking

        val route = applyBestAudioRoute()
        activeRoute = route
        requestAudioFocus(useMedia = (route == RouteType.BT_A2DP_SPEAKER))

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

        // Use VOICE_RECOGNITION when playing to an A2DP Bluetooth speaker so Android does not hijack A2DP output
        val micSource = if (route == RouteType.BT_A2DP_SPEAKER) {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        } else {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        }

        val rec = AudioRecord(
            micSource,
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

        val track = buildAudioTrack(useMedia = (route == RouteType.BT_A2DP_SPEAKER))

        audioRecord = rec
        synchronized(trackLock) {
            audioTrack = track
            track.play()
        }
        playbackQueue.clear()
        muted.set(false)
        aiSpeakingFlag.set(false)
        running.set(true)

        // Thread 1: Stream 40ms 16kHz PCM chunks with echo/static gate during AI speech
        recordThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            if (route == RouteType.BT_HEADSET) {
                try {
                    Thread.sleep(280)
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
                    val gate = if (activeRoute == RouteType.BT_A2DP_SPEAKER) 1550.0 else 1150.0
                    if (rawRms >= gate) {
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
                                audioTrack?.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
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

    private fun buildAudioTrack(useMedia: Boolean): AudioTrack {
        val outSampleRate = 24000
        val minOutBuf = AudioTrack.getMinBufferSize(
            outSampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val usage = if (useMedia) {
            AudioAttributes.USAGE_MEDIA
        } else {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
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

        if (useMedia) {
            activeA2dpDevice?.let { dev ->
                try {
                    track.preferredDevice = dev
                } catch (_: Exception) {
                }
            }
        }
        return track
    }

    private fun refreshRouteIfNeeded() {
        val prevRoute = activeRoute
        val prevA2dpId = activeA2dpDevice?.id
        val nextRoute = applyBestAudioRoute()
        activeRoute = nextRoute

        val needNewTrack = (prevRoute == RouteType.BT_A2DP_SPEAKER) != (nextRoute == RouteType.BT_A2DP_SPEAKER) ||
            (nextRoute == RouteType.BT_A2DP_SPEAKER && prevA2dpId != activeA2dpDevice?.id)

        if (needNewTrack) {
            requestAudioFocus(useMedia = (nextRoute == RouteType.BT_A2DP_SPEAKER))
            synchronized(trackLock) {
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {
                }
                if (running.get()) {
                    val fresh = buildAudioTrack(useMedia = (nextRoute == RouteType.BT_A2DP_SPEAKER))
                    audioTrack = fresh
                    fresh.play()
                } else {
                    audioTrack = null
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyBestAudioRoute(): RouteType {
        val outputs = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (_: Exception) {
            emptyArray()
        }
        val a2dpDevice = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        activeA2dpDevice = a2dpDevice

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val commDevices = audioManager.availableCommunicationDevices
                val ble = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                val sco = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                val btComm = ble ?: sco

                // 1. Prefer Bluetooth earbuds/headsets (full duplex audio + mic)
                if (btComm != null) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    if (audioManager.setCommunicationDevice(btComm)) {
                        return RouteType.BT_HEADSET
                    }
                }

                // 2. Next prefer Bluetooth A2DP speakers (or buds when SCO is unavailable)
                if (a2dpDevice != null) {
                    audioManager.clearCommunicationDevice()
                    audioManager.mode = AudioManager.MODE_NORMAL
                    audioManager.isSpeakerphoneOn = false
                    return RouteType.BT_A2DP_SPEAKER
                }

                // 3. Wired / USB headset
                val wired = commDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                if (wired != null) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.setCommunicationDevice(wired)
                    return RouteType.WIRED_HEADSET
                }

                // 4. Fallback to built-in phone speaker
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                val speaker = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    audioManager.setCommunicationDevice(speaker)
                } else {
                    audioManager.isSpeakerphoneOn = true
                }
                return RouteType.PHONE_SPEAKER
            } catch (_: Exception) {
            }
        }

        // Android 8-11 fallback
        return try {
            val hasSco = outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            val hasWired = outputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            when {
                hasSco -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = false
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    RouteType.BT_HEADSET
                }
                a2dpDevice != null -> {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                    audioManager.isSpeakerphoneOn = false
                    audioManager.mode = AudioManager.MODE_NORMAL
                    RouteType.BT_A2DP_SPEAKER
                }
                hasWired -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = false
                    RouteType.WIRED_HEADSET
                }
                else -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = true
                    RouteType.PHONE_SPEAKER
                }
            }
        } catch (_: Exception) {
            RouteType.PHONE_SPEAKER
        }
    }

    private fun requestAudioFocus(useMedia: Boolean) {
        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            val usage = if (useMedia) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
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
        activeA2dpDevice = null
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
