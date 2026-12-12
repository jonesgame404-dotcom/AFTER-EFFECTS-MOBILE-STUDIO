package com.aftereffects.mobilestudio.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.aftereffects.mobilestudio.R

class NewProjectActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_new_project)

        val nameInput = findViewById<EditText>(R.id.inputProjectName)
        val widthInput = findViewById<EditText>(R.id.inputWidth)
        val heightInput = findViewById<EditText>(R.id.inputHeight)
        val durationInput = findViewById<EditText>(R.id.inputDuration)
        val resSpinner = findViewById<Spinner>(R.id.spinnerResolution)
        val fpsSpinner = findViewById<Spinner>(R.id.spinnerFps)
        val bgSpinner = findViewById<Spinner>(R.id.spinnerBg)

        val resolutions = listOf(
            "Custom",
            "720p (1280x720)",
            "1080p (1920x1080)",
            "2K (2560x1440)",
            "4K (3840x2160)",
            "Square (1080x1080)",
            "Story (1080x1920)"
        )
        resSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resolutions)

        val fpsOptions = listOf("24 fps", "30 fps", "60 fps")
        fpsSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, fpsOptions)
        fpsSpinner.setSelection(1)

        val bgOptions = listOf("Black", "Dark Gray", "White", "Dark Blue", "Transparent (where supported)")
        val bgColors = listOf(Color.BLACK, Color.parseColor("#1A1A1A"), Color.WHITE, Color.parseColor("#0D1B2A"), Color.TRANSPARENT)
        bgSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, bgOptions)

        // Prefill from template
        val presetW = intent.getIntExtra("preset_w", 1920)
        val presetH = intent.getIntExtra("preset_h", 1080)
        val presetFps = intent.getIntExtra("preset_fps", 30)
        val template = intent.getStringExtra("template")
        val presetAnim = intent.getStringExtra("preset_anim")
        val importUri = intent.getStringExtra("import_uri")

        widthInput.setText(presetW.toString())
        heightInput.setText(presetH.toString())
        fpsSpinner.setSelection(when (presetFps) { 24 -> 0; 60 -> 2; else -> 1 })
        when {
            presetW == 1280 && presetH == 720 -> resSpinner.setSelection(1)
            presetW == 1920 && presetH == 1080 -> resSpinner.setSelection(2)
            presetW == 2560 && presetH == 1440 -> resSpinner.setSelection(3)
            presetW == 3840 && presetH == 2160 -> resSpinner.setSelection(4)
            presetW == 1080 && presetH == 1080 -> resSpinner.setSelection(5)
            presetW == 1080 && presetH == 1920 -> resSpinner.setSelection(6)
        }
        if (template != null) {
            nameInput.setText(template.replace("_", " ").replaceFirstChar { it.uppercase() })
        } else if (presetAnim != null) {
            nameInput.setText("Preset - $presetAnim")
        } else if (importUri != null) {
            nameInput.setText("Imported Media Project")
        }

        resSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                when (position) {
                    1 -> { widthInput.setText("1280"); heightInput.setText("720") }
                    2 -> { widthInput.setText("1920"); heightInput.setText("1080") }
                    3 -> { widthInput.setText("2560"); heightInput.setText("1440") }
                    4 -> { widthInput.setText("3840"); heightInput.setText("2160") }
                    5 -> { widthInput.setText("1080"); heightInput.setText("1080") }
                    6 -> { widthInput.setText("1080"); heightInput.setText("1920") }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<View>(R.id.btnCreateProject).setOnClickListener {
            val name = nameInput.text.toString().ifBlank { "Untitled Project" }
            val w = widthInput.text.toString().toIntOrNull()?.coerceIn(320, 4096) ?: 1920
            val h = heightInput.text.toString().toIntOrNull()?.coerceIn(320, 4096) ?: 1080
            val fps = when (fpsSpinner.selectedItemPosition) { 0 -> 24; 2 -> 60; else -> 30 }
            val dur = (durationInput.text.toString().toFloatOrNull() ?: 15f).coerceIn(1f, 600f).toInt()
            val bg = bgColors[bgSpinner.selectedItemPosition.coerceIn(0, bgColors.lastIndex)]

            val i = Intent(this, EditorActivity::class.java)
            i.putExtra("project_name", name)
            i.putExtra("width", w)
            i.putExtra("height", h)
            i.putExtra("fps", fps)
            i.putExtra("duration_sec", dur)
            i.putExtra("bg_color", bg)
            if (template != null) i.putExtra("template", template)
            if (presetAnim != null) i.putExtra("preset_anim", presetAnim)
            if (importUri != null) i.putExtra("import_uri", importUri)
            startActivity(i)
            finish()
        }
    }
}
