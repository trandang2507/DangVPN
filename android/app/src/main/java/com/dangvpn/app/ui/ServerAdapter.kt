package com.dangvpn.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.dangvpn.app.R
import com.dangvpn.app.model.ServerProfile

class ServerAdapter(
    private val onSelect: (ServerProfile) -> Unit,
    private val onShare: (ServerProfile) -> Unit,
    private val onEdit: (ServerProfile) -> Unit,
    private val onDelete: (ServerProfile) -> Unit
) : RecyclerView.Adapter<ServerAdapter.VH>() {

    private var items: List<ServerProfile> = emptyList()
    private var selectedId: String? = null

    fun submit(list: List<ServerProfile>, currentSelectedId: String?) {
        items = list
        selectedId = currentSelectedId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_server, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.bind(item, item.id == selectedId)
    }

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        private val root: View = v.findViewById(R.id.rowRoot)
        private val selectedBar: View = v.findViewById(R.id.vSelectedBar)
        private val name: TextView = v.findViewById(R.id.tvServerName)
        private val hostPort: TextView = v.findViewById(R.id.tvHostPort)
        private val protocolTag: TextView = v.findViewById(R.id.tvProtocolTag)
        private val spoofTag: TextView = v.findViewById(R.id.tvSpoofTag)
        private val ping: TextView = v.findViewById(R.id.tvPing)
        private val btnShare: ImageButton = v.findViewById(R.id.btnShare)
        private val btnEdit: ImageButton = v.findViewById(R.id.btnEdit)
        private val btnDelete: ImageButton = v.findViewById(R.id.btnDelete)

        fun bind(item: ServerProfile, selected: Boolean) {
            selectedBar.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            root.setBackgroundColor(if (selected) Color.parseColor("#18222B") else Color.TRANSPARENT)

            name.text = item.name
            hostPort.text = item.hostPortLabel()
            protocolTag.text = item.protocolTag()

            if (item.isDecoy()) {
                spoofTag.visibility = View.VISIBLE
                spoofTag.text = if (item.spoofMethod.isNotBlank()) "SPOOF · ${item.spoofMethod}" else "SPOOF"
            } else {
                spoofTag.visibility = View.GONE
            }

            when {
                item.lastPingMs > 0 -> {
                    ping.text = "${item.lastPingMs}ms"
                    ping.setTextColor(
                        when {
                            item.lastPingMs < 120 -> Color.parseColor("#10B981")
                            item.lastPingMs < 260 -> Color.parseColor("#F59E0B")
                            else -> Color.parseColor("#EF4444")
                        }
                    )
                }
                item.lastPingMs == -2 -> {
                    ping.text = "timeout"
                    ping.setTextColor(Color.parseColor("#EF4444"))
                }
                else -> {
                    ping.text = ""
                }
            }

            root.setOnClickListener { onSelect(item) }
            btnShare.setOnClickListener { onShare(item) }
            btnEdit.setOnClickListener { onEdit(item) }
            btnDelete.setOnClickListener { onDelete(item) }
        }
    }
}
