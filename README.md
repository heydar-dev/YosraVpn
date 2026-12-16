<div align="center">

<img width="192" height="192" alt="YosraVpn" src="./icon.png" />

# YosraVpn — اندروید

**چند موتور اتصال در یک برنامه‌ی دوزبانه (فارسی/انگلیسی): Xray با کانفیگ خودکار، Tor با پل‌های چندترانسپورتی، موتور PoW و موتور Direct**

![Android](https://img.shields.io/badge/Android-7.0%2B-green?style=flat-square&logo=android&logoColor=white)
![targetSdk](https://img.shields.io/badge/targetSdk-35-blue?style=flat-square)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-purple?style=flat-square&logo=kotlin)

**فارسی** · [English](./README.en.md)

</div>

---

<div dir="rtl">

## معرفی

YosraVpn یک کلاینت اندرویدی با چند موتور اتصال مستقل است؛ هر موتور را می‌توان جداگانه انتخاب و تنظیم کرد و همه از یک رابط کاربری یکدست با تم زمردی/طلایی YosraVpn استفاده می‌کنند:

- **موتور Xray** — کانفیگ خودکار یک‌لمسی و مدیریت پروفایل‌ها
- **موتور Tor** — پل‌های WebTunnel، obfs4، Snowflake، meek_lite و Conjure و انتخاب کشور خروجی

### پل‌های Tor و انتخاب خودکار

پل‌ها از چند منبع جمع می‌شوند: فهرست داخلی WebTunnel، پل‌های پیش‌فرض Tor Browser
(obfs4/Snowflake/meek_lite)، خط‌هایی که خودتان می‌چسبانید، و به‌روزرسانی روزانه از
Moat پروژهٔ Tor (یا URL دلخواه شما) از داخل خود Tor. موقع اتصال، همه با هم ادغام و
تکراری‌ها حذف می‌شوند و بر اساس سابقهٔ هر شبکه (موفقیت/شکست، تأخیر و سرعت اندازه‌گیری‌شده)
رتبه‌بندی می‌شوند تا بهترین پل‌ها اول امتحان شوند. پل‌های obfs4، Snowflake و
meek_lite با lyrebird (`liblyrebird.so`) و Conjure با کلاینت خودش (`libconjure.so`)
اجرا می‌شوند؛ هر دو باینری در CI از سورس رسمیِ پین‌شده ساخته می‌شوند و در گیت
نگهداری نمی‌شوند (نگاه کنید به `BINARIES.md`).
در تنظیمات Tor می‌توانید نوع پل را روی «خودکار (پیشنهادی)» بگذارید یا فقط یک نوع (WebTunnel/obfs4/Snowflake/meek/Conjure) را انتخاب کنید؛ اگر نوع انتخابی قابل استفاده نباشد، اتصال خودکار به حالت خودکار برمی‌گردد.
- **موتور PoW** — تونل لایه‌ای (WARP / Psiphon)
- **موتور Direct** — اتصال مستقیم با تنظیمات پیشرفته‌ی ClientHello

امکانات مشترک: حالت VPN دستگاه یا پروکسی محلی SOCKS5، انتخاب برنامه‌ها (App Bypass)، ویجت صفحه‌ی اصلی، کاشی تنظیمات سریع، لاگ زنده، تست سرعت مسیر، پشتیبان‌گیری از تنظیمات و رابط فارسی/انگلیسی.

## کدام APK را دانلود کنم؟

همه‌ی فایل‌ها حداقل اندروید ۷٫۰ (Android 7.0) می‌خواهند:

| فایل | کاربرد |
|---|---|
| `YosraVpn-<version>-arm64-v8a.apk` | گوشی‌های ۶۴بیتی (تقریباً همه‌ی گوشی‌های ۲۰۱۷ به بعد) — پیشنهاد اصلی |
| `YosraVpn-<version>-armeabi-v7a.apk` | گوشی‌های ۳۲بیتی قدیمی |
| `YosraVpn-<version>-universal.apk` | همه‌ی معماری‌ها در یک فایل (حجم بیشتر) |
| `YosraVpn-<version>-x86_64.apk` / `-x86.apk` | شبیه‌ساز (امولاتور) |

## ساخت از سورس

پیش‌نیاز: JDK 17 و Android SDK (platform 35، build-tools 35.0.0، NDK 26.3.11579264، CMake 3.22.1).

```bash
./gradlew :app:assembleRelease
```

شناسه‌ی برنامه `com.yosra.vpn` است. برای امضای نسخه‌ی انتشار، فایل `signing.properties` (خارج از مخزن) با کلیدهای `storeFile`، `storePassword`، `keyAlias` و `keyPassword` لازم است؛ بدون آن، بیلد debug قابل نصب ساخته می‌شود:

```bash
./gradlew :app:assembleDebug
```

## نسخه‌ی تغییریافته و اطلاعیه‌ی حقوقی

YosraVpn یک **نسخه‌ی تغییریافته** است (رابط کاربری، نام، شناسه‌ی برنامه و برند جدید) و نسخه‌ی اصلی/رسمی پروژه‌ی بالادستی نیست.

این برنامه تحت مجوز **Apache License, Version 2.0** منتشر می‌شود؛ متن کامل در فایل [`LICENSE`](./LICENSE) است و پروژه به‌صورت جمعی توسط **The YosraVpn Contributors** نگهداری می‌شود. فهرست کامپوننت‌های شخص ثالث و مجوزهایشان در [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md) آمده است و متن مجوزهای اصلی آن‌ها در `third_party/` و مسیرهای ذکرشده حفظ شده است.

## سلب مسئولیت

این نرم‌افزار «همان‌گونه که هست» و بدون هیچ ضمانتی ارائه می‌شود. استفاده از آن تابع قوانین محل اقامت شماست و مسئولیت استفاده بر عهده‌ی کاربر است.

</div>
