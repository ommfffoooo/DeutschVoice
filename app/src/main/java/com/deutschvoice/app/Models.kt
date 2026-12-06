package com.deutschvoice.app

enum class CallMode(val label: String) {
    GUIDED("A1 Guided"),
    IMMERSION("Pure German")
}

enum class SubtitleMode(val label: String) {
    BOTH("CC: DE+EN"),
    GERMAN_ONLY("CC: DE"),
    HIDDEN("CC: Off")
}

enum class CallPhase {
    CONNECTING,
    SPEAKING,
    LISTENING,
    THINKING,
    MUTED
}

data class CallScenario(
    val id: String,
    val title: String,
    val subtitle: String,
    val tutorName: String,
    val openingGerman: String,
    val openingEnglish: String,
    val openingPhonetic: String,
    val openingHints: List<String>,
    val contextPrompt: String
)

data class CallTurn(
    val isUser: Boolean,
    val german: String,
    val english: String = "",
    val phonetic: String = "",
    val betterGerman: String = "",
    val coachTip: String = ""
)

data class CallAiResponse(
    val heardTranscript: String,
    val replyGerman: String,
    val replyEnglish: String,
    val replyPhonetic: String,
    val betterGerman: String,
    val coachTip: String,
    val suggestedReplies: List<String>,
    val newWords: List<String>
)

data class CallRecord(
    val id: String,
    val scenarioTitle: String,
    val durationSec: Int,
    val timestamp: Long,
    val turns: List<CallTurn>
)

object CallScenarios {
    val presets = listOf(
        CallScenario(
            id = "daily",
            title = "Daily Check-In",
            subtitle = "Casual call with Lukas about your day, food & plans",
            tutorName = "Lukas",
            openingGerman = "Hallo! Wie geht es dir heute?",
            openingEnglish = "Hello! How are you today?",
            openingPhonetic = "HAH-loh! vee gayt es deer HOY-tuh?",
            openingHints = listOf(
                "Mir geht es gut, danke. (meer gayt es goot, DAHN-kuh)",
                "Ich bin ein bisschen müde. (ikh bin eyn BIS-khen MOO-duh)"
            ),
            contextPrompt = "Friendly daily catch-up call between friends. Talk simply about how the day is going, work/study, food, or evening plans."
        ),
        CallScenario(
            id = "cafe",
            title = "Berlin Café Order",
            subtitle = "Order drinks, snacks & pay politely with Anna",
            tutorName = "Anna",
            openingGerman = "Hallo! Was möchten Sie heute trinken?",
            openingEnglish = "Hello! What would you like to drink today?",
            openingPhonetic = "HAH-loh! vas MUKH-ten zee HOY-tuh TRIN-ken?",
            openingHints = listOf(
                "Ich möchte einen Kaffee, bitte. (ikh MUKH-tuh EYE-nen KAF-eh, BIT-tuh)",
                "Ein Wasser, bitte. (eyn VAS-ser, BIT-tuh)"
            ),
            contextPrompt = "You are a friendly café barista in Berlin taking the caller's order, asking if they want anything to eat, and handling payment."
        ),
        CallScenario(
            id = "intro",
            title = "Meet Someone New",
            subtitle = "Introduce yourself, your job & hobbies with Mia",
            tutorName = "Mia",
            openingGerman = "Hi! Ich bin Mia. Wie heißt du?",
            openingEnglish = "Hi! I'm Mia. What is your name?",
            openingPhonetic = "hy! ikh bin MEE-ah. vee hyst doo?",
            openingHints = listOf(
                "Hallo Mia, ich heiße ... (HAH-loh MEE-ah, ikh HY-suh ...)",
                "Ich komme aus Indien. (ikh KOM-muh ows IN-dee-en)"
            ),
            contextPrompt = "Warm first conversation meeting a new friend. Ask simple A1 questions about name, city, work, and hobbies."
        ),
        CallScenario(
            id = "directions",
            title = "Asking Directions",
            subtitle = "Find the train station or hotel with Jonas",
            tutorName = "Jonas",
            openingGerman = "Hallo! Kann ich Ihnen helfen?",
            openingEnglish = "Hello! Can I help you?",
            openingPhonetic = "HAH-loh! kahn ikh EE-nen HEL-fen?",
            openingHints = listOf(
                "Wo ist der Bahnhof, bitte? (voh ist dair BAHN-hohf, BIT-tuh?)",
                "Können Sie langsam sprechen? (KUH-nen zee LAHNG-zahm SHPRE-khen?)"
            ),
            contextPrompt = "You are a helpful local on the street in Munich giving simple directions (links, rechts, geradeaus) to the caller."
        ),
        CallScenario(
            id = "shopping",
            title = "Shop & Prices",
            subtitle = "Ask prices, sizes & pay by card with Clara",
            tutorName = "Clara",
            openingGerman = "Guten Tag! Suchen Sie etwas Bestimmtes?",
            openingEnglish = "Good day! Are you looking for something specific?",
            openingPhonetic = "GOO-ten tahk! ZOO-khen zee ET-vas beh-SHTIM-tes?",
            openingHints = listOf(
                "Wie viel kostet das? (vee feel KOS-tet dahs?)",
                "Kann ich mit Karte zahlen? (kahn ikh mit KAR-tuh TSAH-len?)"
            ),
            contextPrompt = "You are a polite shop clerk helping an A1 customer ask about items, prices, and paying."
        ),
        CallScenario(
            id = "work",
            title = "Quick Work Chat",
            subtitle = "Talk about work, tech & daily routine with Max",
            tutorName = "Max",
            openingGerman = "Hey! Wie läuft die Arbeit heute?",
            openingEnglish = "Hey! How is work going today?",
            openingPhonetic = "hey! vee loyft dee AR-byt HOY-tuh?",
            openingHints = listOf(
                "Es ist gut, aber viel Arbeit. (es ist goot, AH-ber feel AR-byt)",
                "Ich arbeite am Computer. (ikh AR-by-tuh ahm kom-PYOO-ter)"
            ),
            contextPrompt = "Casual friendly call with a coworker chatting simply about work, commute, coffee breaks, and weekend plans."
        )
    )

    fun custom(topic: String): CallScenario {
        val clean = topic.trim()
        return CallScenario(
            id = "custom_${System.currentTimeMillis()}",
            title = clean,
            subtitle = "Custom live voice call",
            tutorName = "Lukas",
            openingGerman = "Hallo! Lass uns über $clean sprechen. Bereit?",
            openingEnglish = "Hello! Let's talk about $clean. Ready?",
            openingPhonetic = "HAH-loh! lahs oons OO-ber $clean SHPRE-khen. beh-RYT?",
            openingHints = listOf(
                "Ja, ich bin bereit! (yah, ikh bin beh-RYT!)",
                "Bitte sprich langsam. (BIT-tuh shprikh LAHNG-zahm)"
            ),
            contextPrompt = "Live voice call centered on this topic requested by the user: $clean. Keep vocabulary at A1 beginner level."
        )
    }
}
