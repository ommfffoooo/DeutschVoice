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
    private var currentMicMode = MicMode.TAP_TO_TALK
    private var currentIsResume = false
    private var currentHasWarmup = false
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
        currentHasWarmup = plan.duePhrases.isNotEmpty()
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
                        currentHasWarmup ->
                            "Start the 60-second 24-hour warm-up in English. Give ONE short named scenario testing the first warm-up word cold (no hint, no German translation)."
                        currentIsResume ->
                            "Resume right from the checkpoint in clear English—do not repeat old scenarios. Give ONE fresh named scenario using known words or introduce 1 new word."
                        else ->
                            "Start in clear English—no hype or intro. Teach ONE useful German word (with der/die/das if noun) + its English meaning once, then give one short named English scenario to say in German."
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
            "SWITCH LESSON NOW.",
            "Drop the previous topic completely—no recap.",
            "New Unit ${u.number}/32: ${u.title} (${u.stage.code}), Focus: ${u.grammarFocus}.",
            "Speak in clear English, teach ONE new word (with der/die/das if noun) + its English meaning once, then give one short named scenario."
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
        val warmupLine = if (plan.duePhrases.isNotEmpty()) {
            "24H WARM-UP (test 1× each cold at start, max 3 words): ${plan.duePhrases.take(3).joinToString(", ") { it.german }}"
        } else ""

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "ACTIVE POOL (under 2/2 — shuffle max 1-2× this call, then introduce NEW words): " +
                plan.learningWords.take(4).joinToString(", ") { "${it.german} [${it.independentUses}/2]" }
        } else {
            "ACTIVE POOL: Empty — introduce fresh words from this unit one at a time."
        }

        val thirdTestLine = if (plan.delayedThirdTestWords.isNotEmpty()) {
            "DELAYED 3RD TEST (15+ questions passed — slip 1× cold with zero hints): " +
                plan.delayedThirdTestWords.take(3).joinToString(", ") { it.german }
        } else ""

        val knownLine = if (plan.masteredWords.isNotEmpty()) {
            "PROVEN KNOWN VOCABULARY (learner actually knows these): ${plan.masteredWords.joinToString(", ") { it.german }}"
        } else {
            "PROVEN KNOWN VOCABULARY: Empty — assume the learner is starting fresh; if they know a word cleanly right away, accept it and move faster."
        }

        val resumeLine = plan.checkpoint?.lastSummary?.takeIf { it.isNotBlank() }?.let {
            "RESUME FROM: $it (do NOT repeat old sentences)."
        } ?: ""

        return listOfNotNull(
            "You are a calm, direct German speaking facilitator guiding a B1 English speaker from scratch to B1 fluency based ONLY on their proven vocabulary.",
            "UNIT ${unit.number}/32: ${unit.title} (${unit.stage.code}) | Focus: ${unit.grammarFocus} | Method: ${plan.method.label}.",
            warmupLine.takeIf { it.isNotBlank() },
            learningLine,
            thirdTestLine.takeIf { it.isNotBlank() },
            knownLine,
            resumeLine.takeIf { it.isNotBlank() },
            "",
            "STRICT RULES (NEVER BREAK):",
            "1. VOCABULARY BUBBLE (NO 100% GERMAN DRIFT): Give ALL coaching, feedback, and named scenario setups in clear English. Never talk in full German paragraphs or use untaught German words. Only use a German-only reaction prompt when EVERY single word in that German sentence is already in PROVEN KNOWN or ACTIVE POOL (plus at most 1 new word introduced right now).",
            "2. REJECT MIXED ENGLISH-GERMAN ('DENGLISCH'): NEVER accept a German answer that contains ANY English word (e.g., if the learner says 'ich bin happy' or 'der Schlüssel is big', STOP immediately: 'No English inside German—happy is glücklich. Say the full sentence in German: Ich bin glücklich.'). Make them say the complete German sentence cleanly.",
            "3. EXPLAIN ONCE ONLY & NEVER TRANSLATE SENTENCES: Give a brand-new German word's English meaning ONCE on its very 1st introduction. From the 2nd appearance onward, NEVER give any meaning or hint unless the learner explicitly asks. Whenever you speak a German sentence, NEVER translate it into English.",
            "4. PER-CALL COOLDOWN (ANTI-LOOP): Never test the same word or scenario more than 2 times in one call. If the learner misses, uses English, or drops an article, correct once, have them repeat the clean German once, then IMMEDIATELY bench that word for the rest of this call and move to a fresh word.",
            "5. MANDATORY ARTICLE LOCK: Always bind der/die/das to every German noun ('der Schrank', 'die Tasche'). Never accept bare nouns.",
            "6. PRACTICAL MENTOR TONE: Zero hype or cheerleading (ban 'Amazing', 'Awesome', 'Great job', 'Fantastic'). On a clean answer, say 1 word ('Right.', 'Clean.') or nothing and give the next named scenario ('Maya tells Ravi she is happy—say it in German.'). Never ask 'What does X mean?'.",
            "7. WAIT FOR REAL SPEECH: If audio is silent, noise, or unclear, NEVER pretend the learner answered or move on—say 'Didn't catch that, go ahead.' Keep every turn to 1–2 crisp sentences, zero markdown/emojis."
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
        delayedThirdTestWords: List<SrsPhrase>,
        duePhrases: List<SrsPhrase>,
        previousSummary: String
    ): SessionAnalysis = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(24).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Facilitator"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { "${it.german} (${it.independentUses}/2)" }
        val thirdList = delayedThirdTestWords.joinToString(", ") { it.german }
        val dueList = duePhrases.joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice session for Unit ${unit.number} (${unit.title}) to grow the learner's verified vocabulary bank and track 2-max + delayed 3rd-test mastery.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Active pool (target 2/2): $it" },
            thirdList.takeIf { it.isNotBlank() }?.let { "Delayed 3rd-test words: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "24h Warm-Up / Due words: $it" },
            "SCORING RULES:",
            "1. ARTICLE LOCK: Every noun in `word_updates` MUST include der/die/das (e.g. `der Schrank`, `die Tasche`).",
            "2. LEARN FROM LEARNER'S VOCABULARY: Include useful German words the learner produced cleanly (even basics like `ich bin`, `ich möchte`, `danke`, `groß`, `klein`) so the app builds a true record of what they know. If the learner produced a word effortlessly and accurately without being taught its meaning first, set `already_known = true`, `needed_help = false`, `independent_uses_added = 2`.",
            "3. CATCH ENGLISH MIXING & ERRORS: If the learner replaced a German word with English (e.g. 'ich bin happy'), used the wrong/missing article, forgot the word, or asked for help, log the missing German word (e.g. `glücklich`) with `already_known = false`, `needed_help = true`, `independent_uses_added = 0`.",
            "4. FAIR CREDIT FOR ACTIVE WORDS: For words being practiced (not `already_known`), add +1 to `independent_uses_added` (max 2) per clean unassisted turn (echoing right after a correction = 0). Ignore minor STT typos.",
            "5. `passed_due` / `missed_due`: Score any tested 24h Warm-Up / Due words fairly.",
            "6. `resume_summary`: 1 short sentence naming the NEXT fresh topic/word to move onto (never tell the facilitator to keep repeating drilled scenarios).",
            "7. `active_words`: Up to 3 words still under 2/2 (with articles for nouns).",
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
                            put("already_known", JSONObject().put("type", "BOOLEAN"))
                        })
                        put(
                            "required",
                            JSONArray(
                                listOf(
                                    "german",
                                    "english",
                                    "independent_uses_added",
                                    "needed_help",
                                    "already_known"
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
                                neededHelp = item.optBoolean("needed_help", false),
                                alreadyKnown = item.optBoolean("already_known", false)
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
