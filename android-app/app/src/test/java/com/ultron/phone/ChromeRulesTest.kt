package com.ultron.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeRulesTest {
    private val query = "Sabarimala online booking official website"

    @Test fun buildsAProperGoogleSearchUrl() {
        val url = ChromeRules.searchUrl("Sabarimala online booking")
        assertEquals("https://www.google.com/search?q=Sabarimala%20online%20booking", url)
        // Kannada and Hindi queries are encoded as UTF-8, never left raw.
        val kn = ChromeRules.searchUrl("ಶಬರಿಮಲೆ ಬುಕಿಂಗ್")
        assertTrue(kn.startsWith("https://www.google.com/search?q="))
        assertFalse(kn.contains(" "))
        assertTrue(kn.contains("%E0"))
    }

    @Test fun meaningfulWordsOfAQuery() {
        // "online" and "official" are filler words for matching; the real words remain.
        assertEquals(listOf("sabarimala", "booking"), ChromeRules.tokens(query))
        // A pure Kannada/Hindi query still gives its words (not dropped as "not a-z").
        assertTrue(ChromeRules.tokens("ಶಬರಿಮಲೆ ಬುಕಿಂಗ್").contains("ಶಬರಿಮಲೆ"))
    }

    @Test fun picksTheOfficialSiteOverAnAdOrBlog() {
        val titles = listOf(
            "Sabarimala Booking - Book Your Stay - booking.com",
            "Sabarimala Darshan Booking - YouTube",
            "Sabarimala Online Booking | Official Website of Travancore Devaswom Board",
            "Sabarimala booking: 10 things to know - Times of India",
        )
        val urls = listOf(
            "https://www.booking.com/sabarimala",
            "https://www.youtube.com/watch?v=x",
            "https://sabarimalatemple.in/online-booking",
            "https://timesofindia.indiatimes.com/sabarimala-booking",
        )
        val at = ChromeRules.pickResult(titles, urls, query)
        assertNotNull(at)
        assertEquals(2, at)
    }

    @Test fun anOfficialGovernmentDomainScoresHighest() {
        val titles = listOf("Booking Hotels", "Sabarimala Online Booking")
        val urls = listOf("https://www.booking.com", "https://sabarimalatemple.gov.in/booking")
        assertEquals(1, ChromeRules.pickResult(titles, urls, query))
        assertTrue(ChromeRules.score("Sabarimala Online Booking", "https://sabarimalatemple.gov.in", query) >
            ChromeRules.score("Sabarimala Online Booking", "https://someblog.com", query))
    }

    @Test fun refusesWhenNothingLooksLikeTheOfficialSite() {
        val titles = listOf("Unrelated hotel deals", "Weather today")
        val urls = listOf("https://hotels.example.com", "https://weather.example.org")
        assertNull(ChromeRules.pickResult(titles, urls, query))
        // Social media noise never wins, even with the words in the title.
        assertFalse(ChromeRules.confident("Sabarimala booking - YouTube", "https://youtube.com/x", query))
    }

    @Test fun matchesTheOpenedPageAgainstTheQuery() {
        assertTrue(ChromeRules.matchesQuery("sabarimalatemple.in", "Sabarimala Online Booking", query))
        assertTrue(ChromeRules.matchesQuery("devaswom.kerala.gov.in", "Sabarimala", query)) // official domain, one word
        assertFalse(ChromeRules.matchesQuery("booking.com", "Search hotels", "Sabarimala online booking"))
        assertFalse(ChromeRules.matchesQuery("example.com", "Welcome", "Sabarimala online booking"))
    }

    @Test fun recognisesTheLoginControlsInEnglishHindiAndKannada() {
        for (l in listOf("Login", "Log in", "Sign in", "Sign In", "LOGIN", "My Account", "Proceed to login", "लॉगिन", "लॉग इन", "ಸೈನ್ ಇನ್", "ಲಾಗಿನ್"))
            assertTrue(l, ChromeRules.loginControl(l))
        for (l in listOf("Login help", "Forgot password", "Create account", "Sign up", "Register", "Reset password", "", "x"))
            assertFalse(l, ChromeRules.loginControl(l))
    }

    @Test fun recognisesLoginFieldsAndButtons() {
        assertTrue(ChromeRules.passwordField("Password", "password_field", true))
        assertTrue(ChromeRules.passwordField("Enter Password", "pass", false))
        assertTrue(ChromeRules.passwordField("पासवर्ड", "", false))
        assertFalse(ChromeRules.passwordField("Search", "url_bar", false))
        assertTrue(ChromeRules.usernameField("Email or mobile number", "username"))
        assertTrue(ChromeRules.usernameField("Registered mobile number", "phone"))
        assertTrue(ChromeRules.usernameField("User name", "userid"))
        assertFalse(ChromeRules.usernameField("Search Google", "url_bar"))
        for (s in listOf("Sign in", "Login", "Submit", "Continue", "Next", "Verify", "Get OTP", "Send OTP", "लॉगिन"))
            assertTrue(s, ChromeRules.submitControl(s))
        assertFalse(ChromeRules.submitControl("Read more"))
    }

    @Test fun detectsPageFailuresHonestly() {
        assertEquals("unreachable", ChromeRules.pageError("This site can’t be reached ERR_NAME_NOT_RESOLVED"))
        assertEquals("unreachable", ChromeRules.pageError("You are offline. Check your connection"))
        assertEquals("no-results", ChromeRules.pageError("Your search - xyz - did not match any documents."))
        assertEquals("no-results", ChromeRules.pageError("No results found for that"))
        assertEquals("captcha", ChromeRules.pageError("Please solve the CAPTCHA to continue"))
        assertNull(ChromeRules.pageError("Sabarimala Online Booking - Home"))
        assertTrue(ChromeRules.pageErrorSaid("unreachable", query).contains("unavailable"))
        assertTrue(ChromeRules.pageErrorSaid("no-results", query).contains(query))
    }

    @Test fun neverTouchesCodesOrRobotChecks() {
        assertTrue(ChromeRules.captcha("I'm not a robot"))
        assertTrue(ChromeRules.captcha("Complete the reCAPTCHA check"))
        assertTrue(ChromeRules.otp("Enter the OTP sent to your mobile"))
        assertTrue(ChromeRules.otp("We sent a verification code to your email"))
        assertTrue(ChromeRules.otp("आपका ओटीपी दर्ज करें"))
        assertTrue(ChromeRules.otp("ಒಟಿಪಿ ನಮೂದಿಸಿ"))
        assertFalse(ChromeRules.otp("Welcome to the booking page"))
    }

    @Test fun noticesChromesFirstRunScreens() {
        assertTrue(ChromeRules.firstRun("Welcome to Chrome"))
        assertTrue(ChromeRules.firstRun("Turn on sync?"))
        assertFalse(ChromeRules.firstRun("Sabarimala temple booking"))
    }

    @Test fun readsDirectAddressesFromSpeech() {
        assertEquals("https://sabarimalatemple.in", ChromeRules.directUrl("open sabarimalatemple.in"))
        assertEquals("https://www.kerala.gov.in/booking", ChromeRules.directUrl("go to https://www.kerala.gov.in/booking please"))
        assertEquals("", ChromeRules.directUrl("Sabarimala online booking official website"))
        assertEquals("sabarimalatemple.in", ChromeRules.hostOf("https://www.sabarimalatemple.in/booking"))
    }

    @Test fun findsAUrlInsideScreenText() {
        assertEquals("https://sabarimalatemple.in/booking", ChromeRules.firstUrl("Opens sabarimalatemple.in/booking in a new tab"))
        assertEquals("", ChromeRules.firstUrl("no address here"))
    }

    @Test fun shortNamesStayReadable() {
        assertEquals("Sabarimala Online Booking", ChromeRules.shortName("  Sabarimala Online Booking | Official Site  "))
        assertTrue(ChromeRules.shortName("A very long result title that goes on and on and on").length <= 40)
        assertEquals("the website", ChromeRules.shortName("  "))
    }
}
