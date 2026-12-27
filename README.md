# HA Watch Vela (`com.novalab.hawatch`)

> **สถานะ: Beta (`v1.0.13`, `versionCode: 12`)** — แอป **HA Watch** สำหรับควบคุม **Home Assistant** บนนาฬิกา Xiaomi ที่รัน **HyperOS / Vela QuickApp (`.rpk`)** ผ่านแอปคู่บนมือถือ **Android** โดยเกาะท่อ XMS ของ **Mi Fitness** (`com.xiaomi.wearable`) — ไม่เรียกเน็ตตรงจากนาฬิกา และไม่ต้องปิด Mi Fitness

---

## ภาพรวมและความสามารถ (Overview & Features)

- **เชื่อมต่อผ่าน Mi Fitness XMS Bridge**: นาฬิกาสื่อสารกับแอปคู่บน Android ผ่าน `@system.interconnect` (`c=20, d=8/9`) ไม่ต้องเปิด Wi-Fi/เน็ตตรงจากนาฬิกา
- **ตั้งค่า Home Assistant ด้วยตัวเอง**: ผู้ใช้กรอก **HA Base URL** และ **Long-Lived Access Token** ของตัวเองผ่านแอปมือถือ (ไม่มีการ hardcode ลงโค้ดหรือ `.rpk`)
- **หน้าหลักสไตล์ Xiaomi Smart Hub**: พื้นดำ `#000000` วงกลมไอคอนสีเทาเข้มเป็นกลาง `#28282b` สลับกริด **2×2** (1–4 อุปกรณ์) และ **3 คอลัมน์** (5+ อุปกรณ์) พร้อมจุดสถานะสีเขียว `#00d66c` เฉพาะอุปกรณ์ที่เปิดอยู่ และป้าย badge อัตโนมัติเมื่อมีไอคอนประเภทเดียวกันซ้ำกัน (เช่น เครื่องลดความชื้น 2 ตัว)
- **หน้าควบคุมอุปกรณ์ที่มีอยู่จริงในโค้ดปัจจุบัน**:
  - **เครื่องปรับอากาศ (`climate`)** — เปิด/ปิด, ปรับอุณหภูมิ `−/+`, แถบระดับเรียบ, เลือกโหมด `Cool / Dry / Fan / Off`
  - **พัดลม (`fan`)** — เปิด/ปิด, ปรับความเร็วเป็นขั้นตาม `percentage_step`, เลือกโหมด `ลมตรง / ธรรมชาติ`
  - **เครื่องฟอกอากาศ (`purifier`)** — เปิด/ปิด, แสดงค่า PM2.5 *(เมื่อตั้งค่า `pm25SensorId` หรือมี attribute `pm25`/`pm2_5`)*, เลือกโหมด `Auto / Sleep / Fav`
  - **เครื่องลดความชื้น (`dehumidifier`)** — แยกไอคอนเฉพาะ (`ic_dehumidifier.png`) และสั่งสลับเปิด/ปิดเร็วผ่านโดเมน `switch`
  - **หุ่นยนต์ดูดฝุ่น (`vacuum`)** — แสดงแบตเตอรี่และสถานะ, ปุ่ม `เริ่มดูด / พัก / กลับแท่น` พร้อมไฮไลต์ตามสถานะจริง
  - **สวิตช์ / ไฟ (`switch`, `light`)** — แตะเปิด/ปิด (toggle) ได้ทันทีจากหน้ากริด
  - **หน้าเชื่อมต่อ (`sync`)** — ดูสถานะ Bridge, Latency, เวลาซิงก์ล่าสุด, ปุ่มดึงสถานะใหม่ และรหัสวินิจฉัย XMS
- **QuickJS Bytecode (`.jsc`)**: รวบ singleton runtime ไว้ที่ `watch/src/app.ux` และ build ด้วย `--enable-jsc --drop-console true` เพื่อความลื่นและลดการใช้หน่วยความจำบนนาฬิกา

