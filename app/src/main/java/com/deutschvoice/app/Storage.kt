package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

class AppStorage(context: Context) {
    // Fresh namespace for clean new-app state; preserves only API key & mic mode from earlier builds
    private val prefs = context.getSharedPreferences("deutsch_voice_v2_prefs", Context.MODE_PRIVATE)
    private val legacyPrefs = context.getSharedPreferences("deutsch_live_b1_prefs", Context.MODE_PRIVATE)

    fun getApiKey(): String =
        prefs.getString("api_key", null)?.takeIf { it.isNotBlank() }
            ?: legacyPrefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).commit()
    }

    fun getMicMode(): MicMode {
        val raw = prefs.getString("mic_mode", null)
            ?: legacyPrefs.getString("mic_mode", MicMode.TAP_TO_TALK.name)
        return MicMode.entries.firstOrNull { it.name == raw } ?: MicMode.TAP_TO_TALK
    }

    fun saveMicMode(mode: MicMode) {
        prefs.edit().putString("mic_mode", mode.name).commit()
    }

    fun getTotalSpeakingSeconds(): Int = prefs.getInt("total_speaking_sec", 0)

    fun addSpeakingSeconds(deltaSec: Int): Int {
        val next = getTotalSpeakingSeconds() + deltaSec.coerceAtLeast(0)
        prefs.edit().putInt("total_speaking_sec", next).commit()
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

    /**
     * Advances unit phases synchronously after every 6 spoken turns on that unit
     * so force-closing mid-session still preserves lesson progression.
     */
    fun recordUnitTurn(unitId: String): Map<String, Int> {
        val key = "unit_turns_$unitId"
        val turns = prefs.getInt(key, 0) + 1
        prefs.edit().putInt(key, turns).commit()
        val runs = loadUnitRuns()
        val currentRun = runs[unitId] ?: 0
        val expectedRun = (turns / 6).coerceAtMost(3)
        if (expectedRun > currentRun) {
            val mutable = runs.toMutableMap()
            mutable[unitId] = expectedRun
            saveUnitRuns(mutable)
            return mutable
        }
        return runs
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
        prefs.edit().putString("unit_runs", obj.toString()).commit()
    }

    fun loadVocabWords(): List<VocabWord> {
        val raw = prefs.getString("vocab_words", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val de = o.optString("german", "").trim()
                    if (de.isNotEmpty()) {
                        add(
                            VocabWord(
                                german = de,
                                english = o.optString("english", ""),
                                halfLifeHours = o.optDouble("halfLifeHours", 6.0).coerceIn(1.0, 720.0),
                                correctCount = o.optInt("correctCount", 0).coerceAtLeast(0),
                                incorrectCount = o.optInt("incorrectCount", 0).coerceAtLeast(0),
                                lastReviewedMs = o.optLong("lastReviewedMs", 0L),
                                isUserAdded = o.optBoolean("isUserAdded", false)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveVocabWords(list: List<VocabWord>) {
        val arr = JSONArray()
        list.take(1000).forEach { w ->
            arr.put(
                JSONObject().apply {
                    put("german", w.german)
                    put("english", w.english)
                    put("halfLifeHours", w.halfLifeHours)
                    put("correctCount", w.correctCount)
                    put("incorrectCount", w.incorrectCount)
                    put("lastReviewedMs", w.lastReviewedMs)
                    put("isUserAdded", w.isUserAdded)
                }
            )
        }
        prefs.edit().putString("vocab_words", arr.toString()).commit()
    }

    /**
     * Imports user-provided known words (supports lines, comma-separated lists,
     * or pairs like "Kaffee — coffee", "Kaffee - coffee", "Kaffee = coffee", "Kaffee: coffee").
     */
    fun importKnownWords(rawText: String): Pair<List<VocabWord>, Int> {
        val now = System.currentTimeMillis()
        val list = loadVocabWords().toMutableList()
        var importedCount = 0

        val rawLines = rawText.lines()
            .map { it.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim() }
            .filter { it.isNotEmpty() }

        val entries = buildList<Pair<String, String>> {
            for (line in rawLines) {
                val hasPairDelimiter = line.contains("—") ||
                    line.contains(" - ") ||
                    line.contains("=") ||
                    line.contains(":") ||
                    line.contains("\t")

                if (!hasPairDelimiter && line.contains(",")) {
                    line.split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { add(it to "") }
                } else {
                    val parts = when {
                        line.contains("—") -> line.split("—", limit = 2)
                        line.contains(" - ") -> line.split(" - ", limit = 2)
                        line.contains("=") -> line.split("=", limit = 2)
                        line.contains(":") -> line.split(":", limit = 2)
                        line.contains("\t") -> line.split("\t", limit = 2)
                        else -> listOf(line, "")
                    }
                    val de = parts[0].trim()
                    val en = parts.getOrElse(1) { "" }.trim()
                    if (de.isNotEmpty()) add(de to en)
                }
            }
        }

        for ((de, en) in entries) {
            val idx = list.indexOfFirst { it.german.equals(de, ignoreCase = true) }
            if (idx >= 0) {
                val old = list[idx]
                list[idx] = old.copy(
                    english = en.ifBlank { old.english },
                    halfLifeHours = maxOf(old.halfLifeHours, 168.0),
                    correctCount = maxOf(old.correctCount, 3),
                    lastReviewedMs = now,
                    isUserAdded = true
                )
            } else {
                list.add(
                    VocabWord(
                        german = de,
                        english = en,
                        halfLifeHours = 168.0, // 7-day initial half-life
                        correctCount = 3,
                        incorrectCount = 0,
                        lastReviewedMs = now,
                        isUserAdded = true
                    )
                )
            }
            importedCount++
        }

        val sorted = sortWords(list, now)
        saveVocabWords(sorted)
        return sorted to importedCount
    }

    fun exportKnownWordsText(): String =
        loadVocabWords().joinToString("\n") { w ->
            if (w.english.isNotBlank()) "${w.german} — ${w.english}" else w.german
        }

    fun markWordKnown(german: String): List<VocabWord> {
        val now = System.currentTimeMillis()
        val updated = loadVocabWords().map { w ->
            if (w.german.equals(german, ignoreCase = true)) {
                w.copy(
                    halfLifeHours = maxOf(w.halfLifeHours, 168.0),
                    correctCount = maxOf(w.correctCount, 3),
                    lastReviewedMs = now,
                    isUserAdded = true
                )
            } else {
                w
            }
        }
        val sorted = sortWords(updated, now)
        saveVocabWords(sorted)
        return sorted
    }

    fun removeWord(german: String): List<VocabWord> {
        val updated = loadVocabWords().filterNot { it.german.equals(german, ignoreCase = true) }
        saveVocabWords(updated)
        return updated
    }

    /**
     * Updates word memory strength using Half-Life Regression rules:
     * correct recalls stretch half-life (×2 up to 30 days), misses compress it (×0.5 down to 3h).
     */
    fun applyHlrUpdate(updates: List<WordProgressUpdate>): List<VocabWord> {
        if (updates.isEmpty()) return loadVocabWords()
        val now = System.currentTimeMillis()
        val list = loadVocabWords().toMutableList()

        for (u in updates) {
            val cleanDe = u.german.trim()
            if (cleanDe.isEmpty()) continue
            val correct = u.correctAttempts.coerceIn(0, 3)
            val missed = u.missedAttempts.coerceIn(0, 3)
            val idx = list.indexOfFirst { it.german.equals(cleanDe, ignoreCase = true) }

            if (idx >= 0) {
                val old = list[idx]
                var h = old.halfLifeHours
                var c = old.correctCount
                var m = old.incorrectCount

                if (u.alreadyKnew && missed == 0) {
                    h = maxOf(h, 96.0)
                    c = maxOf(c + 1, 2)
                } else {
                    repeat(correct) {
                        c++
                        h = (h * 2.0).coerceAtMost(720.0)
                    }
                    repeat(missed) {
                        m++
                        h = (h * 0.5).coerceAtLeast(3.0)
                    }
                }

                list[idx] = old.copy(
                    english = u.english.ifBlank { old.english },
                    halfLifeHours = h,
                    correctCount = c,
                    incorrectCount = m,
                    lastReviewedMs = now,
                    isUserAdded = if (missed > 0) false else old.isUserAdded
                )
            } else {
                val initialHalfLife = when {
                    u.alreadyKnew && missed == 0 -> 96.0
                    missed > 0 -> 3.0
                    correct > 0 -> (6.0 * 2.0.pow(correct.coerceAtMost(2))).coerceAtMost(24.0)
                    else -> 6.0
                }
                list.add(
                    0,
                    VocabWord(
                        german = cleanDe,
                        english = u.english.trim(),
                        halfLifeHours = initialHalfLife,
                        correctCount = if (u.alreadyKnew && missed == 0) 2 else correct,
                        incorrectCount = missed,
                        lastReviewedMs = now,
                        isUserAdded = false
                    )
                )
            }
        }

        val sorted = sortWords(list, now)
        saveVocabWords(sorted)
        return sorted
    }

    private fun sortWords(list: List<VocabWord>, nowMs: Long): List<VocabWord> =
        list.sortedWith(
            compareBy<VocabWord> {
                when {
                    it.isDue(nowMs) -> 0
                    it.isLearning -> 1
                    else -> 2
                }
            }.thenBy { it.recallProbability(nowMs) }
        )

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
        checkpoint.recentExchanges.takeLast(6).forEach { line ->
            exArr.put(
                JSONObject().apply {
                    put("isUser", line.isUser)
                    put("text", line.text)
                }
            )
        }
        val fallbackSummary = checkpoint.lastSummary.ifBlank {
            checkpoint.recentExchanges.lastOrNull()?.let { last ->
                val speaker = if (last.isUser) "Learner" else "Tutor"
                "Continue right after $speaker said: \"${last.text.take(110)}\""
            }.orEmpty()
        }
        val obj = JSONObject().apply {
            put("unitId", checkpoint.unitId)
            put("lastSummary", fallbackSummary)
            put("activeWords", JSONArray(checkpoint.activeWords.take(5)))
            put("recentExchanges", exArr)
            put("updatedAtMs", checkpoint.updatedAtMs)
        }
        prefs.edit().putString("session_checkpoint", obj.toString()).commit()
    }

    fun clearCheckpoint() {
        prefs.edit().remove("session_checkpoint").commit()
    }

    fun resetProgress() {
        val editor = prefs.edit()
            .remove("unit_runs")
            .remove("vocab_words")
            .remove("total_speaking_sec")
            .remove("session_checkpoint")
        for (u in BackgroundCurriculum.units) {
            editor.remove("unit_turns_${u.id}")
        }
        editor.commit()
    }
}
