# DangVPN

Ứng dụng khách VPN/Proxy mã nguồn mở cho **Android** (Kotlin + **Xray-core v26.x** tích hợp **Spoof SNI / `decoy222`** không cần root) và mã nguồn **iOS** (SwiftUI + `NEPacketTunnelProvider` + `XTLS/libXray`).

> **Miễn trừ & Lưu ý quan trọng:** Đây là **ứng dụng rỗng**, hoàn toàn **không kèm sẵn máy chủ VPN** hay cấu hình cá nhân nào. Người dùng tự nhập link cấu hình (`vless://`, `vmess://`, `trojan://`) hoặc đường dẫn Subscription của riêng mình.

---

## Tính năng nổi bật

- **Giao diện nhóm theo tab quen thuộc kiểu v2rayNG:** chia rõ từng mục ngay trên màn hình chính (tạo sẵn 2 mục rỗng `Viettel`, `Vina`, tab `Tất cả` và nút **`+ Mục`** để tự tạo thêm mục bất kỳ).
- **Lõi Xray-core v26.x không cần Root:** chạy trực tiếp qua `VpnService` + TUN inbound của Xray (`xraytun0`), loại bỏ tầng trung gian `tun2socks`, giảm độ trễ và tăng băng thông thực tế.
- **Hỗ trợ Spoof SNI (`decoy222` / `low-ttl`):** cho phép khai báo SNI mồi ngay trong URI (`spoof=...&spoofMethod=decoy222`) hoặc chỉnh trực tiếp trên từng cấu hình; hiển thị nhãn `SPOOF · decoy222` ngay trên thẻ server.
- **Tối ưu kết nối sẵn:** tích hợp **Happy Eyeballs (RFC 8305)**, `tcpNoDelay`, tự ghim DNS mạng vật lý và chuyển server nóng (`Hot-Switch`) không cần tắt VPN.
- **Quản lý cấu hình & Subscription mạnh mẽ:**
  - Nhập từ **Clipboard**, dán nhiều link / chuỗi **Base64**, nhập từ tệp **`.txt`**, hoặc tạo thủ công.
  - Chọn chính xác **mục lưu** khi nhập (hoặc tạo mục mới ngay trong hộp thoại nhập).
  - Thêm **Subscription URL** tự động tạo tab riêng và đồng bộ 1 chạm.
  - **Thay đổi Address hàng loạt** cho cả một mục và **Xóa cấu hình trùng lặp**.
- **Đo kiểm & Giám sát trực tiếp:** đo TCP ping cả danh sách (`⚡`), chạm thanh trạng thái dưới cùng để đo **độ trễ HTTP 204 thực tế + Exit IP**, hiển thị tốc độ `↓ / ↑` và tổng dung lượng phiên theo thời gian thực.
- **Chia sẻ Proxy LAN cho iPhone / PC:** mở cổng **HTTP (`:10809`)** và **SOCKS5 (`:10808`)** trong Cài đặt để thiết bị khác bắt chung Wi-Fi dùng ké đường hầm.
- **Split Tunneling (App ngoại lệ):** chọn ứng dụng (ngân hàng, VNeID, nội bộ...) đi thẳng không qua VPN, kèm Bypass LAN / Bypass Việt Nam / Chặn rò rỉ IPv6.
- **Tự động cập nhật trong app (Auto-Update):** tự kiểm tra `version.json` & GitHub Releases, tải APK kèm thanh tiến độ, xác thực **SHA-256** và mở trình cài đặt trực tiếp.

---

## Cơ chế hoạt động

### 1. Kiến trúc đường hầm (Android Non-Root)

```mermaid
flowchart LR
    Apps["Ứng dụng trên điện thoại"] --> TUN["Android VpnService (tun0 · 198.18.0.1/16 · MTU 1350)"]
    TUN -- "Truyền TUN fd qua Abstract Unix Socket (SCM_RIGHTS)" --> Helper["libxhuskydg_helper.so (vpnrun)"]
    Helper -- "execv() + XRAY_TUN_FD" --> Xray["libxray.so (Xray-core v26.x · tun inbound)"]
    Xray -- "Excluded khỏi VPN (đi thẳng 4G/Wi-Fi)" --> Outbound["VLESS / VMess / Trojan + TLS + Spoof SNI"]
    Outbound --> Server["CDN / VPS của bạn"] --> Net["Internet"]
```

