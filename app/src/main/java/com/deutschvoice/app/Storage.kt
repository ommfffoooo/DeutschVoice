package com.deutschvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("deutsch_live_b1_prefs", Context.MODE_PRIVATE)
    private val dayMs = 24L * 60L * 60L * 1000L

    companion object {
        val BASELINE_KNOWN_WORDS: List<Pair<String, String>> = listOf(
            "hallo" to "hello",
            "Moin" to "hello",
            "Servus" to "hello",
            "Tag" to "day, hi",
            "Guten Morgen" to "good morning",
            "Guten Tag" to "good day, good afternoon",
            "Guten Abend" to "good evening",
            "Gute Nacht" to "good night",
            "tschüss" to "bye",
            "bis bald" to "see you soon",
            "bitte" to "please",
            "danke" to "thank you",
            "dankeschön" to "thank you very much",
            "ja" to "yes",
            "nein" to "no",
            "freut mich" to "nice to meet you",
            "wie geht's" to "how are you",
            "es geht" to "I'm okay, it's going alright",
            "so lala" to "so-so, okay",
            "gern" to "gladly",
            "ich" to "I",
            "du" to "you",
            "er" to "he",
            "sie" to "she, they",
            "es" to "it",
            "mein" to "my",
            "meine" to "my (feminine)",
            "dein" to "your",
            "und" to "and",
            "und du" to "and you",
            "oder" to "or",
            "mit" to "with",
            "in" to "in",
            "auch" to "also",
            "nicht" to "not",
            "nie" to "never",
            "oft" to "often",
            "hier" to "here",
            "da drüben" to "over there",
            "links" to "on the left",
            "rechts" to "on the right",
            "ein wenig" to "a little, a bit",
            "der" to "the",
            "die" to "the",
            "das" to "the, that, this",
            "ein" to "a",
            "eine" to "a",
            "eins" to "one",
            "zwei" to "two",
            "was" to "what",
            "wie" to "how",
            "wo ist" to "where is",
            "das ist" to "that is, it is",
            "ist" to "is",
            "bist" to "are",
            "ich bin" to "I am",
            "du bist" to "you are",
            "bist du" to "are you",
            "er ist" to "he is",
            "sie ist" to "she is",
            "ich habe" to "I have",
            "du hast" to "you have",
            "hast du" to "do you have",
            "ich komme" to "I come",
            "ich komme aus" to "I come from",
            "ich wohne" to "I live",
            "wohne" to "live",
            "ich arbeite als" to "I work as",
            "ich spreche" to "I speak",
            "ich esse" to "I eat",
            "du isst" to "you eat",
            "ich trinke" to "I drink",
            "ich nehme" to "I take, I'll take",
            "du nimmst" to "you take",
            "ich trage" to "I wear, I am wearing",
            "du trägst" to "you wear",
            "machen" to "to make, do",
            "spielen" to "to play",
            "wandern" to "to hike, travel",
            "joggen" to "to jog",
            "schwimmen" to "to swim",
            "gut" to "good, well",
            "schön" to "beautiful, nice",
            "nett" to "nice, kind",
            "lustig" to "funny, cheerful",
            "groß" to "big, large",
            "klein" to "small, little",
            "alt" to "old",
            "frisch" to "fresh",
            "lecker" to "delicious, tasty",
            "billig" to "cheap",
            "hungrig" to "hungry",
            "satt" to "full (not hungry)",
            "sportlich" to "athletic",
            "blau" to "blue",
            "dunkel" to "dark",
            "hell" to "bright",
            "perfekt" to "perfect",
            "streng" to "strict",
            "Familie" to "family",
            "Mutter" to "mother",
            "Mama" to "mom",
            "Mutti" to "mom",
            "Vater" to "father",
            "Papa" to "dad",
            "Vati" to "daddy",
            "Bruder" to "brother",
            "Brüder" to "brothers",
            "Schwester" to "sister",
            "Schwestern" to "sisters",
            "Schwesterntag" to "Sister's Day",
            "Tochter" to "daughter",
            "Sohn" to "son",
            "Kind" to "child",
            "Einzelkind" to "single child",
            "Baby" to "baby",
            "Oma" to "granny",
            "Opa" to "grandpa",
            "Oma-Opa-Tage" to "national grandma day",
            "Mann" to "man, husband",
            "Frau" to "woman, Mrs., Ms.",
            "Herr" to "Mr., Sir",
            "Lehrer" to "teacher",
            "Lehrerin" to "female teacher",
            "Bäcker" to "baker",
            "Bäckerin" to "female baker",
            "Verkäufer" to "salesman, seller",
            "Verkäuferin" to "saleswoman",
            "Arzt" to "male doctor",
            "Ärztin" to "female doctor",
            "Ingenieur" to "male engineer",
            "Ingenieurin" to "female engineer",
            "Autor" to "author",
            "Autorin" to "female author",
            "Musiker" to "musician",
            "Kaffee" to "coffee",
            "Tee" to "tea",
            "Wasser" to "water",
            "Milch" to "milk",
            "Zucker" to "sugar",
            "Saft" to "juice",
            "Bier" to "beer",
            "dunkles Bier" to "dark beer",
            "Brot" to "bread",
            "Brötchen" to "bread rolls",
            "Butter" to "butter",
            "Käse" to "cheese",
            "Wurst" to "sausage",
            "Currywurst" to "curried sausage",
            "Schnitzel" to "schnitzel",
            "Pizza" to "pizza",
            "Hamburger" to "hamburger",
            "Pommes" to "fries",
            "Bratkartoffeln" to "fried potatoes",
            "Salat" to "salad",
            "Kartoffelsalat" to "potato salad",
            "Suppe" to "soup",
            "Reis" to "rice",
            "Milchreis" to "rice pudding",
            "Banane" to "banana",
            "Kekse" to "cookies",
            "Schokolade" to "chocolate",
            "Kaffee und Kuchen" to "coffee and cake",
            "Kaffeeklatsch" to "gossip gathering over coffee",
            "Frühstück" to "breakfast",
            "zum Frühstück" to "for breakfast",
            "zum Mittagessen" to "for lunch",
            "zum Abendessen" to "for dinner",
            "Tag des Brotes" to "Day of Bread",
            "Haus" to "house",
            "Zimmer" to "room",
            "Wohnzimmer" to "living room",
            "Schlafzimmer" to "bedroom",
            "Esszimmer" to "dining room",
            "Badezimmer" to "bathroom",
            "Arbeitszimmer" to "study room",
            "Küche" to "kitchen",
            "Garten" to "garden",
            "Tisch" to "table",
            "Stuhl" to "chair",
            "Sofa" to "sofa",
            "Bett" to "bed",
            "Schrank" to "cupboard",
            "Jacke" to "jacket",
            "Lederjacke" to "leather jacket",
            "Winterjacke" to "winter jacket",
            "Hemd" to "shirt",
            "Hemden" to "shirts",
            "Kleid" to "dress",
            "Kleider" to "dresses",
            "Hund" to "dog",
            "Hunde" to "dogs",
            "Katze" to "cat",
            "Katzen" to "cats",
            "Katzenkuscheln" to "cat cuddles",
            "Haustier" to "pet",
            "Sport" to "sports, exercise",
            "Yoga" to "yoga",
            "Tennis" to "tennis",
            "Fußball" to "soccer, football",
            "Stadt" to "city",
            "Park" to "park",
            "Bahnhof" to "train station",
            "U-Bahn" to "subway",
            "Hotel" to "hotel",
            "Café" to "café, coffee shop",
            "das Restaurant" to "the restaurant",
            "Bäckerei" to "bakery",
            "Bibliothek" to "library",
            "Kindergarten" to "preschool",
            "Kleidergeschäft" to "clothing store",
            "Schokoladenmuseum" to "chocolate museum",
            "Oktoberfest" to "beer festival",
            "Morgen" to "morning",
            "Tage" to "days",
            "Sprache" to "speech, language",
            "Deutsch" to "German",
            "Deutsche" to "German female",
            "Deutscher" to "German male",
            "Englisch" to "English language",
            "Italienisch" to "Italian language",
            "Spanisch" to "Spanish language",
            "Deutschland" to "Germany",
            "Österreich" to "Austria",
            "Schweiz" to "Switzerland",
            "Amerika" to "America",
            "Amerikaner" to "American male",
            "Amerikanerin" to "American female",
            "Berlin" to "Berlin",
            "München" to "Munich",
            "London" to "London",
            "Paris" to "Paris",
            "Toronto" to "Toronto",
            "Tokio" to "Tokyo"
        )
    }

    init {
        ensureBaselineSeeded()
    }

    fun ensureBaselineSeeded() {
        val now = System.currentTimeMillis()
        val existing = loadSrsPhrases().toMutableList()
        val existingKeys = existing.map { it.german.lowercase() }.toHashSet()
        var changed = false

        for ((de, en) in BASELINE_KNOWN_WORDS) {
            if (!existingKeys.contains(de.lowercase())) {
                existing.add(
                    SrsPhrase(
                        german = de,
                        english = en,
                        independentUses = 3,
                        secondUseAtQuestion = 0,
                        box = 3,
                        nextDueMs = now + 30L * dayMs
                    )
                )
                existingKeys.add(de.lowercase())
                changed = true
            }
        }
        if (changed) {
            saveSrsPhrases(sortPhrases(existing, getGlobalQuestionCount()))
        }
    }

    fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).commit()
    }

    fun getMicMode(): MicMode {
        val raw = prefs.getString("mic_mode", MicMode.TAP_TO_TALK.name)
        return MicMode.entries.firstOrNull { it.name == raw } ?: MicMode.TAP_TO_TALK
    }

    fun saveMicMode(mode: MicMode) {
        prefs.edit().putString("mic_mode", mode.name).commit()
    }

    fun getGlobalQuestionCount(): Int = prefs.getInt("global_question_count", 0)

    fun addQuestionCount(delta: Int): Int {
        val next = getGlobalQuestionCount() + delta.coerceAtLeast(0)
        prefs.edit().putInt("global_question_count", next).commit()
        return next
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
     * Records spoken turns per unit immediately to disk so force-closing mid-call
     * still advances unit progress after 6 total turns on that unit.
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
        list.take(800).forEach { p ->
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
        prefs.edit().putString("srs_phrases", arr.toString()).commit()
    }

    /**
     * Synchronous local credit on every spoken turn so force-closing mid-call
     * never loses active pool progress even if the async network analyzer is killed.
     */
    fun recordLocalTurnWords(userText: String, currentQuestionCount: Int): List<SrsPhrase> {
        val cleanUser = userText.trim()
        if (cleanUser.length < 2) return loadSrsPhrases()
        val lowerUser = cleanUser.lowercase()
        val list = loadSrsPhrases().toMutableList()
        var changed = false

        for (i in list.indices) {
            val p = list[i]
            if (p.isShortTermActive && lowerUser.contains(p.german.lowercase())) {
                val nextUses = (p.independentUses + 1).coerceAtMost(2)
                val stamp = if (nextUses == 2) currentQuestionCount else p.secondUseAtQuestion
                list[i] = p.copy(independentUses = nextUses, secondUseAtQuestion = stamp)
                changed = true
            }
        }
        if (changed) {
            val sorted = sortPhrases(list, currentQuestionCount)
            saveSrsPhrases(sorted)
            return sorted
        }
        return list
    }

    fun importKnownWords(rawText: String): List<SrsPhrase> {
        val now = System.currentTimeMillis()
        val qCount = getGlobalQuestionCount()
        val list = loadSrsPhrases().toMutableList()
        val lines = rawText.lines()
            .map { it.trim().removePrefix("-").trim() }
            .filter { it.isNotEmpty() }

        for (line in lines) {
            val parts = when {
                line.contains("—") -> line.split("—", limit = 2)
                line.contains(" - ") -> line.split(" - ", limit = 2)
                line.contains("=") -> line.split("=", limit = 2)
                line.contains("\t") -> line.split("\t", limit = 2)
                else -> listOf(line, "")
            }
            val de = parts[0].trim()
            val en = parts.getOrElse(1) { "" }.trim()
            if (de.isEmpty()) continue

            val idx = list.indexOfFirst { it.german.equals(de, ignoreCase = true) }
            if (idx >= 0) {
                val old = list[idx]
                list[idx] = old.copy(
                    english = en.ifBlank { old.english },
                    independentUses = maxOf(old.independentUses, 3),
                    box = maxOf(old.box, 3),
                    nextDueMs = maxOf(old.nextDueMs, now + 14L * dayMs)
                )
            } else {
                list.add(
                    SrsPhrase(
                        german = de,
                        english = en,
                        independentUses = 3,
                        secondUseAtQuestion = qCount,
                        box = 3,
                        nextDueMs = now + 14L * dayMs
                    )
                )
            }
        }
        val sorted = sortPhrases(list, qCount)
        saveSrsPhrases(sorted)
        return sorted
    }

    fun exportKnownWordsText(): String =
        loadSrsPhrases().joinToString("\n") { p ->
            if (p.english.isNotBlank()) "${p.german} — ${p.english}" else p.german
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
                val speaker = if (last.isUser) "Learner" else "Facilitator"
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
            .remove("srs_phrases")
            .remove("global_question_count")
            .remove("total_speaking_sec")
            .remove("session_checkpoint")
            .remove("duolingo_position")
        for (u in BackgroundCurriculum.units) {
            editor.remove("unit_turns_${u.id}")
        }
        editor.commit()
        ensureBaselineSeeded()
    }
}
