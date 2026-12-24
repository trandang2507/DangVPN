import Foundation
import NetworkExtension

final class PacketTunnelProvider: NEPacketTunnelProvider {

    private static let appGroup = "group.com.dangvpn.app"

    override func startTunnel(options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void) {
        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "198.18.0.2")
        settings.mtu = 1350

        let ipv4 = NEIPv4Settings(addresses: ["198.18.0.1"], subnetMasks: ["255.255.0.0"])
        ipv4.includedRoutes = [NEIPv4Route.default()]
        settings.ipv4Settings = ipv4

        let dns = NEDNSSettings(servers: ["1.1.1.1", "8.8.8.8"])
        dns.matchDomains = [""]
        settings.dnsSettings = dns

        setTunnelNetworkSettings(settings) { [weak self] error in
            if let error = error {
                completionHandler(error)
                return
            }
            guard let self = self else {
                completionHandler(nil)
                return
            }
            do {
                try self.startXrayCore()
                completionHandler(nil)
            } catch {
                completionHandler(error)
            }
        }
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        _ = invokeLibXray(method: "stopXray", payload: nil)
        completionHandler()
    }

    private func startXrayCore() throws {
        let defaults = UserDefaults(suiteName: Self.appGroup) ?? .standard
        guard let data = defaults.data(forKey: "active_profile_json"),
              let profile = try? JSONDecoder().decode(ServerProfile.self, from: data) else {
            throw NSError(domain: "DangVPN", code: -2, userInfo: [NSLocalizedDescriptionKey: "Chưa chọn máy chủ VPN"])
        }

        let tunName = resolveUtunName() ?? "utun0"
        let xrayJson = XrayConfigBuilder.build(profile: profile, tunName: tunName, mtu: 1350)
        let resp = invokeLibXray(method: "runXray", payload: ["xrayJson": xrayJson])
        if let data = resp.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let ok = obj["success"] as? Bool, !ok {
            let errText = (obj["error"] as? String) ?? "LibXray failed to start"
            throw NSError(domain: "DangVPN", code: -1, userInfo: [NSLocalizedDescriptionKey: errText])
        }
    }

    private func invokeLibXray(method: String, payload: [String: Any]?) -> String {
        var req: [String: Any] = ["apiVersion": 3, "method": method]
        if let payload = payload { req["payload"] = payload }
        guard let data = try? JSONSerialization.data(withJSONObject: req),
              let reqStr = String(data: data, encoding: .utf8) else {
            return #"{"success":false,"error":"encode error"}"#
        }
        return reqStr.withCString { cStr in
            guard let ptr = CGoInvoke(UnsafeMutablePointer(mutating: cStr)) else {
                return #"{"success":false,"error":"null response"}"#
            }
            defer { CGoFree(ptr) }
            return String(cString: ptr)
        }
    }

    private func resolveUtunName() -> String? {
        guard let fd = packetFlow.value(forKeyPath: "socket.fileDescriptor") as? Int32 else { return nil }
        var name = [CChar](repeating: 0, count: Int(IFNAMSIZ))
        var len = socklen_t(name.count)
        let CTLIOCGINFO_UTUN_OPT: Int32 = 2 // UTUN_OPT_IFNAME
        let SYSPROTO_CONTROL: Int32 = 2
        if getsockopt(fd, SYSPROTO_CONTROL, CTLIOCGINFO_UTUN_OPT, &name, &len) == 0 {
            return String(cString: name)
        }
        return nil
    }
}