### ข้อมูลจาก `watch/src/manifest.json`

| ฟิลด์ | ค่าปัจจุบัน |
| :--- | :--- |
| `package` | `com.novalab.hawatch` |
| `versionName` / `versionCode` | `1.0.13` / `12` |
| `deviceTypeList` | `["watch"]` |
| `designWidth` | `480` |
| `minPlatformVersion` | `1200` |
| `features` | `system.router`, `system.storage`, `system.interconnect`, `system.prompt`, `system.vibrator` |

---

## ตารางรุ่นที่รองรับ (Compatibility — Beta)

| อุปกรณ์ | สถานะ | หมายเหตุ |
| :--- | :--- | :--- |
| **Xiaomi Watch S4 (`o62`, 466×466)** | **Tested** | ทดสอบจริงแล้ว ทั้งการซิงก์และสั่งงานอุปกรณ์ (อ้างอิง `designWidth: 480`, `minPlatformVersion: 1200` ใน `manifest.json`) |
| **Xiaomi Watch S3** และนาฬิกาจอกลม 466×466 รุ่นอื่นที่รัน Vela QuickApp | **Untested** | คาดว่าสัดส่วนจอน่าจะเข้ากันได้ แต่ยังไม่ได้ทดสอบจริง พฤติกรรมเฟิร์มแวร์, `system.interconnect` และการ sideload อาจต่างกันตามรุ่นหรือภูมิภาค |
| **Redmi Watch 4 / 5** และ **Smart Band 8 Pro / 9 Pro** (จอสี่เหลี่ยม, ~336×480 สำหรับรุ่น Pro) | **Planned / Needs layout override** | UI ปัจจุบันเว้นระยะขอบเผื่อจอกลมไว้ และรุ่น Lite/Active บางรุ่นอาจไม่รองรับ QuickApp |
| **Smart Band 9 / 10** (จอแคบยาว, ~192×490) | **Not yet supported** | เลย์เอาต์การ์ด/กริดปัจจุบันกว้างเกินไป และต้องตรวจความเข้ากันได้ของ `minPlatformVersion` กับ `system.interconnect` เพิ่มเติม |
| **Xiaomi Watch 2 / 2 Pro** และนาฬิกา Wear OS รุ่นอื่น | **Unsupported** | ไม่รองรับไฟล์ `.rpk` (Vela QuickApp) |

> **หมายเหตุฝั่งมือถือ (Android Companion):** รองรับมือถือ Android ที่ติดตั้ง **Mi Fitness (`com.xiaomi.wearable`)** และจับคู่กับนาฬิกาที่รองรับได้ แนะนำให้ตั้งค่าการจัดการแบตเตอรี่ของระบบไม่ให้ปิดการทำงานเบื้องหลังของทั้ง **HA Watch Bridge** และ **Mi Fitness**

---

## ข้อกำหนดและวิธีติดตั้ง (Installation — Beta)

### ดาวน์โหลด
- ไฟล์ติดตั้งเวอร์ชัน Beta: <https://github.com/BallTH24/HA-Watch-Vela/releases>
- ใช้คู่ไฟล์จาก **Release เดียวกันเท่านั้น**: **`app-release.apk`** (ฝั่ง Android) และ **`com.novalab.hawatch.release.1.0.13.rpk`** (ฝั่งนาฬิกา)

> หมายเหตุ: เลขเวอร์ชันฝั่งนาฬิกา (`v1.0.13`) และฝั่ง Android (`v1.0.0`) นับแยกกันคนละชุด

### สิ่งที่ต้องเตรียม
- มือถือ **Android** ที่ติดตั้ง **Mi Fitness (`com.xiaomi.wearable`)** และจับคู่กับนาฬิกาเรียบร้อยแล้ว
- นาฬิกา Xiaomi ที่รัน **HyperOS / Vela** และรองรับการติดตั้ง QuickApp (`.rpk`) — ทดสอบจริงแล้วบน **Xiaomi Watch S4 (`o62`)**
- เครื่องมือ **AstroBox** จากแหล่งต้นทางที่เชื่อถือได้ (รองรับการเชื่อมต่อกับนาฬิการุ่นที่ใช้งาน)
- **Home Assistant Base URL** ที่เป็น **HTTPS** (เช่นผ่าน Tailscale Serve หรือ reverse proxy) และ **Long-Lived Access Token**

