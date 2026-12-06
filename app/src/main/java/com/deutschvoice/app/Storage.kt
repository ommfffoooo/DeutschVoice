package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_zero_to_b1_prefs", Context.MODE_PRIVATE)

    fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun loadCompletedLessonIds(): Set<String> {
        val raw = prefs.getString("completed_lessons", null) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun markLessonCompleted(lessonId: String): Set<String> {
        val updated = loadCompletedLessonIds() + lessonId
        prefs.edit().putString("completed_lessons", JSONArray(updated.toList()).toString()).apply()
        return updated
    }

    fun loadLearnedPhrases(): List<String> {
        val raw = prefs.getString("learned_phrases", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i).trim()
                    if (p.isNotEmpty()) add(p)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addLearnedPhrases(phrases: List<String>): List<String> {
        val cur = loadLearnedPhrases().toMutableList()
        for (p in phrases) {
            val clean = p.trim()
            if (clean.isNotEmpty() && cur.none { it.equals(clean, ignoreCase = true) }) {
                cur.add(0, clean)
            }
        }
        val trimmed = cur.take(60)
        prefs.edit().putString("learned_phrases", JSONArray(trimmed).toString()).apply()
        return trimmed
    }

    fun removeLearnedPhrase(phrase: String): List<String> {
        val updated = loadLearnedPhrases().filterNot { it == phrase }
        prefs.edit().putString("learned_phrases", JSONArray(updated).toString()).apply()
        return updated
    }

    fun loadCallHistory(): List<CallRecord> {
        val raw = prefs.getString("call_history", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val turnsArr = obj.optJSONArray("turns") ?: JSONArray()
                    val turns = buildList {
                        for (t in 0 until turnsArr.length()) {
                            val to = turnsArr.getJSONObject(t)
                            add(
                                CallTurn(
                                    isUser = to.optBoolean("isUser", false),
                                    spokenText = to.optString("spokenText", ""),
                                    coachEnglish = to.optString("coachEnglish", ""),
                                    phonetic = to.optString("phonetic", ""),
                                    wordByWord = to.optString("wordByWord", ""),
                                    betterGerman = to.optString("betterGerman", "")
                                )
                            )
                        }
                    }
                    add(
                        CallRecord(
                            id = obj.optString("id", "rec_$i"),
                            lessonId = obj.optString("lessonId", ""),
                            title = obj.optString("title", "German Call"),
                            stageCode = obj.optString("stageCode", "A0"),
                            durationSec = obj.optInt("durationSec", 0),
                            completedSteps = obj.optInt("completedSteps", 0),
                            totalSteps = obj.optInt("totalSteps", 8),
                            turns = turns
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCallRecord(record: CallRecord): List<CallRecord> {
        val updated = (listOf(record) + loadCallHistory()).take(15)
        val arr = JSONArray()
        updated.forEach { rec ->
            val turnsArr = JSONArray()
            rec.turns.forEach { t ->
                turnsArr.put(
                    JSONObject().apply {
                        put("isUser", t.isUser)
                        put("spokenText", t.spokenText)
                        put("coachEnglish", t.coachEnglish)
                        put("phonetic", t.phonetic)
                        put("wordByWord", t.wordByWord)
                        put("betterGerman", t.betterGerman)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("lessonId", rec.lessonId)
                    put("title", rec.title)
                    put("stageCode", rec.stageCode)
                    put("durationSec", rec.durationSec)
                    put("completedSteps", rec.completedSteps)
                    put("totalSteps", rec.totalSteps)
                    put("turns", turnsArr)
                }
            )
        }
        prefs.edit().putString("call_history", arr.toString()).apply()
        return updated
    }
}
