package com.deutschvoice.app

enum class CefrStage(
    val code: String,
    val title: String,
    val ratioNote: String,
    val germanSpeechRate: Float
) {
    A0("A0", "Absolute Zero", "85% English · 15% German", 0.72f),
    A1("A1", "Survival Basics", "60% English · 40% German", 0.78f),
    A2("A2", "Everyday Life", "30% English · 70% German", 0.86f),
    B1("B1", "B1 Fluency", "10% English · 90% German", 0.96f)
}

enum class TrainingMethod(
    val shortName: String,
    val badge: String,
    val description: String
) {
    BUILDING_BLOCKS(
        "Building Blocks",
        "Pimsleur / Michel Thomas",
        "Start from zero: learn 2-3 words in English, combine them out loud step-by-step."
    ),
    SHADOWING(
        "Shadowing",
        "Accent & Rhythm",
        "Train German sounds (ch, r, ä/ö/ü) and natural cadence by mimicking live sentences."
    ),
    MINI_STORY(
        "Mini-Story",
        "Comprehensible Input",
        "Hear a short story at your exact level and answer quick questions to absorb grammar naturally."
    ),
    PATTERN_DRILL(
        "Pattern Drill",
        "Grammar Reflex",
        "Rapid-fire sentence flips (tense, word order, articles) until German structure feels automatic."
    ),
    REAL_ROLEPLAY(
        "Real Roleplay",
        "Goethe / telc Task",
        "Realistic phone simulation (café, doctor, landlord, work, travel) with live coaching."
    ),
    SRS_RECALL(
        "SRS Recall",
        "Spaced Repetition",
        "Voice quiz on your due words from past calls (1d → 3d → 7d → 14d → 30d intervals)."
    )
}

enum class CallPhase {
    CONNECTING,
    SPEAKING,
    LISTENING,
    THINKING,
    MUTED
}

data class CurriculumUnit(
    val id: String,
    val number: Int,
    val stage: CefrStage,
    val title: String,
    val goal: String,
    val grammarFocus: String,
    val tutorName: String,
    val recommendedMethod: TrainingMethod,
    val isCustom: Boolean = false
)

data class SrsPhrase(
    val german: String,
    val english: String,
    val phonetic: String = "",
    val box: Int = 1,
    val nextDueMs: Long = 0L
) {
    fun isDue(nowMs: Long = System.currentTimeMillis()): Boolean = nextDueMs <= nowMs
}

data class CallSessionConfig(
    val unit: CurriculumUnit,
    val method: TrainingMethod,
    val totalSteps: Int = 8,
    val srsTargets: List<SrsPhrase> = emptyList()
)

data class CallTurn(
    val isUser: Boolean,
    val spokenText: String,
    val coachEnglish: String = "",
    val phonetic: String = "",
    val wordByWord: String = "",
    val betterGerman: String = ""
)

data class CoachTurnResponse(
    val heardTranscript: String,
    val englishCoach: String,
    val germanToSay: String,
    val germanPhonetic: String,
    val wordByWord: String,
    val yourNextTask: String,
    val betterGerman: String,
    val stepPassed: Boolean,
    val learnedPhrases: List<SrsPhrase>,
    val reviewedPassed: List<String>,
    val reviewedMissed: List<String>
)

data class CallRecord(
    val id: String,
    val unitId: String,
    val title: String,
    val stageCode: String,
    val methodLabel: String,
    val durationSec: Int,
    val completedSteps: Int,
    val totalSteps: Int,
    val turns: List<CallTurn>
)

