package com.deutschvoice.app

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class GeminiLiveAgent {
    private val liveModels = listOf(
        "models/gemini-4-live",
        "models/gemini-3.1-flash-live-preview",
        "models/gemini-2.5-flash-native-audio-preview-12-2025"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var socket: WebSocket? = null
    private val active = AtomicBoolean(false)
    private val setupDone = AtomicBoolean(false)
    private var modelIndex = 0
    private var currentApiKey = ""
    private var currentSystemPrompt = ""
    private var callbacks: Callbacks? = null

    interface Callbacks {
        fun onConnected(modelName: String)
        fun onAiAudioChunk(pcm24k: ByteArray)
        fun onAiTranscriptDelta(text: String)
        fun onUserTranscriptDelta(text: String)
        fun onInterrupted()
        fun onTurnComplete()
        fun onError(message: String)
        fun onClosed()
    }

    fun connect(apiKey: String, plan: BackgroundPlan, listener: Callbacks) {
        disconnect()
        currentApiKey = apiKey.trim()
        currentSystemPrompt = buildBackgroundTutorPrompt(plan)
        callbacks = listener
        modelIndex = 0
        active.set(true)
        openCurrentModel()
    }

    private fun openCurrentModel() {
        if (!active.get()) return
        setupDone.set(false)
        val model = liveModels[modelIndex]
        val url =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$currentApiKey"

        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setupMsg = JSONObject().apply {
                    put("setup", JSONObject().apply {
                        put("model", model)
                        put("generationConfig", JSONObject().apply {
                            put("responseModalities", JSONArray().put("AUDIO"))
                            put("speechConfig", JSONObject().apply {
                                put("voiceConfig", JSONObject().apply {
                                    put("prebuiltVoiceConfig", JSONObject().apply {
                                        put("voiceName", "Aoede")
                                    })
                                })
                            })
                        })
                        put("systemInstruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", currentSystemPrompt)))
                        })
                        put("inputAudioTranscription", JSONObject())
                        put("outputAudioTranscription", JSONObject())
                    })
                }
                webSocket.send(setupMsg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(webSocket, text, model)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerJson(webSocket, bytes.utf8(), model)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!active.get()) return
                if (!setupDone.get() && modelIndex + 1 < liveModels.size) {
                    modelIndex++
                    openCurrentModel()
                    return
                }
                active.set(false)
                if (!setupDone.get()) {
                    callbacks?.onError(reason.ifBlank { "Closed ($code)" })
                } else {
                    callbacks?.onClosed()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!active.get()) return
                if (!setupDone.get() && modelIndex + 1 < liveModels.size) {
                    modelIndex++
                    openCurrentModel()
                    return
                }
                active.set(false)
                val codeInfo = response?.code?.let { " (HTTP $it)" } ?: ""
                callbacks?.onError("${t.message ?: "Connection failed"}$codeInfo")
            }
        })
    }

    private fun handleServerJson(webSocket: WebSocket, raw: String, model: String) {
        if (!active.get()) return
        try {
            val root = JSONObject(raw)

            if (root.has("setupComplete")) {
                if (setupDone.compareAndSet(false, true)) {
                    callbacks?.onConnected(model.removePrefix("models/"))
                    // Prompt tutor to greet and begin Step 1 immediately
                    val kickoff = JSONObject().apply {
                        put("clientContent", JSONObject().apply {
                            put("turns", JSONArray().put(
                                JSONObject().apply {
                                    put("role", "user")
                                    put("parts", JSONArray().put(
                                        JSONObject().put(
                                            "text",
                                            "Start the live voice session now. Greet me warmly in 1 short sentence and immediately teach or prompt Step 1."
                                        )
                                    ))
                                }
                            ))
                            put("turnComplete", true)
                        })
                    }
                    webSocket.send(kickoff.toString())
                }
                return
            }

            val sc = root.optJSONObject("serverContent") ?: return

            if (sc.optBoolean("interrupted", false)) {
                callbacks?.onInterrupted()
            }

            val inTrans = sc.optJSONObject("inputTranscription")?.optString("text", "").orEmpty()
            if (inTrans.isNotEmpty()) {
                callbacks?.onUserTranscriptDelta(inTrans)
            }

            val outTrans = sc.optJSONObject("outputTranscription")?.optString("text", "").orEmpty()
            if (outTrans.isNotEmpty()) {
                callbacks?.onAiTranscriptDelta(outTrans)
            }

            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    val mime = inline.optString("mimeType", "")
                    val data = inline.optString("data", "")
                    if (mime.startsWith("audio/pcm") && data.isNotEmpty()) {
                        val pcm = Base64.decode(data, Base64.DEFAULT)
                        callbacks?.onAiAudioChunk(pcm)
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                callbacks?.onTurnComplete()
            }
        } catch (_: Exception) {
        }
    }

    fun sendMicAudioChunk(pcm16k: ByteArray) {
        if (!active.get() || !setupDone.get()) return
        val ws = socket ?: return
        if (ws.queueSize() > 65_536L) return
        val b64 = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("audio", JSONObject().apply {
                    put("mimeType", "audio/pcm;rate=16000")
                    put("data", b64)
                })
            })
        }
        ws.send(msg.toString())
    }

    fun sendQuickNudge(text: String) {
        if (!active.get() || !setupDone.get()) return
        val ws = socket ?: return
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("text", text)
            })
        }
        ws.send(msg.toString())
    }

    fun disconnect() {
        active.set(false)
        setupDone.set(false)
        try {
            socket?.close(1000, "Session ended")
        } catch (_: Exception) {
        }
        socket = null
    }

    private fun buildBackgroundTutorPrompt(plan: BackgroundPlan): String {
        val unit = plan.unit
        val stageRule = when (unit.stage) {
            CefrStage.A0 -> "The learner knows ALMOST NOTHING in German right now and speaks B1 English. Speak ~85% in clear, simple everyday English and ~15% in slow, crystal-clear native German. Teach ONLY 1 tiny phrase (2 to 4 German words) per turn, explain its literal word-by-word meaning simply, pronounce it clearly, and ask the user to repeat it."
            CefrStage.A1 -> "The learner is at early A1 survival level and speaks B1 English. Use ~60% simple friendly English to coach and ~40% clear German. Build short practical sentences (3 to 7 words) and gently fix mistakes immediately by having them repeat the right version."
            CefrStage.A2 -> "The learner is at A2 level. Speak ~75% natural clear German and ~25% brief English tips only when explaining a trick (like verb order or past tense) or if they ask."
            CefrStage.B1 -> "The learner is training for B1 fluency. Speak ~95% authentic German at a natural conversational pace. Only use English if they ask directly."
        }

        val srsLine = when {
            plan.isSrsSession && plan.duePhrases.isNotEmpty() ->
                "DUE SRS PHRASES TO TEST ALOUD ONE BY ONE: " +
                    plan.duePhrases.joinToString(" | ") { "${it.german} (${it.english})" }
            plan.knownPhrases.isNotEmpty() ->
                "Phrases the learner already practiced earlier (naturally recycle 1-2): " +
                    plan.knownPhrases.joinToString("; ") { "${it.german} = ${it.english}" }
            else -> "This is the learner's very first session from zero."
        }

        return listOf(
            "You are a warm, responsive, human-sounding personal German voice tutor guiding a B1 English speaker smoothly from ZERO German to B1 fluency in the background.",
            "NEVER ask the user to pick a menu or unit—you silently run the lesson plan for them like an expert private tutor on a real voice call.",
            "CURRENT BACKGROUND LESSON: Unit ${unit.number}/32 — ${unit.title} (${unit.stage.code}) | Pass ${plan.masteryStep + 1}/3.",
            "GRAMMAR & VOCAB FOCUS: ${unit.grammarFocus}",
            "EUROPEAN METHOD FOR THIS SESSION: ${plan.method.label} — ${plan.method.coachStyle}",
            stageRule,
            srsLine,
            "LIVE VOICE AGENT RULES:",
            "1. Keep EVERY spoken turn concise (2 to 3 short sentences max) so the conversation feels fast, natural, and interactive like ChatGPT Voice or Gemini Live.",
            "2. Never read markdown symbols, bullet points, or emojis aloud.",
            "3. When switching between English and German, pronounce every German word with an authentic native German accent, slightly slower at A0/A1.",
            "4. If the user sounds confused, silent, or asks in English ('how do I say...?'), answer immediately in simple English and give them one tiny German phrase to repeat.",
            "5. If the user asks to talk about a different topic or level, adapt seamlessly while keeping the European coaching style."
        ).joinToString("\n")
    }
}

