package com.senthil.tamilsub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class CaptureService : Service() {

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    private lateinit var windowManager: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var subtitleView: TextView
    private lateinit var timeView: TextView
    private lateinit var startBtn: Button
    private val handler = Handler(Looper.getMainLooper())

    private var cues: List<Cue> = emptyList()
    private var running = false
    private var offsetMs = 0L
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val uriString = intent?.getStringExtra("uri")
        if (uriString == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        cues = loadSrt(Uri.parse(uriString))

        if (!::root.isInitialized) {
            setupOverlay()
            handler.post(ticker)
        }
        subtitleView.text = "Loaded ${cues.size} lines. Press Start with the movie."
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "tamilsub"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Tamil Subtitle", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("Tamil Subtitle running")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .build()
        startForeground(1, notification)
    }

    private fun currentMs(): Long {
        return if (running) offsetMs + (SystemClock.elapsedRealtime() - startedAt) else offsetMs
    }

    private fun pad(n: Long) = if (n < 10) "0$n" else "$n"

    private fun formatTime(ms: Long): String {
        val total = if (ms < 0) 0 else ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return "${pad(h)}:${pad(m)}:${pad(s)}"
    }

    private val ticker = object : Runnable {
        override fun run() {
            val now = currentMs()
            timeView.text = formatTime(now)
            val cue = cues.firstOrNull { now >= it.startMs && now <= it.endMs }
            if (running) {
                subtitleView.text = cue?.text ?: ""
            }
            handler.postDelayed(this, 200)
        }
    }

    private fun shift(deltaMs: Long) {
        val now = currentMs() + deltaMs
        offsetMs = if (now < 0) 0 else now
        startedAt = SystemClock.elapsedRealtime()
        if (!running) {
            subtitleView.text = formatTime(offsetMs)
        }
    }

    private fun setupOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xAA000000.toInt())
            setPadding(16, 8, 16, 8)
        }

        subtitleView = TextView(this).apply {
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            minLines = 2
        }

        timeView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFAAAAAA.toInt())
            gravity = Gravity.CENTER
            text = "00:00:00"
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        fun makeButton(label: String, action: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 12f
                setOnClickListener { action() }
            }
        }

        startBtn = makeButton("Start") {
            if (running) {
                offsetMs = currentMs()
                running = false
                startBtn.text = "Start"
            } else {
                startedAt = SystemClock.elapsedRealtime()
                running = true
                startBtn.text = "Pause"
            }
        }

        controls.addView(makeButton("-10") { shift(-10000) })
        controls.addView(startBtn)
        controls.addView(makeButton("+10") { shift(10000) })
        controls.addView(makeButton("Reset") {
            running = false
            offsetMs = 0
            startBtn.text = "Start"
            subtitleView.text = ""
        })
        controls.addView(makeButton("Hide") {
            subtitleView.visibility =
                if (subtitleView.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
        })

        root.addView(subtitleView)
        root.addView(timeView)
        root.addView(controls)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.BOTTOM
        params.y = 40
        windowManager.addView(root, params)
    }

    private fun parseTime(s: String): Long {
        val parts = s.trim().replace(',', '.').split(":")
        val h = parts[0].toLong()
        val m = parts[1].toLong()
        val secParts = parts[2].split(".")
        val sec = secParts[0].toLong()
        val ms = if (secParts.size > 1) secParts[1].padEnd(3, '0').take(3).toLong() else 0L
        return ((h * 60 + m) * 60 + sec) * 1000 + ms
    }

    private fun loadSrt(uri: Uri): List<Cue> {
        val result = mutableListOf<Cue>()
        try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.readText()
                ?: return result
            val text = raw.replace("\uFEFF", "").replace("\r\n", "\n")
            val blocks = text.split("\n\n")
            for (block in blocks) {
                val lines = block.trim().split("\n")
                val timeLineIndex = lines.indexOfFirst { it.contains("-->") }
                if (timeLineIndex < 0) continue
                val times = lines[timeLineIndex].split("-->")
                if (times.size < 2) continue
                val body = lines.drop(timeLineIndex + 1).joinToString("\n")
                    .replace(Regex("<[^>]*>"), "")
                    .trim()
                if (body.isEmpty()) continue
                try {
                    result.add(Cue(parseTime(times[0]), parseTime(times[1]), body))
                } catch (e: Exception) {
                    // skip a malformed block
                }
            }
        } catch (e: Exception) {
            // unreadable file: return what we have
        }
        return result
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::root.isInitialized) windowManager.removeView(root)
        super.onDestroy()
    }
}
