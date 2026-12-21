package com.aftereffects.mobilestudio.engine

import android.content.Context
import com.aftereffects.mobilestudio.model.*
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File

object ProjectStore {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private const val RECENTS_FILE = "recent_projects.json"
    private const val AUTOSAVE_FILE = "autosave_project.json"

    fun projectsDir(context: Context): File {
        val dir = File(context.filesDir, "projects")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun exportsDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun saveProject(context: Context, project: Project): File {
        project.modifiedAt = System.currentTimeMillis()
        val dir = projectsDir(context)
        val safeName = project.name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifEmpty { "project" }
        val file = File(dir, "${safeName}_${project.id.take(8)}.aemproj.json")
        file.writeText(gson.toJson(project))
        updateRecents(context, project, file.absolutePath)
        return file
    }

    fun loadProject(file: File): Project? {
        return try {
            val p = gson.fromJson(file.readText(), Project::class.java)
            sanitize(p)
        } catch (_: Throwable) {
            null
        }
    }

    fun sanitize(project: Project?): Project? {
        if (project == null) return null
        if (project.compositions == null) project.compositions = mutableListOf()
        for (comp in project.compositions) {
            if (comp.layers == null) comp.layers = mutableListOf()
            if (comp.markers == null) comp.markers = mutableListOf()
            for (layer in comp.layers) {
                if (layer.tracks == null) layer.tracks = mutableListOf()
                if (layer.effects == null) layer.effects = mutableListOf()
                if (layer.masks == null) layer.masks = mutableListOf()
                if (layer.puppetPins == null) layer.puppetPins = mutableListOf()
                if (layer.transform == null) layer.transform = com.aftereffects.mobilestudio.model.Transform()
            }
        }
        if (project.compositions.isEmpty()) {
            val c = com.aftereffects.mobilestudio.model.Composition()
            project.compositions.add(c)
            project.activeCompositionId = c.id
        }
        if (project.activeCompositionId == null) project.activeCompositionId = project.compositions.firstOrNull()?.id
        return project
    }

    fun loadProjectByPath(path: String): Project? = loadProject(File(path))

    fun listProjects(context: Context): List<File> {
        return projectsDir(context).listFiles()?.filter { it.name.endsWith(".aemproj.json") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun autoSave(context: Context, project: Project) {
        try {
            val file = File(context.filesDir, AUTOSAVE_FILE)
            file.writeText(gson.toJson(project))
        } catch (_: Throwable) { }
    }

    fun loadAutoSave(context: Context): Project? {
        return try {
            val file = File(context.filesDir, AUTOSAVE_FILE)
            if (!file.exists()) return null
            gson.fromJson(file.readText(), Project::class.java)
        } catch (_: Throwable) { null }
    }

    fun clearAutoSave(context: Context) {
        try { File(context.filesDir, AUTOSAVE_FILE).delete() } catch (_: Throwable) {}
    }

    fun loadRecents(context: Context): MutableList<RecentProjectEntry> {
        return try {
            val file = File(context.filesDir, RECENTS_FILE)
            if (!file.exists()) return mutableListOf()
            val arr = gson.fromJson(file.readText(), Array<RecentProjectEntry>::class.java)
            arr?.toMutableList() ?: mutableListOf()
        } catch (_: Throwable) { mutableListOf() }
    }

    private fun saveRecents(context: Context, recents: List<RecentProjectEntry>) {
        try {
            val file = File(context.filesDir, RECENTS_FILE)
            // keep 20
            val trimmed = recents.sortedByDescending { it.lastOpened }.take(20)
            file.writeText(gson.toJson(trimmed))
        } catch (_: Throwable) { }
    }

    fun updateRecents(context: Context, project: Project, path: String) {
        val recents = loadRecents(context)
        recents.removeAll { it.path == path || it.name == project.name }
        val comp = project.activeComp()
        recents.add(0, RecentProjectEntry(
            name = project.name,
            path = path,
            lastOpened = System.currentTimeMillis(),
            width = comp?.width ?: 1920,
            height = comp?.height ?: 1080,
            fps = (comp?.fps ?: 30f).toInt()
        ))
        saveRecents(context, recents)
    }

    fun deleteProject(context: Context, path: String) {
        try { File(path).delete() } catch (_: Throwable) {}
        val recents = loadRecents(context)
        recents.removeAll { it.path == path }
        saveRecents(context, recents)
    }
}
