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
                DeutschCallApp(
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

private enum class AppScreen { LOBBY, ACTIVE_CALL, SUMMARY, HISTORY }

@Composable
fun DeutschCallApp(
    storage: AppStorage,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf(AppScreen.LOBBY) }
    var apiKey by remember { mutableStateOf(storage.getApiKey()) }
    var callMode by remember { mutableStateOf(CallMode.GUIDED) }
    var activeScenario by remember { mutableStateOf(CallScenarios.presets.first()) }
    var pendingScenario by remember { mutableStateOf<CallScenario?>(null) }

    var savedWords by remember { mutableStateOf(storage.loadSavedWords()) }
    var callHistory by remember { mutableStateOf(storage.loadCallHistory()) }
    var reviewRecord by remember { mutableStateOf<CallRecord?>(null) }
    var lobbyNotice by remember { mutableStateOf("") }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val target = pendingScenario
        pendingScenario = null
        if (granted && target != null) {
            activeScenario = target
            screen = AppScreen.ACTIVE_CALL
        } else {
            lobbyNotice = "Microphone permission is needed to start a voice call."
        }
    }

    fun startCall(scenario: CallScenario) {
        if (apiKey.isBlank()) {
            lobbyNotice = "Add your Gemini API key first."
            return
        }
        lobbyNotice = ""
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            activeScenario = scenario
            screen = AppScreen.ACTIVE_CALL
        } else {
            pendingScenario = scenario
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDarkGrey)
    ) {
        // Ambient graphite lighting behind frosted glass layers
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x26FFFFFF), Color(0x0D9CA3AF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.16f),
                    radius = size.width * 0.7f
                ),
                radius = size.width * 0.7f,
                center = Offset(size.width * 0.5f, size.height * 0.16f)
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
            AppScreen.LOBBY -> CallLobbyScreen(
                apiKey = apiKey,
                onSaveApiKey = {
                    apiKey = it
                    storage.saveApiKey(it)
                    lobbyNotice = "API key saved."
                },
                callMode = callMode,
                onCallModeChange = { callMode = it },
                savedWords = savedWords,
                onRemoveWord = { savedWords = storage.removeSavedWord(it) },
                hasHistory = callHistory.isNotEmpty(),
                onOpenHistory = { screen = AppScreen.HISTORY },
                notice = lobbyNotice,
                onStartCall = { startCall(it) }
            )

            AppScreen.ACTIVE_CALL -> ActiveVoiceCallScreen(
                apiKey = apiKey,
                scenario = activeScenario,
                callMode = callMode,
                speaker = speaker,
                recorder = recorder,
                coach = coach,
                onNewWords = { words ->
                    if (words.isNotEmpty()) savedWords = storage.addSavedWords(words)
                },
                onEndCall = { durationSec, turns ->
                    val record = CallRecord(
                        id = "call_${System.currentTimeMillis()}",
                        scenarioTitle = activeScenario.title,
                        durationSec = durationSec,
                        timestamp = System.currentTimeMillis(),
                        turns = turns
                    )
                    if (turns.size > 1) {
                        callHistory = storage.saveCallRecord(record)
                    }
                    reviewRecord = record
                    screen = AppScreen.SUMMARY
                }
            )

            AppScreen.SUMMARY -> CallSummaryScreen(
                record = reviewRecord,
                speaker = speaker,
                onCallAgain = { startCall(activeScenario) },
                onBackHome = { screen = AppScreen.LOBBY }
            )

            AppScreen.HISTORY -> CallHistoryScreen(
                records = callHistory,
                onSelectRecord = {
                    reviewRecord = it
                    screen = AppScreen.SUMMARY
                },
                onBack = { screen = AppScreen.LOBBY }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallLobbyScreen(
    apiKey: String,
    onSaveApiKey: (String) -> Unit,
    callMode: CallMode,
    onCallModeChange: (CallMode) -> Unit,
    savedWords: List<String>,
    onRemoveWord: (String) -> Unit,
    hasHistory: Boolean,
    onOpenHistory: () -> Unit,
    notice: String,
    onStartCall: (CallScenario) -> Unit
) {
    var showKeyDrawer by remember { mutableStateOf(apiKey.isBlank()) }
    var keyDraft by remember { mutableStateOf(apiKey) }
    var customTopic by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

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
                    Text(
                        "DeutschVoice",
                        color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hasHistory) {
                        GlassChip(label = "Calls", onClick = onOpenHistory)
                    }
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
                    "GEMINI API KEY (SAVED ON DEVICE)",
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
            Text(notice, color = Color(0xFFFED7AA), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }

        // Hero title
        Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text(
                "Live German Calls",
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            Text(
                "Hands-free voice calls that listen, reply, and fix your German naturally.",
                color = TextMuted,
                fontSize = 14.sp
            )
        }

        // Mode Toggle (A1 Guided vs Pure German)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x14FFFFFF))
                .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CallMode.entries.forEach { m ->
                val selected = callMode == m
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) Color(0x2EFFFFFF) else Color.Transparent
                        )
                        .clickable { onCallModeChange(m) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        m.label,
                        color = if (selected) Color.White else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Custom Call Topic Bar
        GlassPanel {
            Text(
                "CALL ABOUT ANYTHING",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassInput(
                    value = customTopic,
                    onValueChange = { customTopic = it },
                    placeholder = "e.g. ordering pizza, my job, travel...",
                    modifier = Modifier.weight(1f),
                    onDone = {
                        if (customTopic.isNotBlank()) {
                            onStartCall(CallScenarios.custom(customTopic))
                        }
                    }
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (customTopic.isNotBlank()) CallGreen else Color(0x26FFFFFF))
                        .clickable(enabled = customTopic.isNotBlank()) {
                            onStartCall(CallScenarios.custom(customTopic))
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

        // Preset Call Cards
        Text(
            "PICK A CALL SCENARIO",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(start = 4.dp)
        )

        CallScenarios.presets.forEach { scenario ->
            GlassPanel(
                modifier = Modifier.clickable { onStartCall(scenario) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            scenario.title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            scenario.subtitle,
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0x2930D158))
                            .border(1.dp, Color(0x6630D158), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("📞", fontSize = 18.sp)
                    }
                }
            }
        }

        // Phrases collected from past calls
        if (savedWords.isNotEmpty()) {
            GlassPanel {
                Text(
                    "PHRASES FROM YOUR CALLS (TAP TO CLEAR)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    savedWords.take(12).forEach { word ->
                        GlassChip(label = "$word ×", onClick = { onRemoveWord(word) })
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ActiveVoiceCallScreen(
    apiKey: String,
    scenario: CallScenario,
    callMode: CallMode,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach,
    onNewWords: (List<String>) -> Unit,
    onEndCall: (Int, List<CallTurn>) -> Unit
) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(CallPhase.CONNECTING) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var isMuted by remember { mutableStateOf(false) }
    var subtitleMode by remember { mutableStateOf(SubtitleMode.BOTH) }
    var slowVoice by remember { mutableStateOf(true) }
    var showHints by remember { mutableStateOf(false) }
    var showTypeBar by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }
    var callError by remember { mutableStateOf("") }

    val turns = remember { mutableStateListOf<CallTurn>() }
    val aiHistory = remember { mutableStateListOf<Pair<String, String>>() }

    var currentGerman by remember { mutableStateOf(scenario.openingGerman) }
    var currentEnglish by remember { mutableStateOf(scenario.openingEnglish) }
    var currentPhonetic by remember { mutableStateOf(scenario.openingPhonetic) }
    var lastBetterGerman by remember { mutableStateOf("") }
    var lastCoachTip by remember { mutableStateOf("") }
    var hints by remember { mutableStateOf(scenario.openingHints) }

    val germanSpeed = if (slowVoice) 0.78f else 0.96f

    // Declare recursive call loop functions via references
    lateinit var beginListening: () -> Unit
    lateinit var sendTurn: (String?, String?) -> Unit

    beginListening = {
        if (isMuted) {
            phase = CallPhase.MUTED
        } else {
            callError = ""
            phase = CallPhase.LISTENING
            val started = recorder.startListening(
                onLevel = { lvl -> micLevel = lvl },
                onAutoCaptured = { wavB64 ->
                    if (wavB64.isNotBlank()) {
                        sendTurn(null, wavB64)
                    } else {
                        beginListening()
                    }
                }
            )
            if (!started) {
                callError = "Microphone busy — tap Mute/Unmute to retry."
                phase = CallPhase.MUTED
            }
        }
    }

    sendTurn = { text, wavBase64 ->
        phase = CallPhase.THINKING
        showHints = false
        callError = ""
        scope.launch {
            try {
                val res = coach.respondInCall(
                    apiKey = apiKey,
                    scenario = scenario,
                    callMode = callMode,
                    history = aiHistory.toList(),
                    textInput = text,
                    audioWavBase64 = wavBase64
                )

                val userHeard = res.heardTranscript.ifBlank { text ?: "(audio)" }
                turns.add(
                    CallTurn(
                        isUser = true,
                        german = userHeard,
                        betterGerman = res.betterGerman,
                        coachTip = res.coachTip
                    )
                )
                turns.add(
                    CallTurn(
                        isUser = false,
                        german = res.replyGerman,
                        english = res.replyEnglish,
                        phonetic = res.replyPhonetic
                    )
                )

                aiHistory.add("user" to userHeard)
                aiHistory.add("model" to res.replyGerman)

                currentGerman = res.replyGerman
                currentEnglish = res.replyEnglish
                currentPhonetic = res.replyPhonetic
                lastBetterGerman = res.betterGerman
                lastCoachTip = res.coachTip
                if (res.suggestedReplies.isNotEmpty()) hints = res.suggestedReplies
                if (res.newWords.isNotEmpty()) onNewWords(res.newWords)

                phase = CallPhase.SPEAKING
                val spokenCoach = if (callMode == CallMode.GUIDED) res.coachTip else ""
                speaker.speakTurn(
                    englishCoach = spokenCoach,
                    germanReply = res.replyGerman,
                    germanRate = germanSpeed,
                    onFinished = { beginListening() }
                )
            } catch (e: Exception) {
                callError = e.message ?: "Connection issue — try speaking again."
                beginListening()
            }
        }
    }

    // Call duration timer
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            elapsedSec++
        }
    }

    // Start the call with tutor's natural greeting
    LaunchedEffect(scenario.id) {
        turns.add(
            CallTurn(
                isUser = false,
                german = scenario.openingGerman,
                english = scenario.openingEnglish,
                phonetic = scenario.openingPhonetic
            )
        )
        aiHistory.add("model" to scenario.openingGerman)
        delay(350)
        phase = CallPhase.SPEAKING
        speaker.speakTurn(
            englishCoach = "",
            germanReply = scenario.openingGerman,
            germanRate = germanSpeed,
            onFinished = { beginListening() }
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
        // Top Call Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    scenario.tutorName,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${scenario.title} · $timerText",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassChip(
                    label = if (slowVoice) "0.8x" else "1.0x",
                    onClick = { slowVoice = !slowVoice }
                )
                GlassChip(
                    label = subtitleMode.label,
                    active = subtitleMode != SubtitleMode.HIDDEN,
                    onClick = {
                        subtitleMode = when (subtitleMode) {
                            SubtitleMode.BOTH -> SubtitleMode.GERMAN_ONLY
                            SubtitleMode.GERMAN_ONLY -> SubtitleMode.HIDDEN
                            SubtitleMode.HIDDEN -> SubtitleMode.BOTH
                        }
                    }
                )
            }
        }

        // Center Live Voice-Reactive Orb
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            VoiceCallOrb(phase = phase, micLevel = micLevel)

            Spacer(Modifier.height(14.dp))

            Text(
                when (phase) {
                    CallPhase.CONNECTING -> "Connecting call..."
                    CallPhase.SPEAKING -> "${scenario.tutorName} is speaking..."
                    CallPhase.LISTENING -> "Listening — speak naturally"
                    CallPhase.THINKING -> "Thinking..."
                    CallPhase.MUTED -> "Microphone muted"
                },
                color = if (phase == CallPhase.LISTENING) Color(0xFF86EFAC) else TextMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )

            if (phase == CallPhase.LISTENING) {
                Spacer(Modifier.height(10.dp))
                GlassChip(
                    label = "Tap when finished speaking",
                    onClick = {
                        scope.launch {
                            val b64 = withContext(Dispatchers.IO) { recorder.stopNowAndEncode() }
                            if (b64.isNotBlank()) sendTurn(null, b64) else beginListening()
                        }
                    }
                )
            }

            if (callError.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    callError,
                    color = Color(0xFFFED7AA),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(18.dp))

            // Live Glass Captions
            if (subtitleMode != SubtitleMode.HIDDEN) {
                GlassPanel(
                    shape = RoundedCornerShape(22.dp),
                    padding = PaddingValues(16.dp)
                ) {
                    Text(
                        currentGerman,
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 25.sp
                    )
                    if (subtitleMode == SubtitleMode.BOTH) {
                        if (currentPhonetic.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                currentPhonetic,
                                color = Color(0xFFA1A1AA),
                                fontSize = 12.sp
                            )
                        }
                        if (currentEnglish.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                currentEnglish,
                                color = TextMuted,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            // Inline Airlearn-style correction pill if caller made a mistake
            if (lastCoachTip.isNotBlank() || lastBetterGerman.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                GlassPanel(
                    shape = RoundedCornerShape(16.dp),
                    borderColor = Color(0x4DFED7AA),
                    padding = PaddingValues(12.dp)
                ) {
                    if (lastBetterGerman.isNotBlank()) {
                        Text(
                            "Better: $lastBetterGerman",
                            color = Color(0xFFFED7AA),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (lastCoachTip.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(lastCoachTip, color = TextMain, fontSize = 13.sp)
                    }
                }
            }

            // "Stuck?" Mid-Call Suggested Replies
            if (showHints && hints.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                GlassPanel(
                    shape = RoundedCornerShape(18.dp),
                    borderColor = GlassBorderStrong,
                    padding = PaddingValues(12.dp)
                ) {
                    Text(
                        "TRY SAYING (TAP TO HEAR SLOWLY)",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    hints.forEach { hint ->
                        val germanOnly = hint.substringBefore("(").trim()
                        Text(
                            "• $hint",
                            color = Color.White,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    recorder.cancel()
                                    speaker.speakGerman(germanOnly, 0.72f) {
                                        if (!isMuted) beginListening()
                                    }
                                }
                                .padding(vertical = 5.dp, horizontal = 4.dp)
                        )
                    }
                }
            }
        }

        // Optional Quick Text Input (silent fallback)
        if (showTypeBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassInput(
                    value = typedText,
                    onValueChange = { typedText = it },
                    placeholder = "Type in German or ask in English...",
                    modifier = Modifier.weight(1f),
                    onDone = {
                        val clean = typedText.trim()
                        if (clean.isNotEmpty() && phase != CallPhase.THINKING) {
                            typedText = ""
                            recorder.cancel()
                            speaker.stop()
                            sendTurn(clean, null)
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
                            sendTurn(clean, null)
                        }
                    }
                )
            }
        }

        // iPhone-Style Frosted Glass Call Control Dock
        GlassPanel(
            shape = RoundedCornerShape(32.dp),
            padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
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
                            beginListening()
                        }
                    }
                )

                CallCircleButton(
                    icon = "🐢",
                    label = "Slow",
                    onClick = {
                        recorder.cancel()
                        phase = CallPhase.SPEAKING
                        speaker.speakGerman(currentGerman, 0.65f) {
                            beginListening()
                        }
                    }
                )

                CallCircleButton(
                    icon = "💡",
                    label = "Hint",
                    active = showHints,
                    onClick = { showHints = !showHints }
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
                        onEndCall(elapsedSec, turns.toList())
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

    Box(modifier = Modifier.size(190.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val dynamicBoost = if (phase == CallPhase.LISTENING) {
                1f + smoothMic * 0.42f
            } else if (phase == CallPhase.SPEAKING || phase == CallPhase.THINKING) {
                breathe
            } else {
                1f
            }

            // Outer ambient halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ringColor.copy(alpha = 0.32f), Color.Transparent),
                    center = center,
                    radius = baseRadius * 1.9f * dynamicBoost
                ),
                radius = baseRadius * 1.9f * dynamicBoost,
                center = center
            )

            // Secondary ripple ring
            drawCircle(
                color = ringColor.copy(alpha = 0.25f),
                radius = baseRadius * 1.32f * dynamicBoost,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )

            // Dark liquid-glass core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF3F3F46), Color(0xFF18181B), Color(0xFF0C0C0F)),
                    center = Offset(center.x, center.y - baseRadius * 0.25f),
                    radius = baseRadius * 1.15f
                ),
                radius = baseRadius * dynamicBoost.coerceAtMost(1.16f),
                center = center
            )

            // Crisp specular glass rim
            drawCircle(
                color = ringColor.copy(alpha = 0.72f),
                radius = baseRadius * dynamicBoost.coerceAtMost(1.16f),
                center = center,
                style = Stroke(width = 1.8.dp.toPx())
            )
        }
    }
}

