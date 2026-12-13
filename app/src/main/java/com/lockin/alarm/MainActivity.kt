package com.lockin.alarm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var headphoneStatusDot: View
    private lateinit var headphoneStatusText: TextView
    private lateinit var txtNextAlarm: TextView
    private lateinit var permissionBanner: View
    private lateinit var txtPermTitle: TextView
    private lateinit var txtPermDesc: TextView
    private lateinit var btnFixPermission: MaterialButton
    private lateinit var emptyState: View
    private lateinit var recyclerAlarms: RecyclerView

    private lateinit var adapter: AlarmAdapter
    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val previewPlayer = HeadphoneTonePlayer()

    private var alarms: MutableList<AlarmItem> = mutableListOf()

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            mainHandler.post { updateHeadphoneStatusUI() }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!AudioRouteHelper.isHeadphoneConnected(this@MainActivity)) {
                previewPlayer.stop()
            }
            mainHandler.post { updateHeadphoneStatusUI() }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionBanner()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        headphoneStatusDot = findViewById(R.id.headphoneStatusDot)
        headphoneStatusText = findViewById(R.id.headphoneStatusText)
        txtNextAlarm = findViewById(R.id.txtNextAlarm)
        permissionBanner = findViewById(R.id.permissionBanner)
        txtPermTitle = findViewById(R.id.txtPermTitle)
        txtPermDesc = findViewById(R.id.txtPermDesc)
        btnFixPermission = findViewById(R.id.btnFixPermission)
        emptyState = findViewById(R.id.emptyState)
        recyclerAlarms = findViewById(R.id.recyclerAlarms)

        adapter = AlarmAdapter(
            items = emptyList(),
            onToggle = { item, enabled -> toggleAlarm(item, enabled) },
            onClick = { item -> openAlarmEditor(item) }
        )
        recyclerAlarms.layoutManager = LinearLayoutManager(this)
        recyclerAlarms.adapter = adapter

        findViewById<ExtendedFloatingActionButton>(R.id.fabAddAlarm).setOnClickListener {
            openAlarmEditor(null)
        }

        loadAndRender()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        updateHeadphoneStatusUI()
        updatePermissionBanner()
        loadAndRender()
    }

    override fun onPause() {
        super.onPause()
        previewPlayer.stop()
        try { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) } catch (_: Exception) {}
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun updatePermissionBanner() {
        val needsExact = !AlarmScheduler.canScheduleExactAlarms(this)
        val needsNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

        if (needsExact) {
            permissionBanner.visibility = View.VISIBLE
            txtPermTitle.text = "ต้องอนุญาตสิทธิ์ตั้งปลุกตรงเวลา"
            txtPermDesc.text = "เพื่อให้ปลุกตรงเวลาแม้ล็อกหน้าจอหรือปิดแอป"
            btnFixPermission.setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    try { startActivity(intent) } catch (_: Exception) {}
                }
            }
        } else if (needsNotif) {
            permissionBanner.visibility = View.VISIBLE
            txtPermTitle.text = "อนุญาตการแจ้งเตือนนาฬิกาปลุก"
            txtPermDesc.text = "เพื่อให้เด้งหน้าจอปิดปลุกขึ้นมาบนหน้าจอล็อก"
            btnFixPermission.setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        } else {
            permissionBanner.visibility = View.GONE
        }
    }

    private fun updateHeadphoneStatusUI() {
        val status = AudioRouteHelper.getHeadphoneStatus(this)
        if (status.connected) {
            headphoneStatusText.text = status.deviceLabel
            headphoneStatusText.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            headphoneStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.green))
        } else {
            headphoneStatusText.text = "ไม่ได้ต่อหูฟัง (สั่น)"
            headphoneStatusText.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            headphoneStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.amber))
        }
    }

    private fun loadAndRender() {
        alarms = AlarmStorage.loadAlarms(this)
        adapter.submitList(alarms.toList())
        emptyState.visibility = if (alarms.isEmpty()) View.VISIBLE else View.GONE
        recyclerAlarms.visibility = if (alarms.isEmpty()) View.GONE else View.VISIBLE
        updateNextAlarmSummary()
    }

    private fun updateNextAlarmSummary() {
        val now = System.currentTimeMillis()
        val next = alarms.filter { it.enabled }
            .minByOrNull { it.nextTriggerTimeMillis(now) }

        if (next == null) {
            txtNextAlarm.text = "ยังไม่มีนาฬิกาปลุกที่เปิดไว้"
            return
        }
        val diffMs = (next.nextTriggerTimeMillis(now) - now).coerceAtLeast(0L)
        val totalMin = ((diffMs + 59_999L) / 60_000L).toInt()
        val hours = totalMin / 60
        val mins = totalMin % 60
        val remain = when {
            hours > 0 && mins > 0 -> "อีก $hours ชม. $mins นาที"
            hours > 0 -> "อีก $hours ชั่วโมง"
            mins > 0 -> "อีก $mins นาที"
            else -> "น้อยกว่า 1 นาที"
        }
        txtNextAlarm.text = "ปลุกถัดไป ${next.formattedTime()} ($remain)"
    }

    private fun toggleAlarm(item: AlarmItem, enabled: Boolean) {
        val idx = alarms.indexOfFirst { it.id == item.id }
        if (idx == -1) return
        val updated = item.copy(enabled = enabled)
        alarms[idx] = updated
        AlarmStorage.saveAlarms(this, alarms)
        if (enabled) {
            AlarmScheduler.schedule(this, updated)
        } else {
            AlarmScheduler.cancel(this, updated.id)
        }
        adapter.submitList(alarms.toList())
        updateNextAlarmSummary()
    }

    private fun openAlarmEditor(existing: AlarmItem?) {
        val dialog = BottomSheetDialog(this, R.style.LockInBottomSheetDialog)
        val view = layoutInflater.inflate(R.layout.dialog_edit_alarm, null)
        dialog.setContentView(view)

        val txtTitle = view.findViewById<TextView>(R.id.txtSheetTitle)
        val timePicker = view.findViewById<TimePicker>(R.id.timePicker)
        val editLabel = view.findViewById<TextInputEditText>(R.id.editLabel)
        val daysContainer = view.findViewById<LinearLayout>(R.id.daysContainer)
        val chipGroupTone = view.findViewById<ChipGroup>(R.id.chipGroupTone)
        val btnPreviewTone = view.findViewById<TextView>(R.id.btnPreviewTone)
        val sliderVolume = view.findViewById<Slider>(R.id.sliderVolume)
        val txtVolumePercent = view.findViewById<TextView>(R.id.txtVolumePercent)
        val switchFadeIn = view.findViewById<MaterialSwitch>(R.id.switchFadeIn)
        val switchVibrate = view.findViewById<MaterialSwitch>(R.id.switchVibrate)
        val btnDelete = view.findViewById<MaterialButton>(R.id.btnDeleteAlarm)
        val btnSave = view.findViewById<MaterialButton>(R.id.btnSaveAlarm)

        timePicker.setIs24HourView(true)
        if (existing != null) {
            txtTitle.text = "แก้ไขนาฬิกาปลุก"
            timePicker.hour = existing.hour
            timePicker.minute = existing.minute
            editLabel.setText(existing.label)
            sliderVolume.value = existing.volumePercent.toFloat()
            txtVolumePercent.text = "${existing.volumePercent}%"
            switchFadeIn.isChecked = existing.fadeIn
            switchVibrate.isChecked = existing.vibrateWithHeadphones
            btnDelete.visibility = View.VISIBLE
            when (existing.tone) {
                AlarmItem.TONE_BELL -> chipGroupTone.check(R.id.chipToneBell)
                AlarmItem.TONE_DIGITAL -> chipGroupTone.check(R.id.chipToneDigital)
                else -> chipGroupTone.check(R.id.chipToneChime)
            }
        } else {
            txtTitle.text = "ตั้งนาฬิกาปลุกใหม่"
            val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
            timePicker.hour = cal.get(Calendar.HOUR_OF_DAY)
            timePicker.minute = cal.get(Calendar.MINUTE)
        }

        val selectedDays = existing?.repeatDays?.toMutableSet() ?: mutableSetOf()
        val dayItems = listOf(
            Calendar.MONDAY to "จ",
            Calendar.TUESDAY to "อ",
            Calendar.WEDNESDAY to "พ",
            Calendar.THURSDAY to "พฤ",
            Calendar.FRIDAY to "ศ",
            Calendar.SATURDAY to "ส",
            Calendar.SUNDAY to "อา"
        )
        val density = resources.displayMetrics.density
        dayItems.forEach { (dow, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12f
                val sizePx = (38 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = (6 * density).toInt()
                }
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_pill)
                fun refreshStyle() {
                    val active = selectedDays.contains(dow)
                    setTextColor(
                        ContextCompat.getColor(
                            this@MainActivity,
                            if (active) R.color.text_primary else R.color.text_muted
                        )
                    )
                    backgroundTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(
                            this@MainActivity,
                            if (active) R.color.accent else R.color.surface_2
                        )
                    )
                }
                refreshStyle()
                setOnClickListener {
                    if (selectedDays.contains(dow)) selectedDays.remove(dow) else selectedDays.add(dow)
                    refreshStyle()
                }
            }
            daysContainer.addView(pill)
        }

        sliderVolume.addOnChangeListener { _, value, _ ->
            txtVolumePercent.text = "${value.toInt()}%"
        }

        fun selectedTone(): String = when (chipGroupTone.checkedChipId) {
            R.id.chipToneBell -> AlarmItem.TONE_BELL
            R.id.chipToneDigital -> AlarmItem.TONE_DIGITAL
            else -> AlarmItem.TONE_CHIME
        }

        btnPreviewTone.setOnClickListener {
            if (!AudioRouteHelper.isHeadphoneConnected(this)) {
                Toast.makeText(this, "กรุณาต่อหูฟังก่อนลองฟังเสียง (แอปนี้จะไม่ออกลำโพงเครื่อง)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            previewPlayer.start(selectedTone(), fadeIn = false, loop = false)
        }

        btnDelete.setOnClickListener {
            previewPlayer.stop()
            if (existing != null) {
                AlarmScheduler.cancel(this, existing.id)
                alarms.removeAll { it.id == existing.id }
                AlarmStorage.saveAlarms(this, alarms)
                loadAndRender()
            }
            dialog.dismiss()
        }

        btnSave.setOnClickListener {
            previewPlayer.stop()
            val id = existing?.id ?: AlarmStorage.nextId(this)
            val newItem = AlarmItem(
                id = id,
                hour = timePicker.hour,
                minute = timePicker.minute,
                label = editLabel.text?.toString()?.trim().orEmpty(),
                enabled = true,
                repeatDays = selectedDays.toSet(),
                tone = selectedTone(),
                volumePercent = sliderVolume.value.toInt(),
                fadeIn = switchFadeIn.isChecked,
                vibrateWithHeadphones = switchVibrate.isChecked
            )
            alarms.removeAll { it.id == id }
            alarms.add(newItem)
            AlarmStorage.saveAlarms(this, alarms)
            AlarmScheduler.schedule(this, newItem)
            loadAndRender()
            dialog.dismiss()
        }

        dialog.setOnDismissListener { previewPlayer.stop() }
        dialog.show()
    }
}
