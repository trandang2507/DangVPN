package com.dangvpn.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ServerGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val subUrl: String = "",          // non-empty if backed by a subscription URL
    val lastUpdated: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("subUrl", subUrl)
        put("lastUpdated", lastUpdated)
    }

    companion object {
        const val ID_ALL = "__all__"
        const val ID_VIETTEL = "grp_viettel"
        const val ID_VINA = "grp_vina"

        fun fromJson(o: JSONObject): ServerGroup = ServerGroup(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "Mặc định"),
            subUrl = o.optString("subUrl", ""),
            lastUpdated = o.optLong("lastUpdated", 0L)
        )
    }
}

data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val groupId: String = ServerGroup.ID_VIETTEL,
    val name: String,
    val badge: String = "CUSTOM",
    val protocol: String = "vless",        // vless, vmess, trojan
    val address: String,
    val port: Int = 443,
    val uuid: String,
    val encryption: String = "none",
    val flow: String = "",
    val network: String = "ws",            // ws, xhttp, tcp, grpc, httpupgrade
    val security: String = "tls",          // tls, reality, none
    val sni: String = "",
    val host: String = "",
    val path: String = "/",
    val alpn: String = "http/1.1",
    val fingerprint: String = "chrome",
    val allowInsecure: Boolean = false,
    val pbk: String = "",
    val sid: String = "",
    val spoof: String = "",
    val spoofMethod: String = "",
    val spoofTtl: Int = 0,
    val rawUri: String = "",
    var lastPingMs: Int = -1
) {
    fun isDecoy(): Boolean = spoof.isNotBlank()

    fun protocolTag(): String {
        val parts = mutableListOf(protocol.uppercase(), network)
        if (security.isNotBlank() && security != "none") parts += security
        return parts.joinToString(" / ")
    }

    fun hostPortLabel(): String = "$address : $port"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("groupId", groupId)
        put("name", name)
        put("badge", badge)
        put("protocol", protocol)
        put("address", address)
        put("port", port)
        put("uuid", uuid)
        put("encryption", encryption)
        put("flow", flow)
        put("network", network)
        put("security", security)
        put("sni", sni)
        put("host", host)
        put("path", path)
        put("alpn", alpn)
        put("fingerprint", fingerprint)
        put("allowInsecure", allowInsecure)
        put("pbk", pbk)
        put("sid", sid)
        put("spoof", spoof)
        put("spoofMethod", spoofMethod)
        put("spoofTtl", spoofTtl)
        put("rawUri", rawUri)
    }

    companion object {
        fun fromJson(o: JSONObject): ServerProfile {
            val addr = o.optString("address", "")
            val spoof = o.optString("spoof", "")
            return ServerProfile(
                id = o.optString("id", UUID.randomUUID().toString()),
                groupId = o.optString("groupId", "").ifBlank { ServerGroup.ID_VIETTEL },
                name = o.optString("name", "Server"),
                badge = o.optString("badge", "CUSTOM"),
                protocol = o.optString("protocol", "vless"),
                address = addr,
                port = o.optInt("port", 443),
                uuid = o.optString("uuid", ""),
                encryption = o.optString("encryption", "none"),
                flow = o.optString("flow", ""),
                network = o.optString("network", "ws"),
                security = o.optString("security", "tls"),
                sni = o.optString("sni", ""),
                host = o.optString("host", ""),
                path = o.optString("path", "/"),
                alpn = o.optString("alpn", "http/1.1"),
                fingerprint = o.optString("fingerprint", "chrome"),
                allowInsecure = o.optBoolean("allowInsecure", false),
                pbk = o.optString("pbk", ""),
                sid = o.optString("sid", ""),
                spoof = spoof,
                spoofMethod = o.optString("spoofMethod", ""),
                spoofTtl = o.optInt("spoofTtl", 0),
                rawUri = o.optString("rawUri", "")
            )
        }
    }
}

data class AppSettings(
    val mtu: Int = 1350,
    val bypassLan: Boolean = true,
    val bypassVietnam: Boolean = false,
    val blockIpv6: Boolean = true,
    val shareLanProxy: Boolean = false,
    val socksPort: Int = 10808,
    val httpPort: Int = 10809,
    val autoDecoyOnMismatch: Boolean = false,
    val sniffingEnabled: Boolean = true,
    val logLevel: String = "warning",
    val excludedPackages: Set<String> = emptySet()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mtu", mtu)
        put("bypassLan", bypassLan)
        put("bypassVietnam", bypassVietnam)
        put("blockIpv6", blockIpv6)
        put("shareLanProxy", shareLanProxy)
        put("socksPort", socksPort)
        put("httpPort", httpPort)
        put("autoDecoyOnMismatch", autoDecoyOnMismatch)
        put("sniffingEnabled", sniffingEnabled)
        put("logLevel", logLevel)
        put("excludedPackages", JSONArray(excludedPackages.toList()))
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings {
            val pkgs = mutableSetOf<String>()
            val arr = o.optJSONArray("excludedPackages")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.isNotBlank()) pkgs += p
                }
            }
            return AppSettings(
                mtu = o.optInt("mtu", 1350).coerceIn(1280, 9000),
                bypassLan = o.optBoolean("bypassLan", true),
                bypassVietnam = o.optBoolean("bypassVietnam", false),
                blockIpv6 = o.optBoolean("blockIpv6", true),
                shareLanProxy = o.optBoolean("shareLanProxy", false),
                socksPort = o.optInt("socksPort", 10808).coerceIn(1024, 65000),
                httpPort = o.optInt("httpPort", 10809).coerceIn(1024, 65000),
                autoDecoyOnMismatch = o.optBoolean("autoDecoyOnMismatch", false),
                sniffingEnabled = o.optBoolean("sniffingEnabled", true),
                logLevel = o.optString("logLevel", "warning"),
                excludedPackages = pkgs
            )
        }
    }
}
