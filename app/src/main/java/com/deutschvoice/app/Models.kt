package com.deutschvoice.app

import kotlin.math.pow

enum class MicMode(val label: String, val pillLabel: String) {
    TAP_TO_TALK("Tap to Talk", "Tap Talk"),
    OPEN_MIC("Open Mic", "Open Mic")
}

enum class CefrStage(
    val code: String,
    val title: String,
    val balanceNote: String
) {
    A0("A0", "Absolute Beginner", "Clear English teaching · bite-sized German"),
    A1("A1", "Survival Basics", "English explanations · practical everyday German"),
    A2("A2", "Everyday Calls", "Brief English tips · growing German dialogue"),
    B1("B1", "B1 Fluency", "Natural German dialogue · English only when needed")
}

enum class LessonPhase(val label: String, val coachStyle: String) {
    LEARN_FIRST(
        "Learn & Practice",
        "Airlearn Teach-First: briefly explain 1-2 new words, the grammar point, and a quick cultural tip in clear English before practicing them in short guided sentences."
    ),
    INTERLEAVED_DRILL(
        "Mixed Practice",
        "Duolingo Interleaving: blend newly learned words with older due words across short varied speaking exercises (translate, swap subject/verb, or expand a phrase)."
    ),
    REAL_DIALOGUE(
        "Practical Dialogue",
        "Airlearn + Duolingo Roleplay: run a realistic everyday conversation (café, shopping, travel, family, work) built from the unit's grammar and known vocabulary."
    ),
    HLR_REVIEW(
        "Smart Review",
        "Duolingo Half-Life Review: strengthen fading words whose recall probability has dropped near 50% by weaving them into fresh everyday prompts."
    )
}

enum class VoiceOrbState {
    IDLE,
    CONNECTING,
    READY,
    LISTENING,
    THINKING,
    SPEAKING,
    MUTED
}

data class CurriculumUnit(
    val id: String,
    val number: Int,
    val stage: CefrStage,
    val title: String,
    val grammarFocus: String,
    val culturalTip: String
)

data class VocabWord(
    val german: String,
    val english: String,
    val halfLifeHours: Double = 6.0,
    val correctCount: Int = 0,
    val incorrectCount: Int = 0,
    val lastReviewedMs: Long = 0L,
    val isUserAdded: Boolean = false
) {
    /**
     * Duolingo Half-Life Regression decay curve: p = 2^(-delta / h)
     */
    fun recallProbability(nowMs: Long = System.currentTimeMillis()): Double {
        if (lastReviewedMs <= 0L) return if (isUserAdded) 0.95 else 0.5
        val elapsedHours = ((nowMs - lastReviewedMs).coerceAtLeast(0L)).toDouble() / 3_600_000.0
        val safeHalfLife = halfLifeHours.coerceAtLeast(1.0)
        return 2.0.pow(-elapsedHours / safeHalfLife).coerceIn(0.0, 1.0)
    }

    fun isDue(nowMs: Long = System.currentTimeMillis()): Boolean =
        recallProbability(nowMs) <= 0.55

    val isKnown: Boolean
        get() = isUserAdded || (halfLifeHours >= 48.0 && correctCount >= 2)

    val isLearning: Boolean
        get() = !isKnown

    fun strengthPercent(nowMs: Long = System.currentTimeMillis()): Int =
        (recallProbability(nowMs) * 100.0).toInt().coerceIn(0, 100)
}

data class WordProgressUpdate(
    val german: String,
    val english: String,
    val correctAttempts: Int,
    val missedAttempts: Int,
    val alreadyKnew: Boolean = false
)

data class TranscriptLine(
    val isUser: Boolean,
    val text: String
)

data class SessionCheckpoint(
    val unitId: String,
    val lastSummary: String,
    val activeWords: List<String>,
    val recentExchanges: List<TranscriptLine>,
    val updatedAtMs: Long
)

data class BackgroundPlan(
    val unit: CurriculumUnit,
    val phase: LessonPhase,
    val masteryStep: Int,
    val learningWords: List<VocabWord>,
    val dueWords: List<VocabWord>,
    val knownWords: List<VocabWord>,
    val checkpoint: SessionCheckpoint?,
    val isReviewSession: Boolean
)

