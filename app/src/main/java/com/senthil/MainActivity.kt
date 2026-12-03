package com.senthil.tamilsub

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private val PICK_FILE = 2001
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        val info = TextView(this).apply {
            text = "1. Allow overlay\n2. Choose Tamil SRT file\n3. Open Netflix, press Start on the overlay"
            textSize = 18f
        }
        status = TextView(this).apply {
            text = "No file chosen"
            textSize = 14f
            setPadding(0, 24, 0, 24)
        }
        val overlayBtn = Button(this).apply {
            text = "Allow overlay"
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        val fileBtn = Button(this).apply {
            text = "Choose subtitle file"
            setOnClickListener {
                val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                startActivityForResult(pick, PICK_FILE)
            }
        }
        layout.addView(info)
        layout.addView(status)
        layout.addView(overlayBtn)
        layout.addView(fileBtn)

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE && resultCode == RESULT_OK && data?.data != null) {
            val uri = data.data!!
            try {
                status.text = "Starting overlay..."
                val svc = Intent(this, CaptureService::class.java)
                svc.putExtra("uri", uri.toString())
                startForegroundService(svc)
                status.text = "Service start requested"
            } catch (e: Throwable) {
                status.text = "ERROR: " + e.toString()
            }
        }
    }
}
