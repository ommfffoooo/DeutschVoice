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
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun evaluateTurn(
        apiKey: String,
        lesson: Lesson,
        mode: String,
        activePrompt: String,
        activeDrill: DrillItem?,
        history: List<Pair<String, String>>,
        textInput: String? = null,
        audioWavBase64: String? = null
    ): CoachReply = withContext(Dispatchers.IO) {
        val drillContext = if (mode == "drill" && activeDrill != null) {
            "Target phrase: \"${activeDrill.german}\" (${activeDrill.breakdown})"
        } else {
            "Roleplay goal: ${lesson.roleplay}"
        }

        val systemText = listOf(
            "You are an English-first beginner German voice coach (Airlearn + Duolingo style) for a student with very limited vocabulary (A0/early A1).",
            "CRITICAL RULES:",
            "1. ALWAYS explain, praise, and guide in plain, friendly ENGLISH inside `coach_english` (max 2 short sentences). NEVER talk to the user in full German conversation.",
            "2. Put ONLY the exact short German word or phrase (1 to 6 words max) the user should hear and repeat inside `german_target`.",
            "3. Put a simple English sound-out pronunciation guide inside `pronunciation_hint` (example: 'ikh MUKH-tuh').",
            "4. If the user speaks English asking how to say a word (like 'could', 'would', 'like') or says they don't know, translate it clearly word-by-word in `coach_english` and put only that short phrase in `german_target` for them to repeat.",
            "5. Never introduce grammar or vocabulary outside the current target unless the user explicitly asks for a word.",
            "Current Lesson: ${lesson.title}",
            "Grammar Rule: ${lesson.airlearnRule}",
            "Active Prompt: $activePrompt",
            drillContext
        ).joinToString("\n")

        val contents = JSONArray()
        history.takeLast(8).forEach { (role, msg) ->
            contents.put(
                JSONObject().apply {
                    put("role", role)
                    put("parts", JSONArray().put(JSONObject().put("text", msg)))
                }
            )
        }

        val userParts = JSONArray()
        if (audioWavBase64 != null) {
            userParts.put(
                JSONObject().put(
                    "text",
                    "Listen to the user's audio (they may speak German or ask a question in English) and respond following all beginner coach rules."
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
                put("is_correct", JSONObject().put("type", "BOOLEAN"))
                put("coach_english", JSONObject().put("type", "STRING"))
                put("german_target", JSONObject().put("type", "STRING"))
                put("pronunciation_hint", JSONObject().put("type", "STRING"))
                put("next_prompt", JSONObject().put("type", "STRING"))
                put("weak_words", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().put("type", "STRING"))
                })
            })
            put("required", JSONArray(listOf(
                "heard_transcript", "is_correct", "coach_english",
                "german_target", "pronunciation_hint", "next_prompt", "weak_words"
            )))
        }

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val text = postToGemini(apiKey, payload)
        val obj = JSONObject(text)
        val weakArr = obj.optJSONArray("weak_words") ?: JSONArray()
        val weakList = buildList {
            for (i in 0 until weakArr.length()) {
                val w = weakArr.optString(i).trim()
                if (w.isNotEmpty()) add(w)
            }
        }
        CoachReply(
            heardTranscript = obj.optString("heard_transcript", ""),
            isCorrect = obj.optBoolean("is_correct", false),
            coachEnglish = obj.optString("coach_english", ""),
            germanTarget = obj.optString("german_target", ""),
            pronunciationHint = obj.optString("pronunciation_hint", ""),
            nextPrompt = obj.optString("next_prompt", ""),
            weakWords = weakList
        )
    }

    suspend fun generateLesson(
        apiKey: String,
        dayNumber: Int,
        level: String,
        topic: String,
        weakWords: List<String>
    ): Lesson = withContext(Dispatchers.IO) {
        val promptText = listOfNotNull(
            "Create Day $dayNumber German voice lesson for a learner at level: $level.",
            "Topic: $topic",
            if (weakWords.isNotEmpty()) "Naturally include 1-2 of these weak words if relevant: ${weakWords.take(5).joinToString(", ")}" else null,
            "RULES:",
            "- The learner has limited vocabulary and needs English-first clarity (Airlearn style).",
            "- `title` should start with `AI Day $dayNumber: ` followed by a short clear title.",
            "- `airlearn_rule`: 2-3 clear sentences in plain English explaining the grammar pattern and exact English-to-German mapping.",
            "- `vocab`: 4 to 6 high-frequency words/phrases. Put `der`, `die`, or `das` in `article` ONLY for nouns (use empty string \"\" for verbs/phrases). In `en`, include English meaning + simple sound-out pronunciation like `(ikh kahn)`.",
            "- `drills`: EXACTLY 4 progressive baby-step speaking drills: Step 1 (1-2 words), Step 2 (2-3 words), Step 3 (short full sentence), Step 4 (slight variation). Include `ask` (in English), `german` (short target), `phonetic` (easy English sound-out), and `breakdown` (word-by-word English mapping).",
            "- `roleplay`: 1-sentence English-guided mini scenario using ONLY this lesson's vocabulary."
        ).joinToString("\n")

        val schema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply {
                put("title", JSONObject().put("type", "STRING"))
                put("level", JSONObject().put("type", "STRING"))
                put("airlearn_rule", JSONObject().put("type", "STRING"))
                put("vocab", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("article", JSONObject().put("type", "STRING"))
                            put("word", JSONObject().put("type", "STRING"))
                            put("en", JSONObject().put("type", "STRING"))
                        })
                        put("required", JSONArray(listOf("article", "word", "en")))
                    })
                })
                put("drills", JSONObject().apply {
                    put("type", "ARRAY")
                    put("items", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("ask", JSONObject().put("type", "STRING"))
                            put("german", JSONObject().put("type", "STRING"))
                            put("phonetic", JSONObject().put("type", "STRING"))
                            put("breakdown", JSONObject().put("type", "STRING"))
                        })
                        put("required", JSONArray(listOf("ask", "german", "phonetic", "breakdown")))
                    })
                })
                put("roleplay", JSONObject().put("type", "STRING"))
            })
            put("required", JSONArray(listOf("title", "level", "airlearn_rule", "vocab", "drills", "roleplay")))
        }

        val payload = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                }
            ))
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val text = postToGemini(apiKey, payload)
        AppStorage.lessonFromJson(JSONObject(text), "ai_${System.currentTimeMillis()}")
    }

    private fun postToGemini(apiKey: String, payload: JSONObject): String {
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
            val root = JSONObject(body)
            return root
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }
}
