package com.deutschvoice.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class WavRecorder {
    private val sampleRate = 16000
    private val recording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null
    private var pcmBuffer = ByteArrayOutputStream()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (recording.get()) return true
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false

        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 2, 4096)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        pcmBuffer = ByteArrayOutputStream()
        audioRecord = rec
        recording.set(true)
        rec.startRecording()

        worker = Thread {
            val chunk = ByteArray(2048)
            while (recording.get()) {
                val read = rec.read(chunk, 0, chunk.size)
                if (read > 0) pcmBuffer.write(chunk, 0, read)
            }
        }.apply { start() }

        return true
    }

    fun stopAndEncodeBase64(): String {
        recording.set(false)
        try {
            worker?.join(1500)
        } catch (_: InterruptedException) {
        }
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        audioRecord?.release()
        audioRecord = null
        worker = null

        val pcm = pcmBuffer.toByteArray()
        val wav = buildWav(pcm)
        return Base64.encodeToString(wav, Base64.NO_WRAP)
    }

    private fun buildWav(pcm: ByteArray): ByteArray {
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
        return header + pcm
    }
}

class VoiceSpeaker(context: Context) {
    private var ready = false
    private var pendingGerman: String? = null
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == "coach_en") {
                        val nextDe = pendingGerman
                        pendingGerman = null
                        if (!nextDe.isNullOrBlank()) {
                            speakGerman(nextDe, 0.78f)
                        }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {}
                override fun onError(utteranceId: String?, errorCode: Int) {}
            })
        }
    }

    fun speakCoachAndGerman(coachEnglish: String, germanTarget: String) {
        if (!ready) return
        val engine = tts ?: return
        engine.stop()
        if (coachEnglish.isNotBlank()) {
            pendingGerman = germanTarget.takeIf { it.isNotBlank() }
            engine.language = Locale.US
            engine.setSpeechRate(1.0f)
            engine.speak(coachEnglish, TextToSpeech.QUEUE_FLUSH, null, "coach_en")
        } else if (germanTarget.isNotBlank()) {
            speakGerman(germanTarget, 0.78f)
        }
    }

    fun speakGerman(text: String, rate: Float = 0.85f) {
        if (!ready || text.isBlank()) return
        val engine = tts ?: return
        pendingGerman = null
        engine.stop()
        engine.language = Locale.GERMANY
        engine.setSpeechRate(rate)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "target_de")
    }

    fun stop() {
        pendingGerman = null
        tts?.stop()
    }

    fun shutdown() {
        pendingGerman = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
