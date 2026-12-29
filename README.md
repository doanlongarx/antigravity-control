# Antigravity Control (Android 8.0+ · Cloud-First + Google Drive Sync + PC Bridge)

Ứng dụng điều khiển và làm việc cùng AI theo phong cách **Google Antigravity Mobile** dành cho **Android 8.0 (API 26) trở lên** — khắc phục giới hạn Android 14+ của bản chính thức bằng kiến trúc **Cloud-First kết hợp đồng bộ 2 chiều Google Drive**, cho phép bạn mở, đọc, sửa mã nguồn dự án và giao việc cho AI ngay cả khi **máy tính đã tắt nguồn**.

---

## Kiến trúc hệ thống

```
┌───────────────────────────────────────────┐
│   Android 8.0+ (android-app/)             │
│   • Giao diện Material 3 Antigravity      │
│   • Đọc/sửa code & Review Changes offline │
│   • Cloud AI Agent (Gemini Function Call) │
│   • Adaptive 2-pane (Tablet / Foldable)   │
│   • Biometric, QR Scanner, QS Tile, Notif │
└──────────────┬───────────────┬────────────┘
               │               │ (Tùy chọn khi PC bật:
     Cloud 2 chiều             │  LAN Wi-Fi / Tailscale)
    (PC tắt vẫn chạy)          │
               ▼               ▼
┌──────────────────────┐  ┌─────────────────────────────────────┐
│   Google Drive       │  │   Windows PC Agent (pc-agent/)      │
│   AntigravityControl/│◄─┤   • Theo dõi & tự phát hiện dự án   │
│   ├── projects/      │  │   • Đồng bộ 2 chiều (bỏ qua build/, │
│   ├── devices/       │  │     .gradle/, node_modules/, .git/) │
│   └── conversations/ │  │   • Desktop Bridge: chạy agy CLI,   │
└──────────────────────┘  │     git diff, build gradlew/npm     │
                          └─────────────────────────────────────┘
```

---

## 1. Phía PC — Windows Sync Agent & Desktop Bridge (`pc-agent/`)

### Tính năng
- **Tự động phát hiện dự án cũ & mới** trong các thư mục theo dõi (`watchRoots`, mặc định `D:\Antigravity all APP`).
- **Đồng bộ 2 chiều Google Drive** sử dụng mã băm MD5 và sao lưu xung đột (`.antigravity-conflict-backup/`) để không bao giờ mất dữ liệu khi sửa ngoại tuyến ở cả 2 phía.
- **Lọc sạch thư mục rác / build**: bỏ qua `build/`, `.gradle/`, `node_modules/`, `.git/`, `.dart_tool/`, `dist/`, `.next/`, `__pycache__/`, `.venv/`, `target/`, `*.apk`, `*.jar`, `*.class`, `*.exe`, `*.dll`, các quy tắc trong `.gitignore` / `.antigravityignore` và tệp quá 10 MB.
- **Desktop Bridge tùy chọn (LAN & Tailscale)**: chạy lệnh `agy` CLI trực tiếp, xem `git diff`, chạy lệnh build (`gradlew`, `npm`, `flutter`), và tạo **mã QR ghép đôi nhanh** tại `http://localhost:4810/setup`.

### Cách chạy trên Windows
```powershell
cd "d:\Antigravity all APP\Antigravity Remote\pc-agent"
npm install
npm start
```
Sau đó mở trình duyệt tới **`http://localhost:4810/setup`** để:
1. Nhập **Google OAuth Client ID** (tạo miễn phí trên Google Cloud Console > APIs & Services > Credentials > OAuth Client ID kiểu *Desktop App*, bật *Google Drive API*).
2. (Tùy chọn) Nhập **Gemini API Key** để nhúng vào mã QR ghép đôi cho Android.
3. Nhấn **Đăng nhập Google Drive** và **Đồng bộ ngay**.
4. Quét **Mã QR** hiển thị trên màn hình bằng app Android 8+!

### Cài đặt chạy ngầm tự khởi động cùng Windows
```powershell
cd "d:\Antigravity all APP\Antigravity Remote\pc-agent"
.\scripts\install-startup.ps1
```
Để gỡ bỏ chạy ngầm:
```powershell
.\scripts\uninstall-startup.ps1
```

---

## 2. Phía Android 8.0+ (`android-app/`)