- **Bàn giao TUN không cần Root (`SCM_RIGHTS`):** Do `ProcessBuilder` của Android đóng các file descriptor phụ khi sinh tiến trình con, `DangVpnService` tạo giao diện `tun0` bằng `VpnService.Builder.establish()`, mở một `LocalServerSocket` (abstract namespace), rồi gửi file descriptor của `tun0` sang `libxhuskydg_helper.so vpnrun`. Trợ lý này đặt biến môi trường `XRAY_TUN_FD` và gọi `execv()` chạy thẳng `libxray.so`.
- **Chống vòng lặp lưu lượng (Loop Prevention):** `DangVpnService` gọi `addDisallowedApplication(packageName)` để loại trừ chính ứng dụng (và tiến trình con `libxray.so`) khỏi bảng định tuyến VPN. Nhờ đó mọi gói tin từ Xray đi thẳng ra giao diện mạng vật lý (4G/5G/Wi-Fi), không cần `SO_MARK` hay quyền root.
- **Ghim DNS mạng vật lý (Carrier DNS Pinning):** Trước mỗi lần khởi chạy Xray, dịch vụ đọc danh sách DNS từ `ConnectivityManager` của mạng vật lý hiện tại và phân giải trước tên miền máy chủ outbound để ghim vào `dns.hosts`. Cơ chế này giúp kết nối luôn ổn định kể cả trên mạng di động chặn truy vấn UDP 53 ra bên ngoài.
- **Chuyển server nóng nguyên tử (Atomic Hot-Switch):** Khi người dùng chạm chọn một cấu hình khác lúc VPN đang chạy, dịch vụ dừng tiến trình Xray cũ, dựng lại giao diện TUN mới nguyên tử (giữ nguyên phiên VPN hệ thống) và khởi chạy Xray với cấu hình mới.
- **Spoof SNI (`decoy222`):** Với các cấu hình TLS/TCP khai báo `spoof` + `spoofMethod=decoy222`, lõi Xray gửi trước một gói `ClientHello` mồi với TTL thấp (tự đo số hop mạng khi `spoofTTL=0`) để gói mồi đi qua trạm kiểm tra rồi tự hủy trước khi tới máy chủ đích, ngay sau đó luồng TCP gửi tiếp gói `ClientHello` thật mang SNI thực tế của bạn.

### 2. Cơ chế tự động cập nhật (Auto-Update)

Khi mở ứng dụng (nếu có mạng) hoặc khi người dùng bấm **Kiểm tra cập nhật**, `AppUpdateManager` kiểm tra lần lượt 3 nguồn:
1. `https://raw.githubusercontent.com/trandang2507/DangVPN/main/version.json`
2. `https://cdn.jsdelivr.net/gh/trandang2507/DangVPN@main/version.json` *(dự phòng mirror)*
3. `https://api.github.com/repos/trandang2507/DangVPN/releases/latest` *(dự phòng API)*

Nếu `latestVersionCode` lớn hơn phiên bản đang cài, ứng dụng hiển thị hộp thoại cập nhật kèm changelog, tải file APK vào `cache/updates/`, đối chiếu mã **SHA-256** khớp 100% rồi mở trình cài đặt hệ thống qua `FileProvider` (hỗ trợ cả chế độ bắt buộc cập nhật `forceUpdateWhenOnline` / `minRequiredVersionCode`).

---

## Cách cài đặt và sử dụng

