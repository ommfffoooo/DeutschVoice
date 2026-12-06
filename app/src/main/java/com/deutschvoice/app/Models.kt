package com.deutschvoice.app

enum class CefrStage(
    val code: String,
    val title: String,
    val ratioNote: String,
    val germanSpeechRate: Float
) {
    A0("A0", "Absolute Zero", "85% English · 15% German", 0.72f),
    A1("A1", "Survival Basics", "60% English · 40% German", 0.78f),
    A2("A2", "Everyday Calls", "30% English · 70% German", 0.86f),
    B1("B1", "B1 Fluency", "10% English · 90% German", 0.96f)
}

enum class CallPhase {
    CONNECTING,
    SPEAKING,
    LISTENING,
    THINKING,
    MUTED
}

data class CallLesson(
    val id: String,
    val number: Int,
    val stage: CefrStage,
    val title: String,
    val goal: String,
    val tutorName: String,
    val totalSteps: Int,
    val openingCoachEnglish: String,
    val openingGerman: String,
    val openingPhonetic: String,
    val openingWordByWord: String,
    val openingTask: String,
    val syllabusPrompt: String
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
    val learnedPhrases: List<String>
)

data class CallRecord(
    val id: String,
    val lessonId: String,
    val title: String,
    val stageCode: String,
    val durationSec: Int,
    val completedSteps: Int,
    val totalSteps: Int,
    val turns: List<CallTurn>
)

