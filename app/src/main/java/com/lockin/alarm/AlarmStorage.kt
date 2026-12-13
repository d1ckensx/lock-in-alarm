package com.lockin.alarm

import android.content.Context
import org.json.JSONArray

object AlarmStorage {
    private const val PREF_NAME = "lock_in_alarm_prefs"
    private const val KEY_ALARMS = "alarms_json"
    private const val KEY_NEXT_ID = "next_alarm_id"

    fun loadAlarms(context: Context): MutableList<AlarmItem> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS, null) ?: return mutableListOf()
        val list = mutableListOf<AlarmItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(AlarmItem.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return list.sortedWith(compareBy<AlarmItem> { it.hour }.thenBy { it.minute }).toMutableList()
    }

    fun saveAlarms(context: Context, alarms: List<AlarmItem>) {
        val sorted = alarms.sortedWith(compareBy<AlarmItem> { it.hour }.thenBy { it.minute })
        val arr = JSONArray()
        sorted.forEach { arr.put(it.toJson()) }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ALARMS, arr.toString())
            .apply()
    }

    fun nextId(context: Context): Int {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val id = prefs.getInt(KEY_NEXT_ID, 100)
        prefs.edit().putInt(KEY_NEXT_ID, id + 1).apply()
        return id
    }

    fun findById(context: Context, id: Int): AlarmItem? {
        return loadAlarms(context).firstOrNull { it.id == id }
    }
}
