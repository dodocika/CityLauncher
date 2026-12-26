# CarLauncher

หน้าโฮมสำหรับจอ Android ในรถ Honda HR-V RS ออกแบบสำหรับจอ 2000x1200

## ติดตั้งในรถ

จอดรถให้เรียบร้อยก่อน แล้วทำตามลำดับ

1. ก๊อป `dist/CarLauncher.apk` ลง USB แล้วเสียบกับจอ
2. เปิดแอปจัดการไฟล์ในจอ แตะไฟล์ APK ถ้าระบบถาม ให้อนุญาตติดตั้งจากแหล่งนี้
3. เปิด CarLauncher จากหน้ารวมแอปเดิม แล้วอนุญาตตำแหน่งแบบ **Precise / While using the app**
4. แตะการ์ดเพลง แล้วเปิดสิทธิ์ Notification access ให้ CarLauncher
   ถ้าสวิตช์เป็นสีเทาหรือขึ้นว่า *Restricted setting*: ไปที่ ตั้งค่า Android > Apps > CarLauncher > เมนู 3 จุดมุมขวาบน > **Allow restricted settings** แล้วลองใหม่
5. ลองปุ่มกล้อง 360, วิทยุ, โทรศัพท์ และ Phone Link ทีละปุ่ม ปุ่มไหนเปิดผิดแอป ให้**กดค้าง**แล้วเลือกใหม่
6. ใช้ไปสักพักจนมั่นใจ แล้วค่อยไปที่ แอปทั้งหมด > ตั้งค่า > **ใช้เป็นหน้าโฮม** และเลือก CarLauncher

## แถบด้านบนของเครื่อง

CarLauncher ซ่อนแถบนี้เฉพาะตอนอยู่ในแอปของเรา ปัดลงจากขอบบนเพื่อเรียกมาชั่วคราว เปลี่ยนได้ที่ แอปทั้งหมด > ตั้งค่า > **แถบด้านบนของเครื่อง**

ถ้าแถบบังส่วนบนของจอ ให้**กดค้างที่ปุ่มแอปทั้งหมด**เพื่อเข้าตั้งค่า แล้วเลือก **แสดง**

## กลับไปใช้หน้าโฮมเดิม

แอปทั้งหมด > ตั้งค่า > **กลับไปใช้หน้าโฮมเดิม** หรือถอนแอป CarLauncher ออก อย่าลบหรือปิดหน้าโฮมเดิมของเครื่อง

## สิ่งที่แอปส่งออกจากเครื่อง

- ตำแหน่งปัดเศษราว 11 กม. ไปที่ Open-Meteo เพื่อดูอากาศ
- พื้นที่แผนที่ที่กำลังแสดง ไปที่ OpenFreeMap เพื่อโหลดแผนที่

แอปไม่เก็บประวัติตำแหน่ง และไม่อ่านเนื้อหาการแจ้งเตือน สิทธิ์ Notification access ใช้อ่านชื่อเพลงเท่านั้น

## สร้าง APK ใหม่

```powershell
.\build.ps1
```

ใช้เครื่องมือใน `%USERPROFILE%\AndroidDev` (นอก Synology Drive) ก่อนส่ง APK ลงรถทุกครั้ง ให้เพิ่ม `versionCode` และ `versionName` ใน `app/build.gradle.kts`

แก้ภาพรถที่ `design/assets/car.svg` แล้วรัน `python design/export-car.py` ส่วนสีและตัวหนังสือบนแผนที่อยู่ใน `app/src/main/assets/map.json`

## ลองบนคอม

```powershell
.\simulate.ps1
```

เปิดหน้าต่างจอจำลองและจำลองการขับรถ ใช้เมาส์แทนนิ้ว ปิดหน้าต่างเพื่อเลิก

## ย้ายไปคอมเครื่องอื่น

**สำรองไฟล์ `AndroidDev\home\debug.keystore` ไว้ก่อน** เป็นกุญแจที่ใช้เซ็น APK ถ้าหาย จะอัปเดตทับแอปในรถไม่ได้ ต้องถอนแล้วลงใหม่ อย่าเก็บใน repo นี้

1. แตก [Temurin JDK 17](https://adoptium.net/temurin/releases/?version=17) แบบ zip ไว้ที่ `AndroidDev\jdk`
2. แตก [Android command-line tools](https://developer.android.com/studio#command-line-tools-only) ไว้ที่ `AndroidDev\sdk\cmdline-tools\latest`
3. ติดตั้งแพ็กเกจ (ระบบจะถามให้ยอมรับ license)

   ```powershell
   & "$HOME\AndroidDev\sdk\cmdline-tools\latest\bin\android.exe" --sdk="$HOME\AndroidDev\sdk" sdk install platform-tools emulator "platforms;android-36" "build-tools;36.0.0" "system-images;android-33;google_apis;x86_64"
   ```

4. วาง `debug.keystore` ที่สำรองไว้กลับที่ `AndroidDev\home`

Gradle โหลดเองตอน build ครั้งแรก และ `simulate.ps1` สร้างจอจำลองจาก `tools/car-avd.ini` ให้เอง