object ZeroToB1Curriculum {
    val calls = listOf(
        // ==================== A0: ABSOLUTE ZERO ====================
        CallLesson(
            id = "a0_1",
            number = 1,
            stage = CefrStage.A0,
            title = "First Words & Saying Your Name",
            goal = "Say hello, 'I am', and introduce yourself from scratch",
            tutorName = "Lukas",
            totalSteps = 7,
            openingCoachEnglish = "Welcome to Call 1! You do not need to know any German yet. Let's start with just two words. In German, 'Hello, I am' is 'Hallo, ich bin'. Repeat that after me.",
            openingGerman = "Hallo, ich bin",
            openingPhonetic = "HAH-loh, ikh bin",
            openingWordByWord = "Hallo = hello | ich = I | bin = am",
            openingTask = "Repeat: Hallo, ich bin",
            syllabusPrompt = "Teach from absolute zero: 1) Hallo, ich bin (Hello, I am), 2) Ich bin [user's name], 3) danke (thank you) and bitte (please), 4) Und du? (And you?), 5) End with a 2-turn mini greeting using ONLY those words."
        ),
        CallLesson(
            id = "a0_2",
            number = 2,
            stage = CefrStage.A0,
            title = "'I Have' & 'I Would Like'",
            goal = "Build your first useful sentences with 'ich habe' and 'ich möchte'",
            tutorName = "Lukas",
            totalSteps = 7,
            openingCoachEnglish = "Great to hear you! Today you will learn how to say 'I would like'. In German, one single word—'möchte'—means 'would like'. So 'I would like' is 'Ich möchte'. Repeat after me.",
            openingGerman = "Ich möchte",
            openingPhonetic = "ikh MUKH-tuh",
            openingWordByWord = "ich = I | möchte = would like",
            openingTask = "Repeat: Ich möchte",
            syllabusPrompt = "Teach step-by-step: 1) ich möchte (I would like), 2) Kaffee / Wasser + bitte, 3) Ich möchte Kaffee, bitte, 4) ich habe (I have) + Zeit (time) / Hunger (hunger), 5) Mini 2-turn practice mixing ich möchte and ich habe."
        ),
        CallLesson(
            id = "a0_3",
            number = 3,
            stage = CefrStage.A0,
            title = "Yes, No, 'Not' & Survival Help",
            goal = "Say 'I don't understand', 'slowly please', and negate sentences",
            tutorName = "Anna",
            totalSteps = 7,
            openingCoachEnglish = "Hi! Before we learn harder sentences, let's learn how to stop someone when they talk too fast. 'I understand' is 'ich verstehe'. To make it negative, put 'nicht' at the end: 'Ich verstehe nicht'. Try saying it.",
            openingGerman = "Ich verstehe nicht",
            openingPhonetic = "ikh fer-SHTAY-uh nikht",
            openingWordByWord = "ich = I | verstehe = understand | nicht = not",
            openingTask = "Repeat: Ich verstehe nicht",
            syllabusPrompt = "Teach step-by-step: 1) Ich verstehe nicht (I don't understand), 2) Langsam, bitte (Slowly, please), 3) ja / nein, 4) kein vs nicht in plain English (kein = 'no/zero' before a noun, like 'Ich habe keine Zeit'), 5) Short survival practice."
        ),
        CallLesson(
            id = "a0_4",
            number = 4,
            stage = CefrStage.A0,
            title = "5 Question Words (Who, What, Where)",
            goal = "Ask simple questions using 'wie', 'wo', 'was', and 'wer'",
            tutorName = "Anna",
            totalSteps = 8,
            openingCoachEnglish = "Today you will learn to ask questions. Almost every German question word starts with W, like 'Wo' for 'Where'. To ask 'Where is the coffee?', say 'Wo ist der Kaffee?'. Try repeating that.",
            openingGerman = "Wo ist der Kaffee?",
            openingPhonetic = "voh ist dair KAF-eh?",
            openingWordByWord = "Wo = where | ist = is | der Kaffee = the coffee",
            openingTask = "Repeat: Wo ist der Kaffee?",
            syllabusPrompt = "Teach step-by-step: 1) Wo ist...? (Where is), 2) Wie heißt du? (What is your name?), 3) Was ist das? (What is that?), 4) Wie geht es dir? (How are you?) + Mir geht es gut, 5) Mini Q&A call."
        ),

        // ==================== A1: SURVIVAL BASICS ====================
        CallLesson(
            id = "a1_5",
            number = 5,
            stage = CefrStage.A1,
            title = "Café & Food Ordering (der/die/das)",
            goal = "Order food & drinks naturally and understand 'ein' vs 'einen'",
            tutorName = "Anna",
            totalSteps = 8,
            openingCoachEnglish = "Welcome to A1! Here is one tiny German trick: for 'der' words like Kaffee, 'a' changes from 'ein' to 'einen' after 'ich möchte'. Say 'I would like a coffee, please.'",
            openingGerman = "Ich möchte einen Kaffee, bitte.",
            openingPhonetic = "ikh MUKH-tuh EYE-nen KAF-eh, BIT-tuh",
            openingWordByWord = "Ich möchte = I would like | einen Kaffee = a coffee | bitte = please",
            openingTask = "Say: Ich möchte einen Kaffee, bitte.",
            syllabusPrompt = "Guide the learner through ordering at a café: 1) einen Kaffee / ein Wasser / ein Brot, 2) Noch etwas? (Anything else?), 3) Zahlen, bitte (The bill, please), 4) Run a guided 3-turn café order where you prompt them in English if needed."
        ),
        CallLesson(
            id = "a1_6",
            number = 6,
            stage = CefrStage.A1,
            title = "Numbers, Prices & Paying",
            goal = "Ask how much things cost and pay by card or cash",
            tutorName = "Clara",
            totalSteps = 8,
            openingCoachEnglish = "Let's practice shopping! To ask 'How much does that cost?', German literally says 'How much costs that?': 'Wie viel kostet das?'. Try asking me.",
            openingGerman = "Wie viel kostet das?",
            openingPhonetic = "vee feel KOS-tet dahs?",
            openingWordByWord = "Wie viel = how much | kostet = costs | das = that",
            openingTask = "Ask: Wie viel kostet das?",
            syllabusPrompt = "Teach and drill: 1) Wie viel kostet das?, 2) Simple numbers (fünf, zehn, zwanzig Euro), 3) Kann ich mit Karte zahlen? (Can I pay by card?), 4) Das ist zu teuer (That is too expensive), 5) Mini shop call."
        ),
        CallLesson(
            id = "a1_7",
            number = 7,
            stage = CefrStage.A1,
            title = "Can, Must & Want (Verb-at-the-End Rule)",
            goal = "Master German's #1 sentence rule using 'kann', 'muss', and 'will'",
            tutorName = "Max",
            totalSteps = 8,
            openingCoachEnglish = "This rule unlocks hundreds of sentences: when you use 'kann' (can) or 'muss' (must), the second action verb jumps to the VERY END. So 'I can speak German' becomes 'I can German speak': 'Ich kann Deutsch sprechen.' Try it!",
            openingGerman = "Ich kann Deutsch sprechen.",
            openingPhonetic = "ikh kahn doych SHPRE-khen",
            openingWordByWord = "Ich kann = I can | Deutsch = German | sprechen = speak (at the end)",
            openingTask = "Say: Ich kann Deutsch sprechen.",
            syllabusPrompt = "Teach and practice the modal verb bracket: 1) Ich kann ... sprechen/helfen, 2) Ich muss heute arbeiten (I must work today), 3) Ich will Deutsch lernen (I want to learn German), 4) Können Sie helfen?, 5) Mix them in short English-to-German prompts."
        ),
        CallLesson(
            id = "a1_8",
            number = 8,
            stage = CefrStage.A1,
            title = "Daily Routine & Verb-Second Rule",
            goal = "Talk about your morning, work, and evening using 'Heute' & 'Morgen'",
            tutorName = "Max",
            totalSteps = 8,
            openingCoachEnglish = "In German, the main verb is ALWAYS the second piece of the sentence. If you start with 'Heute' (Today), the verb comes right after it: 'Heute arbeite ich' (Today work I). Try saying that!",
            openingGerman = "Heute arbeite ich.",
            openingPhonetic = "HOY-tuh AR-by-tuh ikh",
            openingWordByWord = "Heute = today | arbeite = work (2nd!) | ich = I",
            openingTask = "Say: Heute arbeite ich.",
            syllabusPrompt = "Teach and practice: 1) Heute arbeite ich / Morgen lerne ich Deutsch, 2) Time expressions: um 8 Uhr (at 8), am Abend (in the evening), 3) Ich fahre zur Arbeit / Ich gehe ins Fitnessstudio, 4) Guided chat about the user's daily schedule."
        ),

        // ==================== A2: EVERYDAY CALLS ====================
        CallLesson(
            id = "a2_9",
            number = 9,
            stage = CefrStage.A2,
            title = "Talking About Yesterday (Past Tense)",
            goal = "Describe what you did yesterday using 'habe ... gemacht' & 'bin ... gegangen'",
            tutorName = "Lukas",
            totalSteps = 8,
            openingCoachEnglish = "Welcome to A2! To talk about the past in spoken German, use 'ich habe' + the action word with 'ge-' at the end. Let's try: 'Gestern habe ich gearbeitet.' (Yesterday I worked.)",
            openingGerman = "Gestern habe ich gearbeitet.",
            openingPhonetic = "GES-tern HAH-buh ikh geh-AR-by-tet",
            openingWordByWord = "Gestern = yesterday | habe ich = have I | gearbeitet = worked",
            openingTask = "Repeat or tell me what you did yesterday",
            syllabusPrompt = "A2 call (mostly German, short English coaching only when needed): Practice Perfekt tense with 'habe gearbeitet/gegessen/gelernt/gesehen' and movement with 'bin gegangen/gefahren', plus 'ich war' (I was). Ask the user what they did yesterday."
        ),
        CallLesson(
            id = "a2_10",
            number = 10,
            stage = CefrStage.A2,
            title = "Giving Reasons with 'weil' & 'aber'",
            goal = "Connect two ideas naturally and explain WHY you do things",
            tutorName = "Mia",
            totalSteps = 8,
            openingCoachEnglish = "To sound beyond A1, connect your sentences with 'weil' (because). One rule: 'weil' pushes the verb to the very end. Listen: 'Ich lerne Deutsch, weil ich in Deutschland arbeiten will.'",
            openingGerman = "Warum lernst du Deutsch?",
            openingPhonetic = "vah-ROOM lernst doo doych?",
            openingWordByWord = "Warum = why | lernst du = are you learning | Deutsch = German",
            openingTask = "Answer using 'weil...' (verb at the end!)",
            syllabusPrompt = "A2 call focused on connecting sentences with 'weil' (verb to end), 'aber' (normal order), and 'und/oder'. Ask simple real-life 'Warum...?' questions about learning German, work, and hobbies. Gently fix verb order after 'weil'."
        ),
        CallLesson(
            id = "a2_11",
            number = 11,
            stage = CefrStage.A2,
            title = "Directions, Transport & Problems",
            goal = "Handle trains, street directions, and asking for help on a trip",
            tutorName = "Jonas",
            totalSteps = 8,
            openingCoachEnglish = "Imagine you just arrived in Berlin and need to find the train station. I am a local on the street. Ask me how to get there!",
            openingGerman = "Hallo! Suchen Sie etwas? Kann ich helfen?",
            openingPhonetic = "HAH-loh! ZOO-khen zee ET-vas? kahn ikh HEL-fen?",
            openingWordByWord = "Suchen Sie = are you looking for | etwas = something | Kann ich helfen = can I help",
            openingTask = "Ask for the train station or a hotel in German",
            syllabusPrompt = "A2 real-life call: User is traveling in Germany. Practice asking directions (Wo ist..., links, rechts, geradeaus, mit dem Bus/Zug) and handling a small issue (missing a train or finding an address). Keep German clear and A2-level."
        ),
        CallLesson(
            id = "a2_12",
            number = 12,
            stage = CefrStage.A2,
            title = "Making Plans & Phone Appointments",
            goal = "Invite a friend out or book an appointment by phone",
            tutorName = "Mia",
            totalSteps = 8,
            openingCoachEnglish = "Let's practice a real phone call making weekend plans. Answer in German and suggest a day or time!",
            openingGerman = "Hey! Hast du am Wochenende Zeit? Wollen wir etwas machen?",
            openingPhonetic = "hey! hahst doo ahm VOKH-en-en-duh tsyt? VOL-len veer ET-vas MAKH-en?",
            openingWordByWord = "Hast du Zeit = do you have time | am Wochenende = on the weekend | Wollen wir = shall we",
            openingTask = "Reply in German: say when you are free and suggest an activity",
            syllabusPrompt = "A2 call making plans (day, time, place, agreeing or suggesting another time like 'Am Samstag kann ich nicht, aber am Sonntag habe ich Zeit'). Keep replies natural and short."
        ),

        // ==================== B1: FLUENCY CALLS ====================
        CallLesson(
            id = "b1_13",
            number = 13,
            stage = CefrStage.B1,
            title = "Giving Opinions ('Ich finde, dass...')",
            goal = "Share opinions, agree, and disagree smoothly using 'dass'",
            tutorName = "Lukas",
            totalSteps = 8,
            openingCoachEnglish = "Welcome to B1! From here on, we speak almost entirely in German. Try starting your answer with 'Ich finde, dass...' (verb at the end) or 'Meiner Meinung nach...'.",
            openingGerman = "Was findest du besser: im Büro arbeiten oder im Homeoffice? Warum?",
            openingPhonetic = "vas FIN-dest doo BES-ser: im boo-ROH AR-by-ten OH-der im HOHM-of-fis?",
            openingWordByWord = "Was findest du besser = what do you find better | im Büro = in the office",
            openingTask = "Give your opinion in German with a reason",
            syllabusPrompt = "B1 conversation call (90% German). Discuss everyday debate topics (office vs remote work, city vs quiet life, smartphones). Encourage connectors: 'Ich finde, dass...', 'Meiner Meinung nach...', 'einerseits / andererseits'. Only switch to English briefly if correcting an important B1 grammar mistake."
        ),
        CallLesson(
            id = "b1_14",
            number = 14,
            stage = CefrStage.B1,
            title = "Career, Work & Job Interview",
            goal = "Talk clearly about your job, skills, and future plans in German",
            tutorName = "Clara",
            totalSteps = 8,
            openingCoachEnglish = "B1 Career Call! Practice explaining what you do, what you enjoy, and what skills you are building.",
            openingGerman = "Guten Tag! Erzählen Sie mir bitte kurz etwas über sich und Ihre aktuelle Arbeit.",
            openingPhonetic = "GOO-ten tahk! er-TSAY-len zee meer BIT-tuh koorts ET-vas OO-ber zikh...",
            openingWordByWord = "Erzählen Sie mir = tell me | kurz = briefly | aktuelle Arbeit = current work",
            openingTask = "Introduce your work, skills, or career goals in German",
            syllabusPrompt = "B1 polite 'Sie' job-chat / interview call. Ask about current work, daily tasks, strengths, and why they are learning German/tech skills. Gently upgrade phrasing to natural B1 German in `better_german`."
        ),
        CallLesson(
            id = "b1_15",
            number = 15,
            stage = CefrStage.B1,
            title = "Storytelling with 'wenn' & 'obwohl'",
            goal = "Tell short stories and express conditions ('if') and contrast ('although')",
            tutorName = "Max",
            totalSteps = 8,
            openingCoachEnglish = "B1 Fluency builders: try using 'wenn' (if/when) or 'obwohl' (although)—both send the verb to the end.",
            openingGerman = "Wenn du nächste Woche drei Tage frei hättest, was würdest du machen?",
            openingPhonetic = "ven doo NAYKH-stuh VOKH-uh dry TAH-guh fry HET-test, vas VOOR-dest doo MAKH-en?",
            openingWordByWord = "Wenn du ... frei hättest = if you had free | was würdest du machen = what would you do",
            openingTask = "Answer using 'Wenn...' or 'Ich würde...'",
            syllabusPrompt = "B1 natural call practicing hypothetical/storytelling language: 'wenn', 'obwohl', 'deshalb', 'trotzdem', and 'ich würde gern...'. Keep the conversation engaging and human."
        ),
        CallLesson(
            id = "b1_16",
            number = 16,
            stage = CefrStage.B1,
            title = "B1 Graduation Call (Real Conversation)",
            goal = "Hold a full spontaneous B1 German call on life, goals & travel",
            tutorName = "Lukas",
            totalSteps = 10,
            openingCoachEnglish = "Final milestone! A real, natural B1 phone call. Speak freely—I will keep the conversation moving and save detailed polish notes for your review.",
            openingGerman = "Hallo! Schön, mal wieder mit dir zu telefonieren. Was gibt es Neues bei dir?",
            openingPhonetic = "HAH-loh! shuhn, mahl VEE-der mit deer tsoo teh-leh-foh-NEE-ren. vas gipt es NOY-es by deer?",
            openingWordByWord = "Schön ... zu telefonieren = nice to talk on the phone | Was gibt es Neues = what's new",
            openingTask = "Chat freely in German about what's new in your life",
            syllabusPrompt = "Full natural B1 graduation call in German. Flow naturally between daily life, goals, travel, and opinions. Use authentic B1 phrasing, follow up on what the user actually says, and give sharp upgrade tips in `better_german`."
        )
    )

