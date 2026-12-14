# QuickDrop v1.1 (Android LAN File Sharing + QR + LAN Scan)

## Tinh nang moi
- Hien thi ma QR truc tiep tren app (cham vao ma QR de phong to) de iPhone/PC quet mo nhanh tren Safari, khong can go IP:port.
- Tu dong quet toan bo mang cuc bo (/24 LAN Subnet Scan) ket hop mDNS de tim thay may Android dang mo QuickDrop ngay ca khi router chan mDNS.

## Build APK tren GitHub Actions
1. Giai nen file ZIP va day de toan bo file len repository GitHub cua ban.
2. Vao tab **Actions** -> cho workflow **Build QuickDrop APK** chay xong (khoang 2 phut).
3. Tai artifact **QuickDrop-APK** -> giai nen lay `app-debug.apk` cai len may Android.
