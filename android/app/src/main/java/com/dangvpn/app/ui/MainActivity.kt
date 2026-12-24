package com.dangvpn.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dangvpn.app.BuildConfig
import com.dangvpn.app.R
import com.dangvpn.app.core.PingTester
import com.dangvpn.app.core.UriParser
import com.dangvpn.app.data.ProfileStore
import com.dangvpn.app.databinding.ActivityMainBinding
import com.dangvpn.app.model.ServerGroup
import com.dangvpn.app.model.ServerProfile
import com.dangvpn.app.update.AppUpdateManager
import com.dangvpn.app.update.CheckResult
import com.dangvpn.app.update.UpdateRelease
import com.dangvpn.app.vpn.DangVpnService
import com.dangvpn.app.vpn.TunnelStatus
import com.dangvpn.app.vpn.VpnState
import com.dangvpn.app.vpn.VpnUiSnapshot
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: ProfileStore
    private lateinit var adapter: ServerAdapter

    private var visibleProfiles: MutableList<ServerProfile> = mutableListOf()
    private val pingCache = mutableMapOf<String, Int>()
    private var tabGroupIds: List<String> = emptyList()
    private var suppressTabCallback = false
    private var pendingFileGroupId: String = ServerGroup.ID_UNGROUPED
    private var pendingInstallApk: File? = null
    private var updateDialogShown = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            DangVpnService.start(this)
        } else {
            Toast.makeText(this, "Cần cấp quyền VPN để kết nối", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val fileImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val content = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                importIntoGroup(content, pendingFileGroupId, null)
            } catch (e: Exception) {
                Toast.makeText(this, "Không đọc được file: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = ProfileStore(this)
        requestNotificationPermissionIfNeeded()

        adapter = ServerAdapter(
            onSelect = { profile ->
                store.saveSelectedId(profile.id)
                refreshListOnly()
                if (VpnState.isRunning()) {
                    DangVpnService.reload(this)
                    Toast.makeText(this, "Đang chuyển sang ${profile.name}", Toast.LENGTH_SHORT).show()
                }
            },
            onShare = { profile ->
                val uri = UriParser.toShareUri(profile)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DangVPN Link", uri))
                Toast.makeText(this, "Đã sao chép link chia sẻ", Toast.LENGTH_SHORT).show()
            },
            onEdit = { profile ->
                Dialogs.showEditServerDialog(this, store.getGroups(), profile, currentConcreteGroupId()) { updated ->
                    store.updateProfile(updated)
                    rebuildTabsAndList()
                    if (VpnState.isRunning() && store.getSelectedId() == updated.id) {
                        DangVpnService.reload(this)
                    }
                }
            },
            onDelete = { profile ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("Xóa cấu hình?")
                    .setMessage(profile.name)
                    .setPositiveButton("Xóa") { _, _ ->
                        store.deleteProfile(profile.id)
                        rebuildTabsAndList()
                    }
                    .setNegativeButton("Hủy", null)
                    .show()
            }
        )

        binding.rvServers.layoutManager = LinearLayoutManager(this)
        binding.rvServers.adapter = adapter

        binding.tabGroups.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (suppressTabCallback) return
                val gid = tabGroupIds.getOrNull(tab.position) ?: return
                store.saveActiveGroupId(gid)
                refreshListOnly()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        binding.fabConnect.setOnClickListener { toggleVpn() }
        binding.bottomStatusBar.setOnClickListener { runLiveProxyCheck() }
        binding.btnPingAll.setOnClickListener { pingVisibleServers() }

        binding.btnNewGroup.setOnClickListener {
            Dialogs.showCreateGroupDialog(this) { name, subUrl ->
                val grp = store.createGroup(name, subUrl)
                store.saveActiveGroupId(grp.id)
                rebuildTabsAndList()
                if (subUrl.startsWith("http://") || subUrl.startsWith("https://")) {
                    refreshSingleSubscription(grp)
                } else {
                    Toast.makeText(this, "Đã tạo mục \"${grp.name}\"", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnAdd.setOnClickListener {
            Dialogs.showAddMenu(
                context = this,
                store = store,
                activeGroupId = currentConcreteGroupId(),
                onImportTextToGroup = { raw, gid, newName -> importIntoGroup(raw, gid, newName) },
                onPickFileToGroup = { gid ->
                    pendingFileGroupId = gid
                    fileImportLauncher.launch(arrayOf("text/*", "*/*"))
                },
                onAddSubscription = { name, url ->
                    val grp = store.createGroup(name, url)
                    store.saveActiveGroupId(grp.id)
                    rebuildTabsAndList()
                    refreshSingleSubscription(grp)
                },
                onCreateManual = { gid ->
                    Dialogs.showEditServerDialog(this, store.getGroups(), null, gid) { created ->
                        store.addProfiles(listOf(created), created.groupId)
                        store.saveSelectedId(created.id)
                        store.saveActiveGroupId(if (created.groupId.isBlank()) ServerGroup.ID_ALL else created.groupId)
                        rebuildTabsAndList()
                    }
                }
            )
        }

        binding.btnMenu.setOnClickListener { showDrawerMenu() }
        binding.btnOverflow.setOnClickListener { showOverflowMenu() }

        rebuildTabsAndList()
        observeVpnState()
        checkUpdates(silent = true)
    }

    override fun onResume() {
        super.onResume()
        updateNetworkBadge()
        // If user just returned from enabling "Install unknown apps", immediately trigger APK install
        val pending = pendingInstallApk
        if (pending != null && pending.isFile && AppUpdateManager.canInstallPackages(this)) {
            pendingInstallApk = null
            startActivity(AppUpdateManager.buildInstallApkIntent(this, pending))
        }
    }

    private fun checkUpdates(silent: Boolean) {
        lifecycleScope.launch {
            if (!silent) {
                Toast.makeText(this@MainActivity, "Đang kiểm tra bản cập nhật...", Toast.LENGTH_SHORT).show()
            }
            val proxyPort = if (VpnState.snapshot.value.status == TunnelStatus.CONNECTED) {
                store.getSettings().httpPort
            } else null

            when (val res = AppUpdateManager.checkForUpdate(this@MainActivity, proxyPort)) {
                is CheckResult.Available -> {
                    if (!silent || !updateDialogShown) {
                        updateDialogShown = true
                        showUpdateDialog(res.release)
                    }
                }
                is CheckResult.UpToDate -> {
                    if (!silent) {
                        Toast.makeText(
                            this@MainActivity,
                            "Bạn đang dùng phiên bản mới nhất (v${BuildConfig.VERSION_NAME})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is CheckResult.Offline -> {
                    if (!silent) {
                        Toast.makeText(this@MainActivity, "Không có kết nối mạng", Toast.LENGTH_SHORT).show()
                    }
                }
                is CheckResult.Error -> {
                    if (!silent) {
                        Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showUpdateDialog(release: UpdateRelease) {
        val msg = buildString {
            append("Phiên bản mới: v${release.versionName} (hiện tại v${BuildConfig.VERSION_NAME})\n")
            if (release.sizeBytes > 0) {
                append("Dung lượng: ${formatBytes(release.sizeBytes)}\n")
            }
            if (release.changelog.isNotBlank()) {
                append("\nThay đổi:\n${release.changelog}")
            }
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (release.isMandatory) "Bắt buộc cập nhật DangVPN" else "Có bản cập nhật DangVPN mới")
            .setMessage(msg)
            .setCancelable(!release.isMandatory)
            .setPositiveButton("Tải & Cài đặt ngay") { _, _ ->
                startInAppDownloadAndInstall(release)
            }
            .setNeutralButton("Mở trang GitHub") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.fallbackUrl)))
                } catch (_: Exception) {
                }
            }

        if (!release.isMandatory) {
            builder.setNegativeButton("Để sau", null)
        }
        builder.show()
    }

    private fun startInAppDownloadAndInstall(release: UpdateRelease) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 24)
        }
        val tvStatus = TextView(this).apply {
            text = "Đang tải DangVPN v${release.versionName}..."
            textSize = 14f
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            this.progress = 0
            setPadding(0, 20, 0, 8)
        }
        val tvDetail = TextView(this).apply {
            text = "0%"
            textSize = 12f
        }
        box.addView(tvStatus)
        box.addView(progress)
        box.addView(tvDetail)

        val dlg: AlertDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Đang cập nhật DangVPN")
            .setView(box)
            .setCancelable(false)
            .show()

        lifecycleScope.launch {
            val proxyPort = if (VpnState.snapshot.value.status == TunnelStatus.CONNECTED) {
                store.getSettings().httpPort
            } else null

            val result = AppUpdateManager.downloadAndVerifyApk(
                context = this@MainActivity,
                release = release,
                proxyHttpPort = proxyPort,
                onProgress = { dl, total, pct ->
                    launch(Dispatchers.Main) {
                        progress.progress = pct
                        tvDetail.text = if (total > 0) {
                            "$pct% (${formatBytes(dl)} / ${formatBytes(total)})"
                        } else {
                            formatBytes(dl)
                        }
                    }
                }
            )

            withContext(Dispatchers.Main) {
                dlg.dismiss()
                result.onSuccess { apkFile ->
                    if (!AppUpdateManager.canInstallPackages(this@MainActivity)) {
                        pendingInstallApk = apkFile
                        Toast.makeText(
                            this@MainActivity,
                            "Hãy bật quyền Cài đặt ứng dụng không rõ nguồn gốc cho DangVPN rồi quay lại",
                            Toast.LENGTH_LONG
                        ).show()
                        startActivity(AppUpdateManager.buildInstallPermissionIntent(this@MainActivity))
                    } else {
                        startActivity(AppUpdateManager.buildInstallApkIntent(this@MainActivity, apkFile))
                    }
                }.onFailure { err ->
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Cập nhật thất bại")
                        .setMessage(err.message ?: "Lỗi tải tệp cài đặt")
                        .setPositiveButton("Thử lại") { _, _ -> startInAppDownloadAndInstall(release) }
                        .setNegativeButton(if (release.isMandatory) "Mở GitHub" else "Đóng") { _, _ ->
                            if (release.isMandatory) {
                                try {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.fallbackUrl)))
                                } catch (_: Exception) {
                                }
                            }
                        }
                        .show()
                }
            }
        }
    }

    private fun showDrawerMenu() {
        val items = arrayOf(
            "Quản lý mục (Nhóm / Subscription)",
            "Cài đặt hệ thống & Proxy LAN",
            "Ứng dụng ngoại lệ (Split Tunnel)",
            "Nhật ký lõi Xray (Log)",
            "Kiểm tra cập nhật (v${BuildConfig.VERSION_NAME})"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("DangVPN v${BuildConfig.VERSION_NAME}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openManageGroups()
                    1 -> openSettings()
                    2 -> openExcludeApps()
                    3 -> Dialogs.showLogsDialog(this)
                    4 -> checkUpdates(silent = false)
                }
            }
            .show()
    }

    private fun showOverflowMenu() {
        val pop = PopupMenu(this, binding.btnOverflow)
        pop.menu.add(0, 1, 0, "Cập nhật tất cả Subscription")
        pop.menu.add(0, 2, 1, "Quản lý các mục (đổi tên / xóa)")
        pop.menu.add(0, 3, 2, "Thay đổi Address hàng loạt (mục này)")
        pop.menu.add(0, 4, 3, "Xóa cấu hình trùng lặp")
        pop.menu.add(0, 5, 4, "Kiểm tra cập nhật")
        pop.menu.add(0, 6, 5, "Xem nhật ký lõi Xray")
        pop.menu.add(0, 7, 6, "Cài đặt")
        pop.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> refreshAllSubscriptions()
                2 -> openManageGroups()
                3 -> {
                    val activeId = store.getActiveGroupId()
                    val label = if (activeId == ServerGroup.ID_ALL) "Tất cả" else
                        store.getGroups().firstOrNull { it.id == activeId }?.name ?: "hiện tại"
                    Dialogs.showBatchReplaceAddressDialog(this, label) { newAddr ->
                        val n = store.batchReplaceAddress(activeId, newAddr)
                        rebuildTabsAndList()
                        Toast.makeText(this, "Đã đổi Address cho $n cấu hình -> $newAddr", Toast.LENGTH_SHORT).show()
                    }
                }
                4 -> {
                    val removed = store.removeDuplicates(store.getActiveGroupId())
                    rebuildTabsAndList()
                    Toast.makeText(this, "Đã dọn $removed mục trùng lặp", Toast.LENGTH_SHORT).show()
                }
                5 -> checkUpdates(silent = false)
                6 -> Dialogs.showLogsDialog(this)
                7 -> openSettings()
            }
            true
        }
        pop.show()
    }

    private fun openManageGroups() {
        Dialogs.showManageGroupsDialog(
            context = this,
            store = store,
            onCreate = { name, subUrl ->
                val g = store.createGroup(name, subUrl)
                store.saveActiveGroupId(g.id)
                rebuildTabsAndList()
                if (subUrl.startsWith("http")) refreshSingleSubscription(g)
            },
            onRename = { g, newName ->
                store.renameGroup(g.id, newName)
                rebuildTabsAndList()
            },
            onRefreshSub = { g -> refreshSingleSubscription(g) },
            onDelete = { g ->
                store.deleteGroup(g.id)
                rebuildTabsAndList()
                Toast.makeText(this, "Đã xóa mục ${g.name}", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun openSettings() {
        Dialogs.showSettingsDialog(
            context = this,
            current = store.getSettings(),
            onSave = { updated ->
                store.saveSettings(updated)
                updateNetworkBadge()
                Toast.makeText(this, "Đã lưu cài đặt", Toast.LENGTH_SHORT).show()
                if (VpnState.isRunning()) DangVpnService.reload(this)
            },
            onOpenExcludeApps = { openExcludeApps() },
            onCheckUpdates = { checkUpdates(silent = false) }
        )
    }

    private fun openExcludeApps() {
        val cur = store.getSettings()
        Dialogs.showExcludeAppsDialog(this, cur.excludedPackages) { pkgs ->
            store.saveSettings(cur.copy(excludedPackages = pkgs))
            Toast.makeText(this, "Đã chọn ${pkgs.size} app bỏ qua VPN", Toast.LENGTH_SHORT).show()
            if (VpnState.isRunning()) DangVpnService.reload(this)
        }
    }

    private fun currentConcreteGroupId(): String {
        val active = store.getActiveGroupId()
        return if (active == ServerGroup.ID_ALL) ServerGroup.ID_UNGROUPED else active
    }

    private fun importIntoGroup(raw: String, targetGroupId: String, newGroupName: String?) {
        val gid = if (!newGroupName.isNullOrBlank()) {
            store.createGroup(newGroupName).id
        } else {
            if (targetGroupId == ServerGroup.ID_ALL) ServerGroup.ID_UNGROUPED else targetGroupId
        }
        val parsed = UriParser.parseBulk(raw, gid)
        if (parsed.isEmpty()) {
            Toast.makeText(this, "Không tìm thấy link vless://, vmess:// hoặc trojan:// hợp lệ", Toast.LENGTH_LONG).show()
            return
        }
        val added = store.addProfiles(parsed, gid)
        store.saveActiveGroupId(if (gid.isBlank()) ServerGroup.ID_ALL else gid)
        val grpName = if (gid.isBlank()) "Tất cả" else store.getGroups().firstOrNull { it.id == gid }?.name ?: "Tất cả"
        rebuildTabsAndList()
        Toast.makeText(this, "Đã nhập $added cấu hình vào \"$grpName\"", Toast.LENGTH_SHORT).show()
    }

    private fun refreshSingleSubscription(group: ServerGroup) {
        if (group.subUrl.isBlank()) return
        Toast.makeText(this, "Đang tải gói ${group.name}...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val proxyPort = if (VpnState.snapshot.value.status == TunnelStatus.CONNECTED) {
                    store.getSettings().httpPort
                } else null
                val body = PingTester.fetchSubscription(group.subUrl, proxyPort)
                val nodes = UriParser.parseBulk(body, group.id)
                store.replaceGroupProfiles(group.id, nodes)
                store.updateGroupTimestamp(group.id, System.currentTimeMillis())
                rebuildTabsAndList()
                Toast.makeText(this@MainActivity, "Đã cập nhật ${nodes.size} máy chủ vào mục \"${group.name}\"", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Lỗi tải Sub ${group.name}: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshAllSubscriptions() {
        val subGroups = store.getGroups().filter { it.subUrl.isNotBlank() }
        if (subGroups.isEmpty()) {
            Toast.makeText(this, "Chưa có mục Subscription nào. Bấm + để thêm.", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val proxyPort = if (VpnState.snapshot.value.status == TunnelStatus.CONNECTED) {
                store.getSettings().httpPort
            } else null
            var total = 0
            for (g in subGroups) {
                try {
                    val body = PingTester.fetchSubscription(g.subUrl, proxyPort)
                    val nodes = UriParser.parseBulk(body, g.id)
                    store.replaceGroupProfiles(g.id, nodes)
                    store.updateGroupTimestamp(g.id, System.currentTimeMillis())
                    total += nodes.size
                } catch (_: Exception) {
                }
            }
            rebuildTabsAndList()
            Toast.makeText(this@MainActivity, "Đã đồng bộ $total cấu hình từ ${subGroups.size} gói Sub", Toast.LENGTH_SHORT).show()
        }
    }

    private fun rebuildTabsAndList() {
        val groups = store.getGroups()
        val allProfiles = store.getProfiles()
        val ids = mutableListOf<String>()

        suppressTabCallback = true
        binding.tabGroups.removeAllTabs()

        ids += ServerGroup.ID_ALL
        binding.tabGroups.addTab(binding.tabGroups.newTab().setText("Tất cả (${allProfiles.size})"))

        for (g in groups) {
            val count = allProfiles.count { it.groupId == g.id }
            ids += g.id
            binding.tabGroups.addTab(binding.tabGroups.newTab().setText("${g.name} ($count)"))
        }

        tabGroupIds = ids
        val activeId = store.getActiveGroupId()
        val selIdx = ids.indexOf(activeId).takeIf { it >= 0 } ?: 0
        binding.tabGroups.getTabAt(selIdx)?.select()
        suppressTabCallback = false

        refreshListOnly()
    }

    private fun refreshListOnly() {
        val activeGroupId = store.getActiveGroupId()
        visibleProfiles = store.getProfilesInGroup(activeGroupId).onEach { p ->
            pingCache[p.id]?.let { p.lastPingMs = it }
        }
        adapter.submit(visibleProfiles, store.getSelectedId())
        binding.tvEmptyState.visibility = if (visibleProfiles.isEmpty()) View.VISIBLE else View.GONE
        renderSnapshot(VpnState.snapshot.value)
    }

    private fun toggleVpn() {
        if (VpnState.isRunning()) {
            DangVpnService.stop(this)
            return
        }
        if (store.getSelectedProfile() == null) {
            Toast.makeText(this, "Chưa có cấu hình nào, hãy bấm + để thêm", Toast.LENGTH_SHORT).show()
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            vpnPermissionLauncher.launch(prep)
        } else {
            DangVpnService.start(this)
        }
    }

    private fun observeVpnState() {
        lifecycleScope.launch {
            VpnState.snapshot.collect { snap ->
                renderSnapshot(snap)
            }
        }
    }

    private fun renderSnapshot(s: VpnUiSnapshot) {
        when (s.status) {
            TunnelStatus.STOPPED -> {
                binding.fabConnect.setImageResource(R.drawable.ic_play)
                binding.fabConnect.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#5B616E"))
                binding.tvBottomStatus.text = "Chưa kết nối"
                binding.tvBottomStatus.setTextColor(Color.parseColor("#CBD5E1"))
                val sel = store.getSelectedProfile()?.name ?: "Chưa có máy chủ nào"
                binding.tvBottomSub.text = "Đang chọn: $sel"
            }
            TunnelStatus.CONNECTING -> {
                binding.fabConnect.setImageResource(R.drawable.ic_stop)
                binding.fabConnect.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                binding.tvBottomStatus.text = "Đang kết nối..."
                binding.tvBottomStatus.setTextColor(Color.parseColor("#FBBF24"))
                binding.tvBottomSub.text = s.activeProfileName
            }
            TunnelStatus.CONNECTED -> {
                binding.fabConnect.setImageResource(R.drawable.ic_stop)
                binding.fabConnect.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                val pingPart = when {
                    s.lastPingMs > 0 && s.exitIp.isNotBlank() -> "${s.lastPingMs}ms · ${s.exitIp}"
                    s.lastPingMs > 0 -> "${s.lastPingMs}ms"
                    else -> "chạm để kiểm tra kết nối mạng!"
                }
                binding.tvBottomStatus.text = "Đã kết nối · $pingPart"
                binding.tvBottomStatus.setTextColor(Color.parseColor("#34D399"))
                binding.tvBottomSub.text = "↓ ${formatRate(s.rxSpeedBps)}  ↑ ${formatRate(s.txSpeedBps)}  ·  ${formatBytes(s.sessionRxBytes + s.sessionTxBytes)}"
            }
            TunnelStatus.ERROR -> {
                binding.fabConnect.setImageResource(R.drawable.ic_play)
                binding.fabConnect.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
                binding.tvBottomStatus.text = "Lỗi: ${s.errorMessage.take(44)}"
                binding.tvBottomStatus.setTextColor(Color.parseColor("#F87171"))
                binding.tvBottomSub.text = "Mở ⋮ -> Xem nhật ký lõi Xray để kiểm tra"
            }
        }
    }

    private fun runLiveProxyCheck() {
        val snap = VpnState.snapshot.value
        if (snap.status != TunnelStatus.CONNECTED) {
            Toast.makeText(this, "Bấm ▶ để kết nối trước khi kiểm tra độ trễ thực", Toast.LENGTH_SHORT).show()
            return
        }
        binding.tvBottomStatus.text = "Đang kiểm tra độ trễ thực & IP..."
        lifecycleScope.launch {
            val res = PingTester.probeLiveProxy(store.getSettings().httpPort)
            if (res.ok) {
                VpnState.update { it.copy(lastPingMs = res.latencyMs, exitIp = res.exitIp) }
                VpnState.snapshot.value.activeProfileId?.let { id ->
                    pingCache[id] = res.latencyMs
                    visibleProfiles.firstOrNull { it.id == id }?.lastPingMs = res.latencyMs
                    adapter.notifyDataSetChanged()
                }
            } else {
                Toast.makeText(this@MainActivity, "Kiểm tra thất bại: ${res.error}", Toast.LENGTH_SHORT).show()
                renderSnapshot(VpnState.snapshot.value)
            }
        }
    }

    private fun pingVisibleServers() {
        if (visibleProfiles.isEmpty()) {
            Toast.makeText(this, "Mục này chưa có máy chủ nào", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Đang đo ping ${visibleProfiles.size} máy chủ...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            if (VpnState.snapshot.value.status == TunnelStatus.CONNECTED) {
                val live = PingTester.probeLiveProxy(store.getSettings().httpPort)
                if (live.ok) {
                    VpnState.update { it.copy(lastPingMs = live.latencyMs, exitIp = live.exitIp) }
                }
            }
            coroutineScope {
                visibleProfiles.map { p ->
                    async {
                        val ms = PingTester.tcpPing(p.address, p.port)
                        val v = if (ms > 0) ms else -2
                        pingCache[p.id] = v
                        p.lastPingMs = v
                    }
                }.awaitAll()
            }
            adapter.notifyDataSetChanged()
        }
    }

    private fun updateNetworkBadge() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val netLabel = when {
            caps == null -> "Chưa có mạng"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "4G/5G Di động"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            else -> "Trực tiếp"
        }
        val lanTag = if (store.getSettings().shareLanProxy) " · LAN Proxy ON" else ""
        binding.tvNetworkBadge.text = "Xray Decoy222 · $netLabel$lanTag"
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun formatRate(bps: Long): String = when {
        bps >= 1024 * 1024 -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
        bps >= 1024 -> String.format("%.1f KB/s", bps / 1024.0)
        else -> "$bps B/s"
    }

    private fun formatBytes(b: Long): String = when {
        b >= 1024L * 1024L * 1024L -> String.format("%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
        b >= 1024L * 1024L -> String.format("%.1f MB", b / (1024.0 * 1024.0))
        b >= 1024L -> String.format("%.0f KB", b / 1024.0)
        else -> "$b B"
    }
}
