package com.lockin.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRIGGER) return
        val alarmId = intent.getIntExtra(AlarmService.EXTRA_ALARM_ID, -1)
        val isSnooze = intent.getBooleanExtra(AlarmService.EXTRA_IS_SNOOZE, false)
        if (alarmId == -1) return

        val serviceIntent = Intent(context, AlarmService::class.java).apply {
            action = AlarmService.ACTION_START
            putExtra(AlarmService.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmService.EXTRA_IS_SNOOZE, isSnooze)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }

    companion object {
        const val ACTION_TRIGGER = "com.lockin.alarm.ACTION_TRIGGER"
    }
}
