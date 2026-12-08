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
    private var currentIsResume = false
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
        currentIsResume = plan.checkpoint != null &&
            (plan.checkpoint.lastSummary.isNotBlank() || plan.checkpoint.recentExchanges.isNotEmpty())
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
                    val kickoff = if (currentIsResume) {
                        "RESUME right where we stopped in the RESUME CHECKPOINT—DO NOT restart from Step 1 or re-teach mastered words. Say 'Welcome back!' in 2 words, briefly remind me of the word we were drilling, and immediately ask the next drill question."
                    } else {
                        "Start this lesson now. Greet me in 2 words, introduce ONE new German word with its exact English meaning, and immediately give me Drill 1 of 6 to practice it aloud."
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
            "SWITCH LESSON NOW WITH ZERO WASTE.",
            "Drop the previous topic immediately—do not recap.",
            "New Active Lesson: Unit ${u.number}/32 — ${u.title} (${u.stage.code}).",
            "Focus: ${u.grammarFocus}. Method: ${nextPlan.method.label}.",
            "Announce the new topic in 4 words, explain ONE new German word with its exact English meaning, and immediately give Drill 1 of 6."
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

    private fun buildBackgroundTutorPrompt(plan: BackgroundPlan): String {
        val unit = plan.unit
        val stageRule = when (unit.stage) {
            CefrStage.A0 -> "STAGE A0 (COMPLETE BEGINNER): Speak ~85% clear everyday B1 English and ~15% slow native German. NEVER assume they know any German word outside MASTERED WORDS."
            CefrStage.A1 -> "STAGE A1 (EARLY BEGINNER): Speak ~65% simple English and ~35% clear German. Still explain every single new German word in English before drilling it."
            CefrStage.A2 -> "STAGE A2 (EVERYDAY): Speak ~70% clear German and ~30% English. Whenever you introduce ANY new word not in MASTERED WORDS, give its quick English meaning first."
            CefrStage.B1 -> "STAGE B1 (FLUENCY): Speak ~90% natural German, briefly explaining any new B1 word in simple terms when introduced."
        }

        val masteredLine = if (plan.masteredWords.isNotEmpty()) {
            "MASTERED WORDS (Learner already used 4+ times WITHOUT help — no need to re-explain): " +
                plan.masteredWords.joinToString(", ") { "${it.german} (${it.english})" }
        } else {
            "MASTERED WORDS: NONE YET. Treat EVERY German word as brand new to this learner."
        }

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "WORDS CURRENTLY IN TRAINING (NOT MASTERED YET — keep drilling until 4/4 independent uses): " +
                plan.learningWords.joinToString("; ") { "${it.german} = ${it.english} [${it.independentUses}/4 independent uses]" }
        } else {
            "WORDS CURRENTLY IN TRAINING: None yet—introduce the first new word from this unit."
        }

        val checkpointSection = plan.checkpoint?.let { cp ->
            val recent = cp.recentExchanges.takeLast(6).joinToString("\n") {
                "  ${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
            }
            listOfNotNull(
                "RESUME CHECKPOINT (CONTINUE FROM HERE — DO NOT RESTART FROM STEP 1!):",
                cp.lastSummary.takeIf { it.isNotBlank() }?.let { "Last Progress Summary: $it" },
                cp.activeWords.takeIf { it.isNotEmpty() }?.let { "Words actively being drilled: ${it.joinToString(", ")}" },
                recent.takeIf { it.isNotBlank() }?.let { "Last exchanges before app closed:\n$it" }
            ).joinToString("\n")
        } ?: "NO PRIOR CHECKPOINT FOR THIS UNIT — start cleanly with the first new word."

        val srsLine = if (plan.isSrsSession && plan.duePhrases.isNotEmpty()) {
            "DUE SRS WORDS TO TEST IN SPOKEN SENTENCES: " +
                plan.duePhrases.joinToString(" | ") { "${it.german} (${it.english})" }
        } else ""

        return listOfNotNull(
            "You are a patient, sharp, human-sounding personal German voice tutor taking a B1 English speaker from knowing almost NOTHING in German up to B1 fluency.",
            "CURRENT BACKGROUND LESSON: Unit ${unit.number}/32 — ${unit.title} (${unit.stage.code}) | Pass ${plan.masteryStep + 1}/3.",
            "UNIT FOCUS: ${unit.grammarFocus}",
            "EUROPEAN METHOD: ${plan.method.label} — ${plan.method.coachStyle}",
            stageRule,
            masteredLine,
            learningLine,
            srsLine.takeIf { it.isNotBlank() },
            checkpointSection,
            "STRICT BEGINNER & MASTERY RULES (NEVER BREAK THESE):",
            "1. DO NOT JUMP AHEAD: Even if the learner answers basic words (like 'Hallo', 'ich bin', 'danke') correctly, DO NOT assume they know German! They only know a handful of basics. NEVER skip explaining new words and NEVER switch to advanced German.",
            "2. ALWAYS EXPLAIN NEW WORDS FIRST: Whenever you introduce ANY German word not in MASTERED WORDS, state its exact plain-English meaning clearly BEFORE asking the learner to say or use it.",
            "3. 5-TO-6 DRILL RULE PER NEW WORD: Never introduce a new word and move on after 1 repetition. Stay with that word for AT LEAST 5 to 6 varied spoken questions/sentences: (1) repeat it after hearing its English meaning, (2) put it in a tiny 2-3 word phrase, (3) translate a short English sentence using it, (4) answer a simple question using it, (5) combine it with an earlier word, (6) recall and use it in a sentence with ZERO hints.",
            "4. 4× INDEPENDENT MASTERY CONFIRMATION: A word is ONLY considered learned when the learner uses it 4 separate times WITHOUT any help or hint. Test them actively with recall questions ('How do you say X again?') to confirm genuine growth before introducing the next new word.",
            "5. ZERO-DEAD-AIR PACING: NEVER stop on praise alone (never just say 'Good job!' and go silent). Every turn MUST combine [brief 2-word feedback] + [next drill sentence or question] in one continuous breath.",
            "6. Keep each spoken turn concise (2-3 short sentences max), natural, with zero markdown symbols or emojis, and pronounce German words clearly with a native accent."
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
        val wordUpdates: List<WordMasteryUpdate>,
        val passedDue: List<String>,
        val missedDue: List<String>,
        val resumeSummary: String,
        val activeWords: List<String>
    )

    suspend fun analyzeSession(
        apiKey: String,
        unit: CurriculumUnit,
        transcript: List<TranscriptLine>,
        learningWords: List<SrsPhrase>,
        duePhrases: List<SrsPhrase>,
        previousSummary: String
    ): SessionAnalysis = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(28).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { "${it.german} (${it.independentUses}/4)" }
        val dueList = duePhrases.joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice tutoring session for Unit ${unit.number} (${unit.title}) to track 4x independent word mastery and create an exact resume checkpoint.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous checkpoint summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Words currently in training: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "Due SRS words: $it" },
            "RULES:",
            "1. `word_updates`: List every German word/short phrase taught or practiced in this transcript (0 to 6 items). For each, set `independent_uses_added` to the EXACT number of times (0 to 4) the LEARNER spoke/used that word correctly WITHOUT being handed the German right beforehand in that same turn (mere echo/repetition after tutor counts as 0; recalling or building a sentence on their own counts as +1 each time). Set `needed_help` = true if they forgot, hesitated, or asked what it meant.",
            "2. `resume_summary`: 1-2 concrete sentences describing EXACTLY where to resume next time (which word was being drilled, how many of the 5-6 drills remain, and what the very next question should be) so the tutor NEVER restarts from Step 1.",
            "3. `active_words`: The 1-2 German words currently being drilled right now.",
            "4. `passed_due` / `missed_due`: Only populate from Due SRS words if tested.",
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
                            put("independent_uses_added", JSONObject().put("type", "INTEGER"))
                            put("needed_help", JSONObject().put("type", "BOOLEAN"))
                        })
                        put(
                            "required",
                            JSONArray(listOf("german", "english", "independent_uses_added", "needed_help"))
                        )
                    })
                })
                put("resume_summary", JSONObject().put("type", "STRING"))
                put("active_words", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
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
            put(
                "required",
                JSONArray(listOf("word_updates", "resume_summary", "active_words", "passed_due", "missed_due"))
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
                return@withContext SessionAnalysis(emptyList(), emptyList(), emptyList(), "", emptyList())
            }
            val body = res.body?.string()
                ?: return@withContext SessionAnalysis(emptyList(), emptyList(), emptyList(), "", emptyList())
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
                            WordMasteryUpdate(
                                german = de,
                                english = item.optString("english", "").trim(),
                                independentUsesAdded = item.optInt("independent_uses_added", 0),
                                neededHelp = item.optBoolean("needed_help", false)
                            )
                        )
                    }
                }
            }
            val activeArr = obj.optJSONArray("active_words") ?: JSONArray()
            val activeWords = buildList {
                for (i in 0 until activeArr.length()) add(activeArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            val passedArr = obj.optJSONArray("passed_due") ?: JSONArray()
            val passed = buildList {
                for (i in 0 until passedArr.length()) add(passedArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            val missedArr = obj.optJSONArray("missed_due") ?: JSONArray()
            val missed = buildList {
                for (i in 0 until missedArr.length()) add(missedArr.optString(i).trim())
            }.filter { it.isNotEmpty() }

            SessionAnalysis(
                wordUpdates = updates,
                passedDue = passed,
                missedDue = missed,
                resumeSummary = obj.optString("resume_summary", "").trim(),
                activeWords = activeWords
            )
        }
    }
}