    fun customCall(topic: String, stage: CefrStage): CallLesson {
        val clean = topic.trim()
        val openingEn = when (stage) {
            CefrStage.A0 -> "Custom Zero-Level Call on '$clean'! I will teach you one small phrase at a time in simple English. Let's start with a quick greeting: 'Hallo, ich bin bereit.' (Hello, I am ready.)"
            CefrStage.A1 -> "Custom A1 Call on '$clean'. I will guide you in English whenever you need help. Ready to begin?"
            CefrStage.A2 -> "Custom A2 Call on '$clean'. We will speak mostly German with quick English help if you get stuck."
            CefrStage.B1 -> "Custom B1 Call on '$clean'. Let's speak naturally in German!"
        }
        val openingDe = when (stage) {
            CefrStage.A0 -> "Hallo, ich bin bereit."
            CefrStage.A1 -> "Hallo! Wir sprechen heute über $clean. Bist du bereit?"
            CefrStage.A2 -> "Hallo! Lass uns über $clean sprechen. Was denkst du darüber?"
            CefrStage.B1 -> "Hallo! Spannendes Thema heute: $clean. Erzähl mal, wie siehst du das?"
        }
        val openingPh = when (stage) {
            CefrStage.A0 -> "HAH-loh, ikh bin beh-RYT"
            CefrStage.A1 -> "HAH-loh! veer SHPRE-khen HOY-tuh OO-ber $clean. bist doo beh-RYT?"
            else -> ""
        }
        return CallLesson(
            id = "custom_${System.currentTimeMillis()}",
            number = 0,
            stage = stage,
            title = clean,
            goal = "Custom ${stage.code} voice call",
            tutorName = "Lukas",
            totalSteps = 8,
            openingCoachEnglish = openingEn,
            openingGerman = openingDe,
            openingPhonetic = openingPh,
            openingWordByWord = if (stage == CefrStage.A0) "Hallo = hello | ich bin = I am | bereit = ready" else "",
            openingTask = if (stage == CefrStage.A0) "Repeat: Hallo, ich bin bereit." else "Respond in German or ask in English",
            syllabusPrompt = "Custom voice call at level ${stage.code} (${stage.title}) about: $clean. Teach and converse strictly matching the ${stage.code} level."
        )
    }
}
