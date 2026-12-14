package com.example.mangamotion

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var button: View? = null
    private var motion: View? = null
    private var auto = false
    private var busy = false
    private var armed = false
    private var stableSince = 0L
    private var lastThumb: IntArray? = null
    private val poll = object : Runnable {
        override fun run() {
            if (!auto) return
            if (!busy && motion == null) check()
            handler.postDelayed(this, 400)
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private var sw = 0
    private var sh = 0
    private val dens get() = resources.displayMetrics.density

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null || projection != null) return START_NOT_STICKY
        notifyForeground()
        val code = i.getIntExtra("code", 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        sw = m.widthPixels; sh = m.heightPixels

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).also { p ->
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, handler)
            reader = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2)
            p.createVirtualDisplay("manga", sw, sh, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler)
        }
        addButton()
        return START_NOT_STICKY
    }

    private fun notifyForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("mm", "Manga Motion", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "mm").setContentTitle("Manga Motion ativo")
            .setSmallIcon(android.R.drawable.ic_menu_gallery).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun addButton() {
        val size = (56 * dens).toInt()
        val b = TextView(this).apply {
            text = "✨"; textSize = 24f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xE6D6336C.toInt()) }
        }
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = sw - size - (8 * dens).toInt(); y = sh / 3
        }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        var held = false
        val hold = Runnable { held = true; toggleAuto() }
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; held = false; handler.postDelayed(hold, 600) }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.rawX - sx, e.rawY - sy) > 15 * dens) { moved = true; handler.removeCallbacks(hold) }
                    if (moved) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(b, lp) }
                }
                MotionEvent.ACTION_UP -> { handler.removeCallbacks(hold); if (!moved && !held) capture() }
            }
            true
        }
        button = b
        wm.addView(b, lp)
    }

    private fun capture() {
        if (busy) return
        busy = true
        button?.visibility = View.INVISIBLE
        handler.postDelayed({
            val bmp = grab()
            if (bmp == null) { busy = false; button?.visibility = View.VISIBLE; return@postDelayed }
            showMotion(bmp)
        }, 250)
    }

    /** Liga/desliga o modo automático: anima quando a tela para de se mover. */
    private fun toggleAuto() {
        auto = !auto
        lastThumb = null; stableSince = 0L; armed = auto
        ((button as? TextView)?.background as? GradientDrawable)?.setColor(if (auto) 0xE62E9E5B.toInt() else 0xE6D6336C.toInt())
        (button as? TextView)?.text = if (auto) "🔁" else "✨"
        Toast.makeText(this, if (auto) "Modo automático ligado" else "Modo automático desligado", Toast.LENGTH_SHORT).show()
        handler.removeCallbacks(poll)
        if (auto) handler.postDelayed(poll, 400)
    }

    private fun thumb(): IntArray? {
        val full = grab() ?: return null
        val s = Bitmap.createScaledBitmap(full, 36, 64, true)
        val px = IntArray(36 * 64)
        s.getPixels(px, 0, 36, 0, 0, 36, 64)
        return IntArray(px.size) { (Color.red(px[it]) * 3 + Color.green(px[it]) * 6 + Color.blue(px[it])) / 10 }
    }

    private fun check() {
        val th = thumb()
        val prev = lastThumb
        var diff = 0f
        if (th != null) {
            if (prev != null) {
                var sum = 0L
                for (i in th.indices) sum += kotlin.math.abs(th[i] - prev[i])
                diff = sum.toFloat() / th.size
            }
            lastThumb = th
        }
        val now = SystemClock.uptimeMillis()
        if (diff > 6f) { armed = true; stableSince = 0L }
        else if (armed) {
            if (stableSince == 0L) stableSince = now
            else if (now - stableSince > 800) { armed = false; stableSince = 0L; capture() }
        }
    }

    private fun grab(): Bitmap? {
        val img = reader?.acquireLatestImage() ?: return null
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, sh, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        img.close()
        return Bitmap.createBitmap(full, 0, 0, sw, sh)
    }

    private fun showMotion(bmp: Bitmap) {
        val v = MotionView(this, bmp) {
            motion?.let { wm.removeView(it) }; motion = null
            button?.visibility = View.VISIBLE
            busy = false; lastThumb = null; armed = false; stableSince = 0L
        }
        val lp = WindowManager.LayoutParams(sw, sh, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        motion = v
        wm.addView(v, lp)
    }

    override fun onDestroy() {
        auto = false
        handler.removeCallbacksAndMessages(null)
        motion?.let { wm.removeView(it) }
        button?.let { wm.removeView(it) }
        reader?.close(); projection?.stop()
        super.onDestroy()
    }
}
