package com.yosra.vpn.ui

/**
 * Bilingual copy for Tor connect steps, following the Pow stageLabel pattern:
 * the engine records canonical English detail/facts, the UI translates here.
 */
internal object TorStageCopy {

    /** Returns (english, persian) for a canonical Tor stage detail. */
    fun detail(text: String): Pair<String, String> {
        val t = text.trim()
        if (t.isBlank()) return "" to ""
        // "transport auto · 102 bridges · webtunnel=90 obfs4=6"
        Regex("""transport (\S+)(?: -> auto \(no usable (\S+)\))? · (\d+) bridges · (.*)""").matchEntire(t)?.let { m ->
            val choice = m.groupValues[1]
            val fallback = m.groupValues[2]
            val count = m.groupValues[3]
            return if (fallback.isNotBlank()) {
                "Transport $choice unavailable, using automatic · $count bridges" to
                    "پل $choice در دسترس نیست؛ انتخاب خودکار · $count پل"
            } else {
                "Transport ${choiceLabel(choice, false)} · $count bridges" to
                    "نوع پل: ${choiceLabel(choice, true)} · $count پل"
            }
        }
        // "71% · Loading relay descriptors · stall budget 120s"
        Regex("""(\d+)% · (.+?) · stall budget (\d+)s""").matchEntire(t)?.let { m ->
            val pct = m.groupValues[1]
            val phase = phase(m.groupValues[2])
            return "$pct% · ${phase.first}" to "$pct٪ · ${phase.second}"
        }
        Regex("""(\d+)% · (.+)""").matchEntire(t)?.let { m ->
            val phase = phase(m.groupValues[2])
            return "${m.groupValues[1]}% · ${phase.first}" to "${m.groupValues[1]}٪ · ${phase.second}"
        }
        Regex("""WebTunnel TLS (\d+)/(\d+) live""").matchEntire(t)?.let { m ->
            return t to "پیش‌اسکن TLS پل WebTunnel: ${m.groupValues[1]} از ${m.groupValues[2]} زنده"
        }
        if (t == "no WebTunnel bridges to TLS-probe") {
            return t to "پل WebTunnel برای پیش‌اسکن TLS نیست"
        }
        if (t == "connected to pluggable transport") return t to "به پل انتقال وصل شد"
        if (t == "pluggable transport") return "Pluggable transport" to "پل انتقال"
        // Failure reasons keep the real transport name visible in both languages.
        Regex("""Tor stuck at (\d+)% after (\d+)s stall budget\. (.+) bridge is not completing the circuit\.""")
            .matchEntire(t)?.let { m ->
                return "Tor stuck at ${m.groupValues[1]}% · ${m.groupValues[3]} bridge" to
                    "Tor در ${m.groupValues[1]}٪ بعد از مهلت سکون ${m.groupValues[2]} ثانیه گیر کرد؛ " +
                    "پل ${m.groupValues[3]} مدار را کامل نمی‌کند."
            }
        Regex("""Tor stuck at (\d+)%\. (.+) bridge is not completing the circuit\.""")
            .matchEntire(t)?.let { m ->
                return "Tor stuck at ${m.groupValues[1]}% · ${m.groupValues[2]} bridge" to
                    "Tor در ${m.groupValues[1]}٪ گیر کرد؛ پل ${m.groupValues[2]} مدار را کامل نمی‌کند."
            }
        Regex("""Tor bootstrap timed out at (\d+)% after (\d+)s \((.+), cap (\d+)s\)""")
            .matchEntire(t)?.let { m ->
                return "Tor bootstrap timed out at ${m.groupValues[1]}%" to
                    "مهلت اتصال اولیه Tor در ${m.groupValues[1]}٪ تمام شد " +
                    "(${m.groupValues[3]}، سقف ${m.groupValues[4]} ثانیه)."
            }
        Regex("""Tor handshake not done in (\d+)s \((.+), stage timeout, at (\d+)%\)""")
            .matchEntire(t)?.let { m ->
                return "Tor handshake timed out · ${m.groupValues[2]} · ${m.groupValues[3]}%" to
                    "دست‌دهی Tor با پل ${m.groupValues[2]} در ${m.groupValues[1]} ثانیه تمام نشد " +
                    "(در ${m.groupValues[3]}٪)."
            }
        val short = ConciseStepCopy.shortenDetail(t, maxChars = 80)
        // Unknown canonical detail stays in the raw log; the step
        // itself remains in the selected language.
        return short to "در حال اتصال Tor"
    }

