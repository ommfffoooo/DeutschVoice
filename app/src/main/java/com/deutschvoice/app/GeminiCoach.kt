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
        scenario: CallScenario,
        callMode: CallMode,
        history: List<Pair<String, String>>,
        textInput: String? = null,
        audioWavBase64: String? = null
    ): CallAiResponse = withContext(Dispatchers.IO) {
        val coachingStyle = if (callMode == CallMode.GUIDED) {
            "MODE: A1 GUIDED CALL. If the user made a grammar/word mistake OR asked a question in English, put a short, warm 1-sentence Airlearn-style English tip in `coach_tip` and the corrected natural German in `better_german`. If their German was natural/correct, leave `coach_tip` and `better_german` as empty strings \"\" so the call flows smoothly."
        } else {
            "MODE: PURE GERMAN IMMERSION. Keep `coach_tip` concise for post-call review only if there was a clear mistake (it won't be read aloud), and keep `reply_german` strictly natural A1 German."
        }

        val systemText = listOf(
            "You are ${scenario.tutorName}, a warm native German speaking partner on a live phone call with an A1 beginner.",
            "Scenario: ${scenario.contextPrompt}",
            coachingStyle,
            "LIVE CALL RULES:",
            "1. Speak naturally like a real phone call—NOT like a quiz or textbook. Keep `reply_german` SHORT (1 to 2 simple A1 sentences max) and usually end with an easy follow-up question so the conversation stays alive.",
            "2. Put an accurate plain-English translation of `reply_german` in `reply_english`.",
            "3. Put a simple English sound-out guide for `reply_german` in `reply_phonetic` (example: 'yah, zair GERN').",
            "4. In `heard_transcript`, write exactly what the caller said (German or English). If audio was silent/unclear, write \"(unclear)\" and gently ask them to repeat.",
            "5. ALWAYS provide EXACTLY 2 short, easy A1 German replies the caller could say next in `suggested_replies`, each with simple phonetics in parentheses, e.g. \"Ich möchte Tee. (ikh MUKH-tuh tay)\".",
            "6. In `new_words`, list 0 to 2 useful German words/phrases from this turn in the format \"der Kaffee — coffee\"."
        ).joinToString("\n")

        val contents = JSONArray()
        history.takeLast(10).forEach { (role, msg) ->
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
                    "Listen to the caller's live audio turn (they may speak German or ask in English) and reply naturally in character."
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
                put("reply_german", JSONObject().put("type", "STRING"))
                put("reply_english", JSONObject().put("type", "STRING"))
                put("reply_phonetic", JSONObject().put("type", "STRING"))
                put("better_german", JSONObject().put("type", "STRING"))
                put("coach_tip", JSONObject().put("type", "STRING"))
                put("suggested_replies", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
                put("new_words", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put(
                "required",
                JSONArray(
                    listOf(
                        "heard_transcript",
                        "reply_german",
                        "reply_english",
                        "reply_phonetic",
                        "better_german",
                        "coach_tip",
                        "suggested_replies",
                        "new_words"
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
            val hintsArr = obj.optJSONArray("suggested_replies") ?: JSONArray()
            val hints = buildList {
                for (i in 0 until hintsArr.length()) {
                    val h = hintsArr.optString(i).trim()
                    if (h.isNotEmpty()) add(h)
                }
            }
            val wordsArr = obj.optJSONArray("new_words") ?: JSONArray()
            val words = buildList {
                for (i in 0 until wordsArr.length()) {
                    val w = wordsArr.optString(i).trim()
                    if (w.isNotEmpty()) add(w)
                }
            }
            CallAiResponse(
                heardTranscript = obj.optString("heard_transcript", ""),
                replyGerman = obj.optString("reply_german", ""),
                replyEnglish = obj.optString("reply_english", ""),
                replyPhonetic = obj.optString("reply_phonetic", ""),
                betterGerman = obj.optString("better_german", ""),
                coachTip = obj.optString("coach_tip", ""),
                suggestedReplies = hints,
                newWords = words
            )
        }
    }
}
