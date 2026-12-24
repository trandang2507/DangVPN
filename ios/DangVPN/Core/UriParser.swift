import Foundation

enum UriParser {
    static func parseBulk(_ raw: String, subId: String = "") -> [ServerProfile] {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }
        let direct = parseLines(trimmed, subId: subId)
        if !direct.isEmpty { return direct }
        if let decoded = decodeBase64(trimmed) {
            return parseLines(decoded, subId: subId)
        }
        return []
    }

    private static func parseLines(_ text: String, subId: String) -> [ServerProfile] {
        text.components(separatedBy: .newlines).compactMap { line in
            let s = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if s.isEmpty || s.hasPrefix("#") { return nil }
            return parseSingle(s, subId: subId)
        }
    }

    static func parseSingle(_ raw: String, subId: String = "") -> ServerProfile? {
        let lower = raw.lowercased()
        if lower.hasPrefix("vless://") { return parseVlessOrTrojan(raw, proto: "vless", subId: subId) }
        if lower.hasPrefix("trojan://") { return parseVlessOrTrojan(raw, proto: "trojan", subId: subId) }
        if lower.hasPrefix("vmess://") { return parseVmess(raw, subId: subId) }
        return nil
    }

    private static func parseVlessOrTrojan(_ raw: String, proto: String, subId: String) -> ServerProfile? {
        guard let comps = URLComponents(string: raw),
              let host = comps.host, !host.isEmpty,
              let user = comps.user, !user.isEmpty else { return nil }

        let port = comps.port ?? 443
        var q: [String: String] = [:]
        comps.queryItems?.forEach { if let v = $0.value { q[$0.name] = v } }

        let remark = comps.fragment?.removingPercentEncoding ?? "\(proto)-\(host):\(port)"
        let type = (q["type"] ?? "tcp").lowercased()
        let sec = (q["security"] ?? (proto == "trojan" ? "tls" : "none")).lowercased()
        let spoof = q["spoof"] ?? ""

        return ServerProfile(
            name: remark.isEmpty ? host : remark,
            badge: detectBadge(name: remark, spoof: spoof, address: host),
            protocolType: proto,
            address: host,
            port: port,
            uuid: user,
            encryption: q["encryption"] ?? "none",
            flow: q["flow"] ?? "",
            network: type,
            security: sec,
            sni: q["sni"] ?? q["peer"] ?? "",
            host: q["host"] ?? "",
            path: q["path"] ?? "/",
            alpn: q["alpn"] ?? (type == "ws" ? "http/1.1" : ""),
            fingerprint: q["fp"] ?? "ios",
            allowInsecure: q["allowInsecure"] == "1" || q["allowInsecure"] == "true",
            pbk: q["pbk"] ?? "",
            sid: q["sid"] ?? "",
            spoof: spoof,
            spoofMethod: q["spoofMethod"] ?? "",
            subId: subId
        )
    }

    private static func parseVmess(_ raw: String, subId: String) -> ServerProfile? {
        let payload = String(raw.dropFirst("vmess://".count))
        guard let jsonStr = decodeBase64(payload),
              let data = jsonStr.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let addr = obj["add"] as? String, !addr.isEmpty,
              let id = obj["id"] as? String, !id.isEmpty else { return nil }

        let port: Int
        if let p = obj["port"] as? Int { port = p }
        else if let ps = obj["port"] as? String, let p = Int(ps) { port = p }
        else { port = 443 }

        let name = (obj["ps"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "vmess-\(addr):\(port)"
        let tls = ((obj["tls"] as? String) ?? "").lowercased() == "tls" ? "tls" : "none"
        return ServerProfile(
            name: name,
            badge: detectBadge(name: name, spoof: "", address: addr),
            protocolType: "vmess",
            address: addr,
            port: port,
            uuid: id,
            encryption: (obj["scy"] as? String) ?? "auto",
            network: ((obj["net"] as? String) ?? "tcp").lowercased(),
            security: tls,
            sni: (obj["sni"] as? String) ?? "",
            host: (obj["host"] as? String) ?? "",
            path: (obj["path"] as? String) ?? "/",
            alpn: (obj["alpn"] as? String) ?? "",
            fingerprint: (obj["fp"] as? String) ?? "ios",
            subId: subId
        )
    }

    private static func detectBadge(name: String, spoof: String, address: String) -> String {
        let low = name.lowercased()
        if low.contains("game") { return "GAME" }
        if low.contains("speed") || low.contains("nhanh") || low.contains("web") { return "SPEED" }
        if low.contains("stable") || low.contains("ổn định") { return "STABLE" }
        if !spoof.isEmpty { return "DECOY" }
        return "VLESS"
    }

    private static func decodeBase64(_ input: String) -> String? {
        var clean = input
            .replacingOccurrences(of: "\n", with: "")
            .replacingOccurrences(of: "\r", with: "")
            .replacingOccurrences(of: " ", with: "")
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = clean.count % 4
        if rem > 0 { clean += String(repeating: "=", count: 4 - rem) }
        guard let data = Data(base64Encoded: clean) else { return nil }
        return String(data: data, encoding: .utf8)
    }
}
