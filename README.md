# DangVPN

Ứng dụng khách VPN/Proxy cho **Android** sử dụng lõi **Xray-core v26.x** tích hợp **Spoof SNI (`decoy222`)** không cần root, cùng mã nguồn **iOS** (SwiftUI + `NEPacketTunnelProvider`).

---

## Tính năng nổi bật

- **Giao diện nhóm theo tab trực quan:** mặc định gọn gàng với tab **`Tất cả`**, người dùng có thể bấm **`+ Mục`** để tự tạo thêm các nhóm riêng tùy theo nhu cầu.
- **Lõi Xray-core v26.x không cần Root:** chạy trực tiếp qua `VpnService` + TUN inbound của Xray (`xraytun0`), loại bỏ lớp trung gian `tun2socks`, giảm độ trễ và giữ trọn băng thông.
- **Hỗ trợ Spoof SNI (`decoy222` / `low-ttl`):** hỗ trợ khai báo SNI mồi ngay trong đường dẫn cấu hình hoặc chỉnh trực tiếp trên từng máy chủ, hiển thị nhãn `SPOOF · decoy222` ngay trên danh sách.
- **Tối ưu kết nối:** tích hợp **Happy Eyeballs (RFC 8305)**, `tcpNoDelay`, tự nhận DNS mạng vật lý và **chuyển máy chủ nóng (Hot-Switch)** không cần tắt VPN.
- **Quản lý cấu hình & Subscription linh hoạt:**
  - Nhập nhanh từ **Clipboard**, dán nhiều link `vless://` / `vmess://` / `trojan://` / **Base64**, nhập từ tệp **`.txt`**, hoặc tạo thủ công.
  - Chọn chính xác **mục lưu** khi nhập (hoặc tạo mục mới ngay trong hộp thoại nhập).
  - Thêm **Subscription URL** tự tạo thành 1 tab riêng và đồng bộ 1 chạm.
  - **Thay đổi Address hàng loạt** cho cả mục và **Xóa cấu hình trùng lặp**.
- **Đo kiểm & Giám sát trực tiếp:** đo ping toàn mục (`⚡`), chạm thanh trạng thái đáy để đo **độ trễ HTTP 204 thực tế + Exit IP**, theo dõi tốc độ `↓ / ↑` và tổng dung lượng phiên theo thời gian thực.
- **Chia sẻ Proxy LAN:** bật cổng **HTTP (`:10809`)** và **SOCKS5 (`:10808`)** trong Cài đặt để iPhone hoặc PC bắt chung Wi-Fi dùng chung kết nối VPN.
- **Split Tunneling (App ngoại lệ):** chọn các ứng dụng đi thẳng không qua VPN, đi kèm Bypass LAN, Bypass Việt Nam và Chặn rò rỉ IPv6.
- **Tự động cập nhật trong app:** thông báo và cài đặt bản cập nhật mới ngay trong ứng dụng khi có phiên bản mới.

---

## Cơ chế hoạt động

```mermaid
flowchart LR
    Apps["Ứng dụng trên điện thoại"] --> TUN["Android VpnService (tun0 · 198.18.0.1/16 · MTU 1350)"]
    TUN -- "Bàn giao TUN fd qua Unix Socket (SCM_RIGHTS)" --> Helper["libxhuskydg_helper.so (vpnrun)"]
    Helper -- "execv() + XRAY_TUN_FD" --> Xray["libxray.so (Xray-core v26.x · tun inbound)"]
    Xray -- "Đi thẳng qua 4G/Wi-Fi" --> Outbound["VLESS / VMess / Trojan + TLS + Spoof SNI"]
    Outbound --> Server["Máy chủ / CDN"] --> Net["Internet"]
```