### Bước 1: Cài đặt trên Android
1. Yêu cầu **Android 8.0 (API 26)** trở lên, CPU **`arm64-v8a`**.
2. Tải tệp `DangVPN-vX.Y.Z-arm64.apk` ở mục **[Releases](https://github.com/trandang2507/DangVPN/releases)** và cài đặt.
3. Mở app lần đầu -> cấp quyền **Thông báo** (để hiển thị thanh tốc độ khi chạy nền).

### Bước 2: Tạo mục và nhập cấu hình VPN
1. Chọn tab mục muốn lưu (ví dụ **`Viettel`**, **`Vina`**) hoặc bấm **`+ Mục`** góc trên phải để tạo mục mới.
2. Bấm dấu **`+`** trên thanh công cụ:
   - **Nhập từ Clipboard:** tự đọc 1 hoặc nhiều link `vless://`, `vmess://`, `trojan://` hoặc chuỗi Base64 và thêm vào mục đang mở.
   - **Nhập link / Base64 (chọn mục):** cho phép chọn mục lưu (`Viettel`, `Vina`, hoặc `+ Tạo mục mới...`) rồi dán link.
   - **Nhập từ tệp (`.txt`):** chọn file chứa danh sách link trên máy.
   - **Thêm Subscription URL:** nhập tên + đường dẫn Sub -> tự tạo thành 1 tab riêng và tải toàn bộ cấu hình về.
   - **Tạo thủ công:** nhập trực tiếp Address, Port, UUID, SNI, Host, Path, Fingerprint và các trường **SNI giả (`spoof` / `decoy222` / `TTL`)**.

### Bước 3: Kết nối & kiểm tra tốc độ
1. Chạm vào cấu hình muốn dùng (dải màu xanh bên trái sẽ sáng lên).
2. Bấm nút nổi **`▶`** ở góc dưới phải (lần đầu bấm **OK** ở hộp thoại *Yêu cầu kết nối VPN* của Android).
3. Khi nút đổi màu xanh lá (`■`):
   - **Chạm vào thanh trạng thái đáy** để đo **Ping thực tế (HTTP 204)** và kiểm tra **Exit IP**.
   - **Bấm biểu tượng tia sét (`⚡`)** ở góc trên để đo TCP ping cho toàn bộ máy chủ trong tab hiện tại.
   - Muốn đổi server khác khi đang chạy chỉ cần chạm thẳng vào dòng cấu hình mới.

### Bước 4: Chia sẻ mạng cho iPhone / PC (Tùy chọn)
1. Bấm **`☰`** hoặc **`⋮`** -> **Cài đặt**.
2. Tích chọn **Chia sẻ Proxy LAN (HTTP `:10809`, SOCKS5 `:10808`)** -> **Lưu** -> bật kết nối VPN.
3. Phát Điểm phát sóng Wi-Fi (Hotspot) từ điện thoại Android.
4. Trên iPhone / PC kết nối vào Wi-Fi đó -> vào phần **Định cấu hình Proxy -> Thủ công** -> nhập **IP LAN hiển thị trong Cài đặt** và cổng **`10809`**.

---

## Nền tảng hỗ trợ & Ghi chú iOS

| Nền tảng | Giao thức chuẩn (VLESS / VMess / Trojan TLS) | Spoof SNI (`decoy222`) | Tự động cập nhật |
|---|:---:|:---:|:---:|
| **Android** (`arm64-v8a`, API 26+) | Hỗ trợ đầy đủ | Hỗ trợ đầy đủ (không cần Root) | Có (trong app) |
| **iOS** (`ios/` SwiftUI + `NEPacketTunnelProvider`) | Hỗ trợ đầy đủ qua `XTLS/libXray` | Không hỗ trợ trên iOS chưa Jailbreak | Sideload thủ công |

- Chi tiết build iOS `.ipa` xem tại [ios/README_IOS.md](ios/README_IOS.md).
- Trên iPhone không Jailbreak, sandbox `NEPacketTunnelProvider` của Apple không cho phép kỹ thuật socket tầng thấp mà `decoy222` yêu cầu; hãy dùng các server TLS chuẩn trực tiếp trên iOS hoặc chia sẻ qua **Proxy LAN (`:10809`)** từ máy Android.

---

## Cấu trúc dự án

```text
DangVPN/
├── android/                         # Dự án Android Gradle + Kotlin (minSdk 26, targetSdk 35)
│   └── app/src/main/
│       ├── jniLibs/arm64-v8a/       # libxray.so (Xray-core v26.x) + libxhuskydg_helper.so (vpnrun)
│       ├── assets/                  # geoip.dat, geosite.dat
│       └── java/com/dangvpn/app/
│           ├── core/                # UriParser, XrayConfigBuilder, PingTester
│           ├── data/                # ProfileStore (nhóm tab, cấu hình, cài đặt)
│           ├── vpn/                 # DangVpnService (VpnService + SCM_RIGHTS), VpnState
│           ├── update/              # AppUpdateManager (GitHub Releases + SHA-256 + FileProvider)
│           ├── ui/                  # MainActivity, ServerAdapter, Dialogs
│           └── tile/                # DangVpnTileService (Quick Settings Tile)
├── ios/                             # Dự án SwiftUI + PacketTunnel (XcodeGen)
├── .github/workflows/               # CI build Android APK & iOS IPA
├── prepare_release.ps1              # Script build APK + tạo SHA-256 + cập nhật version.json
└── version.json                     # Manifest phiên bản cho cơ chế Auto-Update
```

---

## Tự biên dịch & Phát hành bản cập nhật mới

### Build cục bộ trên Windows
Yêu cầu **JDK 17**, **Android SDK (API 35)** và **Gradle 8.11.1**.

1. Cập nhật `versionCode` và `versionName` trong `android/app/build.gradle.kts`.
2. Chạy lệnh tạo bản phát hành:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\prepare_release.ps1 `
     -VersionName "2.0.1" `
     -VersionCode 201 `
     -Changelog "• Mô tả thay đổi trong bản mới"
   ```
3. Tải file `release/DangVPN-v2.0.1-arm64.apk` lên GitHub Release tag `v2.0.1` và push `version.json` lên nhánh `main` — các thiết bị đã cài DangVPN sẽ tự động nhận thông báo cập nhật.
