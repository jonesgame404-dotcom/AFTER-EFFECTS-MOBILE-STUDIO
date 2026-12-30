package app.tauri

/** The permission states Tauri exposes to plugins. */
enum class PermissionState {
    GRANTED, DENIED, PROMPT, PROMPT_WITH_RATIO
}
