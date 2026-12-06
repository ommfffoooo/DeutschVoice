package com.deutschvoice.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class HandsFreeCallRecorder {
    private val sampleRate = 16000
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recording = AtomicBoolean(false)
    private val suppressAutoCallback = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null
    private var pcmBuffer = ByteArrayOutputStream()

    @SuppressLint("MissingPermission")
    fun startListening(
        onLevel: (Float) -> Unit,
        onAutoCaptured: (String) -> Unit
    ): Boolean {
        cancel()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false

        val bufBytes = maxOf(minBuf * 2, 6400)
        var rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufBytes
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufBytes
            )
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        pcmBuffer = ByteArrayOutputStream()
        audioRecord = rec
        suppressAutoCallback.set(false)
        recording.set(true)
        rec.startRecording()

        worker = Thread {
            val shortChunk = ShortArray(1600) // 100ms
            val byteChunk = ByteArray(shortChunk.size * 2)
            var speechDetected = false
            var speechMs = 0L
            var silenceAfterSpeechMs = 0L
            var totalMs = 0L
            val speechThreshold = 700.0

            while (recording.get()) {
                val read = rec.read(shortChunk, 0, shortChunk.size)
                if (read <= 0) continue

                var sumSq = 0.0
                for (i in 0 until read) {
                    val s = shortChunk[i].toInt()
                    sumSq += s * s
                    byteChunk[i * 2] = (s and 0xFF).toByte()
                    byteChunk[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                }
                synchronized(pcmBuffer) {
                    pcmBuffer.write(byteChunk, 0, read * 2)
                }

                val rms = sqrt(sumSq / read.toDouble())
                val normLevel = ((rms / 5500.0).toFloat()).coerceIn(0f, 1f)
                mainHandler.post { onLevel(normLevel) }

                val chunkMs = (read * 1000L) / sampleRate
                totalMs += chunkMs

                if (rms > speechThreshold) {
                    speechDetected = true
                    speechMs += chunkMs
                    silenceAfterSpeechMs = 0L
                } else if (speechDetected) {
                    silenceAfterSpeechMs += chunkMs
                }

                // 2.2s pause gives beginners breathing room to think between words
                if ((speechDetected && speechMs >= 300L && silenceAfterSpeechMs >= 2200L) || totalMs >= 28000L) {
                    recording.set(false)
                    break
                }
            }

            try {
                rec.stop()
            } catch (_: Exception) {
            }
            rec.release()
            audioRecord = null
            mainHandler.post { onLevel(0f) }

            if (!suppressAutoCallback.get() && speechDetected) {
                val b64 = encodeCurrentBuffer()
                mainHandler.post { onAutoCaptured(b64) }
            }
        }.apply { start() }

        return true
    }

    fun stopNowAndEncode(): String {
        suppressAutoCallback.set(true)
        recording.set(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            worker?.join(1000)
        } catch (_: InterruptedException) {
        }
        worker = null
        return encodeCurrentBuffer()
    }

    fun cancel() {
        suppressAutoCallback.set(true)
        recording.set(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            worker?.join(600)
        } catch (_: InterruptedException) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        worker = null
    }

    private fun encodeCurrentBuffer(): String {
        val pcm = synchronized(pcmBuffer) { pcmBuffer.toByteArray() }
        if (pcm.isEmpty()) return ""
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        return Base64.encodeToString(header + pcm, Base64.NO_WRAP)
    }
}

class CallVoiceSpeaker(context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var ready = false
    private var tts: TextToSpeech? = null
    private var pendingGerman: String? = null
    private var pendingGermanRate: Float = 0.78f
    private var currentOnDone: (() -> Unit)? = null
    private var queuedStartAction: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    handleUtteranceDone(utteranceId)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handleUtteranceDone(utteranceId)
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    handleUtteranceDone(utteranceId)
                }
            })
            val action = queuedStartAction
            queuedStartAction = null
            if (ready && action != null) {
                mainHandler.post { action() }
            }
        }
    }

    private fun handleUtteranceDone(utteranceId: String?) {
        if (utteranceId == "call_en") {
            val nextDe = pendingGerman
            val nextRate = pendingGermanRate
            pendingGerman = null
            if (!nextDe.isNullOrBlank()) {
                mainHandler.postDelayed({ speakGermanInternal(nextDe, nextRate) }, 220L)
                return
            }
        }
        val cb = currentOnDone
        currentOnDone = null
        if (cb != null) {
            mainHandler.post { cb() }
        }
    }

    // Speaks English coaching in crisp US English, pauses briefly, then speaks German in native German voice
    fun speakCoachAndGerman(
        englishCoach: String,
        germanPhrase: String,
        germanRate: Float,
        onFinished: () -> Unit
    ) {
        if (!ready) {
            queuedStartAction = { speakCoachAndGerman(englishCoach, germanPhrase, germanRate, onFinished) }
            return
        }
        val engine = tts ?: run {
            mainHandler.post { onFinished() }
            return
        }
        stop()
        currentOnDone = onFinished
        if (englishCoach.isNotBlank()) {
            pendingGerman = germanPhrase.takeIf { it.isNotBlank() }
            pendingGermanRate = germanRate
            engine.language = Locale.US
            engine.setSpeechRate(1.0f)
            engine.speak(englishCoach, TextToSpeech.QUEUE_FLUSH, null, "call_en")
        } else if (germanPhrase.isNotBlank()) {
            speakGermanInternal(germanPhrase, germanRate)
        } else {
            currentOnDone = null
            mainHandler.post { onFinished() }
        }
    }

    fun speakGerman(text: String, rate: Float = 0.72f, onFinished: (() -> Unit)? = null) {
        if (!ready || text.isBlank()) {
            onFinished?.let { mainHandler.post { it() } }
            return
        }
        stop()
        currentOnDone = onFinished
        speakGermanInternal(text, rate)
    }

    private fun speakGermanInternal(text: String, rate: Float) {
        val engine = tts ?: return
        engine.language = Locale.GERMANY
        engine.setSpeechRate(rate)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "call_de")
    }

    fun stop() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingGerman = null
        currentOnDone = null
        queuedStartAction = null
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
