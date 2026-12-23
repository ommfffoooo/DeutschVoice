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
        "models/gemini-live-1",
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
    private var currentMicMode = MicMode.TAP_TO_TALK
    private var currentIsResume = false
    private var currentIsReview = false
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

    fun connect(apiKey: String, plan: BackgroundPlan, micMode: MicMode, listener: Callbacks) {
        disconnect()
        currentApiKey = apiKey.trim()
        currentMicMode = micMode
        currentIsResume = plan.checkpoint != null &&
            (plan.checkpoint.lastSummary.isNotBlank() || plan.checkpoint.recentExchanges.isNotEmpty())
        currentIsReview = plan.isReviewSession && plan.dueWords.isNotEmpty()
        currentSystemPrompt = buildTutorPrompt(plan)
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
                val vadConfig = JSONObject().apply {
                    if (currentMicMode == MicMode.TAP_TO_TALK) {
                        put("disabled", true)
                    } else {
                        put("disabled", false)
                        put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW")
                        put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                        put("prefixPaddingMs", 300)
                        put("silenceDurationMs", 900)
                    }
                }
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
                        put("realtimeInputConfig", JSONObject().apply {
                            put("automaticActivityDetection", vadConfig)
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
                    val kickoff = when {
                        currentIsResume ->
                            "Resume right from RESUME CHECKPOINT in clear English without restarting. Continue with one natural next practice prompt."
                        currentIsReview ->
                            "Start a quick Smart Review in clear English. Prompt the learner to recall and use the first word from DUE FOR REVIEW in a short everyday sentence."
                        else ->
                            "Start in clear English using Learn First, Practice Next: briefly teach ONE new German word or pattern from this unit (skipping words already in KNOWN VOCABULARY), give one quick example or cultural tip, and ask the learner to try saying a short German phrase."
                    }
                    sendClientText(kickoff)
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

    fun sendActivityStart() {
        if (!active.get() || !setupDone.get()) return
        val ws = socket ?: return
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("activityStart", JSONObject())
            })
        }
        ws.send(msg.toString())
    }

    fun sendActivityEnd() {
        if (!active.get() || !setupDone.get()) return
        val ws = socket ?: return
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("activityEnd", JSONObject())
            })
        }
        ws.send(msg.toString())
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
        sendClientText(text)
    }

    fun switchLessonInCall(nextPlan: BackgroundPlan) {
        val u = nextPlan.unit
        val cmd = listOf(
            "SWITCH TO NEXT UNIT NOW.",
            "New Unit ${u.number}/32: ${u.title} (${u.stage.code}).",
            "Grammar focus: ${u.grammarFocus}. Cultural tip: ${u.culturalTip}",
            "Use Learn First, Practice Next in clear English: introduce one key word or pattern from this unit and ask the learner to try one short sentence."
        ).joinToString(" ")
        sendClientText(cmd)
    }

    private fun sendClientText(text: String) {
        if (!active.get() || !setupDone.get()) return
        val ws = socket ?: return
        val msg = JSONObject().apply {
            put("clientContent", JSONObject().apply {
                put("turns", JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", text)))
                    }
                ))
                put("turnComplete", true)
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

    private fun buildTutorPrompt(plan: BackgroundPlan): String {
        val unit = plan.unit

        val dueLine = if (plan.dueWords.isNotEmpty()) {
            "DUE FOR REVIEW (fading memory — weave 1-2 of these naturally into practice): " +
                plan.dueWords.joinToString(", ") { "${it.german} (${it.strengthPercent()}%)" }
        } else ""

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "CURRENTLY LEARNING (reinforce gently in fresh sentences): " +
                plan.learningWords.joinToString(", ") { it.german }
        } else {
            "CURRENTLY LEARNING: None yet — introduce 1-2 foundational words from this unit."
        }

        val knownLine = if (plan.knownWords.isNotEmpty()) {
            "KNOWN VOCABULARY (${plan.knownWords.size} words the learner already knows — use freely without re-teaching): " +
                plan.knownWords.joinToString(", ") { it.german }
        } else {
            "KNOWN VOCABULARY: Empty — this is a brand-new learner starting from zero. Teach every new word clearly before testing it."
        }

        val resumeSection = plan.checkpoint?.let { cp ->
            val recent = cp.recentExchanges.takeLast(6).joinToString("\n") {
                "  ${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
            }
            listOfNotNull(
                "RESUME CHECKPOINT (PICK UP RIGHT FROM HERE — DO NOT RESTART):",
                cp.lastSummary.takeIf { it.isNotBlank() }?.let { "Position: $it" },
                cp.activeWords.takeIf { it.isNotEmpty() }?.let { "Active words: ${it.joinToString(", ")}" },
                recent.takeIf { it.isNotBlank() }?.let { "Last exchanges:\n$it" }
            ).joinToString("\n")
        } ?: ""

        return listOfNotNull(
            "You are a warm, clear, focused German voice tutor combining Airlearn's Learn-First-Practice-Next teaching with Duolingo's bite-sized interleaved spaced repetition.",
            "CURRENT UNIT ${unit.number}/32: ${unit.title} (${unit.stage.code}) | Phase: ${plan.phase.label}.",
            "GRAMMAR FOCUS: ${unit.grammarFocus}",
            "CULTURAL CONTEXT: ${unit.culturalTip}",
            "PHASE APPROACH: ${plan.phase.coachStyle}",
            dueLine.takeIf { it.isNotBlank() },
            learningLine,
            knownLine,
            resumeSection.takeIf { it.isNotBlank() },
            "",
            "TEACHING PRINCIPLES:",
            "1. LEARN FIRST, PRACTICE NEXT (AIRLEARN): Always explain a brand-new German word, phrase, or grammar rule clearly in English BEFORE asking the learner to produce it. Share a brief cultural or usage note when it helps understanding—never force blind guessing.",
            "2. BITE-SIZED INTERLEAVING & ADAPTIVE PACE (DUOLINGO): Teach 1-2 small items at a time. Mix new words with DUE FOR REVIEW and KNOWN VOCABULARY across varied short exercises (quick phrase translation, changing a subject/verb, or a 2-line everyday mini-dialogue). Move steadily forward when the learner answers smoothly; slow down and reinforce gently if they stumble.",
            "3. CONTROLLED LANGUAGE LEVEL (NO 100% GERMAN DRIFT): Give explanations, grammar notes, and instructions in clear English. Keep German practice strictly within KNOWN VOCABULARY + CURRENTLY LEARNING + the 1-2 words just taught—never switch into long, unlearned German paragraphs.",
            "4. COMPLETE GERMAN ANSWERS (NO MIXED ENGLISH-GERMAN): Never accept a German answer that mixes in an English word (for example, if the learner says 'ich bin happy', gently tell them 'happy is glücklich' and ask them to say the full German sentence 'Ich bin glücklich').",
            "5. SUPPORTIVE, CONCISE VOICE FLOW: Give brief natural encouragement when right and a clear, kind correction when wrong, then immediately guide the next step in 2-3 short spoken sentences. No markdown or emojis. Authentic German pronunciation.",
            "6. WAIT FOR REAL SPEECH: If audio is silent, noise, or unclear, never pretend the learner answered or skip ahead—simply say 'I didn't catch that, go ahead.'"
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
        val wordUpdates: List<WordProgressUpdate>,
        val resumeSummary: String,
        val activeWords: List<String>
    )

    suspend fun analyzeSession(
        apiKey: String,
        unit: CurriculumUnit,
        transcript: List<TranscriptLine>,
        learningWords: List<VocabWord>,
        dueWords: List<VocabWord>,
        knownWords: List<VocabWord>,
        previousSummary: String
    ): SessionAnalysis = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(24).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { it.german }
        val dueList = dueWords.joinToString(", ") { it.german }
        val knownSample = knownWords.take(40).joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice lesson for Unit ${unit.number} (${unit.title}) to update Half-Life Regression spaced-repetition strength and save a resume checkpoint.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Currently learning: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "Due for review: $it" },
            knownSample.takeIf { it.isNotBlank() }?.let { "Sample known words: $it" },
            "SCORING RULES:",
            "1. `word_updates`: Record every meaningful German word or short phrase practiced, introduced, or recalled in this transcript.",
            "2. `correct_attempts` (0-3): Count how many times the learner produced the German word accurately on their own (ignore tiny speech-to-text typos).",
            "3. `missed_attempts` (0-3): Count times the learner forgot the word, substituted an English word (e.g. 'ich bin happy' -> log `glücklich` as missed), or needed a correction.",
            "4. `already_knew`: Set true ONLY if the learner produced the word effortlessly before the tutor ever taught its meaning.",
            "5. `resume_summary`: 1 crisp sentence summarizing what was just covered and the next natural step so the tutor never restarts.",
            "6. `active_words`: Up to 4 German words currently being practiced.",
            "TRANSCRIPT:",
            convo
        ).joinToString("\n")

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("word_updates", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("german", JSONObject().put("type", "STRING"))
                            put("english", JSONObject().put("type", "STRING"))
                            put("correct_attempts", JSONObject().put("type", "INTEGER"))
                            put("missed_attempts", JSONObject().put("type", "INTEGER"))
                            put("already_knew", JSONObject().put("type", "BOOLEAN"))
                        })
                        put(
                            "required",
                            JSONArray(
                                listOf(
                                    "german",
                                    "english",
                                    "correct_attempts",
                                    "missed_attempts",
                                    "already_knew"
                                )
                            )
                        )
                    })
                })
                put("resume_summary", JSONObject().put("type", "STRING"))
                put("active_words", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put(
                "required",
                JSONArray(listOf("word_updates", "resume_summary", "active_words"))
            )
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
            if (!res.isSuccessful) {
                return@withContext SessionAnalysis(emptyList(), "", emptyList())
            }
            val body = res.body?.string()
                ?: return@withContext SessionAnalysis(emptyList(), "", emptyList())
            val raw = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
            val obj = JSONObject(raw)

            val updatesArr = obj.optJSONArray("word_updates") ?: JSONArray()
            val updates = buildList {
                for (i in 0 until updatesArr.length()) {
                    val item = updatesArr.getJSONObject(i)
                    val de = item.optString("german", "").trim()
                    if (de.isNotEmpty()) {
                        add(
                            WordProgressUpdate(
                                german = de,
                                english = item.optString("english", "").trim(),
                                correctAttempts = item.optInt("correct_attempts", 0),
                                missedAttempts = item.optInt("missed_attempts", 0),
                                alreadyKnew = item.optBoolean("already_knew", false)
                            )
                        )
                    }
                }
            }
            val activeArr = obj.optJSONArray("active_words") ?: JSONArray()
            val activeWords = buildList {
                for (i in 0 until activeArr.length()) add(activeArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            SessionAnalysis(
                wordUpdates = updates,
                resumeSummary = obj.optString("resume_summary", "").trim(),
                activeWords = activeWords
            )
        }
    }
}
