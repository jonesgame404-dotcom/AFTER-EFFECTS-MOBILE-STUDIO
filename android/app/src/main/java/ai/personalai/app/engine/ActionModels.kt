package ai.personalai.app.engine

/**
 * Device actions the assistant can perform. Pure data — no Android imports —
 * so ActionEngine can be unit-tested on the JVM in CI.
 */
sealed class DeviceAction {
    /** Launch an installed app by name/package ("whatsapp", "camera", …). */
    data class OpenApp(val target: String) : DeviceAction()

    /** List installed apps matching a query. */
    data class SearchApps(val query: String) : DeviceAction()

    /** Open a system settings page; [page] is a key or null for main settings. */
    data class OpenSettings(val page: String?) : DeviceAction()

    /** Open the dialer: with a number, or a contact name to resolve first. */
    data class Dial(val number: String?, val contactName: String?) : DeviceAction()

    object OpenContacts : DeviceAction()

    /** Capture a photo through the system camera (front camera if [front]). */
    data class TakePhoto(val front: Boolean) : DeviceAction()

    object TakeVideo : DeviceAction()

    /** Open the Android Photo Picker and return images to the chat. */
    object PickPhotos : DeviceAction()

    /** MediaStore search by filename/date. */
    data class SearchPhotos(val query: String) : DeviceAction()

    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : DeviceAction()

    data class OpenMaps(val query: String) : DeviceAction()

    object BatteryStatus : DeviceAction()

    object NetworkStatus : DeviceAction()

    object ReadNotifications : DeviceAction()

    object GetLocation : DeviceAction()

    /** Global navigation via the optional Accessibility service. */
    data class A11yGlobal(val action: String) : DeviceAction()
}
