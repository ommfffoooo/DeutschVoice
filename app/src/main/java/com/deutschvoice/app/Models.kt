package com.deutschvoice.app

data class VocabItem(
    val article: String,
    val word: String,
    val en: String
)

data class DrillItem(
    val ask: String,
    val german: String,
    val phonetic: String,
    val breakdown: String
)

data class Lesson(
    val id: String,
    val title: String,
    val level: String,
    val airlearnRule: String,
    val vocab: List<VocabItem>,
    val drills: List<DrillItem>,
    val roleplay: String
)

data class CoachReply(
    val heardTranscript: String,
    val isCorrect: Boolean,
    val coachEnglish: String,
    val germanTarget: String,
    val pronunciationHint: String,
    val nextPrompt: String,
    val weakWords: List<String>
)

data class AppProgress(
    val xp: Int = 0,
    val streak: Int = 0,
    val lastDate: String = "",
    val weakWords: List<String> = emptyList(),
    val roadmapIndex: Int = 0
)

object StarterCurriculum {
    val a1Roadmap = listOf(
        "Essential Helper Verbs: want, must, should (wollen, müssen, sollen)",
        "Asking Questions: who, what, where, how, why (wer, was, wo, wie, warum)",
        "Negation: saying 'not' vs 'no/none' (nicht vs kein/keine/keinen)",
        "To Be & To Have in Daily Life (sein & haben with ich/du/er/sie)",
        "Numbers, Prices & Paying at a Shop (Wie viel kostet das?)",
        "Telling Time, Days & Making Plans (Wann? Um 8 Uhr, am Montag)",
        "Verb Always Second: Starting Sentences with Today/Tomorrow (Heute/Morgen)",
        "Talking About Yourself, Job & Family (Ich bin, Ich arbeite, Ich habe)",
        "Accusative Case Made Simple: When 'der' becomes 'den' and 'ein' becomes 'einen'",
        "Daily Routine with Separable Verbs (aufstehen, einkaufen, anrufen)",
        "Asking for Directions & Getting Around Town (Wo ist...? links, rechts, geradeaus)",
        "Simple Past Conversations with 'war' and 'hatte' (I was / I had)"
    )

    val baseLessons = listOf(
        Lesson(
            id = "day1",
            title = "Day 1: Saying 'I would like' (ich möchte)",
            level = "A0-A1",
            airlearnRule = "In German, you don't need separate words for 'would' and 'like'. One single word—'möchte' (MUKH-tuh)—means 'would like'. Combine it with 'ich' (I) to get 'ich möchte'. Masculine 'ein' changes to 'einen' after it (einen Kaffee).",
            vocab = listOf(
                VocabItem("", "ich möchte", "I would like (ikh MUKH-tuh)"),
                VocabItem("", "bitte", "please (BIT-tuh)"),
                VocabItem("der", "Kaffee", "coffee -> einen Kaffee (EYE-nen KAF-eh)"),
                VocabItem("das", "Wasser", "water -> ein Wasser (eyn VAS-ser)")
            ),
            drills = listOf(
                DrillItem("Step 1 (Just 2 words): Repeat 'I would like' in German.", "Ich möchte", "ikh MUKH-tuh", "ich = I | möchte = would like"),
                DrillItem("Step 2 (Add the drink): Say 'a coffee, please'.", "Einen Kaffee, bitte", "EYE-nen KAF-eh, BIT-tuh", "einen = a (for 'der' words) | Kaffee = coffee | bitte = please"),
                DrillItem("Step 3 (Put it together): Say 'I would like a coffee, please.'", "Ich möchte einen Kaffee, bitte", "ikh MUKH-tuh EYE-nen KAF-eh, BIT-tuh", "Ich möchte + einen Kaffee + bitte"),
                DrillItem("Step 4 (Swap the drink): Say 'I would like a water, please.'", "Ich möchte ein Wasser, bitte", "ikh MUKH-tuh eyn VAS-ser, BIT-tuh", "Wasser is 'das', so it stays 'ein Wasser'")
            ),
            roleplay = "English-guided café practice: The tutor tells you in English what the waiter asks and gives you the German words if you get stuck."
        ),
        Lesson(
            id = "day2",
            title = "Day 2: Saying 'I can / Could you' (kann / können)",
            level = "A0-A1",
            airlearnRule = "To say 'I can', use 'ich kann' (ikh kahn). To say 'could you' politely, use 'können Sie' (KUH-nen zee). The second action verb goes to the very end of the sentence.",
            vocab = listOf(
                VocabItem("", "ich kann", "I can (ikh kahn)"),
                VocabItem("", "können Sie", "can/could you - polite (KUH-nen zee)"),
                VocabItem("", "helfen", "to help (HEL-fen)"),
                VocabItem("", "langsam", "slowly (LAHNG-zahm)")
            ),
            drills = listOf(
                DrillItem("Step 1 (Just 2 words): Repeat 'I can' in German.", "Ich kann", "ikh kahn", "ich = I | kann = can"),
                DrillItem("Step 2 (Polite ask): Repeat 'Could you help?'", "Können Sie helfen?", "KUH-nen zee HEL-fen", "Können = can/could | Sie = you (polite) | helfen = help"),
                DrillItem("Step 3 (Survival phrase): Say 'Slowly, please.'", "Langsam, bitte", "LAHNG-zahm, BIT-tuh", "langsam = slowly | bitte = please")
            ),
            roleplay = "English-guided practice: You are asking a stranger in Germany for help and asking them to speak slowly."
        )
    )
}
