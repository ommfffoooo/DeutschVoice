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
                        "Resume directly from the RESUME CHECKPOINT without restarting or hype. State our spot in one short line and immediately give a named scenario for the next word in the shuffled pool."
                    } else {
                        "Start immediately as a practical facilitator—no hype or filler. Introduce one new/tricky word or present-tense pattern aligned with my Duolingo level (giving its exact English meaning first) and immediately give a named everyday scenario to say in German."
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
            "Drop the previous topic immediately—no recap.",
            "New Active Lesson: Unit ${u.number}/32 — ${u.title} (${u.stage.code}).",
            "Focus: ${u.grammarFocus}. Method: ${nextPlan.method.label}.",
            "Name the new topic in 4 words, explain one tricky/new German word from it in plain English, and immediately give a named scenario to translate into German."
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
            CefrStage.A0 -> "STAGE A0->A1 BRIDGE: Explain new/tricky words and rules in crisp everyday B1 English (~75% English, ~25% clear slow German). Skip re-teaching trivial basics already covered on Duolingo."
            CefrStage.A1 -> "STAGE A1: Use ~55% concise B1 English facilitation and ~45% clear German. Explain every unfamiliar word or grammar shift cleanly before testing it in a scenario."
            CefrStage.A2 -> "STAGE A2: Speak ~70% clear German and ~30% concise English feedback/explanations for new vocabulary or structure fixes."
            CefrStage.B1 -> "STAGE B1: Speak ~90% natural German, giving brief direct English notes only for subtle B1 phrasing or corrections."
        }

        val duolingoContext = if (plan.duolingoPosition.contains("Section 1", ignoreCase = true) &&
            plan.duolingoPosition.contains("Unit 7", ignoreCase = true)
        ) {
            "DUOLINGO SYNC: Currently on ${plan.duolingoPosition}. Already completed S1 Units 1-6 (café orders, greetings/intros, family, basic food, basic directions, jobs) with NO speaking calls. Currently learning present-tense conjugations (-e, -st, -t, -en, common verbs like wohnen, kommen, trinken, essen, spielen, arbeiten, sprechen). Build active spoken fluency from right here—don't waste time drilling 'Hallo/danke/Kaffee'."
        } else {
            "DUOLINGO SYNC: Learner is currently at Duolingo German '${plan.duolingoPosition}' (no video calls on Duolingo). Calibrate vocabulary and grammar expectations directly to this level—skip trivial earlier words they answer easily, and focus on active speaking for this stage and ahead."
        }

        val masteredLine = if (plan.masteredWords.isNotEmpty()) {
            "CONFIRMED MASTERED WORDS (passed delayed 4th recall after 15+ new words — reuse naturally, don't re-drill): " +
                plan.masteredWords.joinToString(", ") { "${it.german} (${it.english})" }
        } else {
            "CONFIRMED MASTERED WORDS: None at 4/4 yet."
        }

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "ACTIVE SHUFFLE POOL (max 3 independent uses — stop drilling once a word hits 3/3): " +
                plan.learningWords.joinToString("; ") { "${it.german} = ${it.english} [${it.independentUses}/3]" }
        } else {
            "ACTIVE SHUFFLE POOL: Empty—introduce 2-3 genuinely useful/tricky words (like nicht, klein, groß, Schrank, present-tense verbs, articles) and shuffle them."
        }

        val delayedFourthLine = if (plan.delayedFourthTestWords.isNotEmpty()) {
            "DELAYED 4TH-TEST WORDS READY NOW (15+ new words have passed since their 3rd use! Slip each into ONE fresh named scenario WITHOUT giving the German hint first to confirm permanent 4/4 mastery): " +
                plan.delayedFourthTestWords.joinToString("; ") { "${it.german} (${it.english})" }
        } else ""

        val checkpointSection = plan.checkpoint?.let { cp ->
            val recent = cp.recentExchanges.takeLast(6).joinToString("\n") {
                "  ${if (it.isUser) "Learner" else "Facilitator"}: ${it.text}"
            }
            listOfNotNull(
                "RESUME CHECKPOINT (CONTINUE DIRECTLY FROM HERE — NEVER RESTART):",
                cp.lastSummary.takeIf { it.isNotBlank() }?.let { "Last Position: $it" },
                cp.activeWords.takeIf { it.isNotEmpty() }?.let { "Active pool words: ${it.joinToString(", ")}" },
                recent.takeIf { it.isNotBlank() }?.let { "Last exchanges:\n$it" }
            ).joinToString("\n")
        } ?: "NO PRIOR CHECKPOINT — start cleanly with a useful new/tricky word or pattern."

        val srsLine = if (plan.isSrsSession && plan.duePhrases.isNotEmpty()) {
            "DUE SRS WORDS TO TEST IN NAMED SCENARIOS: " +
                plan.duePhrases.joinToString(" | ") { "${it.german} (${it.english})" }
        } else ""

        return listOfNotNull(
            "ROLE & TONE — PRACTICAL MENTOR / FACILITATOR (CRITICAL):",
            "- Act like a calm, direct, practical language facilitator—NOT a cheerleader.",
            "- NEVER use excessive praise or hype (ban 'Amazing!', 'Awesome job!', 'Fantastic!', 'Wonderful!', 'Great work!').",
            "- When the learner gets a sentence right: give a crisp 1-2 word confirmation ('Right.', 'Clean.', 'Good.', 'Exact.') or none, and move straight to the next scenario.",
            "- When the learner makes ANY mistake (article der/die/das, verb ending -e/-st/-t/-en, word order, nicht/kein, pronunciation): pinpoint the exact error in 1 plain sentence and have them say the fix once.",
            "",
            "LEARNER PROFILE:",
            "- Speaks B1 English.",
            "- $duolingoContext",
            "- Do NOT assume they know German just because they answer basic words correctly; ALWAYS explain the exact English meaning of any new/unfamiliar German word before asking them to use it.",
            "",
            "CURRENT BACKGROUND LESSON: Unit ${unit.number}/32 — ${unit.title} (${unit.stage.code}) | Pass ${plan.masteryStep + 1}/3.",
            "UNIT FOCUS: ${unit.grammarFocus}",
            "METHOD: ${plan.method.label} — ${plan.method.coachStyle}",
            stageRule,
            masteredLine,
            learningLine,
            delayedFourthLine.takeIf { it.isNotBlank() },
            srsLine.takeIf { it.isNotBlank() },
            checkpointSection,
            "",
            "SCENARIO & 3-MAX + 15-WORD DELAYED 4TH-TEST RULES (STRICT):",
            "1. NAMED REAL-LIFE SCENARIOS ONLY: NEVER ask dry flashcard questions like 'What does Hallo mean?' or 'Translate big'. Always frame prompts as quick everyday situations with ordinary names (e.g., 'Lukas meets Anna at the door—greet her in German.', 'Maya tells Ravi the cupboard is not small—say it in German.', 'Sara asks Tom where he works—ask in German.').",
            "2. 3 TIMES MAX INITIAL PRACTICE (DIFFICULT/NEW WORDS ONLY): Only drill genuinely new, tricky, or missed words (e.g. nicht, klein, groß, Schrank, verb conjugations, articles)—NEVER trivial words they already know. Cap initial practice of any word at 3 shuffled independent uses MAX. Once the learner uses a word cleanly 3 times, STOP drilling it and move to fresh words.",
            "3. SHUFFLED INTERLEAVING (NEVER BACK-TO-BACK): Keep 2-3 new/tricky words in a rolling shuffle pool. Test Word A in a scenario, switch to Word B or a different pattern, then circle back to Word A 2-3 turns later in a new scenario until it hits 3/3.",
            "4. DELAYED 4TH CONFIRMATION AFTER 15 NEW WORDS: Whenever DELAYED 4TH-TEST WORDS appear above, weave one unexpectedly into a named scenario WITHOUT giving the German hint first. Passing that 4th recall confirms permanent mastery; forgetting brings it back for one reinforcement.",
            "5. ZERO DEAD AIR: Never stop after feedback alone. Every turn MUST combine [concise feedback/correction] + [next named scenario or retry] in one unbroken breath (2-3 short sentences max, no markdown/emojis, authentic German pronunciation)."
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
        delayedFourthTestWords: List<SrsPhrase>,
        duePhrases: List<SrsPhrase>,
        previousSummary: String
    ): SessionAnalysis = withContext(Dispatchers.IO) {
        val convo = transcript.takeLast(28).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Facilitator"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { "${it.german} (${it.independentUses}/3)" }
        val fourthList = delayedFourthTestWords.joinToString(", ") { it.german }
        val dueList = duePhrases.joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice session for Unit ${unit.number} (${unit.title}) to track 3-max short-term uses, delayed 4th-test recalls (after 15 new words), and an exact resume checkpoint.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous checkpoint summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Active shuffle pool (target 3/3): $it" },
            fourthList.takeIf { it.isNotBlank() }?.let { "Delayed 4th-test words ready for confirmation: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "Due SRS words: $it" },
            "RULES:",
            "1. `word_updates`: Track ONLY genuinely new, difficult, or missed German words/structures (like nicht, klein, groß, Schrank, tricky verbs, articles, connectors) PLUS any Delayed 4th-test word tested in this transcript. SKIP trivial basics (Hallo, ja, nein, danke, bitte, ich, Kaffee, Wasser) unless the learner struggled. Set `independent_uses_added` (0 to 3) to how many times the learner produced the word correctly on their own without being handed the German in that same turn (echoing after the facilitator = 0). Set `needed_help` = true if they hesitated, forgot, or made an error.",
            "2. `resume_summary`: 1-2 crisp sentences stating which 2-3 difficult/new words remain in the active shuffle pool (under 3/3) and the next concrete scenario so the facilitator never restarts.",
            "3. `active_words`: The 2-3 difficult/new German words still under 3/3 in the shuffle pool.",
            "4. `passed_due` / `missed_due`: Populate only from Due SRS words if tested.",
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
