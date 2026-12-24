import Foundation

enum XrayConfigBuilder {
    static func build(profile: ServerProfile, tunName: String, mtu: Int = 1350) -> String {
        let realSni = !profile.sni.isEmpty ? profile.sni : (!profile.host.isEmpty ? profile.host : profile.address)

        var outboundSettings: [String: Any] = [:]
        switch profile.protocolType.lowercased() {
        case "vless":
            outboundSettings = [
                "address": profile.address,
                "port": profile.port,
                "id": profile.uuid,
                "encryption": profile.encryption.isEmpty ? "none" : profile.encryption
            ]
            if !profile.flow.isEmpty { outboundSettings["flow"] = profile.flow }
        case "vmess":
            outboundSettings = [
                "address": profile.address,
                "port": profile.port,
                "id": profile.uuid,
                "security": profile.encryption.isEmpty ? "auto" : profile.encryption
            ]
        case "trojan":
            outboundSettings = [
                "address": profile.address,
                "port": profile.port,
                "password": profile.uuid
            ]
        default:
            break
        }

        var stream: [String: Any] = [
            "network": profile.network.isEmpty ? "ws" : profile.network,
            "security": profile.security.isEmpty ? "none" : profile.security
        ]

        if profile.security == "tls" {
            var tls: [String: Any] = [
                "serverName": realSni,
                "allowInsecure": profile.allowInsecure,
                "fingerprint": profile.fingerprint.isEmpty ? "ios" : profile.fingerprint
            ]
            let alpnList = profile.alpn.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            if !alpnList.isEmpty { tls["alpn"] = alpnList }
            stream["tlsSettings"] = tls
        } else if profile.security == "reality" {
            stream["realitySettings"] = [
                "serverName": realSni,
                "fingerprint": profile.fingerprint.isEmpty ? "ios" : profile.fingerprint,
                "publicKey": profile.pbk,
                "shortId": profile.sid
            ]
        }

        switch profile.network.lowercased() {
        case "ws":
            stream["wsSettings"] = [
                "path": profile.path.isEmpty ? "/" : profile.path,
                "host": profile.host.isEmpty ? realSni : profile.host
            ]
        case "xhttp", "splithttp":
            stream["xhttpSettings"] = [
                "path": profile.path.isEmpty ? "/" : profile.path,
                "host": profile.host.isEmpty ? realSni : profile.host,
                "mode": "auto"
            ]
        case "grpc":
            stream["grpcSettings"] = [
                "serviceName": profile.path.hasPrefix("/") ? String(profile.path.dropFirst()) : profile.path
            ]
        default:
            break
        }

        let config: [String: Any] = [
            "log": ["loglevel": "warning"],
            "dns": [
                "servers": ["1.1.1.1", "8.8.8.8"],
                "queryStrategy": "UseIPv4"
            ],
            "inbounds": [
                [
                    "tag": "tun-in",
                    "protocol": "tun",
                    "settings": [
                        "name": tunName,
                        "mtu": mtu
                    ],
                    "sniffing": [
                        "enabled": true,
                        "destOverride": ["http", "tls", "quic"]
                    ]
                ],
                [
                    "tag": "http-in",
                    "listen": "127.0.0.1",
                    "port": 10809,
                    "protocol": "http",
                    "settings": [:]
                ]
            ],
            "outbounds": [
                [
                    "tag": "proxy",
                    "protocol": profile.protocolType.lowercased(),
                    "settings": outboundSettings,
                    "streamSettings": stream
                ],
                [
                    "tag": "direct",
                    "protocol": "freedom"
                ]
            ],
            "routing": [
                "domainStrategy": "IPIfNonMatch",
                "rules": [
                    [
                        "type": "field",
                        "port": "0-65535",
                        "outboundTag": "proxy"
                    ]
                ]
            ]
        ]

        guard let data = try? JSONSerialization.data(withJSONObject: config, options: [.prettyPrinted]),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }
}
