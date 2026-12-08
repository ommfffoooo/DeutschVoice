package com.deutschvoice.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiCoach {
    private val endpoint =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun runCallTurn(
        apiKey: String,
        config: CallSessionConfig,
        currentStep: Int,
        knownPhrases: List<SrsPhrase>,
        history: List<Pair<String, String>>,
        isOpening: Boolean = false,
        textInput: String? = null,
        audioWavBase64: String? = null
    ): CoachTurnResponse = withContext(Dispatchers.IO) {
        val unit = config.unit
        val stageGuidance = when (unit.stage) {
            CefrStage.A0 -> "CEFR A0 (KNOWS ZERO GERMAN): Explain everything in very clear, everyday B1 English inside `english_coach` (max 2-3 short sentences, zero heavy grammar jargon). Teach only 2 to 5 German words at a time in `german_to_say`. Never throw untaught German at the learner."
            CefrStage.A1 -> "CEFR A1 (SURVIVAL): Use short friendly B1 English in `english_coach` (1-2 sentences) to guide, praise, and fix errors simply. Keep `german_to_say` practical and short (3 to 8 words)."
            CefrStage.A2 -> "CEFR A2 (EVERYDAY): Speak mostly natural A2 German in `german_to_say` (1-2 sentences). Put a short 1-sentence English tip in `english_coach` only when teaching a trick, fixing an important error (like verb order), or when the user asks."
            CefrStage.B1 -> "CEFR B1 (FLUENCY): Speak natural B1 German in `german_to_say` (1-2 sentences + engaging question). Keep `english_coach` empty \"\" unless explaining a subtle nuance or the user asks in English. Still log natural B1 upgrades in `better_german`."
        }

        val methodGuidance = when (config.method) {
            TrainingMethod.BUILDING_BLOCKS -> listOf(
                "METHOD: BUILDING BLOCKS (Michel Thomas / Pimsleur style).",
                "- Introduce ONE small word/chunk, explain its simple English mapping, have the user repeat it, then immediately combine it with an earlier word to build a real sentence from memory.",
                "- In the last 2 steps of the call, run a mini 2-turn conversation using ONLY the chunks built in this call."
            ).joinToString("\n")

            TrainingMethod.SHADOWING -> listOf(
                "METHOD: SHADOWING & PRONUNCIATION.",
                "- Focus on German sounds (ch, sch, r, ei/ie, ä/ö/ü) and natural sentence melody.",
                "- Give ONE crisp, authentic German phrase per turn in `german_to_say` and give a tiny practical mouth/sound tip in `english_coach` (e.g. 'round your lips for ü').",
                "- Listen carefully to the user's pronunciation and coach them to shadow smoothly."
            ).joinToString("\n")

            TrainingMethod.MINI_STORY -> listOf(
                "METHOD: MINI-STORY / COMPREHENSIBLE INPUT (TPRS style).",
                "- Tell a lively, memorable mini-story 1-2 sentences at a time at the user's exact level using the unit's grammar/vocab.",
                "- After each tiny piece of the story, ask ONE super simple question (yes/no, either/or, or Who/Where/Why) so the learner answers aloud and absorbs grammar subconsciously without memorizing charts."
            ).joinToString("\n")

            TrainingMethod.PATTERN_DRILL -> listOf(
                "METHOD: EUROPEAN PATTERN DRILL (Grammar Reflex).",
                "- Run rapid-fire spoken transformations focused on: ${unit.grammarFocus}.",
                "- Example: give a simple starter sentence and ask the learner to flip it (present -> past, positive -> negative, insert 'kann'/'weil', or change the subject).",
                "- Keep corrections instant and encouraging so the grammar pattern becomes muscle memory."
            ).joinToString("\n")

            TrainingMethod.REAL_ROLEPLAY -> listOf(
                "METHOD: REAL-LIFE GOETHE/TELC PHONE SIMULATION.",
                "- Stay in character as ${unit.tutorName} on a realistic German phone call about '${unit.title}'.",
                "- Keep replies natural and short with a clear follow-up question. If the learner is A0/A1, give brief English scaffolding in `english_coach` whenever they hesitate."
            ).joinToString("\n")

            TrainingMethod.SRS_RECALL -> {
                val targetList = config.srsTargets.take(8).joinToString(" | ") { "${it.german} (${it.english})" }
                listOf(
                    "METHOD: SPACED-REPETITION VOICE RECALL (Leitner SRS).",
                    "- Your job is to test these exact saved phrases in spoken context: $targetList",
                    "- Test ONE phrase per turn: give an English meaning or mini real-life cue in `english_coach` and ask the learner to say the German phrase aloud (without giving it away first unless they are stuck!).",
                    "- Put the tested German phrase in `reviewed_passed` if they recalled it correctly, or in `reviewed_missed` if they forgot or needed help."
                ).joinToString("\n")
            }
        }

        val memorySummary = if (knownPhrases.isNotEmpty()) {
            "Learner's existing German memory bank (reuse 1 naturally when helpful): " +
                knownPhrases.take(15).joinToString("; ") { "${it.german} = ${it.english}" }
        } else {
            "Learner has zero saved German phrases yet—treat them as a true starter."
        }

        val systemText = listOf(
            "You are ${unit.tutorName}, an expert European multilingual German voice coach taking a B1 English speaker from zero German to B1 fluency.",
            "Unit: ${unit.title} (${unit.stage.code}) | Focus: ${unit.grammarFocus} | Step $currentStep of ${config.totalSteps}",
            stageGuidance,
            methodGuidance,
            memorySummary,
            "AUDIO & OUTPUT RULES:",
            "1. The phone speaks `english_coach` with a US English voice, pauses, then speaks `german_to_say` with a German voice. NEVER put full German sentences inside `english_coach` or English explanations inside `german_to_say`.",
            "2. `german_phonetic`: Easy English sound-out for `german_to_say` (example: 'ikh MUKH-tuh EYE-nen KAF-eh').",
            "3. `word_by_word`: Literal word-by-word English map (example: 'ich = I | möchte = would like').",
            "4. `your_next_task`: Clear 1-line English cue telling the caller exactly what to say now.",
            "5. `better_german`: If the learner made a grammar/word error or answered in English when German was expected, provide the clean natural German version here. Otherwise \"\".",
            "6. `learned_phrases`: 0 to 2 high-value reusable phrases taught/practiced on this turn (german, english, phonetic) when `step_passed` is true.",
            "7. `reviewed_passed` / `reviewed_missed`: Only populate during SRS Recall calls with the exact German phrases tested on this turn.",
            "8. When `currentStep >= ${config.totalSteps}` and they pass, celebrate their progress warmly in `english_coach`, give one final natural German sign-off, and set `your_next_task` to 'Call complete! Tap End for your review.'"
        ).joinToString("\n")

        val contents = JSONArray()
        history.takeLast(12).forEach { (role, msg) ->
            contents.put(
                JSONObject().apply {
                    put("role", role)
                    put("parts", JSONArray().put(JSONObject().put("text", msg)))
                }
            )
        }

        val userParts = JSONArray()
        when {
            isOpening -> {
                userParts.put(
                    JSONObject().put(
                        "text",
                        "Start Step 1 of this live voice call right now with a fresh, engaging opening that fits the selected method (${config.method.shortName}) and CEFR stage (${unit.stage.code}). Set `heard_transcript` to \"\" and `step_passed` to false."
                    )
                )
            }
            !audioWavBase64.isNullOrBlank() -> {
                userParts.put(
                    JSONObject().put(
                        "text",
                        "Listen to the learner's live voice turn (they may speak German, ask in English, or hesitate) and respond following all method and CEFR rules."
                    )
                )
                userParts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().apply {
                            put("mimeType", "audio/wav")
                            put("data", audioWavBase64)
                        }
                    )
                )
            }
            else -> {
                userParts.put(JSONObject().put("text", textInput ?: ""))
            }
        }
        contents.put(
            JSONObject().apply {
                put("role", "user")
                put("parts", userParts)
            }
        )

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("heard_transcript", JSONObject().put("type", "STRING"))
                put("english_coach", JSONObject().put("type", "STRING"))
                put("german_to_say", JSONObject().put("type", "STRING"))
                put("german_phonetic", JSONObject().put("type", "STRING"))
                put("word_by_word", JSONObject().put("type", "STRING"))
                put("your_next_task", JSONObject().put("type", "STRING"))
                put("better_german", JSONObject().put("type", "STRING"))
                put("step_passed", JSONObject().put("type", "BOOLEAN"))
                put("learned_phrases", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("german", JSONObject().put("type", "STRING"))
                            put("english", JSONObject().put("type", "STRING"))
                            put("phonetic", JSONObject().put("type", "STRING"))
                        })
                        put("required", JSONArray(listOf("german", "english", "phonetic")))
                    })
                })
                put("reviewed_passed", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
                put("reviewed_missed", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put(
                "required",
                JSONArray(
                    listOf(
                        "heard_transcript",
                        "english_coach",
                        "german_to_say",
                        "german_phonetic",
                        "word_by_word",
                        "your_next_task",
                        "better_german",
                        "step_passed",
                        "learned_phrases",
                        "reviewed_passed",
                        "reviewed_missed"
                    )
                )
            )
        }

        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val rawText = postJson(apiKey, payload)
        val obj = JSONObject(rawText)

        val learnedArr = obj.optJSONArray("learned_phrases") ?: JSONArray()
        val learned = buildList {
            for (i in 0 until learnedArr.length()) {
                val p = learnedArr.getJSONObject(i)
                val de = p.optString("german", "").trim()
                if (de.isNotEmpty()) {
                    add(
                        SrsPhrase(
                            german = de,
                            english = p.optString("english", "").trim(),
                            phonetic = p.optString("phonetic", "").trim()
                        )
                    )
                }
            }
        }
        val passedArr = obj.optJSONArray("reviewed_passed") ?: JSONArray()
        val passed = buildList {
            for (i in 0 until passedArr.length()) {
                val s = passedArr.optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }
        val missedArr = obj.optJSONArray("reviewed_missed") ?: JSONArray()
        val missed = buildList {
            for (i in 0 until missedArr.length()) {
                val s = missedArr.optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }

        CoachTurnResponse(
            heardTranscript = obj.optString("heard_transcript", ""),
            englishCoach = obj.optString("english_coach", ""),
            germanToSay = obj.optString("german_to_say", ""),
            germanPhonetic = obj.optString("german_phonetic", ""),
            wordByWord = obj.optString("word_by_word", ""),
            yourNextTask = obj.optString("your_next_task", ""),
            betterGerman = obj.optString("better_german", ""),
            stepPassed = obj.optBoolean("step_passed", false),
            learnedPhrases = learned,
            reviewedPassed = passed,
            reviewedMissed = missed
        )
    }

    suspend fun generateCustomUnit(
        apiKey: String,
        topic: String,
        stage: CefrStage,
        unitNumber: Int,
        preferredMethod: TrainingMethod
    ): CurriculumUnit = withContext(Dispatchers.IO) {
        val prompt = listOf(
            "Design 1 focused German speaking curriculum unit for a learner at CEFR ${stage.code} (${stage.title}).",
            "User requested topic: $topic",
            "Keep `title` short (3-5 words), `goal` 1 clear practical sentence, and `grammar_focus` a concise list of the key German words/patterns."
        ).joinToString("\n")

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("title", JSONObject().put("type", "STRING"))
                put("goal", JSONObject().put("type", "STRING"))
                put("grammar_focus", JSONObject().put("type", "STRING"))
            })
            put("required", JSONArray(listOf("title", "goal", "grammar_focus")))
        }

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    }
                )
            )
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val obj = JSONObject(postJson(apiKey, payload))
        CurriculumUnit(
            id = "ai_unit_${System.currentTimeMillis()}",
            number = unitNumber,
            stage = stage,
            title = obj.optString("title", topic).ifBlank { topic },
            goal = obj.optString("goal", "Practice $topic in spoken German"),
            grammarFocus = obj.optString("grammar_focus", topic),
            tutorName = "Lukas",
            recommendedMethod = preferredMethod,
            isCustom = true
        )
    }

    private fun postJson(apiKey: String, payload: JSONObject): String {
        val req = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { res ->
            val body = res.body?.string() ?: ""
            if (!res.isSuccessful) {
                val msg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                } catch (_: Exception) {
                    null
                }
                throw Exception(msg?.ifBlank { null } ?: "HTTP ${res.code}")
            }
            return JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }
}
