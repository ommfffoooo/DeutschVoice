package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_voice_prefs", Context.MODE_PRIVATE)

    fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun loadProgress(): AppProgress {
        val raw = prefs.getString("progress", null) ?: return AppProgress()
        return try {
            val obj = JSONObject(raw)
            val weakArr = obj.optJSONArray("weakWords") ?: JSONArray()
            val weak = buildList {
                for (i in 0 until weakArr.length()) {
                    val w = weakArr.optString(i).trim()
                    if (w.isNotEmpty()) add(w)
                }
            }
            AppProgress(
                xp = obj.optInt("xp", 0),
                streak = obj.optInt("streak", 0),
                lastDate = obj.optString("lastDate", ""),
                weakWords = weak,
                roadmapIndex = obj.optInt("roadmapIndex", 0)
            )
        } catch (_: Exception) {
            AppProgress()
        }
    }

    fun saveProgress(progress: AppProgress) {
        val obj = JSONObject().apply {
            put("xp", progress.xp)
            put("streak", progress.streak)
            put("lastDate", progress.lastDate)
            put("weakWords", JSONArray(progress.weakWords))
            put("roadmapIndex", progress.roadmapIndex)
        }
        prefs.edit().putString("progress", obj.toString()).apply()
    }

    fun recordActivity(xpGain: Int, newWeakWords: List<String>): AppProgress {
        val cur = loadProgress()
        val today = LocalDate.now().toString()
        val yesterday = LocalDate.now().minusDays(1).toString()
        val nextStreak = when (cur.lastDate) {
            today -> cur.streak
            yesterday -> cur.streak + 1
            else -> 1
        }
        val mergedWeak = cur.weakWords.toMutableList()
        for (w in newWeakWords) {
            val clean = w.trim()
            if (clean.isNotEmpty() && !mergedWeak.contains(clean)) mergedWeak.add(clean)
        }
        val updated = cur.copy(
            xp = cur.xp + xpGain,
            streak = nextStreak,
            lastDate = today,
            weakWords = mergedWeak
        )
        saveProgress(updated)
        return updated
    }

    fun removeWeakWord(word: String): AppProgress {
        val cur = loadProgress()
        val updated = cur.copy(weakWords = cur.weakWords.filterNot { it == word })
        saveProgress(updated)
        return updated
    }

    fun incrementRoadmap(): AppProgress {
        val cur = loadProgress()
        val updated = cur.copy(roadmapIndex = cur.roadmapIndex + 1)
        saveProgress(updated)
        return updated
    }

    fun loadCustomLessons(): List<Lesson> {
        val raw = prefs.getString("custom_lessons", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(lessonFromJson(arr.getJSONObject(i), "ai_$i"))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomLessons(lessons: List<Lesson>) {
        val arr = JSONArray()
        lessons.forEach { arr.put(lessonToJson(it)) }
        prefs.edit().putString("custom_lessons", arr.toString()).apply()
    }

    companion object {
        fun lessonFromJson(obj: JSONObject, fallbackId: String): Lesson {
            val vocabArr = obj.optJSONArray("vocab") ?: JSONArray()
            val vocab = buildList {
                for (i in 0 until vocabArr.length()) {
                    val v = vocabArr.getJSONObject(i)
                    add(
                        VocabItem(
                            article = v.optString("article", ""),
                            word = v.optString("word", ""),
                            en = v.optString("en", "")
                        )
                    )
                }
            }
            val drillsArr = obj.optJSONArray("drills") ?: JSONArray()
            val drills = buildList {
                for (i in 0 until drillsArr.length()) {
                    val d = drillsArr.getJSONObject(i)
                    add(
                        DrillItem(
                            ask = d.optString("ask", ""),
                            german = d.optString("german", ""),
                            phonetic = d.optString("phonetic", ""),
                            breakdown = d.optString("breakdown", "")
                        )
                    )
                }
            }
            return Lesson(
                id = obj.optString("id", "").ifBlank { fallbackId },
                title = obj.optString("title", "AI Lesson"),
                level = obj.optString("level", "A1"),
                airlearnRule = obj.optString("airlearn_rule", ""),
                vocab = vocab,
                drills = drills,
                roleplay = obj.optString("roleplay", "")
            )
        }

        fun lessonToJson(lesson: Lesson): JSONObject {
            val vocabArr = JSONArray()
            lesson.vocab.forEach {
                vocabArr.put(
                    JSONObject().apply {
                        put("article", it.article)
                        put("word", it.word)
                        put("en", it.en)
                    }
                )
            }
            val drillsArr = JSONArray()
            lesson.drills.forEach {
                drillsArr.put(
                    JSONObject().apply {
                        put("ask", it.ask)
                        put("german", it.german)
                        put("phonetic", it.phonetic)
                        put("breakdown", it.breakdown)
                    }
                )
            }
            return JSONObject().apply {
                put("id", lesson.id)
                put("title", lesson.title)
                put("level", lesson.level)
                put("airlearn_rule", lesson.airlearnRule)
                put("vocab", vocabArr)
                put("drills", drillsArr)
                put("roleplay", lesson.roleplay)
            }
        }
    }
}
