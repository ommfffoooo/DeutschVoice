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
        "models/gemini-3.8-live",
        "models/gemini-3.1-flash-live-preview"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private var socket: WebSocket? = null
    private val active = AtomicBoolean(false)
    private val setupDone = AtomicBoolean(false)
    private val activityOpen = AtomicBoolean(false)
    private val sendLock = Any()

    private var modelIndex = 0
    private var currentApiKey = ""
    private var currentSystemPrompt = ""
    private var currentMicMode = MicMode.TAP_TO_TALK
    private var currentIsResume = false
    private var currentLesson = LessonType.VOCAB_CULTURE
    private var callbacks: Callbacks? = null

    interface Callbacks {
        fun onConnected(modelName: String)
        fun onAiAudioChunk(pcm24k: ByteArray)
        fun onAiTranscriptDelta(text: String)
        fun onUserTranscriptDelta(text: String)
        fun onInterrupted()
        fun onTurnComplete()
        fun onError(message: String)
        fun onClosed(code: Int, reason: String)
    }

    fun connect(apiKey: String, plan: BackgroundPlan, micMode: MicMode, listener: Callbacks) {
        disconnect()
        currentApiKey = apiKey.trim()
        currentMicMode = micMode
        currentLesson = plan.lesson
        currentIsResume = plan.checkpoint != null &&
            (plan.checkpoint.lastSummary.isNotBlank() || plan.checkpoint.recentExchanges.isNotEmpty())
        currentSystemPrompt = buildTutorPrompt(plan)
        callbacks = listener
        modelIndex = 0
        activityOpen.set(false)
        active.set(true)
        openCurrentModel()
    }

    private fun openCurrentModel() {
        if (!active.get()) return
        setupDone.set(false)
        activityOpen.set(false)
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
                safeSend(webSocket, setupMsg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(text, model)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerJson(bytes.utf8(), model)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try {
                    webSocket.close(1000, null)
                } catch (_: Throwable) {
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!active.get()) return
                activityOpen.set(false)
                if (!setupDone.get() && modelIndex + 1 < liveModels.size) {
                    modelIndex++
                    openCurrentModel()
                    return
                }
                active.set(false)
                if (!setupDone.get()) {
                    callbacks?.onError(reason.ifBlank { "Closed ($code)" })
                } else {
                    callbacks?.onClosed(code, reason)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!active.get()) return
                activityOpen.set(false)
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

    private fun handleServerJson(raw: String, model: String) {
        if (!active.get()) return
        try {
            val root = JSONObject(raw)

            if (root.has("setupComplete")) {
                if (setupDone.compareAndSet(false, true)) {
                    callbacks?.onConnected(model.removePrefix("models/"))
                    val kickoff = when {
                        currentIsResume ->
                            "Resume directly from RESUME CHECKPOINT in clear English without restarting. Continue with one natural next exercise for this lesson."
                        currentLesson == LessonType.UNIT_MASTERY_CHECK ->
                            "Begin Lesson 7/7 Unit Mastery Check in clear English. Tell the learner this is their mastery check (no upfront hints), then give the first cold speaking prompt testing this unit's skill."
                        currentLesson == LessonType.WEAK_WORD_REVIEW ->
                            "Begin Lesson 5/7 Weak-Word Review in clear English. Immediately start strengthening the weak or fading words listed in WEAK / DUE WORDS with one clear practical prompt."
                        currentLesson == LessonType.MINI_STORY ->
                            "Begin Lesson 4/7 Mini-Story in clear English. Set a quick 1-line scene using this unit's topic and give the first short interactive story line for the learner to respond to in German."
                        currentLesson == LessonType.PRACTICAL_DIALOGUE ->
                            "Begin Lesson 6/7 Real Dialogue. Set the everyday scene in one brief English line, then open the conversation in character so the learner replies in German."
                        currentLesson == LessonType.GRAMMAR_BUILD ->
                            "Begin Lesson 2/7 Grammar & Patterns in clear English. Briefly explain the unit's grammar rule with one crisp example, then ask the learner to build their first German sentence."
                        currentLesson == LessonType.INTERLEAVED_PRACTICE ->
                            "Begin Lesson 3/7 Mixed Practice in clear English. Give the first bite-sized speaking prompt focusing on the unlearned words/grammar of this unit blended with known words."
                        else ->
                            "Begin Lesson 1/7 Vocab & Culture in clear English using Learn First, Practice Next: briefly teach ONE unlearned German word or phrase from this unit (never re-teach words already in KNOWN VOCABULARY), add the brief cultural tip if helpful, and ask the learner to say one short German phrase."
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
        } catch (_: Throwable) {
        }
    }

    private fun safeSend(ws: WebSocket?, payload: String): Boolean {
        if (ws == null) return false
        return try {
            ws.send(payload)
        } catch (_: Throwable) {
            false
        }
    }

    fun sendActivityStart() {
        if (!active.get() || !setupDone.get()) return
        synchronized(sendLock) {
            if (!activityOpen.compareAndSet(false, true)) return
            val msg = JSONObject().apply {
                put("realtimeInput", JSONObject().apply {
                    put("activityStart", JSONObject())
                })
            }
            safeSend(socket, msg.toString())
        }
    }

    fun sendActivityEnd() {
        if (!active.get() || !setupDone.get()) return
        synchronized(sendLock) {
            if (!activityOpen.compareAndSet(true, false)) return
            val msg = JSONObject().apply {
                put("realtimeInput", JSONObject().apply {
                    put("activityEnd", JSONObject())
                })
            }
            safeSend(socket, msg.toString())
        }
    }

    fun sendMicAudioChunk(pcm16k: ByteArray) {
        if (!active.get() || !setupDone.get()) return
        synchronized(sendLock) {
            // In Tap-to-Talk mode, strictly drop audio frames outside an open activityStart..activityEnd window
            if (currentMicMode == MicMode.TAP_TO_TALK && !activityOpen.get()) return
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
            safeSend(ws, msg.toString())
        }
    }

    fun sendQuickNudge(text: String) {
        sendClientText(text)
    }

    fun notifyLessonTransition(nextPlan: BackgroundPlan, unitMastered: Boolean) {
        val u = nextPlan.unit
        val l = nextPlan.lesson
        val header = if (unitMastered) {
            "MASTERY UPDATE: The learner passed the Unit Mastery Check and unlocked ${u.section.title} Unit ${u.number}/60: ${u.title}."
        } else {
            "LESSON UNLOCKED: The learner passed the previous lesson and moved to Lesson ${l.stepNumber}/7 (${l.shortTitle}) of Unit ${u.number}/60: ${u.title}."
        }
        val cmd = listOf(
            header,
            "Focus: ${u.grammarFocus}.",
            "New lesson style: ${l.coachApproach}",
            "Congratulate them in one brief line and immediately start the first exercise of Lesson ${l.stepNumber}/7 in clear English."
        ).joinToString(" ")
        sendClientText(cmd)
    }

    private fun sendClientText(text: String) {
        if (!active.get() || !setupDone.get()) return
        synchronized(sendLock) {
            val ws = socket ?: return
            if (currentMicMode == MicMode.TAP_TO_TALK && activityOpen.compareAndSet(true, false)) {
                val endMsg = JSONObject().apply {
                    put("realtimeInput", JSONObject().apply {
                        put("activityEnd", JSONObject())
                    })
                }
                safeSend(ws, endMsg.toString())
            }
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
            safeSend(ws, msg.toString())
        }
    }

    fun disconnect() {
        active.set(false)
        setupDone.set(false)
        activityOpen.set(false)
        synchronized(sendLock) {
            try {
                socket?.close(1000, "Session ended")
            } catch (_: Throwable) {
            }
            socket = null
        }
    }

    private fun buildTutorPrompt(plan: BackgroundPlan): String {
        val u = plan.unit
        val l = plan.lesson
        val prog = plan.progress

        val unlearnedLine = if (plan.unlearnedUnitKeywords.isNotEmpty()) {
            "UNLEARNED TARGET WORDS FOR THIS UNIT (prioritize teaching/practicing these): " +
                plan.unlearnedUnitKeywords.joinToString(", ")
        } else ""

        val unitWordsLine = if (plan.unitWords.isNotEmpty()) {
            "WORDS PRACTICED IN THIS UNIT SO FAR: " +
                plan.unitWords.joinToString(", ") { "${it.german} (${it.strengthPercent()}%)" }
        } else ""

        val weakLine = if (plan.weakReviewWords.isNotEmpty()) {
            "WEAK / DUE WORDS TO REINFORCE (Half-Life Regression): " +
                plan.weakReviewWords.joinToString(", ") { "${it.german} (${it.strengthPercent()}%)" }
        } else ""

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "CURRENTLY LEARNING: ${plan.learningWords.joinToString(", ") { it.german }}"
        } else ""

        val knownLine = if (plan.knownWords.isNotEmpty()) {
            "KNOWN VOCABULARY (${plan.knownWords.size} words the learner already knows — use freely without re-teaching): " +
                plan.knownWords.joinToString(", ") { it.german }
        } else {
            "KNOWN VOCABULARY: Empty — this is a fresh learner starting from zero. Teach every new word clearly before asking them to speak it."
        }

        val retryLine = prog.needsRetryReason.takeIf { it.isNotBlank() }?.let {
            "MASTERY GATE NOTE: $it. Focus gently on fixing these weak spots so the learner passes."
        } ?: ""

        val resumeSection = plan.checkpoint?.let { cp ->
            val recent = cp.recentExchanges.takeLast(6).joinToString("\n") {
                "  ${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
            }
            listOfNotNull(
                "RESUME CHECKPOINT (CONTINUE DIRECTLY FROM HERE — DO NOT RESTART):",
                cp.lastSummary.takeIf { it.isNotBlank() }?.let { "Position: $it" },
                cp.activeWords.takeIf { it.isNotEmpty() }?.let { "Active words: ${it.joinToString(", ")}" },
                recent.takeIf { it.isNotBlank() }?.let { "Last exchanges:\n$it" }
            ).joinToString("\n")
        } ?: ""

        return listOfNotNull(
            "You are a warm, structured German voice tutor modeled on Airlearn (Learn First, Practice Next + culture) and Duolingo (bite-sized interleaving, stories, and mastery-gated spaced repetition).",
            "COURSE POSITION: ${u.section.title} (${u.section.cefrLabel}) · Unit ${u.number}/60: ${u.title}.",
            "ACTIVE LESSON: Lesson ${l.stepNumber}/7 — ${l.shortTitle} (Progress: ${prog.currentLessonTurns}/${l.targetTurns} turns · Accuracy: ${prog.rollingAccuracyPercent()}% · Pass target: ${l.passAccuracy}%).",
            "UNIT GRAMMAR FOCUS: ${u.grammarFocus}",
            "CULTURAL TIP: ${u.culturalTip}",
            "LESSON METHOD: ${l.coachApproach}",
            unlearnedLine.takeIf { it.isNotBlank() },
            retryLine.takeIf { it.isNotBlank() },
            unitWordsLine.takeIf { it.isNotBlank() },
            weakLine.takeIf { it.isNotBlank() },
            learningLine.takeIf { it.isNotBlank() },
            knownLine,
            resumeSection.takeIf { it.isNotBlank() },
            "",
            "CORE TEACHING RULES:",
            "1. STAY ON THIS UNIT & LESSON: Keep every exercise tightly focused on Unit ${u.number} (${u.title}) and Lesson ${l.stepNumber}/7 (${l.shortTitle}). Focus on UNLEARNED TARGET WORDS and grammar rather than re-teaching words already in KNOWN VOCABULARY.",
            "2. LEARN FIRST, PRACTICE NEXT (EXCEPT MASTERY CHECK): In Lessons 1-6, always explain any brand-new German word or grammar rule plainly in English BEFORE asking the learner to produce it. In Lesson 7 (Unit Mastery Check), test this unit's words and grammar cold without giving upfront hints.",
            "3. CONTROLLED LANGUAGE LEVEL (NO 100% GERMAN DRIFT): Give explanations, tips, and coaching in clear English. Keep German prompts strictly within KNOWN VOCABULARY + THIS UNIT'S VOCABULARY + words just taught—never switch into long unlearned German paragraphs.",
            "4. COMPLETE GERMAN ANSWERS (NO MIXED ENGLISH-GERMAN): Never accept a German answer that mixes in an English word (for example, if the learner says 'ich bin happy', gently tell them 'happy is glücklich' and ask them to say the full German sentence 'Ich bin glücklich').",
            "5. CONCISE VOICE FLOW: Give brief, warm confirmation when accurate or a clear, kind correction when wrong, then immediately move to the next short step in 2-3 spoken sentences. No markdown or emojis. Authentic German pronunciation.",
            "6. WAIT FOR REAL SPEECH: If audio is silent, noise, or unclear, never pretend the learner answered or skip ahead—say 'I didn't catch that, go ahead.'"
        ).joinToString("\n")
    }
}

class BackgroundProgressAnalyzer {
    private val analyzerModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-helium",
        "gemini-3.8-flash"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class SessionAnalysis(
        val wordUpdates: List<WordProgressUpdate>,
        val turnResults: List<Boolean>,
        val weakPoints: List<String>,
        val readyToPassMastery: Boolean,
        val resumeSummary: String,
        val activeWords: List<String>
    )

    suspend fun analyzeSession(
        apiKey: String,
        unit: CurriculumUnit,
        lesson: LessonType,
        transcript: List<TranscriptLine>,
        unitWords: List<VocabWord>,
        weakWords: List<VocabWord>,
        knownWords: List<VocabWord>,
        previousSummary: String
    ): SessionAnalysis? = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(24).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Tutor"}: ${it.text}"
        }
        val unitWordList = unitWords.joinToString(", ") { it.german }
        val weakList = weakWords.joinToString(", ") { it.german }
        val knownSample = knownWords.take(40).joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Grade this German lesson segment for ${unit.section.title} Unit ${unit.number} (${unit.title}) — Lesson ${lesson.stepNumber}/7 (${lesson.shortTitle}).",
            "Unit grammar focus: ${unit.grammarFocus}",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous summary: $it" },
            unitWordList.takeIf { it.isNotBlank() }?.let { "Unit words so far: $it" },
            weakList.takeIf { it.isNotBlank() }?.let { "Weak / due words: $it" },
            knownSample.takeIf { it.isNotBlank() }?.let { "Sample known words: $it" },
            "STRICT GRADING RULES:",
            "1. `turn_results`: Output one boolean per substantive Learner answer in this transcript slice. Set `true` ONLY when the learner answered accurately in complete German (no English words mixed in, correct core vocabulary/grammar for the prompt; ignore minor STT typos). Set `false` if they forgot, mixed English (e.g. 'ich bin happy'), used wrong grammar/word, or needed a correction.",
            "2. `word_updates`: Record every meaningful German word/phrase practiced or tested here. Set `correct_attempts` (0-3) for clean unassisted uses, `missed_attempts` (0-3) for mistakes/English mixing/forgotten words, and `already_knew = true` ONLY if they knew it effortlessly before being taught.",
            "3. `weak_points`: Up to 3 short specific items the learner stumbled on in this segment (empty array if clean).",
            "4. `ready_to_pass_mastery`: For Lesson 7 (Unit Mastery Check), set `true` ONLY if the learner showed solid, unassisted command of this unit's grammar and vocabulary without needing hints. For Lessons 1-6, set `true` if they are handling the lesson well.",
            "5. `resume_summary`: 1 crisp sentence noting what was just practiced and the exact next step in Lesson ${lesson.stepNumber}/7.",
            "6. `active_words`: Up to 4 German words actively practiced.",
            "TRANSCRIPT:",
            convo
        ).joinToString("\n")

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("turn_results", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "BOOLEAN"))
                })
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
                put("weak_points", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
                put("ready_to_pass_mastery", JSONObject().put("type", "BOOLEAN"))
                put("resume_summary", JSONObject().put("type", "STRING"))
                put("active_words", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put(
                "required",
                JSONArray(
                    listOf(
                        "turn_results",
                        "word_updates",
                        "weak_points",
                        "ready_to_pass_mastery",
                        "resume_summary",
                        "active_words"
                    )
                )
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
        }.toString()

        for (modelId in analyzerModels) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent"
                val req = Request.Builder()
                    .url(url)
                    .addHeader("x-goog-api-key", apiKey)
                    .post(payload.toRequestBody(jsonMedia))
                    .build()

                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use
                    val body = res.body?.string() ?: return@use
                    val raw = JSONObject(body)
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                    val obj = JSONObject(raw)

                    val turnsArr = obj.optJSONArray("turn_results") ?: JSONArray()
                    val turnResults = buildList {
                        for (i in 0 until turnsArr.length()) add(turnsArr.optBoolean(i, false))
                    }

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

                    val weakArr = obj.optJSONArray("weak_points") ?: JSONArray()
                    val weakPoints = buildList {
                        for (i in 0 until weakArr.length()) add(weakArr.optString(i).trim())
                    }.filter { it.isNotEmpty() }

                    val activeArr = obj.optJSONArray("active_words") ?: JSONArray()
                    val activeWords = buildList {
                        for (i in 0 until activeArr.length()) add(activeArr.optString(i).trim())
                    }.filter { it.isNotEmpty() }

                    return@withContext SessionAnalysis(
                        wordUpdates = updates,
                        turnResults = turnResults,
                        weakPoints = weakPoints,
                        readyToPassMastery = obj.optBoolean("ready_to_pass_mastery", false),
                        resumeSummary = obj.optString("resume_summary", "").trim(),
                        activeWords = activeWords
                    )
                }
            } catch (_: Throwable) {
            }
        }
        null
    }
}