- **Đường hầm TUN trực tiếp không cần Root:** `DangVpnService` khởi tạo giao diện `tun0` thông qua `VpnService.Builder.establish()`, sau đó bàn giao file descriptor trực tiếp cho `libxray.so` qua `libxhuskydg_helper.so` (`SCM_RIGHTS`). Toàn bộ gói tin đi thẳng vào `tun` inbound của Xray-core.
- **Chống vòng lặp lưu lượng:** Ứng dụng tự loại trừ chính mình (`addDisallowedApplication`) khỏi đường hầm VPN, giúp socket kết nối ra ngoài của Xray đi thẳng qua card mạng vật lý (4G/5G/Wi-Fi) mà không cần quyền root.
- **Tự động nhận DNS mạng vật lý:** Trước khi khởi chạy lõi, ứng dụng đọc DNS thực tế từ mạng di động/Wi-Fi đang dùng và phân giải sẵn địa chỉ máy chủ outbound để tránh lỗi tắc DNS trên các mạng di động hạn chế.
- **Spoof SNI (`decoy222`):** Với các cấu hình TLS/TCP bật `spoof` + `spoofMethod=decoy222`, lõi gửi trước một gói `ClientHello` mồi có TTL thấp (tự đo số hop khi để `TTL = 0`) để gói mồi tự hủy trước khi tới máy chủ đích, sau đó gửi tiếp gói `ClientHello` thật chứa SNI thực tế trên cùng luồng TCP.
- **Chuyển máy chủ nóng (Hot-Switch):** Khi chạm chọn máy chủ khác lúc VPN đang chạy, dịch vụ dừng tiến trình Xray cũ, làm mới giao diện TUN nguyên tử và khởi chạy lõi mới ngay lập tức mà không mất phiên VPN.

---

## Cách cài đặt và sử dụng

### 1. Cài đặt trên Android
1. Yêu cầu **Android 8.0+** (`arm64-v8a`).
2. Tải file APK bản mới nhất tại mục **[Releases](https://github.com/trandang2507/DangVPN/releases)** và cài đặt.
3. Mở app và cấp quyền **Thông báo** để hiển thị trạng thái kết nối khi chạy nền.

### 2. Tạo mục và nhập cấu hình
1. Mặc định cấu hình sẽ lưu vào mục **`Tất cả`**, hoặc bấm **`+ Mục`** góc trên phải để tự tạo nhóm riêng (ví dụ theo nhà mạng, khu vực, công việc...).
2. Bấm dấu **`+`** trên thanh công cụ để nhập:
   - **Nhập từ Clipboard** vào mục đang mở.
   - **Nhập link / Base64** (chọn mục lưu hoặc tạo mục mới ngay khi nhập).
   - **Nhập từ tệp (`.txt`)**.
   - **Thêm Subscription URL** (tự sinh tab riêng cho gói Sub).
   - **Tạo cấu hình thủ công** (đầy đủ Address, Port, UUID, SNI, Host, Path, Fingerprint, SNI giả `decoy222`).

### 3. Kết nối & kiểm tra tốc độ
1. Chạm vào máy chủ muốn dùng (vạch xanh bên trái sáng lên).
2. Bấm nút nổi **`▶`** góc dưới phải (lần đầu chọn **OK** để cấp quyền VPN).
3. Khi nút chuyển xanh lá (**`■`**):
   - Chạm vào **thanh trạng thái dưới cùng** để đo **Ping thực tế (HTTP 204)** và xem **Exit IP**.
   - Bấm **`⚡`** góc trên để đo ping nhanh toàn bộ máy chủ trong mục đang mở.
   - Chạm vào máy chủ khác để chuyển nóng ngay lập tức.

### 4. Chia sẻ Proxy LAN cho iPhone / PC
1. Mở **`☰`** hoặc **`⋮`** -> **Cài đặt** -> bật **Chia sẻ Proxy LAN (`HTTP :10809`, `SOCKS5 :10808`)** -> **Lưu** và bật VPN.
2. Bật Điểm phát sóng Wi-Fi (Hotspot) trên máy Android.
3. Trên iPhone/PC bắt Wi-Fi đó -> vào **Cài đặt Proxy Wi-Fi -> Thủ công** -> nhập **IP LAN hiển thị trong Cài đặt** và cổng **`10809`**.

---

## Nền tảng hỗ trợ

| Nền tảng | VLESS / VMess / Trojan TLS | Spoof SNI (`decoy222`) | Tự động cập nhật |
|---|:---:|:---:|:---:|
| **Android** (`arm64-v8a`, Android 8.0+) | Hỗ trợ đầy đủ | Hỗ trợ đầy đủ (không cần Root) | Có |
| **iOS** (`ios/` SwiftUI + `NEPacketTunnelProvider`) | Hỗ trợ đầy đủ | Không hỗ trợ trên iOS chưa Jailbreak | Sideload thủ công |
