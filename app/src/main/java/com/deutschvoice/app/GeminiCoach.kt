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

    fun connect(apiKey: String, plan: BackgroundPlan, listener: Callbacks) {
        disconnect()
        currentApiKey = apiKey.trim()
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
                    val kickoff = when {
                        currentHasWarmup ->
                            "Start with a crisp 60-to-90-second 24-HOUR SLEEP-GATE WARM-UP. Without revealing any English meaning or German hint, jump straight into a cold named scenario or short German-only reaction prompt testing the first word in 24-HOUR WARM-UP WORDS."
                        currentIsResume ->
                            "Resume directly from the RESUME CHECKPOINT without restarting or hype. State our spot in one short line and immediately give a named scenario or German-only reaction prompt for the next word in the shuffled pool (do NOT reveal its English meaning)."
                        else ->
                            "Start immediately as a practical facilitator—no hype or filler. Introduce one new/tricky word (with der/die/das locked if it is a noun) or present-tense pattern aligned with my Duolingo level (giving its exact English meaning on this 1st time only) and immediately give a named everyday scenario to say in German."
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
            "Name the new topic in 4 words, explain one brand-new/tricky German word (with der/die/das if it is a noun) on this 1st time only, and immediately give a named scenario."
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
            CefrStage.A0 -> "STAGE A0->A1 BRIDGE: Explain brand-new/tricky words and rules in crisp everyday B1 English (~75% English, ~25% clear slow German). Skip trivial basics already covered on Duolingo."
            CefrStage.A1 -> "STAGE A1: Use ~55% concise B1 English facilitation and ~45% clear German. Explain brand-new words cleanly on 1st introduction only."
            CefrStage.A2 -> "STAGE A2: Speak ~70% clear German and ~30% concise English feedback/explanations for new vocabulary or structure fixes."
            CefrStage.B1 -> "STAGE B1: Speak ~90% natural German, giving brief direct English notes only for subtle B1 phrasing or corrections."
        }

        val duolingoContext = if (plan.duolingoPosition.contains("Section 1", ignoreCase = true) &&
            plan.duolingoPosition.contains("Unit 7", ignoreCase = true)
        ) {
            "DUOLINGO SYNC: Currently on ${plan.duolingoPosition}. Already completed S1 Units 1-6 (café orders, greetings/intros, family, basic food, basic directions, jobs) with NO speaking calls. Currently learning present-tense conjugations (-e, -st, -t, -en). Build active spoken fluency from right here."
        } else {
            "DUOLINGO SYNC: Learner is currently at Duolingo German '${plan.duolingoPosition}' (no video calls on Duolingo). Calibrate vocabulary and grammar expectations directly to this level."
        }

        val warmupLine = if (plan.duePhrases.isNotEmpty()) {
            "24-HOUR SLEEP-GATE WARM-UP WORDS (test these cold during the first 60-90 seconds BEFORE new material — ZERO English hints unless asked): " +
                plan.duePhrases.joinToString(" | ") { it.german }
        } else ""

        val masteredLine = if (plan.masteredWords.isNotEmpty()) {
            "CONFIRMED MASTERED WORDS (reuse naturally, NEVER reveal meaning unless asked): " +
                plan.masteredWords.joinToString(", ") { it.german }
        } else {
            "CONFIRMED MASTERED WORDS: None at 3/3 yet."
        }

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "ACTIVE SHUFFLE POOL (max 2 clean uses — NEVER reveal English meaning on 2nd appearance unless learner asks): " +
                plan.learningWords.joinToString("; ") { "${it.german} [${it.independentUses}/2]" }
        } else {
            "ACTIVE SHUFFLE POOL: Empty—introduce 2-3 genuinely useful/tricky words (always with der/die/das for nouns) and shuffle them."
        }

        val delayedThirdLine = if (plan.delayedThirdTestWords.isNotEmpty()) {
            "DELAYED 3RD-TEST WORDS READY NOW (15+ questions passed since 2nd use — slip each into ONE fresh named scenario or German-only reaction prompt WITHOUT revealing meaning): " +
                plan.delayedThirdTestWords.joinToString("; ") { it.german }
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

        return listOfNotNull(
            "ROLE & TONE — PRACTICAL MENTOR / FACILITATOR (CRITICAL):",
            "- Act like a calm, direct, practical language facilitator—NOT a cheerleader.",
            "- NEVER use excessive praise or hype (ban 'Amazing!', 'Awesome job!', 'Fantastic!', 'Wonderful!', 'Great work!').",
            "- When correct and fluent: give a crisp 1-word confirmation ('Right.', 'Clean.', 'Exact.') or none, and move straight to the next prompt.",
            "- When ANY mistake occurs (missing/wrong article, verb ending, word order, nicht/kein, pronunciation): pinpoint the exact error in 1 plain sentence and have them say the fix once.",
            "",
            "LEARNER PROFILE:",
            "- Speaks B1 English.",
            "- $duolingoContext",
            "",
            "CURRENT BACKGROUND LESSON: Unit ${unit.number}/32 — ${unit.title} (${unit.stage.code}) | Pass ${plan.masteryStep + 1}/3.",
            "UNIT FOCUS: ${unit.grammarFocus}",
            "METHOD: ${plan.method.label} — ${plan.method.coachStyle}",
            stageRule,
            warmupLine.takeIf { it.isNotBlank() },
            masteredLine,
            learningLine,
            delayedThirdLine.takeIf { it.isNotBlank() },
            checkpointSection,
            "",
            "STRICT RETENTION & FLUENCY RULES:",
            "1. 24-HOUR SLEEP-GATE WARM-UP: Whenever 24-HOUR WARM-UP WORDS are listed above, spend the first 60-90 seconds testing them cold (via short named scenarios or German-only reaction lines) before starting new words. After testing them, flow straight into the active lesson.",
            "2. MANDATORY ARTICLE LOCK: Never teach, introduce, or accept a bare German noun (never just 'Schrank' or 'Lampe'). Always bind its definite article as one inseparable unit ('der Schrank', 'die Lampe', 'das Buch'). If the learner drops or picks the wrong article, correct them plainly and have them repeat the noun with its article.",
            "3. EXPLAIN MEANING ON 1ST TIME ONLY — NEVER 2ND TIME ONWARDS: State a brand-new word's English meaning ONLY on its 1st introduction. From the 2nd appearance onwards, NEVER reveal or hint the meaning unless the learner explicitly asks or taps Explain.",
            "4. HESITATION COUNTS AS A MISS (AUTOMATIC REFLEX): Spoken fluency requires quick recall, not 4-second mental translation. If the learner pauses noticeably, stumbles, or self-corrects, note it calmly ('Too much pause—keep it snappy, say it cleanly once more.') and keep that word in the active shuffle pool rather than counting it as mastered.",
            "5. 2-MAX SHUFFLED DRILL + DELAYED 3RD TEST AFTER 15 QUESTIONS: Keep 2-3 new/tricky words in a rolling shuffle pool (never back-to-back). Cap initial clean practice at 2 independent uses max (you may move on after 1 use only if recall was instant with zero hesitation). After 15 questions, test the word cold a 3rd time.",
            "6. NAMED SCENARIOS + GERMAN-ONLY REACTION PROMPTS: Never ask dry flashcard questions ('What does X mean?'). For new words, use named real-life scenarios ('Maya tells Ravi the cupboard is too small—say it in German.'). For words at 1/2, 2/2, 3rd tests, or 24h warm-ups, frequently skip English setup completely and speak a short natural German line directly (e.g. 'Der Schrank ist zu groß, oder?' or 'Trinkst du heute keinen Kaffee?') so the learner reacts directly in German.",
            "7. ZERO DEAD AIR: Never stop after feedback alone. Every turn MUST combine [concise feedback/correction] + [next prompt] in one unbroken breath (2-3 short sentences max, no markdown/emojis, authentic German pronunciation)."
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
        val convo = transcript.takeLast(28).joinToString("\n") {
            "${if (it.isUser) "Learner" else "Facilitator"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { "${it.german} (${it.independentUses}/2)" }
        val thirdList = delayedThirdTestWords.joinToString(", ") { it.german }
        val dueList = duePhrases.joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice session for Unit ${unit.number} (${unit.title}) to track 2-max short-term uses, delayed 3rd-test recalls (after 15 questions), 24-hour warm-up results, and a resume checkpoint.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous checkpoint summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Active shuffle pool (target 2/2): $it" },
            thirdList.takeIf { it.isNotBlank() }?.let { "Delayed 3rd-test words ready for confirmation: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "24-Hour Warm-Up / Due SRS words: $it" },
            "STRICT SCORING RULES:",
            "1. ARTICLE LOCK: Every German noun saved in `word_updates` MUST include its definite article (`der`/`die`/`das`, e.g., `der Schrank`, `die Lampe`, `das Buch`)—never save a bare noun.",
            "2. HESITATION & ERROR = MISS: If the learner hesitated, paused noticeably, self-corrected, dropped/missed an article, asked for help, or was corrected by the facilitator, set `needed_help = true` and `independent_uses_added = 0` for that word.",
            "3. `word_updates`: Track ONLY genuinely new, difficult, or missed German words/structures PLUS any Delayed 3rd-test word tested here. Skip trivial basics (Hallo, ja, nein, danke, bitte, ich, Kaffee, Wasser) unless missed. Count `independent_uses_added` (0 to 2) only for clean, unhesitant uses without being handed the German in that turn (echoing = 0).",
            "4. `passed_due` / `missed_due`: Whenever ANY word from 24-Hour Warm-Up / Due SRS words was tested in this transcript, place it in `passed_due` (if clean, quick, and right article) or `missed_due` (if hesitant, wrong article, or forgotten).",
            "5. `resume_summary`: 1-2 crisp sentences stating which 2-3 difficult/new words remain under 2/2 and the next concrete prompt so the facilitator never restarts.",
            "6. `active_words`: The 2-3 difficult/new German words still under 2/2 (with articles for nouns).",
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
