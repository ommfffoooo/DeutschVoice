package com.deutschvoice.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var storage: AppStorage
    private lateinit var speaker: CallVoiceSpeaker
    private val recorder = HandsFreeCallRecorder()
    private val coach = GeminiCoach()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        storage = AppStorage(this)
        speaker = CallVoiceSpeaker(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0C0C0F),
                    surface = Color(0xFF17171C),
                    primary = Color(0xFFF4F4F6),
                    onBackground = Color(0xFFF4F4F6),
                    onSurface = Color(0xFFF4F4F6)
                )
            ) {
                DeutschZeroToB1App(
                    storage = storage,
                    speaker = speaker,
                    recorder = recorder,
                    coach = coach
                )
            }
        }
    }

    override fun onDestroy() {
        recorder.cancel()
        speaker.shutdown()
        super.onDestroy()
    }
}

private val BgDarkGrey = Color(0xFF0C0C0F)
private val TextMain = Color(0xFFF4F4F6)
private val TextMuted = Color(0xB3D4D4DA)
private val GlassBorder = Color(0x26FFFFFF)
private val GlassBorderStrong = Color(0x4DFFFFFF)
private val GlassSurfaceBrush = Brush.verticalGradient(
    listOf(Color(0x1CFFFFFF), Color(0x0AFFFFFF))
)
private val CallGreen = Color(0xFF30D158)
private val CallRed = Color(0xFFFF375F)
private val WarmAmber = Color(0xFFFED7AA)

private enum class AppScreen { PATH_LOBBY, ACTIVE_CALL, CALL_REVIEW, HISTORY }

