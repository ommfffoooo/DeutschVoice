package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

data class MasteryUpdateOutcome(
    val updatedWords: List<VocabWord>,
    val updatedProgressMap: Map<String, UnitProgress>,
    val lessonJustUnlocked: Boolean,
    val unitJustMastered: Boolean,
    val statusBanner: String
)

class AppStorage(context: Context) {
    // Clean v3 namespace for the 60-unit / 7-lesson curriculum; preserves saved API key & mic mode
    private val prefs = context.getSharedPreferences("deutsch_voice_v3_prefs", Context.MODE_PRIVATE)
    private val legacyV2 = context.getSharedPreferences("deutsch_voice_v2_prefs", Context.MODE_PRIVATE)
    private val legacyV1 = context.getSharedPreferences("deutsch_live_b1_prefs", Context.MODE_PRIVATE)

    fun getApiKey(): String =
        prefs.getString("api_key", null)?.takeIf { it.isNotBlank() }
            ?: legacyV2.getString("api_key", null)?.takeIf { it.isNotBlank() }
            ?: legacyV1.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).commit()
    }

    fun getMicMode(): MicMode {
        val raw = prefs.getString("mic_mode", null)
            ?: legacyV2.getString("mic_mode", null)
            ?: legacyV1.getString("mic_mode", MicMode.TAP_TO_TALK.name)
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

    fun loadUnitProgressMap(): Map<String, UnitProgress> {
        val raw = prefs.getString("unit_progress_map", null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val unitId = keys.next()
                    val item = obj.optJSONObject(unitId) ?: continue
                    val resArr = item.optJSONArray("recentTurnResults") ?: JSONArray()
                    val recent = buildList {
                        for (i in 0 until resArr.length()) add(resArr.optBoolean(i, false))
                    }
                    put(
                        unitId,
                        UnitProgress(
                            unitId = unitId,
                            completedLessons = item.optInt("completedLessons", 0).coerceIn(0, LessonType.entries.size),
                            currentLessonTurns = item.optInt("currentLessonTurns", 0).coerceAtLeast(0),
                            recentTurnResults = recent,
                            needsRetryReason = item.optString("needsRetryReason", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveUnitProgressMap(map: Map<String, UnitProgress>) {
        val root = JSONObject()
        map.forEach { (unitId, p) ->
            val resArr = JSONArray()
            p.recentTurnResults.takeLast(16).forEach { resArr.put(it) }
            root.put(
                unitId,
                JSONObject().apply {
                    put("completedLessons", p.completedLessons)
                    put("currentLessonTurns", p.currentLessonTurns)
                    put("recentTurnResults", resArr)
                    put("needsRetryReason", p.needsRetryReason)
                }
            )
        }
        prefs.edit().putString("unit_progress_map", root.toString()).commit()
    }

    /**
     * Records each spoken turn synchronously to disk so force-closing mid-lesson
     * keeps exact turn count without prematurely bypassing the mastery gate.
     */
    fun recordSpokenTurn(unitId: String): Map<String, UnitProgress> {
        val map = loadUnitProgressMap().toMutableMap()
        val cur = map[unitId] ?: UnitProgress(unitId = unitId)
        if (!cur.isUnitMastered) {
            map[unitId] = cur.copy(currentLessonTurns = cur.currentLessonTurns + 1)
            saveUnitProgressMap(map)
        }
        return map
    }

    /**
     * Manual override inside Progress Sheet if the learner already knows a unit's skill.
     */
    fun skipUnitNow(unitId: String): Map<String, UnitProgress> {
        val map = loadUnitProgressMap().toMutableMap()
        map[unitId] = UnitProgress(
            unitId = unitId,
            completedLessons = LessonType.entries.size,
            currentLessonTurns = 0,
            recentTurnResults = emptyList(),
            needsRetryReason = ""
        )
        saveUnitProgressMap(map)
        clearCheckpoint()
        return map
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
                                unitId = o.optString("unitId", ""),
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
        list.take(1200).forEach { w ->
            arr.put(
                JSONObject().apply {
                    put("german", w.german)
                    put("english", w.english)
                    put("unitId", w.unitId)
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
                        unitId = "",
                        halfLifeHours = 168.0,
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
     * Applies HLR word updates AND checks mastery-gated lesson/unit unlocking.
     * Uses a sliding window of the last `lesson.targetTurns` evaluated turns so a learner
     * who struggles early can recover cleanly once they master the material.
     */
    fun applyMasteryAnalysis(
        unit: CurriculumUnit,
        lesson: LessonType,
        wordUpdates: List<WordProgressUpdate>,
        turnResults: List<Boolean>,
        weakPoints: List<String>,
        readyToPassMastery: Boolean
    ): MasteryUpdateOutcome {
        val now = System.currentTimeMillis()
        val words = loadVocabWords().toMutableList()

        // 1. Update HLR memory half-lives for every practiced word
        for (u in wordUpdates) {
            val cleanDe = u.german.trim()
            if (cleanDe.isEmpty()) continue
            val correct = u.correctAttempts.coerceIn(0, 3)
            val missed = u.missedAttempts.coerceIn(0, 3)
            val idx = words.indexOfFirst { it.german.equals(cleanDe, ignoreCase = true) }

            if (idx >= 0) {
                val old = words[idx]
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

                words[idx] = old.copy(
                    english = u.english.ifBlank { old.english },
                    unitId = old.unitId.ifBlank { unit.id },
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
                words.add(
                    0,
                    VocabWord(
                        german = cleanDe,
                        english = u.english.trim(),
                        unitId = unit.id,
                        halfLifeHours = initialHalfLife,
                        correctCount = if (u.alreadyKnew && missed == 0) 2 else correct,
                        incorrectCount = missed,
                        lastReviewedMs = now,
                        isUserAdded = false
                    )
                )
            }
        }

        val sortedWords = sortWords(words, now)
        saveVocabWords(sortedWords)

        // 2. Evaluate Mastery Gate for the active lesson
        val progressMap = loadUnitProgressMap().toMutableMap()
        val cur = progressMap[unit.id] ?: UnitProgress(unitId = unit.id)
        if (cur.isUnitMastered || cur.currentLesson != lesson) {
            return MasteryUpdateOutcome(
                updatedWords = sortedWords,
                updatedProgressMap = progressMap,
                lessonJustUnlocked = false,
                unitJustMastered = false,
                statusBanner = ""
            )
        }

        val windowSize = lesson.targetTurns
        val updatedResults = (cur.recentTurnResults + turnResults).takeLast(windowSize)
        val effectiveTurns = maxOf(cur.currentLessonTurns, updatedResults.size)
        val updatedProgress = cur.copy(
            currentLessonTurns = effectiveTurns,
            recentTurnResults = updatedResults
        )

        val accuracy = updatedProgress.rollingAccuracyPercent()
        val enoughTurns = effectiveTurns >= lesson.targetTurns && updatedResults.size >= (lesson.targetTurns / 2)
        val isFinalCheck = (lesson == LessonType.UNIT_MASTERY_CHECK)
        val accuracyMet = accuracy >= lesson.passAccuracy
        val masteryGatePassed = enoughTurns && accuracyMet && (!isFinalCheck || readyToPassMastery)

        return if (masteryGatePassed) {
            val nextCompleted = (cur.completedLessons + 1).coerceAtMost(LessonType.entries.size)
            val unitMastered = nextCompleted >= LessonType.entries.size
            progressMap[unit.id] = UnitProgress(
                unitId = unit.id,
                completedLessons = nextCompleted,
                currentLessonTurns = 0,
                recentTurnResults = emptyList(),
                needsRetryReason = ""
            )
            saveUnitProgressMap(progressMap)
            clearCheckpoint()

            val banner = if (unitMastered) {
                "Unit ${unit.number} Mastered! Next unit unlocked."
            } else {
                val nextLesson = LessonType.entries[nextCompleted]
                "Passed ${lesson.stepNumber}/7 (${accuracy}%) · Unlocked ${nextLesson.stepNumber}/7 ${nextLesson.shortTitle}"
            }
            MasteryUpdateOutcome(
                updatedWords = sortedWords,
                updatedProgressMap = progressMap,
                lessonJustUnlocked = true,
                unitJustMastered = unitMastered,
                statusBanner = banner
            )
        } else {
            val retryNote = if (effectiveTurns >= lesson.targetTurns) {
                val weakHint = weakPoints.take(2).joinToString(", ")
                if (weakHint.isNotBlank()) {
                    "Accuracy $accuracy% (need ${lesson.passAccuracy}%) — reinforcing: $weakHint"
                } else {
                    "Accuracy $accuracy% (need ${lesson.passAccuracy}%) — a few more clean answers to pass"
                }
            } else {
                ""
            }
            progressMap[unit.id] = updatedProgress.copy(needsRetryReason = retryNote)
            saveUnitProgressMap(progressMap)

            MasteryUpdateOutcome(
                updatedWords = sortedWords,
                updatedProgressMap = progressMap,
                lessonJustUnlocked = false,
                unitJustMastered = false,
                statusBanner = retryNote
            )
        }
    }

    private fun sortWords(list: List<VocabWord>, nowMs: Long): List<VocabWord> =
        list.sortedWith(
            compareBy<VocabWord> {
                when {
                    it.isDue(nowMs) -> 0
                    it.isWeak -> 1
                    it.isLearning -> 2
                    else -> 3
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
                lessonStep = obj.optInt("lessonStep", 1).coerceIn(1, LessonType.entries.size),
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
            put("lessonStep", checkpoint.lessonStep)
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
        prefs.edit()
            .remove("unit_progress_map")
            .remove("vocab_words")
            .remove("total_speaking_sec")
            .remove("session_checkpoint")
            .commit()
    }
}
