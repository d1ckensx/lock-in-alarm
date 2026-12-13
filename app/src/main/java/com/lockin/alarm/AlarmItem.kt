package com.lockin.alarm

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

data class AlarmItem(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val label: String = "",
    val enabled: Boolean = true,
    val repeatDays: Set<Int> = emptySet(), // Calendar.SUNDAY (1) .. Calendar.SATURDAY (7)
    val tone: String = TONE_CHIME,         // "chime" | "bell" | "digital"
    val volumePercent: Int = 70,           // 15..100
    val fadeIn: Boolean = true,
    val vibrateWithHeadphones: Boolean = true
) {
    fun formattedTime(): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    fun toneDisplayName(): String = when (tone) {
        TONE_BELL -> "Pulse Bell"
        TONE_DIGITAL -> "Digital Beep"
        else -> "Soft Chime"
    }

    fun repeatSummaryThai(): String {
        if (repeatDays.isEmpty()) return "ครั้งเดียว"
        if (repeatDays.size == 7) return "ทุกวัน"
        val weekdays = setOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY
        )
        val weekend = setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        if (repeatDays == weekdays) return "จ–ศ"
        if (repeatDays == weekend) return "ส–อา"
        val ordered = listOf(
            Calendar.MONDAY to "จ",
            Calendar.TUESDAY to "อ",
            Calendar.WEDNESDAY to "พ",
            Calendar.THURSDAY to "พฤ",
            Calendar.FRIDAY to "ศ",
            Calendar.SATURDAY to "ส",
            Calendar.SUNDAY to "อา"
        )
        return ordered.filter { repeatDays.contains(it.first) }.joinToString(" ") { it.second }
    }

    fun nextTriggerTimeMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (repeatDays.isEmpty()) {
            if (cal.timeInMillis <= nowMillis) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis
        }
        for (offset in 0..7) {
            val candidate = (cal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, offset)
            }
            val dow = candidate.get(Calendar.DAY_OF_WEEK)
            if (repeatDays.contains(dow) && candidate.timeInMillis > nowMillis) {
                return candidate.timeInMillis
            }
        }
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun toJson(): JSONObject {
        val daysArr = JSONArray()
        repeatDays.sorted().forEach { daysArr.put(it) }
        return JSONObject().apply {
            put("id", id)
            put("hour", hour)
            put("minute", minute)
            put("label", label)
            put("enabled", enabled)
            put("repeatDays", daysArr)
            put("tone", tone)
            put("volumePercent", volumePercent)
            put("fadeIn", fadeIn)
            put("vibrateWithHeadphones", vibrateWithHeadphones)
        }
    }

    companion object {
        const val TONE_CHIME = "chime"
        const val TONE_BELL = "bell"
        const val TONE_DIGITAL = "digital"

        fun fromJson(obj: JSONObject): AlarmItem {
            val days = mutableSetOf<Int>()
            val arr = obj.optJSONArray("repeatDays")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    days.add(arr.optInt(i))
                }
            }
            return AlarmItem(
                id = obj.getInt("id"),
                hour = obj.getInt("hour"),
                minute = obj.getInt("minute"),
                label = obj.optString("label", ""),
                enabled = obj.optBoolean("enabled", true),
                repeatDays = days,
                tone = obj.optString("tone", TONE_CHIME),
                volumePercent = obj.optInt("volumePercent", 70).coerceIn(15, 100),
                fadeIn = obj.optBoolean("fadeIn", true),
                vibrateWithHeadphones = obj.optBoolean("vibrateWithHeadphones", true)
            )
        }
    }
}
