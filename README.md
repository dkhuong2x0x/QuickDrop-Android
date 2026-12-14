# QuickDrop (Android LAN File Sharing)

## Cách 1: Tự động build file .apk trên GitHub (không cần cài Android Studio)
1. Tạo một repository mới trên GitHub (Public hoặc Private đều được).
2. Giải nén file ZIP này và tải toàn bộ thư mục/file lên repository đó (bao gồm cả thư mục ẩn `.github/workflows/build-apk.yml`).
3. Vào tab **Actions** trên GitHub → chọn workflow **Build QuickDrop APK** (chờ khoảng 2–3 phút để build xong).
4. Kéo xuống mục **Artifacts** → tải **QuickDrop-APK** về, giải nén lấy file `app-debug.apk` cài thẳng lên điện thoại Android.

## Cách 2: Build trên máy tính bằng Android Studio
1. Giải nén file ZIP.
2. Mở Android Studio → **Open** → chọn thư mục vừa giải nén → chờ Gradle sync xong.
3. Chọn menu **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. File APK nằm tại: `app/build/outputs/apk/debug/app-debug.apk`.
