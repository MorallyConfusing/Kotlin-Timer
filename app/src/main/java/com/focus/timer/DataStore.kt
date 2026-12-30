package com.focus.timer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class FocusSession(
    val sessionId: String = UUID.randomUUID().toString(),
    val mode: String, // "POMODORO" or "STOPWATCH"
    val tag: String,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val plannedDurationMillis: Long,
    val completed: Boolean,
    val distractionTimestamps: List<Long>
)

data class HourlyDensity(
    val hour: Int, // 0..23
    val focusMinutes: Double,
    val distractionCount: Int,
    val distractionsPerFocusHour: Double
)

data class GoldenHourWindow(
    val startHour: Int, // 0..23
    val endHour: Int, // (startHour + 2) % 24
    val completedFocusMinutes: Double,
    val distractionRatePerHour: Double
)

data class AnalyticsSummary(
    val todayFocusMinutes: Double,
    val totalSessions: Int,
    val completedSessions: Int,
    val totalFocusMinutes: Double,
    val totalDistractions: Int,
    val efficiencyPercent: Double,
    val breakingPointMinutes: Double?,
    val hourlyDensity: List<HourlyDensity>,
    val peakDistractionHour: Int?,
    val goldenHour: GoldenHourWindow?
)

object SessionDataStore {
    private const val FILE_NAME = "sessions.json"
    private const val PENALTY_MINUTES_PER_DISTRACTION = 2.0
    private val lock = Any()

    private fun getFile(context: Context): File = File(context.filesDir, FILE_NAME)

    fun loadSessions(context: Context): List<FocusSession> = synchronized(lock) {
        val file = getFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText()
            if (raw.isBlank()) return emptyList()
            val array = JSONArray(raw)
            val list = ArrayList<FocusSession>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val tsArray = obj.optJSONArray("distractionTimestamps") ?: JSONArray()
                val timestamps = ArrayList<Long>(tsArray.length())
                for (j in 0 until tsArray.length()) {
                    timestamps.add(tsArray.getLong(j))
                }
                list.add(
                    FocusSession(
                        sessionId = obj.optString("sessionId", UUID.randomUUID().toString()),
                        mode = obj.optString("mode", "POMODORO"),
                        tag = obj.optString("tag", "General"),
                        startTimeMillis = obj.optLong("startTimeMillis", 0L),
                        endTimeMillis = obj.optLong("endTimeMillis", 0L),
                        plannedDurationMillis = obj.optLong("plannedDurationMillis", 0L),
                        completed = obj.optBoolean("completed", false),
                        distractionTimestamps = timestamps
                    )
                )
            }
            list.sortedByDescending { it.startTimeMillis }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSession(context: Context, session: FocusSession) = synchronized(lock) {
        val existing = loadSessions(context).toMutableList()
        existing.removeAll { it.sessionId == session.sessionId }
        existing.add(0, session)
        writeAll(context, existing)
    }

    fun exportRawJson(context: Context): String = synchronized(lock) {
        val file = getFile(context)
        return if (file.exists()) {
            file.readText()
        } else {
            "[]"
        }
    }

    private fun writeAll(context: Context, sessions: List<FocusSession>) {
        val array = JSONArray()
        for (s in sessions) {
            val obj = JSONObject()
            obj.put("sessionId", s.sessionId)
            obj.put("mode", s.mode)
            obj.put("tag", s.tag)
            obj.put("startTimeMillis", s.startTimeMillis)
            obj.put("endTimeMillis", s.endTimeMillis)
            obj.put("plannedDurationMillis", s.plannedDurationMillis)
            obj.put("completed", s.completed)
            val tsArray = JSONArray()
            for (ts in s.distractionTimestamps) {
                tsArray.put(ts)
            }
            obj.put("distractionTimestamps", tsArray)
            array.put(obj)
        }
        val target = getFile(context)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.writeText(array.toString(2))
        if (!tmp.renameTo(target)) {
            target.writeText(array.toString(2))
            tmp.delete()
        }
    }

