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
    private val manualCaptureMode = AtomicBoolean(true)
    private val manualCapturing = AtomicBoolean(false)
    private val aiSpeakingFlag = AtomicBoolean(false)
    private val aiEndedAtMs = AtomicLong(0L)
    private val playbackGen = AtomicLong(0L)

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    @Volatile private var activeRoute = RouteType.PHONE_SPEAKER
    @Volatile private var activeOutputDevice: AudioDeviceInfo? = null
    @Volatile private var activeInputDevice: AudioDeviceInfo? = null

    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    private val playbackQueue = LinkedBlockingQueue<Pair<Long, ByteArray>>()
    private val trackLock = Any()

    private var onAiLevelCb: ((Float) -> Unit)? = null
    private var onAiSpeakingCb: ((Boolean) -> Unit)? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) {
                Thread { if (running.get()) refreshRouteIfNeeded() }.start()
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (running.get()) {
                Thread { if (running.get()) refreshRouteIfNeeded() }.start()
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        manualMode: Boolean,
        onMicPcm16k: (ByteArray) -> Unit,
        onMicLevel: (Float) -> Unit,
        onAiLevel: (Float) -> Unit,
        onAiSpeaking: (Boolean) -> Unit
    ): Boolean {
        stop()
        onAiLevelCb = onAiLevel
        onAiSpeakingCb = onAiSpeaking
        manualCaptureMode.set(manualMode)
        manualCapturing.set(false)

        val route = applyBestAudioRoute()
        activeRoute = route
        val useA2dpMedia = (route == RouteType.BT_A2DP_SPEAKER)
        requestAudioFocus(useMedia = useA2dpMedia)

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

        val micSource = if (useA2dpMedia) {
            MediaRecorder.AudioSource.MIC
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

        if (!useA2dpMedia) {
            activeInputDevice?.let { inDev ->
                try {
                    rec.preferredDevice = inDev
                } catch (_: Exception) {
                }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)?.apply {
                enabled = true
            }
        }

        val track = buildAudioTrack(useMedia = useA2dpMedia)

        audioRecord = rec
        synchronized(trackLock) {
            audioTrack = track
            track.play()
        }
        playbackQueue.clear()
        muted.set(false)
        aiSpeakingFlag.set(false)
        aiEndedAtMs.set(0L)
        running.set(true)

        // Thread 1: Stream 40ms 16kHz PCM chunks (Tap-to-Talk gated or Open-Mic noise-gated)
        recordThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            if (route == RouteType.BT_HEADSET) {
                try {
                    Thread.sleep(200)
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

            var bargeInConfirmFrames = 0
            var bargeInHoldFrames = 0
            var listenConfirmFrames = 0
            var listenHoldFrames = 0

            while (running.get()) {
                val read = rec.read(buf, 0, buf.size)
                if (read <= 0) continue

                // Mode A: Tap-to-Talk -> send zero audio unless user explicitly tapped Speak
                if (manualCaptureMode.get()) {
                    if (manualCapturing.get() && !muted.get()) {
                        val chunk = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                        val rawRms = computeRawRms(chunk)
                        val level = ((rawRms / 4200.0).toFloat()).coerceIn(0f, 1f)
                        mainHandler.post { onMicLevel(level) }
                        onMicPcm16k(chunk)
                    } else {
                        mainHandler.post { onMicLevel(0f) }
                    }
                    continue
                }

                // Mode B: Open Mic -> noise gate + post-AI echo-tail mute
                if (muted.get()) {
                    bargeInConfirmFrames = 0
                    bargeInHoldFrames = 0
                    listenConfirmFrames = 0
                    listenHoldFrames = 0
                    mainHandler.post { onMicLevel(0f) }
                    onMicPcm16k(silenceChunk)
                    continue
                }

                val chunk = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                val rawRms = computeRawRms(chunk)
                val level = ((rawRms / 4200.0).toFloat()).coerceIn(0f, 1f)

                if (aiSpeakingFlag.get()) {
                    listenConfirmFrames = 0
                    listenHoldFrames = 0
                    val bargeGate = if (activeRoute == RouteType.BT_A2DP_SPEAKER) 1900.0 else 1200.0
                    if (rawRms >= bargeGate) {
                        bargeInConfirmFrames++
                        if (bargeInConfirmFrames >= 2) {
                            bargeInHoldFrames = 14
                        }
                    } else {
                        bargeInConfirmFrames = 0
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
                    bargeInConfirmFrames = 0
                    bargeInHoldFrames = 0

                    val endedAt = aiEndedAtMs.get()
                    val tailMs = if (activeRoute == RouteType.BT_A2DP_SPEAKER) 600L else 420L
                    val inEchoTail = endedAt > 0L && (System.currentTimeMillis() - endedAt) < tailMs

                    if (inEchoTail) {
                        listenConfirmFrames = 0
                        listenHoldFrames = 0
                        mainHandler.post { onMicLevel(0f) }
                        onMicPcm16k(silenceChunk)
                        continue
                    }

                    val listenGate = if (activeRoute == RouteType.BT_A2DP_SPEAKER) 440.0 else 280.0
                    if (rawRms >= listenGate) {
                        listenConfirmFrames++
                        if (listenConfirmFrames >= 2) {
                            listenHoldFrames = 18
                        }
                    } else {
                        listenConfirmFrames = 0
                    }

                    if (listenHoldFrames > 0) {
                        listenHoldFrames--
                        mainHandler.post { onMicLevel(level) }
                        onMicPcm16k(chunk)
                    } else {
                        mainHandler.post { onMicLevel(0f) }
                        onMicPcm16k(silenceChunk)
                    }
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
                        aiEndedAtMs.set(System.currentTimeMillis())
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
                    aiEndedAtMs.set(0L)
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

    fun setManualCapturing(capturing: Boolean) {
        manualCapturing.set(capturing)
    }

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
    }

    private fun buildAudioTrack(useMedia: Boolean): AudioTrack {
        val outSampleRate = 24000
        val minOutBuf = AudioTrack.getMinBufferSize(
            outSampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val attrs = if (useMedia) {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        } else {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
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

        activeOutputDevice?.let { dev ->
            try {
                track.preferredDevice = dev
            } catch (_: Exception) {
            }
        }
        return track
    }

    private fun refreshRouteIfNeeded() {
        val prevRoute = activeRoute
        val prevOutId = activeOutputDevice?.id
        val nextRoute = applyBestAudioRoute()
        activeRoute = nextRoute

        val changed = prevRoute != nextRoute || prevOutId != activeOutputDevice?.id
        if (changed) {
            val useMedia = (nextRoute == RouteType.BT_A2DP_SPEAKER)
            requestAudioFocus(useMedia = useMedia)
            synchronized(trackLock) {
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {
                }
                if (running.get()) {
                    val fresh = buildAudioTrack(useMedia = useMedia)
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
        val inputs = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        } catch (_: Exception) {
            emptyArray()
        }

        val a2dpDevice = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val commDevices = audioManager.availableCommunicationDevices
                val ble = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                val sco = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                val btComm = ble ?: sco

                val matchingBtInput = inputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }

                // 1. Prefer Bluetooth earbuds/headsets (verify SCO/BLE activates)
                if (btComm != null && matchingBtInput != null) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = false
                    if (audioManager.setCommunicationDevice(btComm)) {
                        var verified = false
                        for (attempt in 0 until 7) {
                            if (audioManager.communicationDevice?.id == btComm.id) {
                                verified = true
                                break
                            }
                            try {
                                Thread.sleep(100)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                        if (verified) {
                            activeOutputDevice = btComm
                            activeInputDevice = matchingBtInput
                            return RouteType.BT_HEADSET
                        }
                    }
                    audioManager.clearCommunicationDevice()
                }

                // 2. Prefer Bluetooth A2DP speaker (or buds whose SCO link failed)
                if (a2dpDevice != null) {
                    audioManager.clearCommunicationDevice()
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                    audioManager.isSpeakerphoneOn = false
                    audioManager.mode = AudioManager.MODE_NORMAL
                    activeOutputDevice = a2dpDevice
                    activeInputDevice = null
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
                    activeOutputDevice = wired
                    activeInputDevice = null
                    return RouteType.WIRED_HEADSET
                }

                // 4. Fallback to built-in phone speaker
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                val speaker = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    audioManager.setCommunicationDevice(speaker)
                    activeOutputDevice = speaker
                } else {
                    audioManager.isSpeakerphoneOn = true
                    activeOutputDevice = null
                }
                activeInputDevice = null
                return RouteType.PHONE_SPEAKER
            } catch (_: Exception) {
            }
        }

        // Android 8-11 fallback
        return try {
            val scoOut = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            val scoIn = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            val wiredOut = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            when {
                scoOut != null && scoIn != null -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = false
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    activeOutputDevice = scoOut
                    activeInputDevice = scoIn
                    RouteType.BT_HEADSET
                }
                a2dpDevice != null -> {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                    audioManager.isSpeakerphoneOn = false
                    audioManager.mode = AudioManager.MODE_NORMAL
                    activeOutputDevice = a2dpDevice
                    activeInputDevice = null
                    RouteType.BT_A2DP_SPEAKER
                }
                wiredOut != null -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = false
                    activeOutputDevice = wiredOut
                    activeInputDevice = null
                    RouteType.WIRED_HEADSET
                }
                else -> {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.isSpeakerphoneOn = true
                    activeOutputDevice = null
                    activeInputDevice = null
                    RouteType.PHONE_SPEAKER
                }
            }
        } catch (_: Exception) {
            activeOutputDevice = null
            activeInputDevice = null
            RouteType.PHONE_SPEAKER
        }
    }

    private fun requestAudioFocus(useMedia: Boolean) {
        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            val attrs = if (useMedia) {
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            } else {
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            }
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } catch (_: Exception) {
        }
    }

    fun enqueueAiPcm24k(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        playbackQueue.offer(playbackGen.get() to pcmBytes)
    }

    fun interruptPlayback() {
        playbackGen.incrementAndGet()
        playbackQueue.clear()
        aiSpeakingFlag.set(false)
        aiEndedAtMs.set(0L)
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
        manualCapturing.set(false)
        aiSpeakingFlag.set(false)
        aiEndedAtMs.set(0L)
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
        activeOutputDevice = null
        activeInputDevice = null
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
