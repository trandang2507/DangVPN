import SwiftUI
import NetworkExtension

struct ContentView: View {
    @StateObject private var vpn = VpnManager()
    @State private var showImportSheet = false
    @State private var showSubSheet = false
    @State private var importInput = ""
    @State private var subName = ""
    @State private var subUrl = ""
    @State private var toastMsg: String?

    private let bgRoot = Color(red: 0.035, green: 0.051, blue: 0.071)
    private let bgCard = Color(red: 0.071, green: 0.098, blue: 0.137)
    private let emerald = Color(red: 0.063, green: 0.725, blue: 0.506)

    var body: some View {
        NavigationStack {
            ZStack {
                bgRoot.ignoresSafeArea()

                VStack(spacing: 14) {
                    // Header
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("DangVPN")
                                .font(.title2.bold())
                                .foregroundColor(.white)
                            Text("iOS Xray Core · VLESS / VMess / Trojan")
                                .font(.caption)
                                .foregroundColor(.gray)
                        }
                        Spacer()
                        Button("Sub URL") { showSubSheet = true }
                            .font(.caption.bold())
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(bgCard)
                            .foregroundColor(.cyan)
                            .clipShape(Capsule())
                        Button("+ Thêm") { showImportSheet = true }
                            .font(.caption.bold())
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(bgCard)
                            .foregroundColor(emerald)
                            .clipShape(Capsule())
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 8)

                    // Connect Orb
                    Button(action: { vpn.toggle() }) {
                        ZStack {
                            Circle()
                                .stroke(orbColor.opacity(0.6), lineWidth: 3)
                                .frame(width: 132, height: 132)
                                .background(Circle().fill(orbColor.opacity(0.14)))
                            Circle()
                                .fill(
                                    LinearGradient(
                                        colors: [orbColor, orbColor.opacity(0.65)],
                                        startPoint: .topLeading,
                                        endPoint: .bottomTrailing
                                    )
                                )
                                .frame(width: 108, height: 108)
                            VStack(spacing: 4) {
                                Image(systemName: "power")
                                    .font(.system(size: 32, weight: .bold))
                                    .foregroundColor(.white)
                                Text(orbLabel)
                                    .font(.caption2.bold())
                                    .foregroundColor(.white.opacity(0.9))
                            }
                        }
                    }
                    .padding(.top, 6)

                    // Status Pill
                    HStack(spacing: 8) {
                        Circle()
                            .fill(orbColor)
                            .frame(width: 8, height: 8)
                        Text(vpn.statusMessage)
                            .font(.footnote.weight(.medium))
                            .foregroundColor(.white)
                            .lineLimit(1)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(bgCard)
                    .clipShape(Capsule())

                    if let msg = toastMsg {
                        Text(msg)
                            .font(.caption)
                            .foregroundColor(emerald)
                    }

                    // Server List
                    HStack {
                        Text("Danh sách máy chủ (\(vpn.profiles.count))")
                            .font(.subheadline.bold())
                            .foregroundColor(.white)
                        Spacer()
                    }
                    .padding(.horizontal, 20)

                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(vpn.profiles) { profile in
                                ServerRow(
                                    profile: profile,
                                    selected: profile.id == vpn.selectedId,
                                    bgCard: bgCard,
                                    emerald: emerald
                                )
                                .onTapGesture { vpn.select(profile) }
                                .contextMenu {
                                    Button(role: .destructive) {
                                        vpn.delete(profile)
                                    } label: {
                                        Label("Xóa máy chủ", systemImage: "trash")
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 24)
                    }
                }
            }
            .sheet(isPresented: $showImportSheet) {
                NavigationStack {
                    VStack(spacing: 12) {
                        TextEditor(text: $importInput)
                            .frame(minHeight: 160)
                            .padding(8)
                            .background(Color(.secondarySystemBackground))
                            .cornerRadius(12)
                        HStack {
                            Button("Dán Clipboard") {
                                importInput = UIPasteboard.general.string ?? ""
                            }
                            .buttonStyle(.bordered)
                            Spacer()
                            Button("Nhập ngay") {
                                let n = vpn.importText(importInput)
                                toastMsg = "Đã nhập \(n) máy chủ mới"
                                importInput = ""
                                showImportSheet = false
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        Spacer()
                    }
                    .padding()
                    .navigationTitle("Thêm link VLESS / VMess")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Đóng") { showImportSheet = false }
                        }
                    }
                }
            }
            .sheet(isPresented: $showSubSheet) {
                NavigationStack {
                    Form {
                        Section("Thêm đường dẫn Subscription") {
                            TextField("Tên gói", text: $subName)
                            TextField("https://...", text: $subUrl)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                            Button("Tải ngay") {
                                Task {
                                    do {
                                        let count = try await vpn.fetchSubscription(name: subName, urlStr: subUrl)
                                        toastMsg = "Đã tải \(count) máy chủ từ Sub"
                                        subName = ""
                                        subUrl = ""
                                        showSubSheet = false
                                    } catch {
                                        toastMsg = "Lỗi tải Sub: \(error.localizedDescription)"
                                    }
                                }
                            }
                        }
                    }
                    .navigationTitle("Subscription URL")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Đóng") { showSubSheet = false }
                        }
                    }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var orbColor: Color {
        switch vpn.status {
        case .connected: return emerald
        case .connecting, .reasserting: return .orange
        default: return Color(red: 0.28, green: 0.35, blue: 0.45)
        }
    }

    private var orbLabel: String {
        switch vpn.status {
        case .connected: return "ĐANG CHẠY"
        case .connecting, .reasserting: return "ĐANG BẬT"
        default: return "KẾT NỐI"
        }
    }
}

private struct ServerRow: View {
    let profile: ServerProfile
    let selected: Bool
    let bgCard: Color
    let emerald: Color

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Text(profile.badge)
                        .font(.system(size: 10, weight: .bold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(emerald.opacity(0.18))
                        .foregroundColor(emerald)
                        .cornerRadius(6)
                    Text(profile.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                }
                Text(profile.summarySubtitle)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(.gray)
                    .lineLimit(1)
            }
            Spacer()
            if selected {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(emerald)
            }
        }
        .padding(14)
        .background(selected ? emerald.opacity(0.12) : bgCard)
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .stroke(selected ? emerald : Color.white.opacity(0.08), lineWidth: selected ? 1.5 : 1)
        )
        .cornerRadius(14)
    }
}