> **ข้อควรทราบ:** ไฟล์ **`app-release.apk`** บังคับใช้ HTTPS เท่านั้น (`cleartextTrafficPermitted="false"`) หากกรอก `http://192.168.x.x:8123` ในวง LAN โดยตรงจะไม่สามารถเชื่อมต่อได้

### ขั้นตอนติดตั้ง

1. **ติดตั้งแอปคู่บนมือถือ Android (`app-release.apk`)**
   - ดาวน์โหลดและติดตั้ง **`app-release.apk`** จากหน้า Releases (เนื่องจากเป็นแอปนอก Play Store ระบบอาจขึ้นคำเตือนจาก **Google Play Protect** — ตรวจสอบแหล่งที่มาให้แน่ใจก่อนกดยืนยันติดตั้ง)
   - เปิดแอป **HA Watch Bridge** และตั้งค่าการจัดการแบตเตอรี่ของระบบไม่ให้ปิดการทำงานเบื้องหลังของทั้ง **HA Watch Bridge** และ **Mi Fitness**

2. **ติดตั้งไฟล์ `.rpk` ลงนาฬิกาด้วย AstroBox**
   - เปิด **AstroBox** และเชื่อมต่อกับนาฬิกาตามวิธีที่เวอร์ชันของคุณรองรับ *(ขั้นตอนเชื่อมต่อ เช่น การใช้ Bluetooth หรือ Auth Key อาจต่างกันตามรุ่นนาฬิกา แพลตฟอร์มมือถือ/คอมพิวเตอร์ และเวอร์ชันของ AstroBox)*
   - เลือกเมนูติดตั้งแอป QuickApp / ไฟล์ **`.rpk`** แล้วเลือกไฟล์ **`com.novalab.hawatch.release.1.0.13.rpk`** ที่ดาวน์โหลดมาจาก Release เดียวกัน
   - **ห้ามแก้ไขหรือเซ็นลายเซ็น (re-sign) ไฟล์ `.rpk` ทับ** เพื่อให้ลายเซ็นตรงกับฝั่ง Android (`com.novalab.hawatch`)
   - รอจน AstroBox แจ้งติดตั้งสำเร็จ แล้วตรวจสอบว่ามีไอคอน **HA Watch** ขึ้นบนหน้ารวมแอปของนาฬิกา

3. **ตั้งค่า Home Assistant ในมือถือ**
   - เปิด **HA Watch Bridge** บนมือถือ กรอก **HA Base URL** (HTTPS) และ **Long-Lived Access Token**
   - กด **ดึง Entity** เพื่อโหลดรายการอุปกรณ์ แล้วติ๊กเลือกอุปกรณ์ที่ต้องการอนุญาต (Allowlist) ขึ้นหน้าปัด *(หากต้องการซิงก์ชื่อหรือดูค่า PM2.5 ของเครื่องฟอกอากาศ สามารถตั้งค่าเสริมในรายการอุปกรณ์ได้)*
   - เปิดแอป **Mi Fitness** ทิ้งไว้ให้เชื่อมต่อกับนาฬิกาตามปกติ

4. **ตรวจสอบการเชื่อมต่อบนนาฬิกา**
   - เปิดแอป **HA Watch** บนนาฬิกา
   - แตะปุ่ม **`•••`** มุมขวาบน (หรือแตะบรรทัด **`ซิงก์:`** ด้านล่างหน้า **`HA Hub`**) เพื่อเข้าหน้า **`เชื่อมต่อ`**
   - ตรวจสอบว่าขึ้นสถานะ **`เชื่อมต่อแล้ว`** และแสดงรายการอุปกรณ์ที่เลือกไว้ครบ

