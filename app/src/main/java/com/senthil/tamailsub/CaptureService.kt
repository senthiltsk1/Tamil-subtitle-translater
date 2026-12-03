package com.senthil.tamilsub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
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
import android.widget.Toast

class CaptureService : Service() {

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    private var windowManager: WindowManager? = null
    private var barView: LinearLayout? = null
    private var subtitleView: TextView? = null
    private var timeView: TextView? = null
    private var controls: LinearLayout? = null
    private var startBtn: Button? = null
    private var dotView: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private var cues: List<Cue> = emptyList()
    private var running = false
    private var offsetMs = 0L
    private var startedAt = 0L
    private var created = false

    override fun onBind(intent: Intent?): IBinder? = null

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForegroundNotification()
        } catch (e: Throwable) {
            toast("ERROR notification: " + e.toString())
            stopSelf()
            return START_NOT_STICKY
        }

        val uriString = intent?.getStringExtra("uri")
        if (uriString == null) {
            toast("ERROR: no file received")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            cues = loadSrt(Uri.parse(uriString))
        } catch (e: Throwable) {
            toast("ERROR reading file: " + e.toString())
        }

        try {
            if (!created) {
                setupBar()
                setupDot()
                created = true
                handler.post(ticker)
            }
            showControls()
            subtitleView?.text = "Loaded " + cues.size + " lines. Press Start with the movie."
        } catch (e: Throwable) {
            toast("ERROR overlay: " + e.toString())
        }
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
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun currentMs(): Long {
        return if (running) offsetMs + (SystemClock.elapsedRealtime() - startedAt) else offsetMs
    }

    private fun pad(n: Long): String = if (n < 10) "0" + n else n.toString()

    private fun formatTime(ms: Long): String {
        val total = if (ms < 0) 0 else ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return pad(h) + ":" + pad(m) + ":" + pad(s)
    }

    private val hideControls = Runnable {
        controls?.visibility = View.GONE
        timeView?.visibility = View.GONE
    }

    private fun showControls() {
        controls?.visibility = View.VISIBLE
        timeView?.visibility = View.VISIBLE
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 5000)
    }

    private val ticker = object : Runnable {
        override fun run() {
            try {
                val now = currentMs()
                timeView?.text = formatTime(now)
                if (running) {
                    val cue = cues.firstOrNull { now >= it.startMs && now <= it.endMs }
                    subtitleView?.text = cue?.text ?: ""
                }
            } catch (e: Throwable) {
                // ignore a single failed tick
            }
            handler.postDelayed(this, 200)
        }
    }

    private fun shift(deltaMs: Long) {
        val now = currentMs() + deltaMs
        offsetMs = if (now < 0) 0 else now
        startedAt = SystemClock.elapsedRealtime()
    }

    private fun makeButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.textSize = 12f
        b.setOnClickListener {
            try {
                action()
            } catch (e: Throwable) {
                toast("ERROR button: " + e.toString())
            }
            showControls()
        }
        return b
    }

    private fun setupBar() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.VERTICAL
        bar.setBackgroundColor(0x88000000.toInt())
        bar.setPadding(16, 6, 16, 6)
        bar.setOnClickListener { showControls() }
        barView = bar

        val sub = TextView(this)
        sub.textSize = 22f
        sub.setTextColor(Color.WHITE)
        sub.gravity = Gravity.CENTER
        sub.setOnClickListener { showControls() }
        subtitleView = sub

        val time = TextView(this)
        time.textSize = 12f
        time.setTextColor(0xFFAAAAAA.toInt())
        time.gravity = Gravity.CENTER
        time.text = "00:00:00"
        time.visibility = View.GONE
        timeView = time

        val ctl = LinearLayout(this)
        ctl.orientation = LinearLayout.HORIZONTAL
        ctl.gravity = Gravity.CENTER
        ctl.visibility = View.GONE
        controls = ctl

        val sBtn = makeButton("Start") {
            if (running) {
                offsetMs = currentMs()
                running = false
                startBtn?.text = "Start"
            } else {
                startedAt = SystemClock.elapsedRealtime()
                running = true
                startBtn?.text = "Pause"
            }
        }
        startBtn = sBtn

        ctl.addView(makeButton("-10") { shift(-10000) })
        ctl.addView(sBtn)
        ctl.addView(makeButton("+10") { shift(10000) })
        ctl.addView(makeButton("Reset") {
            running = false
            offsetMs = 0
            startBtn?.text = "Start"
            subtitleView?.text = ""
        })
        ctl.addView(makeButton("Min") { minimize() })
        ctl.addView(makeButton("Close") { stopSelf() })

        bar.addView(sub)
        bar.addView(time)
        bar.addView(ctl)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.BOTTOM
        params.y = 40
        wm.addView(bar, params)
    }

    private fun setupDot() {
        val wm = windowManager ?: return
        val dot = TextView(this)
        dot.text = "த"
        dot.textSize = 16f
        dot.setTextColor(Color.WHITE)
        dot.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(0xAA000000.toInt())
        dot.background = bg
        dot.setOnClickListener { restore() }
        dot.visibility = View.GONE
        dotView = dot

        val params = WindowManager.LayoutParams(
            110,
            110,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.END
        params.x = 20
        params.y = 200
        wm.addView(dot, params)
    }

    private fun minimize() {
        barView?.visibility = View.GONE
        dotView?.visibility = View.VISIBLE
    }

    private fun restore() {
        dotView?.visibility = View.GONE
        barView?.visibility = View.VISIBLE
        showControls()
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
        val raw = contentResolver.openInputStream(uri)
            ?.bufferedReader(Charsets.UTF_8)?.readText()
        if (raw == null) return result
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
        return result
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            barView?.let { windowManager?.removeView(it) }
            dotView?.let { windowManager?.removeView(it) }
        } catch (e: Throwable) {
            // already removed
        }
        super.onDestroy()
    }
}
