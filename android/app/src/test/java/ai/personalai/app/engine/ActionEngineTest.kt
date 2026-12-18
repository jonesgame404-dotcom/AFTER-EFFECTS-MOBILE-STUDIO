package ai.personalai.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the command parser — run in CI before every APK build
 * (`gradle testDebugUnitTest`), so a regression fails the pipeline.
 */
class ActionEngineTest {

    // ---- Open installed apps -------------------------------------------

    @Test
    fun `opens whatsapp by name`() {
        val a = ActionEngine.parse("Open WhatsApp.")
        assertEquals(DeviceAction.OpenApp("whatsapp"), a)
    }

    @Test
    fun `opens camera`() {
        val a = ActionEngine.parse("open my camera")
        assertEquals(DeviceAction.OpenApp("camera"), a)
    }

    @Test
    fun `opens instagram and youtube`() {
        assertEquals(DeviceAction.OpenApp("instagram"), ActionEngine.parse("Open Instagram"))
        assertEquals(DeviceAction.OpenApp("youtube"), ActionEngine.parse("launch youtube"))
    }

    @Test
    fun `opens chrome gmail facebook`() {
        assertEquals(DeviceAction.OpenApp("chrome"), ActionEngine.parse("open chrome"))
        assertEquals(DeviceAction.OpenApp("gmail"), ActionEngine.parse("open my gmail"))
        assertEquals(DeviceAction.OpenApp("facebook"), ActionEngine.parse("start facebook"))
    }

    @Test
    fun `polite wake prefixes are stripped`() {
        assertEquals(DeviceAction.OpenApp("whatsapp"), ActionEngine.parse("Hey Jarvis, open WhatsApp"))
        assertEquals(DeviceAction.OpenApp("whatsapp"), ActionEngine.parse("could you please open whatsapp?"))
    }

    @Test
    fun `restricted verbs only fire for known apps`() {
        assertNull(ActionEngine.parse("start a chat"))
        assertNull(ActionEngine.parse("show my skills"))
        assertEquals(DeviceAction.OpenApp("spotify"), ActionEngine.parse("start spotify"))
    }

    @Test
    fun `unknown app target still attempts launch`() {
        val a = ActionEngine.parse("open somegame")
        assertEquals(DeviceAction.OpenApp("somegame"), a)
    }

    @Test
    fun `non commands fall through to chat`() {
        assertNull(ActionEngine.parse("what can you do?"))
        assertNull(ActionEngine.parse("remember that I like tea"))
        assertNull(ActionEngine.parse("what's the time?"))
        assertNull(ActionEngine.parse("tell me a joke"))
    }

    // ---- Photos / gallery ----------------------------------------------

    @Test
    fun `open my photos goes to photo picker`() {
        assertEquals(DeviceAction.PickPhotos, ActionEngine.parse("Open my photos."))
        assertEquals(DeviceAction.PickPhotos, ActionEngine.parse("show my gallery"))
    }

    @Test
    fun `photo search carries the query`() {
        val a = ActionEngine.parse("search photos for holiday")
        assertTrue(a is DeviceAction.SearchPhotos)
        assertEquals("holiday", (a as DeviceAction.SearchPhotos).query)
    }

    @Test
    fun `questions about photos go to chat`() {
        assertNull(ActionEngine.parse("where are my photos?"))
    }

    // ---- Camera ---------------------------------------------------------

    @Test
    fun `capture verbs trigger photo capture`() {
        assertEquals(DeviceAction.TakePhoto(false), ActionEngine.parse("take a photo"))
        assertEquals(DeviceAction.TakePhoto(true), ActionEngine.parse("take a selfie"))
        assertEquals(DeviceAction.TakePhoto(false), ActionEngine.parse("capture a picture"))
    }

    @Test
    fun `video capture`() {
        assertEquals(DeviceAction.TakeVideo, ActionEngine.parse("record a video"))
    }

    // ---- Settings -------------------------------------------------------

    @Test
    fun `settings pages`() {
        assertEquals(DeviceAction.OpenSettings(null), ActionEngine.parse("open phone settings"))
        assertEquals(DeviceAction.OpenSettings(null), ActionEngine.parse("open settings"))
        assertEquals(DeviceAction.OpenSettings("wifi"), ActionEngine.parse("open wifi settings"))
        assertEquals(DeviceAction.OpenSettings("bluetooth"), ActionEngine.parse("open bluetooth settings"))
    }