object BackgroundCurriculum {
    val units = listOf(
        // A0: Absolute Beginner (6 Units)
        CurriculumUnit("a0_1", 1, CefrStage.A0, "First Greetings & Sounds", "Hallo, Guten Tag, Tschüss, ich bin + core sounds (ch, sch, ei/ie)", "Germans use 'Hallo' casually and 'Guten Tag' in shops or formal settings."),
        CurriculumUnit("a0_2", 2, CefrStage.A0, "Name, Origin & Living", "ich heiße, ich komme aus, ich wohne in, Und du?", "Asking 'Und du?' is the natural informal way to return a question."),
        CurriculumUnit("a0_3", 3, CefrStage.A0, "Café Basics & Polite Requests", "ich möchte, ich habe, bitte, danke, Kaffee, Wasser, Brot", "Always say 'bitte' and 'danke'—in Germany 'bitte' also means 'you're welcome'."),
        CurriculumUnit("a0_4", 4, CefrStage.A0, "Helpful Phrases & Negation", "Ich verstehe nicht, langsam bitte, nicht vs kein", "Use 'kein' to negate nouns ('kein Kaffee') and 'nicht' for verbs or adjectives."),
        CurriculumUnit("a0_5", 5, CefrStage.A0, "Questions & Present Tense", "wer, was, wo, wie, warum + present verb endings (-e, -st, -t, -en)", "German present tense covers both 'I drink' and 'I am drinking'."),
        CurriculumUnit("a0_6", 6, CefrStage.A0, "Numbers, Time & Days", "1-100, um 8 Uhr, am Montag, Wie viel?", "Germany uses the 24-hour clock for schedules and appointments."),

        // A1: Survival Basics (8 Units)
        CurriculumUnit("a1_7", 7, CefrStage.A1, "Ordering Food & Articles", "der/die/das, ein -> einen Kaffee, Zahlen bitte", "Saying 'Zahlen, bitte' or 'Die Rechnung, bitte' politely asks for the bill."),
        CurriculumUnit("a1_8", 8, CefrStage.A1, "Shopping & Prices", "Wie viel kostet das?, zu teuer, mit Karte zahlen", "Many small German bakeries and kiosks still prefer cash ('bar') over cards."),
        CurriculumUnit("a1_9", 9, CefrStage.A1, "Can, Must & Want", "Modal verbs (kann, muss, will, darf) + infinitive verb at the end", "Modal verbs push the main action verb cleanly to the very end of the sentence."),
        CurriculumUnit("a1_10", 10, CefrStage.A1, "Daily Routine & Word Order", "Verb-2nd rule: Heute arbeite ich, Morgen lerne ich Deutsch", "In German statements, the conjugated verb always holds the 2nd position."),
        CurriculumUnit("a1_11", 11, CefrStage.A1, "Separable Verbs", "aufstehen, einkaufen, anrufen, anfangen", "Prefixes like 'auf-' or 'ein-' split off and jump to the end in present tense."),
        CurriculumUnit("a1_12", 12, CefrStage.A1, "Directions & Transport", "Wo ist..., links/rechts/geradeaus, mit dem Zug, U-Bahn", "Public transit uses honor-system tickets—validate before boarding."),
        CurriculumUnit("a1_13", 13, CefrStage.A1, "Doctor & Health", "Mir tut ... weh, ich habe Fieber/Kopfschmerzen, Apotheke", "Medicine is sold at an 'Apotheke', not regular supermarkets."),
        CurriculumUnit("a1_14", 14, CefrStage.A1, "Family, Home & Weather", "mein/dein, Wohnung, Zimmer, es regnet / es ist warm", "Nouns in German are always capitalized and carry grammatical gender."),

        // A2: Everyday Life (9 Units)
        CurriculumUnit("a2_15", 15, CefrStage.A2, "Talking About Yesterday", "Perfekt with haben: habe gearbeitet/gemacht/gegessen/gelernt", "Spoken German uses Perfekt ('ich habe gemacht') for almost all past stories."),
        CurriculumUnit("a2_16", 16, CefrStage.A2, "Movement in the Past", "Perfekt with sein: bin gegangen/gefahren/geblieben, war, hatte", "Verbs of movement or state change use 'sein' instead of 'haben' in Perfekt."),
        CurriculumUnit("a2_17", 17, CefrStage.A2, "Natural Dative", "mir/dir/Ihnen, mit dem/der, helfen, gefallen", "Certain everyday verbs like 'helfen' and 'danken' always take the dative."),
        CurriculumUnit("a2_18", 18, CefrStage.A2, "Giving Reasons (weil & aber)", "Subordinate word order with weil (verb at end) vs aber", "'weil' sends the verb to the end, while 'aber' keeps normal word order."),
        CurriculumUnit("a2_19", 19, CefrStage.A2, "Comparisons & Preferences", "besser als, genauso wie, lieber, am liebsten", "Use 'gern / lieber / am liebsten' instead of trying to translate 'like doing' literally."),
        CurriculumUnit("a2_20", 20, CefrStage.A2, "Appointments & Plans", "Hätten Sie Zeit?, am Samstag klappt es nicht, Termin", "Punctuality ('Pünktlichkeit') is valued—arriving 5 minutes early is normal."),
        CurriculumUnit("a2_21", 21, CefrStage.A2, "Apartment & Landlord", "Die Heizung geht nicht, Miete, Kaution, Nachbarn", "German quiet hours ('Ruhezeit') apply at night and all day on Sundays."),
        CurriculumUnit("a2_22", 22, CefrStage.A2, "Travel Delays & Complaints", "Verspätung, umbuchen, Anschluss verpasst", "Direct, polite phrasing with 'Entschuldigung' works best at train counters."),
        CurriculumUnit("a2_23", 23, CefrStage.A2, "Work & Reflexive Verbs", "sich freuen, sich ärgern, sich treffen, Feierabend", "'Feierabend' is the celebrated moment when the workday officially ends."),

        // B1: Fluency (9 Units)
        CurriculumUnit("b1_24", 24, CefrStage.B1, "Expressing Opinions (dass)", "Ich finde, dass..., Meiner Meinung nach...", "Direct, clear opinions are appreciated in German workplace discussions."),
        CurriculumUnit("b1_25", 25, CefrStage.B1, "Polite Requests (Konjunktiv II)", "würde, könnte, hätte, wäre in polite questions", "'Könnten Sie...' softens requests politely in formal situations."),
        CurriculumUnit("b1_26", 26, CefrStage.B1, "Conditions & Contrast", "wenn, obwohl, trotzdem, deshalb word order", "'trotzdem' and 'deshalb' take position 1 and trigger verb inversion."),
        CurriculumUnit("b1_27", 27, CefrStage.B1, "Relative Clauses", "der Mann, der... / die Sache, die...", "Relative pronouns match the noun's gender and send the clause verb to the end."),
        CurriculumUnit("b1_28", 28, CefrStage.B1, "Job Interview & Career", "Formal Sie, Stärken, Erfahrung, Bewerbung", "Always stick to formal 'Sie' in interviews unless explicitly offered 'du'."),
        CurriculumUnit("b1_29", 29, CefrStage.B1, "Tech & Society Discussion", "einerseits ... andererseits, Vor- und Nachteile", "Balancing both sides with 'einerseits... andererseits' is classic B1 structure."),
        CurriculumUnit("b1_30", 30, CefrStage.B1, "Past Storytelling", "Präteritum basics, als vs wenn, nachdem", "Use 'als' for one-time past events and 'wenn' for repeated or future events."),
        CurriculumUnit("b1_31", 31, CefrStage.B1, "German Office & Bank Calls", "Formal problem solving, passive basics (wird gemacht)", "Keep reference numbers ready when calling a German 'Amt' or bank."),
        CurriculumUnit("b1_32", 32, CefrStage.B1, "B1 Fluency Conversation", "Spontaneous B1 dialogue: plan, explain & discuss", "Focus on steady flow and paraphrasing when a specific word slips your mind.")
    )

