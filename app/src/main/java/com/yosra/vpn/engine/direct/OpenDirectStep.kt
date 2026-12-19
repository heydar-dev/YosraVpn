// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

/**
 * Legacy OpenDirect/OpenRung progress steps, retained for EoW and existing UI models.
 * Direct itself is a plain SNI/ClientHello connection and never enters these steps.
 */
enum class OpenDirectStep(val phase: DirectPhase, val percent: Int, val english: String, val persian: String,
    val englishDetail: String, val persianDetail: String) {
    NETWORK(DirectPhase.BUILDING, 5, "Internet", "بررسی اینترنت",
        "Checking the internet connection selected on your device.",
        "اینترنتی که روی دستگاه انتخاب کرده‌اید بررسی می‌شود."),
    IDENTITY(DirectPhase.BUILDING, 12, "Device identity", "هویت دستگاه",
        "Preparing this installation’s secure key to request access.",
        "کلید امن مخصوص این نصب برای دریافت مجوز آماده می‌شود."),
    AUTHENTICATING(DirectPhase.BUILDING, 22, "Permission", "دریافت مجوز",
        "Asking the service to authorize this device.",
        "از سرویس برای اتصال این دستگاه مجوز گرفته می‌شود."),
    SERVERS(DirectPhase.BUILDING, 32, "Servers", "دریافت سرورها",
        "Requesting available servers for your country selection.",
        "سرورهای موجود متناسب با انتخاب کشور شما دریافت می‌شوند."),
    VALIDATING(DirectPhase.BUILDING, 42, "Server authenticity", "تأیید اطلاعات سرور",
        "Checking the service’s digital signature and connection credentials.",
        "امضای دیجیتال سرویس و اعتبار اطلاعات اتصال بررسی می‌شود."),
    CONNECTING(DirectPhase.STARTING, 60, "Secure tunnel", "آماده‌سازی تونل",
        "Preparing the encrypted route to the server.",
        "مسیر رمزگذاری‌شدهٔ ارتباط با سرور آماده می‌شود."),
    VERIFYING(DirectPhase.CHECKING, 85, "Internet test", "آزمون واقعی اینترنت",
        "Checking website name lookup and a real secure web response through the server.",
        "پاسخ‌گویی نام سایت‌ها و دریافت پاسخ واقعی از یک سایت امن، از مسیر سرور بررسی می‌شود."),
}
