package com.sanamsajid.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sanamsajid.ai.accessibility.SanamAccessibilityService
import com.sanamsajid.ai.apps.AppCommandParser
import com.sanamsajid.ai.apps.AppController
import com.sanamsajid.ai.brain.BrainSettingsState
import com.sanamsajid.ai.brain.DynamicActionGuide
import com.sanamsajid.ai.brain.ElevenLabsVoiceConfig
import com.sanamsajid.ai.brain.GeminiModelCatalog
import com.sanamsajid.ai.brain.SanamActionBridge
import com.sanamsajid.ai.brain.SanamActionType
import com.sanamsajid.ai.brain.SanamBrainDecision
import com.sanamsajid.ai.brain.SanamBrainPrefs
import com.sanamsajid.ai.brain.SanamGeminiEngine
import com.sanamsajid.ai.brain.SanamPersonaConfig
import com.sanamsajid.ai.voice.SanamSpeaker
import com.sanamsajid.ai.voice.VoiceController
import kotlinx.coroutines.launch
import java.io.File

private const val GREETING_TEXT = "Assalam-o-Alaikum Sajid, aap ki Sanam hazir hai."
private const val ADDRESS_PHRASE = "Mere Sajid"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF060414)
                ) {
                    SanamAssistantScreen()
                }
            }
        }
    }
}