### แก้ปัญหาเบื้องต้น
- **`SIGNATURE_VERIFY_FAILED` / เชื่อมต่อ Bridge ไม่ได้:** มักเกิดจากไฟล์ `.apk` และ `.rpk` มาจากคนละเวอร์ชันหรือถูก re-sign ให้ลบและติดตั้งคู่ไฟล์จาก Release เดียวกันใหม่
- **ทดสอบ URL ไม่ผ่านบน `app-release.apk`:** ตรวจสอบว่าใช้ **HTTPS** และไม่มีช่องว่างเกินท้าย URL (Release build ปิดการรับ `http://` เพื่อความปลอดภัย)
- **นาฬิกาไม่อัปเดตสถานะ:** เปิด **Mi Fitness** 1 รอบ ตรวจสอบว่าเปิดสิทธิ์ทำงานเบื้องหลังไว้ทั้ง 2 แอป แล้วกดดึงสถานะใหม่จากหน้า **`เชื่อมต่อ`** บนนาฬิกา

---

## โครงสร้างโปรเจกต์และการรองรับหลายทรงจอ (Architecture / Roadmap)

```text
HA-Watch-Vela/
├── android/                  # Kotlin + Compose Companion App (core กลาง, แชร์ข้ามรุ่นได้)
│   └── ...                   #   XiaomiXmsClient, HaConfigStore, HaApiClient, HaBridgeHandler
├── watch/                    # Vela QuickApp (.rpk)
│   └── src/
│       ├── app.ux            # Singleton runtime (interconnect, cache, timeout) — core กลาง
│       ├── common/
│       │   ├── protocol.js   # โปรโตคอล JSON, chunking, helper แปลงสถานะ — core กลาง
│       │   └── *.png         # ไอคอนอุปกรณ์, glow_push.png (RGB lossless), icon.png (RGBA วงกลม)
│       └── pages/            # UI 6 หน้า: index, climate, fan, purifier, vacuum, sync
└── scripts/
    ├── gen-shared-signing.sh # สร้าง RSA-2048 ชุดเดียวสำหรับเซ็น .rpk (PEM) และ .apk (PKCS12)
    ├── gen-assets.py         # สร้างภาพพื้นหลัง glow_push.png และไอคอนนาฬิกา
    ├── gen-android-icons.py  # สร้าง launcher icons ฝั่ง Android
    └── verify-artifacts.sh   # ตรวจ .rpk (.jsc, PNG) และ .apk (single signer + SHA-1 ตรงกัน)
```

- **Shared Core สำหรับหลายรุ่น**: `android/`, `watch/src/app.ux` และ `watch/src/common/protocol.js` ใช้ร่วมกันได้ทุกรุ่นที่เชื่อมผ่าน Mi Fitness XMS
- **Multi-form-factor Roadmap**: การรองรับจอสี่เหลี่ยม (Redmi Watch / Band Pro) และจอแคบยาว (Smart Band) ในอนาคตจะแยกทำเฉพาะ **UI overlay** ตามทรงจอโดยไม่แก้ core การเชื่อมต่อและ Allowlist
- **Phase 2 Stub**: เตรียมสัญญา `CameraSnapshotContract` / `CameraSnapshotProvider` (Android) และ `CAM_PROTO` (`protocol.js`) สำหรับดึงภาพ Snapshot กล้อง CCTV ผ่าน HA `camera_proxy` (≤ 240×240, JPEG ≤ 48 KB, Base64 chunk ≤ 2,400 chars) — ยังไม่เปิดใช้งานใน UI เวอร์ชันนี้

---

## ขั้นตอน Build จากซอร์สโค้ด

