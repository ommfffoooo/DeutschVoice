package com.deutschvoice.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    private lateinit var storage: AppStorage
    private lateinit var audioEngine: LiveDuplexAudioEngine
    private val liveAgent = GeminiLiveAgent()
    private val analyzer = BackgroundProgressAnalyzer()
    private val persistErrorHandler = CoroutineExceptionHandler { _, _ -> }
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + persistErrorHandler)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        storage = AppStorage(this)
        audioEngine = LiveDuplexAudioEngine(this)

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                storage.saveLastCrash("${throwable.javaClass.simpleName}: ${throwable.message ?: "Unknown error"}")
            } catch (_: Throwable) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0A0A0D),
                    surface = Color(0xFF16161B),
                    primary = Color(0xFFF4F4F6),
                    onBackground = Color(0xFFF4F4F6),
                    onSurface = Color(0xFFF4F4F6)
                )
            ) {
                DeutschLiveVoiceScreen(
                    storage = storage,
                    audioEngine = audioEngine,
                    liveAgent = liveAgent,
                    analyzer = analyzer,
                    persistScope = persistScope
                )
            }
        }
    }

    override fun onDestroy() {
        liveAgent.disconnect()
        audioEngine.stop()
        super.onDestroy()
    }
}

private val BgGraphite = Color(0xFF0A0A0D)
private val TextMain = Color(0xFFF4F4F6)
private val TextMuted = Color(0xA6D4D4DA)
private val GlassBorder = Color(0x26FFFFFF)
private val GlassBorderStrong = Color(0x4DFFFFFF)
private val GlassFill = Brush.verticalGradient(
    listOf(Color(0x1EFFFFFF), Color(0x0BFFFFFF))
)
private val AccentGreen = Color(0xFF30D158)
private val AccentRed = Color(0xFFFF375F)
private val WarmAmber = Color(0xFFFED7AA)
private val CoolCyan = Color(0xFF93C5FD)

