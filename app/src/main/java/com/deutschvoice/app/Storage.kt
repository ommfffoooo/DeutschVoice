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

    fun getMicMode(): MicMode {
        val raw = prefs.getString("mic_mode", MicMode.TAP_TO_TALK.name)
        return MicMode.entries.firstOrNull { it.name == raw } ?: MicMode.TAP_TO_TALK
    }

    fun saveMicMode(mode: MicMode) {
        prefs.edit().putString("mic_mode", mode.name).apply()
    }

    fun getGlobalQuestionCount(): Int = prefs.getInt("global_question_count", 0)

    fun addQuestionCount(delta: Int): Int {
        val next = getGlobalQuestionCount() + delta.coerceAtLeast(0)
        prefs.edit().putInt("global_question_count", next).apply()
        return next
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
                                secondUseAtQuestion = o.optInt("secondUseAtQuestion", 0).coerceAtLeast(0),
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
        list.take(500).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("german", p.german)
                    put("english", p.english)
                    put("independentUses", p.independentUses)
                    put("secondUseAtQuestion", p.secondUseAtQuestion)
                    put("box", p.box)
                    put("nextDueMs", p.nextDueMs)
                }
            )
        }
        prefs.edit().putString("srs_phrases", arr.toString()).apply()
    }

    fun markPhraseMastered(german: String): List<SrsPhrase> {
        val now = System.currentTimeMillis()
        val qCount = getGlobalQuestionCount()
        val updated = loadSrsPhrases().map { p ->
            if (p.german.equals(german, ignoreCase = true)) {
                p.copy(independentUses = 3, box = maxOf(p.box, 3), nextDueMs = now + 7L * dayMs)
            } else {
                p
            }
        }
        val sorted = sortPhrases(updated, qCount)
        saveSrsPhrases(sorted)
        return sorted
    }

    fun removePhrase(german: String): List<SrsPhrase> {
        val updated = loadSrsPhrases().filterNot { it.german.equals(german, ignoreCase = true) }
        saveSrsPhrases(updated)
        return updated
    }

    fun applyWordMasteryUpdate(
        wordUpdates: List<WordMasteryUpdate>,
        passedDue: List<String>,
        missedDue: List<String>,
        currentQuestionCount: Int
    ): List<SrsPhrase> {
        val now = System.currentTimeMillis()
        val list = loadSrsPhrases().toMutableList()

        // 1. Update standard SRS intervals for due mastered words
        for (i in list.indices) {
            val p = list[i]
            val wasMissed = missedDue.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            val wasPassed = passedDue.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            list[i] = when {
                wasMissed -> p.copy(independentUses = 1, secondUseAtQuestion = 0, box = 1, nextDueMs = now)
                wasPassed -> {
                    val nextBox = (p.box + 1).coerceAtMost(5)
                    val days = when (nextBox) {
                        1 -> 1L
                        2 -> 3L
                        3 -> 7L
                        4 -> 14L
                        else -> 30L
                    }
                    p.copy(independentUses = maxOf(p.independentUses, 3), box = nextBox, nextDueMs = now + days * dayMs)
                }
                else -> p
            }
        }

        // 2. Dynamic vocabulary tracking (fast-track proven known + 2-max & 15q 3rd test)
        for (u in wordUpdates) {
            val cleanDe = u.german.trim()
            if (cleanDe.isEmpty()) continue
            val added = u.independentUsesAdded.coerceIn(0, 2)
            val idx = list.indexOfFirst { it.german.equals(cleanDe, ignoreCase = true) }

            if (idx >= 0) {
                val existing = list[idx]
                when {
                    u.alreadyKnown && !u.neededHelp -> {
                        list[idx] = existing.copy(
                            english = u.english.ifBlank { existing.english },
                            independentUses = maxOf(existing.independentUses, 3),
                            box = maxOf(existing.box, 2),
                            nextDueMs = maxOf(existing.nextDueMs, now + 7L * dayMs)
                        )
                    }
                    existing.isShortTermActive -> {
                        val nextUses = (existing.independentUses + added).coerceAtMost(2)
                        val stamp = if (nextUses == 2) currentQuestionCount else existing.secondUseAtQuestion
                        list[idx] = existing.copy(
                            english = u.english.ifBlank { existing.english },
                            independentUses = nextUses,
                            secondUseAtQuestion = stamp
                        )
                    }
                    existing.isReadyForThirdTest(currentQuestionCount) -> {
                        if (added > 0 && !u.neededHelp) {
                            list[idx] = existing.copy(
                                english = u.english.ifBlank { existing.english },
                                independentUses = 3,
                                box = 2,
                                nextDueMs = now + 7L * dayMs
                            )
                        } else if (u.neededHelp && added == 0) {
                            list[idx] = existing.copy(
                                english = u.english.ifBlank { existing.english },
                                independentUses = 1,
                                secondUseAtQuestion = 0
                            )
                        }
                    }
                    else -> Unit
                }
            } else {
                if (u.alreadyKnown && !u.neededHelp) {
                    list.add(
                        SrsPhrase(
                            german = cleanDe,
                            english = u.english.trim(),
                            independentUses = 3,
                            secondUseAtQuestion = currentQuestionCount,
                            box = 2,
                            nextDueMs = now + 7L * dayMs
                        )
                    )
                } else {
                    val initialUses = added.coerceAtMost(2)
                    list.add(
                        0,
                        SrsPhrase(
                            german = cleanDe,
                            english = u.english.trim(),
                            independentUses = initialUses,
                            secondUseAtQuestion = if (initialUses == 2) currentQuestionCount else 0,
                            box = 1,
                            nextDueMs = now
                        )
                    )
                }
            }
        }

        val sorted = sortPhrases(list, currentQuestionCount)
        saveSrsPhrases(sorted)
        return sorted
    }

    private fun sortPhrases(list: List<SrsPhrase>, currentQuestionCount: Int): List<SrsPhrase> =
        list.sortedWith(
            compareBy<SrsPhrase> {
                when {
                    it.isReadyForThirdTest(currentQuestionCount) -> 0
                    it.isShortTermActive -> 1
                    it.isWaitingForThirdTest(currentQuestionCount) -> 2
                    else -> 3
                }
            }.thenBy { it.independentUses }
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
        checkpoint.recentExchanges.takeLast(4).forEach { line ->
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
            put("activeWords", JSONArray(checkpoint.activeWords.take(4)))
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
            .remove("global_question_count")
            .remove("total_speaking_sec")
            .remove("session_checkpoint")
            .remove("duolingo_position")
            .apply()
    }
}
