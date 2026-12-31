package com.ultron.phone

import java.net.URLEncoder

/**
 * A job for ChromePlugin/PilotService: search Google, open the official site, open its login.
 * goal: "search" | "search-login" | "open" | "login". query is what to search; url is a direct site.
 */
class ChromeJob(val query: String = "", val url: String = "", val goal: String = "search", val pkg: String = "")

/** Progress states from the Chrome job to the page (window.__airChromeState). */
object ChromeBus {
    @Volatile var sink: ((String) -> Unit)? = null
    fun emit(state: String) { try { sink?.invoke(state) } catch (_: Throwable) {} }
}

/**
 * Pure rules for the Chrome search → official site → login flow (v2.2.0). No Android types here,
 * so every rule is unit-tested on the JVM (ChromeRulesTest.kt).
 */
object ChromeRules {
    /** Known Chrome packages, most preferred first. */
    val CHROME = listOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome",
    )

    /** Other browsers, used only when Chrome is not installed or is disabled. */
    val OTHERS = listOf(
        "com.sec.android.app.sbrowser", "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser",
        "com.opera.browser", "com.opera.mini.native", "com.duckduckgo.mobile.android", "com.ecosia.android",
        "com.vivaldi.browser", "com.android.browser",
    )

    /** The Google results address for a query: HTTPS and properly encoded. */
    fun searchUrl(query: String): String =
        "https://www.google.com/search?q=" + URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")

    private val STOP = setOf(
        "the", "a", "an", "and", "or", "of", "for", "to", "in", "on", "at", "my", "me", "please", "open", "chrome",
        "google", "search", "website", "web", "site", "online", "official", "login", "log", "sign", "app", "browser",
        "find", "go", "visit", "www", "com", "http", "https", "karo", "kholo", "aur",
        "इन", "पर", "का", "की", "के", "में", "से", "को", "और", "खोलो", "खोल", "करो", "ढूंढो", "सर्च", "वेबसाइट", "लॉगिन", "लॉग",
        "ಅನ್ನು", "ಮತ್ತು", "ತೆರೆಯಿರಿ", "ಹುಡುಕಿ", "ವೆಬ್ಸೈಟ್", "ಆನ್‌ಲೈನ್", "ತೆರೆದು", "ಮಾಡಿ", "ಬ್ರೌಸರ್",
    )

    /** The meaningful words of a query, for matching a result's title and address. */
    fun tokens(query: String): List<String> =
        query.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP }
            .distinct()
            .take(8)

    private val OFFICIAL_TLD = Regex("""(\.gov\.in|\.nic\.in|\.gov|\.nic|\.ac\.in|\.edu\.in)(/|$|[?#])""")
    private val OFFICIAL_WORDS = Regex("""\b(official|government|govt|department|ministry|board|authority|portal|temple|devaswom)\b""", RegexOption.IGNORE_CASE)
    private val NOISE = Regex("""\b(youtube|facebook|instagram|twitter|x\.com|quora|reddit|pinterest|linkedin|tripadvisor|wikipedia|news|blog|reviews?|hotels?|tours?|travel|packages?|maps?|play store|google play|apk)\b""", RegexOption.IGNORE_CASE)

    /**
     * The real destination of a search-engine redirect link ("…/url?q=https://example.com/&sa=…"),
     * or the link itself when it is not a redirect.
     */
    fun unwrapUrl(url: String): String {
        val t = url.trim()
        val m = Regex("""[?&](?:q|url|u)=((?:https?%3A|https?:)[^&]+)""", RegexOption.IGNORE_CASE).find(t) ?: return t
        val raw = try { java.net.URLDecoder.decode(m.groupValues[1], "UTF-8") } catch (_: Exception) { m.groupValues[1] }
        return if (raw.startsWith("http", ignoreCase = true)) raw else t
    }

    /** Command scaffolding that is never part of a site's own name. */
    private val NAME_SCAFFOLD = setOf(
        "open", "chrome", "chromium", "google", "search", "website", "web", "site", "official", "login", "log",
        "sign", "app", "browser", "find", "go", "visit", "www", "com", "http", "https", "the", "and", "for",
        "please", "my", "me", "into", "with", "using",
    )

    /** The query's words as a name, for matching a site's own address: "Sabarimala online booking" -> [sabarimala, online, booking]. */
    private fun nameWords(query: String): List<String> =
        query.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
            .filter { it.length >= 3 && it !in NAME_SCAFFOLD }
            .distinct().take(8)

    /** Two query words written together in a site's own address: "sabarimala"+"online" -> sabarimalaonline.org. */
    private fun glued(query: String, host: String): Boolean {
        val w = nameWords(query)
        val h = host.replace(Regex("[^a-z0-9]"), "")
        for (i in 0 until w.size - 1) {
            val pair = (w[i] + w[i + 1]).filter { it.isLetterOrDigit() }
            if (pair.length >= 8 && h.contains(pair)) return true
        }
        return false
    }

    /** How well a result looks like the official site for the query. */
    fun score(title: String, url: String, query: String): Int {
        val link = unwrapUrl(url)
        val text = "$title $link".lowercase()
        val host = hostOf(link)
        var s = 0
        for (t in tokens(query)) if (text.contains(t)) s += 3
        // A site whose own address carries the query's name ("sabarimalaonline.org" for
        // "Sabarimala online booking") is the site that was asked for: it outranks even an
        // official .gov page that merely talks about the same subject (that one is usually
        // information, not the booking portal). A general word like "booking" is not a name.
        val named = tokens(query).any { it.length >= 4 && it !in GENERAL && host.contains(it) } || glued(query, host)
        if (named) s += 8
        if (!named && OFFICIAL_TLD.containsMatchIn(link.lowercase())) s += 5
        if (OFFICIAL_WORDS.containsMatchIn(text)) s += 2
        if (NOISE.containsMatchIn(text)) s -= 6
        return s
    }

    /** Is this score good enough to open without a person choosing? Needs a keyword match or an official domain. */
    fun confident(title: String, url: String, query: String): Boolean {
        val text = "$title $url".lowercase()
        val hits = tokens(query).count { text.contains(it) }
        val official = OFFICIAL_TLD.containsMatchIn(url.lowercase())
        return score(title, url, query) >= 3 && (hits >= 1 || official)
    }

    /** Index of the result most likely the official site, or null when none is confident enough. */
    fun pickResult(titles: List<String>, urls: List<String>, query: String): Int? {
        val n = minOf(titles.size, urls.size)
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in 0 until n) {
            val sc = score(titles[i], urls[i], query)
            if (sc > bestScore && confident(titles[i], urls[i], query)) {
                best = i
                bestScore = sc
            }
        }
        return if (best >= 0) best else null
    }

    /** Words many websites share ("booking", "online", "login"): a match on one of these alone proves nothing. */
    private val GENERAL = setOf(
        "booking", "bookings", "ticket", "tickets", "online", "website", "web", "site", "portal", "page",
        "login", "signin", "account", "download", "downloads", "payment", "payments", "pay", "apply",
        "application", "registration", "register", "result", "results", "status", "form", "forms",
        "detail", "details", "information", "info", "contact", "offer", "offers", "price", "prices",
        "rate", "rates", "timing", "timings", "schedule", "news", "update", "updates", "help", "support",
        "service", "services", "check", "view", "list", "home", "india", "kerala",
    )

    /**
     * Does the page we opened look like the one the query asked for? Needs most of the query's
     * meaningful words (2 when there are 2+, 1 when there is one); or — with one word found —
     * either the site's own address carries the query's name ("sabarimalaonline.org" for
     * "Sabarimala online booking" — the real official booking site is a .org whose page never
     * says the word "booking"), or it is an official government domain. A general word
     * ("booking", "online", "login") in the address proves nothing: "booking.com" for
     * "Sabarimala online booking" still does not pass.
     */
    fun matchesQuery(host: String, title: String, query: String): Boolean {
        val h = host.lowercase()
        val text = "$h ${title.lowercase()}"
        val toks = tokens(query)
        if (toks.isEmpty()) return OFFICIAL_TLD.containsMatchIn(h)
        val hit = toks.filter { text.contains(it) }
        if (hit.size >= minOf(2, toks.size)) return true
        if (hit.isEmpty()) return false
        if (hit.any { it.length >= 4 && it !in GENERAL && h.contains(it) }) return true
        return OFFICIAL_TLD.containsMatchIn(h)
    }

    private val URL_IN_TEXT = Regex("""(?:https?://)?(?:[a-z0-9-]+\.)+(?:gov\.in|nic\.in|co\.in|org\.in|ac\.in|edu\.in|com|in|org|net|gov|io|co|info|nic)(?:/[^\s"<>]*)?""")


    /** The first web address inside a piece of screen text, or "". */
    fun firstUrl(text: String): String {
        val m = URL_IN_TEXT.find(text.lowercase()) ?: return ""
        val raw = m.value.trim()
        return if (raw.startsWith("http")) raw else "https://$raw"
    }

    /** A short name for a result, for the progress line ("Opening Sabarimala booking…"). */
    fun shortName(title: String): String {
        val t = title.replace(Regex("\\s+"), " ").trim().trimEnd('.', '…', '-', '|')
        val cut = t.substringBefore('|').trim()
        val base = (if (cut.length >= 6) cut else t).trimEnd('.', '…', '-', '|')
        return if (base.length > 40) base.substring(0, 37).trimEnd() + "…" else base.ifEmpty { "the website" }
    }

    /** What went wrong on the page, or null when it looks like a normal page. */
    fun pageError(text: String): String? {
        val t = text.lowercase()
        return when {
            Regex("""err_name_not_resolved|err_internet_disconnected|err_connection|err_timed_out|no internet|you are offline|check your connection|site can.t be reached|webpage not available|can.t reach (this|the) site|server not found|took too long to respond|net::err""")
                .containsMatchIn(t) -> "unreachable"
            Regex("""\bno results( found)?\b|did not match any documents|your search .* did not match""").containsMatchIn(t) -> "no-results"
            captcha(t) -> "captcha"
            else -> null
        }
    }

    fun pageErrorSaid(reason: String, query: String): String = when (reason) {
        "unreachable" -> "The website is unavailable right now, so I stopped. Please check the internet connection and try again."
        "no-results" -> "Google found no results for \"$query\", so I stopped."
        "captcha" -> "Google wants a CAPTCHA check before it shows results. Please do that check in Chrome, then ask me again."
        else -> "The page didn't open, so I stopped."
    }

    /** A robot check or security check is on the screen. Never touched: only the user does these. */
    fun captcha(text: String): Boolean =
        Regex("""captcha|recaptcha|i.m not a robot|not a robot|verify (that )?you are (a )?human|are you a robot|security check|unusual traffic""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

    /** The site asks for a one-time code or two-step check. Never read or typed by Ultron. */
    fun otp(text: String): Boolean =
        Regex("""\b(otp|one[- ]time (code|password)|verification code|verify your (number|mobile|email|account)|enter (the|your) (code|otp)|two[- ]step|2[- ]step|authenticator|security code)\b|ओटीपी|वन टाइम|सत्यापन कोड|ಒಟಿಪಿ|ಪರಿಶೀಲನಾ ಕೋಡ್""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

    /** First-run Chrome screens ("Welcome to Chrome", "Turn on sync"): the user has to finish these once. */
    fun firstRun(text: String): Boolean =
        Regex("""welcome to chrome|accept (&|and) continue|turn on sync|use without an account|sign in to chrome|choose an account|chrome is not your default|set chrome as your default""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

    private val LOGIN = Regex(
        """\b(log ?in|login|sign ?in|signin|log-?in|sign-?in|my account|account login|user login|member login|portal login|student login|staff login|login here|proceed to login|login ?/ ?register|sign in ?/ ?register)\b|लॉग ?इन|लॉगिन|साइन ?इन|साइनइन|ಸೈನ್ ?ಇನ್|ಲಾಗಿನ್""",
        RegexOption.IGNORE_CASE,
    )
    private val NOT_LOGIN = Regex("""\b(login help|forgot|forget password|reset password|create (an )?account|register|sign ?up|help with login)\b""", RegexOption.IGNORE_CASE)

    /** Is this control a way to the login page? */
    fun loginControl(label: String): Boolean {
        val t = label.trim()
        if (t.length !in 2..48) return false
        if (NOT_LOGIN.containsMatchIn(t)) return false
        return LOGIN.containsMatchIn(t)
    }

    private val LOGIN_URL = Regex("""(^|[/#?&=_.-])(log-?in|sign-?in|signin|sign_in)([/?#&_.-]|$)""", RegexOption.IGNORE_CASE)
    private val NOT_LOGIN_URL = Regex("""forgot|reset|register|sign-?up|help|log-?out|sign-?out""", RegexOption.IGNORE_CASE)

    /**
     * Does this link address lead to a login page? Chrome puts a link's real address in the
     * node's accessibility extras, so "…/#/login" or "/signin" is found even when the label
     * is just "Click here". Never for password-help, register or sign-out links.
     */
    fun loginUrl(url: String): Boolean {
        val t = unwrapUrl(url).lowercase()
        if (t.isBlank() || NOT_LOGIN_URL.containsMatchIn(t)) return false
        return LOGIN_URL.containsMatchIn(t)
    }

    /** Is this field a password box? */
    fun passwordField(label: String, codeName: String, isPassword: Boolean): Boolean =
        isPassword || Regex("""pass(word|code)?|पासवर्ड|ಪಾಸ್.?ವರ್ಡ್""", RegexOption.IGNORE_CASE).containsMatchIn("$label $codeName")

    /** Is this field for an email, mobile number or username? */
    fun usernameField(label: String, codeName: String): Boolean =
        Regex("""e-?mail|user ?name|user ?id|login ?id|mobile|phone|number|registered|email|मोबाइल|ईमेल|फोन|यूजर|ಮೊಬೈಲ್|ಇಮೇಲ್|ಫೋನ್|ಬಳಕೆದಾರ""", RegexOption.IGNORE_CASE)
            .containsMatchIn("$label $codeName")

    /** Is this button the login / submit / next step of a login form? */
    fun submitControl(label: String): Boolean {
        val t = label.trim().lowercase()
        return Regex("""^(sign ?in|log ?in|login|submit|continue|next|proceed|verify|send otp|get otp|request otp|generate otp|enter|ok|go)$|^(sign ?in|log ?in|login) (to|now|with)\b|लॉग ?इन|लॉगिन|लॉगइन|साइन ?इन|साइनइन|सत्यापित करें|ಲಾಗಿನ್|ಸೈನ್ ?ಇನ್""")
            .containsMatchIn(t)
    }

    private val SIGNED_IN = Regex("""\b(log ?out|sign ?out|log ?off|my account|dashboard|my profile|profile|welcome|account settings|sign out)\b|लॉग ?आउट|साइन ?आउट|ಲಾಗ್.?ಔಟ್""", RegexOption.IGNORE_CASE)

    /** Does the page look like you are signed in now? */
    fun signedIn(text: String): Boolean = SIGNED_IN.containsMatchIn(text)

    /** A direct web address in what the user said (not a search): "" when there is none. */
    fun directUrl(spoken: String): String {
        val m = Regex("""(https?://[^\s,;]+|(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:gov\.in|nic\.in|co\.in|org\.in|ac\.in|com|in|org|net|io|co|info)(?:/[^\s,;]*)?)""", RegexOption.IGNORE_CASE)
            .find(spoken) ?: return ""
        val raw = m.value.trimEnd('.', ',', ';', '?', '!', '।', ')')
        return if (raw.startsWith("http")) raw else "https://$raw"
    }

    /** The host of a URL, without "www.". */
    fun hostOf(url: String): String {
        val s = url.trim().lowercase().replace(Regex("^https?://"), "").removePrefix("www.")
        return s.substringBefore('/').substringBefore('?').substringBefore('#')
    }
}
