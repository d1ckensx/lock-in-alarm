package com.lockin.alarm

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch

class AlarmAdapter(
    private var items: List<AlarmItem>,
    private val onToggle: (AlarmItem, Boolean) -> Unit,
    private val onClick: (AlarmItem) -> Unit
) : RecyclerView.Adapter<AlarmAdapter.Holder>() {

    fun submitList(newItems: List<AlarmItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_alarm, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.txtTime.text = item.formattedTime()
        holder.txtLabel.text = if (item.label.isNotBlank()) item.label else "นาฬิกาปลุก"
        holder.txtDays.text = "· ${item.repeatSummaryThai()}"
        holder.txtMeta.text = "หูฟังเท่านั้น · ${item.toneDisplayName()} · ${item.volumePercent}%"

        val alpha = if (item.enabled) 1.0f else 0.45f
        holder.txtTime.alpha = alpha
        holder.txtLabel.alpha = alpha
        holder.txtDays.alpha = alpha
        holder.txtMeta.alpha = alpha

        holder.switchEnabled.setOnCheckedChangeListener(null)
        holder.switchEnabled.isChecked = item.enabled
        holder.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
            onToggle(item, isChecked)
        }

        holder.itemView.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val txtTime: TextView = v.findViewById(R.id.txtAlarmTime)
        val txtLabel: TextView = v.findViewById(R.id.txtAlarmLabel)
        val txtDays: TextView = v.findViewById(R.id.txtAlarmDays)
        val txtMeta: TextView = v.findViewById(R.id.txtAlarmMeta)
        val switchEnabled: MaterialSwitch = v.findViewById(R.id.switchAlarmEnabled)
    }
}