@Composable
fun DeutschZeroToB1App(
    storage: AppStorage,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf(AppScreen.PATH_LOBBY) }
    var apiKey by remember { mutableStateOf(storage.getApiKey()) }
    var completedIds by remember { mutableStateOf(storage.loadCompletedLessonIds()) }
    var learnedPhrases by remember { mutableStateOf(storage.loadLearnedPhrases()) }
    var callHistory by remember { mutableStateOf(storage.loadCallHistory()) }

    var activeLesson by remember { mutableStateOf(ZeroToB1Curriculum.calls.first()) }
    var pendingLesson by remember { mutableStateOf<CallLesson?>(null) }
    var reviewRecord by remember { mutableStateOf<CallRecord?>(null) }
    var notice by remember { mutableStateOf("") }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val target = pendingLesson
        pendingLesson = null
        if (granted && target != null) {
            activeLesson = target
            screen = AppScreen.ACTIVE_CALL
        } else {
            notice = "Microphone permission is required for voice calls."
        }
    }

    fun startCall(lesson: CallLesson) {
        if (apiKey.isBlank()) {
            notice = "Save your Gemini API key first."
            return
        }
        notice = ""
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            activeLesson = lesson
            screen = AppScreen.ACTIVE_CALL
        } else {
            pendingLesson = lesson
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDarkGrey)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x26FFFFFF), Color(0x0D9CA3AF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.14f),
                    radius = size.width * 0.72f
                ),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.5f, size.height * 0.14f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1EA1A1AA), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.78f),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.85f, size.height * 0.78f)
            )
        }

        when (screen) {
            AppScreen.PATH_LOBBY -> ZeroToB1LobbyScreen(
                apiKey = apiKey,
                onSaveApiKey = {
                    apiKey = it
                    storage.saveApiKey(it)
                    notice = "API key saved."
                },
                completedIds = completedIds,
                learnedPhrases = learnedPhrases,
                onRemovePhrase = { learnedPhrases = storage.removeLearnedPhrase(it) },
                hasHistory = callHistory.isNotEmpty(),
                onOpenHistory = { screen = AppScreen.HISTORY },
                notice = notice,
                onStartCall = { startCall(it) }
            )

            AppScreen.ACTIVE_CALL -> GuidedVoiceCallScreen(
                apiKey = apiKey,
                lesson = activeLesson,
                learnedPhrases = learnedPhrases,
                speaker = speaker,
                recorder = recorder,
                coach = coach,
                onLearnedPhrases = { phrases ->
                    if (phrases.isNotEmpty()) {
                        learnedPhrases = storage.addLearnedPhrases(phrases)
                    }
                },
                onEndCall = { durationSec, passedSteps, turns ->
                    if (passedSteps >= 4 && activeLesson.number > 0) {
                        completedIds = storage.markLessonCompleted(activeLesson.id)
                    }
                    val rec = CallRecord(
                        id = "rec_${System.currentTimeMillis()}",
                        lessonId = activeLesson.id,
                        title = activeLesson.title,
                        stageCode = activeLesson.stage.code,
                        durationSec = durationSec,
                        completedSteps = passedSteps,
                        totalSteps = activeLesson.totalSteps,
                        turns = turns
                    )
                    if (turns.size > 1) {
                        callHistory = storage.saveCallRecord(rec)
                    }
                    reviewRecord = rec
                    screen = AppScreen.CALL_REVIEW
                }
            )

            AppScreen.CALL_REVIEW -> CallReviewScreen(
                record = reviewRecord,
                speaker = speaker,
                onNextCall = {
                    val next = ZeroToB1Curriculum.calls.firstOrNull { it.id !in completedIds }
                        ?: activeLesson
                    startCall(next)
                },
                onCallAgain = { startCall(activeLesson) },
                onBackHome = { screen = AppScreen.PATH_LOBBY }
            )

            AppScreen.HISTORY -> CallHistoryScreen(
                records = callHistory,
                onSelectRecord = {
                    reviewRecord = it
                    screen = AppScreen.CALL_REVIEW
                },
                onBack = { screen = AppScreen.PATH_LOBBY }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZeroToB1LobbyScreen(
    apiKey: String,
    onSaveApiKey: (String) -> Unit,
    completedIds: Set<String>,
    learnedPhrases: List<String>,
    onRemovePhrase: (String) -> Unit,
    hasHistory: Boolean,
    onOpenHistory: () -> Unit,
    notice: String,
    onStartCall: (CallLesson) -> Unit
) {
    var showKeyDrawer by remember { mutableStateOf(apiKey.isBlank()) }
    var keyDraft by remember { mutableStateOf(apiKey) }
    var selectedStage by remember { mutableStateOf(CefrStage.A0) }
    var customTopic by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    val nextCall = ZeroToB1Curriculum.calls.firstOrNull { it.id !in completedIds }
        ?: ZeroToB1Curriculum.calls.last()
    val totalCalls = ZeroToB1Curriculum.calls.size
    val doneCount = completedIds.count { id -> ZeroToB1Curriculum.calls.any { it.id == id } }
    val currentLevelLabel = when {
        doneCount < 4 -> "A0 Absolute Zero"
        doneCount < 8 -> "A1 Survival"
        doneCount < 12 -> "A2 Everyday"
        else -> "B1 Fluency"
    }

    LaunchedEffect(nextCall.stage) {
        selectedStage = nextCall.stage
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Glass Header
        GlassPanel(
            shape = RoundedCornerShape(26.dp),
            padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x28FFFFFF))
                            .border(1.dp, GlassBorderStrong, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✦", color = Color.White, fontSize = 14.sp)
                    }
                    Spacer(Modifier.width(9.dp))
                    Column {
                        Text("DeutschVoice", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Zero → B1 Coach", color = TextMuted, fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hasHistory) GlassChip(label = "History", onClick = onOpenHistory)
                    GlassChip(
                        label = "API Key",
                        active = showKeyDrawer,
                        onClick = { showKeyDrawer = !showKeyDrawer }
                    )
                }
            }
        }

        if (showKeyDrawer) {
            GlassPanel(borderColor = GlassBorderStrong) {
                Text(
                    "GEMINI API KEY (SAVED ONLY ON YOUR PHONE)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassInput(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        placeholder = "AIza...",
                        isPassword = true,
                        modifier = Modifier.weight(1f)
                    )
                    GlassChip(
                        label = "Save",
                        active = true,
                        onClick = {
                            onSaveApiKey(keyDraft.trim())
                            showKeyDrawer = false
                        }
                    )
                }
            }
        }

        if (notice.isNotBlank()) {
            Text(notice, color = WarmAmber, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }

        // Hero Progress + Primary "Start Next Call" Card
        GlassPanel(borderColor = GlassBorderStrong) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "YOUR LEVEL: $currentLevelLabel",
                    color = WarmAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    "$doneCount / $totalCalls Calls",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (doneCount.toFloat() / totalCalls.toFloat()).coerceIn(0.03f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = CallGreen,
                trackColor = Color(0x1FFFFFFF),
                strokeCap = StrokeCap.Round
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "NEXT CALL · #${nextCall.number} (${nextCall.stage.code})",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                nextCall.title,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(nextCall.goal, color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text(nextCall.stage.ratioNote, color = Color(0xFF86EFAC), fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(CallGreen)
                    .clickable { onStartCall(nextCall) }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "📞  Start Call #${nextCall.number} with ${nextCall.tutorName}",
                    color = Color.Black,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // CEFR Stage Selector (A0 / A1 / A2 / B1)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x14FFFFFF))
                .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CefrStage.entries.forEach { st ->
                val active = selectedStage == st
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) Color(0x2EFFFFFF) else Color.Transparent)
                        .clickable { selectedStage = st }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        st.code,
                        color = if (active) Color.White else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Text(
            "${selectedStage.code}: ${selectedStage.title.uppercase()}  ·  ${selectedStage.ratioNote}",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(start = 4.dp)
        )

        // Stage Call List
        ZeroToB1Curriculum.calls.filter { it.stage == selectedStage }.forEach { call ->
            val isDone = call.id in completedIds
            GlassPanel(
                borderColor = if (call.id == nextCall.id) GlassBorderStrong else GlassBorder,
                modifier = Modifier.clickable { onStartCall(call) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            "Call ${call.number} · ${call.title}",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(call.goal, color = TextMuted, fontSize = 13.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (isDone) Color(0x2E30D158) else Color(0x1CFFFFFF))
                            .border(
                                1.dp,
                                if (isDone) Color(0x6630D158) else GlassBorder,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (isDone) "✓" else "📞",
                            color = if (isDone) Color(0xFF86EFAC) else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Custom Call at Selected Stage
        GlassPanel {
            Text(
                "CUSTOM ${selectedStage.code} CALL ON ANY TOPIC",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassInput(
                    value = customTopic,
                    onValueChange = { customTopic = it },
                    placeholder = "e.g. talking about my job, ordering food...",
                    modifier = Modifier.weight(1f),
                    onDone = {
                        if (customTopic.isNotBlank()) {
                            onStartCall(ZeroToB1Curriculum.customCall(customTopic, selectedStage))
                        }
                    }
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (customTopic.isNotBlank()) CallGreen else Color(0x26FFFFFF))
                        .clickable(enabled = customTopic.isNotBlank()) {
                            onStartCall(ZeroToB1Curriculum.customCall(customTopic, selectedStage))
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        "Call",
                        color = if (customTopic.isNotBlank()) Color.Black else TextMuted,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Learned Memory Bank (reused automatically by AI in future calls)
        if (learnedPhrases.isNotEmpty()) {
            GlassPanel {
                Text(
                    "YOUR GERMAN MEMORY BANK (${learnedPhrases.size} PHRASES · TAP TO REMOVE)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    learnedPhrases.take(14).forEach { phrase ->
                        GlassChip(label = "$phrase ×", onClick = { onRemovePhrase(phrase) })
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun GuidedVoiceCallScreen(
    apiKey: String,
    lesson: CallLesson,
    learnedPhrases: List<String>,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach,
    onLearnedPhrases: (List<String>) -> Unit,
    onEndCall: (Int, Int, List<CallTurn>) -> Unit
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var phase by remember { mutableStateOf(CallPhase.CONNECTING) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var isMuted by remember { mutableStateOf(false) }
    var hideGermanHint by remember { mutableStateOf(false) }
    var showTypeBar by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }
    var callError by remember { mutableStateOf("") }

    var passedSteps by remember { mutableIntStateOf(0) }
    val turns = remember { mutableStateListOf<CallTurn>() }
    val aiHistory = remember { mutableStateListOf<Pair<String, String>>() }

    var coachEnglish by remember { mutableStateOf(lesson.openingCoachEnglish) }
    var targetGerman by remember { mutableStateOf(lesson.openingGerman) }
    var phonetic by remember { mutableStateOf(lesson.openingPhonetic) }
    var wordByWord by remember { mutableStateOf(lesson.openingWordByWord) }
    var nextTask by remember { mutableStateOf(lesson.openingTask) }
    var betterGerman by remember { mutableStateOf("") }

    // Safe holder for mutually recursive call loop callbacks (no local lateinit)
    val callLoop = remember {
        object {
            var listen: () -> Unit = {}
            var send: (String?, String?) -> Unit = { _, _ -> }
        }
    }

    callLoop.listen = {
        if (isMuted) {
            phase = CallPhase.MUTED
        } else {
            callError = ""
            phase = CallPhase.LISTENING
            val started = recorder.startListening(
                onLevel = { lvl -> micLevel = lvl },
                onAutoCaptured = { wavB64 ->
                    if (wavB64.isNotBlank()) {
                        callLoop.send(null, wavB64)
                    } else {
                        callLoop.listen()
                    }
                }
            )
            if (!started) {
                callError = "Microphone unavailable — tap Mute/Unmute to retry."
                phase = CallPhase.MUTED
            }
        }
    }

    callLoop.send = { text, wavBase64 ->
        phase = CallPhase.THINKING
        callError = ""
        scope.launch {
            try {
                val nextStepNum = (passedSteps + 1).coerceAtMost(lesson.totalSteps)
                val res = coach.respondInCall(
                    apiKey = apiKey,
                    lesson = lesson,
                    currentStep = nextStepNum,
                    learnedPhrases = learnedPhrases,
                    history = aiHistory.toList(),
                    textInput = text,
                    audioWavBase64 = wavBase64
                )

                val heard = res.heardTranscript.ifBlank { text ?: "(audio)" }
                turns.add(
                    CallTurn(
                        isUser = true,
                        spokenText = heard,
                        betterGerman = res.betterGerman,
                        coachEnglish = res.englishCoach
                    )
                )
                turns.add(
                    CallTurn(
                        isUser = false,
                        spokenText = res.germanToSay,
                        coachEnglish = res.englishCoach,
                        phonetic = res.germanPhonetic,
                        wordByWord = res.wordByWord
                    )
                )

                aiHistory.add("user" to heard)
                aiHistory.add("model" to "${res.englishCoach} ${res.germanToSay}".trim())

                if (res.stepPassed && passedSteps < lesson.totalSteps) {
                    passedSteps++
                }
                if (res.learnedPhrases.isNotEmpty()) {
                    onLearnedPhrases(res.learnedPhrases)
                }

                coachEnglish = res.englishCoach
                targetGerman = res.germanToSay
                phonetic = res.germanPhonetic
                wordByWord = res.wordByWord
                nextTask = res.yourNextTask
                betterGerman = res.betterGerman

                phase = CallPhase.SPEAKING
                speaker.speakCoachAndGerman(
                    englishCoach = res.englishCoach,
                    germanPhrase = res.germanToSay,
                    germanRate = lesson.stage.germanSpeechRate,
                    onFinished = { callLoop.listen() }
                )
            } catch (e: Exception) {
                callError = e.message ?: "Network error — try speaking again."
                callLoop.listen()
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            elapsedSec++
        }
    }

    LaunchedEffect(lesson.id) {
        turns.add(
            CallTurn(
                isUser = false,
                spokenText = lesson.openingGerman,
                coachEnglish = lesson.openingCoachEnglish,
                phonetic = lesson.openingPhonetic,
                wordByWord = lesson.openingWordByWord
            )
        )
        aiHistory.add("model" to "${lesson.openingCoachEnglish} ${lesson.openingGerman}")
        delay(350)
        phase = CallPhase.SPEAKING
        speaker.speakCoachAndGerman(
            englishCoach = lesson.openingCoachEnglish,
            germanPhrase = lesson.openingGerman,
            germanRate = lesson.stage.germanSpeechRate,
            onFinished = { callLoop.listen() }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            speaker.stop()
        }
    }

    val timerText = "%02d:%02d".format(elapsedSec / 60, elapsedSec % 60)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Call Bar + Lesson Progress
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${lesson.tutorName} · ${lesson.stage.code}",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${lesson.title} · $timerText",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
            GlassChip(
                label = if (hideGermanHint) "Show Text" else "Hide Text",
                active = !hideGermanHint,
                onClick = { hideGermanHint = !hideGermanHint }
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LinearProgressIndicator(
                progress = { (passedSteps.toFloat() / lesson.totalSteps.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(CircleShape),
                color = CallGreen,
                trackColor = Color(0x1FFFFFFF),
                strokeCap = StrokeCap.Round
            )
            Text(
                "$passedSteps/${lesson.totalSteps}",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Scrollable Call Center (Orb + English Coach + German Sound-Out Card)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            VoiceCallOrb(phase = phase, micLevel = micLevel)

            Text(
                when (phase) {
                    CallPhase.CONNECTING -> "Connecting..."
                    CallPhase.SPEAKING -> "${lesson.tutorName} is speaking..."
                    CallPhase.LISTENING -> "Listening — speak now"
                    CallPhase.THINKING -> "Checking your German..."
                    CallPhase.MUTED -> "Microphone muted"
                },
                color = if (phase == CallPhase.LISTENING) Color(0xFF86EFAC) else TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (phase == CallPhase.LISTENING) {
                Spacer(Modifier.height(8.dp))
                GlassChip(
                    label = "Tap when finished speaking",
                    onClick = {
                        scope.launch {
                            val b64 = withContext(Dispatchers.IO) { recorder.stopNowAndEncode() }
                            if (b64.isNotBlank()) callLoop.send(null, b64) else callLoop.listen()
                        }
                    }
                )
            }

            if (callError.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(callError, color = WarmAmber, fontSize = 12.sp, textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(14.dp))

            // English Coaching Explanation (Clear B1 English)
            if (coachEnglish.isNotBlank()) {
                GlassPanel(
                    shape = RoundedCornerShape(18.dp),
                    padding = PaddingValues(14.dp)
                ) {
                    Text(
                        "COACH (ENGLISH)",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        coachEnglish,
                        color = TextMain,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
            }

            // Target German + Phonetics + Word-by-Word Breakdown
            if (!hideGermanHint && targetGerman.isNotBlank()) {
                GlassPanel(
                    shape = RoundedCornerShape(20.dp),
                    borderColor = GlassBorderStrong,
                    padding = PaddingValues(15.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "GERMAN",
                            color = Color(0xFF86EFAC),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp
                        )
                        Text(
                            "Tap to replay 🔊",
                            color = TextMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable {
                                recorder.cancel()
                                phase = CallPhase.SPEAKING
                                speaker.speakGerman(targetGerman, 0.72f) {
                                    callLoop.listen()
                                }
                            }
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        targetGerman,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 27.sp
                    )
                    if (phonetic.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Say it like: $phonetic",
                            color = WarmAmber,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (wordByWord.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(wordByWord, color = TextMuted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // Clear "Your Turn" Prompt
            if (nextTask.isNotBlank()) {
                GlassPanel(
                    shape = RoundedCornerShape(16.dp),
                    borderColor = Color(0x5530D158),
                    padding = PaddingValues(12.dp)
                ) {
                    Text(
                        "YOUR TURN: $nextTask",
                        color = Color(0xFF86EFAC),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (betterGerman.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Natural fix: $betterGerman",
                    color = WarmAmber,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(10.dp))
        }

        // Optional Silent Keyboard Input
        if (showTypeBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassInput(
                    value = typedText,
                    onValueChange = { typedText = it },
                    placeholder = "Type German or ask in English...",
                    modifier = Modifier.weight(1f),
                    onDone = {
                        val clean = typedText.trim()
                        if (clean.isNotEmpty() && phase != CallPhase.THINKING) {
                            typedText = ""
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(clean, null)
                        }
                    }
                )
                GlassChip(
                    label = "Send",
                    active = true,
                    onClick = {
                        val clean = typedText.trim()
                        if (clean.isNotEmpty() && phase != CallPhase.THINKING) {
                            typedText = ""
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(clean, null)
                        }
                    }
                )
            }
        }

        // Dark-Grey Glass Call Controls
        GlassPanel(
            shape = RoundedCornerShape(32.dp),
            padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallCircleButton(
                    icon = if (isMuted) "🔇" else "🎤",
                    label = if (isMuted) "Unmute" else "Mute",
                    active = isMuted,
                    onClick = {
                        isMuted = !isMuted
                        if (isMuted) {
                            recorder.cancel()
                            phase = CallPhase.MUTED
                        } else if (phase == CallPhase.MUTED) {
                            callLoop.listen()
                        }
                    }
                )

                CallCircleButton(
                    icon = "🐢",
                    label = "Slow",
                    onClick = {
                        recorder.cancel()
                        phase = CallPhase.SPEAKING
                        speaker.speakGerman(targetGerman, 0.62f) {
                            callLoop.listen()
                        }
                    }
                )

                CallCircleButton(
                    icon = "❓",
                    label = "Lost",
                    onClick = {
                        if (phase != CallPhase.THINKING) {
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(
                                "I am stuck and don't know what to say. Please break it down into tiny easy words in simple English and tell me exactly what to repeat.",
                                null
                            )
                        }
                    }
                )

                CallCircleButton(
                    icon = "⌨️",
                    label = "Type",
                    active = showTypeBar,
                    onClick = { showTypeBar = !showTypeBar }
                )

                CallCircleButton(
                    icon = "✕",
                    label = "End",
                    containerColor = CallRed,
                    onClick = {
                        recorder.cancel()
                        speaker.stop()
                        onEndCall(elapsedSec, passedSteps, turns.toList())
                    }
                )
            }
        }
    }
}

@Composable
private fun VoiceCallOrb(phase: CallPhase, micLevel: Float) {
    val infinite = rememberInfiniteTransition(label = "orbIdle")
    val breathe by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbBreathe"
    )
    val smoothMic by animateFloatAsState(
        targetValue = if (phase == CallPhase.LISTENING) micLevel else 0f,
        animationSpec = tween(90),
        label = "micSmooth"
    )

    val ringColor = when (phase) {
        CallPhase.LISTENING -> Color(0xFF86EFAC)
        CallPhase.SPEAKING -> Color(0xFFFFFFFF)
        CallPhase.THINKING -> Color(0xFFD4D4D8)
        CallPhase.MUTED -> Color(0xFF71717A)
        CallPhase.CONNECTING -> Color(0xFFA1A1AA)
    }

    Box(modifier = Modifier.size(145.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val boost = when (phase) {
                CallPhase.LISTENING -> 1f + smoothMic * 0.42f
                CallPhase.SPEAKING, CallPhase.THINKING -> breathe
                else -> 1f
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ringColor.copy(alpha = 0.30f), Color.Transparent),
                    center = center,
                    radius = baseRadius * 1.85f * boost
                ),
                radius = baseRadius * 1.85f * boost,
                center = center
            )
            drawCircle(
                color = ringColor.copy(alpha = 0.25f),
                radius = baseRadius * 1.3f * boost,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF3F3F46), Color(0xFF18181B), Color(0xFF0C0C0F)),
                    center = Offset(center.x, center.y - baseRadius * 0.25f),
                    radius = baseRadius * 1.15f
                ),
                radius = baseRadius * boost.coerceAtMost(1.15f),
                center = center
            )
            drawCircle(
                color = ringColor.copy(alpha = 0.72f),
                radius = baseRadius * boost.coerceAtMost(1.15f),
                center = center,
                style = Stroke(width = 1.8.dp.toPx())
            )
        }
    }
}

@Composable
private fun CallReviewScreen(
    record: CallRecord?,
    speaker: CallVoiceSpeaker,
    onNextCall: () -> Unit,
    onCallAgain: () -> Unit,
    onBackHome: () -> Unit
) {
    val scroll = rememberScrollState()
    val turns = record?.turns.orEmpty()
    val fixes = turns.filter { it.isUser && it.betterGerman.isNotBlank() }
    val dur = record?.durationSec ?: 0
    val durText = "%02d:%02d".format(dur / 60, dur % 60)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Call Review", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            "${record?.stageCode ?: "A0"} · ${record?.title ?: "Call"} · $durText · ${record?.completedSteps ?: 0}/${record?.totalSteps ?: 8} steps",
            color = TextMuted,
            fontSize = 13.sp
        )

        GlassPanel(borderColor = GlassBorderStrong) {
            Text(
                "KEY CORRECTIONS (TAP TO HEAR)",
                color = WarmAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            if (fixes.isEmpty()) {
                Text("Solid call! No major fixes needed.", color = Color(0xFF86EFAC), fontSize = 14.sp)
            } else {
                fixes.forEachIndexed { idx, f ->
                    if (idx > 0) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = Color(0x1AFFFFFF))
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("You said: ${f.spokenText}", color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Better: ${f.betterGerman}  🔊",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            speaker.speakGerman(f.betterGerman, 0.75f)
                        }
                    )
                }
            }
        }

        GlassPanel {
            Text(
                "CALL TRANSCRIPT (TAP TUTOR GERMAN TO REPLAY)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(10.dp))
            turns.forEach { t ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (t.isUser) Color(0x14FFFFFF) else Color(0x0DFFFFFF))
                        .clickable {
                            if (!t.isUser && t.spokenText.isNotBlank()) {
                                speaker.speakGerman(t.spokenText, 0.75f)
                            }
                        }
                        .padding(12.dp)
                ) {
                    Text(
                        if (t.isUser) "You" else "Coach 🔊",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (!t.isUser && t.coachEnglish.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(t.coachEnglish, color = TextMuted, fontSize = 13.sp)
                    }
                    if (t.spokenText.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(t.spokenText, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    if (!t.isUser && t.phonetic.isNotBlank()) {
                        Text(t.phonetic, color = WarmAmber, fontSize = 12.sp)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(Color(0x1CFFFFFF))
                    .border(1.dp, GlassBorder, CircleShape)
                    .clickable { onBackHome() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Path", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(Color(0x28FFFFFF))
                    .border(1.dp, GlassBorderStrong, CircleShape)
                    .clickable { onCallAgain() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Repeat", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1.2f)
                    .clip(CircleShape)
                    .background(CallGreen)
                    .clickable { onNextCall() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Next Call →", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun CallHistoryScreen(
    records: List<CallRecord>,
    onSelectRecord: (CallRecord) -> Unit,
    onBack: () -> Unit
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Past Calls", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            GlassChip(label = "← Back", onClick = onBack)
        }

        records.forEach { rec ->
            val dur = "%02d:%02d".format(rec.durationSec / 60, rec.durationSec % 60)
            GlassPanel(modifier = Modifier.clickable { onSelectRecord(rec) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${rec.stageCode} · ${rec.title}",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${rec.completedSteps}/${rec.totalSteps} steps · $dur",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Text("Review →", color = TextMuted, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun CallCircleButton(
    icon: String,
    label: String,
    active: Boolean = false,
    containerColor: Color? = null,
    onClick: () -> Unit
) {
    val bg = containerColor ?: if (active) Color(0x45FFFFFF) else Color(0x1CFFFFFF)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(bg)
                .border(
                    1.dp,
                    if (containerColor != null) Color(0x55FFFFFF) else GlassBorder,
                    CircleShape
                )
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(icon, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    borderColor: Color = GlassBorder,
    padding: PaddingValues = PaddingValues(15.dp),
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassSurfaceBrush)
            .border(1.dp, borderColor, shape)
            .padding(padding)
    ) {
        content()
    }
}

@Composable
private fun GlassChip(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) Color(0x33FFFFFF) else Color(0x16FFFFFF))
            .border(1.dp, if (active) GlassBorderStrong else GlassBorder, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    onDone: (() -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = Color(0x73D4D4DA), fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onDone?.invoke() }),
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = GlassBorderStrong,
            unfocusedBorderColor = GlassBorder,
            focusedContainerColor = Color(0x88121216),
            unfocusedContainerColor = Color(0x88121216),
            cursorColor = Color.White
        ),
        modifier = modifier
    )
}
