package com.deutschvoice.app

enum class CefrStage(
    val code: String,
    val title: String,
    val balanceNote: String
) {
    A0("A0", "Absolute Zero", "85% clear B1 English · 15% slow German"),
    A1("A1", "Survival Basics", "60% B1 English · 40% German"),
    A2("A2", "Everyday Calls", "25% English · 75% German"),
    B1("B1", "B1 Fluency", "5% English · 95% natural German")
}

enum class TrainingMethod(val label: String, val coachStyle: String) {
    BUILDING_BLOCKS(
        "Building Blocks",
        "Michel Thomas / Pimsleur style: teach 1 tiny 2-to-4-word chunk in plain B1 English, have the user say it aloud, then immediately combine it with earlier words into a short sentence."
    ),
    SHADOWING(
        "Shadowing & Accent",
        "Pronunciation & rhythm coach: model one crisp German phrase slowly, give a 1-sentence mouth/sound tip (ch, r, sch, ä/ö/ü), and have the user mimic your exact rhythm."
    ),
    MINI_STORY(
        "Mini-Story",
        "TPRS comprehensible input: tell a simple 2-sentence story at the user's exact level using the target grammar, then ask quick easy questions (Who/Where/Why) so they absorb patterns naturally."
    ),
    PATTERN_DRILL(
        "Pattern Reflex",
        "European audio-lingual reflex drill: rapid-fire spoken flips (present to past, positive to negative, inserting kann/weil, or changing der to den) until word order is automatic."
    ),
    REAL_ROLEPLAY(
        "Real Roleplay",
        "Authentic Goethe/telc phone simulation in character. Keep turns short (1-2 sentences) with a natural follow-up question, adding quick English help only if the learner freezes."
    ),
    SRS_RECALL(
        "SRS Recall",
        "Spaced-repetition spoken recall: test the due German phrases naturally by giving an English cue or mini situation and having the user recall the German aloud."
    )
}

enum class VoiceOrbState {
    IDLE,
    CONNECTING,
    LISTENING,
    SPEAKING,
    MUTED
}

data class CurriculumUnit(
    val id: String,
    val number: Int,
    val stage: CefrStage,
    val title: String,
    val grammarFocus: String,
    val firstMethod: TrainingMethod
)

data class SrsPhrase(
    val german: String,
    val english: String,
    val box: Int = 1,
    val nextDueMs: Long = 0L
) {
    fun isDue(nowMs: Long = System.currentTimeMillis()): Boolean = nextDueMs <= nowMs
}

data class BackgroundPlan(
    val unit: CurriculumUnit,
    val method: TrainingMethod,
    val masteryStep: Int,
    val duePhrases: List<SrsPhrase>,
    val knownPhrases: List<SrsPhrase>,
    val isSrsSession: Boolean
)

data class TranscriptLine(
    val isUser: Boolean,
    val text: String
)

