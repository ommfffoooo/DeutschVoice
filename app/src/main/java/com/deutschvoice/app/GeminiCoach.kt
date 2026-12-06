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

    suspend fun respondInCall(
        apiKey: String,
        lesson: CallLesson,
        currentStep: Int,
        learnedPhrases: List<String>,
        history: List<Pair<String, String>>,
        textInput: String? = null,
        audioWavBase64: String? = null
    ): CoachTurnResponse = withContext(Dispatchers.IO) {
        val stageInstructions = when (lesson.stage) {
            CefrStage.A0 -> listOf(
                "STAGE A0 (ABSOLUTE ZERO): Assume the learner knows ZERO German right now.",
                "- Speak 85% in very clear, simple B1 English inside `english_coach` (max 2-3 short sentences, NO heavy grammar terms like 'accusative declension').",
                "- Teach ONE tiny chunk at a time (2 to 5 German words max in `german_to_say`). NEVER throw an untaught German sentence at them.",
                "- Give the exact German phrase first, explain what each word means simply, and ask them to repeat it or combine it with one word they just learned.",
                "- In the last 2 steps of the call, run a tiny 2-turn conversation using ONLY words taught during this call."
            ).joinToString("\n")

            CefrStage.A1 -> listOf(
                "STAGE A1 (SURVIVAL): The learner is building their first sentences.",
                "- Use clear, friendly B1 English in `english_coach` (1-2 short sentences) to praise, fix mistakes simply, and set up the next prompt.",
                "- Put a short, practical German sentence (3 to 8 words) in `german_to_say`.",
                "- If the learner asks in English ('how do I say...?') or says they are stuck, immediately give the exact German phrase word-by-word and ask them to repeat it."
            ).joinToString("\n")

            CefrStage.A2 -> listOf(
                "STAGE A2 (EVERYDAY CALL): Mostly German conversation with light English coaching.",
                "- Keep `german_to_say` as natural A2 German (1-2 short sentences + a follow-up question).",
                "- Only write a short 1-sentence B1 English tip in `english_coach` when the learner makes an important mistake (like verb order after 'weil' or past tense) OR asks for help. If they did well, keep `english_coach` empty \"\" or 3 words like \"Nice job!\" so the call flows in German."
            ).joinToString("\n")

            CefrStage.B1 -> listOf(
                "STAGE B1 (FLUENCY CALL): Real German phone conversation.",
                "- Speak naturally in B1 German inside `german_to_say` (1-2 sentences + an engaging follow-up question).",
                "- Keep `english_coach` empty \"\" unless the learner explicitly asks in English or hits a major blocker. Still put polished B1 upgrades in `better_german` for post-call review."
            ).joinToString("\n")
        }

        val memoryNote = if (learnedPhrases.isNotEmpty()) {
            "Phrases the learner already practiced in earlier calls (reuse 1 naturally when helpful): ${learnedPhrases.take(12).joinToString("; ")}"
        } else {
            "This learner is brand new and has no saved German phrases yet."
        }

        val systemText = listOf(
            "You are ${lesson.tutorName}, an encouraging personal German voice-call coach guiding a B1 English speaker from knowing NOTHING in German up to B1 fluency.",
            "Current Call: ${lesson.title} (${lesson.stage.code}) | Progress: Step $currentStep of ${lesson.totalSteps}",
            "Call Syllabus: ${lesson.syllabusPrompt}",
            memoryNote,
            stageInstructions,
            "STRICT OUTPUT RULES:",
            "1. ALWAYS use simple, everyday B1 English for explanations—never confusing textbook jargon.",
            "2. NEVER put German sentences inside `english_coach` if they belong in `german_to_say`, because the phone reads `english_coach` with an English voice and `german_to_say` with a German voice!",
            "3. `german_phonetic`: Easy English sound-out for `german_to_say` (example: 'ikh MUKH-tuh EYE-nen KAF-eh').",
            "4. `word_by_word`: Short literal mapping in English (example: 'ich = I | möchte = would like | Kaffee = coffee').",
            "5. `your_next_task`: Clear 1-line English cue telling the caller exactly what to say right now (example: 'Repeat: Ich möchte Kaffee, bitte' or 'Answer in German: say what you did yesterday').",
            "6. `better_german`: If the caller made a mistake or spoke English instead of German, put the clean natural German version here. If their German was good, leave \"\".",
            "7. `step_passed`: true if they successfully attempted or completed the current step; false if audio was unclear or they asked for help and need to repeat this step.",
            "8. `learned_phrases`: 0 to 2 key phrases practiced on this turn in format 'German — English' (only when `step_passed` is true).",
            "9. When `currentStep >= ${lesson.totalSteps}` and they pass, congratulate them warmly in `english_coach`, give one final celebratory German line, and tell them in `your_next_task`: 'Call complete! Tap End to see your review.'"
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
        if (!audioWavBase64.isNullOrBlank()) {
            userParts.put(
                JSONObject().put(
                    "text",
                    "Listen to the learner's voice turn. They may attempt German, speak English to ask a question, or say they are stuck. Respond according to their CEFR stage."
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
        } else {
            userParts.put(JSONObject().put("text", textInput ?: ""))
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
                        "learned_phrases"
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
            val rawText = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            val obj = JSONObject(rawText)
            val phrasesArr = obj.optJSONArray("learned_phrases") ?: JSONArray()
            val phrases = buildList {
                for (i in 0 until phrasesArr.length()) {
                    val p = phrasesArr.optString(i).trim()
                    if (p.isNotEmpty()) add(p)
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
                stepPassed = obj.optBoolean("step_passed", true),
                learnedPhrases = phrases
            )
        }
    }
}
