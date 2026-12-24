package com.dangvpn.app.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class TunnelStatus {
    STOPPED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class VpnUiSnapshot(
    val status: TunnelStatus = TunnelStatus.STOPPED,
    val activeProfileId: String? = null,
    val activeProfileName: String = "",
    val errorMessage: String = "",
    val connectedAtMs: Long = 0L,
    val rxSpeedBps: Long = 0L,
    val txSpeedBps: Long = 0L,
    val sessionRxBytes: Long = 0L,
    val sessionTxBytes: Long = 0L,
    val lastPingMs: Int = -1,
    val exitIp: String = ""
)

object VpnState {
    private val _snapshot = MutableStateFlow(VpnUiSnapshot())
    val snapshot: StateFlow<VpnUiSnapshot> = _snapshot.asStateFlow()

    private val logLock = Any()
    private val logLines = ArrayDeque<String>(400)
    private val _logs = MutableStateFlow("")
    val logs: StateFlow<String> = _logs.asStateFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun update(transform: (VpnUiSnapshot) -> VpnUiSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    fun isRunning(): Boolean {
        val s = _snapshot.value.status
        return s == TunnelStatus.CONNECTED || s == TunnelStatus.CONNECTING
    }

    fun appendLog(line: String) {
        val clean = line.trimEnd()
        if (clean.isEmpty()) return
        val stamped = "[${timeFmt.format(Date())}] $clean"
        synchronized(logLock) {
            if (logLines.size >= 350) logLines.removeFirst()
            logLines.addLast(stamped)
            _logs.value = logLines.joinToString("\n")
        }
    }

    fun clearLogs() {
        synchronized(logLock) {
            logLines.clear()
            _logs.value = ""
        }
    }
}
