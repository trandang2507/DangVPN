package com.dangvpn.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.dangvpn.app.data.ProfileStore
import com.dangvpn.app.model.AppSettings
import com.dangvpn.app.model.ServerGroup
import com.dangvpn.app.model.ServerProfile
import com.dangvpn.app.vpn.VpnState
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.Inet4Address
import java.net.NetworkInterface

object Dialogs {

    fun showAddMenu(
        context: Context,
        store: ProfileStore,
        activeGroupId: String,
        onImportTextToGroup: (raw: String, targetGroupId: String, newGroupName: String?) -> Unit,
        onPickFileToGroup: (targetGroupId: String) -> Unit,
        onAddSubscription: (name: String, url: String) -> Unit,
        onCreateManual: (targetGroupId: String) -> Unit
    ) {
        val groups = store.getGroups()
        val currentGroup = groups.firstOrNull { it.id == activeGroupId }
        val targetLabel = currentGroup?.name ?: "Tất cả"
        val targetId = currentGroup?.id ?: ServerGroup.ID_UNGROUPED
        val options = arrayOf(
            "Nhập từ Clipboard vào \"$targetLabel\"",
            "Nhập link / Base64 (tùy chọn mục hoặc tạo mục mới)",
            "Nhập từ tệp (.txt) vào \"$targetLabel\"",
            "Thêm gói Subscription URL (tự tạo mục riêng)",
            "Tạo cấu hình thủ công"
        )
        MaterialAlertDialogBuilder(context)
            .setTitle("Thêm cấu hình VPN")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clip.isBlank()) {
                            Toast.makeText(context, "Bộ nhớ tạm đang trống", Toast.LENGTH_SHORT).show()
                        } else {
                            onImportTextToGroup(clip, targetId, null)
                        }
                    }
                    1 -> showPasteWithGroupDialog(context, groups, targetId, onImportTextToGroup)
                    2 -> onPickFileToGroup(targetId)
                    3 -> showAddSubDialog(context, onAddSubscription)
                    4 -> onCreateManual(targetId)
                }
            }
            .show()
    }

    private fun showPasteWithGroupDialog(
        context: Context,
        groups: List<ServerGroup>,
        defaultGroupId: String,
        onImport: (raw: String, targetGroupId: String, newGroupName: String?) -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 20, 44, 10)
        }

        val tvGrp = TextView(context).apply {
            text = "Lưu vào mục:"
            textSize = 12f
        }
        container.addView(tvGrp)

        val labels = listOf("Tất cả (không chia mục)") + groups.map { it.name } + listOf("+ Tạo mục mới...")
        val createIdx = labels.lastIndex
        val spinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, labels)
            val defIdx = groups.indexOfFirst { it.id == defaultGroupId }.let { if (it >= 0) it + 1 else 0 }
            setSelection(defIdx)
        }
        container.addView(spinner)

        val etNewGroup = EditText(context).apply {
            hint = "Nhập tên mục mới (VD: Nhóm 1, Game, Công việc...)"
            isSingleLine = true
            visibility = View.GONE
        }
        container.addView(etNewGroup)

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                etNewGroup.visibility = if (pos == createIdx) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvLinks = TextView(context).apply {
            text = "Link cấu hình (vless://, vmess://, trojan:// hoặc Base64):"
            textSize = 12f
            setPadding(0, 18, 0, 4)
        }
        container.addView(tvLinks)

        val etLinks = EditText(context).apply {
            hint = "Dán 1 hoặc nhiều link vào đây..."
            minLines = 4
            maxLines = 8
        }
        container.addView(etLinks)

        fun dispatchImport(raw: String) {
            val selPos = spinner.selectedItemPosition
            when {
                selPos == createIdx -> {
                    val newName = etNewGroup.text.toString().trim().ifBlank { "Mục mới" }
                    onImport(raw, ServerGroup.ID_UNGROUPED, newName)
                }
                selPos == 0 -> onImport(raw, ServerGroup.ID_UNGROUPED, null)
                else -> onImport(raw, groups[selPos - 1].id, null)
            }
        }

        MaterialAlertDialogBuilder(context)
            .setTitle("Nhập link & chọn mục")
            .setView(container)
            .setPositiveButton("Nhập ngay") { _, _ ->
                dispatchImport(etLinks.text.toString())
            }
            .setNeutralButton("Dán Clipboard") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clip.isBlank()) {
                    Toast.makeText(context, "Bộ nhớ tạm trống", Toast.LENGTH_SHORT).show()
                } else {
                    dispatchImport(clip)
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showCreateGroupDialog(
        context: Context,
        onCreate: (name: String, subUrl: String) -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 24, 44, 12)
        }
        val etName = EditText(context).apply {
            hint = "Tên mục (VD: Nhóm 1, Game, Công việc...)"
            isSingleLine = true
        }
        val etSub = EditText(context).apply {
            hint = "Link Subscription (bỏ trống nếu tạo mục nhập tay)"
            isSingleLine = true
        }
        container.addView(etName)
        container.addView(etSub)

        MaterialAlertDialogBuilder(context)
            .setTitle("Tạo mục mới")
            .setView(container)
            .setPositiveButton("Tạo") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(context, "Cần nhập tên mục", Toast.LENGTH_SHORT).show()
                } else {
                    onCreate(name, etSub.text.toString().trim())
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showManageGroupsDialog(
        context: Context,
        store: ProfileStore,
        onCreate: (name: String, subUrl: String) -> Unit,
        onRename: (group: ServerGroup, newName: String) -> Unit,
        onRefreshSub: (group: ServerGroup) -> Unit,
        onDelete: (group: ServerGroup) -> Unit
    ) {
        val groups = store.getGroups()
        val allProfiles = store.getProfiles()
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle("Quản lý các mục (Nhóm / Sub)")
            .setPositiveButton("+ Tạo mục mới") { _, _ -> showCreateGroupDialog(context, onCreate) }
            .setNegativeButton("Đóng", null)

        if (groups.isEmpty()) {
            builder.setMessage("Chưa có mục riêng nào. Bấm \"+ Tạo mục mới\" để phân nhóm cấu hình theo nhu cầu của bạn.")
            builder.show()
            return
        }

        val lines = groups.map { g ->
            val cnt = allProfiles.count { it.groupId == g.id }
            val subMark = if (g.subUrl.isNotBlank()) " [Sub URL]" else ""
            "${g.name} ($cnt)$subMark"
        }.toTypedArray()

        builder.setItems(lines) { _, idx ->
            val g = groups[idx]
            val actions = mutableListOf("Đổi tên mục")
            if (g.subUrl.isNotBlank()) actions += "Cập nhật Subscription ngay"
            actions += "Xóa mục này (và toàn bộ server bên trong)"
            MaterialAlertDialogBuilder(context)
                .setTitle(g.name)
                .setItems(actions.toTypedArray()) { _, aIdx ->
                    when (actions[aIdx]) {
                        "Đổi tên mục" -> {
                            val et = EditText(context).apply {
                                setText(g.name)
                                isSingleLine = true
                                setPadding(44, 24, 44, 16)
                            }
                            MaterialAlertDialogBuilder(context)
                                .setTitle("Đổi tên mục")
                                .setView(et)
                                .setPositiveButton("Lưu") { _, _ -> onRename(g, et.text.toString()) }
                                .setNegativeButton("Hủy", null)
                                .show()
                        }
                        "Cập nhật Subscription ngay" -> onRefreshSub(g)
                        else -> onDelete(g)
                    }
                }
                .show()
        }.show()
    }

    fun showAddSubDialog(context: Context, onAdd: (String, String) -> Unit) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 24, 44, 12)
        }
        val etName = EditText(context).apply {
            hint = "Tên mục Subscription (VD: Gói Sub 1)"
            isSingleLine = true
        }
        val etUrl = EditText(context).apply {
            hint = "https://..."
            isSingleLine = true
        }
        container.addView(etName)
        container.addView(etUrl)
        MaterialAlertDialogBuilder(context)
            .setTitle("Thêm Subscription URL")
            .setView(container)
            .setPositiveButton("Tải ngay") { _, _ ->
                val url = etUrl.text.toString().trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    onAdd(etName.text.toString().trim().ifBlank { "Sub" }, url)
                } else {
                    Toast.makeText(context, "URL phải bắt đầu bằng http:// hoặc https://", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showBatchReplaceAddressDialog(
        context: Context,
        groupLabel: String,
        onApply: (newAddress: String) -> Unit
    ) {
        val et = EditText(context).apply {
            hint = "VD: cdn.example.com hoặc 1.2.3.4"
            isSingleLine = true
            setPadding(44, 24, 44, 16)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Thay đổi Address cho mục \"$groupLabel\"")
            .setMessage("Đổi đồng loạt địa chỉ (Address) của tất cả cấu hình đang hiển thị trong mục này:")
            .setView(et)
            .setPositiveButton("Áp dụng") { _, _ ->
                val v = et.text.toString().trim()
                if (v.isNotEmpty()) onApply(v)
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showEditServerDialog(
        context: Context,
        groups: List<ServerGroup>,
        initial: ServerProfile?,
        defaultGroupId: String,
        onSave: (ServerProfile) -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 20, 44, 12)
        }

        val tvGrp = TextView(context).apply {
            text = "Thuộc mục"
            textSize = 12f
        }
        container.addView(tvGrp)
        val groupLabels = listOf("Tất cả (không chia mục)") + groups.map { it.name }
        val spinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, groupLabels)
            val targetId = initial?.groupId ?: defaultGroupId
            val idx = groups.indexOfFirst { it.id == targetId }.let { if (it >= 0) it + 1 else 0 }
            setSelection(idx)
        }
        container.addView(spinner)

        fun field(label: String, value: String, num: Boolean = false): EditText {
            val tv = TextView(context).apply {
                text = label
                textSize = 12f
                setPadding(0, 14, 0, 4)
            }
            val et = EditText(context).apply {
                setText(value)
                if (num) inputType = InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
            }
            container.addView(tv)
            container.addView(et)
            return et
        }

        val etName = field("Tên hiển thị", initial?.name ?: "Server Mới")
        val etAddr = field("Địa chỉ / IP CDN (Address)", initial?.address ?: "")
        val etPort = field("Cổng (Port)", (initial?.port ?: 443).toString(), num = true)
        val etUuid = field("UUID / Mật khẩu", initial?.uuid ?: "")
        val etSni = field("SNI thật (Domain VPS)", initial?.sni ?: "")
        val etHost = field("Host header (WS/XHTTP)", initial?.host ?: "")
        val etPath = field("Path (VD: /ws hoặc /ws?ed=2048)", initial?.path ?: "/")
        val etNet = field("Truyền tải (ws / xhttp / tcp / grpc)", initial?.network ?: "ws")
        val etAlpn = field("ALPN (http/1.1 hoặc h2)", initial?.alpn ?: "http/1.1")
        val etFp = field("Fingerprint (android / chrome / ios)", initial?.fingerprint ?: "chrome")
        val etSpoof = field("SNI giả / Spoof SNI (để trống nếu không dùng)", initial?.spoof ?: "")
        val etSpoofMethod = field("Phương thức Spoof (decoy222 / low-ttl)", initial?.spoofMethod ?: if (initial?.spoof?.isNotBlank() == true) "decoy222" else "")
        val etSpoofTtl = field("Decoy TTL (0 = tự đo hop)", (initial?.spoofTtl ?: 0).toString(), num = true)

        val scroll = ScrollView(context).apply { addView(container) }
        MaterialAlertDialogBuilder(context)
            .setTitle(if (initial == null) "Tạo cấu hình mới" else "Chỉnh sửa cấu hình")
            .setView(scroll)
            .setPositiveButton("Lưu") { _, _ ->
                val addr = etAddr.text.toString().trim()
                val uuid = etUuid.text.toString().trim()
                if (addr.isEmpty() || uuid.isEmpty()) {
                    Toast.makeText(context, "Cần nhập Địa chỉ và UUID", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val chosenGroupId = if (spinner.selectedItemPosition == 0) {
                    ServerGroup.ID_UNGROUPED
                } else {
                    groups.getOrNull(spinner.selectedItemPosition - 1)?.id ?: ServerGroup.ID_UNGROUPED
                }
                val spoofVal = etSpoof.text.toString().trim()
                val base = initial ?: ServerProfile(groupId = chosenGroupId, name = "", address = addr, uuid = uuid)
                val updated = base.copy(
                    groupId = chosenGroupId,
                    name = etName.text.toString().trim().ifBlank { addr },
                    address = addr,
                    port = etPort.text.toString().toIntOrNull()?.coerceIn(1, 65535) ?: 443,
                    uuid = uuid,
                    sni = etSni.text.toString().trim(),
                    host = etHost.text.toString().trim(),
                    path = etPath.text.toString().trim().ifBlank { "/" },
                    network = etNet.text.toString().trim().ifBlank { "ws" },
                    alpn = etAlpn.text.toString().trim(),
                    fingerprint = etFp.text.toString().trim().ifBlank { "chrome" },
                    spoof = spoofVal,
                    spoofMethod = if (spoofVal.isNotEmpty()) etSpoofMethod.text.toString().trim().ifBlank { "decoy222" } else "",
                    spoofTtl = etSpoofTtl.text.toString().toIntOrNull()?.coerceIn(0, 255) ?: 0
                )
                onSave(updated)
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showSettingsDialog(
        context: Context,
        current: AppSettings,
        onSave: (AppSettings) -> Unit,
        onOpenExcludeApps: () -> Unit,
        onCheckUpdates: () -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 20, 44, 10)
        }

        fun cb(title: String, checked: Boolean): CheckBox = CheckBox(context).apply {
            text = title
            isChecked = checked
            setPadding(8, 12, 8, 12)
            container.addView(this)
        }

        val cbBypassLan = cb("Bỏ qua mạng nội bộ (Bypass LAN)", current.bypassLan)
        val cbBypassVn = cb("Đi thẳng IP/tên miền Việt Nam (Bypass VN)", current.bypassVietnam)
        val cbBlockV6 = cb("Chặn rò rỉ IPv6 (khuyên bật cho Viettel 0đ)", current.blockIpv6)
        val cbSniff = cb("Bật Sniffing (nhận diện tên miền HTTP/TLS)", current.sniffingEnabled)
        val cbShareLan = cb(
            "Chia sẻ Proxy LAN cho iPhone / PC (HTTP :${current.httpPort}, SOCKS5 :${current.socksPort})",
            current.shareLanProxy
        )
        val cbAutoDecoy = cb("Tự bật Decoy222 khi Address khác SNI", current.autoDecoyOnMismatch)
        val cbDebugLog = cb("Ghi log chi tiết (hiện hop Decoy222)", current.logLevel == "info")

        val lanIp = findLocalIpv4()
        val tvLanHint = TextView(context).apply {
            text = "IP LAN máy này: $lanIp  (nhập $lanIp:${current.httpPort} vào Proxy Wi-Fi trên iPhone để ké mạng)"
            textSize = 12f
            setPadding(8, 10, 8, 12)
        }
        container.addView(tvLanHint)

        val tvMtu = TextView(context).apply {
            text = "MTU giao diện TUN (mặc định 1350)"
            textSize = 12f
            setPadding(8, 8, 8, 4)
        }
        val etMtu = EditText(context).apply {
            setText(current.mtu.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }
        container.addView(tvMtu)
        container.addView(etMtu)

        val scroll = ScrollView(context).apply { addView(container) }
        MaterialAlertDialogBuilder(context)
            .setTitle("Cài đặt DangVPN")
            .setView(scroll)
            .setPositiveButton("Lưu") { _, _ ->
                val updated = current.copy(
                    mtu = etMtu.text.toString().toIntOrNull()?.coerceIn(1280, 9000) ?: 1350,
                    bypassLan = cbBypassLan.isChecked,
                    bypassVietnam = cbBypassVn.isChecked,
                    blockIpv6 = cbBlockV6.isChecked,
                    sniffingEnabled = cbSniff.isChecked,
                    shareLanProxy = cbShareLan.isChecked,
                    autoDecoyOnMismatch = cbAutoDecoy.isChecked,
                    logLevel = if (cbDebugLog.isChecked) "info" else "warning"
                )
                onSave(updated)
            }
            .setNeutralButton("App ngoại lệ (${current.excludedPackages.size})") { _, _ ->
                onOpenExcludeApps()
            }
            .setNegativeButton("Kiểm tra cập nhật") { _, _ ->
                onCheckUpdates()
            }
            .show()
    }

    fun showExcludeAppsDialog(
        context: Context,
        currentExcluded: Set<String>,
        onSave: (Set<String>) -> Unit
    ) {
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }

        val labels = apps.map { "${pm.getApplicationLabel(it)} (${it.packageName})" }.toTypedArray()
        val checked = BooleanArray(apps.size) { apps[it].packageName in currentExcluded }
        val result = currentExcluded.toMutableSet()

        MaterialAlertDialogBuilder(context)
            .setTitle("Ứng dụng bỏ qua VPN (Split Tunnel)")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].packageName
                if (isChecked) result += pkg else result -= pkg
            }
            .setPositiveButton("Áp dụng") { _, _ -> onSave(result) }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showLogsDialog(context: Context) {
        val logText = VpnState.logs.value.ifBlank { "Chưa có nhật ký. Hãy bật kết nối để xem log lõi Xray." }
        val tv = TextView(context).apply {
            text = logText
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(36, 24, 36, 24)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(context).apply { addView(tv) }
        MaterialAlertDialogBuilder(context)
            .setTitle("Nhật ký lõi Xray")
            .setView(scroll)
            .setPositiveButton("Sao chép") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DangVPN Log", logText))
                Toast.makeText(context, "Đã sao chép nhật ký", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Xóa log") { _, _ -> VpnState.clearLogs() }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun findLocalIpv4(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "192.168.43.1"
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val n = ni.name.lowercase()
                if (n.contains("tun") || n.contains("rmnet") || n.contains("ccmni")) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "192.168.43.1"
    }
}