@Composable
fun SanamAssistantScreen() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedLanguageTag by remember { mutableStateOf("ur-PK") }
    var autoListenEnabled by remember { mutableStateOf(false) }
    var pendingAutoAfterPermission by remember { mutableStateOf(false) }

    val voiceController = remember(context, selectedLanguageTag) {
        VoiceController(context = context, languageTag = selectedLanguageTag)
    }
    val speaker = remember(context) { SanamSpeaker(context) }
    val commandParser = remember { AppCommandParser() }

    val brainPrefs = remember(context) { SanamBrainPrefs(context) }
    val geminiEngine = remember(brainPrefs) { SanamGeminiEngine(brainPrefs) }
    val actionBridge = remember(context, brainPrefs, geminiEngine) {
        SanamActionBridge(
            context = context,
            prefs = brainPrefs,
            geminiEngine = geminiEngine
        )
    }

    val brainSettings by brainPrefs.settingsState.collectAsState()
    val voiceState by voiceController.uiState.collectAsState()
    val listenState by voiceController.listenState.collectAsState()
    val isSpeakingByTts by speaker.isSpeaking.collectAsState()
    var isPlayingElevenAudio by remember { mutableStateOf(false) }
    var isBrainThinking by remember { mutableStateOf(false) }
    val isSpeaking = isSpeakingByTts || isPlayingElevenAudio

    val isAccessibilityConnected by SanamAccessibilityService.isConnected.collectAsState()

    val activeBridge = remember(isAccessibilityConnected) {
        if (isAccessibilityConnected) SanamAccessibilityService.instance else null
    }
    val appController = remember(context, activeBridge) {
        AppController(context, activeBridge)
    }

    val mediaPlayerRef = remember { mutableStateOf<MediaPlayer?>(null) }

    fun stopElevenAudio() {
        try {
            mediaPlayerRef.value?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        } catch (_: Exception) {
        } finally {
            mediaPlayerRef.value = null
            isPlayingElevenAudio = false
        }
    }

    val activeAddressName = brainSettings.persona.userAddressName.ifBlank { ADDRESS_PHRASE }
    val activeAssistantName = brainSettings.persona.assistantName.ifBlank { "Sanam" }

    var replyText by remember { mutableStateOf(GREETING_TEXT) }
    var showMenuDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            speaker.stop()
            stopElevenAudio()
            if (pendingAutoAfterPermission) {
                pendingAutoAfterPermission = false
                autoListenEnabled = true
                voiceController.setAutoRestart(enabled = true, muteBeep = true)
            } else {
                voiceController.startListening(languageTag = selectedLanguageTag, muteBeep = true)
            }
        } else {
            pendingAutoAfterPermission = false
            autoListenEnabled = false
            val deniedMsg = "$activeAddressName, awaaz sunne ke liye microphone permission zaroori hai."
            replyText = deniedMsg
            voiceController.setStatusNote("Microphone permission denied")
        }
    }

    // کالر انجن کی حالت کو VoiceController UI اسٹیٹ کے ساتھ ہم آہنگ رکھنا
    LaunchedEffect(listenState, voiceController) {
        voiceController.syncListenState(listenState)
    }

    // جب صنم بولے تو مائیک کو عارضی طور پر روکنا اور بولنے کے بعد بحال کرنا
    LaunchedEffect(isSpeaking, voiceController) {
        voiceController.setPausedForSpeech(isSpeaking)
    }

    // فائنل مکمل جملوں کا بہاؤ جو اب نئے Gemini دماغ اور ActionBridge سے گزرتا ہے
    LaunchedEffect(voiceController, actionBridge, appController, commandParser, speaker) {
        voiceController.finalUtterances.collect { heardText ->
            val heard = heardText.trim()
            if (heard.isBlank()) return@collect

            isBrainThinking = true
            voiceController.setStatusNote("$activeAssistantName soch rahi hai...")

            try {
                val listener = object : SanamActionBridge.ActionExecutionListener {
                    override fun onDecisionReady(decision: SanamBrainDecision) {
                        if (decision.spokenReply.isNotBlank()) {
                            replyText = decision.spokenReply
                        }
                    }

                    override fun onOpenApp(target: String, decision: SanamBrainDecision): Boolean {
                        val queryText = target.ifBlank { heard }
                        val parsed = commandParser.parse(queryText)
                        val result = appController.execute(parsed)
                        if (result?.spokenReply?.isNotBlank() == true) {
                            replyText = result.spokenReply
                        }
                        if (result?.requestStopAssistant == true) {
                            autoListenEnabled = false
                            voiceController.stopListening(keepText = true, disableAutoRestart = true)
                        }
                        return result != null
                    }

                    override fun onStopAssistant(decision: SanamBrainDecision) {
                        autoListenEnabled = false
                        pendingAutoAfterPermission = false
                        voiceController.stopListening(keepText = true, disableAutoRestart = true)
                    }

                    override fun onQuietStandby(decision: SanamBrainDecision) {
                        speaker.stop()
                        stopElevenAudio()
                        voiceController.setStatusNote("Quiet standby")
                    }

                    override fun onCustomAction(
                        actionName: String,
                        target: String,
                        decision: SanamBrainDecision
                    ): Boolean {
                        val combinedQuery = listOf(actionName, target, heard)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        val parsed = commandParser.parse(combinedQuery)
                        val result = appController.execute(parsed)
                        if (result?.spokenReply?.isNotBlank() == true) {
                            replyText = result.spokenReply
                        }
                        return result != null
                    }

                    override fun onSpeakWithLocalTts(text: String, decision: SanamBrainDecision) {
                        if (text.isNotBlank()) {
                            replyText = text
                            speaker.speak(text, "hi-IN")
                        }
                    }

                    override fun onPlayAudioFile(audioFile: File, decision: SanamBrainDecision) {
                        stopElevenAudio()
                        try {
                            val player = MediaPlayer().apply {
                                setDataSource(audioFile.absolutePath)
                                isPlayingElevenAudio = true
                                voiceController.setPausedForSpeech(true)
                                setOnCompletionListener { mp ->
                                    mp.release()
                                    if (mediaPlayerRef.value === mp) {
                                        mediaPlayerRef.value = null
                                    }
                                    isPlayingElevenAudio = false
                                    voiceController.setPausedForSpeech(isSpeakingByTts)
                                }
                                setOnErrorListener { mp, _, _ ->
                                    mp.release()
                                    if (mediaPlayerRef.value === mp) {
                                        mediaPlayerRef.value = null
                                    }
                                    isPlayingElevenAudio = false
                                    if (decision.spokenReply.isNotBlank()) {
                                        speaker.speak(decision.spokenReply, "hi-IN")
                                    }
                                    true
                                }
                                prepare()
                                start()
                            }
                            mediaPlayerRef.value = player
                        } catch (_: Exception) {
                            isPlayingElevenAudio = false
                            if (decision.spokenReply.isNotBlank()) {
                                speaker.speak(decision.spokenReply, "hi-IN")
                            }
                        }
                    }

                    override fun onSpeakingStateChanged(isSpeakingNow: Boolean) {
                        if (!isPlayingElevenAudio && !isSpeakingByTts) {
                            voiceController.setPausedForSpeech(isSpeakingNow)
                        }
                    }
                }

                val decision = actionBridge.handleUtterance(
                    userText = heard,
                    listener = listener
                )

                if (decision.actionType == SanamActionType.STOP_ASSISTANT) {
                    autoListenEnabled = false
                    voiceController.stopListening(keepText = true, disableAutoRestart = true)
                }
            } finally {
                isBrainThinking = false
            }
        }
    }

    DisposableEffect(voiceController) {
        onDispose {
            voiceController.release()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopElevenAudio()
            speaker.release()
        }
    }

    fun toggleListening() {
        if (voiceState.isListening || autoListenEnabled) {
            autoListenEnabled = false
            pendingAutoAfterPermission = false
            voiceController.stopListening(keepText = true, disableAutoRestart = true)
            return
        }
        speaker.stop()
        stopElevenAudio()
        if (hasMicPermission) {
            voiceController.startListening(languageTag = selectedLanguageTag, muteBeep = true)
        } else {
            pendingAutoAfterPermission = false
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun setAutoMode(enabled: Boolean) {
        if (enabled) {
            if (hasMicPermission) {
                speaker.stop()
                stopElevenAudio()
                autoListenEnabled = true
                voiceController.setAutoRestart(enabled = true, muteBeep = true)
            } else {
                pendingAutoAfterPermission = true
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        } else {
            pendingAutoAfterPermission = false
            autoListenEnabled = false
            voiceController.setAutoRestart(enabled = false, muteBeep = true)
        }
    }

    val isActive = voiceState.isListening || isSpeaking || isBrainThinking

    val infiniteTransition = rememberInfiniteTransition(label = "avatarPulse")
    val ringScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isActive) 1.12f else 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ringScale"
    )

    val screenBg = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF0A071E),
            Color(0xFF070516),
            Color(0xFF04020C)
        )
    )

    val neonCyan = Color(0xFF18C8F6)
    val neonPurple = Color(0xFF9B5CF6)
    val goldText = Color(0xFFF5B942)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ہیڈر بار
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showMenuDialog = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Menu,
                        contentDescription = "Menu",
                        tint = Color(0xFFE2E8F0)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$activeAssistantName Sajid AI",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = goldText
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF0F2924))
                            .border(1.dp, Color(0xFF22C55E).copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF22C55E))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                voiceState.isListening -> "Listening..."
                                isBrainThinking -> "Thinking..."
                                isSpeaking -> "Speaking..."
                                autoListenEnabled -> "Caller Live On"
                                else -> "Brain Active"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF4ADE80)
                        )
                    }
                }

                IconButton(onClick = { showSettingsDialog = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = Color(0xFFE2E8F0)
                    )
                }
            }

            // مرکزی اوتار
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(275.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(266.dp)
                        .scale(ringScale)
                        .border(
                            width = 2.5.dp,
                            brush = Brush.sweepGradient(
                                colors = listOf(neonCyan, neonPurple, neonCyan)
                            ),
                            shape = CircleShape
                        )
                )

                Box(
                    modifier = Modifier
                        .size(244.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF09061A))
                        .border(1.dp, neonCyan.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.sanam_avatar),
                        contentDescription = "Sanam Sajid AI",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.72f to Color.Transparent,
                                    1.0f to Color(0xCC060414)
                                )
                            )
                    )
                }
            }

            // عنوان اور جواب/اسٹیٹس ٹیکسٹ
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$activeAssistantName Sajid AI",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = goldText,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = voiceState.errorMessage ?: replyText,
                    fontSize = 13.sp,
                    color = if (voiceState.errorMessage != null) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                    textAlign = TextAlign.Center,
                    maxLines = 3
                )
            }

            // وائس / سنی گئی بات کی پٹی
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0D0924))
                    .border(1.dp, neonPurple.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isActive) neonCyan else neonPurple)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = voiceState.statusMessage,
                    fontSize = 13.sp,
                    color = Color(0xFFCBD5E1),
                    maxLines = 1
                )
            }

            // نیچے کنٹرول بٹنز
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF120C2E))
                        .border(1.dp, Color(0xFF334155), CircleShape)
                        .clickable { showMenuDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Email,
                        contentDescription = "Assistant Info",
                        tint = Color(0xFFE2E8F0)
                    )
                }

                Button(
                    onClick = { toggleListening() },
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues(),
                    modifier = Modifier
                        .height(54.dp)
                        .width(184.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(neonPurple, neonCyan)
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                voiceState.isListening -> "Listening..."
                                isBrainThinking -> "Thinking..."
                                isSpeaking -> "Speaking..."
                                else -> "Tap to Speak"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF120C2E))
                        .border(1.dp, Color(0xFF334155), CircleShape)
                        .clickable {
                            speaker.stop()
                            stopElevenAudio()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Notifications,
                        contentDescription = "Stop Speech",
                        tint = Color(0xFFE2E8F0)
                    )
                }
            }
        }
    }

    if (showMenuDialog) {
        AlertDialog(
            onDismissRequest = { showMenuDialog = false },
            containerColor = Color(0xFF110C2A),
            titleContentColor = goldText,
            textContentColor = Color(0xFFE2E8F0),
            title = { Text("$activeAssistantName Sajid AI — Menu") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "$activeAddressName, yahan se aap auto-listen toggle kar sakte hain.",
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Accessibility Service: ${if (isAccessibilityConnected) "Connected" else "Not Connected"}",
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Gemini Key: ${if (brainSettings.hasGeminiKey()) "Configured (${brainSettings.selectedModelId})" else "Not Set"}",
                        fontSize = 13.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-Restart Mic", fontSize = 14.sp)
                        Switch(
                            checked = autoListenEnabled,
                            onCheckedChange = { enabled -> setAutoMode(enabled) }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMenuDialog = false }) {
                    Text("Close", color = neonCyan)
                }
            }
        )
    }

    if (showSettingsDialog) {
        BrainAndVoiceSettingsDialog(
            currentSettings = brainSettings,
            selectedLanguageTag = selectedLanguageTag,
            hasMicPermission = hasMicPermission,
            isAccessibilityConnected = isAccessibilityConnected,
            onLanguageSelected = { selectedLanguageTag = it },
            onSaveSettings = { updatedState ->
                brainPrefs.saveAllSettings(updatedState)
                coroutineScope.launch {
                    val newAddr = updatedState.persona.userAddressName.ifBlank { ADDRESS_PHRASE }
                    val newAi = updatedState.persona.assistantName.ifBlank { "Sanam" }
                    replyText = "$newAddr, $newAi ki brain settings save ho gayi hain."
                }
                showSettingsDialog = false
            },
            onOpenAccessibilitySettings = {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            },
            onOpenAppInfoSettings = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            },
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrainAndVoiceSettingsDialog(
    currentSettings: BrainSettingsState,
    selectedLanguageTag: String,
    hasMicPermission: Boolean,
    isAccessibilityConnected: Boolean,
    onLanguageSelected: (String) -> Unit,
    onSaveSettings: (BrainSettingsState) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val goldText = Color(0xFFF5B942)
    val neonCyan = Color(0xFF18C8F6)

    var geminiKey by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.geminiApiKey) }
    var selectedModelId by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.selectedModelId) }
    var userAddressName by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.persona.userAddressName) }
    var assistantName by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.persona.assistantName) }
    var assistantPersonality by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.persona.assistantPersonality) }
    var userBehaviorRule by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.persona.userBehaviorRule) }
    var customActionsSummary by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.actionGuide.customActionsSummary) }
    var extraActionNotes by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.actionGuide.extraNotes) }
    var elevenEnabled by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.elevenLabs.enabled) }
    var elevenApiKey by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.elevenLabs.apiKey) }
    var elevenVoiceId by rememberSaveable(currentSettings) { mutableStateOf(currentSettings.elevenLabs.voiceId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF110C2A),
        titleContentColor = goldText,
        textContentColor = Color(0xFFE2E8F0),
        title = { Text("Sanam Brain & Voice Settings") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Mic: ${if (hasMicPermission) "Granted" else "Not Granted"} | Accessibility: ${if (isAccessibilityConnected) "Enabled" else "Disabled"}",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedLanguageTag == "ur-PK",
                        onClick = { onLanguageSelected("ur-PK") },
                        label = { Text("Urdu (ur-PK)") }
                    )
                    FilterChip(
                        selected = selectedLanguageTag == "en-US",
                        onClick = { onLanguageSelected("en-US") },
                        label = { Text("English") }
                    )
                }

                OutlinedTextField(
                    value = geminiKey,
                    onValueChange = { geminiKey = it },
                    label = { Text("Gemini API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Gemini Model", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = goldText)
                GeminiModelCatalog.availableModels.forEach { model ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedModelId = model.id },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedModelId == model.id,
                            onClick = { selectedModelId = model.id }
                        )
                        Column {
                            Text(model.displayName, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(model.description, fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                }

                OutlinedTextField(
                    value = userAddressName,
                    onValueChange = { userAddressName = it },
                    label = { Text("Aap ko kis naam se pukara jaye") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = assistantName,
                    onValueChange = { assistantName = it },
                    label = { Text("AI Assistant ka naam") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = assistantPersonality,
                    onValueChange = { assistantPersonality = it },
                    label = { Text("AI ki Shakhsiyat (Personality)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = userBehaviorRule,
                    onValueChange = { userBehaviorRule = it },
                    label = { Text("Aap ke sath rawaiye ki hidayat") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = customActionsSummary,
                    onValueChange = { customActionsSummary = it },
                    label = { Text("Dynamic Actions / Triggers Guide") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = extraActionNotes,
                    onValueChange = { extraActionNotes = it },
                    label = { Text("Extra Action / Context Notes") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enable ElevenLabs TTS", fontSize = 13.sp)
                    Switch(
                        checked = elevenEnabled,
                        onCheckedChange = { elevenEnabled = it }
                    )
                }

                if (elevenEnabled) {
                    OutlinedTextField(
                        value = elevenApiKey,
                        onValueChange = { elevenApiKey = it },
                        label = { Text("ElevenLabs API Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = elevenVoiceId,
                        onValueChange = { elevenVoiceId = it },
                        label = { Text("ElevenLabs Voice ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                TextButton(onClick = onOpenAccessibilitySettings) {
                    Text("Open Accessibility Settings", color = neonCyan)
                }
                TextButton(onClick = onOpenAppInfoSettings) {
                    Text("Open App Info Settings", color = neonCyan)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSaveSettings(
                        BrainSettingsState(
                            geminiApiKey = geminiKey.trim(),
                            selectedModelId = selectedModelId,
                            persona = SanamPersonaConfig(
                                userAddressName = userAddressName.trim().ifBlank { ADDRESS_PHRASE },
                                assistantName = assistantName.trim().ifBlank { "Sanam" },
                                assistantPersonality = assistantPersonality.trim(),
                                userBehaviorRule = userBehaviorRule.trim()
                            ),
                            elevenLabs = ElevenLabsVoiceConfig(
                                apiKey = elevenApiKey.trim(),
                                voiceId = elevenVoiceId.trim(),
                                modelId = currentSettings.elevenLabs.modelId,
                                enabled = elevenEnabled
                            ),
                            actionGuide = DynamicActionGuide(
                                customActionsSummary = customActionsSummary.trim(),
                                extraNotes = extraActionNotes.trim()
                            )
                        )
                    )
                }
            ) {
                Text("Save Brain", color = neonCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF94A3B8))
            }
        }
    )
}
