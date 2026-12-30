package com.dangvpn.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LocalServerSocket
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import java.security.MessageDigest
import androidx.core.app.NotificationCompat
import com.dangvpn.app.R
import com.dangvpn.app.core.XrayConfigBuilder
import com.dangvpn.app.data.ProfileStore
import com.dangvpn.app.model.AppSettings
import com.dangvpn.app.model.ServerProfile
import com.dangvpn.app.ui.MainActivity
import java.io.BufferedReader
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DangVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.dangvpn.app.VPN_START"
        const val ACTION_STOP = "com.dangvpn.app.VPN_STOP"
        const val ACTION_RELOAD = "com.dangvpn.app.VPN_RELOAD"
        private const val CHANNEL_ID = "dangvpn_channel"
        private const val NOTIF_ID = 1001

        private val LAN_BYPASS_CIDRS = listOf(
            "10.0.0.0/8",
            "100.64.0.0/10",
            "169.254.0.0/16",
            "172.16.0.0/12",
            "192.168.0.0/16",
            "224.0.0.0/4",
            "240.0.0.0/4",
            "255.255.255.255/32"
        )

        fun start(context: Context) {
            val intent = Intent(context, DangVpnService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DangVpnService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun reload(context: Context) {
            val intent = Intent(context, DangVpnService::class.java).apply { action = ACTION_RELOAD }
            context.startService(intent)
        }
    }

    private val lock = Any()
    private var tun: ParcelFileDescriptor? = null
    private var xrayProc: java.lang.Process? = null
    @Volatile private var closing = false

    private var statsExec: ScheduledExecutorService? = null
    private var baseRxBytes = 0L
    private var baseTxBytes = 0L
    private var prevRxBytes = 0L
    private var prevTxBytes = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        when (intent?.action) {
            ACTION_STOP -> {
                Thread { shutdown() }.start()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                startForegroundCompat("Đang chuyển máy chủ...")
                Thread { reloadCore() }.start()
                return START_STICKY
            }
            ACTION_START, SERVICE_INTERFACE, null -> {
                startForegroundCompat("Đang khởi động lõi Xray...")
                Thread { bringUp() }.start()
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        VpnState.appendLog("VPN bị thu hồi bởi hệ thống hoặc ứng dụng khác")
        Thread { shutdown() }.start()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun bringUp() {
        synchronized(lock) {
            try {
                closing = false
                val store = ProfileStore(this)
                val profile = store.getSelectedProfile()
                    ?: throw IOException("Chưa có máy chủ nào được chọn")
                val settings = store.getSettings()

                VpnState.clearLogs()
                VpnState.appendLog("Khởi động DangVPN -> ${profile.name}")
                VpnState.update {
                    it.copy(
                        status = TunnelStatus.CONNECTING,
                        activeProfileId = profile.id,
                        activeProfileName = profile.name,
                        errorMessage = "",
                        lastPingMs = -1,
                        exitIp = ""
                    )
                }

                // 1. Copy geo assets once
                val assetDir = prepareGeoAssets()

                // 2. Capture physical network DNS + resolve outbound domain BEFORE VPN routes take over
                val (carrierDns, resolvedIps) = resolveOnPhysicalNetwork(profile.address)
                VpnState.appendLog("DNS mạng vật lý: ${carrierDns.ifEmpty { listOf("mặc định") }}")
                if (resolvedIps.isNotEmpty()) {
                    VpnState.appendLog("Phân giải ${profile.address} -> ${resolvedIps.joinToString(", ")}")
                }

                // 3. Write runtime Xray JSON
                val configFile = File(filesDir, "xray_runtime.json")
                val configJson = XrayConfigBuilder.build(profile, settings, resolvedIps, carrierDns, buildDeviceTag())
                configFile.writeText(configJson, Charsets.UTF_8)

                // 4. Establish Android TUN interface
                killXrayLocked()
                openTunLocked(settings)

                // 5. Launch libxray.so via libxhuskydg_helper.so vpnrun (SCM_RIGHTS TUN fd handoff)
                startXrayLocked(configFile, assetDir)

                // 6. Start telemetry
                startStatsTimer(profile)
                val now = System.currentTimeMillis()
                VpnState.update {
                    it.copy(
                        status = TunnelStatus.CONNECTED,
                        connectedAtMs = now,
                        activeProfileId = profile.id,
                        activeProfileName = profile.name,
                        errorMessage = ""
                    )
                }
                updateNotification("Đã kết nối · ${profile.name}", "Chạm để mở DangVPN")
                VpnState.appendLog("Lõi Xray (Decoy222) đang chạy ổn định.")
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                VpnState.appendLog("LỖI: $msg")
                VpnState.update {
                    it.copy(
                        status = TunnelStatus.ERROR,
                        errorMessage = msg,
                        rxSpeedBps = 0,
                        txSpeedBps = 0
                    )
                }
                teardownLocked()
                stopSelf()
            }
        }
    }

    private fun reloadCore() {
        synchronized(lock) {
            if (tun == null) {
                bringUp()
                return
            }
            try {
                val store = ProfileStore(this)
                val profile = store.getSelectedProfile()
                    ?: throw IOException("Chưa có máy chủ nào được chọn")
                val settings = store.getSettings()

                VpnState.appendLog("Chuyển nhanh sang -> ${profile.name}")
                VpnState.update {
                    it.copy(
                        status = TunnelStatus.CONNECTING,
                        activeProfileId = profile.id,
                        activeProfileName = profile.name,
                        errorMessage = "",
                        lastPingMs = -1,
                        exitIp = ""
                    )
                }

                val assetDir = prepareGeoAssets()
                val (carrierDns, resolvedIps) = resolveOnPhysicalNetwork(profile.address)
                val configFile = File(filesDir, "xray_runtime.json")
                configFile.writeText(
                    XrayConfigBuilder.build(profile, settings, resolvedIps, carrierDns, buildDeviceTag()),
                    Charsets.UTF_8
                )

                // Cleanly stop old xray, re-establish fresh TUN interface atomically, and launch new core
                killXrayLocked()
                openTunLocked(settings)
                startXrayLocked(configFile, assetDir)

                VpnState.update {
                    it.copy(
                        status = TunnelStatus.CONNECTED,
                        activeProfileId = profile.id,
                        activeProfileName = profile.name,
                        errorMessage = ""
                    )
                }
                updateNotification("Đã kết nối · ${profile.name}", "Chạm để mở DangVPN")
            } catch (e: Exception) {
                val msg = e.message ?: "Lỗi chuyển máy chủ"
                VpnState.appendLog("LỖI chuyển máy chủ: $msg")
                VpnState.update { it.copy(status = TunnelStatus.ERROR, errorMessage = msg) }
                teardownLocked()
                stopSelf()
            }
        }
    }

    private fun shutdown() {
        synchronized(lock) {
            teardownLocked()
        }
        VpnState.update {
            it.copy(
                status = if (it.status == TunnelStatus.ERROR) TunnelStatus.ERROR else TunnelStatus.STOPPED,
                connectedAtMs = 0L,
                rxSpeedBps = 0L,
                txSpeedBps = 0L,
                lastPingMs = -1,
                exitIp = ""
            )
        }
        stopSelf()
    }

    private fun openTunLocked(settings: AppSettings) {
        val builder = Builder()
            .setSession("DangVPN")
            .setMtu(settings.mtu)
            .addAddress("198.18.0.1", 16)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        if (settings.bypassLan && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            for (cidr in LAN_BYPASS_CIDRS) {
                try {
                    val parts = cidr.split("/")
                    val addr = InetAddress.getByName(parts[0])
                    builder.excludeRoute(IpPrefix(addr, parts[1].toInt()))
                } catch (_: Exception) {
                }
            }
        }

        // Critical: exclude our own app so libxray.so sockets always go directly out cellular/Wi-Fi
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
        }

        // User-selected split-tunneling exclusions
        for (pkg in settings.excludedPackages) {
            if (pkg == packageName) continue
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }

        val pfd = builder.establish() ?: throw IOException("Chưa được cấp quyền VPN")
        val old = tun
        tun = pfd
        try {
            old?.close()
        } catch (_: IOException) {
        }
    }

    private fun startXrayLocked(configFile: File, assetDir: File) {
        val nativeDir = File(applicationInfo.nativeLibraryDir)
        val helperBin = File(nativeDir, "libxhuskydg_helper.so")
        val xrayBin = File(nativeDir, "libxray.so")
        if (!helperBin.isFile) throw IOException("Thiếu binary trợ lý TUN: ${helperBin.absolutePath}")
        if (!xrayBin.isFile) throw IOException("Thiếu lõi Xray: ${xrayBin.absolutePath}")

        val currentTun = tun ?: throw IOException("Giao diện TUN chưa sẵn sàng")
        val sockName = "dangvpn-tun-${android.os.Process.myPid()}-${System.nanoTime()}"
        val server = LocalServerSocket(sockName)

        val pb = ProcessBuilder(
            helperBin.absolutePath,
            "vpnrun",
            sockName,
            xrayBin.absolutePath,
            "run",
            "-c",
            configFile.absolutePath
        ).apply {
            environment()["XRAY_LOCATION_ASSET"] = assetDir.absolutePath
            directory(filesDir)
            redirectErrorStream(true)
        }

        val proc = try {
            pb.start().also { it.outputStream.close() }
        } catch (e: IOException) {
            try { server.close() } catch (_: IOException) {}
            throw IOException("Không thể khởi chạy lõi Xray: ${e.message}")
        }

        // Start log reader immediately so early startup errors are always captured
        startLogPump(proc)

        // Hand TUN file descriptor to vpnrun via abstract Unix socket SCM_RIGHTS
        val latch = CountDownLatch(1)
        val sentOk = AtomicBoolean(false)
        val fd: FileDescriptor = currentTun.fileDescriptor
        Thread({
            try {
                server.accept().use { client ->
                    client.setFileDescriptorsForSend(arrayOf(fd))
                    client.outputStream.write(0)
                    client.outputStream.flush()
                    sentOk.set(true)
                }
            } catch (e: IOException) {
                VpnState.appendLog("Lỗi truyền TUN fd: ${e.message}")
            } finally {
                latch.countDown()
            }
        }, "dangvpn-fd-handoff").start()

        val finished = try {
            latch.await(10, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        try { server.close() } catch (_: IOException) {}

        if (!finished || !sentOk.get()) {
            proc.destroyForcibly()
            throw IOException("Không thể bàn giao giao diện TUN cho Xray")
        }

        xrayProc = proc
        Thread({
            try {
                val code = proc.waitFor()
                if (xrayProc === proc && !closing) {
                    VpnState.appendLog("Lõi Xray dừng đột ngột (mã $code)")
                    VpnState.update {
                        it.copy(
                            status = TunnelStatus.ERROR,
                            errorMessage = "Lõi Xray dừng đột ngột (mã $code)"
                        )
                    }
                    shutdown()
                }
            } catch (_: InterruptedException) {
            }
        }, "dangvpn-xray-watch").start()

        try {
            Thread.sleep(700)
        } catch (_: InterruptedException) {
        }
        if (!proc.isAlive) {
            val exitCode = proc.exitValue()
            xrayProc = null
            throw IOException("Lõi Xray thoát ngay sau khi khởi động (mã $exitCode). Xem nhật ký.")
        }
    }

    private fun startLogPump(proc: java.lang.Process) {
        Thread({
            try {
                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        VpnState.appendLog(line!!)
                    }
                }
            } catch (_: IOException) {
            }
        }, "dangvpn-xray-log").start()
    }

    private fun killXrayLocked() {
        val p = xrayProc
        xrayProc = null
        if (p == null) return
        closing = true
        p.destroy()
        try {
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                p.waitFor(1, TimeUnit.SECONDS)
            }
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
        closing = false
    }

    private fun teardownLocked() {
        closing = true
        stopStatsTimer()
        killXrayLocked()
        closing = true
        try {
            tun?.close()
        } catch (_: IOException) {
        }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun prepareGeoAssets(): File {
        val dir = File(filesDir, "assets")
        if (!dir.isDirectory) dir.mkdirs()
        for (name in listOf("geoip.dat", "geosite.dat")) {
            val dst = File(dir, name)
            if (dst.isFile && dst.length() > 100_000L) continue
            try {
                assets.open(name).use { input ->
                    FileOutputStream(dst).use { out ->
                        input.copyTo(out, 65536)
                    }
                }
            } catch (e: IOException) {
                VpnState.appendLog("Bỏ qua tài nguyên $name: ${e.message}")
            }
        }
        return dir
    }

    private fun resolveOnPhysicalNetwork(host: String): Pair<List<String>, List<String>> {
        val dnsList = mutableListOf<String>()
        val ips = mutableListOf<String>()
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val physicalNet = findPhysicalNetwork(cm)
            if (physicalNet != null) {
                val lp = cm.getLinkProperties(physicalNet)
                lp?.dnsServers?.forEach { addr ->
                    addr.hostAddress?.let { ip ->
                        if (ip.isNotBlank() && !dnsList.contains(ip)) dnsList += ip
                    }
                }
                if (host.isNotBlank() && !Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(host)) {
                    try {
                        physicalNet.getAllByName(host)
                            .filterIsInstance<Inet4Address>()
                            .mapNotNull { it.hostAddress }
                            .forEach { if (!ips.contains(it)) ips += it }
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        return dnsList to ips
    }

    private fun findPhysicalNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return active
            }
        }
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                return n
            }
        }
        return active
    }

    private fun startStatsTimer(profile: ServerProfile) {
        stopStatsTimer()
        val uid = android.os.Process.myUid()
        baseRxBytes = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
        baseTxBytes = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
        prevRxBytes = baseRxBytes
        prevTxBytes = baseTxBytes

        val exec = Executors.newSingleThreadScheduledExecutor()
        statsExec = exec
        exec.scheduleAtFixedRate({
            try {
                val curRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(prevRxBytes)
                val curTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(prevTxBytes)
                val rxSpeed = (curRx - prevRxBytes).coerceAtLeast(0L)
                val txSpeed = (curTx - prevTxBytes).coerceAtLeast(0L)
                prevRxBytes = curRx
                prevTxBytes = curTx

                val sessRx = (curRx - baseRxBytes).coerceAtLeast(0L)
                val sessTx = (curTx - baseTxBytes).coerceAtLeast(0L)

                VpnState.update {
                    it.copy(
                        rxSpeedBps = rxSpeed,
                        txSpeedBps = txSpeed,
                        sessionRxBytes = sessRx,
                        sessionTxBytes = sessTx
                    )
                }

                val name = VpnState.snapshot.value.activeProfileName.ifBlank { profile.name }
                updateNotification(
                    "DangVPN · $name",
                    "↓ ${formatRate(rxSpeed)}   ↑ ${formatRate(txSpeed)}"
                )
            } catch (_: Exception) {
            }
        }, 1, 1, TimeUnit.SECONDS)
    }

    private fun stopStatsTimer() {
        statsExec?.shutdownNow()
        statsExec = null
    }

    private fun buildDeviceTag(): String {
        val brand = (Build.MANUFACTURER ?: "").trim()
        val model = (Build.MODEL ?: "Android").trim()
        val base = if (brand.isNotEmpty() && !model.startsWith(brand, ignoreCase = true)) {
            "$brand $model"
        } else {
            model
        }
        val cleanBase = base.replace(Regex("[^A-Za-z0-9._ -]"), "").trim().take(36).ifEmpty { "Android" }
        val suffix = try {
            val aid = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
            if (aid.isNotEmpty()) {
                val digest = MessageDigest.getInstance("SHA-256").digest(aid.toByteArray(Charsets.UTF_8))
                " #" + digest.take(2).joinToString("") { "%02x".format(it) }
            } else ""
        } catch (_: Exception) {
            ""
        }
        return cleanBase + suffix
    }

    private fun formatRate(bps: Long): String = when {
        bps >= 1024 * 1024 -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
        bps >= 1024 -> String.format("%.1f KB/s", bps / 1024.0)
        else -> "$bps B/s"
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Kết nối DangVPN",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DangVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Ngắt kết nối", stopIntent)
            .build()
    }

    private fun startForegroundCompat(title: String) {
        val notif = buildNotification(title, "Đang thiết lập đường hầm...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification(title, text))
    }
}