    /** Tor bootstrap phase text from the daemon log line. */
    fun phase(text: String): Pair<String, String> {
        val t = text.trim()
        val fa = when {
            t.contains("Loading relay descriptors", true) -> "در حال دریافت اطلاعات شبکه"
            t.contains("Asking for relay descriptors", true) -> "درخواست اطلاعات شبکه"
            t.contains("Asking for networkstatus", true) -> "درخواست وضعیت شبکه"
            t.contains("Handshaking with a relay", true) -> "دست‌دهی با رله"
            t.contains("Handshake with a relay done", true) -> "دست‌دهی با رله تمام شد"
            t.contains("Connected to a relay", true) -> "به رله وصل شد"
            t.contains("Connected to pluggable transport", true) -> "به پل انتقال وصل شد"
            t.contains("Connecting to pluggable transport", true) -> "در حال اتصال به پل انتقال"
            t.contains("Starting", true) -> "شروع"
            t.contains("Done", true) -> "تمام شد"
            else -> "در حال اتصال Tor"
        }
        return t to fa
    }

    fun factKey(key: String): Pair<String, String> = key to when (key) {
        "transport choice" -> "نوع پل انتخابی"
        "transport" -> "نوع پل"
        "transports" -> "انواع پل"
        "bridges" -> "تعداد پل"
        "pool total" -> "کل مخزن پل‌ها"
        "source bundled" -> "منبع: داخلی برنامه"
        "source refreshed (Moat)" -> "منبع: تازه‌سازی Moat"
        "source refreshed (custom URL)" -> "منبع: تازه‌سازی از آدرس دستی"
        "source pasted" -> "منبع: پل دستی"
        "source last-good" -> "منبع: آخرین پل موفق"
        "scored" -> "امتیازدار"
        "cooled-down" -> "در دوره خنک‌سازی"
        "skipped no plugin" -> "ردشده (افزونه نیست)"
        "exit country" -> "کشور خروجی"
        "exit" -> "خروجی"
        "bootstrap timeout" -> "مهلت اتصال اولیه"
        "stall budget" -> "مهلت سکون"
        "percent" -> "درصد"
        "phase" -> "مرحله"
        "cache" -> "کش اطلاعات شبکه"
        "TLS probe" -> "پیش‌اسکن TLS"
        "probed" -> "بررسی‌شده"
        "live" -> "زنده"
        "best latency" -> "بهترین تأخیر"
        "batch" -> "دسته"
        "bridge" -> "پل واقعی"
        "bridges " -> "پل‌ها"
        else -> if (key.startsWith("bridges ")) "پل‌های ${key.removePrefix("bridges ")}" else key
    }

    fun factValue(key: String, value: String): Pair<String, String> {
        val v = value.trim()
        return when (key) {
            "transport choice" -> choiceLabel(v, false) to choiceLabel(v, true)
            "cache" -> v to when (v) {
                "cold" -> "سرد (دانلود)"
                "warm" -> "گرم (روی دستگاه)"
                "cold (download)" -> "سرد (دانلود)"
                "warm (on disk)" -> "گرم (روی دستگاه)"
                else -> v
            }
            "exit country", "exit" -> exitValue(v)
            "phase" -> phase(v)
            "TLS probe" -> v to if (v == "WebTunnel only") "فقط WebTunnel" else v
            else -> v to v
        }
    }

    private fun choiceLabel(choice: String, persian: Boolean): String = when (choice) {
        "auto" -> if (persian) "خودکار" else "automatic"
        "webtunnel" -> "WebTunnel"
        "obfs4" -> "obfs4"
        "snowflake" -> "Snowflake"
        "meek_lite", "meek" -> "meek"
        "conjure" -> "Conjure"
        else -> choice
    }

    private fun exitValue(value: String): Pair<String, String> = when {
        value == "auto" -> "automatic" to "خودکار"
        value.startsWith("fast:") -> "fast countries (${value.removePrefix("fast:")})" to
            "کشورهای سریع (${value.removePrefix("fast:")})"
        value.length == 2 -> value.uppercase() to value.uppercase()
        else -> value to value
    }
}
