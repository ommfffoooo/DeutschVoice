package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_call_prefs", Context.MODE_PRIVATE)

    fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun loadSavedWords(): List<String> {
        val raw = prefs.getString("saved_words", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val w = arr.optString(i).trim()
                    if (w.isNotEmpty()) add(w)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addSavedWords(words: List<String>): List<String> {
        val cur = loadSavedWords().toMutableList()
        for (w in words) {
            val clean = w.trim()
            if (clean.isNotEmpty() && !cur.contains(clean)) {
                cur.add(0, clean)
            }
        }
        val trimmed = cur.take(40)
        prefs.edit().putString("saved_words", JSONArray(trimmed).toString()).apply()
        return trimmed
    }

    fun removeSavedWord(word: String): List<String> {
        val updated = loadSavedWords().filterNot { it == word }
        prefs.edit().putString("saved_words", JSONArray(updated).toString()).apply()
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
                                    german = to.optString("german", ""),
                                    english = to.optString("english", ""),
                                    phonetic = to.optString("phonetic", ""),
                                    betterGerman = to.optString("betterGerman", ""),
                                    coachTip = to.optString("coachTip", "")
                                )
                            )
                        }
                    }
                    add(
                        CallRecord(
                            id = obj.optString("id", "call_$i"),
                            scenarioTitle = obj.optString("scenarioTitle", "Voice Call"),
                            durationSec = obj.optInt("durationSec", 0),
                            timestamp = obj.optLong("timestamp", 0L),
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
        val updated = (listOf(record) + loadCallHistory()).take(12)
        val arr = JSONArray()
        updated.forEach { rec ->
            val turnsArr = JSONArray()
            rec.turns.forEach { t ->
                turnsArr.put(
                    JSONObject().apply {
                        put("isUser", t.isUser)
                        put("german", t.german)
                        put("english", t.english)
                        put("phonetic", t.phonetic)
                        put("betterGerman", t.betterGerman)
                        put("coachTip", t.coachTip)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("scenarioTitle", rec.scenarioTitle)
                    put("durationSec", rec.durationSec)
                    put("timestamp", rec.timestamp)
                    put("turns", turnsArr)
                }
            )
        }
        prefs.edit().putString("call_history", arr.toString()).apply()
        return updated
    }
}
