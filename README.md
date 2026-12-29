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

## 1. Phía PC — Ứng dụng Windows **Antigravity Control Support** (`windows-app/` + `pc-agent/`)

Ứng dụng cài đặt trực tiếp trên Windows (**`Antigravity-Control-Support-Setup-v1.14.1.exe`**) tích hợp trọn bộ lõi đồng bộ `pc-agent/` kèm giao diện đồ họa, đăng nhập chuẩn **Sign in with Google — OAuth 2.0 / OpenID Connect (OIDC)**, **Google Drive Changes API (7s) + Sync Lock + Pull-First + `registry.json` + Cloud Command Queue (`commands/`)**, **Đồng bộ 2 chiều thời gian thực Mô hình & Chế độ (PC ↔ Android · Protocol v11)**, chạy ngầm ở **khay hệ thống (System Tray)**, tự khởi động cùng Windows và **tự cập nhật song song với bản Android APK** qua GitHub Releases.

### Tính năng
- **Tự động phát hiện dự án cũ & mới** trong các thư mục theo dõi (`watchRoots`, mặc định `D:\Antigravity all APP`), chọn thêm thư mục trực tiếp bằng cửa sổ Windows.
- **Đồng bộ 2 chiều Google Drive** sử dụng mã băm MD5 và sao lưu xung đột (`.antigravity-conflict-backup/`) để không bao giờ mất dữ liệu khi sửa ngoại tuyến ở cả 2 phía.
- **Lọc sạch thư mục rác / build**: bỏ qua `build/`, `.gradle/`, `node_modules/`, `.git/`, `.dart_tool/`, `dist/`, `.next/`, `__pycache__/`, `.venv/`, `target/`, `*.apk`, `*.jar`, `*.class`, `*.exe`, `*.dll`, các quy tắc trong `.gitignore` / `.antigravityignore` và tệp quá 10 MB.
- **Desktop Bridge tùy chọn (LAN & Tailscale)**: chạy lệnh `agy` CLI trực tiếp, xem `git diff`, chạy lệnh build (`gradlew`, `npm`, `flutter`), và tạo **mã QR ghép đôi nhanh** ngay trong ứng dụng Windows (và tại `http://localhost:4810/setup`).
- **Tích hợp đầy đủ Antigravity Quota (Đa tài khoản):**
  - **Windows (`Antigravity Control Support`):** Phiên độc lập riêng cho từng tài khoản Google (không cần Chrome/Cốc Cốc/Extension), tự đọc `agy usage --json` + tự làm mới ngầm định kỳ, **icon vòng tròn động ở khay hệ thống** theo `%` Gemini còn lại, **popup khay hệ thống** (bật/tắt `Tự hiện khi rê chuột`, `Khởi động cùng Windows`, `+ Thêm tài khoản`, `Làm mới`), tự đồng bộ `quota/accounts.json` lên Google Drive và giữ tương thích cổng `47821`/`47822`.
  - **Android 8+ (`Antigravity Control`):** Màn hình **⚡ Antigravity Quota** đầy đủ 3 tab (**Hạn mức**, **Đồng bộ PC / Tự tìm Laptop** quét cổng `4810` & `47822` + kéo từ Google Drive khi tắt PC, **Đăng nhập Web độc lập**), kèm **Widget màn hình chính** và **Ghim thanh thông báo** có nút Làm mới trực tiếp.
- **Danh mục Mô hình AI chuẩn & Tự động cập nhật (Protocol v4):**
  - Cập nhật đúng toàn bộ mô hình Antigravity hiện tại: **Gemini Neon** (`Low / Medium / High / Extra High`, New), **Gemini Carbon**, **Gemini Helium** (New), **Gemini Hydrogen**, **Orchestrator (Gemini Neon & Carbon)**, **Claude Opus 5.5**, **Claude Sonnet 5.5**.
  - **Luôn tự động cập nhật mô hình mới khi Google ra mắt/thay đổi** từ nhiều nguồn đồng thời: `agy models` trên PC → `GET /api/models/catalog` + Google Drive `models/catalog.json` → `https://antigravity.google/api/releases.json` & `docs/models.md` → `https://generativelanguage.googleapis.com/v1beta/models`.
- **Đăng nhập bằng Google chuẩn OAuth 2.0 / OpenID Connect (OIDC):** Hỗ trợ đầy đủ PKCE S256, `state`, OIDC `nonce`, xác thực JWT `id_token`, tự động nhập tệp `client_secret_*.json` từ Google Cloud Console, tự động quay lại ứng dụng sau khi xác thực qua loopback RFC 8252 và thu hồi token khi đăng xuất.
- **Tự cập nhật song song (Parallel Auto-Update):** Tự kiểm tra bản phát hành mới trên `doanlongarx/antigravity-control` (Protocol v11) và tải/cài đặt trực tiếp bộ cài `.exe` mới nhất song song cùng bản APK trên Android.

