# DangVPN

Ứng dụng kết nối VPN/Proxy mã nguồn mở cho **Android** (Kotlin + Xray-core v26.x tích hợp `decoy222` không cần root) và **iOS** (SwiftUI + `NEPacketTunnelProvider` + `XTLS/libXray`).

> **Lưu ý:** Đây là ứng dụng rỗng, **không kèm sẵn máy chủ VPN**. Người dùng tự nhập link cấu hình (`vless://`, `vmess://`, `trojan://`) hoặc đường dẫn Subscription của riêng mình.

## Tính năng chính (Android)
- **Giao diện nhóm theo tab kiểu v2rayNG:** chia mục rõ ràng (mặc định có sẵn 2 mục rỗng `Viettel`, `Vina`, `Tất cả` và nút `+ Mục` tạo thêm tùy ý).
- **Lõi Xray-core v26.x hỗ trợ Spoof SNI (`decoy222`):** chạy qua `VpnService` + TUN trực tiếp không cần root, bật sẵn `happyEyeballs` & `tcpNoDelay`.
- **Quản lý cấu hình linh hoạt:** nhập từ Clipboard, dán nhiều link / Base64, nhập từ file `.txt`, quản lý Subscription URL (mỗi Sub tự tạo 1 tab riêng), đổi Address hàng loạt cho cả mục, xóa mục trùng lặp.
- **Đo độ trễ & theo dõi mạng:** đo TCP ping cả mục, chạm thanh đáy để đo HTTP-204 thực tế + Exit IP + tốc độ tải xuống/lên thời gian thực.
- **Chia sẻ Proxy LAN:** bật HTTP (`:10809`) / SOCKS5 (`:10808`) trong cài đặt để các thiết bị khác (iPhone, PC) dùng chung qua Wi-Fi.
- **Tự động cập nhật trong app (Auto-Update):** tự kiểm tra `version.json` & GitHub Releases, tải APK kèm xác thực SHA-256 và cài đặt trực tiếp.

## Tự động cập nhật (`version.json`)
App kiểm tra bản mới tự động theo thứ tự:
1. `https://raw.githubusercontent.com/trandang2507/DangVPN/main/version.json`
2. `https://cdn.jsdelivr.net/gh/trandang2507/DangVPN@main/version.json`
3. `https://api.github.com/repos/trandang2507/DangVPN/releases/latest`

### Phát hành bản cập nhật mới
Chạy script cục bộ sau khi tăng `versionCode` / `versionName` trong `android/app/build.gradle.kts`:
```powershell
.\prepare_release.ps1 -VersionName "2.0.1" -VersionCode 201 -Changelog "• Mô tả thay đổi..."
```
Script sẽ build APK, tính SHA-256 và cập nhật `version.json`. Sau đó tạo GitHub Release tag `v2.0.1`, đính kèm file `release/DangVPN-v2.0.1-arm64.apk` và push `version.json` lên `main` — mọi máy đã cài DangVPN sẽ tự hiện thông báo cập nhật ngay khi mở app.

## Build iOS (`.ipa`)
Xem hướng dẫn tại [ios/README_IOS.md](ios/README_IOS.md) hoặc chạy trực tiếp workflow **Actions -> Build iOS IPA (Unsigned)** trên GitHub.
