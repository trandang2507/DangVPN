import Foundation
import NetworkExtension
import Combine

@MainActor
final class VpnManager: ObservableObject {
    static let appGroup = "group.com.dangvpn.app"
    static let tunnelBundleId = "com.dangvpn.app.tunnel"

    @Published var profiles: [ServerProfile] = []
    @Published var selectedId: String = ""
    @Published var subscriptions: [SubscriptionItem] = []
    @Published var status: NEVPNStatus = .disconnected
    @Published var statusMessage: String = "Đã dừng · Chạm nút trên để bật"
    @Published var lastPingMs: Int = -1
    @Published var exitIp: String = ""

    private var manager: NETunnelProviderManager?
    private let defaults = UserDefaults(suiteName: VpnManager.appGroup) ?? .standard

    init() {
        loadStorage()
        Task { await loadTunnelManager() }
        NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange,
            object: nil,
            queue: .main
        ) { [weak self] notif in
            guard let conn = notif.object as? NEVPNConnection else { return }
            Task { @MainActor in
                self?.status = conn.status
                self?.refreshStatusLabel()
            }
        }
    }

    var selectedProfile: ServerProfile? {
        profiles.first(where: { $0.id == selectedId }) ?? profiles.first
    }

    func loadStorage() {
        if let data = defaults.data(forKey: "profiles_v1"),
           let decoded = try? JSONDecoder().decode([ServerProfile].self, from: data),
           !decoded.isEmpty {
            profiles = decoded
        } else {
            profiles = ServerProfile.defaults
            saveStorage()
        }
        selectedId = defaults.string(forKey: "selected_id") ?? profiles.first?.id ?? ""
        if let subData = defaults.data(forKey: "subs_v1"),
           let subs = try? JSONDecoder().decode([SubscriptionItem].self, from: subData) {
            subscriptions = subs
        }
    }

    func saveStorage() {
        if let data = try? JSONEncoder().encode(profiles) {
            defaults.set(data, forKey: "profiles_v1")
        }
        defaults.set(selectedId, forKey: "selected_id")
        if let subData = try? JSONEncoder().encode(subscriptions) {
            defaults.set(subData, forKey: "subs_v1")
        }
    }

    func select(_ profile: ServerProfile) {
        selectedId = profile.id
        saveStorage()
        if status == .connected || status == .connecting {
            stop()
            Task {
                try? await Task.sleep(nanoseconds: 500_000_000)
                await start()
            }
        }
    }

    func importText(_ text: String) -> Int {
        let parsed = UriParser.parseBulk(text)
        var added = 0
        for p in parsed {
            if !profiles.contains(where: { $0.address == p.address && $0.port == p.port && $0.uuid == p.uuid && $0.path == p.path }) {
                profiles.append(p)
                added += 1
            }
        }
        saveStorage()
        return added
    }

    func delete(_ profile: ServerProfile) {
        profiles.removeAll { $0.id == profile.id }
        if selectedId == profile.id {
            selectedId = profiles.first?.id ?? ""
        }
        saveStorage()
    }

    func fetchSubscription(name: String, urlStr: String) async throws -> Int {
        guard let url = URL(string: urlStr.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            throw URLError(.badURL)
        }
        let (data, _) = try await URLSession.shared.data(from: url)
        let raw = String(data: data, encoding: .utf8) ?? ""
        let subId = UUID().uuidString
        let nodes = UriParser.parseBulk(raw, subId: subId)
        profiles.append(contentsOf: nodes)
        subscriptions.append(SubscriptionItem(id: subId, name: name.isEmpty ? "Subscription" : name, url: urlStr, nodeCount: nodes.count))
        saveStorage()
        return nodes.count
    }

    func loadTunnelManager() async {
        do {
            let managers = try await NETunnelProviderManager.loadAllFromPreferences()
            if let existing = managers.first {
                self.manager = existing
                self.status = existing.connection.status
                refreshStatusLabel()
            } else {
                let m = NETunnelProviderManager()
                let proto = NETunnelProviderProtocol()
                proto.providerBundleIdentifier = Self.tunnelBundleId
                proto.serverAddress = "DangVPN"
                m.protocolConfiguration = proto
                m.localizedDescription = "DangVPN"
                m.isEnabled = true
                self.manager = m
            }
        } catch {
            statusMessage = "Lỗi tải cấu hình VPN: \(error.localizedDescription)"
        }
    }

    func toggle() {
        if status == .connected || status == .connecting {
            stop()
        } else {
            Task { await start() }
        }
    }

    func start() async {
        guard let profile = selectedProfile else {
            statusMessage = "Chưa chọn máy chủ"
            return
        }
        if manager == nil { await loadTunnelManager() }
        guard let m = manager else { return }

        // Save selected profile JSON to shared App Group for PacketTunnelProvider
        if let encoded = try? JSONEncoder().encode(profile) {
            defaults.set(encoded, forKey: "active_profile_json")
            defaults.synchronize()
        }

        do {
            m.isEnabled = true
            try await m.saveToPreferences()
            try await m.loadFromPreferences()
            try m.connection.startVPNTunnel()
            statusMessage = "Đang kết nối \(profile.name)..."
        } catch {
            statusMessage = "Lỗi kết nối: \(error.localizedDescription)"
        }
    }

    func stop() {
        manager?.connection.stopVPNTunnel()
        lastPingMs = -1
        exitIp = ""
        refreshStatusLabel()
    }

    private func refreshStatusLabel() {
        switch status {
        case .connected:
            let name = selectedProfile?.name ?? "DangVPN"
            statusMessage = lastPingMs > 0 ? "Đã kết nối · \(lastPingMs) ms" : "Đã kết nối · \(name)"
        case .connecting, .reasserting:
            statusMessage = "Đang thiết lập đường hầm..."
        case .disconnecting:
            statusMessage = "Đang ngắt kết nối..."
        default:
            let name = selectedProfile?.name ?? "Chưa chọn máy chủ"
            statusMessage = "Đã dừng · \(name)"
        }
    }
}