private fun loadTutorAvatar(context: Context): ImageBitmap? {
    val resId = context.resources.getIdentifier("tutor_avatar", "drawable", context.packageName)
    if (resId == 0) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, resId, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeResource(context.resources, resId, opts)?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

@Composable
fun DeutschLiveVoiceScreen(
    storage: AppStorage,
    audioEngine: LiveDuplexAudioEngine,
    liveAgent: GeminiLiveAgent,
    analyzer: BackgroundProgressAnalyzer,
    persistScope: CoroutineScope
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val avatarBitmap = remember(context) { loadTutorAvatar(context) }

    var apiKey by remember { mutableStateOf(storage.getApiKey()) }
    var keyDraft by remember { mutableStateOf(apiKey) }
    var showKeySheet by remember { mutableStateOf(apiKey.isBlank()) }
    var showProgressSheet by remember { mutableStateOf(false) }
    var showImportBox by remember { mutableStateOf(false) }
    var importDraft by remember { mutableStateOf("") }
    var importNotice by remember { mutableStateOf("") }
    var showCaptions by remember { mutableStateOf(true) }
    var micMode by remember { mutableStateOf(storage.getMicMode()) }

    var unitProgressMap by remember { mutableStateOf(storage.loadUnitProgressMap()) }
    var vocabWords by remember { mutableStateOf(storage.loadVocabWords()) }
    var checkpoint by remember { mutableStateOf(storage.loadCheckpoint()) }
    var totalSpeakingSec by remember { mutableIntStateOf(storage.getTotalSpeakingSeconds()) }

    var activePlan by remember {
        mutableStateOf(
            BackgroundCurriculum.pickNextPlan(
                progressMap = unitProgressMap,
                allWords = vocabWords,
                checkpoint = checkpoint
            )
        )
    }

    var orbState by remember { mutableStateOf(VoiceOrbState.IDLE) }
    var isMuted by remember { mutableStateOf(false) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var aiLevel by remember { mutableFloatStateOf(0f) }
    var activeModelLabel by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Tap to start") }
    var masteryNotice by remember { mutableStateOf("") }
    var errorBanner by remember {
        mutableStateOf(
            storage.getLastCrash().also {
                if (it.isNotBlank()) storage.clearLastCrash()
            }
        )
    }

    var liveCaption by remember { mutableStateOf("") }
    var liveUserCaption by remember { mutableStateOf("") }
    var sessionSeconds by remember { mutableIntStateOf(0) }
    var spokenTurns by remember { mutableIntStateOf(0) }
    var lastAnalyzedIndex by remember { mutableIntStateOf(0) }
    var autoReconnectCount by remember { mutableIntStateOf(0) }

    val sessionTranscript = remember { mutableStateListOf<TranscriptLine>() }
    val aiBuffer = remember { StringBuilder() }
    val userBuffer = remember { StringBuilder() }

    val aiRespondingFlag = remember { AtomicBoolean(false) }
    val nudgedThisTurn = remember { AtomicBoolean(false) }
    val lastUserActivityMs = remember { AtomicLong(0L) }
    val lastRealMicSpeechMs = remember { AtomicLong(0L) }

    // Keep screen awake during active voice sessions so Android doesn't cut off mic/WebSocket
    LaunchedEffect(orbState) {
        val win = (context as? ComponentActivity)?.window
        if (orbState != VoiceOrbState.IDLE) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(unitProgressMap, vocabWords, checkpoint, orbState) {
        if (orbState == VoiceOrbState.IDLE) {
            activePlan = BackgroundCurriculum.pickNextPlan(
                progressMap = unitProgressMap,
                allWords = vocabWords,
                checkpoint = checkpoint
            )
        }
    }

    // Open-Mic-only fallback watchdog
    LaunchedEffect(orbState, micMode) {
        if (micMode == MicMode.OPEN_MIC && orbState == VoiceOrbState.LISTENING) {
            while (micMode == MicMode.OPEN_MIC && orbState == VoiceOrbState.LISTENING) {
                delay(450)
                val heardSoFar = userBuffer.toString().trim()
                val now = System.currentTimeMillis()
                val lastTransAt = lastUserActivityMs.get()
                val lastMicAt = lastRealMicSpeechMs.get()
                val silentSinceText = now - lastTransAt
                val recentRealSpeech = lastMicAt > 0L && (now - lastMicAt) <= 9000L

                if (
                    heardSoFar.length >= 4 &&
                    heardSoFar.any { it.isLetter() } &&
                    lastTransAt > 0L &&
                    recentRealSpeech &&
                    silentSinceText >= 3400L &&
                    !aiRespondingFlag.get() &&
                    nudgedThisTurn.compareAndSet(false, true)
                ) {
                    aiRespondingFlag.set(true)
                    liveAgent.sendQuickNudge(
                        "The learner replied: \"$heardSoFar\". Check for any English words inside German, give brief helpful English feedback, and continue with the next step."
                    )
                }
            }
        }
    }

    fun saveImmediateRawCheckpoint() {
        val snapshot = sessionTranscript.toList()
        if (snapshot.isEmpty()) return
        val existing = storage.loadCheckpoint()?.takeIf {
            it.unitId == activePlan.unit.id && it.lessonStep == activePlan.lesson.stepNumber
        }
        val activePoolWords = vocabWords.filter { it.isLearning }.take(4).map { it.german }
        val cp = SessionCheckpoint(
            unitId = activePlan.unit.id,
            lessonStep = activePlan.lesson.stepNumber,
            lastSummary = existing?.lastSummary.orEmpty(),
            activeWords = activePoolWords.ifEmpty { existing?.activeWords.orEmpty() },
            recentExchanges = snapshot.takeLast(6),
            updatedAtMs = System.currentTimeMillis()
        )
        storage.saveCheckpoint(cp, syncDisk = false)
        checkpoint = cp
    }

    fun commitUserTurn(text: String) {
        val u = text.trim()
        if (u.length < 2 || u.none { it.isLetter() }) return
        sessionTranscript.add(TranscriptLine(isUser = true, text = u))
        spokenTurns++
        unitProgressMap = storage.recordSpokenTurn(activePlan.unit.id)
        saveImmediateRawCheckpoint()
    }

    fun flushBuffers() {
        val u = userBuffer.toString().trim()
        userBuffer.clear()
        if (u.isNotEmpty()) {
            commitUserTurn(u)
        }
        val a = aiBuffer.toString().trim()
        if (a.isNotEmpty()) {
            sessionTranscript.add(TranscriptLine(isUser = false, text = a))
            aiBuffer.clear()
            saveImmediateRawCheckpoint()
        }
    }

    fun runBackgroundAnalysis(isFinal: Boolean) {
        val snapshot = sessionTranscript.toList()
        val sliceStart = lastAnalyzedIndex.coerceIn(0, snapshot.size)
        val sliceEnd = snapshot.size
        if (apiKey.isBlank() || sliceEnd - sliceStart < 2) return
        val newSlice = snapshot.subList(sliceStart, sliceEnd)

        val snapshotUnit = activePlan.unit
        val snapshotLesson = activePlan.lesson
        val snapshotRecent = snapshot.takeLast(6)
        val liveWords = vocabWords
        val currentUnitWords = liveWords.filter { it.unitId == snapshotUnit.id }.take(20)
        val currentWeak = liveWords.filter { it.isWeak || it.isDue() }.take(10)
        val currentKnown = liveWords.filter { it.isKnown }.take(40)
        val prevSummary = checkpoint?.takeIf {
            it.unitId == snapshotUnit.id && it.lessonStep == snapshotLesson.stepNumber
        }?.lastSummary.orEmpty()

        lastAnalyzedIndex = sliceEnd

        persistScope.launch {
            try {
                val analysis = analyzer.analyzeSession(
                    apiKey = apiKey,
                    unit = snapshotUnit,
                    lesson = snapshotLesson,
                    transcript = newSlice,
                    unitWords = currentUnitWords,
                    weakWords = currentWeak,
                    knownWords = currentKnown,
                    previousSummary = prevSummary
                )
                if (analysis == null) {
                    withContext(Dispatchers.Main) {
                        if (lastAnalyzedIndex == sliceEnd) {
                            lastAnalyzedIndex = sliceStart
                        }
                    }
                    return@launch
                }

                val outcome = storage.applyMasteryAnalysis(
                    unit = snapshotUnit,
                    lesson = snapshotLesson,
                    wordUpdates = analysis.wordUpdates,
                    turnResults = analysis.turnResults,
                    weakPoints = analysis.weakPoints,
                    readyToPassMastery = analysis.readyToPassMastery
                )

                val updatedCp = if (outcome.lessonJustUnlocked) {
                    null
                } else {
                    SessionCheckpoint(
                        unitId = snapshotUnit.id,
                        lessonStep = snapshotLesson.stepNumber,
                        lastSummary = analysis.resumeSummary.ifBlank { prevSummary },
                        activeWords = analysis.activeWords,
                        recentExchanges = snapshotRecent,
                        updatedAtMs = System.currentTimeMillis()
                    ).also { storage.saveCheckpoint(it, syncDisk = true) }
                }

                withContext(Dispatchers.Main) {
                    vocabWords = outcome.updatedWords
                    unitProgressMap = outcome.updatedProgressMap
                    checkpoint = updatedCp

                    if (outcome.statusBanner.isNotBlank()) {
                        masteryNotice = outcome.statusBanner
                    }

                    val refreshedPlan = BackgroundCurriculum.pickNextPlan(
                        progressMap = outcome.updatedProgressMap,
                        allWords = outcome.updatedWords,
                        checkpoint = updatedCp
                    )

                    if (outcome.lessonJustUnlocked) {
                        activePlan = refreshedPlan
                        if (!isFinal && orbState != VoiceOrbState.IDLE && orbState != VoiceOrbState.CONNECTING) {
                            sessionTranscript.clear()
                            lastAnalyzedIndex = 0
                            liveAgent.notifyLessonTransition(refreshedPlan, outcome.unitJustMastered)
                        }
                    } else if (isFinal && orbState == VoiceOrbState.IDLE) {
                        activePlan = refreshedPlan
                    } else {
                        activePlan = activePlan.copy(
                            progress = outcome.updatedProgressMap[snapshotUnit.id] ?: activePlan.progress
                        )
                    }
                }
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    if (lastAnalyzedIndex == sliceEnd) {
                        lastAnalyzedIndex = sliceStart
                    }
                }
            }
        }
    }

    fun closeManualCaptureIfActive() {
        if (micMode == MicMode.TAP_TO_TALK && orbState == VoiceOrbState.LISTENING) {
            audioEngine.setManualCapturing(false)
            liveAgent.sendActivityEnd()
        }
    }

    fun skipUnitManually() {
        closeManualCaptureIfActive()
        val updatedMap = storage.skipUnitNow(activePlan.unit.id)
        unitProgressMap = updatedMap
        checkpoint = null
        masteryNotice = ""
        val nextPlan = BackgroundCurriculum.pickNextPlan(
            progressMap = updatedMap,
            allWords = vocabWords,
            checkpoint = null
        )
        activePlan = nextPlan

        if (orbState != VoiceOrbState.IDLE && orbState != VoiceOrbState.CONNECTING) {
            audioEngine.interruptPlayback()
            aiBuffer.clear()
            userBuffer.clear()
            sessionTranscript.clear()
            lastAnalyzedIndex = 0
            liveCaption = ""
            liveUserCaption = ""
            lastUserActivityMs.set(0L)
            lastRealMicSpeechMs.set(0L)
            aiRespondingFlag.set(true)
            nudgedThisTurn.set(true)
            if (isMuted) {
                isMuted = false
                audioEngine.setMuted(false)
            }
            orbState = if (micMode == MicMode.TAP_TO_TALK) VoiceOrbState.THINKING else VoiceOrbState.LISTENING
            statusText = "Starting Unit ${nextPlan.unit.number}..."
            liveAgent.notifyLessonTransition(nextPlan, unitMastered = true)
        }
    }

    fun endLiveSession(saveInBackground: Boolean = true) {
        val elapsed = sessionSeconds
        flushBuffers()

        if (saveInBackground) {
            saveImmediateRawCheckpoint()
            if (elapsed >= 8) {
                totalSpeakingSec = storage.addSpeakingSeconds(elapsed)
            }
            runBackgroundAnalysis(isFinal = true)
        }

        liveAgent.disconnect()
        audioEngine.stop()

        aiRespondingFlag.set(false)
        nudgedThisTurn.set(false)
        lastUserActivityMs.set(0L)
        lastRealMicSpeechMs.set(0L)
        orbState = VoiceOrbState.IDLE
        isMuted = false
        micLevel = 0f
        aiLevel = 0f
        sessionSeconds = 0
        spokenTurns = 0
        lastAnalyzedIndex = 0
        autoReconnectCount = 0
        sessionTranscript.clear()
        liveUserCaption = ""
        statusText = "Tap to start"
    }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && orbState != VoiceOrbState.IDLE) {
                flushBuffers()
                saveImmediateRawCheckpoint()
                if (sessionSeconds >= 8) {
                    totalSpeakingSec = storage.addSpeakingSeconds(sessionSeconds)
                    sessionSeconds = 0
                }
                runBackgroundAnalysis(isFinal = false)
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
        }
    }

    fun startLiveSession(modeToUse: MicMode = micMode, isReconnect: Boolean = false) {
        if (apiKey.isBlank()) {
            showKeySheet = true
            return
        }
        if (!isReconnect) {
            errorBanner = ""
            masteryNotice = ""
            autoReconnectCount = 0
            sessionSeconds = 0
            spokenTurns = 0
        }
        liveCaption = ""
        liveUserCaption = ""
        aiBuffer.clear()
        userBuffer.clear()
        sessionTranscript.clear()
        lastAnalyzedIndex = 0
        isMuted = false
        aiRespondingFlag.set(true)
        nudgedThisTurn.set(false)
        lastUserActivityMs.set(0L)
        lastRealMicSpeechMs.set(0L)
        orbState = VoiceOrbState.CONNECTING
        statusText = when {
            isReconnect -> "Reconnecting (${modeToUse.pillLabel})..."
            activePlan.checkpoint != null -> "Resuming L${activePlan.lesson.stepNumber}/7 (${modeToUse.pillLabel})..."
            else -> "Connecting (${modeToUse.pillLabel})..."
        }

        val plan = activePlan
        val isTapMode = (modeToUse == MicMode.TAP_TO_TALK)

        liveAgent.connect(
            apiKey = apiKey,
            plan = plan,
            micMode = modeToUse,
            listener = object : GeminiLiveAgent.Callbacks {
                override fun onConnected(modelName: String) {
                    scope.launch {
                        activeModelLabel = modelName
                        val audioOk = withContext(Dispatchers.IO) {
                            audioEngine.start(
                                manualMode = isTapMode,
                                onMicPcm16k = { pcm -> liveAgent.sendMicAudioChunk(pcm) },
                                onMicLevel = { lvl ->
                                    micLevel = lvl
                                    if (lvl > 0.05f) {
                                        lastRealMicSpeechMs.set(System.currentTimeMillis())
                                        if (userBuffer.isNotEmpty()) {
                                            lastUserActivityMs.set(System.currentTimeMillis())
                                        }
                                    }
                                },
                                onAiLevel = { lvl -> aiLevel = lvl },
                                onAiSpeaking = { speaking ->
                                    if (orbState != VoiceOrbState.IDLE) {
                                        if (speaking) {
                                            if (isTapMode) {
                                                audioEngine.setManualCapturing(false)
                                                liveAgent.sendActivityEnd()
                                            }
                                            orbState = VoiceOrbState.SPEAKING
                                            statusText = if (isTapMode) {
                                                "Speaking · tap orb to interrupt"
                                            } else {
                                                "Speaking · interrupt anytime"
                                            }
                                        } else {
                                            if (isTapMode) {
                                                if (orbState != VoiceOrbState.LISTENING && orbState != VoiceOrbState.THINKING) {
                                                    orbState = VoiceOrbState.READY
                                                    statusText = "Tap orb to speak"
                                                }
                                            } else {
                                                orbState = if (isMuted) VoiceOrbState.MUTED else VoiceOrbState.LISTENING
                                                statusText = if (isMuted) "Muted" else "Listening..."
                                            }
                                        }
                                    }
                                }
                            )
                        }
                        if (audioOk) {
                            if (isTapMode) {
                                orbState = VoiceOrbState.THINKING
                                statusText = "Starting..."
                            } else {
                                orbState = VoiceOrbState.LISTENING
                                statusText = "Listening..."
                            }
                        } else {
                            errorBanner = "Microphone failed to start."
                            endLiveSession(saveInBackground = false)
                        }
                    }
                }

                override fun onAiAudioChunk(pcm24k: ByteArray) {
                    aiRespondingFlag.set(true)
                    audioEngine.enqueueAiPcm24k(pcm24k)
                }

                override fun onAiTranscriptDelta(text: String) {
                    aiRespondingFlag.set(true)
                    scope.launch {
                        val u = userBuffer.toString().trim()
                        userBuffer.clear()
                        lastUserActivityMs.set(0L)
                        if (u.isNotEmpty()) {
                            commitUserTurn(u)
                        }
                        aiBuffer.append(text)
                        liveCaption = aiBuffer.toString().trim()
                    }
                }

                override fun onUserTranscriptDelta(text: String) {
                    if (text.none { it.isLetterOrDigit() }) return
                    lastUserActivityMs.set(System.currentTimeMillis())
                    nudgedThisTurn.set(false)
                    scope.launch {
                        userBuffer.append(text)
                        liveUserCaption = userBuffer.toString().trim()
                    }
                }

                override fun onInterrupted() {
                    aiRespondingFlag.set(false)
                    audioEngine.interruptPlayback()
                    scope.launch {
                        if (aiBuffer.isNotEmpty()) {
                            sessionTranscript.add(TranscriptLine(false, aiBuffer.toString().trim()))
                            aiBuffer.clear()
                            saveImmediateRawCheckpoint()
                        }
                    }
                }

                override fun onTurnComplete() {
                    aiRespondingFlag.set(false)
                    scope.launch {
                        autoReconnectCount = 0
                        val finishedText = aiBuffer.toString().trim()
                        if (finishedText.isNotEmpty()) {
                            sessionTranscript.add(TranscriptLine(false, finishedText))
                            aiBuffer.clear()
                            saveImmediateRawCheckpoint()
                        }

                        if (isTapMode && orbState == VoiceOrbState.THINKING) {
                            orbState = VoiceOrbState.READY
                            statusText = "Tap orb to speak"
                        }

                        if (spokenTurns > 0 && spokenTurns % 2 == 0) {
                            runBackgroundAnalysis(isFinal = false)
                        }

                        val lower = finishedText.lowercase()
                        val looksLikeDeadEnd = finishedText.isNotEmpty() &&
                            finishedText.length < 40 &&
                            !finishedText.contains("?") &&
                            !lower.contains("repeat") &&
                            !lower.contains("say") &&
                            !lower.contains("try") &&
                            !lower.contains("german") &&
                            !lower.contains("catch") &&
                            !lower.contains("ahead")

                        if (looksLikeDeadEnd && spokenTurns > 0 && nudgedThisTurn.compareAndSet(false, true)) {
                            delay(950)
                            val waitingCleanly = if (isTapMode) {
                                orbState == VoiceOrbState.READY
                            } else {
                                orbState == VoiceOrbState.LISTENING
                            }
                            if (waitingCleanly && userBuffer.isEmpty() && !aiRespondingFlag.get()) {
                                aiRespondingFlag.set(true)
                                liveAgent.sendQuickNudge(
                                    "Continue immediately with the next short exercise for this lesson in clear English."
                                )
                            }
                        }
                    }
                }

                override fun onError(message: String) {
                    scope.launch {
                        if (orbState != VoiceOrbState.IDLE && autoReconnectCount < 2 && spokenTurns > 0) {
                            autoReconnectCount++
                            flushBuffers()
                            saveImmediateRawCheckpoint()
                            audioEngine.stop()
                            statusText = "Reconnecting..."
                            delay(700)
                            activePlan = BackgroundCurriculum.pickNextPlan(
                                progressMap = unitProgressMap,
                                allWords = vocabWords,
                                checkpoint = checkpoint
                            )
                            startLiveSession(modeToUse, isReconnect = true)
                        } else {
                            errorBanner = message
                            endLiveSession(saveInBackground = true)
                        }
                    }
                }

                override fun onClosed(code: Int, reason: String) {
                    scope.launch {
                        if (orbState == VoiceOrbState.IDLE) return@launch
                        if (code != 1000 && autoReconnectCount < 2) {
                            autoReconnectCount++
                            flushBuffers()
                            saveImmediateRawCheckpoint()
                            audioEngine.stop()
                            statusText = "Reconnecting ($code)..."
                            delay(700)
                            activePlan = BackgroundCurriculum.pickNextPlan(
                                progressMap = unitProgressMap,
                                allWords = vocabWords,
                                checkpoint = checkpoint
                            )
                            startLiveSession(modeToUse, isReconnect = true)
                        } else {
                            if (code != 1000) {
                                val detail = reason.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""
                                errorBanner = "Voice session ended ($code$detail). Tap orb to resume."
                            }
                            endLiveSession(saveInBackground = true)
                        }
                    }
                }
            }
        )
    }

    fun toggleMicMode() {
        val nextMode = if (micMode == MicMode.TAP_TO_TALK) MicMode.OPEN_MIC else MicMode.TAP_TO_TALK
        micMode = nextMode
        storage.saveMicMode(nextMode)

        if (orbState != VoiceOrbState.IDLE && orbState != VoiceOrbState.CONNECTING) {
            flushBuffers()
            saveImmediateRawCheckpoint()
            liveAgent.disconnect()
            audioEngine.stop()
            orbState = VoiceOrbState.CONNECTING
            statusText = "Switching to ${nextMode.label}..."
            scope.launch {
                delay(300)
                activePlan = BackgroundCurriculum.pickNextPlan(
                    progressMap = unitProgressMap,
                    allWords = vocabWords,
                    checkpoint = checkpoint
                )
                startLiveSession(nextMode, isReconnect = true)
            }
        }
    }

    val neededPermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }.toTypedArray()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            startLiveSession(micMode)
        } else {
            errorBanner = "Microphone permission is required."
        }
    }

    fun onOrbTapped() {
        if (orbState == VoiceOrbState.IDLE) {
            val micOk = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val btOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            if (micOk && btOk) {
                startLiveSession(micMode)
            } else {
                permLauncher.launch(neededPermissions)
            }
            return
        }

        if (micMode == MicMode.TAP_TO_TALK) {
            when (orbState) {
                VoiceOrbState.READY, VoiceOrbState.SPEAKING, VoiceOrbState.THINKING, VoiceOrbState.MUTED -> {
                    audioEngine.interruptPlayback()
                    aiRespondingFlag.set(false)
                    userBuffer.clear()
                    liveUserCaption = ""
                    isMuted = false
                    audioEngine.setMuted(false)
                    liveAgent.sendActivityStart()
                    audioEngine.setManualCapturing(true)
                    orbState = VoiceOrbState.LISTENING
                    statusText = "Listening — tap orb to send"
                }
                VoiceOrbState.LISTENING -> {
                    audioEngine.setManualCapturing(false)
                    orbState = VoiceOrbState.THINKING
                    statusText = "Thinking..."
                    aiRespondingFlag.set(true)
                    scope.launch {
                        delay(100)
                        liveAgent.sendActivityEnd()
                    }
                }
                else -> {}
            }
        } else {
            when (orbState) {
                VoiceOrbState.SPEAKING -> {
                    audioEngine.interruptPlayback()
                    aiRespondingFlag.set(false)
                    if (isMuted) {
                        isMuted = false
                        audioEngine.setMuted(false)
                    }
                    orbState = VoiceOrbState.LISTENING
                    statusText = "Listening..."
                }
                VoiceOrbState.MUTED -> {
                    isMuted = false
                    audioEngine.setMuted(false)
                    orbState = VoiceOrbState.LISTENING
                    statusText = "Listening..."
                }
                else -> {}
            }
        }
    }

    LaunchedEffect(orbState) {
        if (orbState != VoiceOrbState.IDLE && orbState != VoiceOrbState.CONNECTING) {
            while (true) {
                delay(1000)
                sessionSeconds++
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            liveAgent.disconnect()
            audioEngine.stop()
        }
    }

    val liveProgress = unitProgressMap[activePlan.unit.id] ?: activePlan.progress
    val masteredUnitsCount = BackgroundCurriculum.units.count { unitProgressMap[it.id]?.isUnitMastered == true }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgGraphite)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x26FFFFFF), Color(0x0B9CA3AF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.5f, size.height * 0.42f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GlassPill(
                    label = "S${activePlan.unit.section.number} · U${activePlan.unit.number}/60 · L${activePlan.lesson.stepNumber}/7",
                    onClick = {
                        importNotice = ""
                        showProgressSheet = true
                    }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassPill(
                        label = micMode.pillLabel,
                        active = true,
                        onClick = { toggleMicMode() }
                    )
                    GlassPill(
                        label = if (showCaptions) "CC" else "CC Off",
                        active = showCaptions,
                        onClick = { showCaptions = !showCaptions }
                    )
                    GlassPill(
                        label = "Key",
                        active = apiKey.isBlank(),
                        onClick = {
                            keyDraft = apiKey
                            showKeySheet = true
                        }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                FluidVoiceOrb(
                    state = orbState,
                    micLevel = micLevel,
                    aiLevel = aiLevel,
                    avatarBitmap = avatarBitmap,
                    onClick = { onOrbTapped() }
                )

                Spacer(Modifier.height(18.dp))

                Text(
                    statusText,
                    color = when (orbState) {
                        VoiceOrbState.LISTENING -> Color(0xFF86EFAC)
                        VoiceOrbState.READY -> WarmAmber
                        else -> TextMain
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(6.dp))

                val turnsShown = liveProgress.currentLessonTurns.coerceAtMost(activePlan.lesson.targetTurns)
                val subLabel = if (orbState == VoiceOrbState.IDLE) {
                    val knownCount = vocabWords.count { it.isKnown }
                    if (activePlan.checkpoint != null) {
                        "Resume U${activePlan.unit.number}: ${activePlan.lesson.shortTitle} ($turnsShown/${activePlan.lesson.targetTurns})"
                    } else {
                        "${activePlan.unit.title} · ${activePlan.lesson.shortTitle} · $masteredUnitsCount/60 units · $knownCount known"
                    }
                } else {
                    val mins = sessionSeconds / 60
                    val secs = sessionSeconds % 60
                    val acc = if (liveProgress.recentTurnResults.isNotEmpty()) {
                        " · ${liveProgress.rollingAccuracyPercent()}%"
                    } else ""
                    "${activePlan.unit.title} · L${activePlan.lesson.stepNumber}/7 ($turnsShown/${activePlan.lesson.targetTurns}$acc) · ${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
                }
                Text(
                    subLabel,
                    color = TextMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )

                if (masteryNotice.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        masteryNotice,
                        color = Color(0xFF86EFAC),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }

                if (errorBanner.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        errorBanner,
                        color = WarmAmber,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }

                if (showCaptions && (liveCaption.isNotBlank() || liveUserCaption.isNotBlank())) {
                    Spacer(Modifier.height(18.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(GlassFill)
                            .border(1.dp, GlassBorder, RoundedCornerShape(22.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (liveUserCaption.isNotBlank()) {
                            Text(
                                "You: $liveUserCaption",
                                color = TextMuted,
                                fontSize = 12.sp,
                                maxLines = 2
                            )
                        }
                        if (liveCaption.isNotBlank()) {
                            Text(
                                liveCaption,
                                color = Color.White,
                                fontSize = 15.sp,
                                lineHeight = 21.sp,
                                maxLines = 4
                            )
                        }
                    }
                }
            }

            if (orbState == VoiceOrbState.IDLE) {
                Text(
                    "60 mastery-gated units · 7 lessons each · Tap top-left for course path",
                    color = Color(0x66D4D4DA),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 14.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (micMode == MicMode.TAP_TO_TALK) {
                        val isTalkingNow = orbState == VoiceOrbState.LISTENING
                        OrbControlButton(
                            icon = if (isTalkingNow) "✓" else "🎤",
                            label = if (isTalkingNow) "Send" else "Speak",
                            active = isTalkingNow,
                            containerColor = if (isTalkingNow) AccentGreen else null,
                            onClick = { onOrbTapped() }
                        )
                    } else {
                        OrbControlButton(
                            icon = if (isMuted) "🔇" else "🎤",
                            label = if (isMuted) "Unmute" else "Mute",
                            active = isMuted,
                            onClick = {
                                isMuted = !isMuted
                                audioEngine.setMuted(isMuted)
                                orbState = if (isMuted) VoiceOrbState.MUTED else VoiceOrbState.LISTENING
                                statusText = if (isMuted) "Muted" else "Listening..."
                            }
                        )
                    }

                    OrbControlButton(
                        icon = "?",
                        label = "Explain",
                        onClick = {
                            closeManualCaptureIfActive()
                            audioEngine.interruptPlayback()
                            aiRespondingFlag.set(true)
                            nudgedThisTurn.set(true)
                            if (micMode == MicMode.TAP_TO_TALK) {
                                orbState = VoiceOrbState.THINKING
                                statusText = "Explaining..."
                            }
                            liveAgent.sendQuickNudge(
                                "Explain that word or grammar rule clearly in English with one short example, then let me try again."
                            )
                        }
                    )

                    OrbControlButton(
                        icon = "✕",
                        label = "End",
                        containerColor = AccentRed,
                        onClick = { endLiveSession(saveInBackground = true) }
                    )
                }
            }
        }

        if (showKeySheet) {
            GlassOverlaySheet(onDismiss = { if (apiKey.isNotBlank()) showKeySheet = false }) {
                Text(
                    "GEMINI LIVE API KEY",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Stored only on your phone. Used for real-time voice streaming.",
                    color = TextMuted,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    placeholder = { Text("AIza...", color = Color(0x73D4D4DA)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = GlassBorderStrong,
                        unfocusedBorderColor = GlassBorder,
                        focusedContainerColor = Color(0x99121216),
                        unfocusedContainerColor = Color(0x99121216),
                        cursorColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable {
                            val clean = keyDraft.trim()
                            if (clean.isNotEmpty()) {
                                apiKey = clean
                                storage.saveApiKey(clean)
                                showKeySheet = false
                                errorBanner = ""
                            }
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Save & Ready", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }

        if (showProgressSheet) {
            val totalLessonsInCourse = BackgroundCurriculum.units.size * LessonType.entries.size
            val completedLessonsTotal = BackgroundCurriculum.units.sumOf { u ->
                unitProgressMap[u.id]?.completedLessons ?: 0
            }
            val knowledgePct = ((completedLessonsTotal * 100.0) / totalLessonsInCourse.toDouble()).toInt().coerceIn(0, 100)
            val knownCount = vocabWords.count { it.isKnown }
            val dueCount = vocabWords.count { it.isDue() }
            val learningCount = vocabWords.count { it.isLearning }
            val curProg = unitProgressMap[activePlan.unit.id] ?: UnitProgress(activePlan.unit.id)
            val knownLookup = remember(vocabWords) { BackgroundCurriculum.buildKnownLookupSet(vocabWords) }
            val (unitKnownKw, unitTotalKw) = BackgroundCurriculum.keywordCoverage(activePlan.unit, knownLookup)

            GlassOverlaySheet(onDismiss = { showProgressSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Course Path & Vocab", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        GlassPill(label = "Close", onClick = { showProgressSheet = false })
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${activePlan.unit.section.title} (${activePlan.unit.section.cefrLabel}) · Knowledge $knowledgePct%",
                        color = CoolCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Unit ${activePlan.unit.number}/60: ${activePlan.unit.title}",
                        color = WarmAmber,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        activePlan.unit.grammarFocus,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    if (unitTotalKw > 0) {
                        Text(
                            "Unit vocab known: $unitKnownKw/$unitTotalKw",
                            color = Color(0xFF86EFAC),
                            fontSize = 11.sp
                        )
                    }
                    if (curProg.needsRetryReason.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(curProg.needsRetryReason, color = WarmAmber, fontSize = 11.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        "UNIT ${activePlan.unit.number} LESSONS (MASTERY-GATED)",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        LessonType.entries.forEachIndexed { idx, lesson ->
                            val isDone = idx < curProg.completedLessons
                            val isCurrent = idx == curProg.completedLessons && !curProg.isUnitMastered
                            val icon = when {
                                isDone -> "✓"
                                isCurrent -> "●"
                                else -> "🔒"
                            }
                            val statusRight = when {
                                isDone -> "Passed"
                                isCurrent -> {
                                    val accStr = if (curProg.recentTurnResults.isNotEmpty()) {
                                        " · ${curProg.rollingAccuracyPercent()}%"
                                    } else ""
                                    "${curProg.currentLessonTurns}/${lesson.targetTurns}$accStr (≥${lesson.passAccuracy}%)"
                                }
                                else -> "Locked"
                            }
                            val rowColor = when {
                                isDone -> Color(0xFF86EFAC)
                                isCurrent -> Color.White
                                else -> Color(0x66D4D4DA)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "$icon  ${lesson.stepNumber}. ${lesson.shortTitle}",
                                    color = rowColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    statusRight,
                                    color = if (isCurrent) WarmAmber else rowColor,
                                    fontSize = 11.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = {
                            (completedLessonsTotal.toFloat() / totalLessonsInCourse.toFloat()).coerceIn(0.02f, 1f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = AccentGreen,
                        trackColor = Color(0x22FFFFFF),
                        strokeCap = StrokeCap.Round
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "$masteredUnitsCount/60 units · $completedLessonsTotal/$totalLessonsInCourse lessons · ${totalSpeakingSec / 60} min",
                        color = TextMuted,
                        fontSize = 11.sp
                    )

                    val sectionBreakdown = CourseSection.entries.joinToString(" · ") { sec ->
                        val secUnits = BackgroundCurriculum.units.filter { it.section == sec }
                        val done = secUnits.count { unitProgressMap[it.id]?.isUnitMastered == true }
                        "S${sec.number}: $done/${secUnits.size}"
                    }
                    Text(sectionBreakdown, color = CoolCyan, fontSize = 10.sp)

                    Text(
                        "$learningCount learning · $dueCount due · $knownCount known",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    if (activeModelLabel.isNotBlank()) {
                        Text("Live engine: $activeModelLabel", color = Color(0x80D4D4DA), fontSize = 10.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassPill(
                            label = if (showImportBox) "Hide Import" else "+ Add Known Words",
                            active = showImportBox,
                            onClick = { showImportBox = !showImportBox }
                        )
                        if (vocabWords.isNotEmpty()) {
                            GlassPill(
                                label = "Copy Bank",
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("GermanVocab", storage.exportKnownWordsText()))
                                    importNotice = "Copied ${vocabWords.size} words to clipboard."
                                }
                            )
                        }
                    }

                    if (showImportBox) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = importDraft,
                            onValueChange = { importDraft = it },
                            placeholder = {
                                Text(
                                    "Type or paste known words (comma or new line):\nKaffee — coffee\ndanke, bitte, Wasser",
                                    color = Color(0x73D4D4DA),
                                    fontSize = 12.sp
                                )
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = GlassBorderStrong,
                                unfocusedBorderColor = GlassBorder,
                                focusedContainerColor = Color(0x99121216),
                                unfocusedContainerColor = Color(0x99121216),
                                cursorColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        GlassPill(
                            label = "Save Known Words",
                            active = true,
                            onClick = {
                                if (importDraft.isNotBlank()) {
                                    val (syncResult, addedCount) = storage.importKnownWords(importDraft)
                                    vocabWords = syncResult.updatedWords
                                    unitProgressMap = syncResult.updatedProgressMap
                                    checkpoint = storage.loadCheckpoint()
                                    val refreshed = BackgroundCurriculum.pickNextPlan(
                                        progressMap = syncResult.updatedProgressMap,
                                        allWords = syncResult.updatedWords,
                                        checkpoint = checkpoint
                                    )
                                    if (orbState == VoiceOrbState.IDLE) {
                                        activePlan = refreshed
                                    }
                                    importDraft = ""
                                    showImportBox = false
                                    val creditNote = if (syncResult.newlyCreditedUnits > 0 || syncResult.newlyCreditedLessons > 0) {
                                        " · Credited ${syncResult.newlyCreditedUnits} units (${syncResult.newlyCreditedLessons} lessons) -> Now at U${refreshed.unit.number} L${refreshed.lesson.stepNumber}/7"
                                    } else ""
                                    importNotice = "Saved $addedCount words$creditNote"
                                }
                            }
                        )
                    }

                    if (importNotice.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(importNotice, color = Color(0xFF86EFAC), fontSize = 11.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Color(0x1FFFFFFF))
                    Spacer(Modifier.height(8.dp))

                    Text(
                        "WORD BANK (TAP WORD TO MARK KNOWN · × TO REMOVE)",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(145.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (vocabWords.isEmpty()) {
                            Text(
                                "No words yet. Start Lesson 1 to learn naturally, or tap '+ Add Known Words' above anytime.",
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        } else {
                            vocabWords.take(120).forEach { w ->
                                val (badgeText, badgeColor) = when {
                                    w.isDue() -> "Review · ${w.strengthPercent()}%" to WarmAmber
                                    w.isKnown -> "✓ ${w.strengthPercent()}%" to Color(0xFF86EFAC)
                                    else -> "Learning · ${w.strengthPercent()}%" to CoolCyan
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (w.english.isNotBlank()) "${w.german} — ${w.english}" else w.german,
                                        color = TextMain,
                                        fontSize = 13.sp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                if (!w.isKnown) {
                                                    val sync = storage.markWordKnown(w.german)
                                                    vocabWords = sync.updatedWords
                                                    unitProgressMap = sync.updatedProgressMap
                                                }
                                            }
                                            .padding(vertical = 2.dp)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            badgeText,
                                            color = badgeColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "×",
                                            color = TextMuted,
                                            fontSize = 16.sp,
                                            modifier = Modifier
                                                .clickable {
                                                    vocabWords = storage.removeWord(w.german)
                                                }
                                                .padding(horizontal = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassPill(
                            label = "Skip Unit ⏭",
                            onClick = {
                                skipUnitManually()
                                showProgressSheet = false
                            }
                        )
                        GlassPill(
                            label = "Clear Resume",
                            onClick = {
                                storage.clearCheckpoint()
                                checkpoint = null
                            }
                        )
                        GlassPill(
                            label = "Reset",
                            onClick = {
                                storage.resetProgress()
                                unitProgressMap = emptyMap()
                                vocabWords = emptyList()
                                checkpoint = null
                                totalSpeakingSec = 0
                                masteryNotice = ""
                                importNotice = ""
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FluidVoiceOrb(
    state: VoiceOrbState,
    micLevel: Float,
    aiLevel: Float,
    avatarBitmap: ImageBitmap?,
    onClick: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "liquidOrb")
    val phase1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "p1"
    )
    val phase2 by infinite.animateFloat(
        initialValue = (2.0 * PI).toFloat(),
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(5400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "p2"
    )
    val rippleCycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ripple"
    )

    val targetEnergy = when (state) {
        VoiceOrbState.SPEAKING -> (0.28f + aiLevel * 0.95f).coerceIn(0f, 1.25f)
        VoiceOrbState.LISTENING -> (0.18f + micLevel * 1.05f).coerceIn(0f, 1.25f)
        VoiceOrbState.CONNECTING, VoiceOrbState.THINKING -> 0.32f
        VoiceOrbState.READY -> 0.14f
        VoiceOrbState.IDLE -> 0.08f
        VoiceOrbState.MUTED -> 0.02f
    }

    val smoothEnergy by animateFloatAsState(
        targetValue = targetEnergy,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 240f),
        label = "springEnergy"
    )
    val safeEnergy = smoothEnergy.coerceIn(0f, 1.35f)

    val primaryTint = when (state) {
        VoiceOrbState.SPEAKING -> Color(0xFFE0F2FE)
        VoiceOrbState.LISTENING -> Color(0xFF86EFAC)
        VoiceOrbState.READY -> WarmAmber
        VoiceOrbState.CONNECTING, VoiceOrbState.THINKING -> Color(0xFFD4D4D8)
        VoiceOrbState.MUTED -> Color(0xFF71717A)
        VoiceOrbState.IDLE -> Color(0xFFE4E4E7)
    }
    val secondaryTint = when (state) {
        VoiceOrbState.SPEAKING -> Color(0xFF93C5FD)
        VoiceOrbState.LISTENING -> Color(0xFF34D399)
        VoiceOrbState.READY -> Color(0xFFFDBA74)
        VoiceOrbState.CONNECTING, VoiceOrbState.THINKING -> Color(0xFFA1A1AA)
        VoiceOrbState.MUTED -> Color(0xFF52525B)
        VoiceOrbState.IDLE -> Color(0xFFA1A1AA)
    }

    fun buildLiquidBlobPath(
        cx: Float,
        cy: Float,
        baseRadius: Float,
        amp1: Float,
        amp2: Float,
        f1: Int,
        f2: Int,
        p1: Float,
        p2: Float
    ): Path {
        val steps = 60
        val path = Path()
        for (i in 0..steps) {
            val angle = (2.0 * PI * i / steps).toFloat()
            val wobble = amp1 * sin(f1 * angle + p1) + amp2 * cos(f2 * angle + p2)
            val r = (baseRadius + wobble).coerceAtLeast(1f)
            val x = cx + r * cos(angle)
            val y = cy + r * sin(angle)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    Box(
        modifier = Modifier
            .size(270.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val coreR = size.minDimension * 0.285f
            val glowAlpha = (0.24f + safeEnergy * 0.18f).coerceIn(0f, 1f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryTint.copy(alpha = glowAlpha),
                        secondaryTint.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = coreR * (1.75f + safeEnergy * 0.35f)
                ),
                radius = coreR * (1.75f + safeEnergy * 0.35f),
                center = Offset(cx, cy)
            )

            if (state == VoiceOrbState.SPEAKING || state == VoiceOrbState.LISTENING ||
                state == VoiceOrbState.CONNECTING || state == VoiceOrbState.THINKING
            ) {
                val pulseR = coreR * (1.05f + rippleCycle * (0.62f + safeEnergy * 0.2f))
                val pulseAlpha = ((1f - rippleCycle) * (0.28f + safeEnergy * 0.2f)).coerceIn(0f, 0.5f)
                drawCircle(
                    color = primaryTint.copy(alpha = pulseAlpha),
                    radius = pulseR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }

            val wave1 = buildLiquidBlobPath(
                cx = cx,
                cy = cy,
                baseRadius = coreR * (1.13f + safeEnergy * 0.18f),
                amp1 = (4f + safeEnergy * 18f).dp.toPx(),
                amp2 = (3f + safeEnergy * 11f).dp.toPx(),
                f1 = 3,
                f2 = 5,
                p1 = phase1,
                p2 = phase2
            )
            drawPath(
                path = wave1,
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryTint.copy(alpha = 0.28f),
                        primaryTint.copy(alpha = 0.08f)
                    ),
                    center = Offset(cx, cy),
                    radius = coreR * 1.55f
                )
            )
            drawPath(
                path = wave1,
                color = primaryTint.copy(alpha = 0.26f),
                style = Stroke(width = 1.2.dp.toPx())
            )

            val wave2 = buildLiquidBlobPath(
                cx = cx,
                cy = cy,
                baseRadius = coreR * (1.07f + safeEnergy * 0.13f),
                amp1 = (3f + safeEnergy * 14f).dp.toPx(),
                amp2 = (2.5f + safeEnergy * 9f).dp.toPx(),
                f1 = 4,
                f2 = 2,
                p1 = phase2 * 1.3f,
                p2 = phase1
            )
            drawPath(
                path = wave2,
                color = primaryTint.copy(alpha = 0.22f)
            )
            drawPath(
                path = wave2,
                color = primaryTint.copy(alpha = 0.45f),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }

        val sphereScale = 1f + safeEnergy * 0.07f
        Box(
            modifier = Modifier
                .size(152.dp)
                .graphicsLayer {
                    scaleX = sphereScale
                    scaleY = sphereScale
                }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF3F3F46), Color(0xFF1C1C21), Color(0xFF0A0A0D))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (avatarBitmap != null) {
                Image(
                    bitmap = avatarBitmap,
                    contentDescription = "Voice Tutor Avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (state == VoiceOrbState.IDLE || state == VoiceOrbState.READY) {
                Text(
                    if (state == VoiceOrbState.READY) "Speak" else "Tap",
                    color = Color(0xCCFFFFFF),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0x40FFFFFF),
                            Color(0x08FFFFFF),
                            Color.Transparent,
                            Color(0x38000000)
                        )
                    ),
                    radius = r
                )
                drawCircle(
                    color = primaryTint.copy(alpha = 0.72f),
                    radius = r - 1.dp.toPx(),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

@Composable
private fun OrbControlButton(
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
                .size(58.dp)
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
        Spacer(Modifier.height(6.dp))
        Text(label, color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun GlassPill(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) Color(0x33FFFFFF) else Color(0x18FFFFFF))
            .border(1.dp, if (active) GlassBorderStrong else GlassBorder, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassOverlaySheet(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAA000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xEB18181D))
                .border(1.dp, GlassBorderStrong, RoundedCornerShape(26.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(20.dp)
        ) {
            content()
        }
    }
}
