package com.example.mangamotion

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.*
import kotlin.random.Random

/** Mostra o print animado: camada de traço separada do papel (profundidade), vento, respiração, chuva e brilhos. */
class MotionView(ctx: Context, shot: Bitmap, private val onClose: () -> Unit) : View(ctx) {
    private val paper: Bitmap
    private val ink: Bitmap
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()
    private val d = ctx.resources.displayMetrics.density
    private var cx = 0f
    private var cy = 0f
    private var ptrX: Float? = null
    private var ptrY = 0f

    // 0 vento, 1 chuva, 2 respiração, 3 brilhos, 4 velocidade, 5 relâmpago
    private val names = listOf("Vento", "Chuva", "Respirar", "Brilhos", "Velocidade", "Relâmpago")
    private val on = booleanArrayOf(true, false, true, true, false, false)
    private val pills = List(6) { RectF() }
    private var flash = 0f
    private var nextFlash = 0L
    private val closeR = RectF()

    private class Drop(var x: Float, var y: Float, val s: Float, val l: Float)
    private class Spark(var x: Float, var y: Float, var life: Float, val r: Float)
    private val drops = ArrayList<Drop>()
    private val sparks = ArrayList<Spark>()
    private val rainP = Paint().apply { color = 0x99AABED7.toInt(); strokeWidth = 1.5f * d }
    private val sparkP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFECAA.toInt() }
    private val uiP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f * d; textAlign = Paint.Align.CENTER }

    init {
        val k = min(1f, 720f / shot.width)
        paper = Bitmap.createScaledBitmap(shot, (shot.width * k).toInt(), (shot.height * k).toInt(), true)
        ink = paper.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(ink.width * ink.height)
        ink.getPixels(px, 0, ink.width, 0, 0, ink.width, ink.height)
        for (i in px.indices) {
            val c = px[i]
            val l = 0.3f * Color.red(c) + 0.59f * Color.green(c) + 0.11f * Color.blue(c)
            val a = ((150 - l) * 3).toInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (c and 0xFFFFFF)
        }
        ink.setPixels(px, 0, ink.width, 0, 0, ink.width, ink.height)
    }

    private fun layer(c: Canvas, b: Bitmap, ox: Float, oy: Float, z: Float, t: Long, amp: Float) {
        val sy = height.toFloat() / b.height
        val step = 4
        var y = 0
        while (y < b.height) {
            val hh = min(step, b.height - y)
            val wob = if (amp > 0f) (sin(y * .018f + t * .0026f) + sin(y * .047f + t * .0019f) * .4f) * amp * (1f - y.toFloat() / b.height * .6f) else 0f
            val dx = (width - width * z) / 2f + ox + wob * z
            val dy = (height - height * z) / 2f + oy + y * sy * z
            src.set(0, y, b.width, y + hh)
            dst.set(dx, dy, dx + width * z, dy + hh * sy * z + 1f)
            c.drawBitmap(b, src, dst, paint)
            y += step
        }
    }

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        var tx = sin(t * .0009f) * .8f
        var ty = cos(t * .0012f) * .5f
        val p = ptrX
        if (p != null) { tx = p; ty = ptrY }
        cx += (tx - cx) * .08f; cy += (ty - cy) * .08f
        val ox = cx * 14f * d; val oy = cy * 10f * d
        val z = 1.06f + if (on[2]) sin(t * .0022f) * .018f else 0f
        val amp = if (on[0]) 9f * d else 0f
        c.drawColor(Color.WHITE)
        layer(c, paper, -ox * .6f, -oy * .6f, z, t, amp)
        layer(c, ink, ox, oy, z + .012f, t, amp)

        if (on[1]) {
            while (drops.size < 200) drops.add(Drop(Random.nextFloat() * w * 1.3f, Random.nextFloat() * h, (14 + Random.nextFloat() * 14) * d, (12 + Random.nextFloat() * 16) * d))
            for (r in drops) {
                c.drawLine(r.x, r.y, r.x - r.l * .3f, r.y + r.l, rainP)
                r.y += r.s; r.x -= r.s * .3f
                if (r.y > h || r.x < -20f) { r.y = -20f; r.x = Random.nextFloat() * w * 1.3f }
            }
        } else drops.clear()

        if (on[3]) {
            while (sparks.size < 40) sparks.add(Spark(Random.nextFloat() * w, Random.nextFloat() * h, Random.nextFloat(), (2 + Random.nextFloat() * 5) * d))
            for (s in sparks) {
                s.life += .012f; s.y -= .4f * d
                if (s.life > 1f) { s.life = 0f; s.x = Random.nextFloat() * w; s.y = Random.nextFloat() * h }
                val a = sin(s.life * PI.toFloat())
                sparkP.alpha = (a * 230).toInt().coerceIn(0, 255)
                c.drawCircle(s.x, s.y, s.r * a + 1f, sparkP)
            }
        } else sparks.clear()

        if (on[4]) {
            val mx = max(w, h)
            for (i in 0 until 50) {
                val a = Random.nextFloat() * 6.2832f
                val r0 = mx * (.38f + Random.nextFloat() * .15f)
                val r1 = r0 + mx * .4f
                uiP.color = if (Random.nextBoolean()) 0x80000000.toInt() else 0x8CFFFFFF.toInt()
                uiP.strokeWidth = (1f + Random.nextFloat() * 2.5f) * d
                c.drawLine(w / 2f + cos(a) * r0, h / 2f + sin(a) * r0, w / 2f + cos(a) * r1, h / 2f + sin(a) * r1, uiP)
            }
        }
        if (on[5]) {
            if (t > nextFlash) { flash = 1f; nextFlash = t + 4000 + Random.nextLong(3000) }
            if (flash > 0f) {
                uiP.color = Color.argb((flash * 215).toInt().coerceIn(0, 255), 255, 255, 255)
                c.drawRect(0f, 0f, w, h, uiP)
                flash -= .06f
            }
        }

        // botão de fechar
        val r = 22f * d
        val ccx = w - 44f * d; val ccy = 80f * d
        closeR.set(ccx - r * 1.5f, ccy - r * 1.5f, ccx + r * 1.5f, ccy + r * 1.5f)
        uiP.color = 0xAA000000.toInt(); c.drawCircle(ccx, ccy, r, uiP)
        uiP.color = Color.WHITE; uiP.strokeWidth = 2.5f * d
        c.drawLine(ccx - r * .4f, ccy - r * .4f, ccx + r * .4f, ccy + r * .4f, uiP)
        c.drawLine(ccx + r * .4f, ccy - r * .4f, ccx - r * .4f, ccy + r * .4f, uiP)

        // chips de efeitos
        val pw = 100f * d; val ph = 38f * d; val gap = 8f * d
        val x0 = (w - (pw * 3 + gap * 2)) / 2f
        for (i in 0 until 6) {
            val px0 = x0 + (i % 3) * (pw + gap)
            val py0 = h - 180f * d + (i / 3) * (ph + gap)
            pills[i].set(px0, py0, px0 + pw, py0 + ph)
            uiP.color = if (on[i]) 0xEED6336C.toInt() else 0xAA000000.toInt()
            c.drawRoundRect(pills[i], ph / 2f, ph / 2f, uiP)
            c.drawText(names[i], pills[i].centerX(), pills[i].centerY() + 5f * d, txtP)
        }
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { ptrX = (e.x / width - .5f) * 2f; ptrY = (e.y / height - .5f) * 2f }
            MotionEvent.ACTION_UP -> {
                ptrX = null
                if (closeR.contains(e.x, e.y)) onClose()
                else pills.forEachIndexed { i, r -> if (r.contains(e.x, e.y)) on[i] = !on[i] }
            }
            MotionEvent.ACTION_CANCEL -> ptrX = null
        }
        return true
    }
}