object EuropeanCefrRoadmap {
    val units = listOf(
        // ==================== A0: ABSOLUTE ZERO (6 UNITS) ====================
        CurriculumUnit("a0_1", 1, CefrStage.A0, "German Sounds & Rhythm", "Pronounce ch, sch, ei/ie, and umlauts (ä, ö, ü) clearly", "Phonetics, stress & basic greetings", "Lukas", TrainingMethod.SHADOWING),
        CurriculumUnit("a0_2", 2, CefrStage.A0, "Hello, Identity & Origin", "Introduce yourself, say where you live and come from", "ich bin, ich heiße, ich komme aus, ich wohne in", "Lukas", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_3", 3, CefrStage.A0, "'I Have' & 'I Would Like'", "Ask for basic things politely right away", "ich habe, ich möchte, bitte, danke", "Anna", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_4", 4, CefrStage.A0, "Survival Help & Negation", "Stop fast speakers and say 'not' vs 'no/none'", "Ich verstehe nicht, langsam bitte, nicht vs kein", "Anna", TrainingMethod.BUILDING_BLOCKS),
        CurriculumUnit("a0_5", 5, CefrStage.A0, "W-Questions (Who, What, Where)", "Ask basic questions about people and places", "wer, was, wo, wie, woher, warum", "Mia", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a0_6", 6, CefrStage.A0, "Numbers, Time & Days", "Tell time, say prices, and name days of the week", "Numbers 1-100, um 8 Uhr, am Montag", "Max", TrainingMethod.PATTERN_DRILL),

        // ==================== A1: SURVIVAL BASICS (8 UNITS) ====================
        CurriculumUnit("a1_7", 7, CefrStage.A1, "Café & Food Ordering", "Order drinks/food and handle the bill smoothly", "der/die/das & Accusative (ein -> einen)", "Anna", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_8", 8, CefrStage.A1, "Shopping & Prices", "Ask prices, quantities, and pay by card or cash", "Wie viel kostet..., zu teuer, mit Karte zahlen", "Clara", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_9", 9, CefrStage.A1, "Can, Must & Want", "Build hundreds of sentences with helper verbs", "Modal verbs (kann, muss, will, darf) + verb at end", "Max", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a1_10", 10, CefrStage.A1, "Daily Routine & Verb-2nd", "Describe your morning, work, and evening", "Verb-second inversion (Heute arbeite ich)", "Lukas", TrainingMethod.MINI_STORY),
        CurriculumUnit("a1_11", 11, CefrStage.A1, "Separable Verbs in Action", "Talk about waking up, shopping, and calling friends", "aufstehen, einkaufen, anrufen, anfangen", "Mia", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a1_12", 12, CefrStage.A1, "Directions & Public Transport", "Find stations, ask directions, and buy tickets", "Wo ist..., links/rechts/geradeaus, mit dem Zug", "Jonas", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_13", 13, CefrStage.A1, "Health & Doctor Visit", "Explain simple symptoms and book a doctor slot", "Mir tut ... weh, ich habe Fieber/Kopfschmerzen", "Clara", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a1_14", 14, CefrStage.A1, "Family, Home & Weather", "Describe your family, rooms, and today's weather", "Possessives (mein/dein), es regnet/ist warm", "Lukas", TrainingMethod.MINI_STORY),

        // ==================== A2: EVERYDAY LIFE (9 UNITS) ====================
        CurriculumUnit("a2_15", 15, CefrStage.A2, "Yesterday (Perfekt with haben)", "Talk naturally about what you did yesterday", "Perfekt: habe gemacht/gearbeitet/gegessen", "Lukas", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_16", 16, CefrStage.A2, "Trips & Movement Past (sein)", "Describe where you went, traveled, and stayed", "bin gegangen/gefahren/geblieben, war & hatte", "Jonas", TrainingMethod.MINI_STORY),
        CurriculumUnit("a2_17", 17, CefrStage.A2, "Dative Made Natural", "Use 'to me/you' and 'with the/at the' by ear", "mir/dir/Ihnen, mit dem/der, helfen/gefallen", "Anna", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_18", 18, CefrStage.A2, "Giving Reasons (weil & aber)", "Explain WHY you do things and contrast ideas", "Subordinate clause: weil (verb to end) vs aber", "Mia", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("a2_19", 19, CefrStage.A2, "Comparing Things & Habits", "Compare cities, phones, jobs, and preferences", "besser als, genauso ... wie, am liebsten", "Max", TrainingMethod.MINI_STORY),
        CurriculumUnit("a2_20", 20, CefrStage.A2, "Phone Bookings & Plans", "Schedule, confirm, and reschedule appointments", "Hätten Sie Zeit?, am Samstag klappt es nicht", "Mia", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_21", 21, CefrStage.A2, "Apartment & Landlord Call", "Report a repair issue or ask about rent/deposit", "Die Heizung funktioniert nicht, Miete/Kaution", "Jonas", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_22", 22, CefrStage.A2, "Travel Problems & Complaints", "Handle a missed train, lost bag, or wrong order", "Verspätung, umbuchen, sich beschweren", "Clara", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("a2_23", 23, CefrStage.A2, "Workday & Colleagues", "Discuss tasks, deadlines, and weekend plans", "Reflexive verbs (sich freuen/ärgern/treffen)", "Max", TrainingMethod.MINI_STORY),

        // ==================== B1: FLUENCY & INDEPENDENCE (9 UNITS) ====================
        CurriculumUnit("b1_24", 24, CefrStage.B1, "Opinions & Arguments (dass)", "Express clear views, agree, and disagree politely", "Ich finde, dass..., Meiner Meinung nach...", "Lukas", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_25", 25, CefrStage.B1, "Polite Requests & Hypotheticals", "Sound diplomatic and talk about 'would / could'", "Konjunktiv II: würde, könnte, hätte, wäre", "Clara", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("b1_26", 26, CefrStage.B1, "Conditions & Contrast", "Link complex thoughts with 'if', 'although', 'therefore'", "wenn, obwohl, trotzdem, deshalb (word order)", "Max", TrainingMethod.PATTERN_DRILL),
        CurriculumUnit("b1_27", 27, CefrStage.B1, "Describing Precisely", "Define people, tools, and places smoothly", "Relative clauses (der Mann, der... / die Sache, die...)", "Mia", TrainingMethod.MINI_STORY),
        CurriculumUnit("b1_28", 28, CefrStage.B1, "Job Interview & Career", "Present your background, skills, and goals in German", "Formal 'Sie', strengths, work history & motivation", "Clara", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_29", 29, CefrStage.B1, "Tech, News & Society Debate", "Discuss AI, remote work, and lifestyle trends", "einerseits ... andererseits, Vor- und Nachteile", "Lukas", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_30", 30, CefrStage.B1, "Storytelling & Past Events", "Tell an engaging 2-minute story smoothly", "Präteritum basics, als vs wenn, nachdem", "Mia", TrainingMethod.MINI_STORY),
        CurriculumUnit("b1_31", 31, CefrStage.B1, "German Bureaucracy & Bank", "Survive real calls with Amt, insurance, or bank", "Polite formal phrasing, Passive basics (wird gemacht)", "Jonas", TrainingMethod.REAL_ROLEPLAY),
        CurriculumUnit("b1_32", 32, CefrStage.B1, "Goethe B1 Full Mock Call", "Spontaneous B1 conversation: plan + discuss + opinion", "Full B1 fluency synthesis without crutches", "Lukas", TrainingMethod.REAL_ROLEPLAY)
    )

    fun srsReviewUnit(stage: CefrStage): CurriculumUnit = CurriculumUnit(
        id = "srs_daily",
        number = 0,
        stage = stage,
        title = "Daily SRS Voice Recall",
        goal = "Lock past words into long-term memory using spoken spaced repetition",
        grammarFocus = "Active retrieval of your due vocabulary in real sentences",
        tutorName = "Lukas",
        recommendedMethod = TrainingMethod.SRS_RECALL,
        isCustom = true
    )

    fun quickCustomUnit(topic: String, stage: CefrStage, method: TrainingMethod): CurriculumUnit = CurriculumUnit(
        id = "custom_${System.currentTimeMillis()}",
        number = 0,
        stage = stage,
        title = topic.trim(),
        goal = "Custom ${stage.code} training on ${topic.trim()}",
        grammarFocus = "Practical phrases and patterns for ${topic.trim()}",
        tutorName = "Lukas",
        recommendedMethod = method,
        isCustom = true
    )
}
