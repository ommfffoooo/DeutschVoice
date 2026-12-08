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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
                DeutschPolyglotApp(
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

private enum class AppScreen { HOME, ACTIVE_CALL, CALL_REVIEW, MEMORY_AND_HISTORY }

@Composable
fun DeutschPolyglotApp(
    storage: AppStorage,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf(AppScreen.HOME) }
    var apiKey by remember { mutableStateOf(storage.getApiKey()) }
    var totalSpeakingSec by remember { mutableIntStateOf(storage.getTotalSpeakingSeconds()) }
    var unitRuns by remember { mutableStateOf(storage.loadUnitRuns()) }
    var srsPhrases by remember { mutableStateOf(storage.loadSrsPhrases()) }
    var customUnits by remember { mutableStateOf(storage.loadCustomUnits()) }
    var callHistory by remember { mutableStateOf(storage.loadCallHistory()) }

    val allUnits = remember(customUnits) { EuropeanCefrRoadmap.units + customUnits }

    var activeSession by remember {
        mutableStateOf(
            CallSessionConfig(
                unit = EuropeanCefrRoadmap.units.first(),
                method = TrainingMethod.BUILDING_BLOCKS
            )
        )
    }
    var pendingSession by remember { mutableStateOf<CallSessionConfig?>(null) }
    var reviewRecord by remember { mutableStateOf<CallRecord?>(null) }
    var notice by remember { mutableStateOf("") }
    var generatingUnit by remember { mutableStateOf(false) }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val target = pendingSession
        pendingSession = null
        if (granted && target != null) {
            activeSession = target
            screen = AppScreen.ACTIVE_CALL
        } else {
            notice = "Microphone permission is required for voice calls."
        }
    }

    fun launchCall(session: CallSessionConfig) {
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
            activeSession = session
            screen = AppScreen.ACTIVE_CALL
        } else {
            pendingSession = session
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
                    center = Offset(size.width * 0.86f, size.height * 0.78f),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.86f, size.height * 0.78f)
            )
        }

        when (screen) {
            AppScreen.HOME -> PolyglotHomeScreen(
                apiKey = apiKey,
                onSaveApiKey = {
                    apiKey = it
                    storage.saveApiKey(it)
                    notice = "API key saved."
                },
                allUnits = allUnits,
                unitRuns = unitRuns,
                srsPhrases = srsPhrases,
                totalSpeakingSec = totalSpeakingSec,
                notice = notice,
                generatingUnit = generatingUnit,
                onOpenMemoryAndHistory = { screen = AppScreen.MEMORY_AND_HISTORY },
                onStartSession = { launchCall(it) },
                onGenerateAiUnit = { topic, stage, method ->
                    if (apiKey.isBlank()) {
                        notice = "Save your Gemini API key first."
                        return@PolyglotHomeScreen
                    }
                    generatingUnit = true
                    notice = "Building custom ${stage.code} unit..."
                    scope.launch {
                        try {
                            val newUnit = coach.generateCustomUnit(
                                apiKey = apiKey,
                                topic = topic,
                                stage = stage,
                                unitNumber = allUnits.size + 1,
                                preferredMethod = method
                            )
                            customUnits = storage.addCustomUnit(newUnit)
                            notice = "Added '${newUnit.title}' to ${stage.code}!"
                        } catch (e: Exception) {
                            notice = "Could not build unit: ${e.message ?: "Error"}"
                        } finally {
                            generatingUnit = false
                        }
                    }
                }
            )

            AppScreen.ACTIVE_CALL -> ActivePolyglotCallScreen(
                apiKey = apiKey,
                config = activeSession,
                knownPhrases = srsPhrases,
                speaker = speaker,
                recorder = recorder,
                coach = coach,
                onNewSrsPhrases = { added ->
                    if (added.isNotEmpty()) srsPhrases = storage.upsertSrsPhrases(added)
                },
                onSrsReviewed = { passed, missed ->
                    if (passed.isNotEmpty() || missed.isNotEmpty()) {
                        srsPhrases = storage.updateSrsReviews(passed, missed)
                    }
                },
                onEndCall = { durationSec, passedSteps, turns ->
                    totalSpeakingSec = storage.addSpeakingSeconds(durationSec)
                    if (passedSteps >= 3 && activeSession.unit.id != "srs_daily") {
                        unitRuns = storage.incrementUnitRun(activeSession.unit.id)
                    }
                    val rec = CallRecord(
                        id = "rec_${System.currentTimeMillis()}",
                        unitId = activeSession.unit.id,
                        title = activeSession.unit.title,
                        stageCode = activeSession.unit.stage.code,
                        methodLabel = activeSession.method.shortName,
                        durationSec = durationSec,
                        completedSteps = passedSteps,
                        totalSteps = activeSession.totalSteps,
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
                onSwitchMethod = {
                    val nextMethod = when (activeSession.method) {
                        TrainingMethod.BUILDING_BLOCKS -> TrainingMethod.PATTERN_DRILL
                        TrainingMethod.PATTERN_DRILL -> TrainingMethod.MINI_STORY
                        TrainingMethod.MINI_STORY -> TrainingMethod.REAL_ROLEPLAY
                        TrainingMethod.SHADOWING -> TrainingMethod.BUILDING_BLOCKS
                        else -> TrainingMethod.REAL_ROLEPLAY
                    }
                    launchCall(activeSession.copy(method = nextMethod))
                },
                onNextUnit = {
                    val nextUnit = allUnits.firstOrNull { (unitRuns[it.id] ?: 0) < 3 && it.id != activeSession.unit.id }
                        ?: activeSession.unit
                    launchCall(CallSessionConfig(unit = nextUnit, method = nextUnit.recommendedMethod))
                },
                onBackHome = { screen = AppScreen.HOME }
            )

            AppScreen.MEMORY_AND_HISTORY -> MemoryAndHistoryScreen(
                srsPhrases = srsPhrases,
                records = callHistory,
                speaker = speaker,
                onRemovePhrase = { srsPhrases = storage.removeSrsPhrase(it) },
                onSelectRecord = {
                    reviewRecord = it
                    screen = AppScreen.CALL_REVIEW
                },
                onBack = { screen = AppScreen.HOME }
            )
        }
    }
}