    fun pickNextPlan(
        unitRuns: Map<String, Int>,
        allWords: List<VocabWord>,
        checkpoint: SessionCheckpoint?,
        nowMs: Long = System.currentTimeMillis()
    ): BackgroundPlan {
        val currentUnit = units.firstOrNull { (unitRuns[it.id] ?: 0) < 3 } ?: units.last()
        val runs = unitRuns[currentUnit.id] ?: 0

        val dueWords = allWords
            .filter { it.isDue(nowMs) }
            .sortedBy { it.recallProbability(nowMs) }

        val learningWords = allWords
            .filter { it.isLearning }
            .sortedBy { it.halfLifeHours }

        val knownWords = allWords
            .filter { it.isKnown }
            .sortedByDescending { it.halfLifeHours }

        val activeCheckpoint = checkpoint?.takeIf {
            it.unitId == currentUnit.id &&
                (it.lastSummary.isNotBlank() || it.recentExchanges.isNotEmpty())
        }

        if (activeCheckpoint == null && dueWords.size >= 6) {
            return BackgroundPlan(
                unit = currentUnit,
                phase = LessonPhase.HLR_REVIEW,
                masteryStep = runs,
                learningWords = learningWords.take(8),
                dueWords = dueWords.take(8),
                knownWords = knownWords.take(300),
                checkpoint = null,
                isReviewSession = true
            )
        }

        val phase = when (runs) {
            0 -> LessonPhase.LEARN_FIRST
            1 -> LessonPhase.INTERLEAVED_DRILL
            else -> LessonPhase.REAL_DIALOGUE
        }

        return BackgroundPlan(
            unit = currentUnit,
            phase = phase,
            masteryStep = runs,
            learningWords = learningWords.take(8),
            dueWords = dueWords.take(5),
            knownWords = knownWords.take(300),
            checkpoint = activeCheckpoint,
            isReviewSession = false
        )
    }
}
