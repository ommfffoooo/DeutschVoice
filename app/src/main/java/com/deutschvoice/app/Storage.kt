package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_euro_b1_prefs", Context.MODE_PRIVATE)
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
        val obj = JSONObject()
        cur.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("unit_runs", obj.toString()).apply()
        return cur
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
                                phonetic = o.optString("phonetic", ""),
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
        list.take(250).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("german", p.german)
                    put("english", p.english)
                    put("phonetic", p.phonetic)
                    put("box", p.box)
                    put("nextDueMs", p.nextDueMs)
                }
            )
        }
        prefs.edit().putString("srs_phrases", arr.toString()).apply()
    }

    fun upsertSrsPhrases(newPhrases: List<SrsPhrase>): List<SrsPhrase> {
        if (newPhrases.isEmpty()) return loadSrsPhrases()
        val now = System.currentTimeMillis()
        val cur = loadSrsPhrases().toMutableList()
        for (item in newPhrases) {
            val cleanDe = item.german.trim()
            if (cleanDe.isEmpty()) continue
            val exists = cur.any { it.german.equals(cleanDe, ignoreCase = true) }
            if (!exists) {
                cur.add(
                    0,
                    SrsPhrase(
                        german = cleanDe,
                        english = item.english.trim(),
                        phonetic = item.phonetic.trim(),
                        box = 1,
                        nextDueMs = now + dayMs // due in 24h for Box 1 reinforcement
                    )
                )
            }
        }
        saveSrsPhrases(cur)
        return cur
    }

    fun updateSrsReviews(passed: List<String>, missed: List<String>): List<SrsPhrase> {
        if (passed.isEmpty() && missed.isEmpty()) return loadSrsPhrases()
        val now = System.currentTimeMillis()
        val updated = loadSrsPhrases().map { p ->
            val wasMissed = missed.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            val wasPassed = passed.any { it.equals(p.german, ignoreCase = true) || p.german.contains(it, ignoreCase = true) }
            when {
                wasMissed -> p.copy(box = 1, nextDueMs = now + dayMs)
                wasPassed -> {
                    val nextBox = (p.box + 1).coerceAtMost(5)
                    val intervalDays = when (nextBox) {
                        1 -> 1L
                        2 -> 3L
                        3 -> 7L
                        4 -> 14L
                        else -> 30L
                    }
                    p.copy(box = nextBox, nextDueMs = now + intervalDays * dayMs)
                }
                else -> p
            }
        }
        saveSrsPhrases(updated)
        return updated
    }

    fun removeSrsPhrase(german: String): List<SrsPhrase> {
        val updated = loadSrsPhrases().filterNot { it.german.equals(german, ignoreCase = true) }
        saveSrsPhrases(updated)
        return updated
    }

    fun loadCustomUnits(): List<CurriculumUnit> {
        val raw = prefs.getString("custom_units", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val stage = CefrStage.entries.firstOrNull { it.code == o.optString("stage") } ?: CefrStage.A1
                    val method = TrainingMethod.entries.firstOrNull { it.name == o.optString("method") }
                        ?: TrainingMethod.BUILDING_BLOCKS
                    add(
                        CurriculumUnit(
                            id = o.optString("id", "cu_$i"),
                            number = o.optInt("number", 33 + i),
                            stage = stage,
                            title = o.optString("title", "Custom Unit"),
                            goal = o.optString("goal", ""),
                            grammarFocus = o.optString("grammarFocus", ""),
                            tutorName = o.optString("tutorName", "Lukas"),
                            recommendedMethod = method,
                            isCustom = true
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addCustomUnit(unit: CurriculumUnit): List<CurriculumUnit> {
        val updated = loadCustomUnits() + unit
        val arr = JSONArray()
        updated.forEach { u ->
            arr.put(
                JSONObject().apply {
                    put("id", u.id)
                    put("number", u.number)
                    put("stage", u.stage.code)
                    put("title", u.title)
                    put("goal", u.goal)
                    put("grammarFocus", u.grammarFocus)
                    put("tutorName", u.tutorName)
                    put("method", u.recommendedMethod.name)
                }
            )
        }
        prefs.edit().putString("custom_units", arr.toString()).apply()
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
                            unitId = obj.optString("unitId", ""),
                            title = obj.optString("title", "German Call"),
                            stageCode = obj.optString("stageCode", "A0"),
                            methodLabel = obj.optString("methodLabel", "Voice Call"),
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
        val updated = (listOf(record) + loadCallHistory()).take(20)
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
                    put("unitId", rec.unitId)
                    put("title", rec.title)
                    put("stageCode", rec.stageCode)
                    put("methodLabel", rec.methodLabel)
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
