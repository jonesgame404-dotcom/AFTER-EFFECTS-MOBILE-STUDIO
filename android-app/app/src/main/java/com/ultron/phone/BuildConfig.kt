package com.ultron.phone

/**
 * The original OpenUltron plugins reference `BuildConfig.DEBUG` from their own package.
 * Android generates BuildConfig in the app's namespace (com.personalai.assistant), so this
 * mirrors that value under com.ultron.phone: debug logs only in debug builds, never in release
 * (they contain the words on your screen).
 */
object BuildConfig {
    val DEBUG: Boolean = com.personalai.assistant.BuildConfig.DEBUG
}
