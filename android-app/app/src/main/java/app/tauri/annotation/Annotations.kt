package app.tauri.annotation

/**
 * Source-compatible stand-ins for Tauri 2's Android plugin annotations.
 *
 * The original OpenUltron plugin sources (VoicePlugin, BrainPlugin, CommandPlugin, PilotPlugin,
 * NoticePlugin, UpdatePlugin) are compiled unmodified against these annotations: the runtime
 * bridge (see com.personalai.assistant.bridge.PluginRegistry) discovers @Command methods by
 * reflection and dispatches `plugin:<name>|<command>` calls from the web app to them.
 */

/** Marks a plugin class; kept for source compatibility. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class TauriPlugin(val permissions: Array<Permission> = [])

/** One Android permission a plugin's command may need (e.g. RECORD_AUDIO for the microphone). */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class Permission(val strings: Array<String> = [], val alias: String = "")

/** Marks a plugin command: `fun name(invoke: Invoke)`. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Command

/** Marks the permission-result callback: `fun name(invoke: Invoke)`. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class PermissionCallback

/** Marks a class Invoke.parseArgs() fills from the JSON arguments. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class InvokeArg
