package com.lockin.alarm

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlarmRingingActivity : AppCompatActivity() {

    private lateinit var txtRingingTime: TextView
    private lateinit var txtRingingLabel: TextView
    private lateinit var ringingRouteText: TextView
    private lateinit var ringingRouteDot: View

    private var alarmId: Int = -1

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                AlarmService.ACTION_ALARM_STOPPED -> finish()
                AlarmService.ACTION_ROUTE_CHANGED -> {
                    val connected = intent.getBooleanExtra(AlarmService.EXTRA_HEADPHONES_CONNECTED, false)
                    val label = intent.getStringExtra(AlarmService.EXTRA_DEVICE_LABEL) ?: ""
                    updateRouteBadge(connected, label)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show cleanly over the lock screen and turn the screen on
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_alarm_ringing)

        txtRingingTime = findViewById(R.id.txtRingingTime)
        txtRingingLabel = findViewById(R.id.txtRingingLabel)
        ringingRouteText = findViewById(R.id.ringingRouteText)
        ringingRouteDot = findViewById(R.id.ringingRouteDot)

        alarmId = intent.getIntExtra(AlarmService.EXTRA_ALARM_ID, -1)
        val label = intent.getStringExtra(AlarmService.EXTRA_ALARM_LABEL).orEmpty()
        val timeStr = intent.getStringExtra(AlarmService.EXTRA_ALARM_TIME)
            ?: SimpleDateFormat("HH:mm", Locale.US).format(Date())

        txtRingingTime.text = timeStr
        txtRingingLabel.text = if (label.isNotBlank()) label else "นาฬิกาปลุก"

        val status = AudioRouteHelper.getHeadphoneStatus(this)
        updateRouteBadge(status.connected, status.deviceLabel)

        findViewById<MaterialButton>(R.id.btnSnooze).setOnClickListener {
            startService(Intent(this, AlarmService::class.java).apply {
                action = AlarmService.ACTION_SNOOZE
                putExtra(AlarmService.EXTRA_ALARM_ID, alarmId)
            })
            finish()
        }

        findViewById<MaterialButton>(R.id.btnDismiss).setOnClickListener {
            startService(Intent(this, AlarmService::class.java).apply {
                action = AlarmService.ACTION_DISMISS
            })
            finish()
        }

        val filter = IntentFilter().apply {
            addAction(AlarmService.ACTION_ALARM_STOPPED)
            addAction(AlarmService.ACTION_ROUTE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(serviceReceiver, filter)
        }
    }

    private fun updateRouteBadge(connected: Boolean, deviceLabel: String) {
        if (connected) {
            ringingRouteText.text = "กำลังปลุกในหูฟัง ($deviceLabel)"
            ringingRouteDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.green))
        } else {
            ringingRouteText.text = "โหมดสั่นอย่างเดียว (ไม่ได้ต่อหูฟัง)"
            ringingRouteDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.amber))
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(serviceReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}