@Composable
private fun PolyglotHomeScreen(
    apiKey: String,
    onSaveApiKey: (String) -> Unit,
    allUnits: List<CurriculumUnit>,
    unitRuns: Map<String, Int>,
    srsPhrases: List<SrsPhrase>,
    totalSpeakingSec: Int,
    notice: String,
    generatingUnit: Boolean,
    onOpenMemoryAndHistory: () -> Unit,
    onStartSession: (CallSessionConfig) -> Unit,
    onGenerateAiUnit: (String, CefrStage, TrainingMethod) -> Unit
) {
    var showKeyDrawer by remember { mutableStateOf(apiKey.isBlank()) }
    var keyDraft by remember { mutableStateOf(apiKey) }
    var selectedStage by remember { mutableStateOf(CefrStage.A0) }
    var selectedMethod by remember { mutableStateOf(TrainingMethod.BUILDING_BLOCKS) }
    var expandedUnitId by remember { mutableStateOf<String?>(null) }
    var customTopic by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    val masteredCount = allUnits.count { (unitRuns[it.id] ?: 0) >= 3 }
    val nextUnit = allUnits.firstOrNull { (unitRuns[it.id] ?: 0) < 3 } ?: allUnits.last()
    val nowMs = System.currentTimeMillis()
    val duePhrases = remember(srsPhrases) { srsPhrases.filter { it.isDue(nowMs) } }
    val speakingMins = totalSpeakingSec / 60

    LaunchedEffect(nextUnit.id) {
        selectedStage = nextUnit.stage
        selectedMethod = nextUnit.recommendedMethod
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
        // Top Glass Bar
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
                        Text("European Zero → B1 System", color = TextMuted, fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassChip(label = "Memory", onClick = onOpenMemoryAndHistory)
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

        // Real Fluency Metrics Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricBox(
                value = "${speakingMins}m",
                label = "Spoken",
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                value = "${srsPhrases.size}",
                label = "Words",
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                value = "$masteredCount/${allUnits.size}",
                label = "Mastered",
                modifier = Modifier.weight(1f)
            )
        }

        // Daily SRS Spaced-Repetition Call Card
        if (srsPhrases.isNotEmpty()) {
            val targets = if (duePhrases.isNotEmpty()) duePhrases else srsPhrases.take(8)
            GlassPanel(
                borderColor = if (duePhrases.isNotEmpty()) Color(0x6630D158) else GlassBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            if (duePhrases.isNotEmpty()) "SRS DUE TODAY · ${duePhrases.size} PHRASES"
                            else "SPACED REPETITION · ${srsPhrases.size} SAVED",
                            color = if (duePhrases.isNotEmpty()) Color(0xFF86EFAC) else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "Lock words into long-term memory by speaking them aloud.",
                            color = TextMain,
                            fontSize = 13.sp
                        )
                    }
                    GlassChip(
                        label = "📞 Recall",
                        active = duePhrases.isNotEmpty(),
                        onClick = {
                            onStartSession(
                                CallSessionConfig(
                                    unit = EuropeanCefrRoadmap.srsReviewUnit(nextUnit.stage),
                                    method = TrainingMethod.SRS_RECALL,
                                    totalSteps = targets.size.coerceIn(5, 8),
                                    srsTargets = targets
                                )
                            )
                        }
                    )
                }
            }
        }

        // Primary Recommended Next Call Card
        val nextRuns = unitRuns[nextUnit.id] ?: 0
        val suggestedMethodForRun = when (nextRuns) {
            0 -> nextUnit.recommendedMethod
            1 -> if (nextUnit.recommendedMethod == TrainingMethod.PATTERN_DRILL) TrainingMethod.MINI_STORY else TrainingMethod.PATTERN_DRILL
            else -> TrainingMethod.REAL_ROLEPLAY
        }
        GlassPanel(borderColor = GlassBorderStrong) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "NEXT UP · UNIT ${nextUnit.number} (${nextUnit.stage.code})",
                    color = WarmAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    "Mastery $nextRuns/3",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(nextUnit.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(nextUnit.goal, color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "Suggested method: ${suggestedMethodForRun.shortName} (${suggestedMethodForRun.badge})",
                color = Color(0xFF86EFAC),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(CallGreen)
                    .clickable {
                        onStartSession(
                            CallSessionConfig(unit = nextUnit, method = suggestedMethodForRun)
                        )
                    }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "📞  Start ${suggestedMethodForRun.shortName} Call",
                    color = Color.Black,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 6 European Training Methods Picker
        GlassPanel {
            Text(
                "TRAINING METHOD (TAP ANY TO TRAIN THAT SKILL)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrainingMethod.entries.filter { it != TrainingMethod.SRS_RECALL }.forEach { m ->
                    GlassChip(
                        label = m.shortName,
                        active = selectedMethod == m,
                        onClick = { selectedMethod = m }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${selectedMethod.badge}: ${selectedMethod.description}",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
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

        val stageUnits = allUnits.filter { it.stage == selectedStage }
        Text(
            "${selectedStage.code}: ${selectedStage.title.uppercase()} (${stageUnits.size} UNITS) · ${selectedStage.ratioNote}",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(start = 4.dp)
        )

        // Expandable CEFR Unit Cards (3-Call Mastery + Any Method)
        stageUnits.forEach { unit ->
            val runs = unitRuns[unit.id] ?: 0
            val isExpanded = expandedUnitId == unit.id
            val stars = (0 until 3).joinToString(" ") { idx -> if (idx < runs) "●" else "○" }

            GlassPanel(
                borderColor = if (isExpanded) GlassBorderStrong else GlassBorder,
                modifier = Modifier.clickable {
                    expandedUnitId = if (isExpanded) null else unit.id
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            "Unit ${unit.number} · ${unit.title}",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(unit.goal, color = TextMuted, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            stars,
                            color = if (runs >= 3) Color(0xFF86EFAC) else WarmAmber,
                            fontSize = 12.sp
                        )
                        Text(
                            if (isExpanded) "▾" else "Call ▸",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                if (isExpanded) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Color(0x1AFFFFFF))
                    Spacer(Modifier.height(8.dp))
                    Text("Focus: ${unit.grammarFocus}", color = WarmAmber, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TrainingMethod.entries.filter { it != TrainingMethod.SRS_RECALL }.forEach { m ->
                            GlassChip(
                                label = "📞 ${m.shortName}",
                                active = m == unit.recommendedMethod,
                                onClick = {
                                    onStartSession(CallSessionConfig(unit = unit, method = m))
                                }
                            )
                        }
                    }
                }
            }
        }

        // Unlimited AI Topic / Add Unit to Roadmap
        GlassPanel {
            Text(
                "INFINITE AI PRACTICE (${selectedStage.code} · ${selectedMethod.shortName.uppercase()})",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Type any real-life situation, grammar weakness, or interest to call immediately or save as a new unit.",
                color = TextMuted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            GlassInput(
                value = customTopic,
                onValueChange = { customTopic = it },
                placeholder = "e.g. Goethe B1 exam, talking about tech, train delay...",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip(
                    label = "📞 Call Now",
                    active = customTopic.isNotBlank(),
                    onClick = {
                        if (customTopic.isNotBlank()) {
                            onStartSession(
                                CallSessionConfig(
                                    unit = EuropeanCefrRoadmap.quickCustomUnit(
                                        customTopic,
                                        selectedStage,
                                        selectedMethod
                                    ),
                                    method = selectedMethod
                                )
                            )
                        }
                    }
                )
                GlassChip(
                    label = if (generatingUnit) "Building..." else "✨ Save AI Unit",
                    onClick = {
                        if (customTopic.isNotBlank() && !generatingUnit) {
                            val t = customTopic.trim()
                            customTopic = ""
                            onGenerateAiUnit(t, selectedStage, selectedMethod)
                        }
                    }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ActivePolyglotCallScreen(
    apiKey: String,
    config: CallSessionConfig,
    knownPhrases: List<SrsPhrase>,
    speaker: CallVoiceSpeaker,
    recorder: HandsFreeCallRecorder,
    coach: GeminiCoach,
    onNewSrsPhrases: (List<SrsPhrase>) -> Unit,
    onSrsReviewed: (List<String>, List<String>) -> Unit,
    onEndCall: (Int, Int, List<CallTurn>) -> Unit
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val unit = config.unit

    var phase by remember { mutableStateOf(CallPhase.CONNECTING) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var isMuted by remember { mutableStateOf(false) }
    var hideGermanText by remember { mutableStateOf(config.method == TrainingMethod.SRS_RECALL) }
    var showTypeBar by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }
    var callError by remember { mutableStateOf("") }
    var connectFailed by remember { mutableStateOf(false) }

    var passedSteps by remember { mutableIntStateOf(0) }
    val turns = remember { mutableStateListOf<CallTurn>() }
    val aiHistory = remember { mutableStateListOf<Pair<String, String>>() }

    var coachEnglish by remember { mutableStateOf("") }
    var targetGerman by remember { mutableStateOf("") }
    var phonetic by remember { mutableStateOf("") }
    var wordByWord by remember { mutableStateOf("") }
    var nextTask by remember { mutableStateOf("Connecting to ${unit.tutorName}...") }
    var betterGerman by remember { mutableStateOf("") }

    val callLoop = remember {
        object {
            var listen: () -> Unit = {}
            var send: (Boolean, String?, String?) -> Unit = { _, _, _ -> }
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
                        callLoop.send(false, null, wavB64)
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

    callLoop.send = { isOpening, text, wavBase64 ->
        phase = if (isOpening) CallPhase.CONNECTING else CallPhase.THINKING
        callError = ""
        connectFailed = false
        scope.launch {
            try {
                val stepNum = (passedSteps + 1).coerceAtMost(config.totalSteps)
                val res = coach.runCallTurn(
                    apiKey = apiKey,
                    config = config,
                    currentStep = stepNum,
                    knownPhrases = knownPhrases,
                    history = aiHistory.toList(),
                    isOpening = isOpening,
                    textInput = text,
                    audioWavBase64 = wavBase64
                )

                if (!isOpening) {
                    val heard = res.heardTranscript.ifBlank { text ?: "(audio)" }
                    turns.add(
                        CallTurn(
                            isUser = true,
                            spokenText = heard,
                            betterGerman = res.betterGerman,
                            coachEnglish = res.englishCoach
                        )
                    )
                    aiHistory.add("user" to heard)
                }

                turns.add(
                    CallTurn(
                        isUser = false,
                        spokenText = res.germanToSay,
                        coachEnglish = res.englishCoach,
                        phonetic = res.germanPhonetic,
                        wordByWord = res.wordByWord
                    )
                )
                aiHistory.add("model" to "${res.englishCoach} ${res.germanToSay}".trim())

                if (!isOpening && res.stepPassed && passedSteps < config.totalSteps) {
                    passedSteps++
                }
                if (res.learnedPhrases.isNotEmpty()) onNewSrsPhrases(res.learnedPhrases)
                if (res.reviewedPassed.isNotEmpty() || res.reviewedMissed.isNotEmpty()) {
                    onSrsReviewed(res.reviewedPassed, res.reviewedMissed)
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
                    germanRate = unit.stage.germanSpeechRate,
                    onFinished = { callLoop.listen() }
                )
            } catch (e: Exception) {
                callError = e.message ?: "Connection failed."
                if (isOpening) {
                    connectFailed = true
                    phase = CallPhase.MUTED
                } else {
                    callLoop.listen()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            elapsedSec++
        }
    }

    LaunchedEffect(config.unit.id, config.method) {
        callLoop.send(true, null, null)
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${unit.tutorName} · ${unit.stage.code} · ${config.method.shortName}",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("${unit.title} · $timerText", color = TextMuted, fontSize = 12.sp)
            }
            GlassChip(
                label = if (hideGermanText) "Show Text" else "Hide Text",
                active = !hideGermanText,
                onClick = { hideGermanText = !hideGermanText }
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LinearProgressIndicator(
                progress = { (passedSteps.toFloat() / config.totalSteps.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(CircleShape),
                color = CallGreen,
                trackColor = Color(0x1FFFFFFF),
                strokeCap = StrokeCap.Round
            )
            Text(
                "$passedSteps/${config.totalSteps}",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Scrollable Call Area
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
                    CallPhase.CONNECTING -> "Preparing ${config.method.shortName} call..."
                    CallPhase.SPEAKING -> "${unit.tutorName} is speaking..."
                    CallPhase.LISTENING -> "Listening — speak naturally"
                    CallPhase.THINKING -> "Checking your German..."
                    CallPhase.MUTED -> if (connectFailed) "Could not connect" else "Microphone muted"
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
                            if (b64.isNotBlank()) callLoop.send(false, null, b64) else callLoop.listen()
                        }
                    }
                )
            }

            if (connectFailed) {
                Spacer(Modifier.height(8.dp))
                GlassChip(
                    label = "↻ Retry Call",
                    active = true,
                    onClick = { callLoop.send(true, null, null) }
                )
            }

            if (callError.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(callError, color = WarmAmber, fontSize = 12.sp, textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(14.dp))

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
                    Text(coachEnglish, color = TextMain, fontSize = 14.sp, lineHeight = 20.sp)
                }
                Spacer(Modifier.height(10.dp))
            }

            if (!hideGermanText && targetGerman.isNotBlank()) {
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
                                speaker.speakGerman(targetGerman, 0.72f) { callLoop.listen() }
                            }
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        targetGerman,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 26.sp
                    )
                    if (phonetic.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Say it like: $phonetic", color = WarmAmber, fontSize = 13.sp)
                    }
                    if (wordByWord.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(wordByWord, color = TextMuted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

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
                    "Natural German: $betterGerman",
                    color = WarmAmber,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(10.dp))
        }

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
                        if (clean.isNotEmpty() && phase != CallPhase.THINKING && phase != CallPhase.CONNECTING) {
                            typedText = ""
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(false, clean, null)
                        }
                    }
                )
                GlassChip(
                    label = "Send",
                    active = true,
                    onClick = {
                        val clean = typedText.trim()
                        if (clean.isNotEmpty() && phase != CallPhase.THINKING && phase != CallPhase.CONNECTING) {
                            typedText = ""
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(false, clean, null)
                        }
                    }
                )
            }
        }

        // Frosted Glass Call Controls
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
                        } else if (phase == CallPhase.MUTED && !connectFailed) {
                            callLoop.listen()
                        }
                    }
                )
                CallCircleButton(
                    icon = "🐢",
                    label = "Slow",
                    onClick = {
                        if (targetGerman.isNotBlank()) {
                            recorder.cancel()
                            phase = CallPhase.SPEAKING
                            speaker.speakGerman(targetGerman, 0.62f) { callLoop.listen() }
                        }
                    }
                )
                CallCircleButton(
                    icon = "❓",
                    label = "Lost",
                    onClick = {
                        if (phase != CallPhase.THINKING && phase != CallPhase.CONNECTING) {
                            recorder.cancel()
                            speaker.stop()
                            callLoop.send(
                                false,
                                "I am stuck. Break this down into tiny easy words in simple English and tell me the exact German phrase to repeat.",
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

    Box(modifier = Modifier.size(140.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val boost = when (phase) {
                CallPhase.LISTENING -> 1f + smoothMic * 0.42f
                CallPhase.SPEAKING, CallPhase.THINKING, CallPhase.CONNECTING -> breathe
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
    onSwitchMethod: () -> Unit,
    onNextUnit: () -> Unit,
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
            "${record?.stageCode ?: "A0"} · ${record?.methodLabel ?: "Call"} · ${record?.title ?: ""} · $durText",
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
                Text("Clean call! Phrases were saved to your SRS Memory Bank.", color = Color(0xFF86EFAC), fontSize = 14.sp)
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
                        "Natural: ${f.betterGerman}  🔊",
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
                "TRANSCRIPT (TAP TUTOR GERMAN TO LISTEN)",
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
                    .weight(0.9f)
                    .clip(CircleShape)
                    .background(Color(0x1CFFFFFF))
                    .border(1.dp, GlassBorder, CircleShape)
                    .clickable { onBackHome() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Home", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1.2f)
                    .clip(CircleShape)
                    .background(Color(0x28FFFFFF))
                    .border(1.dp, GlassBorderStrong, CircleShape)
                    .clickable { onSwitchMethod() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Next Method", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1.1f)
                    .clip(CircleShape)
                    .background(CallGreen)
                    .clickable { onNextUnit() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Next Unit →", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MemoryAndHistoryScreen(
    srsPhrases: List<SrsPhrase>,
    records: List<CallRecord>,
    speaker: CallVoiceSpeaker,
    onRemovePhrase: (String) -> Unit,
    onSelectRecord: (CallRecord) -> Unit,
    onBack: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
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
            Text("Memory & Calls", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            GlassChip(label = "← Back", onClick = onBack)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(Color(0x14FFFFFF))
                .border(1.dp, GlassBorder, CircleShape)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("SRS Bank (${srsPhrases.size})", "Past Calls (${records.size})").forEachIndexed { i, lbl ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (tab == i) Color(0x2EFFFFFF) else Color.Transparent)
                        .clickable { tab = i }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        lbl,
                        color = if (tab == i) Color.White else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (tab == 0) {
            if (srsPhrases.isEmpty()) {
                GlassPanel {
                    Text(
                        "No phrases saved yet. Every call automatically collects key German phrases into your spaced-repetition memory bank.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            } else {
                srsPhrases.forEach { p ->
                    GlassPanel {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { speaker.speakGerman(p.german, 0.75f) }
                            ) {
                                Text(
                                    "${p.german}  🔊",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(p.english, color = TextMuted, fontSize = 13.sp)
                                if (p.phonetic.isNotBlank()) {
                                    Text(p.phonetic, color = WarmAmber, fontSize = 11.sp)
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Box ${p.box}/5",
                                    color = if (p.box >= 4) Color(0xFF86EFAC) else TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "×",
                                    color = TextMuted,
                                    fontSize = 18.sp,
                                    modifier = Modifier
                                        .clickable { onRemovePhrase(p.german) }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (records.isEmpty()) {
                GlassPanel {
                    Text("No completed calls yet.", color = TextMuted, fontSize = 13.sp)
                }
            } else {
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
                                    "${rec.methodLabel} · ${rec.completedSteps}/${rec.totalSteps} steps · $dur",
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
    }
}

@Composable
private fun MetricBox(value: String, label: String, modifier: Modifier = Modifier) {
    GlassPanel(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        padding = PaddingValues(vertical = 12.dp, horizontal = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(label, color = TextMuted, fontSize = 11.sp)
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
