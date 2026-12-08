package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_live_b1_prefs", Context.MODE_PRIVATE)
    private val dayMs = 24L * 60L * 60L * 1000L

    fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun getTotalSpeakingSeconds(): Int = prefs.getInt("total_speaking_sec", 0)

    fun addSpeakingSeconds(deltaSec: Int): Int {
        val next = getTotalSpeakingSeconds() + deltaSec.coerceAtLeast(0)
        prefs.edit().putInt("total_speaking_sec", next).apply()
        return next
    }

    fun loadUnitRuns(): Map<String, Int> {
        val raw = prefs.getString("unit_runs", null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, obj.optInt(k, 0))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun incrementUnitRun(unitId: String): Map<String, Int> {
        val cur = loadUnitRuns().toMutableMap()
        cur[unitId] = (cur[unitId] ?: 0) + 1
        saveUnitRuns(cur)
        return cur
    }

    fun completeUnitNow(unitId: String): Map<String, Int> {
        val cur = loadUnitRuns().toMutableMap()
        val existing = cur[unitId] ?: 0
        cur[unitId] = maxOf(existing, 3)
        saveUnitRuns(cur)
        clearCheckpoint()
        return cur
    }

    private fun saveUnitRuns(map: Map<String, Int>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("unit_runs", obj.toString()).apply()
    }

    fun loadSrsPhrases(): List<SrsPhrase> {
        val raw = prefs.getString("srs_phrases", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val de = o.optString("german", "").trim()
                    if (de.isNotEmpty()) {
                        add(
                            SrsPhrase(
                                german = de,
                                english = o.optString("english", ""),
                                independentUses = o.optInt("independentUses", 0).coerceAtLeast(0),
                                box = o.optInt("box", 1).coerceIn(1, 5),
                                nextDueMs = o.optLong("nextDueMs", 0L)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveSrsPhrases(list: List<SrsPhrase>) {
        val arr = JSONArray()
        list.take(350).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("german", p.german)
                    put("english", p.english)
                    put("independentUses", p.independentUses)
                    put("box", p.box)
                    put("nextDueMs", p.nextDueMs)
                }
            )
        }
        prefs.edit().putString("srs_phrases", arr.toString()).apply()
    }

    fun applyWordMasteryUpdate(
        wordUpdates: List<WordMasteryUpdate>,
        passedDue: List<String>,
        missedDue: List<String>
    ): List<SrsPhrase> {
        val now = System.currentTimeMillis()
        val list = loadSrsPhrases().toMutableList()

        // 1. Update spaced-repetition intervals for already-mastered words
        for (i in list.indices) {
            val p = list[i]
            val wasMissed = missedDue.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            val wasPassed = passedDue.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            list[i] = when {
                wasMissed -> p.copy(independentUses = minOf(p.independentUses, 3), box = 1, nextDueMs = now + dayMs)
                wasPassed -> {
                    val nextBox = (p.box + 1).coerceAtMost(5)
                    val days = when (nextBox) {
                        1 -> 1L
                        2 -> 3L
                        3 -> 7L
                        4 -> 14L
                        else -> 30L
                    }
                    p.copy(independentUses = maxOf(p.independentUses, 4), box = nextBox, nextDueMs = now + days * dayMs)
                }
                else -> p
            }
        }

        // 2. Apply 4x independent mastery progression for words practiced in this session
        for (u in wordUpdates) {
            val cleanDe = u.german.trim()
            if (cleanDe.isEmpty()) continue
            val added = u.independentUsesAdded.coerceIn(0, 4)
            val idx = list.indexOfFirst { it.german.equals(cleanDe, ignoreCase = true) }

            if (idx >= 0) {
                val existing = list[idx]
                val nextUses = if (u.neededHelp && added == 0) {
                    existing.independentUses.coerceAtMost(3)
                } else {
                    (existing.independentUses + added).coerceAtMost(8)
                }
                val justMastered = !existing.isMastered && nextUses >= 4
                val nextDue = when {
                    justMastered -> now + 3L * dayMs
                    nextUses < 4 -> now
                    else -> existing.nextDueMs
                }
                list[idx] = existing.copy(
                    english = u.english.ifBlank { existing.english },
                    independentUses = nextUses,
                    box = if (justMastered) 2 else existing.box,
                    nextDueMs = nextDue
                )
            } else {
                val initialUses = if (u.neededHelp && added == 0) 0 else added
                list.add(
                    0,
                    SrsPhrase(
                        german = cleanDe,
                        english = u.english.trim(),
                        independentUses = initialUses,
                        box = if (initialUses >= 4) 2 else 1,
                        nextDueMs = if (initialUses >= 4) now + 3L * dayMs else now
                    )
                )
            }
        }

        // Keep actively learning words at the top so they are easy to see and prioritize
        val sorted = list.sortedWith(
            compareBy<SrsPhrase> { it.isMastered }.thenBy { it.independentUses }
        )
        saveSrsPhrases(sorted)
        return sorted
    }

    fun loadCheckpoint(): SessionCheckpoint? {
        val raw = prefs.getString("session_checkpoint", null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val unitId = obj.optString("unitId", "").trim()
            if (unitId.isEmpty()) return null

            val wordsArr = obj.optJSONArray("activeWords") ?: JSONArray()
            val words = buildList {
                for (i in 0 until wordsArr.length()) {
                    val w = wordsArr.optString(i).trim()
                    if (w.isNotEmpty()) add(w)
                }
            }
            val exArr = obj.optJSONArray("recentExchanges") ?: JSONArray()
            val exchanges = buildList {
                for (i in 0 until exArr.length()) {
                    val eo = exArr.getJSONObject(i)
                    val txt = eo.optString("text", "").trim()
                    if (txt.isNotEmpty()) {
                        add(TranscriptLine(isUser = eo.optBoolean("isUser", false), text = txt))
                    }
                }
            }
            SessionCheckpoint(
                unitId = unitId,
                lastSummary = obj.optString("lastSummary", ""),
                activeWords = words,
                recentExchanges = exchanges,
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveCheckpoint(checkpoint: SessionCheckpoint) {
        val exArr = JSONArray()
        checkpoint.recentExchanges.takeLast(8).forEach { line ->
            exArr.put(
                JSONObject().apply {
                    put("isUser", line.isUser)
                    put("text", line.text)
                }
            )
        }
        val obj = JSONObject().apply {
            put("unitId", checkpoint.unitId)
            put("lastSummary", checkpoint.lastSummary)
            put("activeWords", JSONArray(checkpoint.activeWords.take(6)))
            put("recentExchanges", exArr)
            put("updatedAtMs", checkpoint.updatedAtMs)
        }
        prefs.edit().putString("session_checkpoint", obj.toString()).apply()
    }

    fun clearCheckpoint() {
        prefs.edit().remove("session_checkpoint").apply()
    }

    fun resetProgress() {
        prefs.edit()
            .remove("unit_runs")
            .remove("srs_phrases")
            .remove("total_speaking_sec")
            .remove("session_checkpoint")
            .apply()
    }
}
