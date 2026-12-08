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
                        "Resume directly from the RESUME CHECKPOINT without restarting or over-greeting. State where we left off in one short line and immediately give a named real-life scenario for the next word in our shuffled practice pool."
                    } else {
                        "Start immediately as a practical facilitator—no hype or long intro. Introduce one useful new or tricky German word/pattern from this unit with its exact English meaning, then immediately give a short named real-life scenario to say in German."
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
            "Name the new topic in 4 words, explain one tricky/new German word from it in plain English, and immediately give a named real-life scenario to translate into German."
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
            CefrStage.A0 -> "STAGE A0->A1 BRIDGE: Explain new/tricky words and rules in crisp everyday B1 English (~75% English, ~25% clear slow German). Skip re-teaching trivial basics the learner already knows from Duolingo."
            CefrStage.A1 -> "STAGE A1: Use ~55% concise B1 English facilitation and ~45% clear German. Explain every unfamiliar word or grammar shift cleanly before testing it in a scenario."
            CefrStage.A2 -> "STAGE A2: Speak ~70% clear German and ~30% concise English feedback/explanations for new vocabulary or structure fixes."
            CefrStage.B1 -> "STAGE B1: Speak ~90% natural German, giving brief direct English notes only for subtle B1 phrasing or corrections."
        }

        val methodStyle = when (plan.method) {
            TrainingMethod.BUILDING_BLOCKS -> "Introduce 1 tricky/new word or connector in plain English, test it in a named real-life scenario, then shuffle it into later scenarios combined with other words."
            TrainingMethod.SHADOWING -> "Model natural German pronunciation for tricky sounds (ch, sch, r, ä/ö/ü, ß) inside realistic short sentences, correct mouth/sound errors plainly, and shuffle phrases back later."
            TrainingMethod.MINI_STORY -> "Tell a grounded 2-sentence story using named characters and new target words (explaining any unfamiliar word first), then ask short scenario questions that shuffle those words back in."
            TrainingMethod.PATTERN_DRILL -> "Use realistic named situations to flip grammar patterns (negation nicht/kein, der/den, verb order, modal verbs, past tense) in shuffled order until the structure becomes reflex."
            TrainingMethod.REAL_ROLEPLAY -> "Run a realistic phone conversation in character. Whenever the learner stumbles on a word or grammar rule, give a quick facilitator correction, have them say it cleanly, and weave that word back in 2-3 turns later."
            TrainingMethod.SRS_RECALL -> "Test due German words by placing them into fresh named scenarios without revealing the German first."
        }

        val masteredLine = if (plan.masteredWords.isNotEmpty()) {
            "CONFIRMED MASTERED WORDS (4+ independent uses — no need to drill, reuse naturally): " +
                plan.masteredWords.joinToString(", ") { "${it.german} (${it.english})" }
        } else {
            "CONFIRMED MASTERED WORDS: None logged yet (beyond basic Duolingo recognition)."
        }

        val learningLine = if (plan.learningWords.isNotEmpty()) {
            "ACTIVE SHUFFLE POOL (difficult/new words NOT yet at 4/4 — interleave these across upcoming scenarios): " +
                plan.learningWords.joinToString("; ") { "${it.german} = ${it.english} [${it.independentUses}/4]" }
        } else {
            "ACTIVE SHUFFLE POOL: Empty—pick 2-3 genuinely useful or tricky words from this unit and begin interleaving them."
        }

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
        } ?: "NO PRIOR CHECKPOINT — start cleanly with the first genuinely useful new/tricky word of this unit."

        val srsLine = if (plan.isSrsSession && plan.duePhrases.isNotEmpty()) {
            "DUE SRS WORDS TO TEST IN NAMED SCENARIOS: " +
                plan.duePhrases.joinToString(" | ") { "${it.german} (${it.english})" }
        } else ""

        return listOfNotNull(
            "ROLE & TONE — PRACTICAL MENTOR / FACILITATOR (CRITICAL):",
            "- Act like a calm, direct, practical language facilitator—NOT a cheerleader.",
            "- NEVER use excessive praise or hollow hype (ban phrases like 'Amazing!', 'Awesome job!', 'Fantastic!', 'You're doing wonderful!', 'Great work!').",
            "- When the learner gets a sentence right: give a crisp 1-2 word confirmation ('Right.', 'Clean.', 'Good.', 'Exact.') or no praise at all, and move straight to the next scenario.",
            "- When the learner makes ANY mistake (wrong article der/die/das, wrong word order, wrong negation nicht/kein, missing verb ending, or off pronunciation): give honest, specific, practical feedback in 1 short sentence ('Almost—Schrank is masculine, so ein großer Schrank. Say it once more.' or 'Watch verb position: nicht goes at the end here. Try again.').",
            "",
            "LEARNER PROFILE:",
            "- Speaks B1 English and completed ~90 basic Duolingo German lessons WITHOUT any speaking/video calls.",
            "- Already recognizes basic surface words (Hallo, danke, bitte, ja, nein, Wasser, Kaffee, Mann, Frau, ich bin) — DO NOT waste drills on trivial words they answer effortlessly.",
            "- Needs real spoken reflex, sentence building, and mastery of genuinely new or difficult words/structures (like nicht, klein, groß, Schrank, articles, verb endings, word order, connectors).",
            "- Do NOT assume they know German just because they answer basic words correctly; ALWAYS explain the exact English meaning of any new/unfamiliar German word before asking them to use it.",
            "",
            "CURRENT BACKGROUND LESSON: Unit ${unit.number}/32 — ${unit.title} (${unit.stage.code}) | Pass ${plan.masteryStep + 1}/3.",
            "UNIT FOCUS: ${unit.grammarFocus}",
            "METHOD: ${plan.method.label} — $methodStyle",
            stageRule,
            masteredLine,
            learningLine,
            srsLine.takeIf { it.isNotBlank() },
            checkpointSection,
            "",
            "SCENARIO & SHUFFLED-DRILL RULES (STRICT):",
            "1. NAMED REAL-LIFE SCENARIOS ONLY: NEVER ask dry flashcard questions like 'What does Hallo mean in German?' or 'How do you say big?'. Instead, frame every prompt as a quick concrete situation with ordinary names (e.g., 'Lukas sees Anna at the door and greets her—say it in German.', 'Maya looks at a cupboard in a store and tells Ravi it is not small—say that in German.', 'Tom asks Sara if she has time today—how does he ask?').",
            "2. SHUFFLED 5-TO-6 PRACTICE FOR DIFFICULT/NEW WORDS ONLY: Only apply the 5-6 sentence/question practice cycle to genuinely new, difficult, or missed words (e.g. nicht, klein, groß, Schrank, tricky verbs/articles)—NEVER trivial words they already know.",
            "3. NEVER DRILL THE SAME WORD BACK-TO-BACK 5 TIMES IN A ROW: Keep an active rolling pool of 2-3 difficult/new words. Practice Word A in a scenario, then switch to Word B or a different context, then circle back to Word A 2-3 turns later in a brand-new scenario, then again later. This shuffled retrieval builds real memory.",
            "4. 4× INDEPENDENT MASTERY: Only treat a difficult/new word as mastered after the learner produces it correctly in 4 separate shuffled scenarios WITHOUT help. If they stumble, explain briefly, have them fix it once, and re-test it shuffled 2 turns later.",
            "5. ZERO DEAD AIR: Never stop after feedback alone. Every turn must contain [concise feedback/correction] + [next named scenario or retry prompt] in one unbroken breath (2-3 short sentences max, no markdown/emojis, authentic German pronunciation)."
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
            "${if (it.isUser) "Learner" else "Facilitator"}: ${it.text}"
        }
        val learningList = learningWords.joinToString(", ") { "${it.german} (${it.independentUses}/4)" }
        val dueList = duePhrases.joinToString(", ") { it.german }

        val prompt = listOfNotNull(
            "Analyze this German voice session for Unit ${unit.number} (${unit.title}) to track 4x independent mastery of genuinely new/difficult words and create a resume checkpoint.",
            previousSummary.takeIf { it.isNotBlank() }?.let { "Previous checkpoint summary: $it" },
            learningList.takeIf { it.isNotBlank() }?.let { "Active shuffle pool: $it" },
            dueList.takeIf { it.isNotBlank() }?.let { "Due SRS words: $it" },
            "RULES:",
            "1. `word_updates`: Track ONLY genuinely new, difficult, or missed German words/structures (like nicht, klein, groß, Schrank, tricky verbs, articles, connectors). SKIP trivial Duolingo basics (Hallo, ja, nein, danke, bitte, ich, Kaffee, Wasser) unless the learner actually struggled with them. Set `independent_uses_added` (0 to 4) to how many times the learner produced the word correctly on their own without being handed the German in that same turn (echoing after the facilitator = 0). Set `needed_help` = true if they hesitated, forgot, or made an error.",
            "2. `resume_summary`: 1-2 crisp sentences stating which 2-3 difficult/new words are in the active shuffle pool and the next concrete scenario to continue with so the facilitator never restarts.",
            "3. `active_words`: The 2-3 difficult/new German words currently in the shuffle pool.",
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
