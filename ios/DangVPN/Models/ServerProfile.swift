import Foundation

struct ServerProfile: Identifiable, Codable, Equatable {
    var id: String = UUID().uuidString
    var name: String
    var badge: String = "VLESS"
    var protocolType: String = "vless"
    var address: String
    var port: Int = 443
    var uuid: String
    var encryption: String = "none"
    var flow: String = ""
    var network: String = "ws"
    var security: String = "tls"
    var sni: String = ""
    var host: String = ""
    var path: String = "/"
    var alpn: String = "http/1.1"
    var fingerprint: String = "chrome"
    var allowInsecure: Bool = false
    var pbk: String = ""
    var sid: String = ""
    var spoof: String = ""
    var spoofMethod: String = ""
    var subId: String = ""
    var lastPingMs: Int = -1

    var summarySubtitle: String {
        var parts = [protocolType.uppercased(), "\(address):\(port)"]
        if !spoof.isEmpty {
            parts.append(spoofMethod.isEmpty ? "decoy" : spoofMethod)
        }
        return parts.joined(separator: " · ")
    }

    // Empty by default: users import their own links or subscriptions.
    static let defaults: [ServerProfile] = []
}

struct SubscriptionItem: Identifiable, Codable, Equatable {
    var id: String = UUID().uuidString
    var name: String
    var url: String
    var nodeCount: Int = 0
}
