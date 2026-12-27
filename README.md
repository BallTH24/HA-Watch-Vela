# HA Watch Vela (`com.novalab.hawatch`)

โปรเจกต์ควบคุม **Home Assistant** บน **Xiaomi Watch S4** (466×466, Vela QuickApp) ผ่าน **Android Companion Bridge** โดยเกาะท่อ XMS ของ **Mi Fitness** (`com.xiaomi.wearable`) — ไม่ยิงเน็ตตรงจากนาฬิกา และไม่ต้องปิด Mi Fitness

## โครงสร้างโปรเจกต์

- `watch/` — Vela QuickApp (สไตล์ Xiaomi Home / Smart Hub พื้น `#000000` การ์ด `#242428` มุมมน, 6 micro-pages: `index` (2×2 circular Hub grid / card list เมื่อ > 4 อุปกรณ์), `climate`, `fan`, `purifier`, `vacuum`, `sync` + `app.ux` singleton runtime, เหลือ `glow_push.png` เฉพาะหน้า `sync`/empty state, QuickJS bytecode `.jsc`)
- `android/` — Kotlin + Jetpack Compose Material 3 Dark Companion App (`XiaomiXmsClient`, `HaConfigStore`, `HaApiClient`, `HaBridgeHandler` พร้อมรองรับ `purifier` + optional `room` + optional `pm25SensorId`, optional `BridgeForegroundService`)
- `scripts/gen-shared-signing.sh` — สร้าง RSA-2048 ชุดเดียวสำหรับเซ็นทั้ง `.rpk` (PEM) และ `.apk` (PKCS12) พร้อมเทียบ SHA-1 DER
- `scripts/gen-assets.py` — สร้าง `glow_menu.png`, `glow_push.png` (480×480 lossless RGB ไม่มี noise/alpha), `chevron_right.png` (28px), ไอคอนอุปกรณ์ (48px), `icon.png` (192px)
- `scripts/verify-artifacts.sh` — ตรวจสอบ `.rpk` (`.jsc`, singleton size, PNG mode/total) และ `.apk` (single signer + SHA-1 ตรงกัน 100%)
- `sign/` & `watch/sign/` — **[gitignored]** คีย์และ `signing.env` ที่สร้างในเครื่องเท่านั้น

## ขั้นตอน Build

```bash
# 1) สร้างคีย์ชุดเดียว (ทำครั้งเดียว หรือใส่ --force เมื่อต้องการหมุนคีย์)
./scripts/gen-shared-signing.sh

# 2) สร้างไฟล์ภาพ OLED aurora และไอคอน
python3 ./scripts/gen-assets.py

# 3) Build ฝั่งนาฬิกา (.rpk release พร้อม .jsc bytecode)
cd watch && npm install && npm run release && cd ..

# 4) Build ฝั่ง Android (debug + release APK)
cd android
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export GRADLE_USER_HOME="/Volumes/UGREEN M.2/Dev/.gradle"
./gradlew assembleDebug assembleRelease
cd ..

# 5) ตรวจสอบไฟล์ output ทั้งหมด + ลายเซ็นตรงกัน
./scripts/verify-artifacts.sh
```

## ความปลอดภัยและ Cleartext HTTP (LAN / Tailscale)

- **ห้าม hardcode** HA Base URL หรือ Long-Lived Access Token ในโค้ด, git หรือ `.rpk`
- Token ฝั่ง Android เข้ารหัสด้วย **Android Keystore AES-256-GCM** (เก็บ IV คู่ ciphertext, ไม่ใช้ `EncryptedSharedPreferences` ที่ deprecated)
- บังคับ Allowlist ทั้ง `allowedEntities` และ `allowedServices` (`climate.*`, `fan.*`, `vacuum.*`, `light.toggle`, `switch.toggle`) และ clamp ช่วงค่าพารามิเตอร์ (`temperature` 16–30°C, `percentage` 0–100%) ก่อนยิง `POST /api/services/<domain>/<service>`
- **Release build (`src/main/res/xml/network_security_config.xml`)**: `cleartextTrafficPermitted="false"` (บังคับ HTTPS เท่านั้น แนะนำเปิด **Tailscale Serve** บน RDK X5)
- **Debug build (`src/debug/res/xml/network_security_config.xml`)**: เปิด cleartext เพื่อให้ทดสอบ `http://192.168.x.x:8123` / `http://100.x.y.z:8123` ได้ โดยใน `HaApiClient` ยังตรวจซ้ำ 2 ชั้นคือ (a) ต้องเปิด toggle อนุญาต HTTP ใน UI และ (b) host ต้องอยู่ใน RFC1918 / `100.64.0.0/10` / `*.ts.net` / `*.local` / loopback เท่านั้น (ไม่อนุญาต public HTTP)

## ข้อควรทราบจาก Mi Fitness Global 3.60.0i XMS

- `<queries><package android:name="com.xiaomi.wearable" /></queries>` ใน `AndroidManifest.xml`
- Service action `com.xiaomi.wearable.XMS_WEARABLE_SERVICE`, AIDL `com.xiaomi.xms.wearable.IWearableInterface`
- `Permission.DEVICE_MANAGER` ใช้ wire string `"data_manager"` (ไม่ใช่ `"device_manager"`), `NOTIFY` ใช้ `"notify"`
- `tx = 14` (`registerServiceConnected`) เป็น `oneway` (`FLAG_ONEWAY`, ไม่อ่าน exception)
- Callback ของ `INotifyCallback` (`tx = 15`) และ `IWatchAppStatusCallback` (`tx = 17/18`) ยิงกลับมาที่ **`tx = 2`**
- Mi Fitness เทียบ raw 20-byte SHA-1 ของ `signatures[0]` และต้องมี `signatures.size == 1`

## Phase 2 Roadmap (Stub พร้อมแล้ว)

เตรียม `CameraSnapshotContract` / `CameraSnapshotProvider` (Android) และ `CAM_PROTO` (`watch/src/common/protocol.js`) สำหรับดึงภาพ CCTV/Hikvision/RTSP ผ่าน HA `camera_proxy` ย่อขนาด ≤ 240×240, JPEG ≤ 48 KB, Base64 chunk ≤ 2,400 chars (ยังไม่เปิดใช้งานใน UI ของ v1)
