package com.raki.launcher

import android.content.Context
import android.graphics.*
import android.view.*
import android.view.KeyEvent as K
import kotlin.math.*

// every PSP control: d-pad, analog nub, four face buttons, L, R, SELECT, START, menu
class TouchPad(c: Context, private val game: Boolean, private val key: (Int, Int) -> Unit,
               private val stick: (Float, Float) -> Unit = { _, _ -> },
               private val right: (Float, Float) -> Unit = { _, _ -> },
               private val wiiuPad: Boolean = false, private val wiiPad: Boolean = false,
               private val vitaPad: Boolean = false, private val layoutKey: String? = null,
               private val rightHalfOnly: Boolean = false,
               private val leftHalfOnly: Boolean = false) : View(c) {
    // side: 0 left, 1 right, 2 center. x, y in tenths of the screen height; y is from the bottom
    class B(val icon: String, val side: Int, val x: Float, val y: Float, val code: Int,
                    val w: Float = 0f, val color: Int = Color.WHITE)
    private var wiiu = false
    private var rid = -1
    private var rnx = 0f
    private var rny = 0f
    private val pspButtons = listOf(
        B("✕", 1, -2.4f, 3.25f, if (game) K.KEYCODE_BUTTON_B else K.KEYCODE_BUTTON_A, color = 0xFF8FB4FF.toInt()),
        B("○", 1, -1.05f, 4.6f, if (game) K.KEYCODE_BUTTON_A else K.KEYCODE_BUTTON_B, color = 0xFFFF8A8A.toInt()),
        B("□", 1, -3.75f, 4.6f, K.KEYCODE_BUTTON_Y, color = 0xFFF5A3D7.toInt()),
        B("△", 1, -2.4f, 5.95f, K.KEYCODE_BUTTON_X, color = 0xFF7FE3C0.toInt()),
        B("L", 0, 1.8f, 9.0f, K.KEYCODE_BUTTON_L1, 2.6f), B("R", 1, -1.8f, 9.0f, K.KEYCODE_BUTTON_R1, 2.6f),
        B("SELECT", 2, -1.2f, 0.8f, K.KEYCODE_BUTTON_SELECT, 1.9f), B("START", 2, 1.2f, 0.8f, K.KEYCODE_BUTTON_START, 1.9f),
        B("≡", 2, 0f, 9.2f, if (game) K.KEYCODE_BUTTON_MODE else K.KEYCODE_MENU, 1.2f))
    private val wiiuButtons = listOf(
        B("A", 1, -1.05f, 4.6f, K.KEYCODE_BUTTON_A), B("B", 1, -2.4f, 3.25f, K.KEYCODE_BUTTON_B),
        B("X", 1, -2.4f, 5.95f, K.KEYCODE_BUTTON_X), B("Y", 1, -3.75f, 4.6f, K.KEYCODE_BUTTON_Y),
        B("L", 0, 1.8f, 9.0f, K.KEYCODE_BUTTON_L1, 2.6f), B("ZL", 0, 4.6f, 9.0f, K.KEYCODE_BUTTON_L2, 2.6f),
        B("R", 1, -1.8f, 9.0f, K.KEYCODE_BUTTON_R1, 2.6f), B("ZR", 1, -4.6f, 9.0f, K.KEYCODE_BUTTON_R2, 2.6f),
        B("−", 2, -1.2f, 0.8f, K.KEYCODE_BUTTON_SELECT, 1.9f), B("+", 2, 1.2f, 0.8f, K.KEYCODE_BUTTON_START, 1.9f),
        B("⌂", 2, 0f, 9.2f, K.KEYCODE_MENU, 1.2f))
    private val wiiButtons = listOf(
        B("1", 1, -2.4f, 5.95f, K.KEYCODE_BUTTON_X, color = 0xFFF5A3D7.toInt()),
        B("B", 1, -3.75f, 4.6f, K.KEYCODE_BUTTON_B, color = 0xFFFF8A8A.toInt()),
        B("A", 1, -2.4f, 3.25f, K.KEYCODE_BUTTON_A, color = 0xFF8FB4FF.toInt()),
        B("2", 1, -1.05f, 4.6f, K.KEYCODE_BUTTON_Y, color = 0xFF7FE3C0.toInt()),
        B("+", 2, 1.2f, 0.8f, K.KEYCODE_BUTTON_START, 1.9f),
        B("-", 2, -1.2f, 0.8f, K.KEYCODE_BUTTON_SELECT, 1.9f),
        B("⌂", 2, 0f, 9.2f, K.KEYCODE_MENU, 1.2f),
        B("C", 0, 1.8f, 9.0f, K.KEYCODE_BUTTON_L1, 2.6f),
        B("Z", 0, 4.6f, 9.0f, K.KEYCODE_BUTTON_L2, 2.6f)
    )
    private val vitaButtons = listOf(
        B("×", 1, -1.05f, 4.6f, K.KEYCODE_BUTTON_B, color = 0xFFFF8A8A.toInt()),
        B("○", 1, -2.4f, 3.25f, K.KEYCODE_BUTTON_A, color = 0xFF8FB4FF.toInt()),
        B("□", 1, -3.75f, 4.6f, K.KEYCODE_BUTTON_Y, color = 0xFFF5A3D7.toInt()),
        B("△", 1, -2.4f, 5.95f, K.KEYCODE_BUTTON_X, color = 0xFF7FE3C0.toInt()),
        B("L", 0, 1.8f, 9.0f, K.KEYCODE_BUTTON_L1, 2.6f),
        B("R", 1, -1.8f, 9.0f, K.KEYCODE_BUTTON_R1, 2.6f),
        B("SELECT", 2, -1.2f, 0.8f, K.KEYCODE_BUTTON_SELECT, 1.9f),
        B("START", 2, 1.2f, 0.8f, K.KEYCODE_BUTTON_START, 1.9f),
        B("≡", 2, 0f, 9.2f, K.KEYCODE_MENU, 1.2f)
    )
    private var wii = false
    private var vita = false
    private val buttons get() = when { wii -> wiiButtons; vita -> vitaButtons; wiiu -> wiiuButtons; else -> pspButtons }
    private val rx get() = width + (-5.4f + v("rstick", "x", 0f)) * u
    private val ry get() = height - 1.9f * u + v("rstick", "y", 0f) * u
    private val arms = listOf(K.KEYCODE_DPAD_UP to (0 to -1), K.KEYCODE_DPAD_DOWN to (0 to 1),
        K.KEYCODE_DPAD_LEFT to (-1 to 0), K.KEYCODE_DPAD_RIGHT to (1 to 0))

    private var lay = org.json.JSONObject()
    fun load() {
        val p = pspPrefs(context)
        val style = p.getString("padsys", "psp")
        wiiu = wiiuPad || (!game && style == "wiiu")
        wii = wiiPad || (!game && style == "wii")
        vita = vitaPad || (!game && style == "vita")
        val key = layoutKey ?: when { wiiu -> "layout_wiiu"; wii -> "layout_wii"; vita -> "layout_vita"; else -> "layout" }
        lay = org.json.JSONObject(p.getString(key, "{}")!!); invalidate()
    }
    init { load() }
    private fun v(n: String, k: String, d: Float) = lay.optJSONObject(n)?.optDouble(k, d.toDouble())?.toFloat() ?: d
    private fun sc(n: String) = v(n, "s", 1f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private var held = setOf<Int>()
    private var stickId = -1
    private var nx = 0f
    private var ny = 0f
    private val u get() = height / 10f
    private fun px(b: B) = v(b.icon, "x", 0f) * u + when (b.side) { 0 -> b.x * u; 1 -> width + b.x * u; else -> width / 2f + b.x * u }
    private fun py(b: B) = height - b.y * u + v(b.icon, "y", 0f) * u
    private val dx get() = 2.3f * u + v("dpad", "x", 0f) * u
    private val dy get() = height - 5.0f * u + v("dpad", "y", 0f) * u
    private val sx get() = 4.4f * u + v("stick", "x", 0f) * u
    private val sy get() = height - 1.9f * u + v("stick", "y", 0f) * u

    // dark glass fill with a thin light ring
    private fun shape(cv: Canvas, r: RectF, on: Boolean, q: Boolean = false) {
        val round = min(r.width(), r.height()) * if (q) .14f else .5f
        paint.style = Paint.Style.FILL; paint.color = if (on) 0x88FFFFFF.toInt() else 0x40000000
        cv.drawRoundRect(r, round, round, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = u * 0.05f; paint.color = if (on) Color.WHITE else 0x66FFFFFF
        cv.drawRoundRect(r, round, round, paint)
        paint.style = Paint.Style.FILL
    }

    private fun circle(cv: Canvas, x: Float, y: Float, r: Float, on: Boolean, q: Boolean = false) = shape(cv, RectF(x - r, y - r, x + r, y + r), on, q)

    override fun onDraw(cv: Canvas) {
        for (b in buttons) {
            val k = sc(b.icon); val q = v(b.icon, "q", 0f) > 0
            if (b.w > 0) shape(cv, RectF(px(b) - b.w * u * k / 2, py(b) - u * .38f * k, px(b) + b.w * u * k / 2, py(b) + u * .38f * k), b.code in held, q)
            else circle(cv, px(b), py(b), u * .72f * k, b.code in held, q)
            paint.color = b.color
            paint.textSize = u * if (b.icon.length > 1) .32f else .6f
            cv.drawText(b.icon, px(b), py(b) - (paint.ascent() + paint.descent()) / 2, paint)
        }
        paint.textSize = u * .4f
        for ((code, d) in arms) {
            val x = dx + d.first * u * 1.2f * sc("dpad")
            val y = dy + d.second * u * 1.2f * sc("dpad")
            circle(cv, x, y, u * .6f * sc("dpad"), code in held, v("dpad", "q", 0f) > 0)
            paint.color = Color.WHITE
            cv.drawText(listOf("▲", "▼", "◀", "▶")[arms.indexOfFirst { it.first == code }], x, y + u * .14f, paint)
        }
        if (wiiu) drawRight(cv)
        circle(cv, sx, sy, u * 1.35f * sc("stick"), false, v("stick", "q", 0f) > 0)
        circle(cv, sx + nx * u * .7f, sy + ny * u * .7f, u * .65f * sc("stick"), stickId != -1)
    }

    private fun drawRight(cv: Canvas) {
        circle(cv, rx, ry, u * 1.35f * sc("rstick"), false)
        circle(cv, rx + rnx * u * .7f, ry + rny * u * .7f, u * .65f * sc("rstick"), rid != -1)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // When rightHalfOnly is set, only process touches on the right half of the screen
        // to avoid interfering with the first controller on the left half.
        if (rightHalfOnly) {
            var hasRightTouch = false
            for (p in 0 until e.pointerCount) {
                if (e.getX(p) > width / 2f) { hasRightTouch = true; break }
            }
            if (!hasRightTouch && e.actionMasked != MotionEvent.ACTION_CANCEL) return false
        }
        // When leftHalfOnly is set, only process touches on the left half of the screen
        // to avoid interfering with the second controller on the right half.
        if (leftHalfOnly) {
            var hasLeftTouch = false
            for (p in 0 until e.pointerCount) {
                if (e.getX(p) < width / 2f) { hasLeftTouch = true; break }
            }
            if (!hasLeftTouch && e.actionMasked != MotionEvent.ACTION_CANCEL) return false
        }
        val act = e.actionMasked
        val i = e.actionIndex
        val lifted = if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP) i else -1
        if ((act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) &&
            hypot(e.getX(i) - sx, e.getY(i) - sy) < u * 1.35f * sc("stick")) stickId = e.getPointerId(i)
        if (wiiu && (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) &&
            hypot(e.getX(i) - rx, e.getY(i) - ry) < u * 1.35f * sc("rstick")) rid = e.getPointerId(i)
        val now = mutableSetOf<Int>()
        var used = stickId != -1 || rid != -1
        for (p in 0 until e.pointerCount) {
            val gone = p == lifted || act == MotionEvent.ACTION_CANCEL
            if (e.getPointerId(p) == rid) {
                rnx = if (gone) 0f else ((e.getX(p) - rx) / u).coerceIn(-1f, 1f)
                rny = if (gone) 0f else ((e.getY(p) - ry) / u).coerceIn(-1f, 1f)
                if (gone) rid = -1
                right(rnx, rny)
            } else if (e.getPointerId(p) == stickId) {
                nx = if (gone) 0f else ((e.getX(p) - sx) / u).coerceIn(-1f, 1f)
                ny = if (gone) 0f else ((e.getY(p) - sy) / u).coerceIn(-1f, 1f)
                if (gone) stickId = -1
                if (game) stick(nx, ny) else {   // in the launcher the nub moves like the d-pad
                    if (nx < -.6f) now.add(K.KEYCODE_DPAD_LEFT) else if (nx > .6f) now.add(K.KEYCODE_DPAD_RIGHT)
                    else if (ny < -.6f) now.add(K.KEYCODE_DPAD_UP) else if (ny > .6f) now.add(K.KEYCODE_DPAD_DOWN)
                }
            } else if (!gone) {
                val x = e.getX(p)
                val y = e.getY(p)
                if (hypot(x - dx, y - dy) < u * 2f * sc("dpad")) {   // one finger can press two directions
                    for ((code, d) in arms) if ((x - dx) * d.first + (y - dy) * d.second > u * .5f * sc("dpad")) now.add(code)
                    used = true
                }
                buttons.firstOrNull { abs(x - px(it)) < max(it.w * u / 2, u * .75f) * sc(it.icon) && abs(y - py(it)) < u * .7f * sc(it.icon) }
                    ?.let { now.add(it.code) }
            }
        }
        val wasHeld = held.isNotEmpty()
        (held - now).forEach { key(K.ACTION_UP, it) }
        (now - held).forEach { key(K.ACTION_DOWN, it); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
        used = used || wasHeld || now.isNotEmpty()
        held = now
        invalidate()
        return game || used
    }
}