@Composable
private fun CallSummaryScreen(
    record: CallRecord?,
    speaker: CallVoiceSpeaker,
    onCallAgain: () -> Unit,
    onBackHome: () -> Unit
) {
    val scroll = rememberScrollState()
    val turns = record?.turns.orEmpty()
    val corrections = turns.filter { it.isUser && (it.betterGerman.isNotBlank() || it.coachTip.isNotBlank()) }
    val dur = record?.durationSec ?: 0
    val durationLabel = "%02d:%02d".format(dur / 60, dur % 60)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Call Review",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "${record?.scenarioTitle ?: "Voice Call"} · $durationLabel · ${turns.count { it.isUser }} spoken turns",
            color = TextMuted,
            fontSize = 13.sp
        )

        // Grammar & Fluency Fixes
        GlassPanel(borderColor = GlassBorderStrong) {
            Text(
                "COACH CORRECTIONS",
                color = Color(0xFFFED7AA),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp
            )
            Spacer(Modifier.height(8.dp))
            if (corrections.isEmpty()) {
                Text(
                    "Clean call — no major corrections needed!",
                    color = Color(0xFF86EFAC),
                    fontSize = 14.sp
                )
            } else {
                corrections.forEachIndexed { idx, fix ->
                    if (idx > 0) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = Color(0x1AFFFFFF))
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("You said: ${fix.german}", color = TextMuted, fontSize = 13.sp)
                    if (fix.betterGerman.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Better: ${fix.betterGerman}  🔊",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                speaker.speakGerman(fix.betterGerman, 0.78f)
                            }
                        )
                    }
                    if (fix.coachTip.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(fix.coachTip, color = Color(0xFFFED7AA), fontSize = 13.sp)
                    }
                }
            }
        }

        // Full Tappable Transcript
        GlassPanel {
            Text(
                "CALL TRANSCRIPT (TAP GERMAN TO LISTEN)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp
            )
            Spacer(Modifier.height(10.dp))
            turns.forEach { t ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (t.isUser) Color(0x14FFFFFF) else Color(0x0DFFFFFF))
                        .clickable {
                            if (!t.isUser) speaker.speakGerman(t.german, 0.78f)
                        }
                        .padding(12.dp)
                ) {
                    Text(
                        if (t.isUser) "You" else "Tutor 🔊",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(t.german, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    if (t.english.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(t.english, color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(Color(0x1CFFFFFF))
                    .border(1.dp, GlassBorder, CircleShape)
                    .clickable { onBackHome() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("All Calls", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(CallGreen)
                    .clickable { onCallAgain() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Call Again", color = Color.Black, fontWeight = FontWeight.Bold)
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
            Text("Recent Calls", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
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
                    Column {
                        Text(rec.scenarioTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("${rec.turns.count { it.isUser }} turns · $dur", color = TextMuted, fontSize = 12.sp)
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
                .size(54.dp)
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
            Text(icon, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