### Cài đặt trên Windows (Khuyên dùng)
1. Tải và chạy **`Antigravity-Control-Support-Setup-v1.14.1.exe`** từ [GitHub Releases](https://github.com/doanlongarx/antigravity-control/releases/latest) (hoặc `windows-app/dist/`).
2. Mở **Antigravity Control Support** → tab **Tài khoản Google (OIDC)** → nhập Desktop OAuth Client ID (hoặc bấm **Nhập file JSON từ Google Cloud**) → nhấn **Đăng nhập bằng Google** để xác thực OIDC & bật đồng bộ Google Drive 2 chiều.
3. Chuyển sang tab **Ghép đôi Android (QR)** và quét mã bằng ứng dụng **Antigravity Control** trên Android 8+.

### Hoặc chạy chế độ dòng lệnh thuần (`pc-agent/`)
```powershell
cd "d:\Antigravity all APP\Antigravity Remote\pc-agent"
npm install
npm start
```
Cài chạy ngầm bằng Task Scheduler (nếu dùng bản CLI): `.\scripts\install-startup.ps1` / gỡ bỏ: `.\scripts\uninstall-startup.ps1`.

---

## 2. Phía Android 8.0+ (`android-app/`)

### Tính năng nổi bật (tương thích từ Android 8.0 / API 26 đến Android 16)
- **Đăng nhập với tài khoản Google (Account Chooser):** Mở trực tiếp trang chọn tài khoản `accounts.google.com` qua Chrome Custom Tabs (hiển thị sẵn danh sách tài khoản Google trên máy, chọn 1 chạm không cần nhập lại mật khẩu), hỗ trợ cả **Google OAuth 2.0 PKCE Loopback** (dùng chung 1 Desktop Client ID với PC không cần SHA-1) lẫn **Android Account Picker** trên máy.
- **Đồng bộ 2 chiều Mô hình, Chế độ & Hiển thị chuẩn 1:1 Antigravity Desktop (`Protocol v11`):**
  - Mọi thao tác chuyển **Model** (`Gemini Neon / Carbon / Helium / Hydrogen / Orchestrator / Claude 5.5`), **Thinking Effort** (`Low / Medium / High / Extra High`), chế độ duyệt (**Turbo / Review**) hay đổi **Dự án** đều tự động đồng bộ 2 chiều tức thì giữa PC và Android qua WebSocket (LAN / Internet Tunnel) và dự phòng Google Drive `live_sessions/prefs.json`.
  - **Hiển thị toàn văn, màu sắc & bố cục chuẩn Antigravity Desktop:** bảng màu nền Obsidian (`#0D0E12`), thẻ mã inline màu hổ phách (`#E8A87C`), liên kết `[tệp](file:///...)` hiển thị dạng thẻ badge xanh gọn gàng, URL bấm mở trực tiếp, bảng Markdown cuộn ngang, khối code tô màu cú pháp có nút sao chép 1 chạm, và thanh Review Diff `+xanh / -đỏ`.
- **Điều khiển & Đồng bộ thời gian thực qua Internet toàn cầu (kế thừa DUO + Windows RDP · Protocol v10):**
  - Tự động mở đường hầm mã hóa **Cloudflare HTTPS/WSS (`--protocol http2`)** miễn phí xuyên 4G/5G/NAT/Firewall (tận dụng ngay `cloudflared.exe` của DUO hoặc tự tải 1 lần) kèm Watchdog tự nối lại và chế độ **Keep-Awake** giữ máy tính ở nhà không ngủ + kiểm tra/bật nhanh **Windows RDP (:3389)**.
  - Trên Android 8+, tự động chuyển mạch thông minh **3 tầng**: **LAN (< 5ms)** → **Tailscale VPN** → **🌐 Internet toàn cầu (`wss://*.trycloudflare.com`)** → dự phòng **Cloud · Google Drive** khi tắt PC. Hỗ trợ **duyệt xác nhận 2 chiều (`Cho phép / Luôn cho phép / Từ chối / Trả lời câu hỏi`)** thời gian thực với `agy.exe` từ bất kỳ đâu trên thế giới!
- **Đồng bộ thời gian thực 2 chiều với Antigravity gốc trên PC (`Live Mirror` · Protocol v8):**
  - Theo dõi trực tiếp tiến trình chạy của **Antigravity Desktop nguyên bản trên Windows** (`~/.gemini/antigravity/brain/`) và phát trực tiếp sang điện thoại qua **LAN/Tailscale WebSocket (< 0.5s)** lẫn **Google Drive `live_sessions/` (4G mọi nơi)**, đồng thời đồng bộ ngược hội thoại từ Android về tab **Live Mirror** trên Windows.
  - **Hiển thị chuẩn 1:1 Google Antigravity Desktop:** thẻ danh sách bước viền mảnh có biểu tượng 4 chấm động **`∷`** cho bước đang chạy, dòng hoạt động thu gọn (`Ran ... >`, `Edited ... >`, `Analyzed ... >`) nhấn để mở rộng chi tiết, và dòng trạng thái Focus trực tiếp kèm bộ đếm thời gian (`2m 18s ›`).
- **Giao diện Native Material 3 chuẩn Antigravity nguyên bản (Desktop & Mobile):**
  - **Khung nhập liệu (Composer) nguyên bản Antigravity:** thanh đính kèm ảnh/tệp có nút xóa `×` ngay phía trên ô gõ lệnh, thanh công cụ gọn bên trong khung gồm nút `+` (**Add Context**: `Files`, `Folder`, `Mentions`, `Actions`, `Browser`, `Drive`), chọn **Model + Thinking Effort** (kèm `View Usage >` & gói Quota), **Chế độ duyệt** (`Turbo` / `Review`), **Giọng nói** và nút gửi tròn xanh `→`.
  - **Tương tác lệnh đầy đủ:** ấn giữ bằng tay trực tiếp trên bất kỳ câu lệnh hay câu trả lời nào để bôi đen & sao chép từng từ/cụm từ đơn lẻ; nút **Copy** toàn bộ lệnh, **Sửa lại (`Undo to this point`)** để quay lại chỉnh sửa & gửi lại, và **Chạy lại (Regenerate)** / **Review** diff ngay trong luồng chat kèm thẻ danh sách bước tiến độ viền mảnh.
  - Chủ đề AMOLED Dark / Light / System, biểu tượng Antigravity 3 phong cách (Full color, Zenith, Graphite), thanh chọn **Thiết bị** (`Tất cả thiết bị`, `Cloud · Google Drive`, các PC `Trực tuyến / Ngoại tuyến`), lọc `Cần bạn duyệt`, nhóm theo Trạng thái hoặc Dự án.
- **Adaptive Split View (600dp+)**: tự động chia 2 khung có thanh kéo điều chỉnh độ rộng trên máy tính bảng và điện thoại gập.
- **Kiến trúc Cloud-First Siêu nhẹ (Tiết kiệm > 90% bộ nhớ Android, tận dụng tối đa Google Drive):**
  - **Cây thư mục ảo từ Google Drive:** Toàn bộ mã nguồn 10+ dự án lưu chính trên Google Drive; điện thoại chỉ lưu chỉ mục metadata nhẹ (< 500 KB) và **stream tải từng tệp theo yêu cầu** khi bạn mở hoặc AI đọc/tìm kiếm (`fullText` search trực tiếp trên Drive API).
  - **Copy-on-Write Snapshots:** Không nhân đôi tệp sạch sang `snapshots/` (0 byte cho tệp chưa sửa — chỉ tạo bản sao gốc đúng lúc bạn/AI sửa và xóa ngay sau khi đẩy lên Drive).
  - **Giới hạn LRU Cache tự dọn (mặc định 15 MB) + Tự xóa APK cập nhật cũ + Mục Quản lý bộ nhớ** trong Cài đặt (`10/15/30/50 MB` + nút dọn 1 chạm giữ an toàn 100% file chưa đẩy Drive).
- **Làm việc Cloud-First khi tắt PC**:
  - Kết nối trực tiếp **Google Drive REST API v3** (OAuth 2.0 PKCE qua Chrome Custom Tabs).
  - Trình duyệt **Tệp & Trình soạn thảo code** tích hợp sẵn (lưu cục bộ + **Lưu & Đẩy Drive**).
  - **Cloud AI Agent & Tự động cập nhật Mô hình** hỗ trợ đầy đủ **Gemini Neon / Carbon / Helium / Hydrogen, Orchestrator, Claude Opus/Sonnet 5.5** kèm bảng chọn **Model + Thinking effort** có nút `↻` làm mới trực tiếp và bộ công cụ thật (`list_files`, `read_file`, `search_code`, `write_file`, `edit_file`, `delete_file`, `sync_to_drive`, `ask_user`), thẻ **Cho phép / Từ chối** kèm diff xem trước, danh sách bước tiến độ (`3/5 bước`), gợi ý `@tệp` và `/lệnh`, nhập giọng nói.
  - **Review Changes, Xử lý xung đột + AI Merge & GitHub Mobile DevOps:** xem unified diff (`+` xanh / `-` đỏ) ngay cả khi ngoại tuyến, xử lý xung đột 2 phía (**Giữ Android / Giữ PC / AI Gộp**), **Commit & Push trực tiếp lên GitHub** qua REST API khi tắt PC và theo dõi tiến độ build **GitHub Actions CI/CD & Releases** ngay trong ứng dụng.
  - **Hàng đợi lệnh Cloud Command Queue (4G):** gửi lệnh `agy` CLI hoặc build qua Google Drive `commands/` khi ra ngoài dùng 4G (không cần LAN/Tailscale), PC ở nhà tự nhận qua Changes API sau ~7 giây và trả log kết quả về điện thoại.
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
