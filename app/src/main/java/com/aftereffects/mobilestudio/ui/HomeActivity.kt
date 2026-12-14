package com.aftereffects.mobilestudio.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.aftereffects.mobilestudio.R
import com.aftereffects.mobilestudio.engine.ProjectStore
import com.aftereffects.mobilestudio.model.RecentProjectEntry
import java.io.File

class HomeActivity : AppCompatActivity() {

    private lateinit var recentContainer: LinearLayout
    private lateinit var emptyRecents: TextView

    private val openProjectLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Throwable) {}
            openProjectFromUri(uri)
        }
    }

    private val importMediaLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            // Create a new project and jump to editor with this media
            val intent = Intent(this, NewProjectActivity::class.java)
            intent.putExtra("import_uri", uri.toString())
            startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        recentContainer = findViewById(R.id.recentProjectsContainer)
        emptyRecents = findViewById(R.id.emptyRecents)

        findViewById<View>(R.id.cardNewProject).setOnClickListener {
            startActivity(Intent(this, NewProjectActivity::class.java))
        }
        findViewById<View>(R.id.cardOpenProject).setOnClickListener {
            openProjectLauncher.launch(arrayOf("application/json", "*/*"))
        }
        findViewById<View>(R.id.cardTemplates).setOnClickListener { showTemplates() }
        findViewById<View>(R.id.cardPresets).setOnClickListener { showPresets() }
        findViewById<View>(R.id.cardImport).setOnClickListener {
            importMediaLauncher.launch(arrayOf("image/*", "video/*", "audio/*"))
        }
        findViewById<View>(R.id.card3DStudio).setOnClickListener {
            startActivity(Intent(this, com.aftereffects.mobilestudio.ui3d.Studio3DActivity::class.java))
        }
        findViewById<View>(R.id.cardSettingsHome).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.btnHomeSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.btnClearRecents).setOnClickListener {
            val prefs = ProjectStore.loadRecents(this)
            if (prefs.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Clear recent projects?")
                .setPositiveButton("Clear") { _, _ ->
                    // clear by saving empty
                    val file = File(filesDir, "recent_projects.json")
                    file.delete()
                    loadRecents()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        loadRecents()
    }

    private fun loadRecents() {
        recentContainer.removeAllViews()
        val recents = ProjectStore.loadRecents(this)
        emptyRecents.visibility = if (recents.isEmpty()) View.VISIBLE else View.GONE
        val density = resources.displayMetrics.density
        for (entry in recents) {
            recentContainer.addView(makeRecentRow(entry, density))
        }
    }

    private fun makeRecentRow(entry: RecentProjectEntry, density: Float): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * density).toInt(), (12 * density).toInt(), (14 * density).toInt(), (12 * density).toInt())
            setBackgroundResource(R.drawable.bg_panel)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * density).toInt()
            layoutParams = lp
        }

        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_layers)
            setColorFilter(Color.parseColor("#BFA6FF"))
            layoutParams = LinearLayout.LayoutParams((28 * density).toInt(), (28 * density).toInt())
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding((12 * density).toInt(), 0, 0, 0)
        }
        val name = TextView(this).apply {
            text = entry.name
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val meta = TextView(this).apply {
            text = "${entry.width}x${entry.height}  •  ${entry.fps}fps  •  ${formatTime(entry.lastOpened)}"
            setTextColor(Color.parseColor("#AAAAAA"))
            textSize = 11f
        }
        textCol.addView(name)
        textCol.addView(meta)

        val openBtn = TextView(this).apply {
            text = "Open"
            setTextColor(Color.parseColor("#BFA6FF"))
            textSize = 12f
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
        }

        row.addView(icon)
        row.addView(textCol)
        row.addView(openBtn)

        row.setOnClickListener { openRecent(entry) }
        row.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setItems(arrayOf("Open", "Remove from recents")) { _, which ->
                    if (which == 0) openRecent(entry) else { ProjectStore.deleteProject(this, entry.path); loadRecents() }
                }.show()
            true
        }
        return row
    }

    private fun openRecent(entry: RecentProjectEntry) {
        val file = File(entry.path)
        if (!file.exists()) {
            Toast.makeText(this, "Project file not found", Toast.LENGTH_SHORT).show()
            ProjectStore.deleteProject(this, entry.path)
            loadRecents()
            return
        }
        val intent = Intent(this, EditorActivity::class.java)
        intent.putExtra("project_path", entry.path)
        startActivity(intent)
    }

    private fun openProjectFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: return
            val project = ProjectStore.sanitize(com.google.gson.Gson().fromJson(text, com.aftereffects.mobilestudio.model.Project::class.java))
            if (project == null) {
                Toast.makeText(this, "Invalid project file", Toast.LENGTH_SHORT).show()
                return
            }
            // Save to local projects so we have a path
            val file = ProjectStore.saveProject(this, project)
            val intent = Intent(this, EditorActivity::class.java)
            intent.putExtra("project_path", file.absolutePath)
            startActivity(intent)
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not open project: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTemplates() {
        val templates = arrayOf("YouTube Intro (1920x1080 30fps)", "Social Post (1080x1080 30fps)", "Story / Reel (1080x1920 30fps)", "Cinematic (1920x1080 24fps)", "Logo Reveal (1920x1080 30fps)")
        AlertDialog.Builder(this)
            .setTitle("Project Templates")
            .setItems(templates) { _, which ->
                val intent = Intent(this, NewProjectActivity::class.java)
                when (which) {
                    0 -> { intent.putExtra("template", "youtube_intro"); intent.putExtra("preset_w", 1920); intent.putExtra("preset_h", 1080); intent.putExtra("preset_fps", 30) }
                    1 -> { intent.putExtra("template", "social_post"); intent.putExtra("preset_w", 1080); intent.putExtra("preset_h", 1080); intent.putExtra("preset_fps", 30) }
                    2 -> { intent.putExtra("template", "story"); intent.putExtra("preset_w", 1080); intent.putExtra("preset_h", 1920); intent.putExtra("preset_fps", 30) }
                    3 -> { intent.putExtra("template", "cinematic"); intent.putExtra("preset_w", 1920); intent.putExtra("preset_h", 1080); intent.putExtra("preset_fps", 24) }
                    4 -> { intent.putExtra("template", "logo_reveal"); intent.putExtra("preset_w", 1920); intent.putExtra("preset_h", 1080); intent.putExtra("preset_fps", 30) }
                }
                startActivity(intent)
            }
            .show()
    }

    private fun showPresets() {
        val presets = arrayOf("Fade In", "Fade Out", "Slide Up", "Scale Pop", "Bounce", "Spin In", "Typewriter", "Lower Third", "Bass Zoom", "Beat Flash")
        AlertDialog.Builder(this)
            .setTitle("Animation Presets")
            .setMessage("Choose a preset. A new project will open with the preset applied to a demo layer.")
            .setItems(presets) { _, which ->
                val intent = Intent(this, NewProjectActivity::class.java)
                intent.putExtra("preset_anim", presets[which])
                startActivity(intent)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0) return ""
        val sdf = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(ms))
    }
}
