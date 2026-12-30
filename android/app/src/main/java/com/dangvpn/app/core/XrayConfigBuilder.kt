package com.dangvpn.app.core

import com.dangvpn.app.model.AppSettings
import com.dangvpn.app.model.ServerProfile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Generates Xray-core 26.x runtime JSON with:
 * - Native TUN inbound via XRAY_TUN_FD
 * - Happy Eyeballs (RFC 8305) + tcpNoDelay sockopt matching high-throughput client tuning
 * - Flat outbound settings + Decoy222 SNI spoofing
 * - Carrier-safe DNS pinning for Viettel / VinaPhone
 */
object XrayConfigBuilder {

    fun build(
        profile: ServerProfile,
        settings: AppSettings,
        resolvedHostIps: List<String>,
        carrierDnsServers: List<String>,
        deviceTag: String = ""
    ): String {
        val root = JSONObject()

        root.put("log", JSONObject().apply {
            put("loglevel", settings.logLevel.ifBlank { "warning" })
        })

        val dnsHosts = JSONObject().apply {
            put("localhost", JSONArray().put("127.0.0.1"))
            put("dns.google", JSONArray().put("8.8.8.8").put("8.8.4.4"))
            put("one.one.one.one", JSONArray().put("1.1.1.1").put("1.0.0.1"))
            val addr = profile.address.trim()
            if (addr.isNotEmpty() && !isIpLiteral(addr)) {
                val ips = resolvedHostIps.filter { it.isNotBlank() && !it.contains(":") }.distinct()
                if (ips.isNotEmpty()) {
                    put(addr, JSONArray(ips))
                }
            }
        }

        val dnsServers = JSONArray()
        dnsServers.put("1.1.1.1")
        dnsServers.put("8.8.8.8")
        val v4Carrier = carrierDnsServers.firstOrNull { !it.contains(":") }
        if (v4Carrier != null && !isIpLiteral(profile.address)) {
            dnsServers.put(JSONObject().apply {
                put("address", v4Carrier)
                put("domains", JSONArray().put("full:${profile.address}"))
                put("skipFallback", true)
            })
        }

        root.put("dns", JSONObject().apply {
            put("hosts", dnsHosts)
            put("servers", dnsServers)
            put("queryStrategy", if (settings.blockIpv6) "UseIPv4" else "UseIP")
        })

        val listenAddr = if (settings.shareLanProxy) "0.0.0.0" else "127.0.0.1"
        val sniffing = JSONObject().apply {
            put("enabled", settings.sniffingEnabled)
            put("destOverride", JSONArray().put("http").put("tls").put("quic"))
            put("routeOnly", false)
        }

        val inbounds = JSONArray().apply {
            put(JSONObject().apply {
                put("tag", "tun-in")
                put("protocol", "tun")
                put("settings", JSONObject().apply {
                    put("name", "xraytun0")
                    put("mtu", settings.mtu)
                })
                put("sniffing", sniffing)
            })
            put(JSONObject().apply {
                put("tag", "socks-in")
                put("listen", listenAddr)
                put("port", settings.socksPort)
                put("protocol", "socks")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", true)
                })
                put("sniffing", sniffing)
            })
            put(JSONObject().apply {
                put("tag", "http-in")
                put("listen", listenAddr)
                put("port", settings.httpPort)
                put("protocol", "http")
                put("settings", JSONObject())
                put("sniffing", sniffing)
            })
        }
        root.put("inbounds", inbounds)

        val outbounds = JSONArray().apply {
            put(buildProxyOutbound(profile, settings, deviceTag))
            put(JSONObject().apply {
                put("tag", "direct")
                put("protocol", "freedom")
                put("settings", JSONObject().apply {
                    put("domainStrategy", if (settings.blockIpv6) "UseIPv4" else "UseIP")
                })
                put("streamSettings", JSONObject().apply {
                    put("sockopt", buildDirectSockopt(settings))
                })
            })
            put(JSONObject().apply {
                put("tag", "block")
                put("protocol", "blackhole")
                put("settings", JSONObject().apply {
                    put("response", JSONObject().put("type", "none"))
                })
            })
        }
        root.put("outbounds", outbounds)

        val rules = JSONArray()
        if (settings.blockIpv6) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("ip", JSONArray().put("::/0"))
                put("outboundTag", "block")
            })
        }
        if (settings.bypassLan) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("ip", JSONArray().put("geoip:private"))
                put("outboundTag", "direct")
            })
        }
        if (settings.bypassVietnam) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("ip", JSONArray().put("geoip:vn"))
                put("outboundTag", "direct")
            })
            rules.put(JSONObject().apply {
                put("type", "field")
                put("domain", JSONArray().put("domain:vn"))
                put("outboundTag", "direct")
            })
        }
        rules.put(JSONObject().apply {
            put("type", "field")
            put("port", "0-65535")
            put("outboundTag", "proxy")
        })

        root.put("routing", JSONObject().apply {
            put("domainStrategy", "IPIfNonMatch")
            put("rules", rules)
        })

        return root.toString(2)
    }

    private fun buildDirectSockopt(settings: AppSettings): JSONObject = JSONObject().apply {
        put("domainStrategy", if (settings.blockIpv6) "UseIPv4" else "UseIP")
        put("tcpNoDelay", true)
        put("happyEyeballs", JSONObject().apply {
            put("interleave", 2)
            put("maxConcurrentTry", 4)
            put("tryDelayMs", 250)
        })
    }

    private fun buildProxyOutbound(p: ServerProfile, settings: AppSettings, deviceTag: String): JSONObject {
        val outbound = JSONObject().apply {
            put("tag", "proxy")
            put("protocol", p.protocol.lowercase())
        }

        when (p.protocol.lowercase()) {
            "vless" -> {
                outbound.put("settings", JSONObject().apply {
                    put("address", p.address)
                    put("port", p.port)
                    put("id", p.uuid)
                    put("encryption", p.encryption.ifBlank { "none" })
                    if (p.flow.isNotBlank()) put("flow", p.flow)
                })
            }
            "vmess" -> {
                outbound.put("settings", JSONObject().apply {
                    put("address", p.address)
                    put("port", p.port)
                    put("id", p.uuid)
                    put("security", p.encryption.ifBlank { "auto" })
                })
            }
            "trojan" -> {
                outbound.put("settings", JSONObject().apply {
                    put("address", p.address)
                    put("port", p.port)
                    put("password", p.uuid)
                })
            }
        }

        val stream = JSONObject().apply {
            put("network", p.network.ifBlank { "ws" })
            put("security", p.security.ifBlank { "none" })
            put("sockopt", buildDirectSockopt(settings))
        }

        val realSni = p.sni.ifBlank { p.host.ifBlank { p.address } }
        var spoofDomain = p.spoof.trim()
        var spoofMethod = p.spoofMethod.trim()
        if (spoofDomain.isEmpty() && settings.autoDecoyOnMismatch &&
            p.security == "tls" && !isIpLiteral(p.address) &&
            realSni.isNotBlank() && !p.address.equals(realSni, ignoreCase = true)
        ) {
            spoofDomain = p.address
            spoofMethod = "decoy222"
        }

        if (p.security == "tls") {
            val tls = JSONObject().apply {
                put("serverName", realSni)
                put("allowInsecure", p.allowInsecure)
                if (p.fingerprint.isNotBlank()) put("fingerprint", p.fingerprint)
                if (p.alpn.isNotBlank()) {
                    val arr = JSONArray()
                    p.alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
                    if (arr.length() > 0) put("alpn", arr)
                }
                if (spoofDomain.isNotBlank()) {
                    val method = spoofMethod.ifBlank { "decoy222" }
                    put("spoof", spoofDomain)
                    put("spoofMethod", method)
                    put("spoofCount", 1)
                    if ((method == "decoy222" || method == "low-ttl") && p.spoofTtl in 1..255) {
                        put("spoofTTL", p.spoofTtl)
                    }
                }
            }
            stream.put("tlsSettings", tls)
        } else if (p.security == "reality") {
            val reality = JSONObject().apply {
                put("serverName", realSni)
                put("fingerprint", p.fingerprint.ifBlank { "chrome" })
                put("publicKey", p.pbk)
                put("shortId", p.sid)
                if (spoofDomain.isNotBlank()) {
                    val method = spoofMethod.ifBlank { "decoy222" }
                    put("spoof", spoofDomain)
                    put("spoofMethod", method)
                    put("spoofCount", 1)
                    if ((method == "decoy222" || method == "low-ttl") && p.spoofTtl in 1..255) {
                        put("spoofTTL", p.spoofTtl)
                    }
                }
            }
            stream.put("realitySettings", reality)
        }

        val cleanDev = deviceTag.trim()
        when (p.network.lowercase()) {
            "ws" -> {
                val wsHost = p.host.ifBlank { realSni }
                stream.put("wsSettings", JSONObject().apply {
                    put("path", p.path.ifBlank { "/" })
                    if (wsHost.isNotBlank()) put("host", wsHost)
                    if (cleanDev.isNotEmpty()) {
                        put("headers", JSONObject().put("X-Device", cleanDev))
                    }
                })
            }
            "xhttp", "splithttp" -> {
                val xHost = p.host.ifBlank { realSni }
                stream.put("xhttpSettings", JSONObject().apply {
                    put("path", p.path.ifBlank { "/" })
                    if (xHost.isNotBlank()) put("host", xHost)
                    put("mode", "auto")
                    if (cleanDev.isNotEmpty()) {
                        put("headers", JSONObject().put("X-Device", cleanDev))
                    }
                })
            }
            "httpupgrade" -> {
                val uHost = p.host.ifBlank { realSni }
                stream.put("httpupgradeSettings", JSONObject().apply {
                    put("path", p.path.ifBlank { "/" })
                    if (uHost.isNotBlank()) put("host", uHost)
                    if (cleanDev.isNotEmpty()) {
                        put("headers", JSONObject().put("X-Device", cleanDev))
                    }
                })
            }
            "grpc" -> {
                stream.put("grpcSettings", JSONObject().apply {
                    put("serviceName", p.path.removePrefix("/"))
                })
            }
        }

        outbound.put("streamSettings", stream)
        return outbound
    }

    private fun isIpLiteral(s: String): Boolean {
        val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        return ipv4.matches(s) || s.contains(":")
    }
}
