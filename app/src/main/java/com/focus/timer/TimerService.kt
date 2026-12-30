package com.focus.timer

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.max

enum class TimerMode { POMODORO, STOPWATCH }
enum class TimerPhase { FOCUS, SHORT_BREAK, LONG_BREAK }
enum class RunStatus { IDLE, RUNNING, PAUSED, ALARM_RINGING, AWAITING_NEXT }

data class PomodoroConfig(
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val sessionsPerCycle: Int = 4,
    val autoTransition: Boolean = false,
    val tag: String = "General"
)

data class TimerUiState(
    val mode: TimerMode = TimerMode.POMODORO,
    val phase: TimerPhase = TimerPhase.FOCUS,
    val status: RunStatus = RunStatus.IDLE,
    val config: PomodoroConfig = PomodoroConfig(),
    val currentSessionInCycle: Int = 1,
    val displayMillis: Long = 25 * 60_000L, // remaining for Pomodoro, elapsed for Stopwatch
    val plannedDurationMillis: Long = 25 * 60_000L,
    val distractionTimestamps: List<Long> = emptyList(),
    val activeSessionId: String? = null,
    val nextPhaseSuggestion: TimerPhase? = null,
    val sessionVersion: Int = 0 // increments whenever a session is saved to disk
)

class TimerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickerJob: Job? = null

    private var alarmManager: AlarmManager? = null
    private var mediaPlayer: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // Authoritative timing anchors (immune to background throttling).
    private var sessionStartWallMillis: Long = 0L
    private var targetEndElapsedMillis: Long = 0L
    private var remainingAtPauseMillis: Long = 0L
    private var stopwatchStartElapsedMillis: Long = 0L
    private var stopwatchAccumulatedMillis: Long = 0L
    private val currentDistractions = mutableListOf<Long>()

    override fun onCreate() {
        super.onCreate()
        alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_POMODORO -> {
                val cfg = PomodoroConfig(
                    focusMinutes = intent.getIntExtra(EXTRA_FOCUS_MIN, 25).coerceIn(1, 180),
                    shortBreakMinutes = intent.getIntExtra(EXTRA_SHORT_MIN, 5).coerceIn(1, 60),
                    longBreakMinutes = intent.getIntExtra(EXTRA_LONG_MIN, 15).coerceIn(1, 90),
                    sessionsPerCycle = intent.getIntExtra(EXTRA_SESSIONS_CYCLE, 4).coerceIn(1, 12),
                    autoTransition = intent.getBooleanExtra(EXTRA_AUTO_TRANSITION, false),
                    tag = intent.getStringExtra(EXTRA_TAG)?.ifBlank { "General" } ?: "General"
                )
                val phaseName = intent.getStringExtra(EXTRA_PHASE) ?: TimerPhase.FOCUS.name
                val phase = runCatching { TimerPhase.valueOf(phaseName) }.getOrDefault(TimerPhase.FOCUS)
                val sessionIndex = intent.getIntExtra(EXTRA_SESSION_INDEX, _state.value.currentSessionInCycle)
                startPomodoroPhase(cfg, phase, sessionIndex)
            }

            ACTION_START_STOPWATCH -> {
                val tag = intent.getStringExtra(EXTRA_TAG)?.ifBlank { "General" } ?: "General"
                startStopwatch(tag)
            }

            ACTION_PAUSE -> pauseTimer()
            ACTION_RESUME -> resumeTimer()
            ACTION_LOG_DISTRACTION -> logDistraction()
            ACTION_STOP_AND_SAVE -> stopAndSave(completed = false)
            ACTION_ALARM_TRIGGERED -> onExactAlarmFired()
            ACTION_DISMISS_ALARM -> dismissAlarmAndAdvance()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAlarmSoundAndVibration()
        cancelExactAlarm()
        tickerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startPomodoroPhase(cfg: PomodoroConfig, phase: TimerPhase, sessionIndex: Int) {
        stopAlarmSoundAndVibration()
        cancelExactAlarm()

        val durationMillis = when (phase) {
            TimerPhase.FOCUS -> cfg.focusMinutes * 60_000L
            TimerPhase.SHORT_BREAK -> cfg.shortBreakMinutes * 60_000L
            TimerPhase.LONG_BREAK -> cfg.longBreakMinutes * 60_000L
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        sessionStartWallMillis = nowWall
        targetEndElapsedMillis = nowElapsed + durationMillis
        remainingAtPauseMillis = durationMillis
        currentDistractions.clear()

        val sessionId = if (phase == TimerPhase.FOCUS) UUID.randomUUID().toString() else null

        _state.value = _state.value.copy(
            mode = TimerMode.POMODORO,
            phase = phase,
            status = RunStatus.RUNNING,
            config = cfg,
            currentSessionInCycle = sessionIndex.coerceIn(1, cfg.sessionsPerCycle),
            displayMillis = durationMillis,
            plannedDurationMillis = durationMillis,
            distractionTimestamps = emptyList(),
            activeSessionId = sessionId,
            nextPhaseSuggestion = null
        )

        startForeground(NOTIFICATION_ID_TIMER, buildOngoingNotification())
        scheduleExactAlarm(targetEndElapsedMillis)
        startTicker()
    }

    private fun startStopwatch(tag: String) {
        stopAlarmSoundAndVibration()
        cancelExactAlarm()

        val updatedCfg = _state.value.config.copy(tag = tag)
        sessionStartWallMillis = System.currentTimeMillis()
        stopwatchStartElapsedMillis = SystemClock.elapsedRealtime()
        stopwatchAccumulatedMillis = 0L
        currentDistractions.clear()

        _state.value = _state.value.copy(
            mode = TimerMode.STOPWATCH,
            phase = TimerPhase.FOCUS,
            status = RunStatus.RUNNING,
            config = updatedCfg,
            displayMillis = 0L,
            plannedDurationMillis = 0L,
            distractionTimestamps = emptyList(),
            activeSessionId = UUID.randomUUID().toString(),
            nextPhaseSuggestion = null
        )

        startForeground(NOTIFICATION_ID_TIMER, buildOngoingNotification())
        startTicker()
    }

    private fun pauseTimer() {
        val current = _state.value
        if (current.status != RunStatus.RUNNING) return

        val nowElapsed = SystemClock.elapsedRealtime()
        tickerJob?.cancel()

        if (current.mode == TimerMode.POMODORO) {
            remainingAtPauseMillis = max(0L, targetEndElapsedMillis - nowElapsed)
            cancelExactAlarm()
            _state.value = current.copy(
                status = RunStatus.PAUSED,
                displayMillis = remainingAtPauseMillis
            )
        } else {
            stopwatchAccumulatedMillis += max(0L, nowElapsed - stopwatchStartElapsedMillis)
            _state.value = current.copy(
                status = RunStatus.PAUSED,
                displayMillis = stopwatchAccumulatedMillis
            )
        }
        updateOngoingNotification()
    }

    private fun resumeTimer() {
        val current = _state.value
        if (current.status != RunStatus.PAUSED) return

        val nowElapsed = SystemClock.elapsedRealtime()
        if (current.mode == TimerMode.POMODORO) {
            targetEndElapsedMillis = nowElapsed + remainingAtPauseMillis
            scheduleExactAlarm(targetEndElapsedMillis)
            _state.value = current.copy(status = RunStatus.RUNNING)
        } else {
            stopwatchStartElapsedMillis = nowElapsed
            _state.value = current.copy(status = RunStatus.RUNNING)
        }
        startTicker()
        updateOngoingNotification()
    }

    private fun logDistraction() {
        val current = _state.value
        val canLog = (current.status == RunStatus.RUNNING || current.status == RunStatus.PAUSED) &&
            (current.mode == TimerMode.STOPWATCH || current.phase == TimerPhase.FOCUS)
        if (!canLog) return

        currentDistractions.add(System.currentTimeMillis())
        _state.value = current.copy(distractionTimestamps = currentDistractions.toList())
        updateOngoingNotification()
    }

    private fun stopAndSave(completed: Boolean) {
        val current = _state.value
        tickerJob?.cancel()
        cancelExactAlarm()
        stopAlarmSoundAndVibration()

        val shouldPersist = current.status != RunStatus.IDLE &&
            (current.mode == TimerMode.STOPWATCH || current.phase == TimerPhase.FOCUS) &&
            sessionStartWallMillis > 0L

        var newVersion = current.sessionVersion
        if (shouldPersist) {
            val endWall = System.currentTimeMillis()
            val actualDuration = endWall - sessionStartWallMillis
            // Save stopwatch if at least 5 seconds elapsed; always save Pomodoro focus if completed or >= 5s.
            if (completed || actualDuration >= 5_000L) {
                val session = FocusSession(
                    sessionId = current.activeSessionId ?: UUID.randomUUID().toString(),
                    mode = current.mode.name,
                    tag = current.config.tag,
                    startTimeMillis = sessionStartWallMillis,
                    endTimeMillis = endWall,
                    plannedDurationMillis = current.plannedDurationMillis,
                    completed = completed,
                    distractionTimestamps = currentDistractions.toList()
                )
                SessionDataStore.saveSession(applicationContext, session)
                newVersion++
            }
        }

        currentDistractions.clear()
        sessionStartWallMillis = 0L
        stopwatchAccumulatedMillis = 0L

        val resetMillis = if (current.mode == TimerMode.POMODORO) {
            current.config.focusMinutes * 60_000L
        } else {
            0L
        }

        _state.value = current.copy(
            phase = TimerPhase.FOCUS,
            status = RunStatus.IDLE,
            currentSessionInCycle = 1,
            displayMillis = resetMillis,
            plannedDurationMillis = resetMillis,
            distractionTimestamps = emptyList(),
            activeSessionId = null,
            nextPhaseSuggestion = null,
            sessionVersion = newVersion
        )

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun onExactAlarmFired() {
        val current = _state.value
        if (current.mode != TimerMode.POMODORO || current.status == RunStatus.ALARM_RINGING || current.status == RunStatus.IDLE) {
            return
        }

        tickerJob?.cancel()
        cancelExactAlarm()

        // Persist completed focus session immediately when the alarm fires.
        var newVersion = current.sessionVersion
        if (current.phase == TimerPhase.FOCUS && sessionStartWallMillis > 0L) {
            val session = FocusSession(
                sessionId = current.activeSessionId ?: UUID.randomUUID().toString(),
                mode = TimerMode.POMODORO.name,
                tag = current.config.tag,
                startTimeMillis = sessionStartWallMillis,
                endTimeMillis = System.currentTimeMillis(),
                plannedDurationMillis = current.plannedDurationMillis,
                completed = true,
                distractionTimestamps = currentDistractions.toList()
            )
            SessionDataStore.saveSession(applicationContext, session)
            newVersion++
            sessionStartWallMillis = 0L
            currentDistractions.clear()
        }

        val (nextPhase, nextIndex) = computeNextPhase(current)

        _state.value = current.copy(
            status = RunStatus.ALARM_RINGING,
            displayMillis = 0L,
            nextPhaseSuggestion = nextPhase,
            currentSessionInCycle = nextIndex,
            sessionVersion = newVersion
        )

        acquireAlarmWakeLock()
        startAlarmSoundAndVibration()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_TIMER, buildAlarmRingingNotification(current.phase))
    }

    private fun dismissAlarmAndAdvance() {
        val current = _state.value
        stopAlarmSoundAndVibration()

        val nextPhase = current.nextPhaseSuggestion ?: TimerPhase.FOCUS
        if (current.config.autoTransition) {
            startPomodoroPhase(current.config, nextPhase, current.currentSessionInCycle)
        } else {
            val nextDuration = when (nextPhase) {
                TimerPhase.FOCUS -> current.config.focusMinutes * 60_000L
                TimerPhase.SHORT_BREAK -> current.config.shortBreakMinutes * 60_000L
                TimerPhase.LONG_BREAK -> current.config.longBreakMinutes * 60_000L
            }
            _state.value = current.copy(
                phase = nextPhase,
                status = RunStatus.AWAITING_NEXT,
                displayMillis = nextDuration,
                plannedDurationMillis = nextDuration,
                distractionTimestamps = emptyList(),
                activeSessionId = null
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun computeNextPhase(state: TimerUiState): Pair<TimerPhase, Int> {
        return when (state.phase) {
            TimerPhase.FOCUS -> {
                if (state.currentSessionInCycle >= state.config.sessionsPerCycle) {
                    TimerPhase.LONG_BREAK to state.currentSessionInCycle
                } else {
                    TimerPhase.SHORT_BREAK to state.currentSessionInCycle
                }
            }
            TimerPhase.SHORT_BREAK -> {
                TimerPhase.FOCUS to (state.currentSessionInCycle + 1)
            }
            TimerPhase.LONG_BREAK -> {
                TimerPhase.FOCUS to 1
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            while (_state.value.status == RunStatus.RUNNING) {
                val current = _state.value
                val nowElapsed = SystemClock.elapsedRealtime()
                if (current.mode == TimerMode.POMODORO) {
                    val remaining = max(0L, targetEndElapsedMillis - nowElapsed)
                    _state.value = current.copy(displayMillis = remaining)
                    updateOngoingNotification()
                    if (remaining <= 0L) {
                        onExactAlarmFired()
                        break
                    }
                } else {
                    val elapsed = stopwatchAccumulatedMillis + max(0L, nowElapsed - stopwatchStartElapsedMillis)
                    _state.value = current.copy(displayMillis = elapsed)
                    updateOngoingNotification()
                }
                delay(500L)
            }
        }
    }

    private fun scheduleExactAlarm(triggerAtElapsedMillis: Long) {
        val manager = alarmManager ?: return
        val pi = alarmPendingIntent()
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.canScheduleExactAlarms()
        } else {
            true
        }
        try {
            if (canExact) {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMillis,
                    pi
                )
            } else {
                manager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMillis,
                    pi
                )
            }
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsedMillis,
                pi
            )
        }
    }

    private fun cancelExactAlarm() {
        alarmManager?.cancel(alarmPendingIntent())
    }

    private fun alarmPendingIntent(): PendingIntent {
        val intent = Intent(this, TimerService::class.java).apply {
            action = ACTION_ALARM_TRIGGERED
        }
        return PendingIntent.getService(
            this,
            REQ_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, TimerService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQ_CODE_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun acquireAlarmWakeLock() {
        releaseAlarmWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FocusTimer:AlarmWakeLock").apply {
            setReferenceCounted(false)
            acquire(5 * 60_000L) // safety cap of 5 minutes
        }
    }

    private fun releaseAlarmWakeLock() {
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null
    }

    private fun startAlarmSoundAndVibration() {
        stopAlarmSoundAndVibration()
        acquireAlarmWakeLock()

        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

            if (uri != null) {
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(applicationContext, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }
        } catch (_: Exception) {
            mediaPlayer = null
        }

        val vibrator = getVibrator()
        val pattern = longArrayOf(0L, 500L, 400L, 500L, 800L)
        if (vibrator.hasVibrator()) {
                        vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
        }
    }

    private fun stopAlarmSoundAndVibration() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            getVibrator().cancel()
        } catch (_: Exception) {
        }
        releaseAlarmWakeLock()
    }

    private fun getVibrator(): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val timerChannel = NotificationChannel(
            CHANNEL_ID_TIMER,
            "Active Timer",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows the live focus or break timer"
            setShowBadge(false)
        }

        val alarmChannel = NotificationChannel(
            CHANNEL_ID_ALARM,
            "Timer Finished Alarm",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when a focus or break phase completes"
            setSound(null, null)
            enableVibration(false)
        }

        nm.createNotificationChannel(timerChannel)
        nm.createNotificationChannel(alarmChannel)
    }

    private fun buildOngoingNotification(): Notification {
        val state = _state.value
        val phaseLabel = when {
            state.mode == TimerMode.STOPWATCH -> "Flowtime Stopwatch"
            state.phase == TimerPhase.FOCUS -> "Focus (${state.currentSessionInCycle}/${state.config.sessionsPerCycle})"
            state.phase == TimerPhase.SHORT_BREAK -> "Short Break"
            else -> "Long Break"
        }
        val statusSuffix = if (state.status == RunStatus.PAUSED) " · Paused" else ""
        val timeText = formatMillis(state.displayMillis)
        val distractionNote = if (state.mode == TimerMode.STOPWATCH || state.phase == TimerPhase.FOCUS) {
            " · ${state.distractionTimestamps.size} distracted"
        } else {
            ""
        }

        val toggleAction = if (state.status == RunStatus.PAUSED) {
            NotificationCompat.Action(
                0,
                "Resume",
                serviceActionPendingIntent(ACTION_RESUME, REQ_CODE_RESUME)
            )
        } else {
            NotificationCompat.Action(
                0,
                "Pause",
                serviceActionPendingIntent(ACTION_PAUSE, REQ_CODE_PAUSE)
            )
        }

        val stopLabel = if (state.mode == TimerMode.STOPWATCH) "Finish & Save" else "Stop"
        val stopAction = NotificationCompat.Action(
            0,
            stopLabel,
            serviceActionPendingIntent(ACTION_STOP_AND_SAVE, REQ_CODE_STOP)
        )

        return NotificationCompat.Builder(this, CHANNEL_ID_TIMER)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("$phaseLabel$statusSuffix")
            .setContentText("$timeText  •  ${state.config.tag}$distractionNote")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(toggleAction)
            .addAction(stopAction)
            .build()
    }

    private fun buildAlarmRingingNotification(finishedPhase: TimerPhase): Notification {
        val title = when (finishedPhase) {
            TimerPhase.FOCUS -> "Focus session complete"
            TimerPhase.SHORT_BREAK -> "Short break over"
            TimerPhase.LONG_BREAK -> "Long break over"
        }
        val dismissAction = NotificationCompat.Action(
            0,
            "Dismiss",
            serviceActionPendingIntent(ACTION_DISMISS_ALARM, REQ_CODE_DISMISS)
        )
        return NotificationCompat.Builder(this, CHANNEL_ID_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("Tap Dismiss to silence alarm")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(dismissAction)
            .build()
    }

    private fun updateOngoingNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_TIMER, buildOngoingNotification())
    }

    companion object {
        const val CHANNEL_ID_TIMER = "focus_timer_ongoing"
        const val CHANNEL_ID_ALARM = "focus_timer_alarm"
        private const val NOTIFICATION_ID_TIMER = 1001

        private const val REQ_CODE_ALARM = 2001
        private const val REQ_CODE_PAUSE = 2002
        private const val REQ_CODE_RESUME = 2003
        private const val REQ_CODE_STOP = 2004
        private const val REQ_CODE_DISMISS = 2005
        private const val REQ_CODE_OPEN_APP = 2006

        const val ACTION_START_POMODORO = "com.focus.timer.START_POMODORO"
        const val ACTION_START_STOPWATCH = "com.focus.timer.START_STOPWATCH"
        const val ACTION_PAUSE = "com.focus.timer.PAUSE"
        const val ACTION_RESUME = "com.focus.timer.RESUME"
        const val ACTION_LOG_DISTRACTION = "com.focus.timer.LOG_DISTRACTION"
        const val ACTION_STOP_AND_SAVE = "com.focus.timer.STOP_AND_SAVE"
        const val ACTION_ALARM_TRIGGERED = "com.focus.timer.ALARM_TRIGGERED"
        const val ACTION_DISMISS_ALARM = "com.focus.timer.DISMISS_ALARM"

        const val EXTRA_FOCUS_MIN = "extra_focus_min"
        const val EXTRA_SHORT_MIN = "extra_short_min"
        const val EXTRA_LONG_MIN = "extra_long_min"
        const val EXTRA_SESSIONS_CYCLE = "extra_sessions_cycle"
        const val EXTRA_AUTO_TRANSITION = "extra_auto_transition"
        const val EXTRA_TAG = "extra_tag"
        const val EXTRA_PHASE = "extra_phase"
        const val EXTRA_SESSION_INDEX = "extra_session_index"

        private val _state = MutableStateFlow(TimerUiState())
        val state: StateFlow<TimerUiState> = _state.asStateFlow()

        fun formatMillis(millis: Long): String {
            val totalSeconds = max(0L, millis / 1000L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format("%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format("%02d:%02d", minutes, seconds)
            }
        }
    }
}

