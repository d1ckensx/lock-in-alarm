package com.lockin.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

/**
 * Foreground service that runs while an alarm is ringing.
 * Strict policy:
 *  - Headphones connected (wired / USB-C / Bluetooth): play via USAGE_MEDIA (headphones only, NEVER phone speaker).
 *  - Headphones NOT connected (or unplugged mid-alarm): IMMEDIATELY cut audio and vibrate only.
 */
class AlarmService : Service() {

    private val tonePlayer = HeadphoneTonePlayer()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null
    private var vibrator: Vibrator? = null
    private var savedMediaVolume: Int? = null
    private var currentAlarm: AlarmItem? = null
    private var isPlayingHeadphoneAudio = false
    private var isVibrating = false
    private var deviceCallbackRegistered = false
    private var noisyReceiverRegistered = false

    private val autoStopRunnable = Runnable {
        stopAlarmAndFinish()
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Immediately cut audio before a single sample can leak to the speaker!
                stopHeadphoneAudioImmediately()
                evaluateAudioRoute()
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            mainHandler.post { evaluateAudioRoute() }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!AudioRouteHelper.isHeadphoneConnected(this@AlarmService)) {
                stopHeadphoneAudioImmediately()
            }
            mainHandler.post { evaluateAudioRoute() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS -> {
                stopAlarmAndFinish()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE -> {
                val alarmId = intent.getIntExtra(EXTRA_ALARM_ID, currentAlarm?.id ?: -1)
                if (alarmId != -1) {
                    AlarmScheduler.scheduleSnooze(this, alarmId, snoozeMinutes = 5)
                }
                stopAlarmAndFinish()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val alarmId = intent.getIntExtra(EXTRA_ALARM_ID, -1)
                val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
                val alarm = AlarmStorage.findById(this, alarmId) ?: AlarmItem(
                    id = alarmId,
                    hour = 7,
                    minute = 0,
                    label = "นาฬิกาปลุก"
                )
                currentAlarm = alarm

                // Handle repeating vs one-shot reschedule immediately
                if (!isSnooze) {
                    handlePostTriggerSchedule(alarm)
                }

                acquireWakeLock()
                val notification = buildRingingNotification(alarm)
                startForeground(NOTIFICATION_ID, notification)

                registerAudioMonitors()
                evaluateAudioRoute()

                // Safety auto-stop after 10 minutes
                mainHandler.removeCallbacks(autoStopRunnable)
                mainHandler.postDelayed(autoStopRunnable, 10 * 60_000L)

                // Launch full-screen lock-screen ringing activity
                val ringIntent = Intent(this, AlarmRingingActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra(EXTRA_ALARM_ID, alarm.id)
                    putExtra(EXTRA_ALARM_LABEL, alarm.label)
                    putExtra(EXTRA_ALARM_TIME, alarm.formattedTime())
                }
                try {
                    startActivity(ringIntent)
                } catch (_: Exception) {
                    // Full-screen notification intent will still show over lock screen
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handlePostTriggerSchedule(alarm: AlarmItem) {
        val list = AlarmStorage.loadAlarms(this)
        val idx = list.indexOfFirst { it.id == alarm.id }
        if (idx == -1) return
        if (alarm.repeatDays.isEmpty()) {
            list[idx] = alarm.copy(enabled = false)
            AlarmStorage.saveAlarms(this, list)
            AlarmScheduler.cancel(this, alarm.id)
        } else {
            AlarmScheduler.schedule(this, alarm)
        }
    }

    private fun registerAudioMonitors() {
        if (!noisyReceiverRegistered) {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(noisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        }
        if (!deviceCallbackRegistered) {
            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            deviceCallbackRegistered = true
        }
    }

    private fun unregisterAudioMonitors() {
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(noisyReceiver) } catch (_: Exception) {}
            noisyReceiverRegistered = false
        }
        if (deviceCallbackRegistered) {
            try { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) } catch (_: Exception) {}
            deviceCallbackRegistered = false
        }
    }

    private fun evaluateAudioRoute() {
        val alarm = currentAlarm ?: return
        val status = AudioRouteHelper.getHeadphoneStatus(this)

        if (status.connected) {
            if (!isPlayingHeadphoneAudio) {
                startHeadphoneAudio(alarm)
            }
            if (alarm.vibrateWithHeadphones) {
                startVibration(gentle = true)
            } else {
                stopVibration()
            }
        } else {
            // STRICT NO-SPEAKER GUARANTEE: never play sound when headphones are disconnected
            stopHeadphoneAudioImmediately()
            startVibration(gentle = false)
        }

        // Notify ringing UI of current route state
        sendBroadcast(Intent(ACTION_ROUTE_CHANGED).apply {
            setPackage(packageName)
            putExtra(EXTRA_HEADPHONES_CONNECTED, status.connected)
            putExtra(EXTRA_DEVICE_LABEL, status.deviceLabel)
        })
    }

    private fun startHeadphoneAudio(alarm: AlarmItem) {
        val am = audioManager ?: return
        if (!AudioRouteHelper.isHeadphoneConnected(this)) return

        if (savedMediaVolume == null) {
            savedMediaVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val targetVol = ((alarm.volumePercent / 100f) * maxVol).toInt().coerceIn(1, maxVol)
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
        } catch (_: Exception) {
        }

        isPlayingHeadphoneAudio = true
        tonePlayer.start(tone = alarm.tone, fadeIn = alarm.fadeIn, loop = true)
    }

    private fun stopHeadphoneAudioImmediately() {
        if (isPlayingHeadphoneAudio) {
            isPlayingHeadphoneAudio = false
            tonePlayer.stop()
        }
        restoreMediaVolume()
    }

    private fun restoreMediaVolume() {
        val prev = savedMediaVolume ?: return
        savedMediaVolume = null
        try {
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, prev, 0)
        } catch (_: Exception) {
        }
    }

    private fun startVibration(gentle: Boolean) {
        if (isVibrating) return
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        isVibrating = true

        val timings = if (gentle) {
            longArrayOf(0, 350, 900, 350, 1200)
        } else {
            // Clear rhythmic wake-up vibration pattern when no headphones are connected
            longArrayOf(0, 600, 350, 600, 350, 800, 700)
        }
        val amplitudes = if (gentle) {
            intArrayOf(0, 150, 0, 150, 0)
        } else {
            intArrayOf(0, 255, 0, 255, 0, 255, 0)
        }
        val effect = VibrationEffect.createWaveform(timings, amplitudes, 0)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_ALARM)
                .build()
            vib.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            vib.vibrate(effect, attrs)
        }
    }

    private fun stopVibration() {
        if (isVibrating) {
            isVibrating = false
            try { vibrator?.cancel() } catch (_: Exception) {}
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LockInAlarm:RingingWakeLock").apply {
            acquire(11 * 60_000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun stopAlarmAndFinish() {
        mainHandler.removeCallbacks(autoStopRunnable)
        unregisterAudioMonitors()
        stopHeadphoneAudioImmediately()
        stopVibration()
        releaseWakeLock()

        sendBroadcast(Intent(ACTION_ALARM_STOPPED).apply { setPackage(packageName) })
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoStopRunnable)
        unregisterAudioMonitors()
        stopHeadphoneAudioImmediately()
        stopVibration()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "นาฬิกาปลุก (เฉพาะหูฟัง)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "แจ้งเตือนนาฬิกาปลุก Lock In Alarm แบบไม่ออกลำโพงเครื่อง"
            setSound(null, null) // CRITICAL: zero notification sound so it NEVER leaks to speaker
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildRingingNotification(alarm: AlarmItem): Notification {
        val status = AudioRouteHelper.getHeadphoneStatus(this)
        val contentText = if (status.connected) {
            "กำลังปลุกเฉพาะในหูฟัง (${status.deviceLabel})"
        } else {
            "โหมดสั่นอย่างเดียว (ไม่ได้ต่อหูฟัง · ไม่ออกลำโพง)"
        }

        val fullScreenIntent = Intent(this, AlarmRingingActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_ALARM_ID, alarm.id)
            putExtra(EXTRA_ALARM_LABEL, alarm.label)
            putExtra(EXTRA_ALARM_TIME, alarm.formattedTime())
        }
        val fullScreenPending = PendingIntent.getActivity(
            this,
            alarm.id + 20000,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = PendingIntent.getService(
            this,
            alarm.id + 30000,
            Intent(this, AlarmService::class.java).apply { action = ACTION_DISMISS },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getService(
            this,
            alarm.id + 40000,
            Intent(this, AlarmService::class.java).apply {
                action = ACTION_SNOOZE
                putExtra(EXTRA_ALARM_ID, alarm.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (alarm.label.isNotBlank()) "${alarm.formattedTime()} · ${alarm.label}" else "นาฬิกาปลุก ${alarm.formattedTime()}"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle(title)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setFullScreenIntent(fullScreenPending, true)
            .setContentIntent(fullScreenPending)
            .addAction(0, "เลื่อน 5 น.", snoozeIntent)
            .addAction(0, "ปิดปลุก", dismissIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "lockin_headphone_alarm_channel"
        const val NOTIFICATION_ID = 7001

        const val ACTION_START = "com.lockin.alarm.ACTION_START"
        const val ACTION_DISMISS = "com.lockin.alarm.ACTION_DISMISS"
        const val ACTION_SNOOZE = "com.lockin.alarm.ACTION_SNOOZE"
        const val ACTION_ROUTE_CHANGED = "com.lockin.alarm.ACTION_ROUTE_CHANGED"
        const val ACTION_ALARM_STOPPED = "com.lockin.alarm.ACTION_ALARM_STOPPED"

        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_ALARM_LABEL = "extra_alarm_label"
        const val EXTRA_ALARM_TIME = "extra_alarm_time"
        const val EXTRA_IS_SNOOZE = "extra_is_snooze"
        const val EXTRA_HEADPHONES_CONNECTED = "extra_headphones_connected"
        const val EXTRA_DEVICE_LABEL = "extra_device_label"
    }
}
