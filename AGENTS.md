# AGENTS.md — `android/PrismViewer` (PrismViewer)

> Áp dụng cho **PrismViewer** (`applicationId = "com.btr.prismviewer"`, hiện `v1.0.0` / `versionCode = 1`). Git submodule trỏ fork `BTRibbon/PrismViewer` (nhánh `prism-custom`, upstream `mokshablr/gander`, MIT). Đọc kèm [AGENTS.md gốc](../../AGENTS.md).

## Kiến trúc & Quy định Riêng
- **Zero-permission offline viewer**: Gradle task `checkDebugPermissions` / `checkReleasePermissions` chặn mọi `<uses-permission>` và component `android:exported="true"` ngoài danh sách cho phép (`MainActivity`, `ViewerActivity`). `<queries>` (cho Samsung Notes & `VIEW */*`) không thêm quyền.
- **Namespace nội bộ giữ nguyên** `com.arjun.gander` để dễ merge upstream từ `mokshablr/gander`; chỉ đổi `applicationId = "com.btr.prismviewer"`.
- **JDK & SDK**: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`, Gradle `8.14.8`, JDK 17. Cần `-Djavax.net.ssl.trustStoreType=Windows-ROOT` (`gradle.properties` + `JAVA_TOOL_OPTIONS` khi gọi wrapper).
- **Signing release**: Dùng `signingConfigs.getByName("debug")` khi không có `keystore/gander.jks` (đồng bộ với các app khác trong monorepo).
- **Tùy chỉnh PrismViewer chính**:
  - `SamsungNotesBridge.kt` + `android/print/PrintToPdfHelper.java`: Nút **Continue in Samsung Notes** (copy qua `cacheDir/samsung_notes/` + `FileProvider`; tự động xuất PDF từ WebView cho `DOCX/PROSE/XLSX/PPTX/MD/HTML/TEXT` để ghi chú S-Pen).
  - `BinaryInspector.kt` + `assets/viewer/binary.html` & `binary.js`: Universal Binary/Hex Inspector (nhận diện magic bytes, SHA-256 streaming cap 32 MB qua `/inspect`, đọc phân trang 4 KB HTTP `Range` không tốn RAM).
  - `AndroidManifest.xml`: Catch-all `ACTION_VIEW` (`content://`, `*/*`) và `ACTION_SEND` (`*/*`) để nhận mọi file từ Messenger, Zalo, Telegram, My Files, PrismFiles.
  - Bảng màu OLED Dark/Light + icon lăng kính (`colors.xml`, `values-night/colors.xml`, `app.css`, `xlsx.html`, `pdf.html`).
