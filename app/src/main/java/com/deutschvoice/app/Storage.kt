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
        list.take(300).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("german", p.german)
                    put("english", p.english)
                    put("box", p.box)
                    put("nextDueMs", p.nextDueMs)
                }
            )
        }
        prefs.edit().putString("srs_phrases", arr.toString()).apply()
    }

    fun applyBackgroundUpdate(
        newPhrases: List<SrsPhrase>,
        passed: List<String>,
        missed: List<String>
    ): List<SrsPhrase> {
        val now = System.currentTimeMillis()
        val updated = loadSrsPhrases().map { p ->
            val wasMissed = missed.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            val wasPassed = passed.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            when {
                wasMissed -> p.copy(box = 1, nextDueMs = now + dayMs)
                wasPassed -> {
                    val nextBox = (p.box + 1).coerceAtMost(5)
                    val days = when (nextBox) {
                        1 -> 1L
                        2 -> 3L
                        3 -> 7L
                        4 -> 14L
                        else -> 30L
                    }
                    p.copy(box = nextBox, nextDueMs = now + days * dayMs)
                }
                else -> p
            }
        }.toMutableList()

        for (np in newPhrases) {
            val cleanDe = np.german.trim()
            if (cleanDe.isEmpty()) continue
            if (updated.none { it.german.equals(cleanDe, ignoreCase = true) }) {
                updated.add(
                    0,
                    SrsPhrase(
                        german = cleanDe,
                        english = np.english.trim(),
                        box = 1,
                        nextDueMs = now + dayMs
                    )
                )
            }
        }
        saveSrsPhrases(updated)
        return updated
    }

    fun resetProgress() {
        prefs.edit()
            .remove("unit_runs")
            .remove("srs_phrases")
            .remove("total_speaking_sec")
            .apply()
    }
}