class BackgroundProgressAnalyzer {
    private val endpoint =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class SessionAnalysis(
        val newPhrases: List<SrsPhrase>,
        val passedDue: List<String>,
        val missedDue: List<String>
    )

    suspend fun analyzeSession(
        apiKey: String,
        transcript: List<TranscriptLine>,
        duePhrases: List<SrsPhrase>
    ): SessionAnalysis = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(24).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
        }
        val dueList = duePhrases.joinToString(", ") { it.german }
        val prompt = listOf(
            "Analyze this short German voice coaching transcript and extract learning progress.",
            "1. `new_phrases`: 0 to 4 key German words or short phrases taught or practiced well (with concise English meaning).",
            if (dueList.isNotBlank()) "2. From these due SRS phrases [$dueList], list which ones the learner recalled well in `passed_due` and which ones they struggled with in `missed_due`." else "2. Leave `passed_due` and `missed_due` empty.",
            "TRANSCRIPT:",
            convo
        ).joinToString("\n")

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("new_phrases", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("german", JSONObject().put("type", "STRING"))
                            put("english", JSONObject().put("type", "STRING"))
                        })
                        put("required", JSONArray(listOf("german", "english")))
                    })
                })
                put("passed_due", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
                put("missed_due", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put("required", JSONArray(listOf("new_phrases", "passed_due", "missed_due")))
        }

        val payload = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }
            ))
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val req = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext SessionAnalysis(emptyList(), emptyList(), emptyList())
            val body = res.body?.string() ?: return@withContext SessionAnalysis(emptyList(), emptyList(), emptyList())
            val raw = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
            val obj = JSONObject(raw)

            val newArr = obj.optJSONArray("new_phrases") ?: JSONArray()
            val newList = buildList {
                for (i in 0 until newArr.length()) {
                    val item = newArr.getJSONObject(i)
                    val de = item.optString("german", "").trim()
                    if (de.isNotEmpty()) {
                        add(SrsPhrase(german = de, english = item.optString("english", "").trim()))
                    }
                }
            }
            val passedArr = obj.optJSONArray("passed_due") ?: JSONArray()
            val passed = buildList {
                for (i in 0 until passedArr.length()) add(passedArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            val missedArr = obj.optJSONArray("missed_due") ?: JSONArray()
            val missed = buildList {
                for (i in 0 until missedArr.length()) add(missedArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            SessionAnalysis(newList, passed, missed)
        }
    }
}
