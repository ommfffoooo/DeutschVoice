package com.deutschvoice.app

import kotlin.math.pow

enum class MicMode(val label: String, val pillLabel: String) {
    TAP_TO_TALK("Tap to Talk", "Tap Talk"),
    OPEN_MIC("Open Mic", "Open Mic")
}

enum class CourseSection(
    val number: Int,
    val title: String,
    val cefrLabel: String,
    val summary: String
) {
    SECTION_1(1, "Section 1", "A0 · Rookie", "Café basics, greetings, family, food, directions, jobs & present tense"),
    SECTION_2(2, "Section 2", "A1 · Explorer", "Shopping, time, daily routines, modal verbs, home & hobbies"),
    SECTION_3(3, "Section 3", "A1+ · Traveler", "Separable verbs, accusative/dative, health, transport & plans"),
    SECTION_4(4, "Section 4", "A2 · Conversational", "Past tense Perfekt, weil/dass clauses, housing, travel & work"),
    SECTION_5(5, "Section 5", "B1 · Fluency", "Konjunktiv II, relative clauses, passive basics, opinions & formal calls")
}

enum class LessonType(
    val stepNumber: Int,
    val shortTitle: String,
    val targetTurns: Int,
    val passAccuracy: Int,
    val coachApproach: String
) {
    VOCAB_CULTURE(
        stepNumber = 1,
        shortTitle = "Vocab & Culture",
        targetTurns = 12,
        passAccuracy = 70,
        coachApproach = "Airlearn Learn-First: clearly teach 3-4 core words/phrases from this unit in English with a brief cultural tip BEFORE asking the learner to say them in simple guided phrases."
    ),
    GRAMMAR_BUILD(
        stepNumber = 2,
        shortTitle = "Grammar & Patterns",
        targetTurns = 12,
        passAccuracy = 70,
        coachApproach = "Airlearn Grammar Guide: explain the unit's grammar pattern plainly in English with 1 clear example, then guide the learner to build short sentences step by step."
    ),
    INTERLEAVED_PRACTICE(
        stepNumber = 3,
        shortTitle = "Mixed Practice",
        targetTurns = 14,
        passAccuracy = 75,
        coachApproach = "Duolingo Interleaving: blend this unit's words with earlier due/known words across varied bite-sized speaking prompts (translate, swap subject/verb, negate, or expand)."
    ),
    MINI_STORY(
        stepNumber = 4,
        shortTitle = "Mini-Story",
        targetTurns = 12,
        passAccuracy = 75,
        coachApproach = "Duolingo Stories style: walk through a short, lively 2-character everyday story 1-2 lines at a time, pausing to let the learner answer comprehension or in-character German lines."
    ),
    WEAK_WORD_REVIEW(
        stepNumber = 5,
        shortTitle = "Weak-Word Review",
        targetTurns = 12,
        passAccuracy = 75,
        coachApproach = "Duolingo Personalized HLR Review: focus heavily on this unit's missed/weak words and fading due words, reinforcing each in fresh practical contexts until solid."
    ),
    PRACTICAL_DIALOGUE(
        stepNumber = 6,
        shortTitle = "Real Dialogue",
        targetTurns = 14,
        passAccuracy = 75,
        coachApproach = "Airlearn + Duolingo Roleplay: run a natural, realistic everyday conversation in character based on the unit's topic using known and unit vocabulary."
    ),
    UNIT_MASTERY_CHECK(
        stepNumber = 7,
        shortTitle = "Unit Mastery Check",
        targetTurns = 12,
        passAccuracy = 85,
        coachApproach = "Mastery Exam Gate: test the unit's core vocabulary and grammar cold across varied practical prompts WITHOUT giving upfront hints. Only explain if the learner misses or asks."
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
    val section: CourseSection,
    val title: String,
    val grammarFocus: String,
    val culturalTip: String,
    val keywords: List<String> = emptyList()
)

data class UnitProgress(
    val unitId: String,
    val completedLessons: Int = 0,
    val currentLessonTurns: Int = 0,
    val recentTurnResults: List<Boolean> = emptyList(),
    val needsRetryReason: String = ""
) {
    val isUnitMastered: Boolean get() = completedLessons >= LessonType.entries.size
    val currentLessonIndex: Int get() = completedLessons.coerceIn(0, LessonType.entries.lastIndex)
    val currentLesson: LessonType get() = LessonType.entries[currentLessonIndex]

    fun rollingAccuracyPercent(): Int {
        if (recentTurnResults.isEmpty()) return 0
        val clean = recentTurnResults.count { it }
        return ((clean * 100.0) / recentTurnResults.size.toDouble()).toInt().coerceIn(0, 100)
    }
}

data class VocabWord(
    val german: String,
    val english: String,
    val unitId: String = "",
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

    val isWeak: Boolean
        get() = incorrectCount > correctCount || halfLifeHours <= 12.0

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
    val lessonStep: Int,
    val lastSummary: String,
    val activeWords: List<String>,
    val recentExchanges: List<TranscriptLine>,
    val updatedAtMs: Long
)

data class BackgroundPlan(
    val unit: CurriculumUnit,
    val lesson: LessonType,
    val progress: UnitProgress,
    val unitWords: List<VocabWord>,
    val unlearnedUnitKeywords: List<String>,
    val weakReviewWords: List<VocabWord>,
    val learningWords: List<VocabWord>,
    val dueWords: List<VocabWord>,
    val knownWords: List<VocabWord>,
    val checkpoint: SessionCheckpoint?
)

object BackgroundCurriculum {
    val units = listOf(
        // ==================== SECTION 1: A0 ROOKIE (Units 1-12) ====================
        CurriculumUnit(
            "s1_u01", 1, CourseSection.SECTION_1, "Order at a Café",
            "Kaffee, Tee, Wasser, Milch, Zucker, bitte, danke, oder, mit",
            "'Bitte' means both 'please' and 'you're welcome' in German cafés.",
            listOf("kaffee", "tee", "wasser", "milch", "zucker", "bitte", "danke", "oder", "mit")
        ),
        CurriculumUnit(
            "s1_u02", 2, CourseSection.SECTION_1, "Greetings & Introductions",
            "Hallo, Guten Tag, Tschüss, ich bin, ich heiße, Und du?, Freut mich",
            "Use 'Hallo' casually with peers and 'Guten Tag' in shops or formal places.",
            listOf("hallo", "guten tag", "tschüss", "ich bin", "ich heiße", "und du", "freut mich")
        ),
        CurriculumUnit(
            "s1_u03", 3, CourseSection.SECTION_1, "Countries & Origins",
            "ich komme aus, Deutschland, Österreich, Schweiz, Berlin, Wien, woher",
            "City and country names usually take 'aus' without an article (aus Berlin, aus Deutschland).",
            listOf("ich komme aus", "deutschland", "österreich", "schweiz", "berlin", "wien", "woher")
        ),
        CurriculumUnit(
            "s1_u04", 4, CourseSection.SECTION_1, "Introduce Your Family",
            "Mama, Papa, Bruder, Schwester, Sohn, Tochter, mein/meine, das ist",
            "Possessives add '-e' before feminine nouns: 'mein Bruder' vs. 'meine Schwester'.",
            listOf("mama", "papa", "bruder", "schwester", "sohn", "tochter", "mein", "meine", "das ist")
        ),
        CurriculumUnit(
            "s1_u05", 5, CourseSection.SECTION_1, "Food & Basic Articles",
            "der/die/das, Brot, Käse, Salat, Pizza, Wurst, Suppe, frisch, lecker",
            "Every German noun is capitalized and belongs to der, die, or das.",
            listOf("der", "die", "das", "brot", "käse", "salat", "pizza", "wurst", "suppe", "frisch", "lecker")
        ),
        CurriculumUnit(
            "s1_u06", 6, CourseSection.SECTION_1, "Describe People & Places",
            "groß, klein, alt, neu, schön, nett, lustig, hungrig, satt, gut",
            "Predicate adjectives after 'ist' stay unchanged: 'Das Brot ist frisch'.",
            listOf("groß", "klein", "alt", "neu", "schön", "nett", "lustig", "hungrig", "satt", "gut")
        ),
        CurriculumUnit(
            "s1_u07", 7, CourseSection.SECTION_1, "Ask for Directions",
            "Wo ist..., hier, da drüben, links, rechts, Bahnhof, U-Bahn, Park, Hotel",
            "'Wo ist...?' asks for location; German cities mark subway stations with a blue 'U'.",
            listOf("wo ist", "hier", "da drüben", "links", "rechts", "bahnhof", "u-bahn", "park", "hotel")
        ),
        CurriculumUnit(
            "s1_u08", 8, CourseSection.SECTION_1, "Talk About Jobs",
            "Lehrer/Lehrerin, Bäcker/Bäckerin, Arzt/Ärztin, Verkäufer, ich arbeite als",
            "Female job titles usually add '-in' (Lehrer -> Lehrerin) and omit 'ein' after 'bin'.",
            listOf("lehrer", "lehrerin", "bäcker", "bäckerin", "arzt", "ärztin", "verkäufer", "verkäuferin", "ich arbeite als")
        ),
        CurriculumUnit(
            "s1_u09", 9, CourseSection.SECTION_1, "Use the Present Tense",
            "Regular endings (-e, -st, -t, -en): wohnen, spielen, machen, trinken, kommen",
            "German has one present tense for both 'I play' and 'I am playing'.",
            listOf("wohnen", "spielen", "machen", "trinken", "kommen", "du wohnst", "du spielst", "er macht", "wir trinken")
        ),
        CurriculumUnit(
            "s1_u10", 10, CourseSection.SECTION_1, "Hobbies & Frequency",
            "Sport, Fußball, Tennis, Yoga, schwimmen, joggen, wandern, oft, nie, gern",
            "Add 'gern' after a verb to say you like doing it: 'Ich schwimme gern'.",
            listOf("sport", "fußball", "tennis", "yoga", "schwimmen", "joggen", "wandern", "oft", "nie", "gern")
        ),
        CurriculumUnit(
            "s1_u11", 11, CourseSection.SECTION_1, "Negation Basics",
            "nicht vs. kein/keine, Ich verstehe nicht, langsam bitte, noch einmal",
            "Use 'kein' before nouns ('kein Kaffee') and 'nicht' for verbs or adjectives.",
            listOf("nicht", "kein", "keine", "ich verstehe nicht", "langsam bitte", "noch einmal")
        ),
        CurriculumUnit(
            "s1_u12", 12, CourseSection.SECTION_1, "Section 1 Review & Bridge",
            "Combining greetings, café orders, family, directions, jobs & present tense",
            "Mixing polite greetings with clear present-tense sentences handles most first encounters.",
            emptyList()
        ),

        // ==================== SECTION 2: A1 EXPLORER (Units 13-24) ====================
        CurriculumUnit(
            "s2_u13", 13, CourseSection.SECTION_2, "Numbers & Prices",
            "0-100, Euro, Cent, Wie viel kostet das?, billig, teuer, zahlen",
            "Two-digit German numbers read ones before tens: 21 is 'einundzwanzig'.",
            listOf("euro", "cent", "wie viel kostet das", "billig", "teuer", "zahlen", "eins", "zwei", "drei", "zehn")
        ),
        CurriculumUnit(
            "s2_u14", 14, CourseSection.SECTION_2, "Ordering Meals Politely",
            "ich möchte, ich nehme, einen Kaffee, eine Suppe, Die Rechnung bitte",
            "Masculine 'ein' shifts to 'einen' as a direct object: 'Ich möchte einen Tee'.",
            listOf("ich möchte", "ich nehme", "einen kaffee", "eine suppe", "die rechnung bitte", "zahlen bitte")
        ),
        CurriculumUnit(
            "s2_u15", 15, CourseSection.SECTION_2, "Telling Time",
            "Wie spät ist es?, um 8 Uhr, halb neun, Viertel nach, morgens, abends",
            "'Halb neun' means 8:30 (halfway to nine), not 9:30.",
            listOf("wie spät ist es", "uhr", "halb", "viertel nach", "morgens", "abends")
        ),
        CurriculumUnit(
            "s2_u16", 16, CourseSection.SECTION_2, "Days & Weekly Plans",
            "Montag bis Sonntag, am Montag, am Wochenende, heute, morgen, heute Abend",
            "Use 'am' before days of the week: 'Am Samstag spiele ich Tennis'.",
            listOf("montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonntag", "heute", "morgen", "wochenende")
        ),
        CurriculumUnit(
            "s2_u17", 17, CourseSection.SECTION_2, "Languages & Speaking",
            "sprechen (du sprichst, er spricht), Deutsch, Englisch, ein wenig, fließend",
            "Stem-changing verbs shift their vowel in 'du' and 'er/sie': sprechen -> du sprichst.",
            listOf("ich spreche", "du sprichst", "er spricht", "deutsch", "englisch", "ein wenig", "fließend")
        ),
        CurriculumUnit(
            "s2_u18", 18, CourseSection.SECTION_2, "Eating & Stem-Changers",
            "essen (du isst), nehmen (du nimmst), Frühstück, Mittagessen, Abendessen",
            "Traditional German dinner ('Abendbrot') is often cold bread, cheese, and cold cuts.",
            listOf("ich esse", "du isst", "ich nehme", "du nimmst", "frühstück", "zum frühstück", "zum mittagessen", "zum abendessen")
        ),
        CurriculumUnit(
            "s2_u19", 19, CourseSection.SECTION_2, "Home & Rooms",
            "Haus, Wohnung, Zimmer, Küche, Wohnzimmer, Schlafzimmer, Badezimmer, Garten",
            "Compound nouns take the gender of their final word: das Zimmer -> das Wohnzimmer.",
            listOf("haus", "wohnung", "zimmer", "küche", "wohnzimmer", "schlafzimmer", "badezimmer", "garten")
        ),
        CurriculumUnit(
            "s2_u20", 20, CourseSection.SECTION_2, "Furniture & Objects",
            "Tisch, Stuhl, Sofa, Bett, Schrank, Lampe, Schlüssel, Tasche, hell, dunkel",
            "Always learn a noun with its article so accusative and dative come naturally later.",
            listOf("tisch", "stuhl", "sofa", "bett", "schrank", "lampe", "schlüssel", "tasche", "hell", "dunkel")
        ),
        CurriculumUnit(
            "s2_u21", 21, CourseSection.SECTION_2, "Clothes & Shopping",
            "tragen (du trägst), Jacke, Hemd, Kleid, Schuhe, Hose, Größe, anprobieren",
            "Many German clothing stores close on Sundays due to national 'Sonntagsruhe' laws.",
            listOf("ich trage", "du trägst", "jacke", "hemd", "kleid", "schuhe", "hose", "größe", "anprobieren")
        ),
        CurriculumUnit(
            "s2_u22", 22, CourseSection.SECTION_2, "Pets & Animals",
            "Hund/Hunde, Katze/Katzen, Haustier, plural endings (-e, -n, -en, -er, -s)",
            "All plural nouns in German share the article 'die' in the nominative case.",
            listOf("hund", "hunde", "katze", "katzen", "haustier")
        ),
        CurriculumUnit(
            "s2_u23", 23, CourseSection.SECTION_2, "Can & Must (Modals 1)",
            "können (kann), müssen (muss) + infinitive verb at the end of the sentence",
            "Modal verbs push the main action verb to the very end: 'Ich muss heute arbeiten'.",
            listOf("können", "kann", "müssen", "muss", "kannst", "musst")
        ),
        CurriculumUnit(
            "s2_u24", 24, CourseSection.SECTION_2, "Want & May (Modals 2)",
            "wollen (will), dürfen (darf), sollen (soll) + polite vs. direct phrasing",
            "Use 'ich möchte' for polite requests and 'ich will' for strong personal intentions.",
            listOf("wollen", "will", "dürfen", "darf", "sollen", "soll")
        ),

        // ==================== SECTION 3: A1+ TRAVELER (Units 25-36) ====================
        CurriculumUnit(
            "s3_u25", 25, CourseSection.SECTION_3, "Daily Routine & Verb-2nd",
            "Heute arbeite ich, Morgen lerne ich Deutsch, zuerst, dann, danach",
            "When time starts a sentence, the verb stays 2nd and the subject moves to 3rd.",
            listOf("zuerst", "dann", "danach", "heute arbeite ich", "morgen lerne ich")
        ),
        CurriculumUnit(
            "s3_u26", 26, CourseSection.SECTION_3, "Morning Separable Verbs",
            "aufstehen, aufwachen, anfangen, anziehen, mitnehmen",
            "Separable prefixes jump to the very end: 'Ich stehe um sieben Uhr auf'.",
            listOf("aufstehen", "aufwachen", "anfangen", "anziehen", "mitnehmen")
        ),
        CurriculumUnit(
            "s3_u27", 27, CourseSection.SECTION_3, "Errands & Calls",
            "einkaufen, anrufen, zurückkommen, abholen, zumachen, aufmachen",
            "'Anrufen' takes the accusative: 'Ich rufe meinen Bruder an'.",
            listOf("einkaufen", "anrufen", "zurückkommen", "abholen", "zumachen", "aufmachen")
        ),
        CurriculumUnit(
            "s3_u28", 28, CourseSection.SECTION_3, "Weather & Seasons",
            "es regnet, es schneit, die Sonne scheint, warm, kalt, windig, Frühling–Winter",
            "Weather expressions almost always start with 'es': 'Es ist heute sehr kalt'.",
            listOf("es regnet", "es schneit", "sonne", "warm", "kalt", "windig", "frühling", "sommer", "herbst", "winter")
        ),
        CurriculumUnit(
            "s3_u29", 29, CourseSection.SECTION_3, "Public Transport",
            "Zug, Bus, Straßenbahn, Fahrkarte, Gleis, abfahren, umsteigen, mit dem Zug",
            "Regional and city transit run on honor systems—validate paper tickets before boarding.",
            listOf("zug", "bus", "straßenbahn", "fahrkarte", "gleis", "abfahren", "umsteigen")
        ),
        CurriculumUnit(
            "s3_u30", 30, CourseSection.SECTION_3, "Accusative Deep Dive",
            "den/einen/keinen/meinen + personal pronouns (mich, dich, ihn, sie, es)",
            "Only masculine singular changes from nominative to accusative (der -> den).",
            listOf("den", "einen", "keinen", "meinen", "mich", "dich", "ihn")
        ),
        CurriculumUnit(
            "s3_u31", 31, CourseSection.SECTION_3, "Groceries & Quantities",
            "Supermarkt, Bäckerei, ein Kilo, eine Flasche, ein Stück, bezahlen, bar, Karte",
            "Bring your own reusable shopping bag ('Beutel') to German supermarkets.",
            listOf("supermarkt", "bäckerei", "kilo", "flasche", "stück", "bezahlen", "bar", "karte")
        ),
        CurriculumUnit(
            "s3_u32", 32, CourseSection.SECTION_3, "Doctor & Symptoms",
            "Mir tut ... weh, Kopfschmerzen, Fieber, Husten, Termin, Apotheke, Rezept",
            "Prescription and over-the-counter medicines are sold at an 'Apotheke'.",
            listOf("weh", "kopfschmerzen", "fieber", "husten", "termin", "apotheke", "rezept")
        ),
        CurriculumUnit(
            "s3_u33", 33, CourseSection.SECTION_3, "Making Invitations",
            "Hast du Zeit?, Komm doch vorbei, Lust haben auf, treffen, Kino, Party",
            "'Lust haben' is the everyday way to say you feel like doing something.",
            listOf("hast du zeit", "lust haben", "treffen", "kino", "party", "einladen")
        ),
        CurriculumUnit(
            "s3_u34", 34, CourseSection.SECTION_3, "Polite Imperative",
            "Komm!, Sag mir!, Warten Sie bitte!, Gehen wir!, Nehmen Sie Platz!",
            "Adding 'bitte' or 'mal' softens German commands so they sound friendly.",
            listOf("komm", "sag mir", "warten sie", "gehen wir", "nehmen sie platz")
        ),
        CurriculumUnit(
            "s3_u35", 35, CourseSection.SECTION_3, "Formal 'Sie' vs. Informal 'du'",
            "Wie heißen Sie?, Woher kommen Sie?, Ihr/Ihre vs. dein/deine",
            "Default to 'Sie' with strangers, officials, and coworkers until invited to use 'du'.",
            listOf("wie heißen sie", "woher kommen sie", "ihr", "ihre", "entschuldigung")
        ),
        CurriculumUnit(
            "s3_u36", 36, CourseSection.SECTION_3, "Section 3 Travel Challenge",
            "Full A1 survival scenarios: station tickets, pharmacy, supermarket & café",
            "At A1+, handling short unexpected follow-up questions matters more than perfect grammar.",
            emptyList()
        ),

        // ==================== SECTION 4: A2 CONVERSATIONAL (Units 37-48) ====================
        CurriculumUnit(
            "s4_u37", 37, CourseSection.SECTION_4, "Yesterday with 'haben' (Perfekt 1)",
            "habe gemacht, gearbeitet, gekauft, gelernt, gegessen, getrunken",
            "Spoken German uses Perfekt for almost all past events, placing the participle at the end.",
            listOf("gemacht", "gearbeitet", "gekauft", "gelernt", "gegessen", "getrunken", "gestern")
        ),
        CurriculumUnit(
            "s4_u38", 38, CourseSection.SECTION_4, "Movement Past with 'sein' (Perfekt 2)",
            "bin gegangen, gefahren, geflogen, geblieben, aufgestanden",
            "Verbs of motion from A to B or state change pair with 'sein' instead of 'haben'.",
            listOf("gegangen", "gefahren", "geflogen", "geblieben", "aufgestanden")
        ),
        CurriculumUnit(
            "s4_u39", 39, CourseSection.SECTION_4, "Simple Past of 'sein' & 'haben'",
            "ich war, du warst, wir waren, ich hatte, du hattest, es gab",
            "Even in casual speech, Germans prefer 'war' and 'hatte' over Perfekt for sein/haben.",
            listOf("ich war", "wir waren", "ich hatte", "es gab")
        ),
        CurriculumUnit(
            "s4_u40", 40, CourseSection.SECTION_4, "Natural Dative Verbs",
            "mir, dir, ihm, ihr, Ihnen + helfen, danken, gefallen, gehören, schmecken",
            "Verbs like 'helfen' and 'danken' always take a dative object: 'Ich helfe dir'.",
            listOf("mir", "dir", "ihnen", "helfen", "danken", "gefallen", "gehören", "schmecken")
        ),
        CurriculumUnit(
            "s4_u41", 41, CourseSection.SECTION_4, "Dative Prepositions",
            "mit, nach, aus, zu, von, bei, seit + dem/der/den (+ -n in plural)",
            "'Mit dem Bus', 'zu Hause', and 'bei meiner Familie' are high-frequency dative chunks.",
            listOf("mit dem", "zu hause", "nach hause", "bei", "seit", "von")
        ),
        CurriculumUnit(
            "s4_u42", 42, CourseSection.SECTION_4, "Two-Way Prepositions",
            "in, auf, an, unter, neben: Wo? (Dative) vs. Wohin? (Accusative)",
            "Static location takes Dative ('im Park'); movement into a place takes Accusative ('in den Park').",
            listOf("auf", "unter", "neben", "zwischen", "wohin", "im park", "in den park")
        ),
        CurriculumUnit(
            "s4_u43", 43, CourseSection.SECTION_4, "Giving Reasons with 'weil'",
            "weil sends the conjugated verb to the end vs. denn/aber keeping normal order",
            "Pause slightly before 'weil' and hold the verb until the very end of the clause.",
            listOf("weil", "denn", "aber", "deshalb", "warum")
        ),
        CurriculumUnit(
            "s4_u44", 44, CourseSection.SECTION_4, "Comparisons & Preferences",
            "schneller als, genauso gut wie, besser, lieber, am liebsten",
            "Use 'als' for unequal comparisons and 'wie' for equal ones.",
            listOf("besser", "lieber", "am liebsten", "genauso wie", "schneller als")
        ),
        CurriculumUnit(
            "s4_u45", 45, CourseSection.SECTION_4, "Appointments & Rescheduling",
            "Hätten Sie Zeit?, am Samstag klappt es nicht, verschieben, absagen",
            "Germans appreciate early notice when rescheduling a 'Termin'.",
            listOf("hätten sie zeit", "klappt es nicht", "verschieben", "absagen", "vereinbaren")
        ),
        CurriculumUnit(
            "s4_u46", 46, CourseSection.SECTION_4, "Apartment & Landlord Calls",
            "Die Heizung geht nicht, Miete, Kaution, Nachbarn, reparieren, Ruhezeit",
            "Strict quiet hours ('Ruhezeit') apply at night and throughout Sundays.",
            listOf("heizung", "miete", "kaution", "nachbarn", "reparieren", "ruhezeit")
        ),
        CurriculumUnit(
            "s4_u47", 47, CourseSection.SECTION_4, "Travel Delays & Complaints",
            "Verspätung, Anschluss verpasst, umbuchen, sich beschweren, Erstattung",
            "Staying calm and stating exact train numbers speeds up DB service counter help.",
            listOf("verspätung", "anschluss", "umbuchen", "beschweren", "erstattung")
        ),
        CurriculumUnit(
            "s4_u48", 48, CourseSection.SECTION_4, "Work & Reflexive Verbs",
            "sich freuen, sich ärgern, sich treffen, sich beeilen, Feierabend, Überstunden",
            "'Feierabend' marks the daily transition from work to personal free time.",
            listOf("sich freuen", "sich ärgern", "sich beeilen", "feierabend", "überstunden")
        ),

        // ==================== SECTION 5: B1 FLUENCY (Units 49-60) ====================
        CurriculumUnit(
            "s5_u49", 49, CourseSection.SECTION_5, "Opinions & 'dass'-Clauses",
            "Ich finde, dass..., Ich glaube, dass..., Meiner Meinung nach...",
            "'dass' kicks the conjugated verb to the end, letting you express nuanced opinions.",
            listOf("dass", "ich finde", "ich glaube", "meiner meinung nach")
        ),
        CurriculumUnit(
            "s5_u50", 50, CourseSection.SECTION_5, "Polite Konjunktiv II",
            "würde, könnte, hätte, wäre + polite requests and soft suggestions",
            "'Könnten Sie mir helfen?' sounds much more natural and polite than a direct command.",
            listOf("würde", "könnte", "hätte", "wäre", "könnten sie")
        ),
        CurriculumUnit(
            "s5_u51", 51, CourseSection.SECTION_5, "Hypothetical Wishes (wenn)",
            "Wenn ich mehr Zeit hätte, würde ich..., falls, sonst",
            "When the 'wenn' clause comes first, the main clause starts immediately with its verb.",
            listOf("wenn", "falls", "sonst", "würde ich")
        ),
        CurriculumUnit(
            "s5_u52", 52, CourseSection.SECTION_5, "Contrast: obwohl & trotzdem",
            "obwohl (verb at end) vs. trotzdem/deshalb (verb in position 2)",
            "'obwohl' is a subordinate conjunction; 'trotzdem' and 'deshalb' act like adverbs.",
            listOf("obwohl", "trotzdem", "deshalb", "jedoch")
        ),
        CurriculumUnit(
            "s5_u53", 53, CourseSection.SECTION_5, "Relative Clauses (Nominative/Accusative)",
            "der Mann, der..., die Frau, die..., das Buch, das..., den ich kenne",
            "Relative pronouns agree in gender/number with the noun and in case with their own clause.",
            listOf("den ich kenne", "die ich kenne", "das ich kenne", "welcher")
        ),
        CurriculumUnit(
            "s5_u54", 54, CourseSection.SECTION_5, "Infinitive Clauses (um...zu / ohne...zu)",
            "Ich lerne Deutsch, um in Berlin zu arbeiten, statt...zu, vergessen zu",
            "Use 'um ... zu' to express purpose ('in order to') when both clauses share the same subject.",
            listOf("um zu", "ohne zu", "statt zu", "vergessen zu")
        ),
        CurriculumUnit(
            "s5_u55", 55, CourseSection.SECTION_5, "Past Storytelling (Präteritum & als/wenn)",
            "als (one-time past) vs. wenn (repeated/future), nachdem, bevor, während",
            "Use 'als' for single completed past events: 'Als ich ein Kind war...'.",
            listOf("als", "nachdem", "bevor", "während", "früher")
        ),
        CurriculumUnit(
            "s5_u56", 56, CourseSection.SECTION_5, "Job Interviews & Career",
            "Bewerbung, Stärken, Schwächen, Erfahrung, Teamarbeit, Gehaltsvorstellung",
            "Use clear concrete examples and formal 'Sie' throughout German interviews.",
            listOf("bewerbung", "stärken", "schwächen", "erfahrung", "teamarbeit")
        ),
        CurriculumUnit(
            "s5_u57", 57, CourseSection.SECTION_5, "Technology & Modern Life",
            "einerseits ... andererseits, Vor- und Nachteile, Datenschutz, künstliche Intelligenz",
            "Privacy ('Datenschutz') is a major cultural and everyday topic in Germany.",
            listOf("einerseits", "andererseits", "vorteile", "nachteile", "datenschutz")
        ),
        CurriculumUnit(
            "s5_u58", 58, CourseSection.SECTION_5, "Passive Voice Basics",
            "wird gemacht, wurde gebaut, kann repariert werden (Vorgangspassiv)",
            "Passive shifts focus from who did the action to the process or result itself.",
            listOf("wird gemacht", "wurde gebaut", "repariert werden", "geöffnet")
        ),
        CurriculumUnit(
            "s5_u59", 59, CourseSection.SECTION_5, "German Office & Bank Calls",
            "Anmeldung, Konto eröffnen, Formular, Unterlagen, nachfragen, Bescheid geben",
            "Keep customer numbers ('Kundennummer') ready before calling German offices or banks.",
            listOf("anmeldung", "konto", "formular", "unterlagen", "nachfragen", "bescheid geben")
        ),
        CurriculumUnit(
            "s5_u60", 60, CourseSection.SECTION_5, "Goethe B1 Fluency Capstone",
            "Spontaneous B1 discussion: plan an event, explain an opinion & handle follow-ups",
            "True B1 fluency means paraphrasing smoothly when an exact word slips your mind.",
            emptyList()
        )
    )

    fun buildKnownLookupSet(allWords: List<VocabWord>): Set<String> {
        val set = HashSet<String>()
        val articles = setOf("der", "die", "das", "ein", "eine")
        for (w in allWords) {
            if (!w.isKnown) continue
            val clean = normalizeRaw(w.german)
            if (clean.isEmpty()) continue
            set.add(clean)
            val parts = clean.split(" ").filter { it.isNotEmpty() }
            if (parts.size == 2 && parts[0] in articles && parts[1] != "ist") {
                set.add(parts[1])
            }
        }
        return set
    }

    fun normalizeRaw(raw: String): String =
        raw.trim()
            .lowercase()
            .replace(Regex("[?!.,]"), "")
            .replace(Regex("\\s+"), " ")

    fun keywordCoverage(unit: CurriculumUnit, knownLookup: Set<String>): Pair<Int, Int> {
        if (unit.keywords.isEmpty()) return 0 to 0
        var matched = 0
        for (kw in unit.keywords) {
            val cleanKw = normalizeRaw(kw)
            if (cleanKw in knownLookup) {
                matched++
            }
        }
        return matched to unit.keywords.size
    }

    fun unlearnedKeywords(unit: CurriculumUnit, knownLookup: Set<String>): List<String> =
        unit.keywords.filter { normalizeRaw(it) !in knownLookup }

    fun pickNextPlan(
        progressMap: Map<String, UnitProgress>,
        allWords: List<VocabWord>,
        checkpoint: SessionCheckpoint?,
        nowMs: Long = System.currentTimeMillis()
    ): BackgroundPlan {
        val currentUnit = units.firstOrNull { unit ->
            val p = progressMap[unit.id]
            p == null || !p.isUnitMastered
        } ?: units.last()

        val progress = progressMap[currentUnit.id] ?: UnitProgress(unitId = currentUnit.id)
        val lesson = progress.currentLesson

        val knownLookup = buildKnownLookupSet(allWords)
        val unlearned = unlearnedKeywords(currentUnit, knownLookup)

        val unitWords = allWords.filter { it.unitId == currentUnit.id }
        val dueWords = allWords
            .filter { it.isDue(nowMs) }
            .sortedBy { it.recallProbability(nowMs) }

        val weakReviewWords = (
            unitWords.filter { it.isWeak || it.isDue(nowMs) } +
                dueWords
            ).distinctBy { it.german.lowercase() }

        val learningWords = allWords
            .filter { it.isLearning }
            .sortedBy { it.halfLifeHours }

        val knownWords = allWords
            .filter { it.isKnown }
            .sortedByDescending { it.halfLifeHours }

        val activeCheckpoint = checkpoint?.takeIf {
            it.unitId == currentUnit.id &&
                it.lessonStep == lesson.stepNumber &&
                (it.lastSummary.isNotBlank() || it.recentExchanges.isNotEmpty())
        }

        return BackgroundPlan(
            unit = currentUnit,
            lesson = lesson,
            progress = progress,
            unitWords = unitWords.take(20),
            unlearnedUnitKeywords = unlearned,
            weakReviewWords = weakReviewWords.take(10),
            learningWords = learningWords.take(12),
            dueWords = dueWords.take(8),
            knownWords = knownWords.take(300),
            checkpoint = activeCheckpoint
        )
    }
}
