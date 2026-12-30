package com.ultron.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {
    private val sha = "c49f7dd94f9f6034e79bed9a17df50cc023680cf841a0a92f2c79ed4ee771b2d"
    private val base = "https://github.com/codeWithNitish01/OpenUltron/releases/download"

    @Test fun onlyThisProjectsReleases() {
        assertTrue(UpdateRules.allowed("$base/android-v1.0.4-test/Ultron-1.0.4-test-arm64.apk", sha))
        for (url in listOf(
            "http://github.com/codeWithNitish01/OpenUltron/releases/download/android-v1.0.4-test/a.apk",
            "https://github.com.evil.com/codeWithNitish01/OpenUltron/releases/download/android-v1/a.apk",
            "https://github.com/someone/OpenUltron/releases/download/android-v1/a.apk",
            "$base/v1.0.4/a.apk",
            "$base/android-v1/../../../../../someone/else/a.apk",
            "$base/android-v1/a.apk?x=/b.apk",
            "$base/android-v1/a.zip",
        )) assertFalse(url, UpdateRules.allowed(url, sha))
    }

    @Test fun thisForksOwnReleasesToo() {
        val fork = "https://github.com/jonesgame404-dotcom/AFTER-EFFECTS-MOBILE-STUDIO/releases/download"
        assertTrue(UpdateRules.allowed("$fork/android-v2.0.2/MyPersonalAIAssistant-v2.0.2-arm64.apk", sha))
        assertFalse(UpdateRules.allowed("$fork/android-v2.0.2/MyPersonalAIAssistant-v2.0.2-arm64.zip", sha))
        assertFalse(UpdateRules.allowed("https://github.com/someone/AFTER-EFFECTS-MOBILE-STUDIO/releases/download/android-v2.0.2/a.apk", sha))
    }

    @Test fun neverWithoutAFingerprint() {
        assertFalse(UpdateRules.allowed("$base/android-v1.0.4-test/a.apk", ""))
        assertFalse(UpdateRules.allowed("$base/android-v1.0.4-test/a.apk", sha.drop(1)))
    }
}