    fun computeAnalytics(sessions: List<FocusSession>): AnalyticsSummary {
        val focusMinutesByHour = DoubleArray(24)
        val completedFocusMinutesByHour = DoubleArray(24)
        val distractionsByHour = IntArray(24)

        val todayStartMillis = startOfTodayMillis()
        var todayFocusMillis = 0L
        var totalFocusMillis = 0L
        var totalDistractions = 0
        var completedCount = 0

        val breakingPoints = mutableListOf<Double>()

        val cal = Calendar.getInstance()

        for (session in sessions) {
            val safeEnd = max(session.startTimeMillis, session.endTimeMillis)
            val durationMillis = safeEnd - session.startTimeMillis
            if (durationMillis <= 0L) continue

            totalFocusMillis += durationMillis
            totalDistractions += session.distractionTimestamps.size
            if (session.completed) completedCount++

            if (session.endTimeMillis >= todayStartMillis) {
                val overlapStart = max(session.startTimeMillis, todayStartMillis)
                todayFocusMillis += max(0L, safeEnd - overlapStart)
            }

            // Slice session duration across exact clock hours it overlaps.
            var cursor = session.startTimeMillis
            while (cursor < safeEnd) {
                cal.timeInMillis = cursor
                val hour = cal.get(Calendar.HOUR_OF_DAY)
                cal.set(Calendar.MINUTE, 59)
                cal.set(Calendar.SECOND, 59)
                cal.set(Calendar.MILLISECOND, 999)
                val hourEnd = min(safeEnd, cal.timeInMillis + 1L)
                val sliceMinutes = max(0L, hourEnd - cursor) / 60_000.0
                focusMinutesByHour[hour] += sliceMinutes
                if (session.completed) {
                    completedFocusMinutesByHour[hour] += sliceMinutes
                }
                cursor = hourEnd
            }

            // Bucket exact distraction timestamps by hour of day.
            for (ts in session.distractionTimestamps) {
                cal.timeInMillis = ts
                val hour = cal.get(Calendar.HOUR_OF_DAY)
                distractionsByHour[hour] += 1
            }

            // Breaking point: minutes from session start to first distraction tap.
            val firstTap = session.distractionTimestamps.minOrNull()
            if (firstTap != null && firstTap >= session.startTimeMillis) {
                breakingPoints.add((firstTap - session.startTimeMillis) / 60_000.0)
            }
        }

        val hourlyDensity = (0..23).map { hour ->
            val focusHours = focusMinutesByHour[hour] / 60.0
            val density = if (focusHours > 0.0) {
                distractionsByHour[hour] / focusHours
            } else {
                0.0
            }
            HourlyDensity(
                hour = hour,
                focusMinutes = focusMinutesByHour[hour],
                distractionCount = distractionsByHour[hour],
                distractionsPerFocusHour = density
            )
        }

        val peakDistractionHour = hourlyDensity
            .filter { it.distractionCount > 0 && it.focusMinutes > 0.0 }
            .maxByOrNull { it.distractionsPerFocusHour }
            ?.hour

        // Golden Hour: best 2-hour consecutive window (high completed focus min, low distraction rate).
        var goldenHour: GoldenHourWindow? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (startHour in 0..23) {
            val h2 = (startHour + 1) % 24
            val completedMins = completedFocusMinutesByHour[startHour] + completedFocusMinutesByHour[h2]
            if (completedMins <= 0.0) continue
            val totalMins = focusMinutesByHour[startHour] + focusMinutesByHour[h2]
            val distractions = distractionsByHour[startHour] + distractionsByHour[h2]
            val ratePerHour = if (totalMins > 0.0) distractions / (totalMins / 60.0) else 0.0
            // Score rewards completed focus minutes and penalizes distraction rate per hour.
            val score = completedMins / (1.0 + ratePerHour)
            if (score > bestScore) {
                bestScore = score
                goldenHour = GoldenHourWindow(
                    startHour = startHour,
                    endHour = (startHour + 2) % 24,
                    completedFocusMinutes = completedMins,
                    distractionRatePerHour = ratePerHour
                )
            }
        }

        val totalFocusMinutes = totalFocusMillis / 60_000.0
        val efficiencyPercent = if (totalFocusMinutes > 0.0) {
            val uninterrupted = max(0.0, totalFocusMinutes - totalDistractions * PENALTY_MINUTES_PER_DISTRACTION)
            (uninterrupted / totalFocusMinutes) * 100.0
        } else {
            100.0
        }

        val breakingPointAvg = if (breakingPoints.isNotEmpty()) {
            breakingPoints.average()
        } else {
            null
        }

        return AnalyticsSummary(
            todayFocusMinutes = todayFocusMillis / 60_000.0,
            totalSessions = sessions.size,
            completedSessions = completedCount,
            totalFocusMinutes = totalFocusMinutes,
            totalDistractions = totalDistractions,
            efficiencyPercent = efficiencyPercent,
            breakingPointMinutes = breakingPointAvg,
            hourlyDensity = hourlyDensity,
            peakDistractionHour = peakDistractionHour,
            goldenHour = goldenHour
        )
    }

    private fun startOfTodayMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
