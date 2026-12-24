# DangVPN iOS (.ipa) Build & Sideload Guide

## 1. Cách build ra file `.ipa` qua GitHub Actions
Thư mục này đã cấu hình sẵn **XcodeGen (`ios/project.yml`)** và **GitHub Actions (`.github/workflows/build-ios.yml`)**:

1. Vào tab **Actions** trên GitHub -> chọn workflow **Build iOS IPA (Unsigned)** -> bấm **Run workflow**.
2. Chờ runner `macos-15` hoàn tất và tải artifact **`DangVPN-iOS-IPA`** chứa file `DangVPN-iOS-unsigned.ipa`.
3. Cài lên iPhone qua **TrollStore**, **ESign / Scarlet**, hoặc **SideStore / AltStore / Sideloadly**.

## 2. Lưu ý tương thích
- Hỗ trợ trực tiếp VLESS / VMess / Trojan TLS (WS / XHTTP / gRPC / Reality) qua `XTLS/libXray` + `NEPacketTunnelProvider`.
- Tính năng **Decoy SNI (`decoy222`)** chỉ hoạt động trên Android / Linux / Windows do hạn chế socket sandbox của iOS không Jailbreak. Nếu cần dùng trên iPhone, có thể bật **Chia sẻ Proxy LAN** trong DangVPN Android rồi nhập `IP:10809` vào HTTP Proxy Wi-Fi trên iPhone.
