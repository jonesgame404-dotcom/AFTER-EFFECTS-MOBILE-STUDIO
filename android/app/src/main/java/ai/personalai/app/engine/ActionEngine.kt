package ai.personalai.app.engine

/**
 * Rule-based command → [DeviceAction] parser.
 *
 * Handles English plus Hindi / Tamil / Kannada command markers (the app names
 * themselves stay in their usual Latin form: "व्हाट्सएप खोलो" → OpenApp
 * "whatsapp"). Pure Kotlin: no Android APIs, fully unit-tested in CI.
 *
 * Design rules that keep false positives low:
 *  - "open/launch" (+ native verbs) accept any target; the executor reports
 *    "X isn't installed" when it can't resolve one.
 *  - "start/run/show" only fire for known app aliases or special nouns so
 *    that "start a chat" or "show my skills" fall through to normal chat.
 *  - Settings pages, photos, battery, alarms, … are matched as noun phrases
 *    (with or without a verb) BEFORE the generic open rule.
 */
object ActionEngine {

    // ---------------------------------------------------------------------
    // Known apps: canonical name → candidate packages / special handler.
    // ---------------------------------------------------------------------

    /** Latin canonical names → package candidates (label search is the fallback). */
    val APP_ALIASES: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "instagram" to listOf("com.instagram.android"),
        "youtube" to listOf("com.google.android.youtube"),
        "facebook" to listOf("com.facebook.katana"),
        "chrome" to listOf("com.android.chrome", "com.chrome.beta", "com.google.android.apps.chrome"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "messages" to listOf("com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging"),
        "telegram" to listOf("org.telegram.messenger"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "linkedin" to listOf("com.linkedin.android"),
        "snapchat" to listOf("com.snapchat.android"),
        "pinterest" to listOf("com.pinterest"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "spotify" to listOf("com.spotify.music"),
        "photos" to listOf("com.google.android.apps.photos"),
        "google photos" to listOf("com.google.android.apps.photos"),
        "drive" to listOf("com.google.android.apps.docs"),
        "play store" to listOf("com.android.vending"),
        "files" to listOf("com.android.documentsui", "com.google.android.documentsui"),
        "gpay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "google pay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "phonepe" to listOf("com.phonepe.app"),
        "paytm" to listOf("net.one97.paytm"),
        "flipkart" to listOf("com.flipkart.app"),
        "swiggy" to listOf("com.swiggy.android"),
        "zomato" to listOf("com.zomato"),
        "outlook" to listOf("com.microsoft.office.outlook"),
        "calendar" to listOf("com.google.android.calendar"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2"),
    )

    /** Transliterated / native spellings → canonical alias key. */
    private val NAME_SYNONYMS: Map<String, String> = mapOf(
        // Hindi
        "व्हाट्सएप" to "whatsapp", "व्हाट्सएप्प" to "whatsapp", "वाट्सएप" to "whatsapp",
        "यूट्यूब" to "youtube", "इंस्टाग्राम" to "instagram", "फेसबुक" to "facebook",
        "जीमेल" to "gmail", "गूगल मैप" to "maps", "गूगलमैप" to "maps",
        "टेलीग्राम" to "telegram", "ट्विटर" to "twitter",
        // Tamil
        "வாட்ஸ்அப்" to "whatsapp", "வாட்ஸ்ஆப்" to "whatsapp",
        "யூடியூப்" to "youtube", "இன்ஸ்டாகிராம்" to "instagram",
        "பேஸ்புக்" to "facebook", "ஜிமெயில்" to "gmail",
        // Kannada
        "ವಾಟ್ಸ್ಆಪ್" to "whatsapp", "ಯೂಟ್ಯೂಬ್" to "youtube",
        "ಇನ್ಸ್ಟಾಗ್ರಾಮ್" to "instagram", "ಫೇಸ್ಬುಕ್" to "facebook",
        "ಜಿಮೇಲ್" to "gmail",
        // Camera in every language → canonical "camera"
        "कैमरा" to "camera", "कैमरे" to "camera",
        "கேமரா" to "camera", "கேமரை" to "camera",
        "ಕೆಮೆರಾ" to "camera", "ಕ್ಯಾಮೆರಾ" to "camera",
        // Gallery / photos spoken in native scripts → canonical "photos"
        "फ़ोटो" to "photos", "फोटो" to "photos", "तस्वीर" to "photos",
        "पुकैपटम்" to "photos",
        "புகைப்படம்" to "photos", "புகைப்படங்கள்" to "photos",
        "ಫೋಟೋ" to "photos",
    )

    /** Special (non-package) nouns handled by dedicated actions. */
    private val SETTINGS_WORDS = setOf(
        "settings", "setting", "सेटिंग्स", "सेटिंग", "செட்டிங்ஸ்", "ಸೆಟ್ಟಿಂಗ್ಸ್", "ಸೆಟ್ಟಿಂಗ್",
    )
    private val PHOTO_WORDS = setOf(
        "photos", "photo", "pictures", "picture", "images", "image", "gallery", "गैलरी",
        "फ़ोटो", "फोटो", "तस्वीर", "तस्वीरें", "புகைப்படம்", "புகைப்படங்கள்", "படம்", "படங்கள்",
        "ಫೋಟೋ", "ಚಿತ್ರ",
    )
    private val CAMERA_WORDS = setOf(
        "camera", "कैमरा", "कैमरे", "கேமரா", "ಕೆಮೆರಾ", "ಕ್ಯಾಮೆರಾ",
    )
    private val CONTACT_WORDS = setOf(
        "contacts", "contact", "संपर्क", "தொடர்புகள்", "ಸಂಪರ್ಕ",
    )
    private val BATTERY_WORDS = setOf(
        "battery", "बैटरी", "बैटरी", "பேட்டரி", "ಬ್ಯಾಟರಿ", "ಚಾರ್ಜ್",
    )
    private val NOTIFICATION_WORDS = setOf(
        "notifications", "notification", "सूचनाएँ", "सूचना", "அறிவிப்புகள்", "ಅಧಿಸೂಚನೆಗಳು",
    )
    private val WIFI_WORDS = setOf("wifi", "wi-fi", "वाईफ़ाई", "வைஃபை", "ವೈ-ಫೈ")
    private val BT_WORDS = setOf(
        "bluetooth", "ब्लूटूथ", "ப்ளூடூத்", "ಬ್ಲೂಟೂತ್", "ಬ್ಲೂಟೂತ್",
    )

    // Verbs that accept ANY target ("open X" → try to launch X).
    private val OPEN_VERBS_EN = setOf("open", "launch", "bring", "up")
    private val OPEN_VERBS_HI = setOf("खोलो", "खोलना", "खोलिए", "चालू", "दिखाओ", "लॉन्च")
    private val OPEN_VERBS_TA = setOf("திற", "திறக்க", "திறந்து", "தோன்று", "துவக்கு")
    private val OPEN_VERBS_KN = setOf("ತೆರೆ", "ತೆರೆಯಿರಿ", "ತೆರೆಯಿರಿ", "ತೋರಿಸು", "ಪ್ರಾರಂಭಿಸಿ")

    // Verbs that only fire for known aliases ("start spotify" ✓, "start a chat" ✗).
    private val RESTRICTED_VERBS_EN = setOf("start", "run", "show", "play", "switch")

    // ---------------------------------------------------------------------
    // Entry point
    // ---------------------------------------------------------------------

    fun parse(raw: String): DeviceAction? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        // Strip polite wake prefixes (repeatable): "hey jarvis,", "could you
        // please open …" — the group may stack.
        text = Regex(
            """^(?:(?:hey|ok|okay|hi|hello|please|jarvis|assistant|computer|can you|could you|would you|will you)[,!\s]+)+""",
            RegexOption.IGNORE_CASE,
        ).replace(text, "").trim()
        if (text.isEmpty()) return null

        val low = text.lowercase()
        val norm = normalize(low)

        // --- noun-phrase rules (work with or without a verb) ---------------

        // Settings pages (before generic open so "open wifi settings" wins).
        // Questions about settings in general ("what settings do you have?")
        // must fall through to chat — require an imperative or a lead word.
        if (containsAny(norm, SETTINGS_WORDS)) {
            val imperative = Regex(
                """\b(?:open|launch|go\s+to|show|show\s+me|खोलो|दिखाओ|திற|தோன்று|ತೆರೆ|ತೋರಿಸು)\b|
                    ^\s*(?:settings|सेटिंग|செட்டிங்ஸ்|ಸೆಟ್ಟಿಂಗ್)""",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(low)
            if (imperative) {
                val page = when {
                    containsAny(norm, WIFI_WORDS) -> "wifi"
                    containsAny(norm, BT_WORDS) -> "bluetooth"
                    Regex("""sound|audio|volume""").containsMatchIn(norm) -> "sound"
                    Regex("""display|screen|brightness""").containsMatchIn(norm) -> "display"
                    Regex("""location|gps""").containsMatchIn(norm) -> "location"
                    Regex("""storage|apps?\b""").containsMatchIn(norm) -> "apps"
                    else -> null
                }
                return DeviceAction.OpenSettings(page)
            }
        }

        // Camera capture vs opening the camera app — must run BEFORE the
        // photo-picker rule so "take a photo" captures instead of picking.
        val captureVerb = Regex(
            """\b(?:take|capture|snap|click|record|shoot|बना|எடு|ತೆಗೆ)\b""",
        ).containsMatchIn(norm)
        val mediaNoun = Regex(
            """photo|picture|selfie|camera|video|snaps?|फ़ोटो|फोटो|तस्वीर|कैमरा|कैमरे|புகைப்படம்|கேமரா|ಫೋಟೋ|ಕ್ಯಾಮೆರಾ|ಕೆಮೆರಾ""",
        ).containsMatchIn(norm)
        if (captureVerb && mediaNoun) {
            val front = Regex("""selfie|front|सेल्फी|முன்புற|ಮುಂಭಾಗ""").containsMatchIn(norm)
            val video = Regex("""video|वीडियो|வீடியோ|ವಿಡಿಯೊ""").containsMatchIn(norm)
            return if (video) DeviceAction.TakeVideo else DeviceAction.TakePhoto(front)
        }

        // Photos / gallery.
        if (containsAny(norm, PHOTO_WORDS)) {
            val search = Regex("""(?:search|find|lookup|खोज|தேடு|ಹುಡುಕ)\s+(?:my\s+|me\s+)?(?:photos|pictures|images|gallery|फ़ोटो|फोடो|पुकैपटம்|புகைப்பட|ಫೋಟೋ)?\s*(?:for|about|named)?\s*(.+)$""")
                .find(norm)
            val query = search?.groupValues?.get(1)?.trim().orEmpty()
            if (query.isNotEmpty() && query.length <= 60 && !isQuestion(low)) {
                return DeviceAction.SearchPhotos(query)
            }
            // "open my photos" / "show gallery" → Photo Picker.
            if (!isQuestion(low)) return DeviceAction.PickPhotos
            // Questions about photos belong in chat, not the picker.
            return null
        }

        // Battery status ("battery settings" already returned above).
        if (containsAny(norm, BATTERY_WORDS)) {
            return DeviceAction.BatteryStatus
        }

        // Wi-Fi / Bluetooth status.
        if (containsAny(norm, WIFI_WORDS) || containsAny(norm, BT_WORDS)) {
            val statusish = Regex(
                """status|state|on\b|off\b|is\b|check|how|की\s*स्थिति|நிலை|ಸ್ಥಿತಿ""",
            ).containsMatchIn(norm) || norm.length < 24
            if (statusish) return DeviceAction.NetworkStatus
        }

        // Notifications (read) — not "notification settings".
        if (containsAny(norm, NOTIFICATION_WORDS)) {
            if (Regex("""read|check|any|show|latest|पढ़|पढ़ो|படிக்க|ஓட""").containsMatchIn(norm) ||
                norm.split(Regex("""\s+""")).all { it in NOTIFICATION_WORDS || it in setOf("my", "the", "me", "मेरे", "என்", "ನನ್ನ") }
            ) {
                return DeviceAction.ReadNotifications
            }
        }

        // Contacts.
        if (containsAny(norm, CONTACT_WORDS) &&
            Regex("""open|show|display|खोलो|काट्टு|ಕೆ""").containsMatchIn(norm)
        ) {
            return DeviceAction.OpenContacts
        }

        // Location.
        if (Regex(
                """where\s+(?:am\s+i|is\s+my\s+(?:location|position))|my\s+(?:current\s+)?location|
                    मेरी\s*(?:लोकेशन|स्थिति)|என்\s*(?:இடம்|லொகேஷன்)|ನನ್ನ\s*(?:ಸ್ಥಳ|ಲೊಕೇಶನ್)"""
                    .replace("\n", "\\s*"),
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(low)
        ) {
            return DeviceAction.GetLocation
        }

        // Alarms / reminders: "set an alarm for 7:30 am", "wake me at 18:45",
        // "remind me at 7:00".
        parseAlarm(low)?.let { return it }

        // Maps / navigation: "navigate to X", "directions to X", "open map to X".
        Regex(
            """(?:navigate|route|directions?|take\s+me|maps?\s+to)\s+(?:me\s+)?(?:to\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            val target = cleanTarget(m.groupValues[1])
            if (target.isNotEmpty()) return DeviceAction.OpenMaps(target)
        }

        // Dial: "call 9876543210", "dial +91 98…" → number.
        Regex(
            """^(?:please\s+)?(?:call|dial|phone|कॉल|करो|அழை|ಕರೆ)\s+(\+?[\d][\d\s\-()]{4,})$""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            val num = Regex("""[\d+]+""").findAll(m.groupValues[1]).joinToString("") { it.value }
            if (num.length >= 5) return DeviceAction.Dial(num, null)
        }
        // "call mom" → resolve a contact by name.
        Regex(
            """^(?:please\s+)?(?:call|dial|phone)\s+([a-z\u0900-\u097F\u0B80-\u0BFF\u0C80-\u0CFF][\w\u0900-\u097F\u0B80-\u0BFF\u0C80-\u0CFF .'-]{1,40})$""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            val name = cleanTarget(m.groupValues[1])
            if (name.isNotEmpty() && name !in RESTRICTED_VERBS_EN) {
                return DeviceAction.Dial(null, name)
            }
        }

        // Search installed apps: "find the telegram app", "search apps spotify".
        Regex(
            """^(?:please\s+)?(?:find|search)\s+(?:the\s+|for\s+|my\s+)?(?:app\s+|apps\s+|application\s+)?(.+?)\s*(?:app|application)?$""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            val q = cleanTarget(m.groupValues[1])
            if (q.isNotEmpty() && q.length <= 40 && !containsAny(q, PHOTO_WORDS)) {
                return DeviceAction.SearchApps(q)
            }
        }

        // Accessibility global navigation (only executes if the user enabled
        // the accessibility service — executor checks).
        if (Regex(
                """^(?:please\s+)?(?:go\s+home|press\s+home|home\s+screen)$""",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(low)
        ) {
            return DeviceAction.A11yGlobal("home")
        }
        if (Regex("""^(?:please\s+)?(?:go\s+back|press\s+back)$""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return DeviceAction.A11yGlobal("back")
        }
        if (Regex("""^(?:show|open|press)\s+(?:the\s+)?(?:recent|recents|overview|multitask)""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return DeviceAction.A11yGlobal("recents")
        }

        // --- generic open rule --------------------------------------------

        // Native verb anywhere (Hindi/Tamil/Kannada put verbs at the end).
        // Longest first so "திறக்க" isn't partially eaten by "திற".
        val nativeVerb = (OPEN_VERBS_HI + OPEN_VERBS_TA + OPEN_VERBS_KN)
            .sortedByDescending { it.length }
            .firstOrNull { it in norm }
        if (nativeVerb != null) {
            val target = cleanTarget(norm.replace(nativeVerb, " "))
            if (target.isNotEmpty()) {
                resolveAlias(target)?.let { return DeviceAction.OpenApp(it) }
                return DeviceAction.OpenApp(target)
            }
        }

        // English verbs at the start (after politeness).
        val m = Regex(
            """^(?:please\s+)?(open|launch|start|run|show|play|bring up)\s+(?:the\s+|my\s+|up\s+)?(.+?)[.!?]?$""",
            RegexOption.IGNORE_CASE,
        ).find(low)
        if (m != null) {
            val verb = m.groupValues[1].lowercase()
            val target = cleanTarget(m.groupValues[2])
            if (target.isNotEmpty()) {
                val alias = resolveAlias(target)
                val restricted = verb in RESTRICTED_VERBS_EN || verb == "bring up"
                if (restricted) {
                    // Only fire for known apps / special nouns.
                    if (alias != null) return DeviceAction.OpenApp(alias)
                    if (target in setOf("settings", "gallery", "camera", "contacts", "phone", "dialer")) {
                        return specialFromNoun(target)
                    }
                    return null // "start a chat", "show my skills" → normal chat
                }
                // "open"/"launch" accept anything; executor verifies install.
                if (alias != null) return DeviceAction.OpenApp(alias)
                if (target in setOf("settings", "phone settings", "dialer")) {
                    return DeviceAction.OpenSettings(null)
                }
                if (target in setOf("camera", "gallery")) return specialFromNoun(target)
                return DeviceAction.OpenApp(target)
            }
        }

        // Bare noun commands: "photos?", "battery", "whatsapp" alone.
        val bare = norm.trim { it.isWhitespace() || it in ".,!?।" }
        if (bare.isNotEmpty() && bare.length <= 30) {
            resolveAlias(bare)?.let { return DeviceAction.OpenApp(it) }
            if (bare in CAMERA_WORDS) return DeviceAction.OpenApp("camera")
        }

        return null
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    /** Map a target string to a canonical alias key when known. */
    fun resolveAlias(target: String): String? {
        val t = normalize(target)
        if (t.isEmpty()) return null
        NAME_SYNONYMS[t]?.let { return it }
        if (APP_ALIASES.containsKey(t)) return t
        // "the whatsapp" / "my whatsapp" already stripped by cleanTarget.
        for ((key, _) in APP_ALIASES) {
            if (t == key || t.startsWith("$key ") || t.endsWith(" $key")) return key
        }
        return null
    }

    private fun specialFromNoun(noun: String): DeviceAction = when (noun) {
        "settings", "phone settings", "dialer" -> DeviceAction.OpenSettings(null)
        "camera" -> DeviceAction.OpenApp("camera")
        "gallery" -> DeviceAction.PickPhotos
        "contacts" -> DeviceAction.OpenContacts
        "phone" -> DeviceAction.Dial(null, null)
        else -> DeviceAction.OpenApp(noun)
    }

    private fun parseAlarm(low: String): DeviceAction? {
        val wantsAlarm = Regex(
            """alarm|अलार्म|अलारम|அலாரம்|ಅಲಾರಂ|wake\s+me|remind\s+me|याद\s+दिला""",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(low)
        if (!wantsAlarm) return null
        val label = if (Regex("""remind|याद|நினைவு|ನೆನಪ""").containsMatchIn(low)) "Reminder" else "Personal AI"
        // 7:30, 7.30, 07-30, "7 30 am", 18:45
        Regex(
            """(\d{1,2})[:.\-](\d{2})\s*(a\.?m\.?|p\.?m\.?)?""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val mer = m.groupValues[3].lowercase().replace(".", "")
            if (min > 59) return null
            if (mer.startsWith("p") && h < 12) h += 12
            if (mer.startsWith("a") && h == 12) h = 0
            if (h in 0..23) return DeviceAction.SetAlarm(h, min, label)
        }
        // "7 30 am" / "at 7 30"
        Regex(
            """(?:at|by|को|लेकर|மணி|ಗಂಡೆ)?\s*(\d{1,2})\s+(\d{2})\s*(a\.?m\.?|p\.?m\.?)?""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val mer = m.groupValues[3].lowercase().replace(".", "")
            if (min <= 59 && h <= 23) {
                if (mer.startsWith("p") && h < 12) h += 12
                if (mer.startsWith("a") && h == 12) h = 0
                if (h in 0..23) return DeviceAction.SetAlarm(h, min, label)
            }
        }
        // "at 7 am" (no minutes)
        Regex(
            """(?:at|by)\s+(\d{1,2})\s*(a\.?m\.?|p\.?m\.?)\b""",
            RegexOption.IGNORE_CASE,
        ).find(low)?.let { m ->
            var h = m.groupValues[1].toInt()
            val mer = m.groupValues[2].lowercase().replace(".", "")
            if (h in 1..12) {
                if (mer.startsWith("p") && h < 12) h += 12
                if (mer.startsWith("a") && h == 12) h = 0
                if (h in 0..23) return DeviceAction.SetAlarm(h, 0, label)
            }
        }
        return null
    }

    private fun normalize(s: String): String =
        s.lowercase()
            .replace(Regex("""[?!.,;:"'()\[\]{}]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun cleanTarget(s: String): String =
        normalize(s)
            .replace(Regex("""^(?:the|my|me|a|an|some|please|up|app|application)\s+"""), "")
            .replace(Regex("""\s+(?:app|application|please)$"""), "")
            .trim()

    private fun containsAny(haystack: String, needles: Set<String>): Boolean =
        needles.any { needle ->
            // Letter-boundary lookarounds work for Latin *and* Devanagari /
            // Tamil / Kannada (plain \b is ASCII-only without a flag).
            needle.isNotEmpty() &&
                Regex("""(?<![\p{L}])""" + Regex.escape(needle) + """(?![\p{L}])""")
                    .containsMatchIn(haystack)
        }

    private fun isQuestion(low: String): Boolean =
        low.startsWith("what") || low.startsWith("which") ||
        low.startsWith("why") || low.startsWith("how") ||
        low.startsWith("who") || low.endsWith("?")
}
