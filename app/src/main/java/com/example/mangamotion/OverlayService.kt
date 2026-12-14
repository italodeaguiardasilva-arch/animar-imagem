package com.example.mangamotion

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import kotlin.math.hypot

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var button: View? = null
    private var overlay: View? = null
    private var busy = false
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
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.rawX - sx, e.rawY - sy) > 15 * dens) moved = true
                    if (moved) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(b, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) capture()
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
            addOverlay(MotionView(this, bmp) { closeOverlay() })
        }, 250)
    }

    private fun grab(): Bitmap? {
        val img = reader?.acquireLatestImage() ?: return null
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, sh, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        img.close()
        return Bitmap.createBitmap(full, 0, 0, sw, sh)
    }

    private fun addOverlay(v: View) {
        val lp = WindowManager.LayoutParams(sw, sh, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        overlay = v
        wm.addView(v, lp)
    }

    private fun closeOverlay() {
        overlay?.let { wm.removeView(it) }
        overlay = null
        button?.visibility = View.VISIBLE
        busy = false
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        overlay?.let { wm.removeView(it) }
        button?.let { wm.removeView(it) }
        reader?.close(); projection?.stop()
        super.onDestroy()
    }
}
