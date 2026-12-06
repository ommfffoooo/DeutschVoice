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
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var storage: AppStorage
    private lateinit var voiceSpeaker: VoiceSpeaker
    private val wavRecorder = WavRecorder()
    private val geminiCoach = GeminiCoach()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        storage = AppStorage(this)
        voiceSpeaker = VoiceSpeaker(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0E0E11),
                    surface = Color(0xFF18181C),
                    primary = Color(0xFFE4E4E7),
                    onBackground = Color(0xFFF4F4F6),
                    onSurface = Color(0xFFF4F4F6)
                )
            ) {
                DeutschVoiceApp(
                    storage = storage,
                    voiceSpeaker = voiceSpeaker,
                    wavRecorder = wavRecorder,
                    geminiCoach = geminiCoach
                )
            }
        }
    }

    override fun onDestroy() {
        voiceSpeaker.shutdown()
        super.onDestroy()
    }
}

private val BgGraphite = Color(0xFF0E0E11)
private val TextPrimary = Color(0xFFF4F4F6)
private val TextSecondary = Color(0xB3D4D4DA)
private val GlassBorder = Color(0x26FFFFFF)
private val GlassBorderStrong = Color(0x4DFFFFFF)
private val GlassFillBrush = Brush.verticalGradient(
    listOf(Color(0x1CFFFFFF), Color(0x0AFFFFFF))
)
private val GlassDockBrush = Brush.verticalGradient(
    listOf(Color(0xCC1E1E24), Color(0xE6141418))
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeutschVoiceApp(
    storage: AppStorage,
    voiceSpeaker: VoiceSpeaker,
    wavRecorder: WavRecorder,
    geminiCoach: GeminiCoach
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var apiKey by remember { mutableStateOf(storage.getApiKey()) }
    var apiKeyInput by remember { mutableStateOf(apiKey) }
    var showSettings by remember { mutableStateOf(apiKey.isBlank()) }

    var progress by remember { mutableStateOf(storage.loadProgress()) }
    var customLessons by remember { mutableStateOf(storage.loadCustomLessons()) }
    val allLessons = remember(customLessons) { StarterCurriculum.baseLessons + customLessons }

    var lessonIndex by remember { mutableIntStateOf(0) }
    val currentLesson = allLessons.getOrElse(lessonIndex) { StarterCurriculum.baseLessons.first() }

    var mode by remember { mutableStateOf("drill") }
    var drillIndex by remember { mutableIntStateOf(0) }
    var roleplayPrompt by remember { mutableStateOf(currentLesson.roleplay) }
    var showHint by remember { mutableStateOf(false) }
    var ruleExpanded by remember { mutableStateOf(true) }
    var lessonMenuOpen by remember { mutableStateOf(false) }

    var showAiStudio by remember { mutableStateOf(false) }
    var aiLevel by remember { mutableStateOf("Early A1") }
    var aiTopic by remember { mutableStateOf("") }
    var aiGenLoading by remember { mutableStateOf(false) }
    var aiGenStatus by remember { mutableStateOf("") }

    val history = remember { mutableStateListOf<Pair<String, String>>() }
    var lastReply by remember { mutableStateOf<CoachReply?>(null) }
    var textInput by remember { mutableStateOf("") }
    var isRecording by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }

    val activeDrill = if (mode == "drill") currentLesson.drills.getOrNull(drillIndex) else null
    val activePrompt = if (mode == "drill") {
        activeDrill?.ask ?: "Lesson drills complete! Switch to Roleplay or generate an AI Lesson."
    } else {
        roleplayPrompt
    }

    fun selectLesson(idx: Int) {
        val safeIdx = idx.coerceIn(0, allLessons.lastIndex)
        lessonIndex = safeIdx
        drillIndex = 0
        showHint = false
        lastReply = null
        history.clear()
        roleplayPrompt = allLessons[safeIdx].roleplay
    }

    fun submitTurn(text: String? = null, audioWavBase64: String? = null) {
        if (apiKey.isBlank()) {
            showSettings = true
            statusMsg = "Enter your Gemini API key first."
            return
        }
        isThinking = true
        statusMsg = "Tutor is listening & checking..."
        scope.launch {
            try {
                val reply = geminiCoach.evaluateTurn(
                    apiKey = apiKey,
                    lesson = currentLesson,
                    mode = mode,
                    activePrompt = activePrompt,
                    activeDrill = activeDrill,
                    history = history.toList(),
                    textInput = text,
                    audioWavBase64 = audioWavBase64
                )
                history.add("user" to (reply.heardTranscript.ifBlank { text ?: "(audio)" }))
                history.add("model" to "${reply.coachEnglish} Target: ${reply.germanTarget}")
                lastReply = reply
                if (mode == "roleplay" && reply.nextPrompt.isNotBlank()) {
                    roleplayPrompt = reply.nextPrompt
                }
                progress = storage.recordActivity(if (reply.isCorrect) 10 else 5, reply.weakWords)
                voiceSpeaker.speakCoachAndGerman(reply.coachEnglish, reply.germanTarget)
                statusMsg = ""
            } catch (e: Exception) {
                statusMsg = "Error: ${e.message ?: "Request failed"}"
            } finally {
                isThinking = false
            }
        }
    }

    fun generateAiLesson(useWeakWords: Boolean) {
        if (apiKey.isBlank()) {
            showSettings = true
            aiGenStatus = "Enter your Gemini API key first."
            return
        }
        var usedRoadmap = false
        val chosenTopic = when {
            useWeakWords -> {
                if (progress.weakWords.isEmpty()) {
                    aiGenStatus = "Weak words queue is empty — practice a drill or type any topic."
                    return
                }
                "Targeted Review of My Weak Words: ${progress.weakWords.take(6).joinToString(", ")}"
            }
            aiTopic.isNotBlank() -> aiTopic.trim()
            else -> {
                usedRoadmap = true
                StarterCurriculum.a1Roadmap[progress.roadmapIndex % StarterCurriculum.a1Roadmap.size]
            }
        }

        aiGenLoading = true
        aiGenStatus = "Generating \"$chosenTopic\"..."
        scope.launch {
            try {
                val dayNum = allLessons.size + 1
                val created = geminiCoach.generateLesson(
                    apiKey = apiKey,
                    dayNumber = dayNum,
                    level = aiLevel,
                    topic = chosenTopic,
                    weakWords = progress.weakWords
                )
                val updatedCustom = customLessons + created
                customLessons = updatedCustom
                storage.saveCustomLessons(updatedCustom)
                if (usedRoadmap) {
                    progress = storage.incrementRoadmap()
                }
                aiTopic = ""
                aiGenStatus = ""
                showAiStudio = false
                val newIdx = StarterCurriculum.baseLessons.size + updatedCustom.lastIndex
                lessonIndex = newIdx
                drillIndex = 0
                showHint = false
                lastReply = null
                history.clear()
                roleplayPrompt = created.roleplay
            } catch (e: Exception) {
                aiGenStatus = "Error: ${e.message ?: "Failed to generate lesson"}"
            } finally {
                aiGenLoading = false
            }
        }
    }

    fun startMicRecording() {
        voiceSpeaker.stop()
        if (wavRecorder.start()) {
            isRecording = true
            statusMsg = "Recording... speak German or ask in English."
        } else {
            statusMsg = "Could not initialize microphone."
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startMicRecording() else statusMsg = "Microphone permission is required."
    }

    fun toggleMic() {
        if (isThinking) return
        if (isRecording) {
            isRecording = false
            isThinking = true
            statusMsg = "Encoding WAV audio..."
            scope.launch {
                val b64 = withContext(Dispatchers.IO) { wavRecorder.stopAndEncodeBase64() }
                submitTurn(audioWavBase64 = b64)
            }
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startMicRecording() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgGraphite)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x28FFFFFF), Color(0x0D9CA3AF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.14f),
                    radius = size.width * 0.65f
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.5f, size.height * 0.14f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x20A1A1AA), Color.Transparent),
                    center = Offset(size.width * 0.15f, size.height * 0.55f),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.15f, size.height * 0.55f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1ED4D4D8), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.72f),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.88f, size.height * 0.72f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF71717A), Color(0xFF27272A))
                                    )
                                )
                                .border(1.dp, Color(0x3DFFFFFF), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✦", color = Color.White, fontSize = 14.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Deutsch",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatChip("🔥 ${progress.streak}")
                        StatChip("⚡ ${progress.xp}")
                        GlassPillButton(
                            label = "API Key",
                            highlighted = showSettings,
                            onClick = { showSettings = !showSettings }
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showSettings) {
                    GlassCard(borderColor = GlassBorderStrong) {
                        Text(
                            "GOOGLE AI STUDIO API KEY (SAVED LOCALLY)",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                placeholder = "AIza...",
                                isPassword = true,
                                modifier = Modifier.weight(1f)
                            )
                            GlassPillButton(
                                label = "Save",
                                highlighted = true,
                                onClick = {
                                    apiKey = apiKeyInput.trim()
                                    storage.saveApiKey(apiKey)
                                    showSettings = false
                                    statusMsg = "API key saved on device."
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x14FFFFFF))
                        .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("drill" to "Drills", "roleplay" to "Roleplay").forEach { (id, label) ->
                        val active = mode == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (active) Brush.verticalGradient(
                                        listOf(Color(0x38FFFFFF), Color(0x1AFFFFFF))
                                    ) else Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Transparent)
                                    )
                                )
                                .clickable {
                                    mode = id
                                    history.clear()
                                    showHint = false
                                    roleplayPrompt = currentLesson.roleplay
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                color = if (active) Color.White else TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x8816161B))
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                                .clickable { lessonMenuOpen = true }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                currentLesson.title,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text("▾", color = TextSecondary, fontSize = 14.sp)
                        }

                        DropdownMenu(
                            expanded = lessonMenuOpen,
                            onDismissRequest = { lessonMenuOpen = false },
                            modifier = Modifier.background(Color(0xFF1C1C22))
                        ) {
                            allLessons.forEachIndexed { idx, item ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            item.title,
                                            color = if (idx == lessonIndex) Color.White else TextSecondary,
                                            fontWeight = if (idx == lessonIndex) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        lessonMenuOpen = false
                                        selectLesson(idx)
                                    }
                                )
                            }
                        }
                    }

                    GlassPillButton(
                        label = "✨ AI Lesson",
                        highlighted = showAiStudio,
                        onClick = { showAiStudio = !showAiStudio }
                    )
                }

                if (showAiStudio) {
                    GlassCard(borderColor = GlassBorderStrong) {
                        Text(
                            "AI LESSON STUDIO",
                            color = Color(0xFFD4D4D8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Type any topic or missing words (e.g. \"could, would, should\"), or leave blank to auto-build your next A1 skill.",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("A0 Beginner", "Early A1", "Solid A1").forEach { lvl ->
                                GlassPillButton(
                                    label = lvl,
                                    highlighted = aiLevel == lvl,
                                    onClick = { aiLevel = lvl }
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        GlassTextField(
                            value = aiTopic,
                            onValueChange = { aiTopic = it },
                            placeholder = "Topic (or leave blank for next A1 step)...",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPillButton(
                                label = if (aiGenLoading) "Generating..." else "✨ Generate Lesson",
                                highlighted = true,
                                enabled = !aiGenLoading,
                                onClick = { generateAiLesson(useWeakWords = false) }
                            )
                            GlassPillButton(
                                label = "🎯 Drill Weak Words",
                                enabled = !aiGenLoading,
                                onClick = { generateAiLesson(useWeakWords = true) }
                            )
                        }
                        if (aiGenStatus.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(aiGenStatus, color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }

                GlassCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { ruleExpanded = !ruleExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Airlearn Micro-Rule & Vocab",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (ruleExpanded) "▾" else "▸",
                            color = TextSecondary,
                            fontSize = 16.sp
                        )
                    }
                    if (ruleExpanded) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            currentLesson.airlearnRule,
                            color = Color(0xD9F4F4F6),
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Color(0x1AFFFFFF))
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            currentLesson.vocab.forEach { v ->
                                val artColor = when (v.article.lowercase()) {
                                    "der" -> Color(0xFF60A5FA)
                                    "die" -> Color(0xFFF472B6)
                                    "das" -> Color(0xFF4ADE80)
                                    else -> TextSecondary
                                }
                                Text(
                                    text = buildAnnotatedString {
                                        if (v.article.isNotBlank()) {
                                            withStyle(SpanStyle(color = artColor, fontWeight = FontWeight.Bold)) {
                                                append("${v.article} ")
                                            }
                                        }
                                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                                            append(v.word)
                                        }
                                        withStyle(SpanStyle(color = TextSecondary)) {
                                            append(" — ${v.en}")
                                        }
                                    },
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                GlassCard {
                    Text(
                        "YOUR TURN",
                        color = Color(0xFFD4D4D8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        activePrompt,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 24.sp
                    )

                    if (mode == "drill" && activeDrill != null) {
                        if (showHint) {
                            Spacer(Modifier.height(10.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x16FFFFFF))
                                    .border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(14.dp))
                                    .padding(12.dp)
                            ) {
                                Text(
                                    "${activeDrill.german} (${activeDrill.phonetic})",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(activeDrill.breakdown, color = TextSecondary, fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPillButton(
                                label = if (showHint) "Hide Words" else "💡 Show Words",
                                onClick = { showHint = !showHint }
                            )
                            GlassPillButton(
                                label = "🔊 Hear German",
                                onClick = { voiceSpeaker.speakGerman(activeDrill.german, 0.75f) }
                            )
                            GlassPillButton(
                                label = "Next →",
                                onClick = {
                                    if (currentLesson.drills.isNotEmpty()) {
                                        drillIndex = (drillIndex + 1) % currentLesson.drills.size
                                        showHint = false
                                    }
                                }
                            )
                        }
                    }
                }

                lastReply?.let { reply ->
                    GlassCard(borderColor = GlassBorderStrong) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (reply.isCorrect) Color(0x2E30D158) else Color(0x33FF9F0A)
                                    )
                                    .border(
                                        1.dp,
                                        if (reply.isCorrect) Color(0x554ADE80) else Color(0x55FB923C),
                                        RoundedCornerShape(999.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    if (reply.isCorrect) "✓ Good job" else "↺ Try repeating",
                                    color = if (reply.isCorrect) Color(0xFF86EFAC) else Color(0xFFFED7AA),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                GlassPillButton(
                                    label = "🔊 Play",
                                    onClick = { voiceSpeaker.speakGerman(reply.germanTarget, 0.9f) }
                                )
                                GlassPillButton(
                                    label = "🐢 0.7x",
                                    onClick = { voiceSpeaker.speakGerman(reply.germanTarget, 0.65f) }
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            "You said: ${reply.heardTranscript}",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            reply.germanTarget,
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (reply.pronunciationHint.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Pronunciation: ${reply.pronunciationHint}",
                                color = TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x80101014))
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                reply.coachEnglish,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }

                GlassCard {
                    Text(
                        "WEAK WORDS QUEUE (TAP TO CLEAR)",
                        color = Color(0xFFD4D4D8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    if (progress.weakWords.isEmpty()) {
                        Text(
                            "None yet — start speaking!",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            progress.weakWords.forEach { word ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x16FFFFFF))
                                        .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
                                        .clickable { progress = storage.removeWeakWord(word) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("$word ×", color = TextPrimary, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(GlassDockBrush)
                    .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(24.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassTextField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        placeholder = "Type German or ask in English...",
                        modifier = Modifier.weight(1f),
                        onDone = {
                            val clean = textInput.trim()
                            if (clean.isNotEmpty() && !isThinking) {
                                textInput = ""
                                submitTurn(text = clean)
                            }
                        }
                    )
                    GlassPillButton(
                        label = "Send",
                        highlighted = true,
                        enabled = !isThinking,
                        onClick = {
                            val clean = textInput.trim()
                            if (clean.isNotEmpty()) {
                                textInput = ""
                                submitTurn(text = clean)
                            }
                        }
                    )
                }

                Button(
                    onClick = { toggleMic() },
                    enabled = !isThinking,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (isRecording) Color(0x99FDA4AF) else Color(0x4DFFFFFF)
                    ),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording) Color(0xFFE11D48) else Color(0xFF3F3F46),
                        contentColor = Color.White,
                        disabledContainerColor = Color(0xFF27272A),
                        disabledContentColor = TextSecondary
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            isRecording -> "⏹ Tap to Send"
                            isThinking -> "⏳ Checking..."
                            else -> "🎤 Tap to Speak"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (statusMsg.isNotBlank()) {
                    Text(
                        statusMsg,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    borderColor: Color = GlassBorder,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassFillBrush)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding)
    ) {
        content()
    }
}

@Composable
private fun StatChip(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0x14FFFFFF))
            .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassPillButton(
    label: String,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                when {
                    !enabled -> Color(0x10FFFFFF)
                    highlighted -> Color(0x33FFFFFF)
                    else -> Color(0x16FFFFFF)
                }
            )
            .border(
                1.dp,
                if (highlighted) GlassBorderStrong else GlassBorder,
                RoundedCornerShape(999.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) Color.White else TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun GlassTextField(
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
        visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onDone?.invoke() }),
        shape = RoundedCornerShape(999.dp),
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
