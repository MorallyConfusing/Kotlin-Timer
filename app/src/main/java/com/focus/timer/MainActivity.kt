package com.focus.timer

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgCharcoal = Color(0xFF181818)
private val CardSurface = Color(0xFF242424)
private val SubtleBorder = Color(0xFF33312E)
private val Terracotta = Color(0xFFE07A5F)
private val WarmCream = Color(0xFFF4F1DE)
private val MutedText = Color(0xFFA8A396)
private val SageBreak = Color(0xFF81B29A)

private val FocusColorScheme = darkColorScheme(
    primary = Terracotta,
    onPrimary = Color(0xFF181818),
    background = BgCharcoal,
    onBackground = WarmCream,
    surface = CardSurface,
    onSurface = WarmCream,
    surfaceVariant = CardSurface,
    onSurfaceVariant = MutedText,
    outline = SubtleBorder
)

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()

        setContent {
            MaterialTheme(colorScheme = FocusColorScheme) {
                FocusAppRoot(
                    onRequestExactAlarm = { openExactAlarmSettings() }
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }
}

@Composable
private fun FocusAppRoot(onRequestExactAlarm: () -> Unit) {
    val context = LocalContext.current
    val timerState by TimerService.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    val needsExactAlarm = remember(selectedTab, timerState.status) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms().not()
            
        } else {
            false
        }
    }

    Scaffold(
        containerColor = BgCharcoal,
        bottomBar = {
            NavigationBar(
                containerColor = CardSurface,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { ClockNavIcon(selected = selectedTab == 0) },
                    label = { Text("Timer") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Terracotta,
                        selectedTextColor = WarmCream,
                        unselectedIconColor = MutedText,
                        unselectedTextColor = MutedText,
                        indicatorColor = Terracotta.copy(alpha = 0.16f)
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { StatsNavIcon(selected = selectedTab == 1) },
                    label = { Text("Stats") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Terracotta,
                        selectedTextColor = WarmCream,
                        unselectedIconColor = MutedText,
                        unselectedTextColor = MutedText,
                        indicatorColor = Terracotta.copy(alpha = 0.16f)
                    )
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(BgCharcoal)
        ) {
            if (selectedTab == 0) {
                TimerScreen(
                    state = timerState,
                    needsExactAlarm = needsExactAlarm,
                    onRequestExactAlarm = onRequestExactAlarm
                )
            } else {
                StatsScreen(sessionVersion = timerState.sessionVersion)
            }
        }
    }
}

@Composable
private fun TimerScreen(
    state: TimerUiState,
    needsExactAlarm: Boolean,
    onRequestExactAlarm: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var selectedMode by remember { mutableStateOf(state.mode) }
    var focusMin by remember { mutableIntStateOf(state.config.focusMinutes) }
    var shortBreakMin by remember { mutableIntStateOf(state.config.shortBreakMinutes) }
    var longBreakMin by remember { mutableIntStateOf(state.config.longBreakMinutes) }
    var sessionsPerCycle by remember { mutableIntStateOf(state.config.sessionsPerCycle) }
    var autoTransition by remember { mutableStateOf(state.config.autoTransition) }

    val presetTags = listOf("General", "Coding", "Math", "Reading")
    var selectedTag by remember { mutableStateOf(state.config.tag) }
    var customTagInput by remember { mutableStateOf("") }
    var showCustomTagField by remember { mutableStateOf(false) }

    LaunchedEffect(state.mode, state.status) {
        if (state.status != RunStatus.IDLE) {
            selectedMode = state.mode
        }
    }

    val isIdle = state.status == RunStatus.IDLE
    val isAwaiting = state.status == RunStatus.AWAITING_NEXT
    val isRinging = state.status == RunStatus.ALARM_RINGING
    val isActiveFocusOrStopwatch = (state.status == RunStatus.RUNNING || state.status == RunStatus.PAUSED) &&
        (state.mode == TimerMode.STOPWATCH || state.phase == TimerPhase.FOCUS)

    val accentColor = if (state.phase == TimerPhase.FOCUS || state.mode == TimerMode.STOPWATCH) {
        Terracotta
    } else {
        SageBreak
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Focus",
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif,
                color = WarmCream
            )
            if (state.status != RunStatus.IDLE) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(CardSurface)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = state.config.tag,
                        fontSize = 12.sp,
                        color = WarmCream
                    )
                }
            }
        }

        if (needsExactAlarm) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Terracotta.copy(alpha = 0.14f))
                    .border(1.dp, Terracotta.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Allow exact alarms for lock-screen wakeups.",
                    fontSize = 12.sp,
                    color = WarmCream,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRequestExactAlarm) {
                    Text("Enable", color = Terracotta, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Mode switcher when idle
        if (isIdle) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                    .padding(4.dp)
            ) {
                ModeSegment(
                    label = "Pomodoro",
                    selected = selectedMode == TimerMode.POMODORO,
                    modifier = Modifier.weight(1f),
                    onClick = { selectedMode = TimerMode.POMODORO }
                )
                ModeSegment(
                    label = "Stopwatch",
                    selected = selectedMode == TimerMode.STOPWATCH,
                    modifier = Modifier.weight(1f),
                    onClick = { selectedMode = TimerMode.STOPWATCH }
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
        }

        // Main Timer Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardSurface)
                .border(1.dp, SubtleBorder, RoundedCornerShape(20.dp))
                .padding(vertical = 28.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val phaseLabel = when {
                isIdle && selectedMode == TimerMode.STOPWATCH -> "Flowtime Stopwatch"
                isIdle && selectedMode == TimerMode.POMODORO -> "Ready · Session 1 of $sessionsPerCycle"
                state.mode == TimerMode.STOPWATCH -> if (state.status == RunStatus.PAUSED) "Flowtime · Paused" else "Flowtime · Deep Work"
                state.phase == TimerPhase.FOCUS -> "Focus · Session ${state.currentSessionInCycle} of ${state.config.sessionsPerCycle}"
                state.phase == TimerPhase.SHORT_BREAK -> "Short Break"
                else -> "Long Break"
            }

            Text(
                text = phaseLabel.uppercase(Locale.getDefault()),
                fontSize = 11.sp,
                letterSpacing = 1.4.sp,
                fontWeight = FontWeight.Medium,
                color = if (isIdle) MutedText else accentColor
            )

            Spacer(modifier = Modifier.height(22.dp))

            val displayedMillis = when {
                isIdle && selectedMode == TimerMode.POMODORO -> focusMin * 60_000L
                isIdle && selectedMode == TimerMode.STOPWATCH -> 0L
                else -> state.displayMillis
            }

            val progress = when {
                isIdle || selectedMode == TimerMode.STOPWATCH || state.mode == TimerMode.STOPWATCH -> {
                    if (state.status == RunStatus.RUNNING) {
                        ((displayedMillis / 1000L) % 60L) / 60f
                    } else 1f
                }
                state.plannedDurationMillis > 0L -> {
                    (state.displayMillis.toFloat() / state.plannedDurationMillis.toFloat()).coerceIn(0f, 1f)
                }
                else -> 0f
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(210.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 10.dp.toPx()
                    drawArc(
                        color = SubtleBorder,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accentColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = TimerService.formatMillis(displayedMillis),
                        fontSize = 46.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        color = WarmCream
                    )
                    if (state.status == RunStatus.PAUSED) {
                        Text(
                            text = "PAUSED",
                            fontSize = 11.sp,
                            letterSpacing = 1.5.sp,
                            color = MutedText
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Primary Controls
            when {
                isRinging -> {
                    Text(
                        text = "Time is up.",
                        fontSize = 16.sp,
                        color = WarmCream,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            sendServiceAction(context, TimerService.ACTION_DISMISS_ALARM)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Terracotta, contentColor = BgCharcoal),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                    ) {
                        Text("Dismiss Alarm", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                isAwaiting -> {
                    val nextLabel = when (state.phase) {
                        TimerPhase.FOCUS -> "Start Focus (${state.config.focusMinutes}m)"
                        TimerPhase.SHORT_BREAK -> "Start Short Break (${state.config.shortBreakMinutes}m)"
                        TimerPhase.LONG_BREAK -> "Start Long Break (${state.config.longBreakMinutes}m)"
                    }
                    Button(
                        onClick = {
                            startPomodoro(
                                context = context,
                                focusMin = state.config.focusMinutes,
                                shortMin = state.config.shortBreakMinutes,
                                longMin = state.config.longBreakMinutes,
                                sessions = state.config.sessionsPerCycle,
                                autoTransition = state.config.autoTransition,
                                tag = state.config.tag,
                                phase = state.phase,
                                sessionIndex = state.currentSessionInCycle
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = BgCharcoal),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Text(nextLabel, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { sendServiceAction(context, TimerService.ACTION_STOP_AND_SAVE) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("End Cycle", color = MutedText)
                    }
                }

                isIdle -> { 
                                        Button(
                        onClick = {
                            if (selectedMode == TimerMode.POMODORO) {
                                startPomodoro(
                                    context = context,
                                    focusMin = focusMin,
                                    shortMin = shortBreakMin,
                                    longMin = longBreakMin,
                                    sessions = sessionsPerCycle,
                                    autoTransition = autoTransition,
                                    tag = selectedTag,
                                    phase = TimerPhase.FOCUS,
                                    sessionIndex = 1
                                )
                            } else {
                                startStopwatch(context, selectedTag)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Terracotta, contentColor = BgCharcoal),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        val text = if (selectedMode == TimerMode.POMODORO) "Start Focus" else "Start Stopwatch"
                        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val action = if (state.status == RunStatus.RUNNING) {
                                    TimerService.ACTION_PAUSE
                                } else {
                                    TimerService.ACTION_RESUME
                                }
                                sendServiceAction(context, action)
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text(
                                text = if (state.status == RunStatus.RUNNING) "Pause" else "Resume",
                                color = WarmCream,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Button(
                            onClick = { sendServiceAction(context, TimerService.ACTION_STOP_AND_SAVE) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CardSurface,
                                contentColor = Terracotta
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .border(1.dp, Terracotta.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        ) {
                            Text(
                                text = if (state.mode == TimerMode.STOPWATCH) "Finish & Save" else "Stop",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Tactile + Distracted Counter
        if (isActiveFocusOrStopwatch) {
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Terracotta.copy(alpha = 0.14f))
                    .border(1.5.dp, Terracotta.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        sendServiceAction(context, TimerService.ACTION_LOG_DISTRACTION)
                    }
                    .padding(vertical = 22.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "+ Distracted",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Terracotta
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val count = state.distractionTimestamps.size
                    val lastText = state.distractionTimestamps.lastOrNull()?.let {
                        " · Last at ${formatClockTime(it)}"
                    } ?: ""
                    Text(
                        text = "$count logged this session$lastText",
                        fontSize = 12.sp,
                        color = MutedText
                    )
                }
            }
        }

        // Session Configuration Card (shown when idle)
        if (isIdle) {
            Spacer(modifier = Modifier.height(18.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardSurface)
                    .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp))
                    .padding(18.dp)
            ) {
                Text(
                    text = "SESSION TAG",
                    fontSize = 11.sp,
                    letterSpacing = 1.2.sp,
                    color = MutedText
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val allTags = if (selectedTag !in presetTags) presetTags + selectedTag else presetTags
                    allTags.forEach { tag ->
                        val active = selectedTag == tag
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Terracotta else BgCharcoal)
                                .border(1.dp, if (active) Terracotta else SubtleBorder, RoundedCornerShape(50))
                                .clickable { selectedTag = tag }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = tag,
                                fontSize = 13.sp,
                                color = if (active) BgCharcoal else WarmCream,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(BgCharcoal)
                            .border(1.dp, SubtleBorder, RoundedCornerShape(50))
                            .clickable { showCustomTagField = !showCustomTagField }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("+ Custom", fontSize = 13.sp, color = MutedText)
                    }
                }

                if (showCustomTagField) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customTagInput,
                            onValueChange = { customTagInput = it.take(24) },
                            placeholder = { Text("Tag name", color = MutedText) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Terracotta,
                                unfocusedBorderColor = SubtleBorder,
                                focusedTextColor = WarmCream,
                                unfocusedTextColor = WarmCream
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val cleaned = customTagInput.trim()
                                if (cleaned.isNotEmpty()) {
                                    selectedTag = cleaned
                                    customTagInput = ""
                                    showCustomTagField = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Terracotta, contentColor = BgCharcoal)
                        ) {
                            Text("Set")
                        }
                    }
                }

                if (selectedMode == TimerMode.POMODORO) {
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        text = "POMODORO CYCLE",
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp,
                        color = MutedText
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    StepperRow("Focus duration", "$focusMin min", { focusMin = (focusMin - 5).coerceAtLeast(5) }, { focusMin = (focusMin + 5).coerceAtMost(120) })
                    Spacer(modifier = Modifier.height(10.dp))
                    StepperRow("Short break", "$shortBreakMin min", { shortBreakMin = (shortBreakMin - 1).coerceAtLeast(1) }, { shortBreakMin = (shortBreakMin + 1).coerceAtMost(30) })
                    Spacer(modifier = Modifier.height(10.dp))
                    StepperRow("Long break", "$longBreakMin min", { longBreakMin = (longBreakMin - 5).coerceAtLeast(5) }, { longBreakMin = (longBreakMin + 5).coerceAtMost(60) })
                    Spacer(modifier = Modifier.height(10.dp))
                    StepperRow("Sessions per cycle", "$sessionsPerCycle", { sessionsPerCycle = (sessionsPerCycle - 1).coerceAtLeast(1) }, { sessionsPerCycle = (sessionsPerCycle + 1).coerceAtMost(12) })
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-transition phases", fontSize = 14.sp, color = WarmCream)
                            Text("Start break/focus automatically after dismiss", fontSize = 11.sp, color = MutedText)
                        }
                        Switch(
                            checked = autoTransition,
                            onCheckedChange = { autoTransition = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BgCharcoal,
                                checkedTrackColor = Terracotta,
                                uncheckedThumbColor = MutedText,
                                uncheckedTrackColor = BgCharcoal
                            )
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun StatsScreen(sessionVersion: Int) {
    val context = LocalContext.current
    val sessions = remember(sessionVersion) { SessionDataStore.loadSessions(context) }
    val summary = remember(sessions) { SessionDataStore.computeAnalytics(sessions) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Insights",
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif,
                color = WarmCream
            )
            OutlinedButton(
                onClick = { shareSessionsJson(context) },
                shape = RoundedCornerShape(50)
            ) {
                Text("Export JSON", color = Terracotta, fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricCard(
                label = "TODAY",
                value = String.format(Locale.getDefault(), "%.0fm", summary.todayFocusMinutes),
                sub = "focus logged",
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                label = "SESSIONS",
                value = "${summary.totalSessions}",
                sub = "${summary.completedSessions} completed",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricCard(
                label = "EFFICIENCY",
                value = String.format(Locale.getDefault(), "%.0f%%", summary.efficiencyPercent),
                sub = "-2m per tap",
                accent = Terracotta,
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                label = "BREAKING POINT",
                value = summary.breakingPointMinutes?.let {
                    String.format(Locale.getDefault(), "%.1fm", it)
                } ?: "—",
                sub = "avg to 1st tap",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Text(
                text = "GOLDEN HOUR (PEAK 2-HOUR WINDOW)",
                fontSize = 11.sp,
                letterSpacing = 1.2.sp,
                color = SageBreak
            )
            Spacer(modifier = Modifier.height(6.dp))
            val gh = summary.goldenHour
            if (gh != null) {
                Text(
                    text = "${formatHour(gh.startHour)} – ${formatHour(gh.endHour)}",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WarmCream
                )
                Text(
                    text = String.format(
                        Locale.getDefault(),
                        "%.0f completed focus min · %.1f distractions/hr",
                        gh.completedFocusMinutes,
                        gh.distractionRatePerHour
                    ),
                    fontSize = 12.sp,
                    color = MutedText
                )
            } else {
                Text("Complete a focus session to unlock your Golden Hour.", fontSize = 13.sp, color = MutedText)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DISTRACTION DENSITY (24H)",
                    fontSize = 11.sp,
                    letterSpacing = 1.2.sp,
                    color = MutedText
                )
                summary.peakDistractionHour?.let { peak ->
                    Text(
                        text = "Peak: ${formatHour(peak)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Terracotta
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))

            val maxDensity = summary.hourlyDensity.maxOfOrNull { it.distractionsPerFocusHour } ?: 0.0
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
            ) {
                val barCount = 24
                val gap = 3.dp.toPx()
                val barWidth = (size.width - gap * (barCount - 1)) / barCount
                val baseline = size.height

                summary.hourlyDensity.forEachIndexed { idx, bucket ->
                    val ratio = if (maxDensity > 0.0) {
                        (bucket.distractionsPerFocusHour / maxDensity).toFloat()
                    } else 0f
                    val barHeight = if (ratio > 0f) (ratio * (size.height - 6.dp.toPx())).coerceAtLeast(4.dp.toPx()) else 2.dp.toPx()
                    val x = idx * (barWidth + gap)
                    val color = when {
                        summary.peakDistractionHour == idx && bucket.distractionCount > 0 -> Terracotta
                        bucket.distractionCount > 0 -> WarmCream.copy(alpha = 0.65f)
                        bucket.focusMinutes > 0.0 -> SageBreak.copy(alpha = 0.4f)
                        else -> SubtleBorder
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, baseline - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("00", fontSize = 10.sp, color = MutedText)
                Text("06", fontSize = 10.sp, color = MutedText)
                Text("12", fontSize = 10.sp, color = MutedText)
                Text("18", fontSize = 10.sp, color = MutedText)
                Text("23", fontSize = 10.sp, color = MutedText)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Average distractions per focus hour. Terracotta marks your #1 peak hour.",
                fontSize = 11.sp,
                color = MutedText
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "RECENT SESSIONS",
            fontSize = 11.sp,
            letterSpacing = 1.2.sp,
            color = MutedText
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (sessions.isEmpty()) {
            Text(
                text = "No sessions recorded yet.",
                fontSize = 13.sp,
                color = MutedText,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            sessions.take(15).forEach { s ->
                val durationMin = ((s.endTimeMillis - s.startTimeMillis).coerceAtLeast(0L)) / 60_000.0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSurface)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "${s.tag} · ${s.mode.lowercase(Locale.getDefault()).replaceFirstChar { it.uppercase() }}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = WarmCream
                        )
                        Text(
                            text = "${formatDateShort(s.startTimeMillis)} · ${if (s.completed) "Completed" else "Stopped"}",
                            fontSize = 11.sp,
                            color = MutedText
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = String.format(Locale.getDefault(), "%.1fm", durationMin),
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = WarmCream
                        )
                        Text(
                            text = "${s.distractionTimestamps.size} taps",
                            fontSize = 11.sp,
                            color = if (s.distractionTimestamps.isEmpty()) SageBreak else Terracotta
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Terracotta else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) BgCharcoal else MutedText
        )
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 14.sp, color = WarmCream)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(BgCharcoal)
                    .border(1.dp, SubtleBorder, CircleShape)
                    .clickable(onClick = onMinus),
                contentAlignment = Alignment.Center
            ) {
                Text("−", fontSize = 18.sp, color = WarmCream)
            }
            Text(
                text = valueText,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                color = WarmCream,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(68.dp)
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(BgCharcoal)
                    .border(1.dp, SubtleBorder, CircleShape)
                    .clickable(onClick = onPlus),
                contentAlignment = Alignment.Center
            ) {
                Text("+", fontSize = 18.sp, color = WarmCream)
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    accent: Color = WarmCream
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(label, fontSize = 10.sp, letterSpacing = 1.2.sp, color = MutedText)
        Spacer(modifier = Modifier.height(6.dp))
        Text(value, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = accent)
        Text(sub, fontSize = 11.sp, color = MutedText)
    }
}

@Composable
private fun ClockNavIcon(selected: Boolean) {
    val color = if (selected) Terracotta else MutedText
    Canvas(modifier = Modifier.size(20.dp)) {
        drawCircle(color = color, style = Stroke(width = 2.dp.toPx()))
        drawLine(
            color = color,
            start = Offset(size.width / 2f, size.height / 2f),
            end = Offset(size.width / 2f, size.height * 0.28f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2f, size.height / 2f),
            end = Offset(size.width * 0.7f, size.height / 2f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun StatsNavIcon(selected: Boolean) {
    val color = if (selected) Terracotta else MutedText
    Canvas(modifier = Modifier.size(20.dp)) {
        val barW = 4.dp.toPx()
        val base = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(2.dp.toPx(), base * 0.55f),
            size = Size(barW, base * 0.45f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(8.dp.toPx(), base * 0.2f),
            size = Size(barW, base * 0.8f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(14.dp.toPx(), base * 0.4f),
            size = Size(barW, base * 0.6f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
        )
    }
}

private fun startPomodoro(
    context: Context,
    focusMin: Int,
    shortMin: Int,
    longMin: Int,
    sessions: Int,
    autoTransition: Boolean,
    tag: String,
    phase: TimerPhase,
    sessionIndex: Int
) {
    val intent = Intent(context, TimerService::class.java).apply {
        action = TimerService.ACTION_START_POMODORO
        putExtra(TimerService.EXTRA_FOCUS_MIN, focusMin)
        putExtra(TimerService.EXTRA_SHORT_MIN, shortMin)
        putExtra(TimerService.EXTRA_LONG_MIN, longMin)
        putExtra(TimerService.EXTRA_SESSIONS_CYCLE, sessions)
        putExtra(TimerService.EXTRA_AUTO_TRANSITION, autoTransition)
        putExtra(TimerService.EXTRA_TAG, tag)
        putExtra(TimerService.EXTRA_PHASE, phase.name)
        putExtra(TimerService.EXTRA_SESSION_INDEX, sessionIndex)
    }
    ContextCompat.startForegroundService(context, intent)
}

private fun startStopwatch(context: Context, tag: String) {
    val intent = Intent(context, TimerService::class.java).apply {
        action = TimerService.ACTION_START_STOPWATCH
        putExtra(TimerService.EXTRA_TAG, tag)
    }
    ContextCompat.startForegroundService(context, intent)
}

private fun sendServiceAction(context: Context, action: String) {
    val intent = Intent(context, TimerService::class.java).apply {
        this.action = action
    }
    context.startService(intent)
}

private fun shareSessionsJson(context: Context) {
    val json = SessionDataStore.exportRawJson(context)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Focus Timer Backup (sessions.json)")
        putExtra(Intent.EXTRA_TEXT, json)
    }
    context.startActivity(Intent.createChooser(intent, "Export sessions.json"))
}

private fun formatHour(hour: Int): String = String.format(Locale.getDefault(), "%02d:00", hour)

private fun formatClockTime(millis: Long): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return fmt.format(Date(millis))
}

private fun formatDateShort(millis: Long): String {
    val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return fmt.format(Date(millis))
}

         