object BackgroundCurriculum {
    val units = listOf(
        // A0: Absolute Zero (6 Units)
        CurriculumUnit("a0_1", 1, CefrStage.A0, "German Sounds & First Hello", "Pronouncing ch, sch, ei/ie, ä/ö/ü + Hallo, ich bin", TrainingMethod.SHADOWING),
        CurriculumUnit("a0_2", 2, CefrStage.A0, "Name, Origin & Living", "ich heiße, ich komme aus, ich wohne in, Und du?", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_3", 3, CefrStage.A0, "'I Would Like' & 'I Have'", "ich möchte, ich habe, bitte, danke, Kaffee, Wasser", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_4", 4, CefrStage.A0, "Survival Help & Negation", "Ich verstehe nicht, langsam bitte, nicht vs kein", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_5", 5, CefrStage.A0, "W-Questions", "wer, was, wo, wie, woher, warum", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a0_6", 6, CefrStage.A0, "Numbers, Time & Days", "1-100, um 8 Uhr, am Montag, Wie viel?", TrainingMethod.PATTERN_DRILL),

        // A1: Survival Basics (8 Units)
        CurriculumUnit("a1_7", 7, CefrStage.A1, "Café & Food Ordering", "der/die/das, ein -> einen Kaffee, Zahlen bitte", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_8", 8, CefrStage.A1, "Shopping & Prices", "Wie viel kostet das?, zu teuer, mit Karte zahlen", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_9", 9, CefrStage.A1, "Can, Must & Want", "Modal verbs (kann, muss, will, darf) + verb at end", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a1_10", 10, CefrStage.A1, "Daily Routine & Verb-2nd", "Heute arbeite ich, Morgen lerne ich Deutsch", TrainingMethod.MINI_STORY),
        CurriculumUnit("a1_11", 11, CefrStage.A1, "Separable Verbs", "aufstehen, einkaufen, anrufen, anfangen", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a1_12", 12, CefrStage.A1, "Directions & Transport", "Wo ist..., links/rechts/geradeaus, mit dem Zug", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_13", 13, CefrStage.A1, "Doctor & Health", "Mir tut ... weh, ich habe Fieber/Kopfschmerzen", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_14", 14, CefrStage.A1, "Family, Home & Weather", "mein/dein, Wohnung, es regnet / es ist warm", TrainingMethod.MINI_STORY),

        // A2: Everyday Life (9 Units)
        CurriculumUnit("a2_15", 15, CefrStage.A2, "Yesterday (Perfekt haben)", "habe gearbeitet/gemacht/gegessen/gelernt", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_16", 16, CefrStage.A2, "Movement Past (sein/war)", "bin gegangen/gefahren/geblieben, ich war, ich hatte", TrainingMethod.MINI_STORY),
        CurriculumUnit("a2_17", 17, CefrStage.A2, "Natural Dative", "mir/dir/Ihnen, mit dem/der, helfen, gefallen", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_18", 18, CefrStage.A2, "Reasons with 'weil' & 'aber'", "Subordinate word order with weil vs aber", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_19", 19, CefrStage.A2, "Comparisons & Preferences", "besser als, genauso wie, lieber, am liebsten", TrainingMethod.MINI_STORY),
        CurriculumUnit("a2_20", 20, CefrStage.A2, "Appointments & Plans", "Hätten Sie Zeit?, am Samstag klappt es nicht", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_21", 21, CefrStage.A2, "Apartment & Landlord", "Die Heizung geht nicht, Miete, Kaution", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_22", 22, CefrStage.A2, "Travel Delays & Complaints", "Verspätung, umbuchen, sich beschweren", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_23", 23, CefrStage.A2, "Work & Reflexive Verbs", "sich freuen, sich ärgern, sich treffen, Deadlines", TrainingMethod.MINI_STORY),

        // B1: Fluency (9 Units)
        CurriculumUnit("b1_24", 24, CefrStage.B1, "Opinions with 'dass'", "Ich finde, dass..., Meiner Meinung nach...", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_25", 25, CefrStage.B1, "Polite Konjunktiv II", "würde, könnte, hätte, wäre in polite requests", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("b1_26", 26, CefrStage.B1, "Conditions & Contrast", "wenn, obwohl, trotzdem, deshalb word order", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("b1_27", 27, CefrStage.B1, "Relative Clauses", "der Mann, der... / die Sache, die...", TrainingMethod.MINI_STORY),
        CurriculumUnit("b1_28", 28, CefrStage.B1, "Job Interview & Career", "Formal Sie, strengths, career background", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_29", 29, CefrStage.B1, "Tech & Society Debate", "einerseits ... andererseits, Vor- und Nachteile", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_30", 30, CefrStage.B1, "Past Storytelling", "Präteritum basics, als vs wenn, nachdem", TrainingMethod.MINI_STORY),
        CurriculumUnit("b1_31", 31, CefrStage.B1, "German Amt & Bank Calls", "Formal problem solving, passive basics (wird gemacht)", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_32", 32, CefrStage.B1, "Goethe B1 Fluency Call", "Spontaneous B1 conversation: plan, explain & debate", TrainingMethod.REAL_ROLEPLAY)
    )

    fun pickNextPlan(
        unitRuns: Map<String, Int>,
        allPhrases: List<SrsPhrase>,
        nowMs: Long = System.currentTimeMillis()
    ): BackgroundPlan {
        val currentUnit = units.firstOrNull { (unitRuns[it.id] ?: 0) < 3 } ?: units.last()
        val runs = unitRuns[currentUnit.id] ?: 0
        val due = allPhrases.filter { it.isDue(nowMs) }

        // Automatically run a spaced-repetition recall warmup if 5+ phrases are due
        if (due.size >= 5) {
            return BackgroundPlan(
                unit = currentUnit,
                method = TrainingMethod.SRS_RECALL,
                masteryStep = runs,
                duePhrases = due.take(8),
                knownPhrases = allPhrases.take(15),
                isSrsSession = true
            )
        }

        // Automatically rotate European methods across the 3 mastery passes of each unit
        val method = when (runs) {
            0 -> currentUnit.firstMethod
            1 -> if (currentUnit.firstMethod == TrainingMethod.PATTERN_DRILL) {
                TrainingMethod.MINI_STORY
            } else {
                TrainingMethod.PATTERN_DRILL
            }
            else -> TrainingMethod.REAL_ROLEPLAY
        }

        return BackgroundPlan(
            unit = currentUnit,
            method = method,
            masteryStep = runs,
            duePhrases = due.take(5),
            knownPhrases = allPhrases.take(15),
            isSrsSession = false
        )
    }
}
