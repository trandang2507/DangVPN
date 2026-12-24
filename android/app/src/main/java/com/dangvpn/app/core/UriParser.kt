package com.dangvpn.app.core

import android.util.Base64
import com.dangvpn.app.model.ServerGroup
import com.dangvpn.app.model.ServerProfile
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

object UriParser {

    fun parseBulk(rawText: String, groupId: String = ServerGroup.ID_UNGROUPED): List<ServerProfile> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val direct = parseLines(trimmed, groupId)
        if (direct.isNotEmpty()) return direct

        val decoded = tryDecodeBase64(trimmed) ?: return emptyList()
        return parseLines(decoded, groupId)
    }

    private fun parseLines(text: String, groupId: String): List<ServerProfile> {
        val results = mutableListOf<ServerProfile>()
        for (line in text.lineSequence()) {
            val clean = line.trim()
            if (clean.isEmpty() || clean.startsWith("#")) continue
            val parsed = parseSingle(clean, groupId)
            if (parsed != null) results += parsed
        }
        return results
    }

    fun parseSingle(uriStr: String, groupId: String = ServerGroup.ID_UNGROUPED): ServerProfile? {
        val s = uriStr.trim()
        return when {
            s.startsWith("vless://", ignoreCase = true) -> parseVlessOrTrojan(s, "vless", groupId)
            s.startsWith("trojan://", ignoreCase = true) -> parseVlessOrTrojan(s, "trojan", groupId)
            s.startsWith("vmess://", ignoreCase = true) -> parseVmess(s, groupId)
            else -> null
        }
    }

    private fun parseVlessOrTrojan(raw: String, protocol: String, groupId: String): ServerProfile? {
        return try {
            val hashIdx = raw.indexOf('#')
            val remark = if (hashIdx >= 0) urlDecode(raw.substring(hashIdx + 1)) else ""
            val mainPart = if (hashIdx >= 0) raw.substring(0, hashIdx) else raw

            val schemeEnd = mainPart.indexOf("://")
            if (schemeEnd < 0) return null
            val body = mainPart.substring(schemeEnd + 3)

            val qIdx = body.indexOf('?')
            val authority = if (qIdx >= 0) body.substring(0, qIdx) else body
            val queryStr = if (qIdx >= 0) body.substring(qIdx + 1) else ""

            val atIdx = authority.lastIndexOf('@')
            if (atIdx < 0) return null
            val userInfo = urlDecode(authority.substring(0, atIdx))
            val hostPort = authority.substring(atIdx + 1)

            val (address, port) = parseHostPort(hostPort) ?: return null
            val q = parseQuery(queryStr)

            val type = q["type"]?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
            val security = q["security"]?.lowercase()?.ifBlank {
                if (protocol == "trojan") "tls" else "none"
            } ?: "none"
            val sni = q["sni"] ?: q["peer"] ?: ""
            val host = q["host"] ?: ""
            val path = q["path"] ?: "/"
            val alpn = q["alpn"] ?: if (type == "ws") "http/1.1" else ""
            val fp = q["fp"] ?: "chrome"
            val encryption = q["encryption"] ?: "none"
            val flow = q["flow"] ?: ""
            val pbk = q["pbk"] ?: ""
            val sid = q["sid"] ?: ""
            val allowInsecure = q["allowInsecure"] == "1" || q["insecure"] == "1" || q["allowInsecure"] == "true"

            val spoof = q["spoof"] ?: ""
            val spoofMethod = q["spoofMethod"] ?: if (spoof.isNotBlank()) "decoy222" else ""
            val spoofTtl = q["spoofTTL"]?.toIntOrNull()?.coerceIn(0, 255) ?: 0

            val name = remark.ifBlank { "$protocol-$address:$port" }
            val badge = detectBadge(name, spoof, address)

            ServerProfile(
                groupId = groupId,
                name = name,
                badge = badge,
                protocol = protocol,
                address = address,
                port = port,
                uuid = userInfo,
                encryption = encryption,
                flow = flow,
                network = type,
                security = security,
                sni = sni,
                host = host,
                path = path,
                alpn = alpn,
                fingerprint = fp,
                allowInsecure = allowInsecure,
                pbk = pbk,
                sid = sid,
                spoof = spoof,
                spoofMethod = spoofMethod,
                spoofTtl = spoofTtl,
                rawUri = raw
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVmess(raw: String, groupId: String): ServerProfile? {
        return try {
            val payload = raw.substring("vmess://".length).trim()
            val jsonStr = tryDecodeBase64(payload) ?: return null
            val j = JSONObject(jsonStr)
            val address = j.optString("add", "").trim()
            val port = j.optString("port", "443").toIntOrNull() ?: 443
            val uuid = j.optString("id", "").trim()
            if (address.isEmpty() || uuid.isEmpty()) return null

            val name = j.optString("ps", "").ifBlank { "vmess-$address:$port" }
            val net = j.optString("net", "tcp").lowercase()
            val tls = j.optString("tls", "").lowercase()
            val security = if (tls == "tls") "tls" else "none"
            val sni = j.optString("sni", "")
            val host = j.optString("host", "")
            val path = j.optString("path", "/").ifBlank { "/" }
            val alpn = j.optString("alpn", "")
            val fp = j.optString("fp", "chrome")
            val spoof = j.optString("spoof", "")
            val spoofMethod = j.optString("spoofMethod", if (spoof.isNotBlank()) "decoy222" else "")
            val spoofTtl = j.optInt("spoofTTL", 0)

            ServerProfile(
                groupId = groupId,
                name = name,
                badge = detectBadge(name, spoof, address),
                protocol = "vmess",
                address = address,
                port = port,
                uuid = uuid,
                encryption = j.optString("scy", "auto"),
                network = net,
                security = security,
                sni = sni,
                host = host,
                path = path,
                alpn = alpn,
                fingerprint = fp,
                spoof = spoof,
                spoofMethod = spoofMethod,
                spoofTtl = spoofTtl,
                rawUri = raw
            )
        } catch (_: Exception) {
            null
        }
    }

    fun toShareUri(p: ServerProfile): String {
        if (p.protocol == "vmess") {
            val j = JSONObject().apply {
                put("v", "2")
                put("ps", p.name)
                put("add", p.address)
                put("port", p.port.toString())
                put("id", p.uuid)
                put("aid", "0")
                put("scy", p.encryption.ifBlank { "auto" })
                put("net", p.network)
                put("type", "none")
                put("host", p.host)
                put("path", p.path)
                put("tls", if (p.security == "tls") "tls" else "")
                put("sni", p.sni)
                put("alpn", p.alpn)
                put("fp", p.fingerprint)
                if (p.spoof.isNotBlank()) {
                    put("spoof", p.spoof)
                    put("spoofMethod", p.spoofMethod.ifBlank { "decoy222" })
                    if (p.spoofTtl in 1..255) put("spoofTTL", p.spoofTtl)
                }
            }
            val b64 = Base64.encodeToString(j.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            return "vmess://$b64"
        }

        val params = LinkedHashMap<String, String>()
        if (p.protocol == "vless") params["encryption"] = p.encryption.ifBlank { "none" }
        if (p.flow.isNotBlank()) params["flow"] = p.flow
        params["security"] = p.security
        if (p.sni.isNotBlank()) params["sni"] = p.sni
        params["type"] = p.network
        if (p.host.isNotBlank()) params["host"] = p.host
        if (p.path.isNotBlank()) params["path"] = p.path
        if (p.alpn.isNotBlank()) params["alpn"] = p.alpn
        if (p.fingerprint.isNotBlank()) params["fp"] = p.fingerprint
        if (p.pbk.isNotBlank()) params["pbk"] = p.pbk
        if (p.sid.isNotBlank()) params["sid"] = p.sid
        if (p.allowInsecure) params["allowInsecure"] = "1"
        if (p.spoof.isNotBlank()) {
            params["spoof"] = p.spoof
            params["spoofMethod"] = p.spoofMethod.ifBlank { "decoy222" }
            if (p.spoofTtl in 1..255) params["spoofTTL"] = p.spoofTtl.toString()
        }

        val q = params.entries.joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }
        val hostPart = if (p.address.contains(":") && !p.address.startsWith("[")) "[${p.address}]" else p.address
        return "${p.protocol}://${urlEncode(p.uuid)}@$hostPart:${p.port}?$q#${urlEncode(p.name)}"
    }

    private fun detectBadge(name: String, spoof: String, address: String): String {
        val low = name.lowercase()
        return when {
            "game" in low -> "GAME"
            "tocdo" in low || "speed" in low || "nhanh" in low || "web" in low -> "SPEED"
            "ondinh" in low || "stable" in low || "ổn định" in low -> "STABLE"
            spoof.isNotBlank() -> "SPOOF"
            else -> "VLESS"
        }
    }

    private fun parseHostPort(hostPort: String): Pair<String, Int>? {
        val cleaned = hostPort.substringBefore('/')
        if (cleaned.startsWith("[")) {
            val endBracket = cleaned.indexOf(']')
            if (endBracket < 0) return null
            val host = cleaned.substring(1, endBracket)
            val rest = cleaned.substring(endBracket + 1)
            val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: 443 else 443
            return host to port
        }
        val colon = cleaned.lastIndexOf(':')
        return if (colon > 0) {
            val host = cleaned.substring(0, colon)
            val port = cleaned.substring(colon + 1).toIntOrNull() ?: return null
            host to port
        } else {
            cleaned to 443
        }
    }

    private fun parseQuery(q: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        if (q.isBlank()) return map
        for (pair in q.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = urlDecode(pair.substring(0, eq))
                val v = urlDecode(pair.substring(eq + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun urlDecode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        s
    }

    private fun urlEncode(s: String): String = try {
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    } catch (_: Exception) {
        s
    }

    private fun tryDecodeBase64(s: String): String? {
        return try {
            val clean = s.replace("\n", "").replace("\r", "").replace(" ", "")
                .replace('-', '+').replace('_', '/')
            val pad = (4 - clean.length % 4) % 4
            val bytes = Base64.decode(clean + "=".repeat(pad), Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
