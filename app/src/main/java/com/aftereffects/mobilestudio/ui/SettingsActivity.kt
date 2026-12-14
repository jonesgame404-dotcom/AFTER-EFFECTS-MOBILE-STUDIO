package com.aftereffects.mobilestudio.ui

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.aftereffects.mobilestudio.R
import java.io.File

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<View>(R.id.btnBackSettings).setOnClickListener { finish() }
        findViewById<View>(R.id.btnClearCache).setOnClickListener {
            try {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
                Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Toast.makeText(this, "Could not clear cache: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