    @Test
    fun `settings questions do not hijack the settings app`() {
        assertNull(ActionEngine.parse("what settings do you have?"))
    }

    // ---- Device status --------------------------------------------------

    @Test
    fun `battery status`() {
        assertEquals(DeviceAction.BatteryStatus, ActionEngine.parse("what's my battery?"))
        assertEquals(DeviceAction.BatteryStatus, ActionEngine.parse("check battery level"))
    }

    @Test
    fun `network status`() {
        assertEquals(DeviceAction.NetworkStatus, ActionEngine.parse("is wifi on?"))
        assertEquals(DeviceAction.NetworkStatus, ActionEngine.parse("check bluetooth"))
    }

    @Test
    fun `read notifications`() {
        assertEquals(DeviceAction.ReadNotifications, ActionEngine.parse("read my notifications"))
    }

    @Test
    fun `location`() {
        assertEquals(DeviceAction.GetLocation, ActionEngine.parse("where am I?"))
        assertEquals(DeviceAction.GetLocation, ActionEngine.parse("my current location"))
    }

    // ---- Alarms / reminders --------------------------------------------

    @Test
    fun `alarm with time`() {
        val a = ActionEngine.parse("set an alarm for 7:30 am")
        assertEquals(DeviceAction.SetAlarm(7, 30, "Personal AI"), a)
        val b = ActionEngine.parse("wake me at 18:45")
        assertEquals(DeviceAction.SetAlarm(18, 45, "Personal AI"), b)
        val c = ActionEngine.parse("remind me at 9:05")
        assertEquals(DeviceAction.SetAlarm(9, 5, "Reminder"), c)
    }

    @Test
    fun `alarm 12 hour pm conversion`() {
        val a = ActionEngine.parse("set alarm for 6:15 pm")
        assertEquals(DeviceAction.SetAlarm(18, 15, "Personal AI"), a)
    }

    // ---- Dialer / contacts ---------------------------------------------

    @Test
    fun `dial a number`() {
        val a = ActionEngine.parse("call 9876543210")
        assertEquals(DeviceAction.Dial("9876543210", null), a)
    }

    @Test
    fun `dial a contact by name`() {
        val a = ActionEngine.parse("call mom")
        assertEquals(DeviceAction.Dial(null, "mom"), a)
    }

    @Test
    fun `open contacts`() {
        assertEquals(DeviceAction.OpenContacts, ActionEngine.parse("open my contacts"))
    }

    // ---- Maps -----------------------------------------------------------

    @Test
    fun `navigation`() {
        val a = ActionEngine.parse("navigate to Koramangala")
        assertEquals(DeviceAction.OpenMaps("koramangala"), a)
        val b = ActionEngine.parse("directions to MG Road")
        assertTrue(b is DeviceAction.OpenMaps)
    }

    // ---- Multilingual (Hindi / Tamil / Kannada) -------------------------

    @Test
    fun `hindi open command`() {
        val a = ActionEngine.parse("व्हाट्सएप खोलो")
        assertEquals(DeviceAction.OpenApp("whatsapp"), a)
        val b = ActionEngine.parse("यूट्यूब खोलो")
        assertEquals(DeviceAction.OpenApp("youtube"), b)
    }

    @Test
    fun `hindi battery question`() {
        assertEquals(DeviceAction.BatteryStatus, ActionEngine.parse("बैटरी कितनी है"))
    }

    @Test
    fun `tamil open command`() {
        val a = ActionEngine.parse("வாட்ஸ்அப் திற")
        assertEquals(DeviceAction.OpenApp("whatsapp"), a)
    }

    @Test
    fun `kannada open command`() {
        val a = ActionEngine.parse("ಕ್ಯಾಮೆರಾ ತೆರೆ")
        assertEquals(DeviceAction.OpenApp("camera"), a)
    }

    // ---- Search apps ----------------------------------------------------

    @Test
    fun `search installed apps`() {
        val a = ActionEngine.parse("find the telegram app")
        assertTrue(a is DeviceAction.SearchApps)
        assertEquals("telegram", (a as DeviceAction.SearchApps).query)
    }

    // ---- Accessibility (only runs if user enabled the service) ----------

    @Test
    fun `global navigation`() {
        assertEquals(DeviceAction.A11yGlobal("home"), ActionEngine.parse("go home"))
        assertEquals(DeviceAction.A11yGlobal("back"), ActionEngine.parse("go back"))
    }
}
