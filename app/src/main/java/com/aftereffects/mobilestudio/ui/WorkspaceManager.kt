package com.aftereffects.mobilestudio.ui

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

enum class PanelId { LEFT_TOOLS, PREVIEW, RIGHT_PANEL, BOTTOM_TIMELINE, GRAPH_EDITOR, RIGHT_STRIP }
enum class DockSide { LEFT, RIGHT, BOTTOM, TOP, FLOATING }
enum class PanelVisibility { VISIBLE, MINIMIZED, COLLAPSED, CLOSED }

data class PanelState(
    var id: PanelId = PanelId.RIGHT_PANEL,
    var widthPx: Int = -1,
    var heightPx: Int = -1,
    var visibility: PanelVisibility = PanelVisibility.VISIBLE,
    var dockSide: DockSide = DockSide.RIGHT,
    var order: Int = 0,
    var floatingX: Int = 100,
    var floatingY: Int = 100
)

data class WorkspaceLayout(
    var name: String = "Custom",
    var rightPanelWidthPx: Int = -1,
    var bottomHeightPx: Int = -1,
    var graphHeightPx: Int = -1,
    var leftToolsWidthPx: Int = -1,
    var previewZoom: Float = 1f,
    var rightPanelVisible: Boolean = true,
    var rightStripVisible: Boolean = true,
    var bottomVisible: Boolean = true,
    var graphVisible: Boolean = true,
    var leftToolsVisible: Boolean = true,
    var rightPanelDock: String = "RIGHT", // RIGHT, LEFT, FLOATING
    var rightPanelMinimized: Boolean = false,
    var bottomMinimized: Boolean = false,
    var graphCollapsed: Boolean = false,
    var isLandscape: Boolean = true
)

object WorkspaceManager {
    private const val PREFS = "workspace_prefs"
    private const val KEY_CURRENT = "current_layout"
    private const val KEY_CUSTOM_PREFIX = "custom_layout_"
    private const val KEY_CUSTOM_NAMES = "custom_layout_names"
    private val gson = Gson()

    fun defaultLayout(): WorkspaceLayout = WorkspaceLayout(name = "Default")

    fun presets(): List<WorkspaceLayout> = listOf(
        WorkspaceLayout(name = "Default"),
        WorkspaceLayout(name = "Animation", graphHeightPx = 320, bottomHeightPx = 700, rightPanelWidthPx = 700),
        WorkspaceLayout(name = "Effects", rightPanelWidthPx = 900, bottomHeightPx = 500, graphVisible = false),
        WorkspaceLayout(name = "Text", rightPanelWidthPx = 850, bottomHeightPx = 450),
        WorkspaceLayout(name = "3D", rightPanelWidthPx = 800, bottomHeightPx = 550, graphHeightPx = 280),
        WorkspaceLayout(name = "Audio", bottomHeightPx = 750, graphHeightPx = 200, rightPanelWidthPx = 650),
    )

    fun saveCurrent(context: Context, layout: WorkspaceLayout) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_CURRENT, gson.toJson(layout)).apply()
    }

    fun loadCurrent(context: Context): WorkspaceLayout {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_CURRENT, null) ?: return defaultLayout()
        return try { gson.fromJson(json, WorkspaceLayout::class.java) ?: defaultLayout() } catch (_: Throwable) { defaultLayout() }
    }

    fun saveCustom(context: Context, layout: WorkspaceLayout) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = loadCustomNames(context).toMutableList()
        if (!names.contains(layout.name)) names.add(layout.name)
        prefs.edit()
            .putString(KEY_CUSTOM_PREFIX + layout.name, gson.toJson(layout))
            .putString(KEY_CUSTOM_NAMES, gson.toJson(names))
            .apply()
    }

    fun loadCustomNames(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_CUSTOM_NAMES, null) ?: return emptyList()
        return try { gson.fromJson(json, object : TypeToken<List<String>>() {}.type) ?: emptyList() } catch (_: Throwable) { emptyList() }
    }

    fun loadCustom(context: Context, name: String): WorkspaceLayout? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_CUSTOM_PREFIX + name, null) ?: return null
        return try { gson.fromJson(json, WorkspaceLayout::class.java) } catch (_: Throwable) { null }
    }
}