```bash
# 1) สร้างคีย์เซ็นชุดเดียวในเครื่อง (gitignored — ห้าม commit)
./scripts/gen-shared-signing.sh

# 2) สร้างไฟล์ภาพและไอคอน (ถ้าต้องการ regenerate)
python3 ./scripts/gen-assets.py

# 3) Build ฝั่งนาฬิกา (.rpk release พร้อม .jsc bytecode)
cd watch && npm install && npm run release && cd ..

# 4) Build ฝั่ง Android (debug + release APK)
cd android
export JAVA_HOME="<path-to-openjdk-21>"
./gradlew assembleDebug assembleRelease
cd ..

# 5) ตรวจสอบไฟล์ output และยืนยันลายเซ็นตรงกันทั้ง 2 ฝั่ง
./scripts/verify-artifacts.sh
```

---

## สถานะ Beta และความปลอดภัย (Notes & Security)

- **Beta**: โปรเจกต์ยังอยู่ในช่วงทดสอบ (`v1.0.13`, `versionCode: 12`) และยินดีรับฟีดแบ็ก/ผลทดสอบจากนาฬิกาหรือสายรัดข้อมือรุ่นอื่นๆ ผ่าน GitHub Issues
- **สิ่งที่ไม่อยู่ใน Repository นี้**: เพื่อความปลอดภัย repo นี้ **ไม่ได้เก็บ** คีย์เซ็น (`sign/`, `watch/sign/`, `*.pem`, `*.p12`, `signing.env`), `local.properties`, ไฟล์ build (`*.rpk`, `*.apk`, `node_modules/`), รวมถึง Home Assistant URL หรือ Access Token ใดๆ ของผู้ใช้ (ถูกกันไว้ใน `.gitignore` ทั้งหมด)
- **การเก็บ Token**: Token ฝั่ง Android เข้ารหัสด้วย **Android Keystore AES-256-GCM** (เก็บ IV คู่ ciphertext ไม่ใช้ `EncryptedSharedPreferences` ที่ deprecated)
- **Allowlist & Parameter Validation**: ฝั่ง Android ตรวจทั้ง `allowedEntities` และ `allowedServices` (`climate.*`, `fan.*`, `vacuum.*`, `light.toggle`, `switch.toggle`) และปรับ/จำกัดช่วงค่าพารามิเตอร์ (เช่น อุณหภูมิ, `percentage_step`, `preset_mode`) ก่อนส่งคำขอไป Home Assistant
- **Cleartext HTTP (LAN / Tailscale)**:
  - **Release build** (`src/main/res/xml/network_security_config.xml`): `cleartextTrafficPermitted="false"` บังคับ **HTTPS** เท่านั้น (แนะนำใช้ Tailscale Serve หรือ reverse proxy)
  - **Debug build** (`src/debug/res/xml/network_security_config.xml`): เปิด cleartext เพื่อทดสอบ LAN/Tailscale โดย `HaApiClient` ยังตรวจซ้ำ 2 ชั้นคือ (a) ผู้ใช้เปิด toggle อนุญาต HTTP ในหน้าตั้งค่า และ (b) host อยู่ในกลุ่ม RFC1918 / `100.64.0.0/10` / `*.ts.net` / `*.local` / loopback เท่านั้น

### ข้อควรทราบทางเทคนิค (Mi Fitness Global 3.60.0i XMS)

- `<queries><package android:name="com.xiaomi.wearable" /></queries>` ใน `AndroidManifest.xml`
- Service action `com.xiaomi.wearable.XMS_WEARABLE_SERVICE`, AIDL `com.xiaomi.xms.wearable.IWearableInterface`
- `Permission.DEVICE_MANAGER` ใช้ wire string `"data_manager"`, `NOTIFY` ใช้ `"notify"`
- `tx = 14` (`registerServiceConnected`) เป็น `oneway` (`FLAG_ONEWAY`, ไม่อ่าน exception)
- Callback ของ `INotifyCallback` (`tx = 15`) และ `IWatchAppStatusCallback` (`tx = 17/18`) ยิงกลับมาที่ `tx = 2`
- Mi Fitness ตรวจสอบ raw 20-byte SHA-1 ของ `signatures[0]` และต้องมี `signatures.size == 1`