### Tính năng nổi bật (tương thích từ Android 8.0 / API 26 đến Android 16)
- **Đăng nhập với tài khoản Google (Account Chooser):** Mở trực tiếp trang chọn tài khoản `accounts.google.com` qua Chrome Custom Tabs (hiển thị sẵn danh sách tài khoản Google trên máy, chọn 1 chạm không cần nhập lại mật khẩu), hỗ trợ cả **Google OAuth 2.0 PKCE Loopback** (dùng chung 1 Desktop Client ID với PC không cần SHA-1) lẫn **Android Account Picker** trên máy.
- **Giao diện Native Material 3 giống Antigravity Mobile:** chủ đề AMOLED Dark / Light / System, biểu tượng Antigravity 3 phong cách (Full color, Zenith, Graphite), thanh chọn **Thiết bị** (`Tất cả thiết bị`, `Cloud · Google Drive`, các PC `Trực tuyến / Ngoại tuyến`), lọc `Cần bạn duyệt`, nhóm theo Trạng thái hoặc Dự án.
- **Adaptive Split View (600dp+)**: tự động chia 2 khung có thanh kéo điều chỉnh độ rộng trên máy tính bảng và điện thoại gập.
- **Làm việc Cloud-First khi tắt PC**:
  - Kết nối trực tiếp **Google Drive REST API v3** (OAuth 2.0 PKCE qua Chrome Custom Tabs).
  - Trình duyệt **Tệp & Trình soạn thảo code** tích hợp sẵn (lưu cục bộ + **Lưu & Đẩy Drive**).
  - **Cloud AI Agent (Gemini 2.5 Flash / Pro)** với bộ công cụ thật (`list_files`, `read_file`, `search_code`, `write_file`, `edit_file`, `delete_file`, `sync_to_drive`, `ask_user`), thẻ **Cho phép / Từ chối** kèm diff xem trước, danh sách bước tiến độ (`3/5 bước`), gợi ý `@tệp` và `/lệnh`, nhập giọng nói.
  - **Review Changes** xem unified diff (`+` xanh / `-` đỏ) ngay cả khi ngoại tuyến và đẩy thẳng lên Google Drive.
  - **Live Preview (`Preview / Code`)** hiển thị HTML/SVG tương tác trong WebView sandbox.
- **Tích hợp hệ thống Android 8+**:
  - Kênh thông báo riêng `Cần bạn duyệt` (ẩn nội dung nhạy cảm trên màn hình khóa + **Trả lời nhanh trực tiếp từ thanh thông báo**) và `Tác vụ hoàn tất`.
  - **Khóa sinh trắc học / màn hình** (`BiometricPrompt`) bảo vệ kết nối Desktop Bridge.
  - **Quét QR ngoại tuyến** (CameraX + ZXing, không phụ thuộc Google Play Services).
  - **Quick Settings Tile** (`Tác vụ mới`), **Launcher Shortcuts**, **Share Sheet** và **Ask Antigravity** khi bôi đen văn bản.

### Cập nhật trực tiếp trong ứng dụng (In-App Self-Update qua GitHub Releases)
- Ứng dụng Android 8+ tự động kiểm tra bản phát hành mới nhất từ **`https://github.com/doanlongarx/antigravity-control/releases/latest`** khi khởi động (hoặc kiểm tra thủ công tại **Cài đặt > 5. Cập nhật trực tiếp trong ứng dụng**).
- Khi có bản mới, banner cập nhật xuất hiện ngay trên trang chủ; nhấn **Tải & Cài đặt** để tải file `.apk` với thanh tiến trình thực tế và cài đặt trực tiếp qua `FileProvider` + quyền `REQUEST_INSTALL_PACKAGES` (tương thích Android 8.0–16).
- **Phát hành bản cập nhật mới tự động qua GitHub Actions:**
  1. Tăng `versionCode` và `versionName` trong `android-app/app/build.gradle.kts`.
  2. Commit và đẩy tag mới (ví dụ `git tag v1.0.1 && git push origin v1.0.1`).
  3. GitHub Actions (`.github/workflows/android-release.yml`) sẽ tự động chạy test, build APK và đăng Release mới kèm file `.apk` để mọi thiết bị Android 8+ cập nhật ngay trong app.

### Build file APK
File APK Debug đã được biên dịch tại:
`android-app/app/build/outputs/apk/debug/app-debug.apk`

Để tự build lại bất cứ lúc nào:
```powershell
cd "d:\Antigravity all APP\Antigravity Remote\android-app"
.\gradlew.bat assembleDebug testDebugUnitTest
```
